//go:build parity

package parity

import (
	"encoding/json"
	"fmt"
	"strconv"
	"strings"
	"time"
)

// G7 2단계 뒷부분: the Kotlin tests of concurrent requests (race_test.go), the authorization matrix and the twenty-member
// fan-out.
var g7Part2Races = []scenario{
	{name: "race-device-limit", cross: true, run: raceDeviceLimitScenario},
	{name: "race-own-snooze", cross: true, run: raceOwnSnoozeScenario},
	{name: "race-remote-snooze", cross: true, run: raceRemoteSnoozeScenario},
	{name: "race-invite", cross: true, run: raceInviteScenario},
	{name: "race-group-full", cross: true, run: raceGroupFullScenario},
	{name: "race-group-delete", cross: true, run: raceGroupDeleteScenario},
	{name: "race-pairing-complete", cross: true, run: racePairingCompleteScenario},
	{name: "race-succession/locks", cross: true, run: raceSuccessionLocksScenario},
	{name: "race-succession/leave-delete", cross: true, run: raceSuccessionLeaveDeleteScenario},
	{name: "race-succession/owners", cross: true, run: raceSuccessionOwnersScenario},
	{name: "race-succession/transfers", cross: true, run: raceSuccessionTransfersScenario},
	{name: "race-web-sign-in", cross: true, run: raceWebSignInScenario},
	{name: "race-ringer", cross: true, run: raceRingerScenario},
}

// deviceCounts is a DeviceList as "active/limit, alarms on/off".
func deviceCounts(r Resp) string {
	var l struct {
		Active int `json:"activeAlarmDevices"`
		Limit  int `json:"alarmDeviceLimit"`
		List   []struct {
			Alarm bool `json:"alarmEnabled"`
		} `json:"devices"`
	}
	mustJSON(r, &l)
	on := 0
	for _, d := range l.List {
		if d.Alarm {
			on++
		}
	}
	return fmt.Sprintf("%d/%d, alarms %d on %d off", l.Active, l.Limit, on, len(l.List)-on)
}

// raceDeviceLimitScenario (AccountDeviceTest threeAlarmDevicesThen422EvenUnderConcurrency): eight installations of ann's
// sign in at once with alarms on; three get a device, five DEVICE_LIMIT_EXCEEDED. A ninth is refused too, a tenth without
// alarms is not counted; removing one of the three makes room for the ninth.
func raceDeviceLimitScenario(s *S) {
	s.Do("enroll ann", 200, post("/account/enroll", enrollBody("dev:ann", "Ann", "")))
	s.Switch()
	s.Advance(time.Second)
	reqs := make([]Req, 8)
	for i := range reqs {
		reqs[i] = post("/devices", deviceBody("dev:ann", fmt.Sprintf("install-ann-%04d", i+1), "ANDROID", `,"alarmEnabled":true`))
	}
	// Which three won is the run's: their rows are counted by everything but their IDs, installations and token hashes (the
	// removed one, whichever it was, is a row of its own by its removal), their audit rows by everything but the request and
	// the device they name.
	raced := `CASE WHEN installation_id ~ '^install-ann-000[1-8]$' THEN 'raced' ELSE installation_id END`
	s.Count("devices", map[string]string{"id": "", "installation_id": raced})
	s.Count("sessions", map[string]string{"id": "", "device_id": "", "token_hash": ""})
	s.Count("audit_events", map[string]string{"id": "", "request_id": "", "target_ref": ""})
	got := s.Race("eight installations at once", "201 ×3, 422 DEVICE_LIMIT_EXCEEDED ×5", reqs...)
	on := 0
	for _, r := range got {
		if r.Status == 201 && member(r, "device.alarmEnabled") == "true" {
			on++
		}
	}
	s.invariant("the devices the race made receive alarms", strconv.Itoa(on), "3")
	s.state("ann's devices after the race", `SELECT count(*) FILTER (WHERE alarm_enabled AND revoked_at IS NULL) || ' ' || count(*)
		FROM devices d JOIN users u ON u.id = d.user_id WHERE u.auth_subject = 'ann'`, "3 3")
	s.state("their sessions", `SELECT count(*) FILTER (WHERE s.revoked_at IS NULL) || ' ' || count(*) FROM sessions s
		JOIN devices d ON d.id = s.device_id`, "3 3")
	s.Advance(time.Second)
	s.Refuse("a ninth installation", 422, "DEVICE_LIMIT_EXCEEDED", post("/devices", deviceBody("dev:ann", "install-ann-0009", "ANDROID", `,"alarmEnabled":true`)))
	s.Advance(time.Second)
	tenth := s.Do("a tenth without alarms", 201, post("/devices", deviceBody("dev:ann", "install-ann-0010", "ANDROID", `,"alarmEnabled":false`)))
	auth := bearer(tenth.Field("session.sessionToken"))
	list := s.Blind("ann's devices", 200, get("/devices", auth), deviceCounts)
	s.assert("ann's devices", deviceCounts(list), "3/3, alarms 3 on 1 off")
	var l struct {
		List []struct {
			ID    string `json:"deviceId"`
			Alarm bool   `json:"alarmEnabled"`
		} `json:"devices"`
	}
	mustJSON(list, &l)
	victim := ""
	for _, d := range l.List {
		if d.Alarm && victim == "" {
			victim = d.ID
		}
	}
	s.Advance(time.Second)
	s.Do("ann removes one of the three", 204, del("/devices/"+victim, auth, key("race-key-0001")))
	s.Advance(time.Second)
	s.Do("the ninth again", 201, post("/devices", deviceBody("dev:ann", "install-ann-0009", "ANDROID", `,"alarmEnabled":true`)))
	s.assert("ann's devices at the end", deviceCounts(s.Blind("ann's devices at the end", 200, get("/devices", auth), deviceCounts)),
		"3/3, alarms 3 on 1 off")
}

// actionOutcome is an ActionResponse as "<state kind> until <snoozeUntil>, fanOut <its fanOut>", or a refusal's code with
// the current revision and state it carries.
func actionOutcome(r Resp) string {
	var out struct {
		Code            string `json:"code"`
		CurrentRevision string `json:"currentRevision"`
		MemberState     struct {
			Kind string `json:"kind"`
		} `json:"memberState"`
		State struct {
			Kind        string `json:"kind"`
			SnoozeUntil string `json:"snoozeUntil"`
		} `json:"state"`
		FanOut json.RawMessage `json:"fanOut"`
	}
	mustJSON(r, &out)
	if r.Status >= 400 {
		return fmt.Sprintf("%d %s at %s %s", r.Status, out.Code, out.CurrentRevision, out.MemberState.Kind)
	}
	return fmt.Sprintf("%s until %s, fanOut %s", out.State.Kind, out.State.SnoozeUntil, out.FanOut)
}

