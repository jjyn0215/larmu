package service

import (
	"context"
	"encoding/binary"
	"errors"
	"fmt"
	"slices"
	"strconv"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5/pgtype"

	"larmu.app/server/internal/api"
	"larmu.app/server/internal/domain"
	"larmu.app/server/internal/httpx"
	"larmu.app/server/internal/store"
)

// Group roles (Api.kt GroupRole).
const (
	roleOwner  = "OWNER"
	roleMember = "MEMBER"
)

// Paging (Core.kt Limits).
const (
	PageDefault = 50
	PageMax     = 100
)

// defaultSnoozeMinutes is Participation.DEFAULT_SNOOZE_MINUTES.
const defaultSnoozeMinutes = 5

// ---------------------------------------------------------------- rows ↔ domain

// alarmRecord is one alarm row with all its kept schedule versions, in version order (Core.kt AlarmRecord).
type alarmRecord struct {
	row      store.Alarm
	versions []store.AlarmVersion
}

func (a alarmRecord) scope() domain.AlarmScope { return domain.AlarmScope(a.row.Scope) }

// current is the version the row names (AlarmRecord.current: versions.first, a NoSuchElementException there).
func (a alarmRecord) current() (store.AlarmVersion, error) {
	for _, v := range a.versions {
		if v.Version == a.row.ScheduleVersion {
			return v, nil
		}
	}
	return store.AlarmVersion{}, fmt.Errorf("alarm %s has no schedule version %d", a.row.ID, a.row.ScheduleVersion)
}

// ringableFrom is S1-d9's bound: the creation time when a kept version reaches back before it (POST /imports keeps the
// device's effectiveAt), else nil.
func (a alarmRecord) ringableFrom() *time.Time {
	for _, v := range a.versions {
		if v.EffectiveAt.Before(a.row.CreatedAt) {
			t := a.row.CreatedAt
			return &t
		}
	}
	return nil
}

func dateOf(d pgtype.Date) domain.Date {
	return domain.Date{Year: d.Time.Year(), Month: d.Time.Month(), Day: d.Time.Day()}
}

func pgDate(d domain.Date) pgtype.Date {
	return pgtype.Date{Time: time.Date(d.Year, d.Month, d.Day, 0, 0, 0, 0, time.UTC), Valid: true}
}

func optDate(d pgtype.Date) *string {
	if !d.Valid {
		return nil
	}
	s := dateOf(d).String()
	return &s
}

// scheduleWire is ScheduleDto.from(version).
func scheduleWire(v store.AlarmVersion) domain.ScheduleWire {
	return domain.ScheduleWire{ScheduleVersion: v.Version, EffectiveAt: v.EffectiveAt, LocalTime: v.LocalTime, Weekdays: int(v.Weekdays),
		ZoneID: v.ZoneID, StartDate: dateOf(v.StartDate).String(), EndDate: optDate(v.EndDate), Enabled: v.Enabled}
}

func uuidText(id *uuid.UUID) *string {
	if id == nil {
		return nil
	}
	s := id.String()
	return &s
}

// definitionWire is AlarmRecord.definitionDto: the definition with the time of the latest accepted write and without the
// writer's name, the form that also goes into the durable log.
func (a alarmRecord) definitionWire() (domain.DefinitionWire, error) {
	cur, err := a.current()
	if err != nil {
		return domain.DefinitionWire{}, err
	}
	updated := a.row.UpdatedAt
	return domain.DefinitionWire{AlarmID: a.row.ID.String(), Scope: a.scope(), OwnerUserID: uuidText(a.row.OwnerUserID),
		GroupID: uuidText(a.row.GroupID), Title: a.row.Title, Revision: a.row.Revision, Schedule: scheduleWire(cur),
		DeletedAt: a.row.DeletedAt, UpdatedAt: &updated, RingableFrom: a.ringableFrom()}, nil
}

// definitionDto is liveDefinitionDto: definitionWire plus the latest writer's name from editorNames (D5).
func (a alarmRecord) definitionDto(names map[uuid.UUID]string) (api.AlarmDefinitionDto, error) {
	w, err := a.definitionWire()
	if err != nil {
		return api.AlarmDefinitionDto{}, err
	}
	out := definitionDtoOf(w)
	if n, ok := names[a.row.ID]; ok {
		out.UpdatedByDisplayName = &n
	}
	return out, nil
}

func definitionDtoOf(w domain.DefinitionWire) api.AlarmDefinitionDto {
	s := w.Schedule
	return api.AlarmDefinitionDto{AlarmID: w.AlarmID, Scope: w.Scope, OwnerUserID: w.OwnerUserID, GroupID: w.GroupID, Title: w.Title,
		Revision: api.Dec(w.Revision), Schedule: api.ScheduleDto{ScheduleVersion: api.Dec(s.ScheduleVersion),
			EffectiveAt: api.Instant(s.EffectiveAt), LocalTime: s.LocalTime, Weekdays: int32(s.Weekdays), ZoneID: s.ZoneID,
			StartDate: s.StartDate, EndDate: s.EndDate, Enabled: s.Enabled},
		DeletedAt: api.InstantPtr(w.DeletedAt), UpdatedAt: api.InstantPtr(w.UpdatedAt), UpdatedByDisplayName: w.UpdatedByDisplayName,
		RingableFrom: api.InstantPtr(w.RingableFrom)}
}

// ruleOf is a stored version's rule.
func ruleOf(v store.AlarmVersion) (domain.ScheduleRule, error) {
	w, err := domain.ParseWallClock(v.LocalTime)
	if err != nil {
		return domain.ScheduleRule{}, err
	}
	r := domain.ScheduleRule{LocalTime: w, Weekdays: domain.WeekdaySet(v.Weekdays), Zone: v.ZoneID, StartDate: dateOf(v.StartDate),
		Enabled: v.Enabled}
	if v.EndDate.Valid {
		e := dateOf(v.EndDate)
		r.EndDate = &e
	}
	return r, nil
}

// domainAlarm is AlarmRecord.definition as the domain's edit sees it.
func (a alarmRecord) domainAlarm() (domain.Alarm, error) {
	cur, err := a.current()
	if err != nil {
		return domain.Alarm{}, err
	}
	rule, err := ruleOf(cur)
	if err != nil {
		return domain.Alarm{}, err
	}
	return domain.Alarm{ID: a.row.ID.String(), Revision: a.row.Revision, Title: a.row.Title, DeletedAt: a.row.DeletedAt,
		Schedule: domain.ScheduleVersion{Version: cur.Version, EffectiveAt: cur.EffectiveAt, Rule: rule}}, nil
}

// toRule is Core.kt ScheduleRuleDto.toRule: WeekdaySet(0..127) and ScheduleRule's requires, all IllegalArgumentException
// there (400 INVALID_REQUEST). The zone must also not be one of zonesRefusedUntilS10, which java.time refuses there.
func toRule(s api.ScheduleRuleDto) (domain.ScheduleRule, error) {
	if s.Weekdays < 0 || s.Weekdays > int32(domain.EveryDay) {
		return domain.ScheduleRule{}, httpx.ErrInvalidRequest
	}
	r := domain.ScheduleRule{LocalTime: s.LocalTime.WallClock, Weekdays: domain.WeekdaySet(s.Weekdays), Zone: s.ZoneID,
		StartDate: s.StartDate.Date, Enabled: s.Enabled}
	if s.EndDate != nil {
		e := s.EndDate.Date
		r.EndDate = &e
	}
	if err := r.Validate(); err != nil {
		return domain.ScheduleRule{}, invalidRequest(err)
	}
	if zonesRefusedUntilS10[r.Zone] {
		return domain.ScheduleRule{}, httpx.ErrInvalidRequest // ScheduleRule's zone require there (until S10)
	}
	return r, nil
}

// invalidRequest is the domain's ErrInvalidInput as the Kotlin server answers a require: 400 INVALID_REQUEST.
func invalidRequest(err error) error {
	if errors.Is(err, domain.ErrInvalidInput) {
		return httpx.ErrInvalidRequest
	}
	return err
}

// storedInstant is a client instant as pgJDBC writes it: rounded half up to microseconds (TimestampUtils.toString), where
// pgx would cut the nanoseconds off.
func storedInstant(t time.Time) time.Time {
	r := t.Truncate(time.Microsecond)
	if t.Sub(r) >= 500*time.Nanosecond {
		r = r.Add(time.Microsecond)
	}
	return r
}

