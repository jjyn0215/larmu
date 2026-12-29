package server

import (
	"net/http"
	"time"

	"larmu.app/server/internal/api"
	"larmu.app/server/internal/domain"
	"larmu.app/server/internal/httpx"
	"larmu.app/server/internal/service"
	"larmu.app/server/internal/store"
)

// Deletion status reads per client address (Routes.kt: tryHit("deletion-status:${clientRef}", 30, 60.seconds)).
const (
	deletionStatusPerClient = 30
	deletionStatusWindow    = 60 * time.Second
)

// rightsRoutes are Routes.kt's rights routes (PRD 5.3 열람·이전·탈퇴): reading the data, exporting it and deleting the
// account need a sign-in of the last 10 minutes (D8), checked before the body is read; the export's status timer and the
// deletion's status do not (the latter's capability is its one-time status token, working after the sessions are gone).
func (rs *routes) rightsRoutes(rt *httpx.Router) {
	rt.Handle("GET "+v1+"/account/data", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.reauthenticated(r)
		if err != nil {
			return err
		}
		out, err := rs.app.AccountData(r.Context(), p)
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusOK, out)
	})
	rt.Handle("POST "+v1+"/account/export", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.reauthenticated(r)
		if err != nil {
			return err
		}
		body, err := httpx.ReadBody(r)
		if err != nil {
			return err
		}
		return rs.idempotentWrite(w, r, p, string(body), func(q *store.Queries) (service.Stored, error) {
			out, err := rs.app.RequestExport(r.Context(), q, p, httpx.RequestID(r.Context()))
			return statusStored(http.StatusAccepted, out, err)
		})
	})
	rt.Handle("GET "+v1+"/account/export/{jobId}", func(w http.ResponseWriter, r *http.Request) error {
		// The file itself needs the recent sign-in; 15 minutes after ready it is gone.
		p, err := rs.reauthenticated(r)
		if err != nil {
			return err
		}
		jobID, err := pathID(r, "jobId")
		if err != nil {
			return err
		}
		status, result, err := rs.app.ExportStatus(r.Context(), p, jobID)
		if err != nil {
			return err
		}
		if result == nil {
			return httpx.WriteJSON(w, http.StatusAccepted, status)
		}
		w.Header().Set("Content-Disposition", `attachment; filename="larmu-export.json"`)
		if status.ExpiresAt != nil {
			w.Header().Set("X-Export-Expires-At", domain.FormatInstant(time.Time(*status.ExpiresAt)))
		}
		httpx.WriteRaw(w, http.StatusOK, *result)
		return nil
	})
	rt.Handle("GET "+v1+"/account/export/{jobId}/status", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		jobID, err := pathID(r, "jobId")
		if err != nil {
			return err
		}
		out, err := rs.app.ExportJobStatus(r.Context(), p, jobID)
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusOK, out)
	})
	rt.Handle("POST "+v1+"/account/deletion", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.reauthenticated(r)
		if err != nil {
			return err
		}
		body, err := httpx.ReadBody(r)
		if err != nil {
			return err
		}
		var req api.DeletionRequest
		if err := httpx.DecodeStrict(body, &req); err != nil {
			return err
		}
		if !req.Confirm {
			return httpx.BadRequest("CONFIRMATION_REQUIRED")
		}
		return rs.idempotentWrite(w, r, p, string(body), func(q *store.Queries) (service.Stored, error) {
			out, err := rs.app.RequestDeletion(r.Context(), q, p, req.Successors, httpx.RequestID(r.Context()))
			return statusStored(http.StatusAccepted, out, err)
		})
	})
	rt.Handle("GET "+v1+"/account/deletion/{jobId}", func(w http.ResponseWriter, r *http.Request) error {
		if !rs.app.Limiter.TryHit("deletion-status:"+rs.clientRef(r), deletionStatusPerClient, deletionStatusWindow) {
			return httpx.TooMany("")
		}
		jobID, err := pathID(r, "jobId")
		if err != nil {
			return err
		}
		var token *string
		if t, ok := firstHeader(r, "X-Deletion-Token"); ok {
			token = &t
		}
		out, err := rs.app.DeletionStatus(r.Context(), jobID, token)
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusOK, out)
	})
}

// reauthenticated is principal then requireRecentReauth (401 REAUTH_REQUIRED past the 10-minute window).
func (rs *routes) reauthenticated(r *http.Request) (service.Principal, error) {
	p, err := rs.principal(r)
	if err != nil {
		return service.Principal{}, err
	}
	return p, rs.app.RequireRecentReauth(p)
}
