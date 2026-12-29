//go:build parity

package parity

import (
	"bytes"
	"context"
	"crypto/rand"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"reflect"
	"slices"
	"sort"
	"strings"
	"sync/atomic"
	"syscall"
	"testing"
	"time"

	"github.com/jackc/pgx/v5"

	"larmu.app/server/internal/testdb"
)

// The harness (docs/server-go-plan.md 3.2):
//
//   - one PostgreSQL 17.5 container (internal/testdb), a template database migrated by the Flyway CLI image, and a fresh
//     copy of it per run;
//   - the Go server built with -tags testhooks and the Kotlin server's ParityServer (server test sources, classpath from
//     ./gradlew :server:parityClasspath), each one process for the whole test, reset onto each run's database;
//   - one random master key for both, so derived values (HMACs, ciphertexts) are comparable;
//   - modes per scenario: K and G, and for a scenario that switches servers in the middle KG and GK (the database one
//     implementation wrote served by the other: the rollback gate, key derivation and ciphertext compatibility both ways).
//
// Without the Kotlin classpath (a local run), Go runs against itself: the normalization must then find nothing random left.
// PARITY_KOTLIN=required (CI) makes a missing classpath a failure. PARITY_OUT keeps every run's rendering and the servers'
// logs (a CI artifact); they hold only values the test made up.
//
// PARITY_SHARD=i/n (CI) runs one part of the scenarios (Shard.Assign); each scenario still runs whole and in the same order.

var start = time.Date(2026, 12, 22, 0, 0, 0, 0, time.UTC)

type harness struct {
	pg      *testdb.Instance
	master  []byte
	out     string
	kotlin  *impl
	golang  *impl
	counter atomic.Int64
}

func newHarness(t *testing.T) *harness {
	t.Helper()
	pg := testdb.Postgres(t)
	h := &harness{pg: pg, master: make([]byte, 32)}
	if _, err := rand.Read(h.master); err != nil {
		t.Fatal(err)
	}
	h.out = os.Getenv("PARITY_OUT")
	if h.out == "" {
		h.out = t.TempDir()
	} else if err := os.MkdirAll(h.out, 0o755); err != nil {
		t.Fatal(err)
	}
	h.exec(t, "postgres", "CREATE DATABASE parity_template")
	if os.Getenv("PARITY_MIGRATE") == "sql" {
		// Local runs without the Flyway image: the same SQL in version order and a hand-written history (CI uses Flyway).
		pg.ApplySQL(t, "parity_template")
	} else {
		pg.Migrate(t, "parity_template")
	}

	bin := filepath.Join(t.TempDir(), "larmu-server")
	build := exec.Command("go", "build", "-tags", "testhooks", "-o", bin, "./cmd/server")
	build.Dir = ".."
	if out, err := build.CombinedOutput(); err != nil {
		t.Fatalf("go build -tags testhooks: %v\n%s", err, out)
	}
	h.golang = h.startImpl(t, "go", []string{bin})

	cpFile := filepath.Join("..", "..", "server", "build", "parity", "classpath.txt")
	if cp, err := os.ReadFile(cpFile); err == nil {
		h.kotlin = h.startImpl(t, "kotlin", []string{"java", "-Xmx512m", "-cp", strings.TrimSpace(string(cp)), "app.larmu.server.ParityServer"})
	} else if os.Getenv("PARITY_KOTLIN") == "required" {
		t.Fatalf("PARITY_KOTLIN=required but %s is missing (./gradlew :server:parityClasspath): %v", cpFile, err)
	} else {
		t.Logf("no Kotlin classpath (%s): Go runs against itself", cpFile)
	}
	return h
}

func (h *harness) exec(t *testing.T, db, sql string) {
	t.Helper()
	conn := h.pg.Connect(t, db)
	defer conn.Close(context.Background())
	if _, err := conn.Exec(context.Background(), sql); err != nil {
		t.Fatalf("%s: %v", sql, err)
	}
}

