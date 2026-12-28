//go:build parity

package parity

import (
	"encoding/json"
	"fmt"
	"strings"
	"time"
)

// G5 part 2 (docs/server-go-plan.md 5): the event stream GET /events (Routes.kt:599-670 streamEvents) and its LISTEN
// wake-ups (Worker.kt Listener, Events.kt SyncHub). Both test servers listen on their database (ParityServer.kt, hooks.go).
// A wake is asynchronous, so every step waits for the frames it must bring (S.Open, Stream.Next) and the transcript holds
// them in that order; heartbeats depend on the wall clock and are counted, not recorded (stream_test.go).
//
// The shards are shared (64 of each), so a scenario keeps to one group and never changes another user's devices while a
// stream is open: a shard two users share would wake the other's stream with a hint of its own.
var g5Part2 = []scenario{
	{name: "events-stream", cross: true, run: eventsStreamScenario},
	{name: "events-sessions", cross: true, run: eventsSessionsScenario},
	{name: "events-limit", cross: true, run: eventsLimitScenario},
	{name: "events-notify-loss", run: eventsNotifyLossScenario},
}

var g5p2Refusals = map[string]string{
	"events without a session":                       "UNAUTHENTICATED",
	"events with a bad cursor, no session":           "UNAUTHENTICATED",
	"events with Last-Event-ID x":                    "INVALID_CURSOR",
	"events with Last-Event-ID 01":                   "INVALID_CURSOR",
	"events with Last-Event-ID -1":                   "INVALID_CURSOR",
	"events with an empty Last-Event-ID":             "INVALID_CURSOR",
	"events with cursor x":                           "INVALID_CURSOR",
	"events with cursor 2^63":                        "INVALID_CURSOR",
	"events with an empty cursor":                    "INVALID_CURSOR",
	"events with a bad Last-Event-ID, a good cursor": "INVALID_CURSOR",
	"events below the floor":                         "FULL_SYNC_REQUIRED",
	"events below the floor, by Last-Event-ID":       "FULL_SYNC_REQUIRED",
	"events below the floor, bad cursor":             "INVALID_CURSOR",
	"events from before the restore":                 "FULL_SYNC_REQUIRED",
	"alice's fourth stream":                          "SSE_LIMIT",
	"a fourth stream from another device":            "SSE_LIMIT",
	"a fourth stream without a session":              "UNAUTHENTICATED",
	"a fourth stream with a bad cursor":              "INVALID_CURSOR",
	"a fourth stream below the floor":                "FULL_SYNC_REQUIRED",
}

func init() {
	for label, code := range g5p2Refusals {
		if old, ok := refusals[label]; ok && old != code {
			panic(fmt.Sprintf("refusal %q has the codes %s and %s", label, old, code))
		}
		refusals[label] = code
	}
}

const (
	devicesHint = "event: user\ndata: {\"kind\":\"DEVICES\"}\n\n"
	groupHint   = "event: group\ndata: {\"kind\":\"GROUP_STATUS\"}\n\n"
)

// logPage is a GET /sync answer kept as text: each event exactly as /sync wrote it, its eventSeq, and the next cursor.
type logPage struct {
	events []string
	seqs   []string
	next   string
}

// logAfter is GET /sync from cursor ("" for the start) as the device of auth reads it.
func logAfter(s *S, label, cursor string, auth [2]string) logPage {
	s.t.Helper()
	query := "?limit=100"
	if cursor != "" {
		query += "&cursor=" + cursor
	}
	r := s.Do(label, 200, get("/sync"+query, auth))
	var page struct {
		Events     []json.RawMessage `json:"events"`
		NextCursor string            `json:"nextCursor"`
		HasMore    bool              `json:"hasMore"`
	}
	if err := json.Unmarshal([]byte(r.Body), &page); err != nil {
		s.t.Fatalf("%s/%s %s: %v: %s", s.mode, s.current().name, label, err, r.Body)
	}
	if page.HasMore {
		s.t.Fatalf("%s/%s %s: more than one page", s.mode, s.current().name, label)
	}
	out := logPage{next: page.NextCursor}
	for _, e := range page.Events {
		var head struct {
			EventSeq string `json:"eventSeq"`
		}
		_ = json.Unmarshal(e, &head)
		out.events = append(out.events, string(e))
		out.seqs = append(out.seqs, head.EventSeq)
	}
	return out
}

// frames is the stream's envelope frames for these events (Routes.kt: id, event: envelope, data the event's JSON text).
func (p logPage) frames() []string {
	out := make([]string, len(p.events))
	for i, e := range p.events {
		out[i] = "id: " + p.seqs[i] + "\nevent: envelope\ndata: " + e + "\n\n"
	}
	return out
}

