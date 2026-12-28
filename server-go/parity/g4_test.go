//go:build parity

package parity

import (
	"encoding/json"
	"fmt"
	"strings"
	"time"
)

// G4 part 1 (docs/server-go-plan.md 5): alarm definitions (create, read, list, edit, delete), imports, participation and
// consent revocation, device bindings, and each device's apply state. Groups have no route before G4 part 2, so the group
// alarms' scenario writes its groups and memberships directly (S.Exec, the same statement in every mode). The expected
// statuses are the Kotlin server's (Routes.kt, service/Alarms.kt); the comparison checks the rest.
//
// Alarm IDs are random (UUID.randomUUID there, uuid.New here) and a list is ordered by ID: a listed page holds at most one
// alarm with a random ID, the others are imported under fixed IDs below (lowID) or above (highID) any random one, so the
// order does not depend on the run.
var g4Part1 = []scenario{
	{name: "alarms", cross: true, run: alarmsScenario},
	{name: "alarm-list", cross: true, run: alarmListScenario},
	{name: "alarm-limits", cross: true, run: alarmLimitsScenario},
	{name: "imports", cross: true, run: importsScenario},
	{name: "participation", cross: true, run: participationScenario},
	{name: "group-alarms", cross: true, run: groupAlarmsScenario},
	{name: "bindings", cross: true, run: bindingsScenario},
	{name: "apply-states", cross: true, run: applyStatesScenario},
	{name: "apply-state-gaps", cross: true, run: applyStateGapsScenario},
	{name: "repeated-members", run: repeatedMembersScenario},
	// README 알려진 차이 17 for alarms: the SystemV/* names only Kotlin takes, each side pinned on its own (first).
	{name: "alarm-zones/kotlin", first: "K", run: alarmZones(onlyKotlinZones, nil)},
	{name: "alarm-zones/go", first: "G", run: alarmZones(nil, onlyKotlinZones)},
	// The four names Go's tzdb list has and java.time lacks: both refuse them on every alarm write until S10 (user decision
	// 2026-12-28), strictly.
	{name: "alarm-zones-refused-until-s10", cross: true, run: alarmZonesUntilS10},
	// What Kotlin stored Go reads, moves to a zone both take and deletes, strictly.
	{name: "alarm-zone-stored-by-kotlin", cross: true, first: "K", run: alarmZoneStored("SystemV/EST5")},
	// Why Go refuses the four (CI #96): Kotlin reads an alarm's zone into a ScheduleRule at load, so one alarm in such a zone
	// makes its reads, its edits, its deletion, the user's whole list and their device list 400 there. No server writes one
	// now; each side pinned on a planted zone.
	{name: "alarm-zone-unreadable/kotlin", first: "K", run: alarmZoneUnreadable(400)},
	{name: "alarm-zone-unreadable/go", first: "G", run: alarmZoneUnreadable(200)},
	// A group alarm in EST reaches every member's list there, and the device list of those who take part.
	{name: "alarm-zone-unreadable-group/kotlin", first: "K", run: alarmZoneUnreadableGroup(400)},
	{name: "alarm-zone-unreadable-group/go", first: "G", run: alarmZoneUnreadableGroup(200)},
	// A title-only edit sends the schedule again: an alarm whose stored zone this side refuses cannot be renamed here.
	{name: "alarm-zone-rename/kotlin", first: "K", run: alarmZoneRename(200)},
	{name: "alarm-zone-rename/go", first: "G", run: alarmZoneRename(400)},
}

// g4Refusals is the error code of every refusal the G4 scenarios expect, by label (service/Alarms.kt, Routes.kt, Http.kt).
var g4Refusals = map[string]string{
	"create without a session":                     "UNAUTHENTICATED",
	"create without a key":                         "IDEMPOTENCY_KEY_REQUIRED",
	"create with an unknown member":                "INVALID_REQUEST",
	"create without a title":                       "INVALID_REQUEST",
	"create with a null title":                     "INVALID_REQUEST",
	"create with an unknown scope":                 "INVALID_REQUEST",
	"create with a group":                          "PERSONAL_ALARM_HAS_NO_GROUP",
	"create with a bad rule and a group":           "INVALID_REQUEST",
	"create a group alarm without a group":         "GROUP_REQUIRED",
	"create a group alarm in an upper-case group":  "GROUP_REQUIRED",
	"create a group alarm in a bad group":          "GROUP_REQUIRED",
	"create a group alarm in an unknown group":     "NOT_FOUND",
	"create with weekdays 128":                     "INVALID_REQUEST",
	"create with negative weekdays":                "INVALID_REQUEST",
	"create with a bad local time":                 "INVALID_REQUEST",
	"create with local time 24:00":                 "INVALID_REQUEST",
	"create with a bad start date":                 "INVALID_REQUEST",
	"create with a bad zone":                       "INVALID_REQUEST",
	"create a one-off with an end date":            "INVALID_REQUEST",
	"create with an end before the start":          "INVALID_REQUEST",
	"create with a null enabled":                   "INVALID_REQUEST",
	"create with a blank title":                    "INVALID_REQUEST",
	"create with 81 code points":                   "INVALID_REQUEST",
	"create replayed with another body":            "IDEMPOTENCY_CONFLICT",
	"get without a session":                        "UNAUTHENTICATED",
	"get bob's alarm":                              "NOT_FOUND",
	"get a bad id":                                 "NOT_FOUND",
	"edit an alarm with a bad body and a bad id":   "INVALID_REQUEST",
	"edit a bad alarm id":                          "NOT_FOUND",
	"edit bob's alarm":                             "NOT_FOUND",
	"edit bob's alarm with a bad rule":             "NOT_FOUND",
	"edit without a base revision":                 "INVALID_REQUEST",
	"edit with a numeric base revision":            "INVALID_REQUEST",
	"edit on a stale revision":                     "REVISION_CONFLICT",
	"edit with a bad rule on a stale revision":     "INVALID_REQUEST",
	"edit with a blank title on a stale revision":  "REVISION_CONFLICT",
	"edit with a blank title":                      "INVALID_REQUEST",
	"delete without a base revision":               "BASE_REVISION_REQUIRED",
	"delete with a base revision of 01":            "BASE_REVISION_REQUIRED",
	"delete with a negative base revision":         "BASE_REVISION_REQUIRED",
	"delete a bad id without a base revision":      "NOT_FOUND",
	"delete bob's alarm":                           "NOT_FOUND",
	"delete without a key":                         "IDEMPOTENCY_KEY_REQUIRED",
	"delete on a stale revision":                   "REVISION_CONFLICT",
	"delete again":                                 "ALARM_DELETED",
	"delete replayed with another query":           "IDEMPOTENCY_CONFLICT",
	"edit the deleted alarm":                       "ALARM_DELETED",
	"devices of bob's alarm":                       "NOT_FOUND",
	"list with limit 0":                            "INVALID_LIMIT",
	"list with limit 101":                          "INVALID_LIMIT",
	"list with limit abc":                          "INVALID_LIMIT",
	"list with an empty limit":                     "INVALID_LIMIT",
	"list with limit 1.0":                          "INVALID_LIMIT",
	"list with a bad cursor":                       "NOT_FOUND",
	"list with a cursor in braces":                 "NOT_FOUND",
	"list without a session":                       "UNAUTHENTICATED",
	"the 101st alarm":                              "ALARM_LIMIT_EXCEEDED",
	"a new import item at the limit":               "ALARM_LIMIT_EXCEEDED",
	"import 101 alarms":                            "INVALID_IMPORT",
	"import without a key":                         "IDEMPOTENCY_KEY_REQUIRED",
	"import with a bad import id":                  "INVALID_IMPORT_ID",
	"import with an upper-case import id":          "INVALID_IMPORT_ID",
	"import nothing":                               "INVALID_IMPORT",
	"import a local id of 65 units":                "INVALID_LOCAL_ALARM_ID",
	"import an empty local id":                     "INVALID_LOCAL_ALARM_ID",
	"import schedule version 0":                    "INVALID_SCHEDULE_VERSION",
	"import schedule version -1":                   "INVALID_REQUEST",
	"import a numeric schedule version":            "INVALID_REQUEST",
	"import snooze 7":                              "INVALID_SNOOZE_MINUTES",
	"import an unknown sound":                      "INVALID_SOUND",
	"import a bad rule":                            "INVALID_REQUEST",
	"import a blank title":                         "INVALID_REQUEST",
	"import an effective time without seconds":     "INVALID_REQUEST",
	"import a bad version and a bad sound":         "INVALID_SCHEDULE_VERSION",
	"import a long local id and a bad version":     "INVALID_LOCAL_ALARM_ID",
	"import a good item and a bad one":             "INVALID_SOUND",
	"import replayed with another body":            "IDEMPOTENCY_CONFLICT",
	"participation without a key":                  "IDEMPOTENCY_KEY_REQUIRED",
	"participation without a base revision":        "INVALID_REQUEST",
	"participation with an unknown scope":          "INVALID_REQUEST",
	"participation on a bad id":                    "NOT_FOUND",
	"participation on bob's alarm":                 "NOT_FOUND",
	"participation on a stale revision":            "REVISION_CONFLICT",
	"participation on a stale revision, snooze 7":  "REVISION_CONFLICT",
	"participation opting out of a personal alarm": "PERSONAL_ALWAYS_PARTICIPATES",
	"participation opting out, snooze 7":           "PERSONAL_ALWAYS_PARTICIPATES",
	"participation granting on a personal alarm":   "PERSONAL_SELF_ONLY",
	"participation widening a personal alarm":      "PERSONAL_SELF_ONLY",
	"participation with snooze 7":                  "INVALID_SNOOZE_MINUTES",
	"participation with an unknown sound":          "INVALID_SOUND",
	"participation on a deleted alarm":             "ALARM_DELETED",
	"revoke without a key":                         "IDEMPOTENCY_KEY_REQUIRED",
	"revoke with an unknown type":                  "INVALID_REQUEST",
	"revoke on bob's alarm":                        "NOT_FOUND",
	"bob creates a group alarm":                    "ROLE_REQUIRED",
	"dave creates a group alarm":                   "NOT_FOUND",
	"dave gets the group alarm":                    "NOT_FOUND",
	"bob edits the group alarm":                    "ROLE_REQUIRED",
	"bob deletes the group alarm":                  "ROLE_REQUIRED",
	"bob grants without confirming":                "CONSENT_CONFIRMATION_REQUIRED",
	"bob widens without consent":                   "CONSENT_REQUIRED",
	"bob grants from a browser":                    "WEB_GRANT_NOT_SUPPORTED",
	"bob widens from a browser":                    "WEB_GRANT_NOT_SUPPORTED",
	"bob opts in on a stale revision":              "REVISION_CONFLICT",
	"bob binds without taking part":                "PARTICIPATION_REQUIRED",
	"create in the archived group":                 "GROUP_ARCHIVED",
	"edit in the archived group":                   "GROUP_ARCHIVED",
	"the 51st group alarm":                         "GROUP_ALARM_LIMIT_EXCEEDED",
	"carol after leaving":                          "NOT_FOUND",
	"bind without a key":                           "IDEMPOTENCY_KEY_REQUIRED",
	"bind without a base revision":                 "INVALID_REQUEST",
	"bind on a bad device":                         "NOT_FOUND",
	"bind on bob's device":                         "NOT_FOUND",
	"bind on a browser":                            "WEB_CANNOT_RECEIVE_ALARMS",
	"bind on a browser and bob's alarm":            "WEB_CANNOT_RECEIVE_ALARMS",
	"bind bob's alarm":                             "NOT_FOUND",
	"bind a bad alarm id":                          "NOT_FOUND",
	"bind on a stale revision":                     "REVISION_CONFLICT",
	"bind a deleted alarm":                         "ALARM_DELETED",
	"bind on the removed device":                   "NOT_FOUND",
	"rename the planted alarm":                     "INVALID_REQUEST",
	"get the alarm in EST":                         "INVALID_REQUEST",
	"list with an alarm in EST":                    "INVALID_REQUEST",
	"devices with an alarm in EST":                 "INVALID_REQUEST",
	"move the alarm in EST":                        "INVALID_REQUEST",
	"delete the alarm in EST":                      "INVALID_REQUEST",
	"create with a bogus scope repeated":           "INVALID_REQUEST",
	"create with a bad schedule repeated":          "INVALID_REQUEST",
	"create with a bad local time repeated":        "INVALID_REQUEST",
	"create with weekdays out of range repeated":   "INVALID_REQUEST",
	"create with a bad start date repeated":        "INVALID_REQUEST",
	"create with a null title repeated":            "INVALID_REQUEST",
	"edit with a bad base revision repeated":       "INVALID_REQUEST",
	"participation with a bogus scope repeated":    "INVALID_REQUEST",
	"import with a bad effective time repeated":    "INVALID_REQUEST",
	"bob gets the group alarm in EST":              "INVALID_REQUEST",
	"alice's list with a group alarm in EST":       "INVALID_REQUEST",
	"bob's list with a group alarm in EST":         "INVALID_REQUEST",
	"carol's list with a group alarm in EST":       "INVALID_REQUEST",
	"bob's devices with a group alarm in EST":      "INVALID_REQUEST",
}