// impl is one server process with its control port.
type impl struct {
	name    string
	control string
	cmd     *exec.Cmd
}

func (h *harness) startImpl(t *testing.T, name string, argv []string) *impl {
	t.Helper()
	dir := t.TempDir()
	addrFile := filepath.Join(dir, "addr")
	logf, err := os.Create(filepath.Join(h.out, name+".log"))
	if err != nil {
		t.Fatal(err)
	}
	cmd := exec.Command(argv[0], argv[1:]...)
	cmd.Env = []string{
		"PATH=" + os.Getenv("PATH"), "HOME=" + os.Getenv("HOME"),
		"JDBC_URL=" + h.pg.JDBCURL("parity_template"), "DB_USER=" + h.pg.User(), "DB_PASSWORD=" + h.pg.Password(),
		"APP_MASTER_KEY=" + base64.StdEncoding.EncodeToString(h.master),
		"DEPLOY_ENV=dev", "AUTH_VERIFIER=dev-insecure", "PUSH_SENDER=disabled", "WORKER_ENABLED=false",
		"WEB_ORIGINS=https://app.example", "WEB_COOKIE_SECURE=true",
		"TEST_HOOKS=1", "TEST_HOOKS_ADDR_FILE=" + addrFile,
	}
	if jh := os.Getenv("JAVA_HOME"); jh != "" {
		cmd.Env = append(cmd.Env, "JAVA_HOME="+jh)
	}
	cmd.Stdout, cmd.Stderr = logf, logf
	if err := cmd.Start(); err != nil {
		t.Fatalf("start %s: %v", name, err)
	}
	i := &impl{name: name, cmd: cmd}
	exited := make(chan struct{})
	go func() { _ = cmd.Wait(); close(exited) }()
	t.Cleanup(func() {
		_ = cmd.Process.Signal(syscall.SIGTERM)
		select {
		case <-exited:
		case <-time.After(10 * time.Second):
			_ = cmd.Process.Kill()
			<-exited
		}
		logf.Close()
	})
	deadline := time.After(3 * time.Minute)
	for {
		if b, err := os.ReadFile(addrFile); err == nil {
			i.control = "http://" + strings.TrimSpace(string(b))
			return i
		}
		select {
		case <-exited:
			t.Fatalf("%s exited before opening its control port; log %s", name, filepath.Join(h.out, name+".log"))
		case <-deadline:
			t.Fatalf("%s did not open its control port in 3 minutes; log %s", name, filepath.Join(h.out, name+".log"))
		case <-time.After(100 * time.Millisecond):
		}
	}
}

var control = &http.Client{Timeout: 60 * time.Second}

func (i *impl) call(t *testing.T, path string, body any) []byte {
	t.Helper()
	b, _ := json.Marshal(body)
	resp, err := control.Post(i.control+path, "application/json", bytes.NewReader(b))
	if err != nil {
		t.Fatalf("%s %s: %v", i.name, path, err)
	}
	defer resp.Body.Close()
	out, _ := io.ReadAll(resp.Body)
	if resp.StatusCode/100 != 2 {
		t.Fatalf("%s %s: %d %s", i.name, path, resp.StatusCode, out)
	}
	return out
}

func (i *impl) reset(t *testing.T, jdbcURL string, now time.Time, journalDir string) string {
	var r struct {
		BaseURL string `json:"baseUrl"`
	}
	if err := json.Unmarshal(i.call(t, "/_test/reset", map[string]string{"jdbcUrl": jdbcURL, "now": instant(now), "journalDir": journalDir}), &r); err != nil {
		t.Fatal(err)
	}
	return r.BaseURL
}

func instant(t time.Time) string { return t.UTC().Format("2006-01-02T15:04:05.000Z") }

// scenario is one G3 parity case. cross: it calls S.Switch, so it also runs with the implementations swapped there.
// first: only the modes that start on that implementation ("K" or "G"), for what only one of them takes (a value the
// other refuses cannot be stored by it); without Kotlin a "K" scenario is skipped.
type scenario struct {
	name  string
	cross bool
	first string
	known *known
	run   func(*S)
}

