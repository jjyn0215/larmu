//go:build parity

package parity

import (
	"fmt"
	"os"
	"strings"
	"time"
)

// g7Part2Groups is the rest of the 2a re-review's gap scenarios (g7Part2Gaps): groups, their deletion, account deletion and
// the stream hints. The expected statuses and codes are the Kotlin tests', by hand.
var g7Part2Groups = []scenario{
	{name: "events-hints", run: eventsHintsScenario}, // an open stream does not cross a switch
	{name: "groups-gaps", cross: true, run: groupsGapsScenario},
	{name: "group-delete-gaps", cross: true, run: groupDeleteGapsScenario},
	{name: "rights-gaps", cross: true, run: rightsGapsScenario},
	{name: "pairing-gaps", cross: true, run: pairingGapsScenario},
	{name: "pairing-limit-gaps", run: pairingLimitGapsScenario}, // the buckets are in memory
	{name: "housekeeping-browsers", cross: true, run: housekeepingBrowsersScenario},
	{name: "plan-gaps", cross: true, run: planGapsScenario},
	{name: "history-gaps", cross: true, run: historyGapsScenario},
	{name: "ops-reapply-owners", cross: true, run: opsReapplyOwnersScenario},
	{name: "push-address-gaps", cross: true, run: pushAddressGapsScenario},
	{name: "ring-plan-stops", cross: true, run: ringPlanStopsScenario},
	{name: "ops-sync-generation-reads", cross: true, run: opsSyncGenerationReadsScenario},
}

// eventsHintsScenario is S1aTest.g10GroupAndDeviceChangesWakeStreams on the streams: an invite made, a member joining, a
// rename, a role change (with the promoted member's ROLE_CHANGED hint in his log), an invite made and revoked each wake the
// group's streams with the group hint; a device signing in, edited and removed wakes its owner's streams with the devices
// hint and nobody else's.
func eventsHintsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	s.Advance(time.Second)
	fam := s.Do("alice creates Family", 201, post("/groups", `{"name":"Family","color":2}`, a.auth, key("ehint-key-0001"))).Field("groupId")
	aliceLog := logAfter(s, "alice's log", "", a.auth)
	ast := s.Open("alice streams", get("/events?cursor="+aliceLog.next, a.auth))
	step := func(label string, hint string) {
		s.t.Helper()
		next := logAfter(s, "alice's log after "+label, aliceLog.next, a.auth)
		expectFrames(s, ast, label+" on alice's stream", plus(next.frames(), hint)...)
		aliceLog = next
	}
	s.Advance(time.Second)
	t := s.Do("alice invites bob", 201, post("/groups/"+fam+"/invites", `{"maxUses":1}`, a.auth, key("ehint-key-0002"))).Field("token")
	step("the invite", groupHint)
	s.Advance(time.Second)
	s.Do("bob joins Family", 200, post("/invites/accept", tokenBody(t), b.auth, key("ehint-key-0003")))
	step("bob's joining", groupHint)
	bobLog := logAfter(s, "bob's log", "", b.auth)
	bst := s.Open("bob streams", get("/events?cursor="+bobLog.next, b.auth))
	bobStep := func(label string, hint string) {
		s.t.Helper()
		next := logAfter(s, "bob's log after "+label, bobLog.next, b.auth)
		expectFrames(s, bst, label+" on bob's stream", plus(next.frames(), hint)...)
		bobLog = next
	}
	s.Advance(time.Second)
	s.Do("alice renames Family", 200, patch("/groups/"+fam, `{"name":"Renamed","baseRevision":"1"}`, a.auth, key("ehint-key-0004")))
	step("the rename", groupHint)
	bobStep("the rename", groupHint)
	s.Advance(time.Second)
	s.Do("alice makes bob an admin", 200, patch("/groups/"+fam+"/members/"+b.id, `{"role":"ADMIN"}`, a.auth, key("ehint-key-0005")))
	step("the role change", groupHint)
	before := bobLog.next
	bobStep("the role change", groupHint)
	roles := 0
	for _, e := range logAfter(s, "bob's log of the role change", before, b.auth).events {
		if strings.Contains(e, `"type":"SYNC_FETCH_HINT"`) && strings.Contains(e, `ROLE_CHANGED`) {
			roles++
		}
	}
	s.assert("bob's ROLE_CHANGED hints", fmt.Sprint(roles), "1")
	s.Advance(time.Second)
	id := s.Do("alice makes another invite", 201, post("/groups/"+fam+"/invites", `{}`, a.auth, key("ehint-key-0006"))).Field("inviteId")
	step("the second invite", groupHint)
	bobStep("the second invite", groupHint)
	s.Advance(time.Second)
	s.Do("alice revokes it", 204, del("/invites/"+id, a.auth, key("ehint-key-0007")))
	step("the revocation", groupHint)
	bobStep("the revocation", groupHint)
	s.Advance(time.Second)
	tablet := signIn(s, "bob's tablet", "bob", "inst-bob-02", `,"alarmEnabled":true`, 201)
	tid := tablet.Field("device.deviceId")
	bobStep("the tablet's sign-in", devicesHint)
	s.Advance(time.Second)
	s.Do("bob updates the tablet", 200, patch("/devices/"+tid, `{"appVersion":"1.2.3"}`, b.auth, key("ehint-key-0008")))
	bobStep("the tablet's update", devicesHint)
	s.Advance(time.Second)
	s.Do("bob removes the tablet", 204, del("/devices/"+tid, b.auth, key("ehint-key-0009")))
	bobStep("the tablet's removal", devicesHint)
	ast.Quiet("no device hints on alice's stream", 500*time.Millisecond)
	ast.Close()
	bst.Close()
}

// groupsGapsScenario is the GroupAlarmTest, S1aReviewTest and ReviewFixesTest group steps no scenario sent: a preview alone
// joins nothing, a revoked invite is expired to its taker, an Admin cannot change the Owner's role, a direct transfer needs
// no successor consent, a name that is empty is refused, a participation body naming a user is refused, an outsider has no
// succession preview, and a member who left sees no later title of the group alarm in their history or data.
func groupsGapsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	s.Advance(time.Second)
	c := signUp(s, "carol", "Carol")
	s.Advance(time.Second)
	d := signUp(s, "dave", "Dave")
	s.Advance(time.Second)
	fam := s.Do("alice creates Family", 201, post("/groups", `{"name":"Family","color":3}`, a.auth, key("ggap-key-0001"))).Field("groupId")
	first := s.Do("alice invites", 201, post("/groups/"+fam+"/invites", `{"maxUses":1}`, a.auth, key("ggap-key-0002")))
	s.Do("bob previews the invite", 200, post("/invites/preview", tokenBody(first.Field("token")), b.auth))
	s.Refuse("bob reads Family after the preview", 404, "NOT_FOUND", get("/groups/"+fam, b.auth))
	s.Do("alice revokes the invite", 204, del("/invites/"+first.Field("inviteId"), a.auth, key("ggap-key-0003")))
	s.Refuse("bob takes the revoked invite", 410, "INVITE_EXPIRED", post("/invites/accept", tokenBody(first.Field("token")), b.auth, key("ggap-key-0004")))
	t := s.Do("alice invites two", 201, post("/groups/"+fam+"/invites", `{"maxUses":2}`, a.auth, key("ggap-key-0005"))).Field("token")
	s.Advance(time.Second)
	s.Do("bob joins", 200, post("/invites/accept", tokenBody(t), b.auth, key("ggap-key-0006")))
	s.Advance(time.Second)
	s.Do("carol joins", 200, post("/invites/accept", tokenBody(t), c.auth, key("ggap-key-0007")))
	s.Do("alice makes bob an admin", 200, patch("/groups/"+fam+"/members/"+b.id, `{"role":"ADMIN"}`, a.auth, key("ggap-key-0008")))
	s.Do("bob demotes alice", 403, patch("/groups/"+fam+"/members/"+a.id, `{"role":"MEMBER"}`, b.auth, key("ggap-key-0009")))
	gid := s.Do("alice creates Plan", 201, post("/alarms", groupAlarmIn(fam, "Secret plan"), a.auth, key("ggap-key-0010"))).Field("definition.alarmId")
	base := baseOf(s.Do("carol reads Plan", 200, get("/alarms/"+gid, c.auth)))
	s.Do("carol's participation naming bob", 400, put("/alarms/"+gid+"/participation",
		strings.Replace(selfOnly(true, 5, base, ""), `"optedIn":true,`, `"optedIn":true,"userId":"`+b.id+`",`, 1), c.auth, key("ggap-key-0011")))
	optIn(s, "carol takes part", c, gid, false, "ggap-key-0012")
	s.Switch()
	s.Do("carol declines to succeed", 200, patch("/groups/"+fam+"/members/me", `{"successorConsent":false}`, c.auth, key("ggap-key-0013")))
	s.Advance(time.Second)
	s.Do("alice hands Family to carol", 200, patch("/groups/"+fam+"/members/"+c.id, `{"role":"OWNER"}`, a.auth, key("ggap-key-0014")))
	s.Do("Family after the transfer", 200, get("/groups/"+fam, a.auth))
	s.Do("a group with an empty name", 400, post("/groups", `{"name":""}`, d.auth, key("ggap-key-0015")))
	s.Refuse("dave asks for Family's succession", 404, "NOT_FOUND", get("/groups/"+fam+"/succession-preview", d.auth))
	o := occ(s, gid, "2026-12-22T22:30:00Z")
	at(s, "2026-12-22T22:30:30Z")
	s.Do("carol dismisses", 200, post("/occurrences/"+o+"/actions", action(aid(1), "DISMISS", self, "0", domainNow(s), ""), c.auth, key("ggap-key-0016")))
	s.Do("carol's history", 200, get("/history/me", c.auth))
	s.Do("alice makes herself the owner again", 200, patch("/groups/"+fam+"/members/"+a.id, `{"role":"OWNER"}`, c.auth, key("ggap-key-0017")))
	s.Do("carol leaves", 204, del("/groups/"+fam+"/members/me", c.auth, key("ggap-key-0018")))
	s.Do("alice renames Plan", 200, patch("/alarms/"+gid, alarmEdit("Renamed later", daily, "1"), a.auth, key("ggap-key-0019")))
	h := s.Do("carol's history after leaving", 200, get("/history/me", c.auth))
	s.assert("the later title in carol's history", fmt.Sprint(strings.Contains(h.Body, "Renamed later")), "false")
	reauth(s, "carol signs in again", "carol", c)
	data := s.Do("carol's data", 200, get("/account/data", c.auth))
	s.assert("the later title in carol's data", fmt.Sprint(strings.Contains(data.Body, "Renamed later")), "false")
}

