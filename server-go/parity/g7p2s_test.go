//go:build parity

package parity

import (
	"encoding/json"
	"fmt"
	"strings"
	"time"
)

// g7Part2Sync is G7 stage 2's gap scenarios on actions, the log and the stream (parity/coverage.md): each covers Kotlin
// tests no earlier scenario follows end to end.
var g7Part2Sync = []scenario{
	{name: "own-devices", cross: true, run: ownDevicesScenario},
	{name: "group-action-late", cross: true, run: groupActionLateScenario},
	{name: "web-actions-users", cross: true, run: webActionsUsersScenario},
	{name: "web-log", cross: true, run: webLogScenario},
	{name: "desktop-actor", cross: true, run: desktopActorScenario},
	{name: "binding-sync", cross: true, run: bindingSyncScenario},
	{name: "events-group-hints", run: eventsGroupHintsScenario}, // an open stream does not cross a switch
}

var g7p2sRefusals = map[string]string{
	"a browser acts without an Origin":          "ORIGIN_REQUIRED",
	"the group snooze replayed as a snooze":     "IDEMPOTENCY_CONFLICT",
	"bob's browser acts after leaving":          "NOT_FOUND",
	"bob's browser acts on Later after leaving": "NOT_FOUND",
	"the quiet desktop's acks":                  "DEVICE_NOT_ALARM_ENABLED",
	"the quiet desktop acts":                    "DEVICE_NOT_ALARM_ENABLED",
	"the iPhone's acks":                         "PLATFORM_NOT_SUPPORTED",
	"the iPhone acts":                           "PLATFORM_NOT_SUPPORTED",
	"the iPhone reports a ring":                 "PLATFORM_NOT_SUPPORTED",
	"the removed desktop's devices":             "SESSION_REVOKED",
}

func init() {
	for label, code := range g7p2sRefusals {
		if old, ok := g7Refusals[label]; ok && old != code {
			panic(fmt.Sprintf("refusal %q has the codes %s and %s", label, old, code))
		}
		g7Refusals[label] = code
	}
}

// morning is the daily alarm's occurrence on day n of the scenario (day 1 is 2026-12-22T22:30:00Z, 07:30 in Seoul).
func morning(n int) string {
	return time.Date(2026, 12, 21+n, 22, 30, 0, 0, time.UTC).Format(time.RFC3339)
}

// past is t (RFC 3339) plus d, as RFC 3339.
func past(t string, d time.Duration) string {
	v, err := time.Parse(time.RFC3339, t)
	if err != nil {
		panic(err)
	}
	return v.Add(d).Format(time.RFC3339)
}

// outboxOf is the pushes queued for a device about an occurrence as "TYPE PRIORITY, …" in queue order
// (OwnDevicesStopTest outbox).
func outboxOf(s *S, label, device, occurrence, want string) {
	s.t.Helper()
	s.state(label, `SELECT coalesce(string_agg(e.type || ' ' || o.priority, ', ' ORDER BY o.id), '') FROM delivery_outbox o
		JOIN sync_events e ON e.event_id = o.event_id WHERE o.device_id = $1::uuid AND e.occurrence_id = $2::uuid`, want, device, occurrence)
}

// execution is one execution report of the daily alarm's first version at planned (RingingReportTest report: the ring
// started a second after it; a stop says when and why).
func execution(o, alarm, planned, status string, seq int, cycle, stoppedAt string) string {
	extra := fmt.Sprintf(`,"ringingCycleId":%q,"startedAt":%q`, cycle, past(planned, time.Second))
	if status != "RINGING" {
		extra += fmt.Sprintf(`,"stoppedAt":%q,"reason":"DISMISS"`, stoppedAt)
	}
	return executionReport(o, alarm, "1", planned, status, seq, extra)
}

// consenting is p taking part in alarm with both consents (TestSupport participate).
func consenting(s *S, label string, p person, alarm, k string) {
	s.t.Helper()
	base := baseOf(s.Do(label+": read", 200, get("/alarms/"+alarm, p.auth)))
	s.Do(label, 200, put("/alarms/"+alarm+"/participation", participation(true, 5, cg, cg, true, true, base, `,"consentConfirmed":true`), p.auth, key(k)))
}

