package ratelimit

import (
	"testing"
	"time"

	"larmu.app/server/internal/clock"
)

func TestSlidingWindow(t *testing.T) {
	f := clock.NewFixed(time.Date(2026, 10, 19, 21, 50, 0, 0, time.UTC))
	l := New(clock.NewServer(f))
	for i := range 3 {
		if !l.TryHit("k", 3, time.Minute) {
			t.Fatalf("hit %d refused", i)
		}
		f.Advance(10 * time.Second)
	}
	if l.TryHit("k", 3, time.Minute) {
		t.Fatal("fourth hit within the window accepted")
	}
	if l.Count("k", time.Minute) != 3 {
		t.Fatal("refused hit was counted")
	}
	if !l.TryHit("other", 3, time.Minute) {
		t.Fatal("keys are not independent")
	}
	// The first hit was at t0; at exactly t0+60s it has left the window (hits at or before now−window drop).
	f.Set(time.Date(2026, 10, 19, 21, 51, 0, 0, time.UTC))
	if !l.TryHit("k", 3, time.Minute) {
		t.Fatal("hit at the window's end refused")
	}
	if l.TryHit("k", 3, time.Minute) {
		t.Fatal("window did not slide by one hit only")
	}
	// Sub-millisecond time is truncated like the server clock: at t0+70s+999µs (= t0+70s) the second hit (t0+10s) leaves.
	f.Set(time.Date(2026, 10, 19, 21, 51, 9, 999_999_999, time.UTC))
	if l.TryHit("k", 3, time.Minute) {
		t.Fatal("hit at t0+69.999s accepted: the second hit (t0+10s) is still inside")
	}
	f.Set(time.Date(2026, 10, 19, 21, 51, 10, 999_999, time.UTC))
	if !l.TryHit("k", 3, time.Minute) {
		t.Fatal("hit at t0+70s+999µs refused")
	}
}

func TestPruneKeepsLongestWindow(t *testing.T) {
	f := clock.NewFixed(time.Date(2026, 1, 1, 0, 0, 0, 0, time.UTC))
	l := New(clock.NewServer(f))
	l.TryHit("a", 10, time.Hour)
	l.TryHit("a", 10, time.Minute)
	l.TryHit("b", 10, time.Minute)
	f.Advance(2 * time.Minute)
	if n := l.Prune(); n != 1 {
		t.Fatalf("Prune kept %d keys, want 1 (a's window is an hour)", n)
	}
	f.Advance(time.Hour)
	if n := l.Prune(); n != 0 {
		t.Fatalf("Prune kept %d keys", n)
	}
}
