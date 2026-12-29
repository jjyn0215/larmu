//go:build testhooks

// The parity harness's build (server-go/parity, docs/server-go-plan.md 3.2): with TEST_HOOKS=1 the process serves only a
// control port on 127.0.0.1, and every POST /_test/reset starts a fresh API server, on its own port, over the database it
// names, with a clock the harness sets. The Kotlin side is server/src/test/kotlin/app/larmu/server/ParityServer.kt, with
// the same routes and answers. Never in the production binary (hooks_off.go), and refused with DEPLOY_ENV=production.
package main

import (
	"context"
	"encoding/binary"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"net"
	"net/http"
	"os"
	"strings"
	"sync"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5/pgxpool"

	"larmu.app/server/internal/auth"
	"larmu.app/server/internal/clock"
	"larmu.app/server/internal/config"
	"larmu.app/server/internal/crypto"
	"larmu.app/server/internal/db"
	"larmu.app/server/internal/domain"
	"larmu.app/server/internal/hub"
	"larmu.app/server/internal/push"
	"larmu.app/server/internal/server"
	"larmu.app/server/internal/service"
	"larmu.app/server/internal/worker"
)

func testHooks(getenv func(string) string) func(context.Context, *slog.Logger, *config.Config) error {
	if getenv("TEST_HOOKS") != "1" {
		return nil
	}
	addrFile := getenv("TEST_HOOKS_ADDR_FILE")
	return func(ctx context.Context, log *slog.Logger, cfg *config.Config) error {
		if cfg.IsProduction() {
			return errors.New("TEST_HOOKS: refused with DEPLOY_ENV=production")
		}
		if addrFile == "" {
			return errors.New("TEST_HOOKS_ADDR_FILE is required with TEST_HOOKS=1")
		}
		h := &hooks{cfg: cfg, log: log, clock: clock.NewFixed(time.Unix(0, 0))}
		mux := http.NewServeMux()
		mux.HandleFunc("POST /_test/reset", h.reset)
		mux.HandleFunc("POST /_test/clock", h.setClock)
		mux.HandleFunc("POST /_test/stop", h.stopHandler)
		mux.HandleFunc("POST /_test/plaintexts", h.plaintexts)
		mux.HandleFunc("POST /_test/seal-receipt", h.sealReceipt)
		mux.HandleFunc("POST /_test/listener", h.setListener)
		mux.HandleFunc("POST /_test/worker", h.drainWorker)
		mux.HandleFunc("POST /_test/pushes", h.pushes)
		mux.HandleFunc("POST /_test/push-results", h.pushResults)
		mux.HandleFunc("POST /_test/fcm", h.useFCM)
		mux.HandleFunc("POST /_test/fcm-requests", h.fakeRequests)
		mux.HandleFunc("POST /_test/pairing-draws", h.pairingDraws)
		mux.HandleFunc("POST /_test/rights-jobs", h.rightsJobs)
		mux.HandleFunc("POST /_test/housekeeping", h.housekeep)
		mux.HandleFunc("POST /_test/command", h.command)
		mux.HandleFunc("POST /_test/auth-admin", h.useAuthAdmin)
		mux.HandleFunc("POST /_test/auth-admin-requests", h.authAdminRequests)
		ln, err := net.Listen("tcp", "127.0.0.1:0")
		if err != nil {
			return err
		}
		tmp := addrFile + ".tmp"
		if err := os.WriteFile(tmp, []byte(ln.Addr().String()), 0o600); err != nil {
			return err
		}
		if err := os.Rename(tmp, addrFile); err != nil {
			return err
		}
		log.Warn("TEST_HOOKS: parity control port", "address", ln.Addr().String())
		srv := &http.Server{Handler: mux, ReadHeaderTimeout: 10 * time.Second}
		go func() { <-ctx.Done(); h.stop(); _ = srv.Close() }()
		if err := srv.Serve(ln); !errors.Is(err, http.ErrServerClosed) {
			return err
		}
		return nil
	}
}

