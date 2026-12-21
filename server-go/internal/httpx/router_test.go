package httpx

import (
	"bytes"
	"context"
	"errors"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"regexp"
	"strings"
	"testing"
)

var uuidV4 = regexp.MustCompile(`^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$`)

type testRouter struct {
	*Router
	logs   *bytes.Buffer
	denied []string
}

func newTestRouter() *testRouter {
	logs := &bytes.Buffer{}
	tr := &testRouter{Router: NewRouter(slog.New(slog.NewJSONHandler(logs, &slog.HandlerOptions{Level: slog.LevelDebug}))), logs: logs}
	tr.OnDenied = func(r *http.Request, e *Error) { tr.denied = append(tr.denied, e.Code) }
	tr.Handle("GET /api/health", func(w http.ResponseWriter, r *http.Request) error { WriteText(w, 200, "ok"); return nil })
	tr.Handle("POST /api/v1/items", func(w http.ResponseWriter, r *http.Request) error {
		body, err := ReadBody(r)
		if err != nil {
			return err
		}
		var v struct {
			Name string `json:"name"`
		}
		if err := DecodeStrict(body, &v); err != nil {
			return err
		}
		return WriteJSON(w, http.StatusCreated, map[string]string{"name": v.Name})
	})
	tr.Handle("GET /api/v1/items/{id}", func(w http.ResponseWriter, r *http.Request) error {
		if r.PathValue("id") != "7" {
			return NotFound("")
		}
		WriteText(w, 200, "item")
		return nil
	})
	tr.Handle("GET /panic", func(w http.ResponseWriter, r *http.Request) error { panic(errors.New("secret-panic-detail")) })
	tr.Handle("GET /fail", func(w http.ResponseWriter, r *http.Request) error { return errors.New("secret-error-detail") })
	tr.Handle("GET /forbidden", func(w http.ResponseWriter, r *http.Request) error { return Forbidden("") })
	tr.Handle("GET /limited", func(w http.ResponseWriter, r *http.Request) error { return TooMany("") })
	tr.Handle("GET /streamed", func(w http.ResponseWriter, r *http.Request) error {
		w.WriteHeader(200)
		_, _ = w.Write([]byte("partial"))
		return errors.New("after the answer started")
	})
	tr.Handle("GET /gone", func(w http.ResponseWriter, r *http.Request) error {
		return context.Canceled
	})
	return tr
}

func (tr *testRouter) do(method, target string, body string, header ...string) *httptest.ResponseRecorder {
	r := httptest.NewRequest(method, target, strings.NewReader(body))
	for i := 0; i+1 < len(header); i += 2 {
		r.Header.Set(header[i], header[i+1])
	}
	w := httptest.NewRecorder()
	tr.ServeHTTP(w, r)
	return w
}

func wantError(t *testing.T, w *httptest.ResponseRecorder, status int, code string) {
	t.Helper()
	if w.Code != status {
		t.Fatalf("status %d, want %d (%s)", w.Code, status, w.Body)
	}
	id := w.Header().Get("X-Request-Id")
	want := `{"code":"` + code + `","messageKey":"error.` + strings.ToLower(code) + `","requestId":"` + id + `"}`
	if w.Body.String() != want {
		t.Fatalf("body %s, want %s", w.Body, want)
	}
	if w.Header().Get("Content-Type") != "application/json" || w.Header().Get("Allow") != "" {
		t.Fatalf("headers %v", w.Header())
	}
}

func TestCommonHeaders(t *testing.T) {
	tr := newTestRouter()
	w := tr.do("GET", "/api/health", "", "X-Request-Id", "client-chosen")
	if w.Code != 200 || w.Body.String() != "ok" {
		t.Fatalf("health: %d %s", w.Code, w.Body)
	}
	h := w.Header()
	if !uuidV4.MatchString(h.Get("X-Request-Id")) || h.Get("Cache-Control") != "no-store" || h.Get("X-Content-Type-Options") != "nosniff" {
		t.Errorf("headers %v", h)
	}
	if h.Get("Content-Type") != "text/plain; charset=UTF-8" || h.Get("Content-Length") != "2" {
		t.Errorf("content headers %v", h)
	}
	if other := tr.do("GET", "/api/health", "").Header().Get("X-Request-Id"); other == h.Get("X-Request-Id") {
		t.Error("request IDs repeat")
	}
	// Errors carry the same headers.
	nf := tr.do("GET", "/nope", "")
	if !uuidV4.MatchString(nf.Header().Get("X-Request-Id")) || nf.Header().Get("Cache-Control") != "no-store" || nf.Header().Get("X-Content-Type-Options") != "nosniff" {
		t.Errorf("404 headers %v", nf.Header())
	}
}

