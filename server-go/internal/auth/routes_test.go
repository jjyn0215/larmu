package auth_test

import (
	"context"
	"crypto/rand"
	"encoding/base64"
	"encoding/json"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"sort"
	"strings"
	"testing"
	"time"

	"larmu.app/server/internal/auth"
	"larmu.app/server/internal/clock"
	"larmu.app/server/internal/config"
	"larmu.app/server/internal/db"
	"larmu.app/server/internal/server"
	"larmu.app/server/internal/service"
	"larmu.app/server/internal/testdb"
)

const webOrigin = "https://app.example"

// routesWith serves the API with the Firebase verifier v over a fresh database; call posts a JSON body (with the web
// Origin) and answers status, body and Set-Cookie.
func routesWith(t *testing.T, v auth.Verifier) func(path, body string) (int, string, []string) {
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
		"PUSH_SENDER": "disabled", "WEB_ORIGINS": webOrigin}
	cfg, _, err := config.FromLookup(func(k string) string { return env[k] })
	if err != nil {
		t.Fatal(err)
	}
	pool, err := db.Open(context.Background(), cfg.JDBCURL, cfg.DBUser, cfg.DBPassword(), 4)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(pool.Close)
	app := service.NewApp(cfg, pool, clock.NewFixed(time.Date(2026, 12, 22, 0, 0, 0, 0, time.UTC)), v,
		slog.New(slog.NewTextHandler(io.Discard, nil)))
	api := httptest.NewServer(server.Handler(server.Deps{Log: app.Log, PingDB: func(context.Context) error { return nil }, App: app}))
	t.Cleanup(api.Close)
	return func(path, body string) (int, string, []string) {
		t.Helper()
		req, _ := http.NewRequest("POST", api.URL+"/api/v1"+path, strings.NewReader(body))
		req.Header.Set("Content-Type", "application/json")
		req.Header.Set("Origin", webOrigin)
		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		defer resp.Body.Close()
		b, _ := io.ReadAll(resp.Body)
		return resp.StatusCode, string(b), resp.Header.Values("Set-Cookie")
	}
}

func loginBodies(token string) map[string]string {
	return map[string]string{
		"/devices": `{"idToken":"` + token + `","installationId":"install-firebase-1","platform":"ANDROID","alarmEnabled":true,` +
			`"planAlgorithmVersion":1,"schemaVersion":1}`,
		"/account/enroll": `{"idToken":"` + token + `","age16Confirmed":true,"agePolicyVersion":"2026-10","termsVersion":"1",` +
			`"privacyVersion":"1","displayName":"X","uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul"}`,
		"/sessions/web": `{"idToken":"` + token + `"}`,
	}
}

// keysOf is the members of a JSON object body, sorted.
func keysOf(t *testing.T, body string) string {
	t.Helper()
	var m map[string]any
	if err := json.Unmarshal([]byte(body), &m); err != nil {
		t.Fatalf("%q: %v", body, err)
	}
	var out []string
	for k := range m {
		out = append(out, k)
	}
	sort.Strings(out)
	return strings.Join(out, " ")
}

// TestFirebaseLoginRoutes (FirebaseRuntimeTest.kt loginRoutesReturn401WithFirebaseVerifier,
// loginRouteAnswers503WhenKeysAreUnreachable, loginRoutesHideKeyParsingAndUserLookupFailures): the sign-in routes with
// the Firebase verifier. A token the claims refuse is 401 with its code and fetches no key; when the keys or the account
// lookup fail, every sign-in route is 503 AUTH_UNAVAILABLE with code, messageKey and requestId only — no token, no
// upstream detail — and no session cookie.
func TestFirebaseLoginRoutes(t *testing.T) {
	if testing.Short() {
		t.Skip("database test")
	}
	t.Run("refused claims", func(t *testing.T) {
		rig := auth.NewRig(t)
		call := routesWith(t, rig.Verifier())
		for _, c := range []struct{ path, token, code string }{
			{"/devices", "not-a-jwt", "INVALID_ID_TOKEN"},
			{"/account/enroll", rig.Token(func(m map[string]any) { m["exp"] = rig.T0() - 3600 }), "ID_TOKEN_EXPIRED"},
			{"/sessions/web", rig.Token(func(m map[string]any) { m["aud"] = "some-other-project" }), "INVALID_ID_TOKEN"},
		} {
			status, body, cookies := call(c.path, loginBodies(c.token)[c.path])
			if status != 401 || !strings.Contains(body, `"code":"`+c.code+`"`) || len(cookies) != 0 {
				t.Errorf("%s: %d %s %v, want 401 %s", c.path, status, body, cookies, c.code)
			}
		}
		if certs, _, lookups := rig.Counts(); certs != 0 || lookups != 0 {
			t.Errorf("refused tokens fetched %d key documents, %d lookups", certs, lookups)
		}
	})
	for _, c := range []struct {
		name  string
		setup func(auth.Rig)
	}{
		{"keys unreachable", auth.Rig.KeysUnreachable},
		{"keys unreadable", func(r auth.Rig) { r.ServeKeys(`[]`) }},
		{"keys failing", auth.Rig.FailKeys},
		{"lookup unreachable", auth.Rig.LookupUnreachable},
	} {
		t.Run(c.name, func(t *testing.T) {
			rig := auth.NewRig(t)
			c.setup(rig)
			call := routesWith(t, rig.Verifier())
			token := rig.Token(nil)
			for path, body := range loginBodies(token) {
				status, got, cookies := call(path, body)
				if status != 503 || keysOf(t, got) != "code messageKey requestId" ||
					!strings.Contains(got, `"code":"AUTH_UNAVAILABLE"`) || !strings.Contains(got, `"messageKey":"error.auth_unavailable"`) {
					t.Errorf("%s: %d %s", path, status, got)
				}
				for _, leak := range []string{token, "certificate", "Exception", "refused", "googleapis", "127.0.0.1", "uid-1"} {
					if strings.Contains(got, leak) {
						t.Errorf("%s: the answer shows %q: %s", path, leak, got)
					}
				}
				if len(cookies) != 0 {
					t.Errorf("%s: a failed sign-in set %v", path, cookies)
				}
			}
		})
	}
}
