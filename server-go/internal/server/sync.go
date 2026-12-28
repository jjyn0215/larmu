package server

import (
	"net/http"

	"larmu.app/server/internal/api"
	"larmu.app/server/internal/httpx"
	"larmu.app/server/internal/service"
	"larmu.app/server/internal/store"
)

// syncRoutes are REST sync and the device reports (Routes.kt:497-514); GET /events (SSE) comes in G5's next part.
func (rs *routes) syncRoutes(rt *httpx.Router) {
	// GET /sync: the caller, then the cursor (absent 0, else Http.kt parseDecimal, 400 INVALID_CURSOR), then the limit, as
	// Kotlin evaluates page's arguments.
	rt.Handle("GET "+v1+"/sync", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		cursor := int64(0)
		if v, ok := firstQuery(r, "cursor"); ok {
			if cursor, err = parseDecimal(&v, "INVALID_CURSOR"); err != nil {
				return err
			}
		}
		limit, err := pageLimit(r)
		if err != nil {
			return err
		}
		out, err := rs.app.SyncPage(r.Context(), p, cursor, limit)
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusOK, out)
	})
	rt.Handle("GET "+v1+"/sync/snapshot", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		out, err := rs.app.Snapshot(r.Context(), p)
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusOK, out)
	})
	// POST /sync/acks: no CSRF check (principal(api, csrf = false)); a web session or a device that does not ring is refused
	// before the body is read.
	rt.Handle("POST "+v1+"/sync/acks", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principalNoCSRF(r)
		if err != nil {
			return err
		}
		if err := service.RequireNativeAlarmActor(p); err != nil {
			return err
		}
		body, err := httpx.ReadBody(r)
		if err != nil {
			return err
		}
		var batch api.AckBatch
		if err := httpx.DecodeStrict(body, &batch); err != nil {
			return err
		}
		var out api.AckBatchResult
		if err := rs.app.Tx(r.Context(), func(q *store.Queries) error {
			out, err = rs.app.Acks(r.Context(), q, p, batch)
			return err
		}); err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusOK, out)
	})
}
