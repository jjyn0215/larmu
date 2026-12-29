package hub_test

import (
	"context"
	"io"
	"log/slog"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"

	"github.com/jackc/pgx/v5"

	"larmu.app/server/internal/db"
	"larmu.app/server/internal/hub"
	"larmu.app/server/internal/server"
	"larmu.app/server/internal/testdb"
)

// TestListener: the LISTEN connection on a real PostgreSQL (Worker.kt Listener). It wakes the shard each channel names,
// ignores a payload that is no number, runs OnOutbox; it drops everything while asked to; a lost connection is retried,
// and every (re)connect runs OnOutbox and wakes every stream; readiness follows the connection.
func TestListener(t *testing.T) {
	pg := testdb.Postgres(t)
	jdbc, name := pg.NewDatabase(t)
	cfg, err := db.PoolConfig(jdbc, pg.User(), pg.Password(), 1)
	if err != nil {
		t.Fatal(err)
	}
	h := hub.New()
	outbox := make(chan struct{}, 16)
	l := &hub.Listener{Config: cfg.ConnConfig, Hub: h, OnOutbox: func() { outbox <- struct{}{} },
		Log: slog.New(slog.NewTextHandler(io.Discard, nil))}
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan struct{})
	go func() { l.Run(ctx); close(done) }()
	defer func() {
		cancel()
		select {
		case <-done:
		case <-time.After(5 * time.Second):
			t.Error("Run did not stop with its context")
		}
	}()

	sub := h.Subscribe()
	defer sub.Close()
	sub.Follow(hub.User, 7)
	sub.Follow(hub.UserHint, 7)
	sub.Follow(hub.Group, 9)
	ready := server.Handler(server.Deps{Log: slog.New(slog.NewTextHandler(io.Discard, nil)),
		PingDB: func(context.Context) error { return nil }, Ready: l.Connected})
	readiness := func() int {
		rec := httptest.NewRecorder()
		ready.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/health/ready", nil))
		return rec.Code
	}

	eventually := func(what string, ok func() bool) {
		t.Helper()
		for deadline := time.Now().Add(10 * time.Second); !ok(); time.Sleep(10 * time.Millisecond) {
			if time.Now().After(deadline) {
				t.Fatalf("%s: not in 10 s", what)
			}
		}
	}
	wakes := func(what string) []hub.Wake {
		t.Helper()
		select {
		case <-sub.C():
			return sub.Take()
		case <-time.After(5 * time.Second):
			t.Fatalf("%s: no wake", what)
			return nil
		}
	}
	none := func(what string) {
		t.Helper()
		select {
		case <-sub.C():
			if w := sub.Take(); len(w) > 0 {
				t.Fatalf("%s: woken by %v", what, w)
			}
		case <-time.After(300 * time.Millisecond):
		}
	}
	drainOutbox := func() int {
		n := 0
		for {
			select {
			case <-outbox:
				n++
			default:
				return n
			}
		}
	}

	eventually("connected", l.Connected)
	if got := wakes("the first connect"); len(got) != 3 {
		t.Fatalf("the first connect woke %v, want every followed shard", got)
	}
	if n := drainOutbox(); n != 1 {
		t.Fatalf("the first connect ran OnOutbox %d times", n)
	}
	if code := readiness(); code != 200 {
		t.Fatalf("readiness %d while listening", code)
	}

	conn := pg.Connect(t, name)
	defer conn.Close(context.Background())
	notify := func(channel, payload string) {
		t.Helper()
		if _, err := conn.Exec(context.Background(), "SELECT pg_notify($1, $2)", channel, payload); err != nil {
			t.Fatal(err)
		}
	}
	notify("alarm_sync", "7")
	if got := wakes("alarm_sync 7"); len(got) != 1 || got[0] != (hub.Wake{Kind: hub.User, Shard: 7}) {
		t.Fatalf("alarm_sync 7 woke %v", got)
	}
	notify("alarm_user", "7")
	if got := wakes("alarm_user 7"); len(got) != 1 || got[0] != (hub.Wake{Kind: hub.UserHint, Shard: 7}) {
		t.Fatalf("alarm_user 7 woke %v", got)
	}
	notify("alarm_group", "9")
	if got := wakes("alarm_group 9"); len(got) != 1 || got[0] != (hub.Wake{Kind: hub.Group, Shard: 9}) {
		t.Fatalf("alarm_group 9 woke %v", got)
	}
	notify("alarm_sync", "8")
	notify("alarm_group", "7")
	notify("alarm_sync", "x") // Kotlin toIntOrNull: nothing
	notify("alarm_sync", "")
	none("other shards and bad payloads")
	notify("alarm_outbox", "due")
	eventually("OnOutbox after alarm_outbox", func() bool { return drainOutbox() == 1 })

	// A payload is masked like SyncHub's `i and 63`: 64 is shard 0, -1 shard 63.
	sub.Follow(hub.User, 0, 63)
	notify("alarm_sync", "64")
	if got := wakes("alarm_sync 64"); len(got) != 1 || got[0] != (hub.Wake{Kind: hub.User, Shard: 0}) {
		t.Fatalf("alarm_sync 64 woke %v", got)
	}
	notify("alarm_sync", "-1")
	if got := wakes("alarm_sync -1"); len(got) != 1 || got[0] != (hub.Wake{Kind: hub.User, Shard: 63}) {
		t.Fatalf("alarm_sync -1 woke %v", got)
	}
	sub.Follow(hub.User, 7)

	// Dropping (Worker.kt dropNotifications): nothing wakes, not even the outbox.
	l.DropNotifications(true)
	notify("alarm_sync", "7")
	notify("alarm_outbox", "due")
	none("dropped")
	if n := drainOutbox(); n != 0 {
		t.Fatalf("OnOutbox ran %d times while dropping", n)
	}
	l.DropNotifications(false)
	notify("alarm_sync", "7")
	if got := wakes("listening again"); len(got) != 1 {
		t.Fatalf("listening again woke %v", got)
	}

	// The connection is lost: not ready until it is back, then OnOutbox and every stream woken (a NOTIFY may be lost).
	var killed int
	if err := conn.QueryRow(context.Background(),
		"SELECT count(*) FROM (SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = $1 AND pid <> pg_backend_pid()) k",
		name).Scan(&killed); err != nil {
		t.Fatal(err)
	}
	if killed != 1 {
		t.Fatalf("terminated %d backends, want the listener's", killed)
	}
	eventually("disconnected", func() bool { return !l.Connected() })
	if code := readiness(); code != 503 {
		t.Fatalf("readiness %d while not listening", code)
	}
	eventually("reconnected", l.Connected)
	if got := wakes("the reconnect"); len(got) != 3 {
		t.Fatalf("the reconnect woke %v, want every followed shard", got)
	}
	eventually("OnOutbox after the reconnect", func() bool { return drainOutbox() == 1 })
	if code := readiness(); code != 200 {
		t.Fatalf("readiness %d after the reconnect", code)
	}
	notify("alarm_sync", "7")
	if got := wakes("after the reconnect"); len(got) != 1 {
		t.Fatalf("after the reconnect %v", got)
	}
}

// TestListenerChannels: the channels are quoted identifiers, as the Kotlin statement names them.
func TestListenerChannels(t *testing.T) {
	want := []string{"alarm_outbox", "alarm_sync", "alarm_group", "alarm_user"}
	if strings.Join(hub.Channels, ",") != strings.Join(want, ",") {
		t.Fatalf("channels %v", hub.Channels)
	}
	for _, c := range hub.Channels {
		if q := (pgx.Identifier{c}).Sanitize(); q != `"`+c+`"` {
			t.Fatalf("%s quoted as %s", c, q)
		}
	}
}