// raceOwnSnoozeScenario (ActionFanOutTest.concurrentOwnSnoozesAcceptExactlyOne): bob's phone and tablet snooze the same
// occurrence at once on revision 0; one is taken, the other is a revision conflict carrying revision 1 and SNOOZED. A
// dismiss then wins over a later snooze from the other device.
func raceOwnSnoozeScenario(s *S) {
	fam, a, b, _, _ := family(s)
	s.Advance(time.Second)
	gid := s.Do("alice creates Family", 201, post("/alarms", groupAlarmIn(fam, "Family"), a.auth, key("ros-key-0001"))).Field("definition.alarmId")
	optIn(s, "bob takes part", b, gid, true, "ros-key-0002")
	tablet := signIn(s, "bob's tablet", "bob", "tablet-bob-1", `,"alarmEnabled":true,"pushToken":"push-token-bob-000002"`, 201)
	tauth := bearer(tablet.Field("session.sessionToken"))
	o := occ(s, gid, "2026-12-22T22:30:00Z")
	path := "/occurrences/" + o + "/actions"
	at(s, "2026-12-22T22:30:30Z")
	now := domainNow(s)
	until := domainAt(s.Now().Add(5 * time.Minute))
	s.Switch()
	// Which device won is the run's: the member's state is counted without its last action, the receipts without their key
	// and request hash and with the racers' action IDs (whichever won) written as raced in their bodies, the sync events
	// without the event and action IDs and with the same in their payloads; the outbox (the other device is told) without
	// the event and device.
	s.Count("member_states", map[string]string{"last_action_id": ""})
	racers := []string{aid(1), aid(2), aid(5), aid(6)}
	s.Count("action_receipts", map[string]string{"idem_key": "", "request_hash": "", "response_body": maskedValues("response_body", racers...)})
	s.Count("sync_events", map[string]string{"event_id": "", "origin_action_id": "", "payload": maskedValues("payload", racers...)})
	s.Count("delivery_outbox", map[string]string{"id": "", "event_id": "", "device_id": ""})
	s.Count("audit_events", map[string]string{"id": "", "request_id": "", "target_ref": ""})
	got := s.Race("bob's phone and tablet snooze at once", "200 ×1, 409 MEMBER_REVISION_CONFLICT ×1",
		post(path, action(aid(1), "SNOOZE", self, "0", now, until), b.auth, key("ros-key-0101")),
		post(path, action(aid(2), "SNOOZE", self, "0", now, until), tauth, key("ros-key-0102")))
	outcomes := []string{actionOutcome(got[0]), actionOutcome(got[1])}
	s.invariant("the two answers", tally(outcomes), tally([]string{"409 MEMBER_REVISION_CONFLICT at 1 SNOOZED",
		"SNOOZED until " + until + `, fanOut {"status":"NONE","reason":"SELF_SCOPE","targeted":0,"skipped":0}`}))
	s.state("bob's state after the race", `SELECT own_kind || ' ' || revision || ' ' || own_snooze_count FROM member_states
		WHERE occurrence_id = $1::uuid AND user_id = $2::uuid`, "SNOOZED 1 1", o, b.id)
	// Again, now that bob's state and gate rows exist: only their row locks keep the two apart (the first race also had
	// the rows' first insert).
	s.Advance(time.Minute)
	now2 := domainNow(s)
	until2 := domainAt(s.Now().Add(5 * time.Minute))
	got = s.Race("bob's phone and tablet snooze again at once", "200 ×1, 409 MEMBER_REVISION_CONFLICT ×1",
		post(path, action(aid(5), "SNOOZE", self, "1", now2, until2), b.auth, key("ros-key-0105")),
		post(path, action(aid(6), "SNOOZE", self, "1", now2, until2), tauth, key("ros-key-0106")))
	outcomes = []string{actionOutcome(got[0]), actionOutcome(got[1])}
	s.invariant("the second answers", tally(outcomes), tally([]string{"409 MEMBER_REVISION_CONFLICT at 2 SNOOZED",
		"SNOOZED until " + until2 + `, fanOut {"status":"NONE","reason":"SELF_SCOPE","targeted":0,"skipped":0}`}))
	s.state("bob's state after the second race", `SELECT own_kind || ' ' || revision || ' ' || own_snooze_count FROM member_states
		WHERE occurrence_id = $1::uuid AND user_id = $2::uuid`, "SNOOZED 2 2", o, b.id)
	s.Do("bob's phone dismisses", 200, post(path, action(aid(3), "DISMISS", self, "2", now2, ""), b.auth, key("ros-key-0103")))
	s.Refuse("the tablet snoozes after the dismiss", 409, "OCCURRENCE_DISMISSED", post(path, action(aid(4), "SNOOZE", self, "3", now2, until2), tauth,
		key("ros-key-0104")))
}

// raceRemoteSnoozeScenario (ActionFanOutTest.concurrentRemoteSnoozesNeverExceedCaps): six members and alice snooze bob's
// ringing for the group at once; every one is taken, two reach him (the remote cap), and the gate and his effects say two.
func raceRemoteSnoozeScenario(s *S) {
	fam, a, b, _, _ := family(s)
	s.Advance(time.Second)
	gid := s.Do("alice creates Family", 201, post("/alarms", groupAlarmIn(fam, "Family"), a.auth, key("rrs-key-0001"))).Field("definition.alarmId")
	optIn(s, "alice takes part", a, gid, true, "rrs-key-0002")
	optIn(s, "bob takes part", b, gid, true, "rrs-key-0003")
	actors := make([]person, 6)
	for i := range actors {
		s.Advance(time.Second)
		actors[i] = signUp(s, fmt.Sprintf("act%d", i+1), fmt.Sprintf("Actor %d", i+1))
		t := s.Do(fmt.Sprintf("alice invites actor %d", i+1), 201, post("/groups/"+fam+"/invites", `{"maxUses":1}`, a.auth,
			key(fmt.Sprintf("rrs-key-%04d", 10+i)))).Field("token")
		s.Do(fmt.Sprintf("actor %d joins", i+1), 200, post("/invites/accept", tokenBody(t), actors[i].auth, key(fmt.Sprintf("rrs-key-%04d", 20+i))))
		optIn(s, fmt.Sprintf("actor %d takes part", i+1), actors[i], gid, true, fmt.Sprintf("rrs-key-%04d", 30+i))
	}
	o := occ(s, gid, "2026-12-22T22:30:00Z")
	path := "/occurrences/" + o + "/actions"
	at(s, "2026-12-22T22:30:20Z")
	s.Do("bob's phone rings", 200, post("/sync/acks", executionReport(o, gid, "1", "2026-12-22T22:30:00Z", "RINGING", 10,
		`,"ringingCycleId":"cycle-bob-10"`), b.auth))
	s.Advance(time.Second)
	now := domainNow(s)
	until := domainAt(s.Now().Add(5 * time.Minute))
	s.Switch()
	// Which two reached bob is the run's: his effects, their sync events and pushes are counted without the actor and action,
	// the remote commands' payloads with only the effect and its origin action written as raced; the receipts with only their
	// fan-out's counts (targeted, skipped: which two were the winners) written as raced, the rest of each body as it is.
	s.Count("remote_effects", map[string]string{"id": "", "origin_action_id": "", "actor_id": "", "visible_actor_id": ""})
	s.Count("sync_events", map[string]string{"event_id": "", "origin_action_id": "", "effect_id": "", "aggregate_id": "",
		"payload": onlyWhere("source = 'GROUP_REMOTE'", maskedKeys("payload", "effectId", "originActionId"), "payload")})
	s.Count("delivery_outbox", map[string]string{"id": "", "event_id": "", "effect_id": ""})
	s.Count("remote_snooze_cooldowns", map[string]string{"actor_id": ""})
	s.Count("action_receipts", map[string]string{
		"response_body": onlyWhere("idem_key LIKE 'rrs-key-01%'", maskedKeys("response_body", "targeted", "skipped"), "response_body")})
	s.Count("audit_events", map[string]string{"id": "", "request_id": ""})
	reqs := make([]Req, 0, 7)
	for i, p := range append(actors, a) {
		reqs = append(reqs, post(path, action(aid(i+1), "SNOOZE", cg, "0", now, until), p.auth, key(fmt.Sprintf("rrs-key-%04d", 100+i))))
	}
	got := s.Race("seven group snoozes at once", "200 ×7", reqs...)
	outcomes := make([]string, len(got))
	targeted := 0
	for i, r := range got {
		outcomes[i] = actionOutcome(r)
		if strings.Contains(outcomes[i], `"targeted":1`) {
			targeted++
		}
	}
	// Every snooze is the actor's own; two reach bob (each skipping the six others), five are held by his remote cap.
	reached := "SNOOZED until " + until + `, fanOut {"status":"ACCEPTED","targeted":1,"skipped":6}`
	held := "SNOOZED until " + until + `, fanOut {"status":"ACCEPTED","targeted":0,"skipped":7}`
	s.invariant("the answers", tally(outcomes), tally([]string{reached, reached, held, held, held, held, held}))
	s.invariant("bob reached", strconv.Itoa(targeted), "2")
	s.state("bob's gate", `SELECT snooze_count || '/' || remote_snooze_count FROM member_action_gates WHERE occurrence_id = $1::uuid
		AND user_id = $2::uuid`, "2/2", o, b.id)
	s.state("bob's snooze effects", `SELECT count(*)::text FROM remote_effects WHERE target_user_id = $1::uuid AND type = 'SNOOZE'`, "2", b.id)
	s.state("the actors' own states", `SELECT count(*) FILTER (WHERE own_kind = 'SNOOZED')::text || '/' || count(*) FROM member_states
		WHERE occurrence_id = $1::uuid AND user_id <> $2::uuid`, "7/7", o, b.id)
}

