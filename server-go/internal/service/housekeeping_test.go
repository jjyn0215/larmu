package service

import (
	"context"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"testing"
	"time"

	"github.com/google/uuid"

	"larmu.app/server/internal/store"
)

// TestJavaInstant: Instant.toString's fraction — none for a whole second, else 3, 6 or 9 digits (JDK 17, by hand).
func TestJavaInstant(t *testing.T) {
	base := time.Date(2026, 12, 22, 23, 59, 59, 0, time.UTC)
	for _, c := range []struct {
		ns   int
		want string
	}{
		{0, "2026-12-22T23:59:59Z"},
		{250_000_000, "2026-12-22T23:59:59.250Z"},
		{1_000_000, "2026-12-22T23:59:59.001Z"},
		{250_100_000, "2026-12-22T23:59:59.250100Z"},
		{1_000, "2026-12-22T23:59:59.000001Z"},
		{1, "2026-12-22T23:59:59.000000001Z"},
		{999_999_999, "2026-12-22T23:59:59.999999999Z"},
	} {
		if got := javaInstant(base.Add(time.Duration(c.ns))); got != c.want {
			t.Errorf("%d ns: %s, want %s", c.ns, got, c.want)
		}
	}
	if got := javaInstant(time.Date(2026, 12, 23, 9, 0, 0, 0, time.FixedZone("KST", 9*3600))); got != "2026-12-23T00:00:00Z" {
		t.Errorf("an instant in another zone: %s", got)
	}
}

// TestJournalLine: JournalEntry in ProtocolJson.strict — the declared member order, null members left out, numbers as
// numbers, strings escaped as kotlinx does.
func TestJournalLine(t *testing.T) {
	user := uuid.MustParse("6f1c2a4e-3b5d-4c7e-9f81-2a3b4c5d6e7f")
	subject, detail, epoch := "group-1", `LEFT "now"`+"\n", int64(7)
	at := time.Date(2026, 12, 23, 0, 0, 0, 500_000_000, time.UTC)
	full := JournalLine(store.RevocationJournal{Seq: 12, Kind: "MEMBERSHIP_ENDED", UserID: user, SubjectID: &subject, Detail: &detail, Epoch: &epoch, At: at})
	if want := `{"seq":12,"kind":"MEMBERSHIP_ENDED","userId":"6f1c2a4e-3b5d-4c7e-9f81-2a3b4c5d6e7f","subjectId":"group-1",` +
		`"detail":"LEFT \"now\"\n","epoch":7,"at":"2026-12-23T00:00:00.500Z"}`; string(full) != want {
		t.Errorf("full entry:\n got  %s\n want %s", full, want)
	}
	bare := JournalLine(store.RevocationJournal{Seq: 1, Kind: "ACCOUNT_DELETED", UserID: user, At: at.Truncate(time.Second)})
	if want := `{"seq":1,"kind":"ACCOUNT_DELETED","userId":"6f1c2a4e-3b5d-4c7e-9f81-2a3b4c5d6e7f","at":"2026-12-23T00:00:00Z"}`; string(bare) != want {
		t.Errorf("bare entry:\n got  %s\n want %s", bare, want)
	}
}

