package service

import (
	"context"
	"encoding/binary"
	"fmt"
	"slices"
	"time"

	"github.com/google/uuid"

	"larmu.app/server/internal/api"
	"larmu.app/server/internal/domain"
	"larmu.app/server/internal/httpx"
	"larmu.app/server/internal/store"
)

// Occurrence action limits (Actions.kt).
const (
	actionsPerMinute = 60              // per user (Actions.kt act: "action:<userId>")
	webActionClock   = 5 * time.Minute // WEB_ACTION_CLOCK_WINDOW: a web SELF action is online only
)

// nativeAlarmPlatforms are the platforms whose native sessions ring alarms and act on them (Actions.kt NATIVE_ALARM_PLATFORMS).
var nativeAlarmPlatforms = []api.Platform{api.Android, api.Desktop}

// RequireNativeAlarmActor is Actions.kt requireNativeAlarmActor: a web session or a browser device is 403
// WEB_ACTION_NOT_SUPPORTED, another platform than Android or the desktop app 403 PLATFORM_NOT_SUPPORTED, a device that does
// not receive alarms 403 DEVICE_NOT_ALARM_ENABLED.
func RequireNativeAlarmActor(p Principal) error {
	switch {
	case p.Kind == Web || p.Platform == api.Web:
		return httpx.Forbidden("WEB_ACTION_NOT_SUPPORTED")
	case !slices.Contains(nativeAlarmPlatforms, p.Platform):
		return httpx.Forbidden("PLATFORM_NOT_SUPPORTED")
	case !p.AlarmEnabled:
		return httpx.Forbidden("DEVICE_NOT_ALARM_ENABLED")
	}
	return nil
}

// RequireActionActor is Actions.kt requireActionActor: who may act on an occurrence before the body is read, native ringing
// sessions as above and web sessions (their scope checked by RequireActionScope).
func RequireActionActor(p Principal) error {
	if p.Kind != Web {
		return RequireNativeAlarmActor(p)
	}
	return nil
}

// RequireActionScope is Actions.kt requireActionScope: a web session acts on its own devices only (403
// WEB_ACTION_NOT_SUPPORTED for CONSENTED_GROUP).
func RequireActionScope(p Principal, scope domain.Scope) error {
	if p.Kind == Web && scope != domain.SelfDevices {
		return httpx.Forbidden("WEB_ACTION_NOT_SUPPORTED")
	}
	return nil
}

// plannedOccurrence is Kotlin's PlannedOccurrence: the domain's occurrence with its alarm.
type plannedOccurrence struct {
	domain.Occurrence
	alarmID uuid.UUID
}

func (o plannedOccurrence) expiresAt() time.Time { return domain.ExpiresAt(o.PlannedAt) }

func (o plannedOccurrence) id() (uuid.UUID, error) { return uuid.Parse(o.ID) }

// accessible is Actions.kt accessible: a personal alarm's owner, or a current member of a group alarm's group.
func accessible(ctx context.Context, q *store.Queries, a alarmRecord, userID uuid.UUID) (bool, error) {
	if a.scope() == domain.PersonalAlarm {
		return a.row.OwnerUserID != nil && *a.row.OwnerUserID == userID, nil
	}
	if a.row.GroupID == nil {
		return false, fmt.Errorf("group alarm %s has no group", a.row.ID) // groupId!! there
	}
	m, err := activeMembership(ctx, q, *a.row.GroupID, userID)
	return m != nil, err
}

// materialize is Actions.kt materialize: the occurrence row, kept if it is there.
func (a *App) materialize(ctx context.Context, q *store.Queries, o plannedOccurrence) error {
	id, err := o.id()
	if err != nil {
		return err
	}
	return q.InsertOccurrence(ctx, store.InsertOccurrenceParams{ID: id, AlarmID: o.alarmID, ScheduleVersion: o.ScheduleVersion,
		PlannedAt: o.PlannedAt, LocalDate: pgDate(o.LocalDate), ExpiresAt: o.expiresAt(), CreatedAt: a.Now()})
}

