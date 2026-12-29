//go:build parity

package parity

import (
	"encoding/json"
	"fmt"
	"sort"
	"strings"
	"time"
)

// g7Part2More is G7 stage 2's other gap scenarios (parity/coverage.md): pairing, refresh, rights, groups and plans.
var g7Part2More = []scenario{
	{name: "pairing-again", cross: true, run: pairingAgainScenario},
	{name: "refresh-bound", cross: true, run: refreshBoundScenario},
	{name: "pairing-web-sessions", cross: true, run: pairingWebSessionsScenario},
	{name: "rights-export-failed", cross: true, run: rightsExportFailedScenario},
	{name: "latest-writer", cross: true, run: latestWriterScenario},
	{name: "invite-preview", cross: true, run: invitePreviewScenario},
}

var g7p2pRefusals = map[string]string{
	"the first pairing's session":                "UNAUTHENTICATED",
	"approve the phone's installation":           "PLATFORM_MISMATCH",
	"approve the phone's installation, no alarm": "PLATFORM_MISMATCH",
	"complete the refused pairing":               "PAIRING_NOT_APPROVED",
	"firefox after the QR sign-in":               "SESSION_REVOKED",
	"alice downloads the failed export":          "EXPORT_FAILED",
	"alice edits on the old revision":            "REVISION_CONFLICT",
	"bob's 31st preview":                         "RATE_LIMITED",
}

func init() {
	for label, code := range g7p2pRefusals {
		if old, ok := g7Refusals[label]; ok && old != code {
			panic(fmt.Sprintf("refusal %q has the codes %s and %s", label, old, code))
		}
		g7Refusals[label] = code
	}
}

// pairingAgainScenario (PairingTest theSamePcPairedAgainIsTheSameDevice): the same PC installation paired twice is the
// same device in a new session epoch, with the second approval's alarm choice, and the first session ends; an
// installation the account has on another platform is refused at the approval, with or without alarms, so no approval
// stands that the completion would refuse.
func pairingAgainScenario(s *S) {
	s.ForwardedFor(pcAddress)
	a := signUp(s, "alice", "Alice")
	pairPC := func(label string, n int, alarm bool, k string) Resp {
		s.t.Helper()
		p := newPairing(s, label, n, false, pcBody("pc-install-0001", `,"displayName":"alice-desktop"`))
		s.Do(label+": preview", 200, post("/pairings/preview", qrBody(p.qr), a.auth))
		s.Do(label+": approve", 200, post("/pairings/approve", approveBody(p.qr, p.code, alarm), a.auth, key(k)))
		return s.Do(label+": complete", 201, post(p.path()+"/complete", "", p.auth()))
	}
	first := pairPC("the first pairing", 1, true, "again-key-0001")
	s.Switch()
	s.Advance(time.Second)
	second := pairPC("the second pairing", 2, false, "again-key-0002")
	s.assert("the same device", second.Field("device.deviceId"), first.Field("device.deviceId"))
	s.assert("the epochs", member(first, "session.sessionEpoch")+" "+member(second, "session.sessionEpoch"), `"1" "2"`)
	s.assert("the second approval's choice", member(second, "device.alarmEnabled"), "false")
	s.state("the PC's alarms", `SELECT alarm_enabled::text FROM devices WHERE id = $1::uuid`, "false", second.Field("device.deviceId"))
	s.expectCode("the first pairing's session", 401, get("/devices", bearer(first.Field("session.sessionToken"))))

	q := newPairing(s, "a pairing for the phone's installation", 3, false, pcBody("inst-alice-01", ""))
	s.Do("preview the phone's installation", 200, post("/pairings/preview", qrBody(q.qr), a.auth))
	s.expectCode("approve the phone's installation", 409, post("/pairings/approve", approveBody(q.qr, q.code, true), a.auth, key("again-key-0003")))
	s.expectCode("approve the phone's installation, no alarm", 409, post("/pairings/approve", approveBody(q.qr, q.code, false), a.auth, key("again-key-0004")))
	s.expectCode("complete the refused pairing", 409, post(q.path()+"/complete", "", q.auth()))
}