// pair is alice's group Family with bob in it and its daily alarm, both taking part with both consents.
func pair(s *S, prefix string) (string, person, person, string) {
	s.t.Helper()
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	s.Advance(time.Second)
	fam := s.Do("alice creates Family", 201, post("/groups", `{"name":"Family","color":2}`, a.auth, key(prefix+"-key-0001"))).Field("groupId")
	t := s.Do("alice invites bob", 201, post("/groups/"+fam+"/invites", `{"maxUses":1}`, a.auth, key(prefix+"-key-0002"))).Field("token")
	s.Advance(time.Second)
	s.Do("bob joins Family", 200, post("/invites/accept", tokenBody(t), b.auth, key(prefix+"-key-0003")))
	s.Advance(time.Second)
	gid := s.Do("alice creates Family's alarm", 201, post("/alarms", groupAlarmIn(fam, "Family"), a.auth, key(prefix+"-key-0004"))).Field("definition.alarmId")
	s.Advance(time.Second)
	consenting(s, "alice takes part", a, gid, prefix+"-key-0005")
	consenting(s, "bob takes part", b, gid, prefix+"-key-0006")
	return fam, a, b, gid
}

// ownDevicesScenario (OwnDevicesStopTest; RingingReportTest theHeartbeatKeepsTheOtherPhoneOnTheHighStop,
// withoutTheHeartbeatTheStartAloneGoesStale, aStopReportEndsItAndALateBeatDoesNotRingAgain,
// aGroupDismissIsHighOnlyToTheMembersDeviceThatRings, aGroupSnoozeTakesTheHeartbeatAsItsEvidence,
// withoutTheHeartbeatAGroupSnoozeFindsNoRing; DeliveryWorkerTest currentRingingControlIsHighOtherStateNormal), a morning
// each: a dismiss on one of alice's phones is queued for the other in the action's transaction, a HIGH stop when its fresh
// report says it rings (the 30-second evidence a heartbeat renews), else the NORMAL state change; nothing for the phone
// that acted. A stop report ends the evidence, and a beat sent before it (a lower seq) does not bring it back. In the
// group the same rule picks bob's ringing phone for the HIGH stop (his tablet the NORMAL one), and a group snooze reaches
// him only on fresh evidence, its effect for the ring the heartbeat named.
func ownDevicesScenario(s *S) {
	_, a, b, gid := pair(s, "own")
	s.Advance(time.Second)
	second := signIn(s, "alice's second phone", "alice", "inst-alice-02", `,"alarmEnabled":true,"pushToken":"push-token-alice-000002"`, 201)
	a2, a2d := bearer(second.Field("session.sessionToken")), second.Field("device.deviceId")
	tablet := signIn(s, "bob's tablet", "bob", "inst-bob-02", `,"alarmEnabled":true,"pushToken":"push-token-bob-000002"`, 201)
	bt := tablet.Field("device.deviceId")
	s.Advance(time.Second)
	mine := s.Do("alice creates Mine", 201, post("/alarms", personal("Mine", daily), a.auth, key("own-key-0010"))).Field("definition.alarmId")
	s.Switch()
	report := func(label string, auth [2]string, alarm, planned, status string, seq int, cycle, stoppedAt string) {
		s.t.Helper()
		o := occ(s, alarm, planned)
		s.Do(label, 200, post("/sync/acks", execution(o, alarm, planned, status, seq, cycle, stoppedAt), auth))
	}
	dismiss := func(label string, p person, alarm, planned string, n int, scope, want string) {
		s.t.Helper()
		r := s.Do(label, 200, post("/occurrences/"+occ(s, alarm, planned)+"/actions", action(aid(n), "DISMISS", scope, "0", s.Now().Format(time.RFC3339), ""),
			p.auth, key(fmt.Sprintf("own-key-%04d", 100+n))))
		acted(s, r, label, want)
	}

	// Morning 1: no report from the second phone, so the server cannot tell it rings.
	d := morning(1)
	at(s, past(d, 6*time.Second))
	dismiss("alice dismisses on her phone", a, mine, d, 1, self, "DISMISSED/1 NONE:SELF_SCOPE 0/0")
	outboxOf(s, "the second phone's pushes", a2d, occ(s, mine, d), "MEMBER_STATE_CHANGED NORMAL")
	outboxOf(s, "the acting phone's pushes", a.device, occ(s, mine, d), "")

	// Morning 2: the second phone reported it rings.
	d = morning(2)
	at(s, past(d, 2*time.Second))
	report("the second phone rings", a2, mine, d, "RINGING", 1, "cycle-alice-2", "")
	at(s, past(d, 6*time.Second))
	dismiss("alice dismisses while the other rings", a, mine, d, 2, self, "DISMISSED/1 NONE:SELF_SCOPE 0/0")
	outboxOf(s, "the ringing phone's pushes", a2d, occ(s, mine, d), "STOP_OCCURRENCE HIGH")
	outboxOf(s, "the acting phone's pushes, the second morning", a.device, occ(s, mine, d), "")

	// Morning 3: the heartbeat 20 s later keeps the evidence fresh 23 s on (43 s after the start).
	d = morning(3)
	at(s, past(d, 2*time.Second))
	report("the second phone starts", a2, mine, d, "RINGING", 1000, "cycle-alice-3", "")
	at(s, past(d, 22*time.Second))
	report("the second phone beats", a2, mine, d, "RINGING", 2000, "cycle-alice-3", "")
	at(s, past(d, 45*time.Second))
	dismiss("alice dismisses after the beat", a, mine, d, 3, self, "DISMISSED/1 NONE:SELF_SCOPE 0/0")
	outboxOf(s, "the beating phone's pushes", a2d, occ(s, mine, d), "STOP_OCCURRENCE HIGH")

	// Morning 4: the start alone, 43 s old, is stale.
	d = morning(4)
	at(s, past(d, 2*time.Second))
	report("the second phone starts only", a2, mine, d, "RINGING", 1000, "cycle-alice-4", "")
	at(s, past(d, 45*time.Second))
	dismiss("alice dismisses without a beat", a, mine, d, 4, self, "DISMISSED/1 NONE:SELF_SCOPE 0/0")
	outboxOf(s, "the stale phone's pushes", a2d, occ(s, mine, d), "MEMBER_STATE_CHANGED NORMAL")

	// Morning 5: a stop report ends it; a beat sent before the stop, arriving after it, is kept out.
	d = morning(5)
	at(s, past(d, 2*time.Second))
	report("the second phone starts, morning 5", a2, mine, d, "RINGING", 1000, "cycle-alice-5", "")
	at(s, past(d, 5*time.Second))
	report("the second phone stops", a2, mine, d, "STOPPED", 3000, "cycle-alice-5", s.Now().Format(time.RFC3339))
	report("a late beat", a2, mine, d, "RINGING", 2000, "cycle-alice-5", "")
	s.state("the second phone's row", `SELECT status || ' ' || execution_seq FROM device_executions WHERE device_id = $1::uuid AND occurrence_id = $2::uuid`,
		"STOPPED 3000", a2d, occ(s, mine, d))
	at(s, past(d, 8*time.Second))
	dismiss("alice dismisses after the stop", a, mine, d, 5, self, "DISMISSED/1 NONE:SELF_SCOPE 0/0")
	outboxOf(s, "the stopped phone's pushes", a2d, occ(s, mine, d), "MEMBER_STATE_CHANGED NORMAL")

	// Morning 6: alice's group dismiss is HIGH only to bob's device that rings; his tablet gets the state recovery.
	d = morning(6)
	at(s, past(d, 3*time.Second))
	report("bob's phone rings", b.auth, gid, d, "RINGING", 1000, "cycle-bob-6", "")
	at(s, past(d, 6*time.Second))
	dismiss("alice dismisses for the group", a, gid, d, 6, cg, "DISMISSED/1 ACCEPTED 1/0")
	outboxOf(s, "bob's phone's pushes", b.device, occ(s, gid, d), "STOP_OCCURRENCE HIGH")
	outboxOf(s, "bob's tablet's pushes", bt, occ(s, gid, d), "STOP_OCCURRENCE NORMAL")

	snooze := func(label string, n int, planned, want string) {
		s.t.Helper()
		now := s.Now().Format(time.RFC3339)
		r := s.Do(label, 200, post("/occurrences/"+occ(s, gid, planned)+"/actions", action(aid(n), "SNOOZE", cg, "0", now, past(now, 5*time.Minute)),
			a.auth, key(fmt.Sprintf("own-key-%04d", 100+n))))
		acted(s, r, label, want)
	}
	// Morning 7: the heartbeat is the group snooze's evidence, and its cycle the effect's.
	d = morning(7)
	at(s, past(d, 2*time.Second))
	report("bob's phone starts", b.auth, gid, d, "RINGING", 1000, "cycle-bob-a", "")
	at(s, past(d, 22*time.Second))
	report("bob's phone beats", b.auth, gid, d, "RINGING", 2000, "cycle-bob-a", "")
	at(s, past(d, 45*time.Second))
	snooze("alice snoozes for the group after the beat", 7, d, "SNOOZED/1 ACCEPTED 1/0")
	outboxOf(s, "bob's phone's snooze", b.device, occ(s, gid, d), "SNOOZE_OCCURRENCE HIGH")
	s.state("the effect's cycle", `SELECT string_agg(ringing_cycle_id, ',') FROM remote_effects WHERE target_user_id = $1::uuid AND occurrence_id = $2::uuid`,
		"cycle-bob-a", b.id, occ(s, gid, d))

	// Morning 8: without the heartbeat the group snooze finds no ring.
	d = morning(8)
	at(s, past(d, 2*time.Second))
	report("bob's phone starts only", b.auth, gid, d, "RINGING", 1000, "cycle-bob-b", "")
	at(s, past(d, 45*time.Second))
	snooze("alice snoozes for the group without a beat", 8, d, "SNOOZED/1 ACCEPTED 0/1")
}

