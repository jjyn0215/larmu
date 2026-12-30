package main

import (
	"bytes"
	"context"
	"encoding/base64"
	"log/slog"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
)

// goZoneinfoZip is the zip of the Go running the tests (what the image ships as $ZONEINFO); it fails in CI and skips
// elsewhere when there is none.
func goZoneinfoZip(t *testing.T) string {
	t.Helper()
	out, err := exec.Command("go", "env", "GOROOT").Output()
	path := filepath.Join(strings.TrimSpace(string(out)), "lib", "time", "zoneinfo.zip")
	if _, statErr := os.Stat(path); err != nil || statErr != nil {
		if os.Getenv("CI") != "" {
			t.Fatalf("no Go zoneinfo.zip at %q: %v %v", path, err, statErr)
		}
		t.Skipf("no Go zoneinfo.zip at %q", path)
	}
	return path
}

// serve checks the tzdb before anything else (ADR 0042): a $ZONEINFO that does not serve every zone stops the start, and
// production needs one; a good one is logged and the start goes on (here to a database that is not there).
func TestServeChecksTzdb(t *testing.T) {
	zip := goZoneinfoZip(t)
	key := base64.StdEncoding.EncodeToString(bytes.Repeat([]byte{7}, 32))
	base := func(extra map[string]string) map[string]string {
		env := map[string]string{"JDBC_URL": "jdbc:postgresql://127.0.0.1:" + freePort(t) + "/alarm?connectTimeout=2", "DB_USER": "a",
			"DB_PASSWORD": "secret-pw", "APP_MASTER_KEY": key, "WORKER_ENABLED": "false"}
		for k, v := range extra {
			env[k] = v
		}
		return env
	}
	broken := filepath.Join(t.TempDir(), "zoneinfo.zip")
	if err := os.WriteFile(broken, []byte("not a zip"), 0o600); err != nil {
		t.Fatal(err)
	}
	for _, c := range []struct {
		name string
		env  map[string]string
		want string
	}{
		{"production without ZONEINFO", map[string]string{"DEPLOY_ENV": "production"}, "tzdb: ZONEINFO is not set"},
		{"a broken zip", map[string]string{"ZONEINFO": broken}, "tzdb: ZONEINFO " + broken + " is not a zip"},
		{"a missing zip in production", map[string]string{"DEPLOY_ENV": "production", "ZONEINFO": broken + ".none"}, "tzdb: ZONEINFO"},
	} {
		err := serve(context.Background(), slog.New(slog.DiscardHandler), envOf(base(c.env)))
		if err == nil || !strings.Contains(err.Error(), c.want) {
			t.Errorf("%s: %v, want %q", c.name, err, c.want)
		}
	}
	for _, c := range []struct {
		name string
		env  map[string]string
		log  string
	}{
		{"Go's zip in production", map[string]string{"DEPLOY_ENV": "production", "ZONEINFO": zip}, `"msg":"tzdb","source":"` + zip + `","tzdb":"`},
		{"none outside production", nil, `tzdb: ZONEINFO is not set: zones come from the system's tzdb`},
	} {
		var logs bytes.Buffer
		err := serve(context.Background(), slog.New(slog.NewJSONHandler(&logs, nil)), envOf(base(c.env)))
		if err == nil || !strings.Contains(err.Error(), "database connection failed") {
			t.Errorf("%s: %v, want the start to go on to the database", c.name, err)
		}
		if !strings.Contains(logs.String(), c.log) {
			t.Errorf("%s: no %q in\n%s", c.name, c.log, logs.String())
		}
	}
}

func TestCheckZoneNames(t *testing.T) {
	zip := goZoneinfoZip(t)
	in := "Asia/Seoul\nEST\nSystemV/EST5\n\n" + strings.Repeat("A", maxZoneNameLine+1) + "\nUS/Eastern\n"
	var out, errOut bytes.Buffer
	if code := checkZoneNames(nil, strings.NewReader(in), &out, &errOut, envOf(map[string]string{"ZONEINFO": zip})); code != 0 {
		t.Fatalf("exit %d: %s", code, errOut.String())
	}
	want := "ok\tAsia/Seoul\nwrite-refused\tEST\nunknown\tSystemV/EST5\nunknown\t\nunknown\t" + strings.Repeat("A", maxZoneNameLine+1) + "\nok\tUS/Eastern\n"
	if out.String() != want {
		t.Errorf("got\n%q\nwant\n%q", out.String(), want)
	}
	out.Reset()
	errOut.Reset()
	if code := checkZoneNames([]string{"extra"}, strings.NewReader(""), &out, &errOut, envOf(nil)); code != 2 || !strings.Contains(errOut.String(), "usage") {
		t.Errorf("an argument: exit %d, %q", code, errOut.String())
	}
	errOut.Reset()
	if code := checkZoneNames(nil, strings.NewReader("Asia/Seoul\n"), &out, &errOut, envOf(map[string]string{"ZONEINFO": zip + ".none"})); code != 1 ||
		!strings.Contains(errOut.String(), "tzdb:") {
		t.Errorf("a missing zip: exit %d, %q", code, errOut.String())
	}
	// Through run, as the rehearsal calls it (stdin is the process's).
	if code := run([]string{"check-zone-names", "x"}, &out, &errOut); code != 2 {
		t.Errorf("run with an argument: exit %d", code)
	}
}