// canonicalUUID is Uuids.requireCanonical: the lower-case hyphenated form only.
func canonicalUUID(s string) (uuid.UUID, bool) {
	if c, err := domain.CanonicalUUID(s); err != nil || c != s {
		return uuid.UUID{}, false
	}
	id, err := uuid.Parse(s)
	return id, err == nil
}

// participation is Kotlin's Participation: the domain's consent part plus the opt-in time and the sound.
type participation struct {
	domain.Participation
	OptedInAt *time.Time
	Sound     string
}

func eqInt64(a, b *int64) bool { return a == nil && b == nil || a != nil && b != nil && *a == *b }

func eqTime(a, b *time.Time) bool { return a == nil && b == nil || a != nil && b != nil && a.Equal(*b) }

// equal is the data class equality Alarms.kt setParticipation compares with.
func (p participation) equal(o participation) bool {
	a, b := p.Participation, o.Participation
	return a.AlarmID == b.AlarmID && a.UserID == b.UserID && a.OptedIn == b.OptedIn && a.Revision == b.Revision &&
		eqInt64(a.MembershipEpoch, b.MembershipEpoch) && a.SnoozeMinutes == b.SnoozeMinutes && a.DismissScope == b.DismissScope &&
		a.SnoozeScope == b.SnoozeScope && a.AllowRemoteDismiss == b.AllowRemoteDismiss && a.AllowRemoteSnooze == b.AllowRemoteSnooze &&
		a.DismissConsentEpoch == b.DismissConsentEpoch && a.SnoozeConsentEpoch == b.SnoozeConsentEpoch &&
		eqTime(p.OptedInAt, o.OptedInAt) && p.Sound == o.Sound
}

// participationOf is Core.kt toParticipation: the opt-in time only while opted in.
func participationOf(r store.Participation) participation {
	p := participation{Participation: domain.Participation{AlarmID: r.AlarmID.String(), UserID: r.UserID.String(), OptedIn: r.OptedIn,
		Revision: r.Revision, MembershipEpoch: r.MembershipEpoch, SnoozeMinutes: int(r.SnoozeMinutes),
		DismissScope: domain.Scope(r.DismissScope), SnoozeScope: domain.Scope(r.SnoozeScope), AllowRemoteDismiss: r.AllowRemoteDismiss,
		AllowRemoteSnooze: r.AllowRemoteSnooze, DismissConsentEpoch: r.DismissConsentEpoch, SnoozeConsentEpoch: r.SnoozeConsentEpoch},
		Sound: r.Sound}
	if r.OptedIn {
		p.OptedInAt = r.OptedInAt
	}
	return p
}

// newParticipation is Participation(alarmId, userId, optedIn, revision, membershipEpoch) with the defaults.
func newParticipation(alarmID, userID uuid.UUID, optedIn bool, revision int64, epoch *int64) participation {
	return participation{Participation: domain.Participation{AlarmID: alarmID.String(), UserID: userID.String(), OptedIn: optedIn,
		Revision: revision, MembershipEpoch: epoch, SnoozeMinutes: defaultSnoozeMinutes, DismissScope: domain.SelfDevices,
		SnoozeScope: domain.SelfDevices}, Sound: domain.SoundDefault}
}

func ownerParticipation(alarmID, userID uuid.UUID) participation {
	return newParticipation(alarmID, userID, true, 1, nil)
}

func (p participation) wire() domain.ParticipationWire {
	s := p.Sound
	return domain.ParticipationWire{Participation: p.Participation, OptedInAt: p.OptedInAt, Sound: &s}
}

// participationDto is ParticipationDto.from.
func participationDto(p participation) api.ParticipationDto {
	var epoch *api.Dec
	if p.MembershipEpoch != nil {
		e := api.Dec(*p.MembershipEpoch)
		epoch = &e
	}
	return api.ParticipationDto{AlarmID: p.AlarmID, UserID: p.UserID, OptedIn: p.OptedIn, Revision: api.Dec(p.Revision),
		MembershipEpoch: epoch, SnoozeMinutes: int32(p.SnoozeMinutes), DismissScope: p.DismissScope, SnoozeScope: p.SnoozeScope,
		AllowRemoteDismiss: p.AllowRemoteDismiss, AllowRemoteSnooze: p.AllowRemoteSnooze,
		DismissConsentEpoch: api.Dec(p.DismissConsentEpoch), SnoozeConsentEpoch: api.Dec(p.SnoozeConsentEpoch),
		OptedInAt: api.InstantPtr(p.OptedInAt), Sound: p.Sound}
}

// ---------------------------------------------------------------- loading (Core.kt)

func (a *App) loadAlarm(ctx context.Context, q *store.Queries, id uuid.UUID, forUpdate bool) (*alarmRecord, error) {
	var row store.Alarm
	var err error
	if forUpdate {
		row, err = q.AlarmByIDForUpdate(ctx, id)
	} else {
		row, err = q.AlarmByID(ctx, id)
	}
	if found, err := noRows(err); err != nil || !found {
		return nil, err
	}
	recs, err := withVersions(ctx, q, []store.Alarm{row})
	if err != nil {
		return nil, err
	}
	return &recs[0], nil
}

// withVersions is Core.kt loadAlarms: the rows in their order, each with its versions sorted.
func withVersions(ctx context.Context, q *store.Queries, rows []store.Alarm) ([]alarmRecord, error) {
	if len(rows) == 0 {
		return nil, nil
	}
	ids := make([]uuid.UUID, len(rows))
	for i, r := range rows {
		ids[i] = r.ID
	}
	versions, err := q.VersionsOfAlarms(ctx, ids)
	if err != nil {
		return nil, err
	}
	byAlarm := map[uuid.UUID][]store.AlarmVersion{}
	for _, v := range versions {
		byAlarm[v.AlarmID] = append(byAlarm[v.AlarmID], v)
	}
	out := make([]alarmRecord, len(rows))
	for i, r := range rows {
		vs := byAlarm[r.ID]
		slices.SortStableFunc(vs, func(x, y store.AlarmVersion) int { return compareInt64(x.Version, y.Version) })
		out[i] = alarmRecord{row: r, versions: vs}
	}
	return out, nil
}

func compareInt64(a, b int64) int {
	switch {
	case a < b:
		return -1
	case a > b:
		return 1
	}
	return 0
}

// editorNames is Core.kt editorNames: the current name of each alarm's latest writer, for live responses only.
func editorNames(ctx context.Context, q *store.Queries, alarms []alarmRecord) (map[uuid.UUID]string, error) {
	var ids []uuid.UUID
	for _, a := range alarms {
		if a.row.UpdatedBy != nil {
			ids = append(ids, a.row.ID)
		}
	}
	if len(ids) == 0 {
		return map[uuid.UUID]string{}, nil
	}
	rows, err := q.EditorNames(ctx, ids)
	if err != nil {
		return nil, err
	}
	out := make(map[uuid.UUID]string, len(rows))
	for _, r := range rows {
		if r.DisplayName != nil {
			out[r.ID] = *r.DisplayName
		}
	}
	return out, nil
}

func loadParticipation(ctx context.Context, q *store.Queries, alarmID, userID uuid.UUID, forUpdate bool) (*participation, error) {
	var row store.Participation
	var err error
	if forUpdate {
		row, err = q.ParticipationOfForUpdate(ctx, store.ParticipationOfForUpdateParams{AlarmID: alarmID, UserID: userID})
	} else {
		row, err = q.ParticipationOf(ctx, store.ParticipationOfParams{AlarmID: alarmID, UserID: userID})
	}
	if found, err := noRows(err); err != nil || !found {
		return nil, err
	}
	p := participationOf(row)
	return &p, nil
}