type hooks struct {
	cfg   *config.Config
	log   *slog.Logger
	clock *clock.Fixed

	mu       sync.Mutex
	srv      *http.Server
	pool     *pgxpool.Pool
	listener *hub.Listener
	unlisten context.CancelFunc
	worker   *worker.Worker
	app      *service.App
	sent     *pushRecorder
	fcm      *fakeGoogle
	// admin is the app's AuthAdmin: Noop until POST /_test/auth-admin puts the production one over identity in front.
	admin    *forwardingAdmin
	identity *fakeGoogle
	// draws are the pairing codes' scripted draws (POST /_test/pairing-draws), taken in order.
	draws []int32
	// housekeeping is this server's Housekeeping (a reset is a process start: the legacy receipt seal runs again).
	housekeeping *service.Housekeeping
}

type resetRequest struct {
	JDBCURL string `json:"jdbcUrl"`
	Now     string `json:"now"`
	// JournalDir is REVOCATION_JOURNAL_DIR for this server ("" none): the harness gives one directory per run, kept across
	// a switch, as the production volume is across a rollback.
	JournalDir string `json:"journalDir"`
}

func (h *hooks) reset(w http.ResponseWriter, r *http.Request) {
	var req resetRequest
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		http.Error(w, err.Error(), http.StatusBadRequest)
		return
	}
	now, err := domain.ParseInstant(req.Now)
	if err != nil {
		http.Error(w, err.Error(), http.StatusBadRequest)
		return
	}
	h.stop()
	h.clock.Set(now)
	cfg := *h.cfg
	cfg.JDBCURL = req.JDBCURL
	cfg.RevocationJournalDir = req.JournalDir
	ctx := context.Background()
	pool, err := db.Open(ctx, cfg.JDBCURL, cfg.DBUser, cfg.DBPassword(), 4)
	if err != nil {
		http.Error(w, "open: "+err.Error(), http.StatusInternalServerError)
		return
	}
	if err := db.CheckSchema(ctx, pool, db.ExpectedSchemaVersion); err != nil {
		pool.Close()
		http.Error(w, "schema: "+err.Error(), http.StatusInternalServerError)
		return
	}
	verifier, err := newVerifier(&cfg, h.clock, h.log, os.Getenv)
	if err != nil {
		pool.Close()
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	app := buildApp(&cfg, pool, h.clock, verifier, h.log)
	app.PairingRandom = h.nextDraw
	admin := &forwardingAdmin{to: app.AuthAdmin}
	app.AuthAdmin = admin
	// The LISTEN connection, as with WORKER_ENABLED, so the event streams wake; the server answers once it listens.
	listener, err := newListener(&cfg, app, h.log)
	if err != nil {
		pool.Close()
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	lctx, unlisten := context.WithCancel(context.Background())
	go listener.Run(lctx)
	for deadline := time.Now().Add(10 * time.Second); !listener.Connected(); time.Sleep(10 * time.Millisecond) {
		if time.Now().After(deadline) {
			unlisten()
			pool.Close()
			http.Error(w, "LISTEN did not connect in 10 s", http.StatusInternalServerError)
			return
		}
	}
	handler := server.Handler(server.Deps{Log: h.log, PingDB: func(ctx context.Context) error { return db.Ping(ctx, pool) },
		Ready: listener.Connected, App: app})
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		unlisten()
		pool.Close()
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	srv := &http.Server{Handler: handler, ReadHeaderTimeout: 10 * time.Second}
	srv.RegisterOnShutdown(app.Hub.Shutdown)
	go func() { _ = srv.Serve(ln) }()
	// The delivery worker over a recording sender, never in the background: the harness drains it (POST /_test/worker),
	// one row at a time in claim order, so the sends come in the same order from both implementations.
	sent := &pushRecorder{results: map[string][]string{}}
	delivery := worker.New(app, sent, h.log, worker.Options{Parallelism: 1})
	h.mu.Lock()
	h.srv, h.pool, h.listener, h.unlisten, h.worker, h.app, h.sent = srv, pool, listener, unlisten, delivery, app, sent
	h.admin = admin
	h.draws = nil
	h.housekeeping = &service.Housekeeping{App: app, JournalDir: cfg.RevocationJournalDir}
	h.mu.Unlock()
	writeHookJSON(w, map[string]string{"baseUrl": "http://" + ln.Addr().String()})
}

func (h *hooks) setClock(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Now string `json:"now"`
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		http.Error(w, err.Error(), http.StatusBadRequest)
		return
	}
	now, err := domain.ParseInstant(req.Now)
	if err != nil {
		http.Error(w, err.Error(), http.StatusBadRequest)
		return
	}
	h.clock.Set(now)
	w.WriteHeader(http.StatusNoContent)
}

