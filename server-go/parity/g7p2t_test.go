//go:build parity

package parity

import (
	"fmt"
	"sort"
	"strings"
	"time"

	"larmu.app/server/internal/domain"
)

// g7Part2Time is G7 stage 2's gap scenarios on plans over time (DST, the ring bounds) and the reapply's periods
// (parity/coverage.md).
var g7Part2Time = []scenario{
	{name: "plan-dst", cross: true, run: planDSTScenario},
	{name: "ring-bounds/imports", cross: true, run: ringBoundsImportsScenario},
	{name: "ring-bounds/members", cross: true, run: ringBoundsMembersScenario},
	{name: "ops-reapply-periods", cross: true, run: opsReapplyPeriodsScenario},
}

var g7p2tRefusals = map[string]string{
	"a ring plan of seven days and a millisecond": "PLAN_WINDOW_TOO_LARGE",
	"a ring plan backwards":                       "PLAN_WINDOW_TOO_LARGE",
	"a ring plan from yesterday":                  "INVALID_FROM",
	"a ring plan in Mars/Base":                    "INVALID_REQUEST",
	"a ring plan without a session":               "UNAUTHENTICATED",
}

func init() {
	for label, code := range g7p2tRefusals {
		if old, ok := g7Refusals[label]; ok && old != code {
			panic(fmt.Sprintf("refusal %q has the codes %s and %s", label, old, code))
		}
		g7Refusals[label] = code
	}
}

// planItem is what the scenarios read of a plan or ring plan item.
type planItem struct {
	OccurrenceID     string `json:"occurrenceId"`
	AlarmID          string `json:"alarmId"`
	Title            string `json:"title"`
	PlannedAt        string `json:"plannedAt"`
	AlarmLocalDate   string `json:"alarmLocalDate"`
	DisplayLocalDate string `json:"displayLocalDate"`
	LocalLabel       string `json:"localLabel"`
	LateRingUntil    string `json:"lateRingUntil"`
	OwnState         string `json:"ownState"`
	Sound            string `json:"sound"`
}

func itemsOf(s *S, r Resp, label string) ([]planItem, bool) {
	s.t.Helper()
	var out struct {
		Items     []planItem `json:"items"`
		Truncated bool       `json:"truncated"`
	}
	decodeInto(s, r, label, &out)
	return out.Items, out.Truncated
}

// titled is a plan's instants of the alarm titled title, "t t …".
func titled(items []planItem, title string) string {
	var out []string
	for _, it := range items {
		if it.Title == title {
			out = append(out, it.PlannedAt)
		}
	}
	return strings.Join(out, " ")
}

// ringItem is the ring plan item of an occurrence ("" when the plan has none) as "lateRingUntil ownState sound".
func ringItem(s *S, r Resp, label, occurrence string) string {
	s.t.Helper()
	items, _ := itemsOf(s, r, label)
	for _, it := range items {
		if it.OccurrenceID == occurrence {
			return it.LateRingUntil + " " + it.OwnState + " " + it.Sound
		}
	}
	return ""
}

// hasItem is whether a ring plan holds the occurrence.
func hasItem(s *S, r Resp, label, occurrence string) string {
	s.t.Helper()
	return fmt.Sprint(ringItem(s, r, label, occurrence) != "")
}

// listed is a member of one alarm in a list answer (GET /alarms, GET /sync/snapshot), "<none>" when absent.
func listed(s *S, r Resp, label, alarm, path string) string {
	s.t.Helper()
	var out struct {
		Alarms []map[string]any `json:"alarms"`
	}
	if !decodeInto(s, r, label, &out) {
		return ""
	}
	for _, a := range out.Alarms {
		if walk(a, "definition.alarmId") == alarm {
			if v := walk(a, path); v != "-" {
				return v
			}
			return "<none>"
		}
	}
	return "<absent>"
}

