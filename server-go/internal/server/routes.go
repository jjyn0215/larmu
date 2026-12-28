package server

import (
	"context"
	"log/slog"
	"net/http"
	"net/url"
	"regexp"
	"strings"

	"github.com/google/uuid"

	"larmu.app/server/internal/crypto"
	"larmu.app/server/internal/httpx"
	"larmu.app/server/internal/service"
	"larmu.app/server/internal/store"
)

// routes holds what the /api/v1 handlers share (Routes.kt Api).
type routes struct {
	app *service.App
	log *slog.Logger
}

const v1 = "/api/v1"

// cookieName is the browser session cookie: __Host-la_session, or la_session when WEB_COOKIE_SECURE is off (local http).
func (rs *routes) cookieName() string {
	if rs.app.Cfg.WebCookieSecure {
		return "__Host-la_session"
	}
	return "la_session"
}

// denied records a 403 or 429 in its own transaction, the request's own having rolled back (Application.kt module):
// RATE_LIMITED or AUTHZ_DENIED, the actor when the request had authenticated, and the path.
func (rs *routes) denied(r *http.Request, e *httpx.Error) {
	action := "AUTHZ_DENIED"
	if e.Status == http.StatusTooManyRequests {
		action = "RATE_LIMITED"
	}
	var actor *uuid.UUID
	if p, ok := httpx.CachedPrincipal(r.Context()).(service.Principal); ok {
		actor = &p.UserID
	}
	path := requestPath(r)
	// A failure here is logged and the refusal still goes out (runCatching there).
	err := rs.app.Tx(context.WithoutCancel(r.Context()), func(q *store.Queries) error {
		return rs.app.Audit(r.Context(), q, httpx.RequestID(r.Context()), action, actor, ptr("route"), &path, e.Code)
	})
	if err != nil {
		rs.log.Warn("denied audit failed", "requestId", httpx.RequestID(r.Context()))
	}
}

// requestPath is ApplicationRequest.path(): the URI as received, without the query.
func requestPath(r *http.Request) string {
	path, _, _ := strings.Cut(r.RequestURI, "?")
	return path
}

func ptr[T any](v T) *T { return &v }

// pathID is a path parameter read as Http.kt parseUuid reads it: 36 characters that java.util.UUID.fromString takes and
// writes back the same but for case, i.e. the 8-4-4-4-12 hex form in either case (uuid.Parse at that length, which checks
// the dashes and every digit); anything else is 404 NOT_FOUND.
func pathID(r *http.Request, name string) (uuid.UUID, error) { return parseUUID(r.PathValue(name)) }

var unsafeMethods = map[string]bool{http.MethodPost: true, http.MethodPut: true, http.MethodPatch: true, http.MethodDelete: true}

// expectedUserHeader names the account a request is meant for (Codex H1): a session of another account is 409
// ACCOUNT_MISMATCH, nothing read or written.
const expectedUserHeader = "X-Expected-User"

// principal authenticates the request (Routes.kt principal): Bearer for native sessions, else the cookie. A web session
// on an unsafe method also needs its CSRF token and an allowed Origin. X-Expected-User is checked first of those.
func (rs *routes) principal(r *http.Request) (service.Principal, error) {
	return rs.authenticate(r, true)
}

// principalNoCSRF is principal(api, csrf = false): a web session's unsafe request is taken without its CSRF token and
// Origin (POST /sync/acks, which refuses web sessions after authenticating them).
func (rs *routes) principalNoCSRF(r *http.Request) (service.Principal, error) {
	return rs.authenticate(r, false)
}

func (rs *routes) authenticate(r *http.Request, csrf bool) (service.Principal, error) {
	if p, ok := httpx.CachedPrincipal(r.Context()).(service.Principal); ok {
		return p, nil
	}
	bearer := bearerOf(r)
	var cookie *string
	if bearer == nil {
		cookie = requestCookie(r, rs.cookieName())
	}
	p, err := rs.app.Authenticate(r.Context(), bearer, cookie)
	if err != nil {
		return service.Principal{}, err
	}
	if expected, ok := firstHeader(r, expectedUserHeader); ok && expected != p.UserID.String() {
		return service.Principal{}, httpx.Conflict("ACCOUNT_MISMATCH")
	}
	if csrf && p.Kind == service.Web && unsafeMethods[r.Method] {
		token, ok := firstHeader(r, "X-CSRF-Token")
		if !ok || !crypto.ConstantTimeEquals(token, rs.app.CSRFToken(p.SessionID)) {
			return service.Principal{}, httpx.Forbidden("CSRF_REQUIRED")
		}
		if err := rs.requireWebOrigin(r); err != nil {
			return service.Principal{}, err
		}
	}
	httpx.SetPrincipal(r.Context(), p)
	return p, nil
}

