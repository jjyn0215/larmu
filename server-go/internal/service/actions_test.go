package service

import (
	"testing"
	"time"

	"github.com/google/uuid"

	"larmu.app/server/internal/domain"
)

// javaUUIDCompare is java.util.UUID.compareTo: each half as a signed long (JDK 17: the UUID with the high bit set is the
// smaller, in either half), the order Actions.kt locks the members' gates in.
func TestJavaUUIDCompare(t *testing.T) {
	high := uuid.MustParse("80000000-0000-4000-8000-000000000000")
	zero := uuid.MustParse("00000000-0000-4000-8000-000000000000")
	low := uuid.MustParse("00000000-0000-4000-0000-000000000001")
	for _, c := range []struct {
		a, b uuid.UUID
		want int
	}{{high, zero, -1}, {zero, high, 1}, {zero, zero, 0}, {low, zero, 1}, {zero, low, -1}} {
		if got := javaUUIDCompare(c.a, c.b); got != c.want {
			t.Errorf("compare(%s, %s) = %d, want %d", c.a, c.b, got, c.want)
		}
	}
}

// startOfDay is java.time LocalDate.atStartOfDay (kotlinx atStartOfDayIn): midnight, or the end of the gap that holds it
// (JDK 17: America/Santiago's 2022-09-11 starts at 01:00 -03, 04:00Z).
func TestStartOfDay(t *testing.T) {
	for _, c := range []struct {
		zone, date, want string
	}{
		{"Asia/Seoul", "2026-12-23", "2026-12-22T15:00:00Z"},
		{"America/Santiago", "2022-09-11", "2022-09-11T04:00:00Z"},
		{"America/Santiago", "2022-09-12", "2022-09-12T03:00:00Z"},
		{"America/New_York", "2026-03-08", "2026-03-08T05:00:00Z"},
	} {
		loc, err := domain.LoadZone(c.zone)
		if err != nil {
			t.Fatal(err)
		}
		d, err := domain.ParseDate(c.date)
		if err != nil {
			t.Fatal(err)
		}
		if got := startOfDay(d, loc).Format(time.RFC3339); got != c.want {
			t.Errorf("%s in %s starts at %s, want %s", c.date, c.zone, got, c.want)
		}
	}
}

// offsetPage and pageOf are Alarms.kt's offset pages: drop(cursor).take(limit), and a next cursor while more follow.
func TestOffsetPage(t *testing.T) {
	all := []int{1, 2, 3, 4, 5}
	for _, c := range []struct {
		cursor, limit int
		want          []int
		next          string
	}{{0, 2, []int{1, 2}, "2"}, {2, 2, []int{3, 4}, "4"}, {4, 2, []int{5}, ""}, {3, 2, []int{4, 5}, ""}, {5, 2, nil, ""}, {9, 2, nil, ""}} {
		got := pageOf(all, c.cursor, c.limit)
		next := ""
		if p := offsetPage(len(all), c.cursor, c.limit); p != nil {
			next = *p
		}
		if len(got) != len(c.want) || next != c.next {
			t.Errorf("page(%d, %d) = %v next %q, want %v next %q", c.cursor, c.limit, got, next, c.want, c.next)
			continue
		}
		for i := range got {
			if got[i] != c.want[i] {
				t.Errorf("page(%d, %d) = %v, want %v", c.cursor, c.limit, got, c.want)
			}
		}
	}
}
