package server

import (
	"net/http"
	"unicode"
	"unicode/utf8"

	"github.com/google/uuid"

	"larmu.app/server/internal/api"
	"larmu.app/server/internal/httpx"
	"larmu.app/server/internal/service"
	"larmu.app/server/internal/store"
)

// alarmRoutes are the alarm, participation, binding and import routes (Routes.kt alarmRoutes, deviceRoutes, imports). A
// write route reads, as there, the caller, then the body and its strict decoding, then the path IDs, then the receipt.
func (rs *routes) alarmRoutes(rt *httpx.Router) {
	rt.Handle("POST "+v1+"/alarms", func(w http.ResponseWriter, r *http.Request) error {
		p, body, err := rs.principalAndBody(r)
		if err != nil {
			return err
		}
		var req api.AlarmCreate
		if err := httpx.DecodeStrict(body, &req); err != nil {
			return err
		}
		return rs.idempotentWrite(w, r, p, string(body), func(q *store.Queries) (service.Stored, error) {
			out, err := rs.app.CreateAlarm(r.Context(), q, p, req, httpx.RequestID(r.Context()))
			return statusStored(http.StatusCreated, out, err)
		})
	})
	rt.Handle("GET "+v1+"/alarms", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		var cursor *uuid.UUID
		if v, ok := firstQuery(r, "cursor"); ok {
			id, err := parseUUID(v)
			if err != nil {
				return err
			}
			cursor = &id
		}
		limit, err := pageLimit(r)
		if err != nil {
			return err
		}
		out, err := rs.app.ListAlarms(r.Context(), p, cursor, limit)
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusOK, out)
	})
	rt.Handle("GET "+v1+"/alarms/{id}", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		id, err := pathID(r, "id")
		if err != nil {
			return err
		}
		out, err := rs.app.GetAlarm(r.Context(), p, id)
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusOK, out)
	})
	rt.Handle("GET "+v1+"/alarms/{id}/devices", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		id, err := pathID(r, "id")
		if err != nil {
			return err
		}
		out, err := rs.app.AlarmDevices(r.Context(), p, id)
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusOK, out)
	})
	rt.Handle("PATCH "+v1+"/alarms/{id}", func(w http.ResponseWriter, r *http.Request) error {
		p, body, err := rs.principalAndBody(r)
		if err != nil {
			return err
		}
		var req api.AlarmUpdate
		if err := httpx.DecodeStrict(body, &req); err != nil {
			return err
		}
		id, err := pathID(r, "id")
		if err != nil {
			return err
		}
		return rs.idempotentWrite(w, r, p, string(body), func(q *store.Queries) (service.Stored, error) {
			return jsonStored(rs.app.UpdateAlarm(r.Context(), q, p, id, req, httpx.RequestID(r.Context())))
		})
	})
	// DELETE carries its base revision in the query and is receipted with an empty body (the request body is not read).
	rt.Handle("DELETE "+v1+"/alarms/{id}", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		id, err := pathID(r, "id")
		if err != nil {
			return err
		}
		var text *string
		if v, ok := firstQuery(r, "baseRevision"); ok {
			text = &v
		}
		base, err := parseDecimal(text, "BASE_REVISION_REQUIRED")
		if err != nil {
			return err
		}
		return rs.idempotentWrite(w, r, p, "", func(q *store.Queries) (service.Stored, error) {
			return jsonStored(rs.app.DeleteAlarm(r.Context(), q, p, id, base, httpx.RequestID(r.Context())))
		})
	})
	rt.Handle("PUT "+v1+"/alarms/{id}/participation", func(w http.ResponseWriter, r *http.Request) error {
		p, body, err := rs.principalAndBody(r)
		if err != nil {
			return err
		}
		var req api.ParticipationUpdate
		if err := httpx.DecodeStrict(body, &req); err != nil {
			return err
		}
		id, err := pathID(r, "id")
		if err != nil {
			return err
		}
		return rs.idempotentWrite(w, r, p, string(body), func(q *store.Queries) (service.Stored, error) {
			return jsonStored(rs.app.SetParticipation(r.Context(), q, p, id, req, httpx.RequestID(r.Context())))
		})
	})
	rt.Handle("POST "+v1+"/alarms/{id}/consents/revoke", func(w http.ResponseWriter, r *http.Request) error {
		p, body, err := rs.principalAndBody(r)
		if err != nil {
			return err
		}
		var req api.ConsentRevokeRequest
		if err := httpx.DecodeStrict(body, &req); err != nil {
			return err
		}
		id, err := pathID(r, "id")
		if err != nil {
			return err
		}
		return rs.idempotentWrite(w, r, p, string(body), func(q *store.Queries) (service.Stored, error) {
			return jsonStored(rs.app.RevokeConsent(r.Context(), q, p, id, req.Type, httpx.RequestID(r.Context())))
		})
	})
	rt.Handle("PUT "+v1+"/devices/{id}/alarm-bindings/{alarmId}", func(w http.ResponseWriter, r *http.Request) error {
		p, body, err := rs.principalAndBody(r)
		if err != nil {
			return err
		}
		var req api.BindingUpdate
		if err := httpx.DecodeStrict(body, &req); err != nil {
			return err
		}
		deviceID, err := pathID(r, "id")
		if err != nil {
			return err
		}
		alarmID, err := pathID(r, "alarmId")
		if err != nil {
			return err
		}
		return rs.idempotentWrite(w, r, p, string(body), func(q *store.Queries) (service.Stored, error) {
			return jsonStored(rs.app.SetBinding(r.Context(), q, p, deviceID, alarmID, req))
		})
	})
	rt.Handle("POST "+v1+"/imports", func(w http.ResponseWriter, r *http.Request) error {
		p, body, err := rs.principalAndBody(r)
		if err != nil {
			return err
		}
		var req api.ImportRequest
		if err := httpx.DecodeStrict(body, &req); err != nil {
			return err
		}
		return rs.idempotentWrite(w, r, p, string(body), func(q *store.Queries) (service.Stored, error) {
			return jsonStored(rs.app.Import(r.Context(), q, p, req, httpx.RequestID(r.Context())))
		})
	})
}

