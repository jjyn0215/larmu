package domain

import (
	"slices"
	"time"
)

// Query limits (SPEC.md 3.2, 2.6): a plan window of 0..366 days of elapsed time and a next count of 0..100; a query past
// them is refused, never cut short.
const (
	MaxPlanWindow = 366 * 24 * time.Hour
	MaxNextCount  = 100
)

// ScheduleRule is the rule of one schedule version (SPEC.md 3.2).
type ScheduleRule struct {
	LocalTime WallClock
	Weekdays  WeekdaySet // 0: one time, on StartDate
	Zone      string     // IANA name
	StartDate Date
	EndDate   *Date // inclusive; nil: no end (always nil for a one-time rule)
	Enabled   bool
}

func (r ScheduleRule) check() (*time.Location, error) {
	loc, err := LoadZone(r.Zone)
	if err != nil {
		return nil, err
	}
	if r.Weekdays > EveryDay {
		return nil, invalidf("weekday bits %d are not 0..127", r.Weekdays)
	}
	if r.EndDate != nil {
		if r.Weekdays == 0 {
			return nil, invalidf("a one-time rule has no end date")
		}
		if r.EndDate.Compare(r.StartDate) < 0 {
			return nil, invalidf("end date %s is before start date %s", r.EndDate, r.StartDate)
		}
	}
	return loc, nil
}

// Validate reports an invalid rule (an unknown zone, weekday bits outside 0..127, an end date on a one-time rule or before
// the start) as ErrInvalidInput.
func (r ScheduleRule) Validate() error {
	_, err := r.check()
	return err
}

// Equal reports whether two rules are the same (a change makes a new schedule version).
func (r ScheduleRule) Equal(o ScheduleRule) bool {
	sameEnd := r.EndDate == nil && o.EndDate == nil || r.EndDate != nil && o.EndDate != nil && *r.EndDate == *o.EndDate
	return r.LocalTime == o.LocalTime && r.Weekdays == o.Weekdays && r.Zone == o.Zone && r.StartDate == o.StartDate &&
		sameEnd && r.Enabled == o.Enabled
}

// ScheduleVersion is a numbered rule accepted at EffectiveAt.
type ScheduleVersion struct {
	Version     int64
	EffectiveAt time.Time
	Rule        ScheduleRule
}

// Occurrence is one planned ring of an alarm (SPEC.md 3.2).
type Occurrence struct {
	ID              string
	ScheduleVersion int64
	PlannedAt       time.Time
	LocalDate       Date // the date in the alarm's zone
}

// Timeline is an alarm's schedule versions and its deletion: version k owns the occurrences with
// effectiveAt_k < plannedAt ≤ min(effectiveAt_k+1, deletedAt) (SPEC.md 3.2 버전 창).
type Timeline struct {
	alarmID   string
	versions  []ScheduleVersion // ascending
	zones     []*time.Location
	deletedAt *time.Time
}

// NewTimeline checks and orders the versions: at least one, positive and distinct numbers, effectiveAt growing with the
// number, valid rules.
func NewTimeline(alarmID string, versions []ScheduleVersion, deletedAt *time.Time) (*Timeline, error) {
	id, err := CanonicalUUID(alarmID)
	if err != nil {
		return nil, err
	}
	if len(versions) == 0 {
		return nil, invalidf("a timeline needs a schedule version")
	}
	vs := slices.Clone(versions)
	slices.SortFunc(vs, func(a, b ScheduleVersion) int {
		switch {
		case a.Version < b.Version:
			return -1
		case a.Version > b.Version:
			return 1
		}
		return 0
	})
	zones := make([]*time.Location, len(vs))
	for i, v := range vs {
		if v.Version <= 0 {
			return nil, invalidf("schedule version %d is not positive", v.Version)
		}
		if i > 0 && v.Version == vs[i-1].Version {
			return nil, invalidf("schedule version %d appears twice", v.Version)
		}
		if i > 0 && !v.EffectiveAt.After(vs[i-1].EffectiveAt) {
			return nil, invalidf("effectiveAt of version %d is not after version %d's", v.Version, vs[i-1].Version)
		}
		if zones[i], err = v.Rule.check(); err != nil {
			return nil, err
		}
	}
	t := &Timeline{alarmID: id, versions: vs, zones: zones}
	if deletedAt != nil {
		d := *deletedAt
		t.deletedAt = &d
	}
	return t, nil
}

// upper is the closed upper bound of version i's window, nil when it has none.
func (t *Timeline) upper(i int) *time.Time {
	var u *time.Time
	if i+1 < len(t.versions) {
		e := t.versions[i+1].EffectiveAt
		u = &e
	}
	if t.deletedAt != nil && (u == nil || t.deletedAt.Before(*u)) {
		d := *t.deletedAt
		u = &d
	}
	return u
}

func (t *Timeline) owns(i int, at time.Time) bool {
	u := t.upper(i)
	return at.After(t.versions[i].EffectiveAt) && (u == nil || !at.After(*u))
}

func (t *Timeline) occurs(i int, d Date) bool {
	r := t.versions[i].Rule
	if d.Compare(r.StartDate) < 0 {
		return false
	}
	if r.Weekdays == 0 {
		return d == r.StartDate
	}
	return (r.EndDate == nil || d.Compare(*r.EndDate) <= 0) && r.Weekdays.Has(d.Weekday())
}

func (t *Timeline) instantOn(i int, d Date) time.Time {
	lt := t.versions[i].Rule.LocalTime
	return WallToInstant(d, lt.Hour, lt.Minute, 0, t.zones[i])
}

