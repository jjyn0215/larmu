//go:build parity

package parity

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"time"
)

// G6 part 3 (docs/server-go-plan.md 5): the housekeeping pass (Housekeeping.kt runOnce, service/housekeeping.go) — the
// retention statements at their edges, the revocation journal's export and its files' pruning, the legacy receipt seal once
// per process, the pairings' expiry. The harness runs a pass when it says (S.Housekeeping); each retention rule is checked
// at the last instant that keeps its rows and a millisecond later (edge), every count recorded so that the comparison holds
// the states between the passes, and the journal directory (one per run, kept across a switch) after each pass.
var g6Part3 = []scenario{
	{name: "housekeeping-records", cross: true, run: housekeepingRecordsScenario},
	{name: "housekeeping-sessions", cross: true, run: housekeepingSessionsScenario},
	{name: "housekeeping-outbox", cross: true, run: housekeepingOutboxScenario},
	{name: "housekeeping-occurrences", cross: true, run: housekeepingOccurrencesScenario},
	{name: "housekeeping-journal", cross: true, run: housekeepingJournalScenario},
	{name: "housekeeping-legacy-receipts", cross: true, run: housekeepingLegacyReceiptsScenario},
	{name: "housekeeping-pairings", cross: true, run: housekeepingPairingsScenario},
}

const days = 24 * time.Hour

// Housekeeping runs one housekeeping pass on the current implementation (POST /_test/housekeeping: Housekeeping.runOnce at
// the scenario's clock, REVOCATION_JOURNAL_DIR the run's directory) and records it as one exchange: what the journal
// directory holds after it (journalListing). The pass's counts are Go's only (Kotlin logs them) and are not compared.
func (s *S) Housekeeping(label string) {
	s.t.Helper()
	s.current().call(s.t, "/_test/housekeeping", map[string]string{})
	s.log = append(s.log, Exchange{Label: label, Method: "HOUSEKEEPING", Path: "/_test/housekeeping", Status: 200, RespBody: journalListing(s)})
}

// journalListing is the run's journal directory: each entry by name, a regular file with its content, a directory as
// "name/", a link as "name -> target"; "<no directory>" before the first export made it.
func journalListing(s *S) string {
	s.t.Helper()
	entries, err := os.ReadDir(s.journal)
	if os.IsNotExist(err) {
		return "<no directory>"
	} else if err != nil {
		s.t.Fatal(err)
	}
	var b strings.Builder
	for _, e := range entries { // sorted by name
		p := filepath.Join(s.journal, e.Name())
		switch {
		case e.Type()&os.ModeSymlink != 0:
			target, err := os.Readlink(p)
			if err != nil {
				s.t.Fatal(err)
			}
			fmt.Fprintf(&b, "%s -> %s\n", e.Name(), target)
		case e.IsDir():
			fmt.Fprintf(&b, "%s/\n", e.Name())
		default:
			content, err := os.ReadFile(p)
			if err != nil {
				s.t.Fatal(err)
			}
			fmt.Fprintf(&b, "%s:\n%s", e.Name(), content)
		}
	}
	return b.String()
}

// journalNames is the journal directory's entry names, space-separated, for asserting what a pass kept.
func journalNames(s *S) string {
	s.t.Helper()
	entries, err := os.ReadDir(s.journal)
	if os.IsNotExist(err) {
		return "<no directory>"
	} else if err != nil {
		s.t.Fatal(err)
	}
	names := make([]string, 0, len(entries))
	for _, e := range entries {
		names = append(names, e.Name())
	}
	return strings.Join(names, " ")
}

// state records one database summary (a query → text, as S.Stored) as an exchange and asserts it: the comparison then
// holds the state between two passes, not only the final one.
func (s *S) state(label, query, want string, args ...any) {
	s.t.Helper()
	got := s.Stored(query, args...)
	s.log = append(s.log, Exchange{Label: label, Method: "STATE", Path: "/_test/state", Status: 200, RespBody: got})
	s.assert(label, got, want)
}

// note records one database value as an exchange without asserting it: a random ID whose row a pass deletes, so that the
// normalizer still names it (and what is derived from it, as a browser's CSRF token from its session ID).
func (s *S) note(label, query string, args ...any) {
	s.t.Helper()
	s.log = append(s.log, Exchange{Label: label, Method: "STATE", Path: "/_test/state", Status: 200, RespBody: s.Stored(query, args...)})
}

// check is one count a retention edge reads: query (with args) → the count as text.
type check struct {
	name  string
	query string
	args  []any
}

func count(name, query string, args ...any) check { return check{name, query, args} }

