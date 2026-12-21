package domain_test

// Unit checks for what the fixtures do not pin down; the fixture runner (conformance_test.go) is the main judge.

import (
	"errors"
	"testing"
	"time"

	"larmu.app/server/internal/domain"
)

func TestLoadZoneRefusesNonIANANames(t *testing.T) {
	// time.LoadLocation reads "" as UTC, "Local" as the host's zone and any file under the zoneinfo directories: none of
	// them may reach a rule. SystemV/* are Java's, not the tzdb's (removed in 2020b); the frozen Kotlin took them.
	for _, name := range []string{"", "Local", "localtime", "posixrules", "right/America/New_York", "posix/Asia/Seoul",
		"Factory", "GMT+0", "GMT-0", "UTC+09:00", "GMT-3", "+09:00", "Nowhere/City", "asia/seoul", "Asia/Seoul/",
		"/Asia/Seoul", "Asia/../Asia/Seoul", "SystemV/EST5", "zone.tab", "tzdata.zi"} {
		if _, err := domain.LoadZone(name); !errors.Is(err, domain.ErrInvalidInput) {
			t.Errorf("LoadZone(%q) = %v, want an input refusal", name, err)
		}
	}
	// Backward links are IANA names too; EST, HST, MST and ROC are links Java's tzdb lacks (the frozen Kotlin refused them).
	for _, name := range []string{"Asia/Seoul", "UTC", "Etc/UTC", "Etc/GMT+9", "America/Coyhaique", "US/Eastern", "Asia/Calcutta", "EST", "ROC"} {
		if _, err := domain.LoadZone(name); err != nil {
			t.Errorf("LoadZone(%q): %v", name, err)
		}
	}
}

func apiaDaily(t *testing.T, weekdays domain.WeekdaySet) *domain.Timeline {
	t.Helper()
	tl, err := domain.NewTimeline("9b2d6e4a-1f3c-4b8a-8e2d-5c6f7a8b9c0d", []domain.ScheduleVersion{{
		Version: 1, EffectiveAt: time.Date(2011, 12, 1, 0, 0, 0, 0, time.UTC),
		Rule: domain.ScheduleRule{LocalTime: domain.WallClock{Hour: 7}, Weekdays: weekdays, Zone: "Pacific/Apia",
			StartDate: domain.Date{Year: 2011, Month: time.December, Day: 1}, Enabled: true},
	}}, nil)
	if err != nil {
		t.Fatal(err)
	}
	return tl
}

// Pacific/Apia skipped 2011-12-30: its 07:00 is the instant of 12-31 07:00 (SPEC.md 2.4-4), one occurrence on the later
// date even when next stops right after it.
func TestNextStopsOnlyAfterTheSkippedDateMerged(t *testing.T) {
	got, err := apiaDaily(t, domain.EveryDay).Next(time.Date(2011, 12, 29, 18, 0, 0, 0, time.UTC), 1)
	if err != nil || len(got) != 1 {
		t.Fatalf("Next = %v, %v", got, err)
	}
	if want := time.Date(2011, 12, 30, 17, 0, 0, 0, time.UTC); !got[0].PlannedAt.Equal(want) || got[0].LocalDate.String() != "2011-12-31" {
		t.Errorf("Next = %s on %s, want %s on 2011-12-31", got[0].PlannedAt, got[0].LocalDate, want)
	}
}

// With Fridays only, the skipped Friday 12-30 still rings, at the instant of Saturday 07:00, and keeps its own date.
func TestSkippedDateKeepsItsDateWhenTheNextIsNotInTheRule(t *testing.T) {
	friday := domain.WeekdaySet(1 << 4)
	at := time.Date(2011, 12, 30, 17, 0, 0, 0, time.UTC)
	o, ok := apiaDaily(t, friday).OccurrenceAt(1, at)
	if !ok || o.LocalDate.String() != "2011-12-30" {
		t.Errorf("OccurrenceAt = %v %v, want 2011-12-30", o, ok)
	}
	plan, err := apiaDaily(t, friday).Plan(time.Date(2011, 12, 28, 0, 0, 0, 0, time.UTC), time.Date(2012, 1, 2, 0, 0, 0, 0, time.UTC))
	if err != nil || len(plan) != 1 || !plan[0].PlannedAt.Equal(at) || plan[0].LocalDate.String() != "2011-12-30" {
		t.Errorf("Plan = %v, %v", plan, err)
	}
}

func TestInstantText(t *testing.T) {
	for in, want := range map[string]string{
		"2026-10-12T22:00:00Z":             "2026-10-12T22:00:00Z",
		"2026-10-13T07:00:00.5+09:00":      "2026-10-12T22:00:00.500Z",
		"2026-10-12T22:00:00.000000001Z":   "2026-10-12T22:00:00.000000001Z",
		"2026-10-12T22:00:00.123456789Z":   "2026-10-12T22:00:00.123456789Z",
		"2026-10-12T22:00:00.000001-00:30": "2026-10-12T22:30:00.000001000Z",
	} {
		got, err := domain.ParseInstant(in)
		if err != nil || domain.FormatInstant(got) != want {
			t.Errorf("%s → %s %v, want %s", in, domain.FormatInstant(got), err, want)
		}
	}
	for _, in := range []string{"2026-10-12T22:00Z", "2026-10-12 22:00:00Z", "2026-10-12T22:00:00.1234567890Z", "2026-10-12T22:00:00",
		"2026-10-12T22:00:00,5Z", "2026-10-13T07:00:00+24:00", "2026-10-13T07:00:00+09:60", "2026-10-12T22:00:00-24:00",
		"2026-10-12T24:00:00Z", "2026-10-12T22:00:60Z", "2026-10-12T22:00:00z"} {
		if _, err := domain.ParseInstant(in); !errors.Is(err, domain.ErrInvalidInput) {
			t.Errorf("ParseInstant(%q) = %v, want an input refusal", in, err)
		}
	}
}