// resolve is Actions.kt resolve: a client occurrence ID is taken only when the server's own planning of an alarm the user can
// access makes it (forged or stale IDs are 404). A materialized occurrence is checked against its alarm's timeline; otherwise
// the alarms the user may act on now (deleted ones too while an occurrence could still be open) are planned around the
// client's action time and the match is materialized.
//
// An alarm whose stored version the domain refuses (a SystemV/* zone Kotlin plans, README 알려진 차이 17) makes no
// occurrence here: 404 where Kotlin may find it.
func (a *App) resolve(ctx context.Context, q *store.Queries, userID, occurrenceID uuid.UUID, around time.Time) (alarmRecord, plannedOccurrence, error) {
	row, err := q.OccurrenceByID(ctx, occurrenceID)
	found, err := noRows(err)
	if err != nil {
		return alarmRecord{}, plannedOccurrence{}, err
	}
	if found {
		alarm, err := a.loadAlarm(ctx, q, row.AlarmID, false)
		if err != nil || alarm == nil {
			return alarmRecord{}, plannedOccurrence{}, orNotFound(err)
		}
		t, err := alarm.timeline()
		if err != nil {
			return alarmRecord{}, plannedOccurrence{}, httpx.NotFound("")
		}
		o, ok := t.OccurrenceAt(row.ScheduleVersion, row.PlannedAt)
		if !ok {
			return alarmRecord{}, plannedOccurrence{}, httpx.NotFound("")
		}
		ok, err = accessible(ctx, q, *alarm, userID)
		if err != nil || !ok {
			return alarmRecord{}, plannedOccurrence{}, orNotFound(err)
		}
		return *alarm, plannedOccurrence{Occurrence: o, alarmID: alarm.row.ID}, nil
	}
	from := around.Add(-occurrenceWindow - domain.ClientClockAhead)
	until := around.Add(domain.ClientClockAhead)
	groups, err := q.ActiveMembershipsOfUser(ctx, userID)
	if err != nil {
		return alarmRecord{}, plannedOccurrence{}, err
	}
	groupIDs := make([]uuid.UUID, len(groups))
	for i, m := range groups {
		groupIDs[i] = m.GroupID
	}
	rows, err := q.ViewerAlarms(ctx, store.ViewerAlarmsParams{UserID: &userID, GroupIds: groupIDs, DeletedAfter: &from})
	if err != nil {
		return alarmRecord{}, plannedOccurrence{}, err
	}
	alarms, err := withVersions(ctx, q, rows)
	if err != nil {
		return alarmRecord{}, plannedOccurrence{}, err
	}
	want := occurrenceID.String()
	for _, alarm := range alarms {
		t, err := alarm.timeline()
		if err != nil {
			continue
		}
		occ, err := t.Plan(from, until)
		if err != nil {
			return alarmRecord{}, plannedOccurrence{}, invalidRequest(err)
		}
		for _, o := range occ {
			if o.ID == want {
				po := plannedOccurrence{Occurrence: o, alarmID: alarm.row.ID}
				return alarm, po, a.materialize(ctx, q, po)
			}
		}
	}
	return alarmRecord{}, plannedOccurrence{}, httpx.NotFound("")
}

func orNotFound(err error) error {
	if err != nil {
		return err
	}
	return httpx.NotFound("")
}

// lockedMember is one member's own state and gate as read under lock.
type lockedMember struct {
	own  domain.OwnState
	gate domain.MemberActionGate
}

// loadGate is Core.kt loadGate: the gate with each actor's last remote snooze, an empty gate when there is no row.
func loadGate(ctx context.Context, q *store.Queries, occurrenceID, userID uuid.UUID, forUpdate bool) (domain.MemberActionGate, error) {
	var rows []store.MemberActionGate
	var err error
	if forUpdate {
		rows, err = q.GateOfForUpdate(ctx, store.GateOfForUpdateParams{OccurrenceID: occurrenceID, UserID: userID})
	} else {
		rows, err = q.GateOf(ctx, store.GateOfParams{OccurrenceID: occurrenceID, UserID: userID})
	}
	if err != nil || len(rows) == 0 {
		return domain.MemberActionGate{LastRemoteByActor: map[string]time.Time{}}, err
	}
	cooldowns, err := q.CooldownsOf(ctx, store.CooldownsOfParams{OccurrenceID: occurrenceID, UserID: userID})
	if err != nil {
		return domain.MemberActionGate{}, err
	}
	g := domain.MemberActionGate{ActionRevision: rows[0].ActionRevision, SnoozeCount: int(rows[0].SnoozeCount),
		RemoteSnoozeCount: int(rows[0].RemoteSnoozeCount), LastRemoteByActor: make(map[string]time.Time, len(cooldowns))}
	for _, c := range cooldowns {
		g.LastRemoteByActor[c.ActorID.String()] = c.LastAt
	}
	return g, nil
}

