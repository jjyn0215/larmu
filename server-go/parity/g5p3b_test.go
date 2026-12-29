//go:build parity

package parity

import (
	"fmt"
	"time"
)

// G5 part 3b: the FCM sender. In this scenario each implementation's worker sends over its production FCM sender (Kotlin
// FcmPushSender over the Firebase Admin Java SDK 9.11.0; Go push.FCM over the Firebase Admin Go SDK and auth.API) to a fake
// FCM in its parity build (S.FCM): the comparison holds both to every request they put on the wire (renderFCM: the URL,
// the headers FCM acts on, the body), to how many requests each answer leads to (the SDKs' own retries), and to how each
// answer is classified (the row's status and error code, a dead address cleared). Not cross: switching back to a server
// ends its FCM mode, and the scripted answers are the point.
//
// Each case sends one message to one address (README 19: one device per event): alice's phone (a registration token) or
// bob's installation (a Firebase installation ID). A retried row is sent once more after its wait (resend), so no row is
// due by chance in a later case.
func pushFCMScenario(s *S) {
	a := signUp(s, "alice", "Alice") // the phone: push-token-alice-000001
	aw := actorOf(s, "alice")
	s.Do("enroll bob", 200, post("/account/enroll", enrollBody("dev:bob", "Bob", "")))
	bob := s.Do("bob signs in with an installation ID", 201, post("/devices", deviceBody("dev:bob", "inst-bob-01", "ANDROID",
		`,"alarmEnabled":true,"pushToken":"`+fid+`"`))).Field("device.deviceId")
	bw := actorOf(s, "bob")
	s.Advance(time.Second)
	morning := s.Do("alice creates Morning", 201, post("/alarms", personal("Morning", daily), aw, key("fcm-key-0000"))).Field("definition.alarmId")
	nap := s.Do("bob creates Nap", 201, post("/alarms", personal("Nap", daily), bw, key("fcm-bob-0000"))).Field("definition.alarmId")
	s.FCM()
	s.Advance(time.Second)
	s.assert("the first messages", pushSummary(s, s.Drain("the first messages")),
		fmt.Sprintf("ALARM_UPSERT NORMAL %d push-token-alice-000001, ALARM_UPSERT NORMAL %d %s", day-1000, day-1000, fid))
	s.assert("the first messages' requests", fmt.Sprint(s.FCMRequests("the first messages over FCM")), "2")
	s.assert("the rows after the first messages", outbox(s), "sent/1 sent/1")

	n := 0
	rename := func(id string, w [2]string, title string) {
		s.t.Helper()
		n++
		base := revisionOf(s.Do(fmt.Sprintf("read %s (%d)", title, n), 200, get("/alarms/"+id, w)))
		s.Do(fmt.Sprintf("rename %s (%d)", title, n), 200, patch("/alarms/"+id, alarmEdit(fmt.Sprintf("%s %d", title, n), daily, base), w,
			key(fmt.Sprintf("fcm-key-%04d", n))))
	}
	// send renames the alarm (one message to the other device), scripts the fake's answers, and drains after wait.
	send := func(label string, bob bool, wait time.Duration, requests int, row string, answers ...fcmAnswer) {
		s.t.Helper()
		if bob {
			rename(nap, bw, "Nap")
		} else {
			rename(morning, aw, "Morning")
		}
		s.FCM(answers...)
		s.Advance(wait)
		s.Drain(label)
		s.assert(label+": requests", fmt.Sprint(s.FCMRequests(label+" over FCM")), fmt.Sprint(requests))
		s.assert(label+": the row", lastRow(s), row)
	}
	// resend drains past the first retry's wait (at most 2 s): the row goes again, and the fake answers 200.
	resend := func(label string) {
		s.t.Helper()
		s.Advance(3 * time.Second)
		s.Drain(label + ", again")
		s.assert(label+", again: requests", fmt.Sprint(s.FCMRequests(label+", again over FCM")), "1")
		s.assert(label+", again: the row", lastRow(s), "sent/2")
	}
	ok := fcmAnswer{Status: 200, Body: `{"name":"projects/parity-project/messages/1"}`}
	unavailable := fcmAnswer{Status: 503, Body: fcmError(503, "UNAVAILABLE", "UNAVAILABLE")}

	send("a token, sent", false, time.Second, 1, "sent/1", ok)
	send("an installation ID, sent", true, time.Second, 1, "sent/1", ok)
	send("a TTL with a fraction of a second", false, 1500*time.Millisecond, 1, "sent/1")
	// The SDKs' own retries: 503 only, four more times at most (0.5 s, 1 s, 2 s, 4 s), none past a Retry-After over 60 s.
	send("503, then sent", false, time.Second, 2, "sent/1", unavailable, ok)
	send("503 five times", false, time.Second, 5, "retry:UNAVAILABLE/1", unavailable, unavailable, unavailable, unavailable, unavailable)
	resend("503 five times")
	send("503 with Retry-After 61", false, time.Second, 1, "retry:UNAVAILABLE/1",
		fcmAnswer{Status: 503, Headers: map[string]string{"Retry-After": "61"}, Body: fcmError(503, "UNAVAILABLE", "UNAVAILABLE")})
	resend("503 with Retry-After 61")
	// A broken connection is not retried by either SDK; the scripted 200 waits for the resend.
	send("a broken connection", false, time.Second, 1, "retry:FCM_ERROR/1", fcmAnswer{IO: true}, ok)
	resend("a broken connection")
	send("500", false, time.Second, 1, "retry:INTERNAL/1", fcmAnswer{Status: 500, Body: fcmError(500, "INTERNAL", "INTERNAL")})
	resend("500")
	send("429", false, time.Second, 1, "retry:QUOTA_EXCEEDED/1", fcmAnswer{Status: 429, Body: fcmError(429, "RESOURCE_EXHAUSTED", "QUOTA_EXCEEDED")})
	resend("429")
	// The messaging error code is the first FcmError detail's, through the SDK's table; anything else has none.
	send("an error without details", false, time.Second, 1, "retry:FCM_ERROR/1", fcmAnswer{Status: 400, Body: fcmError(400, "INVALID_ARGUMENT", "")})
	resend("an error without details")
	send("an unknown error code", false, time.Second, 1, "retry:FCM_ERROR/1", fcmAnswer{Status: 400, Body: fcmError(400, "INVALID_ARGUMENT", "SOMETHING_NEW")})
	resend("an unknown error code")
	send("the first FcmError detail decides", false, time.Second, 1, "retry:UNAVAILABLE/1", fcmAnswer{Status: 400, Body: `{"error":{"code":400,` +
		`"message":"parity","status":"FAILED_PRECONDITION","details":[{"@type":"type.googleapis.com/google.rpc.BadRequest","fieldViolations":[]},` +
		`{"@type":"type.googleapis.com/google.firebase.fcm.v1.FcmError","errorCode":"UNAVAILABLE"},` +
		`{"@type":"type.googleapis.com/google.firebase.fcm.v1.FcmError","errorCode":"INVALID_ARGUMENT"}]}}`})
	resend("the first FcmError detail decides")
	send("200 with a broken body", false, time.Second, 1, "retry:FCM_ERROR/1", fcmAnswer{Status: 200, Body: "{"})
	resend("200 with a broken body")
	send("302 without a Location", false, time.Second, 1, "retry:FCM_ERROR/1", fcmAnswer{Status: 302})
	resend("302 without a Location")
	// Terminal: the row is dead; an invalid address is cleared from its device.
	// A 401 carries a Bearer challenge without invalid_token, so neither side refreshes its token first (a 401 without
	// one makes both refresh and send again: TestFCMClassify; the Kotlin parity build's fixed token cannot refresh).
	challenge := map[string]string{"WWW-Authenticate": `Bearer realm="https://accounts.google.com/"`}
	send("THIRD_PARTY_AUTH_ERROR", false, time.Second, 1, "dead:THIRD_PARTY_AUTH_ERROR/1", fcmAnswer{Status: 401, Headers: challenge,
		Body: fcmError(401, "UNAUTHENTICATED", "THIRD_PARTY_AUTH_ERROR")})
	send("APNS_AUTH_ERROR", false, time.Second, 1, "dead:THIRD_PARTY_AUTH_ERROR/1", fcmAnswer{Status: 401, Headers: challenge,
		Body: fcmError(401, "UNAUTHENTICATED", "APNS_AUTH_ERROR")})
	send("INVALID_ARGUMENT", false, time.Second, 1, "dead:INVALID_ARGUMENT/1", fcmAnswer{Status: 400, Body: fcmError(400, "INVALID_ARGUMENT", "INVALID_ARGUMENT")})
	addressCleared := func(device string) string {
		return s.Stored(`SELECT (push_token_cipher IS NULL AND push_token_hash IS NULL)::text FROM devices WHERE id = $1::uuid`, device)
	}
	s.assert("alice's address before", addressCleared(a.device), "false")
	send("SENDER_ID_MISMATCH", true, time.Second, 1, "dead:SENDER_ID_MISMATCH/1", fcmAnswer{Status: 403, Body: fcmError(403, "PERMISSION_DENIED", "SENDER_ID_MISMATCH")})
	s.assert("bob's address after SENDER_ID_MISMATCH", addressCleared(bob), "true")
	send("UNREGISTERED", false, time.Second, 1, "dead:UNREGISTERED/1", fcmAnswer{Status: 404, Body: fcmError(404, "NOT_FOUND", "UNREGISTERED")})
	s.assert("alice's address after UNREGISTERED", addressCleared(a.device), "true")
}
