//go:build parity

package parity

import (
	"encoding/json"
	"fmt"
	"strings"
	"time"
)

// g7Part2Gaps is the 2a re-review's gap scenarios: the coverage table checked again assertion by assertion against the
// Kotlin test bodies (parity/coverage.md, README "G7 2단계 앞부분"); each fills Kotlin assertions no scenario or Go test saw.
// The expected statuses and codes are the Kotlin tests', by hand.
var g7Part2Gaps = []scenario{
	{name: "sound-gaps", cross: true, run: soundGapsScenario},
	{name: "web-guards", cross: true, run: webGuardsScenario},
	{name: "device-gaps", cross: true, run: deviceGapsScenario},
	{name: "enroll-age", cross: true, run: enrollAgeScenario},
	{name: "account-gaps", cross: true, run: accountGapsScenario},
	{name: "refresh-gaps", cross: true, run: refreshGapsScenario},
	{name: "remote-snooze-caps", cross: true, run: remoteSnoozeCapsScenario},
	{name: "sync-gaps", cross: true, run: syncGapsScenario},
	{name: "participation-gaps", cross: true, run: participationGapsScenario},
	{name: "client-address", run: clientAddressScenario}, // the buckets are in memory
}

// soundGapsScenario is SoundTest's personal steps: the same sound sent again explicitly is no change (the revision stays), a
// set sound is kept by an older client's write without one, an unknown id is refused and system_default is accepted.
func soundGapsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	one := s.Do("alice creates One", 201, post("/alarms", personal("One", daily), a.auth, key("sound-key-0001"))).Field("definition.alarmId")
	base := baseOf(s.Do("One as made", 200, get("/alarms/"+one, a.auth)))
	same := s.Do("the default sound sent again", 200, put("/alarms/"+one+"/participation",
		selfOnly(true, 5, base, `,"sound":"larmu_wind_chimes"`), a.auth, key("sound-key-0002")))
	s.wantField("the revision after the same sound", same, "revision", base)
	s.Advance(time.Second)
	set := s.Do("alice picks the dawn birds", 200, put("/alarms/"+one+"/participation",
		selfOnly(true, 5, base, `,"sound":"larmu_dawn_birds"`), a.auth, key("sound-key-0003")))
	s.wantField("the picked sound", set, "sound", "larmu_dawn_birds")
	again := s.Do("the dawn birds sent again", 200, put("/alarms/"+one+"/participation",
		selfOnly(true, 5, set.Field("revision"), `,"sound":"larmu_dawn_birds"`), a.auth, key("sound-key-0004")))
	s.wantField("the revision after the same pick", again, "revision", set.Field("revision"))
	s.Switch()
	s.Advance(time.Second)
	kept := s.Do("an older client snoozes for ten", 200, put("/alarms/"+one+"/participation",
		selfOnly(true, 10, set.Field("revision"), ""), a.auth, key("sound-key-0005")))
	s.wantField("the sound an older client keeps", kept, "sound", "larmu_dawn_birds")
	s.Refuse("alice picks the rain", 400, "INVALID_SOUND", put("/alarms/"+one+"/participation",
		selfOnly(true, 10, kept.Field("revision"), `,"sound":"larmu_rain"`), a.auth, key("sound-key-0006")))
	s.Advance(time.Second)
	sys := s.Do("alice picks the system's sound", 200, put("/alarms/"+one+"/participation",
		selfOnly(true, 10, kept.Field("revision"), `,"sound":"system_default"`), a.auth, key("sound-key-0007")))
	s.wantField("the system's sound", sys, "sound", "system_default")
	s.Do("One after the picks", 200, get("/alarms/"+one, a.auth))
}

