//go:build parity

package parity

import (
	"fmt"
	"strings"
	"time"
)

// G5 part 3: the delivery worker (Worker.kt DeliveryWorker) over each implementation's recording push sender. The harness
// drains the worker at fixed points (S.Drain); what it claimed and every message it sent, in order, are part of the
// comparison, and so are the outbox rows it finished (a retry's random backoff is range-checked, then masked: backoff.go).
var g5Part3 = []scenario{
	{name: "push-delivery", cross: true, run: pushDeliveryScenario},
	{name: "push-retries", cross: true, run: pushRetriesScenario},
	{name: "push-sessions", cross: true, run: pushSessionsScenario},
	{name: "push-group", cross: true, run: pushGroupScenario},
	{name: "push-membership", cross: true, run: pushMembershipScenario},
	{name: "push-leases", cross: true, run: pushLeasesScenario},
	{name: "push-fcm", run: pushFCMScenario}, // g5p3b_test.go
}

// fid is a Firebase installation ID (FcmAddress.isFid: 22 characters, the first c–f), the address current builds upload.
const fid = "cAbCdEfGhIjKlMnOpQrStU"

const day = 24 * time.Hour / time.Millisecond

// actorOf signs subject in on one more installation, without an address and not receiving alarms, to write from: the
// device a write comes from gets none of its messages (Events.kt emit, excludeDevice), and each of the scenarios' events
// reaches one device, so no answer depends on the order the device rows are read in (README 19).
func actorOf(s *S, subject string) [2]string {
	s.t.Helper()
	r := s.Do("sign "+subject+" in to write from", 201, post("/devices", deviceBody("dev:"+subject, "inst-"+subject+"-09", "ANDROID",
		`,"alarmEnabled":false`)))
	return bearer(r.Field("session.sessionToken"))
}

// lastRow is the newest delivery_outbox row as "status[:error_code]/attempt".
func lastRow(s *S) string {
	return s.Stored(`SELECT status || COALESCE(':' || error_code, '') || '/' || attempt FROM delivery_outbox ORDER BY id DESC LIMIT 1`)
}

// pushDeliveryScenario: what each device's message holds and how the rows end; the re-authorization drops a row whose
// device stopped receiving alarms (but for the one notice that tells it so) or lost its address.
func pushDeliveryScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	tab := s.Do("alice signs in a tablet", 201, post("/devices", deviceBody("dev:alice", "inst-alice-02", "ANDROID",
		`,"alarmEnabled":true,"pushToken":"`+fid+`"`)))
	tabID, tabAuth := tab.Field("device.deviceId"), bearer(tab.Field("session.sessionToken"))
	s.Advance(time.Second)
	id := s.Do("the tablet creates Morning", 201, post("/alarms", personal("Morning", daily), tabAuth, key("push-key-0001"))).Field("definition.alarmId")
	s.assert("the queue", outbox(s), "pending/0")
	s.Advance(time.Second)
	s.assert("the first pass", pushSummary(s, s.Drain("the first pass")), fmt.Sprintf("ALARM_UPSERT NORMAL %d push-token-alice-000001", day-1000))
	s.assert("the rows after the first pass", outbox(s), "sent/1")
	s.assert("nothing due", pushSummary(s, s.Drain("nothing due")), "")

	base := revisionOf(s.Do("read Morning", 200, get("/alarms/"+id, a.auth)))
	s.Do("the phone renames Morning", 200, patch("/alarms/"+id, alarmEdit("Early", daily, base), a.auth, key("push-key-0002")))
	s.Switch()
	s.Advance(time.Second)
	s.assert("the rename, sent by the other server", pushSummary(s, s.Drain("the rename")), fmt.Sprintf("ALARM_UPSERT NORMAL %d %s", day-1000, fid))
	s.assert("the rows after the rename", outbox(s), "sent/1 sent/1")

	// Queued for the tablet, then the phone switches the tablet's alarms off: the queued upsert goes nowhere, the notice
	// that its receiving was switched off still goes to it.
	s.Do("the phone creates Evening", 201, post("/alarms", personal("Evening", rule("19:00", 127, "Asia/Seoul", "2026-12-22", "")), a.auth,
		key("push-key-0003")))
	s.Do("the phone switches the tablet's alarms off", 200, patch("/devices/"+tabID, `{"alarmEnabled":false}`, a.auth, key("push-key-0004")))
	s.Advance(time.Second)
	s.assert("the pass after the switch", pushSummary(s, s.Drain("the pass after the switch")),
		fmt.Sprintf("SYNC_FETCH_HINT NORMAL %d %s", day-1000, fid))
	s.assert("the rows after the switch", outbox(s), "sent/1 sent/1 dead:NOT_ROUTABLE/1 sent/1")

	// Queued for the phone, then the tablet clears the phone's address.
	s.Do("the tablet creates Noon", 201, post("/alarms", personal("Noon", rule("12:00", 127, "Asia/Seoul", "2026-12-22", "")), tabAuth,
		key("push-key-0005")))
	s.Do("the tablet clears the phone's address", 200, patch("/devices/"+a.device, `{"clearPushToken":true}`, tabAuth, key("push-key-0006")))
	s.Advance(time.Second)
	s.assert("the pass without an address", pushSummary(s, s.Drain("the pass without an address")), "")
	s.assert("the rows without an address", outbox(s), "sent/1 sent/1 dead:NOT_ROUTABLE/1 sent/1 dead:NO_TOKEN/1")
	s.Do("alice's devices", 200, get("/devices", a.auth))
}