// lastSeen sets every device of the user as last seen at t (the Kotlin tests' own write: no route sets an old last seen).
func lastSeen(s *S, user string, t time.Time) {
	s.t.Helper()
	s.Exec(`UPDATE devices SET last_seen_at = $1 WHERE user_id = $2::uuid`, t, user)
}

// groupRows is the group's rows and those of its alarms and occurrences, by table, as "table=n" in a fixed order.
func groupRows(group, alarm, occurrence string) string {
	return `SELECT 'groups=' || (SELECT count(*) FROM groups WHERE id = '` + group + `') ||
		' memberships=' || (SELECT count(*) FROM memberships WHERE group_id = '` + group + `') ||
		' invites=' || (SELECT count(*) FROM invites WHERE group_id = '` + group + `') ||
		' alarms=' || (SELECT count(*) FROM alarms WHERE id = '` + alarm + `') ||
		' alarm_versions=' || (SELECT count(*) FROM alarm_versions WHERE alarm_id = '` + alarm + `') ||
		' participations=' || (SELECT count(*) FROM participations WHERE alarm_id = '` + alarm + `') ||
		' device_alarm_bindings=' || (SELECT count(*) FROM device_alarm_bindings WHERE alarm_id = '` + alarm + `') ||
		' device_alarm_acks=' || (SELECT count(*) FROM device_alarm_acks WHERE alarm_id = '` + alarm + `') ||
		' remote_effects=' || (SELECT count(*) FROM remote_effects WHERE alarm_id = '` + alarm + `') ||
		' occurrences=' || (SELECT count(*) FROM occurrences WHERE id = '` + occurrence + `') ||
		' member_states=' || (SELECT count(*) FROM member_states WHERE occurrence_id = '` + occurrence + `') ||
		' member_action_gates=' || (SELECT count(*) FROM member_action_gates WHERE occurrence_id = '` + occurrence + `') ||
		' device_executions=' || (SELECT count(*) FROM device_executions WHERE occurrence_id = '` + occurrence + `')`
}

// groupDeleteGapsScenario is GroupDeleteTest's steps no scenario sent: an outsider's delete is not found and a deleted group's
// invite opens nothing; with every member long inactive the Owner's kept answer still refuses archiving for its day, then the
// group closes with them in it, and a member cannot delete it; a kept answer goes with a membership change. Deleting a group
// with no alarms and one whose alarm nobody joined tells the Owner's other phone (the alarm's deletion and one user-wide
// RESYNC hint per group) and pushes nothing to the deleting phone; a deletion with ringing and acting evidence leaves no row of
// the group and changes none of another group of the same people.
func groupDeleteGapsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	s.Advance(time.Second)
	c := signUp(s, "carol", "Carol")
	s.Advance(time.Second)
	e := signUp(s, "erin", "Erin")
	s.Advance(time.Second)
	solo := s.Do("alice creates Solo", 201, post("/groups", `{"name":"Solo"}`, a.auth, key("gdel-key-0001"))).Field("groupId")
	soloInvite := s.Do("alice invites to Solo", 201, post("/groups/"+solo+"/invites", `{"maxUses":1}`, a.auth, key("gdel-key-0002"))).Field("token")
	s.Refuse("erin deletes Solo", 404, "NOT_FOUND", del("/groups/"+solo, e.auth, key("gdel-key-0003")))
	s.Do("alice deletes Solo", 204, del("/groups/"+solo, a.auth, key("gdel-key-0004")))
	s.Do("Solo's invite after the deletion", 404, post("/invites/preview", tokenBody(soloInvite), b.auth))

	fam := s.Do("alice creates Family", 201, post("/groups", `{"name":"Family"}`, a.auth, key("gdel-key-0005"))).Field("groupId")
	t := s.Do("alice invites two", 201, post("/groups/"+fam+"/invites", `{"maxUses":2}`, a.auth, key("gdel-key-0006"))).Field("token")
	s.Do("bob joins Family", 200, post("/invites/accept", tokenBody(t), b.auth, key("gdel-key-0007")))
	s.Do("carol joins Family", 200, post("/invites/accept", tokenBody(t), c.auth, key("gdel-key-0008")))
	famAlarm := s.Do("alice creates Family's alarm", 201, post("/alarms", groupAlarmIn(fam, "Family"), a.auth, key("gdel-key-0009"))).Field("definition.alarmId")
	s.Refuse("alice archives Family", 422, "ARCHIVE_NOT_ALLOWED", del("/groups/"+fam+"/members/me?archive=true", a.auth, key("gdel-key-0010")))
	lastSeen(s, b.id, s.Now().Add(-30*24*time.Hour))
	lastSeen(s, c.id, s.Now().Add(-30*24*time.Hour))
	s.Refuse("alice archives Family on the kept answer", 422, "ARCHIVE_NOT_ALLOWED", del("/groups/"+fam+"/members/me?archive=true", a.auth, key("gdel-key-0011")))
	s.Switch()
	s.Advance(25 * time.Hour)
	lastSeen(s, b.id, s.Now().Add(-31*24*time.Hour))
	lastSeen(s, c.id, s.Now().Add(-31*24*time.Hour))
	s.Do("alice archives Family a day later", 204, del("/groups/"+fam+"/members/me?archive=true", a.auth, key("gdel-key-0012")))
	s.assert("Family archived", member(s.Do("bob reads Family", 200, get("/groups/"+fam, b.auth)), "group.archived"), "true")
	s.Do("Family's alarm after the archiving", 200, get("/alarms/"+famAlarm, b.auth))
	s.Refuse("bob deletes the archived Family", 403, "OWNER_REQUIRED", del("/groups/"+fam, b.auth, key("gdel-key-0013")))
	lastSeen(s, b.id, s.Now())
	lastSeen(s, c.id, s.Now())

	three := s.Do("alice creates Three", 201, post("/groups", `{"name":"Three"}`, a.auth, key("gdel-key-0014"))).Field("groupId")
	s.Do("alice asks for Three's succession", 200, get("/groups/"+three+"/succession-preview", a.auth))
	t3 := s.Do("alice invites to Three", 201, post("/groups/"+three+"/invites", `{"maxUses":1}`, a.auth, key("gdel-key-0015"))).Field("token")
	s.Do("carol joins Three", 200, post("/invites/accept", tokenBody(t3), c.auth, key("gdel-key-0016")))
	s.Refuse("alice archives Three", 422, "ARCHIVE_NOT_ALLOWED", del("/groups/"+three+"/members/me?archive=true", a.auth, key("gdel-key-0017")))

	phone2 := signIn(s, "alice's second phone", "alice", "inst-alice-02", `,"alarmEnabled":true,"pushToken":"push-token-alice-000002"`, 201)
	p2 := bearer(phone2.Field("session.sessionToken"))
	empty := s.Do("alice creates No alarms", 201, post("/groups", `{"name":"No alarms"}`, a.auth, key("gdel-key-0018"))).Field("groupId")
	lone := s.Do("alice creates Not joined", 201, post("/groups", `{"name":"Not joined"}`, a.auth, key("gdel-key-0019"))).Field("groupId")
	loneAlarm := s.Do("alice creates Not joined's alarm", 201, post("/alarms", groupAlarmIn(lone, "Lone"), a.auth, key("gdel-key-0020"))).Field("definition.alarmId")
	cursor := logAfter(s, "the second phone's log", "", p2).next
	s.Drain("the pushes before the deletions")
	s.Do("alice deletes No alarms", 204, del("/groups/"+empty, a.auth, key("gdel-key-0021")))
	s.Do("alice deletes Not joined", 204, del("/groups/"+lone, a.auth, key("gdel-key-0022")))
	page := pageOf(s, s.Do("the second phone reads on", 200, get("/sync?cursor="+cursor+"&limit=100", p2)), "the second phone's page")
	var deletes, resyncs []string
	for _, ev := range page.Events {
		switch {
		case ev.Type == "ALARM_DELETE":
			deletes = append(deletes, ev.AggregateID)
		case ev.Type == "SYNC_FETCH_HINT" && strings.Contains(ev.Payload, `RESYNC`):
			if ev.GroupID != "" {
				s.t.Errorf("%s/%s a RESYNC hint for a group: %s", s.mode, s.current().name, ev.GroupID)
			}
			resyncs = append(resyncs, ev.AggregateID)
		}
	}
	s.assert("the alarm deletions", strings.Join(deletes, ","), loneAlarm)
	s.assert("the RESYNC hints", strings.Join(resyncs, ","), empty+","+lone)
	pushes := pushTargets(s, s.Drain("the deletions' pushes"))
	s.assert("no hint to the deleting phone", fmt.Sprint(strings.Contains(pushes, "SYNC_FETCH_HINT push-token-alice-000001")), "false")
	s.assert("the second phone's pushes", fmt.Sprint(strings.Contains(pushes, "ALARM_DELETE push-token-alice-000002"),
		strings.Count(pushes, "SYNC_FETCH_HINT push-token-alice-000002") >= 2), "true true")

	gone := s.Do("alice creates Gone", 201, post("/groups", `{"name":"Gone"}`, a.auth, key("gdel-key-0023"))).Field("groupId")
	kept := s.Do("alice creates Kept", 201, post("/groups", `{"name":"Kept"}`, a.auth, key("gdel-key-0024"))).Field("groupId")
	var alarms, occs []string
	for i, g := range []string{gone, kept} {
		tok := s.Do(fmt.Sprintf("alice invites bob %d", i), 201, post("/groups/"+g+"/invites", `{"maxUses":1}`, a.auth, key(fmt.Sprintf("gdel-key-%04d", 30+i)))).Field("token")
		s.Do(fmt.Sprintf("bob joins %d", i), 200, post("/invites/accept", tokenBody(tok), b.auth, key(fmt.Sprintf("gdel-key-%04d", 32+i))))
		id := s.Do(fmt.Sprintf("alice creates alarm %d", i), 201, post("/alarms", groupAlarmIn(g, fmt.Sprintf("Alarm %d", i)), a.auth, key(fmt.Sprintf("gdel-key-%04d", 34+i)))).Field("definition.alarmId")
		optIn(s, fmt.Sprintf("alice takes part %d", i), a, id, true, fmt.Sprintf("gdel-key-%04d", 36+i))
		optIn(s, fmt.Sprintf("bob takes part %d", i), b, id, true, fmt.Sprintf("gdel-key-%04d", 38+i))
		alarms = append(alarms, id)
	}
	at(s, "2026-12-23T22:30:20Z")
	for i, id := range alarms {
		o := occ(s, id, "2026-12-23T22:30:00Z")
		occs = append(occs, o)
		s.Do(fmt.Sprintf("alice's phone rings %d", i), 200, post("/sync/acks", executionReport(o, id, "1", "2026-12-23T22:30:00Z", "RINGING", 1,
			fmt.Sprintf(`,"ringingCycleId":"cycle-alice-%d","startedAt":"2026-12-23T22:30:00Z"`, i)), a.auth))
		s.Do(fmt.Sprintf("bob dismisses for alice %d", i), 200, post("/occurrences/"+o+"/actions", action(aid(10+i), "DISMISS", cg, "0", domainNow(s), ""), b.auth, key(fmt.Sprintf("gdel-key-%04d", 40+i))))
		s.Do(fmt.Sprintf("alice's phone applied %d", i), 200, post("/sync/acks", applyReport(id, "1"), a.auth))
		s.Do(fmt.Sprintf("alice's phone binds %d", i), 200, put("/devices/"+a.device+"/alarm-bindings/"+id, `{"enabled":false,"baseRevision":"0"}`, a.auth, key(fmt.Sprintf("gdel-key-%04d", 42+i))))
	}
	before := s.Stored(groupRows(gone, alarms[0], occs[0]))
	if strings.Contains(before, "=0") {
		s.t.Errorf("%s/%s the scenario makes no rows of some table: %s", s.mode, s.current().name, before)
	}
	keptRows := s.Stored(groupRows(kept, alarms[1], occs[1]))
	s.Do("bob leaves Gone", 204, del("/groups/"+gone+"/members/me", b.auth, key("gdel-key-0044")))
	s.Do("alice deletes Gone", 204, del("/groups/"+gone, a.auth, key("gdel-key-0045")))
	s.state("Gone's rows", groupRows(gone, alarms[0], occs[0]), "groups=0 memberships=0 invites=0 alarms=0 alarm_versions=0 participations=0 "+
		"device_alarm_bindings=0 device_alarm_acks=0 remote_effects=0 occurrences=0 member_states=0 member_action_gates=0 device_executions=0")
	s.state("Kept's rows", groupRows(kept, alarms[1], occs[1]), keptRows)
	s.Do("bob reads Kept", 200, get("/groups/"+kept, b.auth))
}

