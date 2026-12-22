package domain

// The push and sync wire format (PRD 7.3, SPEC.md 6.3): the envelope, the bodies this phase writes (ALARM_UPSERT,
// STOP_OCCURRENCE, SYNC_FETCH_HINT), FCM data, the FCM size budget and the delivery priority.

import (
	"bytes"
	"encoding/json"
	"sort"
	"strconv"
	"time"
)

// Wire constants (SPEC.md 2.6, 6.3).
const (
	SchemaVersion             = 1
	PlanAlgorithmVersion      = 1
	FCMRecipientLimitBytes    = 3500 // an FCM data message, measured as below
	CompactCommandTargetBytes = 1500 // what a STOP or SNOOZE command should stay under
)

// Channel is STATE for state and COMMAND for the two control commands.
type Channel string

const (
	ChannelState   Channel = "STATE"
	ChannelCommand Channel = "COMMAND"
)

// MessageType is an envelope's type (PRD 7.3).
type MessageType string

const (
	MsgAlarmUpsert          MessageType = "ALARM_UPSERT"
	MsgAlarmDelete          MessageType = "ALARM_DELETE"
	MsgMemberStateChanged   MessageType = "MEMBER_STATE_CHANGED"
	MsgStopOccurrence       MessageType = "STOP_OCCURRENCE"
	MsgSnoozeOccurrence     MessageType = "SNOOZE_OCCURRENCE"
	MsgConsentChanged       MessageType = "CONSENT_CHANGED"
	MsgRemoteEffectRevoked  MessageType = "REMOTE_EFFECT_REVOKED"
	MsgSharingChanged       MessageType = "SHARING_CHANGED"
	MsgSessionRevoked       MessageType = "SESSION_REVOKED"
	MsgParticipationChanged MessageType = "PARTICIPATION_CHANGED"
	MsgSyncFetchHint        MessageType = "SYNC_FETCH_HINT"
)

var messageTypes = []MessageType{MsgAlarmUpsert, MsgAlarmDelete, MsgMemberStateChanged, MsgStopOccurrence, MsgSnoozeOccurrence,
	MsgConsentChanged, MsgRemoteEffectRevoked, MsgSharingChanged, MsgSessionRevoked, MsgParticipationChanged, MsgSyncFetchHint}

// ChannelOf is the channel a message type travels on: the control commands on COMMAND, the rest on STATE.
func ChannelOf(t MessageType) (Channel, error) {
	switch t {
	case MsgStopOccurrence, MsgSnoozeOccurrence:
		return ChannelCommand, nil
	}
	for _, m := range messageTypes {
		if m == t {
			return ChannelState, nil
		}
	}
	return "", invalidf("message type %q is not a PRD 7.3 type", t)
}

// DeliveryPriority is the FCM priority of a message.
type DeliveryPriority string

const (
	PriorityHigh   DeliveryPriority = "HIGH"
	PriorityNormal DeliveryPriority = "NORMAL"
)

// Priority is HIGH for a control command to a target that is ringing now and NORMAL otherwise (SPEC.md 6.3).
func Priority(t MessageType, ringing bool) (DeliveryPriority, error) {
	ch, err := ChannelOf(t)
	if err != nil {
		return "", err
	}
	if ch == ChannelCommand && ringing {
		return PriorityHigh, nil
	}
	return PriorityNormal, nil
}

// Envelope is one message's envelope; Payload is the body as JSON text.
type Envelope struct {
	SchemaVersion        int
	EventID              string
	Channel              Channel
	Type                 MessageType
	PlanAlgorithmVersion int
	EngineCapabilities   []string
	TargetUserID         string
	TargetDeviceID       string
	SessionEpoch         int64
	GroupID              *string
	MembershipEpoch      *int64
	AggregateID          string
	AggregateRevision    int64
	EventSeq             int64
	EffectID             *string
	OriginActionID       *string
	Source               *string
	TargetConsentEpoch   *int64
	IssuedAt             time.Time
	EffectiveAt          *time.Time
	ExpiresAt            *time.Time
	Payload              string
}

// envelopeField is one envelope field in wire order: its FCM value, and whether the FCM value is JSON (an integer or an
// array) rather than a string.
type envelopeField struct {
	key   string
	value *string
	json  bool
}