// maskedKeys is col (JSON text) with the value of each of keys, wherever it stands in it, written as "raced" (a string, a
// number or null): the parts of a raced row's body that name or count the winner, the rest of the body compared byte for
// byte (the 2b review: not the whole column). For Count, usually under onlyWhere.
func maskedKeys(col string, keys ...string) string {
	expr := col
	for _, k := range keys {
		expr = "regexp_replace(" + expr + `, '"` + k + `":("[^"]*"|-?[0-9]+|null)', '"` + k + `":"raced"', 'g')`
	}
	return expr
}

// maskedValues is col with every occurrence of each of values (literal text: a racer's ID, its quoted name) written as raced.
func maskedValues(col string, values ...string) string {
	expr := col
	for _, v := range values {
		expr = "replace(" + expr + ", '" + strings.ReplaceAll(v, "'", "''") + "', 'raced')"
	}
	return expr
}

// onlyWhere is expr on the rows where cond holds (the raced requests' rows) and col as it is on the others.
func onlyWhere(cond, expr, col string) string {
	return "CASE WHEN " + cond + " THEN " + expr + " ELSE " + col + " END"
}

// sqlIn is "col IN ('v1', …)".
func sqlIn(col string, values ...string) string {
	quoted := make([]string, len(values))
	for i, v := range values {
		quoted[i] = "'" + v + "'"
	}
	return col + "::text IN (" + strings.Join(quoted, ", ") + ")"
}

// racedAmong folds col into "raced" where it is one of ids (the racers, whichever won), and leaves it as it is elsewhere:
// for Count.
func racedAmong(col string, ids ...string) string {
	quoted := make([]string, len(ids))
	for i, id := range ids {
		quoted[i] = "'" + id + "'"
	}
	return "CASE WHEN " + col + "::text IN (" + strings.Join(quoted, ", ") + ") THEN 'raced' ELSE " + col + "::text END"
}

// raceInviteScenario (GroupAlarmTest.invitesAreHmacStoredLimitedAndNeverGrantAdmin, its race): an invite of two uses, one
// spent by bob; five accounts accept it at once and exactly one joins, the others are told it is gone.
func raceInviteScenario(s *S) {
	o := signUp(s, "own", "Own")
	s.Advance(time.Second)
	g := s.Do("own creates a group", 201, post("/groups", `{"name":"Club","color":1}`, o.auth, key("rinv-key-0001"))).Field("groupId")
	tok := s.Do("own invites two", 201, post("/groups/"+g+"/invites", `{"maxUses":2}`, o.auth, key("rinv-key-0002"))).Field("token")
	b := signUp(s, "bob", "Bob")
	s.Do("bob joins", 200, post("/invites/accept", tokenBody(tok), b.auth, key("rinv-key-0003")))
	s.Do("bob joins again", 200, post("/invites/accept", tokenBody(tok), b.auth, key("rinv-key-0004")))
	users := make([]person, 5)
	ids := make([]string, 5)
	for i := range users {
		s.Advance(time.Second)
		users[i] = signUp(s, fmt.Sprintf("u%d", i+1), fmt.Sprintf("U%d", i+1))
		ids[i] = users[i].id
	}
	s.Advance(time.Second)
	s.Switch()
	// Which one joined is the run's: every row naming a racer has the racer folded into "raced", the events' payloads and the
	// receipts' bodies with the racers' IDs and names written as raced (the rest of them as they are), and what the joiner's
	// join wrote (its pushes, audit row) is counted without the IDs that name it.
	who := racedAmong("user_id", ids...)
	s.Count("memberships", map[string]string{"user_id": who})
	s.Count("users", map[string]string{"id": racedAmong("id", ids...), "auth_subject": racedAmong("id", ids...), "email": racedAmong("id", ids...),
		"display_name": racedAmong("id", ids...)})
	names := []string{}
	for i := range users {
		names = append(names, fmt.Sprintf(`"U%d"`, i+1))
	}
	s.Count("sync_events", map[string]string{"user_id": who, "event_id": "", "payload": maskedValues("payload", append(ids, names...)...), "aggregate_id": ""})
	s.Count("delivery_outbox", map[string]string{"id": "", "event_id": "", "user_id": who, "device_id": ""})
	s.Count("action_receipts", map[string]string{"user_id": who, "idem_key": "", "request_hash": "",
		"response_body": maskedValues("response_body", append(ids, names...)...)})
	s.Count("audit_events", map[string]string{"id": "", "request_id": "", "actor_ref": "", "target_ref": ""})
	reqs := make([]Req, len(users))
	for i, u := range users {
		reqs[i] = post("/invites/accept", tokenBody(tok), u.auth, key(fmt.Sprintf("rinv-key-%04d", 10+i)))
	}
	s.Race("five accept the last use at once", "200 ×1, 410 INVITE_EXHAUSTED ×4", reqs...)
	s.state("the club's members", `SELECT count(*)::text FROM memberships WHERE group_id = $1::uuid AND removed_at IS NULL`, "3", g)
	s.state("the invite's uses", `SELECT used_count || '/' || max_uses FROM invites WHERE group_id = $1::uuid`, "2/2", g)
	s.state("the racers who joined", `SELECT count(*)::text FROM memberships WHERE group_id = $1::uuid AND user_id = ANY($2::uuid[])`, "1", g, ids)
}

