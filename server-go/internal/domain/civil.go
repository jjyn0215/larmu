package domain

import (
	"fmt"
	"regexp"
	"strconv"
	"time"
)

// Date is a calendar date without a zone (SPEC.md 2.2 날짜).
type Date struct {
	Year  int
	Month time.Month
	Day   int
}

var dateShape = regexp.MustCompile(`^([0-9]{4})-([0-9]{2})-([0-9]{2})$`)

// ParseDate reads YYYY-MM-DD and refuses a day the calendar does not have.
func ParseDate(s string) (Date, error) {
	m := dateShape.FindStringSubmatch(s)
	if m == nil {
		return Date{}, invalidf("date %q is not YYYY-MM-DD", s)
	}
	y, _ := strconv.Atoi(m[1])
	mo, _ := strconv.Atoi(m[2])
	d, _ := strconv.Atoi(m[3])
	if y < 1 || mo < 1 || mo > 12 || d < 1 || d > daysIn(y, time.Month(mo)) {
		return Date{}, invalidf("date %q does not exist", s)
	}
	return Date{y, time.Month(mo), d}, nil
}

func daysIn(year int, month time.Month) int {
	return time.Date(year, month+1, 0, 0, 0, 0, 0, time.UTC).Day()
}

// DateOf is the date of t on the wall clock of loc.
func DateOf(t time.Time, loc *time.Location) Date {
	y, m, d := t.In(loc).Date()
	return Date{y, m, d}
}

func (d Date) String() string { return fmt.Sprintf("%04d-%02d-%02d", d.Year, d.Month, d.Day) }

func (d Date) midnightUTC() time.Time { return time.Date(d.Year, d.Month, d.Day, 0, 0, 0, 0, time.UTC) }

// AddDays moves the date by n calendar days.
func (d Date) AddDays(n int) Date {
	y, m, day := d.midnightUTC().AddDate(0, 0, n).Date()
	return Date{y, m, day}
}

// Weekday is the day of the week of the date.
func (d Date) Weekday() time.Weekday { return d.midnightUTC().Weekday() }

// Compare is -1, 0 or +1 as d is before, the same as or after o.
func (d Date) Compare(o Date) int { return d.midnightUTC().Compare(o.midnightUTC()) }

// WallClock is a whole-minute wall time, HH:MM from 00:00 to 23:59 (SPEC.md 2.2 벽시계 시각).
type WallClock struct {
	Hour, Minute int
}

var wallClockShape = regexp.MustCompile(`^([0-9]{2}):([0-9]{2})$`)

// ParseWallClock reads HH:MM.
func ParseWallClock(s string) (WallClock, error) {
	m := wallClockShape.FindStringSubmatch(s)
	if m == nil {
		return WallClock{}, invalidf("wall time %q is not HH:MM", s)
	}
	h, _ := strconv.Atoi(m[1])
	mi, _ := strconv.Atoi(m[2])
	if h > 23 || mi > 59 {
		return WallClock{}, invalidf("wall time %q is not 00:00..23:59", s)
	}
	return WallClock{h, mi}, nil
}

func (w WallClock) String() string { return fmt.Sprintf("%02d:%02d", w.Hour, w.Minute) }

// WeekdaySet is a set of days of the week as bits, bit 0 = Monday … bit 6 = Sunday; 0 is a one-time rule and 127 every
// day (SPEC.md 2.2 요일, the wire's bitset).
type WeekdaySet uint8

// EveryDay is the set of all seven days.
const EveryDay WeekdaySet = 0x7F

var weekdayNames = [7]string{"MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN"}

// WeekdaySetOf builds a set from day names MON … SUN; an empty list is a one-time rule. A name twice is refused.
func WeekdaySetOf(names []string) (WeekdaySet, error) {
	var set WeekdaySet
	for _, n := range names {
		bit := -1
		for i, w := range weekdayNames {
			if n == w {
				bit = i
			}
		}
		if bit < 0 {
			return 0, invalidf("weekday %q is not MON..SUN", n)
		}
		if set&(1<<bit) != 0 {
			return 0, invalidf("weekday %q is listed twice", n)
		}
		set |= 1 << bit
	}
	return set, nil
}

// Has reports whether the set holds the day.
func (s WeekdaySet) Has(d time.Weekday) bool {
	return s&(1<<((int(d)+6)%7)) != 0 // time.Sunday is 0, bit 6 here
}