func init() {
	for label, code := range g4Refusals {
		if old, ok := refusals[label]; ok && old != code {
			panic(fmt.Sprintf("refusal %q has the codes %s and %s", label, old, code))
		}
		refusals[label] = code
	}
}

const (
	groupID   = "00000000-0000-4000-8000-00000000a001"
	importID  = "00000000-0000-4000-8000-00000000c001"
	importID2 = "00000000-0000-4000-8000-00000000c002"
)

// lowID and highID are fixed alarm IDs below and above any random one.
func lowID(n int) string  { return fmt.Sprintf("00000000-0000-4000-8000-%012x", n) }
func highID(n int) string { return fmt.Sprintf("ffffffff-ffff-4fff-bfff-%012x", 0xfffffff00000+n) }

// person is one enrolled user signed in on an Android device that receives alarms.
type person struct {
	auth       [2]string
	device, id string
}

func signUp(s *S, subject, name string) person {
	s.Do("enroll "+name, 200, post("/account/enroll", enrollBody("dev:"+subject, name, "")))
	r := s.Do("sign in "+name, 201, post("/devices", deviceBody("dev:"+subject, "inst-"+subject+"-01", "ANDROID",
		`,"alarmEnabled":true,"pushToken":"push-token-`+subject+`-000001"`)))
	return person{auth: bearer(r.Field("session.sessionToken")), device: r.Field("device.deviceId"), id: r.Field("session.userId")}
}

func rule(localTime string, weekdays int, zone, start, extra string) string {
	return fmt.Sprintf(`{"localTime":%q,"weekdays":%d,"zoneId":%q,"startDate":%q%s}`, localTime, weekdays, zone, start, extra)
}

var daily = rule("07:30", 127, "Asia/Seoul", "2026-12-22", "")

func personal(title, schedule string) string {
	return fmt.Sprintf(`{"scope":"PERSONAL","title":%q,"schedule":%s}`, title, schedule)
}

func groupAlarm(title, schedule string) string {
	return fmt.Sprintf(`{"scope":"GROUP","groupId":%q,"title":%q,"schedule":%s}`, groupID, title, schedule)
}

// revisionOf is the alarm revision an AlarmDto answer holds.
func revisionOf(r Resp) string { return r.Field("definition.revision") }

func alarmEdit(title, schedule, base string) string {
	return fmt.Sprintf(`{"title":%q,"schedule":%s,"baseRevision":%q}`, title, schedule, base)
}

func participation(optedIn bool, snooze int, dismissScope, snoozeScope string, dismiss, snoozeAllowed bool, base, extra string) string {
	return fmt.Sprintf(`{"optedIn":%t,"snoozeMinutes":%d,"dismissScope":%q,"snoozeScope":%q,"allowRemoteDismiss":%t,`+
		`"allowRemoteSnooze":%t,"baseRevision":%q%s}`, optedIn, snooze, dismissScope, snoozeScope, dismiss, snoozeAllowed, base, extra)
}

func selfOnly(optedIn bool, snooze int, base, extra string) string {
	return participation(optedIn, snooze, "SELF_DEVICES", "SELF_DEVICES", false, false, base, extra)
}

func importItem(local, title, version, effective, schedule, extra string) string {
	return fmt.Sprintf(`{"localAlarmId":%q,"title":%q,"scheduleVersion":%q,"effectiveAt":%q,"schedule":%s%s}`,
		local, title, version, effective, schedule, extra)
}

func importBody(id string, items ...string) string {
	return fmt.Sprintf(`{"importId":%q,"alarms":[%s]}`, id, strings.Join(items, ","))
}

func alarmsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	create := func(label string, want int, body, k string) Resp {
		return s.expect(label, want, post("/alarms", body, a.auth, key(k)))
	}
	s.expect("create without a session", 401, post("/alarms", personal("Wake", daily), key("alarm-key-0000")))
	s.expect("create without a key", 400, post("/alarms", personal("Wake", daily), a.auth))
	create("create with an unknown member", 400, `{"scope":"PERSONAL","title":"Wake","schedule":`+daily+`,"color":1}`, "alarm-key-0001")
	create("create without a title", 400, `{"scope":"PERSONAL","schedule":`+daily+`}`, "alarm-key-0001")
	create("create with a null title", 400, `{"scope":"PERSONAL","title":null,"schedule":`+daily+`}`, "alarm-key-0001")
	create("create with an unknown scope", 400, `{"scope":"SHARED","title":"Wake","schedule":`+daily+`}`, "alarm-key-0001")
	// The rule is read first, then the scope, the title last (Alarms.kt create, AlarmDefinition's require).
	create("create with a group", 400, `{"scope":"PERSONAL","groupId":"`+otherUser+`","title":"","schedule":`+daily+`}`, "alarm-key-0001")
	create("create with a bad rule and a group", 400, `{"scope":"PERSONAL","groupId":"`+otherUser+`","title":"Wake","schedule":`+
		rule("07:30", 128, "Asia/Seoul", "2026-12-22", "")+`}`, "alarm-key-0001")
	create("create a group alarm without a group", 400, `{"scope":"GROUP","title":"Wake","schedule":`+daily+`}`, "alarm-key-0001")
	create("create a group alarm in an upper-case group", 400, `{"scope":"GROUP","groupId":"`+strings.ToUpper(groupID)+`","title":"Wake","schedule":`+daily+`}`, "alarm-key-0001")
	create("create a group alarm in a bad group", 400, `{"scope":"GROUP","groupId":"nope","title":"Wake","schedule":`+daily+`}`, "alarm-key-0001")
	create("create a group alarm in an unknown group", 404, groupAlarm("Wake", daily), "alarm-key-0001")
	create("create with weekdays 128", 400, personal("Wake", rule("07:30", 128, "Asia/Seoul", "2026-12-22", "")), "alarm-key-0001")
	create("create with negative weekdays", 400, personal("Wake", rule("07:30", -1, "Asia/Seoul", "2026-12-22", "")), "alarm-key-0001")
	create("create with a bad local time", 400, personal("Wake", rule("7:30", 127, "Asia/Seoul", "2026-12-22", "")), "alarm-key-0001")
	create("create with local time 24:00", 400, personal("Wake", rule("24:00", 127, "Asia/Seoul", "2026-12-22", "")), "alarm-key-0001")
	create("create with a bad start date", 400, personal("Wake", rule("07:30", 127, "Asia/Seoul", "2026-02-30", "")), "alarm-key-0001")
	create("create with a bad zone", 400, personal("Wake", rule("07:30", 127, "Mars/Olympus", "2026-12-22", "")), "alarm-key-0001")
	create("create a one-off with an end date", 400, personal("Wake", rule("07:30", 0, "Asia/Seoul", "2026-12-22", `,"endDate":"2026-12-22"`)), "alarm-key-0001")
	create("create with an end before the start", 400, personal("Wake", rule("07:30", 127, "Asia/Seoul", "2026-12-22", `,"endDate":"2026-12-21"`)), "alarm-key-0001")
	create("create with a null enabled", 400, personal("Wake", rule("07:30", 127, "Asia/Seoul", "2026-12-22", `,"enabled":null`)), "alarm-key-0001")
	create("create with a blank title", 400, personal("", daily), "alarm-key-0001")
	create("create with 81 code points", 400, personal(strings.Repeat("🙂", 81), daily), "alarm-key-0001")
	s.Advance(time.Second)
	first := create("create", 201, personal("Wake", daily), "alarm-key-0002")
	create("create replayed", 201, personal("Wake", daily), "alarm-key-0002")
	create("create replayed with another body", 409, personal("Sleep", daily), "alarm-key-0002")
	id := first.Field("definition.alarmId")
	s.Advance(time.Second)
	create("create with 80 code points, a null group and an end", 201, `{"scope":"PERSONAL","groupId":null,"title":"`+
		strings.Repeat("🙂", 80)+`","schedule":`+rule("23:59", 65, "Europe/London", "2026-12-24", `,"endDate":"2027-01-31","enabled":false`)+`}`, "alarm-key-0003")
	create("create a one-off with a null end", 201, personal("  Once  ", rule("00:00", 0, "UTC", "2026-12-25", `,"endDate":null,"enabled":true`)), "alarm-key-0004")
	bobs := s.Do("bob creates one", 201, post("/alarms", personal("Bob's", daily), b.auth, key("alarm-key-0005"))).Field("definition.alarmId")

	s.expect("get without a session", 401, get("/alarms/"+id))
	s.Do("get", 200, get("/alarms/"+id, a.auth))
	s.Do("get by an upper-case id", 200, get("/alarms/"+strings.ToUpper(id), a.auth))
	s.expect("get bob's alarm", 404, get("/alarms/"+bobs, a.auth))
	s.expect("get a bad id", 404, get("/alarms/nope", a.auth))

	edit := func(label string, want int, alarm, body, k string) Resp {
		return s.expect(label, want, patch("/alarms/"+alarm, body, a.auth, key(k)))
	}
	edit("edit an alarm with a bad body and a bad id", 400, "nope", `{"title":1}`, "alarm-key-0010")
	edit("edit a bad alarm id", 404, "nope", alarmEdit("Wake", daily, "1"), "alarm-key-0010")
	edit("edit bob's alarm", 404, bobs, alarmEdit("Wake", daily, "1"), "alarm-key-0010")
	// The rule is read after the access checks (Alarms.kt update: requireWritable, then toRule).
	edit("edit bob's alarm with a bad rule", 404, bobs, alarmEdit("Wake", rule("07:30", 128, "Asia/Seoul", "2026-12-22", ""), "1"), "alarm-key-0010")
	edit("edit without a base revision", 400, id, `{"title":"Wake","schedule":`+daily+`}`, "alarm-key-0010")
	edit("edit with a numeric base revision", 400, id, `{"title":"Wake","schedule":`+daily+`,"baseRevision":1}`, "alarm-key-0010")
	edit("edit on a stale revision", 409, id, alarmEdit("Wake", daily, "2"), "alarm-key-0010")
	// ...and before the revision, while the title is checked after it (AlarmEditor.edit: GONE, CONFLICT, then the title).
	edit("edit with a bad rule on a stale revision", 400, id, alarmEdit("Wake", rule("07:30", 127, "Mars/Olympus", "2026-12-22", ""), "2"), "alarm-key-0010")
	edit("edit with a blank title on a stale revision", 409, id, alarmEdit("", daily, "2"), "alarm-key-0010")
	edit("edit with a blank title", 400, id, alarmEdit("", daily, "1"), "alarm-key-0010")
	s.Advance(time.Second)
	// Each edit's base is the revision the one before answered (the comparison checks the values).
	r := edit("edit the title", 200, id, alarmEdit("Wake up", daily, "1"), "alarm-key-0011")
	edit("edit the title replayed", 200, id, alarmEdit("Wake up", daily, "1"), "alarm-key-0011")
	s.Switch()
	s.Advance(time.Second)
	r = edit("edit the schedule", 200, id, alarmEdit("Wake up", rule("06:45", 31, "Asia/Seoul", "2026-12-23", ""), revisionOf(r)), "alarm-key-0012")
	r = edit("edit nothing", 200, id, alarmEdit("Wake up", rule("06:45", 31, "Asia/Seoul", "2026-12-23", ""), revisionOf(r)), "alarm-key-0013")
	r = edit("edit by an upper-case id", 200, strings.ToUpper(id), alarmEdit("Wake up", rule("06:45", 31, "Asia/Seoul", "2026-12-23", `,"enabled":false`), revisionOf(r)), "alarm-key-0014")
	w := browser(s, "Firefox", "dev:alice")
	r = s.Do("edit by the browser", 200, patch("/alarms/"+id, alarmEdit("From the web", rule("06:45", 31, "Asia/Seoul", "2026-12-23", ""), revisionOf(r)), w.unsafe("alarm-key-0015")...))
	current := revisionOf(r)
	s.Do("create by the browser", 201, post("/alarms", personal("Web", daily), w.unsafe("alarm-key-0016")...))
	s.Do("devices of the alarm", 200, get("/alarms/"+id+"/devices", a.auth))
	s.Do("devices of the alarm for the browser", 200, get("/alarms/"+id+"/devices", cookie(w.cookie)))
	s.expect("devices of bob's alarm", 404, get("/alarms/"+bobs+"/devices", a.auth))
	s.Do("the devices with their counts", 200, get("/devices", a.auth))

	remove := func(label string, want int, alarm, query, k string, headers ...[2]string) Resp {
		if len(headers) == 0 {
			headers = [][2]string{a.auth}
		}
		if k != "" {
			headers = append(headers, key(k))
		}
		return s.expect(label, want, del("/alarms/"+alarm+query, headers...))
	}
	remove("delete without a base revision", 400, id, "", "alarm-key-0020")
	remove("delete with a base revision of 01", 400, id, "?baseRevision=01", "alarm-key-0020")
	remove("delete with a negative base revision", 400, id, "?baseRevision=-1", "alarm-key-0020")
	remove("delete a bad id without a base revision", 404, "nope", "", "alarm-key-0020")
	remove("delete bob's alarm", 404, bobs, "?baseRevision=1", "alarm-key-0020")
	remove("delete without a key", 400, id, "?baseRevision="+current, "")
	remove("delete on a stale revision", 409, id, "?baseRevision=1", "alarm-key-0020")
	s.Advance(time.Second)
	// The body is not read; the receipt is bound to an empty one and to the whole request URI, the query included (Routes.kt
	// idempotentWrite: request.uri). The first baseRevision is the one read.
	both := "?baseRevision=" + current + "&baseRevision=1"
	deleted := s.Do("delete", 200, Req{Method: "DELETE", Path: "/alarms/" + id + both, Body: `{"ignored":true}`,
		Headers: [][2]string{a.auth, key("alarm-key-0021")}})
	remove("delete replayed", 200, id, both, "alarm-key-0021")
	remove("delete replayed with another query", 409, id, "?baseRevision="+current, "alarm-key-0021")
	remove("delete again", 410, id, "?baseRevision="+revisionOf(deleted), "alarm-key-0022")
	edit("edit the deleted alarm", 410, id, alarmEdit("Wake", daily, revisionOf(deleted)), "alarm-key-0023")
	s.Do("get the deleted alarm", 200, get("/alarms/"+id, a.auth))
	s.Do("devices of the deleted alarm", 200, get("/alarms/"+id+"/devices", a.auth))
	s.Do("the devices after the delete", 200, get("/devices", a.auth))
}

// importFixed is three alarms under fixed IDs, two below any random ID and one above.
func importFixed(s *S, p person, k string) {
	s.Do("import fixed ids", 200, post("/imports", importBody(importID2,
		importItem(lowID(2), "Second", "1", "2026-12-21T00:00:00Z", daily, ""),
		importItem(highID(1), "Last", "1", "2026-12-21T00:00:00Z", daily, ""),
		importItem(lowID(1), "First", "1", "2026-12-21T00:00:00Z", daily, ""),
	), p.auth, key(k)))
}

// importedIDs is the alarm ID of each item an import answered, in order.
func importedIDs(s *S, r Resp) []string {
	var out struct {
		Items []struct {
			AlarmID string `json:"alarmId"`
		} `json:"items"`
	}
	if err := json.Unmarshal([]byte(r.Body), &out); err != nil {
		s.t.Fatalf("%s: %v", r.Body, err)
	}
	ids := make([]string, len(out.Items))
	for i, it := range out.Items {
		ids[i] = it.AlarmID
	}
	return ids
}

func alarmListScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	list := func(label string, want int, query string) Resp {
		return s.expect(label, want, get("/alarms"+query, a.auth))
	}
	list("list nothing", 200, "")
	importFixed(s, a, "list-key-0001")
	s.Advance(time.Second)
	s.Do("create one", 201, post("/alarms", personal("Random", daily), a.auth, key("list-key-0002")))
	s.expect("list without a session", 401, get("/alarms"))
	list("list", 200, "")
	page := list("list two", 200, "?limit=2")
	next := page.Field("nextCursor")
	list("list after the cursor", 200, "?limit=2&cursor="+next)
	list("list after an upper-case cursor", 200, "?limit=2&cursor="+strings.ToUpper(next))
	list("list after the last", 200, "?cursor="+highID(1))
	list("list after an unknown cursor", 200, "?cursor="+lowID(9))
	list("list with limit 0", 400, "?limit=0")
	list("list with limit 101", 400, "?limit=101")
	list("list with limit abc", 400, "?limit=abc")
	list("list with an empty limit", 400, "?limit=")
	list("list with limit 1.0", 400, "?limit=1.0")
	// Kotlin String.toIntOrNull: a sign, leading zeros and any BMP decimal digit (Arabic-Indic 2 here); the first value.
	list("list with limit +1", 200, "?limit=%2B1")
	list("list with limit 03", 200, "?limit=03")
	list("list with an Arabic-Indic 2", 200, "?limit=%D9%A2")
	list("list with limit 100", 200, "?limit=100")
	list("list with two limits", 200, "?limit=1&limit=abc")
	list("list with a bad cursor", 404, "?cursor=nope")
	list("list with a cursor in braces", 404, "?cursor={"+lowID(1)[1:35]+"}")
	s.Switch()
	list("list after the switch", 200, "?limit=3")
	s.Do("delete the first", 200, del("/alarms/"+lowID(1)+"?baseRevision=1", a.auth, key("list-key-0003")))
	list("list without the deleted", 200, "")
}

func alarmLimitsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	// 97 alarms no route can write in one go, under fixed IDs; the limit counts live personal alarms (FREE: 100).
	s.Exec(`INSERT INTO alarms (id, scope, owner_user_id, title, revision, schedule_version, effective_at, created_by, created_at, updated_at)
		SELECT ('00000000-0000-4000-8000-1000' || lpad(to_hex(i), 8, '0'))::uuid, 'PERSONAL', u.id, 'Seed ' || i, 1, 1,
			'2026-12-21T00:00:00Z', u.id, '2026-12-21T00:00:00Z', '2026-12-21T00:00:00Z'
		FROM users u, generate_series(1, 97) i WHERE u.auth_subject = 'alice'`)
	s.Exec(`INSERT INTO alarm_versions (alarm_id, version, effective_at, local_time, weekdays, zone_id, start_date, enabled)
		SELECT id, 1, effective_at, '06:00', 127, 'Asia/Seoul', '2026-12-21', true FROM alarms WHERE title LIKE 'Seed %'`)
	s.Exec(`INSERT INTO participations (alarm_id, user_id, opted_in, revision, snooze_minutes, dismiss_scope, snooze_scope, updated_at)
		SELECT id, owner_user_id, true, 1, 5, 'SELF_DEVICES', 'SELF_DEVICES', '2026-12-21T00:00:00Z' FROM alarms WHERE title LIKE 'Seed %'`)
	s.Do("import the 98th", 200, post("/imports", importBody(importID, importItem(highID(1), "Imported", "1", "2026-12-21T00:00:00Z", daily, "")), a.auth, key("limit-key-0001")))
	s.Do("the 99th alarm", 201, post("/alarms", personal("99", daily), a.auth, key("limit-key-0002")))
	s.Switch()
	s.Do("the 100th alarm", 201, post("/alarms", personal("100", daily), a.auth, key("limit-key-0003")))
	s.expect("the 101st alarm", 422, post("/alarms", personal("101", daily), a.auth, key("limit-key-0004")))
	// A mapping already there is answered before the limit; a new item is not, and nothing of the request is kept.
	s.Do("an import item already there at the limit", 200, post("/imports", importBody(importID,
		importItem(highID(1), "Imported", "1", "2026-12-21T00:00:00Z", daily, "")), a.auth, key("limit-key-0005")))
	s.expect("a new import item at the limit", 422, post("/imports", importBody(importID,
		importItem(highID(1), "Imported", "1", "2026-12-21T00:00:00Z", daily, ""),
		importItem(highID(2), "New", "1", "2026-12-21T00:00:00Z", daily, "")), a.auth, key("limit-key-0006")))
	items := make([]string, 101)
	for i := range items {
		items[i] = importItem(fmt.Sprintf("local-%03d", i), "Many", "1", "2026-12-21T00:00:00Z", daily, "")
	}
	s.expect("import 101 alarms", 400, post("/imports", importBody(importID2, items...), a.auth, key("limit-key-0007")))
	s.Do("delete a seed", 200, del("/alarms/00000000-0000-4000-8000-100000000001?baseRevision=1", a.auth, key("limit-key-0008")))
	s.Do("create after the delete", 201, post("/alarms", personal("After", daily), a.auth, key("limit-key-0009")))
}

func importsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	bobs := s.Do("bob creates one", 201, post("/alarms", personal("Bob's", daily), b.auth, key("import-key-0001"))).Field("definition.alarmId")
	imp := func(label string, want int, body, k string) Resp {
		return s.expect(label, want, post("/imports", body, a.auth, key(k)))
	}
	good := importItem("local-1", "Good", "1", "2026-12-21T00:00:00Z", daily, "")
	s.expect("import without a key", 400, post("/imports", importBody(importID, good), a.auth))
	imp("import with a bad import id", 400, importBody("nope", good), "import-key-0002")
	imp("import with an upper-case import id", 400, importBody(strings.ToUpper(importID), good), "import-key-0002")
	imp("import nothing", 400, importBody(importID), "import-key-0002")
	// 1..64 UTF-16 units: an emoji is two.
	imp("import a local id of 65 units", 400, importBody(importID, importItem(strings.Repeat("l", 63)+"🙂", "Long", "1", "2026-12-21T00:00:00Z", daily, "")), "import-key-0002")
	imp("import an empty local id", 400, importBody(importID, importItem("", "Empty", "1", "2026-12-21T00:00:00Z", daily, "")), "import-key-0002")
	imp("import schedule version 0", 400, importBody(importID, importItem("local-2", "Zero", "0", "2026-12-21T00:00:00Z", daily, "")), "import-key-0002")
	imp("import schedule version -1", 400, importBody(importID, importItem("local-2", "Negative", "-1", "2026-12-21T00:00:00Z", daily, "")), "import-key-0002")
	imp("import a numeric schedule version", 400, `{"importId":"`+importID+`","alarms":[{"localAlarmId":"local-2","title":"N","scheduleVersion":1,`+
		`"effectiveAt":"2026-12-21T00:00:00Z","schedule":`+daily+`}]}`, "import-key-0002")
	imp("import snooze 7", 400, importBody(importID, importItem("local-2", "Snooze", "1", "2026-12-21T00:00:00Z", daily, `,"snoozeMinutes":7`)), "import-key-0002")
	imp("import an unknown sound", 400, importBody(importID, importItem("local-2", "Sound", "1", "2026-12-21T00:00:00Z", daily, `,"sound":"larmu_gong"`)), "import-key-0002")
	imp("import a bad rule", 400, importBody(importID, importItem("local-2", "Rule", "1", "2026-12-21T00:00:00Z", rule("07:30", 128, "Asia/Seoul", "2026-12-22", ""), "")), "import-key-0002")
	imp("import a blank title", 400, importBody(importID, importItem("local-2", "", "1", "2026-12-21T00:00:00Z", daily, "")), "import-key-0002")
	imp("import an effective time without seconds", 400, importBody(importID, importItem("local-2", "Time", "1", "2026-12-21T00:00Z", daily, "")), "import-key-0002")
	imp("import a bad version and a bad sound", 400, importBody(importID, importItem("local-2", "Both", "0", "2026-12-21T00:00:00Z", daily, `,"sound":"larmu_gong"`)), "import-key-0002")
	imp("import a long local id and a bad version", 400, importBody(importID, importItem(strings.Repeat("l", 65), "Both", "0", "2026-12-21T00:00:00Z", daily, "")), "import-key-0002")
	imp("import a good item and a bad one", 400, importBody(importID, good, importItem("local-2", "Bad", "1", "2026-12-21T00:00:00Z", daily, `,"sound":"larmu_gong"`)), "import-key-0002")
	s.Advance(time.Second)
	body := importBody(importID,
		// Kept under its own ID; an effective time in the past, to the microsecond half up as pgJDBC writes it.
		importItem(lowID(1), "Kept", "3", "2026-12-01T00:00:00.123456789Z", daily, `,"snoozeMinutes":10,"sound":"larmu_blackbird"`),
		// Not a UUID, or not one in canonical lower case, or another user's alarm: a new ID; a future time is now.
		importItem("local-1", "Local", "1", "2027-01-01T00:00:00Z", rule("22:00", 0, "UTC", "2026-12-31", ""), `,"snoozeMinutes":null,"sound":null`),
		importItem(strings.ToUpper(lowID(10)), "Upper", "1", "2026-12-21T09:00:00+09:00", daily, `,"sound":"system_default"`),
		importItem(bobs, "Taken", "2", "2026-12-21T23:59:59.9999995Z", daily, ""),
		importItem(strings.Repeat("l", 62)+"🙂", "Sixty-four units", "1", "2026-12-21T00:00:00-18:00", daily, ""),
		// The same local ID again maps to the alarm the first made, whatever this one says.
		importItem("local-1", "Ignored", "9", "2026-12-21T00:00:00Z", daily, `,"snoozeMinutes":15`),
	)
	got := importedIDs(s, imp("import", 200, body, "import-key-0003"))
	// What the comparison alone cannot see when both modes run one server: which IDs were kept, and the rounding.
	for i, keep := range []bool{true, false, false, false, false, false} {
		if kept := got[i] == lowID(1) || got[i] == lowID(10) || got[i] == bobs; kept != keep {
			s.t.Errorf("%s: %s: item %d became %s", s.mode, s.current().name, i, got[i])
		}
	}
	if got[1] != got[5] {
		s.t.Errorf("%s: %s: the repeated local ID went to %s and %s", s.mode, s.current().name, got[1], got[5])
	}
	for alarm, want := range map[string]string{lowID(1): "2026-12-01T00:00:00.123457", got[3]: "2026-12-22T00:00:00.000000", got[1]: "2026-12-22T00:00:02.000000"} {
		if at := s.Stored(`SELECT to_char(effective_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US') FROM alarm_versions WHERE alarm_id = $1::uuid`, alarm); at != want {
			s.t.Errorf("%s: %s: %s took effect at %s, want %s", s.mode, s.current().name, alarm, at, want)
		}
	}
	imp("import replayed", 200, body, "import-key-0003")
	imp("import replayed with another body", 409, importBody(importID, good), "import-key-0003")
	s.Do("get the kept one", 200, get("/alarms/"+lowID(1), a.auth))
	s.Do("edit the kept one", 200, patch("/alarms/"+lowID(1), alarmEdit("Kept, edited", daily, "1"), a.auth, key("import-key-0004")))
	s.Switch()
	s.Advance(time.Second)
	// Under the same import ID, a local ID seen before answers with the alarm's revision now; a new one is created.
	imp("import again", 200, importBody(importID,
		importItem(lowID(1), "Kept", "3", "2026-12-01T00:00:00Z", daily, ""),
		importItem(lowID(3), "New", "1", "2026-12-21T00:00:00Z", daily, "")), "import-key-0005")
	// Another import ID: the same local ID is new there, and its own ID is taken now (by the first import).
	imp("import under another id", 200, importBody(importID2, importItem(lowID(1), "Again", "1", "2026-12-21T00:00:00Z", daily, "")), "import-key-0006")
	// A member named twice keeps the last (kotlinx reads the object member by member).
	imp("import with the alarms member twice", 200, `{"importId":"`+importID2+`","alarms":[`+good+`],"alarms":[`+
		importItem(lowID(4), "Twice", "1", "2026-12-21T00:00:00Z", daily, "")+`]}`, "import-key-0007")
	s.Do("bob's alarm is his", 200, get("/alarms/"+bobs, b.auth))
}

func participationScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	id := s.Do("create", 201, post("/alarms", personal("Wake", daily), a.auth, key("part-key-0001"))).Field("definition.alarmId")
	bobs := s.Do("bob creates one", 201, post("/alarms", personal("Bob's", daily), b.auth, key("part-key-0002"))).Field("definition.alarmId")
	part := func(label string, want int, alarm, body, k string) Resp {
		return s.expect(label, want, put("/alarms/"+alarm+"/participation", body, a.auth, key(k)))
	}
	s.expect("participation without a key", 400, put("/alarms/"+id+"/participation", selfOnly(true, 5, "1", ""), a.auth))
	part("participation without a base revision", 400, id, `{"optedIn":true,"snoozeMinutes":5,"dismissScope":"SELF_DEVICES","snoozeScope":"SELF_DEVICES",`+
		`"allowRemoteDismiss":false,"allowRemoteSnooze":false}`, "part-key-0003")
	part("participation with an unknown scope", 400, id, participation(true, 5, "EVERYONE", "SELF_DEVICES", false, false, "1", ""), "part-key-0003")
	part("participation on a bad id", 404, "nope", selfOnly(true, 5, "1", ""), "part-key-0003")
	part("participation on bob's alarm", 404, bobs, selfOnly(true, 5, "1", ""), "part-key-0003")
	// The owner's participation is revision 1 from the start; the revision is checked first, then the personal rules, then
	// the snooze length and the sound (Alarms.kt setParticipation).
	part("participation on a stale revision", 409, id, selfOnly(true, 5, "2", ""), "part-key-0003")
	part("participation on a stale revision, snooze 7", 409, id, selfOnly(true, 7, "0", ""), "part-key-0003")
	part("participation opting out of a personal alarm", 422, id, selfOnly(false, 5, "1", ""), "part-key-0003")
	part("participation opting out, snooze 7", 422, id, selfOnly(false, 7, "1", ""), "part-key-0003")
	part("participation granting on a personal alarm", 422, id, participation(true, 5, "SELF_DEVICES", "SELF_DEVICES", false, true, "1", `,"consentConfirmed":true`), "part-key-0003")
	part("participation widening a personal alarm", 422, id, participation(true, 5, "CONSENTED_GROUP", "SELF_DEVICES", false, false, "1", ""), "part-key-0003")
	part("participation with snooze 7", 400, id, selfOnly(true, 7, "1", ""), "part-key-0003")
	part("participation with an unknown sound", 400, id, selfOnly(true, 5, "1", `,"sound":"larmu_gong"`), "part-key-0003")
	// The same values and a row there: nothing is written, the revision stays.
	r := part("participation unchanged", 200, id, selfOnly(true, 5, "1", `,"consentConfirmed":false`), "part-key-0004")
	s.Advance(time.Second)
	r = part("participation snooze 10 and a sound", 200, id, selfOnly(true, 10, r.Field("revision"), `,"sound":"larmu_dawn_birds"`), "part-key-0005")
	part("participation replayed", 200, id, selfOnly(true, 10, "1", `,"sound":"larmu_dawn_birds"`), "part-key-0005")
	s.Switch()
	s.Advance(time.Second)
	// Without a sound (an older client) the one there stays.
	r = part("participation without a sound", 200, id, selfOnly(true, 15, r.Field("revision"), ""), "part-key-0006")
	r = part("participation with a null sound", 200, id, selfOnly(true, 15, r.Field("revision"), `,"sound":null`), "part-key-0007")
	w := browser(s, "Firefox", "dev:alice")
	r = s.Do("participation by the browser", 200, put("/alarms/"+id+"/participation", selfOnly(true, 5, r.Field("revision"), `,"sound":"system_default"`),
		w.unsafe("part-key-0008")...))
	revoke := func(label string, want int, alarm, body, k string) Resp {
		return s.expect(label, want, post("/alarms/"+alarm+"/consents/revoke", body, a.auth, key(k)))
	}
	s.expect("revoke without a key", 400, post("/alarms/"+id+"/consents/revoke", `{"type":"BOTH"}`, a.auth))
	revoke("revoke with an unknown type", 400, id, `{"type":"ALL"}`, "part-key-0010")
	revoke("revoke on bob's alarm", 404, bobs, `{"type":"BOTH"}`, "part-key-0010")
	s.Advance(time.Second)
	revoke("revoke what was never given", 200, id, `{"type":"DISMISS"}`, "part-key-0011")
	r = revoke("revoke replayed", 200, id, `{"type":"DISMISS"}`, "part-key-0011")
	s.Do("delete", 200, del("/alarms/"+id+"?baseRevision=1", a.auth, key("part-key-0012")))
	part("participation on a deleted alarm", 410, id, selfOnly(true, 5, r.Field("revision"), ""), "part-key-0013")
	// Revocation is fail-safe: a deleted alarm is still readable.
	revoke("revoke on a deleted alarm", 200, id, `{"type":"BOTH"}`, "part-key-0014")
	s.Do("get the deleted alarm", 200, get("/alarms/"+id, a.auth))
}

// seedGroup writes a group with alice its Owner, carol an Admin and bob a Member (no route before G4 part 2).
func seedGroup(s *S) {
	s.Exec(`INSERT INTO groups (id, name, created_at, updated_at) VALUES ($1::uuid, 'Family', '2026-12-22T00:00:00Z', '2026-12-22T00:00:00Z')`, groupID)
	s.Exec(`INSERT INTO memberships (group_id, user_id, role, membership_epoch, joined_at)
		SELECT $1::uuid, id, CASE auth_subject WHEN 'alice' THEN 'OWNER' WHEN 'carol' THEN 'ADMIN' ELSE 'MEMBER' END, 1, '2026-12-22T00:00:00Z'
		FROM users WHERE auth_subject IN ('alice', 'bob', 'carol')`, groupID)
}

func groupAlarmsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	s.Advance(time.Second)
	c := signUp(s, "carol", "Carol")
	s.Advance(time.Second)
	d := signUp(s, "dave", "Dave")
	seedGroup(s)
	s.expect("bob creates a group alarm", 403, post("/alarms", groupAlarm("Family", daily), b.auth, key("group-key-0001")))
	s.expect("dave creates a group alarm", 404, post("/alarms", groupAlarm("Family", daily), d.auth, key("group-key-0001")))
	s.Advance(time.Second)
	id := s.Do("carol creates a group alarm", 201, post("/alarms", groupAlarm("Family", daily), c.auth, key("group-key-0002"))).Field("definition.alarmId")
	s.Do("bob gets it", 200, get("/alarms/"+id, b.auth))
	s.expect("dave gets the group alarm", 404, get("/alarms/"+id, d.auth))
	s.Do("bob lists it", 200, get("/alarms", b.auth))
	s.expect("bob edits the group alarm", 403, patch("/alarms/"+id, alarmEdit("Mine", daily, "1"), b.auth, key("group-key-0003")))
	s.expect("bob deletes the group alarm", 403, del("/alarms/"+id+"?baseRevision=1", b.auth, key("group-key-0003")))
	s.Advance(time.Second)
	s.Do("alice edits it", 200, patch("/alarms/"+id, alarmEdit("Family", rule("08:00", 96, "Asia/Seoul", "2026-12-22", ""), "1"), a.auth, key("group-key-0004")))

	opt := func(label string, want int, p person, body, k string) Resp {
		return s.expect(label, want, put("/alarms/"+id+"/participation", body, p.auth, key(k)))
	}
	bobBinding := "/devices/" + b.device + "/alarm-bindings/" + id
	// No row yet: revision 0, opted out (Alarms.kt currentParticipation). Each later base is the revision answered before.
	opt("bob opts in on a stale revision", 409, b, selfOnly(true, 5, "1", ""), "group-key-0010")
	opt("bob grants without confirming", 422, b, participation(true, 5, "SELF_DEVICES", "SELF_DEVICES", true, false, "0", ""), "group-key-0010")
	opt("bob widens without consent", 422, b, participation(true, 5, "CONSENTED_GROUP", "SELF_DEVICES", false, false, "0", `,"consentConfirmed":true`), "group-key-0010")
	s.expect("bob binds without taking part", 422, put(bobBinding, `{"enabled":true,"baseRevision":"0"}`, b.auth, key("group-key-0011")))
	// Switching a binding off needs no participation: the opted-out participation is written one revision up.
	s.Do("bob binds off without taking part", 200, put(bobBinding, `{"enabled":false,"baseRevision":"0"}`, b.auth, key("group-key-0012")))
	rev := s.Do("bob gets it after the binding", 200, get("/alarms/"+id, b.auth)).Field("participation.revision")
	s.Advance(time.Second)
	rev = opt("bob opts in", 200, b, selfOnly(true, 5, rev, ""), "group-key-0013").Field("revision")
	s.Advance(time.Second)
	rev = opt("bob grants both", 200, b, participation(true, 10, "CONSENTED_GROUP", "CONSENTED_GROUP", true, true, rev, `,"consentConfirmed":true`), "group-key-0014").Field("revision")
	s.Switch()
	s.Advance(time.Second)
	rev = opt("bob narrows dismiss", 200, b, participation(true, 10, "SELF_DEVICES", "CONSENTED_GROUP", false, true, rev, ""), "group-key-0015").Field("revision")
	wb := browser(s, "Firefox", "dev:bob")
	webOpt := func(label string, want int, body, k string) Resp {
		return s.expect(label, want, put("/alarms/"+id+"/participation", body, wb.unsafe(k)...))
	}
	webOpt("bob grants from a browser", 403, participation(true, 10, "SELF_DEVICES", "CONSENTED_GROUP", true, true, rev, `,"consentConfirmed":true`), "group-key-0016")
	webOpt("bob widens from a browser", 403, participation(true, 10, "CONSENTED_GROUP", "CONSENTED_GROUP", false, true, rev, ""), "group-key-0016")
	s.Advance(time.Second)
	rev = webOpt("bob narrows from a browser", 200, participation(true, 10, "SELF_DEVICES", "SELF_DEVICES", false, true, rev, ""), "group-key-0017").Field("revision")
	s.Advance(time.Second)
	rev = s.Do("bob revokes snooze", 200, post("/alarms/"+id+"/consents/revoke", `{"type":"SNOOZE"}`, b.auth, key("group-key-0018"))).Field("revision")
	rev = s.Do("bob revokes snooze again", 200, post("/alarms/"+id+"/consents/revoke", `{"type":"SNOOZE"}`, b.auth, key("group-key-0019"))).Field("revision")
	rev = opt("bob grants snooze again", 200, b, participation(true, 15, "SELF_DEVICES", "CONSENTED_GROUP", false, true, rev,
		`,"consentConfirmed":true,"sound":"larmu_steel_drum"`), "group-key-0020").Field("revision")
	s.Advance(time.Second)
	// Opting out ends both consents whatever the request echoes; opting in again starts a new opt-in time.
	rev = opt("bob opts out", 200, b, participation(false, 15, "SELF_DEVICES", "CONSENTED_GROUP", false, true, rev, ""), "group-key-0021").Field("revision")
	s.Advance(time.Second)
	opt("bob opts in again", 200, b, selfOnly(true, 5, rev, ""), "group-key-0022")
	s.Do("bob binds on", 200, put(bobBinding, `{"enabled":true,"baseRevision":"1"}`, b.auth, key("group-key-0023")))
	// A new membership period: the stored row is read opted out with the new epoch.
	s.Exec(`UPDATE memberships SET membership_epoch = 2 WHERE user_id = (SELECT id FROM users WHERE auth_subject = 'bob')`)
	rev = s.Do("bob gets it in a new period", 200, get("/alarms/"+id, b.auth)).Field("participation.revision")
	s.Advance(time.Second)
	opt("bob opts in in the new period", 200, b, selfOnly(true, 5, rev, ""), "group-key-0024")
	s.Do("alice's alarm devices", 200, get("/alarms/"+id+"/devices", a.auth))
	s.Do("bob's alarm devices", 200, get("/alarms/"+id+"/devices", b.auth))
	s.Do("bob's devices with their counts", 200, get("/devices", b.auth))

	// Carol leaves: no longer a reader.
	s.Exec(`UPDATE memberships SET removed_at = '2026-12-22T01:00:00Z' WHERE user_id = (SELECT id FROM users WHERE auth_subject = 'carol')`)
	s.expect("carol after leaving", 404, get("/alarms/"+id, c.auth))
	s.Do("carol's list after leaving", 200, get("/alarms", c.auth))

	// The group's limit is its Owner's plan (FREE: 50 live alarms).
	s.Exec(`INSERT INTO alarms (id, scope, group_id, title, revision, schedule_version, effective_at, created_by, created_at, updated_at)
		SELECT ('00000000-0000-4000-8000-2000' || lpad(to_hex(i), 8, '0'))::uuid, 'GROUP', $1::uuid, 'Seed ' || i, 1, 1,
			'2026-12-21T00:00:00Z', NULL, '2026-12-21T00:00:00Z', '2026-12-21T00:00:00Z'
		FROM generate_series(1, 49) i`, groupID)
	s.Exec(`INSERT INTO alarm_versions (alarm_id, version, effective_at, local_time, weekdays, zone_id, start_date, enabled)
		SELECT id, 1, effective_at, '06:00', 127, 'Asia/Seoul', '2026-12-21', true FROM alarms WHERE title LIKE 'Seed %'`)
	s.expect("the 51st group alarm", 422, post("/alarms", groupAlarm("51", daily), a.auth, key("group-key-0030")))
	s.Advance(time.Second)
	s.Do("delete it", 200, del("/alarms/"+id+"?baseRevision=2", a.auth, key("group-key-0031")))
	s.Do("the 50th group alarm", 201, post("/alarms", groupAlarm("50", daily), a.auth, key("group-key-0032")))
	s.Exec(`UPDATE groups SET archived_at = '2026-12-22T02:00:00Z' WHERE id = $1::uuid`, groupID)
	s.expect("create in the archived group", 422, post("/alarms", groupAlarm("Archived", daily), a.auth, key("group-key-0033")))
	s.expect("edit in the archived group", 422, patch("/alarms/00000000-0000-4000-8000-200000000001", alarmEdit("Archived", daily, "1"), a.auth, key("group-key-0033")))
	s.Do("bob revokes in the archived group", 200, post("/alarms/00000000-0000-4000-8000-200000000001/consents/revoke", `{"type":"BOTH"}`, b.auth, key("group-key-0034")))
}

func bindingsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	second := s.Do("sign in a second android", 201, post("/devices", deviceBody("dev:alice", "inst-alice-02", "ANDROID", `,"alarmEnabled":true`))).Field("device.deviceId")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	w := browser(s, "Firefox", "dev:alice")
	id := s.Do("create", 201, post("/alarms", personal("Wake", daily), a.auth, key("bind-key-0001"))).Field("definition.alarmId")
	bobs := s.Do("bob creates one", 201, post("/alarms", personal("Bob's", daily), b.auth, key("bind-key-0002"))).Field("definition.alarmId")
	bind := func(label string, want int, device, alarm, body, k string) Resp {
		return s.expect(label, want, put("/devices/"+device+"/alarm-bindings/"+alarm, body, a.auth, key(k)))
	}
	off, on := `{"enabled":false,"baseRevision":"0"}`, `{"enabled":true,"baseRevision":"1"}`
	s.expect("bind without a key", 400, put("/devices/"+second+"/alarm-bindings/"+id, off, a.auth))
	bind("bind without a base revision", 400, second, id, `{"enabled":false}`, "bind-key-0003")
	bind("bind on a bad device", 404, "nope", id, off, "bind-key-0003")
	bind("bind on bob's device", 404, b.device, id, off, "bind-key-0003")
	bind("bind on a browser", 422, w.device, id, off, "bind-key-0003")
	bind("bind on a browser and bob's alarm", 422, w.device, bobs, off, "bind-key-0003")
	bind("bind bob's alarm", 404, second, bobs, off, "bind-key-0003")
	bind("bind a bad alarm id", 404, second, "nope", off, "bind-key-0003")
	bind("bind on a stale revision", 409, second, id, `{"enabled":false,"baseRevision":"1"}`, "bind-key-0003")
	s.Advance(time.Second)
	bind("bind off", 200, second, id, off, "bind-key-0004")
	bind("bind off replayed", 200, second, id, off, "bind-key-0004")
	bind("bind off again", 200, second, id, `{"enabled":false,"baseRevision":"1"}`, "bind-key-0005")
	s.Do("devices of the alarm", 200, get("/alarms/"+id+"/devices", a.auth))
	s.Switch()
	s.Advance(time.Second)
	bind("bind on", 200, strings.ToUpper(second), strings.ToUpper(id), on, "bind-key-0006")
	bind("bind this device off", 200, a.device, id, off, "bind-key-0007")
	s.Do("bind by the browser", 200, put("/devices/"+second+"/alarm-bindings/"+id, `{"enabled":false,"baseRevision":"2"}`, w.unsafe("bind-key-0008")...))
	s.Do("devices of the alarm after the bindings", 200, get("/alarms/"+id+"/devices", a.auth))
	s.Do("the devices with their counts", 200, get("/devices", a.auth))
	s.Do("get the alarm", 200, get("/alarms/"+id, a.auth))
	s.Do("delete", 200, del("/alarms/"+id+"?baseRevision=1", a.auth, key("bind-key-0009")))
	bind("bind a deleted alarm", 410, second, id, `{"enabled":true,"baseRevision":"3"}`, "bind-key-0010")
	s.Do("remove the second android", 204, del("/devices/"+second, a.auth, key("bind-key-0011")))
	bind("bind on the removed device", 404, second, bobs, off, "bind-key-0012")
}

