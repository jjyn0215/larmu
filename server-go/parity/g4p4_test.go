//go:build parity

package parity

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
	"testing"
	"time"
)

// G4 part 4 (docs/server-go-plan.md 3.3): the web contract goldens. webContractScenario is the frozen server's
// WebContractTest (server/src/test/.../WebContractTest.kt) step for step over the routes the Go server has, on both servers:
// the run's comparison is the check that the Kotlin and the Go goldens are the same answers (3.2 normalization), and the Go
// run writes its answers as <Schema>[.<case>].json under PARITY_WEB_CONTRACT_DIR for `pnpm -C web test:contract`
// (LARMU_WEB_CONTRACT_DIR), under the names WebContractTest uses.
//
// Where the scenario differs from WebContractTest:
//   - The plan limits: WebContractTest runs FREE with two web sessions and one ringer. The parity servers have the
//     production table (FREE: one browser, one ringer; PAID: three and three), so ann is PAID (by the database, no route
//     changes a plan) until the second ringer is refused on FREE, and a fourth browser replaces the oldest.
//   - The dates: the harness clock starts 2026-12-22T00:00Z, the alarms ring daily at 07:30 in Seoul (22:30Z).
//   - The alarm IDs: lists, plans and ring plans go by alarm ID, so ann has one random alarm ID (Wake up). The personal
//     alarm the web creates (AlarmDto.personal) is cat's; ann's personal alarm is the imported one (fixed ID), imported
//     before the lists, and her web snooze is on it.
//   - Housekeeping: WebContractTest runs a whole Housekeeping.runOnce between the export's statuses; here it is the rights
//     part of a pass (S.RightsJobs: completeExports, then processDeletions), the part the steps read.
//   - The steps on routes the Go server does not have yet are left out (contractNotYet, with the stage that brings them).
var g4Part4 = []scenario{{name: "web-contract", run: webContractScenario}}

// contractGoldens are WebContractTest's goldens in its order (ApiStatus is written last, by the test itself).
var contractGoldens = []string{
	"WebSessionResponse", "CsrfResponse", "ProfileDto", "ProfileDto.preferences", "DeviceList",
	"PairingCreated", "PairingStatus", "PairingStatus.approved", "WebSessionResponse.pairing", "ApiError.pairingExpired",
	"GroupDto", "InviteCreated", "InvitePreview", "ApiError.enrollmentRequired", "ProfileDto.enroll", "ProfileDto.olderAccount",
	"InvitePreview.web", "GroupDto.accepted", "GroupList", "GroupDetail", "InviteList", "SuccessionPreview",
	"ApiError.archiveNotAllowed", "ApiError.groupNotEmpty", "AlarmDto", "AlarmDto.personal", "ApiError.accountMismatch",
	"ApiError", "AlarmList", "AlarmDto.participation", "AlarmDeviceList", "AlarmPlanProjection", "SchedulePlanResponse",
	"TodayResponse", "AlarmDto.imported", "ApiError.ringerNotEnabled", "DeviceDto.ringer", "ActionResponse", "RingPlanResponse",
	"WebSessionResponse.replaced", "ApiError.sessionRevoked", "ApiError.ringerLimit", "DeviceList.ringer",
	"GroupOccurrencesPage", "HistoryPage", "SyncPage", "ApiError.webAck", "SharingDto", "ParticipationDto",
	"ParticipationDto.optOut", "ApiError.webGrant", "DeviceDto.renamed", "ApiError.resyncWeb", "DeviceDto", "ApiError.resyncOff",
	"ApiError.reauthRequired", "ReauthResponse", "AccountData", "JobAccepted", "JobStatus", "JobStatus.pending",
	"JobStatus.ready", "JobAccepted.deletion", "JobStatus.deletion", "ApiStatus",
}

