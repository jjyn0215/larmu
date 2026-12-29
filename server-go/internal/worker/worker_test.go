package worker

import (
	"bytes"
	"context"
	"crypto/rand"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strconv"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"

	"larmu.app/server/internal/auth"
	"larmu.app/server/internal/clock"
	"larmu.app/server/internal/config"
	"larmu.app/server/internal/db"
	"larmu.app/server/internal/domain"
	"larmu.app/server/internal/push"
	"larmu.app/server/internal/server"
	"larmu.app/server/internal/service"
	"larmu.app/server/internal/store"
	"larmu.app/server/internal/testdb"
)

// TestBackoff is Worker.kt backoff: the cap 2 s·2ⁿ⁻¹ (n clamped to 0..12) up to 10 minutes, its lower half fixed and a draw
// of [0, cap/2] on top (Random.nextLong(cap/2 + 1)).
func TestBackoff(t *testing.T) {
	var asked []int64
	most := New(&service.App{Cfg: &config.Config{PollInterval: time.Second}}, nil, nil,
		Options{Jitter: func(n int64) int64 { asked = append(asked, n); return n }})
	least := New(&service.App{Cfg: &config.Config{PollInterval: time.Second}}, nil, nil, Options{Jitter: func(int64) int64 { return 0 }})
	for _, c := range []struct {
		attempt   int
		low, high time.Duration
	}{
		{0, time.Second, 2 * time.Second},
		{1, time.Second, 2 * time.Second},
		{2, 2 * time.Second, 4 * time.Second},
		{9, 256 * time.Second, 512 * time.Second},
		{10, 5 * time.Minute, 10 * time.Minute},
		{13, 5 * time.Minute, 10 * time.Minute},
		{100, 5 * time.Minute, 10 * time.Minute},
	} {
		if got := least.Backoff(c.attempt); got != c.low {
			t.Errorf("Backoff(%d) with no jitter = %v, want %v", c.attempt, got, c.low)
		}
		if got := most.Backoff(c.attempt); got != c.high {
			t.Errorf("Backoff(%d) with the most jitter = %v, want %v", c.attempt, got, c.high)
		}
	}
	if asked[0] != 1_000 || asked[len(asked)-1] != 300_000 {
		t.Errorf("the jitter was asked for %v", asked)
	}
	random := New(&service.App{Cfg: &config.Config{PollInterval: time.Second}}, nil, nil, Options{})
	for range 2000 {
		if d := random.Backoff(1); d < time.Second || d > 2*time.Second || d%time.Millisecond != 0 {
			t.Fatalf("Backoff(1) = %v", d)
		}
	}
}

// rig is one database with the API in front of it, on a fixed clock: alice's phone (with an address) receives what her
// other installation writes.
type rig struct {
	t      *testing.T
	app    *service.App
	clk    *clock.Fixed
	conn   *pgx.Conn
	api    *httptest.Server
	phone  uuid.UUID
	writer string
	logs   *lockedWriter
	n      int
}

const address = "push-token-alice-000001"

