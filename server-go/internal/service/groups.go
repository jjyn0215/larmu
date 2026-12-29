package service

import (
	"context"
	"fmt"
	"slices"
	"strconv"
	"strings"
	"sync"
	"time"
	"unicode/utf16"
	"unicode/utf8"

	"github.com/google/uuid"

	"larmu.app/server/internal/api"
	"larmu.app/server/internal/crypto"
	"larmu.app/server/internal/domain"
	"larmu.app/server/internal/httpx"
	"larmu.app/server/internal/store"
)

// Groups, invites, members and sharing (service/Groups.kt). Lock order for every membership or ownership change, as there:
// the group row, then membership rows, then users rows (emit).

const (
	// successionPreviewPerHour is how many succession previews one user may ask for per hour (SUCCESSION_PREVIEW_PER_HOUR).
	successionPreviewPerHour = 20
	// invitePreviewPerHour is how many times one account may read one invite's preview per hour (INVITE_PREVIEW_PER_HOUR).
	invitePreviewPerHour = 30
	// successionPreviewTTL is how long a succession preview answer is kept unless the membership changes.
	successionPreviewTTL = 24 * time.Hour
	// inviteListSpan is the longest invite TTL: GET /groups/{id}/invites lists those created within it.
	inviteListSpan = 7 * 24 * time.Hour
	// groupDeleted is the MEMBERSHIP_ENDED reason of an Owner who deleted the group (GROUP_DELETED).
	groupDeleted = "GROUP_DELETED"
	// FetchRoleChanged is SyncFetchReason.ROLE_CHANGED.
	FetchRoleChanged = "ROLE_CHANGED"
)

// successionPreviews is Groups.kt previews: (owner, group) → the last answer; per process, a restart only means one fresh
// computation.
type successionPreviews struct {
	mu sync.Mutex
	m  map[[2]uuid.UUID]cachedPreview
}

type cachedPreview struct {
	membership string
	at         time.Time
	preview    api.SuccessionPreview
}

func (c *successionPreviews) get(key [2]uuid.UUID) (cachedPreview, bool) {
	c.mu.Lock()
	defer c.mu.Unlock()
	v, ok := c.m[key]
	return v, ok
}

func (c *successionPreviews) put(key [2]uuid.UUID, v cachedPreview, now time.Time) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.m == nil {
		c.m = map[[2]uuid.UUID]cachedPreview{}
	}
	if len(c.m) > 10_000 {
		for k, e := range c.m {
			if now.Sub(e.at) >= successionPreviewTTL {
				delete(c.m, k)
			}
		}
	}
	c.m[key] = v
}

func (c *successionPreviews) remove(key [2]uuid.UUID) {
	c.mu.Lock()
	defer c.mu.Unlock()
	delete(c.m, key)
}

// ---------------------------------------------------------------- rows

func groupRow(ctx context.Context, q *store.Queries, groupID uuid.UUID, forUpdate bool) (*store.Group, error) {
	var g store.Group
	var err error
	if forUpdate {
		g, err = q.GroupByIDForUpdate(ctx, groupID)
	} else {
		g, err = q.GroupByID(ctx, groupID)
	}
	if found, err := noRows(err); err != nil || !found {
		return nil, err
	}
	return &g, nil
}

// loadMembership is Core.kt loadMembership: the row, ended or not.
func loadMembership(ctx context.Context, q *store.Queries, groupID, userID uuid.UUID, forUpdate bool) (*store.Membership, error) {
	var m store.Membership
	var err error
	if forUpdate {
		m, err = q.MembershipOfForUpdate(ctx, store.MembershipOfForUpdateParams{GroupID: groupID, UserID: userID})
	} else {
		m, err = q.MembershipOf(ctx, store.MembershipOfParams{GroupID: groupID, UserID: userID})
	}
	if found, err := noRows(err); err != nil || !found {
		return nil, err
	}
	return &m, nil
}

// lockedActiveMembership is Core.kt activeMembership(forUpdate = true): the row locked, then nil when it has ended.
func lockedActiveMembership(ctx context.Context, q *store.Queries, groupID, userID uuid.UUID) (*store.Membership, error) {
	m, err := loadMembership(ctx, q, groupID, userID, true)
	if err != nil || m == nil || m.RemovedAt != nil {
		return nil, err
	}
	return m, nil
}

func memberRole(m *store.Membership) api.GroupRole { return api.GroupRole(m.Role) }

// requireMember is a current member or 404: non-members never learn whether a group exists.
func requireMember(ctx context.Context, q *store.Queries, p Principal, groupID uuid.UUID, forUpdate bool) (*store.Membership, error) {
	var m *store.Membership
	var err error
	if forUpdate {
		m, err = lockedActiveMembership(ctx, q, groupID, p.UserID)
	} else {
		m, err = activeMembership(ctx, q, groupID, p.UserID)
	}
	if err != nil {
		return nil, err
	}
	if m == nil {
		return nil, httpx.NotFound("")
	}
	return m, nil
}

// requireManager is an Owner or Admin (a Member is 403 ROLE_REQUIRED) of a group still there (404) and not archived (422
// GROUP_ARCHIVED); the group row is locked.
func requireManager(ctx context.Context, q *store.Queries, p Principal, groupID uuid.UUID) (*store.Membership, *store.Group, error) {
	m, err := requireMember(ctx, q, p, groupID, false)
	if err != nil {
		return nil, nil, err
	}
	if memberRole(m) == api.RoleMember {
		return nil, nil, httpx.Forbidden("ROLE_REQUIRED")
	}
	g, err := groupRow(ctx, q, groupID, true)
	if err != nil {
		return nil, nil, err
	}
	if g == nil {
		return nil, nil, httpx.NotFound("")
	}
	if g.ArchivedAt != nil {
		return nil, nil, httpx.Policy("GROUP_ARCHIVED")
	}
	return m, g, nil
}

// groupDto is m's view of the group; a group deleted meanwhile is 404.
func (a *App) groupDto(ctx context.Context, q *store.Queries, groupID uuid.UUID, m *store.Membership) (api.GroupDto, error) {
	g, err := groupRow(ctx, q, groupID, false)
	if err != nil {
		return api.GroupDto{}, err
	}
	if g == nil {
		return api.GroupDto{}, httpx.NotFound("")
	}
	return a.dtoOf(ctx, q, *g, m)
}

func (a *App) dtoOf(ctx context.Context, q *store.Queries, g store.Group, m *store.Membership) (api.GroupDto, error) {
	members, err := q.ActiveMembers(ctx, g.ID)
	if err != nil {
		return api.GroupDto{}, err
	}
	out := api.GroupDto{GroupID: g.ID.String(), Name: g.Name, Revision: api.Dec(g.Revision), Role: memberRole(m), MemberCount: len(members),
		Archived: g.ArchivedAt != nil, MembershipEpoch: api.Dec(m.MembershipEpoch), ShareResponse: m.ShareResponse,
		ShareRevision: api.Dec(m.ShareRevision), SuccessorConsent: m.SuccessorConsent, Color: g.Color}
	if memberRole(m) == api.RoleOwner {
		if out.OwnerChange, err = ownerChange(ctx, q, g); err != nil {
			return api.GroupDto{}, err
		}
	}
	return out, nil
}

