// Package push sends one FCM data message to one device address (push/Push.kt): the sender interface the delivery worker
// uses, the disabled and log-only senders, and the FCM HTTP v1 sender (G5 3b).
package push

import (
	"context"
	"fmt"
	"log/slog"
	"regexp"
	"time"

	"larmu.app/server/internal/domain"
)

// Message is one data message to one address. Token is the device row's address (FcmAddress: a Firebase installation ID
// or, from builds before I2, a registration token): for delivery, never an authenticator (PRD 8). It is never rendered.
type Message struct {
	Token     string
	Data      map[string]string
	Priority  domain.DeliveryPriority
	TTL       time.Duration
	EventType string
}

// String is PushMessage.toString: metadata only.
func (m Message) String() string {
	return fmt.Sprintf("PushMessage(type=%s, priority=%s, keys=%d, token=<redacted>)", m.EventType, m.Priority, len(m.Data))
}

// GoString keeps %#v from printing the token.
func (m Message) GoString() string { return m.String() }

// LogValue keeps slog from printing the token.
func (m Message) LogValue() slog.Value { return slog.StringValue(m.String()) }

// Outcome is what a send came to (PushResult).
type Outcome int

const (
	Sent     Outcome = iota // delivered to FCM
	Retry                   // try again later (Code says why)
	Terminal                // never again; TokenInvalid: the address is dead and leaves the device row
)

// Result is a send's outcome.
type Result struct {
	Outcome      Outcome
	Code         string
	TokenInvalid bool
}

// Sender sends one message. It never fails otherwise: a transport or service failure is a Retry or a Terminal result.
type Sender interface {
	Send(ctx context.Context, m Message) Result
}

// Disabled is PUSH_SENDER=disabled (DisabledPushSender): every row ends dead/PUSH_DISABLED; devices still recover through
// the event stream and the REST cursor (PRD 6.4 복구).
type Disabled struct{}

// Send reports PUSH_DISABLED.
func (Disabled) Send(context.Context, Message) Result {
	return Result{Outcome: Terminal, Code: "PUSH_DISABLED"}
}

// Log is PUSH_SENDER=log (LogPushSender, local development): logs the metadata only and reports success.
type Log struct{ Log *slog.Logger }

// Send logs the message's metadata.
func (l Log) Send(_ context.Context, m Message) Result {
	l.Log.Info("push(log-only)", "message", m)
	return Result{Outcome: Sent}
}

// fid is FcmAddress.FID: exactly 22 URL-safe base64 characters, the first c–f (Firebase installations VALID_FID_PATTERN).
var fid = regexp.MustCompile(`^[cdef][A-Za-z0-9_-]{21}$`)

// IsFID is FcmAddress.isFid: a Firebase installation ID, not a registration token (which is far longer and has a ':').
func IsFID(address string) bool { return fid.MatchString(address) }
