package service

import (
	"context"
	"fmt"
	"time"

	"larmu.app/server/internal/crypto"
	"larmu.app/server/internal/domain"
	"larmu.app/server/internal/push"
	"larmu.app/server/internal/store"
)

// Delivery is what the worker does with a claimed outbox row (Worker.kt Prepared): Drop it with that code, or send Message.
type Delivery struct {
	Drop string

	Message    push.Message
	Bytes      int
	Downgraded bool
	// ClearTokenAfter: the address was kept only to deliver this SESSION_REVOKED and goes afterwards. TokenHash and
	// DeviceEpoch are the device row's address and session epoch read with it: a clean-up clears that address only while the
	// row still holds it under that epoch (a re-login or a new upload in between keeps its new address).
	ClearTokenAfter bool
	TokenHash       *string
	DeviceEpoch     int64
}

func drop(code string) Delivery { return Delivery{Drop: code} }

// recipientTTL is the FCM TTL of a row without an expiry (Worker.kt prepare: now + 24 hours).
const recipientTTL = 24 * time.Hour

// PrepareDelivery is Worker.kt prepare, in one read-only transaction: the row re-authorized against the session,
// membership and consent as they are now (PRD 6.2, 6.4), then the device's envelope fitted into FCM (SPEC.md 6.3).
func (a *App) PrepareDelivery(ctx context.Context, item store.ClaimOutboxRow, now time.Time) (Delivery, error) {
	var out Delivery
	err := a.ReadTx(ctx, func(q *store.Queries) error {
		var err error
		out, err = a.prepare(ctx, q, item, now)
		return err
	})
	return out, err
}

func (a *App) prepare(ctx context.Context, q *store.Queries, item store.ClaimOutboxRow, now time.Time) (Delivery, error) {
	if item.ExpiresAt != nil && !now.Before(*item.ExpiresAt) {
		return drop("EXPIRED"), nil
	}
	event, err := q.SyncEventAt(ctx, store.SyncEventAtParams{UserID: item.UserID, EventSeq: item.EventSeq})
	if found, err := noRows(err); err != nil {
		return Delivery{}, err
	} else if !found {
		return drop("EVENT_GONE"), nil
	}
	eventType := domain.MessageType(event.Type)
	if _, err := domain.ChannelOf(eventType); err != nil {
		return Delivery{}, err // MessageType.valueOf
	}
	user, err := q.UserByID(ctx, item.UserID)
	if found, err := noRows(err); err != nil {
		return Delivery{}, err
	} else if !found {
		return drop("ACCOUNT_INACTIVE"), nil
	}
	if user.DeletionStatus != "ACTIVE" && eventType != domain.MsgSessionRevoked {
		return drop("ACCOUNT_INACTIVE"), nil
	}
	device, err := q.DeviceByID(ctx, item.DeviceID)
	if found, err := noRows(err); err != nil {
		return Delivery{}, err
	} else if !found || device.UserID != item.UserID {
		return drop("NOT_ROUTABLE"), nil
	}
	if device.PushTokenCipher == nil {
		return drop("NO_TOKEN"), nil
	}
	epoch := item.SessionEpoch
	clearAfter := false
	if eventType == domain.MsgSessionRevoked {
		// The address was kept only to deliver this revocation: it goes afterwards unless the installation signed in again
		// since (a live session on the row: then it is that session's address).
		signedInAgain := false
		if device.RevokedAt == nil {
			if signedInAgain, err = q.LiveSessionAtEpoch(ctx, store.LiveSessionAtEpochParams{DeviceID: item.DeviceID,
				SessionEpoch: device.SessionEpoch, Now: now}); err != nil {
				return Delivery{}, err
			}
		}
		clearAfter = device.RevokedAt != nil || (device.SessionEpoch != item.SessionEpoch && !signedInAgain)
	} else {
		// G4: "your receiving was switched off" is the one message a now alarm-disabled device still gets (queued while
		// it was enabled).
		offNotice := false
		if !device.AlarmEnabled && eventType == domain.MsgSyncFetchHint && event.AggregateID == item.DeviceID {
			if body, err := domain.DecodeBody(event.Payload); err == nil {
				hint, ok := body.(domain.FetchHint)
				offNotice = ok && hint.Reason == "DEVICE_DISABLED"
			}
		}
		if device.RevokedAt != nil || (!device.AlarmEnabled && !offNotice) || device.Platform != "ANDROID" {
			return drop("NOT_ROUTABLE"), nil
		}
		if device.SessionEpoch != item.SessionEpoch {
			return drop("SESSION_STALE"), nil
		}
		active, err := q.ActiveSessionAtEpochs(ctx, store.ActiveSessionAtEpochsParams{DeviceID: item.DeviceID,
			SessionEpoch: item.SessionEpoch, AccountEpoch: user.AccountEpoch, Now: now})
		if err != nil {
			return Delivery{}, err
		}
		if !active {
			return drop("NO_ACTIVE_SESSION"), nil
		}
		if event.GroupID != nil {
			m, err := activeMembership(ctx, q, *event.GroupID, item.UserID)
			if err != nil {
				return Delivery{}, err
			}
			current := m != nil && event.MembershipEpoch != nil && m.MembershipEpoch == *event.MembershipEpoch
			if !current && !event.ClosesMembership {
				return drop("MEMBERSHIP_STALE"), nil
			}
		}
		if item.EffectID != nil {
			effect, err := q.RemoteEffectByID(ctx, *item.EffectID)
			if found, err := noRows(err); err != nil {
				return Delivery{}, err
			} else if !found {
				return drop("EFFECT_GONE"), nil
			}
			if effect.Status != "PENDING" && effect.Status != "APPLIED" {
				return drop("EFFECT_REVOKED"), nil
			}
			t := domain.ActionType(effect.Type)
			if t != domain.Dismiss && t != domain.Snooze {
				return Delivery{}, fmt.Errorf("effect type %q", effect.Type) // ActionType.valueOf
			}
			part, err := loadParticipation(ctx, q, effect.AlarmID, item.UserID, false)
			if err != nil {
				return Delivery{}, err
			}
			if part == nil || !part.OptedIn || !part.Allows(t) || part.ConsentEpoch(t) != effect.TargetConsentEpoch {
				return drop("CONSENT_STALE"), nil
			}
		}
	}
	envelope, err := envelopeOf(event, item.DeviceID, epoch)
	if err != nil {
		return Delivery{}, err
	}
	delivery, err := domain.ForRecipient(envelope, event.EventSeq)
	if err != nil {
		return Delivery{}, err // PayloadBudget: check(hint fits)
	}
	// NORMAL or HIGH: the column's CHECK (V2__core.sql) allows nothing else, where Worker.kt's Priority.valueOf would throw.
	priority := domain.DeliveryPriority(item.Priority)
	if delivery.Hint || envelope.Channel != domain.ChannelCommand {
		priority = domain.PriorityNormal
	}
	expires := now.Add(recipientTTL)
	if item.ExpiresAt != nil {
		expires = *item.ExpiresAt
	}
	ttl := max(expires.Sub(now), 0)
	token, err := crypto.Decrypt(a.Keys.PushToken, device.PushTokenCipher, nil)
	if err != nil {
		return drop("TOKEN_UNREADABLE"), nil
	}
	return Delivery{Message: push.Message{Token: token, Data: delivery.Data, Priority: priority, TTL: ttl, EventType: event.Type},
		Bytes: delivery.Bytes, Downgraded: delivery.Hint, ClearTokenAfter: clearAfter, TokenHash: device.PushTokenHash,
		DeviceEpoch: device.SessionEpoch}, nil
}