// pushRetriesScenario: FCM's answers (scripted per address) and what the worker makes of them: a retry waits its backoff
// and keeps the attempt count, a dead address leaves the device row, another terminal answer keeps it, eight attempts are
// the most, and a retry that would wait past the row's expiry ends it.
func pushRetriesScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	b := signUp(s, "bob", "Bob")
	aw, bw := actorOf(s, "alice"), actorOf(s, "bob")
	alice, bob := "push-token-alice-000001", "push-token-bob-000001"
	s.PushResults(map[string][]string{alice: {"RETRY:UNAVAILABLE", "RETRY:INTERNAL"}, bob: {"DEAD_TOKEN:UNREGISTERED"}})
	s.Advance(time.Second)
	s.Do("alice creates Morning", 201, post("/alarms", personal("Morning", daily), aw, key("retry-key-0001")))
	s.Do("bob creates Morning", 201, post("/alarms", personal("Morning", daily), bw, key("retry-key-0002")))
	s.assert("the first pass", pushSummary(s, s.Drain("the first pass")),
		fmt.Sprintf("ALARM_UPSERT NORMAL %d %s, ALARM_UPSERT NORMAL %d %s", day, alice, day, bob))
	s.assert("after the first pass", outbox(s), "retry:UNAVAILABLE/1 dead:UNREGISTERED/1")
	s.assert("bob's address after UNREGISTERED", s.Stored(`SELECT (push_token_hash IS NULL)::text FROM devices WHERE id = $1::uuid`, b.device), "true")
	s.assert("not due yet", pushSummary(s, s.Drain("not due yet")), "")
	s.Advance(2 * time.Second) // the most attempt 1 waits
	s.assert("the second attempt", pushSummary(s, s.Drain("the second attempt")), fmt.Sprintf("ALARM_UPSERT NORMAL %d %s", day-2000, alice))
	s.assert("after the second attempt", outbox(s), "retry:INTERNAL/2 dead:UNREGISTERED/1")
	s.Switch() // the other server's sender answers SENT
	s.Advance(4 * time.Second)
	s.assert("the third attempt, on the other server", pushSummary(s, s.Drain("the third attempt")),
		fmt.Sprintf("ALARM_UPSERT NORMAL %d %s", day-6000, alice))
	s.assert("after the third attempt", outbox(s), "sent/3 dead:UNREGISTERED/1")
	s.Do("bob creates Evening without an address", 201, post("/alarms", personal("Evening", daily), bw, key("retry-key-0003")))
	s.assert("bob's queue without an address", outbox(s), "sent/3 dead:UNREGISTERED/1")

	// Another terminal answer: the row ends, the address stays.
	s.PushResults(map[string][]string{alice: {"TERMINAL:INVALID_ARGUMENT"}})
	s.Advance(time.Second)
	s.Do("alice creates Noon", 201, post("/alarms", personal("Noon", daily), aw, key("retry-key-0004")))
	s.assert("the terminal answer", pushSummary(s, s.Drain("the terminal answer")), fmt.Sprintf("ALARM_UPSERT NORMAL %d %s", day, alice))
	s.assert("the row after INVALID_ARGUMENT", lastRow(s), "dead:INVALID_ARGUMENT/1")
	s.assert("alice's address after INVALID_ARGUMENT", s.Stored(`SELECT (push_token_hash IS NOT NULL)::text FROM devices WHERE id = $1::uuid`, a.device), "true")

	// Eight attempts at most.
	retries := make([]string, 8)
	for i := range retries {
		retries[i] = "RETRY:QUOTA_EXCEEDED"
	}
	s.PushResults(map[string][]string{alice: retries})
	s.Advance(time.Second)
	s.Do("alice creates Night", 201, post("/alarms", personal("Night", daily), aw, key("retry-key-0005")))
	wait := 2 * time.Second
	for attempt := 1; attempt <= 8; attempt++ {
		s.assert(fmt.Sprintf("attempt %d", attempt), fmt.Sprint(len(s.Drain(fmt.Sprintf("attempt %d", attempt)))), "1")
		if attempt < 8 {
			s.assert(fmt.Sprintf("after attempt %d", attempt), lastRow(s), fmt.Sprintf("retry:QUOTA_EXCEEDED/%d", attempt))
			s.Advance(wait)
			wait *= 2
		}
	}
	s.assert("after eight attempts", lastRow(s), "dead:QUOTA_EXCEEDED/8")

	// A retry whose wait reaches the row's expiry (created + 24 h) ends it.
	s.Advance(time.Second)
	s.Do("alice creates Late", 201, post("/alarms", personal("Late", daily), aw, key("retry-key-0006")))
	s.Advance(24*time.Hour - time.Second)
	s.PushResults(map[string][]string{alice: {"RETRY:UNAVAILABLE"}})
	s.assert("the last second", pushSummary(s, s.Drain("the last second")), fmt.Sprintf("ALARM_UPSERT NORMAL 1000 %s", alice))
	s.assert("a retry past the expiry", lastRow(s), "dead:UNAVAILABLE/1")
	// And a row past its expiry is not sent at all.
	s.Do("alice creates Later", 201, post("/alarms", personal("Later", daily), aw, key("retry-key-0007")))
	s.Advance(24 * time.Hour)
	s.assert("past the expiry", pushSummary(s, s.Drain("past the expiry")), "")
	s.assert("an expired row", lastRow(s), "dead:EXPIRED/1")
}

