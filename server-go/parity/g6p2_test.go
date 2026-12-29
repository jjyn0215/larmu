//go:build parity

package parity

import (
	"encoding/json"
	"fmt"
	"strings"
	"time"

	"larmu.app/server/internal/domain"
)

// G6 part 2 (docs/server-go-plan.md 5): the rights routes (service/Rights.kt, Routes.kt 252–286) — reading the account's
// data, the export job and its download window, the account deletion with its successors and its job. The jobs run when the
// harness says (S.RightsJobs: the rights part of a housekeeping pass). The expected statuses and codes are the Kotlin
// server's, by hand; the comparison checks the rest (the export file, the purge, the receipts, the journal).
var g6Part2 = []scenario{
	{name: "rights-export", cross: true, run: rightsExportScenario},
	{name: "rights-deletion", cross: true, run: rightsDeletionScenario},
	// The limiter lives in one process: a switch would only restart it.
	{name: "deletion-status-limit", run: deletionStatusLimitScenario},
}

// RightsJobs runs the rights part of a housekeeping pass on the current implementation (POST /_test/rights-jobs:
// completeExports, then processDeletions) and logs the jobs each took; want is "exports/deletions".
func (s *S) RightsJobs(label, want string) {
	s.t.Helper()
	var taken struct {
		Exports   *int `json:"exports"`
		Deletions *int `json:"deletions"`
	}
	if err := json.Unmarshal(s.current().call(s.t, "/_test/rights-jobs", map[string]string{}), &taken); err != nil ||
		taken.Exports == nil || taken.Deletions == nil {
		s.t.Fatalf("%s: rights jobs answer: %v", label, err)
	}
	got := fmt.Sprintf("%d/%d", *taken.Exports, *taken.Deletions)
	s.log = append(s.log, Exchange{Label: label, Method: "HOUSEKEEPING", Path: "/_test/rights-jobs", Status: 200, RespBody: got})
	s.assert(label, got, want)
}

// reauth is a recent sign-in of p (POST /sessions/reauth with a dev token signed in now).
func reauth(s *S, label, subject string, p person) {
	s.t.Helper()
	s.Do(label, 200, post("/sessions/reauth", `{"idToken":"dev:`+subject+`"}`, p.auth))
}

// jobOf is a JobStatus as "status steps[ completed][ expires]".
func jobOf(s *S, r Resp, label, want string) {
	s.t.Helper()
	var out struct {
		Status      string   `json:"status"`
		CompletedAt *string  `json:"completedAt"`
		Steps       []string `json:"steps"`
		ExpiresAt   *string  `json:"expiresAt"`
	}
	if !decodeInto(s, r, label, &out) {
		return
	}
	got := out.Status + " [" + strings.Join(out.Steps, ",") + "]"
	if out.CompletedAt != nil {
		got += " completed " + *out.CompletedAt
	}
	if out.ExpiresAt != nil {
		got += " expires " + *out.ExpiresAt
	}
	s.assert(label, got, want)
}

// sharedFamilyAlarm is Family's alarm with alice and bob consenting to group dismiss and snooze and sharing their
// responses; bob's phone rings, alice snoozes the group (the effect reaches bob, his phone applies it) and bob dismisses.
// Bob then holds a history item with an applied command from a named sender and a received effect.
func sharedFamilyAlarm(s *S, fam string, a, b person, k string) string {
	s.t.Helper()
	gid := s.Do("alice creates Family's alarm", 201, post("/alarms", groupAlarmIn(fam, "Family"), a.auth, key(k+"-0001"))).Field("definition.alarmId")
	for i, p := range []person{a, b} {
		base := baseOf(s.Do(fmt.Sprintf("member %d reads the alarm", i+1), 200, get("/alarms/"+gid, p.auth)))
		s.Advance(time.Second)
		s.Do(fmt.Sprintf("member %d consents", i+1), 200, put("/alarms/"+gid+"/participation", participation(true, 5, cg, cg, true, true, base,
			`,"consentConfirmed":true`), p.auth, key(fmt.Sprintf("%s-%04d", k, 2+i))))
		s.Do(fmt.Sprintf("member %d shares", i+1), 200, put("/groups/"+fam+"/members/me/sharing", `{"shareResponse":true,"baseShareRevision":"0"}`,
			p.auth, key(fmt.Sprintf("%s-%04d", k, 4+i))))
	}
	o := occ(s, gid, "2026-12-22T22:30:00Z")
	at(s, "2026-12-22T22:30:10Z")
	s.Do("bob's phone rings", 200, post("/sync/acks", executionReport(o, gid, "1", "2026-12-22T22:30:00Z", "RINGING", 1,
		`,"ringingCycleId":"cycle-b1","startedAt":"2026-12-22T22:30:00Z"`), b.auth))
	at(s, "2026-12-22T22:30:20Z")
	acted(s, s.Do("alice snoozes the group", 200, post("/occurrences/"+o+"/actions", action(aid(1), "SNOOZE", cg, "0", "2026-12-22T22:30:20Z",
		"2026-12-22T22:35:20Z"), a.auth, key(k+"-0006"))), "alice's group snooze", "SNOOZED/1 ACCEPTED 1/0")
	at(s, "2026-12-22T22:30:30Z")
	applyCommands(s, "bob's phone applies the snooze", b, "SNOOZE_OCCURRENCE")
	at(s, "2026-12-22T22:31:50Z")
	acted(s, s.Do("bob dismisses", 200, post("/occurrences/"+o+"/actions", action(aid(2), "DISMISS", self, "0", "2026-12-22T22:31:50Z", ""),
		b.auth, key(k+"-0007"))), "bob's dismiss", "DISMISSED/1 NONE:SELF_SCOPE 0/0")
	return gid
}