// raceGroupFullScenario (the 2b review: no Kotlin test, a race that can happen): a FREE group one place short of its member
// limit (20) and an invite with uses to spare; four accounts accept it at once and exactly one joins, the other three are told
// the group is full (422 GROUP_FULL) and the invite keeps their uses. Here only the group row's lock (AcceptInvite, Groups.kt
// accept) keeps the joins apart: the invite's conditional use, which alone serializes race-invite's last use, has uses left.
func raceGroupFullScenario(s *S) {
	o := signUp(s, "own", "Own")
	s.Advance(time.Second)
	g := s.Do("own creates a group", 201, post("/groups", `{"name":"Full","color":1}`, o.auth, key("rgf-key-0001"))).Field("groupId")
	fill := s.Do("own invites eighteen", 201, post("/groups/"+g+"/invites", `{"maxUses":18}`, o.auth, key("rgf-key-0002"))).Field("token")
	for i := 1; i <= 18; i++ {
		// Two sign-ins each from an address of their own (30 per address in 10 minutes).
		s.ForwardedFor(fmt.Sprintf("198.51.100.%d", 10+i))
		m := signUp(s, fmt.Sprintf("m%02d", i), fmt.Sprintf("M%02d", i))
		s.Do(fmt.Sprintf("m%02d joins", i), 200, post("/invites/accept", tokenBody(fill), m.auth, key(fmt.Sprintf("rgf-key-%04d", 100+i))))
	}
	tok := s.Do("own invites four", 201, post("/groups/"+g+"/invites", `{"maxUses":4}`, o.auth, key("rgf-key-0003"))).Field("token")
	users := make([]person, 4)
	ids := make([]string, len(users))
	names := make([]string, len(users))
	for i := range users {
		s.Advance(time.Second)
		s.ForwardedFor(fmt.Sprintf("198.51.100.%d", 40+i))
		users[i] = signUp(s, fmt.Sprintf("u%d", i+1), fmt.Sprintf("U%d", i+1))
		ids[i], names[i] = users[i].id, fmt.Sprintf(`"U%d"`, i+1)
	}
	s.ForwardedFor("")
	s.state("Full's members before", `SELECT count(*)::text FROM memberships WHERE group_id = $1::uuid AND removed_at IS NULL`, "19", g)
	s.Advance(time.Second)
	s.Switch()
	// Which one joined is the run's, as in race-invite: every row naming a racer has it folded into "raced", the events'
	// payloads and the receipts' bodies with the racers' IDs and names written as raced, the pushes and the audit rows
	// without the IDs that name them.
	who := racedAmong("user_id", ids...)
	s.Count("memberships", map[string]string{"user_id": who})
	s.Count("users", map[string]string{"id": racedAmong("id", ids...), "auth_subject": racedAmong("id", ids...), "email": racedAmong("id", ids...),
		"display_name": racedAmong("id", ids...)})
	s.Count("sync_events", map[string]string{"user_id": who, "event_id": "", "payload": maskedValues("payload", append(ids, names...)...), "aggregate_id": ""})
	s.Count("delivery_outbox", map[string]string{"id": "", "event_id": "", "user_id": who, "device_id": ""})
	s.Count("action_receipts", map[string]string{"user_id": who, "idem_key": "", "request_hash": "",
		"response_body": maskedValues("response_body", append(ids, names...)...)})
	s.Count("audit_events", map[string]string{"id": "", "request_id": "", "actor_ref": "", "target_ref": ""})
	reqs := make([]Req, len(users))
	for i, u := range users {
		reqs[i] = post("/invites/accept", tokenBody(tok), u.auth, key(fmt.Sprintf("rgf-key-%04d", 10+i)))
	}
	got := s.Race("four accept the last place at once", "200 ×1, 422 GROUP_FULL ×3", reqs...)
	joined := ""
	for _, r := range got {
		if r.Status == 200 {
			joined = member(r, "memberCount") + " " + member(r, "role")
		}
	}
	s.invariant("the joiner's group", joined, `20 "MEMBER"`)
	s.state("Full's members", `SELECT count(*)::text FROM memberships WHERE group_id = $1::uuid AND removed_at IS NULL`, "20", g)
	s.state("the racers who joined", `SELECT count(*)::text FROM memberships WHERE group_id = $1::uuid AND user_id = ANY($2::uuid[])`, "1", g, ids)
	s.state("the invite's uses", `SELECT used_count || '/' || max_uses FROM invites WHERE group_id = $1::uuid AND max_uses = 4`, "1/4", g)
	s.state("the joins audited", `SELECT string_agg(action || ' ' || result || ' ' || n, ', ' ORDER BY action, result) FROM (SELECT action, result,
		count(*) AS n FROM audit_events WHERE action LIKE 'INVITE%' GROUP BY 1, 2) a`, "INVITE_ACCEPT OK 19, INVITE_CREATE OK 2")
}

// raceGroupDeleteScenario (GroupDeleteTest.aRequestThatWaitedOnADeletedGroupIsNotFound): a request that waits on the group
// row while the Owner's deletion holds it finds the group gone once the deletion commits: joining by its invite, making an
// invite, a group alarm, a rename. Nothing half-made is left. The test holds the row so that the deletion queues first and
// the other request behind it; both answers are then the same every run and recorded in full.
func raceGroupDeleteScenario(s *S) {
	o := signUp(s, "own", "Own")
	b := signUp(s, "bob", "Bob")
	s.Switch()
	race := func(n int, label string, want int, other func(g, token string) Req) {
		s.t.Helper()
		s.Advance(time.Second)
		g := s.Do(fmt.Sprintf("own creates Race %d", n), 201, post("/groups", fmt.Sprintf(`{"name":"Race %d","color":1}`, n), o.auth,
			key(fmt.Sprintf("rdel-key-%04d", 10*n)))).Field("groupId")
		tok := s.Do(fmt.Sprintf("own invites to Race %d", n), 201, post("/groups/"+g+"/invites", `{}`, o.auth, key(fmt.Sprintf("rdel-key-%04d", 10*n+1)))).Field("token")
		release := s.Hold(`SELECT 1 FROM groups WHERE id = $1::uuid FOR UPDATE`, g)
		deletion := s.Send(fmt.Sprintf("own deletes Race %d", n), 204, del("/groups/"+g, o.auth, key(fmt.Sprintf("rdel-key-%04d", 10*n+2))))
		if !s.waiters(1, deletion) {
			s.t.Fatalf("%s: the deletion did not wait on the group row", label)
		}
		answer := s.Send(label, want, other(g, tok))
		queued := s.waiters(2, answer)
		release()
		deletion.Record()
		answer.Record()
		s.invariant(label+": it waited on the deletion", strconv.FormatBool(queued), "true")
	}
	race(1, "bob joins by the invite", 404, func(_, tok string) Req { return post("/invites/accept", tokenBody(tok), b.auth, key("rdel-key-0101")) })
	race(2, "own makes an invite", 404, func(g, _ string) Req { return post("/groups/"+g+"/invites", `{}`, o.auth, key("rdel-key-0102")) })
	race(3, "own makes a group alarm", 404, func(g, _ string) Req { return post("/alarms", groupAlarmIn(g, "Late"), o.auth, key("rdel-key-0103")) })
	race(4, "own renames the group", 404, func(g, _ string) Req {
		return patch("/groups/"+g, `{"name":"Renamed","baseRevision":"1"}`, o.auth, key("rdel-key-0104"))
	})
	s.Do("own's groups", 200, get("/groups", o.auth))
	s.state("memberships of no group", `SELECT count(*)::text FROM memberships m LEFT JOIN groups g ON g.id = m.group_id WHERE g.id IS NULL`, "0")
}

