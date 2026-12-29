package httpx

import (
	"context"
	"encoding/hex"
	"errors"
	"log/slog"
	"net/http"
	"net/url"
	"strconv"
	"strings"

	"larmu.app/server/internal/crypto"
	"larmu.app/server/internal/redact"
)

// HandlerFunc is a route: it writes its answer, or returns an error the router turns into the error body
// (*Error as it is, ErrInvalidRequest as 400 INVALID_REQUEST, anything else as a logged 500 INTERNAL).
type HandlerFunc func(w http.ResponseWriter, r *http.Request) error

// Router dispatches with Go's method and path patterns ("GET /api/v1/alarms/{id}") and answers everything around them
// as the Kotlin server's Ktor routing and StatusPages do (server/.../http/Http.kt installErrors, checked 2026-12-21):
//
//   - every answer carries a fresh X-Request-Id (a client's own is ignored), Cache-Control: no-store and
//     X-Content-Type-Options: nosniff;
//   - an unknown path is 404 NOT_FOUND, a known path with another method 405 METHOD_NOT_ALLOWED (no Allow header), and HEAD
//     or OPTIONS are never routed (405 where the path exists);
//   - empty path segments are ignored ("//api//health" is "/api/health") but a trailing slash, "." or ".." is an ordinary
//     segment, so it matches nothing: Go's own redirect to a cleaned path never happens.
type Router struct {
	mux *http.ServeMux
	log *slog.Logger
	// OnDenied, when set, is told about every 403 and 429 before it is answered (Application.kt records them as audit rows
	// in their own transaction). A panic in it is logged and the answer still goes out.
	OnDenied func(r *http.Request, e *Error)
}

// NewRouter returns an empty router logging to log.
func NewRouter(log *slog.Logger) *Router { return &Router{mux: http.NewServeMux(), log: log} }

// Handle registers a route pattern such as "GET /api/health".
func (rt *Router) Handle(pattern string, h HandlerFunc) {
	rt.mux.Handle(pattern, http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if err := h(w, r); err != nil {
			rt.Fail(w, r, err)
		}
	}))
}

type requestIDKey struct{}

// RequestID is the request's ID, "-" outside a request (Http.kt requestId).
func RequestID(ctx context.Context) string {
	if id, ok := ctx.Value(requestIDKey{}).(string); ok {
		return id
	}
	return "-"
}

type principalKey struct{}

type principalSlot struct{ v any }

// SetPrincipal remembers the request's authenticated caller once every check passed (Routes.kt principal caches it in
// the call's attributes), so OnDenied can name the actor of a later refusal.
func SetPrincipal(ctx context.Context, p any) {
	if s, ok := ctx.Value(principalKey{}).(*principalSlot); ok {
		s.v = p
	}
}

// CachedPrincipal is what SetPrincipal remembered for the request, or nil (Routes.kt cachedPrincipal).
func CachedPrincipal(ctx context.Context) any {
	if s, ok := ctx.Value(principalKey{}).(*principalSlot); ok {
		return s.v
	}
	return nil
}

// newRequestID is a random (version 4) UUID in the canonical lower-case form, as java.util.UUID.randomUUID().
func newRequestID() string {
	b := crypto.RandomBytes(16)
	b[6] = b[6]&0x0f | 0x40
	b[8] = b[8]&0x3f | 0x80
	h := hex.EncodeToString(b)
	return h[0:8] + "-" + h[8:12] + "-" + h[12:16] + "-" + h[16:20] + "-" + h[20:32]
}

func (rt *Router) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	id := newRequestID()
	h := w.Header()
	h.Set("X-Request-Id", id)
	h.Set("Cache-Control", "no-store")
	h.Set("X-Content-Type-Options", "nosniff")
	ctx := context.WithValue(r.Context(), requestIDKey{}, id)
	r = r.WithContext(context.WithValue(ctx, principalKey{}, &principalSlot{}))
	rw := &responseWriter{ResponseWriter: w}
	defer func() {
		if v := recover(); v != nil {
			if v == http.ErrAbortHandler {
				panic(v)
			}
			rt.log.Error("unhandled", "requestId", id, "error", redact.Panic(v, 4, 12))
			if !rw.wrote {
				writeError(rw, id, internal())
			}
		}
	}()
	normalizePath(r)
	handler, pattern := rt.mux.Handler(r)
	switch {
	case pattern == "":
		rt.Fail(rw, r, fallbackError(handler, r))
	case r.Method == http.MethodHead:
		// Go lets GET patterns take HEAD; Ktor answers HEAD with 405 unless a route names it, and none does.
		rt.Fail(rw, r, methodNotAllowed())
	default:
		rt.mux.ServeHTTP(rw, r)
	}
}

// fallbackError tells a ServeMux 405 (the path exists with other methods) from its 404 by running its fallback handler
// into a recorder: it only writes a status and a short text.
func fallbackError(h http.Handler, r *http.Request) *Error {
	rec := &statusRecorder{header: http.Header{}}
	h.ServeHTTP(rec, r)
	if rec.status == http.StatusMethodNotAllowed {
		return methodNotAllowed()
	}
	return NotFound("")
}

type statusRecorder struct {
	header http.Header
	status int
}

