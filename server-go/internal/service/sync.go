package service

import (
	"context"
	"encoding/json"
	"time"
	"unicode/utf16"

	"github.com/google/uuid"

	"larmu.app/server/internal/api"
	"larmu.app/server/internal/domain"
	"larmu.app/server/internal/httpx"
	"larmu.app/server/internal/store"
)

// syncGenerationShift is SyncCursor.GENERATION_SHIFT: a cursor's high bits are the server's sync generation (S1-d6).
const syncGenerationShift = 40

// tombstoneWindow is how long a snapshot carries a deleted alarm (Sync.kt snapshot: deletedAt > now − 30 days).
const tombstoneWindow = 30 * 24 * time.Hour

// Report limits (Actions.kt acks, groupReach).
const (
	ackBatchMax     = 100 // each of acks, executions and alarms
	reachPerMinute  = 20  // REACH_PER_MINUTE: group reach answers a user gets per minute
	reportTextUnits = 64  // reason and ringingCycleId are cut to this many UTF-16 units (String.take(64))
	executionLate   = 24 * time.Hour
)

// requireReplayable is Sync.kt requireReplayable: a cursor below the user's log floor is 410 FULL_SYNC_REQUIRED, with
// reason SERVER_RESTORED when it is from an earlier sync generation than the floor.
func requireReplayable(cursor, floor int64) error {
	if cursor >= floor {
		return nil
	}
	e := httpx.Gone("FULL_SYNC_REQUIRED")
	if uint64(cursor)>>syncGenerationShift < uint64(floor)>>syncGenerationShift {
		e.Reason = ptr("SERVER_RESTORED")
	}
	return e
}

// SyncPage is GET /sync (Sync.kt page): the events after cursor the caller may still see, the cursor to continue from (the
// last event scanned, filtered or not) and whether more follow.
func (a *App) SyncPage(ctx context.Context, p Principal, cursor int64, limit int) (api.SyncPage, error) {
	var out api.SyncPage
	err := a.ReadTx(ctx, func(q *store.Queries) error {
		floor, err := q.UserEventFloor(ctx, p.UserID)
		if err != nil {
			return err
		}
		if err := requireReplayable(cursor, floor); err != nil {
			return err
		}
		rows, err := q.SyncEventsAfter(ctx, store.SyncEventsAfterParams{UserID: p.UserID, EventSeq: cursor, Limit: int32(limit + 1)})
		if err != nil {
			return err
		}
		scanned := rows[:min(limit, len(rows))]
		events, err := a.renderEvents(ctx, q, p, scanned)
		if err != nil {
			return err
		}
		next := cursor
		if len(scanned) > 0 {
			next = scanned[len(scanned)-1].EventSeq
		}
		out = api.SyncPage{Events: events, NextCursor: api.Dec(next), HasMore: len(rows) > limit}
		return nil
	})
	return out, err
}

// renderEvents is Sync.kt filterAndRender: the deliverable rows as the caller's envelopes.
func (a *App) renderEvents(ctx context.Context, q *store.Queries, p Principal, rows []store.SyncEvent) ([]json.RawMessage, error) {
	out := []json.RawMessage{}
	if len(rows) == 0 {
		return out, nil
	}
	now := a.Now()
	memberships := map[uuid.UUID]*store.Membership{}
	var effectIDs []uuid.UUID
	seenEffect := map[uuid.UUID]bool{}
	for _, r := range rows {
		if r.GroupID != nil {
			if _, ok := memberships[*r.GroupID]; !ok {
				m, err := q.MembershipOf(ctx, store.MembershipOfParams{GroupID: *r.GroupID, UserID: p.UserID})
				found, err := noRows(err)
				if err != nil {
					return nil, err
				}
				memberships[*r.GroupID] = nil
				if found {
					memberships[*r.GroupID] = &m
				}
			}
		}
		if r.EffectID != nil && !seenEffect[*r.EffectID] {
			seenEffect[*r.EffectID] = true
			effectIDs = append(effectIDs, *r.EffectID)
		}
	}
	statuses := map[uuid.UUID]string{}
	if len(effectIDs) > 0 {
		rs, err := q.EffectStatuses(ctx, effectIDs)
		if err != nil {
			return nil, err
		}
		for _, s := range rs {
			statuses[s.ID] = s.Status
		}
	}
	for _, r := range rows {
		ok, err := deliverable(r, now, memberships, statuses)
		if err != nil {
			return nil, err
		}
		if !ok {
			continue
		}
		e, err := envelopeOf(r, p.DeviceID, p.SessionEpoch)
		if err != nil {
			return nil, err
		}
		out = append(out, e.Wire())
	}
	return out, nil
}

