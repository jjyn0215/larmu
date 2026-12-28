//go:build parity

package parity

import (
	"fmt"
	"strings"
	"time"
)

// G5 part 1 (docs/server-go-plan.md 5): REST sync and the device reports, GET /sync, GET /sync/snapshot and POST
// /sync/acks (Routes.kt:497-512, Sync.kt, Actions.kt acks). What each answer must hold is asserted too, so a Go run alone
// checks it.
var g5Part1 = []scenario{
	{name: "sync-pages", cross: true, run: syncPagesScenario},
	{name: "sync-membership", cross: true, run: syncMembershipScenario},
	{name: "sync-snapshot", cross: true, run: syncSnapshotScenario},
	{name: "sync-acks", cross: true, run: syncAcksScenario},
	{name: "sync-executions", cross: true, run: syncExecutionsScenario},
}

var g5Refusals = map[string]string{
	"sync with cursor x":                         "INVALID_CURSOR",
	"sync with cursor 01":                        "INVALID_CURSOR",
	"sync with cursor -1":                        "INVALID_CURSOR",
	"sync with an empty cursor":                  "INVALID_CURSOR",
	"sync with cursor 2^63":                      "INVALID_CURSOR",
	"sync with limit 0":                          "INVALID_LIMIT",
	"sync with limit 101":                        "INVALID_LIMIT",
	"sync with a bad cursor and limit":           "INVALID_CURSOR",
	"sync without a session":                     "UNAUTHENTICATED",
	"sync below the floor":                       "FULL_SYNC_REQUIRED",
	"sync below the floor again":                 "FULL_SYNC_REQUIRED",
	"sync from before the restore":               "FULL_SYNC_REQUIRED",
	"snapshot without a session":                 "UNAUTHENTICATED",
	"acks without a session":                     "UNAUTHENTICATED",
	"acks from a browser without csrf":           "WEB_ACTION_NOT_SUPPORTED",
	"acks from a browser":                        "WEB_ACTION_NOT_SUPPORTED",
	"acks from a quiet android":                  "DEVICE_NOT_ALARM_ENABLED",
	"acks from a quiet android, broken body":     "DEVICE_NOT_ALARM_ENABLED",
	"acks from an iPhone":                        "PLATFORM_NOT_SUPPORTED",
	"acks with a broken body":                    "INVALID_REQUEST",
	"acks with an empty body":                    "INVALID_REQUEST",
	"acks with acks null":                        "INVALID_REQUEST",
	"acks with an unknown member":                "INVALID_REQUEST",
	"acks with an array":                         "INVALID_REQUEST",
	"acks with an unknown status":                "INVALID_REQUEST",
	"acks with a numeric revision":               "INVALID_REQUEST",
	"acks with 101 acks":                         "BATCH_TOO_LARGE",
	"acks with 101 executions":                   "BATCH_TOO_LARGE",
	"acks with 101 apply reports":                "BATCH_TOO_LARGE",
	"acks with 101 acks and an unknown member":   "INVALID_REQUEST",
	"report with an unknown status":              "INVALID_REQUEST",
	"report with a bad plannedAt":                "INVALID_REQUEST",
	"report without an executionSeq":             "INVALID_REQUEST",
	"apply report with a fractional revision":    "INVALID_REQUEST",
	"apply report with a revision past 2^63 − 1": "INVALID_REQUEST",
}

func init() {
	for label, code := range g5Refusals {
		if old, ok := refusals[label]; ok && old != code {
			panic(fmt.Sprintf("refusal %q has the codes %s and %s", label, old, code))
		}
		refusals[label] = code
	}
}

// ringingReport is one execution report in a POST /sync/acks body (TestSupport.kt ringing), with startedAt when given.
func ringingReport(occurrence, alarm, plannedAt string, seq int, cycle string) string {
	return executionReport(occurrence, alarm, "1", plannedAt, "RINGING", seq, fmt.Sprintf(`,"ringingCycleId":%q`, cycle))
}

func executionReport(occurrence, alarm, version, plannedAt, status string, seq int, extra string) string {
	return fmt.Sprintf(`{"executions":[{"occurrenceId":%q,"alarmId":%q,"scheduleVersion":%q,"plannedAt":%q,"status":%q,"executionSeq":"%d"%s}]}`,
		occurrence, alarm, version, plannedAt, status, seq, extra)
}

func applyReport(alarm, revision string) string {
	return fmt.Sprintf(`{"alarms":[{"alarmId":%q,"appliedRevision":%q}]}`, alarm, revision)
}

func ackOf(eventID, status, extra string) string {
	return fmt.Sprintf(`{"acks":[{"eventId":%q,"status":%q%s}]}`, eventID, status, extra)
}

// envelope is what the scenarios read of one GET /sync event.
type envelope struct {
	EventID         string `json:"eventId"`
	Type            string `json:"type"`
	TargetDeviceID  string `json:"targetDeviceId"`
	AggregateID     string `json:"aggregateId"`
	EventSeq        string `json:"eventSeq"`
	EffectID        string `json:"effectId"`
	GroupID         string `json:"groupId"`
	MembershipEpoch string `json:"membershipEpoch"`
	Payload         string `json:"payload"`
	SessionEpoch    string `json:"sessionEpoch"`
}

type syncPage struct {
	Events     []envelope `json:"events"`
	NextCursor string     `json:"nextCursor"`
	HasMore    bool       `json:"hasMore"`
}

func pageOf(s *S, r Resp, label string) syncPage {
	s.t.Helper()
	var p syncPage
	decodeInto(s, r, label, &p)
	return p
}

// syncOf is GET /sync with the query (cursor, limit), read.
func syncOf(s *S, label string, query string, auth ...[2]string) syncPage {
	s.t.Helper()
	return pageOf(s, s.Do(label, 200, get("/sync"+query, auth...)), label)
}

// types is a page's events as "TYPE TYPE …" (a "+" after one of another membership period's closing).
func (p syncPage) types() string {
	var out []string
	for _, e := range p.Events {
		out = append(out, e.Type)
	}
	return strings.Join(out, " ")
}