func TestParity(t *testing.T) {
	shard, err := ParseShard(os.Getenv("PARITY_SHARD"))
	if err != nil {
		t.Fatal(err)
	}
	names := make([]string, len(scenarios))
	for i, sc := range scenarios {
		names[i] = sc.name
	}
	assigned := shard.Assign(names)
	h := newHarness(t)
	h.checkCipherSchema(t)
	for i, sc := range scenarios {
		if !shard.Runs(assigned[i]) {
			continue
		}
		t.Run(sc.name, func(t *testing.T) {
			if sc.known != nil {
				h.checkKnown(t, sc)
			} else {
				h.check(t, sc)
			}
		})
	}
	if shard.Runs(1) {
		t.Run("receipt-seal-rule", func(t *testing.T) { h.checkSealRule(t) })
	}
}

func (h *harness) check(t *testing.T, sc scenario) {
	type mode struct {
		name  string
		order []*impl
	}
	var modes []mode
	if h.kotlin != nil {
		modes = []mode{{"K", []*impl{h.kotlin}}, {"G", []*impl{h.golang}}}
		if sc.cross {
			modes = append(modes, mode{"KG", []*impl{h.kotlin, h.golang}}, mode{"GK", []*impl{h.golang, h.kotlin}})
		}
	} else {
		modes = []mode{{"G", []*impl{h.golang}}, {"G2", []*impl{h.golang}}}
		if sc.cross {
			modes = append(modes, mode{"GG", []*impl{h.golang, h.golang}})
		}
	}
	if sc.first != "" {
		kept := modes[:0]
		for _, m := range modes {
			if strings.HasPrefix(m.name, sc.first) {
				kept = append(kept, m)
			}
		}
		modes = kept
	}
	if len(modes) == 0 {
		t.Skipf("no mode starts on %s without the Kotlin server", sc.first)
	}
	var first string
	for _, m := range modes {
		text := h.render(t, sc.name+"."+m.name, h.runOnce(t, sc, m.name, m.order, ""))
		if first == "" {
			first = text
			continue
		}
		if d := FirstDifference(first, text); d != "" {
			t.Errorf("%s and %s differ:\n%s", modes[0].name, m.name, d)
		}
	}
}

// render normalizes an observation and keeps it in PARITY_OUT.
func (h *harness) render(t *testing.T, name string, o Observation) string {
	t.Helper()
	text := NewNormalizer(h.master).Render(o)
	h.keep(t, name, text)
	return text
}

func (h *harness) keep(t *testing.T, name, text string) {
	t.Helper()
	if err := os.WriteFile(filepath.Join(h.out, strings.ReplaceAll(name, "/", "_")+".txt"), []byte(text), 0o644); err != nil {
		t.Fatal(err)
	}
}

// checkKnown runs a known difference on each implementation twice, with the value and with the control (judgeKnown).
func (h *harness) checkKnown(t *testing.T, sc scenario) {
	k := sc.known
	impls := []*impl{h.golang}
	if h.kotlin != nil {
		impls = []*impl{h.kotlin, h.golang}
	}
	var js []judgement
	for _, i := range impls {
		m := strings.ToUpper(i.name[:1])
		ctl := h.runOnce(t, sc, m+"-control", []*impl{i}, k.control)
		obs := h.runOnce(t, sc, m, []*impl{i}, k.value)
		j := judgeKnown(h.master, k, i.name, obs, ctl)
		for suffix, text := range map[string]string{"-control": j.control, "": j.value, "-swapped": j.swapped, "-rest": j.rest} {
			if text != "" {
				h.keep(t, sc.name+"."+m+suffix, text)
			}
		}
		for _, e := range j.errs {
			t.Errorf("%s: %s", sc.name, e)
		}
		js = append(js, j)
	}
	if len(js) == 2 {
		if d := FirstDifference(js[0].control, js[1].control); d != "" {
			t.Errorf("K and G differ on the control %q:\n%s", k.control, d)
		}
		if d := FirstDifference(js[0].rest, js[1].rest); d != "" {
			t.Errorf("K and G differ beyond the known difference (%s):\n%s", k.note, d)
		}
	}
}

