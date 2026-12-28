package service

import (
	"testing"
	"time"

	"larmu.app/server/internal/domain"
)

func occurrencesAt(minutes ...int) []viewerOccurrence {
	base := time.Date(2026, 12, 22, 0, 0, 0, 0, time.UTC)
	out := make([]viewerOccurrence, len(minutes))
	for i, m := range minutes {
		out[i] = viewerOccurrence{occurrence: domain.Occurrence{PlannedAt: base.Add(time.Duration(m) * time.Minute)}}
	}
	return out
}

// capByInstant is Plans.kt capByInstant: at most max without splitting an instant; an instant alone over max is kept whole.
func TestCapByInstant(t *testing.T) {
	until := time.Date(2027, 1, 1, 0, 0, 0, 0, time.UTC)
	minute := func(m int) time.Time { return time.Date(2026, 12, 22, 0, m, 0, 0, time.UTC) }
	for _, c := range []struct {
		name      string
		at        []int
		max       int
		keep      int
		truncated bool
		until     time.Time
	}{
		{"under the cap", []int{1, 2, 3}, 3, 3, false, until},
		{"cut between instants", []int{1, 2, 3, 4}, 3, 3, true, minute(4)},
		{"cut inside an instant moves back", []int{1, 2, 2, 3}, 2, 1, true, minute(2)},
		{"cut inside the last kept instant moves back to it", []int{1, 1, 2, 2, 2, 3}, 4, 2, true, minute(2)},
		{"an instant alone over the cap is kept whole", []int{1, 1, 1, 2}, 2, 3, true, minute(2)},
		{"one instant over the cap and nothing after", []int{1, 1, 1}, 2, 3, false, until},
		{"empty", nil, 2, 0, false, until},
	} {
		items, truncated, to := capByInstant(occurrencesAt(c.at...), c.max, until)
		if len(items) != c.keep || truncated != c.truncated || !to.Equal(c.until) {
			t.Errorf("%s: kept %d truncated %v until %s, want %d %v %s", c.name, len(items), truncated, to, c.keep, c.truncated, c.until)
		}
	}
}

// ringable and boundOf are RingingContract.ringable and boundOf (Recovery.kt:27-35).
func TestRingable(t *testing.T) {
	ts := func(m int) *time.Time { v := time.Date(2026, 12, 22, 22, m, 0, 0, time.UTC); return &v }
	now := *ts(36)
	if b := boundOf(nil, ts(33), nil, ts(34), nil); b == nil || !b.Equal(*ts(34)) {
		t.Errorf("boundOf: %v", b)
	}
	if boundOf(nil, nil) != nil {
		t.Error("boundOf of nothing")
	}
	for _, c := range []struct {
		name     string
		planned  int
		bound    *time.Time
		recorded bool
		ringable bool
	}{
		{"no bound", 30, nil, false, true},
		{"after the bound", 35, ts(34), false, true},
		{"at the bound and due", 34, ts(34), false, false},
		{"before the bound and due", 30, ts(34), false, false},
		{"before the bound, recorded", 30, ts(34), true, true},
		{"before the bound, not yet due", 40, ts(50), false, true},
		{"at now", 36, ts(40), false, false},
	} {
		if got := ringable(*ts(c.planned), now, c.bound, c.recorded); got != c.ringable {
			t.Errorf("%s: %v", c.name, got)
		}
	}
}

// window is the plan routes' check: the window may not end before it starts nor span more than the days.
func TestWindow(t *testing.T) {
	from := time.Date(2026, 12, 22, 0, 0, 0, 0, time.UTC)
	for _, c := range []struct {
		until time.Time
		ok    bool
	}{
		{from, true}, {from.Add(31 * day), true}, {from.Add(31*day + time.Nanosecond), false}, {from.Add(-time.Nanosecond), false},
	} {
		if err := window(from, c.until, PlanMaxDays); (err == nil) != c.ok {
			t.Errorf("until %s: %v", c.until, err)
		}
	}
}