// deliverable is Events.kt deliverable: an event of a group is shown only within the same active membership period, or
// when it closes that period; a control command not once it expired, or once its effect is neither PENDING nor APPLIED.
func deliverable(r store.SyncEvent, now time.Time, memberships map[uuid.UUID]*store.Membership, statuses map[uuid.UUID]string) (bool, error) {
	if r.GroupID != nil {
		m := memberships[*r.GroupID]
		same := m != nil && m.RemovedAt == nil && r.MembershipEpoch != nil && m.MembershipEpoch == *r.MembershipEpoch
		if !same && !r.ClosesMembership {
			return false, nil
		}
	}
	channel, err := domain.ChannelOf(domain.MessageType(r.Type))
	if err != nil {
		return false, err
	}
	if channel == domain.ChannelCommand {
		if r.ExpiresAt != nil && !now.Before(*r.ExpiresAt) {
			return false, nil
		}
		if r.EffectID != nil {
			if s := statuses[*r.EffectID]; s != "PENDING" && s != "APPLIED" {
				return false, nil
			}
		}
	}
	return true, nil
}

// envelopeOf is SyncEventRow.envelope: the log row as one device's envelope.
func envelopeOf(r store.SyncEvent, deviceID uuid.UUID, sessionEpoch int64) (domain.Envelope, error) {
	payload, err := payloadFor(r, deviceID)
	if err != nil {
		return domain.Envelope{}, err
	}
	return domain.Envelope{SchemaVersion: domain.SchemaVersion, EventID: r.EventID.String(), Channel: domain.Channel(r.Channel),
		Type: domain.MessageType(r.Type), PlanAlgorithmVersion: domain.PlanAlgorithmVersion, TargetUserID: r.UserID.String(),
		TargetDeviceID: deviceID.String(), SessionEpoch: sessionEpoch, GroupID: uuidText(r.GroupID), MembershipEpoch: r.MembershipEpoch,
		AggregateID: r.AggregateID.String(), AggregateRevision: r.AggregateRevision, EventSeq: r.EventSeq, EffectID: uuidText(r.EffectID),
		OriginActionID: uuidText(r.OriginActionID), Source: r.Source, TargetConsentEpoch: r.TargetConsentEpoch, IssuedAt: r.IssuedAt,
		EffectiveAt: r.EffectiveAt, ExpiresAt: r.ExpiresAt, Payload: payload}, nil
}

// payloadFor is SyncEventRow.payloadFor: a binding is device state, so a PARTICIPATION_CHANGED shows it only to the device it
// is about; the rest of the projection is the same for all of the user's devices.
func payloadFor(r store.SyncEvent, deviceID uuid.UUID) (string, error) {
	if domain.MessageType(r.Type) != domain.MsgParticipationChanged {
		return r.Payload, nil
	}
	body, err := domain.DecodeBody(r.Payload)
	if err != nil {
		return "", err
	}
	change, ok := body.(domain.ParticipationChanged)
	if !ok || change.Binding == nil || change.Binding.DeviceID == deviceID.String() {
		return r.Payload, nil
	}
	change.Binding = nil
	return string(domain.EncodeBody(change)), nil
}

