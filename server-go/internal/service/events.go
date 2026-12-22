package service

import (
	"context"
	"time"

	"github.com/google/uuid"

	"larmu.app/server/internal/domain"
	"larmu.app/server/internal/store"
)

// PushRoute is which of the recipient's devices get an FCM row (Events.kt PushRoute); SSE and REST always see the log.
type PushRoute int

const (
	PushNone         PushRoute = iota
	PushAlarmDevices           // every alarm-enabled Android device with a token
	PushRingingOnly            // only devices with a fresh RINGING report for the occurrence (HIGH)
	PushNotRinging             // alarm devices without one (NORMAL)
	PushOnlyDevice             // only EventSpec.OnlyDevice
)

// EventSpec is one recipient-specific event (Events.kt EventSpec); Payload is already the recipient's projection.
type EventSpec struct {
	Type               domain.MessageType
	AggregateID        uuid.UUID
	AggregateRevision  int64
	Payload            domain.Body
	GroupID            *uuid.UUID
	MembershipEpoch    *int64
	ClosesMembership   bool
	OccurrenceID       *uuid.UUID
	EffectID           *uuid.UUID
	OriginActionID     *uuid.UUID
	Source             *string
	TargetConsentEpoch *int64
	EffectiveAt        *time.Time
	ExpiresAt          *time.Time
	Push               PushRoute
	ExcludeDevice      *uuid.UUID
	OnlyDevice         *uuid.UUID
}

// stateMessageTTL is how long a state message is worth delivering; after it REST sync recovers (Events.kt enqueue, PRD 7.3).
const stateMessageTTL = 24 * time.Hour

// emitted is one appended log row.
type emitted struct {
	Seq     int64
	EventID uuid.UUID
}

// Emit appends to userID's durable log (its event_seq serialized by the users row lock) and enqueues the FCM rows in the
// same transaction (Events.kt emit). ok is false when the account is not active: nothing is written.
func (a *App) Emit(ctx context.Context, q *store.Queries, userID uuid.UUID, spec EventSpec) (emitted, bool, error) {
	now := a.Now()
	seq, err := q.NextEventSeq(ctx, userID)
	if found, err := noRows(err); err != nil || !found {
		return emitted{}, false, err
	}
	channel, err := domain.ChannelOf(spec.Type)
	if err != nil {
		return emitted{}, false, err
	}
	eventID := a.NewID()
	if err := q.InsertSyncEvent(ctx, store.InsertSyncEventParams{
		UserID: userID, EventSeq: seq, EventID: eventID, Type: string(spec.Type), Channel: string(channel),
		AggregateID: spec.AggregateID, AggregateRevision: spec.AggregateRevision, GroupID: spec.GroupID,
		MembershipEpoch: spec.MembershipEpoch, ClosesMembership: spec.ClosesMembership, OccurrenceID: spec.OccurrenceID,
		EffectID: spec.EffectID, OriginActionID: spec.OriginActionID, Source: spec.Source, TargetConsentEpoch: spec.TargetConsentEpoch,
		IssuedAt: now, EffectiveAt: spec.EffectiveAt, ExpiresAt: spec.ExpiresAt, Payload: string(domain.EncodeBody(spec.Payload)),
	}); err != nil {
		return emitted{}, false, err
	}
	e := emitted{Seq: seq, EventID: eventID}
	if spec.Push == PushNone {
		return e, true, nil
	}
	devices, err := q.PushDevicesOfUser(ctx, store.PushDevicesOfUserParams{OccurrenceID: spec.OccurrenceID,
		RingingSince: now.Add(-domain.RingingEvidenceFresh), UserID: userID})
	if err != nil {
		return emitted{}, false, err
	}
	for _, d := range devices {
		switch {
		case spec.ExcludeDevice != nil && d.ID == *spec.ExcludeDevice,
			spec.Push == PushRingingOnly && !d.Ringing,
			spec.Push == PushNotRinging && d.Ringing,
			spec.Push == PushOnlyDevice && (spec.OnlyDevice == nil || d.ID != *spec.OnlyDevice):
			continue
		}
		priority, err := domain.Priority(spec.Type, d.Ringing)
		if err != nil {
			return emitted{}, false, err
		}
		if err := a.enqueue(ctx, q, now, e, userID, d.ID, d.SessionEpoch, spec, string(priority)); err != nil {
			return emitted{}, false, err
		}
	}
	return e, true, nil
}

