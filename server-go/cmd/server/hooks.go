//go:build testhooks

// The parity harness's build (server-go/parity, docs/server-go-plan.md 3.2): with TEST_HOOKS=1 the process serves only a
// control port on 127.0.0.1, and every POST /_test/reset starts a fresh API server, on its own port, over the database it
// names, with a clock the harness sets. The Kotlin side is server/src/test/kotlin/app/larmu/server/ParityServer.kt, with
// the same routes and answers. Never in the production binary (hooks_off.go), and refused with DEPLOY_ENV=production.
package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"log/slog"
	"net"
	"net/http"
	"os"
	"strings"
	"sync"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5/pgxpool"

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
	sent     *pushRecorder
}

type resetRequest struct {
	JDBCURL string `json:"jdbcUrl"`
	Now     string `json:"now"`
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
	h.srv, h.pool, h.listener, h.unlisten, h.worker, h.sent = srv, pool, listener, unlisten, delivery, sent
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

// pushRecorder is the parity build's push.Sender: it records each message and answers with the scripted result.
type pushRecorder struct {
	mu      sync.Mutex
	sent    []recordedPush
	results map[string][]string
}

func (p *pushRecorder) Send(_ context.Context, m push.Message) push.Result {
	p.mu.Lock()
	defer p.mu.Unlock()
	p.sent = append(p.sent, recordedPush{Token: m.Token, Data: m.Data, Priority: string(m.Priority), TTLMillis: m.TTL.Milliseconds(),
		EventType: m.EventType})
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
	h.srv, h.pool, h.listener, h.unlisten, h.worker, h.sent = nil, nil, nil, nil, nil, nil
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