// groupActionLateScenario (ActionFanOutTest lateGroupActionAndRevocationAndIdempotency): an action the server gets more
// than 120 s after it was taken records the actor's own state only (TOO_LATE); bob's group dismiss then targets no one
// and skips two (alice is dismissed, carol never consented); its replay under the key is the same answer, marked, and another
// body under that key a conflict.
func groupActionLateScenario(s *S) {
	fam, a, b, c, _ := family(s)
	s.Advance(time.Second)
	gid := s.Do("alice creates Family's alarm", 201, post("/alarms", groupAlarmIn(fam, "Family"), a.auth, key("late-key-0001"))).Field("definition.alarmId")
	consenting(s, "alice takes part", a, gid, "late-key-0002")
	consenting(s, "bob takes part", b, gid, "late-key-0003")
	base := baseOf(s.Do("carol reads Family's alarm", 200, get("/alarms/"+gid, c.auth)))
	s.Do("carol takes part for herself", 200, put("/alarms/"+gid+"/participation", selfOnly(true, 5, base, ""), c.auth, key("late-key-0004")))
	s.Switch()
	d := morning(1)
	path := "/occurrences/" + occ(s, gid, d) + "/actions"
	at(s, past(d, 3*time.Minute))
	acted(s, s.Do("alice's dismiss two minutes late", 200, post(path, action(aid(1), "DISMISS", cg, "0", past(d, 59*time.Second), ""), a.auth,
		key("late-key-0010"))), "alice's late dismiss", "DISMISSED/1 NONE:TOO_LATE 0/0")
	body := action(aid(2), "DISMISS", cg, "0", s.Now().Format(time.RFC3339), "")
	first := s.Do("bob dismisses for the group", 200, post(path, body, b.auth, key("late-key-0011")))
	acted(s, first, "bob's group dismiss", "DISMISSED/1 ACCEPTED 0/2")
	replay := s.Do("bob's group dismiss replayed", 200, post(path, body, b.auth, key("late-key-0011")))
	s.assert("the replay's answer", replay.Body, first.Body)
	s.assert("the replay is marked", replay.Header.Get("Idempotency-Replayed"), "true")
	s.expectCode("the group snooze replayed as a snooze", 409, post(path, action(aid(3), "SNOOZE", cg, "1", s.Now().Format(time.RFC3339),
		past(s.Now().Format(time.RFC3339), 5*time.Minute)), b.auth, key("late-key-0011")))
}

