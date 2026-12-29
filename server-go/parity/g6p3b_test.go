//go:build parity

package parity

import (
	"bytes"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

// G6 part 3b (docs/server-go-plan.md 5): the maintenance commands (Application.kt runCommand, cmd/server commands.go) —
// unseal-receipts, start-sync-generation and reapply-revocations — run by the harness on the current implementation's
// database (S.Command), with their refusals of a command line, the numbers they report, what they change in the database
// and in the run's journal directory. A restore is played by putting rows back with SQL; a journal by writing its files.
var g6Part3b = []scenario{
	{name: "ops-unseal-receipts", cross: true, run: opsUnsealReceiptsScenario},
	{name: "ops-sync-generation", cross: true, run: opsSyncGenerationScenario},
	{name: "ops-reapply", cross: true, run: opsReapplyScenario},
	{name: "ops-reapply-restore", cross: true, run: opsReapplyRestoreScenario},
}

// Command runs a maintenance command on the current implementation (POST /_test/command: commands.go
// parseMaintenance/execMaintenance, ParityServer.command) and records it as one exchange: {"result": the numbers the
// command logs} or {"refused": the message of a require failure}, keys sorted. "{journal}" in an argument is the run's
// journal directory (recorded as written). want is that answer.
func (s *S) Command(label, want string, args ...string) {
	s.t.Helper()
	real := make([]string, len(args))
	for i, a := range args {
		real[i] = strings.ReplaceAll(a, "{journal}", s.journal)
	}
	out := s.current().call(s.t, "/_test/command", map[string][]string{"args": real})
	dec := json.NewDecoder(bytes.NewReader(out))
	dec.UseNumber()
	var v map[string]any
	if err := dec.Decode(&v); err != nil {
		s.t.Fatalf("%s: %s: %v", label, out, err)
	}
	got, _ := json.Marshal(v)
	s.log = append(s.log, Exchange{Label: label, Method: "COMMAND", Path: strings.Join(args, " "), Status: 200, RespBody: string(got)})
	s.assert(label, string(got), want)
}

// refusedAnswer is S.Command's answer for a refused command line.
func refusedAnswer(message string) string {
	b, _ := json.Marshal(map[string]string{"refused": message})
	return string(b)
}

// journalState records the run's journal directory (journalListing) as one exchange and asserts it.
func (s *S) journalState(label, want string) {
	s.t.Helper()
	got := journalListing(s)
	s.log = append(s.log, Exchange{Label: label, Method: "STATE", Path: "/_test/journal", Status: 200, RespBody: got})
	s.assert(label, got, want)
}

// writeJournalFile writes a file into the run's journal directory (made if missing).
func writeJournalFile(s *S, name, content string) {
	s.t.Helper()
	if err := os.MkdirAll(s.journal, 0o755); err != nil {
		s.t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(s.journal, name), []byte(content), 0o644); err != nil {
		s.t.Fatal(err)
	}
}

// opsUnsealReceiptsScenario: unseal-receipts opens the sealed receipts this server can open (alice's invite) and leaves the
// others (sealed under another key, another version) as they are; the opened one then replays in clear, and a second run
// finds nothing more to open.
func opsUnsealReceiptsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	fam := s.Do("alice creates Family", 201, post("/groups", `{"name":"Family","color":2}`, a.auth, key("opsu-key-0001"))).Field("groupId")
	token := s.Do("alice invites", 201, post("/groups/"+fam+"/invites", `{"maxUses":3}`, a.auth, key("opsu-key-0002"))).Field("token")
	s.state("the invite's receipt is sealed", `SELECT left(response_body, 10) FROM action_receipts WHERE idem_key = 'opsu-key-0002'`, "sealed:v1:")
	// 40 zero bytes: a nonce and a tag that do not authenticate under any key.
	foreign := "sealed:v1:" + strings.Repeat("A", 52) + "AA=="
	s.Exec(`INSERT INTO action_receipts (user_id, idem_key, request_hash, response_status, response_body, created_at)
		VALUES ($1, 'opsu-foreign-1', 'h', 201, $2, $3), ($1, 'opsu-foreign-2', 'h', 201, 'sealed:v2:AAAA', $3)`, a.id, foreign, s.Now())
	s.Switch()

	s.Command("unseal the receipts", `{"result":{"opened":1,"unreadable":2}}`, "unseal-receipts")
	s.state("the invite's receipt in clear", `SELECT (response_body LIKE '{%' AND strpos(response_body, '"token":"' || $1 || '"') > 0)::text
		FROM action_receipts WHERE idem_key = 'opsu-key-0002'`, "true", token)
	s.state("the receipts left sealed", `SELECT string_agg(idem_key, ' ' ORDER BY idem_key) FROM action_receipts WHERE response_body LIKE 'sealed:%'`,
		"opsu-foreign-1 opsu-foreign-2")
	if got := s.Do("alice's invite replayed", 201, post("/groups/"+fam+"/invites", `{"maxUses":3}`, a.auth, key("opsu-key-0002"))).Field("token"); got != token {
		s.t.Errorf("%s/%s the replayed invite: token %q, want %q", s.mode, s.current().name, got, token)
	}
	s.Command("unseal again", `{"result":{"opened":0,"unreadable":2}}`, "unseal-receipts")
	// The harness opens every sealed value left in the dump (ciphers.go); the two no key opens go before it.
	s.Exec(`DELETE FROM action_receipts WHERE idem_key LIKE 'opsu-foreign-%'`)
}