// saveParticipation is Core.kt saveParticipation: an update when the row is there, else an insert; consent_changed_at only
// when the remote consent changed, and the opt-in time only while opted in.
func saveParticipation(ctx context.Context, q *store.Queries, p participation, now time.Time, consentChanged bool) error {
	alarmID, err := uuid.Parse(p.AlarmID)
	if err != nil {
		return err
	}
	userID, err := uuid.Parse(p.UserID)
	if err != nil {
		return err
	}
	n, err := q.CountParticipation(ctx, store.CountParticipationParams{AlarmID: alarmID, UserID: userID})
	if err != nil {
		return err
	}
	var optedInAt *time.Time
	if p.OptedIn {
		optedInAt = p.OptedInAt
	}
	if n > 0 {
		return q.UpdateParticipation(ctx, store.UpdateParticipationParams{AlarmID: alarmID, UserID: userID, OptedIn: p.OptedIn,
			Revision: p.Revision, MembershipEpoch: p.MembershipEpoch, SnoozeMinutes: int32(p.SnoozeMinutes),
			DismissScope: string(p.DismissScope), SnoozeScope: string(p.SnoozeScope), AllowRemoteDismiss: p.AllowRemoteDismiss,
			AllowRemoteSnooze: p.AllowRemoteSnooze, DismissConsentEpoch: p.DismissConsentEpoch, SnoozeConsentEpoch: p.SnoozeConsentEpoch,
			OptedInAt: optedInAt, Sound: p.Sound, UpdatedAt: now, ConsentChanged: consentChanged})
	}
	return q.InsertParticipation(ctx, store.InsertParticipationParams{AlarmID: alarmID, UserID: userID, OptedIn: p.OptedIn,
		Revision: p.Revision, MembershipEpoch: p.MembershipEpoch, SnoozeMinutes: int32(p.SnoozeMinutes),
		DismissScope: string(p.DismissScope), SnoozeScope: string(p.SnoozeScope), AllowRemoteDismiss: p.AllowRemoteDismiss,
		AllowRemoteSnooze: p.AllowRemoteSnooze, DismissConsentEpoch: p.DismissConsentEpoch, SnoozeConsentEpoch: p.SnoozeConsentEpoch,
		OptedInAt: optedInAt, Sound: p.Sound, UpdatedAt: now, ConsentChanged: consentChanged})
}

// activeMembership is Core.kt activeMembership: the not removed membership, or nil.
func activeMembership(ctx context.Context, q *store.Queries, groupID, userID uuid.UUID) (*store.Membership, error) {
	m, err := q.ActiveMembership(ctx, store.ActiveMembershipParams{GroupID: groupID, UserID: userID})
	if found, err := noRows(err); err != nil || !found {
		return nil, err
	}
	return &m, nil
}

// alarmAudience is Core.kt alarmAudience: the personal owner, or the group's current members in the database's order.
func alarmAudience(ctx context.Context, q *store.Queries, a alarmRecord) ([]uuid.UUID, error) {
	if a.scope() == domain.PersonalAlarm {
		if a.row.OwnerUserID == nil {
			return nil, nil
		}
		return []uuid.UUID{*a.row.OwnerUserID}, nil
	}
	if a.row.GroupID == nil {
		return nil, fmt.Errorf("group alarm %s has no group", a.row.ID)
	}
	members, err := q.ActiveMembers(ctx, *a.row.GroupID)
	if err != nil {
		return nil, err
	}
	out := make([]uuid.UUID, len(members))
	for i, m := range members {
		out[i] = m.UserID
	}
	return out, nil
}

// groupEntitlements is Entitlements.kt groupEntitlements: the current Owner's plan, FREE without an Owner.
func (a *App) groupEntitlements(ctx context.Context, q *store.Queries, groupID uuid.UUID) (Entitlements, error) {
	owners, err := q.GroupOwner(ctx, groupID)
	if err != nil {
		return Entitlements{}, err
	}
	switch len(owners) {
	case 0:
		return a.Plans.Free, nil
	case 1:
		return a.entitlements(ctx, q, owners[0])
	}
	return Entitlements{}, fmt.Errorf("group %s has %d owners", groupID, len(owners)) // singleOrNull throws there
}

// javaUUIDHash is java.util.UUID.hashCode.
func javaUUIDHash(id uuid.UUID) int32 {
	hilo := int64(binary.BigEndian.Uint64(id[:8])) ^ int64(binary.BigEndian.Uint64(id[8:]))
	return int32(hilo>>32) ^ int32(hilo)
}

// notifyGroup is Events.kt notifyGroup: a non-durable wake-up of the group's shard (SyncHub.groupShardOf).
func notifyGroup(ctx context.Context, q *store.Queries, groupID uuid.UUID) error {
	return q.NotifyGroup(ctx, strconv.Itoa(int(javaUUIDHash(groupID)&63)))
}

// ---------------------------------------------------------------- the recipient's projection (Events.kt)

// openOwnStates is Events.kt openOwnStates: the user's own states of still-open occurrences of the alarm.
func openOwnStates(ctx context.Context, q *store.Queries, alarmID, userID uuid.UUID, now time.Time) ([]domain.OwnStateWire, error) {
	rows, err := q.OpenOwnStates(ctx, store.OpenOwnStatesParams{AlarmID: alarmID, UserID: userID, ExpiresAt: now})
	if err != nil {
		return nil, err
	}
	out := make([]domain.OwnStateWire, 0, len(rows))
	for _, r := range rows {
		gate, err := q.GateRemoteSnoozeCount(ctx, store.GateRemoteSnoozeCountParams{OccurrenceID: r.OccurrenceID, UserID: userID})
		if err != nil {
			return nil, err
		}
		remote := 0
		if len(gate) > 0 {
			remote = int(gate[0])
		}
		out = append(out, domain.OwnStateWire{OccurrenceID: r.OccurrenceID.String(), OwnState: ownStateOf(r, remote)})
	}
	return out, nil
}

// ownStateOf is Core.kt toOwnState.
func ownStateOf(r store.MemberState, remoteSnoozeCount int) domain.OwnState {
	return domain.OwnState{Kind: domain.OwnKind(r.OwnKind), SnoozeUntil: r.OwnSnoozeUntil, OwnSnoozeCount: int(r.OwnSnoozeCount),
		RemoteSnoozeCount: remoteSnoozeCount, Revision: r.Revision, ActionAt: r.ActionAt, LastActionID: uuidText(r.LastActionID)}
}

func optInt(v *int32) *int {
	if v == nil {
		return nil
	}
	n := int(*v)
	return &n
}

// effectWire is Events.kt toEffectDto.
func effectWire(r store.RemoteEffect) domain.EffectWire {
	return domain.EffectWire{EffectID: r.ID.String(), OriginActionID: r.OriginActionID.String(), OccurrenceID: r.OccurrenceID.String(),
		Type: domain.ActionType(r.Type), TargetConsentEpoch: r.TargetConsentEpoch, ExpiresAt: r.ExpiresAt, SnoozeUntil: r.SnoozeUntil,
		SnoozeCount: optInt(r.SnoozeCount), RemoteSnoozeCount: optInt(r.RemoteSnoozeCount), RingingCycleID: r.RingingCycleID,
		ActorUserID: uuidText(r.VisibleActorID)}
}

// alarmUpsertFor is Events.kt alarmUpsertFor: the definition (no writer's name), the user's participation, own states of
// open occurrences and valid effects.
func alarmUpsertFor(ctx context.Context, q *store.Queries, a alarmRecord, userID uuid.UUID, now time.Time) (domain.AlarmUpsert, error) {
	def, err := a.definitionWire()
	if err != nil {
		return domain.AlarmUpsert{}, err
	}
	out := domain.AlarmUpsert{Definition: def}
	part, err := loadParticipation(ctx, q, a.row.ID, userID, false)
	if err != nil {
		return out, err
	}
	if part != nil {
		w := part.wire()
		out.Participation = &w
	}
	if out.OwnStates, err = openOwnStates(ctx, q, a.row.ID, userID, now); err != nil {
		return out, err
	}
	effects, err := q.ValidEffects(ctx, store.ValidEffectsParams{AlarmID: a.row.ID, TargetUserID: userID, ExpiresAt: now})
	if err != nil {
		return out, err
	}
	out.Effects = make([]domain.EffectWire, len(effects))
	for i, e := range effects {
		out.Effects[i] = effectWire(e)
	}
	return out, nil
}