// expectFrames reads len(want) frames under label and asserts them.
func expectFrames(s *S, st *Stream, label string, want ...string) {
	s.t.Helper()
	s.assert(label, framesOf(st.Next(label, len(want))), framesOf(want))
}

func plus(a []string, b ...string) []string { return append(append([]string(nil), a...), b...) }

// eventsStreamScenario: alice's stream replays her log from the start (the same envelopes as GET /sync, in order, each with
// its eventSeq as the id), then follows it live: her own write, a device change (the devices hint after the envelopes),
// bob's sharing in their group (the group hint), and a resume from Last-Event-ID (it wins over the cursor parameter) or
// from the cursor parameter. The refusals come in Kotlin's order: the session, the cursor, the retained log.
func eventsStreamScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	s.Advance(time.Second)
	fam := s.Do("alice creates Family", 201, post("/groups", `{"name":"Family","color":2}`, a.auth, key("events-key-0001"))).Field("groupId")
	t := s.Do("alice invites bob", 201, post("/groups/"+fam+"/invites", `{"maxUses":1}`, a.auth, key("events-key-0002"))).Field("token")
	s.Advance(time.Second)
	s.Do("bob joins Family", 200, post("/invites/accept", tokenBody(t), b.auth, key("events-key-0003")))
	s.Advance(time.Second)
	s.Do("alice creates Morning", 201, post("/alarms", personal("Morning", daily), a.auth, key("events-key-0004")))
	s.Advance(time.Second)
	s.Do("alice creates Family's alarm", 201, post("/alarms", groupAlarmIn(fam, "Family"), a.auth, key("events-key-0005")))
	s.Switch()

	ev := func(label string, want int, query string, h ...[2]string) Resp {
		s.t.Helper()
		return s.expect(label, want, get("/events"+query, h...))
	}
	ev("events without a session", 401, "")
	ev("events with a bad cursor, no session", 401, "?cursor=x")
	ev("events with Last-Event-ID x", 400, "", a.auth, H("Last-Event-ID", "x"))
	ev("events with Last-Event-ID 01", 400, "", a.auth, H("Last-Event-ID", "01"))
	ev("events with Last-Event-ID -1", 400, "", a.auth, H("Last-Event-ID", "-1"))
	ev("events with an empty Last-Event-ID", 400, "", a.auth, H("Last-Event-ID", ""))
	ev("events with cursor x", 400, "?cursor=x", a.auth)
	ev("events with cursor 2^63", 400, "?cursor=9223372036854775808", a.auth)
	ev("events with an empty cursor", 400, "?cursor=", a.auth)
	ev("events with a bad Last-Event-ID, a good cursor", 400, "?cursor=0", a.auth, H("Last-Event-ID", "x"))

	all := logAfter(s, "alice's log", "", a.auth)
	if len(all.events) == 0 {
		s.t.Fatalf("%s/%s alice's log is empty", s.mode, s.current().name)
	}
	st := s.Open("alice streams from the start", get("/events", a.auth))
	expectFrames(s, st, "alice's log replayed", all.frames()...)
	st.Quiet("nothing more", 300*time.Millisecond)

	s.Advance(time.Second)
	s.Do("alice creates Evening", 201, post("/alarms", personal("Evening", daily), a.auth, key("events-key-0006")))
	evening := logAfter(s, "alice's log after Evening", all.next, a.auth)
	expectFrames(s, st, "Evening on the stream", evening.frames()...)

	s.Advance(time.Second)
	s.Do("alice renames her phone", 200, patch("/devices/"+a.device, `{"displayName":"Pixel"}`, a.auth, key("events-key-0007")))
	renamed := logAfter(s, "alice's log after the rename", evening.next, a.auth)
	expectFrames(s, st, "the rename on the stream", plus(renamed.frames(), devicesHint)...)

	s.Advance(time.Second)
	s.Do("bob shares in Family", 200, put("/groups/"+fam+"/members/me/sharing", `{"shareResponse":true,"baseShareRevision":"0"}`, b.auth,
		key("events-key-0008")))
	shared := logAfter(s, "alice's log after bob shares", renamed.next, a.auth)
	expectFrames(s, st, "bob's sharing on the stream", plus(shared.frames(), groupHint)...)
	st.Quiet("nothing more after the hints", 300*time.Millisecond)
	st.Close()

	// Last-Event-ID wins over the cursor parameter (a bad one is not even read).
	resumed := s.Open("alice resumes after Evening", get("/events?cursor=x", a.auth, H("Last-Event-ID", evening.next)))
	expectFrames(s, resumed, "the rest replayed", plus(renamed.frames(), shared.frames()...)...)
	resumed.Quiet("nothing more after the resume", 300*time.Millisecond)
	resumed.Close()
	tail := s.Open("alice resumes with the cursor", get("/events?cursor="+shared.next, a.auth))
	tail.Quiet("nothing after the end", 300*time.Millisecond)
	tail.Close()

	// The retained log starts at the floor; a restore starts sync generation 1.
	s.Switch()
	s.Exec(`UPDATE users SET event_floor = $1 WHERE auth_subject = 'alice'`, mustInt(s, evening.next))
	ev("events below the floor", 410, "?cursor="+all.next, a.auth)
	ev("events below the floor, by Last-Event-ID", 410, "", a.auth, H("Last-Event-ID", all.next))
	ev("events below the floor, bad cursor", 400, "?cursor=01", a.auth)
	floor := s.Open("alice streams from the floor", get("/events?cursor="+evening.next, a.auth))
	expectFrames(s, floor, "the log after the floor", plus(renamed.frames(), shared.frames()...)...)
	floor.Close()
	s.Exec(`UPDATE users SET event_seq = GREATEST(event_seq, 1099511627776), event_floor = GREATEST(event_floor, 1099511627776)`)
	if r := ev("events from before the restore", 410, "?cursor="+shared.next, a.auth); r.Field("reason") != "SERVER_RESTORED" {
		s.t.Errorf("%s/%s reason %q", s.mode, s.current().name, r.Field("reason"))
	}
	restored := s.Open("alice streams from the restore", get("/events?cursor=1099511627776", a.auth))
	s.Advance(time.Second)
	s.Do("alice creates Night", 201, post("/alarms", personal("Night", daily), a.auth, key("events-key-0009")))
	night := logAfter(s, "alice's log after Night", "1099511627776", a.auth)
	s.assert("Night's eventSeq", strings.Join(night.seqs, " "), "1099511627777")
	expectFrames(s, restored, "Night on the stream", night.frames()...)
	restored.Close()
}

