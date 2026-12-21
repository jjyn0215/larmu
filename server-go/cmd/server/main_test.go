package main

import (
	"bytes"
	"context"
	"io"
	"log/slog"
	"net"
	"net/http"
	"net/http/httptest"
	"strconv"
	"strings"
	"sync"
	"testing"
	"time"

	"larmu.app/server/internal/testdb"
)

func TestUnknownCommandDoesNotServe(t *testing.T) {
	var out, errOut bytes.Buffer
	if code := run([]string{"unseal-receipt"}, &out, &errOut); code != 2 || !strings.Contains(errOut.String(), "usage") {
		t.Errorf("exit %d, stderr %q", code, errOut.String())
	}
}

func portOf(t *testing.T, rawURL string) string {
	t.Helper()
	_, port, err := net.SplitHostPort(strings.TrimPrefix(rawURL, "http://"))
	if err != nil {
		t.Fatal(err)
	}
	return port
}

func TestHealthcheck(t *testing.T) {
	status := http.StatusOK
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path != "/api/health/ready" {
			w.WriteHeader(404)
			return
		}
		w.WriteHeader(status)
	}))
	port := portOf(t, srv.URL)
	if code := healthcheck(port); code != 0 {
		t.Errorf("ready: exit %d", code)
	}
	status = http.StatusServiceUnavailable
	if code := healthcheck(port); code != 1 {
		t.Errorf("not ready: exit %d", code)
	}
	srv.Close()
	if code := healthcheck(port); code != 1 {
		t.Errorf("no server: exit %d", code)
	}
	if code := healthcheck("not-a-port"); code != 1 {
		t.Errorf("bad port: exit %d", code)
	}
}

func freePort(t *testing.T) string {
	t.Helper()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer ln.Close()
	return strconv.Itoa(ln.Addr().(*net.TCPAddr).Port)
}

type syncBuffer struct {
	mu sync.Mutex
	b  bytes.Buffer
}

func (s *syncBuffer) Write(p []byte) (int, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.b.Write(p)
}
func (s *syncBuffer) String() string { s.mu.Lock(); defer s.mu.Unlock(); return s.b.String() }

func envOf(m map[string]string) func(string) string { return func(k string) string { return m[k] } }

func TestServeEndToEnd(t *testing.T) {
	pg := testdb.Postgres(t)
	jdbcURL, name := pg.NewDatabase(t)
	pg.WriteHistory(t, name, testdb.Released()...)
	port := freePort(t)
	env := map[string]string{"JDBC_URL": jdbcURL, "DB_USER": pg.User(), "DB_PASSWORD": pg.Password(), "SERVER_PORT": port, "WORKER_ENABLED": "false"}
	logs := &syncBuffer{}
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan error, 1)
	go func() { done <- serve(ctx, slog.New(slog.NewJSONHandler(logs, nil)), envOf(env)) }()

	base := "http://127.0.0.1:" + port
	deadline := time.Now().Add(30 * time.Second)
	for {
		resp, err := http.Get(base + "/api/health/ready")
		if err == nil {
			body, _ := io.ReadAll(resp.Body)
			resp.Body.Close()
			if resp.StatusCode == 200 && string(body) == "ready" {
				break
			}
		}
		if time.Now().After(deadline) {
			cancel()
			t.Fatalf("never ready: %v\n%s", err, logs)
		}
		time.Sleep(100 * time.Millisecond)
	}
	resp, err := http.Get(base + "/api/health")
	if err != nil {
		t.Fatal(err)
	}
	body, _ := io.ReadAll(resp.Body)
	resp.Body.Close()
	if string(body) != "ok" || resp.Header.Get("X-Request-Id") == "" || resp.Header.Get("Cache-Control") != "no-store" {
		t.Errorf("health: %q %v", body, resp.Header)
	}
	if code := healthcheck(port); code != 0 {
		t.Errorf("healthcheck exit %d", code)
	}
	cancel()
	select {
	case err := <-done:
		if err != nil {
			t.Errorf("serve: %v", err)
		}
	case <-time.After(15 * time.Second):
		t.Fatal("no graceful stop")
	}
	out := logs.String()
	if !strings.Contains(out, `"msg":"starting"`) || !strings.Contains(out, `"msg":"shutting down"`) || strings.Contains(out, pg.Password()) || strings.Contains(out, jdbcURL) {
		t.Errorf("logs:\n%s", out)
	}
}

func TestServeRefusesAnotherSchema(t *testing.T) {
	pg := testdb.Postgres(t)
	jdbcURL, name := pg.NewDatabase(t)
	released := testdb.Released()
	pg.WriteHistory(t, name, released[:len(released)-1]...)
	env := map[string]string{"JDBC_URL": jdbcURL, "DB_USER": pg.User(), "DB_PASSWORD": pg.Password(), "SERVER_PORT": freePort(t)}
	err := serve(context.Background(), slog.New(slog.DiscardHandler), envOf(env))
	if err == nil || !strings.Contains(err.Error(), "database schema is at V12, this server needs V13") {
		t.Errorf("serve: %v", err)
	}
}

func TestServeRefusesBadConfigAndDatabase(t *testing.T) {
	err := serve(context.Background(), slog.New(slog.DiscardHandler), envOf(map[string]string{"DB_USER": "a", "DB_PASSWORD": "secret-pw"}))
	if err == nil || !strings.Contains(err.Error(), "JDBC_URL is required") {
		t.Errorf("config: %v", err)
	}
	// Nothing listens there: the first connection fails and startup stops, as Hikari's does; the message is redacted.
	err = serve(context.Background(), slog.New(slog.DiscardHandler), envOf(map[string]string{
		"JDBC_URL": "jdbc:postgresql://127.0.0.1:" + freePort(t) + "/alarm?connectTimeout=2", "DB_USER": "a", "DB_PASSWORD": "secret-pw"}))
	if err == nil || !strings.Contains(err.Error(), "database connection failed") || strings.Contains(err.Error(), "secret-pw") || strings.Contains(err.Error(), "127.0.0.1") {
		t.Errorf("database: %v", err)
	}
}