// statusStored is an answer of the given status kept in a receipt (Routes.kt: HttpStatusCode.Created to encode(…)).
func statusStored[T any](status int, v T, err error) (service.Stored, error) {
	s, err := jsonStored(v, err)
	s.Status = status
	return s, err
}

// firstQuery is Ktor's queryParameters[name]: the first value of the name, if any.
func firstQuery(r *http.Request, name string) (string, bool) {
	vs, ok := r.URL.Query()[name]
	if !ok || len(vs) == 0 {
		return "", false
	}
	return vs[0], true
}

// parseUUID is Http.kt parseUuid for a value that is not a path parameter (GET /alarms?cursor=): 404 when it is not one.
func parseUUID(v string) (uuid.UUID, error) {
	if len(v) != 36 {
		return uuid.UUID{}, httpx.NotFound("")
	}
	id, err := uuid.Parse(v)
	if err != nil {
		return uuid.UUID{}, httpx.NotFound("")
	}
	return id, nil
}

// parseDecimal is Http.kt parseDecimal: 0 or a decimal without leading zeros up to 19 digits that fits a Long, else 400
// with code.
func parseDecimal(text *string, code string) (int64, error) {
	if text == nil {
		return 0, httpx.BadRequest(code)
	}
	v, err := httpx.ParseDecimalLong(*text)
	if err != nil {
		return 0, httpx.BadRequest(code)
	}
	return int64(v), nil
}

// pageLimit is Routes.kt limit(): absent 50, else Kotlin toIntOrNull in 1..100, else 400 INVALID_LIMIT.
func pageLimit(r *http.Request) (int, error) {
	v, ok := firstQuery(r, "limit")
	if !ok {
		return service.PageDefault, nil
	}
	n, ok := kotlinToInt(v)
	if !ok || n < 1 || n > service.PageMax {
		return 0, httpx.BadRequest("INVALID_LIMIT")
	}
	return int(n), nil
}

// kotlinToInt is Kotlin String.toIntOrNull on the JVM: an optional + or - and then digits by Character.digit, which takes
// every decimal digit of the BMP (Unicode Nd), one UTF-16 unit at a time; nothing else, and within Int.
func kotlinToInt(s string) (int32, bool) {
	if s == "" {
		return 0, false
	}
	neg, i := false, 0
	switch s[0] {
	case '+', '-':
		if len(s) == 1 {
			return 0, false
		}
		neg, i = s[0] == '-', 1
	}
	var n int64
	for _, r := range s[i:] {
		d := bmpDigit(r)
		if d < 0 {
			return 0, false
		}
		n = n*10 + int64(d)
		if n > 1<<31 {
			return 0, false
		}
	}
	if neg {
		n = -n
	}
	if n < -1<<31 || n > 1<<31-1 {
		return 0, false
	}
	return int32(n), true
}

// bmpDigit is Character.digit(c, 10) for one UTF-16 unit: the value of a decimal digit (Nd digits come in runs of ten from
// 0 to 9), -1 for anything else, a code point outside the BMP included (each of its surrogates is no digit).
func bmpDigit(r rune) int {
	if r == utf8.RuneError || r > 0xFFFF || !unicode.Is(unicode.Nd, r) {
		return -1
	}
	start := r
	for start > 0 && unicode.Is(unicode.Nd, start-1) {
		start--
	}
	return int(r-start) % 10
}
