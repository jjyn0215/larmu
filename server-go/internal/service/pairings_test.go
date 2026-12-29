package service

import (
	"context"
	"slices"
	"sync"
	"testing"
	"time"

	"github.com/google/uuid"

	"larmu.app/server/internal/api"
	"larmu.app/server/internal/store"
)

// script is a draw source over fixed draws; it fails the test when they run out.
func script(t *testing.T, draws ...int32) (func() int32, func() int) {
	t.Helper()
	i := 0
	return func() int32 {
			if i >= len(draws) {
				t.Fatalf("draw %d of %v", i+1, draws)
			}
			i++
			return draws[i-1]
		}, func() int {
			return len(draws) - i
		}
}

// TestCodeChoices: the code and its choices from the same draws as java.util.Random.nextInt and Collections.shuffle make
// them, measured with OpenJDK 17.0.19 (a Random whose next(31) returns these draws, the Kotlin server's twoDigits and
// codeChoices written out in Java, 2026-12-29).
func TestCodeChoices(t *testing.T) {
	for _, c := range []struct {
		draws   []int32
		code    string
		choices []string
		left    int
	}{
		// A repeated code is drawn again; nextInt(2) takes the top bit of the draw.
		{[]int32{42, 17, 42, 88, 0, 1 << 30}, "42", []string{"88", "17", "42"}, 0},
		{[]int32{7, 7, 7, 93, 5, 2, 1<<30 - 1}, "07", []string{"93", "07", "05"}, 0},
		// A draw in the last incomplete run of 100 (int overflow in u - r + m) is drawn again.
		{[]int32{2147483647, 2147483599, 1, 2, 3, 1, 2147483647}, "99", []string{"01", "02", "99"}, 1},
		{[]int32{2147483600, 99, 0, 0, 2147483646, 1073741824, 2, 2147483647}, "99", []string{"99", "00", "24"}, 0},
	} {
		draw, left := script(t, c.draws...)
		code := twoDigits(draw)
		choices := codeChoices(draw, code)
		if code != c.code || !slices.Equal(choices, c.choices) || left() != c.left {
			t.Errorf("%v: code %s choices %v left %d, want %s %v %d", c.draws, code, choices, left(), c.code, c.choices, c.left)
		}
	}
}

// TestCodeChoicesShape: from random draws, three distinct two-digit codes with the right one among them.
func TestCodeChoicesShape(t *testing.T) {
	positions := map[int]int{}
	for range 3000 {
		code := twoDigits(next31)
		choices := codeChoices(next31, code)
		if len(code) != 2 || len(choices) != 3 || choices[0] == choices[1] || choices[1] == choices[2] || choices[0] == choices[2] {
			t.Fatalf("code %s choices %v", code, choices)
		}
		i := slices.Index(choices, code)
		if i < 0 {
			t.Fatalf("code %s not among %v", code, choices)
		}
		for _, c := range choices {
			if len(c) != 2 || c[0] < '0' || c[0] > '9' || c[1] < '0' || c[1] > '9' {
				t.Fatalf("choice %q", c)
			}
		}
		positions[i]++
	}
	// The right code is shuffled: every position, roughly a third each (3000 tries: far outside 800..1200 is a bug).
	for i := range 3 {
		if positions[i] < 800 || positions[i] > 1200 {
			t.Errorf("the code at position %d %d times of 3000", i, positions[i])
		}
	}
}

func TestPairingState(t *testing.T) {
	now := time.Date(2026, 12, 29, 0, 0, 0, 0, time.UTC)
	row := store.DevicePairing{ExpiresAt: now.Add(time.Minute)}
	for _, c := range []struct {
		stored string
		at     time.Time
		want   api.PairingState
	}{
		{"PENDING", now, api.PairingPending},
		{"SCANNED", now.Add(time.Minute - time.Millisecond), api.PairingScanned},
		// At expiresAt an open pairing has expired (now >= expiresAt).
		{"APPROVED", now.Add(time.Minute), api.PairingExpired},
		{"PENDING", now.Add(time.Hour), api.PairingExpired},
		// An ended one stays as it is.
		{"REJECTED", now.Add(time.Hour), api.PairingRejected},
		{"CONSUMED", now.Add(time.Hour), api.PairingConsumed},
	} {
		row.Status = c.stored
		if got := pairingState(row, c.at); got != c.want {
			t.Errorf("%s at %s: %s, want %s", c.stored, c.at, got, c.want)
		}
	}
}

func TestIsPairingToken(t *testing.T) {
	ok := "abcdefghijklmnopqrstuvwxyzABCDEFGHIJ0123-_6"
	if !isPairingToken(ok) {
		t.Errorf("%s refused", ok)
	}
	for _, bad := range []string{ok[:42], ok + "a", "abcdefghijklmnopqrstuvwxyzABCDEFGHIJ0123-_=", "abcdefghijklmnopqrstuvwxyzABCDEFGHIJ0123-_é"[:43], ""} {
		if isPairingToken(bad) {
			t.Errorf("%q taken", bad)
		}
	}
}

