package server

import (
	"bufio"
	"context"
	"crypto/rand"
	"encoding/base64"
	"encoding/json"
	"io"
	"log/slog"
	"net"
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

// pipeListener serves connections made by Dial over net.Pipe: no kernel buffer, so a client that stops reading blocks the
// server's next write at once (a dead phone whose TCP window filled up, without waiting to fill one).
type pipeListener struct {
	conns  chan net.Conn
	closed chan struct{}
}

func newPipeListener() *pipeListener {
	return &pipeListener{conns: make(chan net.Conn), closed: make(chan struct{})}
}

func (l *pipeListener) Accept() (net.Conn, error) {
	select {
	case c := <-l.conns:
		return c, nil
	case <-l.closed:
		return nil, net.ErrClosed
	}
}

func (l *pipeListener) Close() error {
	select {
	case <-l.closed:
	default:
		close(l.closed)
	}
	return nil
}

func (l *pipeListener) Addr() net.Addr { return &net.TCPAddr{IP: net.IPv4(127, 0, 0, 1)} }

func (l *pipeListener) Dial() net.Conn {
	client, server := net.Pipe()
	l.conns <- tcpAddrConn{server}
	return client
}

// tcpAddrConn gives the pipe a TCP peer address, as the client address reader expects.
type tcpAddrConn struct{ net.Conn }

func (tcpAddrConn) RemoteAddr() net.Addr {
	return &net.TCPAddr{IP: net.IPv4(127, 0, 0, 1), Port: 40000}
}

// TestStalledStreamsGiveSlotsBack (review G5 2): three streams whose client stopped reading hold the user's three slots
// only until a write has been blocked for frameWriteTimeout (Kotlin: Netty's WriteTimeoutHandler(10)); then a fourth opens.
func TestStalledStreamsGiveSlotsBack(t *testing.T) {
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
	log := slog.New(slog.NewTextHandler(io.Discard, nil))
	app := service.NewApp(cfg, pool, clock.System{}, auth.DevInsecure{Now: time.Now}, log)
	handler := Handler(Deps{Log: log, PingDB: func(context.Context) error { return nil }, App: app})

	beat, write := heartbeatEvery, frameWriteTimeout
	heartbeatEvery, frameWriteTimeout = 20*time.Millisecond, time.Second
	defer func() { heartbeatEvery, frameWriteTimeout = beat, write }()

	api := httptest.NewServer(handler)
	defer api.Close()
	call := func(method, path, body string) (int, string) {
		t.Helper()
		req, _ := http.NewRequest(method, api.URL+"/api/v1"+path, strings.NewReader(body))
		req.Header.Set("Content-Type", "application/json")
		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		defer resp.Body.Close()
		b, _ := io.ReadAll(resp.Body)
		return resp.StatusCode, string(b)
	}
	if code, body := call("POST", "/account/enroll", `{"idToken":"dev:alice","termsVersion":"terms-2026-10","privacyVersion":"privacy-2026-10",`+
		`"displayName":"Alice","uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul"}`); code != 200 {
		t.Fatalf("enroll %d %s", code, body)
	}
	code, body := call("POST", "/devices", `{"idToken":"dev:alice","installationId":"inst-alice-01","platform":"ANDROID",`+
		`"planAlgorithmVersion":1,"schemaVersion":1,"alarmEnabled":true}`)
	if code != 201 {
		t.Fatalf("sign in %d", code)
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

	pipes := newPipeListener()
	stalled := &http.Server{Handler: handler}
	go func() { _ = stalled.Serve(pipes) }()
	defer stalled.Close()
	for i := 0; i < 3; i++ {
		c := pipes.Dial()
		defer c.Close()
		if _, err := io.WriteString(c, "GET /api/v1/events HTTP/1.1\r\nHost: larmu.test\r\nAuthorization: Bearer "+token+"\r\n\r\n"); err != nil {
			t.Fatal(err)
		}
		// Read the answer's head and the first frame, then never read again.
		br := bufio.NewReader(c)
		status, err := br.ReadString('\n')
		if err != nil || !strings.HasPrefix(status, "HTTP/1.1 200") {
			t.Fatalf("stream %d: %q %v", i, status, err)
		}
		for line := ""; !strings.HasPrefix(line, "retry: 15000"); {
			if line, err = br.ReadString('\n'); err != nil {
				t.Fatalf("stream %d: %v", i, err)
			}
		}
	}

	fourth := func() int {
		req, _ := http.NewRequest("GET", api.URL+"/api/v1/events", nil)
		req.Header.Set("Authorization", "Bearer "+token)
		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		resp.Body.Close() // a 200 stream ends when its client goes
		return resp.StatusCode
	}
	if code := fourth(); code != 429 {
		t.Fatalf("a fourth stream beside three stalled ones: %d, want 429 (the slots are held)", code)
	}
	for deadline := time.Now().Add(10 * time.Second); ; time.Sleep(50 * time.Millisecond) {
		if code := fourth(); code == 200 {
			break
		} else if time.Now().After(deadline) {
			t.Fatalf("a fourth stream after the write timeout: %d, want 200 (the stalled streams kept their slots)", code)
		}
	}
}