// racePairingCompleteScenario (PairingTest.concurrentCompletionsSignInOnce): an approved pairing completed four times at
// once signs in once (one 201, three 410); three approvals of one scan at once are all taken and audited once.
func racePairingCompleteScenario(s *S) {
	s.ForwardedFor(pcAddress)
	a := signUp(s, "ann", "Ann")
	p := newPairing(s, "a PC", 1, false, pcBody("pc-install-0001", ""))
	s.Do("ann previews the PC", 200, post("/pairings/preview", qrBody(p.qr), a.auth))
	s.Do("ann approves the PC", 200, post("/pairings/approve", approveBody(p.qr, p.code, false), a.auth, key("rpc-key-0001")))
	s.Switch()
	// The one completion that signed in is the run's: its session's token hash is dropped, and the pairing's consumed
	// completion and audit rows are counted without the request they name.
	s.Count("sessions", map[string]string{"token_hash": ""})
	s.Count("audit_events", map[string]string{"id": "", "request_id": ""})
	reqs := make([]Req, 4)
	for i := range reqs {
		reqs[i] = post(p.path()+"/complete", "", p.auth())
	}
	got := s.Race("four completions at once", "201 ×1, 410 PAIRING_EXPIRED ×3", reqs...)
	for _, r := range got {
		if r.Status == 201 {
			s.invariant("the session's account", r.Field("session.userId"), a.id)
		}
	}
	s.state("desktop sessions", `SELECT count(*)::text FROM sessions s JOIN devices d ON d.id = s.device_id WHERE d.platform = 'DESKTOP'`, "1")
	q := newPairing(s, "another PC", 2, false, pcBody("pc-install-0002", ""))
	s.Do("ann previews the other PC", 200, post("/pairings/preview", qrBody(q.qr), a.auth))
	approvals := make([]Req, 3)
	for i := range approvals {
		approvals[i] = post("/pairings/approve", approveBody(q.qr, q.code, false), a.auth, key(fmt.Sprintf("rpc-key-%04d", 10+i)))
	}
	s.Race("three approvals at once", "200 ×3", approvals...)
	s.state("approval audits", `SELECT count(*)::text FROM audit_events WHERE action = 'PAIRING_APPROVE'`, "2")
}

// activeOwners asserts group's active Owners (by ID, "-" for none).
func activeOwners(s *S, label, group, want string) {
	s.t.Helper()
	s.state(label, `SELECT coalesce(string_agg(user_id::text, ',' ORDER BY user_id), '-') FROM memberships
		WHERE group_id = $1::uuid AND role = 'OWNER' AND removed_at IS NULL`, want, group)
}

// joinGroup has p accept an invite of group (one use) by its Owner o.
func joinGroup(s *S, label string, o, p person, group, k string) {
	s.t.Helper()
	tok := s.Do(label+": the invite", 201, post("/groups/"+group+"/invites", `{"maxUses":1}`, o.auth, key(k+"-i"))).Field("token")
	s.Do(label, 200, post("/invites/accept", tokenBody(tok), p.auth, key(k)))
}

// raceSuccessionLocksScenario (S1aReviewTest.deletionAndInviteAcceptTakeTheGroupBeforeTheUser): an account deletion and an
// invite accept both wait for the group row (the test holds it) without holding their users row meanwhile, and both are
// taken once it is free: one lock order, group → membership → users.
func raceSuccessionLocksScenario(s *S) {
	o := signUp(s, "own", "Own")
	x := signUp(s, "xen", "Xen")
	n := signUp(s, "nia", "Nia")
	s.Advance(time.Second)
	g := s.Do("own creates a group", 201, post("/groups", `{"name":"Club","color":1}`, o.auth, key("rsl-key-0001"))).Field("groupId")
	joinGroup(s, "xen joins", o, x, g, "rsl-key-0002")
	tok := s.Do("own invites nia", 201, post("/groups/"+g+"/invites", `{"maxUses":1}`, o.auth, key("rsl-key-0003"))).Field("token")
	reauth(s, "xen signs in again", "xen", x)
	s.Switch()
	release := s.Hold(`SELECT 1 FROM groups WHERE id = $1::uuid FOR UPDATE`, g)
	deletion := s.Send("xen deletes his account", 202, post("/account/deletion", `{"confirm":true}`, x.auth, key("rsl-key-0004")))
	first := s.waiters(1, deletion)
	accept := s.Send("nia accepts", 200, post("/invites/accept", tokenBody(tok), n.auth, key("rsl-key-0005")))
	second := s.waiters(2, accept)
	userRow := `SELECT 1 FROM users WHERE id = $1::uuid FOR UPDATE NOWAIT`
	xen, nia := s.rowFree(userRow, x.id), s.rowFree(userRow, n.id)
	release()
	deletion.Record()
	accept.Record()
	s.invariant("both waited on the group row", fmt.Sprint(first, second), "true true")
	s.invariant("xen's users row while the deletion waited", xen, "free")
	s.invariant("nia's users row while the accept waited", nia, "free")
	activeOwners(s, "the club's Owner", g, o.id)
	s.state("the club's members", `SELECT count(*)::text FROM memberships WHERE group_id = $1::uuid AND removed_at IS NULL`, "2", g)
}

// step is one request of inOrder.
type step struct {
	label string
	want  int
	req   Req
}

// inOrder sends the steps while the test holds group's row, each once the one before waits, and then frees it. Both are
// in flight at once, as in a race, but PostgreSQL hands a row to its waiters in the order they came, so they are taken in
// the order given, the same in every run: where the winner decides what is written (who held the group between the two),
// a scenario runs each order and compares all of it.
func inOrder(s *S, label, group string, steps ...step) []Resp {
	s.t.Helper()
	release := s.Hold(`SELECT 1 FROM groups WHERE id = $1::uuid FOR UPDATE`, group)
	ps := make([]*pending, len(steps))
	queued := make([]string, len(steps))
	for i, st := range steps {
		ps[i] = s.Send(st.label, st.want, st.req)
		queued[i] = fmt.Sprint(s.waiters(i+1, ps[i]))
	}
	release()
	rs := make([]Resp, len(steps))
	for i, p := range ps {
		rs[i] = p.Record()
	}
	s.invariant(label+": each waited in turn", strings.Join(queued, " "), strings.TrimSpace(strings.Repeat("true ", len(steps))))
	return rs
}

