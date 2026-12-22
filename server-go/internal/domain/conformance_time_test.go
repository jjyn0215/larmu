package domain_test

// Time and occurrences: wallTimeToUtc (SPEC.md 3.1), plan (3.2), occurrenceId (3.3), sha1 (3.4), stringEscaping (6.4).

import (
	"crypto/sha1"
	"encoding/hex"
	"fmt"
	"regexp"
	"strconv"
	"strings"
	"time"

	"larmu.app/server/internal/domain"
)

type judges = map[string]func(s *suite, sec *section, value any)

// instantText renders an instant for comparison with the standard library only (not the code under test).
func instantText(t time.Time) string { return t.UTC().Format(time.RFC3339Nano) }

func instantTextOrNull(t *time.Time) string {
	if t == nil {
		return "null"
	}
	return instantText(*t)
}

var wallDateTime = regexp.MustCompile(`^([0-9]{4})-([0-9]{2})-([0-9]{2})T([0-9]{2}):([0-9]{2})(?::([0-9]{2}))?$`)

// date reads YYYY-MM-DD (SPEC.md 2.2) with the standard library.
func (o *obj) date(k string) domain.Date {
	t, err := time.Parse("2006-01-02", o.str(k))
	if err != nil {
		o.bad(k, "a date YYYY-MM-DD")
	}
	return domain.Date{Year: t.Year(), Month: t.Month(), Day: t.Day()}
}

func (o *obj) dateOrNil(k string) *domain.Date {
	if o.isNull(k) {
		return nil
	}
	d := o.date(k)
	return &d
}

// wallClock reads HH:MM.
func (o *obj) wallClock(k string) domain.WallClock {
	t, err := time.Parse("15:04", o.str(k))
	if err != nil {
		o.bad(k, "a wall time HH:MM")
	}
	return domain.WallClock{Hour: t.Hour(), Minute: t.Minute()}
}

// weekdayNames reads MON..SUN names into the bitset, bit 0 = MON (SPEC.md 2.2), with this runner's own table.
func (o *obj) weekdayNames(k string) domain.WeekdaySet {
	var set domain.WeekdaySet
	for _, n := range o.strs(k) {
		i := strings.Index("MONTUEWEDTHUFRISATSUN", n)
		if len(n) != 3 || i < 0 || i%3 != 0 {
			o.bad(k, "weekday names MON..SUN")
		}
		set |= 1 << (i / 3)
	}
	return set
}

