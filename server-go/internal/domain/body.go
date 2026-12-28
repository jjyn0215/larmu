package domain

// Message bodies in PRD 7.3 order (SPEC.md 6.3: the field order of reference.py upsert_payload, stop_envelope and the hint;
// the rest that of the Kotlin classes in Messages.kt). The other PRD 7.3 types arrive with the routes that send them (G5).

import (
	"bytes"
	"time"
)

// Body is a message body.
type Body interface{ bodyType() MessageType }

// ScheduleWire is a schedule version on the wire; Weekdays is the ISO bitset (bit 0 = Monday, 0 = one time), LocalTime HH:MM.
type ScheduleWire struct {
	ScheduleVersion int64
	EffectiveAt     time.Time
	LocalTime       string
	Weekdays        int
	ZoneID          string
	StartDate       string
	EndDate         *string
	Enabled         bool
}

// DefinitionWire is an alarm's definition on the wire (Messages.kt AlarmDefinitionDto): the optional members are left out
// when nil. UpdatedByDisplayName is only ever set on live responses, never in the durable log (D5).
type DefinitionWire struct {
	AlarmID              string
	Scope                AlarmScope
	OwnerUserID          *string
	GroupID              *string
	Title                string
	Revision             int64
	Schedule             ScheduleWire
	DeletedAt            *time.Time
	UpdatedAt            *time.Time
	UpdatedByDisplayName *string
	RingableFrom         *time.Time
}

// ParticipationWire is the recipient's own participation on the wire (Messages.kt ParticipationDto). The server always
// sets Sound (its default included); the fixtures' bodies leave it out.
type ParticipationWire struct {
	Participation
	OptedInAt *time.Time
	Sound     *string
}

// BindingWire is the recipient device's binding to the alarm.
type BindingWire struct {
	DeviceID string
	AlarmID  string
	Enabled  bool
	Revision int64
}

// OwnStateWire is the recipient's own state of one occurrence.
type OwnStateWire struct {
	OccurrenceID string
	OwnState
}

// EffectWire is a group effect on the wire.
type EffectWire struct {
	EffectID           string
	OriginActionID     string
	OccurrenceID       string
	Type               ActionType
	TargetConsentEpoch int64
	ExpiresAt          time.Time
	SnoozeUntil        *time.Time
	SnoozeCount        *int
	RemoteSnoozeCount  *int
	RingingCycleID     *string
	ActorUserID        *string
}

// AlarmUpsert is the ALARM_UPSERT body.
type AlarmUpsert struct {
	Definition    DefinitionWire
	Participation *ParticipationWire
	Binding       *BindingWire
	OwnStates     []OwnStateWire
	Effects       []EffectWire
}

// AlarmDelete is the ALARM_DELETE body: a tombstone effective at its deletion.
type AlarmDelete struct {
	AlarmID     string
	Revision    int64
	DeletedAt   time.Time
	EffectiveAt time.Time
}

// ParticipationChanged is the PARTICIPATION_CHANGED body: the recipient's own participation and, for the device it is
// about, its binding.
type ParticipationChanged struct {
	Participation ParticipationWire
	Binding       *BindingWire
}

// ConsentChanged is the CONSENT_CHANGED body: the participation after a change of remote consent only.
type ConsentChanged struct {
	Participation ParticipationWire
}

// RemoteEffectRevoked is the REMOTE_EFFECT_REVOKED body: pending group effects on one occurrence that were cancelled.
type RemoteEffectRevoked struct {
	OccurrenceID string
	EffectIDs    []string
}

// StopOccurrence is the STOP_OCCURRENCE body: SELF carries the confirmed own State, GROUP_REMOTE the Effect.
type StopOccurrence struct {
	AlarmID             string
	OccurrenceID        string
	MemberStateRevision int64
	State               *OwnStateWire
	Effect              *EffectWire
}

// SnoozeOccurrence is the SNOOZE_OCCURRENCE body: the target's gate counts after the snooze; SELF carries the confirmed own
// State, GROUP_REMOTE the Effect and the ringing cycle it snoozes.
type SnoozeOccurrence struct {
	AlarmID             string
	OccurrenceID        string
	MemberStateRevision int64
	ActionRevision      int64
	SnoozeUntil         time.Time
	SnoozeCount         int
	RemoteSnoozeCount   int
	RingingCycleID      *string
	State               *OwnStateWire
	Effect              *EffectWire
}