// Snapshot is GET /sync/snapshot (Sync.kt snapshot), read in one REPEATABLE READ transaction: what the caller may hold now
// and the matching cursor. Only currently valid effects travel; deleted alarms of the last 30 days come as tombstones.
func (a *App) Snapshot(ctx context.Context, p Principal) (api.SyncSnapshot, error) {
	var out api.SyncSnapshot
	err := a.SnapshotReadTx(ctx, func(q *store.Queries) error {
		now := a.Now()
		u, err := q.UserByID(ctx, p.UserID)
		if err != nil {
			return err
		}
		memberships, err := q.ActiveMembershipsOfUser(ctx, p.UserID)
		if err != nil {
			return err
		}
		groupIDs := make([]uuid.UUID, len(memberships))
		groups := make([]api.GroupDto, len(memberships))
		for i := range memberships {
			groupIDs[i] = memberships[i].GroupID
			if groups[i], err = a.groupDto(ctx, q, memberships[i].GroupID, &memberships[i]); err != nil {
				return err
			}
		}
		rows, err := q.SnapshotAlarms(ctx, store.SnapshotAlarmsParams{UserID: &p.UserID, GroupIds: groupIDs})
		if err != nil {
			return err
		}
		alarms, err := withVersions(ctx, q, rows)
		if err != nil {
			return err
		}
		bindingRows, err := q.BindingsOfDevice(ctx, p.DeviceID)
		if err != nil {
			return err
		}
		bindings := make(map[uuid.UUID]store.DeviceAlarmBinding, len(bindingRows))
		for _, b := range bindingRows {
			bindings[b.AlarmID] = b
		}
		editors, err := editorNames(ctx, q, alarms)
		if err != nil {
			return err
		}
		snapshotAlarms := make([]api.SnapshotAlarm, len(alarms))
		for i, alarm := range alarms {
			if snapshotAlarms[i], err = snapshotAlarm(ctx, q, p, alarm, editors, bindings, memberships, now); err != nil {
				return err
			}
		}
		deleted, err := q.TombstoneAlarms(ctx, store.TombstoneAlarmsParams{UserID: &p.UserID, GroupIds: groupIDs,
			Since: ptr(now.Add(-tombstoneWindow))})
		if err != nil {
			return err
		}
		tombstones := make([]api.AlarmDeleteDto, len(deleted))
		for i, d := range deleted {
			at := api.Instant(*d.DeletedAt)
			tombstones[i] = api.AlarmDeleteDto{AlarmID: d.ID.String(), Revision: api.Dec(d.Revision), DeletedAt: at, EffectiveAt: at}
		}
		device, err := q.DeviceByID(ctx, p.DeviceID)
		if err != nil {
			return err
		}
		out = api.SyncSnapshot{Cursor: api.Dec(u.EventSeq), GeneratedAt: api.Instant(now), Profile: profileOf(u),
			Device: deviceDtoOf(device, &p.DeviceID), SessionEpoch: api.Dec(p.SessionEpoch), Groups: groups, Alarms: snapshotAlarms,
			Tombstones: tombstones}
		return nil
	})
	return out, err
}

// snapshotAlarm is one SnapshotAlarm: the live definition, the versions that can still own an open occurrence, the caller's
// participation, this device's binding, own states of open occurrences, valid effects and, for a group alarm, the
// membership epoch.
func snapshotAlarm(ctx context.Context, q *store.Queries, p Principal, alarm alarmRecord, editors map[uuid.UUID]string,
	bindings map[uuid.UUID]store.DeviceAlarmBinding, memberships []store.Membership, now time.Time) (api.SnapshotAlarm, error) {
	def, err := alarm.definitionDto(editors)
	if err != nil {
		return api.SnapshotAlarm{}, err
	}
	out := api.SnapshotAlarm{Definition: def, Versions: []api.ScheduleDto{}, OwnStates: []api.OwnStateDto{}, Effects: []api.EffectDto{}}
	for _, v := range keptVersions(alarm, now.Add(-occurrenceWindow)) {
		out.Versions = append(out.Versions, scheduleDtoOf(scheduleWire(v)))
	}
	part, err := loadParticipation(ctx, q, alarm.row.ID, p.UserID, false)
	if err != nil {
		return out, err
	}
	if part != nil {
		d := participationDto(*part)
		out.Participation = &d
	}
	if b, ok := bindings[alarm.row.ID]; ok {
		out.Binding = &api.BindingDto{DeviceID: p.DeviceID.String(), AlarmID: alarm.row.ID.String(), Enabled: b.Enabled,
			Revision: api.Dec(b.Revision)}
	}
	own, err := openOwnStates(ctx, q, alarm.row.ID, p.UserID, now)
	if err != nil {
		return out, err
	}
	for _, s := range own {
		out.OwnStates = append(out.OwnStates, api.OwnStateDtoOf(s.OccurrenceID, s.OwnState))
	}
	effects, err := q.ValidEffects(ctx, store.ValidEffectsParams{AlarmID: alarm.row.ID, TargetUserID: p.UserID, ExpiresAt: now})
	if err != nil {
		return out, err
	}
	for _, e := range effects {
		out.Effects = append(out.Effects, effectDtoOf(effectWire(e)))
	}
	if alarm.row.GroupID != nil {
		for _, m := range memberships {
			if m.GroupID == *alarm.row.GroupID {
				e := api.Dec(m.MembershipEpoch)
				out.MembershipEpoch = &e
				break
			}
		}
	}
	return out, nil
}