// pushSessionsScenario: a row queued for a session that has since ended is not sent; the SESSION_REVOKED of a phone
// signed out from elsewhere is, with the ended epoch, and its address goes afterwards, unless the installation signed in
// again first (then the address is the new session's); a removed device's rows go nowhere but its revocation; a row for
// a lapsed session is not sent; a phone signing itself out is not told and loses its address at once.
func pushSessionsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	w := actorOf(s, "alice")
	s.Advance(time.Second)
	s.Do("alice creates Morning", 201, post("/alarms", personal("Morning", daily), w, key("sess-key-0001")))
	s.Advance(time.Second)
	// Signed out from elsewhere (scope ALL from the other installation): the phone is told, with its ended epoch.
	s.Do("alice signs out everywhere", 204, post("/sessions/revoke", `{"scope":"ALL"}`, w, key("sess-key-0002")))
	w = actorOf(s, "alice")
	s.Advance(time.Second)
	s.Do("alice creates Evening", 201, post("/alarms", personal("Evening", daily), w, key("sess-key-0003")))
	s.Advance(time.Second)
	// Morning was queued for the ended session; the revocation is sent and takes the address with it, so Evening, queued
	// for the phone's next session, finds none.
	s.assert("after the sign-out", pushSummary(s, s.Drain("after the sign-out")),
		fmt.Sprintf("SESSION_REVOKED NORMAL %d push-token-alice-000001", day-2000))
	s.assert("the rows after the sign-out", outbox(s), "dead:SESSION_STALE/1 sent/1 dead:NO_TOKEN/1")
	s.assert("the phone's address after its revocation", s.Stored(`SELECT (push_token_hash IS NULL)::text FROM devices WHERE id = $1::uuid`, a.device), "true")

	// Signed out everywhere again, and the phone signs in before the revocation is sent: the address is the new session's.
	s.Switch()
	s.Do("the phone signs in again", 201, post("/devices", deviceBody("dev:alice", "inst-alice-01", "ANDROID",
		`,"alarmEnabled":true,"pushToken":"push-token-alice-000001"`)))
	s.Advance(time.Second)
	s.Do("alice signs out everywhere again", 204, post("/sessions/revoke", `{"scope":"ALL"}`, w, key("sess-key-0004")))
	s.Advance(time.Second)
	again := s.Do("the phone signs in once more", 201, post("/devices", deviceBody("dev:alice", "inst-alice-01", "ANDROID",
		`,"alarmEnabled":true,"pushToken":"push-token-alice-000001"`)))
	phone := bearer(again.Field("session.sessionToken"))
	s.Advance(time.Second)
	s.assert("the revocation of a re-signed-in phone", pushSummary(s, s.Drain("the revocation of a re-signed-in phone")),
		fmt.Sprintf("SESSION_REVOKED NORMAL %d push-token-alice-000001", day-2000))
	s.assert("its address stays", s.Stored(`SELECT (push_token_hash IS NOT NULL)::text FROM devices WHERE id = $1::uuid`, a.device), "true")

	// A removed device: its queued rows go nowhere, its revocation goes, and its address afterwards.
	tab := s.Do("alice signs in a tablet", 201, post("/devices", deviceBody("dev:alice", "inst-alice-02", "ANDROID",
		`,"alarmEnabled":true,"pushToken":"`+fid+`"`))).Field("device.deviceId")
	s.Do("the phone creates Noon", 201, post("/alarms", personal("Noon", daily), phone, key("sess-key-0005")))
	s.Do("the phone removes the tablet", 204, del("/devices/"+tab, phone, key("sess-key-0006")))
	s.Advance(time.Second)
	s.assert("after the removal", pushSummary(s, s.Drain("after the removal")), fmt.Sprintf("SESSION_REVOKED NORMAL %d %s", day-1000, fid))
	s.assert("the rows after the removal", outbox(s), "dead:SESSION_STALE/1 sent/1 dead:NO_TOKEN/1 sent/1 dead:NOT_ROUTABLE/1 sent/1")
	s.assert("the removed tablet's address", s.Stored(`SELECT (push_token_hash IS NULL)::text FROM devices WHERE id = $1::uuid`, tab), "true")
	s.Do("alice's devices", 200, get("/devices", phone))

	// Queued for the phone's session, which then lapses (its expiry passed, not revoked) before the worker runs.
	w = actorOf(s, "alice")
	s.Do("alice creates Night", 201, post("/alarms", personal("Night", daily), w, key("sess-key-0007")))
	s.Exec(`UPDATE sessions SET expires_at = $1::timestamptz WHERE device_id = $2::uuid AND revoked_at IS NULL`, s.Now(), a.device)
	s.Advance(time.Second)
	s.assert("a lapsed session", pushSummary(s, s.Drain("a lapsed session")), "")
	s.assert("the row of the lapsed session", lastRow(s), "dead:NO_ACTIVE_SESSION/1")

	// Signed out on the phone itself: it is not told, its address goes at once, and what was queued finds none.
	s.Do("alice creates Late", 201, post("/alarms", personal("Late", daily), w, key("sess-key-0008")))
	s.Exec(`UPDATE sessions SET expires_at = $1::timestamptz WHERE device_id = $2::uuid AND revoked_at IS NULL`, s.Now().Add(time.Hour), a.device)
	s.Do("the phone signs out", 204, post("/sessions/revoke", `{"scope":"CURRENT"}`, phone, key("sess-key-0009")))
	s.Advance(time.Second)
	s.assert("after the phone's own sign-out", pushSummary(s, s.Drain("after the phone's own sign-out")), "")
	s.assert("the row after the own sign-out", lastRow(s), "dead:NO_TOKEN/1")
}