// runOnce is one run of a scenario in a mode on a fresh copy of the template; value is the known difference's S.Value.
func (h *harness) runOnce(t *testing.T, sc scenario, mode string, order []*impl, value string) Observation {
	t.Helper()
	name := fmt.Sprintf("p%d", h.counter.Add(1))
	h.exec(t, "postgres", "CREATE DATABASE "+name+" TEMPLATE parity_template")
	defer h.exec(t, "postgres", "DROP DATABASE IF EXISTS "+name+" WITH (FORCE)")
	jdbc := h.pg.JDBCURL(name)
	// One revocation journal directory per run (REVOCATION_JOURNAL_DIR), made by the server's first export and kept across
	// a switch, as the production volume is across a rollback.
	journal := filepath.Join(t.TempDir(), "revocations")
	s := &S{t: t, mode: mode, order: order, jdbc: jdbc, now: start, Value: value, h: h, journal: journal, connect: func() *pgx.Conn { return h.pg.Connect(t, name) }, client: &http.Client{
		Timeout:       30 * time.Second,
		Transport:     &http.Transport{DisableCompression: true, DisableKeepAlives: true},
		CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
	}}
	s.base = order[0].reset(t, jdbc, s.now, journal)
	sc.run(s)
	s.current().call(t, "/_test/stop", map[string]string{})

	obs := Observation{Exchanges: s.log, Tables: h.dump(t, name)}
	if err := maskBackoff(obs.Tables, s.retries); err != nil {
		t.Errorf("%s/%s: %v", sc.name, mode, err)
	}
	// Every implementation opens the final database's ciphertexts, whichever wrote them.
	impls := []*impl{h.golang}
	if h.kotlin != nil {
		impls = append(impls, h.kotlin)
	}
	var plain map[string]*string
	for _, i := range impls {
		var p map[string]*string
		if err := json.Unmarshal(i.call(t, "/_test/plaintexts", map[string]string{"jdbcUrl": jdbc}), &p); err != nil {
			t.Fatal(err)
		}
		for k, v := range p {
			if v == nil {
				t.Errorf("%s/%s: %s cannot open %s", sc.name, mode, i.name, k)
			}
		}
		if plain != nil && !reflect.DeepEqual(plain, p) {
			t.Errorf("%s/%s: the implementations open the ciphertexts differently", sc.name, mode)
		}
		plain = p
	}
	obs.Plaintexts = plain
	// Every ciphertext in the listed columns is one the hooks opened, and they opened nothing else (ciphers.go).
	if err := checkCipherKeys(obs.Tables, plain); err != nil {
		t.Errorf("%s/%s: %v", sc.name, mode, err)
	}
	s.applySummaries(&obs)
	return obs
}

// checkCipherSchema holds cipherColumns against the migrated schema: a new bytea column fails until it is listed (and opened
// by the hooks).
func (h *harness) checkCipherSchema(t *testing.T) {
	t.Helper()
	conn := h.pg.Connect(t, "parity_template")
	defer conn.Close(context.Background())
	rows, err := conn.Query(context.Background(), `SELECT table_name || '.' || column_name, data_type FROM information_schema.columns
		WHERE table_schema = 'public' AND table_name <> 'flyway_schema_history'`)
	if err != nil {
		t.Fatal(err)
	}
	var bytea []string
	types := map[string]string{}
	for rows.Next() {
		var name, typ string
		if err := rows.Scan(&name, &typ); err != nil {
			t.Fatal(err)
		}
		types[name] = typ
		if typ == "bytea" {
			bytea = append(bytea, name)
		}
	}
	if err := rows.Err(); err != nil {
		t.Fatal(err)
	}
	if err := checkCipherSchema(bytea, types); err != nil {
		t.Fatal(err)
	}
}