// rightsGapsScenario is RightsTest.deletion's and S1bTest.g9bNewOwnerSeesWhyAndFromWhom's steps no scenario sent: a sign-in
// during a pending deletion is refused, a group whose only other member was not seen for 31 days is archived (its alarm
// tombstoned) while the other goes to its active member, an automatic handover on deletion is AUTO_DELETED and a chosen one a
// TRANSFER, neither with the deleted account's name; the purge clears the former Owner from the groups.
func rightsGapsScenario(s *S) {
	d := signUp(s, "dan", "Dan")
	s.Advance(time.Second)
	e := signUp(s, "eve", "Eve")
	s.Advance(time.Second)
	f := signUp(s, "fay", "Fay")
	s.Advance(time.Second)
	g := signUp(s, "gus", "Gus")
	s.Advance(time.Second)
	c := signUp(s, "cat", "Cat")
	s.Advance(time.Second)
	group := func(name string, members ...person) string {
		s.t.Helper()
		id := s.Do("dan creates "+name, 201, post("/groups", `{"name":"`+name+`"}`, d.auth, key("rgap2-key-"+name))).Field("groupId")
		tok := s.Do("dan invites to "+name, 201, post("/groups/"+id+"/invites", fmt.Sprintf(`{"maxUses":%d}`, len(members)), d.auth, key("rgap2-key-"+name+"-i"))).Field("token")
		for i, p := range members {
			s.Advance(time.Second)
			s.Do(fmt.Sprintf("member %d joins %s", i+1, name), 200, post("/invites/accept", tokenBody(tok), p.auth, key(fmt.Sprintf("rgap2-key-%s-%d", name, i+1))))
		}
		return id
	}
	three := group("Three", e)
	four := group("Four", f, g)
	orphan := group("Orphan", c)
	orphanAlarm := s.Do("dan creates Orphan's alarm", 201, post("/alarms", groupAlarmIn(orphan, "Orphan"), d.auth, key("rgap2-key-0001"))).Field("definition.alarmId")
	lastSeen(s, c.id, s.Now().Add(-31*24*time.Hour))
	reauth(s, "dan signs in again", "dan", d)
	owners := func(label, group, want string) {
		s.t.Helper()
		s.state(label, `SELECT coalesce(string_agg(user_id::text, ',' ORDER BY user_id), '-') FROM memberships
			WHERE group_id = $1::uuid AND role = 'OWNER' AND removed_at IS NULL`, want, group)
	}
	// S1aTest.d1DeletionUsesChosenSuccessorsAndFallsBack: a malformed choice is refused and changes nothing; a member of
	// another group chosen for Three falls back to the rule (eve), the chosen one for Four is kept.
	s.Do("dan's deletion with a malformed group", 400, post("/account/deletion", `{"confirm":true,"successors":[{"groupId":"bad","userId":"`+g.id+`"}]}`,
		d.auth, key("rgap2-key-0003")))
	owners("Four after the malformed request", four, d.id)
	s.Do("dan deletes his account", 202, post("/account/deletion", `{"confirm":true,"successors":[{"groupId":"`+four+`","userId":"`+g.id+`"},`+
		`{"groupId":"`+three+`","userId":"`+f.id+`"}]}`, d.auth, key("rgap2-key-0002")))
	owners("Three's owner: the rule, not fay", three, e.id)
	owners("Four's owner: the chosen gus", four, g.id)
	s.Refuse("dan signs in on a new phone", 403, "ACCOUNT_DELETION_PENDING", post("/devices", deviceBody("dev:dan", "inst-dan-09", "ANDROID", "")))
	s.Switch()
	s.wantField("eve's group", s.Do("eve reads Three", 200, get("/groups/"+three, e.auth)), "group.ownerChange.reason", "AUTO_DELETED")
	s.assert("eve's group, no name", member(s.Do("eve reads Three again", 200, get("/groups/"+three, e.auth)), "group.ownerChange.fromDisplayName"), "")
	s.wantField("gus's group", s.Do("gus reads Four", 200, get("/groups/"+four, g.auth)), "group.ownerChange.reason", "TRANSFER")
	s.assert("gus's group, no name", member(s.Do("gus reads Four again", 200, get("/groups/"+four, g.auth)), "group.ownerChange.fromDisplayName"), "")
	s.assert("the orphan archived", member(s.Do("cat reads Orphan", 200, get("/groups/"+orphan, c.auth)), "group.archived"), "true")
	s.Do("cat reads Orphan's alarm", 200, get("/alarms/"+orphanAlarm, c.auth))
	s.state("the orphan's alarm tombstoned", `SELECT (deleted_at IS NOT NULL)::text FROM alarms WHERE id = $1::uuid`, "true", orphanAlarm)
	s.state("dan's former groups before the purge", `SELECT count(*)::text FROM groups WHERE previous_owner_id = $1::uuid`, "2", d.id)
	s.Drain("the deletion's pushes")
	s.RightsJobs("the deletion completes", "0/1")
	s.state("dan's former groups after the purge", `SELECT count(*)::text FROM groups WHERE previous_owner_id = $1::uuid`, "0", d.id)
	s.Do("eve reads Three after the purge", 200, get("/groups/"+three, e.auth))
	_ = f
}