// MemberStateChanged is the MEMBER_STATE_CHANGED body: the recipient's confirmed own state of one occurrence.
type MemberStateChanged struct {
	AlarmID string
	State   OwnStateWire
}

// SharingChanged is the SHARING_CHANGED body: the recipient's own sharing toggle in one group (Messages.kt SharingChanged).
type SharingChanged struct {
	GroupID       string
	ShareResponse bool
	ShareRevision int64
}

// FetchHint is the SYNC_FETCH_HINT body.
type FetchHint struct {
	AggregateID string
	Revision    int64
	Cursor      int64
	Reason      string
}

// SessionRevoked is the SESSION_REVOKED body: the epoch being revoked, so the device accepts it, and the reason when the
// revocation has one (Messages.kt SessionRevoked).
type SessionRevoked struct {
	RevokedSessionEpoch int64
	Reason              *string
}

func (SessionRevoked) bodyType() MessageType { return MsgSessionRevoked }

func (AlarmUpsert) bodyType() MessageType          { return MsgAlarmUpsert }
func (AlarmDelete) bodyType() MessageType          { return MsgAlarmDelete }
func (ParticipationChanged) bodyType() MessageType { return MsgParticipationChanged }
func (ConsentChanged) bodyType() MessageType       { return MsgConsentChanged }
func (RemoteEffectRevoked) bodyType() MessageType  { return MsgRemoteEffectRevoked }
func (StopOccurrence) bodyType() MessageType       { return MsgStopOccurrence }
func (SnoozeOccurrence) bodyType() MessageType     { return MsgSnoozeOccurrence }
func (MemberStateChanged) bodyType() MessageType   { return MsgMemberStateChanged }
func (FetchHint) bodyType() MessageType            { return MsgSyncFetchHint }
func (SharingChanged) bodyType() MessageType       { return MsgSharingChanged }

// EncodeBody writes a body as wire JSON.
func EncodeBody(body Body) []byte {
	var b bytes.Buffer
	w := newWireObject(&b)
	w.str("type", string(body.bodyType()))
	switch x := body.(type) {
	case AlarmUpsert:
		w.object("definition", func(d *wireObject) { writeDefinition(d, x.Definition) })
		if p := x.Participation; p != nil {
			w.object("participation", func(o *wireObject) { writeParticipation(o, *p) })
		}
		if bd := x.Binding; bd != nil {
			w.object("binding", func(o *wireObject) { writeBinding(o, *bd) })
		}
		w.objects("ownStates", len(x.OwnStates), func(i int, o *wireObject) { writeOwnState(o, x.OwnStates[i]) })
		w.objects("effects", len(x.Effects), func(i int, o *wireObject) { writeEffect(o, x.Effects[i]) })
	case AlarmDelete:
		w.str("alarmId", x.AlarmID)
		w.dec("revision", x.Revision)
		w.instant("deletedAt", x.DeletedAt)
		w.instant("effectiveAt", x.EffectiveAt)
	case ParticipationChanged:
		w.object("participation", func(o *wireObject) { writeParticipation(o, x.Participation) })
		if bd := x.Binding; bd != nil {
			w.object("binding", func(o *wireObject) { writeBinding(o, *bd) })
		}
	case ConsentChanged:
		w.object("participation", func(o *wireObject) { writeParticipation(o, x.Participation) })
	case RemoteEffectRevoked:
		w.str("occurrenceId", x.OccurrenceID)
		w.strs("effectIds", x.EffectIDs)
	case StopOccurrence:
		w.str("alarmId", x.AlarmID)
		w.str("occurrenceId", x.OccurrenceID)
		w.dec("memberStateRevision", x.MemberStateRevision)
		writeStateAndEffect(w, x.State, x.Effect)
	case SnoozeOccurrence:
		w.str("alarmId", x.AlarmID)
		w.str("occurrenceId", x.OccurrenceID)
		w.dec("memberStateRevision", x.MemberStateRevision)
		w.dec("actionRevision", x.ActionRevision)
		w.instant("snoozeUntil", x.SnoozeUntil)
		w.int("snoozeCount", x.SnoozeCount)
		w.int("remoteSnoozeCount", x.RemoteSnoozeCount)
		w.strOpt("ringingCycleId", x.RingingCycleID)
		writeStateAndEffect(w, x.State, x.Effect)
	case MemberStateChanged:
		w.str("alarmId", x.AlarmID)
		w.object("state", func(o *wireObject) { writeOwnState(o, x.State) })
	case SessionRevoked:
		w.dec("revokedSessionEpoch", x.RevokedSessionEpoch)
		w.strOpt("reason", x.Reason)
	case SharingChanged:
		w.str("groupId", x.GroupID)
		w.boolean("shareResponse", x.ShareResponse)
		w.dec("shareRevision", x.ShareRevision)
	case FetchHint:
		w.str("aggregateId", x.AggregateID)
		w.dec("revision", x.Revision)
		w.dec("cursor", x.Cursor)
		w.str("reason", x.Reason)
	}
	w.end()
	return b.Bytes()
}