// applyStatesScenario: the states the devices' ACKs (POST /sync/acks) and the delivery outbox make (the outbox written
// directly until the delivery worker), read through the alarm's devices and the device list's counts.
func applyStatesScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	desk := s.Do("sign in desktop", 201, post("/devices", deviceBody("dev:alice", "inst-alice-02", "DESKTOP", `,"alarmEnabled":true`)))
	deskAuth := bearer(desk.Field("session.sessionToken"))
	s.Advance(time.Second)
	off := s.Do("sign in an android not receiving", 201, post("/devices", deviceBody("dev:alice", "inst-alice-03", "ANDROID",
		`,"alarmEnabled":false,"pushToken":"push-token-alice-000003"`))).Field("device.deviceId")
	s.Advance(time.Second)
	w := browser(s, "Firefox", "dev:alice")
	// Written from the browser, so every alarm-capable device gets each event.
	ids := make([]string, 6)
	for i := range ids {
		s.Advance(time.Second)
		ids[i] = s.Do(fmt.Sprintf("create %d", i), 201, post("/alarms", personal(fmt.Sprintf("Alarm %d", i), daily), w.unsafe(fmt.Sprintf("state-key-%04d", i))...)).Field("definition.alarmId")
	}
	// Each device ACKs the creation events it read: an APPLIED revision past the alarm's is kept at the alarm's.
	upserts := map[string]string{}
	for _, e := range syncOf(s, "the log", "", a.auth).Events {
		upserts[e.AggregateID] = e.EventID
	}
	s.Advance(time.Second)
	ack := func(label string, auth [2]string, alarm, status, extra string) {
		s.t.Helper()
		counted(s, s.Do(label, 200, post("/sync/acks", ackOf(upserts[alarm], status, extra), auth)), label, "1/0/0/0")
	}
	ack("the android applied 0", a.auth, ids[0], "APPLIED", "")
	ack("the android failed 1", a.auth, ids[1], "FAILED", `,"reason":"no exact alarm"`)
	ack("the android received 2", a.auth, ids[2], "RECEIVED", "")
	ack("the desktop does not support 0", deskAuth, ids[0], "UNSUPPORTED", "")
	ack("the desktop is behind on 1", deskAuth, ids[1], "STALE", "")
	ack("the desktop applied 2 past its revision", deskAuth, ids[2], "APPLIED", `,"appliedRevision":"2"`)
	// Only the Android has a push token: its pushes of alarm 3 died, of alarm 5 went out, of alarm 4 still wait.
	s.Exec(`UPDATE delivery_outbox SET status = 'dead' WHERE device_id = $1::uuid AND event_id IN
		(SELECT event_id FROM sync_events WHERE aggregate_id = $2::uuid)`, a.device, ids[3])
	s.Exec(`UPDATE delivery_outbox SET status = 'sent' WHERE device_id = $1::uuid AND event_id IN
		(SELECT event_id FROM sync_events WHERE aggregate_id = $2::uuid)`, a.device, ids[5])
	for i, id := range ids {
		s.Do(fmt.Sprintf("devices of alarm %d", i), 200, get("/alarms/"+id+"/devices", a.auth))
	}
	s.Do("the devices with their counts", 200, get("/devices", a.auth))
	s.Switch()
	s.Advance(time.Second)
	// A new revision: what was applied for the old one no longer counts.
	s.Do("edit alarm 0", 200, patch("/alarms/"+ids[0], alarmEdit("Edited", daily, "1"), a.auth, key("state-key-0010")))
	s.Do("devices of alarm 0 after the edit", 200, get("/alarms/"+ids[0]+"/devices", a.auth))
	s.Do("devices of alarm 2", 200, get("/alarms/"+ids[2]+"/devices", cookie(w.cookie)))
	s.Do("switch the third android on", 200, patch("/devices/"+off, `{"alarmEnabled":true}`, a.auth, key("state-key-0011")))
	s.Do("the devices with their counts after the edit", 200, get("/devices", a.auth))
}

// applyStateGapsScenario: what drops a device's report or makes its state OFF (applystatus.go, ApplyStatus.kt): an APPLIED
// report of the current revision counts only in the device's session epoch (signing in again on the installation starts a
// new one), not on a device whose binding is off, and not for a user who does not take part (a group alarm not opted in, or
// opted in in an earlier membership period). Each state is asserted, not only compared.
func applyStateGapsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	s.Advance(time.Second)
	c := signUp(s, "carol", "Carol")
	seedGroup(s)
	s.Advance(time.Second)
	two := s.Do("sign in a second android", 201, post("/devices", deviceBody("dev:alice", "inst-alice-02", "ANDROID", `,"alarmEnabled":true`)))
	second, secondAuth := two.Field("device.deviceId"), bearer(two.Field("session.sessionToken"))
	// A device's apply report of revision 1 (POST /sync/acks).
	applied := func(auth [2]string, alarm string) {
		s.t.Helper()
		counted(s, s.Do("apply report", 200, post("/sync/acks", applyReport(alarm, "1"), auth)), "apply report", "0/0/0/1")
	}
	states := func(label, alarm string, auth [2]string, want map[string]string) {
		r := s.Do(label, 200, get("/alarms/"+alarm+"/devices", auth))
		var list struct {
			Devices []struct{ DeviceID, ApplyState string }
		}
		if err := json.Unmarshal([]byte(r.Body), &list); err != nil {
			s.t.Errorf("%s: %s %s: %v", s.mode, s.current().name, label, err)
		}
		got := map[string]string{}
		for _, d := range list.Devices {
			got[d.DeviceID] = d.ApplyState
		}
		if fmt.Sprint(got) != fmt.Sprint(want) {
			s.t.Errorf("%s: %s %s: the states are %v, want %v", s.mode, s.current().name, label, got, want)
		}
	}
	s.Advance(time.Second)
	mine := s.Do("create", 201, post("/alarms", personal("Wake", daily), a.auth, key("gap-key-0001"))).Field("definition.alarmId")
	applied(a.auth, mine)
	applied(secondAuth, mine)
	states("both applied", mine, a.auth, map[string]string{a.device: "APPLIED", second: "APPLIED"})
	s.Advance(time.Second)
	s.Do("bind the second android off", 200, put("/devices/"+second+"/alarm-bindings/"+mine, `{"enabled":false,"baseRevision":"0"}`, a.auth, key("gap-key-0002")))
	states("applied but bound off", mine, a.auth, map[string]string{a.device: "APPLIED", second: "OFF"})
	s.Switch()
	s.Advance(time.Second)
	again := s.Do("sign in again on the first android", 201, post("/devices", deviceBody("dev:alice", "inst-alice-01", "ANDROID",
		`,"alarmEnabled":true,"pushToken":"push-token-alice-000001"`)))
	states("applied in the session before", mine, bearer(again.Field("session.sessionToken")), map[string]string{a.device: "UNKNOWN", second: "OFF"})

	s.Advance(time.Second)
	group := s.Do("carol creates a group alarm", 201, post("/alarms", groupAlarm("Family", daily), c.auth, key("gap-key-0003"))).Field("definition.alarmId")
	applied(b.auth, group)
	states("applied but not taking part", group, b.auth, map[string]string{b.device: "OFF"})
	s.Advance(time.Second)
	s.Do("bob opts in", 200, put("/alarms/"+group+"/participation", selfOnly(true, 5, "0", ""), b.auth, key("gap-key-0004")))
	states("applied and taking part", group, b.auth, map[string]string{b.device: "APPLIED"})
	s.Exec(`UPDATE memberships SET membership_epoch = 2 WHERE user_id = (SELECT id FROM users WHERE auth_subject = 'bob')`)
	states("applied but opted in in the period before", group, b.auth, map[string]string{b.device: "OFF"})
	s.Do("bob's devices with their counts in a new period", 200, get("/devices", b.auth))
}

// repeatedMembersScenario: a member repeated in a body (G4 part 1 review). kotlinx decodes every occurrence and keeps the
// last, so an earlier one that is no valid value of its type (an enum name, HH:mm, a date, an instant, an Int, a decimal
// string, a nested object's members) is refused even when a valid one follows; what is checked after decoding (weekdays
// 0..127, the zone, the snooze length) sees the last one only. The last is kept whole, nothing of an earlier one merged in.
func repeatedMembersScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	create := func(label string, want int, body, k string) Resp {
		return s.expect(label, want, post("/alarms", body, a.auth, key(k)))
	}
	sched := func(members string) string {
		return `{"scope":"PERSONAL","title":"Wake","schedule":{` + members + `}}`
	}
	create("create with a bogus scope repeated", 400, `{"scope":"BOGUS","scope":"PERSONAL","title":"Wake","schedule":`+daily+`}`, "rep-key-0001")
	create("create with a bad schedule repeated", 400, `{"scope":"PERSONAL","title":"Wake","schedule":{"bad":1},"schedule":`+daily+`}`, "rep-key-0001")
	create("create with a bad local time repeated", 400, sched(`"localTime":"99:99","localTime":"07:00","weekdays":127,"zoneId":"Asia/Seoul","startDate":"2026-12-22"`), "rep-key-0001")
	create("create with weekdays out of range repeated", 400, sched(`"localTime":"07:30","weekdays":99999999999,"weekdays":127,"zoneId":"Asia/Seoul","startDate":"2026-12-22"`), "rep-key-0001")
	create("create with a bad start date repeated", 400, sched(`"localTime":"07:30","weekdays":127,"zoneId":"Asia/Seoul","startDate":"2026-02-30","startDate":"2026-12-22"`), "rep-key-0001")
	create("create with a null title repeated", 400, `{"scope":"PERSONAL","title":null,"title":"Wake","schedule":`+daily+`}`, "rep-key-0001")

	alarm := func(id string) (title, schedule string) {
		return s.Stored(`SELECT title FROM alarms WHERE id = $1::uuid`, id),
			s.Stored(`SELECT local_time || ' ' || weekdays || ' ' || zone_id || ' ' || start_date || ' ' || coalesce(end_date::text, '-') || ' ' || enabled
				FROM alarm_versions WHERE alarm_id = $1::uuid`, id)
	}
	check := func(id, wantTitle, wantSchedule string) {
		if title, schedule := alarm(id); title != wantTitle || schedule != wantSchedule {
			s.t.Errorf("%s: %s kept %q %q, want %q %q", s.mode, s.current().name, title, schedule, wantTitle, wantSchedule)
		}
	}
	const kept = "07:30 127 Asia/Seoul 2026-12-22 - true"
	s.Advance(time.Second)
	id := create("create with the title repeated", 201, `{"scope":"GROUP","scope":"PERSONAL","title":"First","title":"Last","schedule":`+daily+`}`, "rep-key-0002").Field("definition.alarmId")
	check(id, "Last", kept)
	s.Advance(time.Second)
	id = create("create with the schedule repeated", 201, `{"scope":"PERSONAL","title":"Whole","schedule":`+
		rule("06:00", 1, "UTC", "2026-12-23", `,"endDate":"2027-01-01","enabled":false`)+`,"schedule":`+daily+`}`, "rep-key-0003").Field("definition.alarmId")
	check(id, "Whole", kept)
	s.Advance(time.Second)
	id = create("create with weekdays 128 then 127", 201, sched(`"localTime":"07:30","weekdays":128,"weekdays":127,"zoneId":"Nowhere/Else","zoneId":"Asia/Seoul","startDate":"2026-12-22"`), "rep-key-0004").Field("definition.alarmId")
	check(id, "Wake", kept)

	s.expect("edit with a bad base revision repeated", 400, patch("/alarms/"+id, `{"title":"Wake","schedule":`+daily+`,"baseRevision":"01","baseRevision":"1"}`, a.auth, key("rep-key-0005")))
	s.expect("participation with a bogus scope repeated", 400, put("/alarms/"+id+"/participation", `{"optedIn":true,"snoozeMinutes":5,`+
		`"dismissScope":"EVERYONE","dismissScope":"SELF_DEVICES","snoozeScope":"SELF_DEVICES","allowRemoteDismiss":false,"allowRemoteSnooze":false,"baseRevision":"1"}`,
		a.auth, key("rep-key-0005")))
	s.Advance(time.Second)
	s.Do("participation with snooze 7 then 10", 200, put("/alarms/"+id+"/participation", `{"optedIn":true,"snoozeMinutes":7,"snoozeMinutes":10,`+
		`"dismissScope":"SELF_DEVICES","snoozeScope":"SELF_DEVICES","allowRemoteDismiss":false,"allowRemoteSnooze":false,"baseRevision":"1"}`, a.auth, key("rep-key-0006")))
	if got := s.Stored(`SELECT snooze_minutes FROM participations WHERE alarm_id = $1::uuid`, id); got != "10" {
		s.t.Errorf("%s: %s kept the snooze length %s, want 10", s.mode, s.current().name, got)
	}
	s.expect("import with a bad effective time repeated", 400, post("/imports", importBody(importID,
		`{"localAlarmId":"`+lowID(1)+`","title":"Imported","scheduleVersion":"1","effectiveAt":"nope","effectiveAt":"2026-12-21T00:00:00Z","schedule":`+daily+`}`),
		a.auth, key("rep-key-0007")))
}