// refreshBoundScenario (PairingTest aRefreshReplayIsBoundToItsSession): two desktops refresh under one Idempotency-Key;
// the second rotates its own session (no replay of the first's answer); each replay is its own answer; the first's new
// token with that key is a fresh rotation.
func refreshBoundScenario(s *S) {
	signUp(s, "alice", "Alice")
	desktop := func(label, installation string) (string, string) {
		s.t.Helper()
		s.Advance(time.Second)
		r := s.Do(label, 201, post("/devices", deviceBody("dev:alice", installation, "DESKTOP", `,"alarmEnabled":true`)))
		return r.Field("session.sessionToken"), r.Field("device.deviceId")
	}
	ta, _ := desktop("desktop a", "pc-install-000a")
	tb, db := desktop("desktop b", "pc-install-000b")
	s.Switch()
	s.Advance(time.Second)
	ga := s.Do("desktop a refreshes", 200, post("/sessions/refresh", "", bearer(ta), key("bound-key-0001")))
	rb := s.Do("desktop b refreshes under a's key", 200, post("/sessions/refresh", "", bearer(tb), key("bound-key-0001")))
	s.assert("b rotates, no replay", rb.Header.Get("Idempotency-Replayed"), "")
	s.assert("b's device", rb.Field("deviceId"), db)
	s.assert("b's token is its own", fmt.Sprint(rb.Field("sessionToken") != ga.Field("sessionToken")), "true")
	s.assert("b's replay", s.Do("desktop b again", 200, post("/sessions/refresh", "", bearer(tb), key("bound-key-0001"))).Field("sessionToken"), rb.Field("sessionToken"))
	s.assert("a's replay", s.Do("desktop a again", 200, post("/sessions/refresh", "", bearer(ta), key("bound-key-0001"))).Field("sessionToken"), ga.Field("sessionToken"))
	again := s.Do("a's new token under the past key", 200, post("/sessions/refresh", "", bearer(ga.Field("sessionToken")), key("bound-key-0001")))
	s.assert("a fresh rotation", again.Header.Get("Idempotency-Replayed"), "")
	s.assert("a's newest token", fmt.Sprint(again.Field("sessionToken") != ga.Field("sessionToken")), "true")
}

// pairingWebSessionsScenario (WebPairingTest aQrSignInKeepsThePlansWebSignIns, theAlarmDeviceLimitDoesNotApply): a QR
// sign-in on FREE replaces the account's browser like a password-free sign-in does, and tells so; the alarm-device limit
// is no reason to refuse a browser.
func pairingWebSessionsScenario(s *S) {
	s.ForwardedFor(pcAddress)
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	firefox := browser(s, "Firefox (Linux)", "dev:alice")
	s.Switch()
	s.Advance(time.Second)
	p := newPairing(s, "a browser's pairing", 1, true, `{"deviceName":"Chrome (Windows)"}`, H("Origin", origin))
	s.Do("alice previews it", 200, post("/pairings/preview", qrBody(p.qr), a.auth))
	s.Do("alice approves it", 200, post("/pairings/approve", approveBody(p.qr, p.code, false), a.auth, key("qrweb-key-0001")))
	done := s.Do("the browser completes", 201, post(p.path()+"/complete", "", p.auth(), H("Origin", origin)))
	s.assert("the QR sign-in replaced", member(done, "replacedWebSessions")+" "+fmt.Sprint(strings.Contains(member(done, "replaced"), `"deviceName":"Firefox (Linux)"`)), "1 true")
	s.wantField("firefox after the QR sign-in", s.expectCode("firefox after the QR sign-in", 401, get("/devices", cookie(firefox.cookie))),
		"reason", "REPLACED_BY_NEW_WEB_SESSION")

	signIn(s, "alice's second phone", "alice", "inst-alice-02", `,"alarmEnabled":true`, 201)
	signIn(s, "alice's third phone", "alice", "inst-alice-03", `,"alarmEnabled":true`, 201)
	s.Advance(time.Second)
	q := newPairing(s, "another browser's pairing", 2, true, `{"deviceName":"Edge"}`, H("Origin", origin))
	s.Do("alice previews the other", 200, post("/pairings/preview", qrBody(q.qr), a.auth))
	s.Do("alice approves it with alarms on three phones", 200, post("/pairings/approve", approveBody(q.qr, q.code, true), a.auth, key("qrweb-key-0002")))
	jar := s.Do("the other browser completes", 201, post(q.path()+"/complete", "", q.auth(), H("Origin", origin))).Cookie(cookieName)
	list := s.Do("the other browser's devices", 200, get("/devices", cookie(jar)))
	var l struct {
		Devices []struct {
			Platform string `json:"platform"`
			Current  bool   `json:"current"`
		} `json:"devices"`
	}
	if decodeInto(s, list, "the other browser's devices", &l) {
		current := ""
		for _, d := range l.Devices {
			if d.Current {
				current += d.Platform
			}
		}
		s.assert("the current device", current, "WEB")
	}
}