func (e Envelope) fields() []envelopeField {
	s := func(v string) *string { return &v }
	dec := func(v int64) *string { return s(strconv.FormatInt(v, 10)) }
	decOpt := func(v *int64) *string {
		if v == nil {
			return nil
		}
		return dec(*v)
	}
	at := func(v *time.Time) *string {
		if v == nil {
			return nil
		}
		return s(FormatInstant(*v))
	}
	var caps bytes.Buffer
	caps.WriteByte('[')
	for i, c := range e.EngineCapabilities {
		if i > 0 {
			caps.WriteByte(',')
		}
		caps.Write(jsonString(c))
	}
	caps.WriteByte(']')
	issued := e.IssuedAt
	return []envelopeField{
		{"schemaVersion", s(strconv.Itoa(e.SchemaVersion)), true},
		{"eventId", s(e.EventID), false},
		{"channel", s(string(e.Channel)), false},
		{"type", s(string(e.Type)), false},
		{"planAlgorithmVersion", s(strconv.Itoa(e.PlanAlgorithmVersion)), true},
		{"engineCapabilities", s(caps.String()), true},
		{"targetUserId", s(e.TargetUserID), false},
		{"targetDeviceId", s(e.TargetDeviceID), false},
		{"sessionEpoch", dec(e.SessionEpoch), false},
		{"groupId", e.GroupID, false},
		{"membershipEpoch", decOpt(e.MembershipEpoch), false},
		{"aggregateId", s(e.AggregateID), false},
		{"aggregateRevision", dec(e.AggregateRevision), false},
		{"eventSeq", dec(e.EventSeq), false},
		{"effectId", e.EffectID, false},
		{"originActionId", e.OriginActionID, false},
		{"source", e.Source, false},
		{"targetConsentEpoch", decOpt(e.TargetConsentEpoch), false},
		{"issuedAt", at(&issued), false},
		{"effectiveAt", at(e.EffectiveAt), false},
		{"expiresAt", at(e.ExpiresAt), false},
		{"payload", s(e.Payload), false},
	}
}

// Wire is the envelope as wire JSON: fields in PRD 7.3 order, no spaces, null fields left out.
func (e Envelope) Wire() []byte {
	var b bytes.Buffer
	w := newWireObject(&b)
	for _, f := range e.fields() {
		switch {
		case f.value == nil:
		case f.json:
			w.key(f.key)
			b.WriteString(*f.value)
		default:
			w.str(f.key, *f.value)
		}
	}
	w.end()
	return b.Bytes()
}

// FCMData is the envelope as FCM data: every present field as a string (integers in decimal, arrays and the payload as JSON
// text), null fields left out.
func (e Envelope) FCMData() map[string]string {
	data := map[string]string{}
	for _, f := range e.fields() {
		if f.value != nil {
			data[f.key] = *f.value
		}
	}
	return data
}