// pairingGapsScenario is PairingTest's and WebPairingTest's steps no scenario sent: another account cannot approve a pairing
// once it is approved; a desktop or browser session can neither preview nor approve; a name the device-name rule refuses is
// dropped; IPv6 previews compare /64 networks; a browser signed in by QR needs the CSRF token for its writes, and the
// pairing is used once.
func pairingGapsScenario(s *S) {
	s.ForwardedFor(pcAddress)
	a := signUp(s, "alice", "Alice")
	e := signUp(s, "eve", "Eve")
	p := newPairing(s, "a PC", 1, false, pcBody("desktop-alice-0001", ""))
	// PairingTest.aQrAloneGivesNothing: the QR token is no poll secret.
	qrAuth := H("Authorization", "Pairing "+p.qr)
	s.Refuse("the QR token reads the status", 401, "PAIRING_UNAUTHORIZED", get(p.path(), qrAuth))
	s.Refuse("the QR token completes", 401, "PAIRING_UNAUTHORIZED", post(p.path()+"/complete", "", qrAuth))
	s.Refuse("the QR token cancels", 401, "PAIRING_UNAUTHORIZED", post(p.path()+"/cancel", "", qrAuth))
	s.Do("alice previews the PC", 200, post("/pairings/preview", qrBody(p.qr), a.auth))
	s.Do("alice approves the PC", 200, post("/pairings/approve", approveBody(p.qr, p.code, false), a.auth, key("pgap2-key-0001")))
	s.Refuse("eve approves the approved PC", 409, "PAIRING_IN_USE", post("/pairings/approve", approveBody(p.qr, p.code, false), e.auth, key("pgap2-key-0002")))
	s.wantField("the session's account", s.Do("the PC completes", 201, post(p.path()+"/complete", "", p.auth())), "session.userId", a.id)

	w := browser(s, "Firefox", "dev:alice")
	desk := s.Do("alice's desktop", 201, post("/devices", deviceBody("dev:alice", "pc-install-other", "DESKTOP", "")))
	dauth := bearer(desk.Field("session.sessionToken"))
	q := newPairing(s, "another PC", 2, false, pcBody("desktop-alice-0002", ""))
	s.Refuse("the browser previews", 403, "PAIRING_APPROVER_UNSUPPORTED", post("/pairings/preview", qrBody(q.qr), w.unsafe("pgap2-key-0003")...))
	s.Refuse("the browser approves", 403, "PAIRING_APPROVER_UNSUPPORTED", post("/pairings/approve", approveBody(q.qr, q.code, false), w.unsafe("pgap2-key-0004")...))
	s.Refuse("the desktop previews", 403, "PAIRING_APPROVER_UNSUPPORTED", post("/pairings/preview", qrBody(q.qr), dauth))
	s.Refuse("the desktop approves", 403, "PAIRING_APPROVER_UNSUPPORTED", post("/pairings/approve", approveBody(q.qr, q.code, false), dauth, key("pgap2-key-0005")))
	s.wantField("still pending", s.Do("the other PC's status", 200, get(q.path()+"?wait=0", q.auth())), "status", "PENDING")
	unnamed := newPairing(s, "a PC named with an RLO", 3, false, pcBody("desktop-alice-0003", `,"displayName":"a\u202Eb"`))
	s.assert("the dropped name", member(s.Do("alice previews the RLO PC", 200, post("/pairings/preview", qrBody(unnamed.qr), a.auth)), "displayName"), "")

	s.Switch()
	v6 := newPairing(s, "a PC in 2001:db8:aa:bb::/64", 4, false, pcBody("desktop-alice-0004", ""), H("X-Forwarded-For", "2001:db8:aa:bb::10"))
	s.assert("the same /64", member(s.Do("alice previews from the same /64", 200, post("/pairings/preview", qrBody(v6.qr), a.auth,
		H("X-Forwarded-For", "2001:db8:aa:bb:1234:5678:9abc:def0"))), "sameNetwork"), "true")
	other := newPairing(s, "a PC in 2001:db8:aa:cc::/64", 5, false, pcBody("desktop-alice-0005", ""), H("X-Forwarded-For", "2001:db8:aa:cc::10"))
	s.assert("another /64", member(s.Do("alice previews from another /64", 200, post("/pairings/preview", qrBody(other.qr), a.auth,
		H("X-Forwarded-For", "2001:db8:aa:bb::10"))), "sameNetwork"), "false")

	wp := newPairing(s, "a browser's pairing", 6, true, `{"deviceName":"Chrome (Windows)"}`, H("Origin", origin))
	s.Do("alice previews the browser", 200, post("/pairings/preview", qrBody(wp.qr), a.auth))
	s.Do("alice approves the browser", 200, post("/pairings/approve", approveBody(wp.qr, wp.code, true), a.auth, key("pgap2-key-0006")))
	done := s.Do("the browser completes", 201, post(wp.path()+"/complete", "", wp.auth(), H("Origin", origin)))
	qw := web{cookie: done.Cookie(cookieName), csrf: done.Field("csrfToken"), device: done.Field("deviceId")}
	s.Refuse("the QR browser's ringer without CSRF", 403, "CSRF_REQUIRED", put("/devices/"+qw.device+"/ringer", `{"enabled":true}`,
		cookie(qw.cookie), H("Origin", origin), key("pgap2-key-0007")))
	s.Do("the QR browser's ringer", 200, put("/devices/"+qw.device+"/ringer", `{"enabled":true}`, qw.unsafe("pgap2-key-0008")...))
	s.Refuse("the browser completes again", 410, "PAIRING_EXPIRED", post(wp.path()+"/complete", "", wp.auth(), H("Origin", origin)))
	s.Refuse("the used pairing's status", 410, "PAIRING_EXPIRED", get(wp.path()+"?wait=0", wp.auth()))
	s.state("the audits", `SELECT count(*)::text FROM audit_events WHERE action = 'PAIRING_PREVIEW' AND result = 'SAME_NETWORK'`, "4")
}

// pairingLimitGapsScenario is PairingTest's limits per network no scenario sent: a host rotating IPv6 addresses in its /64 is
// one requester (three open pairings), and the PC's calls without a session are counted per network before any read, unknown
// IDs too, for the status, the completion and the cancel alike, while another network is not affected.
func pairingLimitGapsScenario(s *S) {
	for i := 1; i <= 11; i++ {
		want := 201
		if i > 3 {
			want = 429
		}
		if want == 201 {
			draws, _, _ := pairingDraws(i)
			s.PairingDraws(draws...)
		}
		s.Do(fmt.Sprintf("a pairing from 2001:db8:7:7::%d", i), want, post("/pairings", pcBody(fmt.Sprintf("desktop-v6-%04d", i), ""),
			H("X-Forwarded-For", fmt.Sprintf("2001:db8:7:7::%x", i))))
	}
	s.Advance(11 * time.Minute)
	unknown := func(i int) string { return fmt.Sprintf("/pairings/00000000-0000-4000-8000-%012d", i) }
	pc := [][2]string{H("X-Forwarded-For", "203.0.113.99"), H("Authorization", "Pairing "+strings.Repeat("S", 43))}
	for i := 1; i <= 300; i++ {
		s.Do(fmt.Sprintf("an unknown pairing %d", i), 404, get(unknown(i), pc...))
	}
	s.Do("one more unknown pairing", 429, get(unknown(301), pc...))
	s.Do("an unknown completion", 429, post(unknown(302)+"/complete", "", pc...))
	s.Do("an unknown cancel", 429, post(unknown(303)+"/cancel", "", pc...))
	s.Do("an unknown pairing from another network", 404, get(unknown(304), H("X-Forwarded-For", "198.51.100.99"), pc[1]))
}

// housekeepingBrowsersScenario is RetentionTest.aBrowserGoesThirtyDaysAfterItsSignInEnded's cases no scenario sent: a
// browser signed out goes 30 days after its sign-out, one whose session a sign-out everywhere ended (its row not retired)
// 30 days after that, and one whose session lapsed and whose row a later sign-in retired 30 days after the lapse, not the
// retiring. The phones stay.
func housekeepingBrowsersScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	natives := count("the native devices", `SELECT count(*)::text FROM devices WHERE platform <> 'WEB'`)
	rows := func(name, device string) []check {
		return []check{
			count(name, `SELECT count(*)::text FROM devices WHERE id = $1`, device),
			count(name+"'s session", `SELECT count(*)::text FROM sessions WHERE device_id = $1`, device),
		}
	}
	s.Advance(time.Second)
	out := browser(s, "the signed-out browser", "dev:alice")
	sessionOf := func(label string, w web) {
		s.t.Helper()
		s.note(label, `SELECT id::text FROM sessions WHERE device_id = $1`, w.device)
	}
	sessionOf("the signed-out browser's session", out)
	s.Do("the browser signs out", 204, post("/sessions/revoke", `{"scope":"CURRENT"}`, out.unsafe("hkb-key-0001")...))
	s.state("its row retired", `SELECT (revoked_at IS NOT NULL)::text FROM devices WHERE id = $1`, "true", out.device)
	edge(s, "30 days after the sign-out", storedAt(s, "revoked_at", "FROM devices WHERE id = $1", out.device).Add(30*days),
		rows("the signed-out browser", out.device), []check{natives})

	s.Switch()
	phone2 := signIn(s, "alice's second phone", "alice", "inst-alice-02", "", 201)
	s.Advance(time.Second)
	every := browser(s, "the browser signed out everywhere", "dev:alice")
	sessionOf("the browser's session", every)
	s.Do("the second phone signs out everywhere", 204, post("/sessions/revoke", `{"scope":"ALL"}`, bearer(phone2.Field("session.sessionToken")), key("hkb-key-0002")))
	s.state("its row not retired", `SELECT (revoked_at IS NULL)::text FROM devices WHERE id = $1`, "true", every.device)
	edge(s, "30 days after the sign-out everywhere", storedAt(s, "revoked_at", "FROM sessions WHERE device_id = $1", every.device).Add(30*days),
		rows("the browser signed out everywhere", every.device), []check{natives})

	s.Switch()
	s.Advance(time.Second)
	old := browser(s, "the lapsing browser", "dev:alice")
	sessionOf("the lapsing browser's session", old)
	lapse := storedAt(s, "expires_at", "FROM sessions WHERE device_id = $1", old.device)
	s.Advance(20 * days)
	fresh := browser(s, "the fresh browser", "dev:alice")
	s.state("the lapsed row retired", `SELECT (revoked_at IS NOT NULL)::text FROM devices WHERE id = $1`, "true", old.device)
	edge(s, "30 days after the lapse", lapse.Add(30*days), rows("the lapsed browser", old.device),
		[]check{natives, count("the fresh browser", `SELECT count(*)::text FROM devices WHERE id = $1`, fresh.device)})
	_ = a
}