// accountDataOf is an AccountData as "devices/groups/personalAlarms/participations/historyItems".
func accountDataOf(s *S, r Resp, label, want string) {
	s.t.Helper()
	var out struct {
		Devices        []json.RawMessage `json:"devices"`
		Groups         []json.RawMessage `json:"groups"`
		PersonalAlarms []json.RawMessage `json:"personalAlarms"`
		Participations []json.RawMessage `json:"participations"`
		HistoryItems   *int              `json:"historyItems"`
	}
	if !decodeInto(s, r, label, &out) || out.HistoryItems == nil {
		s.t.Errorf("%s: %s", label, r.Body)
		return
	}
	s.assert(label, fmt.Sprintf("%d/%d/%d/%d/%d", len(out.Devices), len(out.Groups), len(out.PersonalAlarms), len(out.Participations),
		*out.HistoryItems), want)
}

// exportOf is an export file as "version groups/alarms/participations/history/effects" with the names it must leave out
// (a history command's sender, a group's previous Owner) counted.
func exportOf(s *S, r Resp, label, want string) {
	s.t.Helper()
	var out struct {
		ExportVersion int `json:"exportVersion"`
		Groups        []struct {
			OwnerChange *struct {
				FromDisplayName *string `json:"fromDisplayName"`
			} `json:"ownerChange"`
		} `json:"groups"`
		PersonalAlarms []json.RawMessage `json:"personalAlarms"`
		Participations []json.RawMessage `json:"participations"`
		History        []struct {
			Effects []struct {
				Type             string  `json:"type"`
				ActorDisplayName *string `json:"actorDisplayName"`
			} `json:"effects"`
		} `json:"history"`
		ReceivedEffects []json.RawMessage `json:"receivedEffects"`
	}
	if !decodeInto(s, r, label, &out) {
		return
	}
	names, effects := 0, 0
	for _, g := range out.Groups {
		if g.OwnerChange != nil && g.OwnerChange.FromDisplayName != nil {
			names++
		}
	}
	for _, h := range out.History {
		for _, e := range h.Effects {
			effects++
			if e.ActorDisplayName != nil {
				names++
			}
		}
	}
	s.assert(label, fmt.Sprintf("v%d %d/%d/%d/%d(%d)/%d names %d", out.ExportVersion, len(out.Groups), len(out.PersonalAlarms),
		len(out.Participations), len(out.History), effects, len(out.ReceivedEffects), names), want)
}