// dump is every table's rows (but Flyway's history) as row_to_json text, timestamps in UTC.
func (h *harness) dump(t *testing.T, db string) map[string][]string {
	t.Helper()
	conn := h.pg.Connect(t, db)
	defer conn.Close(context.Background())
	ctx := context.Background()
	if _, err := conn.Exec(ctx, "SET TimeZone = 'UTC'"); err != nil {
		t.Fatal(err)
	}
	rows, err := conn.Query(ctx, `SELECT tablename FROM pg_tables WHERE schemaname = 'public' AND tablename <> 'flyway_schema_history' ORDER BY 1`)
	if err != nil {
		t.Fatal(err)
	}
	tables, err := pgx.CollectRows(rows, pgx.RowTo[string])
	if err != nil {
		t.Fatal(err)
	}
	out := map[string][]string{}
	for _, tbl := range tables {
		rows, err := conn.Query(ctx, "SELECT row_to_json(t)::text FROM "+pgx.Identifier{tbl}.Sanitize()+" t")
		if err != nil {
			t.Fatal(err)
		}
		texts, err := pgx.CollectRows(rows, pgx.RowTo[string])
		if err != nil {
			t.Fatal(err)
		}
		out[tbl] = texts
	}
	return out
}

// S is one run of a scenario: the calls go to the current implementation and are recorded.
type S struct {
	t      *testing.T
	mode   string
	order  []*impl
	cur    int
	jdbc   string
	base   string
	now    time.Time
	client *http.Client
	log    []Exchange
	// Value is the known difference's value or control (empty otherwise).
	Value   string
	connect func() *pgx.Conn
	h       *harness
	// goldens are the web contract goldens this run wrote (g4p4_test.go), in order.
	goldens []string
	// retries are the retry waits the drains wrote and checkRetries checked (worker_test.go), by delivery_outbox id.
	retries map[int64]time.Time
	// forwardedFor, when set, is the X-Forwarded-For of every request that sends none (ForwardedFor).
	forwardedFor string
	// journal is the run's revocation journal directory (REVOCATION_JOURNAL_DIR of both servers).
	journal string
	// summaries are the tables whose final rows depend on which request of a race won, each with the query that stands
	// in for its rows in the final dump (race_test.go Summarize).
	summaries map[string]summary
}

// ForwardedFor sends address as X-Forwarded-For on every later request that sends none ("" stops), as Caddy does in
// production: for the scenarios whose rows keep the client's address reference. Without the header the Kotlin server reads
// the peer's host name ("localhost") and Go its IP (README known difference 2).
func (s *S) ForwardedFor(address string) { s.forwardedFor = address }

// Stored is one text value the run's database holds now (query with $1… args), "<null>" for NULL, "<no row>" without a
// row: for the scenarios that assert what a server kept, which the comparison alone cannot (both modes may start on the
// same server).
func (s *S) Stored(query string, args ...any) string {
	s.t.Helper()
	conn := s.connect()
	defer conn.Close(context.Background())
	var v *string
	if err := conn.QueryRow(context.Background(), query, args...).Scan(&v); errors.Is(err, pgx.ErrNoRows) {
		return "<no row>"
	} else if err != nil {
		s.t.Fatalf("%s: %v", query, err)
	}
	if v == nil {
		return "<null>"
	}
	return *v
}

func (s *S) current() *impl { return s.order[s.cur] }

// Exec changes the run's database directly ($1… args): for state no G3 route reaches (a plan change, another
// implementation's sealed receipt). The same statement runs in every mode, so the comparison still holds.
func (s *S) Exec(query string, args ...any) {
	s.t.Helper()
	conn := s.connect()
	defer conn.Close(context.Background())
	if _, err := conn.Exec(context.Background(), query, args...); err != nil {
		s.t.Fatalf("%s: %v", query, err)
	}
}

// other is the implementation that is not serving now (the current one again without Kotlin).
func (s *S) other() *impl {
	if s.h.kotlin == nil {
		return s.h.golang
	}
	if s.current() == s.h.kotlin {
		return s.h.golang
	}
	return s.h.kotlin
}