// edge runs a pass at `at`, the last instant at which a retention rule keeps its rows, and another a millisecond later. The
// rows each `ends` check counts are there before (a count above zero) and still all there after the first pass, and all
// gone after the second; what each `keeps` check counts does not change. Every count is recorded (S.state).
func edge(s *S, label string, at time.Time, ends, keeps []check) {
	s.t.Helper()
	advanceTo(s, at)
	before := map[string]string{}
	for _, c := range append(append([]check(nil), ends...), keeps...) {
		before[c.name] = s.Stored(c.query, c.args...)
	}
	for _, c := range ends {
		if before[c.name] == "0" {
			s.t.Errorf("%s/%s %s: no rows for %s before the edge", s.mode, s.current().name, label, c.name)
		}
	}
	s.Housekeeping(label + ", at the edge")
	for _, c := range append(append([]check(nil), ends...), keeps...) {
		s.state(label+", at the edge: "+c.name, c.query, before[c.name], c.args...)
	}
	s.Advance(time.Millisecond)
	s.Housekeeping(label + ", past the edge")
	for _, c := range ends {
		s.state(label+", past the edge: "+c.name, c.query, "0", c.args...)
	}
	for _, c := range keeps {
		s.state(label+", past the edge: "+c.name, c.query, before[c.name], c.args...)
	}
}

// advanceTo moves the scenario clock forward to t.
func advanceTo(s *S, t time.Time) {
	s.t.Helper()
	if t.Before(s.Now()) {
		s.t.Fatalf("clock to %s from %s", t, s.Now())
	}
	s.Advance(t.Sub(s.Now()))
}

// storedAt is one timestamptz the database holds (column, then the rest of the query), at the clock's millisecond.
func storedAt(s *S, column, from string, args ...any) time.Time {
	s.t.Helper()
	v := s.Stored("SELECT to_char("+column+" AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.MS\"Z\"') "+from, args...)
	t, err := time.Parse(time.RFC3339Nano, v)
	if err != nil {
		s.t.Fatalf("%s %s: %q: %v", column, from, v, err)
	}
	return t
}

// housekeepingRecordsScenario: alice's first writes (a receipt each, the sync events, the import) go 30 days after they
// were made, raising her event floor to the last event that went; the ACK and the expired export (and the later receipt)
// 30 days after theirs; the audit rows and her phone's alarms (no request since its sign-in) 90 days after.
func housekeepingRecordsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	first := s.Now()
	morning := s.Do("alice creates Morning", 201, post("/alarms", personal("Morning", daily), a.auth, key("hkr-key-0001"))).Field("definition.alarmId")
	importFixed(s, a, "hkr-key-0002")
	upsert := ""
	for _, e := range syncOf(s, "alice's log", "", a.auth).Events {
		if e.AggregateID == morning {
			upsert = e.EventID
		}
	}
	s.Advance(time.Second)
	later := s.Now()
	counted(s, s.Do("alice's phone applied Morning", 200, post("/sync/acks", ackOf(upsert, "APPLIED", ""), a.auth)), "the ack", "1/0/0/0")
	reauth(s, "alice signs in again", "alice", a)
	s.Do("alice exports", 202, post("/account/export", "", a.auth, key("hkr-key-0003")))
	exports := `SELECT string_agg(status, ' ') FROM export_jobs`
	s.Housekeeping("the pass makes the export")
	s.state("the export after the first pass", exports, "READY")
	s.Advance(15*time.Minute + time.Millisecond)
	s.Housekeeping("the pass expires the export")
	s.state("the export past its window", exports, "EXPIRED")
	s.state("alice's event floor before any event went", `SELECT event_floor::text FROM users WHERE id = $1`, "0", a.id)
	s.Switch()

	floor := s.Stored(`SELECT max(event_seq)::text FROM sync_events WHERE created_at <= $1`, first)
	edge(s, "30 days after the first writes", first.Add(30*days),
		[]check{
			count("the first writes' receipts", `SELECT count(*)::text FROM action_receipts WHERE created_at <= $1`, first),
			count("the first writes' events", `SELECT count(*)::text FROM sync_events WHERE created_at <= $1`, first),
			count("the import", `SELECT count(*)::text FROM imports WHERE created_at <= $1`, first),
		},
		[]check{
			count("the later receipt", `SELECT count(*)::text FROM action_receipts WHERE created_at > $1`, first),
			count("the later events", `SELECT count(*)::text FROM sync_events WHERE created_at > $1`, first),
			count("the acks", `SELECT count(*)::text FROM delivery_acks`),
			count("the expired export", `SELECT count(*)::text FROM export_jobs`),
		})
	s.state("alice's event floor after her first events went", `SELECT event_floor::text FROM users WHERE id = $1`, floor, a.id)
	s.Switch()

	edge(s, "30 days after the ack", later.Add(30*days),
		[]check{
			count("the ack", `SELECT count(*)::text FROM delivery_acks WHERE received_at <= $1`, later),
			count("the expired export", `SELECT count(*)::text FROM export_jobs WHERE status = 'EXPIRED' AND requested_at <= $1`, later),
			count("the later receipt", `SELECT count(*)::text FROM action_receipts WHERE created_at <= $1`, later),
		},
		[]check{
			count("the audit", `SELECT count(*)::text FROM audit_events`),
			count("the phone's alarms", `SELECT count(*)::text FROM devices WHERE alarm_enabled AND push_token_hash IS NOT NULL`),
		})

	// Her phone made no request after its sign-in that touched it (a session is touched once 5 minutes have passed), so its alarms
	// end with the sign-in's audit rows, 90 days on.
	edge(s, "90 days after the sign-in", first.Add(90*days),
		[]check{
			count("the sign-in's audit rows", `SELECT count(*)::text FROM audit_events WHERE at <= $1`, first),
			count("the phone's alarms", `SELECT count(*)::text FROM devices WHERE revoked_at IS NULL AND alarm_enabled AND last_seen_at <= $1`, first),
		},
		[]check{
			count("the later audit rows", `SELECT count(*)::text FROM audit_events WHERE at > $1`, first),
			count("the devices", `SELECT count(*)::text FROM devices`),
		})
	s.state("the phone after 90 days", `SELECT alarm_enabled::text || ':' || (push_token_cipher IS NULL)::text || ':' ||
		(push_token_hash IS NULL)::text FROM devices WHERE id = $1`, "false:true:true", a.device)
}