// webActionsUsersScenario (S1cTest webActionNeedsOriginAndNeverLeaksAcrossUsers): a browser's action needs the Origin;
// two users' browsers with the very same actionId, body and Idempotency-Key each get a fresh action of their own (no
// replay of the other's receipt); the repeat shortcut reads the caller's own row only; after leaving the group its
// occurrences are not found, materialized or not.
func webActionsUsersScenario(s *S) {
	fam, a, b, gid := pair(s, "webusers")
	aw := browser(s, "alice's browser", "dev:alice")
	bw := browser(s, "bob's browser", "dev:bob")
	s.Switch()
	d := morning(1)
	o := occ(s, gid, d)
	path := "/occurrences/" + o + "/actions"
	at(s, past(d, 30*time.Second))
	now := s.Now().Format(time.RFC3339)
	snooze := action(aid(1), "SNOOZE", self, "0", now, past(now, 5*time.Minute))
	s.expectCode("a browser acts without an Origin", 403, post(path, snooze, cookie(aw.cookie), H("X-CSRF-Token", aw.csrf), key("webusers-key-0010")))
	acted(s, s.Do("alice's browser snoozes", 200, post(path, snooze, aw.unsafe("webusers-key-0011")...)), "alice's browser snoozes", "SNOOZED/1 NONE:SELF_SCOPE 0/0")
	r := s.Do("bob's browser sends the same", 200, post(path, snooze, bw.unsafe("webusers-key-0011")...))
	acted(s, r, "bob's browser snoozes", "SNOOZED/1 NONE:SELF_SCOPE 0/0")
	s.assert("bob's answer is no replay", r.Header.Get("Idempotency-Replayed"), "")
	gates := `SELECT snooze_count || '/' || remote_snooze_count FROM member_action_gates WHERE user_id = $1::uuid AND occurrence_id = $2::uuid`
	s.state("alice's gate", gates, "1/0", a.id, o)
	s.state("bob's gate", gates, "1/0", b.id, o)
	states := `SELECT last_action_id || ' ' || own_kind FROM member_states WHERE user_id = $1::uuid AND occurrence_id = $2::uuid`
	s.state("alice's state", states, aid(1)+" SNOOZED", a.id, o)
	s.state("bob's state", states, aid(1)+" SNOOZED", b.id, o)
	acted(s, s.Do("bob's browser dismisses under the same id", 200, post(path, action(aid(1), "DISMISS", self, "1", now, ""), bw.unsafe("webusers-key-0012")...)),
		"bob's dismiss", "DISMISSED/2 NONE:SELF_SCOPE 0/0")
	s.state("alice's state after bob's dismiss", states, aid(1)+" SNOOZED", a.id, o)
	s.Advance(time.Second)
	later := s.Do("alice creates Later", 201, post("/alarms", groupAlarmIn(fam, "Later"), a.auth, key("webusers-key-0013"))).Field("definition.alarmId")
	s.Do("bob leaves Family", 204, del("/groups/"+fam+"/members/me", b.auth, key("webusers-key-0014")))
	now = s.Now().Format(time.RFC3339)
	s.expectCode("bob's browser acts after leaving", 404, post(path, action(aid(2), "DISMISS", self, "2", now, ""), bw.unsafe("webusers-key-0015")...))
	s.expectCode("bob's browser acts on Later after leaving", 404, post("/occurrences/"+occ(s, later, d)+"/actions", action(aid(3), "DISMISS", self, "0", now, ""),
		bw.unsafe("webusers-key-0016")...))
}