// keptVersions is AlarmAggregateReducer.prune: the versions whose window reaches past retainAfter, and always the last one.
// A version's window ends at the next version's effectiveAt or the deletion, whichever is first.
func keptVersions(alarm alarmRecord, retainAfter time.Time) []store.AlarmVersion {
	vs := alarm.versions
	var kept []store.AlarmVersion
	for i, v := range vs {
		var upper *time.Time
		if i+1 < len(vs) {
			e := vs[i+1].EffectiveAt
			upper = &e
		}
		if d := alarm.row.DeletedAt; d != nil && (upper == nil || d.Before(*upper)) {
			upper = d
		}
		if i == len(vs)-1 || upper == nil || upper.After(retainAfter) {
			kept = append(kept, v)
		}
	}
	return kept
}

// scheduleDtoOf is ScheduleDto as a response member.
func scheduleDtoOf(s domain.ScheduleWire) api.ScheduleDto {
	return api.ScheduleDto{ScheduleVersion: api.Dec(s.ScheduleVersion), EffectiveAt: api.Instant(s.EffectiveAt), LocalTime: s.LocalTime,
		Weekdays: int32(s.Weekdays), ZoneID: s.ZoneID, StartDate: s.StartDate, EndDate: s.EndDate, Enabled: s.Enabled}
}

// effectDtoOf is EffectDto as a response member.
func effectDtoOf(e domain.EffectWire) api.EffectDto {
	return api.EffectDto{EffectID: e.EffectID, OriginActionID: e.OriginActionID, OccurrenceID: e.OccurrenceID, Type: string(e.Type),
		TargetConsentEpoch: api.Dec(e.TargetConsentEpoch), ExpiresAt: api.Instant(e.ExpiresAt), SnoozeUntil: api.InstantPtr(e.SnoozeUntil),
		SnoozeCount: e.SnoozeCount, RemoteSnoozeCount: e.RemoteSnoozeCount, RingingCycleID: e.RingingCycleID, ActorUserID: e.ActorUserID}
}

// kotlinTake is String.take(n) of a nullable string: the first n UTF-16 units. A cut through a surrogate pair leaves its
// high half alone, which pgJDBC writes as '?' (String.getBytes(UTF_8) replaces an unpaired surrogate), so here it is '?'.
func kotlinTake(s *string, n int) *string {
	if s == nil {
		return nil
	}
	units := utf16.Encode([]rune(*s))
	if len(units) <= n {
		return s
	}
	cut := units[:n]
	tail := ""
	if last := cut[n-1]; last >= 0xD800 && last < 0xDC00 {
		cut, tail = cut[:n-1], "?"
	}
	v := string(utf16.Decode(cut)) + tail
	return &v
}