// ownerChange is why the viewing Owner has the group; the previous Owner's current name only while that account is active.
func ownerChange(ctx context.Context, q *store.Queries, g store.Group) (*api.OwnerChangeDto, error) {
	if g.OwnerChangedAt == nil || g.OwnerChangeReason == nil {
		return nil, nil
	}
	switch *g.OwnerChangeReason {
	case "AUTO_LEFT", "AUTO_DELETED", "TRANSFER":
	default:
		return nil, nil
	}
	out := &api.OwnerChangeDto{At: api.Instant(*g.OwnerChangedAt), Reason: api.OwnerChangeReason(*g.OwnerChangeReason)}
	if g.PreviousOwnerID != nil {
		u, err := q.UserNameAndStatus(ctx, *g.PreviousOwnerID)
		found, err := noRows(err)
		if err != nil {
			return nil, err
		}
		if found && u.DeletionStatus == "ACTIVE" {
			out.FromDisplayName = u.DisplayName
		}
	}
	return out, nil
}

// validColor is an orb color index 0..5 or none (400 INVALID_COLOR).
func validColor(color *int32) (*int16, error) {
	if color == nil {
		return nil, nil
	}
	if *color < 0 || *color > 5 {
		return nil, httpx.BadRequest("INVALID_COLOR")
	}
	c := int16(*color)
	return &c, nil
}

// validGroupName is Groups.kt validGroupName: trimmed (String.trim), 1..60 code points, no ISO control character.
func validGroupName(name string) (string, error) {
	t := kotlinTrim(name)
	n := utf8.RuneCountInString(t)
	if n < 1 || n > 60 || strings.ContainsFunc(t, isISOControl) {
		return "", httpx.BadRequest("INVALID_GROUP_NAME")
	}
	return t, nil
}

// compareUTF16 is String.compareTo: by UTF-16 code units.
func compareUTF16(a, b string) int {
	x, y := utf16.Encode([]rune(a)), utf16.Encode([]rune(b))
	return slices.Compare(x, y)
}

func (a *App) activeGroupCount(ctx context.Context, q *store.Queries, userID uuid.UUID) (int64, error) {
	return q.CountActiveGroupsOfUser(ctx, userID)
}

// ---------------------------------------------------------------- groups

// CreateGroup is POST /groups (Groups.kt create): the name (400 INVALID_GROUP_NAME), the color (400 INVALID_COLOR), then under
// the user row lock the plan's group limit (422 GROUP_LIMIT_EXCEEDED); the creator is its Owner.
func (a *App) CreateGroup(ctx context.Context, q *store.Queries, p Principal, req api.GroupCreate, requestID string) (api.GroupDto, error) {
	name, err := validGroupName(req.Name)
	if err != nil {
		return api.GroupDto{}, err
	}
	color, err := validColor(req.Color)
	if err != nil {
		return api.GroupDto{}, err
	}
	if _, err := q.UserByIDForUpdate(ctx, p.UserID); err != nil {
		return api.GroupDto{}, err
	}
	count, err := a.activeGroupCount(ctx, q, p.UserID)
	if err != nil {
		return api.GroupDto{}, err
	}
	limits, err := a.entitlements(ctx, q, p.UserID)
	if err != nil {
		return api.GroupDto{}, err
	}
	if count >= int64(limits.GroupsPerUser) {
		return api.GroupDto{}, httpx.Policy("GROUP_LIMIT_EXCEEDED")
	}
	now := a.Now()
	id := a.NewID()
	if err := q.InsertGroup(ctx, store.InsertGroupParams{ID: id, Name: name, Color: color, CreatedAt: now}); err != nil {
		return api.GroupDto{}, err
	}
	if err := q.InsertMembership(ctx, store.InsertMembershipParams{GroupID: id, UserID: p.UserID, Role: string(api.RoleOwner), JoinedAt: now}); err != nil {
		return api.GroupDto{}, err
	}
	if err := a.Audit(ctx, q, requestID, "GROUP_CREATE", &p.UserID, ptr("group"), ptr(id.String()), "OK"); err != nil {
		return api.GroupDto{}, err
	}
	m, err := activeMembership(ctx, q, id, p.UserID)
	if err != nil {
		return api.GroupDto{}, err
	}
	return a.groupDto(ctx, q, id, m)
}

// ListGroups is GET /groups: the caller's groups by name (String order, stable), and the plan's group limit.
func (a *App) ListGroups(ctx context.Context, p Principal) (api.GroupList, error) {
	var out api.GroupList
	err := a.ReadTx(ctx, func(q *store.Queries) error {
		ms, err := q.ActiveMembershipsOfUser(ctx, p.UserID)
		if err != nil {
			return err
		}
		out.Groups = []api.GroupDto{}
		for i := range ms {
			g, err := groupRow(ctx, q, ms[i].GroupID, false)
			if err != nil {
				return err
			}
			if g == nil {
				continue // deleted after its membership was read
			}
			dto, err := a.dtoOf(ctx, q, *g, &ms[i])
			if err != nil {
				return err
			}
			out.Groups = append(out.Groups, dto)
		}
		slices.SortStableFunc(out.Groups, func(x, y api.GroupDto) int { return compareUTF16(x.Name, y.Name) })
		limits, err := a.entitlements(ctx, q, p.UserID)
		out.GroupLimit = limits.GroupsPerUser
		return err
	})
	return out, err
}

// GroupDetail is GET /groups/{id}: the members by role, then name (stable).
func (a *App) GroupDetail(ctx context.Context, p Principal, groupID uuid.UUID) (api.GroupDetail, error) {
	var out api.GroupDetail
	err := a.ReadTx(ctx, func(q *store.Queries) error {
		var err error
		out, err = a.detail(ctx, q, p, groupID)
		return err
	})
	return out, err
}

func (a *App) detail(ctx context.Context, q *store.Queries, p Principal, groupID uuid.UUID) (api.GroupDetail, error) {
	m, err := requireMember(ctx, q, p, groupID, false)
	if err != nil {
		return api.GroupDetail{}, err
	}
	members, err := q.ActiveMembers(ctx, groupID)
	if err != nil {
		return api.GroupDetail{}, err
	}
	ids := make([]uuid.UUID, len(members))
	for i, n := range members {
		ids[i] = n.UserID
	}
	rows, err := q.UserDisplayNames(ctx, ids)
	if err != nil {
		return api.GroupDetail{}, err
	}
	names := make(map[uuid.UUID]string, len(rows))
	for _, r := range rows {
		if r.DisplayName != nil {
			names[r.ID] = *r.DisplayName
		}
	}
	list := make([]api.GroupMemberDto, len(members))
	for i, n := range members {
		list[i] = api.GroupMemberDto{UserID: n.UserID.String(), DisplayName: names[n.UserID], Role: api.GroupRole(n.Role), JoinedAt: api.Instant(n.JoinedAt)}
	}
	slices.SortStableFunc(list, func(x, y api.GroupMemberDto) int {
		if c := x.Role.Ordinal() - y.Role.Ordinal(); c != 0 {
			return c
		}
		return compareUTF16(x.DisplayName, y.DisplayName)
	})
	dto, err := a.groupDto(ctx, q, groupID, m)
	if err != nil {
		return api.GroupDetail{}, err
	}
	return api.GroupDetail{Group: dto, Members: list}, nil
}