// typesOf is a log page's event types, "TYPE TYPE …".
func typesOf(p logPage) string {
	var out []string
	for _, e := range p.events {
		var head struct {
			Type string `json:"type"`
		}
		_ = json.Unmarshal([]byte(e), &head)
		out = append(out, head.Type)
	}
	return strings.Join(out, " ")
}

// fieldsOf is the events of a log page with the type as "TYPE:field" for each, the field read from the envelope
// (a nested path through the payload text when it starts with "payload.").
func fieldsOf(s *S, p logPage, field string) string {
	s.t.Helper()
	var out []string
	for _, e := range p.events {
		var env map[string]any
		if err := json.Unmarshal([]byte(e), &env); err != nil {
			s.t.Fatal(err)
		}
		v := ""
		if rest, ok := strings.CutPrefix(field, "payload."); ok {
			var payload any
			if err := json.Unmarshal([]byte(fmt.Sprint(env["payload"])), &payload); err == nil {
				v = walk(payload, rest)
			}
		} else {
			v = walk(env, field)
		}
		out = append(out, fmt.Sprintf("%v:%s", env["type"], v))
	}
	return strings.Join(out, " ")
}

// walk is the member at a dotted path of a decoded JSON value, "-" when absent.
func walk(v any, path string) string {
	for _, p := range strings.Split(path, ".") {
		m, ok := v.(map[string]any)
		if !ok {
			return "-"
		}
		if v, ok = m[p]; !ok || v == nil {
			return "-"
		}
	}
	return fmt.Sprint(v)
}

