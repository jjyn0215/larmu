package config

import (
	"bytes"
	"encoding/base64"
	"fmt"
	"log/slog"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

const (
	testPassword = "s3cret-db-password"
	testJDBC     = "jdbc:postgresql://db-host-secret:5432/alarm"
)

func key(n int) string { return base64.StdEncoding.EncodeToString(bytes.Repeat([]byte{7}, n)) }

func env(extra map[string]string) func(string) string {
	m := map[string]string{"JDBC_URL": testJDBC, "DB_USER": "alarm", "DB_PASSWORD": testPassword, "APP_MASTER_KEY": key(32)}
	for k, v := range extra {
		m[k] = v
	}
	return func(name string) string { return m[name] }
}

func mustParse(t *testing.T, extra map[string]string) (*Config, []string) {
	t.Helper()
	c, w, err := FromLookup(env(extra))
	if err != nil {
		t.Fatalf("FromLookup: %v", err)
	}
	return c, w
}

func mustFail(t *testing.T, extra map[string]string, wantSubstring string) {
	t.Helper()
	_, _, err := FromLookup(env(extra))
	if err == nil {
		t.Fatalf("expected an error containing %q", wantSubstring)
	}
	if !strings.Contains(err.Error(), wantSubstring) {
		t.Fatalf("error %q does not contain %q", err, wantSubstring)
	}
	// Secrets, the database address and file paths never appear in an error (it is logged at startup).
	for _, name := range []string{"APP_MASTER_KEY", "APP_MASTER_KEY_FILE", "DB_PASSWORD", "JDBC_URL", "FIREBASE_CREDENTIALS_B64", "SERVER_PORT"} {
		if v := strings.TrimSpace(extra[name]); len(v) > 3 && strings.Contains(err.Error(), v) {
			t.Fatalf("error %q renders the value of %s", err, name)
		}
	}
}

func TestDefaults(t *testing.T) {
	c, w := mustParse(t, map[string]string{"APP_MASTER_KEY": ""})
	if c.Host != "127.0.0.1" || c.Port != 8080 || c.DeployEnv != "dev" || c.IsProduction() {
		t.Errorf("host/port/env defaults: %s", c)
	}
	if c.AuthVerifier != AuthDisabled || c.PushMode != PushDisabled {
		t.Errorf("auth/push defaults: %s %s", c.AuthVerifier, c.PushMode)
	}
	if !c.WebCookieSecure || !c.WorkerEnabled || c.PollInterval != 20*time.Second || c.SuccessionInactiveAfter != 30*24*time.Hour {
		t.Errorf("flags/durations defaults: %+v", c)
	}
	if len(c.WebOrigins) != 0 || c.RevocationJournalDir != "" || c.FirebaseCredentialsJSON() != nil {
		t.Errorf("optional defaults")
	}
	if len(w) != 1 || w[0] != EphemeralKeyWarning {
		t.Errorf("warnings = %v", w)
	}
	if c.JDBCURL != testJDBC || c.DBUser != "alarm" || c.DBPassword() != testPassword {
		t.Errorf("database settings")
	}
}

func TestBlankIsUnset(t *testing.T) {
	c, _ := mustParse(t, map[string]string{"SERVER_HOST": "  ", "DEPLOY_ENV": "\t", "AUTH_VERIFIER": " "})
	if c.Host != "127.0.0.1" || c.DeployEnv != "dev" || c.AuthVerifier != AuthDisabled {
		t.Errorf("blank values were not treated as unset: %s", c)
	}
	mustFail(t, map[string]string{"DB_PASSWORD": "   "}, "DB_PASSWORD is required")
}

func TestRequired(t *testing.T) {
	for _, name := range []string{"JDBC_URL", "DB_USER", "DB_PASSWORD"} {
		mustFail(t, map[string]string{name: ""}, name+" is required")
	}
}

func TestEnums(t *testing.T) {
	for _, v := range []string{"dev-insecure", "DEV_INSECURE", "Dev-Insecure", "dev_insecure"} {
		if c, _ := mustParse(t, map[string]string{"AUTH_VERIFIER": v}); c.AuthVerifier != AuthDevInsecure {
			t.Errorf("AUTH_VERIFIER=%s -> %s", v, c.AuthVerifier)
		}
	}
	mustFail(t, map[string]string{"AUTH_VERIFIER": "devinsecure"}, "AUTH_VERIFIER must be")
	if c, _ := mustParse(t, map[string]string{"PUSH_SENDER": "Log"}); c.PushMode != PushLog {
		t.Errorf("PUSH_SENDER=Log -> %s", c.PushMode)
	}
	// PushMode.valueOf(uppercase()) has no '-' → '_' step.
	mustFail(t, map[string]string{"PUSH_SENDER": "f-cm"}, "PUSH_SENDER must be")
}

func TestKotlinBooleans(t *testing.T) {
	for v, want := range map[string]bool{"true": true, "TRUE": true, "True": true, "yes": false, "1": false, "false": false, "on": false} {
		c, _ := mustParse(t, map[string]string{"WEB_COOKIE_SECURE": v, "WORKER_ENABLED": v})
		if c.WebCookieSecure != want || c.WorkerEnabled != want {
			t.Errorf("%q -> cookie %v worker %v, want %v", v, c.WebCookieSecure, c.WorkerEnabled, want)
		}
	}
}

func TestIntegers(t *testing.T) {
	if c, _ := mustParse(t, map[string]string{"SERVER_PORT": "+9090", "WORKER_POLL_SECONDS": "1", "SUCCESSION_INACTIVE_DAYS": "7"}); c.Port != 9090 ||
		c.PollInterval != time.Second || c.SuccessionInactiveAfter != 7*24*time.Hour {
		t.Errorf("parsed %+v", c)
	}
	mustFail(t, map[string]string{"SERVER_PORT": " 8080"}, "SERVER_PORT must be an integer")
	mustFail(t, map[string]string{"SERVER_PORT": "80x80"}, "SERVER_PORT must be an integer")
	mustFail(t, map[string]string{"SERVER_PORT": "4294967296"}, "SERVER_PORT must be an integer")
	mustFail(t, map[string]string{"WORKER_POLL_SECONDS": "0"}, "WORKER_POLL_SECONDS must be 1..30")
	mustFail(t, map[string]string{"WORKER_POLL_SECONDS": "31"}, "WORKER_POLL_SECONDS must be 1..30")
	mustFail(t, map[string]string{"SUCCESSION_INACTIVE_DAYS": "0"}, "must be positive")
	mustFail(t, map[string]string{"SUCCESSION_INACTIVE_DAYS": "-3"}, "must be positive")
	// time.Duration ends at about 292 years: larger values (and large negative ones, which wrapped to positive durations
	// before the range check) are refused instead of wrapping. Kotlin's Int.days takes the whole Int range (README 9).
	if c, _ := mustParse(t, map[string]string{"SUCCESSION_INACTIVE_DAYS": "106751"}); c.SuccessionInactiveAfter != 106751*24*time.Hour {
		t.Errorf("106751 days -> %v", c.SuccessionInactiveAfter)
	}
	mustFail(t, map[string]string{"SUCCESSION_INACTIVE_DAYS": "106752"}, "SUCCESSION_INACTIVE_DAYS must be at most 106751")
	mustFail(t, map[string]string{"SUCCESSION_INACTIVE_DAYS": "2147483647"}, "SUCCESSION_INACTIVE_DAYS must be at most 106751")
	mustFail(t, map[string]string{"SUCCESSION_INACTIVE_DAYS": "-2147483648"}, "must be positive")
	mustFail(t, map[string]string{"SUCCESSION_INACTIVE_DAYS": "-1000000000"}, "must be positive")
}

func TestMasterKey(t *testing.T) {
	unpadded := strings.TrimRight(key(32), "=")
	for _, v := range []string{key(32), unpadded, key(64)} {
		mustParse(t, map[string]string{"APP_MASTER_KEY": v})
	}
	mustFail(t, map[string]string{"APP_MASTER_KEY": key(31)}, "master key must be ≥32 bytes")
	mustFail(t, map[string]string{"APP_MASTER_KEY": "replace-with-base64-32-byte-key"}, "master key must be ≥32 bytes")
	mustFail(t, map[string]string{"APP_MASTER_KEY": key(32)[:20] + "\n" + key(32)[20:]}, "master key")
	mustFail(t, map[string]string{"APP_MASTER_KEY": unpadded + "=="}, "master key") // wrong padding count
	mustFail(t, map[string]string{"APP_MASTER_KEY": " " + key(32)}, "master key")   // the env value is not trimmed

	dir := t.TempDir()
	file := filepath.Join(dir, "master.key")
	if err := os.WriteFile(file, []byte("  "+key(32)+"\n"), 0o600); err != nil {
		t.Fatal(err)
	}
	c1, w := mustParse(t, map[string]string{"APP_MASTER_KEY_FILE": file, "APP_MASTER_KEY": key(40)})
	c2, _ := mustParse(t, map[string]string{"APP_MASTER_KEY": key(32)})
	if len(w) != 0 || string(c1.Keys.Audit) != string(c2.Keys.Audit) {
		t.Error("APP_MASTER_KEY_FILE (trimmed) must win over APP_MASTER_KEY")
	}
	mustFail(t, map[string]string{"APP_MASTER_KEY_FILE": filepath.Join(dir, "missing")}, "APP_MASTER_KEY_FILE: cannot read")
}

func TestProductionRules(t *testing.T) {
	mustFail(t, map[string]string{"DEPLOY_ENV": "production", "APP_MASTER_KEY": ""}, "APP_MASTER_KEY_FILE is required in production")
	mustFail(t, map[string]string{"DEPLOY_ENV": "production", "AUTH_VERIFIER": "dev-insecure"}, "dev-insecure auth is not allowed in production")
	c, _ := mustParse(t, map[string]string{"DEPLOY_ENV": "production"})
	if !c.IsProduction() {
		t.Error("production")
	}
}

func TestFirebaseCredentialsRequired(t *testing.T) {
	mustFail(t, map[string]string{"AUTH_VERIFIER": "firebase"}, "FIREBASE_CREDENTIALS_FILE or FIREBASE_CREDENTIALS_B64 is required")
	mustFail(t, map[string]string{"PUSH_SENDER": "fcm"}, "FIREBASE_CREDENTIALS_FILE or FIREBASE_CREDENTIALS_B64 is required")
	mustParse(t, map[string]string{"AUTH_VERIFIER": "firebase", "FIREBASE_CREDENTIALS_FILE": "/run/firebase.json"})
	c, _ := mustParse(t, map[string]string{"PUSH_SENDER": "fcm", "FIREBASE_CREDENTIALS_B64": " " + base64.StdEncoding.EncodeToString([]byte(`{"a":1}`)) + " "})
	if string(c.FirebaseCredentialsJSON()) != `{"a":1}` {
		t.Error("FIREBASE_CREDENTIALS_B64 is trimmed and decoded")
	}
	mustFail(t, map[string]string{"FIREBASE_CREDENTIALS_B64": "not base64!"}, "FIREBASE_CREDENTIALS_B64: not base64")
}

func TestWebOrigins(t *testing.T) {
	c, _ := mustParse(t, map[string]string{"WEB_ORIGINS": " https://larmu.app ,,http://localhost:8088,https://larmu.app "})
	if len(c.WebOrigins) != 2 || !c.AllowsWebOrigin("https://larmu.app") || !c.AllowsWebOrigin("http://localhost:8088") || c.AllowsWebOrigin("https://larmu.app/") {
		t.Errorf("origins = %v", c.WebOrigins)
	}
}

func TestRenderingHidesSecrets(t *testing.T) {
	c, _ := mustParse(t, map[string]string{"FIREBASE_CREDENTIALS_B64": base64.StdEncoding.EncodeToString([]byte("firebase-private-key"))})
	var logged bytes.Buffer
	slog.New(slog.NewJSONHandler(&logged, nil)).Info("starting", "config", c)
	for _, s := range []string{c.String(), fmt.Sprintf("%v", c), fmt.Sprintf("%+v", c), fmt.Sprintf("%#v", c), fmt.Sprintf("%+v", *c), logged.String()} {
		for _, secret := range []string{testPassword, "db-host-secret", "firebase-private-key", key(32)} {
			if strings.Contains(s, secret) {
				t.Errorf("rendering %q contains a secret", s)
			}
		}
	}
	if c.String() != "ServerConfig(host=127.0.0.1, port=8080, env=dev, auth=DISABLED, push=DISABLED, database=<redacted>, keys=<redacted>)" {
		t.Errorf("String = %s", c)
	}
}