// FCMSize is the size of FCM data: the UTF-8 bytes of the map written as a JSON object without spaces.
func FCMSize(data map[string]string) int {
	keys := make([]string, 0, len(data))
	for k := range data {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	n := 2 // braces
	for i, k := range keys {
		if i > 0 {
			n++
		}
		n += len(jsonString(k)) + 1 + len(jsonString(data[k]))
	}
	return n
}

// FitsFCM tells whether FCM data is within the recipient limit.
func FitsFCM(data map[string]string) bool { return FCMSize(data) <= FCMRecipientLimitBytes }

// DecodeEnvelope reads wire JSON strictly (unknown fields refused): the server reads its own messages back, not a client's.
func DecodeEnvelope(wire []byte) (Envelope, error) {
	r := &wireReader{}
	e := readEnvelope(r.object("envelope", wire))
	if r.err != nil {
		return Envelope{}, r.err
	}
	return e, e.check()
}

// EnvelopeFromFCM reads FCM data back: schemaVersion and planAlgorithmVersion as integers, engineCapabilities as a JSON array.
func EnvelopeFromFCM(data map[string]string) (Envelope, error) {
	fields := map[string]json.RawMessage{}
	for k, v := range data {
		switch k {
		case "schemaVersion", "planAlgorithmVersion", "engineCapabilities":
			fields[k] = json.RawMessage(v)
		default:
			fields[k] = json.RawMessage(jsonString(v))
		}
	}
	r := &wireReader{}
	e := readEnvelope(&wireFields{r: r, path: "fcm", fields: fields, used: map[string]bool{}})
	if r.err != nil {
		return Envelope{}, r.err
	}
	return e, e.check()
}

func readEnvelope(o *wireFields) Envelope {
	e := Envelope{
		SchemaVersion:        o.int("schemaVersion"),
		EventID:              o.str("eventId"),
		Channel:              Channel(o.str("channel")),
		Type:                 MessageType(o.str("type")),
		PlanAlgorithmVersion: o.int("planAlgorithmVersion"),
		EngineCapabilities:   o.strs("engineCapabilities"),
		TargetUserID:         o.str("targetUserId"),
		TargetDeviceID:       o.str("targetDeviceId"),
		SessionEpoch:         o.dec("sessionEpoch"),
		GroupID:              o.strOpt("groupId"),
		MembershipEpoch:      o.decOpt("membershipEpoch"),
		AggregateID:          o.str("aggregateId"),
		AggregateRevision:    o.dec("aggregateRevision"),
		EventSeq:             o.dec("eventSeq"),
		EffectID:             o.strOpt("effectId"),
		OriginActionID:       o.strOpt("originActionId"),
		Source:               o.strOpt("source"),
		TargetConsentEpoch:   o.decOpt("targetConsentEpoch"),
		IssuedAt:             o.instant("issuedAt"),
		EffectiveAt:          o.instantOpt("effectiveAt"),
		ExpiresAt:            o.instantOpt("expiresAt"),
		Payload:              o.str("payload"),
	}
	o.done()
	return e
}

func (e Envelope) check() error {
	ch, err := ChannelOf(e.Type)
	switch {
	case err != nil:
		return err
	case e.Channel != ch:
		return invalidf("a %s message travels on %s, not %s", e.Type, ch, e.Channel)
	case e.Source != nil && *e.Source != "SELF" && *e.Source != "GROUP_REMOTE":
		return invalidf("source %q is not SELF or GROUP_REMOTE", *e.Source)
	}
	return nil
}

// Delivery is what goes to one recipient over FCM: the envelope or, when it is too large, a SYNC_FETCH_HINT in its place.
type Delivery struct {
	Envelope       Envelope
	Data           map[string]string
	Bytes          int
	Hint           bool // the envelope was too large and was replaced by a hint
	OriginalBytes  int  // the size of the envelope's FCM data
	CommandDemoted bool // the replaced envelope was a control command
}

// ForRecipient fits an envelope into FCM (SPEC.md 6.3 oversize). Over the limit it becomes a SYNC_FETCH_HINT: same event,
// target, session, group, epoch, aggregate, revision, sequence and issuedAt, on STATE, without effect, origin, source,
// consent epoch, effectiveAt and expiresAt, with the body {type, aggregateId, revision, cursor, reason PAYLOAD_TOO_LARGE}.
func ForRecipient(e Envelope, cursor int64) (Delivery, error) {
	if err := e.check(); err != nil {
		return Delivery{}, err
	}
	data := e.FCMData()
	size := FCMSize(data)
	if FitsFCM(data) {
		return Delivery{Envelope: e, Data: data, Bytes: size, OriginalBytes: size}, nil
	}
	hint := e
	hint.Channel, hint.Type = ChannelState, MsgSyncFetchHint
	hint.EffectID, hint.OriginActionID, hint.Source, hint.TargetConsentEpoch = nil, nil, nil, nil
	hint.EffectiveAt, hint.ExpiresAt = nil, nil
	hint.Payload = string(EncodeBody(FetchHint{AggregateID: e.AggregateID, Revision: e.AggregateRevision, Cursor: cursor, Reason: "PAYLOAD_TOO_LARGE"}))
	hintData := hint.FCMData()
	hintSize := FCMSize(hintData)
	if !FitsFCM(hintData) {
		return Delivery{}, invalidf("even the fetch hint for event %s is %d bytes", e.EventID, hintSize)
	}
	return Delivery{Envelope: hint, Data: hintData, Bytes: hintSize, Hint: true, OriginalBytes: size, CommandDemoted: e.Channel == ChannelCommand}, nil
}