// planItem is one SchedulePlanResponse item as "title@plannedAt optedIn date scope".
func planItems(s *S, r Resp, label string) []string {
	s.t.Helper()
	var out struct {
		Items []struct {
			Title            string `json:"title"`
			PlannedAt        string `json:"plannedAt"`
			OptedIn          bool   `json:"optedIn"`
			DisplayLocalDate string `json:"displayLocalDate"`
			Scope            string `json:"scope"`
		} `json:"items"`
	}
	if !decodeInto(s, r, label, &out) {
		return nil
	}
	got := make([]string, len(out.Items))
	for i, it := range out.Items {
		got[i] = fmt.Sprintf("%s@%s %t %s %s", it.Title, it.PlannedAt, it.OptedIn, it.DisplayLocalDate, it.Scope)
	}
	return got
}

// planGapsScenario is S1bTest.g11PlanListsEveryReadableAlarmWithOwnOptIn's steps no scenario sent: every alarm the viewer
// can read with their own opt-in (a stranger's group alarm not among them), the dates in the viewer's zone or the asked one,
// a reversed window refused, a browser reading the same projection, a deleted alarm and a left group dropping out.
func planGapsScenario(s *S) {
	a := signUp(s, "ann", "Ann")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	s.Advance(time.Second)
	c := signUp(s, "cat", "Cat")
	s.Advance(time.Second)
	g := s.Do("ann creates Family", 201, post("/groups", `{"name":"Family","color":1}`, a.auth, key("plgap-key-0001"))).Field("groupId")
	t := s.Do("ann invites bob", 201, post("/groups/"+g+"/invites", `{"maxUses":1}`, a.auth, key("plgap-key-0002"))).Field("token")
	s.Do("bob joins", 200, post("/invites/accept", tokenBody(t), b.auth, key("plgap-key-0003")))
	at := func(minute string) string { return rule("07:"+minute, 127, "Asia/Seoul", "2026-12-22", "") }
	group := func(title, minute string) string {
		return fmt.Sprintf(`{"scope":"GROUP","groupId":%q,"title":%q,"schedule":%s}`, g, title, at(minute))
	}
	s.Do("ann creates Mine", 201, post("/alarms", personal("Mine", at("30")), a.auth, key("plgap-key-0004")))
	joined := s.Do("ann creates Joined", 201, post("/alarms", group("Joined", "31"), a.auth, key("plgap-key-0005"))).Field("definition.alarmId")
	skipped := s.Do("ann creates Skipped", 201, post("/alarms", group("Skipped", "32"), a.auth, key("plgap-key-0006"))).Field("definition.alarmId")
	optIn(s, "ann takes part in Joined", a, joined, false, "plgap-key-0007")
	optIn(s, "bob takes part in Skipped", b, skipped, false, "plgap-key-0008")
	theirs := s.Do("cat creates Theirs", 201, post("/groups", `{"name":"Theirs","color":4}`, c.auth, key("plgap-key-0009"))).Field("groupId")
	s.Do("cat creates Foreign", 201, post("/alarms", fmt.Sprintf(`{"scope":"GROUP","groupId":%q,"title":"Foreign","schedule":%s}`, theirs, at("30")),
		c.auth, key("plgap-key-0010")))
	// The alarms ring a minute apart: one instant's items are in alarm ID order, which random IDs would make the run's choice.
	const window = "/plan?from=2026-12-22T21:50:00Z&to=2026-12-25T21:50:00Z"
	type alarm struct {
		title, minute string
		opted         bool
		scope         string
	}
	want := func(local []string, alarms ...alarm) string {
		var out []string
		for i, day := range []string{"2026-12-22", "2026-12-23", "2026-12-24"} {
			for _, x := range alarms {
				out = append(out, fmt.Sprintf("%s@%sT22:%s:00Z %t %s %s", x.title, day, x.minute, x.opted, local[i], x.scope))
			}
		}
		return strings.Join(out, " | ")
	}
	plan := func(label string, auth ...[2]string) string {
		s.t.Helper()
		return strings.Join(planItems(s, s.Do(label, 200, get(window, auth...)), label), " | ")
	}
	seoul := []string{"2026-12-23", "2026-12-24", "2026-12-25"}
	utc := []string{"2026-12-22", "2026-12-23", "2026-12-24"}
	mine, ownJoined, ownSkipped := alarm{"Mine", "30", true, "PERSONAL"}, alarm{"Joined", "31", true, "GROUP"}, alarm{"Skipped", "32", false, "GROUP"}
	s.assert("ann's plan", plan("ann's plan", a.auth), want(seoul, mine, ownJoined, ownSkipped))
	s.assert("ann's plan in UTC", strings.Join(planItems(s, s.Do("ann's plan in UTC", 200, get(window+"&displayZoneId=UTC", a.auth)), "ann's plan in UTC"), " | "),
		want(utc, mine, ownJoined, ownSkipped))
	s.assert("bob's plan", plan("bob's plan", b.auth), want(seoul, alarm{"Joined", "31", false, "GROUP"}, alarm{"Skipped", "32", true, "GROUP"}))
	s.Refuse("a reversed window", 400, "PLAN_WINDOW_TOO_LARGE", get("/plan?from=2026-12-25T00:00:00Z&to=2026-12-24T00:00:00Z", a.auth))
	s.Switch()
	w := browser(s, "Ann's browser", "dev:ann")
	s.assert("the browser's plan", fmt.Sprint(len(planItems(s, s.Do("the browser's plan", 200, get(window, cookie(w.cookie))), "the browser's plan"))), "9")
	s.Do("ann deletes Skipped", 200, del("/alarms/"+skipped+"?baseRevision=1", a.auth, key("plgap-key-0011")))
	s.assert("ann's plan without Skipped", plan("ann's plan without Skipped", a.auth), want(seoul, mine, ownJoined))
	s.Do("bob leaves", 204, del("/groups/"+g+"/members/me", b.auth, key("plgap-key-0012")))
	s.assert("bob's plan after leaving", fmt.Sprint(len(planItems(s, s.Do("bob's plan after leaving", 200, get(window, b.auth)), "bob's plan after leaving"))), "0")
}

func sortStrings(l []string) {
	for i := 1; i < len(l); i++ {
		for j := i; j > 0 && l[j] < l[j-1]; j-- {
			l[j], l[j-1] = l[j-1], l[j]
		}
	}
}

// senders is a viewer's history as "title:actor" per item and effect ("-" for no name, "none" for no effects field), in
// the answer's order.
func senders(s *S, r Resp, label string) string {
	s.t.Helper()
	var out struct {
		Items []struct {
			Title   *string `json:"title"`
			Effects *[]struct {
				Type             string  `json:"type"`
				ActorDisplayName *string `json:"actorDisplayName"`
			} `json:"effects"`
		} `json:"items"`
	}
	if !decodeInto(s, r, label, &out) {
		return ""
	}
	var got []string
	for _, it := range out.Items {
		title := "-"
		if it.Title != nil {
			title = *it.Title
		}
		if it.Effects == nil {
			got = append(got, title+":none")
			continue
		}
		for _, e := range *it.Effects {
			actor := "-"
			if e.ActorDisplayName != nil {
				actor = *e.ActorDisplayName
			}
			got = append(got, title+":"+e.Type+"("+actor+")")
		}
	}
	sortStrings(got)
	return strings.Join(got, " ")
}