// housekeepingSessionsScenario: a refreshed desktop session's sealed answer goes 2 minutes after the refresh; a removed
// tablet's address a day after its removal (the removal's journal entry exported on the way); a lapsed browser's ringer at
// its session's end; the removed browser 30 days after its removal and the lapsed one 30 days after its end; the desktop's
// and the phone's alarms 90 days after each was last seen.
func housekeepingSessionsScenario(s *S) {
	s.Do("enroll alice", 200, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
	pc := s.Do("alice signs in a desktop", 201, post("/devices", deviceBody("dev:alice", "inst-alice-pc", "DESKTOP", `,"alarmEnabled":true`)))
	phone := s.Do("alice signs in a phone", 201, post("/devices", deviceBody("dev:alice", "inst-alice-01", "ANDROID",
		`,"alarmEnabled":true,"pushToken":"push-token-alice-000001"`)))
	tab := s.Do("alice signs in a tablet", 201, post("/devices", deviceBody("dev:alice", "inst-alice-02", "ANDROID",
		`,"alarmEnabled":true,"pushToken":"push-token-alice-000002"`)))
	pcID, phoneID := pc.Field("device.deviceId"), phone.Field("device.deviceId")
	phoneAuth := bearer(phone.Field("session.sessionToken"))
	s.Advance(time.Second)
	refreshed := s.Now()
	s.Do("the desktop refreshes", 200, post("/sessions/refresh", "", bearer(pc.Field("session.sessionToken")), key("hks-key-0001")))
	edge(s, "2 minutes after the refresh", refreshed.Add(2*time.Minute),
		[]check{count("the refreshed session's answer", `SELECT count(*)::text FROM sessions WHERE rotated_grant IS NOT NULL AND revoked_at <= $1`, refreshed)},
		[]check{count("the sessions", `SELECT count(*)::text FROM sessions`)})

	s.Advance(time.Second)
	removed := s.Now()
	s.Do("the phone removes the tablet", 204, del("/devices/"+tab.Field("device.deviceId"), phoneAuth, key("hks-key-0002")))
	s.Switch()
	edge(s, "a day after the tablet's removal", removed.Add(days),
		[]check{count("the removed tablet's address", `SELECT count(*)::text FROM devices WHERE revoked_at <= $1 AND push_token_hash IS NOT NULL`, removed)},
		[]check{count("the live addresses", `SELECT count(*)::text FROM devices WHERE revoked_at IS NULL AND push_token_hash IS NOT NULL`)})

	s.Advance(time.Second)
	w1 := browser(s, "alice's first browser", "dev:alice")
	s.Advance(time.Second)
	s.Do("the phone removes the first browser", 204, del("/devices/"+w1.device, phoneAuth, key("hks-key-0003")))
	ended := s.Now()
	s.Advance(time.Second)
	w2 := browser(s, "alice's second browser", "dev:alice")
	s.Do("the second browser rings", 200, put("/devices/"+w2.device+"/ringer", `{"enabled":true}`, w2.unsafe("hks-key-0004")...))
	lapse := storedAt(s, "expires_at", "FROM sessions WHERE device_id = $1", w2.device)
	s.note("the browsers' sessions", `SELECT string_agg(s.id::text, ' ' ORDER BY s.created_at) FROM sessions s JOIN devices d ON d.id = s.device_id
		WHERE d.platform = 'WEB'`)
	browsers := count("the browsers", `SELECT count(*)::text FROM devices WHERE platform = 'WEB'`)
	// A ringer needs a live session (expires_at > now): at the session's end exactly it is gone.
	edge(s, "the second browser's session lapses", lapse.Add(-time.Millisecond),
		[]check{count("the second browser's ringer", `SELECT count(*)::text FROM devices WHERE ringer_enabled_at IS NOT NULL`)},
		[]check{browsers})
	s.Switch()

	edge(s, "30 days after the first browser's removal", ended.Add(30*days),
		[]check{
			count("the removed browser", `SELECT count(*)::text FROM devices WHERE id = $1`, w1.device),
			count("its session", `SELECT count(*)::text FROM sessions WHERE device_id = $1`, w1.device),
		},
		[]check{count("the lapsed browser's session", `SELECT count(*)::text FROM sessions WHERE device_id = $1`, w2.device)})
	edge(s, "30 days after the second browser's end", lapse.Add(30*days),
		[]check{
			count("the lapsed browser", `SELECT count(*)::text FROM devices WHERE id = $1`, w2.device),
			count("its session", `SELECT count(*)::text FROM sessions WHERE device_id = $1`, w2.device),
		},
		[]check{count("the native devices", `SELECT count(*)::text FROM devices WHERE platform <> 'WEB'`)})

	// The desktop was last seen at its sign-in (its refresh came within 5 minutes), the phone at its last removal.
	pcSeen := storedAt(s, "last_seen_at", "FROM devices WHERE id = $1", pcID)
	phoneSeen := storedAt(s, "last_seen_at", "FROM devices WHERE id = $1", phoneID)
	s.assert("the desktop last seen at its sign-in", pcSeen.Format(time.RFC3339Nano), start.Format(time.RFC3339Nano))
	if !pcSeen.Before(phoneSeen) {
		s.t.Fatalf("%s: the desktop last seen %s, the phone %s", s.mode, pcSeen, phoneSeen)
	}
	alarmsOn := `SELECT count(*)::text FROM devices WHERE id = $1 AND alarm_enabled`
	edge(s, "90 days after the desktop was seen", pcSeen.Add(90*days),
		[]check{count("the desktop's alarms", alarmsOn, pcID)},
		[]check{count("the phone's alarms", alarmsOn, phoneID)})
	edge(s, "90 days after the phone was seen", phoneSeen.Add(90*days),
		[]check{
			count("the phone's alarms", alarmsOn, phoneID),
			count("the phone's address", `SELECT count(*)::text FROM devices WHERE id = $1 AND push_token_hash IS NOT NULL`, phoneID),
		},
		[]check{count("the native devices", `SELECT count(*)::text FROM devices WHERE platform <> 'WEB'`)})
}

// housekeepingOutboxScenario: the sent and the dead deliveries go 7 days after they were queued; one waiting for its
// retry, queued at the same instant, stays. Each write reaches one device (actorOf), so the claim order is the writes'.
func housekeepingOutboxScenario(s *S) {
	people := []person{signUp(s, "alice", "Alice"), signUp(s, "bob", "Bob"), signUp(s, "carol", "Carol")}
	actors := []([2]string){actorOf(s, "alice"), actorOf(s, "bob"), actorOf(s, "carol")}
	s.PushResults(map[string][]string{"push-token-bob-000001": {"RETRY:UNAVAILABLE"}, "push-token-carol-000001": {"DEAD_TOKEN:UNREGISTERED"}})
	s.Advance(time.Second)
	queued := s.Now()
	for i, w := range actors {
		s.Do(fmt.Sprintf("member %d creates Morning", i+1), 201, post("/alarms", personal("Morning", daily), w, key(fmt.Sprintf("hko-key-%04d", i+1))))
	}
	s.Advance(time.Second)
	s.Drain("the pass")
	s.assert("the rows after the pass", outbox(s), "sent/1 retry:UNAVAILABLE/1 dead:UNREGISTERED/1")
	s.Switch()
	edge(s, "7 days after the deliveries", queued.Add(7*days),
		[]check{count("the finished deliveries", `SELECT count(*)::text FROM delivery_outbox WHERE status IN ('sent', 'dead') AND created_at <= $1`, queued)},
		[]check{count("the delivery waiting for its retry", `SELECT count(*)::text FROM delivery_outbox WHERE status = 'retry' AND created_at <= $1`, queued)})
	s.state("bob's address after the edge", `SELECT (push_token_hash IS NOT NULL)::text FROM devices WHERE id = $1`, "true", people[1].device)
}

// housekeepingOccurrencesScenario: alice's group snooze reaches bob, whose phone never applies it: the effect expires at
// its expiry exactly; the occurrence, with its member states and the effect, goes 30 days after its own expiry.
func housekeepingOccurrencesScenario(s *S) {
	fam, a, b, _, _ := family(s)
	gid := s.Do("alice creates Family's alarm", 201, post("/alarms", groupAlarmIn(fam, "Family"), a.auth, key("hkc-key-0001"))).Field("definition.alarmId")
	for i, p := range []person{a, b} {
		base := baseOf(s.Do(fmt.Sprintf("member %d reads the alarm", i+1), 200, get("/alarms/"+gid, p.auth)))
		s.Advance(time.Second)
		s.Do(fmt.Sprintf("member %d consents", i+1), 200, put("/alarms/"+gid+"/participation", participation(true, 5, cg, cg, true, true, base,
			`,"consentConfirmed":true`), p.auth, key(fmt.Sprintf("hkc-key-%04d", 2+i))))
		s.Do(fmt.Sprintf("member %d shares", i+1), 200, put("/groups/"+fam+"/members/me/sharing", `{"shareResponse":true,"baseShareRevision":"0"}`,
			p.auth, key(fmt.Sprintf("hkc-key-%04d", 4+i))))
	}
	o := occ(s, gid, "2026-12-22T22:30:00Z")
	at(s, "2026-12-22T22:30:10Z")
	s.Do("bob's phone rings", 200, post("/sync/acks", executionReport(o, gid, "1", "2026-12-22T22:30:00Z", "RINGING", 1,
		`,"ringingCycleId":"cycle-b1","startedAt":"2026-12-22T22:30:00Z"`), b.auth))
	at(s, "2026-12-22T22:30:20Z")
	acted(s, s.Do("alice snoozes the group", 200, post("/occurrences/"+o+"/actions", action(aid(1), "SNOOZE", cg, "0", "2026-12-22T22:30:20Z",
		"2026-12-22T22:35:20Z"), a.auth, key("hkc-key-0006"))), "alice's group snooze", "SNOOZED/1 ACCEPTED 1/0")
	s.Switch()

	expires := storedAt(s, "expires_at", "FROM remote_effects")
	effects := count("the effects", `SELECT count(*)::text FROM remote_effects`)
	edge(s, "the effect's expiry", expires.Add(-time.Millisecond),
		[]check{count("the pending effect", `SELECT count(*)::text FROM remote_effects WHERE status = 'PENDING' AND expires_at <= $1`, expires)},
		[]check{effects})
	s.state("the effect after its expiry", `SELECT status || ':' || (updated_at = $1)::text FROM remote_effects`, "EXPIRED:true", expires)
	s.Switch()

	gone := storedAt(s, "expires_at", "FROM occurrences WHERE id = $1", o)
	edge(s, "30 days after the occurrence's expiry", gone.Add(30*days),
		[]check{
			count("the occurrence", `SELECT count(*)::text FROM occurrences WHERE id = $1`, o),
			count("its member states", `SELECT count(*)::text FROM member_states WHERE occurrence_id = $1`, o),
			effects,
		},
		[]check{count("the alarms", `SELECT count(*)::text FROM alarms`)})
}

// journalLines is each line of a journal file as "seq kind at", for asserting what an export wrote.
func journalLines(s *S, name string) string {
	s.t.Helper()
	content, err := os.ReadFile(filepath.Join(s.journal, name))
	if err != nil {
		return "<" + err.Error() + ">"
	}
	var out []string
	for _, line := range strings.Split(strings.TrimSuffix(string(content), "\n"), "\n") {
		var e struct {
			Seq  *int64  `json:"seq"`
			Kind *string `json:"kind"`
			At   *string `json:"at"`
		}
		if err := json.Unmarshal([]byte(line), &e); err != nil || e.Seq == nil || e.Kind == nil || e.At == nil {
			out = append(out, fmt.Sprintf("<%q: %v>", line, err))
			continue
		}
		out = append(out, fmt.Sprintf("%d %s %s", *e.Seq, *e.Kind, *e.At))
	}
	return strings.Join(out, ", ")
}

// housekeepingJournalScenario: the revocation journal exported to one file per UTC day of the entries' time (the instant
// written as Instant.toString: no fraction on a whole second), appended to by the other implementation; the rows go once
// exported and 90 days old, a day's file once the day's end is 90 days past; files that are not a day's regular file stay.
func housekeepingJournalScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	b := signUp(s, "bob", "Bob")
	fam := s.Do("alice creates Family", 201, post("/groups", `{"name":"Family","color":2}`, a.auth, key("hkj-key-0001"))).Field("groupId")
	t := s.Do("alice invites", 201, post("/groups/"+fam+"/invites", `{"maxUses":3}`, a.auth, key("hkj-key-0002"))).Field("token")
	s.Do("bob joins Family", 200, post("/invites/accept", tokenBody(t), b.auth, key("hkj-key-0003")))
	aTab := s.Do("alice signs in a tablet", 201, post("/devices", deviceBody("dev:alice", "inst-alice-02", "ANDROID", ""))).Field("device.deviceId")
	bTab := s.Do("bob signs in a tablet", 201, post("/devices", deviceBody("dev:bob", "inst-bob-02", "ANDROID", ""))).Field("device.deviceId")
	s.Housekeeping("nothing to export yet")
	s.assert("no journal directory yet", journalNames(s), "<no directory>")

	at(s, "2026-12-22T23:59:59.250Z")
	s.Do("alice removes her tablet", 204, del("/devices/"+aTab, a.auth, key("hkj-key-0004")))
	at(s, "2026-12-23T00:00:00Z")
	s.Do("bob leaves Family", 204, del("/groups/"+fam+"/members/me", b.auth, key("hkj-key-0005")))
	s.Housekeeping("the first export")
	s.assert("the files of the first export", journalNames(s), "revocations-2026-12-22.jsonl revocations-2026-12-23.jsonl")
	s.assert("the first day's lines", journalLines(s, "revocations-2026-12-22.jsonl"), "1 DEVICE_REVOKED 2026-12-22T23:59:59.250Z")
	s.assert("the second day's lines", journalLines(s, "revocations-2026-12-23.jsonl"), "2 MEMBERSHIP_ENDED 2026-12-23T00:00:00Z")
	s.state("the rows after the first export", `SELECT count(*)::text FROM revocation_journal WHERE exported_at IS NULL`, "0")

	// What else is in the directory: none of it is a day's regular file but the old one.
	write := func(name, content string) {
		s.t.Helper()
		if err := os.WriteFile(filepath.Join(s.journal, name), []byte(content), 0o600); err != nil {
			s.t.Fatal(err)
		}
	}
	write("notes.txt", "not a journal\n")
	write("revocations-2026-12-22.jsonl.bak", "a copy\n")
	write("revocations-2026-02-30.jsonl", "no such day\n")
	write("revocations-2026-12-01.jsonl", "an old day\n")
	if err := os.Mkdir(filepath.Join(s.journal, "revocations-2026-12-20.jsonl"), 0o700); err != nil {
		s.t.Fatal(err)
	}
	if err := os.Symlink("notes.txt", filepath.Join(s.journal, "revocations-2026-12-19.jsonl")); err != nil {
		s.t.Fatal(err)
	}
	s.Switch()

	at(s, "2026-12-23T00:00:01Z")
	s.Do("bob removes his tablet", 204, del("/devices/"+bTab, b.auth, key("hkj-key-0006")))
	s.Housekeeping("the other server appends")
	s.assert("the second day's lines, appended", journalLines(s, "revocations-2026-12-23.jsonl"),
		"2 MEMBERSHIP_ENDED 2026-12-23T00:00:00Z, 3 DEVICE_REVOKED 2026-12-23T00:00:01Z")
	at(s, "2026-12-23T00:00:02Z")
	reauth(s, "bob signs in again", "bob", b)
	s.Do("bob deletes his account", 202, post("/account/deletion", `{"confirm":true}`, b.auth, key("hkj-key-0007")))
	// Past the push grace the purge does not wait for the queue.
	s.Advance(10 * time.Minute)
	completed := s.Now()
	s.Housekeeping("the pass purges bob's account")
	s.state("bob's deletion", `SELECT status || ':' || (completed_at = $1)::text FROM deletion_jobs`, "COMPLETED:true", completed)
	s.state("the rows after the purge", `SELECT count(*)::text FROM revocation_journal WHERE exported_at IS NULL`, "0")
	// The request ended bob's last device (removed) and journaled the deletion, both at the request.
	s.assert("the second day's lines after the deletion", journalLines(s, "revocations-2026-12-23.jsonl"),
		"2 MEMBERSHIP_ENDED 2026-12-23T00:00:00Z, 3 DEVICE_REVOKED 2026-12-23T00:00:01Z, 4 DEVICE_REVOKED 2026-12-23T00:00:02Z, "+
			"5 ACCOUNT_DELETED 2026-12-23T00:00:02Z")
	s.Switch()

	strays := "notes.txt revocations-2026-02-30.jsonl"
	day := func(d string) string { return " revocations-2026-12-" + d + ".jsonl" }
	names := func(label, want string) { s.t.Helper(); s.assert(label, journalNames(s), want) }
	at(s, "2027-03-01T23:59:59.999Z")
	s.Housekeeping("the day before the old file's end")
	names("the files the day before the old file's end", strays+day("01")+day("19")+day("20")+day("22")+day("22")+".bak"+day("23"))
	at(s, "2027-03-02T00:00:00Z")
	s.Housekeeping("90 days after the old file's day ended")
	names("the files 90 days after the old file's day ended", strays+day("19")+day("20")+day("22")+day("22")+".bak"+day("23"))

	journalRow := func(at string) check {
		return count("the entry of "+at, `SELECT count(*)::text FROM revocation_journal WHERE at = $1`, mustInstant(s, at))
	}
	rows := count("the journal rows", `SELECT count(*)::text FROM revocation_journal`)
	edge(s, "90 days after alice's removal", mustInstant(s, "2027-03-22T23:59:59.250Z"),
		[]check{journalRow("2026-12-22T23:59:59.250Z")},
		[]check{journalRow("2026-12-23T00:00:00Z")})
	names("the files 90 days after alice's removal", strays+day("19")+day("20")+day("22")+day("22")+".bak"+day("23"))
	// The first day's file goes when its day's end is 90 days past, the second day's first entry a millisecond later.
	edge(s, "90 days after the first day ended", mustInstant(s, "2027-03-22T23:59:59.999Z"),
		nil, []check{journalRow("2026-12-23T00:00:00Z")})
	names("the files 90 days after the first day ended", strays+day("19")+day("20")+day("22")+".bak"+day("23"))
	edge(s, "90 days after bob left", mustInstant(s, "2027-03-23T00:00:00Z"),
		[]check{journalRow("2026-12-23T00:00:00Z")},
		[]check{journalRow("2026-12-23T00:00:01Z")})
	edge(s, "90 days after bob's removal", mustInstant(s, "2027-03-23T00:00:01Z"),
		[]check{journalRow("2026-12-23T00:00:01Z")},
		[]check{journalRow("2026-12-23T00:00:02Z")})
	edge(s, "90 days after bob's deletion request", mustInstant(s, "2027-03-23T00:00:02Z"),
		[]check{journalRow("2026-12-23T00:00:02Z")},
		[]check{count("bob's deletion", `SELECT count(*)::text FROM deletion_jobs`)})
	edge(s, "90 days after bob's deletion", completed.Add(90*days),
		[]check{count("bob's deletion", `SELECT count(*)::text FROM deletion_jobs WHERE completed_at <= $1`, completed)},
		nil)
	s.state("no journal rows left", rows.query, "0")
	names("the files after the last entry went", strays+day("19")+day("20")+day("22")+".bak"+day("23"))
	at(s, "2027-03-23T23:59:59.999Z")
	s.Housekeeping("the day before the second day's file ends")
	names("the files the day before the second day's file ends", strays+day("19")+day("20")+day("22")+".bak"+day("23"))
	at(s, "2027-03-24T00:00:00Z")
	s.Housekeeping("90 days after the second day ended")
	names("the files 90 days after the second day ended", strays+day("19")+day("20")+day("22")+".bak")
}