// pushGroupScenario: a remote snooze is a HIGH command to the member whose phone rang, its TTL the command's lifetime
// (Fanout CommandTTL); a command whose consent epoch moved on, whose effect was revoked or that expired is not sent. Each
// revocation here meets one pending effect, so no message depends on the order the effect rows are read in.
func pushGroupScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	s.Advance(time.Second)
	fam := s.Do("alice creates Family", 201, post("/groups", `{"name":"Family","color":2}`, a.auth, key("pgrp-key-0001"))).Field("groupId")
	t := s.Do("alice invites bob", 201, post("/groups/"+fam+"/invites", `{"maxUses":1}`, a.auth, key("pgrp-key-0002"))).Field("token")
	s.Advance(time.Second)
	s.Do("bob joins", 200, post("/invites/accept", tokenBody(t), b.auth, key("pgrp-key-0003")))
	s.Advance(time.Second)
	gid := s.Do("alice creates a Family alarm", 201, post("/alarms", groupAlarmIn(fam, "Family"), a.auth, key("pgrp-key-0004"))).Field("definition.alarmId")
	opt := func(label string, p person, k string) {
		s.t.Helper()
		base := baseOf(s.Do(label+": read", 200, get("/alarms/"+gid, p.auth)))
		s.Advance(time.Second)
		s.Do(label, 200, put("/alarms/"+gid+"/participation", participation(true, 5, cg, cg, true, true, base, `,"consentConfirmed":true`), p.auth, key(k)))
	}
	opt("alice grants both", a, "pgrp-key-0005")
	opt("bob grants both", b, "pgrp-key-0006")
	s.Advance(time.Second)
	queued := strings.Count(outbox(s), "pending")
	s.assert("the setup's messages", fmt.Sprint(len(s.Drain("the setup's messages"))), fmt.Sprint(queued))

	seq := 0
	ring := func(o, planned, at_, cycle string) {
		s.t.Helper()
		at(s, at_)
		seq++
		s.Do("bob's phone rings", 200, post("/sync/acks", executionReport(o, gid, "1", planned, "RINGING", seq,
			`,"ringingCycleId":"`+cycle+`","startedAt":"`+planned+`"`), b.auth))
	}
	commands := func() string {
		return s.Stored(`SELECT COALESCE(string_agg(e.type || ' ' || o.priority || ' ' || o.status || COALESCE(':' || o.error_code, ''), ', ' ORDER BY o.id), '')
			FROM delivery_outbox o JOIN sync_events e ON e.user_id = o.user_id AND e.event_seq = o.event_seq
			WHERE e.type IN ('SNOOZE_OCCURRENCE', 'STOP_OCCURRENCE')`)
	}
	const day1, day2 = "2026-12-22T22:30:00Z", "2026-12-23T22:30:00Z"
	o := occ(s, gid, day1)
	path := "/occurrences/" + o + "/actions"

	ring(o, day1, "2026-12-22T22:30:10Z", "cycle-b1")
	at(s, "2026-12-22T22:30:20Z")
	acted(s, s.expect("alice snoozes for the group", 200, post(path, action(aid(1), "SNOOZE", cg, "0", "2026-12-22T22:30:20Z",
		"2026-12-22T22:35:20Z"), a.auth, key("pgrp-key-0010"))), "alice's group snooze", "SNOOZED/1 ACCEPTED 1/0")
	s.Advance(time.Second)
	// This pass goes over each implementation's production FCM sender (g5p3b_test.go): the only HIGH message the scenarios
	// send, on the wire. The next reset (Switch) ends it.
	s.FCM()
	snooze := s.Drain("the remote snooze")
	s.assert("the remote snooze's command", strings.Join(filter(pushSummary(s, snooze), "SNOOZE_OCCURRENCE"), ", "),
		"SNOOZE_OCCURRENCE HIGH 119000 push-token-bob-000001")
	s.assert("one request per message", fmt.Sprint(s.FCMRequests("the remote snooze over FCM")), fmt.Sprint(len(snooze)))
	s.assert("the commands after the first", commands(), "SNOOZE_OCCURRENCE HIGH sent")

	// The next one, after the minute's cooldown: bob's snooze consent epoch moves on before it is sent.
	ring(o, day1, "2026-12-22T22:31:25Z", "cycle-b1")
	at(s, "2026-12-22T22:31:30Z")
	acted(s, s.expect("alice snoozes again", 200, post(path, action(aid(2), "SNOOZE", cg, "1", "2026-12-22T22:31:30Z",
		"2026-12-22T22:36:30Z"), a.auth, key("pgrp-key-0011"))), "alice's second snooze", "SNOOZED/2 ACCEPTED 1/0")
	s.Exec(`UPDATE participations SET snooze_consent_epoch = snooze_consent_epoch + 1 WHERE user_id = $1::uuid`, b.id)
	s.Switch()
	s.Advance(time.Second)
	s.Drain("the stale consent")
	s.assert("the commands after the stale consent", commands(), "SNOOZE_OCCURRENCE HIGH sent, SNOOZE_OCCURRENCE HIGH dead:CONSENT_STALE")
	s.Exec(`UPDATE participations SET snooze_consent_epoch = snooze_consent_epoch - 1 WHERE user_id = $1::uuid`, b.id)

	// A dismiss: bob revokes his dismiss consent, which revokes the (one pending) dismiss effect, before it is sent.
	ring(o, day1, "2026-12-22T22:33:45Z", "cycle-b1")
	at(s, "2026-12-22T22:33:50Z")
	acted(s, s.expect("alice dismisses for the group", 200, post(path, action(aid(3), "DISMISS", cg, "2", "2026-12-22T22:33:50Z", ""),
		a.auth, key("pgrp-key-0012"))), "alice's group dismiss", "DISMISSED/3 ACCEPTED 1/0")
	s.Do("bob revokes his dismiss consent", 200, post("/alarms/"+gid+"/consents/revoke", `{"type":"DISMISS"}`, b.auth, key("pgrp-key-0013")))
	s.Advance(time.Second)
	s.Drain("the revoked effect")
	s.assert("the commands after the revocation", commands(),
		"SNOOZE_OCCURRENCE HIGH sent, SNOOZE_OCCURRENCE HIGH dead:CONSENT_STALE, STOP_OCCURRENCE HIGH dead:EFFECT_REVOKED")

	// The next day's occurrence: a snooze left until its command expired.
	o2 := occ(s, gid, day2)
	ring(o2, day2, "2026-12-23T22:30:10Z", "cycle-b2")
	at(s, "2026-12-23T22:30:20Z")
	acted(s, s.expect("alice snoozes the next day", 200, post("/occurrences/"+o2+"/actions", action(aid(4), "SNOOZE", cg, "0",
		"2026-12-23T22:30:20Z", "2026-12-23T22:35:20Z"), a.auth, key("pgrp-key-0014"))), "alice's next-day snooze", "SNOOZED/1 ACCEPTED 1/0")
	at(s, "2026-12-23T22:32:20Z") // the command's 120 s
	s.Drain("the expired command")
	s.assert("the commands after the expiry", commands(), "SNOOZE_OCCURRENCE HIGH sent, SNOOZE_OCCURRENCE HIGH dead:CONSENT_STALE, "+
		"STOP_OCCURRENCE HIGH dead:EFFECT_REVOKED, SNOOZE_OCCURRENCE HIGH dead:EXPIRED")
}