// sealed is a receipt body as an implementation seals it (POST /_test/seal-receipt).
type sealed struct {
	NeedsSeal bool   `json:"needsSeal"`
	Sealed    string `json:"sealed"`
}

func (i *impl) seal(t *testing.T, userID, idemKey, body string) sealed {
	t.Helper()
	var out sealed
	if err := json.Unmarshal(i.call(t, "/_test/seal-receipt", map[string]string{"userId": userID, "idemKey": idemKey, "body": body}), &out); err != nil {
		t.Fatal(err)
	}
	return out
}

// Switch hands the database to the next implementation of the mode (or restarts the same one): a fresh server, as after
// a deploy or a rollback, with in-memory state (rate-limit buckets) gone.
func (s *S) Switch() {
	s.current().call(s.t, "/_test/stop", map[string]string{})
	if s.cur+1 < len(s.order) {
		s.cur++
	}
	s.base = s.current().reset(s.t, s.jdbc, s.now, s.journal)
}

// Advance moves the clock of the current implementation.
func (s *S) Advance(d time.Duration) {
	s.now = s.now.Add(d)
	s.current().call(s.t, "/_test/clock", map[string]string{"now": instant(s.now)})
}

// Now is the scenario's clock.
func (s *S) Now() time.Time { return s.now }

// Req is one request; headers are sent in order.
type Req struct {
	Method  string
	Path    string // under /api/v1 unless it starts with /api/
	Body    string
	Headers [][2]string
	// Logged, when set, is recorded instead of Headers: for a header made from a random value in a form the normalizer
	// cannot name (a percent-encoded session token), described in words instead.
	Logged [][2]string
}

// Resp is an answer.
type Resp struct {
	Status int
	Body   string
	Header http.Header
}

// Field is a string member of a JSON answer ("session.sessionToken"); empty when absent.
func (r Resp) Field(path string) string {
	var v any
	if json.Unmarshal([]byte(r.Body), &v) != nil {
		return ""
	}
	for _, p := range strings.Split(path, ".") {
		m, ok := v.(map[string]any)
		if !ok {
			return ""
		}
		v = m[p]
	}
	s, _ := v.(string)
	return s
}

// Cookie is the value of the named cookie the answer set.
func (r Resp) Cookie(name string) string {
	for _, c := range (&http.Response{Header: r.Header}).Cookies() {
		if c.Name == name {
			return c.Value
		}
	}
	return ""
}

var transport = map[string]bool{"date": true, "content-length": true, "connection": true, "transfer-encoding": true, "keep-alive": true}

// Do sends r and records it under label; want is the status the scenario expects (a run is meaningless otherwise: both
// implementations failing alike would still compare equal).
func (s *S) Do(label string, want int, r Req) Resp {
	s.t.Helper()
	e, resp, err := s.exchange(label, r)
	if err != nil {
		s.t.Fatalf("%s/%s %s: %v", s.mode, s.current().name, label, err)
	}
	return s.record(e, resp, want)
}

// Async sends r now and records it when the returned function is called (a long-poll another request answers): the
// exchange takes its place in the transcript at the call, so every mode's transcript keeps one order.
func (s *S) Async(label string, want int, r Req) func() Resp {
	type result struct {
		e    Exchange
		resp Resp
		err  error
	}
	done := make(chan result, 1)
	go func() {
		e, resp, err := s.exchange(label, r)
		done <- result{e, resp, err}
	}()
	return func() Resp {
		s.t.Helper()
		res := <-done
		if res.err != nil {
			s.t.Fatalf("%s/%s %s: %v", s.mode, s.current().name, label, res.err)
		}
		return s.record(res.e, res.resp, want)
	}
}

func (s *S) record(e Exchange, resp Resp, want int) Resp {
	s.t.Helper()
	s.log = append(s.log, e)
	if want != 0 && resp.Status != want {
		s.t.Errorf("%s/%s %s: status %d, want %d: %s", s.mode, s.current().name, e.Label, resp.Status, want, resp.Body)
	}
	return resp
}