// counted is an AckBatchResult as "acks/executions/ignored/alarms" and its reach.
func counted(s *S, r Resp, label, want string) {
	s.t.Helper()
	var out struct {
		Acks, Executions, Ignored, Alarms int
		Reach                             []struct {
			OccurrenceID    string `json:"occurrenceId"`
			Dismiss, Snooze bool
		}
	}
	if !decodeInto(s, r, label, &out) {
		return
	}
	got := fmt.Sprintf("%d/%d/%d/%d", out.Acks, out.Executions, out.Ignored, out.Alarms)
	for _, x := range out.Reach {
		got += fmt.Sprintf(" reach dismiss=%t snooze=%t", x.Dismiss, x.Snooze)
	}
	if strings.Contains(r.Body, `"reach":[]`) || strings.Contains(r.Body, `"reach":null`) {
		got += " (an empty reach)"
	}
	s.assert(label, got, want)
}

// syncPagesScenario: alice's log read in pages from her phone, her second phone and her browser: the cursor and limit
// checks in Kotlin's order, a page's nextCursor the last event scanned, the log floor (410, and SERVER_RESTORED for a
// cursor from an earlier sync generation), and a binding shown only to the device it is about.
func syncPagesScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	second := s.Do("sign in a second android", 201, post("/devices", deviceBody("dev:alice", "inst-alice-02", "ANDROID", `,"alarmEnabled":true`)))
	two := bearer(second.Field("session.sessionToken"))
	secondID := second.Field("device.deviceId")
	s.Advance(time.Second)
	w := browser(s, "Firefox", "dev:alice")
	ids := make([]string, 3)
	for i := range ids {
		s.Advance(time.Second)
		ids[i] = s.Do(fmt.Sprintf("create %d", i), 201, post("/alarms", personal(fmt.Sprintf("Alarm %d", i), daily), a.auth,
			key(fmt.Sprintf("page-key-%04d", i)))).Field("definition.alarmId")
	}
	s.Advance(time.Second)
	s.Do("edit 0", 200, patch("/alarms/"+ids[0], alarmEdit("Edited", daily, "1"), a.auth, key("page-key-0010")))
	s.Advance(time.Second)
	s.Do("delete 1", 200, del("/alarms/"+ids[1]+"?baseRevision=1", a.auth, key("page-key-0011")))
	s.Advance(time.Second)
	s.Do("bind the second android off", 200, put("/devices/"+secondID+"/alarm-bindings/"+ids[2], `{"enabled":false,"baseRevision":"0"}`,
		a.auth, key("page-key-0012")))

	all := syncOf(s, "sync", "", a.auth)
	s.assert("the log", all.types(), "ALARM_UPSERT ALARM_UPSERT ALARM_UPSERT ALARM_UPSERT ALARM_DELETE PARTICIPATION_CHANGED")
	if n := len(all.Events); n > 0 {
		s.assert("nextCursor of the whole log", all.NextCursor, all.Events[n-1].EventSeq)
	}
	if all.HasMore {
		s.t.Errorf("%s/%s the whole log has more", s.mode, s.current().name)
	}
	zero := syncOf(s, "sync from 0", "?cursor=0&limit=100", a.auth)
	s.assert("sync from 0", zero.types(), all.types())
	first := syncOf(s, "sync with limit 2", "?limit=2", a.auth)
	s.assert("first page", fmt.Sprintf("%s %t", first.types(), first.HasMore), "ALARM_UPSERT ALARM_UPSERT true")
	s.assert("first page's cursor", first.NextCursor, first.Events[1].EventSeq)
	rest := syncOf(s, "sync after the first page", "?cursor="+first.NextCursor, a.auth)
	s.assert("the rest", rest.types(), "ALARM_UPSERT ALARM_UPSERT ALARM_DELETE PARTICIPATION_CHANGED")
	end := syncOf(s, "sync after the end", "?cursor="+all.NextCursor, a.auth)
	s.assert("after the end", fmt.Sprintf("%d %s %t", len(end.Events), end.NextCursor, end.HasMore), "0 "+all.NextCursor+" false")
	syncOf(s, "sync far after the end", "?cursor=9223372036854775807", a.auth)

	// Each device reads its own envelopes; the binding is the second android's only.
	binding := func(p syncPage) string {
		if n := len(p.Events); n > 0 && strings.Contains(p.Events[n-1].Payload, `"binding"`) {
			return "binding"
		}
		return "no binding"
	}
	s.assert("the first android's binding", binding(all), "no binding")
	mine := syncOf(s, "sync from the second android", "", two)
	s.assert("the second android's binding", binding(mine), "binding")
	s.assert("the second android's target", mine.Events[0].TargetDeviceID, secondID)
	web := syncOf(s, "sync from the browser", "?limit=100", cookie(w.cookie))
	s.assert("the browser's target", web.Events[0].TargetDeviceID, w.device)
	s.assert("the browser's binding", binding(web), "no binding")

	q := func(label string, want int, query string, h ...[2]string) Resp {
		s.t.Helper()
		return s.expect(label, want, get("/sync"+query, h...))
	}
	q("sync with cursor x", 400, "?cursor=x", a.auth)
	q("sync with cursor 01", 400, "?cursor=01", a.auth)
	q("sync with cursor -1", 400, "?cursor=-1", a.auth)
	q("sync with an empty cursor", 400, "?cursor=", a.auth)
	q("sync with cursor 2^63", 400, "?cursor=9223372036854775808", a.auth)
	q("sync with limit 0", 400, "?limit=0", a.auth)
	q("sync with limit 101", 400, "?limit=101", a.auth)
	q("sync with a bad cursor and limit", 400, "?limit=0&cursor=x", a.auth)
	q("sync without a session", 401, "")
	q("sync with the first of two cursors", 200, "?cursor=3&cursor=x", a.auth)

	// The retained log starts at the floor: below it the client takes a snapshot.
	s.Exec(`UPDATE users SET event_floor = 3 WHERE auth_subject = 'alice'`)
	q("sync below the floor", 410, "?cursor=2", a.auth)
	if r := q("sync at the floor", 200, "?cursor=3", a.auth); strings.Contains(r.Body, "reason") {
		s.t.Errorf("%s/%s: %s", s.mode, s.current().name, r.Body)
	}
	if r := q("sync below the floor again", 410, "?cursor=0", a.auth); strings.Contains(r.Body, "reason") {
		s.t.Errorf("%s/%s an ordinary 410 with a reason: %s", s.mode, s.current().name, r.Body)
	}
	s.Switch()
	// A restore starts sync generation 1: every earlier cursor is from before it.
	s.Exec(`UPDATE users SET event_seq = GREATEST(event_seq, 1099511627776), event_floor = GREATEST(event_floor, 1099511627776)`)
	if r := q("sync from before the restore", 410, "?cursor="+all.NextCursor, a.auth); r.Field("reason") != "SERVER_RESTORED" {
		s.t.Errorf("%s/%s reason %q", s.mode, s.current().name, r.Field("reason"))
	}
	q("sync from the restore", 200, "?cursor=1099511627776", a.auth)
	s.Advance(time.Second)
	s.Do("create after the restore", 201, post("/alarms", personal("After", daily), a.auth, key("page-key-0020")))
	after := syncOf(s, "sync after the restore", "?cursor=1099511627776", a.auth)
	s.assert("the event after the restore", after.types()+" "+after.NextCursor, "ALARM_UPSERT 1099511627777")
}