// rightsExportScenario: bob reads his data and exports it — the recent sign-in first, one pending job at a time, nobody
// else's job; the housekeeping pass makes the file (the sender of his applied command and every other person left out),
// downloaded with its headers within the 15 minutes and a recent sign-in, EXPIRED at the window's end before the pass
// drops it; a new export after that.
func rightsExportScenario(s *S) {
	fam, a, b, _, _ := family(s)
	s.Advance(time.Second)
	s.Do("bob's personal alarm", 201, post("/alarms", personal("Gym", daily), b.auth, key("rexp-key-0001")))
	sharedFamilyAlarm(s, fam, a, b, "rexp-shared")
	// Bob owns Family now: his view names alice as the previous Owner, his export does not.
	s.Do("alice hands Family to bob", 200, patch("/groups/"+fam+"/members/"+b.id, `{"role":"OWNER"}`, a.auth, key("rexp-key-0006")))
	s.Do("bob sees why he owns Family", 200, get("/groups/"+fam, b.auth))

	s.Refuse("bob reads his data without a recent sign-in", 401, "REAUTH_REQUIRED", get("/account/data", b.auth))
	s.Refuse("bob exports without a recent sign-in", 401, "REAUTH_REQUIRED", post("/account/export", "", b.auth, key("rexp-key-0002")))
	s.Refuse("bob reads an export without a recent sign-in", 401, "REAUTH_REQUIRED", get("/account/export/"+lowID(9), b.auth))
	reauth(s, "bob signs in again", "bob", b)
	accountDataOf(s, s.Do("bob reads his data", 200, get("/account/data", b.auth)), "bob's data", "1/1/1/2/1")
	job := s.Do("bob exports", 202, post("/account/export", "", b.auth, key("rexp-key-0003"))).Field("jobId")
	s.Do("bob's export replayed", 202, post("/account/export", "", b.auth, key("rexp-key-0003")))
	s.Refuse("bob exports again", 422, "EXPORT_IN_PROGRESS", post("/account/export", "", b.auth, key("rexp-key-0004")))
	s.Refuse("bob exports again without a key", 400, "IDEMPOTENCY_KEY_REQUIRED", post("/account/export", "", b.auth))
	jobOf(s, s.Do("bob's export status", 200, get("/account/export/"+job+"/status", b.auth)), "pending status", "PENDING []")
	jobOf(s, s.Do("bob's export, pending", 202, get("/account/export/"+job, b.auth)), "pending export", "PENDING []")
	s.Refuse("alice reads bob's export status", 404, "NOT_FOUND", get("/account/export/"+job+"/status", a.auth))
	s.Refuse("bob reads an unknown export", 404, "NOT_FOUND", get("/account/export/"+lowID(9)+"/status", b.auth))
	s.Refuse("bob reads a malformed export id", 404, "NOT_FOUND", get("/account/export/"+strings.ToUpper(job)+"x", b.auth))
	s.Switch()

	ready := s.Now()
	s.RightsJobs("housekeeping makes the export", "1/0")
	expires := domain.FormatInstant(ready.Add(15 * time.Minute))
	jobOf(s, s.Do("bob's export status, ready", 200, get("/account/export/"+job+"/status", b.auth)), "ready status",
		"READY [] completed "+domain.FormatInstant(ready)+" expires "+expires)
	file := s.Do("bob downloads his export", 200, get("/account/export/"+job, b.auth))
	s.assert("the export's headers", file.Header.Get("Content-Disposition")+" "+file.Header.Get("X-Export-Expires-At"),
		`attachment; filename="larmu-export.json" `+expires)
	exportOf(s, file, "bob's export", "v1 1/1/2/1(1)/1 names 0")
	s.Advance(11 * time.Minute)
	s.Refuse("bob downloads after the sign-in window", 401, "REAUTH_REQUIRED", get("/account/export/"+job, b.auth))
	jobOf(s, s.Do("bob's status after the sign-in window", 200, get("/account/export/"+job+"/status", b.auth)), "status after 11 minutes",
		"READY [] completed "+domain.FormatInstant(ready)+" expires "+expires)
	reauth(s, "bob signs in once more", "bob", b)
	s.Advance(4 * time.Minute)
	// At the window's end exactly the file is gone, before the pass marks it.
	s.Refuse("bob downloads at the window's end", 410, "EXPORT_EXPIRED", get("/account/export/"+job, b.auth))
	jobOf(s, s.Do("bob's status at the window's end", 200, get("/account/export/"+job+"/status", b.auth)), "expired status",
		"EXPIRED [] completed "+domain.FormatInstant(ready)+" expires "+expires)
	// The pass expires a ready export only past its end (expires_at < now).
	s.RightsJobs("housekeeping at the window's end", "0/0")
	s.assert("bob's export row at the window's end", exportRow(s, job), "READY:false")
	s.Advance(time.Second)
	s.RightsJobs("housekeeping drops the expired export", "0/0")
	s.assert("bob's export row after the pass", exportRow(s, job), "EXPIRED:true")
	s.Switch()
	again := s.Do("bob exports anew", 202, post("/account/export", "", b.auth, key("rexp-key-0005"))).Field("jobId")
	s.RightsJobs("housekeeping makes the new export", "1/0")
	jobOf(s, s.Do("bob's new export status", 200, get("/account/export/"+again+"/status", b.auth)), "new export status",
		"READY [] completed "+domain.FormatInstant(s.Now())+" expires "+domain.FormatInstant(s.Now().Add(15*time.Minute)))
	s.Refuse("bob downloads the old export", 410, "EXPORT_EXPIRED", get("/account/export/"+job, b.auth))
}