// emitAlarmChanged is Events.kt emitAlarmChanged: ALARM_UPSERT (ALARM_DELETE once deleted) to every user who can read the
// alarm, each with their own projection; a group alarm skips a recipient no longer in the group.
func (a *App) emitAlarmChanged(ctx context.Context, q *store.Queries, alarm alarmRecord, recipients []uuid.UUID, excludeDevice *uuid.UUID,
	closesMembership bool) error {
	now := a.Now()
	if recipients == nil {
		var err error
		if recipients, err = alarmAudience(ctx, q, alarm); err != nil {
			return err
		}
	}
	for _, user := range recipients {
		var epoch *int64
		if g := alarm.row.GroupID; g != nil {
			m, err := activeMembership(ctx, q, *g, user)
			if err != nil {
				return err
			}
			if m == nil {
				continue
			}
			epoch = &m.MembershipEpoch
		}
		spec := EventSpec{AggregateID: alarm.row.ID, AggregateRevision: alarm.row.Revision, GroupID: alarm.row.GroupID,
			MembershipEpoch: epoch, ClosesMembership: closesMembership, Push: PushAlarmDevices, ExcludeDevice: excludeDevice}
		if d := alarm.row.DeletedAt; d != nil {
			spec.Type = domain.MsgAlarmDelete
			spec.Payload = domain.AlarmDelete{AlarmID: alarm.row.ID.String(), Revision: alarm.row.Revision, DeletedAt: *d, EffectiveAt: *d}
			spec.EffectiveAt = d
		} else {
			upsert, err := alarmUpsertFor(ctx, q, alarm, user, now)
			if err != nil {
				return err
			}
			eff := upsert.Definition.Schedule.EffectiveAt
			spec.Type, spec.Payload, spec.EffectiveAt = domain.MsgAlarmUpsert, upsert, &eff
		}
		if _, _, err := a.Emit(ctx, q, user, spec); err != nil {
			return err
		}
	}
	return nil
}

// revokePendingEffects is Alarms.kt revokePendingEffects: not-yet-applied effects to the user are cancelled (applied ones
// stay) and the user is told per occurrence with REMOTE_EFFECT_REVOKED, its revision the sum of the target's effect
// revisions on that occurrence.
func (a *App) revokePendingEffects(ctx context.Context, q *store.Queries, alarmID, userID uuid.UUID, types []domain.ActionType,
	groupID *uuid.UUID, epoch *int64, closesMembership bool) error {
	if len(types) == 0 {
		return nil
	}
	names := make([]string, len(types))
	for i, t := range types {
		names[i] = string(t)
	}
	rows, err := q.RevokePendingEffects(ctx, store.RevokePendingEffectsParams{UpdatedAt: a.Now(), AlarmID: alarmID, TargetUserID: userID,
		Types: names})
	if err != nil {
		return err
	}
	// groupBy: occurrences in the order they first appear, each with its effects in order.
	var order []uuid.UUID
	byOccurrence := map[uuid.UUID][]string{}
	for _, r := range rows {
		if _, ok := byOccurrence[r.OccurrenceID]; !ok {
			order = append(order, r.OccurrenceID)
		}
		byOccurrence[r.OccurrenceID] = append(byOccurrence[r.OccurrenceID], r.ID.String())
	}
	for _, occ := range order {
		revision, err := q.EffectRevisionSum(ctx, store.EffectRevisionSumParams{OccurrenceID: occ, TargetUserID: userID})
		if err != nil {
			return err
		}
		o := occ
		if _, _, err := a.Emit(ctx, q, userID, EventSpec{Type: domain.MsgRemoteEffectRevoked, AggregateID: occ, AggregateRevision: revision,
			Payload: domain.RemoteEffectRevoked{OccurrenceID: occ.String(), EffectIDs: byOccurrence[occ]}, GroupID: groupID,
			MembershipEpoch: epoch, ClosesMembership: closesMembership, OccurrenceID: &o, Push: PushAlarmDevices}); err != nil {
			return err
		}
	}
	return nil
}

// ---------------------------------------------------------------- access (Alarms.kt requireReadable, requireWritable)

// readable is an alarm the caller may read, with the caller's membership for a group alarm.
type readable struct {
	alarm      alarmRecord
	membership *store.Membership
}

// requireReadable: the personal owner or a current member of the alarm's group; anyone else 404 (existence hidden).
func (a *App) requireReadable(ctx context.Context, q *store.Queries, p Principal, alarmID uuid.UUID, forUpdate bool) (readable, error) {
	alarm, err := a.loadAlarm(ctx, q, alarmID, forUpdate)
	if err != nil {
		return readable{}, err
	}
	if alarm == nil {
		return readable{}, httpx.NotFound("")
	}
	if alarm.scope() == domain.PersonalAlarm {
		if alarm.row.OwnerUserID == nil || *alarm.row.OwnerUserID != p.UserID {
			return readable{}, httpx.NotFound("")
		}
		return readable{alarm: *alarm}, nil
	}
	if alarm.row.GroupID == nil {
		return readable{}, fmt.Errorf("group alarm %s has no group", alarmID)
	}
	m, err := activeMembership(ctx, q, *alarm.row.GroupID, p.UserID)
	if err != nil {
		return readable{}, err
	}
	if m == nil {
		return readable{}, httpx.NotFound("")
	}
	return readable{alarm: *alarm, membership: m}, nil
}

// requireWritable: readable and locked; in a group the Owner or an Admin (403 ROLE_REQUIRED) of a group still there (404)
// and not archived (422 GROUP_ARCHIVED); then not deleted (410 ALARM_DELETED).
func (a *App) requireWritable(ctx context.Context, q *store.Queries, p Principal, alarmID uuid.UUID) (readable, error) {
	r, err := a.requireReadable(ctx, q, p, alarmID, true)
	if err != nil {
		return r, err
	}
	if m := r.membership; m != nil {
		if m.Role == roleMember {
			return r, httpx.Forbidden("ROLE_REQUIRED")
		}
		g, err := q.GroupByID(ctx, m.GroupID)
		if found, err := noRows(err); err != nil {
			return r, err
		} else if !found {
			return r, httpx.NotFound("")
		}
		if g.ArchivedAt != nil {
			return r, httpx.Policy("GROUP_ARCHIVED")
		}
	}
	if r.alarm.row.DeletedAt != nil {
		return r, httpx.Gone("ALARM_DELETED")
	}
	return r, nil
}

// alarmDto is Alarms.kt dto: the live definition, the caller's own participation, whether they may edit, and the
// membership epoch of a group alarm.
func (a *App) alarmDto(ctx context.Context, q *store.Queries, alarm alarmRecord, p Principal, m *store.Membership,
	names map[uuid.UUID]string) (api.AlarmDto, error) {
	if names == nil {
		var err error
		if names, err = editorNames(ctx, q, []alarmRecord{alarm}); err != nil {
			return api.AlarmDto{}, err
		}
	}
	def, err := alarm.definitionDto(names)
	if err != nil {
		return api.AlarmDto{}, err
	}
	out := api.AlarmDto{Definition: def,
		CanEdit: alarm.row.DeletedAt == nil && (alarm.scope() == domain.PersonalAlarm || m == nil || m.Role != roleMember)}
	part, err := loadParticipation(ctx, q, alarm.row.ID, p.UserID, false)
	if err != nil {
		return out, err
	}
	if part != nil {
		d := participationDto(*part)
		out.Participation = &d
	}
	if m != nil {
		e := api.Dec(m.MembershipEpoch)
		out.MembershipEpoch = &e
	}
	return out, nil
}

// ---------------------------------------------------------------- alarm writes (Alarms.kt create, update, delete)

func (a *App) insertAlarm(ctx context.Context, q *store.Queries, id uuid.UUID, scope domain.AlarmScope, owner, group *uuid.UUID,
	title string, version int64, effectiveAt time.Time, rule domain.ScheduleRule, createdBy uuid.UUID, now time.Time) error {
	if err := q.InsertAlarm(ctx, store.InsertAlarmParams{ID: id, Scope: string(scope), OwnerUserID: owner, GroupID: group, Title: title,
		Revision: 1, ScheduleVersion: version, EffectiveAt: effectiveAt, CreatedBy: &createdBy, CreatedAt: now}); err != nil {
		return err
	}
	return insertVersion(ctx, q, id, version, effectiveAt, rule)
}

func insertVersion(ctx context.Context, q *store.Queries, id uuid.UUID, version int64, effectiveAt time.Time, rule domain.ScheduleRule) error {
	end := pgtype.Date{}
	if rule.EndDate != nil {
		end = pgDate(*rule.EndDate)
	}
	return q.InsertAlarmVersion(ctx, store.InsertAlarmVersionParams{AlarmID: id, Version: version, EffectiveAt: effectiveAt,
		LocalTime: rule.LocalTime.String(), Weekdays: int32(rule.Weekdays), ZoneID: rule.Zone, StartDate: pgDate(rule.StartDate),
		EndDate: end, Enabled: rule.Enabled})
}