// TestPruneJournal: a day's regular file goes once the day's end is at or before `before`; links, directories, other names
// and impossible days stay; a missing directory is none.
func TestPruneJournal(t *testing.T) {
	dir := t.TempDir()
	for _, name := range []string{"revocations-2026-12-21.jsonl", "revocations-2026-12-22.jsonl", "revocations-2026-12-23.jsonl",
		"revocations-2026-02-30.jsonl", "revocations-2026-12-21.jsonl.bak", "notes.txt", "Revocations-2026-12-21.jsonl"} {
		if err := os.WriteFile(filepath.Join(dir, name), []byte("x\n"), 0o600); err != nil {
			t.Fatal(err)
		}
	}
	if err := os.Mkdir(filepath.Join(dir, "revocations-2026-12-01.jsonl"), 0o700); err != nil {
		t.Fatal(err)
	}
	if err := os.Symlink("notes.txt", filepath.Join(dir, "revocations-2026-12-02.jsonl")); err != nil {
		t.Fatal(err)
	}
	// The 22nd ends at the 23rd's start: at that instant it goes, the 23rd stays.
	if n := pruneJournal(dir, time.Date(2026, 12, 22, 23, 59, 59, 999_000_000, time.UTC)); n != 1 {
		t.Errorf("a millisecond before the 22nd's end: %d files went, want 1 (the 21st)", n)
	}
	if n := pruneJournal(dir, time.Date(2026, 12, 23, 0, 0, 0, 0, time.UTC)); n != 1 {
		t.Errorf("at the 22nd's end: %d files went, want 1", n)
	}
	entries, err := os.ReadDir(dir)
	if err != nil {
		t.Fatal(err)
	}
	var names []string
	for _, e := range entries {
		names = append(names, e.Name())
	}
	sort.Strings(names)
	want := "Revocations-2026-12-21.jsonl notes.txt revocations-2026-02-30.jsonl revocations-2026-12-01.jsonl revocations-2026-12-02.jsonl " +
		"revocations-2026-12-21.jsonl.bak revocations-2026-12-23.jsonl"
	if got := strings.Join(names, " "); got != want {
		t.Errorf("left:\n got  %s\n want %s", got, want)
	}
	if n := pruneJournal(filepath.Join(dir, "missing"), time.Now()); n != 0 {
		t.Errorf("a missing directory: %d", n)
	}
}

// TestHousekeepingCountsChanged: the counts above zero, in order.
func TestHousekeepingCountsChanged(t *testing.T) {
	c := HousekeepingCounts{{"receipts", 0}, {"events", 3}, {"audit", 0}, {"journalFiles", 1}}
	if got := strings.Join(c.Changed(), " "); got != "events=3 journalFiles=1" {
		t.Errorf("changed: %s", got)
	}
}

// TestRestEvery pins Housekeeping.start's `delay(interval); runOnce()`: the first pass comes an interval after the start
// and each next one an interval after the previous pass returned, so a slow pass pushes the next start back.
func TestRestEvery(t *testing.T) {
	const interval = 40 * time.Millisecond
	const slow = 60 * time.Millisecond
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	begin := time.Now()
	var starts, ends []time.Duration
	done := make(chan struct{})
	go func() {
		defer close(done)
		restEvery(ctx, interval, func(context.Context) {
			starts = append(starts, time.Since(begin))
			time.Sleep(slow)
			ends = append(ends, time.Since(begin))
			if len(starts) == 3 {
				cancel()
			}
		})
	}()
	select {
	case <-done:
	case <-time.After(5 * time.Second):
		t.Fatal("restEvery did not stop after its context ended")
	}
	if len(starts) != 3 {
		t.Fatalf("passes = %d, want 3 (it must stop once ctx ends)", len(starts))
	}
	if starts[0] < interval {
		t.Errorf("first pass at %v, want at least one interval (%v) after the start", starts[0], interval)
	}
	for i := 1; i < len(starts); i++ {
		if rest := starts[i] - ends[i-1]; rest < interval {
			t.Errorf("pass %d started %v after pass %d ended, want at least %v (a ticker would start it early)", i+1, rest, i, interval)
		}
	}
}

// TestRestEveryStopsWhileWaiting: a context that ends during the wait stops the loop without another pass.
func TestRestEveryStopsWhileWaiting(t *testing.T) {
	ctx, cancel := context.WithCancel(context.Background())
	done := make(chan struct{})
	passes := 0
	go func() {
		defer close(done)
		restEvery(ctx, time.Hour, func(context.Context) { passes++ })
	}()
	cancel()
	select {
	case <-done:
	case <-time.After(5 * time.Second):
		t.Fatal("restEvery did not stop while waiting")
	}
	if passes != 0 {
		t.Fatalf("passes = %d, want 0", passes)
	}
}