func newRig(t *testing.T) *rig {
	t.Helper()
	pg := testdb.Postgres(t)
	jdbcURL, name := pg.NewDatabase(t)
	pg.ApplySQL(t, name)
	master := make([]byte, 32)
	if _, err := rand.Read(master); err != nil {
		t.Fatal(err)
	}
	env := map[string]string{"JDBC_URL": jdbcURL, "DB_USER": pg.User(), "DB_PASSWORD": pg.Password(), "WORKER_ENABLED": "false",
		"APP_MASTER_KEY": base64.StdEncoding.EncodeToString(master), "DEPLOY_ENV": "dev", "AUTH_VERIFIER": "dev-insecure",
		"PUSH_SENDER": "disabled"}
	cfg, _, err := config.FromLookup(func(k string) string { return env[k] })
	if err != nil {
		t.Fatal(err)
	}
	pool, err := db.Open(context.Background(), cfg.JDBCURL, cfg.DBUser, cfg.DBPassword(), 8)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(pool.Close)
	logs := &lockedWriter{w: &bytes.Buffer{}}
	log := slog.New(slog.NewTextHandler(io.Discard, nil))
	clk := clock.NewFixed(time.Date(2026, 12, 22, 0, 0, 0, 0, time.UTC))
	app := service.NewApp(cfg, pool, clk, auth.DevInsecure{Now: clk.Now}, log)
	api := httptest.NewServer(server.Handler(server.Deps{Log: log, PingDB: func(context.Context) error { return nil }, App: app}))
	t.Cleanup(api.Close)
	r := &rig{t: t, app: app, clk: clk, conn: pg.Connect(t, name), api: api, logs: logs}

	r.call("POST", "/account/enroll", `{"idToken":"dev:alice","termsVersion":"terms-2026-10","privacyVersion":"privacy-2026-10",`+
		`"displayName":"Alice","uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul"}`, "", 200)
	var phone, writer struct {
		Session struct{ SessionToken string } `json:"session"`
		Device  struct{ DeviceID string }     `json:"device"`
	}
	r.decode(r.call("POST", "/devices", `{"idToken":"dev:alice","installationId":"inst-alice-01","platform":"ANDROID",`+
		`"planAlgorithmVersion":1,"schemaVersion":1,"alarmEnabled":true,"pushToken":"`+address+`"}`, "", 201), &phone)
	r.decode(r.call("POST", "/devices", `{"idToken":"dev:alice","installationId":"inst-alice-09","platform":"ANDROID",`+
		`"planAlgorithmVersion":1,"schemaVersion":1,"alarmEnabled":false}`, "", 201), &writer)
	r.phone, r.writer = uuid.MustParse(phone.Device.DeviceID), writer.Session.SessionToken
	return r
}

func (r *rig) call(method, path, body, token string, want int) string {
	r.t.Helper()
	req, _ := http.NewRequest(method, r.api.URL+"/api/v1"+path, strings.NewReader(body))
	req.Header.Set("Content-Type", "application/json")
	if token != "" {
		req.Header.Set("Authorization", "Bearer "+token)
		r.n++
		req.Header.Set("Idempotency-Key", fmt.Sprintf("worker-key-%04d", r.n))
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		r.t.Fatal(err)
	}
	defer resp.Body.Close()
	b, _ := io.ReadAll(resp.Body)
	if resp.StatusCode != want {
		r.t.Fatalf("%s %s: %d %s", method, path, resp.StatusCode, b)
	}
	return string(b)
}

func (r *rig) decode(body string, into any) {
	r.t.Helper()
	if err := json.Unmarshal([]byte(body), into); err != nil {
		r.t.Fatal(err)
	}
}

// queue has the writer create n alarms: one row each for the phone, in id order; it returns their event_seq.
func (r *rig) queue(n int) []int64 {
	r.t.Helper()
	for i := range n {
		r.call("POST", "/alarms", `{"scope":"PERSONAL","title":"Alarm `+string(rune('A'+i))+`","schedule":{"localTime":"07:30",`+
			`"weekdays":127,"zoneId":"Asia/Seoul","startDate":"2026-12-22"}}`, r.writer, 201)
	}
	var seqs []int64
	rows, err := r.conn.Query(context.Background(), `SELECT event_seq FROM delivery_outbox ORDER BY id`)
	if err != nil {
		r.t.Fatal(err)
	}
	for rows.Next() {
		var s int64
		if err := rows.Scan(&s); err != nil {
			r.t.Fatal(err)
		}
		seqs = append(seqs, s)
	}
	if rows.Err() != nil || len(seqs) != n {
		r.t.Fatalf("queued %d rows (%v), want %d", len(seqs), rows.Err(), n)
	}
	return seqs
}

func (r *rig) exec(sql string, args ...any) {
	r.t.Helper()
	if _, err := r.conn.Exec(context.Background(), sql, args...); err != nil {
		r.t.Fatal(err)
	}
}

// rows is every delivery_outbox row as "status[:error_code]/attempt[ owner]", in id order.
func (r *rig) rows() string {
	r.t.Helper()
	var s string
	if err := r.conn.QueryRow(context.Background(), `SELECT COALESCE(string_agg(status || COALESCE(':' || error_code, '') || '/' || attempt
		|| COALESCE(' ' || lease_owner, ''), ' ' ORDER BY id), '') FROM delivery_outbox`).Scan(&s); err != nil {
		r.t.Fatal(err)
	}
	return s
}

