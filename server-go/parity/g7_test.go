//go:build parity

package parity

import (
	"encoding/json"
	"strings"
	"time"
)

// G7 (docs/server-go-plan.md 4.3 "롤백 게이트"): what one implementation writes, the other reads and writes on. The rollback
// direction is GK — the Go server writes, then the Kotlin server takes the same database — and the scenario is cross, so
// it also runs KG and compares both with K and G. Every item the plan lists is written before the switch and used after
// it (server-go/README.md 'G7 롤백 게이트'):
//
//	sync_events, delivery_outbox JSON   the log and the queued pushes the first server wrote: the other serves the log and
//	                                    sends the pushes (its worker reads the payloads)
//	sealed receipts                     the invite's receipt (AES-GCM, AAD of user and key): replayed by the other
//	session refresh replay              the rotated grant the refresh sealed: the lost answer replayed by the other
//	push token cipher and index         the phones' tokens: the other's worker opens them; a sign-in again with the same
//	                                    token finds the same device by its index
//	invite, QR, installation HMAC       the other accepts the invite, approves and completes the pairing by its QR token
//	                                    and poll secret, and finds the phone by its installation ID
//	revocation journal file             the first server's export: the other appends to that day's file and
//	                                    reapply-revocations reads both servers' lines
var g7Part1 = []scenario{
	{name: "rollback-gate", cross: true, run: rollbackGateScenario},
}

func rollbackGateScenario(s *S) {
	s.ForwardedFor(pcAddress)
	a := signUp(s, "alice", "Alice")
	b := signUp(s, "bob", "Bob")
	c := signUp(s, "carol", "Carol")
	pc := s.Do("alice signs in her desktop", 201, post("/devices", deviceBody("dev:alice", "inst-alice-pc", "DESKTOP", `,"alarmEnabled":true`)))
	old := pc.Field("session.sessionToken")
	s.Advance(time.Second)
	refreshed := s.Do("the desktop refreshes", 200, post("/sessions/refresh", "", bearer(old), key("gate-key-0001")))
	fam := s.Do("alice creates Family", 201, post("/groups", `{"name":"Family","color":2}`, a.auth, key("gate-key-0002"))).Field("groupId")
	invite := s.Do("alice invites", 201, post("/groups/"+fam+"/invites", `{"maxUses":3}`, a.auth, key("gate-key-0003")))
	token := invite.Field("token")
	s.state("the invite's receipt is sealed", `SELECT left(response_body, 10) FROM action_receipts WHERE idem_key = 'gate-key-0003'`, "sealed:v1:")
	s.Do("alice's Family alarm", 201, post("/alarms", groupAlarmIn(fam, "Family"), a.auth, key("gate-key-0004")))
	tablet := s.Do("alice signs in a tablet", 201, post("/devices", deviceBody("dev:alice", "inst-alice-02", "ANDROID", "")))
	s.Advance(time.Second)
	s.Do("alice signs her tablet out", 204, post("/sessions/revoke", "", bearer(tablet.Field("session.sessionToken")), key("gate-key-0005")))
	s.Housekeeping("the first server's export")
	s.assert("the first server's journal", journalLines(s, "revocations-2026-12-22.jsonl"), "1 SESSION_REVOKED 2026-12-22T00:00:02Z")
	s.Do("bob joins Family", 200, post("/invites/accept", tokenBody(token), b.auth, key("gate-key-0006")))
	p := newPairing(s, "a PC asks to sign in", 1, false, pcBody("desktop-alice-0002", ""))
	s.state("the pushes the first server queued", `SELECT count(*) || ' ' || string_agg(DISTINCT status, ',') FROM delivery_outbox`, "1 pending")

	s.Switch()
	s.Advance(time.Minute)
	// The rotated grant and the sealed receipt the first server wrote, opened by this one.
	if r := s.Do("the lost refresh answer replayed", 200, post("/sessions/refresh", "", bearer(old), key("gate-key-0001"))); r.Field("sessionToken") != refreshed.Field("sessionToken") {
		s.t.Errorf("%s/%s the refresh replay: another session token", s.mode, s.current().name)
	}
	if got := s.Do("the invite replayed", 201, post("/groups/"+fam+"/invites", `{"maxUses":3}`, a.auth, key("gate-key-0003"))).Field("token"); got != token {
		s.t.Errorf("%s/%s the invite replay: token %q, want %q", s.mode, s.current().name, got, token)
	}
	// The invite's HMAC: carol joins with the token the first server issued.
	s.Do("carol joins Family", 200, post("/invites/accept", tokenBody(token), c.auth, key("gate-key-0009")))
	// The log and the queued pushes (their payloads and the push token ciphers).
	s.assert("bob's log from the start", syncOf(s, "bob's log from the start", "?cursor=0", b.auth).types(), "ALARM_UPSERT")
	s.assert("the pushes sent", pushTokens(s.Drain("the pushes both servers queued")),
		"push-token-bob-000001 ALARM_UPSERT, push-token-carol-000001 ALARM_UPSERT")
	s.state("the queue after the drain", `SELECT string_agg(DISTINCT status, ',') FROM delivery_outbox`, "sent")
	// The pairing's QR token HMAC and poll secret hash.
	s.Do("alice previews the PC", 200, post("/pairings/preview", qrBody(p.qr), a.auth))
	s.wantField("alice approves the PC", s.Do("alice approves the PC", 200, post("/pairings/approve", approveBody(p.qr, p.code, true), a.auth,
		key("gate-key-0007"))), "status", "APPROVED")
	s.wantField("the PC completes", s.Do("the PC completes", 201, post(p.path()+"/complete", "", p.auth())), "device.platform", "DESKTOP")
	// The journal file: this server appends to the first one's day file, and reapply-revocations reads both.
	s.Do("alice signs her desktop out", 204, post("/sessions/revoke", "", bearer(refreshed.Field("sessionToken")), key("gate-key-0008")))
	s.Housekeeping("this server's export")
	s.assert("both servers' journal", journalLines(s, "revocations-2026-12-22.jsonl"),
		"1 SESSION_REVOKED 2026-12-22T00:00:02Z, 2 SESSION_REVOKED 2026-12-22T00:01:02Z")
	s.Command("reapply the journal", `{"result":{"applied":0,"entries":2}}`, "reapply-revocations", "{journal}")
	// The installation ID's HMAC and the push token's index: the phone signs in again as the same device.
	again := s.Do("alice's phone signs in again", 201, post("/devices", deviceBody("dev:alice", "inst-alice-01", "ANDROID",
		`,"alarmEnabled":true,"pushToken":"push-token-alice-000001"`)))
	s.wantField("alice's phone signs in again", again, "device.deviceId", a.device)
	s.state("alice's phone keeps its token", `SELECT count(*)::text FROM devices WHERE user_id = $1 AND push_token_hash IS NOT NULL`, "1", a.id)
}

// pushTokens is a drain's pushes as "token type, …".
func pushTokens(sent []string) string {
	var out []string
	for _, raw := range sent {
		var p struct {
			Token     string `json:"token"`
			EventType string `json:"eventType"`
		}
		if err := json.Unmarshal([]byte(raw), &p); err != nil {
			return "unreadable push: " + raw
		}
		out = append(out, p.Token+" "+p.EventType)
	}
	return strings.Join(out, ", ")
}