// loadOwnState is Core.kt loadOwnState: the own state with the gate's remote snooze count, NONE when there is no row.
func loadOwnState(ctx context.Context, q *store.Queries, occurrenceID, userID uuid.UUID, forUpdate bool) (domain.OwnState, error) {
	gate, err := loadGate(ctx, q, occurrenceID, userID, false)
	if err != nil {
		return domain.OwnState{}, err
	}
	var rows []store.MemberState
	if forUpdate {
		rows, err = q.MemberStateOfForUpdate(ctx, store.MemberStateOfForUpdateParams{OccurrenceID: occurrenceID, UserID: userID})
	} else {
		rows, err = q.MemberStateOf(ctx, store.MemberStateOfParams{OccurrenceID: occurrenceID, UserID: userID})
	}
	if err != nil {
		return domain.OwnState{}, err
	}
	if len(rows) == 0 {
		return domain.OwnState{Kind: domain.OwnNone, RemoteSnoozeCount: gate.RemoteSnoozeCount}, nil
	}
	return ownStateOf(rows[0], gate.RemoteSnoozeCount), nil
}

// lockMember is Actions.kt lockMember: the state and gate rows exist, then are locked (FOR UPDATE) so concurrent actions on
// one member serialize.
func lockMember(ctx context.Context, q *store.Queries, occurrenceID, userID uuid.UUID, epoch *int64) (lockedMember, error) {
	if err := q.InsertMemberStateIfAbsent(ctx, store.InsertMemberStateIfAbsentParams{OccurrenceID: occurrenceID, UserID: userID,
		MembershipEpoch: epoch}); err != nil {
		return lockedMember{}, err
	}
	if err := q.InsertGateIfAbsent(ctx, store.InsertGateIfAbsentParams{OccurrenceID: occurrenceID, UserID: userID}); err != nil {
		return lockedMember{}, err
	}
	gate, err := loadGate(ctx, q, occurrenceID, userID, true)
	if err != nil {
		return lockedMember{}, err
	}
	own, err := loadOwnState(ctx, q, occurrenceID, userID, true)
	return lockedMember{own: own, gate: gate}, err
}

// writeGate is Actions.kt writeGate: a conditional atomic count update, applied only if nobody changed the gate since it was
// read under lock and the caps still hold (the DB CHECKs are the last line); then each actor's changed last remote snooze.
func writeGate(ctx context.Context, q *store.Queries, occurrenceID, userID uuid.UUID, before, after domain.MemberActionGate) error {
	n, err := q.WriteGate(ctx, store.WriteGateParams{ActionRevision: after.ActionRevision, SnoozeCount: int32(after.SnoozeCount),
		RemoteSnoozeCount: int32(after.RemoteSnoozeCount), OccurrenceID: occurrenceID, UserID: userID, BeforeRevision: before.ActionRevision,
		MaxSnoozeCount:       int32(domain.MaxSnoozes - (after.SnoozeCount - before.SnoozeCount)),
		MaxRemoteSnoozeCount: int32(domain.MaxRemoteSnoozes - (after.RemoteSnoozeCount - before.RemoteSnoozeCount))})
	if err != nil {
		return err
	}
	if n != 1 {
		return fmt.Errorf("gate changed concurrently") // check(updated == 1)
	}
	for actor, at := range after.LastRemoteByActor {
		if prev, ok := before.LastRemoteByActor[actor]; ok && prev.Equal(at) {
			continue
		}
		id, err := uuid.Parse(actor)
		if err != nil {
			return err
		}
		if err := q.UpsertCooldown(ctx, store.UpsertCooldownParams{OccurrenceID: occurrenceID, UserID: userID, ActorID: id,
			LastAt: storedInstant(at)}); err != nil {
			return err
		}
	}
	return nil
}

func gatesEqual(a, b domain.MemberActionGate) bool {
	if a.ActionRevision != b.ActionRevision || a.SnoozeCount != b.SnoozeCount || a.RemoteSnoozeCount != b.RemoteSnoozeCount ||
		len(a.LastRemoteByActor) != len(b.LastRemoteByActor) {
		return false
	}
	for k, v := range a.LastRemoteByActor {
		if w, ok := b.LastRemoteByActor[k]; !ok || !w.Equal(v) {
			return false
		}
	}
	return true
}

