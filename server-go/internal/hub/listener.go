package hub

import (
	"context"
	"log/slog"
	"strconv"
	"sync/atomic"
	"time"

	"github.com/jackc/pgx/v5"

	"larmu.app/server/internal/redact"
)

// Channels are the NOTIFY channels the listener follows (Worker.kt Listener, V2__core.sql triggers, Events.kt notify*).
var Channels = []string{"alarm_outbox", "alarm_sync", "alarm_group", "alarm_user"}

// Listener is the dedicated LISTEN connection outside the pool (PRD 6.2: LISTEN 전용 연결 1개). On every (re)connect it
// runs OnOutbox (the delivery worker's due-work reconciliation) and wakes every stream; a lost connection is retried after
// 1 s, doubling up to 30 s.
type Listener struct {
	Config   *pgx.ConnConfig
	Hub      *Hub
	OnOutbox func()
	Log      *slog.Logger

	connected atomic.Bool
	drop      atomic.Bool
}

// Connected is whether LISTEN is in place now (readiness).
func (l *Listener) Connected() bool { return l.connected.Load() }

// DropNotifications makes the listener ignore what arrives (test seam: Worker.kt dropNotifications, PRD 9.1 NOTIFY 유실).
func (l *Listener) DropNotifications(drop bool) { l.drop.Store(drop) }

// Run listens until ctx ends.
func (l *Listener) Run(ctx context.Context) {
	backoff := time.Second
	for ctx.Err() == nil {
		err := l.listen(ctx, func() { backoff = time.Second })
		l.connected.Store(false)
		if ctx.Err() != nil {
			return
		}
		l.Log.Warn("LISTEN connection lost, reconnecting", "error", redact.Error(err), "in", backoff.String())
		select {
		case <-ctx.Done():
			return
		case <-time.After(backoff):
		}
		backoff = min(backoff*2, 30*time.Second)
	}
}

func (l *Listener) listen(ctx context.Context, connected func()) error {
	conn, err := pgx.ConnectConfig(ctx, l.Config.Copy())
	if err != nil {
		return err
	}
	defer conn.Close(context.Background())
	for _, c := range Channels {
		if _, err := conn.Exec(ctx, "LISTEN "+pgx.Identifier{c}.Sanitize()); err != nil {
			return err
		}
	}
	l.connected.Store(true)
	connected()
	if l.OnOutbox != nil {
		l.OnOutbox()
	}
	l.Hub.WakeAll()
	for {
		n, err := conn.WaitForNotification(ctx)
		if err != nil {
			return err
		}
		if l.drop.Load() {
			continue
		}
		shard, perr := strconv.Atoi(n.Payload) // Kotlin toIntOrNull: a payload that is no number wakes nothing
		switch n.Channel {
		case "alarm_outbox":
			if l.OnOutbox != nil {
				l.OnOutbox()
			}
		case "alarm_sync":
			if perr == nil {
				l.Hub.Wake(User, shard)
			}
		case "alarm_group":
			if perr == nil {
				l.Hub.Wake(Group, shard)
			}
		case "alarm_user":
			if perr == nil {
				l.Hub.Wake(UserHint, shard)
			}
		}
	}
}