// opsSyncGenerationScenario: start-sync-generation's refusals of a command line (reapply-revocations' too), then each run a
// generation above the database's and the recorded one, the sync-generation file written, every log moved to the
// generation's first cursor (an older cursor is 410 SERVER_RESTORED); a recorded generation past the last a cursor holds is
// refused with nothing changed, an unreadable record counts as none.
func opsSyncGenerationScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	cursor := pageOf(s, s.Do("alice syncs", 200, get("/sync?cursor=0", a.auth)), "alice's first page").NextCursor
	const usage = "usage: start-sync-generation <journal-dir> --after-restore"
	s.Command("reapply without a directory", refusedAnswer("usage: reapply-revocations <journal-dir>"), "reapply-revocations")
	s.Command("a generation without a directory", refusedAnswer(usage+" (one journal directory, got 0)"), "start-sync-generation", "--after-restore")
	s.Command("a generation with two directories", refusedAnswer(usage+" (one journal directory, got 2)"),
		"start-sync-generation", "{journal}", "{journal}/b", "--after-restore")
	s.Command("a generation with a mistyped option", refusedAnswer(usage+" (unknown option --after-restor)"),
		"start-sync-generation", "{journal}", "--after-restor")
	s.Command("a generation without --after-restore", refusedAnswer(effectText+"\nRe-run with --after-restore to confirm."),
		"start-sync-generation", "{journal}")
	if err := os.MkdirAll(s.journal, 0o755); err != nil {
		s.t.Fatal(err)
	}
	s.Switch()

	s.Command("start a generation", `{"result":{"generation":1,"recorded-before":0}}`, "start-sync-generation", "{journal}", "--after-restore")
	s.journalState("the recorded generation", "sync-generation:\n1\n")
	s.state("alice's log at generation 1", `SELECT event_seq || ' ' || event_floor FROM users WHERE id = $1`, "1099511627776 1099511627776", a.id)
	if r := s.Refuse("sync from before the generation", 410, "FULL_SYNC_REQUIRED", get("/sync?cursor="+cursor, a.auth)); r.Field("reason") != "SERVER_RESTORED" {
		s.t.Errorf("%s/%s sync from before the generation: %s", s.mode, s.current().name, r.Body)
	}
	s.Command("start another, the option first and twice", `{"result":{"generation":2,"recorded-before":1}}`,
		"start-sync-generation", "--after-restore", "{journal}", "--after-restore")
	writeJournalFile(s, "sync-generation", " +7 \n")
	s.Command("a recorded generation above the database's", `{"result":{"generation":8,"recorded-before":7}}`,
		"start-sync-generation", "{journal}", "--after-restore")
	s.state("alice's log at generation 8", `SELECT event_seq || ' ' || event_floor FROM users WHERE id = $1`, "8796093022208 8796093022208", a.id)
	writeJournalFile(s, "sync-generation", "8388606\n")
	s.Command("a generation past the last", refusedAnswer("sync generation out of range"), "start-sync-generation", "{journal}", "--after-restore")
	s.journalState("the record after the refusal", "sync-generation:\n8388606\n")
	s.state("alice's log after the refusal", `SELECT event_seq || ' ' || event_floor FROM users WHERE id = $1`, "8796093022208 8796093022208", a.id)
	writeJournalFile(s, "sync-generation", "nine\n")
	s.Command("an unreadable record", `{"result":{"generation":9,"recorded-before":0}}`, "start-sync-generation", "{journal}", "--after-restore")
	s.journalState("the record after it", "sync-generation:\n9\n")
}

