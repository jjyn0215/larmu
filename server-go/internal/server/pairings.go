package server

import (
	"net/http"
	"slices"
	"strings"
	"time"

	"github.com/google/uuid"

	"larmu.app/server/internal/api"
	"larmu.app/server/internal/httpx"
	"larmu.app/server/internal/service"
	"larmu.app/server/internal/store"
)

// pairingRoutes is Routes.kt pairingRoutes (M10 QR sign-in): the PC's calls carry no session (its poll secret instead),
// the phone's its native session. Not cookie routes: no CSRF/Origin for the PC; a web session reaching the phone's routes
// is refused by the service (U16), after the usual web CSRF check. Every committed change wakes the PC's long-poll.
//
// A browser's QR sign-in (web-qr): POST /pairings/web and the completion of a WEB pairing need an allowed Origin, as
// POST /sessions/web does; the completion then sets that cookie. Polling and cancelling are the poll secret's, as for a PC.
func (rs *routes) pairingRoutes(rt *httpx.Router) {
	rt.Handle("POST "+v1+"/pairings", func(w http.ResponseWriter, r *http.Request) error {
		body, err := httpx.ReadBody(r)
		if err != nil {
			return err
		}
		var req api.PairingCreate
		if err := httpx.DecodeStrict(body, &req); err != nil {
			return err
		}
		out, err := rs.app.CreatePairing(r.Context(), req, rs.clientRef(r), rs.clientNetworkRef(r), httpx.RequestID(r.Context()))
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusCreated, out)
	})
	rt.Handle("POST "+v1+"/pairings/web", func(w http.ResponseWriter, r *http.Request) error {
		if err := rs.requireWebOrigin(r); err != nil {
			return err
		}
		body, err := httpx.ReadBody(r)
		if err != nil {
			return err
		}
		// receiveBody().ifBlank { "{}" }: a blank body is an empty request.
		if strings.TrimFunc(string(body), isKotlinWhitespace) == "" {
			body = []byte("{}")
		}
		var req api.WebPairingCreate
		if err := httpx.DecodeStrict(body, &req); err != nil {
			return err
		}
		out, err := rs.app.CreateWebPairing(r.Context(), req, rs.clientRef(r), rs.clientNetworkRef(r), httpx.RequestID(r.Context()))
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusCreated, out)
	})
	rt.Handle("GET "+v1+"/pairings/{id}", func(w http.ResponseWriter, r *http.Request) error {
		id, err := pathID(r, "id")
		if err != nil {
			return err
		}
		wait := 0
		if v, ok := firstQuery(r, "wait"); ok {
			n, ok := kotlinToInt(v)
			if !ok || n < 0 || n > service.PairingMaxWaitSeconds {
				return httpx.BadRequest("INVALID_WAIT")
			}
			wait = int(n)
		}
		seen := api.PairingPending
		if v, ok := firstQuery(r, "seen"); ok {
			i := slices.IndexFunc(api.PairingStates, func(s api.PairingState) bool { return string(s) == v })
			if i < 0 {
				return httpx.BadRequest("INVALID_SEEN")
			}
			seen = api.PairingStates[i]
		}
		out, err := rs.app.PairingStatusOf(r.Context(), id, pairingSecret(r), seen, time.Duration(wait)*time.Second, rs.clientNetworkRef(r))
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusOK, out)
	})
	rt.Handle("POST "+v1+"/pairings/preview", func(w http.ResponseWriter, r *http.Request) error {
		p, body, err := rs.principalAndBody(r)
		if err != nil {
			return err
		}
		var req api.PairingToken
		if err := httpx.DecodeStrict(body, &req); err != nil {
			return err
		}
		var id uuid.UUID
		var out api.PairingPreview
		if err := rs.app.Tx(r.Context(), func(q *store.Queries) error {
			var err error
			id, out, err = rs.app.PreviewPairing(r.Context(), q, p, req.QrToken, rs.clientNetworkRef(r), httpx.RequestID(r.Context()))
			return err
		}); err != nil {
			return err
		}
		rs.app.WakePairing(id)
		return httpx.WriteJSON(w, http.StatusOK, out)
	})
	rt.Handle("POST "+v1+"/pairings/approve", func(w http.ResponseWriter, r *http.Request) error {
		p, body, err := rs.principalAndBody(r)
		if err != nil {
			return err
		}
		var req api.PairingApprove
		if err := httpx.DecodeStrict(body, &req); err != nil {
			return err
		}
		var woken *uuid.UUID
		err = rs.idempotentWrite(w, r, p, string(body), func(q *store.Queries) (service.Stored, error) {
			woken = nil
			approval, err := rs.app.ApprovePairing(r.Context(), q, p, req, httpx.RequestID(r.Context()))
			if err != nil {
				return service.Stored{}, err
			}
			woken = &approval.PairingID
			// A wrong code ends the pairing for good, so the 422 is committed (and replayed for the same key) like an answer.
			if approval.CodeMismatch {
				b, err := httpx.ErrorBody(httpx.RequestID(r.Context()), httpx.Policy("PAIRING_CODE_MISMATCH"))
				return service.Stored{Status: http.StatusUnprocessableEntity, Body: string(b)}, err
			}
			return jsonStored(approval.Status, nil)
		})
		// Only after the commit, as Kotlin wakes after idempotentWrite returned (a failed commit throws before it).
		if err == nil && woken != nil {
			rs.app.WakePairing(*woken)
		}
		return err
	})
	rt.Handle("POST "+v1+"/pairings/{id}/complete", func(w http.ResponseWriter, r *http.Request) error {
		id, err := pathID(r, "id")
		if err != nil {
			return err
		}
		done, err := rs.app.CompletePairing(r.Context(), id, pairingSecret(r), rs.clientNetworkRef(r), httpx.RequestID(r.Context()),
			func() error { return rs.requireWebOrigin(r) })
		if err != nil {
			return err
		}
		if done.Web != nil {
			w.Header().Add("Set-Cookie", rs.sessionCookie(done.Token))
			return httpx.WriteJSON(w, http.StatusCreated, done.Web)
		}
		return httpx.WriteJSON(w, http.StatusCreated, done.Device)
	})
	rt.Handle("POST "+v1+"/pairings/{id}/cancel", func(w http.ResponseWriter, r *http.Request) error {
		id, err := pathID(r, "id")
		if err != nil {
			return err
		}
		if secret := pairingSecret(r); secret != nil {
			if err := rs.app.CancelPairingByRequester(r.Context(), id, secret, rs.clientNetworkRef(r), httpx.RequestID(r.Context())); err != nil {
				return err
			}
			// respondText("", NoContent): Ktor still writes the text content type.
			httpx.WriteEmpty(w, http.StatusNoContent)
		} else {
			p, err := rs.principal(r)
			if err != nil {
				return err
			}
			// The receipt's request hash is over an empty body, whatever the request carried (Routes.kt).
			if err := rs.idempotentWrite(w, r, p, "", func(q *store.Queries) (service.Stored, error) {
				return service.NoContent, rs.app.CancelPairingByApprover(r.Context(), q, p, id, httpx.RequestID(r.Context()))
			}); err != nil {
				return err
			}
		}
		rs.app.WakePairing(id)
		return nil
	})
}

// pairingSecret is `Authorization: Pairing <pollSecret>` (the first value starting with "Pairing ", trimmed as Kotlin trims):
// the PC's proof of its own pairing.
func pairingSecret(r *http.Request) *string {
	auth, ok := firstHeader(r, "Authorization")
	if !ok || !strings.HasPrefix(auth, "Pairing ") {
		return nil
	}
	s := service.KotlinTrim(strings.TrimPrefix(auth, "Pairing "))
	return &s
}

// clientNetworkRef is the keyed reference of the client's network (Routes.kt clientNetworkRef).
func (rs *routes) clientNetworkRef(r *http.Request) string {
	return httpx.ClientNetworkRef(rs.app.Keys.Audit, r)
}
