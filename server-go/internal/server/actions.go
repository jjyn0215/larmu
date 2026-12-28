package server

import (
	"net/http"

	"larmu.app/server/internal/api"
	"larmu.app/server/internal/domain"
	"larmu.app/server/internal/httpx"
	"larmu.app/server/internal/service"
	"larmu.app/server/internal/store"
)

// actionRoutes are the occurrence action and the reads of past and group occurrences (Routes.kt:418-424, 482-494).
func (rs *routes) actionRoutes(rt *httpx.Router) {
	// POST /occurrences/{id}/actions: the platform first (a non-ringing native session is refused before its body is read),
	// then the body strictly, the path ID and a web session's scope, all before the receipt; Actions.kt act checks the rest
	// inside it (the rate limit before the actionId's form).
	rt.Handle("POST "+v1+"/occurrences/{id}/actions", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		if err := service.RequireActionActor(p); err != nil {
			return err
		}
		body, err := httpx.ReadBody(r)
		if err != nil {
			return err
		}
		var req api.OccurrenceActionRequest
		if err := httpx.DecodeStrict(body, &req); err != nil {
			return err
		}
		id, err := pathID(r, "id")
		if err != nil {
			return err
		}
		if err := service.RequireActionScope(p, domain.Scope(req.RequestedScope)); err != nil {
			return err
		}
		return rs.idempotentWrite(w, r, p, string(body), func(q *store.Queries) (service.Stored, error) {
			return jsonStored(rs.app.Act(r.Context(), q, p, id, req, httpx.RequestID(r.Context())))
		})
	})
	rt.Handle("GET "+v1+"/history/me", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		cursor, err := offsetCursor(r)
		if err != nil {
			return err
		}
		limit, err := pageLimit(r)
		if err != nil {
			return err
		}
		out, err := rs.app.History(r.Context(), p, cursor, limit)
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusOK, out)
	})
	// GET /groups/{id}/occurrences: the path ID, the date (400 INVALID_DATE), then in the transaction the cursor, the limit
	// and the prefs, as Kotlin evaluates groupOccurrences' arguments.
	rt.Handle("GET "+v1+"/groups/{id}/occurrences", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		id, err := pathID(r, "id")
		if err != nil {
			return err
		}
		var date *domain.Date
		if v, ok := firstQuery(r, "date"); ok {
			var d api.LocalDate
			if err := d.UnmarshalText([]byte(v)); err != nil {
				return httpx.BadRequest("INVALID_DATE")
			}
			date = &d.Date
		}
		cursor, err := offsetCursor(r)
		if err != nil {
			return err
		}
		limit, err := pageLimit(r)
		if err != nil {
			return err
		}
		out, err := rs.app.GroupOccurrences(r.Context(), p, id, date, cursor, limit, viewQuery(r))
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusOK, out)
	})
}

// offsetCursor is Routes.kt offsetCursor(): absent 0, else Kotlin toIntOrNull at least 0, else 400 INVALID_CURSOR.
func offsetCursor(r *http.Request) (int, error) {
	v, ok := firstQuery(r, "cursor")
	if !ok {
		return 0, nil
	}
	n, ok := kotlinToInt(v)
	if !ok || n < 0 {
		return 0, httpx.BadRequest("INVALID_CURSOR")
	}
	return int(n), nil
}
