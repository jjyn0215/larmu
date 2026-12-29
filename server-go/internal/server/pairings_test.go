package server

import (
	"context"
	"crypto/rand"
	"encoding/base64"
	"encoding/json"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"larmu.app/server/internal/auth"
	"larmu.app/server/internal/clock"
	"larmu.app/server/internal/config"
	"larmu.app/server/internal/db"
	"larmu.app/server/internal/service"
	"larmu.app/server/internal/testdb"
)

// TestPairingEndedPollAnswersAtOnce (PairingTest.onePairingCannotHoldTheWaits, its last step): a poll that has seen the
// state it asks about waits for a change, but an ended pairing (here cancelled by the PC, REJECTED) is answered at once
// even when the poll says it has seen REJECTED and asks to wait 5 seconds. The parity harness compares answers, not how
// long they took.
func TestPairingEndedPollAnswersAtOnce(t *testing.T) {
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
	clk := clock.NewFixed(time.Date(2026, 12, 22, 0, 0, 0, 0, time.UTC))
	app := service.NewApp(cfg, pool, clk, auth.DevInsecure{Now: clk.Now}, slog.New(slog.NewTextHandler(io.Discard, nil)))
	api := httptest.NewServer(Handler(Deps{Log: app.Log, PingDB: func(context.Context) error { return nil }, App: app}))
	defer api.Close()

	call := func(method, path, body, secret string, want int) string {
		t.Helper()
		req, _ := http.NewRequest(method, api.URL+"/api/v1"+path, strings.NewReader(body))
		req.Header.Set("Content-Type", "application/json")
		if secret != "" {
			req.Header.Set("Authorization", "Pairing "+secret)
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
	var p struct{ PairingID, PollSecret string }
	if err := json.Unmarshal([]byte(call("POST", "/pairings", `{"installationId":"pc-install-0001","platform":"DESKTOP",`+
		`"planAlgorithmVersion":1,"schemaVersion":1}`, "", 201)), &p); err != nil {
		t.Fatal(err)
	}
	status := func(query string) (string, time.Duration) {
		t.Helper()
		start := time.Now()
		var out struct{ Status string }
		if err := json.Unmarshal([]byte(call("GET", "/pairings/"+p.PairingID+query, "", p.PollSecret, 200)), &out); err != nil {
			t.Fatal(err)
		}
		return out.Status, time.Since(start)
	}

	// The control: a poll that has seen PENDING waits out its second.
	if got, took := status("?wait=1"); got != "PENDING" || took < 900*time.Millisecond {
		t.Fatalf("a pending poll: %s after %s, want PENDING after a wait", got, took)
	}
	call("POST", "/pairings/"+p.PairingID+"/cancel", "", p.PollSecret, 204)
	if got, took := status("?seen=REJECTED&wait=5"); got != "REJECTED" || took >= 2*time.Second {
		t.Fatalf("an ended pairing: %s after %s, want REJECTED at once", got, took)
	}
}