// CreateAlarm is POST /alarms (Alarms.kt create), in the Kotlin server's order: the rule (400 INVALID_REQUEST); a personal
// alarm has no group (400 PERSONAL_ALARM_HAS_NO_GROUP), locks the user and is bounded by the plan (422
// ALARM_LIMIT_EXCEEDED); a group alarm needs a canonical group ID (400 GROUP_REQUIRED), a current membership (404) as
// Owner or Admin (403 ROLE_REQUIRED) of a group still there (404, locked), not archived (422 GROUP_ARCHIVED), under the
// Owner's plan (422 GROUP_ALARM_LIMIT_EXCEEDED); then the title (400). A personal alarm's owner takes part at once; a
// group alarm starts opted out for everyone, its creator included.
func (a *App) CreateAlarm(ctx context.Context, q *store.Queries, p Principal, req api.AlarmCreate, requestID string) (api.AlarmDto, error) {
	now := a.Now()
	id := a.NewID()
	rule, err := toRule(req.Schedule)
	if err != nil {
		return api.AlarmDto{}, err
	}
	scope := domain.AlarmScope(req.Scope)
	var owner, group *uuid.UUID
	var m *store.Membership
	switch scope {
	case domain.PersonalAlarm:
		if req.GroupID != nil {
			return api.AlarmDto{}, httpx.BadRequest("PERSONAL_ALARM_HAS_NO_GROUP")
		}
		if _, err := q.UserByIDForUpdate(ctx, p.UserID); err != nil {
			return api.AlarmDto{}, err
		}
		limits, err := a.entitlements(ctx, q, p.UserID)
		if err != nil {
			return api.AlarmDto{}, err
		}
		count, err := q.CountPersonalAlarms(ctx, &p.UserID)
		if err != nil {
			return api.AlarmDto{}, err
		}
		if count >= int64(limits.PersonalAlarms) {
			return api.AlarmDto{}, httpx.Policy("ALARM_LIMIT_EXCEEDED")
		}
		owner = &p.UserID
	default:
		var gid uuid.UUID
		ok := false
		if req.GroupID != nil {
			gid, ok = canonicalUUID(*req.GroupID)
		}
		if !ok {
			return api.AlarmDto{}, httpx.BadRequest("GROUP_REQUIRED")
		}
		if m, err = activeMembership(ctx, q, gid, p.UserID); err != nil {
			return api.AlarmDto{}, err
		}
		if m == nil {
			return api.AlarmDto{}, httpx.NotFound("")
		}
		if m.Role == roleMember {
			return api.AlarmDto{}, httpx.Forbidden("ROLE_REQUIRED")
		}
		g, err := q.GroupByIDForUpdate(ctx, gid)
		if found, err := noRows(err); err != nil {
			return api.AlarmDto{}, err
		} else if !found {
			return api.AlarmDto{}, httpx.NotFound("")
		}
		if g.ArchivedAt != nil {
			return api.AlarmDto{}, httpx.Policy("GROUP_ARCHIVED")
		}
		count, err := q.CountGroupAlarms(ctx, &gid)
		if err != nil {
			return api.AlarmDto{}, err
		}
		limits, err := a.groupEntitlements(ctx, q, gid)
		if err != nil {
			return api.AlarmDto{}, err
		}
		if count >= int64(limits.ActiveAlarmsPerGroup) {
			return api.AlarmDto{}, httpx.Policy("GROUP_ALARM_LIMIT_EXCEEDED")
		}
		group = &gid
	}
	if !domain.ValidTitle(req.Title) {
		return api.AlarmDto{}, httpx.ErrInvalidRequest // AlarmDefinition's require
	}
	if err := a.insertAlarm(ctx, q, id, scope, owner, group, req.Title, 1, now, rule, p.UserID, now); err != nil {
		return api.AlarmDto{}, err
	}
	if scope == domain.PersonalAlarm {
		if err := saveParticipation(ctx, q, ownerParticipation(id, p.UserID), now, false); err != nil {
			return api.AlarmDto{}, err
		}
	}
	alarm, err := a.loadAlarm(ctx, q, id, false)
	if err != nil {
		return api.AlarmDto{}, err
	}
	if err := a.emitAlarmChanged(ctx, q, *alarm, nil, &p.DeviceID, false); err != nil {
		return api.AlarmDto{}, err
	}
	if err := a.Audit(ctx, q, requestID, "ALARM_CREATE", &p.UserID, ptr("alarm"), ptr(id.String()), string(scope)); err != nil {
		return api.AlarmDto{}, err
	}
	return a.alarmDto(ctx, q, *alarm, p, m, nil)
}

// conflictWith is the 409 REVISION_CONFLICT of an edit: the current revision and the caller's view of the alarm as it is
// (G2: a 3-way comparison without a refetch).
func (a *App) conflictWith(ctx context.Context, q *store.Queries, r readable, p Principal, current int64) error {
	latest, err := a.alarmDto(ctx, q, r.alarm, p, r.membership, nil)
	if err != nil {
		return err
	}
	e := httpx.Conflict("REVISION_CONFLICT")
	e.CurrentRevision, e.LatestAlarm = &current, latest
	return e
}

// UpdateAlarm is PATCH /alarms/{id} (Alarms.kt update): writable (requireWritable), then the rule (400), then the edit's
// own checks (410, 409 with the latest alarm, the title 400). A changed rule adds a schedule version.
func (a *App) UpdateAlarm(ctx context.Context, q *store.Queries, p Principal, alarmID uuid.UUID, req api.AlarmUpdate, requestID string) (api.AlarmDto, error) {
	r, err := a.requireWritable(ctx, q, p, alarmID)
	if err != nil {
		return api.AlarmDto{}, err
	}
	now := a.Now()
	current, err := r.alarm.domainAlarm()
	if err != nil {
		return api.AlarmDto{}, err
	}
	rule, err := toRule(req.Schedule) // evaluated as edit's argument, before its checks
	if err != nil {
		return api.AlarmDto{}, err
	}
	res, err := domain.EditAlarm(current, int64(req.BaseRevision), req.Title, rule, now)
	if err != nil {
		return api.AlarmDto{}, invalidRequest(err)
	}
	switch res.Outcome {
	case domain.EditConflict:
		return api.AlarmDto{}, a.conflictWith(ctx, q, r, p, res.CurrentRevision)
	case domain.EditGone:
		return api.AlarmDto{}, httpx.Gone("ALARM_DELETED")
	}
	next := res.Alarm
	if err := q.UpdateAlarmDefinition(ctx, store.UpdateAlarmDefinitionParams{ID: alarmID, Title: next.Title, Revision: next.Revision,
		ScheduleVersion: next.Schedule.Version, EffectiveAt: next.Schedule.EffectiveAt, UpdatedAt: now, UpdatedBy: &p.UserID}); err != nil {
		return api.AlarmDto{}, err
	}
	if res.NewScheduleVersion {
		if err := insertVersion(ctx, q, alarmID, next.Schedule.Version, next.Schedule.EffectiveAt, next.Schedule.Rule); err != nil {
			return api.AlarmDto{}, err
		}
	}
	return a.afterWrite(ctx, q, p, alarmID, r.membership, requestID, "ALARM_UPDATE")
}

// DeleteAlarm is DELETE /alarms/{id}?baseRevision= (Alarms.kt delete): writable, then 409 or 410; a tombstone with the
// revision raised.
func (a *App) DeleteAlarm(ctx context.Context, q *store.Queries, p Principal, alarmID uuid.UUID, baseRevision int64, requestID string) (api.AlarmDto, error) {
	r, err := a.requireWritable(ctx, q, p, alarmID)
	if err != nil {
		return api.AlarmDto{}, err
	}
	now := a.Now()
	current, err := r.alarm.domainAlarm()
	if err != nil {
		return api.AlarmDto{}, err
	}
	res := domain.DeleteAlarm(current, baseRevision, now)
	switch res.Outcome {
	case domain.EditConflict:
		return api.AlarmDto{}, a.conflictWith(ctx, q, r, p, res.CurrentRevision)
	case domain.EditGone:
		return api.AlarmDto{}, httpx.Gone("ALARM_DELETED")
	}
	if err := q.MarkAlarmDeleted(ctx, store.MarkAlarmDeletedParams{ID: alarmID, Revision: res.Alarm.Revision, DeletedAt: &now,
		UpdatedBy: &p.UserID}); err != nil {
		return api.AlarmDto{}, err
	}
	return a.afterWrite(ctx, q, p, alarmID, r.membership, requestID, "ALARM_DELETE")
}