// effectText is Application.kt START_SYNC_GENERATION_EFFECT (commands.go startSyncGenerationEffect), by hand.
const effectText = "start-sync-generation starts a new sync generation (S1-d6): every user's sync log jumps to it, so every device and browser " +
	"gets 410 FULL_SYNC_REQUIRED (SERVER_RESTORED) on its next sync and takes its next snapshot as a restored server's — the " +
	"server's values replace what a device holds, whatever the revisions, and changes still queued on a device (for example a " +
	"consent grant) can be lost. Run it exactly once, right after restoring the database (PITR or a dump), after " +
	"reapply-revocations, with the service stopped (deploy/README restore runbook). Never without a restore."

// entry is one journal line as the export writes it (JournalLine), with extra members before "at".
func entry(seq int, kind, user, extra string) string {
	return fmt.Sprintf(`{"seq":%d,"kind":%q,"userId":%q%s,"at":"2026-12-22T12:00:00Z"}`, seq, kind, user, extra)
}

func subject(id string) string { return fmt.Sprintf(`,"subjectId":%q`, id) }

func epochOf(n int64) string { return fmt.Sprintf(`,"epoch":%d`, n) }

func detailOf(d string) string { return fmt.Sprintf(`,"detail":%q`, d) }

// opsReapplyScenario: reapply-revocations over a journal written by hand against the state the routes made — every kind
// of entry where it applies and where it does not (an epoch the restored state has reached, a row that is not there, an
// unreadable ID, an unknown user or kind), a seq repeated in a later file (the first kept), unknown members, then the
// queue rows that expired dropped. A second run applies nothing.
func opsReapplyScenario(s *S) {
	fam, a, b, c, d := family(s)
	e := signUp(s, "erin", "Erin")
	b2 := s.Do("bob's second phone", 201, post("/devices", deviceBody("dev:bob", "inst-bob-02", "ANDROID",
		`,"alarmEnabled":true,"pushToken":"push-token-bob-000002"`))).Field("device.deviceId")
	club := s.Do("bob creates Club", 201, post("/groups", `{"name":"Club","color":3}`, b.auth, key("opsr-key-0001"))).Field("groupId")
	s.Do("bob's Club alarm", 201, post("/alarms", groupAlarmIn(club, "Club"), b.auth, key("opsr-key-0002")))
	book := s.Do("erin creates Book", 201, post("/groups", `{"name":"Book","color":4}`, e.auth, key("opsr-key-0003"))).Field("groupId")
	gid := s.Do("alice creates Family's alarm", 201, post("/alarms", groupAlarmIn(fam, "Family"), a.auth, key("opsr-key-0004"))).Field("definition.alarmId")
	for i, p := range []person{a, b} {
		base := baseOf(s.Do(fmt.Sprintf("member %d reads the alarm", i+1), 200, get("/alarms/"+gid, p.auth)))
		s.Advance(time.Second)
		s.Do(fmt.Sprintf("member %d consents", i+1), 200, put("/alarms/"+gid+"/participation", participation(true, 5, cg, cg, true, true, base,
			`,"consentConfirmed":true`), p.auth, key(fmt.Sprintf("opsr-key-%04d", 5+i))))
		s.Do(fmt.Sprintf("member %d shares", i+1), 200, put("/groups/"+fam+"/members/me/sharing", `{"shareResponse":true,"baseShareRevision":"0"}`,
			p.auth, key(fmt.Sprintf("opsr-key-%04d", 7+i))))
	}
	o := occ(s, gid, "2026-12-22T22:30:00Z")
	at(s, "2026-12-22T22:30:10Z")
	s.Do("bob's phone rings", 200, post("/sync/acks", executionReport(o, gid, "1", "2026-12-22T22:30:00Z", "RINGING", 1,
		`,"ringingCycleId":"cycle-b1","startedAt":"2026-12-22T22:30:00Z"`), b.auth))
	at(s, "2026-12-22T22:30:20Z")
	acted(s, s.Do("alice snoozes the group", 200, post("/occurrences/"+o+"/actions", action(aid(1), "SNOOZE", cg, "0", "2026-12-22T22:30:20Z",
		"2026-12-22T22:35:20Z"), a.auth, key("opsr-key-0009"))), "alice's group snooze", "SNOOZED/1 ACCEPTED 1/0")
	s.state("dave takes no part yet", `SELECT count(*)::text FROM participations WHERE alarm_id = $1 AND user_id = $2`, "0", gid, d.id)

	num := func(query string, args ...any) int64 {
		s.t.Helper()
		v := s.Stored(query, args...)
		n, err := strconv.ParseInt(v, 10, 64)
		if err != nil {
			s.t.Fatalf("%s: %q", query, v)
		}
		return n
	}
	deviceEpoch := func(id string) int64 { return num(`SELECT session_epoch::text FROM devices WHERE id = $1`, id) }
	memberEpoch := func(p person) int64 {
		return num(`SELECT membership_epoch::text FROM memberships WHERE group_id = $1 AND user_id = $2`, fam, p.id)
	}
	accountEpoch := func(p person) int64 { return num(`SELECT account_epoch::text FROM users WHERE id = $1`, p.id) }
	shareRevision := func(p person) int64 {
		return num(`SELECT share_revision::text FROM memberships WHERE group_id = $1 AND user_id = $2`, fam, p.id)
	}
	ea, eb2, ec, ee := deviceEpoch(a.device), deviceEpoch(b2), accountEpoch(c), accountEpoch(e)
	ma, mb, mc, md := memberEpoch(a), memberEpoch(b), memberEpoch(c), memberEpoch(d)
	sa, sb, sc, sd := shareRevision(a), shareRevision(b), shareRevision(c), shareRevision(d)
	dismiss := num(`SELECT dismiss_consent_epoch::text FROM participations WHERE alarm_id = $1 AND user_id = $2`, gid, b.id)

	lines := []string{
		entry(1, "SESSION_REVOKED", a.id, subject(a.device)+epochOf(ea+1)+`,"note":{"later":[1,"x"]}`),
		entry(2, "SESSION_REVOKED", a.id, subject(a.device)+epochOf(ea+1)),
		entry(3, "DEVICE_REVOKED", b.id, subject(b2)+epochOf(eb2+1)),
		entry(4, "DEVICE_REVOKED", b.id, subject(a.device)+epochOf(99)), // not bob's device
		entry(5, "ACCOUNT_SESSIONS_REVOKED", c.id, epochOf(ec+1)),
		entry(6, "ACCOUNT_SESSIONS_REVOKED", c.id, epochOf(ec+1)),
		entry(7, "SHARING_OFF", b.id, subject(fam)+epochOf(sb+1)),
		entry(8, "SHARING_OFF", b.id, subject(fam)+`,"detail":null,"epoch":null`),
		entry(9, "SHARING_OFF", d.id, subject(strings.ToUpper(fam))+epochOf(sd+1)),
		entry(10, "CONSENT_REVOKED", b.id, subject(gid)+detailOf("DISMISS")+epochOf(dismiss+1)),
		entry(11, "CONSENT_REVOKED", d.id, subject(gid)+detailOf("SNOOZE")+epochOf(3)),
		entry(12, "CONSENT_REVOKED", b.id, subject(gid)+detailOf("dismiss")+epochOf(99)),
		entry(13, "MEMBERSHIP_ENDED", d.id, subject(fam)+detailOf("LEFT")+epochOf(md+1)),
		entry(14, "MEMBERSHIP_ENDED", a.id, subject(fam)+detailOf("LEFT successor="+c.id)+epochOf(ma+1)),
		entry(15, "MEMBERSHIP_ENDED", c.id, subject(fam)+detailOf("LEFT")+epochOf(mc)),
		entry(16, "MEMBERSHIP_ENDED", e.id, subject(fam)+detailOf("LEFT")+epochOf(7)),
		entry(17, "MEMBERSHIP_ENDED", e.id, subject(aid(98))+detailOf("LEFT")+epochOf(7)),
		entry(18, "MEMBERSHIP_ENDED", b.id, subject(club)+detailOf("GROUP_DELETED")+epochOf(2)),
		entry(19, "MEMBERSHIP_ENDED", b.id, subject(club)+detailOf("GROUP_DELETED")+epochOf(2)),
		entry(20, "ACCOUNT_DELETED", e.id, epochOf(ee+1)),
		entry(21, "ACCOUNT_DELETED", e.id, epochOf(ee+1)),
		entry(22, "SHARING_OFF", "nope", subject(fam)+epochOf(50)),
		entry(23, "SESSION_REVOKED", aid(97), subject(a.device)+epochOf(50)),
		entry(24, "SOMETHING_NEW", a.id, epochOf(50)),
	}
	// The later day's file repeats seq 1 (another entry: the first one read is kept) and holds the last entries.
	writeJournalFile(s, "revocations-2026-12-22.jsonl", strings.Join(lines[:20], "\n")+"\n")
	writeJournalFile(s, "revocations-2026-12-23.jsonl", entry(1, "DEVICE_REVOKED", a.id, subject(a.device)+epochOf(50))+"\n\n"+
		strings.Join(lines[20:], "\r\n")+"\n")
	// The restore is a day later: the snooze effect and the queued pushes have expired.
	at(s, "2026-12-23T22:30:20Z")
	s.Switch()

	const expired = `SELECT (SELECT count(*) FROM delivery_outbox WHERE status IN ('pending', 'retry', 'leased') AND expires_at <= $1) || ' ' ||
		(SELECT count(*) FROM remote_effects WHERE status = 'PENDING' AND expires_at <= $1)`
	if got := s.Stored(expired, s.Now()); strings.HasPrefix(got, "0 ") || strings.HasSuffix(got, " 0") {
		s.t.Errorf("%s/%s before the reapply: expired rows %q, want some of each", s.mode, s.current().name, got)
	}
	s.Command("reapply the journal", `{"result":{"applied":12,"entries":24}}`, "reapply-revocations", "{journal}")
	s.state("expired rows after it", expired, "0 0", s.Now())
	s.state("the dropped pushes", `SELECT (count(*) > 0)::text FROM delivery_outbox WHERE status = 'dead' AND error_code = 'EXPIRED_AFTER_RESTORE'`, "true")
	s.state("the expired effect", `SELECT status || ' ' || (updated_at = $1)::text FROM remote_effects`, "EXPIRED true", s.Now())

	s.state("alice's phone", `SELECT d.session_epoch || ' ' || string_agg(s.revoked_reason, ',') FROM devices d JOIN sessions s ON s.device_id = d.id
		WHERE d.id = $1 GROUP BY d.session_epoch`, fmt.Sprintf("%d SIGNED_OUT", ea+1), a.device)
	s.state("bob's second phone", `SELECT session_epoch || ' ' || (revoked_at = $2)::text || ' ' || alarm_enabled || ' ' || coalesce(push_token_hash, '-') ||
		' ' || (SELECT string_agg(revoked_reason, ',') FROM sessions WHERE device_id = d.id) FROM devices d WHERE d.id = $1`,
		fmt.Sprintf("%d true false - DEVICE_REMOVED", eb2+1), b2, s.Now())
	s.state("bob's first phone", `SELECT (revoked_at IS NULL)::text FROM devices WHERE id = $1`, "true", b.device)
	s.state("carol's sessions", `SELECT u.account_epoch || ' ' || string_agg(coalesce(s.revoked_reason, '-'), ',') FROM users u JOIN sessions s ON s.user_id = u.id
		WHERE u.id = $1 GROUP BY u.account_epoch`, fmt.Sprintf("%d REMOTE_SIGN_OUT", ec+1), c.id)
	s.state("Family's members", `SELECT string_agg(u.display_name || ':' || m.role || ':' || (m.removed_at IS NULL)::text || ':' || m.membership_epoch ||
		':' || m.share_response || ':' || m.share_revision, ' ' ORDER BY u.display_name) FROM memberships m JOIN users u ON u.id = m.user_id WHERE m.group_id = $1`,
		// Ending a period moves the share revision on by one (dave's after his SHARING_OFF).
		fmt.Sprintf("Alice:MEMBER:false:%d:false:%d Bob:MEMBER:true:%d:false:%d Carol:OWNER:true:%d:false:%d Dave:MEMBER:false:%d:false:%d Erin:MEMBER:false:7:false:0",
			ma+1, sa+1, mb, sb+1, mc, sc, md+1, sd+2), fam)
	s.state("bob's consent", `SELECT allow_remote_dismiss || ' ' || dismiss_scope || ' ' || dismiss_consent_epoch || ' ' || allow_remote_snooze FROM participations
		WHERE alarm_id = $1 AND user_id = $2`, fmt.Sprintf("false SELF_DEVICES %d true", dismiss+1), gid, b.id)
	s.state("dave's participation", `SELECT opted_in || ' ' || allow_remote_snooze FROM participations WHERE alarm_id = $1 AND user_id = $2`, "false false", gid, d.id)
	s.state("Club", `SELECT (SELECT count(*) FROM groups WHERE id = $1) || ' ' || (SELECT count(*) FROM alarms WHERE group_id = $1) || ' ' ||
		(SELECT count(*) FROM memberships WHERE group_id = $1)`, "0 0 0", club)
	s.state("Book", `SELECT (g.archived_at = $2)::text || ' ' || (m.removed_at = $2)::text FROM groups g JOIN memberships m ON m.group_id = g.id WHERE g.id = $1`,
		"true true", book, s.Now())
	s.state("erin's account", `SELECT u.deletion_status || ' ' || (u.deletion_requested_at = $2)::text || ' ' || u.account_epoch || ' ' ||
		(SELECT string_agg((revoked_at = $2)::text || ':' || alarm_enabled, ',') FROM devices WHERE user_id = u.id) || ' ' ||
		(SELECT string_agg(revoked_reason, ',') FROM sessions WHERE user_id = u.id) FROM users u WHERE u.id = $1`,
		fmt.Sprintf("PENDING true %d true:false ACCOUNT_DELETED", ee+1), e.id, s.Now())
	s.state("erin's deletion job", `SELECT status || ' ' || steps || ' ' || attempts || ' ' || (status_token_hash ~ '^[0-9a-f]{64}$')::text || ' ' ||
		(requested_at = $2)::text || ' ' || auth_subject FROM deletion_jobs WHERE user_id = $1`, "PENDING REAPPLIED 0 true true erin", e.id, s.Now())
	// The hash of a token nobody ever saw differs in every run: the comparison keeps its form (checked above), not its value.
	s.Exec(`UPDATE deletion_jobs SET status_token_hash = 'a token never answered' WHERE user_id = $1`, e.id)
	s.Refuse("alice's phone after the reapply", 401, "SESSION_REVOKED", get("/account/profile", a.auth))

	s.Command("reapply it again", `{"result":{"applied":0,"entries":24}}`, "reapply-revocations", "{journal}")
}