// mustInstant parses an RFC 3339 instant of the scenario.
func mustInstant(s *S, v string) time.Time {
	s.t.Helper()
	t, err := time.Parse(time.RFC3339Nano, v)
	if err != nil {
		s.t.Fatal(err)
	}
	return t
}

// housekeepingLegacyReceiptsScenario: receipts kept in clear before the seal existed (an invite's answer, with its token)
// are sealed by the first pass of a process — and replay as before — and not looked for again by that process: a receipt
// put back in clear later stays so until the next process's first pass.
func housekeepingLegacyReceiptsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	fam := s.Do("alice creates Family", 201, post("/groups", `{"name":"Family","color":2}`, a.auth, key("hkl-key-0001"))).Field("groupId")
	first := s.Do("alice invites", 201, post("/groups/"+fam+"/invites", `{"maxUses":3}`, a.auth, key("hkl-key-0002")))
	second := s.Do("alice invites again", 201, post("/groups/"+fam+"/invites", `{"maxUses":2}`, a.auth, key("hkl-key-0003")))
	stored := `SELECT CASE WHEN response_body LIKE 'sealed:v1:%' THEN 'sealed' WHEN response_body = $2 THEN 'clear' ELSE 'other' END
		FROM action_receipts WHERE idem_key = $1`
	s.state("the first invite's receipt as written", stored, "sealed", "hkl-key-0002", first.Body)
	inClear := func(k string, r Resp) {
		s.t.Helper()
		s.Exec(`UPDATE action_receipts SET response_body = $2 WHERE idem_key = $1`, k, r.Body)
		s.state("the receipt "+k+" in clear", stored, "clear", k, r.Body)
	}
	replay := func(label, k string, r Resp, body string) {
		s.t.Helper()
		got := s.Do(label, 201, post("/groups/"+fam+"/invites", body, a.auth, key(k)))
		if got.Body != r.Body || got.Header.Get("Idempotency-Replayed") != "true" {
			s.t.Errorf("%s/%s %s: %s (replayed %q), want %s replayed", s.mode, s.current().name, label, got.Body,
				got.Header.Get("Idempotency-Replayed"), r.Body)
		}
	}
	inClear("hkl-key-0002", first)
	replay("the clear receipt replays", "hkl-key-0002", first, `{"maxUses":3}`)
	s.Switch()

	s.Housekeeping("the process's first pass seals it")
	s.state("the first invite's receipt after the first pass", stored, "sealed", "hkl-key-0002", first.Body)
	replay("the sealed receipt replays", "hkl-key-0002", first, `{"maxUses":3}`)
	inClear("hkl-key-0003", second)
	s.Housekeeping("the same process's next pass")
	s.state("the second invite's receipt after the next pass", stored, "clear", "hkl-key-0003", second.Body)
	s.Switch()

	s.Housekeeping("the next process's first pass")
	s.state("the second invite's receipt after the next process's pass", stored, "sealed", "hkl-key-0003", second.Body)
	replay("the second receipt replays", "hkl-key-0003", second, `{"maxUses":2}`)
}