// afterWrite reloads the alarm, tells its readers (not the writing device), audits and answers the caller's view.
func (a *App) afterWrite(ctx context.Context, q *store.Queries, p Principal, alarmID uuid.UUID, m *store.Membership, requestID,
	action string) (api.AlarmDto, error) {
	alarm, err := a.loadAlarm(ctx, q, alarmID, false)
	if err != nil {
		return api.AlarmDto{}, err
	}
	if err := a.emitAlarmChanged(ctx, q, *alarm, nil, &p.DeviceID, false); err != nil {
		return api.AlarmDto{}, err
	}
	if err := a.Audit(ctx, q, requestID, action, &p.UserID, ptr("alarm"), ptr(alarmID.String()), "OK"); err != nil {
		return api.AlarmDto{}, err
	}
	return a.alarmDto(ctx, q, *alarm, p, m, nil)
}

// GetAlarm is GET /alarms/{id}.
func (a *App) GetAlarm(ctx context.Context, p Principal, alarmID uuid.UUID) (api.AlarmDto, error) {
	var out api.AlarmDto
	err := a.ReadTx(ctx, func(q *store.Queries) error {
		r, err := a.requireReadable(ctx, q, p, alarmID, false)
		if err != nil {
			return err
		}
		out, err = a.alarmDto(ctx, q, r.alarm, p, r.membership, nil)
		return err
	})
	return out, err
}

// ListAlarms is GET /alarms (Alarms.kt list): personal alarms and alarms of current groups, alive, ordered by the ID's text
// (PostgreSQL's bytewise UUID order), a page of limit with the last ID as the next cursor.
func (a *App) ListAlarms(ctx context.Context, p Principal, cursor *uuid.UUID, limit int) (api.AlarmList, error) {
	var out api.AlarmList
	err := a.ReadTx(ctx, func(q *store.Queries) error {
		ms, err := q.ActiveMembershipsOfUser(ctx, p.UserID)
		if err != nil {
			return err
		}
		memberships := make(map[uuid.UUID]*store.Membership, len(ms))
		groups := make([]uuid.UUID, 0, len(ms))
		for i := range ms {
			memberships[ms[i].GroupID] = &ms[i]
			groups = append(groups, ms[i].GroupID)
		}
		rows, err := q.ReadableAlarms(ctx, store.ReadableAlarmsParams{UserID: &p.UserID, GroupIds: groups, After: cursor})
		if err != nil {
			return err
		}
		alarms, err := withVersions(ctx, q, rows)
		if err != nil {
			return err
		}
		slices.SortStableFunc(alarms, func(x, y alarmRecord) int {
			xs, ys := x.row.ID.String(), y.row.ID.String()
			switch {
			case xs < ys:
				return -1
			case xs > ys:
				return 1
			}
			return 0
		})
		page := alarms[:min(limit, len(alarms))]
		names, err := editorNames(ctx, q, page)
		if err != nil {
			return err
		}
		out.Alarms = make([]api.AlarmDto, 0, len(page))
		for _, al := range page {
			var m *store.Membership
			if g := al.row.GroupID; g != nil {
				m = memberships[*g]
			}
			d, err := a.alarmDto(ctx, q, al, p, m, names)
			if err != nil {
				return err
			}
			out.Alarms = append(out.Alarms, d)
		}
		if len(alarms) > limit {
			next := page[len(page)-1].row.ID.String()
			out.NextCursor = &next
		}
		return nil
	})
	return out, err
}

// ---------------------------------------------------------------- imports (Alarms.kt import)

// Import is POST /imports: (user, importId, localAlarmId) is idempotent, and the local UUID is kept when free so occurrence
// IDs stay. In the Kotlin server's order: the import ID (400 INVALID_IMPORT_ID), the user locked, the count against the
// plan (400 INVALID_IMPORT); per item the local ID's length in UTF-16 units (400 INVALID_LOCAL_ALARM_ID), an earlier
// mapping (answered as it is now), the plan (422), the schedule version (400 INVALID_SCHEDULE_VERSION), the snooze length
// (400 INVALID_SNOOZE_MINUTES), the sound (400 INVALID_SOUND), the rule and the title (400 INVALID_REQUEST).
func (a *App) Import(ctx context.Context, q *store.Queries, p Principal, req api.ImportRequest, requestID string) (api.ImportResult, error) {
	importID, ok := canonicalUUID(req.ImportID)
	if !ok {
		return api.ImportResult{}, httpx.BadRequest("INVALID_IMPORT_ID")
	}
	if _, err := q.UserByIDForUpdate(ctx, p.UserID); err != nil {
		return api.ImportResult{}, err
	}
	limits, err := a.entitlements(ctx, q, p.UserID)
	if err != nil {
		return api.ImportResult{}, err
	}
	if len(req.Alarms) < 1 || len(req.Alarms) > limits.PersonalAlarms {
		return api.ImportResult{}, httpx.BadRequest("INVALID_IMPORT")
	}
	now := a.Now()
	out := api.ImportResult{ImportID: importID.String(), Items: make([]api.ImportMapping, 0, len(req.Alarms))}
	for _, item := range req.Alarms {
		mapping, err := a.importOne(ctx, q, p, importID, item, limits, now)
		if err != nil {
			return api.ImportResult{}, err
		}
		out.Items = append(out.Items, mapping)
	}
	if err := a.Audit(ctx, q, requestID, "IMPORT", &p.UserID, nil, nil, strconv.Itoa(len(out.Items))); err != nil {
		return api.ImportResult{}, err
	}
	return out, nil
}

func (a *App) importOne(ctx context.Context, q *store.Queries, p Principal, importID uuid.UUID, item api.ImportAlarm, limits Entitlements,
	now time.Time) (api.ImportMapping, error) {
	if n := utf16Len(item.LocalAlarmID); n < 1 || n > 64 {
		return api.ImportMapping{}, httpx.BadRequest("INVALID_LOCAL_ALARM_ID")
	}
	existing, err := q.ImportedAlarm(ctx, store.ImportedAlarmParams{UserID: p.UserID, ImportID: importID, LocalAlarmID: item.LocalAlarmID})
	if found, err := noRows(err); err != nil {
		return api.ImportMapping{}, err
	} else if found {
		alarm, err := a.loadAlarm(ctx, q, existing, false)
		if err != nil {
			return api.ImportMapping{}, err
		}
		if alarm == nil {
			return api.ImportMapping{}, fmt.Errorf("imported alarm %s is gone", existing) // loadAlarm(…)!! there
		}
		return api.ImportMapping{LocalAlarmID: item.LocalAlarmID, AlarmID: existing.String(), Revision: api.Dec(alarm.row.Revision)}, nil
	}
	count, err := q.CountPersonalAlarms(ctx, &p.UserID)
	if err != nil {
		return api.ImportMapping{}, err
	}
	if count >= int64(limits.PersonalAlarms) {
		return api.ImportMapping{}, httpx.Policy("ALARM_LIMIT_EXCEEDED")
	}
	id := uuid.UUID{}
	if local, ok := canonicalUUID(item.LocalAlarmID); ok {
		taken, err := a.loadAlarm(ctx, q, local, false)
		if err != nil {
			return api.ImportMapping{}, err
		}
		if taken == nil {
			id = local
		}
	}
	if id == (uuid.UUID{}) {
		id = a.NewID()
	}
	if item.ScheduleVersion < 1 {
		return api.ImportMapping{}, httpx.BadRequest("INVALID_SCHEDULE_VERSION")
	}
	if s := item.SnoozeMinutes; s != nil && !slices.Contains(domain.AlarmSnoozeMinutes, int(*s)) {
		return api.ImportMapping{}, httpx.BadRequest("INVALID_SNOOZE_MINUTES")
	}
	if s := item.Sound; s != nil && !domain.KnownSound(*s) {
		return api.ImportMapping{}, httpx.BadRequest("INVALID_SOUND")
	}
	effective := item.EffectiveAt.Time
	if now.Before(effective) {
		effective = now
	}
	rule, err := toRule(item.Schedule)
	if err != nil {
		return api.ImportMapping{}, err
	}
	if !domain.ValidTitle(item.Title) {
		return api.ImportMapping{}, httpx.ErrInvalidRequest
	}
	if err := a.insertAlarm(ctx, q, id, domain.PersonalAlarm, &p.UserID, nil, item.Title, int64(item.ScheduleVersion),
		storedInstant(effective), rule, p.UserID, now); err != nil {
		return api.ImportMapping{}, err
	}
	owner := ownerParticipation(id, p.UserID)
	if item.SnoozeMinutes != nil {
		owner.SnoozeMinutes = int(*item.SnoozeMinutes)
	}
	if item.Sound != nil {
		owner.Sound = *item.Sound
	}
	if err := saveParticipation(ctx, q, owner, now, false); err != nil {
		return api.ImportMapping{}, err
	}
	if err := q.InsertImport(ctx, store.InsertImportParams{UserID: p.UserID, ImportID: importID, LocalAlarmID: item.LocalAlarmID,
		AlarmID: id, CreatedAt: now}); err != nil {
		return api.ImportMapping{}, err
	}
	alarm, err := a.loadAlarm(ctx, q, id, false)
	if err != nil {
		return api.ImportMapping{}, err
	}
	if err := a.emitAlarmChanged(ctx, q, *alarm, nil, &p.DeviceID, false); err != nil {
		return api.ImportMapping{}, err
	}
	return api.ImportMapping{LocalAlarmID: item.LocalAlarmID, AlarmID: id.String(), Revision: 1}, nil
}

