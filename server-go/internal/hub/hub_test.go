package hub

import (
	"testing"

	"github.com/google/uuid"
)

// TestGroupShardOf: java.util.UUID.hashCode() & 63, values from OpenJDK 17 (UUID.fromString(s).hashCode()).
func TestGroupShardOf(t *testing.T) {
	for id, want := range map[string]int{
		"00000000-0000-0000-0000-000000000000": 0,
		"ffffffff-ffff-ffff-ffff-ffffffffffff": 0,  // hashCode 0
		"123e4567-e89b-42d3-a456-426614174000": 18, // 1256457682
		"8f14e45f-ceea-467a-9a36-dedd4bea2543": 59, // -1876796997
		"c9bf9e57-1685-4c89-bafb-ff5af830be8a": 14, // -1645112562
		"00000000-0000-003f-0000-000000000000": 63,
		"80000000-0000-0000-0000-000000000001": 1, // -2147483647
		"7fffffff-ffff-ffff-8000-000000000000": 0,
		"0e8a3b1c-6f2d-4a5e-9b7c-1d2e3f405162": 14, // -979682034
		"ffffffff-ffff-4fff-bfff-ffffffffffff": 0,  // 1073786880
		"00000000-0000-4000-8000-000000000000": 0,  // -2147467264
		"8f14e45f-ceea-467a-9575-2a0a1b2c3d4e": 33, // -811092639
	} {
		if got := GroupShardOf(uuid.MustParse(id)); got != want {
			t.Errorf("GroupShardOf(%s) = %d, want %d", id, got, want)
		}
	}
}

func pending(s *Subscription) []Wake {
	select {
	case <-s.C():
		return s.Take()
	default:
		return nil
	}
}

func TestFollowAndWake(t *testing.T) {
	h := New()
	s := h.Subscribe()
	s.Follow(User, 5)
	s.Follow(UserHint, 5)
	s.Follow(Group, 1, 2, 65) // 65 & 63 = 1
	h.Wake(User, 6)
	h.Wake(Group, 3)
	h.Wake(UserHint, 4)
	if w := pending(s); w != nil {
		t.Fatalf("woken by shards it does not follow: %v", w)
	}
	h.Wake(Group, 2)
	h.Wake(User, 5+64) // masked like the triggers' & 63
	h.Wake(Group, 2)   // the same kind and shard again: one wake
	got := pending(s)
	want := []Wake{{User, 5}, {Group, 2}} // by kind, then shard
	if len(got) != len(want) {
		t.Fatalf("wakes %v, want %v", got, want)
	}
	for i := range want {
		if got[i] != want[i] {
			t.Fatalf("wakes %v, want %v", got, want)
		}
	}
	if w := pending(s); w != nil {
		t.Fatalf("Take left %v", w)
	}

	// Follow replaces the kind's shards: the groups after a leave and a join.
	s.Follow(Group, 7)
	h.Wake(Group, 1)
	h.Wake(Group, 2)
	if w := pending(s); w != nil {
		t.Fatalf("woken by groups it left: %v", w)
	}
	h.Wake(Group, 7)
	if w := pending(s); len(w) != 1 || w[0] != (Wake{Group, 7}) {
		t.Fatalf("wakes %v, want the joined group's", w)
	}
	h.Wake(User, 5)
	if w := pending(s); len(w) != 1 {
		t.Fatalf("a group follow changed the user follow: %v", w)
	}

	other := h.Subscribe()
	other.Follow(User, 5)
	h.WakeAll()
	if w := pending(s); len(w) != 3 { // user 5, hint 5, group 7
		t.Fatalf("WakeAll woke %v", w)
	}
	if w := pending(other); len(w) != 1 {
		t.Fatalf("WakeAll woke the other %v", w)
	}

	s.Close()
	h.WakeAll()
	if w := pending(s); w != nil {
		t.Fatalf("a closed subscription woke: %v", w)
	}
	for k := range h.subs {
		for i := range h.subs[k] {
			if _, ok := h.subs[k][i][s]; ok {
				t.Fatalf("a closed subscription still follows %d/%d", k, i)
			}
		}
	}
}