// syncMembershipScenario: a group's events shown only within the reader's current membership period (Events.kt
// deliverable): bob reads Family's alarm, leaves (the period's closing events stay readable), and joins again (the earlier
// period hidden but its closing). Control commands: shown until they expire (applied or not), hidden once their effect is
// revoked.
func syncMembershipScenario(s *S) {
	fam, a, b, c, _ := family(s)
	s.Advance(time.Second)
	gid := s.Do("alice creates Family", 201, post("/alarms", groupAlarmIn(fam, "Family"), a.auth, key("mem-key-0001"))).Field("definition.alarmId")
	for i, p := range []person{a, b, c} {
		base := baseOf(s.Do(fmt.Sprintf("member %d reads Family", i), 200, get("/alarms/"+gid, p.auth)))
		s.Advance(time.Second)
		s.Do(fmt.Sprintf("member %d grants both", i), 200, put("/alarms/"+gid+"/participation", participation(true, 5, cg, cg, true, true, base,
			`,"consentConfirmed":true`), p.auth, key(fmt.Sprintf("mem-key-%04d", 10+i))))
	}
	before := syncOf(s, "bob's log", "", b.auth)
	s.assert("bob's log", before.types(), "ALARM_UPSERT PARTICIPATION_CHANGED")

	// Control commands, one target each (a fan-out's targets are in user ID order, random here): alice's group snooze
	// reaches bob while his phone rings it.
	o := occ(s, gid, "2026-12-22T22:30:00Z")
	at(s, "2026-12-22T22:30:10Z")
	s.Do("bob's phone rings", 200, post("/sync/acks", ringingReport(o, gid, "2026-12-22T22:30:00Z", 1, "cycle-b1"), b.auth))
	at(s, "2026-12-22T22:30:20Z")
	s.Do("alice snoozes for the group", 200, post("/occurrences/"+o+"/actions", action(aid(1), "SNOOZE", cg, "0", "2026-12-22T22:30:20Z",
		"2026-12-22T22:35:20Z"), a.auth, key("mem-key-0020")))
	cursor := before.NextCursor
	s.assert("bob's command", syncOf(s, "bob's command", "?cursor="+cursor, b.auth).types(), "SNOOZE_OCCURRENCE")
	// Bob takes his snooze consent back: his pending effect is revoked and its command no longer replayed.
	s.Advance(time.Second)
	s.Do("bob revokes his snooze consent", 200, post("/alarms/"+gid+"/consents/revoke", `{"type":"SNOOZE"}`, b.auth, key("mem-key-0021")))
	s.assert("bob's revoked command", syncOf(s, "bob's revoked command", "?cursor="+cursor, b.auth).types(), "CONSENT_CHANGED REMOTE_EFFECT_REVOKED")
	// Carol's phone rings: alice's next group snooze reaches her only, and its command expires 120 s after it was sent.
	at(s, "2026-12-22T22:30:25Z")
	s.Do("carol's phone rings", 200, post("/sync/acks", ringingReport(o, gid, "2026-12-22T22:30:00Z", 1, "cycle-c1"), c.auth))
	at(s, "2026-12-22T22:30:30Z")
	s.Do("alice snoozes for the group again", 200, post("/occurrences/"+o+"/actions", action(aid(2), "SNOOZE", cg, "1", "2026-12-22T22:30:30Z",
		"2026-12-22T22:35:30Z"), a.auth, key("mem-key-0022")))
	s.Switch()
	// Applied, the command is still replayed until it expires.
	at(s, "2026-12-22T22:31:00Z")
	applyCommands(s, "carol's phone applies the snooze", c, "SNOOZE_OCCURRENCE")
	carols := "SYNC_FETCH_HINT ALARM_UPSERT PARTICIPATION_CHANGED"
	at(s, "2026-12-22T22:32:29Z")
	s.assert("carol's command before it expires", syncOf(s, "carol's command before it expires", "", c.auth).types(), carols+" SNOOZE_OCCURRENCE")
	at(s, "2026-12-22T22:32:30Z")
	s.assert("carol's expired command", syncOf(s, "carol's expired command", "", c.auth).types(), carols)

	// Bob leaves: the period's closing events stay readable, the rest of it does not.
	s.Advance(time.Second)
	s.Do("bob leaves", 204, del("/groups/"+fam+"/members/me?archive=false", b.auth, key("mem-key-0030")))
	left := syncOf(s, "bob's log after leaving", "", b.auth)
	s.assert("bob's log after leaving", left.types(), "PARTICIPATION_CHANGED")
	s.Advance(time.Second)
	t := s.Do("alice invites bob again", 201, post("/groups/"+fam+"/invites", `{"maxUses":1}`, a.auth, key("mem-key-0031"))).Field("token")
	s.Advance(time.Second)
	s.Do("bob joins again", 200, post("/invites/accept", tokenBody(t), b.auth, key("mem-key-0032")))
	s.Advance(time.Second)
	s.Do("alice edits Family", 200, patch("/alarms/"+gid, alarmEdit("Family 2", daily, "1"), a.auth, key("mem-key-0033")))
	again := syncOf(s, "bob's log in the new period", "", b.auth)
	s.assert("bob's log in the new period", again.types(), "PARTICIPATION_CHANGED ALARM_UPSERT ALARM_UPSERT")
	if n := len(again.Events); n == 3 && again.Events[0].MembershipEpoch == again.Events[1].MembershipEpoch {
		s.t.Errorf("%s/%s the closing event and the new period's share the epoch %s", s.mode, s.current().name, again.Events[0].MembershipEpoch)
	}
	s.Do("alice's log", 200, get("/sync", a.auth))
}

