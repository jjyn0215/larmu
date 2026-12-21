package domain_test

// Sync and server behaviour: revision (SPEC.md 5.1), succession (5.8), sound (6.1).

import (
	"fmt"
	"time"

	"larmu.app/server/internal/domain"
)

func init() {
	suiteJudges["revision"] = suiteJudge{sections: judges{
		"guard": func(s *suite, sec *section, v any) {
			sec.each(v, func(it *item, o *obj) {
				it.eq("guard", o.str("expect"), string(domain.GuardRevision(o.decOrNil("current"), o.dec("incoming"))))
			})
		},
		"epochs": func(s *suite, sec *section, v any) {
			sec.each(v, func(it *item, o *obj) {
				it.eq("epoch", o.str("expect"), string(domain.CheckEpoch(o.decOrNil("current"), o.decOrNil("incoming"))))
			})
		},
		"prune": func(s *suite, sec *section, v any) {
			sec.items(v, "cases", func(it *item, top, c *obj) {
				var versions []domain.VersionBound
				for _, x := range top.children(it, "versions") {
					versions = append(versions, domain.VersionBound{Version: x.dec("scheduleVersion"), EffectiveAt: x.instant("effectiveAt")})
				}
				var deletedAt *time.Time
				if top.has("deletedAt") {
					deletedAt = top.instantOrNil("deletedAt")
				}
				it.eq("retained", fmt.Sprint(c.decs("expect")), fmt.Sprint(domain.RetainedVersions(versions, deletedAt, c.instant("retainAfter"))))
			})
		},
		"edits": func(s *suite, sec *section, v any) {
			// A personal alarm whose rule is localTime every day in Asia/Seoul from 2026-10-01 (SPEC.md 5.1 edits).
			rule := func(o *obj) domain.ScheduleRule {
				return domain.ScheduleRule{LocalTime: o.wallClock("localTime"), Weekdays: domain.EveryDay, Zone: useZone("Asia/Seoul"),
					StartDate: domain.Date{Year: 2026, Month: time.October, Day: 1}, Enabled: true}
			}
			var current domain.Alarm
			started := false
			sec.items(v, "steps", func(it *item, top, step *obj) {
				if !started {
					st := top.child(it, "start")
					current = domain.Alarm{ID: s.root.str("alarm"), Revision: st.dec("revision"), Title: st.str("title"),
						Schedule: domain.ScheduleVersion{Version: st.dec("scheduleVersion"), EffectiveAt: st.instant("effectiveAt"), Rule: rule(st)}}
					started = true
				}
				// The inputs are read first: a value this runner cannot read is the fixture's error, not a refusal.
				base, at := step.dec("baseRevision"), step.instant("acceptedAt")
				var apply func() (domain.EditResult, error)
				op := step.str("op")
				switch op {
				case "edit":
					title, r := step.str("title"), rule(step)
					apply = func() (domain.EditResult, error) { return domain.EditAlarm(current, base, title, r, at) }
				case "delete":
					apply = func() (domain.EditResult, error) { return domain.DeleteAlarm(current, base, at), nil }
				default:
					panic(fixtureError{"unknown op " + op})
				}
				expect := step.str("expect")
				if expect == "ERROR" { // SPEC.md 5.1: a title outside 1..80 code points is refused and nothing changes
					it.refusesInput(op, func() error { _, err := apply(); return err })
					return
				}
				res, err := apply()
				if err != nil {
					it.failf("%s 기대 <%s> 실제 <%v>", op, expect, err)
					return
				}
				it.eq("result", expect, string(res.Outcome))
				switch expect {
				case "ACCEPTED":
					current = res.Alarm
					it.eq("revision", step.dec("revision"), current.Revision)
					it.eq("scheduleVersion", step.dec("scheduleVersion"), current.Schedule.Version)
					if op == "edit" {
						it.eq("title", step.str("title"), current.Title)
						it.eq("effectiveAt", instantText(step.instant("effectiveAt")), instantText(current.Schedule.EffectiveAt))
						it.eq("newScheduleVersion", step.boolean("newScheduleVersion"), res.NewScheduleVersion)
					} else {
						it.eq("deletedAt", instantText(step.instant("deletedAt")), instantTextOrNull(current.DeletedAt))
					}
				case "CONFLICT":
					it.eq("currentRevision", step.dec("currentRevision"), res.CurrentRevision)
				case "GONE":
				default:
					panic(fixtureError{"unknown expect " + expect})
				}
			})
		},
		"receipts": func(s *suite, sec *section, v any) {
			sec.each(v, func(it *item, o *obj) {
				var existing *domain.Receipt
				if !o.isNull("existing") {
					e := o.child(it, "existing")
					existing = &domain.Receipt{Key: e.str("key"), RequestHash: e.str("requestHash"), Result: e.str("result")}
				}
				d := domain.DecideReceipt(existing, o.str("requestHash"))
				it.eq("decision", o.str("expect"), string(d.Kind))
				if d.Kind == domain.ReceiptReplay || o.has("result") {
					it.eq("result", o.str("result"), d.Result)
				}
			})
		},
	}}

	suiteJudges["succession"] = suiteJudge{
		params: func(s *suite, it *item) {
			it.eq("inactiveAfterDays", domain.DefaultSuccessionInactiveDays, s.root.i32("inactiveAfterDays"))
		},
		sections: judges{"cases": func(s *suite, sec *section, v any) {
			sec.each(v, func(it *item, c *obj) {
				var candidates []domain.SuccessionCandidate
				for _, x := range c.children(it, "candidates") {
					candidates = append(candidates, domain.SuccessionCandidate{
						UserID: x.str("userId"), Role: domain.GroupRole(x.enum("role", "ADMIN", "MEMBER")), JoinedAt: x.instant("joinedAt"),
						LastActiveAt: x.instantOrNil("lastActiveAt"), Leaving: x.optBool("leaving", false),
					})
				}
				inactive := time.Duration(domain.DefaultSuccessionInactiveDays) * 24 * time.Hour
				heir, ok := domain.SuccessionHeir(s.root.instant("now"), inactive, candidates)
				got := "null"
				if ok {
					got = heir
				}
				want := "null"
				if w := c.strOrNil("expected"); w != nil {
					want = *w
				}
				it.eq("heir", want, got)
			})
		}},
	}

	suiteJudges["sound"] = suiteJudge{sections: judges{
		"constants": func(s *suite, sec *section, v any) {
			sec.item("constants", func(it *item) {
				o := sec.top(v)
				it.eq("default", o.str("default"), domain.SoundDefault)
				it.eq("fallback", o.str("fallback"), domain.SoundFallback)
				it.eq("systemDefault", o.str("systemDefault"), domain.SoundSystemDefault)
				it.eq("bundled", fmt.Sprint(o.strs("bundled")), fmt.Sprint(domain.BundledSounds()))
			})
		},
		"ids": func(s *suite, sec *section, v any) {
			sec.each(v, func(it *item, o *obj) {
				id := o.str("id")
				it.eq("known", o.boolean("known"), domain.KnownSound(id))
				it.eq("wellFormed", o.boolean("wellFormed"), domain.WellFormedSoundID(id))
			})
		},
	}}
}