// rightsExportFailedScenario (S1aTest g6ExportDownloadWindowIsFifteenMinutes, its last part): a failed export job is
// answered as failed, not as still being made.
func rightsExportFailedScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	reauth(s, "alice signs in again", "alice", a)
	job := s.Do("alice exports", 202, post("/account/export", "", a.auth, key("failed-key-0001"))).Field("jobId")
	s.Exec(`UPDATE export_jobs SET status = 'FAILED' WHERE id = $1::uuid`, job)
	s.Switch()
	s.expectCode("alice downloads the failed export", 422, get("/account/export/"+job, a.auth))
	jobOf(s, s.Do("alice's failed export status", 200, get("/account/export/"+job+"/status", a.auth)), "the failed status", "FAILED []")
}

// editorOf is the latest writer GET /alarms/{id} names, "<none>" when it names none, and whether it says when.
func editorOf(s *S, label string, p person, alarm string) string {
	s.t.Helper()
	r := s.Do(label, 200, get("/alarms/"+alarm, p.auth))
	name := r.Field("definition.updatedByDisplayName")
	if name == "" {
		name = "<none>"
	}
	return fmt.Sprintf("%s %t", name, r.Field("definition.updatedAt") != "")
}

// listedEditor is the latest writer of alarm in an answer listing alarms (GET /alarms, GET /sync/snapshot).
func listedEditor(s *S, r Resp, label, alarm string) string {
	s.t.Helper()
	var out struct {
		Alarms []struct {
			Definition struct {
				AlarmID string  `json:"alarmId"`
				By      *string `json:"updatedByDisplayName"`
			} `json:"definition"`
		} `json:"alarms"`
	}
	if !decodeInto(s, r, label, &out) {
		return ""
	}
	for _, x := range out.Alarms {
		if x.Definition.AlarmID == alarm {
			if x.Definition.By == nil {
				return "<none>"
			}
			return *x.Definition.By
		}
	}
	return "<absent>"
}