// planDSTScenario (S1bTest g11PlanFollowsDstTransitionsInAlarmZone; S1cTest ringPlanWindowFollowsDstAndBounds): in
// America/New_York a 02:30 that the spring transition skips is planned at the instant 03:30 EDT is (the gap's length
// later), a 01:30 the fall transition repeats at its first (EDT) instant, one occurrence a local day labelled with the
// alarm zone's date, the plan in instant order; the ring plan's window follows the transition, at most seven days, never
// backwards. All instants by hand.
func planDSTScenario(s *S) {
	s.Do("enroll in New York", 200, post("/account/enroll", zoneEnrollBody("dev:alice", "America/New_York")))
	a := bearer(s.Do("sign in", 201, post("/devices", deviceBody("dev:alice", "inst-alice-01", "ANDROID", `,"alarmEnabled":true`))).Field("session.sessionToken"))
	alarm := func(local, title, k string) {
		s.t.Helper()
		s.Do("alice creates "+title, 201, post("/alarms", personal(title, rule(local, 127, "America/New_York", "2026-12-22", "")), a, key(k)))
	}
	s.Advance(time.Second)
	alarm("07:00", "Seven", "dst-key-0001")
	alarm("01:30", "Early", "dst-key-0002")
	alarm("02:30", "Gap", "dst-key-0003")
	s.Switch()

	spring := s.Do("the plan over the spring transition", 200, get("/plan?from=2027-03-11T00:00:00Z&to=2027-03-18T00:00:00Z", a))
	s.wantField("the plan's zone", spring, "displayZoneId", "America/New_York")
	items, _ := itemsOf(s, spring, "the spring plan")
	s.assert("Gap in spring", titled(items, "Gap"), "2027-03-11T07:30:00Z 2027-03-12T07:30:00Z 2027-03-13T07:30:00Z 2027-03-14T07:30:00Z "+
		"2027-03-15T06:30:00Z 2027-03-16T06:30:00Z 2027-03-17T06:30:00Z")
	s.assert("Seven in spring", titled(items, "Seven"), "2027-03-11T12:00:00Z 2027-03-12T12:00:00Z 2027-03-13T12:00:00Z 2027-03-14T11:00:00Z "+
		"2027-03-15T11:00:00Z 2027-03-16T11:00:00Z 2027-03-17T11:00:00Z")
	s.assert("Early in spring", titled(items, "Early"), "2027-03-11T06:30:00Z 2027-03-12T06:30:00Z 2027-03-13T06:30:00Z 2027-03-14T06:30:00Z "+
		"2027-03-15T05:30:00Z 2027-03-16T05:30:00Z 2027-03-17T05:30:00Z")
	for _, it := range items {
		if it.Title == "Gap" && it.PlannedAt == "2027-03-14T07:30:00Z" {
			s.assert("the skipped 02:30's date", it.AlarmLocalDate, "2027-03-14")
		}
	}
	sorted := sort.SliceIsSorted(items, func(i, j int) bool {
		if items[i].PlannedAt != items[j].PlannedAt {
			return items[i].PlannedAt < items[j].PlannedAt
		}
		return items[i].AlarmID < items[j].AlarmID
	})
	s.assert("the spring plan in instant order", fmt.Sprint(sorted), "true")

	fall := s.Do("the plan over the fall transition", 200, get("/plan?from=2027-11-04T00:00:00Z&to=2027-11-10T00:00:00Z", a))
	items, _ = itemsOf(s, fall, "the fall plan")
	s.assert("Seven in fall", titled(items, "Seven"), "2027-11-04T11:00:00Z 2027-11-05T11:00:00Z 2027-11-06T11:00:00Z 2027-11-07T12:00:00Z "+
		"2027-11-08T12:00:00Z 2027-11-09T12:00:00Z")
	s.assert("Early in fall", titled(items, "Early"), "2027-11-04T05:30:00Z 2027-11-05T05:30:00Z 2027-11-06T05:30:00Z 2027-11-07T05:30:00Z "+
		"2027-11-08T06:30:00Z 2027-11-09T06:30:00Z")
	s.assert("Gap in fall", titled(items, "Gap"), "2027-11-04T06:30:00Z 2027-11-05T06:30:00Z 2027-11-06T06:30:00Z 2027-11-07T07:30:00Z "+
		"2027-11-08T07:30:00Z 2027-11-09T07:30:00Z")
	var dates []string
	labelled := true
	for _, it := range items {
		if it.Title == "Early" {
			dates = append(dates, it.AlarmLocalDate+"/"+it.DisplayLocalDate)
		}
		labelled = labelled && strings.TrimSpace(it.LocalLabel) != ""
	}
	s.assert("Early's dates", strings.Join(dates, " "), "2027-11-04/2027-11-04 2027-11-05/2027-11-05 2027-11-06/2027-11-06 2027-11-07/2027-11-07 "+
		"2027-11-08/2027-11-08 2027-11-09/2027-11-09")
	s.assert("every item labelled", fmt.Sprint(labelled), "true")

	// The ring plan, from a browser, the day before the fall transition.
	at(s, "2027-11-06T10:00:00Z")
	b := signUp(s, "bob", "Bob")
	s.Do("bob creates NY", 201, post("/alarms", personal("NY", rule("07:00", 127, "America/New_York", "2027-11-05", "")), b.auth, key("dst-key-0004")))
	w := browser(s, "bob's browser", "dev:bob")
	s.Do("bob's browser rings", 200, put("/devices/"+w.device+"/ringer", ringer(true), w.unsafe("dst-key-0005")...))
	rp := s.Do("the ring plan over the transition", 200, get("/ring-plan?from=2027-11-06T00:00:00Z&to=2027-11-09T00:00:00Z&displayZoneId=America/New_York"+
		"&formatLocale=en-US&hourCycle=H12&uiLanguage=en", cookie(w.cookie)))
	items, _ = itemsOf(s, rp, "the ring plan over the transition")
	s.assert("NY over the transition", titled(items, "NY"), "2027-11-06T11:00:00Z 2027-11-07T12:00:00Z 2027-11-08T12:00:00Z")
	seven := true
	for _, it := range items {
		seven = seven && (strings.Contains(it.LocalLabel, "7:00\u202fAM") || strings.Contains(it.LocalLabel, "7:00 AM"))
	}
	s.assert("7:00 AM labels", fmt.Sprint(seven), "true")
	s.Do("a ring plan of seven days", 200, get("/ring-plan?from=2027-11-06T00:00:00Z&to=2027-11-13T00:00:00Z", cookie(w.cookie)))
	s.expectCode("a ring plan of seven days and a millisecond", 400, get("/ring-plan?from=2027-11-06T00:00:00Z&to=2027-11-13T00:00:00.001Z", cookie(w.cookie)))
	s.expectCode("a ring plan backwards", 400, get("/ring-plan?from=2027-11-07T00:00:00Z&to=2027-11-06T00:00:00Z", cookie(w.cookie)))
	s.expectCode("a ring plan from yesterday", 400, get("/ring-plan?from=yesterday", cookie(w.cookie)))
	s.expectCode("a ring plan in Mars/Base", 400, get("/ring-plan?displayZoneId=Mars/Base", cookie(w.cookie)))
	s.expectCode("a ring plan without a session", 401, get("/ring-plan"))
}