// webGuardsScenario is the browser and token guards no scenario sent: a cookie is no bearer token and a bearer token no
// cookie, an unknown token is a plain 401, a browser's write needs the right CSRF token and Origin (and then creates),
// a browser's action has the same guards, is never ahead of its occurrence, replays under its key, is revision-gated for a
// second snooze but not for a dismiss, needs a participation, and another account's browser row is not found to a ringer
// switch. A strict action body refuses a member it does not know.
func webGuardsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	s.Advance(time.Second)
	w := browser(s, "Firefox", "dev:alice")
	token := strings.TrimPrefix(a.auth[1], "Bearer ")
	s.Do("the cookie as a bearer token", 401, get("/devices", bearer(w.cookie)))
	s.Refuse("the bearer token as a cookie", 401, "UNAUTHENTICATED", get("/devices", cookie(token)))
	s.Refuse("an unknown well-formed token", 401, "UNAUTHENTICATED", get("/devices", bearer("las_"+strings.Repeat("x", 43))))
	s.Refuse("a browser's group without CSRF", 403, "CSRF_REQUIRED", post("/groups", `{"name":"G"}`, cookie(w.cookie), H("Origin", origin), key("guard-key-0001")))
	s.Refuse("a browser's group with a wrong CSRF", 403, "CSRF_REQUIRED", post("/groups", `{"name":"G"}`, cookie(w.cookie),
		H("X-CSRF-Token", strings.Repeat("0", 64)), H("Origin", origin), key("guard-key-0001")))
	s.Refuse("a browser's group from another site", 403, "ORIGIN_DENIED", post("/groups", `{"name":"G"}`, cookie(w.cookie),
		H("X-CSRF-Token", w.csrf), H("Origin", "https://evil.example"), key("guard-key-0001")))
	s.Advance(time.Second)
	fam := s.Do("a browser's group", 201, post("/groups", `{"name":"G"}`, w.unsafe("guard-key-0002")...)).Field("groupId")
	t := s.Do("alice invites bob", 201, post("/groups/"+fam+"/invites", `{"maxUses":1}`, a.auth, key("guard-key-0003"))).Field("token")
	s.Do("bob joins", 200, post("/invites/accept", tokenBody(t), b.auth, key("guard-key-0004")))
	s.Advance(time.Second)
	mine := s.Do("alice creates Mine", 201, post("/alarms", personal("Mine", daily), a.auth, key("guard-key-0005"))).Field("definition.alarmId")
	other := s.Do("alice creates Other", 201, post("/alarms", groupAlarmIn(fam, "Other"), a.auth, key("guard-key-0006"))).Field("definition.alarmId")
	o := occ(s, mine, "2026-12-22T22:30:00Z")
	path := "/occurrences/" + o + "/actions"
	bw := browser(s, "Bob's Firefox", "dev:bob")
	s.Refuse("a browser's dismiss far ahead", 404, "NOT_FOUND", post(path, action(aid(1), "DISMISS", self, "0", domainNow(s), ""), w.unsafe("guard-key-0010")...))
	at(s, "2026-12-22T22:30:30Z")
	now := "2026-12-22T22:30:30Z"
	s.Refuse("a browser's dismiss without CSRF", 403, "CSRF_REQUIRED", post(path, action(aid(2), "DISMISS", self, "0", now, ""),
		cookie(w.cookie), H("Origin", origin), key("guard-key-0011")))
	// CSRF comes before the body is read (ActionFanOutTest.webGroupAndNonAndroidSessionsCannotAct).
	s.Refuse("a browser's broken action without CSRF", 403, "CSRF_REQUIRED", post(path, "{not json", cookie(w.cookie), H("Origin", origin),
		key("guard-key-0090")))
	s.Refuse("a browser's dismiss from another site", 403, "ORIGIN_DENIED", post(path, action(aid(2), "DISMISS", self, "0", now, ""),
		cookie(w.cookie), H("X-CSRF-Token", w.csrf), H("Origin", "https://evil.example"), key("guard-key-0011")))
	s.Refuse("an action naming its targets", 400, "INVALID_REQUEST", post(path,
		strings.TrimSuffix(action(aid(2), "DISMISS", self, "0", now, ""), "}")+`,"targetUserIds":["`+b.id+`"]}`, a.auth, key("guard-key-0012")))
	s.Do("alice's phone rings", 200, post("/sync/acks", executionReport(o, mine, "1", "2026-12-22T22:30:00Z", "RINGING", 1,
		`,"ringingCycleId":"cycle-a1","startedAt":"2026-12-22T22:30:00Z"`), a.auth))
	acted(s, s.Do("a browser's snooze", 200, post(path, action(aid(3), "SNOOZE", self, "0", now, "2026-12-22T22:35:30Z"), w.unsafe("guard-key-0013")...)),
		"the browser's snooze", "SNOOZED/1 NONE:SELF_SCOPE 0/0")
	at(s, "2026-12-22T22:30:32Z")
	s.Refuse("a second snooze on the old revision", 409, "MEMBER_REVISION_CONFLICT", post(path,
		action(aid(4), "SNOOZE", self, "0", "2026-12-22T22:30:32Z", "2026-12-22T22:35:32Z"), w.unsafe("guard-key-0014")...))
	dismiss := post(path, action(aid(5), "DISMISS", self, "0", "2026-12-22T22:30:32Z", ""), w.unsafe("guard-key-0015")...)
	acted(s, s.Do("a dismiss on the old revision", 200, dismiss), "the browser's dismiss", "DISMISSED/2 NONE:SELF_SCOPE 0/0")
	replay := s.Do("the dismiss replayed", 200, dismiss)
	s.assert("the replay's header", replay.Header.Get("Idempotency-Replayed"), "true")
	s.state("alice's gate", `SELECT own_kind || ' ' || own_snooze_count FROM member_states WHERE occurrence_id = $1::uuid AND user_id = $2::uuid`,
		"DISMISSED 1", o, a.id)
	g := occ(s, other, "2026-12-22T22:30:00Z")
	s.Refuse("bob's browser acts without taking part", 403, "NOT_PARTICIPATING", post("/occurrences/"+g+"/actions",
		action(aid(6), "DISMISS", self, "0", "2026-12-22T22:30:32Z", ""), bw.unsafe("guard-key-0016")...))
	s.Do("alice's browser rings", 200, put("/devices/"+w.device+"/ringer", `{"enabled":true}`, w.unsafe("guard-key-0017")...))
	s.Refuse("bob switches alice's browser off", 404, "NOT_FOUND", put("/devices/"+w.device+"/ringer", `{"enabled":false}`, b.auth, key("guard-key-0018")))
	s.Do("alice's devices", 200, get("/devices", a.auth))
}