func (r *rig) worker(sender push.Sender, opt Options) *Worker {
	if opt.Jitter == nil {
		opt.Jitter = func(int64) int64 { return 0 }
	}
	return New(r.app, sender, slog.New(slog.NewTextHandler(r.logs, nil)), opt)
}

// lockedWriter serializes a log buffer that Run writes from its goroutine.
type lockedWriter struct {
	mu sync.Mutex
	w  *bytes.Buffer
}

func (l *lockedWriter) Write(p []byte) (int, error) {
	l.mu.Lock()
	defer l.mu.Unlock()
	return l.w.Write(p)
}

func (l *lockedWriter) String() string {
	l.mu.Lock()
	defer l.mu.Unlock()
	return l.w.String()
}

// recorder records each message's eventSeq; send, if set, decides the result.
type recorder struct {
	mu   sync.Mutex
	seqs []string
	send func(ctx context.Context, m push.Message) push.Result
}

func (s *recorder) Send(ctx context.Context, m push.Message) push.Result {
	s.mu.Lock()
	s.seqs = append(s.seqs, m.Data["eventSeq"])
	send := s.send
	s.mu.Unlock()
	if send != nil {
		return send(ctx, m)
	}
	return push.Result{Outcome: push.Sent}
}

func (s *recorder) sent() string {
	s.mu.Lock()
	defer s.mu.Unlock()
	return strings.Join(s.seqs, " ")
}

func seqText(seqs ...int64) string {
	out := make([]string, len(seqs))
	for i, s := range seqs {
		out[i] = strconv.FormatInt(s, 10)
	}
	return strings.Join(out, " ")
}

// TestClaimOrder: HIGH rows first, then the earliest due, then the oldest (the claim's ORDER BY), each started in that
// order; a finished row keeps no lease and its payload size.
func TestClaimOrder(t *testing.T) {
	r := newRig(t)
	seqs := r.queue(4)
	r.exec(`UPDATE delivery_outbox SET priority = 'HIGH' WHERE event_seq = $1`, seqs[2])
	r.exec(`UPDATE delivery_outbox SET next_attempt_at = next_attempt_at - interval '1 second' WHERE event_seq = $1`, seqs[3])
	sent := &recorder{}
	w := r.worker(sent, Options{Parallelism: 1})
	if n, err := w.Drain(context.Background()); err != nil || n != 4 {
		t.Fatalf("Drain = %d, %v", n, err)
	}
	if got, want := sent.sent(), seqText(seqs[2], seqs[3], seqs[0], seqs[1]); got != want {
		t.Errorf("sent %q, want %q", got, want)
	}
	if got := r.rows(); got != "sent/1 sent/1 sent/1 sent/1" {
		t.Errorf("rows %q", got)
	}
	var unsized int
	if err := r.conn.QueryRow(context.Background(), `SELECT count(*) FROM delivery_outbox WHERE payload_bytes IS NULL OR lease_until IS NOT NULL
		OR sent_at IS NULL`).Scan(&unsized); err != nil || unsized != 0 {
		t.Errorf("%d rows without a size, with a lease or without sent_at (%v)", unsized, err)
	}
	if got := w.Metrics.String(); !strings.HasPrefix(got, "claimed=4 sent=4 retried=0 dead=0 hint=0") {
		t.Errorf("metrics %s", got)
	}
	if n, err := w.Drain(context.Background()); err != nil || n != 0 {
		t.Errorf("a second Drain = %d, %v", n, err)
	}
}

// TestParallelism: at most Parallelism sends at once.
func TestParallelism(t *testing.T) {
	r := newRig(t)
	r.queue(5)
	var mu sync.Mutex
	inFlight, most := 0, 0
	sent := &recorder{send: func(ctx context.Context, m push.Message) push.Result {
		mu.Lock()
		inFlight++
		most = max(most, inFlight)
		mu.Unlock()
		time.Sleep(50 * time.Millisecond)
		mu.Lock()
		inFlight--
		mu.Unlock()
		return push.Result{Outcome: push.Sent}
	}}
	if _, err := r.worker(sent, Options{Parallelism: 2}).Drain(context.Background()); err != nil {
		t.Fatal(err)
	}
	if most != 2 {
		t.Errorf("%d sends at once, want 2", most)
	}
	if got := r.rows(); got != "sent/1 sent/1 sent/1 sent/1 sent/1" {
		t.Errorf("rows %q", got)
	}
}