// ringingEvidence is Actions.kt ringingEvidence: the freshest execution report of the member's devices for the occurrence.
func ringingEvidence(ctx context.Context, q *store.Queries, occurrenceID, userID uuid.UUID) (*domain.RingingEvidence, error) {
	rows, err := q.LatestExecution(ctx, store.LatestExecutionParams{OccurrenceID: occurrenceID, UserID: userID})
	if err != nil || len(rows) == 0 {
		return nil, err
	}
	r := rows[0]
	cycle := ""
	if r.RingingCycleID != nil {
		cycle = *r.RingingCycleID
	}
	return &domain.RingingEvidence{ReportedAt: r.ReportedAt, Ringing: r.Status == "RINGING", CycleID: cycle}, nil
}

// javaUUIDCompare is java.util.UUID.compareTo: the most significant 64 bits as a signed long, then the least.
func javaUUIDCompare(a, b uuid.UUID) int {
	for _, half := range [][2]int{{0, 8}, {8, 16}} {
		x, y := int64(binary.BigEndian.Uint64(a[half[0]:half[1]])), int64(binary.BigEndian.Uint64(b[half[0]:half[1]]))
		switch {
		case x < y:
			return -1
		case x > y:
			return 1
		}
	}
	return 0
}

// fanOutTarget is one current opted-in member other than the actor, with their active membership (Actions.kt
// fanOutCandidates).
type fanOutTarget struct {
	part   participation
	member store.Membership
}

// fanOutCandidates is Actions.kt fanOutCandidates: the alarm's opted-in participations other than the actor's, by user ID's
// text, of members of the group now.
func fanOutCandidates(ctx context.Context, q *store.Queries, alarm alarmRecord, actor uuid.UUID) ([]fanOutTarget, error) {
	if alarm.row.GroupID == nil {
		return nil, fmt.Errorf("group alarm %s has no group", alarm.row.ID)
	}
	members, err := q.ActiveMembers(ctx, *alarm.row.GroupID)
	if err != nil {
		return nil, err
	}
	byUser := make(map[uuid.UUID]store.Membership, len(members))
	for _, m := range members {
		byUser[m.UserID] = m
	}
	rows, err := q.OptedInParticipationsOfAlarm(ctx, alarm.row.ID)
	if err != nil {
		return nil, err
	}
	var parts []participation
	for _, r := range rows {
		if r.UserID != actor {
			parts = append(parts, participationOf(r))
		}
	}
	slices.SortStableFunc(parts, func(a, b participation) int { return compareUTF16(a.UserID, b.UserID) })
	var out []fanOutTarget
	for _, p := range parts {
		id, err := uuid.Parse(p.UserID)
		if err != nil {
			return nil, err
		}
		if m, ok := byUser[id]; ok {
			out = append(out, fanOutTarget{part: p, member: m})
		}
	}
	return out, nil
}