// pushMembershipScenario: a group message queued for a member who then leaves goes nowhere (MEMBERSHIP_STALE); the
// message that closes the membership still goes.
func pushMembershipScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	s.Advance(time.Second)
	fam := s.Do("alice creates Family", 201, post("/groups", `{"name":"Family","color":2}`, a.auth, key("pmem-key-0001"))).Field("groupId")
	t := s.Do("alice invites bob", 201, post("/groups/"+fam+"/invites", `{"maxUses":1}`, a.auth, key("pmem-key-0002"))).Field("token")
	s.Advance(time.Second)
	s.Do("bob joins", 200, post("/invites/accept", tokenBody(t), b.auth, key("pmem-key-0003")))
	s.Advance(time.Second)
	gid := s.Do("alice creates a Family alarm", 201, post("/alarms", groupAlarmIn(fam, "Family"), a.auth, key("pmem-key-0004"))).Field("definition.alarmId")
	base := baseOf(s.Do("bob reads it", 200, get("/alarms/"+gid, b.auth)))
	s.Advance(time.Second)
	s.Do("bob opts in", 200, put("/alarms/"+gid+"/participation", selfOnly(true, 5, base, ""), b.auth, key("pmem-key-0005")))
	s.Advance(time.Second)
	s.Drain("the setup's messages")

	since := s.Now()
	revision := revisionOf(s.Do("read the Family alarm", 200, get("/alarms/"+gid, a.auth)))
	s.Do("alice renames it", 200, patch("/alarms/"+gid, alarmEdit("Family time", daily, revision), a.auth, key("pmem-key-0006")))
	s.Do("bob leaves", 204, del("/groups/"+fam+"/members/me", b.auth, key("pmem-key-0007")))
	s.Advance(time.Second)
	s.Drain("after bob left")
	s.assert("bob's rows after he left", s.Stored(`SELECT string_agg(e.type || ' ' || o.status || COALESCE(':' || o.error_code, ''), ', ' ORDER BY o.id)
		FROM delivery_outbox o JOIN sync_events e ON e.user_id = o.user_id AND e.event_seq = o.event_seq
		WHERE o.user_id = $1::uuid AND o.created_at >= $2::timestamptz`, b.id, since),
		"ALARM_UPSERT dead:MEMBERSHIP_STALE, PARTICIPATION_CHANGED sent")
}

