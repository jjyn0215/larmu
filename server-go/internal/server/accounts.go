package server

import (
	"net/http"
	"strings"

	"larmu.app/server/internal/api"
	"larmu.app/server/internal/httpx"
	"larmu.app/server/internal/service"
	"larmu.app/server/internal/store"
)

// accountRoutes are the account routes of G3 (Routes.kt accountRoutes): enrolment and the profile.
func (rs *routes) accountRoutes(rt *httpx.Router) {
	rt.Handle("POST "+v1+"/account/enroll", func(w http.ResponseWriter, r *http.Request) error {
		body, err := httpx.ReadBody(r)
		if err != nil {
			return err
		}
		req := api.NewEnrollRequest()
		if err := httpx.DecodeStrict(body, &req); err != nil {
			return err
		}
		profile, err := rs.app.Enroll(r.Context(), req, rs.clientRef(r), httpx.RequestID(r.Context()))
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusOK, profile)
	})
	rt.Handle("GET "+v1+"/account/profile", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		profile, err := rs.app.Profile(r.Context(), p)
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusOK, profile)
	})
}

// deviceRoutes are the device and session routes of G3 (Routes.kt deviceRoutes).
func (rs *routes) deviceRoutes(rt *httpx.Router) {
	rt.Handle("POST "+v1+"/devices", func(w http.ResponseWriter, r *http.Request) error {
		body, err := httpx.ReadBody(r)
		if err != nil {
			return err
		}
		var req api.DeviceRegistration
		if err := httpx.DecodeStrict(body, &req); err != nil {
			return err
		}
		out, err := rs.app.RegisterDevice(r.Context(), req, rs.clientRef(r), httpx.RequestID(r.Context()))
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusCreated, out)
	})
	rt.Handle("POST "+v1+"/sessions/web", func(w http.ResponseWriter, r *http.Request) error {
		if err := rs.requireWebOrigin(r); err != nil {
			return err
		}
		body, err := httpx.ReadBody(r)
		if err != nil {
			return err
		}
		var req api.WebSessionRequest
		if err := httpx.DecodeStrict(body, &req); err != nil {
			return err
		}
		out, token, err := rs.app.WebSession(r.Context(), req.IDToken, req.DeviceName, rs.clientRef(r), httpx.RequestID(r.Context()))
		if err != nil {
			return err
		}
		w.Header().Add("Set-Cookie", rs.sessionCookie(token))
		return httpx.WriteJSON(w, http.StatusCreated, out)
	})
	rt.Handle("GET "+v1+"/sessions/csrf", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		if p.Kind != service.Web {
			return httpx.BadRequest("NOT_A_WEB_SESSION")
		}
		return httpx.WriteJSON(w, http.StatusOK, api.CsrfResponse{CSRFToken: rs.app.CSRFToken(p.SessionID)})
	})
	rt.Handle("POST "+v1+"/sessions/reauth", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		body, err := httpx.ReadBody(r)
		if err != nil {
			return err
		}
		var req api.ReauthRequest
		if err := httpx.DecodeStrict(body, &req); err != nil {
			return err
		}
		out, err := rs.app.Reauth(r.Context(), p, req.IDToken, httpx.RequestID(r.Context()))
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusOK, out)
	})
	rt.Handle("POST "+v1+"/sessions/refresh", func(w http.ResponseWriter, r *http.Request) error {
		// U14: the handler authenticates itself (no receipt; a lost answer is replayed from the old session row). The body is
		// read so an oversized one is refused like elsewhere.
		if _, err := httpx.ReadBody(r); err != nil {
			return err
		}
		var key *string
		if k, ok := firstHeader(r, "Idempotency-Key"); ok {
			key = &k
		}
		answer, replayed, err := rs.app.RefreshSession(r.Context(), bearerOf(r), key, httpx.RequestID(r.Context()))
		if err != nil {
			return err
		}
		if replayed {
			w.Header().Set("Idempotency-Replayed", "true")
		}
		httpx.WriteRaw(w, http.StatusOK, answer)
		return nil
	})
	rt.Handle("POST "+v1+"/sessions/revoke", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		raw, err := httpx.ReadBody(r)
		if err != nil {
			return err
		}
		body := string(raw)
		decoded := body
		if strings.TrimFunc(body, isKotlinWhitespace) == "" { // body.ifBlank { "{}" }
			decoded = "{}"
		}
		req := api.NewSessionRevokeRequest()
		if err := httpx.DecodeStrict([]byte(decoded), &req); err != nil {
			return err
		}
		if p.Kind == service.Web {
			w.Header().Add("Set-Cookie", rs.clearedCookie())
		}
		return rs.idempotentWrite(w, r, p, body, func(q *store.Queries) (service.Stored, error) {
			if err := rs.app.RevokeSessions(r.Context(), q, p, req.Scope, httpx.RequestID(r.Context())); err != nil {
				return service.Stored{}, err
			}
			return service.NoContent, nil
		})
	})
}

func isKotlinWhitespace(r rune) bool { return service.KotlinTrim(string(r)) == "" }

// sessionCookie is the browser's session cookie (Routes.kt setWebSessionCookie): HttpOnly, SameSite=Strict, 7 days, path /,
// Secure unless WEB_COOKIE_SECURE is off, rendered as Ktor's renderSetCookieHeader writes a RAW-encoded cookie.
func (rs *routes) sessionCookie(token string) string {
	parts := []string{rs.cookieName() + "=" + token, "Max-Age=604800", "Path=/"}
	if rs.app.Cfg.WebCookieSecure {
		parts = append(parts, "Secure")
	}
	return strings.Join(append(parts, "HttpOnly", "SameSite=Strict", "$x-enc=RAW"), "; ")
}

// clearedCookie is the logout's cookie (POST /sessions/revoke of a browser): empty, Max-Age=0, path /, HttpOnly, no SameSite
// (the Kotlin server's answer as the parity harness recorded it).
func (rs *routes) clearedCookie() string {
	parts := []string{rs.cookieName() + "=", "Max-Age=0", "Path=/"}
	if rs.app.Cfg.WebCookieSecure {
		parts = append(parts, "Secure")
	}
	return strings.Join(append(parts, "HttpOnly", "$x-enc=URI_ENCODING"), "; ")
}