// The imported alarms' local IDs (kept as their IDs): below any random one, so that a ring plan's items at one instant,
// in alarm ID order, come in the same order on every run.
const (
	localOne   = "00000000-0000-4000-9000-000000000001"
	localTwo   = "00000000-0000-4000-9000-000000000002"
	localThree = "00000000-0000-4000-9000-000000000003"
)

// ringBoundsImportsScenario (S1d9Test anOccurrencePlannedBeforeTheImportIsNotTheAccountsToRing,
// anOccurrenceADeviceReportedStaysWhatItReported, anImportBeforeThePlannedTimeRingsAsAlways, aCreatedAlarmSendsNoBound,
// aBrowserThatStartsRingingAfterThePlannedTimeDoesNotRingIt, aRegisteredTabThatSleptStillRingsLate,
// turningRingingOffAndOnStartsFromThen, anEditAfterTheImportKeepsTheBound, leftOutOccurrencesTakeNoPlaceInTheCap), a
// morning each: an alarm owns the occurrences planned after it came to the server (an import's ringableFrom, which every
// read and the import's own log echo carry; a created alarm sends none), and a browser those after its ringing was
// registered (asking again keeps the registration, off and on starts anew); an earlier one rings only where something
// recorded it; an edit keeps the bound; left-out occurrences take no place in the ring plan's cap.
func ringBoundsImportsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	created := s.Do("alice creates Mine", 201, post("/alarms", personal("Mine", daily), a.auth, key("bounds-key-0001")))
	mine := created.Field("definition.alarmId")
	s.assert("a created alarm sends no bound", fmt.Sprint(strings.Contains(created.Body, "ringableFrom")), "false")
	importOne := func(label, local, importID, k string) string {
		s.t.Helper()
		r := s.Do(label, 200, post("/imports", importBody(importID, importItem(local, "Local", "1", "2026-12-01T00:00:00Z", daily, "")), a.auth, key(k)))
		if !strings.Contains(r.Body, `"alarmId":"`+local+`"`) {
			s.t.Errorf("%s/%s %s: %s", s.mode, s.current().name, label, r.Body)
		}
		return s.Now().Format(time.RFC3339)
	}
	ringPlan := func(label string, auth [2]string) Resp {
		s.t.Helper()
		return s.Do(label, 200, get("/ring-plan", auth))
	}

	// Morning 1: imported 49 s after 07:30; the browser rings from then.
	d1 := morning(1)
	at(s, past(d1, 49*time.Second))
	imported := importOne("alice imports Local after 07:30", localOne, "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeee1", "bounds-key-0002")
	s.state("the import's echo carries the bound", `SELECT (payload LIKE '%"ringableFrom":"' || $1 || '"%')::text FROM sync_events
		WHERE type = 'ALARM_UPSERT' ORDER BY event_seq DESC LIMIT 1`, "true", imported)
	w := browser(s, "alice's browser", "dev:alice")
	s.Do("alice's browser rings", 200, put("/devices/"+w.device+"/ringer", ringer(true), w.unsafe("bounds-key-0003")...))
	s.Switch()
	at(s, past(d1, 6*time.Minute+49*time.Second))
	plan := ringPlan("the browser's ring plan, 6 minutes on", cookie(w.cookie))
	s.assert("the 07:30 before the import", hasItem(s, plan, "plan", occ(s, localOne, d1)), "false")
	s.assert("the next day's", hasItem(s, plan, "plan", occ(s, localOne, morning(2))), "true")
	s.assert("Mine's 07:30 before the browser rang", hasItem(s, plan, "plan", occ(s, mine, d1)), "false")
	s.assert("the phone's plan is not bounded by a browser", hasItem(s, ringPlan("the phone's ring plan", a.auth), "plan", occ(s, mine, d1)), "true")
	s.Advance(20 * time.Minute)
	s.assert("past the late window", hasItem(s, ringPlan("the browser's ring plan, 26 minutes on", cookie(w.cookie)), "plan", occ(s, localOne, d1)), "false")
	snapshot := s.Do("alice's snapshot", 200, get("/sync/snapshot", a.auth))
	s.assert("the snapshot's bound", listed(s, snapshot, "snapshot", localOne, "definition.ringableFrom"), imported)
	s.assert("a created alarm's bound in the snapshot", listed(s, snapshot, "snapshot", mine, "definition.ringableFrom"), "<none>")
	s.assert("the list's bound", listed(s, s.Do("alice's alarms", 200, get("/alarms", a.auth)), "list", localOne, "definition.ringableFrom"), imported)
	s.wantField("the browser's read", s.Do("the browser reads Local", 200, get("/alarms/"+localOne, cookie(w.cookie))), "definition.ringableFrom", imported)
	s.assert("the planner keeps it", fmt.Sprint(strings.Contains(s.Do("Local's plan", 200, get("/alarms/"+localOne+"/plan?from=2026-12-22T00:00:00Z&to=2026-12-24T00:00:00Z",
		a.auth)).Body, occ(s, localOne, d1))), "true")
	// The phone was still ringing it at the sign-in and snoozed it after: the server knows, so the browser follows.
	now := s.Now().Format(time.RFC3339)
	s.Do("the phone snoozes the 07:30", 200, post("/occurrences/"+occ(s, localOne, d1)+"/actions", action(aid(1), "SNOOZE", self, "0", now, past(now, 5*time.Minute)),
		a.auth, key("bounds-key-0004")))
	s.assert("a recorded occurrence", strings.Fields(ringItem(s, ringPlan("the browser's ring plan after the snooze", cookie(w.cookie)), "plan",
		occ(s, localOne, d1)) + " -")[1], "SNOOZED")

	// Morning 2: imported a minute before; the browser asks to ring again, keeping its registration.
	d2 := morning(2)
	at(s, past(d2, -time.Minute))
	before := importOne("alice imports Local 2 before 07:30", localTwo, "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeee2", "bounds-key-0005")
	at(s, past(d2, 6*time.Minute))
	s.Do("the browser asks to ring again", 200, put("/devices/"+w.device+"/ringer", ringer(true), w.unsafe("bounds-key-0006")...))
	plan = ringPlan("the browser's ring plan, morning 2", cookie(w.cookie))
	late := past(d2, 10*time.Minute)
	s.assert("Local 2 rings late", strings.Fields(ringItem(s, plan, "plan", occ(s, localTwo, d2)) + " -")[0], late)
	s.assert("Mine rings late", strings.Fields(ringItem(s, plan, "plan", occ(s, mine, d2)) + " -")[0], late)
	s.wantField("Local 2's bound", s.Do("alice reads Local 2", 200, get("/alarms/"+localTwo, a.auth)), "definition.ringableFrom", before)

	// Morning 3: ringing off and on after 07:30 is a new registration.
	d3 := morning(3)
	at(s, past(d3, 3*time.Minute))
	s.Do("the browser stops ringing", 200, put("/devices/"+w.device+"/ringer", ringer(false), w.unsafe("bounds-key-0007")...))
	s.Do("the browser rings again", 200, put("/devices/"+w.device+"/ringer", ringer(true), w.unsafe("bounds-key-0008")...))
	plan = ringPlan("the browser's ring plan, morning 3", cookie(w.cookie))
	s.assert("Mine's 07:30 before the new registration", hasItem(s, plan, "plan", occ(s, mine, d3)), "false")
	s.assert("Mine's next", hasItem(s, plan, "plan", occ(s, mine, morning(4))), "true")

	// Morning 4: an edit after the import keeps the bound; the new version's 08:00 rings.
	d4 := morning(4)
	at(s, past(d4, 49*time.Second))
	third := importOne("alice imports Local 3 after 07:30", localThree, "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeee3", "bounds-key-0009")
	at(s, past(d4, time.Minute))
	edited := s.Do("alice moves Local 3 to 08:00", 200, patch("/alarms/"+localThree, alarmEdit("Local", rule("08:00", 127, "Asia/Seoul", "2026-12-22", ""), "1"),
		a.auth, key("bounds-key-0010")))
	s.assert("the edit's version and bound", member(edited, "definition.schedule.scheduleVersion")+" "+edited.Field("definition.ringableFrom"), `"2" `+third)
	at(s, past(d4, 6*time.Minute))
	plan = ringPlan("the browser's ring plan, morning 4", cookie(w.cookie))
	s.assert("v1's 07:30 before the import", hasItem(s, plan, "plan", occ(s, localThree, d4)), "false")
	t, _ := time.Parse(time.RFC3339, past(d4, 30*time.Minute))
	v2, err := domain.OccurrenceID(localThree, 2, t)
	if err != nil {
		s.t.Fatal(err)
	}
	s.assert("v2's 08:00", hasItem(s, plan, "plan", v2), "true")

	// Morning 5: 250 alarms imported at 06:50 with a schedule from an hour before (as POST /imports leaves created_at after
	// effective_at); the 150 at 06:00 are left out and take no place of the ring plan's 100.
	d5 := morning(5)
	at(s, past(d5, -40*time.Minute))
	e := signUp(s, "erin", "Erin")
	ew := browser(s, "erin's browser", "dev:erin")
	s.Do("erin's browser rings", 200, put("/devices/"+ew.device+"/ringer", ringer(true), ew.unsafe("bounds-key-0011")...))
	nowT := s.Now()
	s.Exec(`INSERT INTO alarms(id, scope, owner_user_id, title, revision, schedule_version, effective_at, created_by, updated_by, created_at, updated_at)
		SELECT ('00000000-0000-4000-8000-' || lpad(to_hex(i), 12, '0'))::uuid, 'PERSONAL', $1::uuid,
			CASE WHEN i <= 150 THEN 'Six ' ELSE 'Seven ' END || i, 1, 1, $2::timestamptz, $1::uuid, $1::uuid, $3::timestamptz, $3::timestamptz
		FROM generate_series(1, 250) i`, e.id, nowT.Add(-time.Hour), nowT)
	s.Exec(`INSERT INTO alarm_versions(alarm_id, version, effective_at, local_time, weekdays, zone_id, start_date, enabled)
		SELECT id, 1, effective_at, CASE WHEN title LIKE 'Six %' THEN '06:00' ELSE '07:30' END, 127, 'Asia/Seoul', DATE '2026-12-22', true
		FROM alarms WHERE owner_user_id = $1::uuid`, e.id)
	items, truncated := itemsOf(s, ringPlan("erin's browser's ring plan", cookie(ew.cookie)), "erin's ring plan")
	var at730 int
	for _, it := range items {
		if it.PlannedAt == d5 {
			at730++
		}
	}
	s.assert("the first page", fmt.Sprintf("%d/%d %t", at730, len(items), truncated), "100/100 true")
}