// raceSuccessionLeaveDeleteScenario (S1aReviewTest.ownerLeavingWhileSuccessorDeletesOrAJoinerAccepts): the Owner leaves while
// the Admin who would succeed deletes the account: both are taken and the remaining member ends up Owner, whichever went
// first. Then the Owner leaves while someone joins: both are taken, and the earlier member is Owner. Who went first decides
// what is written between (the Admin holding the group for a moment, or not), so each order runs with the two in flight
// at once (inOrder) and everything is compared.
func raceSuccessionLeaveDeleteScenario(s *S) {
	o := signUp(s, "own", "Own")
	m := signUp(s, "mem", "Mem")
	xs := make([]person, 3)
	for i := range xs {
		xs[i] = signUp(s, fmt.Sprintf("x%d", i), fmt.Sprintf("X%d", i))
	}
	lates := []person{signUp(s, "late0", "Late0"), signUp(s, "late1", "Late1")}
	s.Switch()
	for i, x := range xs {
		s.Advance(time.Second)
		g := s.Do(fmt.Sprintf("own creates D%d", i), 201, post("/groups", fmt.Sprintf(`{"name":"D%d","color":1}`, i), o.auth, key(fmt.Sprintf("rsd-key-%d1", i)))).Field("groupId")
		joinGroup(s, fmt.Sprintf("mem joins D%d", i), o, m, g, fmt.Sprintf("rsd-key-%d2", i))
		s.Advance(time.Minute)
		joinGroup(s, fmt.Sprintf("x%d joins D%d", i, i), o, x, g, fmt.Sprintf("rsd-key-%d3", i))
		s.Do(fmt.Sprintf("x%d becomes Admin", i), 200, patch("/groups/"+g+"/members/"+x.id, `{"role":"ADMIN"}`, o.auth, key(fmt.Sprintf("rsd-key-%d4", i))))
		reauth(s, fmt.Sprintf("x%d signs in again", i), fmt.Sprintf("x%d", i), x)
		leave := step{fmt.Sprintf("own leaves D%d", i), 204, del("/groups/"+g+"/members/me", o.auth, key(fmt.Sprintf("rsd-key-%d5", i)))}
		deletion := step{fmt.Sprintf("x%d deletes the account", i), 202, post("/account/deletion", `{"confirm":true}`, x.auth, key(fmt.Sprintf("rsd-key-%d6", i)))}
		if i%2 == 0 {
			inOrder(s, fmt.Sprintf("D%d: the leave first", i), g, leave, deletion)
		} else {
			inOrder(s, fmt.Sprintf("D%d: the deletion first", i), g, deletion, leave)
		}
		activeOwners(s, fmt.Sprintf("D%d's Owner", i), g, m.id)
		s.state(fmt.Sprintf("D%d's members", i), `SELECT count(*)::text FROM memberships WHERE group_id = $1::uuid AND removed_at IS NULL`, "1", g)
		s.Advance(time.Second)
		s.Do(fmt.Sprintf("mem leaves D%d", i), 204, del("/groups/"+g+"/members/me", m.auth, key(fmt.Sprintf("rsd-key-%d7", i))))
	}
	for i, late := range lates {
		s.Advance(time.Second)
		g := s.Do(fmt.Sprintf("own creates A%d", i), 201, post("/groups", fmt.Sprintf(`{"name":"A%d","color":1}`, i), o.auth, key(fmt.Sprintf("rsd-key-01%d1", i)))).Field("groupId")
		joinGroup(s, fmt.Sprintf("mem joins A%d", i), o, m, g, fmt.Sprintf("rsd-key-01%d2", i))
		tok := s.Do(fmt.Sprintf("own invites late%d", i), 201, post("/groups/"+g+"/invites", `{"maxUses":1}`, o.auth, key(fmt.Sprintf("rsd-key-01%d3", i)))).Field("token")
		s.Advance(time.Minute)
		leave := step{fmt.Sprintf("own leaves A%d", i), 204, del("/groups/"+g+"/members/me", o.auth, key(fmt.Sprintf("rsd-key-01%d4", i)))}
		accept := step{fmt.Sprintf("late%d joins", i), 200, post("/invites/accept", tokenBody(tok), late.auth, key(fmt.Sprintf("rsd-key-01%d5", i)))}
		if i == 0 {
			inOrder(s, "A0: the leave first", g, leave, accept)
		} else {
			inOrder(s, "A1: the join first", g, accept, leave)
		}
		activeOwners(s, fmt.Sprintf("A%d's Owner", i), g, m.id)
		s.state(fmt.Sprintf("A%d's members", i), `SELECT count(*)::text FROM memberships WHERE group_id = $1::uuid AND removed_at IS NULL`, "2", g)
	}
}