// Acks is POST /sync/acks (Actions.kt acks): event ACKs, execution reports and apply reports of the caller's device, each
// list at most 100 (400 BATCH_TOO_LARGE). What is not the caller's, not readable or not verifiable is counted as ignored.
// A RINGING report of a group occurrence the caller takes part in is answered with its group reach.
func (a *App) Acks(ctx context.Context, q *store.Queries, p Principal, batch api.AckBatch) (api.AckBatchResult, error) {
	var out api.AckBatchResult
	if err := RequireNativeAlarmActor(p); err != nil {
		return out, err
	}
	if len(batch.Acks) > ackBatchMax || len(batch.Executions) > ackBatchMax || len(batch.Alarms) > ackBatchMax {
		return out, httpx.BadRequest("BATCH_TOO_LARGE")
	}
	now := a.Now()
	definitionAcked := false
	for _, ack := range batch.Acks {
		ok, defined, err := a.ack(ctx, q, p, ack, now)
		if err != nil {
			return out, err
		}
		if !ok {
			out.Ignored++
			continue
		}
		definitionAcked = definitionAcked || defined
		out.Acks++
	}
	for _, report := range batch.Executions {
		alarm, o, ok, err := a.recordExecution(ctx, q, p, report, now)
		if err != nil {
			return out, err
		}
		if !ok {
			out.Ignored++
			continue
		}
		out.Executions++
		if report.Status == api.ExecutionRinging {
			reach, err := a.groupReach(ctx, q, p, alarm, o, now)
			if err != nil {
				return out, err
			}
			if reach != nil {
				out.Reach = append(out.Reach, *reach)
			}
		}
	}
	for _, report := range batch.Alarms {
		ok, err := a.applyReport(ctx, q, p, report, now)
		if err != nil {
			return out, err
		}
		if !ok {
			out.Ignored++
			continue
		}
		out.Alarms++
	}
	if definitionAcked || out.Alarms > 0 {
		if err := NotifyUserDevices(ctx, q, p.UserID); err != nil {
			return out, err
		}
	}
	return out, nil
}

// ack records one event ACK: false when the event is not the caller's; defined when it was a definition event of an alarm
// that still exists (apply evidence of this device session, G1). An effect's ACK other than RECEIVED records the device's
// application, and APPLIED moves a PENDING effect to APPLIED (an ACK never fans out again, PRD 6.4 반향·확인).
func (a *App) ack(ctx context.Context, q *store.Queries, p Principal, ack api.AckRequest, now time.Time) (ok, defined bool, _ error) {
	eventID, valid := canonicalUUID(ack.EventID)
	if !valid {
		return false, false, nil
	}
	ev, err := q.SyncEventOfUser(ctx, store.SyncEventOfUserParams{EventID: eventID, UserID: p.UserID})
	if found, err := noRows(err); err != nil || !found {
		return false, false, err
	}
	var applied *int64
	if ack.AppliedRevision != nil {
		v := int64(*ack.AppliedRevision)
		applied = &v
	}
	if err := q.UpsertDeliveryAck(ctx, store.UpsertDeliveryAckParams{EventID: eventID, DeviceID: p.DeviceID, Status: string(ack.Status),
		AppliedRevision: applied, Reason: kotlinTake(ack.Reason, reportTextUnits), ReceivedAt: now}); err != nil {
		return false, false, err
	}
	if t := domain.MessageType(ev.Type); t == domain.MsgAlarmUpsert || t == domain.MsgAlarmDelete {
		alarm, err := a.loadAlarm(ctx, q, ev.AggregateID, false)
		if err != nil {
			return false, false, err
		}
		if alarm != nil {
			var appliedRev *int64
			if ack.Status == api.AckApplied {
				v := ev.AggregateRevision
				if applied != nil {
					v = *applied
				}
				if v = min(v, alarm.row.Revision); v > 0 {
					appliedRev = &v
				}
			}
			if err := q.RecordAlarmAck(ctx, store.RecordAlarmAckParams{DeviceID: p.DeviceID, AlarmID: alarm.row.ID, SessionEpoch: p.SessionEpoch,
				Status: string(ack.Status), Revision: ev.AggregateRevision, AppliedRevision: appliedRev, At: now}); err != nil {
				return false, false, err
			}
			defined = true
		}
	}
	if ev.EffectID != nil && ack.Status != api.AckReceived {
		consent := int64(0)
		if ev.TargetConsentEpoch != nil {
			consent = *ev.TargetConsentEpoch
		}
		if err := q.InsertEffectApplication(ctx, store.InsertEffectApplicationParams{EffectID: *ev.EffectID, DeviceID: p.DeviceID,
			ConsentEpoch: consent, Result: string(ack.Status), AppliedAt: now}); err != nil {
			return false, false, err
		}
		if ack.Status == api.AckApplied {
			changed, err := q.MarkEffectApplied(ctx, store.MarkEffectAppliedParams{ID: *ev.EffectID, UpdatedAt: now})
			if err != nil {
				return false, false, err
			}
			if changed > 0 && ev.GroupID != nil {
				m, err := activeMembership(ctx, q, *ev.GroupID, p.UserID)
				if err != nil {
					return false, false, err
				}
				if m != nil && m.ShareResponse {
					if err := notifyGroup(ctx, q, *ev.GroupID); err != nil {
						return false, false, err
					}
				}
			}
		}
	}
	return true, defined, nil
}

