package main

import (
	"context"
	"crypto/rand"
	"encoding/base64"
	"encoding/json"
	"io"
	"log/slog"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"larmu.app/server/internal/testdb"
)

// TestServeHousekeeping: the production serve runs housekeeping with WORKER_ENABLED (ServerRuntime.start) — the rights
// jobs (an export becomes READY, an account deletion completes), the revocation journal's export to REVOCATION_JOURNAL_DIR
// and retention (a 91-day-old audit row goes) happen with no request asking for them (G6 2 review: they must run in
// production before the switch, docs/server-go-plan.md 4.2 6). Without WORKER_ENABLED nothing runs.
func TestServeHousekeeping(t *testing.T) {
	if testing.Short() {
		t.Skip("database test")
	}
	saved := housekeepingInterval
	housekeepingInterval = 50 * time.Millisecond
	t.Cleanup(func() { housekeepingInterval = saved })

	pg := testdb.Postgres(t)
	for _, worker := range []bool{true, false} {
		jdbcURL, name := pg.NewDatabase(t)
		pg.ApplySQL(t, name)
		master := make([]byte, 32)
		if _, err := rand.Read(master); err != nil {
			t.Fatal(err)
		}
		journal := filepath.Join(t.TempDir(), "revocations")
		port := freePort(t)
		env := map[string]string{"JDBC_URL": jdbcURL, "DB_USER": pg.User(), "DB_PASSWORD": pg.Password(), "SERVER_PORT": port,
			"WORKER_ENABLED": map[bool]string{true: "true", false: "false"}[worker], "APP_MASTER_KEY": base64.StdEncoding.EncodeToString(master),
			"DEPLOY_ENV": "dev", "AUTH_VERIFIER": "dev-insecure", "PUSH_SENDER": "log", "REVOCATION_JOURNAL_DIR": journal}
		logs := &syncBuffer{}
		ctx, cancel := context.WithCancel(context.Background())
		done := make(chan error, 1)
		go func() { done <- serve(ctx, slog.New(slog.NewJSONHandler(logs, nil)), envOf(env)) }()
		base := "http://127.0.0.1:" + port
		for deadline := time.Now().Add(30 * time.Second); ; time.Sleep(20 * time.Millisecond) {
			if resp, err := http.Get(base + "/api/health/ready"); err == nil {
				resp.Body.Close()
				if resp.StatusCode == 200 {
					break
				}
			}
			if time.Now().After(deadline) {
				t.Fatalf("worker=%v: never ready\n%s", worker, logs)
			}
		}
		call := func(method, path, body, token, idem string) (int, string) {
			t.Helper()
			req, _ := http.NewRequest(method, base+"/api/v1"+path, strings.NewReader(body))
			req.Header.Set("Content-Type", "application/json")
			if token != "" {
				req.Header.Set("Authorization", "Bearer "+token)
			}
			if idem != "" {
				req.Header.Set("Idempotency-Key", idem)
			}
			resp, err := http.DefaultClient.Do(req)
			if err != nil {
				t.Fatal(err)
			}
			defer resp.Body.Close()
			b, _ := io.ReadAll(resp.Body)
			return resp.StatusCode, string(b)
		}
		if code, body := call("POST", "/account/enroll", `{"idToken":"dev:alice","termsVersion":"terms-2026-10","privacyVersion":"privacy-2026-10",`+
			`"displayName":"Alice","uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul"}`, "", ""); code != 200 {
			t.Fatalf("enroll %d %s", code, body)
		}
		code, body := call("POST", "/devices", `{"idToken":"dev:alice","installationId":"inst-alice-01","platform":"ANDROID",`+
			`"planAlgorithmVersion":1,"schemaVersion":1,"alarmEnabled":true}`, "", "")
		if code != 201 {
			t.Fatalf("sign in %d %s", code, body)
		}
		var login struct {
			Session struct {
				SessionToken string `json:"sessionToken"`
			} `json:"session"`
		}
		if err := json.Unmarshal([]byte(body), &login); err != nil || login.Session.SessionToken == "" {
			t.Fatalf("sign in: %v", err)
		}
		token := login.Session.SessionToken
		if code, body := call("POST", "/sessions/reauth", `{"idToken":"dev:alice"}`, token, ""); code != 200 {
			t.Fatalf("reauth %d %s", code, body)
		}
		conn := pg.Connect(t, name)
		exec := func(sql string) {
			t.Helper()
			if _, err := conn.Exec(context.Background(), sql); err != nil {
				t.Fatalf("%s: %v", sql, err)
			}
		}
		state := func(sql string) string {
			t.Helper()
			var s string
			if err := conn.QueryRow(context.Background(), sql).Scan(&s); err != nil {
				t.Fatalf("%s: %v", sql, err)
			}
			return s
		}
		const exports = `SELECT COALESCE(string_agg(status, ','), '') FROM export_jobs`
		const rest = `SELECT concat_ws(' ', (SELECT COALESCE(string_agg(status, ','), '-') FROM deletion_jobs),
			(SELECT count(*) > 0 FROM revocation_journal WHERE exported_at IS NULL), (SELECT count(*) FROM audit_events WHERE action = 'OLD'))`
		eventually := func(query, want string) {
			t.Helper()
			for deadline := time.Now().Add(30 * time.Second); state(query) != want; time.Sleep(20 * time.Millisecond) {
				if time.Now().After(deadline) {
					t.Fatalf("housekeeping did not run: %s, want %s\n%s", state(query), want, logs)
				}
			}
		}
		exec(`INSERT INTO audit_events (at, action, result) VALUES (now() - interval '91 days', 'OLD', 'OK')`)
		if code, body := call("POST", "/account/export", "", token, "export-0001"); code != 202 {
			t.Fatalf("export: %d %s", code, body)
		}
		if !worker {
			time.Sleep(500 * time.Millisecond) // ten intervals
			if got := state(exports) + " " + state(rest); got != "PENDING - f 1" {
				t.Errorf("without WORKER_ENABLED housekeeping ran: %s", got)
			}
		} else {
			eventually(exports, "READY") // completeExports
		}
		if code, body := call("POST", "/account/deletion", `{"confirm":true}`, token, "delete-0001"); code != 202 {
			t.Fatalf("deletion: %d %s", code, body)
		}
		if !worker {
			time.Sleep(500 * time.Millisecond)
			if got := state(rest); got != "PENDING t 1" {
				t.Errorf("without WORKER_ENABLED housekeeping ran: %s", got)
			}
			if _, err := os.Stat(journal); err == nil {
				t.Error("without WORKER_ENABLED the journal was exported")
			}
		} else {
			eventually(rest, "COMPLETED f 0") // processDeletions, exportJournal, retention
			files, err := filepath.Glob(filepath.Join(journal, "revocations-*.jsonl"))
			if err != nil || len(files) != 1 {
				t.Fatalf("journal files %v %v", files, err)
			}
			if b, err := os.ReadFile(files[0]); err != nil || !strings.Contains(string(b), `"kind":"ACCOUNT_DELETED"`) {
				t.Errorf("journal %s: %s %v", files[0], b, err)
			}
			if !strings.Contains(logs.String(), `"msg":"housekeeping"`) {
				t.Errorf("no housekeeping log line\n%s", logs)
			}
		}
		conn.Close(context.Background())
		cancel()
		if err := <-done; err != nil {
			t.Fatalf("serve: %v", err)
		}
	}
}