// ringBoundsMembersScenario (S1d9Test aMemberWhoOptsInAfterThePlannedTimeIsNotRungForIt, optingOutAndInAgainStartsFromTheNewOptIn,
// aParticipationFromBeforeTheTimeWasKeptHasNoBound, aFanOutRowIsNotARecord, aRevokeAndABindingKeepTheOptInTime; SoundTest
// groupMembersChooseTheirOwnAndTheBrowserGetsMine): a member who opts in after the planned time is not rung for it (the
// opt-in time travels with the participation: the answer, the read, the snapshot and the log); a settings change keeps the
// time, opting out clears it, opting in again or in a new membership period starts anew; a consent revoke and a binding
// keep it; a row from before the time was kept has no bound; a group command's fan-out row is no record; each member's
// sound is theirs, and their browser gets it.
func ringBoundsMembersScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	s.Advance(time.Second)
	c := signUp(s, "carol", "Carol")
	s.Advance(time.Second)
	fam := s.Do("alice creates Family", 201, post("/groups", `{"name":"Family","color":2}`, a.auth, key("members-key-0001"))).Field("groupId")
	t := s.Do("alice invites", 201, post("/groups/"+fam+"/invites", `{"maxUses":5}`, a.auth, key("members-key-0002"))).Field("token")
	s.Do("bob joins", 200, post("/invites/accept", tokenBody(t), b.auth, key("members-key-0003")))
	s.Do("carol joins", 200, post("/invites/accept", tokenBody(t), c.auth, key("members-key-0004")))
	s.Advance(time.Second)
	gid := s.Do("alice creates Family's alarm", 201, post("/alarms", groupAlarmIn(fam, "Family"), a.auth, key("members-key-0005"))).Field("definition.alarmId")
	consenting(s, "alice takes part", a, gid, "members-key-0006")
	ringPlan := func(label string, auth [2]string) Resp {
		s.t.Helper()
		return s.Do(label, 200, get("/ring-plan", auth))
	}
	optedIn := func(label string, p person) string {
		s.t.Helper()
		v := s.Do(label, 200, get("/alarms/"+gid, p.auth)).Field("participation.optedInAt")
		if v == "" {
			return "<none>"
		}
		return v
	}
	s.Switch()

	// Morning 1: alice's phone rings it; bob opts in two minutes on; alice's group dismiss writes his row without an answer.
	d1 := morning(1)
	o1 := occ(s, gid, d1)
	at(s, past(d1, 30*time.Second))
	s.Do("alice's phone rings", 200, post("/sync/acks", ringingReport(o1, gid, d1, 1, "cycle-alice"), a.auth))
	at(s, past(d1, 2*time.Minute))
	joinedAt := s.Now().Format(time.RFC3339)
	base := baseOf(s.Do("bob reads Family's alarm", 200, get("/alarms/"+gid, b.auth)))
	joined := s.Do("bob takes part", 200, put("/alarms/"+gid+"/participation", participation(true, 5, cg, cg, true, true, base, `,"consentConfirmed":true`), b.auth,
		key("members-key-0010")))
	s.wantField("bob's opt-in time", joined, "optedInAt", joinedAt)
	s.Do("alice dismisses for the group", 200, post("/occurrences/"+o1+"/actions", action(aid(1), "DISMISS", cg, "0", joinedAt, ""), a.auth, key("members-key-0011")))
	s.state("bob's fan-out row", `SELECT string_agg(own_kind, ',') FROM member_states WHERE user_id = $1::uuid AND occurrence_id = $2::uuid`, "NONE", b.id, o1)
	plan := ringPlan("bob's ring plan", b.auth)
	s.assert("07:30 before bob took part", hasItem(s, plan, "plan", o1), "false")
	s.assert("after the opt-in", hasItem(s, plan, "plan", occ(s, gid, morning(2))), "true")
	s.assert("alice took part before", hasItem(s, ringPlan("alice's ring plan", a.auth), "plan", o1), "true")
	s.assert("the snapshot's opt-in time", listed(s, s.Do("bob's snapshot", 200, get("/sync/snapshot", b.auth)), "snapshot", gid, "participation.optedInAt"), joinedAt)
	s.assert("the read's opt-in time", optedIn("bob reads his participation", b), joinedAt)
	s.state("the log's opt-in time", `SELECT (payload LIKE '%"optedInAt":"' || $2 || '"%')::text FROM sync_events
		WHERE type = 'PARTICIPATION_CHANGED' AND user_id = $1::uuid ORDER BY event_seq DESC LIMIT 1`, "true", b.id, joinedAt)

	// Morning 2: opted in before, late ring as always; a settings change keeps the time; out and in again starts anew; a
	// new membership period too.
	d2 := morning(2)
	at(s, past(d2, 5*time.Minute))
	s.assert("bob's 07:30 on morning 2", hasItem(s, ringPlan("bob's ring plan, morning 2", b.auth), "plan", occ(s, gid, d2)), "true")
	// participate is p's participation with both consents (consent), else for p's own devices only.
	participate := func(label string, p person, optedIn, consent bool, snooze int, extra, k string) Resp {
		s.t.Helper()
		base := baseOf(s.Do(label+": read", 200, get("/alarms/"+gid, p.auth)))
		body := selfOnly(optedIn, snooze, base, extra)
		if consent {
			body = participation(true, snooze, cg, cg, true, true, base, `,"consentConfirmed":true`+extra)
		}
		return s.Do(label, 200, put("/alarms/"+gid+"/participation", body, p.auth, key(k)))
	}
	s.wantField("a settings change", participate("bob snoozes for ten", b, true, true, 10, "", "members-key-0020"), "optedInAt", joinedAt)
	s.wantField("opting out", participate("bob opts out", b, false, false, 5, "", "members-key-0021"), "optedInAt", "")
	at(s, past(d2, 6*time.Minute))
	again := s.Now().Format(time.RFC3339)
	s.wantField("opting in again", participate("bob opts in again", b, true, true, 5, "", "members-key-0022"), "optedInAt", again)
	s.assert("bob's 07:30 after opting in again", hasItem(s, ringPlan("bob's ring plan after opting in again", b.auth), "plan", occ(s, gid, d2)), "false")
	s.Do("bob leaves", 204, del("/groups/"+fam+"/members/me", b.auth, key("members-key-0023")))
	t2 := s.Do("alice invites again", 201, post("/groups/"+fam+"/invites", `{"maxUses":1}`, a.auth, key("members-key-0026"))).Field("token")
	s.Do("bob joins again", 200, post("/invites/accept", tokenBody(t2), b.auth, key("members-key-0024")))
	at(s, past(d2, 7*time.Minute))
	period := s.Now().Format(time.RFC3339)
	s.wantField("a new period", participate("bob takes part in the new period", b, true, true, 5, "", "members-key-0025"), "optedInAt", period)

	// Morning 3: a consent revoke and a binding keep the time; a row from before the time was kept has none, and no bound.
	d3 := morning(3)
	at(s, past(d3, 3*time.Minute))
	s.wantField("a revoke", s.Do("bob revokes his snooze consent", 200, post("/alarms/"+gid+"/consents/revoke", `{"type":"SNOOZE"}`, b.auth, key("members-key-0030"))),
		"optedInAt", period)
	s.Do("bob's phone's binding off", 200, put("/devices/"+b.device+"/alarm-bindings/"+gid, `{"enabled":false,"baseRevision":"0"}`, b.auth, key("members-key-0031")))
	s.assert("after the binding", optedIn("bob reads after the binding", b), period)
	at(s, past(d3, 4*time.Minute))
	participate("carol takes part", c, true, false, 5, "", "members-key-0032")
	s.Exec(`UPDATE participations SET opted_in_at = NULL WHERE user_id = $1::uuid`, c.id)
	s.assert("a row from before the time", optedIn("carol reads her participation", c), "<none>")
	s.assert("no bound", hasItem(s, ringPlan("carol's ring plan", c.auth), "plan", occ(s, gid, d3)), "true")

	// Each member's own sound; her browser gets hers.
	r := participate("carol picks the steel drum", c, true, false, 5, `,"sound":"larmu_steel_drum"`, "members-key-0033")
	s.wantField("carol's sound", r, "sound", "larmu_steel_drum")
	s.wantField("alice's sound", s.Do("alice reads her participation", 200, get("/alarms/"+gid, a.auth)), "participation.sound", domain.SoundDefault)
	cw := browser(s, "carol's browser", "dev:carol")
	s.Do("carol's browser rings", 200, put("/devices/"+cw.device+"/ringer", ringer(true), cw.unsafe("members-key-0034")...))
	s.Advance(time.Minute)
	items, _ := itemsOf(s, ringPlan("carol's browser's ring plan", cookie(cw.cookie)), "carol's browser's ring plan")
	sound := ""
	for _, it := range items {
		if it.AlarmID == gid {
			sound = it.Sound
			break
		}
	}
	s.assert("the browser's sound", sound, "larmu_steel_drum")
}