// UpdateGroup is PATCH /groups/{id} (Groups.kt update): a manager of a live group, the color (400), the base revision (409
// with the current one), then the name (400); an absent color keeps the stored one.
func (a *App) UpdateGroup(ctx context.Context, q *store.Queries, p Principal, groupID uuid.UUID, req api.GroupUpdate, requestID string) (api.GroupDto, error) {
	m, g, err := requireManager(ctx, q, p, groupID)
	if err != nil {
		return api.GroupDto{}, err
	}
	color, err := validColor(req.Color)
	if err != nil {
		return api.GroupDto{}, err
	}
	if g.Revision != int64(req.BaseRevision) {
		return api.GroupDto{}, revisionConflict(g.Revision)
	}
	name, err := validGroupName(req.Name)
	if err != nil {
		return api.GroupDto{}, err
	}
	if err := q.UpdateGroup(ctx, store.UpdateGroupParams{ID: groupID, Name: name, Revision: g.Revision + 1, UpdatedAt: a.Now(), Color: color}); err != nil {
		return api.GroupDto{}, err
	}
	if err := notifyGroup(ctx, q, groupID); err != nil {
		return api.GroupDto{}, err
	}
	if err := a.Audit(ctx, q, requestID, "GROUP_UPDATE", &p.UserID, ptr("group"), ptr(groupID.String()), "OK"); err != nil {
		return api.GroupDto{}, err
	}
	return a.groupDto(ctx, q, groupID, m)
}

// DeleteGroup is DELETE /groups/{id} (Groups.kt delete): the Owner (403 OWNER_REQUIRED) alone (422 GROUP_NOT_EMPTY) in a group
// not archived (422 GROUP_ARCHIVED). Its alarms are tombstoned and the membership ended first, the Owner's other devices get
// a user-wide SYNC_FETCH_HINT(RESYNC), then the rows go.
func (a *App) DeleteGroup(ctx context.Context, q *store.Queries, p Principal, groupID uuid.UUID, requestID string) error {
	g, err := groupRow(ctx, q, groupID, true)
	if err != nil {
		return err
	}
	if g == nil {
		return httpx.NotFound("")
	}
	m, err := requireMember(ctx, q, p, groupID, true)
	if err != nil {
		return err
	}
	if memberRole(m) != api.RoleOwner {
		return httpx.Forbidden("OWNER_REQUIRED")
	}
	if g.ArchivedAt != nil {
		return httpx.Policy("GROUP_ARCHIVED")
	}
	members, err := q.ActiveMembers(ctx, groupID)
	if err != nil {
		return err
	}
	for _, n := range members {
		if n.UserID != p.UserID {
			return httpx.Policy("GROUP_NOT_EMPTY")
		}
	}
	if err := a.archive(ctx, q, groupID, true); err != nil {
		return err
	}
	if err := a.endMembership(ctx, q, groupID, p.UserID, groupDeleted, true, nil); err != nil {
		return err
	}
	if err := a.EmitFetchHint(ctx, q, p.UserID, FetchResync, groupID, g.Revision+1,
		EventSpec{Push: PushAlarmDevices, ExcludeDevice: &p.DeviceID}); err != nil {
		return err
	}
	if err := purgeGroup(ctx, q, groupID); err != nil {
		return err
	}
	a.previews.remove([2]uuid.UUID{p.UserID, groupID})
	return a.Audit(ctx, q, requestID, "GROUP_DELETE", &p.UserID, ptr("group"), ptr(groupID.String()), "OK")
}

// purgeGroup hard-deletes a group: its alarms with all that cascades from them, its invites, every membership period, the row.
func purgeGroup(ctx context.Context, q *store.Queries, groupID uuid.UUID) error {
	if err := q.DeleteAlarmsOfGroup(ctx, &groupID); err != nil {
		return err
	}
	for _, del := range []func(context.Context, uuid.UUID) error{q.DeleteInvitesOfGroup, q.DeleteMembershipsOfGroup, q.DeleteGroup} {
		if err := del(ctx, groupID); err != nil {
			return err
		}
	}
	return nil
}

// ---------------------------------------------------------------- invites

// CreateInvite is POST /groups/{id}/invites (Groups.kt createInvite): a manager of a live group; TTL 1..168 hours and uses
// 1..the group's member limit (400 INVALID_INVITE). The raw token is answered once, only its HMAC is kept.
func (a *App) CreateInvite(ctx context.Context, q *store.Queries, p Principal, groupID uuid.UUID, req api.InviteCreate, requestID string) (api.InviteCreated, error) {
	if _, _, err := requireManager(ctx, q, p, groupID); err != nil {
		return api.InviteCreated{}, err
	}
	if req.TTLHours < 1 || req.TTLHours > 168 {
		return api.InviteCreated{}, httpx.BadRequest("INVALID_INVITE")
	}
	limits, err := a.groupEntitlements(ctx, q, groupID)
	if err != nil {
		return api.InviteCreated{}, err
	}
	if req.MaxUses < 1 || int(req.MaxUses) > limits.MembersPerGroup {
		return api.InviteCreated{}, httpx.BadRequest("INVALID_INVITE")
	}
	now := a.Now()
	token := crypto.Token(16)
	id := a.NewID()
	expires := now.Add(time.Duration(req.TTLHours) * time.Hour)
	if err := q.InsertInvite(ctx, store.InsertInviteParams{ID: id, GroupID: groupID, CodeHmac: crypto.HMACHex(a.Keys.Invite, token),
		CreatorID: &p.UserID, CreatedAt: now, ExpiresAt: expires, MaxUses: req.MaxUses}); err != nil {
		return api.InviteCreated{}, err
	}
	if err := notifyGroup(ctx, q, groupID); err != nil {
		return api.InviteCreated{}, err
	}
	if err := a.Audit(ctx, q, requestID, "INVITE_CREATE", &p.UserID, ptr("invite"), ptr(id.String()), "OK"); err != nil {
		return api.InviteCreated{}, err
	}
	return api.InviteCreated{InviteID: id.String(), Token: token, ExpiresAt: api.Instant(expires), MaxUses: req.MaxUses}, nil
}

