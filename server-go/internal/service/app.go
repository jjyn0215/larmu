// Package service is the server's behaviour behind the routes (server/.../service/*.kt): one transaction per request on
// the database, with the same statements, checks and answers as the Kotlin server.
package service

import (
	"context"
	"errors"
	"log/slog"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgconn"
	"github.com/jackc/pgx/v5/pgxpool"

	"larmu.app/server/internal/auth"
	"larmu.app/server/internal/clock"
	"larmu.app/server/internal/config"
	"larmu.app/server/internal/crypto"
	"larmu.app/server/internal/hub"
	"larmu.app/server/internal/ratelimit"
	"larmu.app/server/internal/store"
)

// App is what every route, and later the worker and housekeeping, share (Core.kt App).
type App struct {
	Cfg      *config.Config
	Pool     *pgxpool.Pool
	Clock    clock.Server
	Keys     crypto.Keys
	Verifier auth.Verifier
	// AuthAdmin deletes accounts at the auth provider (Identity.kt AuthAdmin): Noop unless the server runs with Firebase.
	AuthAdmin AuthAdmin
	Limiter   *ratelimit.Limiter
	Plans     PlanTable
	Log       *slog.Logger
	// Hub wakes the event streams (Events.kt SyncHub); the LISTEN connection feeds it (hub.Listener).
	Hub *hub.Hub
	// NewID makes row IDs (UUID version 4, as java.util.UUID.randomUUID).
	NewID func() uuid.UUID
	// PairingRandom, when set, draws the pairing codes instead of crypto/rand (one SecureRandom.next(31) draw each): the
	// parity build's script (POST /_test/pairing-draws). Nil in production.
	PairingRandom func() int32
	// previews keeps succession preview answers (Groups.kt previews); a fresh App starts with none.
	previews successionPreviews
	// pairings are the QR sign-in long-polls' wake-ups (Core.kt pairingWaits).
	pairings *pairingWaits
}

// NewApp wires an App on the server clock over src.
func NewApp(cfg *config.Config, pool *pgxpool.Pool, src clock.Source, verifier auth.Verifier, log *slog.Logger) *App {
	c := clock.NewServer(src)
	return &App{Cfg: cfg, Pool: pool, Clock: c, Keys: cfg.Keys, Verifier: verifier, AuthAdmin: NoopAuthAdmin{}, Limiter: ratelimit.New(c), Plans: DefaultPlans(),
		Log: log, Hub: hub.New(), NewID: uuid.New, pairings: newPairingWaits(config.MaxPairingWaits)}
}

// maxAttempts is Db.kt's retry of serialization failures and deadlocks (40001, 40P01): three attempts in all.
const maxAttempts = 3

// Tx runs fn in one READ COMMITTED transaction (Db.kt tx), committed when fn returns nil and rolled back otherwise. A
// serialization failure or deadlock runs fn again, up to three attempts in all, as there; fn's other effects (rate-limit
// hits) are repeated with it, as there.
func (a *App) Tx(ctx context.Context, fn func(q *store.Queries) error) error {
	return a.tx(ctx, pgx.ReadCommitted, pgx.ReadWrite, fn)
}

// ReadTx is Tx read-only (db.tx(readOnly = true)).
func (a *App) ReadTx(ctx context.Context, fn func(q *store.Queries) error) error {
	return a.tx(ctx, pgx.ReadCommitted, pgx.ReadOnly, fn)
}

// SnapshotReadTx is ReadTx in REPEATABLE READ, one snapshot for every statement (db.tx(readOnly = true, isolation =
// TRANSACTION_REPEATABLE_READ), the ring plan's cursor and states).
func (a *App) SnapshotReadTx(ctx context.Context, fn func(q *store.Queries) error) error {
	return a.tx(ctx, pgx.RepeatableRead, pgx.ReadOnly, fn)
}

func (a *App) tx(ctx context.Context, iso pgx.TxIsoLevel, mode pgx.TxAccessMode, fn func(q *store.Queries) error) error {
	for attempt := 1; ; attempt++ {
		err := pgx.BeginTxFunc(ctx, a.Pool, pgx.TxOptions{IsoLevel: iso, AccessMode: mode},
			func(tx pgx.Tx) error { return fn(store.New(tx)) })
		var pe *pgconn.PgError
		if errors.As(err, &pe) && (pe.Code == "40001" || pe.Code == "40P01") && attempt < maxAttempts {
			continue
		}
		return err
	}
}

// Now is the server clock (milliseconds, UTC).
func (a *App) Now() time.Time { return a.Clock.Now() }

// ---------------------------------------------------------------- plans (Entitlements.kt)

// Entitlements is what one plan allows; each limit is checked under the owner's user row lock.
type Entitlements struct {
	AlarmDevices         int
	WebSessions          int
	WebRingers           int
	GroupsPerUser        int
	MembersPerGroup      int
	ActiveAlarmsPerGroup int
	PersonalAlarms       int
}

// PlanTable holds every plan's limits; users.plan is FREE or PAID.
type PlanTable struct{ Free, Paid Entitlements }

// DefaultPlans is PlanTable() (FREE: 3 alarm devices, 1 web browser; PAID is a placeholder with 5 and 3).
func DefaultPlans() PlanTable {
	free := Entitlements{AlarmDevices: 3, WebSessions: 1, WebRingers: 1, GroupsPerUser: 10, MembersPerGroup: 20,
		ActiveAlarmsPerGroup: 50, PersonalAlarms: 100}
	paid := free
	paid.AlarmDevices, paid.WebSessions, paid.WebRingers = 5, 3, 3
	return PlanTable{Free: free, Paid: paid}
}

// Of is the plan's limits; users.plan is checked by the schema, so anything but PAID is FREE here only as a fallback the
// schema rules out (Plan.valueOf would throw there).
func (t PlanTable) Of(plan string) Entitlements {
	if plan == "PAID" {
		return t.Paid
	}
	return t.Free
}

// entitlements is the limits of userID's plan (Entitlements.kt entitlements).
func (a *App) entitlements(ctx context.Context, q *store.Queries, userID uuid.UUID) (Entitlements, error) {
	plan, err := q.UserPlan(ctx, userID)
	if err != nil {
		return Entitlements{}, err
	}
	return a.Plans.Of(plan), nil
}