func (s *statusRecorder) Header() http.Header         { return s.header }
func (s *statusRecorder) Write(b []byte) (int, error) { return len(b), nil }
func (s *statusRecorder) WriteHeader(status int)      { s.status = status }

// normalizePath rewrites the request path to what Ktor's routing matches: empty segments dropped, one trailing slash kept,
// and "." or ".." segments escaped (%2E) so that ServeMux sees a clean path, matches them as literal text, and does not
// redirect.
func normalizePath(r *http.Request) {
	escaped := r.URL.EscapedPath()
	segments := strings.Split(escaped, "/")
	kept := segments[:0]
	for _, s := range segments {
		if s == "" {
			continue
		}
		if u, err := url.PathUnescape(s); err == nil && (u == "." || u == "..") {
			s = strings.Repeat("%2E", len(u))
		}
		kept = append(kept, s)
	}
	normalized := "/" + strings.Join(kept, "/")
	if len(kept) > 0 && strings.HasSuffix(escaped, "/") {
		normalized += "/"
	}
	if normalized == escaped {
		return
	}
	path, err := url.PathUnescape(normalized)
	if err != nil {
		return
	}
	u := *r.URL
	u.Path, u.RawPath = path, normalized
	r.URL = &u
}

// Fail answers err as the error body (Http.kt StatusPages). A request whose client has gone away (its context ended while
// the handler ran) is not answered and only logged at debug, as the Kotlin server does with ClientGoneException.
func (rt *Router) Fail(w http.ResponseWriter, r *http.Request, err error) {
	id := RequestID(r.Context())
	var e *Error
	switch {
	case errors.As(err, &e):
	case errors.Is(err, ErrInvalidRequest):
		e = invalidRequest()
	case r.Context().Err() != nil && errors.Is(err, context.Canceled):
		rt.log.Debug("client gone", "requestId", id, "error", redact.Error(err))
		return
	default:
		rt.log.Error("unhandled", "requestId", id, "error", redact.Error(err))
		e = internal()
	}
	if (e.Status == http.StatusForbidden || e.Status == http.StatusTooManyRequests) && rt.OnDenied != nil {
		rt.denied(r, e)
	}
	if rw, ok := w.(*responseWriter); ok && rw.wrote {
		// An answer already under way (an event stream) cannot turn into an error answer.
		return
	}
	writeError(w, id, e)
}

func (rt *Router) denied(r *http.Request, e *Error) {
	defer func() {
		if v := recover(); v != nil {
			rt.log.Error("denied hook failed", "requestId", RequestID(r.Context()), "error", redact.Panic(v, 4, 6))
		}
	}()
	rt.OnDenied(r, e)
}

func writeError(w http.ResponseWriter, requestID string, e *Error) {
	body, err := ErrorBody(requestID, e)
	if err != nil {
		body, _ = ErrorBody(requestID, internal())
		e = internal()
	}
	writeBytes(w, e.Status, "application/json", body)
}

// WriteJSON answers v encoded like ProtocolJson.strict, as Ktor's respondText(…, ContentType.Application.Json) does:
// "application/json" without a charset, with a Content-Length.
func WriteJSON(w http.ResponseWriter, status int, v any) error {
	body, err := Encode(v)
	if err != nil {
		return err
	}
	writeBytes(w, status, "application/json", body)
	return nil
}

// WriteRaw answers JSON text already encoded (Http.kt respondRaw: respondText(body, ContentType.Application.Json)).
func WriteRaw(w http.ResponseWriter, status int, body string) {
	writeBytes(w, status, "application/json", []byte(body))
}

// WriteEmpty answers an empty body as respondText("", status) does (a 204 of the idempotent writes).
func WriteEmpty(w http.ResponseWriter, status int) {
	writeBytes(w, status, "text/plain; charset=UTF-8", nil)
}

// WriteText answers plain text as Ktor's respondText(text) does: "text/plain; charset=UTF-8".
func WriteText(w http.ResponseWriter, status int, text string) {
	writeBytes(w, status, "text/plain; charset=UTF-8", []byte(text))
}

func writeBytes(w http.ResponseWriter, status int, contentType string, body []byte) {
	h := w.Header()
	h.Set("Content-Type", contentType)
	h.Set("Content-Length", strconv.Itoa(len(body)))
	w.WriteHeader(status)
	_, _ = w.Write(body)
}

// responseWriter remembers whether the answer has started; Flush and Unwrap keep streaming (http.ResponseController) working.
type responseWriter struct {
	http.ResponseWriter
	wrote bool
}

func (w *responseWriter) WriteHeader(status int) {
	w.wrote = true
	w.ResponseWriter.WriteHeader(status)
}

func (w *responseWriter) Write(b []byte) (int, error) {
	w.wrote = true
	return w.ResponseWriter.Write(b)
}

func (w *responseWriter) Flush() {
	w.wrote = true
	if f, ok := w.ResponseWriter.(http.Flusher); ok {
		f.Flush()
	}
}

// FlushError is Flush with the transport's error (http.ResponseController prefers it): the event stream ends on it.
func (w *responseWriter) FlushError() error {
	w.wrote = true
	return http.NewResponseController(w.ResponseWriter).Flush()
}

func (w *responseWriter) Unwrap() http.ResponseWriter { return w.ResponseWriter }