// writeOwnState is OwnStateDto: the optional members left out when nil.
func writeOwnState(o *wireObject, s OwnStateWire) {
	o.str("occurrenceId", s.OccurrenceID)
	o.str("kind", string(s.Kind))
	o.instantOpt("snoozeUntil", s.SnoozeUntil)
	o.int("ownSnoozeCount", s.OwnSnoozeCount)
	o.int("remoteSnoozeCount", s.RemoteSnoozeCount)
	o.dec("revision", s.Revision)
	o.instantOpt("actionAt", s.ActionAt)
	o.strOpt("lastActionId", s.LastActionID)
	o.end()
}

func writeStateAndEffect(w *wireObject, state *OwnStateWire, effect *EffectWire) {
	if state != nil {
		w.object("state", func(o *wireObject) { writeOwnState(o, *state) })
	}
	if effect != nil {
		w.object("effect", func(o *wireObject) { writeEffect(o, *effect) })
	}
}

func writeDefinition(d *wireObject, def DefinitionWire) {
	d.str("alarmId", def.AlarmID)
	d.str("scope", string(def.Scope))
	d.strOpt("ownerUserId", def.OwnerUserID)
	d.strOpt("groupId", def.GroupID)
	d.str("title", def.Title)
	d.dec("revision", def.Revision)
	d.object("schedule", func(s *wireObject) {
		sc := def.Schedule
		s.dec("scheduleVersion", sc.ScheduleVersion)
		s.instant("effectiveAt", sc.EffectiveAt)
		s.str("localTime", sc.LocalTime)
		s.int("weekdays", sc.Weekdays)
		s.str("zoneId", sc.ZoneID)
		s.str("startDate", sc.StartDate)
		s.strOpt("endDate", sc.EndDate)
		s.boolean("enabled", sc.Enabled)
		s.end()
	})
	d.instantOpt("deletedAt", def.DeletedAt)
	d.instantOpt("updatedAt", def.UpdatedAt)
	d.strOpt("updatedByDisplayName", def.UpdatedByDisplayName)
	d.instantOpt("ringableFrom", def.RingableFrom)
	d.end()
}

func writeParticipation(o *wireObject, p ParticipationWire) {
	o.str("alarmId", p.AlarmID)
	o.str("userId", p.UserID)
	o.boolean("optedIn", p.OptedIn)
	o.dec("revision", p.Revision)
	o.decOpt("membershipEpoch", p.MembershipEpoch)
	o.int("snoozeMinutes", p.SnoozeMinutes)
	o.str("dismissScope", string(p.DismissScope))
	o.str("snoozeScope", string(p.SnoozeScope))
	o.boolean("allowRemoteDismiss", p.AllowRemoteDismiss)
	o.boolean("allowRemoteSnooze", p.AllowRemoteSnooze)
	o.dec("dismissConsentEpoch", p.DismissConsentEpoch)
	o.dec("snoozeConsentEpoch", p.SnoozeConsentEpoch)
	o.instantOpt("optedInAt", p.OptedInAt)
	o.strOpt("sound", p.Sound)
	o.end()
}

func writeBinding(o *wireObject, bd BindingWire) {
	o.str("deviceId", bd.DeviceID)
	o.str("alarmId", bd.AlarmID)
	o.boolean("enabled", bd.Enabled)
	o.dec("revision", bd.Revision)
	o.end()
}