// exchange sends r to the current implementation; it touches nothing of s but reads, so Async may run it aside.
func (s *S) exchange(label string, r Req) (Exchange, Resp, error) {
	path := r.Path
	if !strings.HasPrefix(path, "/api/") {
		path = "/api/v1" + path
	}
	var body io.Reader
	if r.Body != "" {
		body = strings.NewReader(r.Body)
	}
	req, err := http.NewRequest(r.Method, s.base+path, body)
	if err != nil {
		return Exchange{}, Resp{}, err
	}
	if r.Body != "" {
		req.Header.Set("Content-Type", "application/json")
	}
	headers := r.Headers
	if s.forwardedFor != "" && !slices.ContainsFunc(headers, func(h [2]string) bool { return strings.EqualFold(h[0], "X-Forwarded-For") }) {
		headers = append(slices.Clone(headers), H("X-Forwarded-For", s.forwardedFor))
	}
	for _, h := range headers {
		req.Header.Add(h[0], h[1])
	}
	resp, err := s.client.Do(req)
	if err != nil {
		return Exchange{}, Resp{}, err
	}
	defer resp.Body.Close()
	b, _ := io.ReadAll(resp.Body)
	var hdr [][2]string
	names := make([]string, 0, len(resp.Header))
	for k := range resp.Header {
		names = append(names, k)
	}
	sort.Strings(names)
	for _, k := range names {
		if transport[strings.ToLower(k)] {
			continue
		}
		for _, v := range resp.Header[k] {
			hdr = append(hdr, [2]string{strings.ToLower(k), v})
		}
	}
	logged := headers
	if r.Logged != nil {
		logged = r.Logged
	}
	return Exchange{Label: label, Method: r.Method, Path: path, ReqHeaders: logged, ReqBody: r.Body, Status: resp.StatusCode,
		RespHeader: hdr, RespBody: string(b)}, Resp{Status: resp.StatusCode, Body: string(b), Header: resp.Header}, nil
}

// PairingDraws scripts the next draws of the current implementation's pairing codes (POST /_test/pairing-draws), each one
// SecureRandom.next(31): the same script makes the same codes and choices on both.
func (s *S) PairingDraws(draws ...int32) {
	s.t.Helper()
	s.current().call(s.t, "/_test/pairing-draws", map[string][]int32{"draws": draws})
}

// Refuse is Do for a refusal: the answer must be status with the error code (the Kotlin server's, by hand), so a run
// checks the code even where both modes run the same implementation.
func (s *S) Refuse(label string, status int, code string, r Req) Resp {
	s.t.Helper()
	resp := s.Do(label, status, r)
	if got := resp.Field("code"); got != code {
		s.t.Errorf("%s/%s %s: code %q, want %q: %s", s.mode, s.current().name, label, got, code, resp.Body)
	}
	return resp
}

// H is a header.
func H(name, value string) [2]string { return [2]string{name, value} }

// TestShardsCoverScenarios: the scenario names are unique, each pinned name is a scenario, and two shards split the list
// with nothing left out or run twice.
func TestShardsCoverScenarios(t *testing.T) {
	seen := map[string]bool{}
	names := make([]string, len(scenarios))
	for i, sc := range scenarios {
		if seen[sc.name] {
			t.Errorf("scenario %s twice", sc.name)
		}
		seen[sc.name] = true
		names[i] = sc.name
	}
	for name := range shardPinned {
		if !seen[name] {
			t.Errorf("pinned %s is no scenario", name)
		}
	}
	one, two := Shard{1, 2}.Assign(names), Shard{2, 2}.Assign(names)
	if !slices.Equal(one, two) {
		t.Fatal("the assignment depends on the shard asking")
	}
	count := map[int]int{}
	for _, s := range one {
		count[s]++
	}
	if count[1]+count[2] != len(names) || count[1] == 0 || count[2] == 0 {
		t.Errorf("shards %v of %d", count, len(names))
	}
}