// webLogScenario (S1cTest phoneSelfAndGroupEffectsReachTheWebSessionLog): bob's ringing browser reads from its ring
// plan's cursor his phone's own snooze (the SELF command and his state) and alice's group dismiss (the GROUP_REMOTE
// command); its stream, resumed from that cursor with the cookie, replays the same; his consent revocation then cancels
// the pending dismiss: its command is no longer in the log, the revocation is.
func webLogScenario(s *S) {
	_, a, b, gid := pair(s, "weblog")
	bw := browser(s, "bob's browser", "dev:bob")
	s.Do("bob's browser rings", 200, put("/devices/"+bw.device+"/ringer", ringer(true), bw.unsafe("weblog-key-0010")...))
	s.Switch()
	d := morning(1)
	path := "/occurrences/" + occ(s, gid, d) + "/actions"
	at(s, past(d, 30*time.Second))
	cursor := s.Do("bob's browser's ring plan", 200, get("/ring-plan", cookie(bw.cookie))).Field("cursor")
	now := s.Now().Format(time.RFC3339)
	acted(s, s.Do("bob snoozes on his phone", 200, post(path, action(aid(1), "SNOOZE", self, "0", now, past(now, 5*time.Minute)), b.auth, key("weblog-key-0011"))),
		"bob's snooze", "SNOOZED/1 NONE:SELF_SCOPE 0/0")
	acted(s, s.Do("alice dismisses for the group", 200, post(path, action(aid(2), "DISMISS", cg, "0", now, ""), a.auth, key("weblog-key-0012"))),
		"alice's group dismiss", "DISMISSED/1 ACCEPTED 1/0")
	log := logAfter(s, "bob's browser's log", cursor, cookie(bw.cookie))
	s.assert("bob's browser's log", typesOf(log), "SNOOZE_OCCURRENCE MEMBER_STATE_CHANGED STOP_OCCURRENCE")
	s.assert("the sources", fieldsOf(s, log, "source"), "SNOOZE_OCCURRENCE:SELF MEMBER_STATE_CHANGED:- STOP_OCCURRENCE:GROUP_REMOTE")
	s.assert("the state", fieldsOf(s, log, "payload.state.kind"), "SNOOZE_OCCURRENCE:SNOOZED MEMBER_STATE_CHANGED:SNOOZED STOP_OCCURRENCE:-")
	st := s.Open("bob's browser streams from the cursor", get("/events", cookie(bw.cookie), H("Last-Event-ID", cursor)))
	expectFrames(s, st, "the stream replays the log", log.frames()...)
	st.Close()
	s.Do("bob revokes his dismiss consent", 200, post("/alarms/"+gid+"/consents/revoke", `{"type":"DISMISS"}`, b.auth, key("weblog-key-0013")))
	s.assert("bob's browser's log after the revocation", typesOf(logAfter(s, "bob's browser's log after the revocation", cursor, cookie(bw.cookie))),
		"SNOOZE_OCCURRENCE MEMBER_STATE_CHANGED CONSENT_CHANGED REMOTE_EFFECT_REVOKED")
}

// desktopActorScenario (DesktopActorTest): a desktop with alarms reports acks and rings and acts for itself and the
// group; its ring is a member's evidence for a remote snooze like a phone's; one without alarms, and an iPhone, are
// refused; a removed desktop gets the durable SESSION_REVOKED event and no push row (it has no FCM address).
func desktopActorScenario(s *S) {
	_, a, b, gid := pair(s, "desk")
	mine := s.Do("alice creates Mine", 201, post("/alarms", personal("Mine", daily), a.auth, key("desk-key-0010"))).Field("definition.alarmId")
	desktop := func(label, subject, installation string, alarms bool) (person, Resp) {
		s.t.Helper()
		s.Advance(time.Second)
		r := s.Do(label, 201, post("/devices", deviceBody("dev:"+subject, installation, "DESKTOP", fmt.Sprintf(`,"alarmEnabled":%t`, alarms))))
		return person{auth: bearer(r.Field("session.sessionToken")), device: r.Field("device.deviceId"), id: r.Field("session.userId")}, r
	}
	pc, _ := desktop("alice's desktop", "alice", "desktop-alice-1", true)
	s.Switch()
	d := morning(1)
	o := occ(s, gid, d)
	path := "/occurrences/" + o + "/actions"
	at(s, past(d, 30*time.Second))
	now := s.Now().Format(time.RFC3339)
	s.Do("the desktop's acks", 200, post("/sync/acks", `{"acks":[]}`, pc.auth))
	s.Do("the desktop rings", 200, post("/sync/acks", ringingReport(o, gid, d, 1, "cycle-pc"), pc.auth))
	s.Do("bob's phone rings", 200, post("/sync/acks", ringingReport(o, gid, d, 1, "cycle-bob"), b.auth))
	snoozed := s.Do("the desktop snoozes for the group", 200, post(path, action(aid(1), "SNOOZE", cg, "0", now, past(now, 5*time.Minute)), pc.auth, key("desk-key-0011")))
	acted(s, snoozed, "the desktop's group snooze", "SNOOZED/1 ACCEPTED 1/0")
	s.assert("bob's log has the snooze", fmt.Sprint(strings.Contains(typesOf(logAfter(s, "bob's log", "", b.auth)), "SNOOZE_OCCURRENCE")), "true")
	acted(s, s.Do("the desktop dismisses", 200, post(path, action(aid(2), "DISMISS", self, snoozed.Field("state.revision"), now, ""), pc.auth, key("desk-key-0012"))),
		"the desktop's dismiss", "DISMISSED/2 NONE:SELF_SCOPE 0/0")

	// Morning 2: bob has only a desktop ringing; it is the evidence.
	bpc, _ := desktop("bob's desktop", "bob", "desktop-bob-1", true)
	d = morning(2)
	o = occ(s, gid, d)
	at(s, past(d, 30*time.Second))
	now = s.Now().Format(time.RFC3339)
	s.Do("bob's desktop rings", 200, post("/sync/acks", ringingReport(o, gid, d, 1, "cycle-bob-pc"), bpc.auth))
	acted(s, s.Do("alice snoozes for the group", 200, post("/occurrences/"+o+"/actions", action(aid(3), "SNOOZE", cg, "0", now, past(now, 5*time.Minute)),
		a.auth, key("desk-key-0013"))), "alice's group snooze", "SNOOZED/1 ACCEPTED 1/0")

	// Without alarms, and an iPhone: refused.
	quiet, _ := desktop("alice's quiet desktop", "alice", "desktop-alice-2", false)
	s.Advance(time.Second)
	ios := s.Do("alice's iPhone", 201, post("/devices", deviceBody("dev:alice", "ios-alice-1", "IOS", `,"alarmEnabled":true`)))
	iauth := bearer(ios.Field("session.sessionToken"))
	om := occ(s, mine, d)
	now = s.Now().Format(time.RFC3339)
	s.expectCode("the quiet desktop's acks", 403, post("/sync/acks", `{"acks":[]}`, quiet.auth))
	s.expectCode("the quiet desktop acts", 403, post("/occurrences/"+om+"/actions", action(aid(4), "DISMISS", self, "0", now, ""), quiet.auth, key("desk-key-0014")))
	s.expectCode("the iPhone's acks", 403, post("/sync/acks", `{"acks":[]}`, iauth))
	s.expectCode("the iPhone acts", 403, post("/occurrences/"+om+"/actions", action(aid(5), "DISMISS", self, "0", now, ""), iauth, key("desk-key-0015")))
	s.expectCode("the iPhone reports a ring", 403, post("/sync/acks", ringingReport(om, mine, d, 1, "cycle-ios"), iauth))

	// Removed: the durable event, no push row, no address.
	s.Do("alice removes her desktop", 204, del("/devices/"+pc.device, a.auth, key("desk-key-0016")))
	s.expectCode("the removed desktop's devices", 401, get("/devices", pc.auth))
	s.state("the removed desktop's events", `SELECT count(*) || ' ' || bool_and(payload LIKE '%"reason":"DEVICE_REMOVED"%') FROM sync_events
		WHERE type = 'SESSION_REVOKED' AND aggregate_id = $1::uuid`, "1 true", pc.device)
	s.state("the removed desktop's pushes", `SELECT count(*)::text FROM delivery_outbox WHERE device_id = $1::uuid`, "0", pc.device)
	s.state("the removed desktop's address", `SELECT coalesce(push_token_hash::text, '<none>') FROM devices WHERE id = $1::uuid`, "<none>", pc.device)
}