// snapshot is what the scenarios read of a GET /sync/snapshot answer.
type snapshot struct {
	Cursor string `json:"cursor"`
	Groups []struct {
		GroupID string `json:"groupId"`
	} `json:"groups"`
	Alarms []struct {
		Definition struct {
			AlarmID  string `json:"alarmId"`
			Title    string `json:"title"`
			Revision string `json:"revision"`
		} `json:"definition"`
		Versions []struct {
			ScheduleVersion string `json:"scheduleVersion"`
		} `json:"versions"`
		Participation *struct {
			OptedIn bool `json:"optedIn"`
		} `json:"participation"`
		Binding *struct {
			Enabled bool `json:"enabled"`
		} `json:"binding"`
		OwnStates []struct {
			Kind string `json:"kind"`
		} `json:"ownStates"`
		Effects []struct {
			Type string `json:"type"`
		} `json:"effects"`
		MembershipEpoch string `json:"membershipEpoch"`
	} `json:"alarms"`
	Tombstones []struct {
		AlarmID string `json:"alarmId"`
	} `json:"tombstones"`
	Device struct {
		DeviceID string `json:"deviceId"`
		Current  bool   `json:"current"`
	} `json:"device"`
}

// summary is a snapshot as "title:versions[/p=optedIn][/b=enabled][/own=kinds][/fx=types][/e=epoch] …; t=N; g=N".
func (sn snapshot) summary() string {
	var parts []string
	for _, a := range sn.Alarms {
		var vs []string
		for _, v := range a.Versions {
			vs = append(vs, v.ScheduleVersion)
		}
		p := a.Definition.Title + ":" + strings.Join(vs, ",")
		if a.Participation != nil {
			p += fmt.Sprintf("/p=%t", a.Participation.OptedIn)
		}
		if a.Binding != nil {
			p += fmt.Sprintf("/b=%t", a.Binding.Enabled)
		}
		for _, o := range a.OwnStates {
			p += "/own=" + o.Kind
		}
		for _, e := range a.Effects {
			p += "/fx=" + e.Type
		}
		if a.MembershipEpoch != "" {
			p += "/e=" + a.MembershipEpoch
		}
		parts = append(parts, p)
	}
	slicesSort(parts)
	return fmt.Sprintf("%s; t=%d; g=%d", strings.Join(parts, " "), len(sn.Tombstones), len(sn.Groups))
}

func slicesSort(v []string) {
	for i := 1; i < len(v); i++ {
		for j := i; j > 0 && v[j] < v[j-1]; j-- {
			v[j], v[j-1] = v[j-1], v[j]
		}
	}
}

func snapshotOf(s *S, label string, auth ...[2]string) snapshot {
	s.t.Helper()
	var sn snapshot
	decodeInto(s, s.Do(label, 200, get("/sync/snapshot", auth...)), label, &sn)
	return sn
}