// raceSuccessionOwnersScenario (S1aTest.d1ConcurrentLeavesAndTransfersKeepOneOwner, the leaves): the Owner and the Admin
// who would succeed leave at once (four rounds, each order twice), both are taken and the remaining member is Owner; the
// Owner leaving while also handing the group over leaves exactly one Owner, never the one who left (each order once). The
// winner decides what is written between, so the orders are set (inOrder) and everything is compared.
func raceSuccessionOwnersScenario(s *S) {
	o := signUp(s, "own", "Own")
	adm := signUp(s, "adm", "Adm")
	m := signUp(s, "mem", "Mem")
	b := signUp(s, "bbb", "Bbb")
	c := signUp(s, "ccc", "Ccc")
	s.Switch()
	for i := 0; i < 4; i++ {
		s.Advance(time.Second)
		g := s.Do(fmt.Sprintf("own creates R%d", i), 201, post("/groups", fmt.Sprintf(`{"name":"R%d","color":1}`, i), o.auth, key(fmt.Sprintf("rso-key-%d1", i)))).Field("groupId")
		joinGroup(s, fmt.Sprintf("adm joins R%d", i), o, adm, g, fmt.Sprintf("rso-key-%d2", i))
		joinGroup(s, fmt.Sprintf("mem joins R%d", i), o, m, g, fmt.Sprintf("rso-key-%d3", i))
		s.Do(fmt.Sprintf("adm becomes Admin of R%d", i), 200, patch("/groups/"+g+"/members/"+adm.id, `{"role":"ADMIN"}`, o.auth, key(fmt.Sprintf("rso-key-%d4", i))))
		own := step{fmt.Sprintf("own leaves R%d", i), 204, del("/groups/"+g+"/members/me", o.auth, key(fmt.Sprintf("rso-key-%d5", i)))}
		admin := step{fmt.Sprintf("adm leaves R%d", i), 204, del("/groups/"+g+"/members/me", adm.auth, key(fmt.Sprintf("rso-key-%d6", i)))}
		if i%2 == 0 {
			inOrder(s, fmt.Sprintf("R%d: own first", i), g, own, admin)
		} else {
			inOrder(s, fmt.Sprintf("R%d: adm first", i), g, admin, own)
		}
		activeOwners(s, fmt.Sprintf("R%d's Owner", i), g, m.id)
		s.Advance(time.Second)
		s.Do(fmt.Sprintf("mem leaves R%d", i), 204, del("/groups/"+g+"/members/me", m.auth, key(fmt.Sprintf("rso-key-%d7", i))))
	}
	for i, name := range []string{"U", "V"} {
		s.Advance(time.Second)
		u := s.Do("own creates "+name, 201, post("/groups", `{"name":"`+name+`","color":1}`, o.auth, key(fmt.Sprintf("rso-key-02%d1", i)))).Field("groupId")
		joinGroup(s, "bbb joins "+name, o, b, u, fmt.Sprintf("rso-key-02%d2", i))
		s.Advance(time.Second) // bbb is the earlier member (a tie would go by the random IDs)
		joinGroup(s, "ccc joins "+name, o, c, u, fmt.Sprintf("rso-key-02%d3", i))
		leave := step{"own leaves " + name, 204, del("/groups/"+u+"/members/me", o.auth, key(fmt.Sprintf("rso-key-02%d4", i)))}
		if i == 0 {
			// The leave first: bbb, the earlier member, succeeds, and own's handover finds own gone.
			inOrder(s, "U: the leave first", u, leave,
				step{"own hands U to ccc", 404, patch("/groups/"+u+"/members/"+c.id, `{"role":"OWNER"}`, o.auth, key("rso-key-0205"))})
			activeOwners(s, "U's Owner", u, b.id)
		} else {
			inOrder(s, "V: the handover first", u,
				step{"own hands V to ccc", 200, patch("/groups/"+u+"/members/"+c.id, `{"role":"OWNER"}`, o.auth, key("rso-key-0215"))}, leave)
			activeOwners(s, "V's Owner", u, c.id)
		}
	}
}

// raceSuccessionTransfersScenario (S1aTest.d1ConcurrentLeavesAndTransfersKeepOneOwner, the transfers): two direct transfers
// at once, one taken and the other refused, and one Owner, one of the two. The loser writes nothing, so what the winner wrote
// is counted without who won.
func raceSuccessionTransfersScenario(s *S) {
	o := signUp(s, "own", "Own")
	b := signUp(s, "bbb", "Bbb")
	c := signUp(s, "ccc", "Ccc")
	s.Switch()
	raced := fmt.Sprintf("user_id::text IN ('%s', '%s')", b.id, c.id)
	s.Count("memberships", map[string]string{"role": "CASE WHEN " + raced + " AND removed_at IS NULL THEN 'raced' ELSE role END",
		"user_id": "CASE WHEN " + raced + " THEN 'raced' ELSE user_id::text END"})
	keys := "idem_key IN ('rst-key-0004', 'rst-key-0005')"
	s.Count("action_receipts", map[string]string{"idem_key": "CASE WHEN " + keys + " THEN 'raced' ELSE idem_key END",
		"request_hash": "CASE WHEN " + keys + " THEN 'raced' ELSE request_hash END", "response_body": "CASE WHEN " + keys + " THEN 'raced' ELSE response_body END"})
	s.Count("audit_events", map[string]string{"id": "", "request_id": "", "target_ref": "CASE WHEN action = 'AUTHZ_DENIED' THEN 'raced' ELSE target_ref END"})
	// The winner, alone of the two, is told (and its event sequence moves on).
	two := "CASE WHEN " + raced + " THEN 'raced' ELSE user_id::text END"
	s.Count("sync_events", map[string]string{"event_id": "", "payload": "", "event_seq": "", "user_id": two})
	s.Count("delivery_outbox", map[string]string{"id": "", "event_id": "", "event_seq": "", "user_id": two,
		"device_id": "CASE WHEN " + raced + " THEN 'raced' ELSE device_id::text END"})
	s.Count("users", map[string]string{"event_seq": fmt.Sprintf("CASE WHEN id::text IN ('%s', '%s') THEN 'raced' ELSE event_seq::text END", b.id, c.id)})
	s.Advance(time.Second)
	g := s.Do("own creates T", 201, post("/groups", `{"name":"T","color":1}`, o.auth, key("rst-key-0001"))).Field("groupId")
	joinGroup(s, "bbb joins T", o, b, g, "rst-key-0002")
	joinGroup(s, "ccc joins T", o, c, g, "rst-key-0003")
	s.Advance(time.Second)
	got := s.Race("own hands T to bbb and to ccc at once", "200 ×1, 403 OWNER_REQUIRED ×1",
		patch("/groups/"+g+"/members/"+b.id, `{"role":"OWNER"}`, o.auth, key("rst-key-0004")),
		patch("/groups/"+g+"/members/"+c.id, `{"role":"OWNER"}`, o.auth, key("rst-key-0005")))
	winner := b.id
	if got[1].Status == 200 {
		winner = c.id
	}
	s.state("T's Owner: the one taken", `SELECT (user_id = $2::uuid)::text FROM memberships WHERE group_id = $1::uuid AND role = 'OWNER'
		AND removed_at IS NULL`, "true", g, winner)
	s.state("T's Owner is one of the two", `SELECT count(*)::text FROM memberships WHERE group_id = $1::uuid AND role = 'OWNER'
		AND removed_at IS NULL AND user_id = ANY($2::uuid[])`, "1", g, []string{b.id, c.id})
	s.state("own is an Admin now", `SELECT role FROM memberships WHERE group_id = $1::uuid AND user_id = $2::uuid`, "ADMIN", g, o.id)
	s.state("the loser is still a member", `SELECT role FROM memberships WHERE group_id = $1::uuid AND user_id = ANY($2::uuid[])
		AND user_id <> $3::uuid`, "MEMBER", g, []string{b.id, c.id}, winner)
	s.state("one transfer audited", `SELECT count(*)::text FROM audit_events WHERE action = 'OWNER_TRANSFER'`, "1")
	s.state("one refusal audited", `SELECT count(*)::text FROM audit_events WHERE action = 'AUTHZ_DENIED' AND result = 'OWNER_REQUIRED'`, "1")
	s.state("the two told: the winner only", `SELECT string_agg(CASE WHEN user_id = $2::uuid THEN 'winner' ELSE 'loser' END || ' ' || n, ', '
		ORDER BY user_id = $2::uuid DESC) FROM (SELECT u.id AS user_id, (SELECT count(*) FROM sync_events e WHERE e.user_id = u.id AND e.created_at = $3)
		+ (SELECT count(*) FROM delivery_outbox d WHERE d.user_id = u.id AND d.created_at = $3) AS n FROM users u WHERE u.id = ANY($1::uuid[])) t`,
		"winner 2, loser 0", []string{b.id, c.id}, winner, s.Now())
	s.state("the winner's event sequence one past the loser's", `SELECT (w.event_seq - l.event_seq)::text FROM users w, users l
		WHERE w.id = $1::uuid AND l.id = ANY($2::uuid[]) AND l.id <> w.id`, "1", winner, []string{b.id, c.id})
	s.state("one receipt of the two", `SELECT count(*)::text FROM action_receipts WHERE idem_key IN ('rst-key-0004', 'rst-key-0005')`, "1")
}