// Act is POST /occurrences/{id}/actions (Actions.kt act): own state, gate, effects, receipts and outbox commit together.
// In the Kotlin server's order: the actor and scope (again), the user's rate limit (429), the actionId's canonical form (400
// INVALID_REQUEST), a web action's clock (422 CLIENT_TIME_RANGE), the occurrence (404), a web action only while it is open
// (422 NOT_STARTED, OCCURRENCE_CLOSED), participation in a group alarm unless the member's device rang it (403
// NOT_PARTICIPATING), the gates locked in user-ID order, a web tab's repeat of the last accepted action answered again, then
// the domain's acceptance (422, 409 with the member's state).
func (a *App) Act(ctx context.Context, q *store.Queries, p Principal, occurrenceID uuid.UUID, req api.OccurrenceActionRequest,
	requestID string) (api.ActionResponse, error) {
	if err := RequireActionActor(p); err != nil {
		return api.ActionResponse{}, err
	}
	scope := domain.Scope(req.RequestedScope)
	if err := RequireActionScope(p, scope); err != nil {
		return api.ActionResponse{}, err
	}
	if !a.Limiter.TryHit("action:"+p.UserID.String(), actionsPerMinute, time.Minute) {
		return api.ActionResponse{}, httpx.TooMany("")
	}
	if _, ok := canonicalUUID(req.ActionID); !ok {
		return api.ActionResponse{}, httpx.BadRequest("INVALID_REQUEST")
	}
	actionID := uuid.MustParse(req.ActionID)
	now := a.Now()
	web := p.Kind == Web
	clientAt := req.ClientActionAt.Time
	if web && outsideWebClock(clientAt, now) {
		return api.ActionResponse{}, httpx.Policy("CLIENT_TIME_RANGE")
	}
	alarm, o, err := a.resolve(ctx, q, p.UserID, occurrenceID, clientAt)
	if err != nil {
		return api.ActionResponse{}, err
	}
	if web && now.Before(o.PlannedAt) {
		return api.ActionResponse{}, httpx.Policy("NOT_STARTED")
	}
	if web && !now.Before(o.expiresAt()) {
		return api.ActionResponse{}, httpx.Policy("OCCURRENCE_CLOSED")
	}
	if err := a.materialize(ctx, q, o); err != nil {
		return api.ActionResponse{}, err
	}
	var membership *store.Membership
	if alarm.row.GroupID != nil {
		if membership, err = activeMembership(ctx, q, *alarm.row.GroupID, p.UserID); err != nil {
			return api.ActionResponse{}, err
		}
	}
	part, err := loadParticipation(ctx, q, alarm.row.ID, p.UserID, false)
	if err != nil {
		return api.ActionResponse{}, err
	}
	if part == nil && alarm.scope() == domain.PersonalAlarm {
		owner := ownerParticipation(alarm.row.ID, p.UserID)
		part = &owner
	}
	ringHere, err := q.HasExecution(ctx, store.HasExecutionParams{OccurrenceID: occurrenceID, UserID: p.UserID})
	if err != nil {
		return api.ActionResponse{}, err
	}
	if alarm.scope() == domain.GroupAlarm {
		current := part != nil && part.OptedIn && eqInt64(part.MembershipEpoch, eventFor(membership))
		if !current && !ringHere {
			return api.ActionResponse{}, httpx.Forbidden("NOT_PARTICIPATING")
		}
	}
	// Every gate this action may touch, locked in one global order (the user ID) so concurrent actors never deadlock.
	var targets []fanOutTarget
	if alarm.scope() == domain.GroupAlarm && scope == domain.ConsentedGroup {
		if targets, err = fanOutCandidates(ctx, q, alarm, p.UserID); err != nil {
			return api.ActionResponse{}, err
		}
	}
	epochs := map[uuid.UUID]*int64{}
	for _, t := range targets {
		e := t.member.MembershipEpoch
		epochs[t.member.UserID] = &e
	}
	epochs[p.UserID] = eventFor(membership)
	users := make([]uuid.UUID, 0, len(epochs))
	for u := range epochs {
		users = append(users, u)
	}
	slices.SortFunc(users, javaUUIDCompare)
	locked := make(map[uuid.UUID]lockedMember, len(users))
	for _, u := range users {
		if locked[u], err = lockMember(ctx, q, occurrenceID, u, epochs[u]); err != nil {
			return api.ActionResponse{}, err
		}
	}
	mine := locked[p.UserID]
	answer := func(state domain.OwnState, status, reason string, targeted, skipped int) api.ActionResponse {
		r := &reason
		if reason == "" {
			r = nil
		}
		return api.ActionResponse{OccurrenceID: o.ID, AlarmID: alarm.row.ID.String(), Accepted: true,
			State: api.OwnStateDtoOf(o.ID, state), FanOut: api.FanOutSummary{Status: status, Reason: r, Targeted: targeted, Skipped: skipped}}
	}
	// Tabs of one browser share an actionId per (occurrence, cycle, action), each under its own Idempotency-Key: the
	// occurrence's last accepted action with that ID is answered again, never applied twice.
	if web && mine.own.LastActionID != nil && *mine.own.LastActionID == req.ActionID && mine.own.Kind == kindAfter(domain.ActionType(req.Type)) {
		return answer(mine.own, "NONE", "SELF_SCOPE", 0, 0), nil
	}
	var snoozeUntil *time.Time
	if req.SnoozeUntil != nil {
		snoozeUntil = &req.SnoozeUntil.Time
	}
	dreq := domain.OwnActionRequest{ActionID: req.ActionID, Type: domain.ActionType(req.Type), BaseMemberRevision: int64(req.BaseMemberRevision),
		ClientActionAt: clientAt, SnoozeUntil: snoozeUntil}
	result, err := domain.AcceptOwnAction(o.PlannedAt, mine.own, mine.gate, now, dreq)
	if err != nil {
		return api.ActionResponse{}, err
	}
	switch result.Result {
	case domain.OwnRejected:
		return api.ActionResponse{}, httpx.Policy(result.Code)
	case domain.OwnConflict:
		code := "MEMBER_REVISION_CONFLICT"
		if result.Code == "TERMINAL" {
			code = "OCCURRENCE_DISMISSED"
		}
		e := httpx.Conflict(code)
		rev := result.Own.Revision
		e.CurrentRevision, e.MemberState = &rev, api.OwnStateDtoOf(o.ID, result.Own)
		return api.ActionResponse{}, e
	case domain.OwnAlreadyDismissed:
		return answer(result.Own, "NONE", "ALREADY_DISMISSED", 0, 0), nil
	}
	own := result.Own
	if err := writeOwn(ctx, q, occurrenceID, p.UserID, own, now); err != nil {
		return api.ActionResponse{}, err
	}
	if !gatesEqual(result.Gate, mine.gate) {
		if err := writeGate(ctx, q, occurrenceID, p.UserID, mine.gate, result.Gate); err != nil {
			return api.ActionResponse{}, err
		}
	}
	own.RemoteSnoozeCount = result.Gate.RemoteSnoozeCount
	if err := a.emitOwn(ctx, q, p, alarm, o, membership, dreq, own, result.Gate, now); err != nil {
		return api.ActionResponse{}, err
	}
	if membership != nil && membership.ShareResponse {
		if err := notifyGroup(ctx, q, *alarm.row.GroupID); err != nil {
			return api.ActionResponse{}, err
		}
	}
	summary := api.FanOutSummary{Status: "NONE", Reason: ptr("SELF_SCOPE")}
	if scope == domain.ConsentedGroup {
		if summary, err = a.fanOut(ctx, q, p, alarm, o, membership, part, dreq, scope, actionID, now, targets, locked); err != nil {
			return api.ActionResponse{}, err
		}
	}
	occurrenceText := o.ID
	if err := a.Audit(ctx, q, requestID, "OCCURRENCE_ACTION", &p.UserID, ptr("occurrence"), &occurrenceText,
		string(req.Type)+"/"+string(scope)+"/"+summary.Status); err != nil {
		return api.ActionResponse{}, err
	}
	return api.ActionResponse{OccurrenceID: o.ID, AlarmID: alarm.row.ID.String(), Accepted: true, State: api.OwnStateDtoOf(o.ID, own),
		FanOut: summary}, nil
}