// RevokeInvite is DELETE /invites/{id}: the invite (404), its group's current member (404) who manages it (403 ROLE_REQUIRED);
// revoking twice is fine. An archived group's invite is revoked already.
func (a *App) RevokeInvite(ctx context.Context, q *store.Queries, p Principal, inviteID uuid.UUID, requestID string) error {
	inv, err := q.InviteByIDForUpdate(ctx, inviteID)
	if found, err := noRows(err); err != nil {
		return err
	} else if !found {
		return httpx.NotFound("")
	}
	m, err := activeMembership(ctx, q, inv.GroupID, p.UserID)
	if err != nil {
		return err
	}
	if m == nil {
		return httpx.NotFound("")
	}
	if memberRole(m) == api.RoleMember {
		return httpx.Forbidden("ROLE_REQUIRED")
	}
	if inv.RevokedAt == nil {
		now := a.Now()
		if err := q.RevokeInvite(ctx, store.RevokeInviteParams{ID: inviteID, RevokedAt: &now}); err != nil {
			return err
		}
	}
	if err := notifyGroup(ctx, q, inv.GroupID); err != nil {
		return err
	}
	return a.Audit(ctx, q, requestID, "INVITE_REVOKE", &p.UserID, ptr("invite"), ptr(inviteID.String()), "OK")
}

// ListInvites is GET /groups/{id}/invites (Owner or Admin, 403 ROLE_REQUIRED): invites created within 7 days, newest first, at
// most 100, metadata only.
func (a *App) ListInvites(ctx context.Context, p Principal, groupID uuid.UUID) (api.InviteList, error) {
	var out api.InviteList
	err := a.ReadTx(ctx, func(q *store.Queries) error {
		m, err := requireMember(ctx, q, p, groupID, false)
		if err != nil {
			return err
		}
		if memberRole(m) == api.RoleMember {
			return httpx.Forbidden("ROLE_REQUIRED")
		}
		rows, err := q.RecentInvites(ctx, store.RecentInvitesParams{GroupID: groupID, CreatedAt: a.Now().Add(-inviteListSpan)})
		if err != nil {
			return err
		}
		var creators []uuid.UUID
		for _, r := range rows {
			if r.CreatorID != nil && !slices.Contains(creators, *r.CreatorID) {
				creators = append(creators, *r.CreatorID)
			}
		}
		names := map[uuid.UUID]*string{}
		if len(creators) > 0 {
			users, err := q.UserDisplayNames(ctx, creators)
			if err != nil {
				return err
			}
			for _, u := range users {
				names[u.ID] = u.DisplayName
			}
		}
		out.Invites = make([]api.InviteDto, len(rows))
		for i, r := range rows {
			dto := api.InviteDto{InviteID: r.ID.String(), CreatedAt: api.Instant(r.CreatedAt), ExpiresAt: api.Instant(r.ExpiresAt),
				MaxUses: r.MaxUses, UsedCount: r.UsedCount, Revoked: r.RevokedAt != nil}
			if r.CreatorID != nil {
				dto.CreatorDisplayName = names[*r.CreatorID]
			}
			out.Invites[i] = dto
		}
		return nil
	})
	return out, err
}

// The failure budget of invite lookups, per user and per client address; the token never appears in logs or URLs.
func (a *App) checkInviteFailures(p Principal, ip string) error {
	if a.Limiter.Count("invite-fail-user:"+p.UserID.String(), 15*time.Minute) >= 5 || a.Limiter.Count("invite-fail-ip:"+ip, 15*time.Minute) >= 20 {
		return httpx.TooMany("")
	}
	return nil
}

func (a *App) recordInviteFailure(p Principal, ip string) {
	a.Limiter.TryHit("invite-fail-user:"+p.UserID.String(), 1_000, 15*time.Minute)
	a.Limiter.TryHit("invite-fail-ip:"+ip, 1_000, 15*time.Minute)
}

// validInvite is Groups.kt validInvite: the failure budget (429), the token's length 16..64 UTF-16 units and its HMAC (404
// INVITE_NOT_FOUND, counted as a failure), not revoked or expired (410 INVITE_EXPIRED).
func (a *App) validInvite(ctx context.Context, q *store.Queries, p Principal, token, ip string, now time.Time) (store.Invite, error) {
	if err := a.checkInviteFailures(p, ip); err != nil {
		return store.Invite{}, err
	}
	if n := utf16Len(token); n < 16 || n > 64 {
		a.recordInviteFailure(p, ip)
		return store.Invite{}, httpx.NotFound("INVITE_NOT_FOUND")
	}
	inv, err := q.InviteByCode(ctx, crypto.HMACHex(a.Keys.Invite, token))
	found, err := noRows(err)
	if err != nil {
		return store.Invite{}, err
	}
	if !found {
		a.recordInviteFailure(p, ip)
		return store.Invite{}, httpx.NotFound("INVITE_NOT_FOUND")
	}
	if inv.RevokedAt != nil || !now.Before(inv.ExpiresAt) {
		return store.Invite{}, httpx.Gone("INVITE_EXPIRED")
	}
	return inv, nil
}

// orbIndex is the group's orb colour 0..5: the stored colour, else the group ID's last 4 hex digits mod 6.
func orbIndex(color *int16, groupID string) int {
	if color != nil && *color >= 0 && *color <= 5 {
		return int(*color)
	}
	var hex []rune
	for _, r := range groupID {
		if r >= '0' && r <= '9' || r >= 'a' && r <= 'f' || r >= 'A' && r <= 'F' {
			hex = append(hex, r)
		}
	}
	if len(hex) > 4 {
		hex = hex[len(hex)-4:]
	}
	n := 0
	for _, r := range hex {
		n = n*16 + hexValue(r)
	}
	return n % 6
}

func hexValue(r rune) int {
	switch {
	case r >= '0' && r <= '9':
		return int(r - '0')
	case r >= 'a' && r <= 'f':
		return int(r-'a') + 10
	}
	return int(r-'A') + 10
}

// PreviewInvite is POST /invites/preview (Groups.kt preview): a valid invite of a group still there (404 INVITE_NOT_FOUND) and
// not archived (410 INVITE_EXPIRED), read at most 30 times an hour per account and invite (429); before joining, the alarm
// count and the orb's colour only.
func (a *App) PreviewInvite(ctx context.Context, p Principal, token, ip string) (api.InvitePreview, error) {
	var out api.InvitePreview
	err := a.ReadTx(ctx, func(q *store.Queries) error {
		now := a.Now()
		inv, err := a.validInvite(ctx, q, p, token, ip, now)
		if err != nil {
			return err
		}
		g, err := groupRow(ctx, q, inv.GroupID, false)
		if err != nil {
			return err
		}
		if g == nil {
			return httpx.NotFound("INVITE_NOT_FOUND")
		}
		if g.ArchivedAt != nil {
			return httpx.Gone("INVITE_EXPIRED")
		}
		if !a.Limiter.TryHit("invite-preview:"+p.UserID.String()+":"+inv.ID.String(), invitePreviewPerHour, time.Hour) {
			return httpx.TooMany("")
		}
		var inviter *string
		if inv.CreatorID != nil {
			u, err := q.UserNameAndStatus(ctx, *inv.CreatorID)
			found, err := noRows(err)
			if err != nil {
				return err
			}
			if found {
				inviter = u.DisplayName
			}
		}
		alarms, err := q.CountGroupAlarms(ctx, &inv.GroupID)
		if err != nil {
			return err
		}
		members, err := q.ActiveMembers(ctx, inv.GroupID)
		if err != nil {
			return err
		}
		mine, err := activeMembership(ctx, q, inv.GroupID, p.UserID)
		if err != nil {
			return err
		}
		count, orb := int(alarms), orbIndex(g.Color, inv.GroupID.String())
		out = api.InvitePreview{GroupName: g.Name, InviterDisplayName: inviter, MemberCount: len(members), ExpiresAt: api.Instant(inv.ExpiresAt),
			AlreadyMember: mine != nil, AlarmCount: &count, Orb: &orb}
		return nil
	})
	return out, err
}