// opsReapplyRestoreScenario: the journal as the export wrote it (alice signs her tablet out, bob leaves Family), a restore
// to before both (the rows put back, the journal's rows gone with it), then reapply-revocations on the other implementation
// ends them again — the tablet's session with the closest reason — and a second run changes nothing.
func opsReapplyRestoreScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	b := signUp(s, "bob", "Bob")
	fam := s.Do("alice creates Family", 201, post("/groups", `{"name":"Family","color":2}`, a.auth, key("opsx-key-0001"))).Field("groupId")
	t := s.Do("alice invites", 201, post("/groups/"+fam+"/invites", `{"maxUses":3}`, a.auth, key("opsx-key-0002"))).Field("token")
	s.Do("bob joins Family", 200, post("/invites/accept", tokenBody(t), b.auth, key("opsx-key-0003")))
	tablet := s.Do("alice signs in a tablet", 201, post("/devices", deviceBody("dev:alice", "inst-alice-02", "ANDROID", "")))
	tab, tabAuth := tablet.Field("device.deviceId"), bearer(tablet.Field("session.sessionToken"))
	// What the restore brings back.
	tabEpoch := s.Stored(`SELECT session_epoch::text FROM devices WHERE id = $1`, tab)
	bobRow := s.Stored(`SELECT membership_epoch || ' ' || share_revision FROM memberships WHERE group_id = $1 AND user_id = $2`, fam, b.id)

	s.Advance(time.Second)
	s.Do("alice signs her tablet out", 204, post("/sessions/revoke", "", tabAuth, key("opsx-key-0004")))
	s.Do("bob leaves Family", 204, del("/groups/"+fam+"/members/me", b.auth, key("opsx-key-0005")))
	s.Housekeeping("the export")
	s.assert("the exported lines", journalLines(s, "revocations-2026-12-22.jsonl"),
		"1 SESSION_REVOKED 2026-12-22T00:00:01Z, 2 MEMBERSHIP_ENDED 2026-12-22T00:00:01Z")
	ended := s.Stored(`SELECT membership_epoch::text FROM memberships WHERE group_id = $1 AND user_id = $2`, fam, b.id)

	// The restore: the rows as they were before both, the journal's rows gone with them; the journal's files stay.
	fields := strings.Fields(bobRow)
	s.Exec(`UPDATE sessions SET revoked_at = NULL, revoked_reason = NULL WHERE device_id = $1`, tab)
	s.Exec(`UPDATE devices SET session_epoch = $2::bigint WHERE id = $1`, tab, tabEpoch)
	s.Exec(`UPDATE memberships SET removed_at = NULL, membership_epoch = $3::bigint, share_revision = $4::bigint WHERE group_id = $1 AND user_id = $2`,
		fam, b.id, fields[0], fields[1])
	s.Exec(`DELETE FROM revocation_journal`)
	s.Do("the tablet's restored session", 200, get("/account/profile", tabAuth))
	s.Switch()

	s.Command("reapply the journal", `{"result":{"applied":2,"entries":2}}`, "reapply-revocations", "{journal}")
	s.state("the tablet's session", `SELECT d.session_epoch || ' ' || s.revoked_reason || ' ' || (s.revoked_at = $2)::text FROM devices d
		JOIN sessions s ON s.device_id = d.id WHERE d.id = $1`, fmt.Sprintf("%d SIGNED_OUT true", mustInt(s, tabEpoch)+1), tab, s.Now())
	s.state("bob's membership", `SELECT membership_epoch || ' ' || (removed_at = $3)::text || ' ' || share_response FROM memberships
		WHERE group_id = $1 AND user_id = $2`, ended+" true false", fam, b.id, s.Now())
	s.Refuse("the tablet after the reapply", 401, "SESSION_REVOKED", get("/account/profile", tabAuth))
	s.Command("reapply it again", `{"result":{"applied":0,"entries":2}}`, "reapply-revocations", "{journal}")
}
