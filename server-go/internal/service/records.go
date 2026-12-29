package service

import (
	"context"
	"errors"
	"net/http"
	"regexp"
	"strings"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"

	"larmu.app/server/internal/crypto"
	"larmu.app/server/internal/httpx"
	"larmu.app/server/internal/store"
)

// Audit writes one security audit row with keyed, truncated references only (Core.kt audit, PRD 5.3); requestID "" is none.
func (a *App) Audit(ctx context.Context, q *store.Queries, requestID, action string, actor *uuid.UUID, targetType, target *string, result string) error {
	var actorRef, targetRef *string
	if actor != nil {
		r := crypto.Ref(a.Keys.Audit, actor.String())
		actorRef = &r
	}
	if target != nil {
		r := crypto.Ref(a.Keys.Audit, *target)
		targetRef = &r
	}
	// No request (a job, Kotlin audit(app, null, …)): NULL, as there.
	var request *string
	if requestID != "" {
		request = &requestID
	}
	return q.InsertAudit(ctx, store.InsertAuditParams{At: a.Now(), RequestID: request, Action: action, ActorRef: actorRef,
		TargetType: targetType, TargetRef: targetRef, Result: result})
}

func ptr[T any](v T) *T { return &v }

// Journal appends to the revocation journal in the revocation's own transaction (Rights.kt journal, PRD 6.7).
func (a *App) Journal(ctx context.Context, q *store.Queries, kind string, userID uuid.UUID, subjectID, detail *string, epoch *int64) error {
	return q.InsertJournal(ctx, store.InsertJournalParams{Kind: kind, UserID: userID, SubjectID: subjectID, Detail: detail, Epoch: epoch,
		At: a.Now()})
}

// ---------------------------------------------------------------- idempotency receipts (Core.kt idempotent)

var idemKeyShape = regexp.MustCompile(`^[A-Za-z0-9._:-]{8,128}$`)

// RequireIdempotencyKey is a usable Idempotency-Key, else 400 IDEMPOTENCY_KEY_REQUIRED.
func RequireIdempotencyKey(key *string) (string, error) {
	if key == nil || !idemKeyShape.MatchString(*key) {
		return "", httpx.BadRequest("IDEMPOTENCY_KEY_REQUIRED")
	}
	return *key, nil
}

// RequestHash binds a receipt to its request: SHA-256 of "METHOD uri\nbody", uri as the client sent it.
func RequestHash(method, uri, body string) string {
	return crypto.SHA256Hex(method + " " + uri + "\n" + body)
}

// Stored is a response kept under an Idempotency-Key.
type Stored struct {
	Status   int
	Body     string
	Replayed bool
}

// Idempotent runs op under an Idempotency-Key receipt inserted first in the same transaction (Core.kt idempotent): a
// concurrent duplicate waits on the key and replays; another body under the key is 409 IDEMPOTENCY_CONFLICT, one still
// running 409 IDEMPOTENCY_IN_PROGRESS; a body with a secret is stored sealed, and one that no longer opens is 410.
func (a *App) Idempotent(ctx context.Context, q *store.Queries, userID uuid.UUID, idemKey *string, requestHash, requestID string,
	op func() (Stored, error)) (Stored, error) {
	key, err := RequireIdempotencyKey(idemKey)
	if err != nil {
		return Stored{}, err
	}
	inserted, err := q.InsertReceipt(ctx, store.InsertReceiptParams{UserID: userID, IdemKey: key, RequestHash: requestHash, CreatedAt: a.Now()})
	if err != nil {
		return Stored{}, err
	}
	if inserted == 0 {
		row, err := q.ReceiptOf(ctx, store.ReceiptOfParams{UserID: userID, IdemKey: key})
		if err != nil {
			return Stored{}, err
		}
		if row.RequestHash != requestHash {
			return Stored{}, httpx.Conflict("IDEMPOTENCY_CONFLICT")
		}
		if row.ResponseStatus == nil {
			return Stored{}, httpx.Conflict("IDEMPOTENCY_IN_PROGRESS")
		}
		stored := ""
		if row.ResponseBody != nil {
			stored = *row.ResponseBody
		}
		body, ok := OpenReceipt(a.Keys.Receipt, userID, key, stored)
		if !ok {
			a.Log.Warn("idempotency receipt unreadable", "requestId", requestID, "code", "IDEMPOTENCY_RECEIPT_UNREADABLE")
			return Stored{}, httpx.Gone("IDEMPOTENCY_RECEIPT_UNREADABLE")
		}
		return Stored{Status: int(*row.ResponseStatus), Body: body, Replayed: true}, nil
	}
	result, err := op()
	if err != nil {
		return Stored{}, err
	}
	body := result.Body
	if NeedsSeal(body) {
		body = SealReceipt(a.Keys.Receipt, userID, key, body)
	}
	status := int32(result.Status)
	if err := q.CompleteReceipt(ctx, store.CompleteReceiptParams{UserID: userID, IdemKey: key, ResponseStatus: &status, ResponseBody: &body}); err != nil {
		return Stored{}, err
	}
	return result, nil
}

// Receipt sealing (Core.kt ReceiptSeal): a body carrying a bearer secret (a JSON string member named token or …Token) is
// kept as "sealed:v1:" + base64(AES-GCM) with the format, user and key as associated data.
const (
	sealedPrefix  = "sealed:"
	sealedVersion = "v1"
)

var secretMember = regexp.MustCompile(`"[A-Za-z0-9_]*[tT]oken":"`)

// NeedsSeal reports whether body holds a secret member.
func NeedsSeal(body string) bool { return secretMember.MatchString(body) }

func receiptAAD(userID uuid.UUID, idemKey string) []byte {
	return []byte("action_receipt:" + sealedVersion + "\n" + userID.String() + "\n" + idemKey)
}

// SealReceipt seals body for its receipt row.
func SealReceipt(key []byte, userID uuid.UUID, idemKey, body string) string {
	return sealedPrefix + sealedVersion + ":" + stdBase64(crypto.Encrypt(key, body, receiptAAD(userID, idemKey)))
}

// OpenReceipt is the stored body in clear; false when a sealed body does not open (another master key, another row or
// version).
func OpenReceipt(key []byte, userID uuid.UUID, idemKey, stored string) (string, bool) {
	if !strings.HasPrefix(stored, sealedPrefix) {
		return stored, true
	}
	prefix := sealedPrefix + sealedVersion + ":"
	if !strings.HasPrefix(stored, prefix) {
		return "", false
	}
	data, err := stdBase64Decode(stored[len(prefix):])
	if err != nil {
		return "", false
	}
	plain, err := crypto.Decrypt(key, data, receiptAAD(userID, idemKey))
	if err != nil {
		return "", false
	}
	return plain, true
}

// noRows maps pgx's "no row" to found=false.
func noRows(err error) (found bool, _ error) {
	if errors.Is(err, pgx.ErrNoRows) {
		return false, nil
	}
	return err == nil, err
}

// NoContent is a 204 answer kept in a receipt (an empty body).
var NoContent = Stored{Status: http.StatusNoContent}