// exportRow is an export job's row as "status:result is null".
func exportRow(s *S, job string) string {
	s.t.Helper()
	return s.Stored(`SELECT status || ':' || (result IS NULL)::text FROM export_jobs WHERE id = $1`, job)
}

// rightsDeletionScenario: alice (Owner of Family and of Solo, two phones, a personal alarm, Family's shared alarm, an
// export pending) deletes her account — the recent sign-in, the confirmation and the successors checked first; Family goes
// to her choice, Solo (her own choice of herself is not a valid one) is archived; her sessions end, her other phone is told;
// the status token reads the job, nothing else does. The pass waits for her other phone's push, fails her export, and
// after the grace purges her data; Family keeps its alarm without her.
func rightsDeletionScenario(s *S) {
	fam, a, b, _, d := family(s)
	s.Advance(time.Second)
	s.Do("alice signs in on a second phone", 201, post("/devices", deviceBody("dev:alice", "inst-alice-02", "ANDROID",
		`,"alarmEnabled":true,"pushToken":"push-token-alice-000002"`)))
	solo := s.Do("alice creates Solo", 201, post("/groups", `{"name":"Solo","color":3}`, a.auth, key("rdel-key-0001"))).Field("groupId")
	s.Do("alice's personal alarm", 201, post("/alarms", personal("Run", daily), a.auth, key("rdel-key-0002")))
	sharedFamilyAlarm(s, fam, a, b, "rdel-shared")

	confirm := func(successors string) string { return `{"confirm":true,"successors":[` + successors + `]}` }
	choice := func(group, user string) string { return fmt.Sprintf(`{"groupId":%q,"userId":%q}`, group, user) }
	s.Refuse("alice deletes without a recent sign-in", 401, "REAUTH_REQUIRED", post("/account/deletion", confirm(""), a.auth, key("rdel-key-0003")))
	reauth(s, "alice signs in again", "alice", a)
	s.Do("alice exports first", 202, post("/account/export", "", a.auth, key("rdel-key-0004")))
	s.Refuse("alice deletes without confirming", 400, "CONFIRMATION_REQUIRED", post("/account/deletion", `{"confirm":false}`, a.auth, key("rdel-key-0005")))
	s.Refuse("alice deletes with an unknown member", 400, "INVALID_REQUEST", post("/account/deletion", `{"confirm":true,"why":"x"}`, a.auth,
		key("rdel-key-0006")))
	s.Refuse("alice deletes naming an upper-case successor", 400, "INVALID_SUCCESSOR", post("/account/deletion",
		confirm(choice(fam, strings.ToUpper(d.id))), a.auth, key("rdel-key-0007")))
	s.Refuse("alice deletes naming a group twice", 400, "INVALID_SUCCESSOR", post("/account/deletion",
		confirm(choice(fam, d.id)+","+choice(fam, b.id)), a.auth, key("rdel-key-0008")))
	s.Refuse("alice deletes without a key", 400, "IDEMPOTENCY_KEY_REQUIRED", post("/account/deletion", confirm(""), a.auth))
	s.Advance(time.Second)
	accepted := s.Do("alice deletes her account", 202, post("/account/deletion", confirm(choice(fam, d.id)+","+choice(solo, a.id)), a.auth,
		key("rdel-key-0009")))
	job, token := accepted.Field("jobId"), accepted.Field("statusToken")
	if len(token) != 32 {
		s.t.Errorf("%s/%s: status token of %d characters", s.mode, s.current().name, len(token))
	}
	s.Do("alice's deletion replayed", 401, post("/account/deletion", confirm(choice(fam, d.id)+","+choice(solo, a.id)), a.auth, key("rdel-key-0009")))
	statusPath := "/account/deletion/" + job
	jobOf(s, s.Do("the deletion's status", 200, get(statusPath, H("X-Deletion-Token", token))), "pending deletion", "PENDING [REVOKED]")
	s.Refuse("the deletion's status without its token", 404, "NOT_FOUND", get(statusPath))
	s.Refuse("the deletion's status with another token", 404, "NOT_FOUND", get(statusPath, H("X-Deletion-Token", strings.Repeat("A", 32))))
	s.Refuse("the deletion's status with an empty token", 404, "NOT_FOUND", get(statusPath, H("X-Deletion-Token", "")))
	s.Refuse("an unknown deletion's status", 404, "NOT_FOUND", get("/account/deletion/"+lowID(9), H("X-Deletion-Token", token)))
	s.Refuse("a malformed deletion id", 404, "NOT_FOUND", get("/account/deletion/not-a-job", H("X-Deletion-Token", token)))
	s.Do("bob reads Family", 200, get("/groups/"+fam, b.auth))
	s.Do("dave reads Family as its Owner", 200, get("/groups/"+fam, d.auth))
	s.Do("bob's alarms", 200, get("/alarms", b.auth))
	s.assert("the groups after the deletion request", s.Stored(`SELECT string_agg(g.name || ':' || coalesce(m.role, '-') || ':' ||
		(g.archived_at IS NOT NULL)::text || ':' || coalesce(g.owner_change_reason, '-'), ' ' ORDER BY g.name)
		FROM groups g LEFT JOIN memberships m ON m.group_id = g.id AND m.user_id = $1 AND m.removed_at IS NULL`, d.id),
		"Family:OWNER:false:TRANSFER Solo:-:true:-")
	s.assert("alice's alarms after the deletion request", s.Stored(`SELECT string_agg(title || ':' || (deleted_at IS NOT NULL)::text, ' ' ORDER BY title)
		FROM alarms WHERE owner_user_id = $1`, a.id), "Run:true")
	s.Switch()

	s.RightsJobs("housekeeping waits for alice's other phone", "1/0")
	s.assert("alice's export after the pass", s.Stored(`SELECT status || ':' || (result IS NULL)::text FROM export_jobs WHERE user_id = $1`, a.id),
		"FAILED:true")
	s.Drain("the worker tells alice's other phone")
	s.RightsJobs("housekeeping purges once the push left", "0/1")
	s.assert("alice's account after the purge", s.Stored(`SELECT deletion_status || ':' || coalesce(auth_subject, '-') || ':' ||
		coalesce(display_name, '-') || ':' || account_epoch FROM users WHERE id = $1`, a.id), "DELETED:-:-:2")
	jobOf(s, s.Do("the deletion's status, done", 200, get(statusPath, H("X-Deletion-Token", token))), "completed deletion",
		"COMPLETED [REVOKED,SERVER_DATA_DELETED,AUTH_ACCOUNT_DELETED] completed "+domain.FormatInstant(s.Now()))
	s.Do("dave reads Family after the purge", 200, get("/groups/"+fam, d.auth))
	s.Do("bob's alarms after the purge", 200, get("/alarms", b.auth))
	s.Do("bob's history after the purge", 200, get("/history/me", b.auth))
	s.Do("alice enrolls again", 200, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
}

// deletionStatusLimitScenario: the deletion status reads are limited per client address (30 a minute) before the job is
// looked at; the next minute reads again.
func deletionStatusLimitScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	reauth(s, "alice signs in again", "alice", a)
	accepted := s.Do("alice deletes her account", 202, post("/account/deletion", `{"confirm":true}`, a.auth, key("rlim-key-0001")))
	path, token := "/account/deletion/"+accepted.Field("jobId"), accepted.Field("statusToken")
	for i := 1; i <= 29; i++ {
		s.Do(fmt.Sprintf("status read %d", i), 200, get(path, H("X-Deletion-Token", token)))
	}
	s.Refuse("status read 30, a malformed id", 404, "NOT_FOUND", get("/account/deletion/x", H("X-Deletion-Token", token)))
	s.Refuse("status read 31", 429, "RATE_LIMITED", get(path, H("X-Deletion-Token", token)))
	s.Refuse("status read 32, a malformed id", 429, "RATE_LIMITED", get("/account/deletion/x"))
	s.Advance(time.Minute)
	jobOf(s, s.Do("status read the next minute", 200, get(path, H("X-Deletion-Token", token))), "status the next minute", "PENDING [REVOKED]")
}
