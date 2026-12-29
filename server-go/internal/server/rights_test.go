package server

import (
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
	"strings"
	"sync"
	"testing"
	"time"

	"larmu.app/server/internal/auth"
	"larmu.app/server/internal/clock"
	"larmu.app/server/internal/config"
	"larmu.app/server/internal/db"
	"larmu.app/server/internal/service"
	"larmu.app/server/internal/testdb"
)

// scriptedAdmin answers DeleteUser from a script and records the subjects it was asked for.
type scriptedAdmin struct {
	mu       sync.Mutex
	answers  []func() (bool, error)
	subjects []string
}

func (s *scriptedAdmin) DeleteUser(_ context.Context, subject string) (bool, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.subjects = append(s.subjects, subject)
	if len(s.answers) == 0 {
		return false, errors.New("no answer scripted")
	}
	next := s.answers[0]
	s.answers = s.answers[1:]
	return next()
}

// TestProcessDeletions (Rights.kt processDeletions): the purge waits for the account's queued SESSION_REVOKED push until
// the 10-minute grace (exactly) has passed, then commits on its own; the provider account is asked for by the account's
// auth subject — an error or a false answer counts an attempt with AUTH_PROVIDER and leaves the job PENDING for the next
// pass, true completes it (subject dropped, one DELETION_COMPLETE audit row without a request). The parity harness cannot
// reach these answers: both servers run the no-op provider there.
func TestProcessDeletions(t *testing.T) {
	if testing.Short() {
		t.Skip("database test")
	}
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
	ctx := context.Background()
	pool, err := db.Open(ctx, cfg.JDBCURL, cfg.DBUser, cfg.DBPassword(), 4)
	if err != nil {
		t.Fatal(err)
	}
	defer pool.Close()
	start := time.Date(2026, 12, 22, 0, 0, 0, 0, time.UTC)
	clk := clock.NewFixed(start)
	app := service.NewApp(cfg, pool, clk, auth.DevInsecure{Now: clk.Now}, slog.New(slog.NewTextHandler(io.Discard, nil)))
	admin := &scriptedAdmin{}
	app.AuthAdmin = admin
	api := httptest.NewServer(Handler(Deps{Log: app.Log, PingDB: func(context.Context) error { return nil }, App: app}))
	defer api.Close()
	conn := pg.Connect(t, name)

	n := 0
	call := func(method, path, body, token string, want int) string {
		t.Helper()
		req, _ := http.NewRequest(method, api.URL+"/api/v1"+path, strings.NewReader(body))
		req.Header.Set("Content-Type", "application/json")
		if token != "" {
			req.Header.Set("Authorization", "Bearer "+token)
			n++
			req.Header.Set("Idempotency-Key", fmt.Sprintf("rights-key-%04d", n))
		}
		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		defer resp.Body.Close()
		b, _ := io.ReadAll(resp.Body)
		if resp.StatusCode != want {
			t.Fatalf("%s %s: %d %s", method, path, resp.StatusCode, b)
		}
		return string(b)
	}
	stored := func(query string) string {
		t.Helper()
		var v *string
		if err := conn.QueryRow(ctx, query).Scan(&v); err != nil {
			t.Fatalf("%s: %v", query, err)
		}
		if v == nil {
			return "<null>"
		}
		return *v
	}
	pass := func(want int) {
		t.Helper()
		got, err := app.ProcessDeletions(ctx)
		if err != nil || got != want {
			t.Fatalf("ProcessDeletions = %d, %v; want %d", got, err, want)
		}
	}

	call("POST", "/account/enroll", `{"idToken":"dev:alice","termsVersion":"terms-2026-10","privacyVersion":"privacy-2026-10",`+
		`"displayName":"Alice","uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul"}`, "", 200)
	var login struct {
		Session struct{ SessionToken string } `json:"session"`
	}
	if err := json.Unmarshal([]byte(call("POST", "/devices", `{"idToken":"dev:alice","installationId":"inst-alice-01","platform":"ANDROID",`+
		`"planAlgorithmVersion":1,"schemaVersion":1,"alarmEnabled":true}`, "", 201)), &login); err != nil {
		t.Fatal(err)
	}
	// The other phone is told its session ended: a queued push.
	call("POST", "/devices", `{"idToken":"dev:alice","installationId":"inst-alice-02","platform":"ANDROID",`+
		`"planAlgorithmVersion":1,"schemaVersion":1,"alarmEnabled":true,"pushToken":"push-token-alice-000002"}`, "", 201)
	call("POST", "/sessions/reauth", `{"idToken":"dev:alice"}`, login.Session.SessionToken, 200)
	call("POST", "/account/deletion", `{"confirm":true}`, login.Session.SessionToken, 202)
	if got := stored(`SELECT count(*)::text FROM delivery_outbox WHERE status = 'pending'`); got != "1" {
		t.Fatalf("queued pushes %s", got)
	}

	clk.Set(start.Add(service.DeletionPushGrace - time.Microsecond))
	pass(0)
	clk.Set(start.Add(service.DeletionPushGrace))
	admin.answers = []func() (bool, error){
		func() (bool, error) { return false, errors.New("provider down") },
		func() (bool, error) { return false, nil },
		func() (bool, error) { return true, nil },
	}
	job := func() string {
		return stored(`SELECT status || ' ' || steps || ' ' || attempts || ' ' || coalesce(last_error, '-') || ' ' || coalesce(auth_subject, '-') ||
			' ' || coalesce(completed_at::text, '-') FROM deletion_jobs`)
	}
	pass(1)
	if got := job(); got != "PENDING REVOKED,SERVER_DATA_DELETED 1 AUTH_PROVIDER alice -" {
		t.Errorf("after a provider error: %s", got)
	}
	if got := stored(`SELECT coalesce(auth_subject, '-') || ' ' || deletion_status FROM users`); got != "- DELETED" {
		t.Errorf("the purged account: %s", got)
	}
	pass(1)
	if got := job(); got != "PENDING REVOKED,SERVER_DATA_DELETED 2 AUTH_PROVIDER alice -" {
		t.Errorf("after a false answer: %s", got)
	}
	clk.Set(start.Add(time.Hour))
	pass(1)
	if got := job(); got != "COMPLETED REVOKED,SERVER_DATA_DELETED,AUTH_ACCOUNT_DELETED 2 AUTH_PROVIDER - 2026-12-22 01:00:00+00" {
		t.Errorf("after the provider deleted the account: %s", got)
	}
	pass(0)
	if got := stored(`SELECT string_agg(coalesce(request_id, '-'), ',') FROM audit_events WHERE action = 'DELETION_COMPLETE'`); got != "-" {
		t.Errorf("DELETION_COMPLETE audit request ids: %s", got)
	}
	if got := strings.Join(admin.subjects, ","); got != "alice,alice,alice" {
		t.Errorf("subjects asked for: %s", got)
	}
}