// TestSendTimeout: a send that has not ended within SendTimeout is Retry TIMEOUT (withTimeoutOrNull), waiting its backoff.
func TestSendTimeout(t *testing.T) {
	r := newRig(t)
	r.queue(1)
	sent := &recorder{send: func(ctx context.Context, m push.Message) push.Result {
		<-ctx.Done()
		return push.Result{Outcome: push.Sent} // too late: the timeout decides
	}}
	if _, err := r.worker(sent, Options{SendTimeout: 50 * time.Millisecond}).Drain(context.Background()); err != nil {
		t.Fatal(err)
	}
	if got := r.rows(); got != "retry:TIMEOUT/1" {
		t.Errorf("rows %q", got)
	}
	var wait time.Duration
	if err := r.conn.QueryRow(context.Background(), `SELECT next_attempt_at - created_at FROM delivery_outbox`).Scan(&wait); err != nil || wait != time.Second {
		t.Errorf("the retry waits %v (%v), want 1s", wait, err)
	}
}

// TestLostLease: a row whose lease another worker took over while this one sent is left to it: finish and retry are
// conditional on the lease owner.
func TestLostLease(t *testing.T) {
	r := newRig(t)
	r.queue(2)
	started, release := make(chan struct{}, 2), make(chan push.Result)
	sent := &recorder{send: func(ctx context.Context, m push.Message) push.Result {
		started <- struct{}{}
		return <-release
	}}
	w := r.worker(sent, Options{Parallelism: 2})
	done := make(chan error, 1)
	go func() { _, err := w.Drain(context.Background()); done <- err }()
	<-started
	<-started
	r.exec(`UPDATE delivery_outbox SET lease_owner = 'w-other'`)
	release <- push.Result{Outcome: push.Sent}
	release <- push.Result{Outcome: push.Retry, Code: "UNAVAILABLE"}
	if err := <-done; err != nil {
		t.Fatal(err)
	}
	if got := r.rows(); got != "leased/1 w-other leased/1 w-other" {
		t.Errorf("rows %q", got)
	}
	if w.Metrics.Sent.Load() != 0 || w.Metrics.Dead.Load() != 0 {
		t.Errorf("metrics %s", w.Metrics.String())
	}
}

// TestCancelledPass: a pass stopped while sending leaves the row leased (no finish); once the lease lapses another worker
// takes it over and counts the attempt.
func TestCancelledPass(t *testing.T) {
	r := newRig(t)
	r.queue(1)
	started := make(chan struct{})
	sent := &recorder{send: func(ctx context.Context, m push.Message) push.Result {
		close(started)
		<-ctx.Done()
		return push.Result{Outcome: push.Retry, Code: "IO"}
	}}
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan error, 1)
	w := r.worker(sent, Options{})
	go func() { _, err := w.Drain(ctx); done <- err }()
	<-started
	cancel()
	if err := <-done; !errors.Is(err, context.Canceled) {
		t.Fatalf("Drain = %v", err)
	}
	if got := r.rows(); got != "leased/1 "+w.id {
		t.Errorf("rows %q", got)
	}
	other := r.worker(&recorder{}, Options{})
	if n, _ := other.Drain(context.Background()); n != 0 {
		t.Errorf("a held lease was claimed")
	}
	r.clk.Advance(30*time.Second + time.Millisecond)
	if n, err := other.Drain(context.Background()); err != nil || n != 1 {
		t.Fatalf("Drain after the lease = %d, %v", n, err)
	}
	if got := r.rows(); got != "sent/2" {
		t.Errorf("rows %q", got)
	}
}