// latestWriterScenario (S1bTest d5LatestWriterIsNamedInLiveViewsOnly): the live views (an alarm, the list, a 409's latest
// alarm, the snapshot) name who made the latest revision, by the name they have now; the durable log never does; a writer
// who left the group or deleted the account is not named, only when; a personal alarm names its owner, and a delete is a
// write too.
func latestWriterScenario(s *S) {
	fam, a, b, c, _ := family(s)
	s.Do("alice makes bob an admin", 200, patch("/groups/"+fam+"/members/"+b.id, `{"role":"ADMIN"}`, a.auth, key("writer-key-0001")))
	s.Advance(time.Second)
	first := s.Do("alice creates Family", 201, post("/alarms", groupAlarmIn(fam, "Family"), a.auth, key("writer-key-0002"))).Field("definition.alarmId")
	s.assert("the creator", editorOf(s, "Family as made", a, first), "Alice true")
	s.Advance(time.Second)
	edited := s.Do("carol edits Family", 200, patch("/alarms/"+first, alarmEdit("Edited", daily, "1"), c.auth, key("writer-key-0004")))
	s.wantField("carol's edit", edited, "definition.updatedByDisplayName", "Carol")
	s.Switch()
	s.assert("the editor", editorOf(s, "Family after carol's edit", a, first), "Carol true")
	s.assert("the list's editor", listedEditor(s, s.Do("alice lists the alarms", 200, get("/alarms", a.auth)), "the list", first), "Carol")
	conflict := s.expectCode("alice edits on the old revision", 409, patch("/alarms/"+first, alarmEdit("Mine", daily, "1"), a.auth, key("writer-key-0005")))
	s.wantField("the conflict's latest alarm", conflict, "latestAlarm.definition.updatedByDisplayName", "Carol")
	s.assert("the snapshot's editor", listedEditor(s, s.Do("alice's snapshot", 200, get("/sync/snapshot", a.auth)), "the snapshot", first), "Carol")
	s.state("names in the log", `SELECT (count(*) > 0) || ' ' || count(*) FILTER (WHERE payload LIKE '%updatedByDisplayName%' OR payload LIKE '%Carol%')
		FROM sync_events WHERE type = 'ALARM_UPSERT'`, "true 0")
	s.Advance(time.Second)
	s.Do("carol renames herself", 200, patch("/account/profile", `{"displayName":"Caroline","baseRevision":"1"}`, c.auth, key("writer-key-0006")))
	s.assert("the renamed editor", editorOf(s, "Family after the rename", a, first), "Caroline true")
	s.Do("carol leaves Family", 204, del("/groups/"+fam+"/members/me", c.auth, key("writer-key-0007")))
	s.assert("a former member", editorOf(s, "Family after carol left", a, first), "<none> true")
	// Second comes after the lists: they are in alarm ID order, random from run to run.
	second := s.Do("alice creates Second", 201, post("/alarms", groupAlarmIn(fam, "Second"), a.auth, key("writer-key-0003"))).Field("definition.alarmId")
	s.Advance(time.Second)
	s.Do("bob edits Second", 200, patch("/alarms/"+second, alarmEdit("By bob", daily, "1"), b.auth, key("writer-key-0008")))
	s.assert("bob as the editor", editorOf(s, "Second after bob's edit", a, second), "Bob true")
	reauth(s, "bob signs in again", "bob", b)
	s.Do("bob deletes his account", 202, post("/account/deletion", `{"confirm":true}`, b.auth, key("writer-key-0009")))
	s.assert("a deleted account", editorOf(s, "Second after bob's deletion", a, second), "<none> true")
	mine := s.Do("alice creates Mine", 201, post("/alarms", personal("Mine", daily), a.auth, key("writer-key-0010"))).Field("definition.alarmId")
	s.assert("a personal alarm's editor", editorOf(s, "Mine", a, mine), "Alice true")
	s.Advance(time.Second)
	s.wantField("the delete's writer", s.Do("alice deletes Family", 200, del("/alarms/"+first+"?baseRevision=2", a.auth, key("writer-key-0011"))),
		"definition.updatedByDisplayName", "Alice")
}

// previewOf is POST /invites/preview of token by p (no Idempotency-Key: a read).
func previewOf(s *S, label string, want int, p person, token string) Resp {
	s.t.Helper()
	return s.expectCode(label, want, post("/invites/preview", tokenBody(token), p.auth))
}

