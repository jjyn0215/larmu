package domain_test

// The server's strict wire reading (SPEC.md 6.3 leaves the reading side to the receivers; forwardCompat is the device's lenient
// decode). The server reads back only what it wrote and what clients send, so anything unexpected is bad input.

import (
	"errors"
	"strings"
	"testing"
	"time"

	"larmu.app/server/internal/domain"
)

func stopEnvelope(t *testing.T) domain.Envelope {
	t.Helper()
	s := func(v string) *string { return &v }
	n := func(v int64) *int64 { return &v }
	at := func(v string) *time.Time {
		x, err := domain.ParseInstant(v)
		if err != nil {
			t.Fatal(err)
		}
		return &x
	}
	occ, effect, action := "5f1d2c3b-4a59-4e6f-8a7b-9c0d1e2f3a4b", "e0e0e0e0-0000-4000-8000-000000000001", "0f8fad5b-d9cb-469f-a165-70867728950e"
	body := domain.StopOccurrence{AlarmID: "7c9e6679-7425-40de-944b-e07fc1f90ae7", OccurrenceID: occ, MemberStateRevision: 3,
		Effect: &domain.EffectWire{EffectID: effect, OriginActionID: action, OccurrenceID: occ, Type: domain.Dismiss, TargetConsentEpoch: 5,
			ExpiresAt: *at("2026-10-12T22:02:00Z")}}
	return domain.Envelope{SchemaVersion: 1, EventID: "aaaaaaaa-0000-4000-8000-000000000002", Channel: domain.ChannelCommand,
		Type: domain.MsgStopOccurrence, PlanAlgorithmVersion: 1, EngineCapabilities: []string{}, TargetUserID: "11111111-1111-4111-8111-111111111111",
		TargetDeviceID: "d1d1d1d1-0000-4000-8000-000000000001", SessionEpoch: 4, GroupID: s("99999999-9999-4999-8999-999999999999"),
		MembershipEpoch: n(7), AggregateID: occ, AggregateRevision: 3, EventSeq: 19, EffectID: s(effect), OriginActionID: s(action),
		Source: s("GROUP_REMOTE"), TargetConsentEpoch: n(5), IssuedAt: *at("2026-10-12T22:00:00Z"), ExpiresAt: at("2026-10-12T22:02:00Z"),
		Payload: string(domain.EncodeBody(body))}
}

func TestEnvelopeReadStrictly(t *testing.T) {
	wire := string(stopEnvelope(t).Wire())
	if _, err := domain.DecodeEnvelope([]byte(wire)); err != nil {
		t.Fatalf("the envelope itself: %v", err)
	}
	replace := func(old, new string) string {
		if strings.Count(wire, old) != 1 {
			t.Fatalf("%s is not in the envelope once", old)
		}
		return strings.Replace(wire, old, new, 1)
	}
	for name, bad := range map[string]string{
		"unknown field":              strings.TrimSuffix(wire, "}") + `,"futureField":"x"}`,
		"duplicate key":              replace(`{"schemaVersion":1,`, `{"schemaVersion":1,"schemaVersion":1,`),
		"data after the object":      wire + " {}",
		"missing eventId":            replace(`"eventId":"aaaaaaaa-0000-4000-8000-000000000002",`, ""),
		"null eventId":               replace(`"eventId":"aaaaaaaa-0000-4000-8000-000000000002"`, `"eventId":null`),
		"command on STATE":           replace(`"channel":"COMMAND"`, `"channel":"STATE"`),
		"unknown type":               replace(`"type":"STOP_OCCURRENCE"`, `"type":"FUTURE_TYPE"`),
		"unknown source":             replace(`"source":"GROUP_REMOTE"`, `"source":"ELSEWHERE"`),
		"64-bit value as a number":   replace(`"sessionEpoch":"4"`, `"sessionEpoch":4`),
		"64-bit value with a zero":   replace(`"sessionEpoch":"4"`, `"sessionEpoch":"04"`),
		"32-bit value as a string":   replace(`"schemaVersion":1`, `"schemaVersion":"1"`),
		"32-bit value as a fraction": replace(`"schemaVersion":1`, `"schemaVersion":1.0`),
		"not an object":              "[" + wire + "]",
		"instant without offset":     replace(`"issuedAt":"2026-10-12T22:00:00Z"`, `"issuedAt":"2026-10-12T22:00:00"`),
	} {
		if _, err := domain.DecodeEnvelope([]byte(bad)); !errors.Is(err, domain.ErrInvalidInput) {
			t.Errorf("%s: %v", name, err)
		}
	}
	data := stopEnvelope(t).FCMData()
	data["futureKey"] = "v"
	if _, err := domain.EnvelopeFromFCM(data); !errors.Is(err, domain.ErrInvalidInput) {
		t.Errorf("FCM data with an unknown key: %v", err)
	}
}