// raceWebSignInScenario (S1dTest.concurrentWebSignInsLeaveExactlyOneLiveSession): six browsers sign in to a FREE account
// (one web session) at once. All are taken, each replaced session is replaced once (five, counted and listed), exactly one
// browser is still signed in, and five replacements are audited. Which one lives is the run's, so the browsers' rows are
// counted without their IDs and tokens; the sync events' payloads name none of them and are compared as they are.
func raceWebSignInScenario(s *S) {
	a := signUp(s, "ann", "Ann")
	s.Switch()
	web := func(col string) string { return "CASE WHEN platform = 'WEB' THEN 'raced' ELSE " + col + "::text END" }
	s.Count("devices", map[string]string{"id": web("id"), "installation_id": web("installation_id"), "install_key_hash": web("install_key_hash")})
	s.Count("sessions", map[string]string{"id": "", "device_id": "", "token_hash": ""})
	s.Count("audit_events", map[string]string{"id": "", "request_id": "", "target_ref": ""})
	s.Count("sync_events", map[string]string{"event_id": "", "aggregate_id": "", "event_seq": ""})
	s.Count("delivery_outbox", map[string]string{"id": "", "event_id": "", "event_seq": ""})
	s.Advance(time.Second)
	reqs := make([]Req, 6)
	for i := range reqs {
		reqs[i] = post("/sessions/web", `{"idToken":"dev:ann"}`, H("Origin", origin))
	}
	rs := s.Race("six browsers sign in at once", "201 ×6", reqs...)
	counted, listed := 0, 0
	lists := make([]Req, len(rs))
	for i, r := range rs {
		var out struct {
			N        *int              `json:"replacedWebSessions"`
			Replaced []json.RawMessage `json:"replaced"`
		}
		mustJSON(r, &out)
		if out.N != nil {
			counted += *out.N
		}
		listed += len(out.Replaced)
		lists[i] = get("/devices", cookie(r.Cookie(cookieName)))
	}
	s.invariant("replaced sessions, counted and listed", fmt.Sprintf("%d %d", counted, listed), "5 5")
	s.Race("the six browsers read their devices", "200 ×1, 401 SESSION_REVOKED ×5", lists...)
	s.state("one live web session", `SELECT count(*)::text FROM sessions s JOIN devices d ON d.id = s.device_id WHERE d.platform = 'WEB'
		AND d.revoked_at IS NULL AND s.revoked_at IS NULL AND s.expires_at > $1`, "1", s.Now())
	s.state("browsers kept and ended", `SELECT count(*) FILTER (WHERE revoked_at IS NULL)::text || ' ' || count(*) FILTER (WHERE revoked_at IS NOT NULL)
		FROM devices WHERE platform = 'WEB'`, "1 5")
	s.state("replacements audited", `SELECT count(*)::text FROM audit_events WHERE action = 'WEB_SESSION_REPLACED'`, "5")
	s.state("sign-ins audited", `SELECT count(*)::text FROM audit_events WHERE action = 'WEB_LOGIN'`, "6")
	webDevices(s, s.Do("the phone's device list", 200, get("/devices", a.auth)), "the phone's device list", "web false ringers 0")
}

// raceRingerScenario (S1dTest.concurrentRingerRequestsKeepThePlanCap): three browsers of an account lowered to FREE (one
// ringer) ask to ring at once. One is taken; the others are refused, each naming the one that rings; one browser rings.
func raceRingerScenario(s *S) {
	a := signUp(s, "ann", "Ann")
	s.Exec(`UPDATE users SET plan = 'PAID' WHERE auth_subject = 'ann'`)
	tabs := make([]web, 3)
	for i := range tabs {
		s.Advance(time.Second)
		tabs[i] = browser(s, fmt.Sprintf("Tab %d", i+1), "dev:ann")
	}
	s.Exec(`UPDATE users SET plan = 'FREE' WHERE auth_subject = 'ann'`)
	s.Switch()
	s.Advance(time.Second)
	// Which browser rings is the run's: the browsers are counted without what tells them apart, and the one ringing is
	// asserted below.
	web := func(col string) string { return "CASE WHEN platform = 'WEB' THEN 'raced' ELSE " + col + "::text END" }
	s.Count("devices", map[string]string{"id": web("id"), "installation_id": web("installation_id"), "install_key_hash": web("install_key_hash"),
		"display_name": web("display_name"), "created_at": web("created_at"), "last_seen_at": web("last_seen_at"), "updated_at": web("updated_at")})
	keys := "idem_key LIKE 'rrg-key-%'"
	s.Count("action_receipts", map[string]string{"idem_key": "CASE WHEN " + keys + " THEN 'raced' ELSE idem_key END",
		"request_hash":  "CASE WHEN " + keys + " THEN 'raced' ELSE request_hash END",
		"response_body": "CASE WHEN " + keys + " THEN 'raced' ELSE response_body END"})
	s.Count("audit_events", map[string]string{"id": "", "request_id": "", "target_ref": ""})
	s.Count("sync_events", map[string]string{"event_id": "", "payload": "", "aggregate_id": "", "event_seq": ""})
	s.Count("delivery_outbox", map[string]string{"id": "", "event_id": "", "event_seq": ""})
	reqs := make([]Req, len(tabs))
	for i, t := range tabs {
		reqs[i] = put("/devices/"+t.device+"/ringer", `{"enabled":true}`, t.unsafe(fmt.Sprintf("rrg-key-%04d", i+1))...)
	}
	rs := s.Race("three browsers ask to ring at once", "200 ×1, 422 RINGER_LIMIT_EXCEEDED ×2", reqs...)
	winner := ""
	for i, r := range rs {
		if r.Status == 200 {
			winner = tabs[i].device
		}
	}
	var named []string
	for _, r := range rs {
		if r.Status != 422 {
			continue
		}
		var out struct {
			Active []struct {
				DeviceID string `json:"deviceId"`
			} `json:"activeRingers"`
		}
		mustJSON(r, &out)
		ok := len(out.Active) == 1 && out.Active[0].DeviceID == winner
		named = append(named, fmt.Sprint(ok))
	}
	s.invariant("each refusal names the one ringing browser", strings.Join(named, " "), "true true")
	s.Blind("the phone's device list", 200, get("/devices", a.auth), func(r Resp) string {
		return member(r, "activeWebRingers") + "/" + member(r, "webRingerLimit")
	})
	s.state("ringing browsers", `SELECT count(*)::text FROM devices WHERE ringer_enabled_at IS NOT NULL`, "1")
	s.state("the one taken rings", `SELECT (ringer_enabled_at IS NOT NULL)::text FROM devices WHERE id = $1::uuid`, "true", winner)
	s.state("one receipt of the three", `SELECT count(*)::text FROM action_receipts WHERE idem_key LIKE 'rrg-key-%'`, "1")
}