// TestSignalWithoutWakes: a signal left by a wake whose Take already ran carries nothing (the stream waits on).
func TestSignalWithoutWakes(t *testing.T) {
	h := New()
	s := h.Subscribe()
	s.Follow(User, 1)
	s.wake(Wake{User, 1})
	<-s.signal // the signal is consumed elsewhere; Take still has the wake
	if w := s.Take(); len(w) != 1 {
		t.Fatalf("Take %v", w)
	}
	s.signal <- struct{}{} // the wake's signal, sent after the Take
	if w := pending(s); len(w) != 0 {
		t.Fatalf("a stale signal brought %v", w)
	}
}

// TestPendingBounded: wakes a stream does not take conflate per kind and shard, so however many NOTIFYs arrive the pending
// set is at most every kind × every shard (review G5 2: the slice grew with each one).
func TestPendingBounded(t *testing.T) {
	h := New()
	s := h.Subscribe()
	s.Follow(User, 0, 63)
	s.Follow(Group, 9)
	s.Follow(UserHint, 1)
	for n := 0; n < 10000; n++ {
		h.Wake(User, n)
		h.Wake(Group, 9)
		h.Wake(UserHint, 1)
	}
	got := s.Take()
	want := []Wake{{User, 0}, {User, 63}, {Group, 9}, {UserHint, 1}}
	if len(got) != len(want) {
		t.Fatalf("wakes %v, want %v", got, want)
	}
	for i := range want {
		if got[i] != want[i] {
			t.Fatalf("wakes %v, want %v", got, want)
		}
	}
	all := h.Subscribe()
	for k := Kind(0); k < kinds; k++ {
		shards := make([]int, Shards)
		for i := range shards {
			shards[i] = i
		}
		all.Follow(k, shards...)
	}
	for n := 0; n < 3; n++ {
		h.WakeAll()
	}
	if w := all.Take(); len(w) != int(kinds)*Shards {
		t.Fatalf("%d wakes after three WakeAll, want %d", len(w), int(kinds)*Shards)
	}
	if w := all.Take(); len(w) != 0 {
		t.Fatalf("Take left %v", w)
	}
}

func TestOpenLimits(t *testing.T) {
	h := New()
	alice, bob := uuid.New(), uuid.New()
	for i := 0; i < MaxStreamsPerUser; i++ {
		if !h.Open(alice) {
			t.Fatalf("stream %d refused", i+1)
		}
	}
	if h.Open(alice) {
		t.Fatal("a fourth stream of one user opened")
	}
	if !h.Open(bob) {
		t.Fatal("another user's stream refused")
	}
	h.Release(alice)
	if !h.Open(alice) {
		t.Fatal("a released slot was not reused")
	}
	h.Release(alice)
	h.Release(alice)
	h.Release(alice)
	h.Release(bob)
	if h.open != 0 || len(h.perUser) != 0 {
		t.Fatalf("after every release: open %d, per user %v", h.open, h.perUser)
	}

	// The global limit counts nothing for a refused stream (Routes.kt decrements both counters it raised).
	users := make([]uuid.UUID, MaxConnections)
	for i := range users {
		users[i] = uuid.New()
		if !h.Open(users[i]) {
			t.Fatalf("stream %d of %d refused", i+1, MaxConnections)
		}
	}
	if h.Open(alice) {
		t.Fatal("a stream past MaxConnections opened")
	}
	if h.perUser[alice] != 0 {
		t.Fatalf("a refused stream left alice at %d", h.perUser[alice])
	}
	h.Release(users[0])
	if !h.Open(alice) {
		t.Fatal("a slot freed under MaxConnections was not reused")
	}
}

func TestShutdown(t *testing.T) {
	h := New()
	select {
	case <-h.Closing():
		t.Fatal("closing before Shutdown")
	default:
	}
	h.Shutdown()
	h.Shutdown() // idempotent: RegisterOnShutdown may run it once per Shutdown call
	select {
	case <-h.Closing():
	default:
		t.Fatal("not closing after Shutdown")
	}
}