func writeEffect(o *wireObject, e EffectWire) {
	o.str("effectId", e.EffectID)
	o.str("originActionId", e.OriginActionID)
	o.str("occurrenceId", e.OccurrenceID)
	o.str("type", string(e.Type))
	o.dec("targetConsentEpoch", e.TargetConsentEpoch)
	o.instant("expiresAt", e.ExpiresAt)
	o.instantOpt("snoozeUntil", e.SnoozeUntil)
	o.intOpt("snoozeCount", e.SnoozeCount)
	o.intOpt("remoteSnoozeCount", e.RemoteSnoozeCount)
	o.strOpt("ringingCycleId", e.RingingCycleID)
	o.strOpt("actorUserId", e.ActorUserID)
	o.end()
}

// DecodeBody reads a body the server wrote, strictly, by its type.
func DecodeBody(payload string) (Body, error) {
	r := &wireReader{}
	o := r.object("payload", []byte(payload))
	var body Body
	switch t := MessageType(o.str("type")); t {
	case MsgAlarmUpsert:
		u := AlarmUpsert{OwnStates: []OwnStateWire{}, Effects: []EffectWire{}}
		if d, ok := o.object("definition", true); ok {
			u.Definition = readDefinition(d)
		}
		if p, ok := o.object("participation", false); ok {
			part := readParticipation(p)
			u.Participation = &part
		}
		if bd, ok := o.object("binding", false); ok {
			binding := readBinding(bd)
			u.Binding = &binding
		}
		for _, s := range o.objects("ownStates") {
			u.OwnStates = append(u.OwnStates, readOwnState(s))
		}
		for _, e := range o.objects("effects") {
			u.Effects = append(u.Effects, readEffect(e))
		}
		body = u
	case MsgAlarmDelete:
		body = AlarmDelete{AlarmID: o.str("alarmId"), Revision: o.dec("revision"), DeletedAt: o.instant("deletedAt"),
			EffectiveAt: o.instant("effectiveAt")}
	case MsgParticipationChanged, MsgConsentChanged:
		var part ParticipationWire
		if p, ok := o.object("participation", true); ok {
			part = readParticipation(p)
		}
		if t == MsgConsentChanged {
			body = ConsentChanged{Participation: part}
			break
		}
		c := ParticipationChanged{Participation: part}
		if bd, ok := o.object("binding", false); ok {
			binding := readBinding(bd)
			c.Binding = &binding
		}
		body = c
	case MsgRemoteEffectRevoked:
		body = RemoteEffectRevoked{OccurrenceID: o.str("occurrenceId"), EffectIDs: o.strs("effectIds")}
	case MsgStopOccurrence:
		s := StopOccurrence{AlarmID: o.str("alarmId"), OccurrenceID: o.str("occurrenceId"), MemberStateRevision: o.dec("memberStateRevision")}
		s.State, s.Effect = readStateAndEffect(o)
		body = s
	case MsgSnoozeOccurrence:
		s := SnoozeOccurrence{AlarmID: o.str("alarmId"), OccurrenceID: o.str("occurrenceId"), MemberStateRevision: o.dec("memberStateRevision"),
			ActionRevision: o.dec("actionRevision"), SnoozeUntil: o.instant("snoozeUntil"), SnoozeCount: o.int("snoozeCount"),
			RemoteSnoozeCount: o.int("remoteSnoozeCount"), RingingCycleID: o.strOpt("ringingCycleId")}
		s.State, s.Effect = readStateAndEffect(o)
		body = s
	case MsgMemberStateChanged:
		c := MemberStateChanged{AlarmID: o.str("alarmId")}
		if st, ok := o.object("state", true); ok {
			c.State = readOwnState(st)
		}
		body = c
	case MsgSharingChanged:
		body = SharingChanged{GroupID: o.str("groupId"), ShareResponse: o.boolean("shareResponse"), ShareRevision: o.dec("shareRevision")}
	case MsgSyncFetchHint:
		body = FetchHint{AggregateID: o.str("aggregateId"), Revision: o.dec("revision"), Cursor: o.dec("cursor"), Reason: o.str("reason")}
	default:
		if r.err == nil {
			return nil, invalidf("body type %q is not one this server writes", t)
		}
	}
	o.done()
	if r.err != nil {
		return nil, r.err
	}
	return body, nil
}