func (h *hooks) stopHandler(w http.ResponseWriter, _ *http.Request) {
	h.stop()
	w.WriteHeader(http.StatusNoContent)
}

// setListener is POST /_test/listener {drop}: the LISTEN connection ignores what arrives while drop is true (Worker.kt
// dropNotifications, PRD 9.1 NOTIFY 유실).
func (h *hooks) setListener(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Drop *bool `json:"drop"`
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil || req.Drop == nil {
		http.Error(w, "drop is required", http.StatusBadRequest)
		return
	}
	h.mu.Lock()
	l := h.listener
	h.mu.Unlock()
	if l == nil {
		http.Error(w, "no server", http.StatusConflict)
		return
	}
	l.DropNotifications(*req.Drop)
	w.WriteHeader(http.StatusNoContent)
}

// drainWorker is POST /_test/worker: one DeliveryWorker.drain over the scenario's database at the scenario's clock →
// {"claimed"}.
func (h *hooks) drainWorker(w http.ResponseWriter, r *http.Request) {
	h.mu.Lock()
	delivery := h.worker
	h.mu.Unlock()
	if delivery == nil {
		http.Error(w, "no server", http.StatusConflict)
		return
	}
	n, err := delivery.Drain(r.Context())
	if err != nil {
		http.Error(w, "drain: "+err.Error(), http.StatusInternalServerError)
		return
	}
	writeHookJSON(w, map[string]int{"claimed": n})
}

// housekeep is POST /_test/housekeeping: one Housekeeping.runOnce at the scenario's clock → {"changed"} (the counts above
// zero, Go only: Kotlin's runOnce returns nothing, so the harness does not compare them).
func (h *hooks) housekeep(w http.ResponseWriter, r *http.Request) {
	h.mu.Lock()
	hk := h.housekeeping
	h.mu.Unlock()
	if hk == nil {
		http.Error(w, "no server", http.StatusConflict)
		return
	}
	counts, err := hk.RunOnce(r.Context())
	if err != nil {
		http.Error(w, "housekeeping: "+err.Error(), http.StatusInternalServerError)
		return
	}
	writeHookJSON(w, map[string][]string{"changed": counts.Changed()})
}

// command is POST /_test/command {args}: a maintenance command (commands.go parseMaintenance, execMaintenance) on the
// scenario's database, app and clock → {"result": {name: number…}}, the numbers its log line reports; or {"refused":
// message} for what Kotlin raises with require (ParityServer.command): a refused command line, or a sync generation out
// of range.
func (h *hooks) command(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Args []string `json:"args"`
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil || len(req.Args) == 0 {
		http.Error(w, "args is required", http.StatusBadRequest)
		return
	}
	h.mu.Lock()
	app := h.app
	h.mu.Unlock()
	if app == nil {
		http.Error(w, "no server", http.StatusConflict)
		return
	}
	cmd, err := parseMaintenance(req.Args)
	if err == nil {
		var done summary
		if done, err = execMaintenance(r.Context(), cmd, app); err == nil {
			result := map[string]int64{}
			for _, it := range done.Items {
				result[it.Name] = it.Value
			}
			writeHookJSON(w, map[string]any{"result": result})
			return
		}
	}
	var ue *usageError
	if errors.As(err, &ue) || errors.Is(err, service.ErrSyncGenerationRange) {
		writeHookJSON(w, map[string]string{"refused": err.Error()})
		return
	}
	http.Error(w, "command: "+err.Error(), http.StatusInternalServerError)
}