// opsReapplyPeriodsScenario (ReviewFixesTest c1MembershipReapplyNeverReusesEpochs, c1MembershipReapplyRecreatesMissingRow,
// c1MembershipReapplyKeepsALaterPeriod, c1ConsentReapplyUpsertsMissingRowAndRespectsLaterGrant,
// c1DeviceReapplyKeepsALaterLogin): the journal exported, the table forgotten and the rows restored as they were, the
// reapply brings each back past what the journal recorded and never re-journals: a membership restored to its first period
// reaches the journal's newest epoch, inactive; a missing membership row is recreated inactive at the journal's epoch; an
// older end does not close a later period; a missing participation row is written with the consent revoked at its epoch;
// a device's later login stays; each rejoin and re-consent takes a fresh epoch, and a second reapply changes nothing (a
// grant newer than the journal stays).
func opsReapplyPeriodsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	people := map[string]person{}
	for _, n := range []string{"bob", "carol", "dave", "erin"} {
		s.Advance(time.Second)
		people[n] = signUp(s, n, strings.ToUpper(n[:1])+n[1:])
	}
	b, c, d, e := people["bob"], people["carol"], people["dave"], people["erin"]
	group := func(name string, n int) (string, string) {
		s.t.Helper()
		g := s.Do("alice creates "+name, 201, post("/groups", fmt.Sprintf(`{"name":%q}`, name), a.auth, key(fmt.Sprintf("periods-key-%04d", n)))).Field("groupId")
		t := s.Do("alice invites to "+name, 201, post("/groups/"+g+"/invites", `{"maxUses":5}`, a.auth, key(fmt.Sprintf("periods-key-%04d", n+1)))).Field("token")
		return g, t
	}
	k := 100
	next := func() [2]string { k++; return key(fmt.Sprintf("periods-key-%04d", k)) }
	join := func(label string, p person, t string) {
		s.t.Helper()
		s.Do(label, 200, post("/invites/accept", tokenBody(t), p.auth, next()))
	}
	leave := func(label string, p person, g string) {
		s.t.Helper()
		s.Do(label, 204, del("/groups/"+g+"/members/me", p.auth, next()))
	}
	g1, t1 := group("One", 1)
	g2, t2 := group("Two", 3)
	g3, t3 := group("Three", 5)
	g4, t4 := group("Four", 7)
	join("bob joins One", b, t1)   // epoch 1
	leave("bob leaves One", b, g1) // 2, journalled
	join("bob joins One again", b, t1)
	leave("bob leaves One again", b, g1) // 4, journalled
	join("carol joins Two", c, t2)
	leave("carol leaves Two", c, g2) // 2, journalled
	join("dave joins Three", d, t3)
	leave("dave leaves Three", d, g3)     // 2, journalled
	join("dave joins Three again", d, t3) // 3, active
	join("erin joins Four", e, t4)
	alarm := s.Do("alice creates Four's alarm", 201, post("/alarms", groupAlarmIn(g4, "Four"), a.auth, next())).Field("definition.alarmId")
	consenting(s, "erin takes part", e, alarm, "periods-key-0050")                                                                 // dismiss consent epoch 1
	s.Do("erin revokes her dismiss consent", 200, post("/alarms/"+alarm+"/consents/revoke", `{"type":"DISMISS"}`, e.auth, next())) // 2, journalled
	tablet := signIn(s, "alice's tablet", "alice", "inst-alice-02", `,"alarmEnabled":true`, 201)
	s.Do("alice removes the tablet", 204, del("/devices/"+tablet.Field("device.deviceId"), a.auth, next())) // journalled
	again := signIn(s, "alice's tablet again", "alice", "inst-alice-02", `,"alarmEnabled":true`, 201)

	s.Housekeeping("the export")
	s.Exec(`DELETE FROM revocation_journal`)
	s.Exec(`UPDATE memberships SET membership_epoch = 1, removed_at = NULL WHERE group_id = $1::uuid AND user_id = $2::uuid`, g1, b.id)
	s.Exec(`DELETE FROM memberships WHERE group_id = $1::uuid AND user_id = $2::uuid`, g2, c.id)
	s.Exec(`DELETE FROM participations WHERE user_id = $1::uuid`, e.id)
	s.Switch()
	s.Command("reapply the journal", `{"result":{"applied":4,"entries":6}}`, "reapply-revocations", "{journal}")
	membership := `SELECT membership_epoch || ' ' || (removed_at IS NULL)::text FROM memberships WHERE group_id = $1::uuid AND user_id = $2::uuid`
	s.state("bob's membership in One", membership, "4 false", g1, b.id)
	s.state("carol's recreated membership in Two", membership, "2 false", g2, c.id)
	s.state("dave's later period in Three", membership, "3 true", g3, d.id)
	s.state("the journal after the reapply", `SELECT count(*)::text FROM revocation_journal`, "0")
	consent := func(label string) string {
		s.t.Helper()
		r := s.Do(label, 200, get("/alarms/"+alarm, e.auth))
		return member(r, "participation.optedIn") + " " + member(r, "participation.allowRemoteDismiss") + " " + member(r, "participation.dismissConsentEpoch")
	}
	s.assert("erin's written participation", consent("erin reads Four's alarm"), `false false "2"`)
	s.Do("alice's later tablet login", 200, get("/devices", bearer(again.Field("session.sessionToken"))))

	join("bob joins One after the restore", b, t1)
	s.state("bob's fresh epoch", membership, "5 true", g1, b.id)
	join("carol joins Two after the restore", c, t2)
	s.state("carol's fresh epoch", membership, "3 true", g2, c.id)
	consenting(s, "erin takes part again", e, alarm, "periods-key-0060")
	s.assert("erin's fresh consent", consent("erin reads Four's alarm again"), `true true "3"`)
	s.Command("reapply it again", `{"result":{"applied":0,"entries":6}}`, "reapply-revocations", "{journal}")
	s.assert("the newer grant stays", consent("erin reads Four's alarm after the second reapply"), `true true "3"`)
}