// bindingSyncScenario (ReviewFixesTest m4BindingChangesAreDeviceScopedAndMonotonic): bob's phone switches his tablet's
// binding off; the tablet's log gets a PARTICIPATION_CHANGED carrying its binding at a revision past the participation's,
// the phone's carries no binding (another device's is not projected to it), and only the tablet gets a push.
func bindingSyncScenario(s *S) {
	at(s, past(morning(1), -time.Minute))
	b := signUp(s, "bob", "Bob")
	s.Advance(time.Second)
	alarm := s.Do("bob creates Mine", 201, post("/alarms", personal("Mine", daily), b.auth, key("binding-key-0001"))).Field("definition.alarmId")
	tablet := signIn(s, "bob's tablet", "bob", "inst-bob-02", `,"alarmEnabled":true,"pushToken":"push-token-bob-000002"`, 201)
	tauth, tid := bearer(tablet.Field("session.sessionToken")), tablet.Field("device.deviceId")
	before := s.Do("bob reads Mine", 200, get("/alarms/"+alarm, b.auth)).Field("participation.revision")
	s.Exec(`UPDATE delivery_outbox SET status = 'sent'`)
	s.Switch()
	s.Advance(time.Second)
	s.Do("the phone switches the tablet off", 200, put("/devices/"+tid+"/alarm-bindings/"+alarm, `{"enabled":false,"baseRevision":"0"}`, b.auth, key("binding-key-0002")))
	last := func(label string, auth [2]string) envelope {
		s.t.Helper()
		var found envelope
		for _, e := range syncOf(s, label, "?cursor=0&limit=100", auth).Events {
			if e.Type == "PARTICIPATION_CHANGED" {
				found = e
			}
		}
		if found.Type == "" {
			s.t.Errorf("%s/%s %s: no PARTICIPATION_CHANGED", s.mode, s.current().name, label)
		}
		return found
	}
	binding := func(e envelope) string {
		var p map[string]any
		_ = json.Unmarshal([]byte(e.Payload), &p)
		return walk(p, "binding.deviceId")
	}
	forTablet := last("the tablet's log", tauth)
	s.assert("the tablet's binding", binding(forTablet), tid)
	var revision struct {
		AggregateRevision string `json:"aggregateRevision"`
	}
	for _, e := range logAfter(s, "the tablet's log as text", "", tauth).events {
		if strings.Contains(e, forTablet.EventID) {
			_ = json.Unmarshal([]byte(e), &revision)
		}
	}
	s.assert("the binding change is past the participation", fmt.Sprint(mustInt(s, revision.AggregateRevision) > mustInt(s, before)), "true")
	s.assert("the phone's binding", binding(last("the phone's log", b.auth)), "-")
	s.state("the pending pushes", `SELECT coalesce(string_agg(DISTINCT device_id::text, ','), '') FROM delivery_outbox WHERE status = 'pending'`, tid)
}