// rightsJobs is POST /_test/rights-jobs: the rights part of a housekeeping pass (Housekeeping.kt runOnce: completeExports,
// then processDeletions) at the scenario's clock → {"exports", "deletions"}: the jobs each one took.
func (h *hooks) rightsJobs(w http.ResponseWriter, r *http.Request) {
	h.mu.Lock()
	app := h.app
	h.mu.Unlock()
	if app == nil {
		http.Error(w, "no server", http.StatusConflict)
		return
	}
	exports, err := app.CompleteExports(r.Context())
	if err != nil {
		http.Error(w, "exports: "+err.Error(), http.StatusInternalServerError)
		return
	}
	deletions, err := app.ProcessDeletions(r.Context())
	if err != nil {
		http.Error(w, "deletions: "+err.Error(), http.StatusInternalServerError)
		return
	}
	writeHookJSON(w, map[string]int{"exports": exports, "deletions": deletions})
}

// pushes is POST /_test/pushes: the messages the recording sender got since the last call, in order, and forgets them.
func (h *hooks) pushes(w http.ResponseWriter, _ *http.Request) {
	h.mu.Lock()
	sent := h.sent
	h.mu.Unlock()
	if sent == nil {
		http.Error(w, "no server", http.StatusConflict)
		return
	}
	writeHookJSON(w, sent.take())
}

// pushResults is POST /_test/push-results {token: [result…]}: what the next sends to each address come to, in order, one
// per send (SENT, RETRY:<code>, TERMINAL:<code>, or DEAD_TOKEN:<code> for an invalid address); past the list, SENT.
func (h *hooks) pushResults(w http.ResponseWriter, r *http.Request) {
	var req map[string][]string
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		http.Error(w, err.Error(), http.StatusBadRequest)
		return
	}
	h.mu.Lock()
	sent := h.sent
	h.mu.Unlock()
	if sent == nil {
		http.Error(w, "no server", http.StatusConflict)
		return
	}
	for token, results := range req {
		for _, res := range results {
			if _, err := scriptedResult(res); err != nil {
				http.Error(w, err.Error(), http.StatusBadRequest)
				return
			}
		}
		sent.script(token, results)
	}
	w.WriteHeader(http.StatusNoContent)
}

// recordedPush is one send as the recording sender saw it (ParityServer.kt RecordingPushSender, same fields).
type recordedPush struct {
	Token     string            `json:"token"`
	Data      map[string]string `json:"data"`
	Priority  string            `json:"priority"`
	TTLMillis int64             `json:"ttlMillis"`
	EventType string            `json:"eventType"`
}

// pushRecorder is the parity build's push.Sender: it records each message and answers with the scripted result, or, once
// the harness switched it to FCM (POST /_test/fcm), hands the message to the production FCM sender over a fake FCM.
type pushRecorder struct {
	mu      sync.Mutex
	sent    []recordedPush
	results map[string][]string
	fcm     push.Sender
}

func (p *pushRecorder) Send(ctx context.Context, m push.Message) push.Result {
	p.mu.Lock()
	p.sent = append(p.sent, recordedPush{Token: m.Token, Data: m.Data, Priority: string(m.Priority), TTLMillis: m.TTL.Milliseconds(),
		EventType: m.EventType})
	if fcm := p.fcm; fcm != nil {
		p.mu.Unlock()
		return fcm.Send(ctx, m)
	}
	defer p.mu.Unlock()
	next := "SENT"
	if queue := p.results[m.Token]; len(queue) > 0 {
		next, p.results[m.Token] = queue[0], queue[1:]
	}
	r, _ := scriptedResult(next) // checked when scripted
	return r
}