// TestPairingWaits: a wake ends a wait at once, at most two waits per pairing and max across the server (past them a poll
// checks once), and a wait without a change ends at its timeout.
func TestPairingWaits(t *testing.T) {
	ctx := context.Background()
	w := newPairingWaits(3)
	id := uuid.New()

	// A wait without a change: false at the timeout, after checking at least twice (now, then at the end or a recheck).
	var checks int
	start := time.Now()
	done, err := w.await(ctx, id, 50*time.Millisecond, func() (bool, error) { checks++; return false, nil })
	if done || err != nil || time.Since(start) < 50*time.Millisecond || checks < 1 {
		t.Fatalf("timeout: done %v err %v after %s, %d checks", done, err, time.Since(start), checks)
	}
	if w.Waiting() != 0 || len(w.slots) != 0 {
		t.Fatalf("left %d waiting, %d slots", w.Waiting(), len(w.slots))
	}

	// A wake: the waiter re-checks and ends.
	var mu sync.Mutex
	changed := false
	result := make(chan bool)
	go func() {
		done, _ := w.await(ctx, id, 10*time.Second, func() (bool, error) { mu.Lock(); defer mu.Unlock(); return changed, nil })
		result <- done
	}()
	waitFor(t, func() bool { return w.Waiting() == 1 })
	mu.Lock()
	changed = true
	mu.Unlock()
	start = time.Now()
	w.Wake(id)
	if !<-result || time.Since(start) > 2*time.Second {
		t.Fatalf("a wake did not end the wait at once (%s)", time.Since(start))
	}

	// Two waits per pairing: a third checks once and returns.
	release := make(chan struct{})
	block := func(id uuid.UUID) {
		go func() {
			_, _ = w.await(ctx, id, 10*time.Second, func() (bool, error) {
				select {
				case <-release:
					return true, nil
				default:
					return false, nil
				}
			})
		}()
	}
	block(id)
	block(id)
	waitFor(t, func() bool { return w.Waiting() == 2 })
	checks = 0
	start = time.Now()
	if done, _ := w.await(ctx, id, 10*time.Second, func() (bool, error) { checks++; return false, nil }); done || checks != 1 ||
		time.Since(start) > time.Second {
		t.Fatalf("a third wait of one pairing: done %v, %d checks, %s", done, checks, time.Since(start))
	}
	// max (3) across the server: a third pairing's wait waits, a fourth wait checks once.
	other := uuid.New()
	block(other)
	waitFor(t, func() bool { return w.Waiting() == 3 })
	checks = 0
	if done, _ := w.await(ctx, uuid.New(), 10*time.Second, func() (bool, error) { checks++; return false, nil }); done || checks != 1 {
		t.Fatalf("past max: done %v, %d checks", done, checks)
	}
	close(release)
	w.Wake(id)
	w.Wake(other)
	waitFor(t, func() bool { return w.Waiting() == 0 && len(w.slots) == 0 })

	// A cancelled request ends its wait with the context's error.
	cctx, cancel := context.WithCancel(ctx)
	errs := make(chan error)
	go func() {
		_, err := w.await(cctx, id, 10*time.Second, func() (bool, error) { return false, nil })
		errs <- err
	}()
	waitFor(t, func() bool { return w.Waiting() == 1 })
	cancel()
	if err := <-errs; err != context.Canceled {
		t.Fatalf("cancelled: %v", err)
	}
	// No timeout: one check, no slot.
	checks = 0
	if done, _ := w.await(ctx, id, 0, func() (bool, error) { checks++; return false, nil }); done || checks != 1 || w.Waiting() != 0 {
		t.Fatalf("zero timeout: done %v, %d checks", done, checks)
	}
}

// TestPairingWaitsStop: a shutdown ends the waits under way and every later one after a single check, without the
// context's error (each answers what it reads).
func TestPairingWaitsStop(t *testing.T) {
	ctx := context.Background()
	w := newPairingWaits(3)
	id := uuid.New()
	type result struct {
		done   bool
		err    error
		checks int
	}
	results := make(chan result)
	go func() {
		checks := 0
		done, err := w.await(ctx, id, 10*time.Second, func() (bool, error) { checks++; return false, nil })
		results <- result{done, err, checks}
	}()
	waitFor(t, func() bool { return w.Waiting() == 1 })
	start := time.Now()
	w.Stop()
	w.Stop()
	if r := <-results; r.done || r.err != nil || r.checks != 1 || time.Since(start) > time.Second {
		t.Fatalf("under way: %+v after %s", r, time.Since(start))
	}
	checks := 0
	start = time.Now()
	if done, err := w.await(ctx, id, 10*time.Second, func() (bool, error) { checks++; return false, nil }); done || err != nil || checks != 1 ||
		time.Since(start) > time.Second {
		t.Fatalf("after: done %v err %v, %d checks after %s", done, err, checks, time.Since(start))
	}
	if w.Waiting() != 0 || len(w.slots) != 0 {
		t.Fatalf("slots left: %d waiting, %d slots", w.Waiting(), len(w.slots))
	}
}

func waitFor(t *testing.T, cond func() bool) {
	t.Helper()
	for deadline := time.Now().Add(5 * time.Second); !cond(); time.Sleep(time.Millisecond) {
		if time.Now().After(deadline) {
			t.Fatal("condition not met in 5 s")
		}
	}
}