// ---------------------------------------------------------------- participation and consent (Alarms.kt)

var actionTypes = []domain.ActionType{domain.Dismiss, domain.Snooze}

// currentParticipation is Alarms.kt currentParticipation (the row locked): a personal alarm's owner without a row takes
// part; a group member without one has the opted-out default; a new membership period starts opted out from the stored
// row with the new epoch.
func currentParticipation(ctx context.Context, q *store.Queries, alarm alarmRecord, userID uuid.UUID, m *store.Membership) (participation, error) {
	stored, err := loadParticipation(ctx, q, alarm.row.ID, userID, true)
	if err != nil {
		return participation{}, err
	}
	switch {
	case stored == nil && alarm.scope() == domain.PersonalAlarm:
		return ownerParticipation(alarm.row.ID, userID), nil
	case stored == nil:
		if m == nil {
			return participation{}, fmt.Errorf("group alarm %s without a membership", alarm.row.ID) // m!! there
		}
		return newParticipation(alarm.row.ID, userID, false, 0, &m.MembershipEpoch), nil
	case m != nil && !eqInt64(stored.MembershipEpoch, &m.MembershipEpoch):
		next := *stored
		next.MembershipEpoch, next.OptedIn, next.OptedInAt = &m.MembershipEpoch, false, nil
		return next, nil
	}
	return *stored, nil
}

func revokeAll(p participation, types ...domain.ActionType) (participation, error) {
	q, err := p.Participation.Revoke(types...)
	if err != nil {
		return p, err
	}
	p.Participation = q
	return p, nil
}

func eventFor(m *store.Membership) *int64 {
	if m == nil {
		return nil
	}
	return &m.MembershipEpoch
}

// SetParticipation is PUT /alarms/{id}/participation (Alarms.kt setParticipation), in the Kotlin server's order: readable
// and locked, not deleted (410), the base revision (409 with the server's participation); an opted-out row counts as
// consent off; the web may not grant or widen (403 WEB_GRANT_NOT_SUPPORTED); a personal alarm always takes part (422
// PERSONAL_ALWAYS_PARTICIPATES) on its own devices only (422 PERSONAL_SELF_ONLY); the snooze length (400), the sound
// (400); then per action type the consent (422 CONSENT_CONFIRMATION_REQUIRED for a new grant without confirmation) and
// the scope (422 with ConsentPolicy's code). Opting out ends both remote consents whatever the request echoes.
func (a *App) SetParticipation(ctx context.Context, q *store.Queries, p Principal, alarmID uuid.UUID, req api.ParticipationUpdate,
	requestID string) (api.ParticipationDto, error) {
	r, err := a.requireReadable(ctx, q, p, alarmID, true)
	if err != nil {
		return api.ParticipationDto{}, err
	}
	alarm, m := r.alarm, r.membership
	if alarm.row.DeletedAt != nil {
		return api.ParticipationDto{}, httpx.Gone("ALARM_DELETED")
	}
	base, err := currentParticipation(ctx, q, alarm, p.UserID, m)
	if err != nil {
		return api.ParticipationDto{}, err
	}
	if int64(req.BaseRevision) != base.Revision {
		e := httpx.Conflict("REVISION_CONFLICT")
		rev := base.Revision
		e.CurrentRevision, e.Participation = &rev, participationDto(base)
		return api.ParticipationDto{}, e
	}
	effective := base
	if !base.OptedIn {
		if effective, err = revokeAll(base, actionTypes...); err != nil {
			return api.ParticipationDto{}, err
		}
		effective.Revision = base.Revision
	}
	dismissScope, snoozeScope := domain.Scope(req.DismissScope), domain.Scope(req.SnoozeScope)
	if p.Platform == api.Web && req.OptedIn {
		grants := req.AllowRemoteDismiss && !effective.AllowRemoteDismiss || req.AllowRemoteSnooze && !effective.AllowRemoteSnooze
		widens := dismissScope == domain.ConsentedGroup && effective.DismissScope != domain.ConsentedGroup ||
			snoozeScope == domain.ConsentedGroup && effective.SnoozeScope != domain.ConsentedGroup
		if grants || widens {
			return api.ParticipationDto{}, httpx.Forbidden("WEB_GRANT_NOT_SUPPORTED")
		}
	}
	if alarm.scope() == domain.PersonalAlarm {
		if !req.OptedIn {
			return api.ParticipationDto{}, httpx.Policy("PERSONAL_ALWAYS_PARTICIPATES")
		}
		if req.AllowRemoteDismiss || req.AllowRemoteSnooze {
			return api.ParticipationDto{}, httpx.Policy("PERSONAL_SELF_ONLY")
		}
	}
	if !slices.Contains(domain.AlarmSnoozeMinutes, int(req.SnoozeMinutes)) {
		return api.ParticipationDto{}, httpx.BadRequest("INVALID_SNOOZE_MINUTES")
	}
	if req.Sound != nil && !domain.KnownSound(*req.Sound) {
		return api.ParticipationDto{}, httpx.BadRequest("INVALID_SOUND")
	}
	next := effective
	if !req.OptedIn {
		if next, err = revokeAll(effective, actionTypes...); err != nil {
			return api.ParticipationDto{}, err
		}
	} else {
		for _, t := range actionTypes {
			want, scope := req.AllowRemoteDismiss, dismissScope
			if t == domain.Snooze {
				want, scope = req.AllowRemoteSnooze, snoozeScope
			}
			if want && !next.Allows(t) && !req.ConsentConfirmed {
				return api.ParticipationDto{}, httpx.Policy("CONSENT_CONFIRMATION_REQUIRED")
			}
			allowed, err := next.Participation.SetAllow(t, want)
			if err != nil {
				return api.ParticipationDto{}, err
			}
			scoped, change, err := allowed.SetScope(t, scope, alarm.scope())
			if err != nil {
				return api.ParticipationDto{}, err
			}
			if change != domain.ScopeOK {
				return api.ParticipationDto{}, httpx.Policy(string(change))
			}
			next.Participation = scoped
		}
	}
	next.OptedIn, next.SnoozeMinutes, next.Revision = req.OptedIn, int(req.SnoozeMinutes), base.Revision
	next.Sound = base.Sound
	if req.Sound != nil {
		next.Sound = *req.Sound
	}
	if next.equal(base) {
		stored, err := loadParticipation(ctx, q, alarm.row.ID, p.UserID, false)
		if err != nil {
			return api.ParticipationDto{}, err
		}
		if stored != nil {
			return participationDto(base), nil
		}
	}
	now := a.Now()
	// S1-d9: a group alarm's opt-in time starts at an opt-in, stays while taking part, and is cleared by an opt-out.
	switch {
	case !next.OptedIn || alarm.scope() != domain.GroupAlarm:
		next.OptedInAt = nil
	case base.OptedIn:
		next.OptedInAt = base.OptedInAt
	default:
		next.OptedInAt = &now
	}
	next.Revision = base.Revision + 1
	consentChanged := next.AllowRemoteDismiss != base.AllowRemoteDismiss || next.AllowRemoteSnooze != base.AllowRemoteSnooze
	if err := saveParticipation(ctx, q, next, now, consentChanged); err != nil {
		return api.ParticipationDto{}, err
	}
	var revoked, withdrawn []domain.ActionType
	for _, t := range actionTypes {
		w := base.Allows(t) && !next.Allows(t)
		if w {
			withdrawn = append(withdrawn, t)
		}
		if w || base.OptedIn && !next.OptedIn {
			revoked = append(revoked, t)
		}
	}
	if err := a.revokePendingEffects(ctx, q, alarm.row.ID, p.UserID, revoked, alarm.row.GroupID, eventFor(m), false); err != nil {
		return api.ParticipationDto{}, err
	}
	for _, t := range withdrawn {
		if err := a.Journal(ctx, q, "CONSENT_REVOKED", p.UserID, ptr(alarm.row.ID.String()), ptr(string(t)),
			ptr(next.ConsentEpoch(t))); err != nil {
			return api.ParticipationDto{}, err
		}
	}
	if g := alarm.row.GroupID; g != nil && next.OptedIn != base.OptedIn {
		if err := notifyGroup(ctx, q, *g); err != nil {
			return api.ParticipationDto{}, err
		}
	}
	onlyConsent := next.OptedIn == base.OptedIn && next.SnoozeMinutes == base.SnoozeMinutes && next.Sound == base.Sound
	spec := EventSpec{Type: domain.MsgParticipationChanged, AggregateID: alarm.row.ID, AggregateRevision: next.Revision,
		Payload: domain.ParticipationChanged{Participation: next.wire()}, GroupID: alarm.row.GroupID, MembershipEpoch: eventFor(m),
		Push: PushAlarmDevices}
	if onlyConsent {
		spec.Type, spec.Payload = domain.MsgConsentChanged, domain.ConsentChanged{Participation: next.wire()}
	}
	if _, _, err := a.Emit(ctx, q, p.UserID, spec); err != nil {
		return api.ParticipationDto{}, err
	}
	if consentChanged {
		result := "D=" + strconv.FormatBool(next.AllowRemoteDismiss) + ",S=" + strconv.FormatBool(next.AllowRemoteSnooze)
		if err := a.Audit(ctx, q, requestID, "CONSENT_CHANGE", &p.UserID, ptr("alarm"), ptr(alarm.row.ID.String()), result); err != nil {
			return api.ParticipationDto{}, err
		}
	}
	return participationDto(next), nil
}