func (p *pushRecorder) take() []recordedPush {
	p.mu.Lock()
	defer p.mu.Unlock()
	out := p.sent
	p.sent = nil
	if out == nil {
		out = []recordedPush{}
	}
	return out
}

func (p *pushRecorder) script(token string, results []string) {
	p.mu.Lock()
	defer p.mu.Unlock()
	p.results[token] = append(p.results[token], results...)
}

func (p *pushRecorder) forward(fcm push.Sender) {
	p.mu.Lock()
	defer p.mu.Unlock()
	p.fcm = fcm
}

// The parity build's FCM (POST /_test/fcm, POST /_test/fcm-requests): the production sender (push.FCM over the Firebase
// Admin Go SDK and auth.API) with its HTTP client's transport swapped for fakeGoogle, which records each request and answers
// from the harness's script. The Kotlin side does the same with the production FcmPushSender over a fake HttpTransport
// (ParityServer.kt FakeFcm), so the harness compares what both put on the wire for the same messages and answers.
const (
	parityFCMProject = "parity-project"
	parityFCMToken   = "parity-fcm-token"
)

// fakeAnswer is one scripted answer: a status (200 when absent), headers (Content-Type application/json; charset=UTF-8
// unless given), a body; or, with io, a broken connection instead of an answer.
type fakeAnswer struct {
	Status  int               `json:"status"`
	Headers map[string]string `json:"headers"`
	Body    string            `json:"body"`
	IO      bool              `json:"io"`
}

// fakeRequest is one request as fakeGoogle saw it: header names in lower case, repeated ones joined with ", ".
type fakeRequest struct {
	Method  string            `json:"method"`
	URL     string            `json:"url"`
	Headers map[string]string `json:"headers"`
	Body    string            `json:"body"`
}

// fakeGoogle answers each request with the next scripted answer, and past the script with 200 and its usual body (FCM: a
// message name; Identity Toolkit: an accounts:delete answer).
type fakeGoogle struct {
	usual    string
	mu       sync.Mutex
	requests []fakeRequest
	answers  []fakeAnswer
}

func (f *fakeGoogle) RoundTrip(r *http.Request) (*http.Response, error) {
	var body []byte
	if r.Body != nil {
		var err error
		if body, err = io.ReadAll(r.Body); err != nil {
			return nil, err
		}
		_ = r.Body.Close()
	}
	headers := map[string]string{}
	for name, values := range r.Header {
		headers[strings.ToLower(name)] = strings.Join(values, ", ")
	}
	f.mu.Lock()
	f.requests = append(f.requests, fakeRequest{Method: r.Method, URL: r.URL.String(), Headers: headers, Body: string(body)})
	answer := fakeAnswer{Status: 200, Body: f.usual}
	if len(f.answers) > 0 {
		answer, f.answers = f.answers[0], f.answers[1:]
	}
	f.mu.Unlock()
	if answer.IO {
		return nil, errors.New("parity: the connection broke")
	}
	status := answer.Status
	if status == 0 {
		status = 200
	}
	h := http.Header{}
	h.Set("Content-Type", "application/json; charset=UTF-8")
	for name, value := range answer.Headers {
		h.Set(name, value)
	}
	return &http.Response{StatusCode: status, Status: fmt.Sprintf("%d %s", status, http.StatusText(status)), Proto: "HTTP/1.1",
		ProtoMajor: 1, ProtoMinor: 1, Header: h, Body: io.NopCloser(strings.NewReader(answer.Body)),
		ContentLength: int64(len(answer.Body)), Request: r}, nil
}

func (f *fakeGoogle) take() map[string]any {
	f.mu.Lock()
	defer f.mu.Unlock()
	out := f.requests
	f.requests = nil
	if out == nil {
		out = []fakeRequest{}
	}
	return map[string]any{"requests": out, "left": len(f.answers)}
}