// syncSnapshotScenario: what a snapshot holds (Sync.kt snapshot): the live alarms with the versions that can still own an
// open occurrence (an edited alarm's earlier version for the hour after the edit), the reader's participation, this
// device's binding, own states of open occurrences, valid effects, the group's membership epoch, tombstones of the last 30
// days, the reader's groups and device; the cursor is the log position.
func syncSnapshotScenario(s *S) {
	fam, a, b, c, _ := family(s)
	s.Advance(time.Second)
	second := s.Do("bob signs in a second android", 201, post("/devices", deviceBody("dev:bob", "inst-bob-02", "ANDROID", `,"alarmEnabled":true`)))
	bob2 := bearer(second.Field("session.sessionToken"))
	w := browser(s, "Firefox", "dev:alice")
	s.Advance(time.Second)
	gid := s.Do("alice creates Family", 201, post("/alarms", groupAlarmIn(fam, "Family"), a.auth, key("snap-key-0001"))).Field("definition.alarmId")
	wake := s.Do("alice creates Wake", 201, post("/alarms", personal("Wake", daily), a.auth, key("snap-key-0002"))).Field("definition.alarmId")
	gone := s.Do("alice creates Gone", 201, post("/alarms", personal("Gone", daily), a.auth, key("snap-key-0003"))).Field("definition.alarmId")
	s.Do("bob creates Bob's", 201, post("/alarms", personal("Bob's", daily), b.auth, key("snap-key-0004")))
	for i, p := range []person{a, b} {
		base := baseOf(s.Do(fmt.Sprintf("member %d reads Family", i), 200, get("/alarms/"+gid, p.auth)))
		s.Advance(time.Second)
		s.Do(fmt.Sprintf("member %d grants both", i), 200, put("/alarms/"+gid+"/participation", participation(true, 5, cg, cg, true, true, base,
			`,"consentConfirmed":true`), p.auth, key(fmt.Sprintf("snap-key-%04d", 10+i))))
	}
	s.Advance(time.Second)
	s.Do("bob binds his phone off", 200, put("/devices/"+b.device+"/alarm-bindings/"+gid, `{"enabled":false,"baseRevision":"0"}`, b.auth,
		key("snap-key-0020")))
	s.Advance(time.Second)
	s.Do("delete Gone", 200, del("/alarms/"+gone+"?baseRevision=1", a.auth, key("snap-key-0021")))
	deleted := s.Now()
	at(s, "2026-12-22T12:00:00Z")
	s.Do("edit Wake to 08:00", 200, patch("/alarms/"+wake, alarmEdit("Wake", rule("08:00", 127, "Asia/Seoul", "2026-12-22", ""), "1"), a.auth,
		key("snap-key-0022")))

	sn := snapshotOf(s, "alice's snapshot", a.auth)
	s.assert("alice's snapshot", sn.summary(), "Family:1/p=true/e=1 Wake:1,2/p=true; t=1; g=1")
	s.assert("alice's cursor", sn.Cursor, syncOf(s, "alice's log", "?limit=100", a.auth).NextCursor)
	s.assert("alice's device", fmt.Sprintf("%t %t", sn.Device.DeviceID == a.device, sn.Device.Current), "true true")
	s.assert("bob's snapshot", snapshotOf(s, "bob's snapshot", b.auth).summary(), "Bob's:1/p=true Family:1/p=true/b=false/e=1; t=0; g=1")
	s.assert("bob's second phone's snapshot", snapshotOf(s, "bob's second phone's snapshot", bob2).summary(), "Bob's:1/p=true Family:1/p=true/e=1; t=0; g=1")
	s.assert("carol's snapshot", snapshotOf(s, "carol's snapshot", c.auth).summary(), "Family:1/e=1; t=0; g=1")
	s.assert("alice's browser's snapshot", snapshotOf(s, "alice's browser's snapshot", cookie(w.cookie)).summary(), "Family:1/p=true/e=1 Wake:1,2/p=true; t=1; g=1")
	s.expect("snapshot without a session", 401, get("/sync/snapshot"))

	// An hour after the edit Wake's first version can own no open occurrence (its window's end no longer after now − 1 h).
	at(s, "2026-12-22T12:59:59Z")
	s.assert("an hour after the edit, less a second", snapshotOf(s, "alice's snapshot an hour after the edit, less a second", a.auth).summary(),
		"Family:1/p=true/e=1 Wake:1,2/p=true; t=1; g=1")
	at(s, "2026-12-22T13:00:00Z")
	s.assert("an hour after the edit", snapshotOf(s, "alice's snapshot an hour after the edit", a.auth).summary(), "Family:1/p=true/e=1 Wake:2/p=true; t=1; g=1")

	// Ringing: alice snoozes Family for the group while bob's phone rings it; her own state and bob's effect travel while open.
	o := occ(s, gid, "2026-12-22T22:30:00Z")
	at(s, "2026-12-22T22:30:10Z")
	s.Do("bob's second phone rings", 200, post("/sync/acks", ringingReport(o, gid, "2026-12-22T22:30:00Z", 1, "cycle-b2"), bob2))
	s.Do("alice snoozes for the group", 200, post("/occurrences/"+o+"/actions", action(aid(1), "SNOOZE", cg, "0", "2026-12-22T22:30:10Z",
		"2026-12-22T22:35:10Z"), a.auth, key("snap-key-0030")))
	s.Switch()
	s.assert("alice's snapshot while ringing", snapshotOf(s, "alice's snapshot while ringing", a.auth).summary(),
		"Family:1/p=true/own=SNOOZED/e=1 Wake:2/p=true; t=1; g=1")
	s.assert("bob's snapshot while ringing", snapshotOf(s, "bob's snapshot while ringing", b.auth).summary(),
		"Bob's:1/p=true Family:1/p=true/b=false/own=NONE/fx=SNOOZE/e=1; t=0; g=1")
	at(s, "2026-12-22T22:32:10Z")
	s.assert("bob's snapshot after the command's ttl", snapshotOf(s, "bob's snapshot after the command's ttl", b.auth).summary(),
		"Bob's:1/p=true Family:1/p=true/b=false/own=NONE/e=1; t=0; g=1")
	at(s, "2026-12-22T23:30:00Z")
	s.assert("alice's snapshot after the expiry", snapshotOf(s, "alice's snapshot after the expiry", a.auth).summary(),
		"Family:1/p=true/e=1 Wake:2/p=true; t=1; g=1")
	// Thirty days after the deletion the tombstone is gone.
	s.Advance(deleted.Add(30*24*time.Hour - time.Second).Sub(s.Now()))
	s.assert("thirty days after the deletion, less a second", snapshotOf(s, "alice's snapshot 30 days later, less a second", a.auth).summary(),
		"Family:1/p=true/e=1 Wake:2/p=true; t=1; g=1")
	s.Advance(time.Second)
	s.assert("thirty days after the deletion", snapshotOf(s, "alice's snapshot 30 days later", a.auth).summary(), "Family:1/p=true/e=1 Wake:2/p=true; t=0; g=1")
}

