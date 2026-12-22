package domain

import (
	"math"
	"sync"
	"time"
	_ "time/tzdata" // the tzdb Go embeds: time.LoadLocation falls back to it for a name the system's tzdb lacks
)

//go:generate go run zonenames_gen.go

var zoneCache sync.Map // name → *time.Location

// LoadZone resolves an IANA zone name (Asia/Seoul) with the tzdb of this process. The name must be one of the tzdb's zone
// or link names (zonenames.go, from the tzdb named there, less Factory and the links GMT+0 and GMT-0): time.LoadLocation
// alone also reads "" as UTC, Local as the host's zone and any file under the zoneinfo directories (localtime,
// posixrules, right/…, posix/…). The rules come from time.LoadLocation's sources in its order: $ZONEINFO, the system's
// zoneinfo directories, then the copy time/tzdata embeds, per name; which tzdb version serves a zone is therefore the
// deployment's choice (docs/server-go-plan.md, G8).
func LoadZone(name string) (*time.Location, error) {
	if loc, ok := zoneCache.Load(name); ok {
		return loc.(*time.Location), nil
	}
	if !zoneNames[name] {
		return nil, invalidf("zone %q is not an IANA zone name", name)
	}
	loc, err := time.LoadLocation(name)
	if err != nil {
		return nil, invalidf("zone %q: %v", name, err)
	}
	zoneCache.Store(name, loc)
	return loc, nil
}

// Readings are within ±16 hours of the instants they name (no zone has ever been further from UTC), so the zone periods
// that can matter for one reading all intersect this span around it.
const readingSpan = 30 * 60 * 60

// WallToInstant resolves a wall date and time in loc by SPEC.md 2.4: the instant if the reading happens once; in a gap
// (a time the clocks skip, or a whole skipped date as Pacific/Apia 2011-12-30) the reading moved forward by the gap, that
// is read with the offset before the transition; in an overlap (a time that happens twice) the earlier instant.
// time.Date leaves the choice in gaps and overlaps open, so the zone's periods are walked here.
func WallToInstant(d Date, hour, minute, second int, loc *time.Location) time.Time {
	reading := time.Date(d.Year, d.Month, d.Day, hour, minute, second, 0, time.UTC).Unix()
	periods := zonePeriods(loc, reading-readingSpan, reading+readingSpan)
	found := false
	var best int64
	for _, p := range periods {
		if at := reading - p.offset; at >= p.start && at < p.end && (!found || at < best) {
			best, found = at, true
		}
	}
	if !found {
		for i := 0; i+1 < len(periods); i++ {
			before, after := periods[i], periods[i+1]
			if reading-before.offset >= before.end && reading-after.offset < after.start {
				best, found = reading-before.offset, true
				break
			}
		}
	}
	if !found {
		// Periods are contiguous, so a reading either falls in one or in the gap between two; this is not reached.
		return time.Date(d.Year, d.Month, d.Day, hour, minute, second, 0, loc).UTC()
	}
	return time.Unix(best, 0).UTC()
}

// zonePeriod is a stretch of instants [start, end) with one UTC offset (seconds); the first and last may be unbounded.
type zonePeriod struct {
	start, end, offset int64
}

func zonePeriods(loc *time.Location, from, until int64) []zonePeriod {
	var periods []zonePeriod
	t := time.Unix(from, 0).In(loc)
	for {
		_, offset := t.Zone()
		start, end := t.ZoneBounds()
		p := zonePeriod{start: math.MinInt64, end: math.MaxInt64, offset: int64(offset)}
		if !start.IsZero() {
			p.start = start.Unix()
		}
		if !end.IsZero() {
			p.end = end.Unix()
		}
		periods = append(periods, p)
		if p.end == math.MaxInt64 || p.end > until {
			return periods
		}
		t = time.Unix(p.end, 0).In(loc)
	}
}

// WallClockText is the wall date and time of t in the zone, YYYY-MM-DDTHH:MM (an occurrence's display, SPEC.md 3.2).
func WallClockText(t time.Time, zone string) (string, error) {
	loc, err := LoadZone(zone)
	if err != nil {
		return "", err
	}
	return t.In(loc).Format("2006-01-02T15:04"), nil
}
