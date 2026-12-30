package service

import (
	"errors"
	"maps"
	"slices"
	"testing"

	"larmu.app/server/internal/api"
	"larmu.app/server/internal/domain"
	"larmu.app/server/internal/httpx"
)

// Until S10 every zone write refuses the four names only Go's tzdb list has (README 알려진 차이 17, user decision
// 2026-12-28); the domain still reads them.
func TestZonesRefusedUntilS10(t *testing.T) {
	if got := slices.Sorted(maps.Keys(zonesRefusedUntilS10)); !slices.Equal(got, []string{"EST", "HST", "MST", "ROC"}) {
		t.Fatalf("the set is %v", got)
	}
	rule := func(zone string) api.ScheduleRuleDto {
		var d api.LocalDate
		if err := d.UnmarshalText([]byte("2026-12-22")); err != nil {
			t.Fatal(err)
		}
		var m api.MinuteTime
		if err := m.UnmarshalText([]byte("07:30")); err != nil {
			t.Fatal(err)
		}
		return api.ScheduleRuleDto{LocalTime: m, Weekdays: 127, ZoneID: zone, StartDate: d, Enabled: true}
	}
	for zone := range zonesRefusedUntilS10 {
		// A name the tzdb list dropped is refused anyway: the set would be stale (remove it there).
		if _, err := domain.LoadZone(zone); err != nil {
			t.Errorf("%s: domain.LoadZone refuses it (%v): the set is stale", zone, err)
		}
		if err := writableZone(zone); !errors.Is(err, httpx.ErrInvalidRequest) {
			t.Errorf("%s: writableZone = %v", zone, err)
		}
		if _, err := toRule(rule(zone)); !errors.Is(err, httpx.ErrInvalidRequest) {
			t.Errorf("%s: toRule = %v", zone, err)
		}
	}
	for _, zone := range []string{"Asia/Seoul", "America/New_York", "UTC", "Etc/GMT+5", "EST5EDT", "US/Eastern"} {
		if err := writableZone(zone); err != nil {
			t.Errorf("%s: writableZone = %v", zone, err)
		}
		if _, err := toRule(rule(zone)); err != nil {
			t.Errorf("%s: toRule = %v", zone, err)
		}
	}
	for _, zone := range []string{"SystemV/EST5", "Mars/Olympus", "est", "", "Local"} {
		if err := writableZone(zone); !errors.Is(err, httpx.ErrInvalidRequest) {
			t.Errorf("%q: writableZone = %v", zone, err)
		}
		if _, err := toRule(rule(zone)); !errors.Is(err, httpx.ErrInvalidRequest) {
			t.Errorf("%q: toRule = %v", zone, err)
		}
	}
}

// check-zone-names' verdicts (the G8 rehearsal, docs/server-go-plan.md 4.2 4).
func TestZoneNameVerdict(t *testing.T) {
	for zone, want := range map[string]string{
		"Asia/Seoul": ZoneOK, "US/Eastern": ZoneOK, "UTC": ZoneOK, "Etc/GMT+5": ZoneOK,
		"EST": ZoneWriteRefused, "HST": ZoneWriteRefused, "MST": ZoneWriteRefused, "ROC": ZoneWriteRefused,
		"SystemV/EST5": ZoneUnknown, "Mars/Olympus": ZoneUnknown, "": ZoneUnknown, "Local": ZoneUnknown, "est": ZoneUnknown,
	} {
		if got := ZoneNameVerdict(zone); got != want {
			t.Errorf("%q: %s, want %s", zone, got, want)
		}
	}
}
