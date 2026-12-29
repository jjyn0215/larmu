package main

import (
	"bufio"
	"context"
	"crypto/rand"
	"encoding/base64"
	"encoding/json"
	"io"
	"log/slog"
	"net/http"
	"strings"
	"testing"
	"time"

	"larmu.app/server/internal/testdb"
)

// TestServeWorkerStreams: with WORKER_ENABLED the process listens (Application.kt main, ServerRuntime): readiness waits for
// the LISTEN connection and follows it, a write reaches an open event stream and the delivery worker (PUSH_SENDER=log)
// through NOTIFY at once, well before the backup poll, the log-only sender logs no address, and a shutdown ends the open
// streams instead of waiting out their clients.
func TestServeWorkerStreams(t *testing.T) {
	pg := testdb.Postgres(t)
	jdbcURL, name := pg.NewDatabase(t)
	pg.ApplySQL(t, name)
	master := make([]byte, 32)
	if _, err := rand.Read(master); err != nil {
		t.Fatal(err)
	}
	port := freePort(t)
	env := map[string]string{"JDBC_URL": jdbcURL, "DB_USER": pg.User(), "DB_PASSWORD": pg.Password(), "SERVER_PORT": port,
		"WORKER_ENABLED": "true", "APP_MASTER_KEY": base64.StdEncoding.EncodeToString(master), "DEPLOY_ENV": "dev",
		"AUTH_VERIFIER": "dev-insecure", "PUSH_SENDER": "log", "WORKER_POLL_SECONDS": "30", "WEB_ORIGINS": "https://app.example"}
	logs := &syncBuffer{}
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	done := make(chan error, 1)
	go func() { done <- serve(ctx, slog.New(slog.NewJSONHandler(logs, nil)), envOf(env)) }()

	base := "http://127.0.0.1:" + port
	ready := func() int {
		resp, err := http.Get(base + "/api/health/ready")
		if err != nil {
			return 0
		}
		_, _ = io.Copy(io.Discard, resp.Body)
		resp.Body.Close()
		return resp.StatusCode
	}
	eventually := func(what string, want int) {
		t.Helper()
		for deadline := time.Now().Add(30 * time.Second); ready() != want; time.Sleep(20 * time.Millisecond) {
			if time.Now().After(deadline) {
				t.Fatalf("%s: readiness never %d\n%s", what, want, logs)
			}
		}
	}
	eventually("start", 200)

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
		t.Fatalf("sign in %d", code)
	}
	var login struct {
		Session struct {
			SessionToken string `json:"sessionToken"`
		} `json:"session"`
		Device struct {
			DeviceID string `json:"deviceId"`
		} `json:"device"`
	}
	if err := json.Unmarshal([]byte(body), &login); err != nil || login.Session.SessionToken == "" || login.Device.DeviceID == "" {
		t.Fatalf("sign in: %v", err)
	}
	token := login.Session.SessionToken
	const address = "push-token-secret-0000000001"
	if code, body := call("POST", "/devices", `{"idToken":"dev:alice","installationId":"inst-alice-02","platform":"ANDROID",`+
		`"planAlgorithmVersion":1,"schemaVersion":1,"alarmEnabled":true,"pushToken":"`+address+`"}`, "", ""); code != 201 {
		t.Fatalf("sign in a tablet %d %s", code, body)
	}

	req, _ := http.NewRequest("GET", base+"/api/v1/events", nil)
	req.Header.Set("Authorization", "Bearer "+token)
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		t.Fatal(err)
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 || resp.Header.Get("Content-Type") != "text/event-stream; charset=UTF-8" {
		t.Fatalf("events %d %v", resp.StatusCode, resp.Header)
	}
	frames := make(chan string, 16)
	ended := make(chan error, 1)
	go func() {
		br := bufio.NewReader(resp.Body)
		var f strings.Builder
		for {
			line, err := br.ReadString('\n')
			if err != nil {
				ended <- err
				return
			}
			f.WriteString(line)
			if line == "\n" {
				frames <- f.String()
				f.Reset()
			}
		}
	}()
	next := func(what string) string {
		t.Helper()
		for {
			select {
			case f := <-frames:
				if f != ": heartbeat\n\n" {
					return f
				}
			case <-time.After(5 * time.Second): // well under the 15 s heartbeat: only a NOTIFY brings it this soon
				t.Fatalf("%s: no frame", what)
			}
		}
	}
	if f := next("retry"); f != "retry: 15000\n\n" {
		t.Fatalf("first frame %q", f)
	}
	if code, body := call("POST", "/alarms", `{"scope":"PERSONAL","title":"Morning","schedule":{"localTime":"07:30","weekdays":127,`+
		`"zoneId":"Asia/Seoul","startDate":"2026-12-22"}}`, token, "stream-key-0001"); code != 201 {
		t.Fatalf("create %d %s", code, body)
	}
	if f := next("the write"); !strings.HasPrefix(f, "id: 1\nevent: envelope\ndata: {") {
		t.Fatalf("frame %q", f)
	}
	// The tablet's row: claimed and sent on the alarm_outbox notification, not the 30 s poll.
	db := pg.Connect(t, name)
	defer db.Close(context.Background())
	for deadline := time.Now().Add(5 * time.Second); ; time.Sleep(20 * time.Millisecond) {
		var rows string
		if err := db.QueryRow(context.Background(), `SELECT COALESCE(string_agg(status, ' '), '') FROM delivery_outbox`).Scan(&rows); err != nil {
			t.Fatal(err)
		}
		if rows == "sent" {
			break
		}
		if time.Now().After(deadline) {
			t.Fatalf("the outbox is %q 5 s after the write", rows)
		}
	}
	if out := logs.String(); !strings.Contains(out, `"msg":"push(log-only)","message":"PushMessage(type=ALARM_UPSERT, priority=NORMAL`) {
		t.Errorf("no log-only send logged:\n%s", out)
	}

	// The LISTEN connection is lost: not ready until it is back.
	conn := pg.Connect(t, name)
	defer conn.Close(context.Background())
	if _, err := conn.Exec(context.Background(),
		"SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = $1 AND query LIKE 'LISTEN %'", name); err != nil {
		t.Fatal(err)
	}
	eventually("the lost connection", 503)
	eventually("the reconnect", 200)
	if code, _ := call("PATCH", "/devices/"+login.Device.DeviceID, `{"displayName":"Pixel"}`, token, "stream-key-0002"); code != 200 {
		t.Fatalf("rename %d", code)
	}
	if f := next("the rename after the reconnect"); f != "event: user\ndata: {\"kind\":\"DEVICES\"}\n\n" {
		t.Fatalf("frame %q", f)
	}

	stopped := time.Now()
	cancel()
	select {
	case err := <-done:
		if err != nil {
			t.Errorf("serve: %v", err)
		}
	case <-time.After(15 * time.Second):
		t.Fatal("no graceful stop")
	}
	if d := time.Since(stopped); d > 5*time.Second {
		t.Errorf("the shutdown took %s: it waited for the open stream", d)
	}
	select {
	case err := <-ended:
		if err != io.EOF {
			t.Errorf("the stream ended with %v", err)
		}
	case <-time.After(5 * time.Second):
		t.Error("the stream is still open after the shutdown")
	}
	if out := logs.String(); strings.Contains(out, pg.Password()) || strings.Contains(out, token) || strings.Contains(out, address) {
		t.Errorf("a secret in the logs")
	}
}