// AcceptInvite is POST /invites/accept (Groups.kt accept): a valid invite; under the group row and the user row locks a group
// still there (404 INVITE_NOT_FOUND) and not archived (410 INVITE_EXPIRED); a current member gets the group as it is; the
// group's member limit (422 GROUP_FULL), the caller's group limit (422 GROUP_LIMIT_EXCEEDED), one use (410 INVITE_EXHAUSTED).
// A new member or a rejoin (new epoch, sharing OFF, no inherited role or succession consent) as a Member; participation stays
// OFF, and the group's alarms are sent to the member.
func (a *App) AcceptInvite(ctx context.Context, q *store.Queries, p Principal, token, ip, requestID string) (api.GroupDto, error) {
	now := a.Now()
	probe, err := a.validInvite(ctx, q, p, token, ip, now)
	if err != nil {
		return api.GroupDto{}, err
	}
	groupID := probe.GroupID
	g, err := groupRow(ctx, q, groupID, true)
	if err != nil {
		return api.GroupDto{}, err
	}
	if g == nil {
		return api.GroupDto{}, httpx.NotFound("INVITE_NOT_FOUND")
	}
	if _, err := q.UserByIDForUpdate(ctx, p.UserID); err != nil {
		return api.GroupDto{}, err
	}
	if g.ArchivedAt != nil {
		return api.GroupDto{}, httpx.Gone("INVITE_EXPIRED")
	}
	if m, err := activeMembership(ctx, q, groupID, p.UserID); err != nil {
		return api.GroupDto{}, err
	} else if m != nil {
		return a.groupDto(ctx, q, groupID, m)
	}
	members, err := q.ActiveMembers(ctx, groupID)
	if err != nil {
		return api.GroupDto{}, err
	}
	groupLimits, err := a.groupEntitlements(ctx, q, groupID)
	if err != nil {
		return api.GroupDto{}, err
	}
	if len(members) >= groupLimits.MembersPerGroup {
		return api.GroupDto{}, httpx.Policy("GROUP_FULL")
	}
	count, err := a.activeGroupCount(ctx, q, p.UserID)
	if err != nil {
		return api.GroupDto{}, err
	}
	limits, err := a.entitlements(ctx, q, p.UserID)
	if err != nil {
		return api.GroupDto{}, err
	}
	if count >= int64(limits.GroupsPerUser) {
		return api.GroupDto{}, httpx.Policy("GROUP_LIMIT_EXCEEDED")
	}
	consumed, err := q.ConsumeInvite(ctx, store.ConsumeInviteParams{ID: probe.ID, ExpiresAt: now})
	if err != nil {
		return api.GroupDto{}, err
	}
	if consumed == 0 {
		return api.GroupDto{}, httpx.Gone("INVITE_EXHAUSTED")
	}
	previous, err := loadMembership(ctx, q, groupID, p.UserID, true)
	if err != nil {
		return api.GroupDto{}, err
	}
	if previous == nil {
		err = q.InsertMembership(ctx, store.InsertMembershipParams{GroupID: groupID, UserID: p.UserID, Role: string(api.RoleMember), JoinedAt: now})
	} else {
		err = q.RejoinMembership(ctx, store.RejoinMembershipParams{GroupID: groupID, UserID: p.UserID, MembershipEpoch: previous.MembershipEpoch + 1,
			ShareRevision: previous.ShareRevision + 1, JoinedAt: now})
	}
	if err != nil {
		return api.GroupDto{}, err
	}
	if err := a.Audit(ctx, q, requestID, "INVITE_ACCEPT", &p.UserID, ptr("group"), ptr(groupID.String()), "OK"); err != nil {
		return api.GroupDto{}, err
	}
	m, err := activeMembership(ctx, q, groupID, p.UserID)
	if err != nil {
		return api.GroupDto{}, err
	}
	rows, err := q.AliveAlarmsOfGroup(ctx, &groupID)
	if err != nil {
		return api.GroupDto{}, err
	}
	alarms, err := withVersions(ctx, q, rows)
	if err != nil {
		return api.GroupDto{}, err
	}
	for _, alarm := range alarms {
		if err := a.emitAlarmChanged(ctx, q, alarm, []uuid.UUID{p.UserID}, nil, false); err != nil {
			return api.GroupDto{}, err
		}
	}
	if err := notifyGroup(ctx, q, groupID); err != nil {
		return api.GroupDto{}, err
	}
	return a.groupDto(ctx, q, groupID, m)
}

// ---------------------------------------------------------------- members and ownership (FR-006, D1)

// UpdateRole is PATCH /groups/{id}/members/{uid} (Groups.kt updateRole): the group (404), the caller a current member (404)
// and its Owner (403 OWNER_REQUIRED), not archived (422 GROUP_ARCHIVED), the target a current member (404) other than the
// caller (422 CANNOT_CHANGE_OWN_ROLE). OWNER moves ownership at once (the old Owner stays as Admin); another role changes it
// when different. Answers the group's detail.
func (a *App) UpdateRole(ctx context.Context, q *store.Queries, p Principal, groupID, target uuid.UUID, req api.MemberRoleUpdate,
	requestID string) (api.GroupDetail, error) {
	g, err := groupRow(ctx, q, groupID, true)
	if err != nil {
		return api.GroupDetail{}, err
	}
	if g == nil {
		return api.GroupDetail{}, httpx.NotFound("")
	}
	actor, err := requireMember(ctx, q, p, groupID, true)
	if err != nil {
		return api.GroupDetail{}, err
	}
	if memberRole(actor) != api.RoleOwner {
		return api.GroupDetail{}, httpx.Forbidden("OWNER_REQUIRED")
	}
	if g.ArchivedAt != nil {
		return api.GroupDetail{}, httpx.Policy("GROUP_ARCHIVED")
	}
	t, err := lockedActiveMembership(ctx, q, groupID, target)
	if err != nil {
		return api.GroupDetail{}, err
	}
	if t == nil {
		return api.GroupDetail{}, httpx.NotFound("")
	}
	if t.UserID == p.UserID {
		return api.GroupDetail{}, httpx.Policy("CANNOT_CHANGE_OWN_ROLE")
	}
	switch {
	case req.Role == api.RoleOwner:
		if err := a.transferOwnership(ctx, q, groupID, p.UserID, t, api.RoleAdmin, "TRANSFER", true, &p.DeviceID); err != nil {
			return api.GroupDetail{}, err
		}
		if err := a.Audit(ctx, q, requestID, "OWNER_TRANSFER", &p.UserID, ptr("group"), ptr(groupID.String()), "OK"); err != nil {
			return api.GroupDetail{}, err
		}
	case req.Role != memberRole(t):
		if err := q.SetMemberRole(ctx, store.SetMemberRoleParams{GroupID: groupID, UserID: target, Role: string(req.Role)}); err != nil {
			return api.GroupDetail{}, err
		}
		revision, err := a.bumpRevision(ctx, q, groupID)
		if err != nil {
			return api.GroupDetail{}, err
		}
		if err := a.EmitFetchHint(ctx, q, target, FetchRoleChanged, groupID, revision,
			EventSpec{GroupID: &groupID, MembershipEpoch: &t.MembershipEpoch, Push: PushAlarmDevices}); err != nil {
			return api.GroupDetail{}, err
		}
		if err := notifyGroup(ctx, q, groupID); err != nil {
			return api.GroupDetail{}, err
		}
		if err := a.Audit(ctx, q, requestID, "ROLE_CHANGE", &p.UserID, ptr("group"), ptr(groupID.String()), string(req.Role)); err != nil {
			return api.GroupDetail{}, err
		}
	}
	return a.detail(ctx, q, p, groupID)
}