func (t *Timeline) occurrence(i int, at time.Time, d Date) (Occurrence, error) {
	v := t.versions[i].Version
	id, err := OccurrenceID(t.alarmID, v, at)
	if err != nil {
		return Occurrence{}, err
	}
	return Occurrence{ID: id, ScheduleVersion: v, PlannedAt: at, LocalDate: d}, nil
}

// scan visits version i's occurrences on dates from..until (inclusive) in date order. Two dates that land on one instant
// make one occurrence on the later date (SPEC.md 3.2 같은 순간), so an occurrence is handed over only once the next one is
// known to differ; visit returns false to stop.
func (t *Timeline) scan(i int, from, until Date, visit func(at time.Time, d Date) bool) {
	if !t.versions[i].Rule.Enabled {
		return
	}
	var pending *struct {
		at time.Time
		d  Date
	}
	for d := from; d.Compare(until) <= 0; d = d.AddDays(1) {
		if !t.occurs(i, d) {
			continue
		}
		at := t.instantOn(i, d)
		if !t.owns(i, at) {
			continue
		}
		if pending != nil && !pending.at.Equal(at) {
			if !visit(pending.at, pending.d) {
				return
			}
		}
		pending = &struct {
			at time.Time
			d  Date
		}{at, d}
	}
	if pending != nil {
		visit(pending.at, pending.d)
	}
}

// Dates whose wall reading can land on an instant: up to a day either way (a skipped date moves to the next).
const dateMargin = 2

// Plan is the occurrences with from ≤ plannedAt < until, ascending, across versions. The window must be 0..366 days.
func (t *Timeline) Plan(from, until time.Time) ([]Occurrence, error) {
	if from.After(until) {
		return nil, invalidf("plan window from %s is after until %s", FormatInstant(from), FormatInstant(until))
	}
	if until.Sub(from) > MaxPlanWindow {
		return nil, invalidf("plan window %s .. %s is longer than 366 days", FormatInstant(from), FormatInstant(until))
	}
	var out []Occurrence
	var err error
	for i := range t.versions {
		r := t.versions[i].Rule
		first := maxDate(r.StartDate, DateOf(from, t.zones[i]).AddDays(-dateMargin))
		last := DateOf(until, t.zones[i]).AddDays(dateMargin)
		t.scan(i, first, last, func(at time.Time, d Date) bool {
			if at.Before(from) || !at.Before(until) {
				return true
			}
			var o Occurrence
			if o, err = t.occurrence(i, at, d); err != nil {
				return false
			}
			out = append(out, o)
			return true
		})
		if err != nil {
			return nil, err
		}
	}
	sortByPlannedAt(out)
	return out, nil
}

// Next is the first count occurrences with plannedAt > after, ascending, across versions. count must be 0..100.
func (t *Timeline) Next(after time.Time, count int) ([]Occurrence, error) {
	if count < 0 || count > MaxNextCount {
		return nil, invalidf("next count %d is not 0..%d", count, MaxNextCount)
	}
	var out []Occurrence
	var err error
	for i := range t.versions {
		if len(out) >= count {
			break
		}
		if u := t.upper(i); u != nil && !u.After(after) {
			continue
		}
		r := t.versions[i].Rule
		start := after
		if t.versions[i].EffectiveAt.After(start) {
			start = t.versions[i].EffectiveAt
		}
		first := maxDate(r.StartDate, DateOf(start, t.zones[i]).AddDays(-dateMargin))
		last := Date{9999, time.December, 31}
		if r.Weekdays == 0 {
			last = r.StartDate
		} else if r.EndDate != nil {
			last = *r.EndDate
		}
		if u := t.upper(i); u != nil {
			last = minDate(last, DateOf(*u, t.zones[i]).AddDays(dateMargin))
		}
		t.scan(i, first, last, func(at time.Time, d Date) bool {
			if !at.After(after) {
				return true
			}
			var o Occurrence
			if o, err = t.occurrence(i, at, d); err != nil {
				return false
			}
			out = append(out, o)
			return len(out) < count
		})
		if err != nil {
			return nil, err
		}
	}
	sortByPlannedAt(out)
	return out, nil
}

// OccurrenceAt is the occurrence of version scheduleVersion planned at plannedAt, if the timeline makes it: how the server
// tells a real occurrence from a forged or outdated one (SPEC.md 3.2 검증).
func (t *Timeline) OccurrenceAt(scheduleVersion int64, plannedAt time.Time) (Occurrence, bool) {
	i := slices.IndexFunc(t.versions, func(v ScheduleVersion) bool { return v.Version == scheduleVersion })
	if i < 0 || !t.versions[i].Rule.Enabled || !t.owns(i, plannedAt) {
		return Occurrence{}, false
	}
	day := DateOf(plannedAt, t.zones[i])
	for k := 1; k >= -1; k-- { // the later date first, as two dates on one instant keep the later
		d := day.AddDays(k)
		if t.occurs(i, d) && t.instantOn(i, d).Equal(plannedAt) {
			o, err := t.occurrence(i, plannedAt, d)
			return o, err == nil
		}
	}
	return Occurrence{}, false
}

func sortByPlannedAt(os []Occurrence) {
	slices.SortStableFunc(os, func(a, b Occurrence) int { return a.PlannedAt.Compare(b.PlannedAt) })
}

func maxDate(a, b Date) Date {
	if a.Compare(b) >= 0 {
		return a
	}
	return b
}

func minDate(a, b Date) Date {
	if a.Compare(b) <= 0 {
		return a
	}
	return b
}