// historyGapsScenario is S1bTest.g13's and ActionFanOutTest.sharingFilters' steps no scenario sent: a sender is named while
// they share and are a member, not after their sharing goes off (then on again), not after they leave or delete their
// account, nor after the purge; a viewer without an applied command has no effects field and the data export names nobody;
// sharing off with a stale revision is accepted and hides the past again, on with a stale one is a conflict.
func historyGapsScenario(s *S) {
	fam, a, b, c, d := family(s)
	s.Advance(time.Second)
	first := s.Do("alice creates First", 201, post("/alarms", groupAlarmIn(fam, "First"), a.auth, key("hgap-key-0001"))).Field("definition.alarmId")
	second := s.Do("alice creates Second", 201, post("/alarms", groupAlarmIn(fam, "Second"), a.auth, key("hgap-key-0002"))).Field("definition.alarmId")
	optIn(s, "bob takes part in First", b, first, true, "hgap-key-0003")
	optIn(s, "dave takes part in Second", d, second, true, "hgap-key-0004")
	optIn(s, "carol takes part in First", c, first, true, "hgap-key-0005")
	optIn(s, "carol takes part in Second", c, second, true, "hgap-key-0006")
	optIn(s, "alice takes part in First for herself", a, first, false, "hgap-key-0007")
	s.Do("bob shares", 200, put("/groups/"+fam+"/members/me/sharing", `{"shareResponse":true,"baseShareRevision":"0"}`, b.auth, key("hgap-key-0008")))
	s.Do("dave shares", 200, put("/groups/"+fam+"/members/me/sharing", `{"shareResponse":true,"baseShareRevision":"0"}`, d.auth, key("hgap-key-0009")))
	at(s, "2026-12-22T22:30:30Z")
	s.Do("bob dismisses First for the group", 200, post("/occurrences/"+occ(s, first, "2026-12-22T22:30:00Z")+"/actions",
		action(aid(1), "DISMISS", cg, "0", domainNow(s), ""), b.auth, key("hgap-key-0010")))
	s.Do("dave dismisses Second for the group", 200, post("/occurrences/"+occ(s, second, "2026-12-22T22:30:00Z")+"/actions",
		action(aid(2), "DISMISS", cg, "0", domainNow(s), ""), d.auth, key("hgap-key-0011")))
	stops := 0
	for _, e := range pageOf(s, s.Do("carol's log", 200, get("/sync?cursor=0&limit=100", c.auth)), "carol's log").Events {
		if e.Type == "STOP_OCCURRENCE" {
			stops++
			s.Do(fmt.Sprintf("carol applies stop %d", stops), 200, post("/sync/acks", ackOf(e.EventID, "APPLIED", ""), c.auth))
		}
	}
	s.assert("carol's stops", fmt.Sprint(stops), "2")
	hist := func(label, want string) {
		s.t.Helper()
		s.assert(label, senders(s, s.Do(label, 200, get("/history/me", c.auth)), label), want)
	}
	hist("carol's history", "First:DISMISS(Bob) Second:DISMISS(Dave)")
	s.assert("alice's history", senders(s, s.Do("alice's history", 200, get("/history/me", a.auth)), "alice's history"), "First:none")
	reauth(s, "carol signs in again", "carol", c)
	data := s.Do("carol's data", 200, get("/account/data", c.auth))
	s.assert("names in carol's data", fmt.Sprint(strings.Contains(data.Body, `"actorDisplayName":"Bob"`), strings.Contains(data.Body, `"actorDisplayName":"Dave"`)), "false false")
	s.Switch()
	day := "/groups/" + fam + "/occurrences?date=2026-12-23"
	s.assert("bob in alice's day", fmt.Sprint(strings.Contains(s.Do("alice's day", 200, get(day, a.auth)).Body, b.id)), "true")
	s.Do("bob stops sharing", 200, put("/groups/"+fam+"/members/me/sharing", `{"shareResponse":false,"baseShareRevision":"1"}`, b.auth, key("hgap-key-0012")))
	hist("carol's history, bob not sharing", "First:DISMISS(-) Second:DISMISS(Dave)")
	s.Do("bob shares again", 200, put("/groups/"+fam+"/members/me/sharing", `{"shareResponse":true,"baseShareRevision":"2"}`, b.auth, key("hgap-key-0013")))
	hist("carol's history, bob sharing again", "First:DISMISS(Bob) Second:DISMISS(Dave)")
	s.Do("bob stops sharing on a stale revision", 200, put("/groups/"+fam+"/members/me/sharing", `{"shareResponse":false,"baseShareRevision":"0"}`, b.auth, key("hgap-key-0014")))
	s.assert("bob in alice's day after", fmt.Sprint(strings.Contains(s.Do("alice's day after bob stops", 200, get(day, a.auth)).Body, b.id)), "false")
	s.Do("bob shares on a stale revision", 409, put("/groups/"+fam+"/members/me/sharing", `{"shareResponse":true,"baseShareRevision":"0"}`, b.auth, key("hgap-key-0015")))
	s.Do("bob shares again for the leaving", 200, put("/groups/"+fam+"/members/me/sharing", `{"shareResponse":true,"baseShareRevision":"4"}`, b.auth, key("hgap-key-0016")))
	s.Do("bob leaves", 204, del("/groups/"+fam+"/members/me", b.auth, key("hgap-key-0017")))
	hist("carol's history, bob gone", "First:DISMISS(-) Second:DISMISS(Dave)")
	reauth(s, "dave signs in again", "dave", d)
	s.Do("dave deletes his account", 202, post("/account/deletion", `{"confirm":true}`, d.auth, key("hgap-key-0018")))
	hist("carol's history, dave deleting", "First:DISMISS(-) Second:DISMISS(-)")
	s.Drain("the deletion's pushes")
	s.RightsJobs("the deletion completes", "0/1")
	hist("carol's history after the purge", "First:DISMISS(-) Second:DISMISS(-)")
}

// opsReapplyOwnersScenario is S1bTest.g9bRestoreReapplicationKeepsTheReason and S1d5Test.aReappliedAccountDeletionSaysAccount
// Deleted on the command: an account deletion's journal (each device, each period with its choice, the account) and a
// journaled leave, exported, then a restore to before both; the reapply hands each group over again — the chosen successor
// still a member is a TRANSFER, one who has left since is the rule's AUTO_DELETED, the leave the rule's AUTO_LEFT with the
// leaver's name — and every session of the deleted account ends saying ACCOUNT_DELETED.
func opsReapplyOwnersScenario(s *S) {
	names := []string{"ann", "bob", "cat", "dan", "eve", "fay", "gus"}
	p := map[string]person{}
	for _, n := range names {
		p[n] = signUp(s, n, strings.ToUpper(n[:1])+n[1:])
		s.Advance(time.Second)
	}
	// The tablet's address holds a SESSION_REVOKED the scenario never drains, so the housekeeping that exports the journal
	// does not purge the account yet (Rights.kt processDeletions: the grace).
	tablet := signIn(s, "ann's tablet", "ann", "inst-ann-02", `,"pushToken":"push-token-ann-000002"`, 201)
	tabAuth := bearer(tablet.Field("session.sessionToken"))
	group := func(owner, name string, members ...string) string {
		s.t.Helper()
		id := s.Do(owner+" creates "+name, 201, post("/groups", `{"name":"`+name+`","color":1}`, p[owner].auth, key("opso-key-"+name))).Field("groupId")
		tok := s.Do(owner+" invites to "+name, 201, post("/groups/"+id+"/invites", fmt.Sprintf(`{"maxUses":%d}`, len(members)), p[owner].auth,
			key("opso-key-"+name+"-i"))).Field("token")
		for _, m := range members {
			s.Advance(time.Minute)
			s.Do(m+" joins "+name, 200, post("/invites/accept", tokenBody(tok), p[m].auth, key("opso-key-"+name+"-"+m)))
		}
		return id
	}
	g1 := group("ann", "One", "bob", "cat")
	g2 := group("ann", "Two", "eve", "dan")
	g3 := group("fay", "Three", "gus")
	s.Advance(time.Second)
	s.Do("fay leaves Three", 204, del("/groups/"+g3+"/members/me", p["fay"].auth, key("opso-key-0001")))
	reauth(s, "ann signs in again", "ann", p["ann"])
	s.Do("ann deletes her account", 202, post("/account/deletion", `{"confirm":true,"successors":[{"groupId":"`+g1+`","userId":"`+p["cat"].id+
		`"},{"groupId":"`+g2+`","userId":"`+p["dan"].id+`"}]}`, p["ann"].auth, key("opso-key-0002")))
	s.Housekeeping("the export")
	var kinds []string
	for _, line := range strings.Split(journalLines(s, "revocations-2026-12-22.jsonl"), ", ") {
		if f := strings.Fields(line); len(f) == 3 {
			kinds = append(kinds, f[1])
		}
	}
	// The leave, then the deletion: each device before the account, each period with it (Rights.kt requestDeletion).
	s.assert("the exported kinds", strings.Join(kinds, " "),
		"MEMBERSHIP_ENDED DEVICE_REVOKED DEVICE_REVOKED MEMBERSHIP_ENDED MEMBERSHIP_ENDED ACCOUNT_DELETED")

	// The restore: before both departures, both of ann's sessions alive, and dan out of Two meanwhile.
	ann, now := p["ann"].id, s.Now()
	s.Exec(`DELETE FROM revocation_journal`)
	s.Exec(`UPDATE users SET deletion_status = 'ACTIVE', deletion_requested_at = NULL, account_epoch = account_epoch - 1 WHERE id = $1::uuid`, ann)
	s.Exec(`UPDATE sessions SET revoked_at = NULL, revoked_reason = NULL WHERE user_id = $1::uuid`, ann)
	s.Exec(`UPDATE devices SET revoked_at = NULL, session_epoch = session_epoch - 1 WHERE user_id = $1::uuid`, ann)
	for _, x := range []struct{ group, owner string }{{g1, ann}, {g2, ann}, {g3, p["fay"].id}} {
		s.Exec(`UPDATE memberships SET role = 'MEMBER' WHERE group_id = $1::uuid AND role = 'OWNER'`, x.group)
		s.Exec(`UPDATE memberships SET role = 'OWNER', removed_at = NULL, membership_epoch = membership_epoch - 1 WHERE group_id = $1::uuid AND user_id = $2::uuid`,
			x.group, x.owner)
		s.Exec(`UPDATE groups SET owner_changed_at = NULL, owner_change_reason = NULL, previous_owner_id = NULL WHERE id = $1::uuid`, x.group)
	}
	s.Exec(`UPDATE memberships SET removed_at = $3, membership_epoch = membership_epoch + 1 WHERE group_id = $1::uuid AND user_id = $2::uuid`, g2, p["dan"].id, now)
	s.Do("ann's tablet after the restore", 200, get("/devices", tabAuth))
	s.assert("Three before the reapply", member(s.Do("gus reads Three", 200, get("/groups/"+g3, p["gus"].auth)), "group.ownerChange"), "")
	s.Switch()

	s.Command("reapply the journal", `{"result":{"applied":6,"entries":6}}`, "reapply-revocations", "{journal}")
	change := func(label, who, g string) string {
		s.t.Helper()
		r := s.Do(label, 200, get("/groups/"+g, p[who].auth))
		return r.Field("group.ownerChange.reason") + " " + member(r, "group.ownerChange.fromDisplayName")
	}
	s.assert("One: the chosen successor", change("cat reads One", "cat", g1), "TRANSFER ")
	s.assert("Two: the rule after the choice left", change("eve reads Two", "eve", g2), "AUTO_DELETED ")
	s.assert("Three: the journaled leave", change("gus reads Three after the reapply", "gus", g3), `AUTO_LEFT "Fay"`)
	for _, x := range []struct {
		label string
		auth  [2]string
	}{{"ann's tablet after the reapply", tabAuth}, {"ann's phone after the reapply", p["ann"].auth}} {
		s.wantField(x.label, s.Refuse(x.label, 401, "SESSION_REVOKED", get("/devices", x.auth)), "reason", "ACCOUNT_DELETED")
	}
	s.Command("reapply it again", `{"result":{"applied":0,"entries":6}}`, "reapply-revocations", "{journal}")
}

