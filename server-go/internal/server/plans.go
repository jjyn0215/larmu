package server

import (
	"net/http"
	"strings"
	"time"

	"larmu.app/server/internal/api"
	"larmu.app/server/internal/httpx"
	"larmu.app/server/internal/service"
)

// planRoutes are the server-computed schedules (Routes.kt:450-473): GET /alarms/{id}/plan, /plan, /ring-plan and /today.
// Each reads, as there, the caller, then the path ID, then from and to; the rendering (displayZoneId, formatLocale,
// hourCycle, uiLanguage) is read inside the transaction (Alarms.kt prefs).
func (rs *routes) planRoutes(rt *httpx.Router) {
	rt.Handle("GET "+v1+"/alarms/{id}/plan", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		id, err := pathID(r, "id")
		if err != nil {
			return err
		}
		from, until, err := planWindow(r)
		if err != nil {
			return err
		}
		out, err := rs.app.AlarmPlan(r.Context(), p, id, from, until, viewQuery(r))
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusOK, out)
	})
	rt.Handle("GET "+v1+"/plan", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		from, until, err := planWindow(r)
		if err != nil {
			return err
		}
		out, err := rs.app.SchedulePlan(r.Context(), p, from, until, viewQuery(r))
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusOK, out)
	})
	rt.Handle("GET "+v1+"/ring-plan", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		from, until, err := planWindow(r)
		if err != nil {
			return err
		}
		out, err := rs.app.RingPlan(r.Context(), p, from, until, viewQuery(r))
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusOK, out)
	})
	rt.Handle("GET "+v1+"/today", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		out, err := rs.app.Today(r.Context(), p, viewQuery(r))
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusOK, out)
	})
}

// planWindow is the from and to of a plan route, from first.
func planWindow(r *http.Request) (from, until *time.Time, err error) {
	if from, err = instantQuery(r, "from"); err != nil {
		return nil, nil, err
	}
	until, err = instantQuery(r, "to")
	return from, until, err
}

// instantQuery is Routes.kt instantParam: the first value of name read as api.InstantIn, else 400 INVALID_<NAME>; nil when
// absent.
func instantQuery(r *http.Request, name string) (*time.Time, error) {
	v, ok := firstQuery(r, name)
	if !ok {
		return nil, nil
	}
	var t api.InstantIn
	if err := t.UnmarshalText([]byte(v)); err != nil {
		return nil, httpx.BadRequest("INVALID_" + strings.ToUpper(name))
	}
	return &t.Time, nil
}

// viewQuery is the rendering the query asks for, each the first value of its name.
func viewQuery(r *http.Request) service.ViewQuery {
	get := func(name string) *string {
		if v, ok := firstQuery(r, name); ok {
			return &v
		}
		return nil
	}
	return service.ViewQuery{Zone: get("displayZoneId"), FormatLocale: get("formatLocale"), HourCycle: get("hourCycle"),
		UILanguage: get("uiLanguage")}
}