// outsideWebClock is Actions.kt's web clock rule, |clientActionAt - now| > WEB_ACTION_CLOCK_WINDOW, compared as instants:
// time.Time.Sub saturates at about 292 years, and the absolute value of the most negative Duration is itself, so a
// difference would let a clientActionAt that far in the past through.
func outsideWebClock(clientAt, now time.Time) bool {
	return clientAt.Before(now.Add(-webActionClock)) || clientAt.After(now.Add(webActionClock))
}

// kindAfter is the own kind an accepted action of type t leaves.
func kindAfter(t domain.ActionType) domain.OwnKind {
	if t == domain.Dismiss {
		return domain.OwnDismissed
	}
	return domain.OwnSnoozed
}

// writeOwn is Actions.kt writeOwn.
func writeOwn(ctx context.Context, q *store.Queries, occurrenceID, userID uuid.UUID, own domain.OwnState, now time.Time) error {
	var last *uuid.UUID
	if own.LastActionID != nil {
		id, err := uuid.Parse(*own.LastActionID)
		if err != nil {
			return err
		}
		last = &id
	}
	return q.UpdateOwnState(ctx, store.UpdateOwnStateParams{OccurrenceID: occurrenceID, UserID: userID, OwnKind: string(own.Kind),
		OwnSnoozeUntil: storedInstantPtr(own.SnoozeUntil), OwnSnoozeCount: int32(own.OwnSnoozeCount), Revision: own.Revision,
		ActionAt: storedInstantPtr(own.ActionAt), LastActionID: last, ReceivedAt: &now})
}

func storedInstantPtr(t *time.Time) *time.Time {
	if t == nil {
		return nil
	}
	v := storedInstant(*t)
	return &v
}