// requireWebOrigin: requests that set or use the session cookie come from an allow-listed Origin (review m-1).
func (rs *routes) requireWebOrigin(r *http.Request) error {
	origin, ok := firstHeader(r, "Origin")
	if !ok {
		return httpx.Forbidden("ORIGIN_REQUIRED")
	}
	if !rs.app.Cfg.AllowsWebOrigin(origin) {
		return httpx.Forbidden("ORIGIN_DENIED")
	}
	return nil
}

// firstHeader is Ktor's request.headers[name]: the first value, present even when empty.
func firstHeader(r *http.Request, name string) (string, bool) {
	v, ok := r.Header[http.CanonicalHeaderKey(name)]
	if !ok || len(v) == 0 {
		return "", false
	}
	return v[0], true
}

// bearerOf is `Authorization: Bearer <token>` (exactly "Bearer " then the token, trimmed), else nil.
func bearerOf(r *http.Request) *string {
	auth, ok := firstHeader(r, "Authorization")
	if !ok || !strings.HasPrefix(auth, "Bearer ") {
		return nil
	}
	t := service.KotlinTrim(strings.TrimPrefix(auth, "Bearer "))
	return &t
}

// Ktor's client cookie header pattern (io.ktor.http parseClientCookiesHeader): names without ; = { } or spaces, a value up
// to the next ; or in double quotes; names starting with $ are skipped and a later cookie of the same name wins.
var cookiePattern = regexp.MustCompile(`(^|;)\s*([^;={}\s]+)\s*(=\s*("[^"]*"|[^;]*))?`)

// requestCookie is call.request.cookies[name]: the raw value from the Cookie header, its quotes removed, URL-decoded
// (CookieEncoding.URI_ENCODING) — a session token is base64url, which decoding leaves as it is.
func requestCookie(r *http.Request, name string) *string {
	header, ok := firstHeader(r, "Cookie")
	if !ok {
		return nil
	}
	var value *string
	for _, m := range cookiePattern.FindAllStringSubmatch(header, -1) {
		if strings.HasPrefix(m[2], "$") || m[2] != name {
			continue
		}
		v := m[4]
		if len(v) >= 2 && strings.HasPrefix(v, `"`) && strings.HasSuffix(v, `"`) {
			v = v[1 : len(v)-1]
		}
		value = &v
	}
	if value == nil {
		return nil
	}
	if decoded, err := url.QueryUnescape(*value); err == nil {
		return &decoded
	}
	return value
}

// clientRef is the keyed reference of the client address for rate limits (Routes.kt clientRef).
func (rs *routes) clientRef(r *http.Request) string { return httpx.ClientRef(rs.app.Keys.Audit, r) }

// idempotentWrite runs block under the request's Idempotency-Key receipt and answers the stored or fresh result
// (Routes.kt idempotentWrite): Idempotency-Replayed: true on a replay, an empty 204 or the JSON body.
func (rs *routes) idempotentWrite(w http.ResponseWriter, r *http.Request, p service.Principal, body string,
	block func(q *store.Queries) (service.Stored, error)) error {
	var key *string
	if k, ok := firstHeader(r, "Idempotency-Key"); ok {
		key = &k
	}
	hash := service.RequestHash(r.Method, r.RequestURI, body)
	var stored service.Stored
	err := rs.app.Tx(r.Context(), func(q *store.Queries) error {
		var err error
		stored, err = rs.app.Idempotent(r.Context(), q, p.UserID, key, hash, httpx.RequestID(r.Context()),
			func() (service.Stored, error) { return block(q) })
		return err
	})
	if err != nil {
		return err
	}
	if stored.Replayed {
		w.Header().Set("Idempotency-Replayed", "true")
	}
	if stored.Status == http.StatusNoContent {
		httpx.WriteEmpty(w, stored.Status)
		return nil
	}
	httpx.WriteRaw(w, stored.Status, stored.Body)
	return nil
}
