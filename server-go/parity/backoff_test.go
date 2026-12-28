package parity

import (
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

// TestMaskBackoff: only a retry row whose wait one drain explains is masked; any other row, and every other column, stays.
func TestMaskBackoff(t *testing.T) {
	drain := time.Date(2026, 12, 22, 7, 0, 0, 0, time.UTC)
	retry := func(attempt int, next string) string {
		return `{"id":1,"status":"retry","attempt":` + string(rune('0'+attempt)) + `,"next_attempt_at":"` + next + `","error_code":"UNAVAILABLE"}`
	}
	tables := map[string][]string{"delivery_outbox": {
		retry(1, "2026-12-22T07:00:01.5+00:00"), // attempt 1: 1..2 s
		retry(3, "2026-12-22T07:00:04+00:00"),   // attempt 3: 4..8 s, at the lower end
		`{"id":2,"status":"sent","attempt":1,"next_attempt_at":"2026-12-22T07:00:00+00:00","created_at":"2026-12-22T07:00:00+00:00"}`,
		// sent on attempt 3, after the retry that followed attempt 2 (2..4 s)
		`{"id":3,"status":"sent","attempt":3,"next_attempt_at":"2026-12-22T07:00:03.25+00:00","created_at":"2026-12-22T06:59:00+00:00"}`,
		// dead on attempt 2 after a retry that followed attempt 1
		`{"id":4,"status":"dead","attempt":2,"next_attempt_at":"2026-12-22T07:00:01+00:00","created_at":"2026-12-22T06:59:00+00:00"}`,
	}}
	if err := maskBackoff(tables, []time.Time{drain}); err != nil {
		t.Fatal(err)
	}
	rows := tables["delivery_outbox"]
	if !strings.Contains(rows[0], `"next_attempt_at":"<backoff>","error_code":"UNAVAILABLE"`) || !strings.Contains(rows[1], "<backoff>") {
		t.Fatalf("not masked: %v", rows)
	}
	if strings.Contains(rows[2], "<backoff>") {
		t.Fatalf("a row never retried masked: %s", rows[2])
	}
	if !strings.Contains(rows[3], "<backoff>") || !strings.Contains(rows[4], "<backoff>") {
		t.Fatalf("a finished row's last wait not masked: %v", rows[3:])
	}

	for _, bad := range []struct{ name, row string }{
		{"too soon", retry(1, "2026-12-22T07:00:00.999+00:00")},
		{"too late", retry(1, "2026-12-22T07:00:02.001+00:00")},
		{"the next attempt's range", retry(1, "2026-12-22T07:00:03+00:00")},
		// a finished row: the wait must follow one of its earlier attempts, not its last
		{"a sent row's wait after its own attempt", `{"status":"sent","attempt":2,"next_attempt_at":"2026-12-22T07:00:03+00:00","created_at":"2026-12-22T06:59:00+00:00"}`},
		{"a moved first attempt", `{"status":"dead","attempt":1,"next_attempt_at":"2026-12-22T07:00:01.5+00:00","created_at":"2026-12-22T06:59:00+00:00"}`},
		{"a sent row out of range", `{"status":"sent","attempt":3,"next_attempt_at":"2026-12-22T07:00:09+00:00","created_at":"2026-12-22T06:59:00+00:00"}`},
	} {
		tables := map[string][]string{"delivery_outbox": {bad.row}}
		if err := maskBackoff(tables, []time.Time{drain}); err == nil {
			t.Errorf("%s: accepted", bad.name)
		} else if strings.Contains(tables["delivery_outbox"][0], "<backoff>") {
			t.Errorf("%s: masked anyway", bad.name)
		}
	}
	// A later drain explains it.
	late := map[string][]string{"delivery_outbox": {retry(1, "2026-12-22T07:10:01+00:00")}}
	if err := maskBackoff(late, []time.Time{drain, drain.Add(10 * time.Minute)}); err != nil {
		t.Fatal(err)
	}
	if err := maskBackoff(map[string][]string{"delivery_outbox": {retry(1, "2026-12-22T07:00:01+00:00")}}, nil); err == nil {
		t.Error("a retry without any drain accepted")
	}
}
