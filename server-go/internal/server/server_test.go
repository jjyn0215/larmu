package server

import (
	"context"
	"errors"
	"log/slog"
	"net/http/httptest"
	"testing"
)

func serve(d Deps, method, path string) *httptest.ResponseRecorder {
	if d.Log == nil {
		d.Log = slog.New(slog.DiscardHandler)
	}
	w := httptest.NewRecorder()
	Handler(d).ServeHTTP(w, httptest.NewRequest(method, path, nil))
	return w
}

func TestHealth(t *testing.T) {
	down := func(context.Context) error { return errors.New("down") }
	w := serve(Deps{PingDB: down}, "GET", "/api/health")
	if w.Code != 200 || w.Body.String() != "ok" || w.Header().Get("Content-Type") != "text/plain; charset=UTF-8" {
		t.Errorf("health answers ok even with the database down: %d %q", w.Code, w.Body)
	}
}

func TestReady(t *testing.T) {
	up := func(context.Context) error { return nil }
	down := func(context.Context) error { return errors.New("down") }
	cases := []struct {
		name   string
		deps   Deps
		status int
		body   string
	}{
		{"database up", Deps{PingDB: up}, 200, "ready"},
		{"database down", Deps{PingDB: down}, 503, "not ready"},
		{"listener down", Deps{PingDB: up, Ready: func() bool { return false }}, 503, "not ready"},
		{"listener up", Deps{PingDB: up, Ready: func() bool { return true }}, 200, "ready"},
	}
	for _, c := range cases {
		w := serve(c.deps, "GET", "/api/health/ready")
		if w.Code != c.status || w.Body.String() != c.body || w.Header().Get("Content-Type") != "text/plain; charset=UTF-8" {
			t.Errorf("%s: %d %q", c.name, w.Code, w.Body)
		}
		if w.Header().Get("X-Request-Id") == "" || w.Header().Get("Cache-Control") != "no-store" {
			t.Errorf("%s: headers %v", c.name, w.Header())
		}
	}
}

func TestNoProductRoutesYet(t *testing.T) {
	up := func(context.Context) error { return nil }
	for _, p := range []string{"/api/v1", "/api/v1/account/profile"} {
		if w := serve(Deps{PingDB: up}, "GET", p); w.Code != 404 {
			t.Errorf("%s: %d", p, w.Code)
		}
	}
	if w := serve(Deps{PingDB: up}, "POST", "/api/health/ready"); w.Code != 405 {
		t.Errorf("POST ready: %d", w.Code)
	}
}