// housekeepingPairingsScenario: open pairings (pending, scanned, approved) end as EXPIRED at their expiry exactly, the
// state each was in kept as the reason and audited with its approver; the rows go 24 hours after they were made.
func housekeepingPairingsScenario(s *S) {
	s.ForwardedFor(pcAddress)
	alice := signUp(s, "alice", "Alice")
	made := s.Now()
	p1 := newPairing(s, "a PC asks", 1, false, pcBody("desktop-alice-0001", ""))
	p2 := newPairing(s, "a second PC asks", 2, false, pcBody("desktop-alice-0002", ""))
	p3 := newPairing(s, "a third PC asks", 3, false, pcBody("desktop-alice-0003", ""))
	s.Do("alice previews the second", 200, post("/pairings/preview", qrBody(p2.qr), alice.auth))
	s.Do("alice previews the third", 200, post("/pairings/preview", qrBody(p3.qr), alice.auth))
	s.Do("alice approves the third", 200, post("/pairings/approve", approveBody(p3.qr, p3.code, true), alice.auth, key("hkp-key-0001")))
	s.Switch()

	expires := made.Add(2 * time.Minute)
	reasons := `SELECT string_agg(status || ':' || coalesce(closed_reason, '-') || ':' || (closed_at = $1)::text, ' '
		ORDER BY coalesce(closed_reason, status)) FROM device_pairings`
	edge(s, "the pairings' expiry", expires.Add(-time.Millisecond),
		[]check{count("the open pairings", `SELECT count(*)::text FROM device_pairings WHERE status IN ('PENDING', 'SCANNED', 'APPROVED') AND expires_at <= $1`, expires)},
		[]check{count("the pairings", `SELECT count(*)::text FROM device_pairings`)})
	s.state("the pairings after their expiry", reasons, "EXPIRED:APPROVED:true EXPIRED:PENDING:true EXPIRED:SCANNED:true", expires)
	s.state("the expiries' audit", `SELECT string_agg(result || ':' || (actor_ref IS NULL)::text || ':' || target_type, ' ' ORDER BY result)
		FROM audit_events WHERE action = 'PAIRING_EXPIRE'`, "APPROVED:false:pairing PENDING:true:pairing SCANNED:false:pairing")
	s.Refuse("the first PC's status after its expiry", 410, "PAIRING_EXPIRED", get(p1.path()+"?wait=0", p1.auth()))
	s.Refuse("the third PC completes too late", 410, "PAIRING_EXPIRED", post(p3.path()+"/complete", "", p3.auth()))
	s.Switch()

	edge(s, "24 hours after the pairings were made", made.Add(24*time.Hour),
		[]check{count("the pairings", `SELECT count(*)::text FROM device_pairings WHERE created_at <= $1`, made)},
		[]check{count("the expiries' audit", `SELECT count(*)::text FROM audit_events WHERE action = 'PAIRING_EXPIRE'`)})
}