// alarmZones: this side takes the zones of takes (and keeps each as sent) and refuses those of refuses with 400.
func alarmZones(takes, refuses []string) func(*S) {
	return func(s *S) {
		a := signUp(s, "alice", "Alice")
		for i, z := range takes {
			id := s.Do("alarm in "+z, 201, post("/alarms", personal("Zone", rule("07:30", 127, z, "2026-12-22", "")), a.auth,
				key(fmt.Sprintf("zone-key-%04d", i)))).Field("definition.alarmId")
			if got := s.Stored(`SELECT zone_id FROM alarm_versions WHERE alarm_id = $1::uuid`, id); got != z {
				s.t.Errorf("%s: %s stored %q for %q", s.mode, s.current().name, got, z)
			}
		}
		for i, z := range refuses {
			s.Refuse("alarm in "+z, 400, "INVALID_REQUEST", post("/alarms", personal("Zone", rule("07:30", 127, z, "2026-12-22", "")), a.auth,
				key(fmt.Sprintf("zone-key-%04d", 100+i))))
		}
	}
}

// alarmZonesUntilS10: both servers refuse the four names on every alarm write (create, edit, import) with 400
// INVALID_REQUEST at the rule's zone check, and write nothing.
func alarmZonesUntilS10(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	id := s.Do("create", 201, post("/alarms", personal("Zone", daily), a.auth, key("s10-key-0001"))).Field("definition.alarmId")
	versions := func() string {
		return s.Stored(`SELECT count(*) || ' ' || string_agg(zone_id, ',') FROM alarm_versions`)
	}
	s.Switch()
	for i, z := range refusedUntilS10 {
		in := rule("07:30", 127, z, "2026-12-22", "")
		s.Refuse("create in "+z, 400, "INVALID_REQUEST", post("/alarms", personal("Zone", in), a.auth, key(fmt.Sprintf("s10-key-%04d", 10+i))))
		s.Refuse("edit to "+z, 400, "INVALID_REQUEST", patch("/alarms/"+id, alarmEdit("Zone", in, "1"), a.auth, key(fmt.Sprintf("s10-key-%04d", 20+i))))
		s.Refuse("import in "+z, 400, "INVALID_REQUEST", post("/imports", importBody(importID, importItem(lowID(1), "Zone", "1", "2026-12-21T00:00:00Z", in, "")),
			a.auth, key(fmt.Sprintf("s10-key-%04d", 30+i))))
	}
	if got := versions(); got != "1 Asia/Seoul" {
		s.t.Errorf("%s: %s: the versions are %q after the refusals", s.mode, s.current().name, got)
	}
	s.Do("get it", 200, get("/alarms/"+id, a.auth))
}

// alarmZoneStored: the first side stores an alarm in zone; the other reads it, moves it to a zone both take and deletes it.
func alarmZoneStored(zone string) func(*S) {
	return func(s *S) {
		a := signUp(s, "alice", "Alice")
		id := s.Do("alarm in "+zone, 201, post("/alarms", personal("Zone", rule("07:30", 127, zone, "2026-12-22", "")), a.auth, key("zone-key-0001"))).Field("definition.alarmId")
		stored := func(want string) {
			if got := s.Stored(`SELECT string_agg(zone_id, ',' ORDER BY version) FROM alarm_versions WHERE alarm_id = $1::uuid`, id); got != want {
				s.t.Errorf("%s: %s: the versions' zones are %q, want %q", s.mode, s.current().name, got, want)
			}
		}
		stored(zone)
		s.Switch()
		s.Do("get it", 200, get("/alarms/"+id, a.auth))
		s.Do("list it", 200, get("/alarms", a.auth))
		s.Advance(time.Second)
		s.Do("move it to Asia/Seoul", 200, patch("/alarms/"+id, alarmEdit("Zone", daily, "1"), a.auth, key("zone-key-0002")))
		stored(zone + ",Asia/Seoul")
		s.Do("delete it", 200, del("/alarms/"+id+"?baseRevision=2", a.auth, key("zone-key-0003")))
	}
}

// alarmZoneUnreadable: an alarm whose version holds EST (written directly; only Go takes it) next to one in Asia/Seoul; want
// is this side's status for what loads the planted alarm. The other alarm alone still reads.
func alarmZoneUnreadable(want int) func(*S) {
	return func(s *S) {
		a := signUp(s, "alice", "Alice")
		// Fixed IDs, so the list's order does not depend on the run.
		id, other := lowID(1), lowID(2)
		s.Do("import two", 200, post("/imports", importBody(importID, importItem(id, "Zone", "1", "2026-12-21T00:00:00Z", daily, ""),
			importItem(other, "Other", "1", "2026-12-21T00:00:00Z", daily, "")), a.auth, key("zone-key-0001")))
		s.Exec(`UPDATE alarm_versions SET zone_id = 'EST' WHERE alarm_id = $1::uuid`, id)
		s.Do("get the other alarm", 200, get("/alarms/"+other, a.auth))
		s.Do("devices of the other alarm", 200, get("/alarms/"+other+"/devices", a.auth))
		s.expect("get the alarm in EST", want, get("/alarms/"+id, a.auth))
		s.expect("list with an alarm in EST", want, get("/alarms", a.auth))
		s.expect("devices with an alarm in EST", want, get("/devices", a.auth))
		s.Advance(time.Second)
		s.expect("move the alarm in EST", want, patch("/alarms/"+id, alarmEdit("Zone", daily, "1"), a.auth, key("zone-key-0003")))
		if want == 200 {
			s.Do("delete the moved alarm", 200, del("/alarms/"+id+"?baseRevision=2", a.auth, key("zone-key-0004")))
		} else {
			s.expect("delete the alarm in EST", want, del("/alarms/"+id+"?baseRevision=1", a.auth, key("zone-key-0004")))
		}
	}
}

// alarmZoneUnreadableGroup: a group alarm whose version holds EST (written directly), made by carol (an Admin: making a group
// alarm is not taking part in it), bob taking part and alice not; want is this side's status for what loads it. Every
// member's list holds the alarm, the device list counts only the alarms its user takes part in.
func alarmZoneUnreadableGroup(want int) func(*S) {
	return func(s *S) {
		a := signUp(s, "alice", "Alice")
		s.Advance(time.Second)
		b := signUp(s, "bob", "Bob")
		s.Advance(time.Second)
		c := signUp(s, "carol", "Carol")
		seedGroup(s)
		s.Advance(time.Second)
		id := s.Do("carol creates a group alarm", 201, post("/alarms", groupAlarm("Family", daily), c.auth, key("zone-key-0001"))).Field("definition.alarmId")
		s.Advance(time.Second)
		s.Do("bob opts in", 200, put("/alarms/"+id+"/participation", selfOnly(true, 5, "0", ""), b.auth, key("zone-key-0002")))
		s.Exec(`UPDATE alarm_versions SET zone_id = 'EST' WHERE alarm_id = $1::uuid`, id)
		s.expect("bob gets the group alarm in EST", want, get("/alarms/"+id, b.auth))
		s.expect("alice's list with a group alarm in EST", want, get("/alarms", a.auth))
		s.expect("bob's list with a group alarm in EST", want, get("/alarms", b.auth))
		s.expect("carol's list with a group alarm in EST", want, get("/alarms", c.auth))
		s.expect("bob's devices with a group alarm in EST", want, get("/devices", b.auth))
		s.Do("alice's devices with a group alarm in EST", 200, get("/devices", a.auth))
		s.Do("carol's devices with a group alarm in EST", 200, get("/devices", c.auth))
	}
}

// alarmZoneRename: an alarm whose version holds SystemV/EST5 (written directly; only Kotlin takes it) renamed with the same
// schedule sent again: want is this side's status.
func alarmZoneRename(want int) func(*S) {
	return func(s *S) {
		a := signUp(s, "alice", "Alice")
		id := s.Do("create", 201, post("/alarms", personal("Zone", daily), a.auth, key("zone-key-0001"))).Field("definition.alarmId")
		s.Exec(`UPDATE alarm_versions SET zone_id = 'SystemV/EST5' WHERE alarm_id = $1::uuid`, id)
		s.Do("get the planted alarm", 200, get("/alarms/"+id, a.auth))
		s.Advance(time.Second)
		s.expect("rename the planted alarm", want, patch("/alarms/"+id, alarmEdit("Renamed", rule("07:30", 127, "SystemV/EST5", "2026-12-22", ""), "1"), a.auth, key("zone-key-0002")))
	}
}