func mustInt(s *S, v string) int64 {
	s.t.Helper()
	var n int64
	if _, err := fmt.Sscan(v, &n); err != nil {
		s.t.Fatalf("%s/%s %q: %v", s.mode, s.current().name, v, err)
	}
	return n
}

// eventsSessionsScenario: a stream re-checks its session on every wake (review M-5). A desktop token traded by
// /sessions/refresh ends its stream without a frame (U14); a sign-in again on the same installation ends the earlier
// session without a reason (session-revoked {}); removing the device, or signing out, ends it with the reason (S1-d).
// Alice's phone streams beside them and sees each change as a devices hint.
func eventsSessionsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	pc := s.Do("alice signs in her desktop", 201, post("/devices", deviceBody("dev:alice", "inst-alice-pc", "DESKTOP", `,"alarmEnabled":true`)))
	desktop := bearer(pc.Field("session.sessionToken"))
	pcID := pc.Field("device.deviceId")
	s.Switch()

	phoneEnd := logAfter(s, "the phone's log", "", a.auth).next
	phone := s.Open("the phone streams", get("/events", a.auth, H("Last-Event-ID", phoneEnd)))
	pcEnd := logAfter(s, "the desktop's log", "", desktop).next
	first := s.Open("the desktop streams", get("/events", desktop, H("Last-Event-ID", pcEnd)))

	s.Advance(time.Second)
	refreshed := s.Do("the desktop refreshes", 200, post("/sessions/refresh", "", desktop, key("events-key-0101")))
	desktop = bearer(refreshed.Field("sessionToken"))
	phone.Quiet("a refresh wakes nothing", 300*time.Millisecond)
	first.Quiet("the refreshed stream before a wake", 300*time.Millisecond)
	s.Advance(time.Second)
	s.Do("alice renames her phone", 200, patch("/devices/"+a.device, `{"displayName":"Pixel"}`, a.auth, key("events-key-0102")))
	s.assert("the refreshed stream", framesOf(first.End("the refreshed stream")), "")
	renamed := logAfter(s, "the phone's log after the rename", phoneEnd, a.auth)
	expectFrames(s, phone, "the rename on the phone's stream", plus(renamed.frames(), devicesHint)...)

	pcEnd = logAfter(s, "the desktop's log with the new token", pcEnd, desktop).next
	second := s.Open("the desktop streams with the new token", get("/events", desktop, H("Last-Event-ID", pcEnd)))
	s.Advance(time.Second)
	again := s.Do("the desktop signs in again", 201, post("/devices", deviceBody("dev:alice", "inst-alice-pc", "DESKTOP", `,"alarmEnabled":true`)))
	desktop = bearer(again.Field("session.sessionToken"))
	s.assert("the replaced session's stream", framesOf(second.End("the replaced session's stream")), "event: session-revoked|data: {}")
	relogin := logAfter(s, "the phone's log after the sign-in", renamed.next, a.auth)
	expectFrames(s, phone, "the sign-in on the phone's stream", plus(relogin.frames(), devicesHint)...)
	phone.Close()
	s.Switch()

	phone = s.Open("the phone streams again", get("/events", a.auth, H("Last-Event-ID", relogin.next)))
	pcEnd = logAfter(s, "the desktop's log after the sign-in", pcEnd, desktop).next
	third := s.Open("the desktop streams again", get("/events", desktop, H("Last-Event-ID", pcEnd)))
	s.Advance(time.Second)
	s.Do("alice removes the desktop", 204, del("/devices/"+pcID, a.auth, key("events-key-0103")))
	s.assert("the removed device's stream", framesOf(third.End("the removed device's stream")),
		`event: session-revoked|data: {"reason":"DEVICE_REMOVED"}`)
	removed := logAfter(s, "the phone's log after the removal", relogin.next, a.auth)
	expectFrames(s, phone, "the removal on the phone's stream", plus(removed.frames(), devicesHint)...)

	s.Advance(time.Second)
	s.Do("alice signs out on the phone", 204, post("/sessions/revoke", `{"scope":"CURRENT"}`, a.auth, key("events-key-0104")))
	s.assert("the signed-out stream", framesOf(phone.End("the signed-out stream")), `event: session-revoked|data: {"reason":"SIGNED_OUT"}`)
}

