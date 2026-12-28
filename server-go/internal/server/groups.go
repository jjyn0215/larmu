package server

import (
	"net/http"
	"strings"

	"github.com/google/uuid"

	"larmu.app/server/internal/api"
	"larmu.app/server/internal/httpx"
	"larmu.app/server/internal/service"
	"larmu.app/server/internal/store"
)

// groupRoutes are the group, invite, member and sharing routes (Routes.kt groupRoutes; GET /groups/{id}/occurrences comes with
// the plan routes). A write route reads, as there, the caller, then the body and its strict decoding, then the path IDs (and
// the query), then the receipt.
func (rs *routes) groupRoutes(rt *httpx.Router) {
	rt.Handle("POST "+v1+"/groups", func(w http.ResponseWriter, r *http.Request) error {
		p, body, err := rs.principalAndBody(r)
		if err != nil {
			return err
		}
		var req api.GroupCreate
		if err := httpx.DecodeStrict(body, &req); err != nil {
			return err
		}
		return rs.idempotentWrite(w, r, p, string(body), func(q *store.Queries) (service.Stored, error) {
			out, err := rs.app.CreateGroup(r.Context(), q, p, req, httpx.RequestID(r.Context()))
			return statusStored(http.StatusCreated, out, err)
		})
	})
	rt.Handle("GET "+v1+"/groups", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		out, err := rs.app.ListGroups(r.Context(), p)
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusOK, out)
	})
	rt.Handle("GET "+v1+"/groups/{id}", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		g, err := pathID(r, "id")
		if err != nil {
			return err
		}
		out, err := rs.app.GroupDetail(r.Context(), p, g)
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusOK, out)
	})
	rt.Handle("PATCH "+v1+"/groups/{id}", func(w http.ResponseWriter, r *http.Request) error {
		p, body, err := rs.principalAndBody(r)
		if err != nil {
			return err
		}
		var req api.GroupUpdate
		if err := httpx.DecodeStrict(body, &req); err != nil {
			return err
		}
		g, err := pathID(r, "id")
		if err != nil {
			return err
		}
		return rs.idempotentWrite(w, r, p, string(body), func(q *store.Queries) (service.Stored, error) {
			return jsonStored(rs.app.UpdateGroup(r.Context(), q, p, g, req, httpx.RequestID(r.Context())))
		})
	})
	rt.Handle("DELETE "+v1+"/groups/{id}", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		g, err := pathID(r, "id")
		if err != nil {
			return err
		}
		return rs.idempotentWrite(w, r, p, "", func(q *store.Queries) (service.Stored, error) {
			return service.NoContent, rs.app.DeleteGroup(r.Context(), q, p, g, httpx.RequestID(r.Context()))
		})
	})
	rt.Handle("POST "+v1+"/groups/{id}/invites", func(w http.ResponseWriter, r *http.Request) error {
		p, raw, err := rs.principalAndBody(r)
		if err != nil {
			return err
		}
		body := string(raw)
		decoded := body
		if strings.TrimFunc(body, isKotlinWhitespace) == "" { // body.ifBlank { "{}" }
			decoded = "{}"
		}
		req := api.NewInviteCreate()
		if err := httpx.DecodeStrict([]byte(decoded), &req); err != nil {
			return err
		}
		g, err := pathID(r, "id")
		if err != nil {
			return err
		}
		return rs.idempotentWrite(w, r, p, body, func(q *store.Queries) (service.Stored, error) {
			out, err := rs.app.CreateInvite(r.Context(), q, p, g, req, httpx.RequestID(r.Context()))
			return statusStored(http.StatusCreated, out, err)
		})
	})
	rt.Handle("POST "+v1+"/invites/preview", func(w http.ResponseWriter, r *http.Request) error {
		p, body, err := rs.principalAndBody(r)
		if err != nil {
			return err
		}
		var req api.InviteToken
		if err := httpx.DecodeStrict(body, &req); err != nil {
			return err
		}
		out, err := rs.app.PreviewInvite(r.Context(), p, req.Token, rs.clientRef(r))
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusOK, out)
	})
	rt.Handle("POST "+v1+"/invites/accept", func(w http.ResponseWriter, r *http.Request) error {
		p, body, err := rs.principalAndBody(r)
		if err != nil {
			return err
		}
		var req api.InviteToken
		if err := httpx.DecodeStrict(body, &req); err != nil {
			return err
		}
		return rs.idempotentWrite(w, r, p, string(body), func(q *store.Queries) (service.Stored, error) {
			return jsonStored(rs.app.AcceptInvite(r.Context(), q, p, req.Token, rs.clientRef(r), httpx.RequestID(r.Context())))
		})
	})
	rt.Handle("GET "+v1+"/groups/{id}/succession-preview", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		g, err := pathID(r, "id")
		if err != nil {
			return err
		}
		out, err := rs.app.SuccessionPreview(r.Context(), p, g)
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusOK, out)
	})
	rt.Handle("GET "+v1+"/groups/{id}/invites", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		g, err := pathID(r, "id")
		if err != nil {
			return err
		}
		out, err := rs.app.ListInvites(r.Context(), p, g)
		if err != nil {
			return err
		}
		return httpx.WriteJSON(w, http.StatusOK, out)
	})
	rt.Handle("DELETE "+v1+"/invites/{id}", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		inviteID, err := pathID(r, "id")
		if err != nil {
			return err
		}
		return rs.idempotentWrite(w, r, p, "", func(q *store.Queries) (service.Stored, error) {
			return service.NoContent, rs.app.RevokeInvite(r.Context(), q, p, inviteID, httpx.RequestID(r.Context()))
		})
	})
	rt.Handle("PATCH "+v1+"/groups/{id}/members/me", func(w http.ResponseWriter, r *http.Request) error {
		p, body, err := rs.principalAndBody(r)
		if err != nil {
			return err
		}
		var req api.SelfMembershipUpdate
		if err := httpx.DecodeStrict(body, &req); err != nil {
			return err
		}
		g, err := pathID(r, "id")
		if err != nil {
			return err
		}
		return rs.idempotentWrite(w, r, p, string(body), func(q *store.Queries) (service.Stored, error) {
			return jsonStored(rs.app.UpdateSelf(r.Context(), q, p, g, req.SuccessorConsent))
		})
	})
	rt.Handle("PATCH "+v1+"/groups/{id}/members/{uid}", func(w http.ResponseWriter, r *http.Request) error {
		p, body, err := rs.principalAndBody(r)
		if err != nil {
			return err
		}
		var req api.MemberRoleUpdate
		if err := httpx.DecodeStrict(body, &req); err != nil {
			return err
		}
		g, err := pathID(r, "id")
		if err != nil {
			return err
		}
		uid, err := pathID(r, "uid")
		if err != nil {
			return err
		}
		return rs.idempotentWrite(w, r, p, string(body), func(q *store.Queries) (service.Stored, error) {
			return jsonStored(rs.app.UpdateRole(r.Context(), q, p, g, uid, req, httpx.RequestID(r.Context())))
		})
	})
	rt.Handle("DELETE "+v1+"/groups/{id}/members/me", func(w http.ResponseWriter, r *http.Request) error {
		p, err := rs.principal(r)
		if err != nil {
			return err
		}
		g, err := pathID(r, "id")
		if err != nil {
			return err
		}
		var successor *uuid.UUID
		if v, ok := firstQuery(r, "successorUserId"); ok {
			id, err := parseUUID(v)
			if err != nil {
				return httpx.BadRequest("INVALID_SUCCESSOR")
			}
			successor = &id
		}
		archive := false
		if v, ok := firstQuery(r, "archive"); ok {
			switch v {
			case "false":
			case "true":
				archive = true
			default:
				return httpx.BadRequest("INVALID_ARCHIVE")
			}
		}
		if archive && successor != nil {
			return httpx.BadRequest("SUCCESSOR_WITH_ARCHIVE")
		}
		return rs.idempotentWrite(w, r, p, "", func(q *store.Queries) (service.Stored, error) {
			return service.NoContent, rs.app.LeaveGroup(r.Context(), q, p, g, successor, archive, httpx.RequestID(r.Context()))
		})
	})
	rt.Handle("PUT "+v1+"/groups/{id}/members/me/sharing", func(w http.ResponseWriter, r *http.Request) error {
		p, body, err := rs.principalAndBody(r)
		if err != nil {
			return err
		}
		var req api.SharingUpdate
		if err := httpx.DecodeStrict(body, &req); err != nil {
			return err
		}
		g, err := pathID(r, "id")
		if err != nil {
			return err
		}
		return rs.idempotentWrite(w, r, p, string(body), func(q *store.Queries) (service.Stored, error) {
			return jsonStored(rs.app.SetSharing(r.Context(), q, p, g, req, httpx.RequestID(r.Context())))
		})
	})
}