// domainNow is the scenario clock as an instant on the wire.
func domainNow(s *S) string { return s.Now().UTC().Format("2006-01-02T15:04:05Z") }

// deviceGapsScenario is the device steps no scenario sent: a sign-in name is trimmed and a later sign-in without one keeps
// it (the per-alarm device list carries it), the replaced session is a plain 401 and the list holds one row per
// installation with its push token; a resync reaches the one device only, is not found for another account's device or a
// removed one; a session past its 90 days is a plain 401.
func deviceGapsScenario(s *S) {
	s.Do("enroll Alice", 200, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
	first := s.Do("alice's phone named with spaces", 201, post("/devices", deviceBody("dev:alice", "inst-alice-01", "ANDROID",
		`,"displayName":"  Galaxy A40 ","alarmEnabled":true,"pushToken":"push-token-alice-000001"`)))
	s.wantField("the trimmed name", first, "device.displayName", "Galaxy A40")
	tablet := signIn(s, "alice's tablet", "alice", "inst-alice-02", `,"alarmEnabled":true,"pushToken":"push-token-alice-000002"`, 201)
	tab := tablet.Field("device.deviceId")
	s.Advance(time.Second)
	again := s.Do("the phone signs in again without a name", 201, post("/devices", deviceBody("dev:alice", "inst-alice-01", "ANDROID",
		`,"alarmEnabled":true,"pushToken":"push-token-alice-000001"`)))
	s.wantField("the kept name", again, "device.displayName", "Galaxy A40")
	auth := bearer(again.Field("session.sessionToken"))
	s.Refuse("the phone's replaced session", 401, "UNAUTHENTICATED", get("/devices", bearer(first.Field("session.sessionToken"))))
	s.Do("alice's devices", 200, get("/devices", auth))
	b := signUp(s, "bob", "Bob")
	s.Advance(time.Second)
	mine := s.Do("alice creates Mine", 201, post("/alarms", personal("Mine", daily), auth, key("devgap-key-0001"))).Field("definition.alarmId")
	s.Do("Mine's devices", 200, get("/alarms/"+mine+"/devices", auth))
	s.Drain("the pushes before the resync")
	s.Advance(time.Second)
	s.Do("the phone resyncs the tablet", 204, post("/devices/"+tab+"/resync", "", auth, key("devgap-key-0002")))
	s.assert("the resync's pushes", pushTargets(s, s.Drain("the resync's push")), "SYNC_FETCH_HINT push-token-alice-000002")
	s.Refuse("bob resyncs alice's phone", 404, "NOT_FOUND", post("/devices/"+again.Field("device.deviceId")+"/resync", "", b.auth, key("devgap-key-0003")))
	s.Do("the phone removes the tablet", 204, del("/devices/"+tab, auth, key("devgap-key-0004")))
	s.Refuse("the removed tablet resynced", 404, "NOT_FOUND", post("/devices/"+tab+"/resync", "", auth, key("devgap-key-0005")))
	s.Switch()
	s.Advance(91 * 24 * time.Hour)
	s.Refuse("the phone's session after 91 days", 401, "UNAUTHENTICATED", get("/devices", auth))
}

// pushTargets is the sent messages as "eventType token", in order.
func pushTargets(s *S, pushes []string) string {
	s.t.Helper()
	var out []string
	for _, line := range strings.Split(pushSummary(s, pushes), ", ") {
		if f := strings.Fields(line); len(f) == 4 {
			out = append(out, f[0]+" "+f[3])
		} else if line != "" {
			out = append(out, line)
		}
	}
	return strings.Join(out, ", ")
}

// enrollAgeScenario is the age steps of AccountDeviceTest and RightsTest: false is accepted and not kept, an older app's true
// is kept and a sign-up again keeps it, an older app fills it in on an account made without it but never moves a kept one,
// true without a version keeps nothing, a malformed version is refused, a zone that is no IANA id is refused; the data and
// the export carry the fields only where kept, and the deletion clears them.
func enrollAgeScenario(s *S) {
	const age = `,"age16Confirmed":true,"agePolicyVersion":"2026-10"`
	s.Do("enroll Alice", 200, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
	s.Do("enroll Bob with false", 200, post("/account/enroll", enrollBody("dev:bob", "Bob", `,"age16Confirmed":false`)))
	s.Advance(time.Second)
	old := s.Do("enroll Dan from an older app", 200, post("/account/enroll", enrollBody("dev:dan", "Dan", age)))
	kept := old.Field("age16ConfirmedAt")
	s.Advance(time.Minute)
	s.wantField("Dan again", s.Do("enroll Dan again", 200, post("/account/enroll", enrollBody("dev:dan", "Dan", ""))), "age16ConfirmedAt", kept)
	s.Do("an older app fills Alice in", 200, post("/account/enroll", enrollBody("dev:alice", "Alice", age)))
	s.wantField("Dan's kept value", s.Do("enroll Dan from the older app again", 200, post("/account/enroll", enrollBody("dev:dan", "Dan", age))),
		"age16ConfirmedAt", kept)
	s.Do("enroll Erin with true alone", 200, post("/account/enroll", enrollBody("dev:erin", "Erin", `,"age16Confirmed":true`)))
	s.Refuse("enroll Fay with a malformed age version", 400, "INVALID_POLICY_VERSION",
		post("/account/enroll", enrollBody("dev:fay", "Fay", `,"age16Confirmed":true,"agePolicyVersion":"no spaces allowed"`)))
	s.Do("enroll Gus in UTC+9", 400, post("/account/enroll", strings.Replace(enrollBody("dev:gus", "Gus", ""), "Asia/Seoul", "UTC+9", 1)))
	s.Switch()
	var dan string
	for _, who := range []string{"alice", "bob", "dan"} {
		r := s.Do("sign in "+who, 201, post("/devices", deviceBody("dev:"+who, "inst-"+who+"-01", "ANDROID", "")))
		p := person{auth: bearer(r.Field("session.sessionToken")), device: r.Field("device.deviceId"), id: r.Field("session.userId")}
		reauth(s, who+" signs in again", who, p)
		s.Do(who+"'s data", 200, get("/account/data", p.auth))
		job := s.Do(who+" exports", 202, post("/account/export", "", p.auth, key("age-key-"+who))).Field("jobId")
		s.RightsJobs(who+"'s export is made", "1/0")
		s.Do(who+"'s export", 200, get("/account/export/"+job, p.auth))
		if who == "dan" {
			dan = p.id
			s.Do("dan deletes his account", 202, post("/account/deletion", `{"confirm":true}`, p.auth, key("age-key-dan-deletion")))
		}
	}
	s.Drain("the deletion's pushes")
	s.RightsJobs("the deletion completes", "0/1")
	s.state("dan's age fields", `SELECT coalesce(age16_confirmed_at::text, '-') || ' ' || coalesce(age_policy_version, '-') || ' ' || deletion_status
		FROM users WHERE id = $1::uuid`, "- - DELETED", dan)
}

// accountGapsScenario is ReviewFixesTest m2: the reauth window runs from the Google sign-in's auth_time, so a token signed in
// six minutes ago opens it for four more, and the same sign-in cannot open it again.
func accountGapsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	signedIn := s.Now().Add(-6 * time.Minute)
	s.Do("alice signs in again, six minutes after Google", 200, post("/sessions/reauth", `{"idToken":"dev:alice:`+unix(signedIn)+`"}`, a.auth))
	s.Do("alice reads her data", 200, get("/account/data", a.auth))
	s.Switch()
	s.Advance(5 * time.Minute)
	s.Refuse("alice reads her data eleven minutes after Google", 401, "REAUTH_REQUIRED", get("/account/data", a.auth))
	s.Refuse("the same sign-in again", 401, "REAUTH_STALE", post("/sessions/reauth", `{"idToken":"dev:alice:`+unix(signedIn)+`"}`, a.auth))
}

// refreshGapsScenario is PairingTest.desktopSessionRefresh's steps the refresh scenario left: the traded token is a plain 401,
// the renewed one outlives the replay window whose sealed grant the housekeeping clears, a removed PC cannot refresh and a
// refresh without a session is a 401.
func refreshGapsScenario(s *S) {
	s.Do("enroll", 200, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
	pc := s.Do("sign in desktop", 201, post("/devices", deviceBody("dev:alice", "inst-alice-pc", "DESKTOP", `,"alarmEnabled":true`)))
	old := bearer(pc.Field("session.sessionToken"))
	phone := bearer(s.Do("sign in android", 201, post("/devices", deviceBody("dev:alice", "inst-alice-01", "ANDROID", ""))).Field("session.sessionToken"))
	s.Advance(30 * time.Hour)
	renewed := bearer(s.Do("refresh", 200, post("/sessions/refresh", "", old, key("rgap-key-0001"))).Field("sessionToken"))
	s.Refuse("the traded token", 401, "UNAUTHENTICATED", get("/devices", old))
	s.Do("the renewed token", 200, get("/devices", renewed))
	s.state("the sealed grant", `SELECT count(*)::text FROM sessions WHERE rotated_grant IS NOT NULL`, "1")
	s.Switch()
	s.Advance(3 * time.Minute)
	s.Housekeeping("after the window")
	s.state("the sealed grant after the window", `SELECT count(*)::text FROM sessions WHERE rotated_grant IS NOT NULL`, "0")
	s.Do("the renewed token after the window", 200, get("/devices", renewed))
	s.Do("the phone removes the PC", 204, del("/devices/"+pc.Field("device.deviceId"), phone, key("rgap-key-0002")))
	s.Refuse("the removed PC refreshes", 401, "SESSION_REVOKED", post("/sessions/refresh", "", renewed, key("rgap-key-0003")))
	s.Do("a refresh without a session", 401, post("/sessions/refresh", "", key("rgap-key-0004")))
}

// optIn takes part in the group alarm: both remote actions to the group with consent, or self only with nothing.
func optIn(s *S, label string, p person, alarm string, group bool, k string) Resp {
	s.t.Helper()
	base := baseOf(s.Do(label+": read", 200, get("/alarms/"+alarm, p.auth)))
	body := selfOnly(true, 5, base, "")
	if group {
		body = participation(true, 5, cg, cg, true, true, base, `,"consentConfirmed":true`)
	}
	return s.Do(label, 200, put("/alarms/"+alarm+"/participation", body, p.auth, key(k)))
}

// fanTargeted asserts an ActionResponse's fanOut.targeted.
func fanTargeted(s *S, r Resp, label string, want int) {
	s.t.Helper()
	var out struct {
		FanOut struct {
			Targeted int `json:"targeted"`
		} `json:"fanOut"`
	}
	if decodeInto(s, r, label, &out) {
		s.assert(label, fmt.Sprint(out.FanOut.Targeted), fmt.Sprint(want))
	}
}

// remoteSnoozeCapsScenario is ActionFanOutTest's remote snooze flow: no ringing evidence or evidence older than 30 seconds
// reaches nobody, an actor without snooze consent sends nothing (ACTOR_CONSENT_OFF), a fresh one reaches bob (gate 1/1),
// the same actor within 60 seconds is cooled down, another reaches him (2/2), a third is held by the remote cap of two
// protecting his own last snooze, which he then spends (3/2) before SNOOZE_LIMIT. A member whose phone rang may still close
// the occurrence after opting out; one who never rang may not. The own snooze is a step: 3 and 30 minutes, never 7.
func remoteSnoozeCapsScenario(s *S) {
	fam, a, b, c, d := family(s)
	s.Advance(time.Second)
	gid := s.Do("alice creates Family", 201, post("/alarms", groupAlarmIn(fam, "Family"), a.auth, key("caps-key-0001"))).Field("definition.alarmId")
	optIn(s, "alice takes part", a, gid, true, "caps-key-0002")
	optIn(s, "bob takes part", b, gid, true, "caps-key-0003")
	optIn(s, "carol takes part for herself", c, gid, false, "caps-key-0004")
	optIn(s, "dave takes part", d, gid, true, "caps-key-0005")
	o := occ(s, gid, "2026-12-22T22:30:00Z")
	path := "/occurrences/" + o + "/actions"
	ring := func(seq int) {
		s.t.Helper()
		s.Do(fmt.Sprintf("bob's phone rings %d", seq), 200, post("/sync/acks", executionReport(o, gid, "1", "2026-12-22T22:30:00Z", "RINGING", seq,
			fmt.Sprintf(`,"ringingCycleId":"cycle-bob-%d"`, seq)), b.auth))
	}
	snooze := func(label string, p person, n int, base string) Resp {
		s.t.Helper()
		now := s.Now()
		return s.Do(label, 200, post(path, action(aid(n), "SNOOZE", cg, base, domainNow(s), domainAt(now.Add(5*time.Minute))), p.auth, key(fmt.Sprintf("caps-key-%04d", 100+n))))
	}
	gate := func(label, want string) {
		s.t.Helper()
		s.state(label, `SELECT snooze_count || '/' || remote_snooze_count FROM member_action_gates WHERE occurrence_id = $1::uuid AND user_id = $2::uuid`, want, o, b.id)
	}
	at(s, "2026-12-22T22:30:30Z")
	fanTargeted(s, snooze("alice snoozes for the group before any ringing", a, 1, "0"), "without evidence", 0)
	ring(1)
	s.Advance(31 * time.Second)
	fanTargeted(s, snooze("dave snoozes for the group on old evidence", d, 2, "0"), "on old evidence", 0)
	ring(2)
	s.Advance(time.Second)
	s.wantField("carol without consent", snooze("carol snoozes for the group without consent", c, 3, "0"), "fanOut.reason", "ACTOR_CONSENT_OFF")
	fanTargeted(s, snooze("dave snoozes for the group", d, 4, "1"), "dave's snooze", 1)
	gate("bob's gate after dave", "1/1")
	fanTargeted(s, snooze("dave again within a minute", d, 5, "2"), "the cooldown", 0)
	s.Advance(5 * time.Second)
	ring(3)
	fanTargeted(s, snooze("alice snoozes for the group again", a, 6, "1"), "alice's second", 1)
	gate("bob's gate after alice", "2/2")
	s.Advance(70 * time.Second)
	ring(4)
	e := signUp(s, "erin", "Erin")
	t := s.Do("alice invites erin", 201, post("/groups/"+fam+"/invites", `{"maxUses":1}`, a.auth, key("caps-key-0006"))).Field("token")
	s.Do("erin joins", 200, post("/invites/accept", tokenBody(t), e.auth, key("caps-key-0007")))
	optIn(s, "erin takes part", e, gid, true, "caps-key-0008")
	fanTargeted(s, snooze("erin snoozes for the group", e, 7, "0"), "the remote cap", 0)
	own := s.Do("bob snoozes himself", 200, post(path, action(aid(8), "SNOOZE", self, "0", domainNow(s), domainAt(s.Now().Add(5*time.Minute))), b.auth, key("caps-key-0108")))
	s.Refuse("bob snoozes once more", 422, "SNOOZE_LIMIT", post(path, action(aid(9), "SNOOZE", self, own.Field("state.revision"), domainNow(s),
		domainAt(s.Now().Add(5*time.Minute))), b.auth, key("caps-key-0109")))
	gate("bob's gate at the end", "3/2")
	s.Switch()
	base := baseOf(s.Do("bob opts out: read", 200, get("/alarms/"+gid, b.auth)))
	s.Do("bob opts out", 200, put("/alarms/"+gid+"/participation", selfOnly(false, 5, base, ""), b.auth, key("caps-key-0009")))
	s.Do("bob, rung, dismisses after opting out", 200, post(path, action(aid(10), "DISMISS", self, own.Field("state.revision"), domainNow(s), ""), b.auth, key("caps-key-0110")))
	base = baseOf(s.Do("carol opts out: read", 200, get("/alarms/"+gid, c.auth)))
	s.Do("carol opts out", 200, put("/alarms/"+gid+"/participation", selfOnly(false, 5, base, ""), c.auth, key("caps-key-0010")))
	s.Refuse("carol, never rung, dismisses after opting out", 403, "NOT_PARTICIPATING", post(path, action(aid(11), "DISMISS", self, "1", domainNow(s), ""), c.auth, key("caps-key-0111")))
	at(s, "2026-12-23T22:30:30Z")
	next := "/occurrences/" + occ(s, gid, "2026-12-23T22:30:00Z") + "/actions"
	three := s.Do("dave snoozes for three minutes", 200, post(next, action(aid(12), "SNOOZE", self, "0", domainNow(s), domainAt(s.Now().Add(3*time.Minute))), d.auth, key("caps-key-0112")))
	s.wantField("three minutes", three, "state.snoozeUntil", domainAt(s.Now().Add(3*time.Minute)))
	s.Refuse("dave snoozes for seven minutes", 422, "INVALID_SNOOZE", post(next, action(aid(13), "SNOOZE", self, "1", domainNow(s), domainAt(s.Now().Add(7*time.Minute))), d.auth, key("caps-key-0113")))
	s.Do("dave snoozes for thirty minutes", 200, post(next, action(aid(14), "SNOOZE", self, "1", domainNow(s), domainAt(s.Now().Add(30*time.Minute))), d.auth, key("caps-key-0114")))
}

// domainAt is an instant on the wire.
func domainAt(t time.Time) string { return t.UTC().Format("2006-01-02T15:04:05Z") }

// syncGapsScenario is the sync steps no scenario sent: a signing-out device's apply evidence goes with its session
// (UNKNOWN), a pending group command is in the snapshot until the consent is revoked and never comes back to /sync, not even
// after consenting again; a member back in the group without taking part again is told of no reach; once the housekeeping
// prunes the log an old cursor is 410 and the snapshot's cursor reads on.
func syncGapsScenario(s *S) {
	fam, a, b, _, _ := family(s)
	s.Advance(time.Second)
	gid := s.Do("alice creates Family", 201, post("/alarms", groupAlarmIn(fam, "Family"), a.auth, key("sgap-key-0001"))).Field("definition.alarmId")
	optIn(s, "alice takes part", a, gid, true, "sgap-key-0002")
	optIn(s, "bob takes part", b, gid, true, "sgap-key-0003")
	two := s.Do("alice's second android", 201, post("/devices", deviceBody("dev:alice", "inst-alice-02", "ANDROID", `,"alarmEnabled":true`)))
	second, secondAuth := two.Field("device.deviceId"), bearer(two.Field("session.sessionToken"))
	counted(s, s.Do("the second android applied Family", 200, post("/sync/acks", applyReport(gid, "1"), secondAuth)), "the apply report", "0/0/0/1")
	applyOf := func(label string) string {
		s.t.Helper()
		r := s.Do(label, 200, get("/alarms/"+gid+"/devices", a.auth))
		var l struct {
			Devices []struct{ DeviceID, ApplyState string }
		}
		decodeInto(s, r, label, &l)
		for _, x := range l.Devices {
			if x.DeviceID == second {
				return x.ApplyState
			}
		}
		return "<absent>"
	}
	s.assert("applied", applyOf("Family's devices"), "APPLIED")
	s.Do("the second android signs out", 204, post("/sessions/revoke", `{"scope":"CURRENT"}`, secondAuth, key("sgap-key-0004")))
	s.assert("after the sign-out", applyOf("Family's devices after the sign-out"), "UNKNOWN")
	o := occ(s, gid, "2026-12-22T22:30:00Z")
	at(s, "2026-12-22T22:30:10Z")
	s.Do("alice dismisses for the group", 200, post("/occurrences/"+o+"/actions", action(aid(1), "DISMISS", cg, "0", domainNow(s), ""), a.auth, key("sgap-key-0005")))
	effects := func(label string) string {
		s.t.Helper()
		r := s.Do(label, 200, get("/sync/snapshot", b.auth))
		var snap struct {
			Alarms []struct {
				Effects []json.RawMessage `json:"effects"`
			} `json:"alarms"`
		}
		decodeInto(s, r, label, &snap)
		n := 0
		for _, x := range snap.Alarms {
			n += len(x.Effects)
		}
		return fmt.Sprint(n)
	}
	stops := func(label string) string {
		s.t.Helper()
		n := 0
		for _, e := range pageOf(s, s.Do(label, 200, get("/sync?cursor=0&limit=100", b.auth)), label).Events {
			if e.Type == "STOP_OCCURRENCE" {
				n++
			}
		}
		return fmt.Sprint(n)
	}
	s.assert("the pending effect", effects("bob's snapshot"), "1")
	s.assert("the command", stops("bob's log"), "1")
	s.Switch()
	s.Do("bob revokes both", 200, post("/alarms/"+gid+"/consents/revoke", `{"type":"BOTH"}`, b.auth, key("sgap-key-0006")))
	s.assert("no effect after the revocation", effects("bob's snapshot after the revocation"), "0")
	s.assert("no command after the revocation", stops("bob's log after the revocation"), "0")
	optIn(s, "bob consents again", b, gid, true, "sgap-key-0007")
	s.assert("no command after consenting again", stops("bob's log after consenting again"), "0")
	s.Do("bob leaves", 204, del("/groups/"+fam+"/members/me", b.auth, key("sgap-key-0008")))
	t := s.Do("alice invites bob again", 201, post("/groups/"+fam+"/invites", `{"maxUses":1}`, a.auth, key("sgap-key-0009"))).Field("token")
	s.Do("bob joins again", 200, post("/invites/accept", tokenBody(t), b.auth, key("sgap-key-0010")))
	counted(s, s.Do("bob's phone rings without taking part again", 200, post("/sync/acks", executionReport(o, gid, "1", "2026-12-22T22:30:00Z",
		"RINGING", 1, `,"ringingCycleId":"cycle-bob-1","startedAt":"2026-12-22T22:30:01Z"`), b.auth)), "no reach", "0/1/0/0")
	s.Advance(31 * 24 * time.Hour)
	s.Housekeeping("31 days on")
	s.Refuse("bob's old cursor", 410, "FULL_SYNC_REQUIRED", get("/sync?cursor=1", b.auth))
	cursor := s.Do("bob's fresh snapshot", 200, get("/sync/snapshot", b.auth)).Field("cursor")
	s.Do("bob reads on from the snapshot", 200, get("/sync?cursor="+cursor, b.auth))
}

// participationGapsScenario is S1aReviewTest's legacy row: left opted out with a consent still on (before the fix), it is
// consent OFF, so a browser cannot grant it, an app must confirm, and the confirmed grant is a new epoch.
func participationGapsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	s.Advance(time.Second)
	fam := s.Do("alice creates Family", 201, post("/groups", `{"name":"Family"}`, a.auth, key("pgap-key-0001"))).Field("groupId")
	t := s.Do("alice invites bob", 201, post("/groups/"+fam+"/invites", `{"maxUses":1}`, a.auth, key("pgap-key-0002"))).Field("token")
	s.Do("bob joins", 200, post("/invites/accept", tokenBody(t), b.auth, key("pgap-key-0003")))
	gid := s.Do("alice creates Family's alarm", 201, post("/alarms", groupAlarmIn(fam, "Family"), a.auth, key("pgap-key-0004"))).Field("definition.alarmId")
	on := optIn(s, "bob takes part", b, gid, true, "pgap-key-0005")
	off := s.Do("bob opts out", 200, put("/alarms/"+gid+"/participation", selfOnly(false, 5, on.Field("revision"), ""), b.auth, key("pgap-key-0006")))
	w := browser(s, "Bob's Firefox", "dev:bob")
	back := s.Do("bob's browser opts in", 200, put("/alarms/"+gid+"/participation", selfOnly(true, 5, off.Field("revision"), ""), w.unsafe("pgap-key-0007")...))
	s.Exec(`UPDATE participations SET opted_in = false, allow_remote_dismiss = true WHERE alarm_id = $1::uuid AND user_id = $2::uuid`, gid, b.id)
	grant := participation(true, 5, self, self, true, false, back.Field("revision"), "")
	s.Refuse("bob's browser grants on the old row", 403, "WEB_GRANT_NOT_SUPPORTED", put("/alarms/"+gid+"/participation", grant, w.unsafe("pgap-key-0008")...))
	s.Refuse("bob's app grants without confirming", 422, "CONSENT_CONFIRMATION_REQUIRED", put("/alarms/"+gid+"/participation", grant, b.auth, key("pgap-key-0009")))
	s.Switch()
	re := s.Do("bob's app grants, confirmed", 200, put("/alarms/"+gid+"/participation",
		participation(true, 5, self, self, true, false, back.Field("revision"), `,"consentConfirmed":true`), b.auth, key("pgap-key-0010")))
	s.state("a new epoch", `SELECT (dismiss_consent_epoch > $3::bigint)::text FROM participations WHERE alarm_id = $1::uuid AND user_id = $2::uuid`,
		"true", gid, b.id, off.Field("dismissConsentEpoch"))
	_ = re
}

// clientAddressScenario is ClientAddressTest: CF-Connecting-IP is Caddy's to translate, so 31 enrolments from one forwarded
// address hit the limit whatever it says, and 40 addresses Caddy hands over each have their own bucket.
func clientAddressScenario(s *S) {
	for i := 1; i <= 31; i++ {
		want := 200
		if i == 31 {
			want = 429
		}
		s.Do(fmt.Sprintf("enrolment %d behind one address", i), want, post("/account/enroll", enrollBody("dev:alice", "Alice", ""),
			H("X-Forwarded-For", "203.0.113.9"), H("CF-Connecting-IP", fmt.Sprintf("198.51.100.%d", i))))
	}
	for i := 1; i <= 40; i++ {
		s.Do(fmt.Sprintf("enrolment from 2001:db8::%x", i), 200, post("/account/enroll", enrollBody("dev:alice", "Alice", ""),
			H("X-Forwarded-For", fmt.Sprintf("2001:db8::%x", i))))
	}
}