// Paths and methods as the Kotlin server answered them on 2026-12-21.
func TestRoutingMatchesKtor(t *testing.T) {
	tr := newTestRouter()
	ok := []string{"/api/health", "//api/health", "/api//health", "///api///health", "/api/heal%74h", "/api/health?x=1", "/api/v1/items/7", "/api//v1/items//7"}
	for _, p := range ok {
		if w := tr.do("GET", p, ""); w.Code != 200 {
			t.Errorf("GET %s: %d %s", p, w.Code, w.Body)
		}
	}
	notFound := []string{"/api/health/", "/api/health//", "/api/./health", "/./api/health", "/api/health/.", "/api/health/..",
		"/api/%2e/health", "/api/v1/../health", "/api/health%2F", "/API/health", "/api/v1", "/api/v1/", "/", "/api/health%20",
		"/api/v1/items/8", "/api/v1/items/..", "/api/v1/items/%2e", "/api/v1/items/7/"}
	for _, p := range notFound {
		t.Run("404 "+p, func(t *testing.T) { wantError(t, tr.do("GET", p, ""), 404, "NOT_FOUND") })
	}
	for _, m := range []string{"POST", "PUT", "DELETE", "OPTIONS", "PATCH"} {
		t.Run("405 "+m, func(t *testing.T) { wantError(t, tr.do(m, "/api/health", ""), 405, "METHOD_NOT_ALLOWED") })
	}
	// A dot segment where a {id} sits still finds the path: another method is 405, as in Ktor.
	wantError(t, tr.do("POST", "/api/v1/items/..", ""), 405, "METHOD_NOT_ALLOWED")
	wantError(t, tr.do("DELETE", "/nope", ""), 404, "NOT_FOUND")

	head := tr.do("HEAD", "/api/health", "")
	if head.Code != 405 || head.Header().Get("Content-Type") != "application/json" {
		t.Errorf("HEAD: %d %v", head.Code, head.Header())
	}
	if head := tr.do("HEAD", "/nope", ""); head.Code != 404 {
		t.Errorf("HEAD unknown: %d", head.Code)
	}
}

func TestNoRedirectOverRealConnection(t *testing.T) {
	srv := httptest.NewServer(newTestRouter())
	defer srv.Close()
	client := &http.Client{CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }}
	for p, want := range map[string]int{"//api/health": 200, "/api/./health": 404, "/api/../api/health": 404, "/api/health/": 404} {
		resp, err := client.Get(srv.URL + p)
		if err != nil {
			t.Fatal(err)
		}
		resp.Body.Close()
		if resp.StatusCode != want {
			t.Errorf("%s: %d, want %d", p, resp.StatusCode, want)
		}
	}
}

func TestErrorMapping(t *testing.T) {
	tr := newTestRouter()
	wantError(t, tr.do("POST", "/api/v1/items", `{"name":"x","extra":1}`), 400, "INVALID_REQUEST")
	wantError(t, tr.do("POST", "/api/v1/items", `{"Name":"x"}`), 400, "INVALID_REQUEST")
	wantError(t, tr.do("POST", "/api/v1/items", `{"name":"`+strings.Repeat("x", MaxBodyChars)+`"}`), 413, "BODY_TOO_LARGE")
	created := tr.do("POST", "/api/v1/items", `{"name":"a&b"}`)
	if created.Code != 201 || created.Body.String() != `{"name":"a&b"}` || created.Header().Get("Content-Type") != "application/json" {
		t.Errorf("created: %d %s %v", created.Code, created.Body, created.Header())
	}

	wantError(t, tr.do("GET", "/forbidden", ""), 403, "FORBIDDEN")
	wantError(t, tr.do("GET", "/limited", ""), 429, "RATE_LIMITED")
	if strings.Join(tr.denied, ",") != "FORBIDDEN,RATE_LIMITED" {
		t.Errorf("denied hook saw %v", tr.denied)
	}

	tr.logs.Reset()
	wantError(t, tr.do("GET", "/fail", ""), 500, "INTERNAL")
	wantError(t, tr.do("GET", "/panic", ""), 500, "INTERNAL")
	logs := tr.logs.String()
	if strings.Count(logs, `"msg":"unhandled"`) != 2 || strings.Contains(logs, "secret") || !strings.Contains(logs, "*errors.errorString") {
		t.Errorf("logs: %s", logs)
	}
	if !strings.Contains(logs, "newTestRouter") {
		t.Errorf("a panic keeps its code locations: %s", logs)
	}

	streamed := tr.do("GET", "/streamed", "")
	if streamed.Code != 200 || streamed.Body.String() != "partial" {
		t.Errorf("an answer under way stays as it is: %d %s", streamed.Code, streamed.Body)
	}
}

func TestClientGoneIsNotAnswered(t *testing.T) {
	tr := newTestRouter()
	ctx, cancel := context.WithCancel(context.Background())
	cancel()
	r := httptest.NewRequest("GET", "/gone", nil).WithContext(ctx)
	w := httptest.NewRecorder()
	tr.logs.Reset()
	tr.ServeHTTP(w, r)
	if w.Body.Len() != 0 || !strings.Contains(tr.logs.String(), `"level":"DEBUG","msg":"client gone"`) {
		t.Errorf("body %q logs %s", w.Body, tr.logs)
	}
	// The same error while the client is still there is a server fault.
	wantError(t, tr.do("GET", "/gone", ""), 500, "INTERNAL")
}

func TestRequestIDInContext(t *testing.T) {
	if RequestID(context.Background()) != "-" {
		t.Error("outside a request")
	}
	tr := NewRouter(slog.New(slog.DiscardHandler))
	var seen string
	tr.Handle("GET /x", func(w http.ResponseWriter, r *http.Request) error {
		seen = RequestID(r.Context())
		WriteText(w, 200, "")
		return nil
	})
	w := httptest.NewRecorder()
	tr.ServeHTTP(w, httptest.NewRequest("GET", "/x", nil))
	if seen == "" || seen != w.Header().Get("X-Request-Id") {
		t.Errorf("context %q header %q", seen, w.Header().Get("X-Request-Id"))
	}
}