// eventsGroupHintsScenario (ReviewFixesTest m5SseFollowsMembershipAndSessionOnEveryWake, m5OptInChangeNotifiesTheGroup):
// a member's stream gets the group hint for alice's sharing and for a member's opt-in; once bob has left the group his
// tablet's stream gets no more of its hints; removing the tablet ends its stream with session-revoked.
func eventsGroupHintsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	tablet := signIn(s, "bob's tablet", "bob", "inst-bob-02", `,"alarmEnabled":true`, 201)
	tauth, tid := bearer(tablet.Field("session.sessionToken")), tablet.Field("device.deviceId")
	s.Advance(time.Second)
	fam := s.Do("alice creates Family", 201, post("/groups", `{"name":"Family","color":2}`, a.auth, key("hints-key-0001"))).Field("groupId")
	t := s.Do("alice invites bob", 201, post("/groups/"+fam+"/invites", `{"maxUses":1}`, a.auth, key("hints-key-0002"))).Field("token")
	s.Advance(time.Second)
	s.Do("bob joins Family", 200, post("/invites/accept", tokenBody(t), b.auth, key("hints-key-0003")))
	s.Advance(time.Second)
	gid := s.Do("alice creates Family's alarm", 201, post("/alarms", groupAlarmIn(fam, "Family"), a.auth, key("hints-key-0004"))).Field("definition.alarmId")

	start := logAfter(s, "the tablet's log", "", tauth)
	st := s.Open("the tablet streams", get("/events", tauth))
	expectFrames(s, st, "the tablet's log replayed", start.frames()...)
	aliceStart := logAfter(s, "alice's log", "", a.auth)
	ast := s.Open("alice streams", get("/events?cursor="+aliceStart.next, a.auth))

	s.Advance(time.Second)
	s.Do("alice shares", 200, put("/groups/"+fam+"/members/me/sharing", `{"shareResponse":true,"baseShareRevision":"0"}`, a.auth, key("hints-key-0005")))
	shared := logAfter(s, "the tablet's log after alice shares", start.next, tauth)
	expectFrames(s, st, "alice's sharing on the tablet's stream", plus(shared.frames(), groupHint)...)
	expectFrames(s, ast, "alice's sharing on her stream", plus(logAfter(s, "alice's log after she shares", aliceStart.next, a.auth).frames(), groupHint)...)

	s.Advance(time.Second)
	base := baseOf(s.Do("bob reads Family's alarm", 200, get("/alarms/"+gid, b.auth)))
	s.Do("bob takes part for himself", 200, put("/alarms/"+gid+"/participation", selfOnly(true, 5, base, ""), b.auth, key("hints-key-0006")))
	optIn := logAfter(s, "the tablet's log after bob takes part", shared.next, tauth)
	expectFrames(s, st, "bob's opt-in on the tablet's stream", plus(optIn.frames(), groupHint)...)
	expectFrames(s, ast, "bob's opt-in on alice's stream", groupHint)
	ast.Close()

	s.Advance(time.Second)
	s.Do("bob leaves Family", 204, del("/groups/"+fam+"/members/me", b.auth, key("hints-key-0007")))
	left := logAfter(s, "the tablet's log after bob leaves", optIn.next, tauth)
	expectFrames(s, st, "bob's leaving on the tablet's stream", left.frames()...)
	s.Advance(time.Second)
	s.Do("alice stops sharing", 200, put("/groups/"+fam+"/members/me/sharing", `{"shareResponse":false,"baseShareRevision":"1"}`, a.auth, key("hints-key-0008")))
	st.Quiet("no hints after leaving", 500*time.Millisecond)
	s.Do("bob removes the tablet", 204, del("/devices/"+tid, b.auth, key("hints-key-0009")))
	s.assert("the removed tablet's stream", framesOf(st.End("the removed tablet's stream")), `event: session-revoked|data: {"reason":"DEVICE_REMOVED"}`)
}