// emitOwn is Actions.kt emitOwn: to the actor's own devices, HIGH STOP/SNOOZE to a device ringing this occurrence and
// NORMAL MEMBER_STATE_CHANGED to the rest, never to the acting device.
func (a *App) emitOwn(ctx context.Context, q *store.Queries, p Principal, alarm alarmRecord, o plannedOccurrence, m *store.Membership,
	req domain.OwnActionRequest, own domain.OwnState, gate domain.MemberActionGate, now time.Time) error {
	occurrence, err := o.id()
	if err != nil {
		return err
	}
	actionID := uuid.MustParse(req.ActionID)
	ttl := now.Add(domain.CommandTTL)
	if exp := o.expiresAt(); exp.Before(ttl) {
		ttl = exp
	}
	state := domain.OwnStateWire{OccurrenceID: o.ID, OwnState: own}
	alarmID := alarm.row.ID.String()
	var body domain.Body
	msg := domain.MsgStopOccurrence
	if req.Type == domain.Dismiss {
		body = domain.StopOccurrence{AlarmID: alarmID, OccurrenceID: o.ID, MemberStateRevision: own.Revision, State: &state}
	} else {
		if own.SnoozeUntil == nil {
			return fmt.Errorf("an accepted snooze has no snoozeUntil") // state.snoozeUntil!!
		}
		msg = domain.MsgSnoozeOccurrence
		body = domain.SnoozeOccurrence{AlarmID: alarmID, OccurrenceID: o.ID, MemberStateRevision: own.Revision,
			ActionRevision: gate.ActionRevision, SnoozeUntil: *own.SnoozeUntil, SnoozeCount: gate.SnoozeCount,
			RemoteSnoozeCount: gate.RemoteSnoozeCount, State: &state}
	}
	epoch := eventFor(m)
	device := p.DeviceID
	if _, _, err := a.Emit(ctx, q, p.UserID, EventSpec{Type: msg, AggregateID: occurrence, AggregateRevision: own.Revision, Payload: body,
		GroupID: alarm.row.GroupID, MembershipEpoch: epoch, OccurrenceID: &occurrence, OriginActionID: &actionID, Source: ptr("SELF"),
		ExpiresAt: &ttl, Push: PushRingingOnly, ExcludeDevice: &device}); err != nil {
		return err
	}
	_, _, err = a.Emit(ctx, q, p.UserID, EventSpec{Type: domain.MsgMemberStateChanged, AggregateID: occurrence,
		AggregateRevision: own.Revision, Payload: domain.MemberStateChanged{AlarmID: alarmID, State: state}, GroupID: alarm.row.GroupID,
		MembershipEpoch: epoch, OccurrenceID: &occurrence, Push: PushNotRinging, ExcludeDevice: &device})
	return err
}