// staticToken is the parity build's access token: never refreshed (the Kotlin side's GoogleCredentials.create(AccessToken)).
type staticToken string

func (s staticToken) Token(context.Context, bool) (string, error) { return string(s), nil }

// useFCM is POST /_test/fcm {answers}: from now until the next reset the worker's messages go to the production FCM sender
// over fakeGoogle, and these answers join its script.
func (h *hooks) useFCM(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Answers []fakeAnswer `json:"answers"`
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		http.Error(w, err.Error(), http.StatusBadRequest)
		return
	}
	h.mu.Lock()
	defer h.mu.Unlock()
	if h.sent == nil {
		http.Error(w, "no server", http.StatusConflict)
		return
	}
	if h.fcm == nil {
		fake := &fakeGoogle{usual: `{"name":"projects/` + parityFCMProject + `/messages/0"}`}
		sender, err := push.NewFCM(r.Context(), push.FCMOptions{ProjectID: parityFCMProject,
			API: &auth.API{Tokens: staticToken(parityFCMToken), Client: &http.Client{Transport: fake}}})
		if err != nil {
			http.Error(w, err.Error(), http.StatusInternalServerError)
			return
		}
		h.fcm = fake
		h.sent.forward(sender)
	}
	h.fcm.mu.Lock()
	h.fcm.answers = append(h.fcm.answers, req.Answers...)
	h.fcm.mu.Unlock()
	w.WriteHeader(http.StatusNoContent)
}

// fakeRequests is POST /_test/fcm-requests: the requests fakeGoogle got since the last call, in order (and forgets them), and
// how many scripted answers are left → {"requests", "left"}.
func (h *hooks) fakeRequests(w http.ResponseWriter, _ *http.Request) {
	h.mu.Lock()
	fake := h.fcm
	h.mu.Unlock()
	if fake == nil {
		http.Error(w, "not on FCM", http.StatusConflict)
		return
	}
	writeHookJSON(w, fake.take())
}

// The parity build's auth provider deletion (POST /_test/auth-admin, POST /_test/auth-admin-requests): the production
// FirebaseAdmin (the Firebase Admin Go SDK's auth client over auth.API) with its HTTP client's transport swapped for a
// fakeGoogle playing Identity Toolkit. The Kotlin side does the same with the production FirebaseAuthAdmin over a fake
// HttpTransport (ParityServer.kt useAuthAdmin), so the harness compares the deletion requests and how each answer ends.
const parityDeleteAnswer = `{"kind":"identitytoolkit#DeleteAccountResponse"}`

// forwardingAdmin is the app's AuthAdmin in the parity build: the development one (Noop) until useAuthAdmin.
type forwardingAdmin struct {
	mu sync.Mutex
	to service.AuthAdmin
}

func (f *forwardingAdmin) DeleteUser(ctx context.Context, subject string) (bool, error) {
	f.mu.Lock()
	to := f.to
	f.mu.Unlock()
	return to.DeleteUser(ctx, subject)
}

// useAuthAdmin is POST /_test/auth-admin {answers}: from now until the next reset the account deletions go to the
// production FirebaseAdmin over a fake Identity Toolkit, and these answers join its script.
func (h *hooks) useAuthAdmin(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Answers []fakeAnswer `json:"answers"`
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		http.Error(w, err.Error(), http.StatusBadRequest)
		return
	}
	h.mu.Lock()
	defer h.mu.Unlock()
	if h.admin == nil {
		http.Error(w, "no server", http.StatusConflict)
		return
	}
	if h.identity == nil {
		fake := &fakeGoogle{usual: parityDeleteAnswer}
		admin, err := auth.NewFirebaseAdmin(r.Context(), auth.FirebaseAdminOptions{ProjectID: parityFCMProject,
			API: &auth.API{Tokens: staticToken(parityFCMToken), Client: &http.Client{Transport: fake}}})
		if err != nil {
			http.Error(w, err.Error(), http.StatusInternalServerError)
			return
		}
		h.identity = fake
		h.admin.mu.Lock()
		h.admin.to = admin
		h.admin.mu.Unlock()
	}
	h.identity.mu.Lock()
	h.identity.answers = append(h.identity.answers, req.Answers...)
	h.identity.mu.Unlock()
	w.WriteHeader(http.StatusNoContent)
}