// recordExecution is Actions.kt recordExecution: the report's occurrence is verified by the server's own planning of an
// alarm the caller can read (an ID it does not make is ignored), nothing rings before its planned time less the clock skew
// nor reports a day after its expiry; reportedAt is server time and an older executionSeq is discarded.
//
// An alarm whose stored version the domain refuses (a SystemV/* zone, README 알려진 차이 17) makes no occurrence here, so
// its reports are ignored where Kotlin records them.
func (a *App) recordExecution(ctx context.Context, q *store.Queries, p Principal, r api.ExecutionReport, now time.Time) (
	alarmRecord, plannedOccurrence, bool, error) {
	alarmID, valid := canonicalUUID(r.AlarmID)
	if !valid {
		return alarmRecord{}, plannedOccurrence{}, false, nil
	}
	alarm, err := a.loadAlarm(ctx, q, alarmID, false)
	if err != nil || alarm == nil {
		return alarmRecord{}, plannedOccurrence{}, false, err
	}
	if ok, err := accessible(ctx, q, *alarm, p.UserID); err != nil || !ok {
		return alarmRecord{}, plannedOccurrence{}, false, err
	}
	t, err := alarm.timeline()
	if err != nil {
		return alarmRecord{}, plannedOccurrence{}, false, nil
	}
	occ, found := t.OccurrenceAt(int64(r.ScheduleVersion), r.PlannedAt.Time)
	if !found || occ.ID != r.OccurrenceID {
		return alarmRecord{}, plannedOccurrence{}, false, nil
	}
	o := plannedOccurrence{Occurrence: occ, alarmID: alarm.row.ID}
	if now.Before(o.PlannedAt.Add(-domain.ClientClockAhead)) || !now.Before(o.expiresAt().Add(executionLate)) {
		return alarmRecord{}, plannedOccurrence{}, false, nil
	}
	if err := a.materialize(ctx, q, o); err != nil {
		return alarmRecord{}, plannedOccurrence{}, false, err
	}
	occurrence, err := o.id()
	if err != nil {
		return alarmRecord{}, plannedOccurrence{}, false, err
	}
	var started, stopped *time.Time
	if r.StartedAt != nil {
		started = storedInstantPtr(&r.StartedAt.Time)
	}
	if r.StoppedAt != nil {
		stopped = storedInstantPtr(&r.StoppedAt.Time)
	}
	var applied *int64
	if r.AppliedRevision != nil {
		v := int64(*r.AppliedRevision)
		applied = &v
	}
	if err := q.UpsertExecution(ctx, store.UpsertExecutionParams{DeviceID: p.DeviceID, OccurrenceID: occurrence, UserID: p.UserID,
		Status: string(r.Status), StartedAt: started, StoppedAt: stopped, Reason: kotlinTake(r.Reason, reportTextUnits),
		AppliedRevision: applied, ExecutionSeq: int64(r.ExecutionSeq), RingingCycleID: kotlinTake(r.RingingCycleID, reportTextUnits),
		ReportedAt: now}); err != nil {
		return alarmRecord{}, plannedOccurrence{}, false, err
	}
	return *alarm, o, true, nil
}