// syncAcksScenario: POST /sync/acks's refusals in Kotlin's order (the session, a native ringing device, the body, the batch
// size) and what event ACKs and apply reports record: the delivery ACK (an APPLIED one kept), the device's apply evidence
// for a definition event (its applied revision at most the alarm's), and apply reports of readable alarms and existing
// revisions only; the rest is counted as ignored.
func syncAcksScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	s.Advance(time.Second)
	desk := s.Do("alice signs in a desktop", 201, post("/devices", deviceBody("dev:alice", "inst-alice-02", "DESKTOP", `,"alarmEnabled":true`)))
	desktop, desktopID := bearer(desk.Field("session.sessionToken")), desk.Field("device.deviceId")
	s.Advance(time.Second)
	quiet := bearer(s.Do("alice signs in a quiet android", 201, post("/devices", deviceBody("dev:alice", "inst-alice-03", "ANDROID",
		`,"alarmEnabled":false`))).Field("session.sessionToken"))
	s.Advance(time.Second)
	iphone := bearer(s.Do("alice signs in an iPhone", 201, post("/devices", deviceBody("dev:alice", "inst-alice-04", "IOS",
		`,"alarmEnabled":true`))).Field("session.sessionToken"))
	w := browser(s, "Firefox", "dev:alice")

	acks := func(label string, want int, body string, h ...[2]string) Resp {
		s.t.Helper()
		return s.expect(label, want, post("/sync/acks", body, h...))
	}
	acks("acks without a session", 401, `{}`)
	acks("acks from a browser without csrf", 403, `{}`, cookie(w.cookie))
	acks("acks from a browser", 403, `{}`, w.noKey()...)
	acks("acks from a quiet android", 403, `{}`, quiet)
	acks("acks from a quiet android, broken body", 403, `{`, quiet)
	acks("acks from an iPhone", 403, `{}`, iphone)
	acks("acks with a broken body", 400, `{`, a.auth)
	acks("acks with an empty body", 400, ``, a.auth)
	acks("acks with acks null", 400, `{"acks":null}`, a.auth)
	acks("acks with an unknown member", 400, `{"acks":[],"extra":1}`, a.auth)
	acks("acks with an array", 400, `[]`, a.auth)
	acks("acks with an unknown status", 400, ackOf(aid(1), "DONE", ""), a.auth)
	acks("acks with a numeric revision", 400, ackOf(aid(1), "APPLIED", `,"appliedRevision":1`), a.auth)
	counted(s, acks("acks with nothing", 200, `{}`, a.auth), "nothing", "0/0/0/0")
	counted(s, acks("acks with empty lists", 200, `{"acks":[],"executions":[],"alarms":[]}`, a.auth), "empty lists", "0/0/0/0")
	many := func(n int, item string) string {
		return "[" + strings.TrimSuffix(strings.Repeat(item+",", n), ",") + "]"
	}
	unknown := fmt.Sprintf(`{"eventId":%q,"status":"RECEIVED"}`, aid(1))
	counted(s, acks("acks with 100 acks", 200, `{"acks":`+many(100, unknown)+`}`, a.auth), "100 acks", "0/0/100/0")
	acks("acks with 101 acks", 400, `{"acks":`+many(101, unknown)+`}`, a.auth)
	acks("acks with 101 acks and an unknown member", 400, `{"acks":`+many(101, unknown)+`,"x":[]}`, a.auth)
	report := fmt.Sprintf(`{"occurrenceId":%q,"alarmId":%q,"scheduleVersion":"1","plannedAt":"2026-12-22T22:30:00Z","status":"RINGING","executionSeq":"1"}`,
		aid(1), aid(2))
	acks("acks with 101 executions", 400, `{"executions":`+many(101, report)+`}`, a.auth)
	acks("acks with 101 apply reports", 400, `{"alarms":`+many(101, fmt.Sprintf(`{"alarmId":%q,"appliedRevision":"1"}`, aid(2)))+`}`, a.auth)

	// Event ACKs of alice's definition events from her desktop.
	s.Advance(time.Second)
	x := s.Do("alice creates X", 201, post("/alarms", personal("X", daily), a.auth, key("ack-key-0001"))).Field("definition.alarmId")
	bobs := s.Do("bob creates his", 201, post("/alarms", personal("Bob's", daily), b.auth, key("ack-key-0002"))).Field("definition.alarmId")
	log := syncOf(s, "the desktop's log", "", desktop)
	upsert := log.Events[0].EventID
	bobsEvent := syncOf(s, "bob's log", "", b.auth).Events[0].EventID
	state := func(label, want string) {
		s.t.Helper()
		got := s.Stored(`SELECT status || ' ' || revision || ' ' || coalesce(applied_revision::text, '-') FROM device_alarm_acks
			WHERE device_id = $1::uuid AND alarm_id = $2::uuid`, desktopID, x)
		got += " / " + s.Stored(`SELECT status || ' ' || coalesce(applied_revision::text, '-') || ' ' || coalesce(reason, '-') FROM delivery_acks
			WHERE device_id = $1::uuid AND event_id = $2::uuid`, desktopID, upsert)
		s.assert(label, got, want)
	}
	s.Advance(time.Second)
	counted(s, acks("ack received", 200, ackOf(upsert, "RECEIVED", ""), desktop), "ack received", "1/0/0/0")
	state("after received", "RECEIVED 1 - / RECEIVED - -")
	s.Do("X's devices after received", 200, get("/alarms/"+x+"/devices", a.auth))
	s.Advance(time.Second)
	counted(s, acks("ack applied past the revision", 200, ackOf(upsert, "APPLIED", `,"appliedRevision":"5"`), desktop), "ack applied", "1/0/0/0")
	state("after applied", "APPLIED 1 1 / APPLIED 5 -")
	s.Advance(time.Second)
	counted(s, acks("ack failed after applied", 200, ackOf(upsert, "FAILED", `,"reason":"`+strings.Repeat("r", 70)+`"`), desktop), "ack failed", "1/0/0/0")
	state("after failed", "FAILED 1 1 / APPLIED 5 -")
	s.Do("X's devices after failed", 200, get("/alarms/"+x+"/devices", a.auth))
	s.Switch()
	s.Advance(time.Second)
	counted(s, acks("ack nobody's events", 200, `{"acks":[`+strings.Join([]string{
		fmt.Sprintf(`{"eventId":%q,"status":"APPLIED"}`, strings.ToUpper(upsert)),
		`{"eventId":"not-an-id","status":"APPLIED"}`,
		fmt.Sprintf(`{"eventId":%q,"status":"APPLIED"}`, bobsEvent),
		fmt.Sprintf(`{"eventId":%q,"status":"APPLIED"}`, aid(9)),
	}, ",")+`]}`, desktop), "nobody's events", "0/0/4/0")
	// The phone: its first ACK cuts a long reason to 64 UTF-16 units, through an emoji's surrogate pair.
	phoneAck := func(label, eventID, status, extra, want string) {
		s.t.Helper()
		counted(s, acks(label, 200, ackOf(eventID, status, extra), a.auth), label, want)
	}
	phoneAck("the phone's first ack", upsert, "STALE", `,"reason":"`+strings.Repeat("a", 63)+`😀b"`, "1/0/0/0")
	s.assert("the cut reason", s.Stored(`SELECT reason FROM delivery_acks WHERE device_id = $1::uuid AND event_id = $2::uuid`, a.device, upsert),
		strings.Repeat("a", 63)+"?")
	phoneAck("the phone applies revision 0", upsert, "APPLIED", `,"appliedRevision":"0"`, "1/0/0/0")
	s.assert("revision 0", s.Stored(`SELECT status || ' ' || coalesce(applied_revision::text, '-') FROM device_alarm_acks
		WHERE device_id = $1::uuid AND alarm_id = $2::uuid`, a.device, x), "APPLIED -")
	// After an edit and the deletion: the earlier event's ACK keeps the later revision's state, the deletion's is evidence too.
	s.Advance(time.Second)
	s.Do("edit X", 200, patch("/alarms/"+x, alarmEdit("X2", daily, "1"), a.auth, key("ack-key-0003")))
	s.Advance(time.Second)
	counted(s, acks("ack the edit", 200, ackOf(syncOf(s, "the desktop's log after the edit", "?cursor="+log.NextCursor, desktop).Events[0].EventID,
		"APPLIED", ""), desktop), "ack the edit", "1/0/0/0")
	state("after the edit's ack", "APPLIED 2 2 / APPLIED 5 -")
	s.Advance(time.Second)
	counted(s, acks("ack the first event again", 200, ackOf(upsert, "UNSUPPORTED", ""), desktop), "ack the first again", "1/0/0/0")
	state("the first event's late ack", "APPLIED 2 2 / APPLIED 5 -")
	s.Advance(time.Second)
	s.Do("delete X", 200, del("/alarms/"+x+"?baseRevision=2", a.auth, key("ack-key-0004")))
	deletion := syncOf(s, "the deletion", "?cursor="+log.NextCursor, desktop)
	counted(s, acks("ack the deletion", 200, ackOf(deletion.Events[len(deletion.Events)-1].EventID, "APPLIED", ""), desktop), "ack the deletion", "1/0/0/0")
	state("after the deletion's ack", "APPLIED 3 3 / APPLIED 5 -")

	// Apply reports (after a snapshot there is no event to ACK).
	s.Advance(time.Second)
	y := s.Do("alice creates Y", 201, post("/alarms", personal("Y", daily), a.auth, key("ack-key-0005"))).Field("definition.alarmId")
	counted(s, acks("apply reports", 200, `{"alarms":[`+strings.Join([]string{
		fmt.Sprintf(`{"alarmId":%q,"appliedRevision":"1"}`, y),
		fmt.Sprintf(`{"alarmId":%q,"appliedRevision":"0"}`, y),
		fmt.Sprintf(`{"alarmId":%q,"appliedRevision":"2"}`, y),
		fmt.Sprintf(`{"alarmId":%q,"appliedRevision":"1"}`, strings.ToUpper(y)),
		fmt.Sprintf(`{"alarmId":%q,"appliedRevision":"1"}`, bobs),
		fmt.Sprintf(`{"alarmId":%q,"appliedRevision":"3"}`, x),
		`{"alarmId":"nope","appliedRevision":"1"}`,
		fmt.Sprintf(`{"alarmId":%q,"appliedRevision":"1"}`, aid(7)),
	}, ",")+`]}`, desktop), "apply reports", "0/0/6/2")
	s.Do("Y's devices", 200, get("/alarms/"+y+"/devices", a.auth))
	acks("apply report with a fractional revision", 400, applyReport(y, "1.0"), desktop)
	acks("apply report with a revision past 2^63 − 1", 400, applyReport(y, "9223372036854775808"), desktop)
	s.Do("the devices with their counts", 200, get("/devices", a.auth))
}