// fanOut is Actions.kt fanOut: the consent-based group effects of the actor's accepted action. The targets come only from the
// server; their gates are already locked. The actor learns aggregate counts only.
func (a *App) fanOut(ctx context.Context, q *store.Queries, p Principal, alarm alarmRecord, o plannedOccurrence, m *store.Membership,
	actorPart *participation, req domain.OwnActionRequest, scope domain.Scope, actionID uuid.UUID, now time.Time, targets []fanOutTarget,
	locked map[uuid.UUID]lockedMember) (api.FanOutSummary, error) {
	none := func(reason string) api.FanOutSummary { return api.FanOutSummary{Status: "NONE", Reason: &reason} }
	if alarm.row.GroupID == nil {
		return none("PERSONAL_ALARM"), nil
	}
	if m == nil || actorPart == nil {
		return none("ACTOR_NOT_PARTICIPATING"), nil
	}
	occurrence, err := o.id()
	if err != nil {
		return api.FanOutSummary{}, err
	}
	candidates := make([]domain.FanOutCandidate, len(targets))
	for i, t := range targets {
		user := t.member.UserID
		ev, err := ringingEvidence(ctx, q, occurrence, user)
		if err != nil {
			return api.FanOutSummary{}, err
		}
		epoch := t.member.MembershipEpoch
		l := locked[user]
		candidates[i] = domain.FanOutCandidate{Participation: t.part.Participation, MembershipActive: t.member.RemovedAt == nil,
			CurrentMembershipEpoch: &epoch, Own: l.own, Gate: l.gate, Ringing: ev}
	}
	ap := actorPart.Participation
	actorEpoch := m.MembershipEpoch
	ap.MembershipEpoch = &actorEpoch
	plan, err := domain.FanOutGroupAction(alarm.scope(), o.PlannedAt,
		domain.FanOutActor{Participation: ap, MembershipActive: m.RemovedAt == nil, ShareResponse: m.ShareResponse},
		domain.GroupActionRequest{ActionID: req.ActionID, Type: req.Type, RequestedScope: scope, ClientActionAt: req.ClientActionAt},
		now, candidates)
	if err != nil {
		return api.FanOutSummary{}, err
	}
	if plan.NoFanOut != "" {
		return none(plan.NoFanOut), nil
	}
	targeted := 0
	for _, effect := range plan.Effects {
		target, err := uuid.Parse(effect.TargetUserID)
		if err != nil {
			return api.FanOutSummary{}, err
		}
		effectID, err := uuid.Parse(effect.EffectID)
		if err != nil {
			return api.FanOutSummary{}, err
		}
		var visible *uuid.UUID
		if effect.VisibleActorID != nil {
			v, err := uuid.Parse(*effect.VisibleActorID)
			if err != nil {
				return api.FanOutSummary{}, err
			}
			visible = &v
		}
		gate, hasGate := plan.Gates[effect.TargetUserID]
		var targetRevision *int64
		if hasGate {
			targetRevision = &gate.ActionRevision
		}
		inserted, err := q.InsertEffectIfAbsent(ctx, store.InsertEffectIfAbsentParams{ID: effectID, OriginActionID: actionID,
			ActorID: &p.UserID, VisibleActorID: visible, TargetUserID: target, OccurrenceID: occurrence, AlarmID: alarm.row.ID,
			Type: string(effect.Type), TargetConsentEpoch: effect.TargetConsentEpoch, TargetActionRevision: targetRevision,
			MembershipEpoch: effect.MembershipEpoch, SnoozeUntil: storedInstantPtr(effect.SnoozeUntil), SnoozeCount: int32Ptr(effect.SnoozeCount),
			RemoteSnoozeCount: int32Ptr(effect.RemoteSnoozeCount), RingingCycleID: effect.RingingCycleID,
			ExpiresAt: storedInstant(effect.ExpiresAt), CreatedAt: now})
		if err != nil {
			return api.FanOutSummary{}, err
		}
		if inserted == 0 {
			continue // the same origin action never re-expands its target set (PRD 6.4 멱등 재전송)
		}
		before := locked[target]
		if hasGate {
			if err := writeGate(ctx, q, occurrence, target, before.gate, gate); err != nil {
				return api.FanOutSummary{}, err
			}
		}
		targeted++
		wire := domain.EffectWire{EffectID: effect.EffectID, OriginActionID: req.ActionID, OccurrenceID: o.ID, Type: effect.Type,
			TargetConsentEpoch: effect.TargetConsentEpoch, ExpiresAt: effect.ExpiresAt, SnoozeUntil: effect.SnoozeUntil,
			SnoozeCount: effect.SnoozeCount, RemoteSnoozeCount: effect.RemoteSnoozeCount, RingingCycleID: effect.RingingCycleID,
			ActorUserID: effect.VisibleActorID}
		revision := before.own.Revision
		var body domain.Body
		msg := domain.MsgStopOccurrence
		if effect.Type == domain.Dismiss {
			body = domain.StopOccurrence{AlarmID: alarm.row.ID.String(), OccurrenceID: o.ID, MemberStateRevision: revision, Effect: &wire}
		} else {
			if !hasGate || effect.SnoozeUntil == nil {
				return api.FanOutSummary{}, fmt.Errorf("remote snooze %s has no gate or end", effect.EffectID) // gate!!, snoozeUntil!!
			}
			msg = domain.MsgSnoozeOccurrence
			body = domain.SnoozeOccurrence{AlarmID: alarm.row.ID.String(), OccurrenceID: o.ID, MemberStateRevision: revision,
				ActionRevision: gate.ActionRevision, SnoozeUntil: *effect.SnoozeUntil, SnoozeCount: gate.SnoozeCount,
				RemoteSnoozeCount: gate.RemoteSnoozeCount, RingingCycleID: effect.RingingCycleID, Effect: &wire}
		}
		consent, expires := effect.TargetConsentEpoch, effect.ExpiresAt
		if _, _, err := a.Emit(ctx, q, target, EventSpec{Type: msg, AggregateID: occurrence, AggregateRevision: revision, Payload: body,
			GroupID: alarm.row.GroupID, MembershipEpoch: effect.MembershipEpoch, OccurrenceID: &occurrence, EffectID: &effectID,
			OriginActionID: &actionID, Source: ptr("GROUP_REMOTE"), TargetConsentEpoch: &consent, ExpiresAt: &expires,
			Push: PushAlarmDevices}); err != nil {
			return api.FanOutSummary{}, err
		}
	}
	return api.FanOutSummary{Status: "ACCEPTED", Targeted: targeted, Skipped: len(plan.Skipped)}, nil
}

func int32Ptr(v *int) *int32 {
	if v == nil {
		return nil
	}
	n := int32(*v)
	return &n
}