func TestBodyReadStrictly(t *testing.T) {
	payload := stopEnvelope(t).Payload
	if _, err := domain.DecodeBody(payload); err != nil {
		t.Fatalf("the body itself: %v", err)
	}
	for name, bad := range map[string]string{
		"unknown body field":   strings.TrimSuffix(payload, "}") + `,"futurePayloadField":1}`,
		"unknown effect field": strings.Replace(payload, `"expiresAt":"2026-10-12T22:02:00Z"}`, `"expiresAt":"2026-10-12T22:02:00Z","futureEffectField":true}`, 1),
		"unknown body type":    strings.Replace(payload, `"type":"STOP_OCCURRENCE"`, `"type":"FUTURE_TYPE"`, 1),
		"missing occurrenceId": strings.Replace(payload, `"occurrenceId":"5f1d2c3b-4a59-4e6f-8a7b-9c0d1e2f3a4b","memberStateRevision"`, `"memberStateRevision"`, 1),
	} {
		if bad == payload {
			t.Fatalf("%s: the change did not apply", name)
		}
		if _, err := domain.DecodeBody(bad); !errors.Is(err, domain.ErrInvalidInput) {
			t.Errorf("%s: %v", name, err)
		}
	}
}

func TestActionRequestReadStrictly(t *testing.T) {
	ok := `{"actionId":"0f8fad5b-d9cb-469f-a165-70867728950e","type":"DISMISS","requestedScope":"SELF_DEVICES","baseMemberRevision":"0","clientActionAt":"2026-10-12T22:01:00Z"}`
	if _, err := domain.DecodeActionRequest([]byte(ok)); err != nil {
		t.Fatalf("a dismiss without snoozeUntil: %v", err)
	}
	for name, bad := range map[string]string{
		"actionId in upper case": strings.Replace(ok, `"0f8fad5b-d9cb-469f-a165-70867728950e"`, `"0F8FAD5B-D9CB-469F-A165-70867728950E"`, 1),
		"actionId not a UUID":    strings.Replace(ok, `"0f8fad5b-d9cb-469f-a165-70867728950e"`, `"a1"`, 1),
		"unknown type":           strings.Replace(ok, `"DISMISS"`, `"STOP"`, 1),
		"unknown scope":          strings.Replace(ok, `"SELF_DEVICES"`, `"EVERYONE"`, 1),
		"missing clientAction":   strings.Replace(ok, `,"clientActionAt":"2026-10-12T22:01:00Z"`, "", 1),
		"revision beyond 2^63":   strings.Replace(ok, `"baseMemberRevision":"0"`, `"baseMemberRevision":"9223372036854775808"`, 1),
		"duplicate actionId":     strings.Replace(ok, `{"actionId":`, `{"actionId":"0f8fad5b-d9cb-469f-a165-70867728950e","actionId":`, 1),
		"snoozeUntil not a time": strings.TrimSuffix(ok, "}") + `,"snoozeUntil":"soon"}`,
	} {
		if bad == ok {
			t.Fatalf("%s: the change did not apply", name)
		}
		if _, err := domain.DecodeActionRequest([]byte(bad)); !errors.Is(err, domain.ErrInvalidInput) {
			t.Errorf("%s: %v", name, err)
		}
	}
}

// SPEC.md 6.3 oversize: an oversize command becomes a STATE hint without its effect, origin, source, consent epoch,
// effectiveAt and expiresAt, and keeps the event, target, session, group, epoch, aggregate, revision, sequence and issuedAt.
// (The oversize fixture is an ALARM_UPSERT, which has none of the dropped fields.)
func TestOversizeCommandBecomesHint(t *testing.T) {
	e := stopEnvelope(t)
	body, err := domain.DecodeBody(e.Payload)
	if err != nil {
		t.Fatal(err)
	}
	stop := body.(domain.StopOccurrence)
	cycle := strings.Repeat("c", domain.FCMRecipientLimitBytes) // the body is what the hint replaces
	stop.Effect.RingingCycleID = &cycle
	e.Payload = string(domain.EncodeBody(stop))
	d, err := domain.ForRecipient(e, 19)
	if err != nil {
		t.Fatal(err)
	}
	if !d.Hint || !d.CommandDemoted || d.OriginalBytes != domain.FCMSize(e.FCMData()) {
		t.Errorf("hint %v, command demoted %v, original %d", d.Hint, d.CommandDemoted, d.OriginalBytes)
	}
	h := d.Envelope
	if h.Channel != domain.ChannelState || h.Type != domain.MsgSyncFetchHint {
		t.Errorf("hint on %s as %s", h.Channel, h.Type)
	}
	if h.EffectID != nil || h.OriginActionID != nil || h.Source != nil || h.TargetConsentEpoch != nil || h.EffectiveAt != nil || h.ExpiresAt != nil {
		t.Errorf("the hint keeps a command field: %s", h.Wire())
	}
	kept := h
	kept.Channel, kept.Type, kept.Payload = e.Channel, e.Type, e.Payload
	kept.EffectID, kept.OriginActionID, kept.Source, kept.TargetConsentEpoch = e.EffectID, e.OriginActionID, e.Source, e.TargetConsentEpoch
	kept.EffectiveAt, kept.ExpiresAt = e.EffectiveAt, e.ExpiresAt
	if string(kept.Wire()) != string(e.Wire()) {
		t.Errorf("the hint changed a kept field:\n%s\n%s", kept.Wire(), e.Wire())
	}
	want := `{"type":"SYNC_FETCH_HINT","aggregateId":"5f1d2c3b-4a59-4e6f-8a7b-9c0d1e2f3a4b","revision":"3","cursor":"19","reason":"PAYLOAD_TOO_LARGE"}`
	if h.Payload != want {
		t.Errorf("hint body %s", h.Payload)
	}
}