// authAdminRequests is POST /_test/auth-admin-requests: the requests the fake Identity Toolkit got since the last call, in
// order (and forgets them), and how many scripted answers are left → {"requests", "left"}.
func (h *hooks) authAdminRequests(w http.ResponseWriter, _ *http.Request) {
	h.mu.Lock()
	fake := h.identity
	h.mu.Unlock()
	if fake == nil {
		http.Error(w, "not on the production auth admin", http.StatusConflict)
		return
	}
	writeHookJSON(w, fake.take())
}

// pairingDraws is POST /_test/pairing-draws {draws}: the next draws of the pairing codes, in order, each one
// SecureRandom.next(31) as the Kotlin side reads it (ParityServer.kt PairingDraws); a reset forgets the ones left.
func (h *hooks) pairingDraws(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Draws []int32 `json:"draws"`
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		http.Error(w, err.Error(), http.StatusBadRequest)
		return
	}
	for _, d := range req.Draws {
		if d < 0 {
			http.Error(w, fmt.Sprintf("a draw is 31 bits, not %d", d), http.StatusBadRequest)
			return
		}
	}
	h.mu.Lock()
	h.draws = append(h.draws, req.Draws...)
	h.mu.Unlock()
	w.WriteHeader(http.StatusNoContent)
}

// nextDraw is the scenario's App.PairingRandom: the next scripted draw, past the script a random one.
func (h *hooks) nextDraw() int32 {
	h.mu.Lock()
	defer h.mu.Unlock()
	if len(h.draws) == 0 {
		return int32(binary.BigEndian.Uint32(crypto.RandomBytes(4)) >> 1)
	}
	d := h.draws[0]
	h.draws = h.draws[1:]
	return d
}

func scriptedResult(s string) (push.Result, error) {
	kind, code, _ := strings.Cut(s, ":")
	switch {
	case kind == "SENT" && code == "":
		return push.Result{Outcome: push.Sent}, nil
	case kind == "RETRY" && code != "":
		return push.Result{Outcome: push.Retry, Code: code}, nil
	case kind == "TERMINAL" && code != "":
		return push.Result{Outcome: push.Terminal, Code: code}, nil
	case kind == "DEAD_TOKEN" && code != "":
		return push.Result{Outcome: push.Terminal, Code: code, TokenInvalid: true}, nil
	}
	return push.Result{}, fmt.Errorf("push result %q", s)
}

// stop ends the scenario's API server, its LISTEN connection and its pool, so the database can be handed to the other
// implementation.
func (h *hooks) stop() {
	h.mu.Lock()
	srv, pool, unlisten := h.srv, h.pool, h.unlisten
	h.srv, h.pool, h.listener, h.unlisten, h.worker, h.app, h.sent, h.fcm = nil, nil, nil, nil, nil, nil, nil, nil
	h.admin, h.identity = nil, nil
	h.housekeeping = nil
	h.mu.Unlock()
	if srv != nil {
		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		_ = srv.Shutdown(ctx)
		cancel()
	}
	if unlisten != nil {
		unlisten()
	}
	if pool != nil {
		pool.Close()
	}
}