// groupReach is Actions.kt groupReach (개정 10 보류 정확도): whether a group dismiss or snooze of the caller on this
// occurrence would reach anyone else now. Nil for a personal alarm, an occurrence that is not open (from its planned time
// less the clock skew until its expiry), a member who does not take part in this membership, and past 20 answers a minute.
// The other members' standing is judged with an empty gate and no ringing evidence, as there.
func (a *App) groupReach(ctx context.Context, q *store.Queries, p Principal, alarm alarmRecord, o plannedOccurrence, now time.Time) (
	*api.OccurrenceReach, error) {
	if alarm.row.GroupID == nil {
		return nil, nil
	}
	if now.Before(o.PlannedAt.Add(-domain.ClientClockAhead)) || !now.Before(o.expiresAt()) {
		return nil, nil
	}
	m, err := activeMembership(ctx, q, *alarm.row.GroupID, p.UserID)
	if err != nil || m == nil {
		return nil, err
	}
	part, err := loadParticipation(ctx, q, alarm.row.ID, p.UserID, false)
	if err != nil || part == nil || !part.OptedIn || part.MembershipEpoch == nil || *part.MembershipEpoch != m.MembershipEpoch {
		return nil, err
	}
	if !a.Limiter.TryHit("reach:"+p.UserID.String(), reachPerMinute, time.Minute) {
		return nil, nil
	}
	occurrence, err := o.id()
	if err != nil {
		return nil, err
	}
	targets, err := fanOutCandidates(ctx, q, alarm, p.UserID)
	if err != nil {
		return nil, err
	}
	candidates := make([]domain.FanOutCandidate, len(targets))
	for i, t := range targets {
		own, err := loadOwnState(ctx, q, occurrence, t.member.UserID, false)
		if err != nil {
			return nil, err
		}
		epoch := t.member.MembershipEpoch
		candidates[i] = domain.FanOutCandidate{Participation: t.part.Participation, MembershipActive: t.member.RemovedAt == nil,
			CurrentMembershipEpoch: &epoch, Own: own, Gate: domain.MemberActionGate{LastRemoteByActor: map[string]time.Time{}}}
	}
	actor := domain.FanOutActor{Participation: part.Participation, MembershipActive: m.RemovedAt == nil, ShareResponse: m.ShareResponse}
	dismiss, err := domain.GroupActionReaches(alarm.scope(), actor, domain.Dismiss, candidates)
	if err != nil {
		return nil, err
	}
	snooze, err := domain.GroupActionReaches(alarm.scope(), actor, domain.Snooze, candidates)
	if err != nil {
		return nil, err
	}
	return &api.OccurrenceReach{OccurrenceID: o.ID, Dismiss: dismiss, Snooze: snooze}, nil
}

// applyReport is one AckBatch.alarms report: an alarm the caller can read and a revision it has (1..current); otherwise
// false (ignored).
func (a *App) applyReport(ctx context.Context, q *store.Queries, p Principal, r api.AlarmApplyReport, now time.Time) (bool, error) {
	id, valid := canonicalUUID(r.AlarmID)
	if !valid {
		return false, nil
	}
	alarm, err := a.loadAlarm(ctx, q, id, false)
	if err != nil || alarm == nil {
		return false, err
	}
	ok, err := accessible(ctx, q, *alarm, p.UserID)
	rev := int64(r.AppliedRevision)
	if err != nil || !ok || rev < 1 || rev > alarm.row.Revision {
		return false, err
	}
	return true, q.RecordAlarmAck(ctx, store.RecordAlarmAckParams{DeviceID: p.DeviceID, AlarmID: alarm.row.ID, SessionEpoch: p.SessionEpoch,
		Status: string(api.AckApplied), Revision: rev, AppliedRevision: &rev, At: now})
}