// EmitSessionRevoked tells one device its session ended, with the epoch being revoked so the device accepts it (Events.kt
// emitSessionRevoked): a log event without routing, plus one NORMAL FCM row when the device still has a token.
func (a *App) EmitSessionRevoked(ctx context.Context, q *store.Queries, userID, deviceID uuid.UUID, revokedEpoch int64, reason *string) error {
	now := a.Now()
	spec := EventSpec{Type: domain.MsgSessionRevoked, AggregateID: deviceID, AggregateRevision: revokedEpoch,
		Payload: domain.SessionRevoked{RevokedSessionEpoch: revokedEpoch, Reason: reason}, Push: PushNone}
	e, ok, err := a.Emit(ctx, q, userID, spec)
	if err != nil || !ok {
		return err
	}
	hashes, err := q.DevicePushTokenHash(ctx, deviceID)
	if err != nil {
		return err
	}
	if len(hashes) == 1 && hashes[0] != nil {
		return a.enqueue(ctx, q, now, e, userID, deviceID, revokedEpoch, spec, string(domain.PriorityNormal))
	}
	return nil
}

// EmitFetchHint appends a durable SYNC_FETCH_HINT, "re-read aggregateID over REST" for reason (Events.kt emitFetchHint):
// its cursor is the user's log position before this event, and route carries the group, membership epoch and push
// routing (its other members are ignored). Nothing is written when the user row is gone or the account is not active.
func (a *App) EmitFetchHint(ctx context.Context, q *store.Queries, userID uuid.UUID, reason string, aggregateID uuid.UUID, revision int64,
	route EventSpec) error {
	cursor, err := q.UserEventSeq(ctx, userID)
	if found, err := noRows(err); err != nil || !found {
		return err
	}
	_, _, err = a.Emit(ctx, q, userID, EventSpec{Type: domain.MsgSyncFetchHint, AggregateID: aggregateID, AggregateRevision: revision,
		Payload: domain.FetchHint{AggregateID: aggregateID.String(), Revision: revision, Cursor: cursor, Reason: reason},
		GroupID: route.GroupID, MembershipEpoch: route.MembershipEpoch, Push: route.Push, OnlyDevice: route.OnlyDevice,
		ExcludeDevice: route.ExcludeDevice})
	return err
}

func (a *App) enqueue(ctx context.Context, q *store.Queries, now time.Time, e emitted, userID, deviceID uuid.UUID, epoch int64,
	spec EventSpec, priority string) error {
	expires := now.Add(stateMessageTTL)
	if spec.ExpiresAt != nil {
		expires = *spec.ExpiresAt
	}
	return q.InsertOutbox(ctx, store.InsertOutboxParams{EventID: e.EventID, UserID: userID, EventSeq: e.Seq, DeviceID: deviceID,
		EffectID: spec.EffectID, Priority: priority, SessionEpoch: epoch, NextAttemptAt: now, ExpiresAt: &expires})
}

// NotifyUser wakes the user's open event streams without a durable event (Events.kt notifyUser).
func NotifyUser(ctx context.Context, q *store.Queries, userID uuid.UUID) error {
	return q.NotifySync(ctx, userID.String())
}

// NotifyUserDevices tells the user's open streams that the device list changed (Events.kt notifyUserDevices).
func NotifyUserDevices(ctx context.Context, q *store.Queries, userID uuid.UUID) error {
	return q.NotifyUserDevices(ctx, userID.String())
}
