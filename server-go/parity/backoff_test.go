package parity

import (
	"fmt"
	"strings"
	"testing"
	"time"
)

func TestBackoffRange(t *testing.T) {
	for _, c := range []struct {
		attempt int
		lo, hi  time.Duration
	}{
		{0, time.Second, 2 * time.Second}, // clamp(n-1) at 0, as there
		{1, time.Second, 2 * time.Second},
		{2, 2 * time.Second, 4 * time.Second},
		{8, 128 * time.Second, 256 * time.Second},
		{9, 256 * time.Second, 512 * time.Second},
		{10, 5 * time.Minute, 10 * time.Minute}, // 1024 s, over the cap
		{100, 5 * time.Minute, 10 * time.Minute},
	} {
		if lo, hi := backoffRange(c.attempt); lo != c.lo || hi != c.hi {
			t.Errorf("backoffRange(%d) = %v..%v, want %v..%v", c.attempt, lo, hi, c.lo, c.hi)
		}
	}
}

// TestCheckRetries: a moved next_attempt_at passes only as a retry claimed in that drain, waiting its own attempt's range
// from that drain; the attempt one lower (whose range overlaps nothing here) does not explain it.
func TestCheckRetries(t *testing.T) {
	at := time.Date(2026, 12, 22, 7, 0, 0, 0, time.UTC)
	created := at.Add(-time.Minute)
	ms := func(n int) time.Time { return at.Add(time.Duration(n) * time.Millisecond) }
	before := map[int64]outboxRow{
		1: {Attempt: 0, Status: "pending", Next: created},
		2: {Attempt: 2, Status: "retry", Next: created.Add(30 * time.Second)},
		3: {Attempt: 0, Status: "pending", Next: created},
		4: {Attempt: 1, Status: "retry", Next: created.Add(time.Second)},
	}
	after := map[int64]outboxRow{
		1: {Attempt: 1, Status: "retry", Next: ms(1500)},                 // attempt 1: 1..2 s
		2: {Attempt: 3, Status: "retry", Next: ms(4000)},                 // attempt 3: 4..8 s, the lower end
		3: {Attempt: 1, Status: "sent", Next: created},                   // sent, never moved
		4: {Attempt: 1, Status: "retry", Next: created.Add(time.Second)}, // not claimed this time
	}
	checked := map[int64]time.Time{4: created.Add(time.Second)}
	if p := checkRetries(before, after, at, checked); p != nil {
		t.Fatal(p)
	}
	if len(checked) != 3 || !checked[1].Equal(ms(1500)) || !checked[2].Equal(ms(4000)) {
		t.Fatalf("checked = %v", checked)
	}

	for _, c := range []struct {
		name          string
		before, after outboxRow
	}{
		{"too soon", outboxRow{0, "pending", created}, outboxRow{1, "retry", ms(999)}},
		{"too late", outboxRow{0, "pending", created}, outboxRow{1, "retry", ms(2001)}},
		// attempt 3's range from attempt 2's (2..4 s): one lower than the row's attempt does not pass
		{"the attempt one lower", outboxRow{2, "retry", created}, outboxRow{3, "retry", ms(3000)}},
		{"the attempt one higher", outboxRow{0, "pending", created}, outboxRow{1, "retry", ms(3000)}},
		{"claimed twice", outboxRow{0, "pending", created}, outboxRow{2, "retry", ms(3000)}},
		{"not claimed", outboxRow{1, "retry", created}, outboxRow{1, "retry", ms(1500)}},
		{"moved on a sent row", outboxRow{0, "pending", created}, outboxRow{1, "sent", ms(1500)}},
		{"moved on a dead row", outboxRow{0, "pending", created}, outboxRow{1, "dead", ms(1500)}},
	} {
		checked := map[int64]time.Time{}
		if p := checkRetries(map[int64]outboxRow{9: c.before}, map[int64]outboxRow{9: c.after}, at, checked); len(p) != 1 {
			t.Errorf("%s: problems %v", c.name, p)
		} else if len(checked) != 0 {
			t.Errorf("%s: checked anyway", c.name)
		}
	}
	if p := checkRetries(map[int64]outboxRow{}, map[int64]outboxRow{9: {1, "retry", ms(1500)}}, at, map[int64]time.Time{}); len(p) != 1 {
		t.Errorf("a row that appeared during the drain: %v", p)
	}
	// A later drain's retry of the same row replaces the value checked for it.
	again := map[int64]time.Time{1: ms(1500)}
	later := at.Add(time.Minute)
	if p := checkRetries(map[int64]outboxRow{1: {1, "retry", ms(1500)}}, map[int64]outboxRow{1: {2, "retry", later.Add(3 * time.Second)}}, later, again); p != nil {
		t.Fatal(p)
	}
	if !again[1].Equal(later.Add(3 * time.Second)) {
		t.Fatalf("the later retry not kept: %v", again)
	}
}

// TestMaskBackoff: only the value a drain checked for that row is masked; a row never retried stays, and any other moved
// value fails.
func TestMaskBackoff(t *testing.T) {
	row := func(id int, status string, attempt int, next, created string) string {
		return fmt.Sprintf(`{"id":%d,"status":%q,"attempt":%d,"next_attempt_at":%q,"error_code":"UNAVAILABLE","created_at":%q}`,
			id, status, attempt, next, created)
	}
	at := func(s string) time.Time {
		v, err := time.Parse(dumpLayout, s)
		if err != nil {
			t.Fatal(err)
		}
		return v
	}
	const created = "2026-12-22T06:59:00+00:00"
	checked := map[int64]time.Time{1: at("2026-12-22T07:00:01.5+00:00"), 3: at("2026-12-22T07:00:03.25+00:00")}
	tables := map[string][]string{"delivery_outbox": {
		row(1, "retry", 1, "2026-12-22T07:00:01.5+00:00", created),
		row(2, "sent", 1, created, created), // never retried
		row(3, "sent", 3, "2026-12-22T07:00:03.25+00:00", created),
	}}
	if err := maskBackoff(tables, checked); err != nil {
		t.Fatal(err)
	}
	rows := tables["delivery_outbox"]
	if !strings.Contains(rows[0], `"next_attempt_at":"<backoff>","error_code":"UNAVAILABLE"`) || !strings.Contains(rows[2], "<backoff>") {
		t.Fatalf("not masked: %v", rows)
	}
	if strings.Contains(rows[1], "<backoff>") {
		t.Fatalf("a row never retried masked: %s", rows[1])
	}
	for _, bad := range []struct {
		name string
		row  string
	}{
		{"a value no drain checked", row(4, "retry", 1, "2026-12-22T07:00:01.5+00:00", created)},
		{"another value than the checked one", row(1, "retry", 1, "2026-12-22T07:00:01.6+00:00", created)},
		{"a finished row moved without a check", row(5, "dead", 2, "2026-12-22T07:00:01+00:00", created)},
	} {
		tables := map[string][]string{"delivery_outbox": {bad.row}}
		if err := maskBackoff(tables, checked); err == nil {
			t.Errorf("%s: accepted", bad.name)
		} else if strings.Contains(tables["delivery_outbox"][0], "<backoff>") {
			t.Errorf("%s: masked anyway", bad.name)
		}
	}
}