// plaintexts opens every ciphertext of the named database with this implementation's keys and formats: a push token,
// a refreshed session's kept answer (AAD of the row and key hash), a sealed receipt. A value that does not open is null.
// The harness compares both implementations' answers on the same rows: ciphertexts either one wrote must open in both.
func (h *hooks) plaintexts(w http.ResponseWriter, r *http.Request) {
	var req resetRequest
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		http.Error(w, err.Error(), http.StatusBadRequest)
		return
	}
	ctx := r.Context()
	pool, err := db.Open(ctx, req.JDBCURL, h.cfg.DBUser, h.cfg.DBPassword(), 1)
	if err != nil {
		http.Error(w, "open: "+err.Error(), http.StatusInternalServerError)
		return
	}
	defer pool.Close()
	out := map[string]*string{}
	keys := h.cfg.Keys
	opened := func(s string, err error) *string {
		if err != nil {
			return nil
		}
		return &s
	}
	if err := eachRow(ctx, pool, `SELECT id, push_token_cipher FROM devices WHERE push_token_cipher IS NOT NULL`, func(id uuid.UUID, b []byte, _ *string) {
		out["devices.push_token_cipher/"+id.String()] = opened(crypto.Decrypt(keys.PushToken, b, nil))
	}); err != nil {
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	if err := eachRow(ctx, pool, `SELECT id, rotated_grant, rotated_key_hash FROM sessions WHERE rotated_grant IS NOT NULL`, func(id uuid.UUID, b []byte, kh *string) {
		key := ""
		if kh != nil {
			key = *kh
		}
		out["sessions.rotated_grant/"+id.String()] = opened(crypto.Decrypt(keys.SessionReplay, b, service.RefreshAAD(id, key)))
	}); err != nil {
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	rows, err := pool.Query(ctx, `SELECT user_id, idem_key, response_body FROM action_receipts WHERE response_body LIKE 'sealed:%'`)
	if err != nil {
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	defer rows.Close()
	for rows.Next() {
		var user uuid.UUID
		var key, body string
		if err := rows.Scan(&user, &key, &body); err != nil {
			http.Error(w, err.Error(), http.StatusInternalServerError)
			return
		}
		plain, ok := service.OpenReceipt(keys.Receipt, user, key, body)
		var p *string
		if ok {
			p = &plain
		}
		out["action_receipts.response_body/"+user.String()+"/"+key] = p
	}
	if err := rows.Err(); err != nil {
		http.Error(w, err.Error(), http.StatusInternalServerError)
		return
	}
	writeHookJSON(w, out)
}

func eachRow(ctx context.Context, pool *pgxpool.Pool, sql string, fn func(uuid.UUID, []byte, *string)) error {
	rows, err := pool.Query(ctx, sql)
	if err != nil {
		return err
	}
	defer rows.Close()
	for rows.Next() {
		var id uuid.UUID
		var b []byte
		var extra *string
		dest := []any{&id, &b}
		if len(rows.FieldDescriptions()) > 2 {
			dest = append(dest, &extra)
		}
		if err := rows.Scan(dest...); err != nil {
			return err
		}
		fn(id, b, extra)
	}
	return rows.Err()
}

// sealReceipt seals a receipt body with this implementation's key and format for (userId, idemKey), and says whether this
// implementation would seal that body itself (a secret member): the harness stores one implementation's sealed receipt
// for the other to replay, and holds both to the same sealing rule.
func (h *hooks) sealReceipt(w http.ResponseWriter, r *http.Request) {
	var req struct {
		UserID  string `json:"userId"`
		IdemKey string `json:"idemKey"`
		Body    string `json:"body"`
	}
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		http.Error(w, err.Error(), http.StatusBadRequest)
		return
	}
	user, err := uuid.Parse(req.UserID)
	if err != nil {
		http.Error(w, err.Error(), http.StatusBadRequest)
		return
	}
	writeHookJSON(w, map[string]any{"needsSeal": service.NeedsSeal(req.Body),
		"sealed": service.SealReceipt(h.cfg.Keys.Receipt, user, req.IdemKey, req.Body)})
}

func writeHookJSON(w http.ResponseWriter, v any) {
	w.Header().Set("Content-Type", "application/json")
	if err := json.NewEncoder(w).Encode(v); err != nil {
		fmt.Fprintln(os.Stderr, "hooks:", err)
	}
}