func readDefinition(d *wireFields) DefinitionWire {
	def := DefinitionWire{AlarmID: d.str("alarmId"), Scope: AlarmScope(d.str("scope")), OwnerUserID: d.strOpt("ownerUserId"),
		GroupID: d.strOpt("groupId"), Title: d.str("title"), Revision: d.dec("revision")}
	if s, ok := d.object("schedule", true); ok {
		def.Schedule = ScheduleWire{ScheduleVersion: s.dec("scheduleVersion"), EffectiveAt: s.instant("effectiveAt"),
			LocalTime: s.str("localTime"), Weekdays: s.int("weekdays"), ZoneID: s.str("zoneId"), StartDate: s.str("startDate"),
			EndDate: s.strOpt("endDate"), Enabled: s.boolean("enabled")}
		s.done()
	}
	def.DeletedAt, def.UpdatedAt = d.instantOpt("deletedAt"), d.instantOpt("updatedAt")
	def.UpdatedByDisplayName, def.RingableFrom = d.strOpt("updatedByDisplayName"), d.instantOpt("ringableFrom")
	d.done()
	return def
}

func readParticipation(p *wireFields) ParticipationWire {
	part := ParticipationWire{Participation: Participation{
		AlarmID: p.str("alarmId"), UserID: p.str("userId"), OptedIn: p.boolean("optedIn"), Revision: p.dec("revision"),
		MembershipEpoch: p.decOpt("membershipEpoch"), SnoozeMinutes: p.int("snoozeMinutes"),
		DismissScope: Scope(p.str("dismissScope")), SnoozeScope: Scope(p.str("snoozeScope")),
		AllowRemoteDismiss: p.boolean("allowRemoteDismiss"), AllowRemoteSnooze: p.boolean("allowRemoteSnooze"),
		DismissConsentEpoch: p.dec("dismissConsentEpoch"), SnoozeConsentEpoch: p.dec("snoozeConsentEpoch"),
	}, OptedInAt: p.instantOpt("optedInAt"), Sound: p.strOpt("sound")}
	p.done()
	return part
}

func readOwnState(s *wireFields) OwnStateWire {
	st := OwnStateWire{OccurrenceID: s.str("occurrenceId"), OwnState: OwnState{
		Kind: OwnKind(s.str("kind")), SnoozeUntil: s.instantOpt("snoozeUntil"), OwnSnoozeCount: s.int("ownSnoozeCount"),
		RemoteSnoozeCount: s.int("remoteSnoozeCount"), Revision: s.dec("revision"), ActionAt: s.instantOpt("actionAt"),
		LastActionID: s.strOpt("lastActionId"),
	}}
	s.done()
	return st
}

func readStateAndEffect(o *wireFields) (*OwnStateWire, *EffectWire) {
	var state *OwnStateWire
	var effect *EffectWire
	if st, ok := o.object("state", false); ok {
		s := readOwnState(st)
		state = &s
	}
	if e, ok := o.object("effect", false); ok {
		ef := readEffect(e)
		effect = &ef
	}
	return state, effect
}

func readBinding(bd *wireFields) BindingWire {
	b := BindingWire{DeviceID: bd.str("deviceId"), AlarmID: bd.str("alarmId"), Enabled: bd.boolean("enabled"), Revision: bd.dec("revision")}
	bd.done()
	return b
}

func readEffect(e *wireFields) EffectWire {
	effect := EffectWire{EffectID: e.str("effectId"), OriginActionID: e.str("originActionId"), OccurrenceID: e.str("occurrenceId"),
		Type: ActionType(e.str("type")), TargetConsentEpoch: e.dec("targetConsentEpoch"), ExpiresAt: e.instant("expiresAt"),
		SnoozeUntil: e.instantOpt("snoozeUntil"), SnoozeCount: e.intOpt("snoozeCount"), RemoteSnoozeCount: e.intOpt("remoteSnoozeCount"),
		RingingCycleID: e.strOpt("ringingCycleId"), ActorUserID: e.strOpt("actorUserId")}
	e.done()
	return effect
}