// UpdateSelf is PATCH /groups/{id}/members/me: the deprecated succession consent flag, stored but never used.
func (a *App) UpdateSelf(ctx context.Context, q *store.Queries, p Principal, groupID uuid.UUID, successorConsent bool) (api.GroupDto, error) {
	if _, err := requireMember(ctx, q, p, groupID, true); err != nil {
		return api.GroupDto{}, err
	}
	if err := q.SetSuccessorConsent(ctx, store.SetSuccessorConsentParams{GroupID: groupID, UserID: p.UserID, SuccessorConsent: successorConsent}); err != nil {
		return api.GroupDto{}, err
	}
	m, err := activeMembership(ctx, q, groupID, p.UserID)
	if err != nil {
		return api.GroupDto{}, err
	}
	return a.groupDto(ctx, q, groupID, m)
}

// LeaveGroup is DELETE /groups/{id}/members/me (Groups.kt leave): the group (404), a current member (404); only an Owner may
// name a successor or archive (403 OWNER_REQUIRED); an Owner whose group someone can take over may not archive it (422
// ARCHIVE_NOT_ALLOWED, judged by the Owner's succession preview); an owning Owner hands the group over first.
func (a *App) LeaveGroup(ctx context.Context, q *store.Queries, p Principal, groupID uuid.UUID, successor *uuid.UUID, archive bool, requestID string) error {
	g, err := groupRow(ctx, q, groupID, true)
	if err != nil {
		return err
	}
	if g == nil {
		return httpx.NotFound("")
	}
	m, err := requireMember(ctx, q, p, groupID, true)
	if err != nil {
		return err
	}
	if memberRole(m) != api.RoleOwner && (successor != nil || archive) {
		return httpx.Forbidden("OWNER_REQUIRED")
	}
	owning := memberRole(m) == api.RoleOwner && g.ArchivedAt == nil
	if archive && owning {
		preview, err := a.previewFor(ctx, q, p.UserID, groupID)
		if err != nil {
			return err
		}
		if preview.Outcome == api.SuccessionTransfer {
			return httpx.Policy("ARCHIVE_NOT_ALLOWED")
		}
	}
	var choice *string
	if owning {
		if choice, err = a.handOver(ctx, q, groupID, p.UserID, successor, archive, true, false, requestID); err != nil {
			return err
		}
	}
	if err := a.endMembership(ctx, q, groupID, p.UserID, "LEFT", true, choice); err != nil {
		return err
	}
	return a.Audit(ctx, q, requestID, "MEMBER_LEAVE", &p.UserID, ptr("group"), ptr(groupID.String()), "OK")
}

// SuccessionPreview is GET /groups/{id}/succession-preview: the Owner only (403 OWNER_REQUIRED), 20 an hour (429); the answer
// is kept a day unless the membership changes, so it cannot be polled to follow another member's activity.
func (a *App) SuccessionPreview(ctx context.Context, p Principal, groupID uuid.UUID) (api.SuccessionPreview, error) {
	var out api.SuccessionPreview
	err := a.ReadTx(ctx, func(q *store.Queries) error {
		m, err := requireMember(ctx, q, p, groupID, false)
		if err != nil {
			return err
		}
		if memberRole(m) != api.RoleOwner {
			return httpx.Forbidden("OWNER_REQUIRED")
		}
		if !a.Limiter.TryHit("succession-preview:"+p.UserID.String(), successionPreviewPerHour, time.Hour) {
			return httpx.TooMany("")
		}
		out, err = a.previewFor(ctx, q, p.UserID, groupID)
		return err
	})
	return out, err
}

// previewFor is the kept answer for (owner, group) while the membership is the same and younger than a day, else a fresh one.
func (a *App) previewFor(ctx context.Context, q *store.Queries, owner, groupID uuid.UUID) (api.SuccessionPreview, error) {
	now := a.Now()
	g, err := groupRow(ctx, q, groupID, false)
	if err != nil {
		return api.SuccessionPreview{}, err
	}
	if g == nil {
		return api.SuccessionPreview{}, httpx.NotFound("")
	}
	archived := g.ArchivedAt != nil
	members, err := q.ActiveMembers(ctx, groupID)
	if err != nil {
		return api.SuccessionPreview{}, err
	}
	slices.SortStableFunc(members, func(x, y store.Membership) int { return compareUTF16(x.UserID.String(), y.UserID.String()) })
	parts := make([]string, len(members))
	for i, m := range members {
		parts[i] = m.UserID.String() + ":" + m.Role + ":" + strconv.FormatInt(m.MembershipEpoch, 10)
	}
	membership := strings.Join(parts, ";") + "|" + strconv.FormatBool(archived)
	key := [2]uuid.UUID{owner, groupID}
	if c, ok := a.previews.get(key); ok && c.membership == membership && now.Sub(c.at) < successionPreviewTTL {
		return c.preview, nil
	}
	var successor *uuid.UUID
	if !archived {
		if successor, err = a.successorFor(ctx, q, groupID, owner); err != nil {
			return api.SuccessionPreview{}, err
		}
	}
	preview := api.SuccessionPreview{GroupID: groupID.String(), Outcome: api.SuccessionArchive}
	if successor != nil {
		preview.Outcome, preview.SuccessorUserID = api.SuccessionTransfer, ptr(successor.String())
	}
	a.previews.put(key, cachedPreview{membership: membership, at: now, preview: preview}, now)
	return preview, nil
}