// contractNotYet are the goldens the Go server cannot write yet, with why: each goes when its route comes (remove it then;
// the run fails while a golden is both written and listed, or neither).
var contractNotYet = map[string]string{
	"ApiStatus": "not a server answer: the shared ApiStatus.of table the Kotlin test writes from shared code",
}

// contractDir is where the Go run writes the goldens; empty: nowhere.
func contractDir(s *S) string {
	if s.mode != "G" {
		return ""
	}
	return os.Getenv("PARITY_WEB_CONTRACT_DIR")
}

// golden keeps r's body as the web contract golden name (the Go run only).
func (s *S) golden(name string, r Resp) Resp {
	s.t.Helper()
	if slices.Contains(s.goldens, name) {
		s.t.Fatalf("golden %s written twice", name)
	}
	s.goldens = append(s.goldens, name)
	if dir := contractDir(s); dir != "" {
		if err := os.WriteFile(filepath.Join(dir, name+".json"), []byte(r.Body), 0o644); err != nil {
			s.t.Fatal(err)
		}
	}
	return r
}

// finishContract checks the goldens written against WebContractTest's and writes the manifest: the file list, the time,
// the server and the schemas without a golden yet with why (the web check accepts exactly those missing).
func finishContract(s *S) {
	s.t.Helper()
	for _, name := range contractGoldens {
		_, notYet := contractNotYet[name]
		if written := slices.Contains(s.goldens, name); written == notYet {
			s.t.Errorf("golden %s: written %v, listed as not yet %v", name, written, notYet)
		}
	}
	for _, name := range s.goldens {
		if !slices.Contains(contractGoldens, name) {
			s.t.Errorf("golden %s is not one of WebContractTest's", name)
		}
	}
	for name := range contractNotYet {
		if !slices.Contains(contractGoldens, name) {
			s.t.Errorf("not-yet golden %s is not one of WebContractTest's", name)
		}
	}
	dir := contractDir(s)
	if dir == "" {
		return
	}
	schema := func(name string) string { return strings.SplitN(name, ".", 2)[0] }
	written := map[string]bool{}
	for _, name := range s.goldens {
		written[schema(name)] = true
	}
	pending := map[string]string{}
	for _, name := range contractGoldens {
		if why, ok := contractNotYet[name]; ok && !written[schema(name)] {
			if _, seen := pending[schema(name)]; !seen {
				pending[schema(name)] = why
			}
		}
	}
	files := make([]string, 0, len(s.goldens))
	for _, name := range s.goldens {
		files = append(files, name+".json")
	}
	slices.Sort(files)
	b, err := json.Marshal(map[string]any{"generatedAtMs": time.Now().UnixMilli(), "files": files, "server": "go", "pending": pending})
	if err != nil {
		s.t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(dir, "manifest.json"), b, 0o644); err != nil {
		s.t.Fatal(err)
	}
}

// signInWeb is POST /sessions/web from a browser (deviceName as given, none when empty).
func signInWeb(s *S, label, subject, deviceName string, want int) (web, Resp) {
	s.t.Helper()
	body := fmt.Sprintf(`{"idToken":%q}`, subject)
	if deviceName != "" {
		body = fmt.Sprintf(`{"idToken":%q,"deviceName":%q}`, subject, deviceName)
	}
	r := s.Do(label, want, post("/sessions/web", body, H("Origin", origin)))
	return web{cookie: r.Cookie(cookieName), csrf: r.Field("csrfToken"), device: r.Field("deviceId")}, r
}

// noKey is a browser's unsafe request without an Idempotency-Key (the routes that take none).
func (w web) noKey() [][2]string {
	return [][2]string{cookie(w.cookie), H("X-CSRF-Token", w.csrf), H("Origin", origin)}
}