// invitePreviewScenario (S1d8Test thePreviewCountsTheGroupsLiveAlarmsOnly, theOrbIsTheStoredColourOrTheGroupIdsWithoutTheId,
// theBodySaysNothingAboutTheAlarmsOrTheGroupsId, successfulPreviewsAreLimitedPerAccountAndInvite): the preview counts the
// group's live alarms only (zero, not absent, when none); its orb is the stored colour, and a colour set later wins; the
// body has its seven keys and nothing about the alarms or the group's ID; 30 previews of one link by one account an
// hour, then 429 with one pseudonymised audit row; another link, another person and joining are not counted against it.
func invitePreviewScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	s.Advance(time.Second)
	c := signUp(s, "carol", "Carol")
	s.Advance(time.Second)
	fam := s.Do("alice creates Family", 201, post("/groups", `{"name":"Family","color":1}`, a.auth, key("preview-key-0001"))).Field("groupId")
	t := s.Do("alice invites to Family", 201, post("/groups/"+fam+"/invites", `{"maxUses":5}`, a.auth, key("preview-key-0002"))).Field("token")
	count := func(label string) string { return member(previewOf(s, label, 200, b, t), "alarmCount") }
	s.assert("no alarms", count("bob previews Family without alarms"), "0")
	s.Advance(time.Second)
	kept := s.Do("alice creates Kept", 201, post("/alarms", groupAlarmIn(fam, "Kept"), a.auth, key("preview-key-0003"))).Field("definition.alarmId")
	gone := s.Do("alice creates Gone", 201, post("/alarms", groupAlarmIn(fam, "Gone"), a.auth, key("preview-key-0004"))).Field("definition.alarmId")
	s.Do("alice creates her own", 201, post("/alarms", personal("Alice's own", daily), a.auth, key("preview-key-0005")))
	s.assert("two alarms", count("bob previews Family with two"), "2")
	s.Do("alice deletes Gone", 200, del("/alarms/"+gone+"?baseRevision=1", a.auth, key("preview-key-0006")))
	s.assert("one alarm", count("bob previews Family after the delete"), "1")
	other := s.Do("alice creates Other", 201, post("/groups", `{"name":"Other","color":4}`, a.auth, key("preview-key-0007"))).Field("groupId")
	s.Do("alice creates Other's alarm", 201, post("/alarms", groupAlarmIn(other, "Other's"), a.auth, key("preview-key-0008")))
	s.assert("another group's alarm", count("bob previews Family beside Other"), "1")

	ot := s.Do("alice invites to Other", 201, post("/groups/"+other+"/invites", `{"maxUses":1}`, a.auth, key("preview-key-0009"))).Field("token")
	s.assert("the stored colour", member(previewOf(s, "bob previews Other", 200, b, ot), "orb"), "4")
	// A group made without a colour: its orb comes from its random ID, which no two runs share, so it is not previewed
	// here (the rule is TestOrbIndexMatchesTheContractExamples's, on ui-contract's examples, as Kotlin's own test).
	plain := s.Do("alice creates Plain", 201, post("/groups", `{"name":"Plain"}`, a.auth, key("preview-key-0010"))).Field("groupId")
	pt := s.Do("alice invites to Plain", 201, post("/groups/"+plain+"/invites", `{"maxUses":1}`, a.auth, key("preview-key-0014"))).Field("token")
	s.Do("alice colours Plain", 200, patch("/groups/"+plain, `{"name":"Plain","baseRevision":"1","color":2}`, a.auth, key("preview-key-0015")))
	s.assert("a colour set later", member(previewOf(s, "bob previews the coloured Plain", 200, b, pt), "orb"), "2")
	body := previewOf(s, "bob previews Family's body", 200, b, t)
	var keys map[string]json.RawMessage
	if decodeInto(s, body, "the preview's keys", &keys) {
		var names []string
		for k := range keys {
			names = append(names, k)
		}
		sort.Strings(names)
		s.assert("the preview's keys", strings.Join(names, " "), "alarmCount alreadyMember expiresAt groupName inviterDisplayName memberCount orb")
	}
	for _, leak := range []string{"Kept", "07:30", "weekdays", "Asia/Seoul", fam, kept, t} {
		if strings.Contains(body.Body, leak) {
			s.t.Errorf("%s/%s the preview holds %q: %s", s.mode, s.current().name, leak, body.Body)
		}
	}

	s.Switch()
	limited := s.Do("alice invites again", 201, post("/groups/"+fam+"/invites", `{"maxUses":5}`, a.auth, key("preview-key-0011"))).Field("token")
	another := s.Do("alice invites once more", 201, post("/groups/"+fam+"/invites", `{"maxUses":5}`, a.auth, key("preview-key-0012"))).Field("token")
	for i := 1; i <= 30; i++ {
		previewOf(s, fmt.Sprintf("bob's preview %d", i), 200, b, limited)
	}
	limitedRows := `SELECT count(*) || ' ' || coalesce(string_agg(coalesce(target_type, '') || ' ' || result, ','), '') FROM audit_events WHERE action = 'RATE_LIMITED'`
	s.state("no audit row for a success", limitedRows, "0 ")
	previewOf(s, "bob's 31st preview", 429, b, limited)
	previewOf(s, "bob previews another link", 200, b, another)
	previewOf(s, "carol previews the same link", 200, c, limited)
	s.Do("bob joins", 200, post("/invites/accept", tokenBody(limited), b.auth, key("preview-key-0013")))
	s.state("one audit row", limitedRows, "1 route RATE_LIMITED")
	s.state("no secret in the row", `SELECT count(*)::text FROM audit_events WHERE action = 'RATE_LIMITED'
		AND (coalesce(target_ref, '') LIKE '%'||$1||'%' OR coalesce(target_ref, '') LIKE '%'||$2||'%' OR coalesce(target_ref, '') LIKE '%Kept%')`, "0", limited, fam)
	s.Advance(time.Hour + time.Minute)
	previewOf(s, "bob previews an hour later", 200, b, limited)
}