// successorFor is D1 automatic succession over the other current members (domain.SuccessionHeir): activity is the latest
// last_seen_at of any of the member's devices or browsers.
func (a *App) successorFor(ctx context.Context, q *store.Queries, groupID, owner uuid.UUID) (*uuid.UUID, error) {
	rows, err := q.SuccessionCandidates(ctx, store.SuccessionCandidatesParams{GroupID: groupID, UserID: owner})
	if err != nil {
		return nil, err
	}
	candidates := make([]domain.SuccessionCandidate, len(rows))
	for i, r := range rows {
		c := domain.SuccessionCandidate{UserID: r.UserID.String(), Role: domain.RoleMember, JoinedAt: r.JoinedAt, Leaving: r.Leaving}
		if r.Role == string(api.RoleAdmin) {
			c.Role = domain.RoleAdmin
		}
		if r.Seen {
			seen := r.LastSeen
			c.LastActiveAt = &seen
		}
		candidates[i] = c
	}
	heir, ok := domain.SuccessionHeir(a.Now(), a.Cfg.SuccessionInactiveAfter, candidates)
	if !ok {
		return nil, nil
	}
	id, err := uuid.Parse(heir)
	if err != nil {
		return nil, err
	}
	return &id, nil
}

// handOver is Groups.kt handOver: the Owner is going (leaving, or deleting the account when deleting). Archive on request,
// else the chosen member, else the automatic successor, else archive; the group row is held. Returns the explicit choice
// that was honoured (journaled) or nil for the automatic rule.
func (a *App) handOver(ctx context.Context, q *store.Queries, groupID, owner uuid.UUID, chosen *uuid.UUID, archive, strictChoice, deleting bool,
	requestID string) (*string, error) {
	audit := func(action, result string) error {
		return a.Audit(ctx, q, requestID, action, &owner, ptr("group"), ptr(groupID.String()), result)
	}
	if archive {
		if err := a.archive(ctx, q, groupID, false); err != nil {
			return nil, err
		}
		if err := audit("GROUP_ARCHIVE", "OWNER_LEFT"); err != nil {
			return nil, err
		}
		return ptr("archive"), nil
	}
	var explicit *store.Membership
	if chosen != nil {
		c, err := lockedActiveMembership(ctx, q, groupID, *chosen)
		if err != nil {
			return nil, err
		}
		if c != nil && c.UserID != owner {
			active, err := accountActive(ctx, q, c.UserID)
			if err != nil {
				return nil, err
			}
			if active {
				explicit = c
			}
		}
	}
	if chosen != nil && explicit == nil && strictChoice {
		return nil, httpx.Policy("SUCCESSOR_NOT_AVAILABLE")
	}
	target := explicit
	if target == nil {
		heir, err := a.successorFor(ctx, q, groupID, owner)
		if err != nil {
			return nil, err
		}
		if heir != nil {
			if target, err = lockedActiveMembership(ctx, q, groupID, *heir); err != nil {
				return nil, err
			}
		}
	}
	if target == nil {
		if err := a.archive(ctx, q, groupID, false); err != nil {
			return nil, err
		}
		return nil, audit("OWNER_SUCCESSION", "ARCHIVED")
	}
	reason := "AUTO_LEFT"
	switch {
	case explicit != nil:
		reason = "TRANSFER"
	case deleting:
		reason = "AUTO_DELETED"
	}
	if err := a.transferOwnership(ctx, q, groupID, owner, target, api.RoleMember, reason, false, nil); err != nil {
		return nil, err
	}
	result := "AUTO"
	if explicit != nil {
		result = "CHOSEN"
	}
	if err := audit("OWNER_SUCCESSION", result); err != nil {
		return nil, err
	}
	if explicit == nil {
		return nil, nil
	}
	return ptr("successor=" + explicit.UserID.String()), nil
}

func accountActive(ctx context.Context, q *store.Queries, userID uuid.UUID) (bool, error) {
	u, err := q.UserNameAndStatus(ctx, userID)
	found, err := noRows(err)
	return found && u.DeletionStatus == "ACTIVE", err
}

// transferOwnership: from is demoted to fromRole before to becomes Owner (one active Owner at any time); the group revision
// moves, the change and its reason are kept on the group row, and the members whose role changed get
// SYNC_FETCH_HINT(ROLE_CHANGED) (a leaving Owner is not told).
func (a *App) transferOwnership(ctx context.Context, q *store.Queries, groupID, from uuid.UUID, to *store.Membership, fromRole api.GroupRole,
	reason string, tellFrom bool, excludeDevice *uuid.UUID) error {
	if err := q.SetMemberRole(ctx, store.SetMemberRoleParams{GroupID: groupID, UserID: from, Role: string(fromRole)}); err != nil {
		return err
	}
	if err := q.SetMemberRole(ctx, store.SetMemberRoleParams{GroupID: groupID, UserID: to.UserID, Role: string(api.RoleOwner)}); err != nil {
		return err
	}
	revision, err := a.bumpRevision(ctx, q, groupID)
	if err != nil {
		return err
	}
	now := a.Now()
	if err := q.SetOwnerChange(ctx, store.SetOwnerChangeParams{ID: groupID, OwnerChangedAt: &now, OwnerChangeReason: &reason, PreviousOwnerID: &from}); err != nil {
		return err
	}
	if err := a.EmitFetchHint(ctx, q, to.UserID, FetchRoleChanged, groupID, revision,
		EventSpec{GroupID: &groupID, MembershipEpoch: &to.MembershipEpoch, Push: PushAlarmDevices}); err != nil {
		return err
	}
	if tellFrom {
		m, err := activeMembership(ctx, q, groupID, from)
		if err != nil {
			return err
		}
		if m != nil {
			if err := a.EmitFetchHint(ctx, q, from, FetchRoleChanged, groupID, revision,
				EventSpec{GroupID: &groupID, MembershipEpoch: &m.MembershipEpoch, Push: PushAlarmDevices, ExcludeDevice: excludeDevice}); err != nil {
				return err
			}
		}
	}
	return notifyGroup(ctx, q, groupID)
}

func (a *App) bumpRevision(ctx context.Context, q *store.Queries, groupID uuid.UUID) (int64, error) {
	g, err := groupRow(ctx, q, groupID, false)
	if err != nil {
		return 0, err
	}
	if g == nil {
		return 0, httpx.NotFound("")
	}
	next := g.Revision + 1
	return next, q.SetGroupRevision(ctx, store.SetGroupRevisionParams{ID: groupID, Revision: next, UpdatedAt: a.Now()})
}