// eventsLimitScenario: three open streams a user (Routes.kt SSE_PER_USER), the fourth 429 SSE_LIMIT whatever its device,
// after the session, cursor and retained-log checks; another user still streams.
func eventsLimitScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	s.Advance(time.Second)
	pc := s.Do("alice signs in her desktop", 201, post("/devices", deviceBody("dev:alice", "inst-alice-pc", "DESKTOP", `,"alarmEnabled":true`)))
	desktop := bearer(pc.Field("session.sessionToken"))
	s.Switch()

	var open []*Stream
	for i := 1; i <= 3; i++ {
		open = append(open, s.Open(fmt.Sprintf("alice's stream %d", i), get("/events", a.auth)))
	}
	s.expect("alice's fourth stream", 429, get("/events", a.auth))
	s.expect("a fourth stream from another device", 429, get("/events", desktop))
	s.expect("a fourth stream without a session", 401, get("/events"))
	s.expect("a fourth stream with a bad cursor", 400, get("/events?cursor=x", a.auth))
	s.Exec(`UPDATE users SET event_floor = 1 WHERE auth_subject = 'alice'`)
	s.expect("a fourth stream below the floor", 410, get("/events?cursor=0", a.auth))
	bob := s.Open("bob streams", get("/events", b.auth))
	for _, st := range append(open, bob) {
		st.Close()
	}
}

// eventsNotifyLossScenario (PRD 9.1 NOTIFY 유실): with the LISTEN connection dropping what arrives, alice's write still
// reaches her stream, at its next heartbeat (the stream reads the log on every one), not before; the devices hint, which
// is not durable, is lost. Listening again, the next change arrives at once.
func eventsNotifyLossScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	end := logAfter(s, "alice's log", "", a.auth).next
	st := s.Open("alice streams", get("/events", a.auth, H("Last-Event-ID", end)))
	s.DropNotifications(true)
	lost := time.Now()
	s.Advance(time.Second)
	s.Do("alice creates Morning", 201, post("/alarms", personal("Morning", daily), a.auth, key("events-key-0201")))
	s.Advance(time.Second)
	s.Do("alice renames her phone", 200, patch("/devices/"+a.device, `{"displayName":"Pixel"}`, a.auth, key("events-key-0202")))
	written := logAfter(s, "alice's log after the writes", end, a.auth)
	expectFrames(s, st, "the writes at the heartbeat", written.frames()...)
	if d := time.Since(lost); d < 5*time.Second {
		s.t.Errorf("%s/%s the writes came %s after they were made: before the heartbeat, so a notification was not dropped", s.mode,
			s.current().name, d.Round(time.Millisecond))
	}
	st.Quiet("the devices hint is lost", 300*time.Millisecond)
	if st.Heartbeats() == 0 {
		s.t.Errorf("%s/%s no heartbeat with the writes", s.mode, s.current().name)
	}

	s.DropNotifications(false)
	heard := time.Now()
	s.Advance(time.Second)
	s.Do("alice renames her phone again", 200, patch("/devices/"+a.device, `{"displayName":"Pixel 2"}`, a.auth, key("events-key-0203")))
	again := logAfter(s, "alice's log after the second rename", written.next, a.auth)
	expectFrames(s, st, "the second rename at once", plus(again.frames(), devicesHint)...)
	if d := time.Since(heard); d > 5*time.Second {
		s.t.Errorf("%s/%s the second rename came %s after it: not woken", s.mode, s.current().name, d.Round(time.Millisecond))
	}
	st.Close()
}