func init() {
	suiteJudges["wallTimeToUtc"] = suiteJudge{sections: judges{"cases": func(s *suite, sec *section, v any) {
		sec.each(v, func(it *item, o *obj) {
			m := wallDateTime.FindStringSubmatch(o.str("local"))
			if m == nil {
				o.bad("local", "YYYY-MM-DDTHH:MM[:SS]")
			}
			n := func(i int) int { x, _ := strconv.Atoi(m[i]); return x }
			loc, err := domain.LoadZone(useZone(o.str("zone")))
			if err != nil {
				it.failf("zone: %v", err)
				return
			}
			got := domain.WallToInstant(domain.Date{Year: n(1), Month: time.Month(n(2)), Day: n(3)}, n(4), n(5), n(6), loc)
			it.eq("utc", instantText(o.instant("utc")), instantText(got))
		})
	}}}

	suiteJudges["plan"] = suiteJudge{sections: judges{
		"cases": func(s *suite, sec *section, v any) {
			sec.each(v, func(it *item, c *obj) {
				tl := readTimeline(it, c)
				q := c.child(it, "query")
				var got []domain.Occurrence
				var err error
				switch kind := q.str("kind"); kind {
				case "plan":
					got, err = tl.Plan(q.instant("from"), q.instant("until"))
				case "next":
					got, err = tl.Next(q.instant("after"), q.i32("count"))
				default:
					panic(fixtureError{"unknown query kind " + kind})
				}
				var zones []string
				if c.has("display") {
					zones = c.strs("display")
				}
				expected := c.children(it, "expected")
				if err != nil {
					it.failf("query: %v", err)
					return
				}
				it.eq("count", len(expected), len(got))
				for i := 0; i < len(expected) && i < len(got); i++ {
					e, o := expected[i], got[i]
					want := fmt.Sprintf("%s v%d %s %s", e.str("id"), e.dec("scheduleVersion"), instantText(e.instant("plannedAt")), e.str("localDate"))
					it.eq(fmt.Sprintf("expected[%d]", i), want, fmt.Sprintf("%s v%d %s %s", o.ID, o.ScheduleVersion, instantText(o.PlannedAt), o.LocalDate))
					if zones != nil {
						d := e.child(it, "display")
						for _, z := range zones {
							text, err := domain.WallClockText(o.PlannedAt, useZone(z))
							if err != nil {
								it.failf("display %s: %v", z, err)
								continue
							}
							it.eq(fmt.Sprintf("expected[%d].display[%s]", i, z), d.str(z), text)
						}
					} else if e.has("display") {
						panic(fixtureError{"display without a display query"})
					}
					// SPEC.md 3.2 검증: the occurrence is found again by (version, plannedAt), and not under version + 1.
					again, ok := tl.OccurrenceAt(o.ScheduleVersion, o.PlannedAt)
					it.eq(fmt.Sprintf("expected[%d] found again", i), fmt.Sprintf("true %s v%d %s %s", o.ID, o.ScheduleVersion, instantText(o.PlannedAt), o.LocalDate),
						fmt.Sprintf("%t %s v%d %s %s", ok, again.ID, again.ScheduleVersion, instantText(again.PlannedAt), again.LocalDate))
					_, forged := tl.OccurrenceAt(o.ScheduleVersion+1, o.PlannedAt)
					it.eq(fmt.Sprintf("expected[%d] under version + 1", i), false, forged)
				}
			})
		},
		"invalidRules": func(s *suite, sec *section, v any) {
			sec.each(v, func(it *item, c *obj) {
				// The fixture's values are read first; building the timeline from them is what must be refused (SPEC.md 3.2).
				alarm, versions, deletedAt := c.str("alarmId"), readVersions(it, c), c.instantOrNil("deletedAt")
				it.refusesInput("timeline", func() error { _, err := domain.NewTimeline(alarm, versions, deletedAt); return err })
			})
		},
		"invalid": func(s *suite, sec *section, v any) {
			sec.each(v, func(it *item, c *obj) {
				// The inputs are read first: a value this runner cannot read is the fixture's error, not the refusal.
				tl := readTimeline(it, c)
				q := c.child(it, "query")
				switch kind := q.str("kind"); kind {
				case "plan":
					from, until := q.instant("from"), q.instant("until")
					it.refusesInput("plan", func() error { _, err := tl.Plan(from, until); return err })
				case "next":
					after, count := q.instant("after"), q.i32("count")
					it.refusesInput("next", func() error { _, err := tl.Next(after, count); return err })
				default:
					panic(fixtureError{"unknown query kind " + kind})
				}
			})
		},
	}}

	suiteJudges["occurrenceId"] = suiteJudge{sections: judges{
		"namespace":       namespaceJudge(domain.OccurrenceNamespace),
		"effectNamespace": namespaceJudge(domain.EffectNamespace),
		"rfcExamples": func(s *suite, sec *section, v any) {
			sec.each(v, func(it *item, o *obj) {
				got, err := domain.UUIDv5(o.str("namespace"), o.str("name"))
				it.eq("uuid", o.str("uuid"), fmt.Sprint(got, errText(err)))
			})
		},
		"cases": func(s *suite, sec *section, v any) {
			sec.each(v, func(it *item, o *obj) {
				alarm, version, planned := o.str("alarmId"), o.dec("scheduleVersion"), o.instant("plannedAt")
				name, err := domain.OccurrenceName(alarm, version, planned)
				it.eq("name", o.str("name"), fmt.Sprint(name, errText(err)))
				it.eq("nameHex", o.str("nameHex"), hex.EncodeToString([]byte(name)))
				id, err := domain.OccurrenceID(alarm, version, planned)
				it.eq("id", o.str("id"), fmt.Sprint(id, errText(err)))
			})
		},
		"invalid": func(s *suite, sec *section, v any) {
			sec.each(v, func(it *item, o *obj) {
				alarm, version, planned := o.str("alarmId"), o.dec("scheduleVersion"), o.instant("plannedAt")
				it.refusesInput("occurrence ID", func() error { _, err := domain.OccurrenceID(alarm, version, planned); return err })
			})
		},
		"effects": func(s *suite, sec *section, v any) {
			sec.each(v, func(it *item, o *obj) {
				id, err := domain.EffectID(o.str("originActionId"), o.str("targetUserId"), domain.ActionType(o.enum("type", "DISMISS", "SNOOZE")))
				it.eq("id", o.str("id"), fmt.Sprint(id, errText(err)))
			})
		},
	}}

	suiteJudges["sha1"] = suiteJudge{sections: judges{"cases": func(s *suite, sec *section, v any) {
		sec.each(v, func(it *item, o *obj) {
			var data []byte
			if o.has("utf8") {
				data = []byte(o.str("utf8"))
			} else {
				data = []byte(strings.Repeat(o.str("repeat"), o.i32("times")))
			}
			sum := sha1.Sum(data) // the SHA-1 UUIDv5 is built on (crypto/sha1)
			it.eq("sha1", o.str("sha1"), hex.EncodeToString(sum[:]))
		})
	}}}

	suiteJudges["stringEscaping"] = suiteJudge{params: func(s *suite, it *item) {
		it.eq("value", `$name ${template} """ \ 한글`+"\n", s.root.str("value"))
	}}
}

func errText(err error) string {
	if err == nil {
		return ""
	}
	return " (" + err.Error() + ")"
}

func namespaceJudge(constant string) func(s *suite, sec *section, v any) {
	return func(s *suite, sec *section, v any) {
		sec.item(sec.name, func(it *item) {
			o := sec.top(v)
			got, err := domain.UUIDv5(o.str("base"), o.str("name"))
			it.eq("uuid5(base, name)", o.str("uuid"), fmt.Sprint(got, errText(err)))
			it.eq("the implementation's constant", o.str("uuid"), constant)
		})
	}
}

// readVersions reads a plan case's versions (SPEC.md 3.2 inputs).
func readVersions(it *item, c *obj) []domain.ScheduleVersion {
	var versions []domain.ScheduleVersion
	for _, v := range c.children(it, "versions") {
		versions = append(versions, domain.ScheduleVersion{
			Version:     v.dec("version"),
			EffectiveAt: v.instant("effectiveAt"),
			Rule: domain.ScheduleRule{
				LocalTime: v.wallClock("localTime"), Weekdays: v.weekdayNames("weekdays"), Zone: useZone(v.str("zoneId")),
				StartDate: v.date("startDate"), EndDate: v.dateOrNil("endDate"), Enabled: v.boolean("enabled"),
			},
		})
	}
	return versions
}

// readTimeline builds a plan case's timeline.
func readTimeline(it *item, c *obj) *domain.Timeline {
	versions := readVersions(it, c)
	tl, err := domain.NewTimeline(c.str("alarmId"), versions, c.instantOrNil("deletedAt"))
	if err != nil {
		panic(fixtureError{"the domain refused the timeline: " + err.Error()})
	}
	return tl
}