// archive archives a group, revokes its open invites and tombstones its live alarms (a system change, no writer); closing:
// the group is being deleted, so the ALARM_DELETEs close the membership period.
func (a *App) archive(ctx context.Context, q *store.Queries, groupID uuid.UUID, closing bool) error {
	now := a.Now()
	if err := q.ArchiveGroup(ctx, store.ArchiveGroupParams{ID: groupID, ArchivedAt: &now}); err != nil {
		return err
	}
	if err := q.RevokeGroupInvites(ctx, store.RevokeGroupInvitesParams{GroupID: groupID, RevokedAt: &now}); err != nil {
		return err
	}
	rows, err := q.AliveAlarmsOfGroup(ctx, &groupID)
	if err != nil {
		return err
	}
	alarms, err := withVersions(ctx, q, rows)
	if err != nil {
		return err
	}
	for _, alarm := range alarms {
		current, err := alarm.domainAlarm()
		if err != nil {
			return err
		}
		res := domain.DeleteAlarm(current, alarm.row.Revision, now)
		if res.Outcome != domain.EditAccepted {
			return fmt.Errorf("archive: the delete of alarm %s was not accepted", alarm.row.ID) // the cast fails there
		}
		if err := q.MarkAlarmDeleted(ctx, store.MarkAlarmDeletedParams{ID: alarm.row.ID, Revision: res.Alarm.Revision, DeletedAt: &now}); err != nil {
			return err
		}
		reloaded, err := a.loadAlarm(ctx, q, alarm.row.ID, false)
		if err != nil {
			return err
		}
		if err := a.emitAlarmChanged(ctx, q, *reloaded, nil, nil, closing); err != nil {
			return err
		}
	}
	return nil
}

// endMembership is Groups.kt endMembership: a new epoch, sharing OFF, every participation in the group's alarms opted out with
// both remote consents revoked, pending effects to the user revoked, and a closing PARTICIPATION_CHANGED with the old epoch;
// the journal keeps the reason and an Owner's explicit choice (not when journaled is false: a restore re-applying the journal).
func (a *App) endMembership(ctx context.Context, q *store.Queries, groupID, userID uuid.UUID, reason string, journaled bool, choice *string) error {
	now := a.Now()
	m, err := loadMembership(ctx, q, groupID, userID, true)
	if err != nil || m == nil || m.RemovedAt != nil {
		return err
	}
	if err := q.EndMembership(ctx, store.EndMembershipParams{GroupID: groupID, UserID: userID, RemovedAt: &now, MembershipEpoch: m.MembershipEpoch + 1,
		ShareRevision: m.ShareRevision + 1}); err != nil {
		return err
	}
	rows, err := q.AlarmsOfGroup(ctx, &groupID)
	if err != nil {
		return err
	}
	epoch := m.MembershipEpoch
	for _, alarm := range rows {
		current, err := loadParticipation(ctx, q, alarm.ID, userID, true)
		if err != nil {
			return err
		}
		if current == nil {
			continue
		}
		revoked, err := revokeAll(*current, actionTypes...)
		if err != nil {
			return err
		}
		next := revoked
		next.OptedIn, next.OptedInAt, next.Revision = false, nil, current.Revision+1
		if err := saveParticipation(ctx, q, next, now, !revoked.equal(*current)); err != nil {
			return err
		}
		if err := a.revokePendingEffects(ctx, q, alarm.ID, userID, actionTypes, &groupID, &epoch, true); err != nil {
			return err
		}
		if _, _, err := a.Emit(ctx, q, userID, EventSpec{Type: domain.MsgParticipationChanged, AggregateID: alarm.ID, AggregateRevision: next.Revision,
			Payload: domain.ParticipationChanged{Participation: next.wire()}, GroupID: &groupID, MembershipEpoch: &epoch, ClosesMembership: true,
			Push: PushAlarmDevices}); err != nil {
			return err
		}
	}
	if journaled {
		detail := reason
		if choice != nil {
			detail += " " + *choice
		}
		if err := a.Journal(ctx, q, "MEMBERSHIP_ENDED", userID, ptr(groupID.String()), &detail, ptr(m.MembershipEpoch+1)); err != nil {
			return err
		}
	}
	return notifyGroup(ctx, q, groupID)
}

// departAccount is Groups.kt departAccount: the account is going; an Owner of a group that is not archived hands it over
// first (the chosen member while still valid, else the automatic rule, else archive), then the membership ends with
// ACCOUNT_DELETED. Nothing when the group or the membership is gone.
func (a *App) departAccount(ctx context.Context, q *store.Queries, groupID, userID uuid.UUID, chosen *uuid.UUID, journaled bool) error {
	g, err := groupRow(ctx, q, groupID, true)
	if err != nil || g == nil {
		return err
	}
	m, err := lockedActiveMembership(ctx, q, groupID, userID)
	if err != nil || m == nil {
		return err
	}
	var choice *string
	if memberRole(m) == api.RoleOwner && g.ArchivedAt == nil {
		if choice, err = a.handOver(ctx, q, groupID, userID, chosen, false, false, true, ""); err != nil {
			return err
		}
	}
	return a.endMembership(ctx, q, groupID, userID, "ACCOUNT_DELETED", journaled, choice)
}

// ---------------------------------------------------------------- sharing (PRD 3.1, FR-012)

// SetSharing is PUT /groups/{id}/members/me/sharing (Groups.kt setSharing): a current member (404); the same value answers as
// it is; OFF is fail-safe, ON needs the latest revision (409 with the current one); the member's devices get SHARING_CHANGED
// and OFF is journaled.
func (a *App) SetSharing(ctx context.Context, q *store.Queries, p Principal, groupID uuid.UUID, req api.SharingUpdate, requestID string) (api.SharingDto, error) {
	m, err := requireMember(ctx, q, p, groupID, true)
	if err != nil {
		return api.SharingDto{}, err
	}
	if req.ShareResponse == m.ShareResponse {
		return api.SharingDto{GroupID: groupID.String(), ShareResponse: m.ShareResponse, ShareRevision: api.Dec(m.ShareRevision)}, nil
	}
	if req.ShareResponse && int64(req.BaseShareRevision) != m.ShareRevision {
		return api.SharingDto{}, revisionConflict(m.ShareRevision)
	}
	revision := m.ShareRevision + 1
	if err := q.SetSharing(ctx, store.SetSharingParams{GroupID: groupID, UserID: p.UserID, ShareResponse: req.ShareResponse, ShareRevision: revision}); err != nil {
		return api.SharingDto{}, err
	}
	if _, _, err := a.Emit(ctx, q, p.UserID, EventSpec{Type: domain.MsgSharingChanged, AggregateID: groupID, AggregateRevision: revision,
		Payload: domain.SharingChanged{GroupID: groupID.String(), ShareResponse: req.ShareResponse, ShareRevision: revision}, GroupID: &groupID,
		MembershipEpoch: &m.MembershipEpoch, Push: PushAlarmDevices}); err != nil {
		return api.SharingDto{}, err
	}
	if !req.ShareResponse {
		if err := a.Journal(ctx, q, "SHARING_OFF", p.UserID, ptr(groupID.String()), nil, &revision); err != nil {
			return api.SharingDto{}, err
		}
	}
	if err := notifyGroup(ctx, q, groupID); err != nil {
		return api.SharingDto{}, err
	}
	result := "OFF"
	if req.ShareResponse {
		result = "ON"
	}
	if err := a.Audit(ctx, q, requestID, "SHARING_CHANGE", &p.UserID, ptr("group"), ptr(groupID.String()), result); err != nil {
		return api.SharingDto{}, err
	}
	return api.SharingDto{GroupID: groupID.String(), ShareResponse: req.ShareResponse, ShareRevision: api.Dec(revision)}, nil
}