// filter keeps the comma-separated items of a summary that contain sub.
func filter(summary, sub string) []string {
	var out []string
	for _, item := range strings.Split(summary, ", ") {
		if strings.Contains(item, sub) {
			out = append(out, item)
		}
	}
	return out
}

// pushLeasesScenario: a lease another worker holds is left alone until it lapses, then the row is taken over (on the
// other server) and its attempt counted.
func pushLeasesScenario(s *S) {
	signUp(s, "alice", "Alice")
	w := actorOf(s, "alice")
	s.Advance(time.Second)
	s.Do("alice creates Morning", 201, post("/alarms", personal("Morning", daily), w, key("lease-key-0001")))
	s.Exec(`UPDATE delivery_outbox SET status = 'leased', lease_owner = 'w-gone', lease_until = $1::timestamptz, attempt = 1`,
		s.Now().Add(30*time.Second))
	s.assert("a held lease", pushSummary(s, s.Drain("a held lease")), "")
	s.assert("the held row", outbox(s), "leased/1")
	s.Switch()
	s.Advance(31 * time.Second)
	s.assert("the lapsed lease", pushSummary(s, s.Drain("the lapsed lease")), fmt.Sprintf("ALARM_UPSERT NORMAL %d push-token-alice-000001", day-31000))
	s.assert("the row taken over", outbox(s), "sent/2")
	s.assert("no lease left", s.Stored(`SELECT (lease_owner IS NULL AND lease_until IS NULL)::text FROM delivery_outbox`), "true")
}