// hasAddress is whether the device row still holds a push address.
func hasAddress(s *S, label, device, want string) {
	s.t.Helper()
	s.state(label, `SELECT (push_token_hash IS NOT NULL)::text FROM devices WHERE id = $1::uuid`, want, device)
}

// pushAddressGapsScenario is S1d5Test's address steps no scenario sent: an ended session's address carries only its
// SESSION_REVOKED — the device's other messages are dropped at send time — and goes once that push is given up; the next
// account on the installation takes the address over, so the old row routes nothing to it; a re-login keeps its address
// whatever the old revocation push comes to (given up, retried out, sent), for a new address and the same one again, and
// without a re-login the address goes.
func pushAddressGapsScenario(s *S) {
	own := signUp(s, "own", "Own")
	s.Advance(time.Second)
	ann := signUp(s, "ann", "Ann")
	tab := signIn(s, "ann's tablet", "ann", "inst-ann-02", `,"alarmEnabled":true,"pushToken":"push-token-ann-000002"`, 201)
	g := s.Do("own creates Family", 201, post("/groups", `{"name":"Family","color":2}`, own.auth, key("addr-key-0001"))).Field("groupId")
	t := s.Do("own invites ann", 201, post("/groups/"+g+"/invites", `{"maxUses":1}`, own.auth, key("addr-key-0002"))).Field("token")
	s.Do("ann joins", 200, post("/invites/accept", tokenBody(t), ann.auth, key("addr-key-0003")))
	s.Drain("the pushes before")
	s.Do("own creates Before", 201, post("/alarms", groupAlarmIn(g, "Before"), own.auth, key("addr-key-0004")))
	s.Do("the tablet signs out everywhere", 204, post("/sessions/revoke", `{"scope":"ALL"}`, bearer(tab.Field("session.sessionToken")), key("addr-key-0005")))
	hasAddress(s, "the tablet's address", tab.Field("device.deviceId"), "false")
	hasAddress(s, "the phone's address", ann.device, "true")
	s.Do("own creates After", 201, post("/alarms", groupAlarmIn(g, "After"), own.auth, key("addr-key-0006")))
	s.PushResults(map[string][]string{"push-token-ann-000001": {"TERMINAL:INVALID_ARGUMENT"}})
	var toPhone []string
	for _, line := range strings.Split(pushTargets(s, s.Drain("the ended session's pushes")), ", ") {
		if strings.HasSuffix(line, " push-token-ann-000001") {
			toPhone = append(toPhone, strings.Fields(line)[0])
		}
	}
	s.assert("the pushes to the phone's address", strings.Join(toPhone, " "), "SESSION_REVOKED")
	// One row at a time (S.Drain): the row after the given-up revocation finds the address gone (NO_TOKEN, Worker.kt prepare's
	// first check); a batch prepares it while the address is there (NO_ACTIVE_SESSION). Either way nothing else is sent.
	dropped := s.Stored(`SELECT count(*) FILTER (WHERE o.error_code IN ('SESSION_STALE', 'NO_ACTIVE_SESSION', 'NO_TOKEN') AND o.status = 'dead') || '/' || count(*)
		FROM delivery_outbox o JOIN sync_events e ON e.event_id = o.event_id WHERE o.device_id = $1::uuid AND e.type <> 'SESSION_REVOKED'`, ann.device)
	if f := strings.Split(dropped, "/"); f[0] != f[1] || f[1] == "0" {
		s.t.Errorf("%s/%s the phone's other messages: %s dropped, want all of some", s.mode, s.current().name, dropped)
	}
	hasAddress(s, "the phone's address once given up", ann.device, "false")

	s.Switch()
	cat := signUp(s, "cat", "Cat")
	ctab := signIn(s, "cat's tablet", "cat", "inst-cat-02", "", 201)
	s.Do("cat's tablet removes the phone", 204, del("/devices/"+cat.device, bearer(ctab.Field("session.sessionToken")), key("addr-key-0007")))
	hasAddress(s, "the removed phone's address", cat.device, "true")
	s.Do("enroll Bea", 200, post("/account/enroll", enrollBody("dev:bea", "Bea", "")))
	s.Do("bea signs in on cat's installation", 201, post("/devices", deviceBody("dev:bea", "inst-cat-01", "ANDROID",
		`,"alarmEnabled":true,"pushToken":"push-token-cat-000001"`)))
	hasAddress(s, "the old row's address", cat.device, "false")
	for _, line := range strings.Split(pushTargets(s, s.Drain("after the next account")), ", ") {
		if line == "SESSION_REVOKED push-token-cat-000001" {
			s.t.Errorf("%s/%s the old row's revocation went to the next account's address", s.mode, s.current().name)
		}
	}

	dan := signUp(s, "dan", "Dan")
	revoked := 0
	signOutEverywhere := func(label string) {
		s.t.Helper()
		t := signIn(s, label+": the tablet", "dan", "inst-dan-02", "", 201)
		s.Do(label+": the tablet signs out everywhere", 204, post("/sessions/revoke", `{"scope":"ALL"}`, bearer(t.Field("session.sessionToken")),
			key("addr-key-"+strings.ReplaceAll(label, " ", "-"))))
	}
	count := func(pushes []string) {
		for _, line := range strings.Split(pushTargets(s, pushes), ", ") {
			if strings.HasPrefix(line, "SESSION_REVOKED ") {
				revoked++
			}
		}
	}
	for _, outcome := range []string{"TERMINAL:INVALID_ARGUMENT", "RETRY:UNAVAILABLE", "SENT"} {
		address := "push-token-dan-" + strings.ToLower(strings.SplitN(outcome, ":", 2)[0])
		for i := 1; i <= 2; i++ { // a new address, then the same one again
			label := fmt.Sprintf("%s %d", outcome, i)
			signOutEverywhere(label)
			s.Do(label+": the phone signs in again", 201, post("/devices", deviceBody("dev:dan", "inst-dan-01", "ANDROID",
				`,"alarmEnabled":true,"pushToken":"`+address+`"`)))
			script := []string{outcome}
			if strings.HasPrefix(outcome, "RETRY") {
				script = []string{outcome, outcome, outcome, outcome, outcome, outcome, outcome, outcome}
			}
			s.PushResults(map[string][]string{address: script})
			before := revoked
			count(s.Drain(label + ": the drain"))
			if strings.HasPrefix(outcome, "RETRY") {
				for j := 1; j <= 10; j++ { // the retries run out (each wait at most 10 minutes)
					s.Advance(11 * time.Minute)
					count(s.Drain(fmt.Sprintf("%s: retry %d", label, j)))
				}
			}
			if revoked <= before {
				s.t.Errorf("%s/%s %s: the old revocation push was not tried", s.mode, s.current().name, label)
			}
			hasAddress(s, label+": the phone's address", dan.device, "true")
		}
	}
	signOutEverywhere("without a re-login")
	s.Drain("without a re-login: the drain")
	hasAddress(s, "the phone's address without a re-login", dan.device, "false")
}

// stopOf is the ring plan's remoteStopped for the occurrence as "TYPE[@until]", "none" without one.
func stopOf(s *S, r Resp, label, occurrence string) string {
	s.t.Helper()
	var out struct {
		Items []struct {
			OccurrenceID  string `json:"occurrenceId"`
			RemoteStopped *struct {
				Type  string  `json:"type"`
				Until *string `json:"until"`
			} `json:"remoteStopped"`
		} `json:"items"`
	}
	if !decodeInto(s, r, label, &out) {
		return ""
	}
	for _, it := range out.Items {
		if it.OccurrenceID != occurrence {
			continue
		}
		if it.RemoteStopped == nil {
			return "none"
		}
		if it.RemoteStopped.Until != nil {
			return it.RemoteStopped.Type + "@" + *it.RemoteStopped.Until
		}
		return it.RemoteStopped.Type
	}
	return "<absent>"
}