// RevokeConsent is POST /alarms/{id}/consents/revoke (Alarms.kt revokeConsent): fail-safe, no base revision, idempotent,
// readable (a deleted alarm too); pending effects are cancelled in the same commit whether or not the consent changed.
func (a *App) RevokeConsent(ctx context.Context, q *store.Queries, p Principal, alarmID uuid.UUID, t api.RevokeType,
	requestID string) (api.ParticipationDto, error) {
	r, err := a.requireReadable(ctx, q, p, alarmID, true)
	if err != nil {
		return api.ParticipationDto{}, err
	}
	alarm, m := r.alarm, r.membership
	types := actionTypes
	switch t {
	case api.RevokeDismiss:
		types = []domain.ActionType{domain.Dismiss}
	case api.RevokeSnooze:
		types = []domain.ActionType{domain.Snooze}
	}
	base, err := currentParticipation(ctx, q, alarm, p.UserID, m)
	if err != nil {
		return api.ParticipationDto{}, err
	}
	next, err := revokeAll(base, types...)
	if err != nil {
		return api.ParticipationDto{}, err
	}
	now := a.Now()
	if !next.equal(base) {
		if err := saveParticipation(ctx, q, next, now, true); err != nil {
			return api.ParticipationDto{}, err
		}
		for _, ty := range types {
			if base.Allows(ty) {
				if err := a.Journal(ctx, q, "CONSENT_REVOKED", p.UserID, ptr(alarm.row.ID.String()), ptr(string(ty)),
					ptr(next.ConsentEpoch(ty))); err != nil {
					return api.ParticipationDto{}, err
				}
			}
		}
		if _, _, err := a.Emit(ctx, q, p.UserID, EventSpec{Type: domain.MsgConsentChanged, AggregateID: alarm.row.ID,
			AggregateRevision: next.Revision, Payload: domain.ConsentChanged{Participation: next.wire()}, GroupID: alarm.row.GroupID,
			MembershipEpoch: eventFor(m), Push: PushAlarmDevices}); err != nil {
			return api.ParticipationDto{}, err
		}
	}
	if err := a.revokePendingEffects(ctx, q, alarm.row.ID, p.UserID, types, alarm.row.GroupID, eventFor(m), false); err != nil {
		return api.ParticipationDto{}, err
	}
	if err := a.Audit(ctx, q, requestID, "CONSENT_REVOKE", &p.UserID, ptr("alarm"), ptr(alarm.row.ID.String()), string(t)); err != nil {
		return api.ParticipationDto{}, err
	}
	return participationDto(next), nil
}

// SetBinding is PUT /devices/{id}/alarm-bindings/{alarmId} (Alarms.kt setBinding): one of the caller's live devices,
// locked (404), not a browser (422 WEB_CANNOT_RECEIVE_ALARMS); the alarm readable (404) and not deleted (410); switching
// on needs participation (422 PARTICIPATION_REQUIRED); the base revision (409). The same value writes nothing; a change
// also raises the participation's revision so the device never drops it as a duplicate, and is pushed to that device only.
func (a *App) SetBinding(ctx context.Context, q *store.Queries, p Principal, deviceID, alarmID uuid.UUID, req api.BindingUpdate) (api.BindingDto, error) {
	device, err := q.LiveDeviceOfUserForUpdate(ctx, store.LiveDeviceOfUserForUpdateParams{ID: deviceID, UserID: p.UserID})
	if found, err := noRows(err); err != nil {
		return api.BindingDto{}, err
	} else if !found {
		return api.BindingDto{}, httpx.NotFound("")
	}
	if device.Platform == string(api.Web) {
		return api.BindingDto{}, httpx.Policy("WEB_CANNOT_RECEIVE_ALARMS")
	}
	r, err := a.requireReadable(ctx, q, p, alarmID, false)
	if err != nil {
		return api.BindingDto{}, err
	}
	alarm, m := r.alarm, r.membership
	if alarm.row.DeletedAt != nil {
		return api.BindingDto{}, httpx.Gone("ALARM_DELETED")
	}
	part, err := currentParticipation(ctx, q, alarm, p.UserID, m)
	if err != nil {
		return api.BindingDto{}, err
	}
	if req.Enabled && !part.OptedIn {
		return api.BindingDto{}, httpx.Policy("PARTICIPATION_REQUIRED")
	}
	current, err := q.BindingForUpdate(ctx, store.BindingForUpdateParams{DeviceID: deviceID, AlarmID: alarmID})
	exists, err := noRows(err)
	if err != nil {
		return api.BindingDto{}, err
	}
	var revision int64
	if exists {
		revision = current.Revision
	}
	if int64(req.BaseRevision) != revision {
		e := httpx.Conflict("REVISION_CONFLICT")
		e.CurrentRevision = &revision
		return api.BindingDto{}, e
	}
	now := a.Now()
	if exists && current.Enabled == req.Enabled {
		return api.BindingDto{DeviceID: deviceID.String(), AlarmID: alarmID.String(), Enabled: req.Enabled, Revision: api.Dec(revision)}, nil
	}
	if !exists {
		err = q.InsertBinding(ctx, store.InsertBindingParams{DeviceID: deviceID, AlarmID: alarmID, Enabled: req.Enabled, UpdatedAt: now})
	} else {
		err = q.UpdateBinding(ctx, store.UpdateBindingParams{DeviceID: deviceID, AlarmID: alarmID, Enabled: req.Enabled,
			Revision: revision + 1, UpdatedAt: now})
	}
	if err != nil {
		return api.BindingDto{}, err
	}
	binding := domain.BindingWire{DeviceID: deviceID.String(), AlarmID: alarmID.String(), Enabled: req.Enabled, Revision: revision + 1}
	bumped := part
	bumped.Revision = part.Revision + 1
	if err := saveParticipation(ctx, q, bumped, now, false); err != nil {
		return api.BindingDto{}, err
	}
	if _, _, err := a.Emit(ctx, q, p.UserID, EventSpec{Type: domain.MsgParticipationChanged, AggregateID: alarmID,
		AggregateRevision: bumped.Revision, Payload: domain.ParticipationChanged{Participation: bumped.wire(), Binding: &binding},
		GroupID: alarm.row.GroupID, MembershipEpoch: eventFor(m), Push: PushOnlyDevice, OnlyDevice: &deviceID}); err != nil {
		return api.BindingDto{}, err
	}
	if err := NotifyUserDevices(ctx, q, p.UserID); err != nil {
		return api.BindingDto{}, err
	}
	return api.BindingDto{DeviceID: binding.DeviceID, AlarmID: binding.AlarmID, Enabled: binding.Enabled, Revision: api.Dec(binding.Revision)}, nil
}