func webContractScenario(s *S) {
	if dir := contractDir(s); dir != "" {
		if err := os.RemoveAll(dir); err != nil {
			s.t.Fatal(err)
		}
		if err := os.MkdirAll(dir, 0o755); err != nil {
			s.t.Fatal(err)
		}
	}
	refuse := func(label string, status int, code string, r Req) Resp {
		s.t.Helper()
		return s.Refuse(label, status, code, r)
	}
	n := 0
	k := func() [2]string { n++; return key(fmt.Sprintf("contract-key-%04d", n)) }
	wk := func(w web) [][2]string { n++; return w.unsafe(fmt.Sprintf("contract-key-%04d", n)) }

	ann := signUp(s, "ann", "Ann")
	bob := signUp(s, "bob", "Bob")
	// PAID keeps three browsers and three ringers (WebContractTest: FREE with two sessions); no G4 route changes a plan.
	s.Exec(`UPDATE users SET plan = 'PAID' WHERE auth_subject = 'ann'`)
	if got := s.Stored(`SELECT plan FROM users WHERE auth_subject = 'ann'`); got != "PAID" {
		s.t.Fatalf("ann's plan %s", got)
	}
	first, r := signInWeb(s, "first browser", "dev:ann", "Firefox · 회사", 201)
	s.golden("WebSessionResponse", r)
	s.Advance(time.Second)
	w, _ := signInWeb(s, "second browser", "dev:ann", "Chrome · Windows", 201)
	s.golden("CsrfResponse", s.Do("csrf", 200, get("/sessions/csrf", cookie(w.cookie))))
	profile := s.golden("ProfileDto", s.Do("profile", 200, get("/account/profile", cookie(w.cookie))))
	s.golden("ProfileDto.preferences", s.Do("preferences", 200, patch("/account/preferences",
		fmt.Sprintf(`{"hourCycle":"H12","baseRevision":%q}`, profile.Field("profileRevision")), wk(w)...)))
	s.golden("DeviceList", s.Do("devices", 200, get("/devices", cookie(w.cookie))))
	// web-qr: a browser signs in by QR (bob's phone approves); the completion answers as POST /sessions/web (cookie). The
	// code is scripted (g6_test.go pairingDraws), so both servers write the same golden.
	// The pairing rows keep the client's address references: sent as Caddy sends them (S.ForwardedFor).
	s.ForwardedFor(pcAddress)
	draws, _, _ := pairingDraws(1)
	s.PairingDraws(draws...)
	pr := s.golden("PairingCreated", s.Do("a browser's pairing", 201, post("/pairings/web", `{"deviceName":"Edge (Windows)"}`, H("Origin", origin))))
	qr, pairingAuth := pr.Field("qrToken"), H("Authorization", "Pairing "+pr.Field("pollSecret"))
	pairingPath := "/pairings/" + pr.Field("pairingId")
	s.golden("PairingStatus", s.Do("the pairing's status", 200, get(pairingPath+"?wait=0", pairingAuth)))
	s.Do("bob previews the pairing", 200, post("/pairings/preview", qrBody(qr), bob.auth))
	s.Do("bob approves the pairing", 200, post("/pairings/approve", approveBody(qr, pr.Field("code"), false), bob.auth, k()))
	s.golden("PairingStatus.approved", s.Do("the approved status", 200, get(pairingPath+"?wait=0&seen=SCANNED", pairingAuth)))
	s.golden("WebSessionResponse.pairing", s.Do("the browser completes", 201, post(pairingPath+"/complete", "", H("Origin", origin), pairingAuth)))
	s.golden("ApiError.pairingExpired", refuse("the browser completes again", 410, "PAIRING_EXPIRED",
		post(pairingPath+"/complete", "", H("Origin", origin), pairingAuth)))
	s.ForwardedFor("")

	// Groups and invites, as the web manages them.
	g := s.golden("GroupDto", s.Do("create Family", 201, post("/groups", `{"name":"Family","color":2}`, wk(w)...))).Field("groupId")
	token := s.golden("InviteCreated", s.Do("invite", 201, post("/groups/"+g+"/invites", `{"ttlHours":24,"maxUses":3}`, wk(w)...))).Field("token")
	s.golden("InvitePreview", s.Do("bob previews", 200, post("/invites/preview", tokenBody(token), bob.auth)))
	s.Do("bob joins", 200, post("/invites/accept", tokenBody(token), bob.auth, k()))
	// A second apart, so the succession preview has one answer (the earlier, more active member).
	s.Advance(time.Second)
	// Web sign-up and invite acceptance: no account yet → 403, enroll (no session, no CSRF), sign in, then the invite.
	s.golden("ApiError.enrollmentRequired", refuse("cat signs in before enrolling", 403, "ENROLLMENT_REQUIRED",
		post("/sessions/web", `{"idToken":"dev:cat"}`, H("Origin", origin))))
	s.golden("ProfileDto.enroll", s.Do("cat enrolls", 200, post("/account/enroll", enrollBody("dev:cat", "Cat", `,"hourCycle":"H23"`),
		H("Origin", origin))))
	// An account made with the earlier 16+ self-confirmation keeps its age fields.
	older := s.golden("ProfileDto.olderAccount", s.Do("dot enrolls with the age fields", 200, post("/account/enroll",
		enrollBody("dev:dot", "Dot", `,"hourCycle":"H23","age16Confirmed":true,"agePolicyVersion":"2026-10"`), H("Origin", origin))))
	if !strings.Contains(older.Body, "age16ConfirmedAt") {
		s.t.Errorf("%s/%s older account without age16ConfirmedAt: %s", s.mode, s.current().name, older.Body)
	}
	cat, _ := signInWeb(s, "cat's browser", "dev:cat", "", 201)
	s.golden("InvitePreview.web", s.Do("cat previews", 200, post("/invites/preview", tokenBody(token), cat.noKey()...)))
	s.golden("GroupDto.accepted", s.Do("cat joins", 200, post("/invites/accept", tokenBody(token), wk(cat)...)))
	s.golden("GroupList", s.Do("groups", 200, get("/groups", cookie(w.cookie))))
	detail := s.golden("GroupDetail", s.Do("group", 200, get("/groups/"+g, cookie(w.cookie))))
	s.golden("InviteList", s.Do("invites", 200, get("/groups/"+g+"/invites", cookie(w.cookie))))
	s.golden("SuccessionPreview", s.Do("succession preview", 200, get("/groups/"+g+"/succession-preview", cookie(w.cookie))))
	// An Owner whose group someone can take over neither closes (archives) nor deletes it; alone, it goes.
	s.golden("ApiError.archiveNotAllowed", refuse("archive Family", 422, "ARCHIVE_NOT_ALLOWED", del("/groups/"+g+"/members/me?archive=true", wk(w)...)))
	s.golden("ApiError.groupNotEmpty", refuse("delete Family", 422, "GROUP_NOT_EMPTY", del("/groups/"+g, wk(w)...)))
	solo := s.Do("create Solo", 201, post("/groups", `{"name":"Solo","color":1}`, wk(w)...)).Field("groupId")
	s.Do("delete Solo", 204, del("/groups/"+solo, wk(w)...))

	// Alarms: a group alarm both take part in (consent is granted on the phone) and a personal one. Lists, plans and ring
	// plans are in alarm-ID order, so ann has one random alarm ID only: the personal alarm the web creates is cat's, and
	// ann's own is the one her phone imports under a fixed ID, before the lists (WebContractTest imports it after them).
	a := s.golden("AlarmDto", s.Do("create Wake up", 201, post("/alarms", groupAlarmIn(g, "Wake up"), wk(w)...))).Field("definition.alarmId")
	s.golden("AlarmDto.personal", s.Do("cat creates Mine", 201, post("/alarms", personal("Mine", daily), wk(cat)...)))
	// A phone's sign-in imported a local alarm whose schedule reaches back before the import (ringableFrom).
	mine := importedIDs(s, s.Do("ann imports", 200, post("/imports", importBody(importID, importItem(lowID(1), "Local", "1",
		"2026-12-01T00:00:00Z", daily, "")), ann.auth, k())))[0]
	for _, p := range []struct {
		name string
		who  person
	}{{"ann", ann}, {"bob", bob}} {
		base := baseOf(s.Do(p.name+" reads Wake up", 200, get("/alarms/"+a, p.who.auth)))
		s.Do(p.name+" takes part", 200, put("/alarms/"+a+"/participation", participation(true, 5, cg, cg, true, true, base,
			`,"consentConfirmed":true`), p.who.auth, k()))
	}
	// A write naming another account than the cookie's (실행 취소 after another tab signed in as someone else).
	s.golden("ApiError.accountMismatch", refuse("create as bob", 409, "ACCOUNT_MISMATCH", post("/alarms", personal("Back", daily),
		append(wk(w), H("X-Expected-User", bob.id))...)))
	// A stale edit: the 409 carries the latest alarm.
	s.golden("ApiError", s.Do("stale edit", 409, patch("/alarms/"+a, alarmEdit("Late", daily, "0"), wk(w)...)))
	s.golden("AlarmList", s.Do("alarms", 200, get("/alarms", cookie(w.cookie))))
	s.golden("AlarmDto.participation", s.Do("Wake up", 200, get("/alarms/"+a, cookie(w.cookie))))
	s.golden("AlarmDeviceList", s.Do("Wake up's devices", 200, get("/alarms/"+a+"/devices", cookie(w.cookie))))
	s.golden("AlarmPlanProjection", s.Do("Wake up's plan", 200, get("/alarms/"+a+"/plan", cookie(w.cookie))))
	s.golden("SchedulePlanResponse", s.Do("plan", 200, get("/plan", cookie(w.cookie))))
	s.golden("TodayResponse", s.Do("today", 200, get("/today", cookie(w.cookie))))
	if r := s.golden("AlarmDto.imported", s.Do("Local", 200, get("/alarms/"+mine, cookie(w.cookie)))); !strings.Contains(r.Body, "ringableFrom") {
		s.t.Errorf("%s/%s imported alarm without ringableFrom: %s", s.mode, s.current().name, r.Body)
	}

	// The ring plan is for a browser registered to ring, registered before 07:30.
	s.golden("ApiError.ringerNotEnabled", refuse("ring plan before ringing", 403, "RINGER_NOT_ENABLED", get("/ring-plan", cookie(w.cookie))))
	s.golden("DeviceDto.ringer", s.Do("ringer on", 200, put("/devices/"+w.device+"/ringer", `{"enabled":true}`, wk(w)...)))
	// Ringing: Bob's group dismiss on Ann (remoteStopped), Ann's own web snooze on her personal alarm, Local (ownState).
	at(s, "2026-12-22T22:30:30Z")
	o := occ(s, a, "2026-12-22T22:30:00Z")
	s.Do("ann's phone rings", 200, post("/sync/acks", ringingReport(o, a, "2026-12-22T22:30:00Z", 1, "cycle-ann-1"), ann.auth))
	s.Do("bob dismisses for the group", 200, post("/occurrences/"+o+"/actions", action(aid(1), "DISMISS", cg, "0", "2026-12-22T22:30:30Z", ""),
		bob.auth, k()))
	s.golden("ActionResponse", s.Do("web snooze", 200, post("/occurrences/"+occ(s, mine, "2026-12-22T22:30:00Z")+"/actions",
		action(aid(2), "SNOOZE", self, "0", "2026-12-22T22:30:30Z", "2026-12-22T22:35:30Z"), wk(w)...)))
	if plan := s.golden("RingPlanResponse", s.Do("ring plan", 200, get("/ring-plan", cookie(w.cookie)))); !strings.Contains(plan.Body, "remoteStopped") ||
		!strings.Contains(plan.Body, "snoozeUntil") {
		s.t.Errorf("%s/%s ring plan without remoteStopped and snoozeUntil: %s", s.mode, s.current().name, plan.Body)
	}
	// A fourth browser replaces the oldest, which learns why (PAID keeps three); the new browser is told what it signed out.
	s.Advance(time.Second)
	signInWeb(s, "third browser", "dev:ann", "Safari", 201)
	s.Advance(time.Second)
	other, r := signInWeb(s, "fourth browser", "dev:ann", "", 201)
	if !strings.Contains(s.golden("WebSessionResponse.replaced", r).Body, `"replaced":[{"deviceName":"Firefox · 회사"`) {
		s.t.Errorf("%s/%s replaced: %s", s.mode, s.current().name, r.Body)
	}
	s.golden("ApiError.sessionRevoked", refuse("the first browser after it", 401, "SESSION_REVOKED", get("/devices", cookie(first.cookie))))
	// FREE lets one browser ring: the second ringer is refused with the one ringing now.
	s.Exec(`UPDATE users SET plan = 'FREE' WHERE auth_subject = 'ann'`)
	s.golden("ApiError.ringerLimit", refuse("a second ringer", 422, "RINGER_LIMIT_EXCEEDED", put("/devices/"+other.device+"/ringer",
		`{"enabled":true}`, wk(other)...)))
	s.golden("DeviceList.ringer", s.Do("devices from the fourth browser", 200, get("/devices", cookie(other.cookie))))
	s.golden("GroupOccurrencesPage", s.Do("Family's day", 200, get("/groups/"+g+"/occurrences", cookie(w.cookie))))
	s.golden("HistoryPage", s.Do("history", 200, get("/history/me", cookie(w.cookie))))
	s.golden("SyncPage", s.Do("sync", 200, get("/sync?cursor=0&limit=100", cookie(w.cookie))))
	s.golden("ApiError.webAck", refuse("web ack", 403, "WEB_ACTION_NOT_SUPPORTED", post("/sync/acks", `{"acks":[]}`, w.noKey()...)))

	// What the web may turn off: sharing, a remote consent, a phone's receiving.
	s.golden("SharingDto", s.Do("stop sharing", 200, put("/groups/"+g+"/members/me/sharing",
		fmt.Sprintf(`{"shareResponse":false,"baseShareRevision":%q}`, detail.Field("group.shareRevision")), wk(w)...)))
	revoked := s.golden("ParticipationDto", s.Do("revoke the snooze consent", 200, post("/alarms/"+a+"/consents/revoke", `{"type":"SNOOZE"}`, wk(w)...)))
	var minutes struct {
		SnoozeMinutes int `json:"snoozeMinutes"`
	}
	if err := json.Unmarshal([]byte(revoked.Body), &minutes); err != nil {
		s.t.Fatalf("%s: %v", revoked.Body, err)
	}
	part := func(optedIn, dismiss bool, base string) string {
		return participation(optedIn, minutes.SnoozeMinutes, self, self, dismiss, false, base, "")
	}
	left := s.golden("ParticipationDto.optOut", s.Do("leave Wake up", 200, put("/alarms/"+a+"/participation", part(false, false, revoked.Field("revision")), wk(w)...)))
	if !strings.Contains(left.Body, `"optedIn":false`) || !strings.Contains(left.Body, `"allowRemoteDismiss":false`) {
		s.t.Errorf("%s/%s opt-out: %s", s.mode, s.current().name, left.Body)
	}
	s.golden("ApiError.webGrant", refuse("grant from the web", 403, "WEB_GRANT_NOT_SUPPORTED", put("/alarms/"+a+"/participation",
		part(true, true, left.Field("revision")), wk(w)...)))
	// Devices: a name, “다시 보내기” to a phone (204, never to a browser row), receiving off; on stays in the app.
	s.golden("DeviceDto.renamed", s.Do("rename the phone", 200, patch("/devices/"+ann.device, `{"displayName":"Galaxy S24"}`, wk(w)...)))
	s.Do("resync the phone", 204, post("/devices/"+ann.device+"/resync", "", wk(w)...))
	s.golden("ApiError.resyncWeb", refuse("resync the browser", 422, "WEB_CANNOT_RECEIVE_ALARMS", post("/devices/"+w.device+"/resync", "", wk(w)...)))
	s.golden("DeviceDto", s.Do("phone receiving off", 200, patch("/devices/"+ann.device, `{"alarmEnabled":false}`, wk(w)...)))
	s.golden("ApiError.resyncOff", refuse("resync the phone off", 422, "DEVICE_NOT_ALARM_ENABLED", post("/devices/"+ann.device+"/resync", "", wk(w)...)))
	// Rights (D8: a recent sign-in first — a 401 the web answers with Google + /sessions/reauth, not a new session).
	s.golden("ApiError.reauthRequired", refuse("data without a recent sign-in", 401, "REAUTH_REQUIRED", get("/account/data", cookie(w.cookie))))
	s.golden("ReauthResponse", s.Do("reauth", 200, post("/sessions/reauth", `{"idToken":"dev:ann"}`, w.noKey()...)))
	s.golden("AccountData", s.Do("data", 200, get("/account/data", cookie(w.cookie))))
	job := s.golden("JobAccepted", s.Do("export", 202, post("/account/export", "", wk(w)...))).Field("jobId")
	s.golden("JobStatus", s.Do("export status", 200, get("/account/export/"+job+"/status", cookie(w.cookie))))
	s.golden("JobStatus.pending", s.Do("export, pending", 202, get("/account/export/"+job, cookie(w.cookie))))
	s.RightsJobs("housekeeping", "1/0")
	s.golden("JobStatus.ready", s.Do("export status, ready", 200, get("/account/export/"+job+"/status", cookie(w.cookie))))
	if file := s.Do("download the export", 200, get("/account/export/"+job, cookie(w.cookie))); !strings.HasPrefix(file.Body, "{") {
		s.t.Errorf("%s/%s export: %.80s", s.mode, s.current().name, file.Body)
	}
	// Deletion, last (it ends the sessions): the shown successor named; the status works with its token only.
	deletion := s.golden("JobAccepted.deletion", s.Do("delete the account", 202, post("/account/deletion",
		fmt.Sprintf(`{"confirm":true,"successors":[{"groupId":%q,"userId":%q}]}`, g, bob.id), wk(w)...)))
	s.golden("JobStatus.deletion", s.Do("the deletion's status", 200, get("/account/deletion/"+deletion.Field("jobId"),
		H("X-Deletion-Token", deletion.Field("statusToken")))))
	finishContract(s)
}

// TestContractGoldensAreWebContractTests holds contractGoldens to the names WebContractTest writes, in its order (ApiStatus
// last): a golden added there is one to port or to list as not yet. The Kotlin source is read where the checkout has it
// (CI: PARITY_KOTLIN=required makes its absence a failure).
func TestContractGoldensAreWebContractTests(t *testing.T) {
	src, err := os.ReadFile("../../server/src/test/kotlin/app/larmu/server/WebContractTest.kt")
	if err != nil {
		if os.Getenv("PARITY_KOTLIN") == "required" {
			t.Fatal(err)
		}
		t.Skipf("no WebContractTest.kt: %v", err)
	}
	var names []string
	for _, m := range regexp.MustCompile(`\.golden\("([A-Za-z.]+)"\)`).FindAllStringSubmatch(string(src), -1) {
		names = append(names, m[1])
	}
	if !strings.Contains(string(src), `write("ApiStatus", `) {
		t.Error(`WebContractTest no longer writes ApiStatus`)
	}
	names = append(names, "ApiStatus")
	if !slices.Equal(names, contractGoldens) {
		t.Errorf("WebContractTest's goldens:\n %v\ncontractGoldens:\n %v", names, contractGoldens)
	}
}