// ringPlanStopsScenario is S1cTest.ringPlanUserIdAndRemoteStopped's steps no scenario sent: an applied group dismiss whose
// consent is withdrawn no longer stops the browser, so the still pending snooze does; withdrawing the snooze consent leaves
// nothing; consenting again brings neither back; a fresh group dismiss (another actor's) stops it until its command is 120
// seconds old.
func ringPlanStopsScenario(s *S) {
	fam, a, b, c, _ := family(s)
	s.Advance(time.Second)
	gid := s.Do("alice creates Family's alarm", 201, post("/alarms", groupAlarmIn(fam, "Family"), a.auth, key("stops-key-0001"))).Field("definition.alarmId")
	// Only bob and carol take part: each fan-out has one target (several are in user ID order, the run's choice).
	for i, x := range []person{b, c} {
		optIn(s, fmt.Sprintf("member %d takes part", i+1), x, gid, true, fmt.Sprintf("stops-key-%04d", 2+i))
	}
	w := browser(s, "Bob's Firefox", "dev:bob")
	s.Do("bob's browser rings", 200, put("/devices/"+w.device+"/ringer", `{"enabled":true}`, w.unsafe("stops-key-0005")...))
	o := occ(s, gid, "2026-12-22T22:30:00Z")
	stop := func(label string) string {
		s.t.Helper()
		return stopOf(s, s.Do(label, 200, get("/ring-plan", cookie(w.cookie))), label, o)
	}
	path := "/occurrences/" + o + "/actions"
	at(s, "2026-12-22T22:30:30Z")
	s.Do("bob's phone rings", 200, post("/sync/acks", executionReport(o, gid, "1", "2026-12-22T22:30:00Z", "RINGING", 1,
		`,"ringingCycleId":"cycle-bob-1","startedAt":"2026-12-22T22:30:00Z"`), b.auth))
	s.assert("before any action", stop("the ring plan before any action"), "none")
	snoozeAt := s.Now()
	fanTargeted(s, s.Do("carol snoozes the group", 200, post(path, action(aid(1), "SNOOZE", cg, "0", domainNow(s), domainAt(snoozeAt.Add(5*time.Minute))),
		c.auth, key("stops-key-0006"))), "carol's snooze", 1)
	snoozed := "SNOOZE@" + domainAt(snoozeAt.Add(5*time.Minute))
	s.assert("the group snooze", stop("the ring plan after the snooze"), snoozed)
	s.Advance(5 * time.Second)
	s.Do("carol dismisses the group", 200, post(path, action(aid(2), "DISMISS", cg, "1", domainNow(s), ""), c.auth, key("stops-key-0007")))
	s.assert("the group dismiss", stop("the ring plan after the dismiss"), "DISMISS")
	for _, e := range pageOf(s, s.Do("bob's log", 200, get("/sync?cursor=0&limit=100", b.auth)), "bob's log").Events {
		if e.Type == "STOP_OCCURRENCE" {
			s.Do("bob's phone applies the stop", 200, post("/sync/acks", ackOf(e.EventID, "APPLIED", ""), b.auth))
			break
		}
	}
	s.state("the applied dismiss", `SELECT string_agg(status, ',') FROM remote_effects WHERE target_user_id = $1::uuid AND type = 'DISMISS'`, "APPLIED", b.id)
	s.Switch()
	s.Do("bob withdraws dismiss consent", 200, post("/alarms/"+gid+"/consents/revoke", `{"type":"DISMISS"}`, b.auth, key("stops-key-0008")))
	s.assert("after the dismiss consent", stop("the ring plan after the dismiss consent"), snoozed)
	s.Do("bob withdraws snooze consent", 200, post("/alarms/"+gid+"/consents/revoke", `{"type":"SNOOZE"}`, b.auth, key("stops-key-0009")))
	s.assert("after the snooze consent", stop("the ring plan after the snooze consent"), "none")
	optIn(s, "bob consents again", b, gid, true, "stops-key-0010")
	s.assert("after consenting again", stop("the ring plan after consenting again"), "none")
	// A fresh group dismiss from someone else (carol's own state is dismissed already; with her consent off it reaches bob only).
	s.Do("carol withdraws her consents", 200, post("/alarms/"+gid+"/consents/revoke", `{"type":"BOTH"}`, c.auth, key("stops-key-0012")))
	optIn(s, "alice takes part", a, gid, true, "stops-key-0013")
	s.Do("alice dismisses the group", 200, post(path, action(aid(3), "DISMISS", cg, "0", domainNow(s), ""), a.auth, key("stops-key-0011")))
	s.assert("the fresh dismiss", stop("the ring plan after the fresh dismiss"), "DISMISS")
	s.Advance(119 * time.Second)
	s.assert("the dismiss at 119 seconds", stop("the ring plan at 119 seconds"), "DISMISS")
	s.Advance(time.Second)
	s.assert("the dismiss at 120 seconds", stop("the ring plan at 120 seconds"), "none")
}

// opsSyncGenerationReadsScenario is S1d6Test.cursorsFromBeforeARestoreAreToldToTakeASnapshot on the command: after a restore
// (the log set back) and a new generation, every cursor from before — past the restored point, at it or 0 — is 410
// SERVER_RESTORED, for the stream too; the snapshot's cursor is the generation's base, a write after it is read from there,
// and the browser's ring plan cursor is in the generation.
func opsSyncGenerationReadsScenario(s *S) {
	a := signUp(s, "ann", "Ann")
	w := browser(s, "Ann's Firefox", "dev:ann")
	s.Do("ann's browser rings", 200, put("/devices/"+w.device+"/ringer", `{"enabled":true}`, w.unsafe("gen-key-0001")...))
	s.Do("ann creates One", 201, post("/alarms", personal("One", rule("07:30", 127, "Asia/Seoul", "2026-12-22", "")), a.auth, key("gen-key-0002")))
	restorePoint := pageOf(s, s.Do("ann's log at the restore point", 200, get("/sync?cursor=0&limit=100", a.auth)), "the restore point").NextCursor
	s.Do("ann creates Two", 201, post("/alarms", personal("Two", rule("07:31", 127, "Asia/Seoul", "2026-12-22", "")), a.auth, key("gen-key-0003")))
	s.Do("ann creates Three", 201, post("/alarms", personal("Three", rule("07:32", 127, "Asia/Seoul", "2026-12-22", "")), a.auth, key("gen-key-0004")))
	reached := pageOf(s, s.Do("ann's log reached", 200, get("/sync?cursor="+restorePoint+"&limit=100", a.auth)), "reached").NextCursor
	s.Exec(`DELETE FROM delivery_outbox WHERE user_id = $1::uuid AND event_seq > $2::bigint`, a.id, restorePoint)
	s.Exec(`DELETE FROM sync_events WHERE user_id = $1::uuid AND event_seq > $2::bigint`, a.id, restorePoint)
	s.Exec(`UPDATE users SET event_seq = $2::bigint WHERE id = $1::uuid`, a.id, restorePoint)
	s.assert("the bug the generation fixes", fmt.Sprint(len(pageOf(s, s.Do("ann reads on after the restore", 200, get("/sync?cursor="+reached, a.auth)),
		"after the restore").Events)), "0")
	if err := os.MkdirAll(s.journal, 0o755); err != nil {
		s.t.Fatal(err)
	}
	s.Switch()
	s.Command("start a generation", `{"result":{"generation":1,"recorded-before":0}}`, "start-sync-generation", "{journal}", "--after-restore")
	for _, c := range []struct{ label, cursor string }{{"past the restore point", reached}, {"at the restore point", restorePoint}, {"from 0", "0"}} {
		s.wantField("sync "+c.label, s.Refuse("sync "+c.label, 410, "FULL_SYNC_REQUIRED", get("/sync?cursor="+c.cursor, a.auth)), "reason", "SERVER_RESTORED")
	}
	s.wantField("events past the restore point", s.Refuse("events past the restore point", 410, "FULL_SYNC_REQUIRED", get("/events?cursor="+reached, a.auth)),
		"reason", "SERVER_RESTORED")
	snapshot := s.Do("ann's snapshot", 200, get("/sync/snapshot", a.auth)).Field("cursor")
	s.assert("the snapshot's cursor", snapshot, "1099511627776")
	s.Do("ann creates After", 201, post("/alarms", personal("After", rule("07:33", 127, "Asia/Seoul", "2026-12-22", "")), a.auth, key("gen-key-0005")))
	page := pageOf(s, s.Do("ann reads on from the snapshot", 200, get("/sync?cursor="+snapshot, a.auth)), "from the snapshot")
	if len(page.Events) == 0 || len(page.NextCursor) < len(snapshot) || (len(page.NextCursor) == len(snapshot) && page.NextCursor <= snapshot) {
		s.t.Errorf("%s/%s from the snapshot: %d events, next %s", s.mode, s.current().name, len(page.Events), page.NextCursor)
	}
	rp := s.Do("the browser's ring plan", 200, get("/ring-plan", cookie(w.cookie))).Field("cursor")
	if len(rp) < len(snapshot) || (len(rp) == len(snapshot) && rp < snapshot) {
		s.t.Errorf("%s/%s the browser's ring plan cursor %s, want at least %s", s.mode, s.current().name, rp, snapshot)
	}
}