// TestFailedBatch: a row the worker cannot read (an unknown event type: MessageType.valueOf) fails the pass; the rows after
// it in the batch are not started and keep their lease; Run logs the failure, waits a second and goes on waiting for the
// next wake or poll.
func TestFailedBatch(t *testing.T) {
	r := newRig(t)
	seqs := r.queue(3)
	r.exec(`UPDATE sync_events SET type = 'BOGUS' WHERE event_seq = $1`, seqs[1])
	sent := &recorder{}
	w := r.worker(sent, Options{Parallelism: 1, PollInterval: time.Hour})
	if _, err := w.Drain(context.Background()); err == nil || !strings.Contains(err.Error(), "BOGUS") {
		t.Fatalf("Drain = %v", err)
	}
	if got, want := sent.sent(), seqText(seqs[0]); got != want {
		t.Errorf("sent %q, want %q", got, want)
	}
	if got := r.rows(); got != "sent/1 leased/1 "+w.id+" leased/1 "+w.id {
		t.Errorf("rows %q", got)
	}

	r.clk.Advance(31 * time.Second)
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	go w.Run(ctx)
	w.Wake()
	eventually(t, "the failure logged", func() bool { return strings.Contains(r.logs.String(), "delivery pass failed") })
	r.exec(`UPDATE sync_events SET type = 'ALARM_UPSERT' WHERE event_seq = $1`, seqs[1])
	r.clk.Advance(31 * time.Second) // the lease the failed pass left
	w.Wake()
	eventually(t, "the next pass", func() bool { return r.rows() == "sent/1 sent/3 sent/3" })
}

func eventually(t *testing.T, what string, ok func() bool) {
	t.Helper()
	for deadline := time.Now().Add(10 * time.Second); !ok(); time.Sleep(20 * time.Millisecond) {
		if time.Now().After(deadline) {
			t.Fatalf("%s: not within 10 s", what)
		}
	}
}

// TestRunWakesAndPolls: Run passes on a wake at once, and without one after the poll interval.
func TestRunWakesAndPolls(t *testing.T) {
	r := newRig(t)
	r.queue(1)
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	woken := r.worker(&recorder{}, Options{PollInterval: time.Hour})
	go woken.Run(ctx)
	woken.Wake()
	woken.Wake() // conflates
	eventually(t, "the woken pass", func() bool { return r.rows() == "sent/1" })

	r.call("POST", "/alarms", `{"scope":"PERSONAL","title":"Polled","schedule":{"localTime":"07:30","weekdays":127,"zoneId":"Asia/Seoul",`+
		`"startDate":"2026-12-22"}}`, r.writer, 201)
	polled := r.worker(&recorder{}, Options{PollInterval: 100 * time.Millisecond})
	go polled.Run(ctx)
	eventually(t, "the polled pass", func() bool { return r.rows() == "sent/1 sent/1" })
	if polled.Metrics.Sent.Load() != 1 {
		t.Errorf("the polling worker sent %d", polled.Metrics.Sent.Load())
	}
}

// TestPrepareDrops: the re-authorization's drops parity cannot reach: an event gone from the log (the outbox row cascades
// with it there), an account no longer active, an address that does not decrypt.
func TestPrepareDrops(t *testing.T) {
	r := newRig(t)
	seqs := r.queue(1)
	var item store.ClaimOutboxRow
	if err := r.conn.QueryRow(context.Background(), `SELECT id, event_id, user_id, event_seq, device_id, priority, session_epoch, attempt, expires_at
		FROM delivery_outbox`).Scan(&item.ID, &item.EventID, &item.UserID, &item.EventSeq, &item.DeviceID, &item.Priority, &item.SessionEpoch,
		&item.Attempt, &item.ExpiresAt); err != nil {
		t.Fatal(err)
	}
	drop := func(label string, it store.ClaimOutboxRow, want string) {
		t.Helper()
		d, err := r.app.PrepareDelivery(context.Background(), it, r.app.Now())
		if err != nil || d.Drop != want {
			t.Errorf("%s: drop %q (%v), want %q", label, d.Drop, err, want)
		}
	}
	drop("the row as queued", item, "")
	gone := item
	gone.EventSeq = seqs[0] + 100
	drop("an event gone", gone, "EVENT_GONE")
	device := item
	device.DeviceID = uuid.New()
	drop("a device gone", device, "NOT_ROUTABLE")

	r.exec(`UPDATE users SET deletion_status = 'PENDING' WHERE id = $1`, item.UserID)
	drop("an account being deleted", item, "ACCOUNT_INACTIVE")
	r.exec(`UPDATE users SET deletion_status = 'ACTIVE' WHERE id = $1`, item.UserID)

	r.exec(`UPDATE devices SET push_token_cipher = '\x00'::bytea WHERE id = $1`, r.phone)
	drop("an address that does not decrypt", item, "TOKEN_UNREADABLE")
}