// syncExecutionsScenario: execution reports (Actions.kt recordExecution) and the group reach a RINGING one is answered with
// (groupReach): the occurrence verified by the server's own planning, nothing before its planned time less 5 minutes or a
// day past its expiry, a lower executionSeq kept out, the reach only while the occurrence is open, for a member who takes
// part, at most 20 a minute.
func syncExecutionsScenario(s *S) {
	fam, a, b, c, d := family(s)
	s.Advance(time.Second)
	gid := s.Do("alice creates Family", 201, post("/alarms", groupAlarmIn(fam, "Family"), a.auth, key("exe-key-0001"))).Field("definition.alarmId")
	mine := s.Do("alice creates Mine", 201, post("/alarms", personal("Mine", daily), a.auth, key("exe-key-0002"))).Field("definition.alarmId")
	grant := func(label string, p person, dismissScope, snoozeScope string, k string) {
		s.t.Helper()
		base := baseOf(s.Do(label+": read", 200, get("/alarms/"+gid, p.auth)))
		s.Advance(time.Second)
		s.Do(label, 200, put("/alarms/"+gid+"/participation", participation(true, 5, dismissScope, snoozeScope, dismissScope == cg,
			snoozeScope == cg, base, `,"consentConfirmed":true`), p.auth, key(k)))
	}
	grant("alice grants both", a, cg, cg, "exe-key-0003")
	grant("bob grants both", b, cg, cg, "exe-key-0004")
	grant("carol grants dismiss", c, cg, self, "exe-key-0005")
	const planned = "2026-12-22T22:30:00Z"
	o, om := occ(s, gid, planned), occ(s, mine, planned)
	names := map[string]string{a.id: "alice", b.id: "bob", c.id: "carol", d.id: "dave"}
	ring := func(label string, p person, occurrence, alarm string, seq int, want string, extra ...string) {
		s.t.Helper()
		body := ringingReport(occurrence, alarm, planned, seq, "cycle-"+names[p.id])
		if len(extra) > 0 {
			body = executionReport(occurrence, alarm, "1", planned, extra[0], seq, extra[1])
		}
		counted(s, s.Do(label, 200, post("/sync/acks", body, p.auth)), label, want)
	}
	row := func(label string, p person, occurrence, want string) {
		s.t.Helper()
		s.assert(label, s.Stored(`SELECT status || ' ' || execution_seq || ' ' || coalesce(ringing_cycle_id, '-') || ' ' ||
			coalesce(started_at::text, '-') || ' ' || coalesce(reason, '-') || ' ' || coalesce(applied_revision::text, '-') || ' ' || reported_at
			FROM device_executions WHERE device_id = $1::uuid AND occurrence_id = $2::uuid`, p.device, occurrence), want)
	}

	at(s, "2026-12-22T22:24:59Z")
	ring("alice rings too early", a, o, gid, 1, "0/0/1/0")
	s.assert("the occurrence too early", s.Stored(`SELECT count(*)::text FROM occurrences`), "0")
	at(s, "2026-12-22T22:25:00Z")
	ring("alice rings 5 minutes early", a, o, gid, 1, "0/1/0/0 reach dismiss=true snooze=true")
	row("alice's report", a, o, "RINGING 1 cycle-alice - - - 2026-12-22 22:25:00+00")
	ring("alice's lower executionSeq", a, o, gid, 0, "0/1/0/0 reach dismiss=true snooze=true")
	row("alice's report kept", a, o, "RINGING 1 cycle-alice - - - 2026-12-22 22:25:00+00")
	at(s, "2026-12-22T22:30:05Z")
	ring("alice snoozed", a, o, gid, 2, "0/1/0/0", "SNOOZED", `,"startedAt":"2026-12-22T22:30:00.0000005Z","reason":"`+strings.Repeat("é", 65)+`","appliedRevision":"1"`)
	row("alice's snoozed report", a, o, "SNOOZED 2 - 2026-12-22 22:30:00.000001+00 "+strings.Repeat("é", 64)+" 1 2026-12-22 22:30:05+00")
	ring("bob rings", b, o, gid, 1, "0/1/0/0 reach dismiss=true snooze=true")
	ring("carol rings", c, o, gid, 1, "0/1/0/0 reach dismiss=true snooze=false")
	ring("dave rings without taking part", d, o, gid, 1, "0/1/0/0")
	ring("alice rings her own alarm", a, om, mine, 1, "0/1/0/0")
	// Reports the server's planning does not make, or of an alarm she cannot read.
	bad := func(label, body string) {
		s.t.Helper()
		counted(s, s.Do(label, 200, post("/sync/acks", body, a.auth)), label, "0/0/1/0")
	}
	bad("another occurrence's id", executionReport(om, gid, "1", planned, "RINGING", 3, ""))
	bad("an upper-case occurrence id", executionReport(strings.ToUpper(o), gid, "1", planned, "RINGING", 3, ""))
	bad("an upper-case alarm id", executionReport(o, strings.ToUpper(gid), "1", planned, "RINGING", 3, ""))
	bad("schedule version 2", executionReport(o, gid, "2", planned, "RINGING", 3, ""))
	bad("a second off", executionReport(o, gid, "1", "2026-12-22T22:30:01Z", "RINGING", 3, ""))
	bad("the next day's id", executionReport(o, gid, "1", "2026-12-23T22:30:00Z", "RINGING", 3, ""))
	bad("bob's alarm", executionReport(o, aid(5), "1", planned, "RINGING", 3, ""))
	bad("a bad alarm id", executionReport(o, "nope", "1", planned, "RINGING", 3, ""))
	s.expect("report with an unknown status", 400, post("/sync/acks", executionReport(o, gid, "1", planned, "RANG", 3, ""), a.auth))
	s.expect("report with a bad plannedAt", 400, post("/sync/acks", executionReport(o, gid, "1", "2026-12-22 22:30:00Z", "RINGING", 3, ""), a.auth))
	s.expect("report without an executionSeq", 400, post("/sync/acks", fmt.Sprintf(`{"executions":[{"occurrenceId":%q,"alarmId":%q,
		"scheduleVersion":"1","plannedAt":%q,"status":"RINGING"}]}`, o, gid, planned), a.auth))
	s.Switch()

	// Twenty reach answers a minute (alice's two at 22:25 are past): the twenty-first report gets none.
	at(s, "2026-12-22T22:31:00Z")
	for i := 0; i < 20; i++ {
		ring(fmt.Sprintf("alice rings, beat %d", i+1), a, o, gid, 10+i, "0/1/0/0 reach dismiss=true snooze=true")
	}
	ring("alice rings, beat 21", a, o, gid, 30, "0/1/0/0")
	at(s, "2026-12-22T22:32:00Z")
	ring("alice rings a minute later", a, o, gid, 31, "0/1/0/0 reach dismiss=true snooze=true")
	// Bob dismisses: alice's dismiss would reach carol still; carol's reaches alice; a snooze nobody but alice.
	s.Do("bob dismisses", 200, post("/occurrences/"+o+"/actions", action(aid(1), "DISMISS", self, "0", "2026-12-22T22:32:00Z", ""), b.auth, key("exe-key-0010")))
	ring("alice rings after bob's dismiss", a, o, gid, 32, "0/1/0/0 reach dismiss=true snooze=false")
	ring("carol rings after bob's dismiss", c, o, gid, 2, "0/1/0/0 reach dismiss=true snooze=false")
	// Bob takes his consent back: alice's group actions now reach only carol, and her snooze nobody.
	s.Advance(time.Second)
	s.Do("carol revokes both", 200, post("/alarms/"+gid+"/consents/revoke", `{"type":"BOTH"}`, c.auth, key("exe-key-0011")))
	ring("alice rings after carol's revocation", a, o, gid, 33, "0/1/0/0 reach dismiss=false snooze=false")
	// At the expiry the report still counts (a day more), with no reach.
	at(s, "2026-12-22T23:30:00Z")
	ring("alice rings at the expiry", a, o, gid, 34, "0/1/0/0")
	at(s, "2026-12-23T23:29:59Z")
	ring("alice reports a day after the expiry, less a second", a, o, gid, 35, "0/1/0/0", "STOPPED", "")
	at(s, "2026-12-23T23:30:00Z")
	ring("alice reports a day after the expiry", a, o, gid, 36, "0/0/1/0", "STOPPED", "")
	row("alice's last report", a, o, "STOPPED 35 - - - - 2026-12-23 23:29:59+00")
}

// applyCommands is a phone applying the control commands its log holds (GET /sync, then POST /sync/acks APPLIED for each
// event with an effect): want is their types.
func applyCommands(s *S, label string, p person, want string) {
	s.t.Helper()
	var acks, types []string
	for _, e := range syncOf(s, label+": sync", "", p.auth).Events {
		if e.EffectID != "" {
			acks = append(acks, fmt.Sprintf(`{"eventId":%q,"status":"APPLIED"}`, e.EventID))
			types = append(types, e.Type)
		}
	}
	s.assert(label+": commands", strings.Join(types, " "), want)
	counted(s, s.Do(label, 200, post("/sync/acks", `{"acks":[`+strings.Join(acks, ",")+`]}`, p.auth)), label, fmt.Sprintf("%d/0/0/0", len(acks)))
}