// TestOversizedPayloadIsSentAsHint is DeliveryWorkerTest.oversizedPayloadDowngradesToFetchHint: a message whose data would
// exceed FCM's budget (a REMOTE_EFFECT_REVOKED of 80 effects) is sent as a NORMAL SYNC_FETCH_HINT within the budget, and the
// row says so (downgraded, error_code HINT).
func TestOversizedPayloadIsSentAsHint(t *testing.T) {
	r := newRig(t)
	r.queue(1)
	ids := make([]string, 80)
	for i := range ids {
		ids[i] = uuid.NewString()
	}
	body := domain.EncodeBody(domain.RemoteEffectRevoked{OccurrenceID: uuid.NewString(), EffectIDs: ids})
	r.exec(`UPDATE sync_events SET type = 'REMOTE_EFFECT_REVOKED', channel = 'STATE', payload = $1`, string(body))
	var got []push.Message
	var mu sync.Mutex
	sent := &recorder{send: func(ctx context.Context, m push.Message) push.Result {
		mu.Lock()
		got = append(got, m)
		mu.Unlock()
		return push.Result{Outcome: push.Sent}
	}}
	if n, err := r.worker(sent, Options{}).Drain(context.Background()); err != nil || n != 1 {
		t.Fatalf("Drain = %d, %v", n, err)
	}
	if len(got) != 1 {
		t.Fatalf("%d messages", len(got))
	}
	m := got[0]
	if m.Data["type"] != string(domain.MsgSyncFetchHint) || m.Priority != domain.PriorityNormal || !domain.FitsFCM(m.Data) {
		t.Errorf("sent %s %s, %d bytes", m.Data["type"], m.Priority, domain.FCMSize(m.Data))
	}
	var downgraded bool
	var code *string
	if err := r.conn.QueryRow(context.Background(), `SELECT downgraded, error_code FROM delivery_outbox`).Scan(&downgraded, &code); err != nil ||
		!downgraded || code == nil || *code != "HINT" {
		t.Errorf("the row: downgraded %v, error_code %v (%v)", downgraded, code, err)
	}
}

// TestConcurrentClaimsAreDisjoint is DeliveryWorkerTest.crashedClaim's concurrent part: two workers draining the same queue
// at once claim disjoint rows (FOR UPDATE SKIP LOCKED), so each row is sent exactly once.
func TestConcurrentClaimsAreDisjoint(t *testing.T) {
	r := newRig(t)
	seqs := r.queue(12)
	// Each pass's first send waits until the other's has started too: both hold claims at once.
	var both sync.WaitGroup
	both.Add(2)
	met := make(chan struct{})
	go func() { both.Wait(); close(met) }()
	slow := func() *recorder {
		var once sync.Once
		return &recorder{send: func(ctx context.Context, m push.Message) push.Result {
			once.Do(func() {
				both.Done()
				select {
				case <-met:
				case <-time.After(5 * time.Second):
					t.Error("the other pass never sent while this one held its claim")
				}
			})
			return push.Result{Outcome: push.Sent}
		}}
	}
	one, two := slow(), slow()
	opt := Options{Parallelism: 2, BatchSize: 3}
	var wg sync.WaitGroup
	errs := make([]error, 2)
	for i, s := range []*recorder{one, two} {
		wg.Add(1)
		go func() {
			defer wg.Done()
			_, errs[i] = r.worker(s, opt).Drain(context.Background())
		}()
	}
	wg.Wait()
	if errs[0] != nil || errs[1] != nil {
		t.Fatal(errs)
	}
	seen := map[string]int{}
	for _, s := range []*recorder{one, two} {
		for _, seq := range strings.Fields(s.sent()) {
			seen[seq]++
		}
	}
	for _, seq := range seqs {
		if n := seen[strconv.FormatInt(seq, 10)]; n != 1 {
			t.Errorf("event %d sent %d times", seq, n)
		}
	}
	if got := r.rows(); strings.Count(got, "sent/1") != 12 {
		t.Errorf("rows %q", got)
	}
}
