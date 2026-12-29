//go:build parity

package parity

import (
	"encoding/json"
	"fmt"
	"strings"
	"time"
)

// G6 part 2b: the account deletion at the auth provider. In this scenario each implementation's housekeeping deletes the
// accounts over its production FirebaseAuthAdmin (Kotlin over the Firebase Admin Java SDK 9.11.0; Go auth.FirebaseAdmin over
// the Firebase Admin Go SDK and auth.API) at a fake Identity Toolkit in its parity build (S.AuthAdmin): the comparison holds
// both to every request they make (renderIdentity: the URL, the headers Identity Toolkit acts on, the body), to how many
// requests each answer leads to (the SDKs' own retries) and to how each answer ends the job: COMPLETED (the account is gone,
// or USER_NOT_FOUND), or attempts + 1 with AUTH_PROVIDER, deleted by the next pass. Not cross: switching back to a server
// ends its auth admin mode, and the scripted answers are the point.
var g6Part2b = []scenario{
	{name: "auth-deletion", run: authDeletionScenario},
}

// AuthAdmin switches the current implementation's account deletions to its production FirebaseAuthAdmin over the fake
// Identity Toolkit, until the next reset (POST /_test/auth-admin), and adds these answers to the fake's script; past the
// script it answers 200 with an accounts:delete answer.
func (s *S) AuthAdmin(answers ...fcmAnswer) {
	s.t.Helper()
	if answers == nil {
		answers = []fcmAnswer{}
	}
	s.current().call(s.t, "/_test/auth-admin", map[string]any{"answers": answers})
}

// AuthAdminRequests records, as one exchange, the requests the fake Identity Toolkit got since the last call
// (renderIdentity, fcmwire.go) and how many scripted answers are left, and returns how many requests there were.
func (s *S) AuthAdminRequests(label string) int {
	s.t.Helper()
	var got struct {
		Requests []fcmRequest `json:"requests"`
		Left     *int         `json:"left"`
	}
	if err := json.Unmarshal(s.current().call(s.t, "/_test/auth-admin-requests", map[string]string{}), &got); err != nil ||
		got.Left == nil {
		s.t.Fatalf("%s: auth admin requests: %v", label, err)
	}
	parts := []string{fmt.Sprintf(`{"left":%d}`, *got.Left)}
	for i, r := range got.Requests {
		text, err := renderIdentity(r)
		if err != nil {
			s.t.Errorf("%s: request %d: %v", label, i+1, err)
			text = fmt.Sprintf("<%v>", err)
		}
		parts = append(parts, text)
	}
	s.log = append(s.log, Exchange{Label: label, Method: "IDENTITY", Path: "/_test/auth-admin-requests", Status: 200,
		RespBody: strings.Join(parts, "\n\n")})
	return len(got.Requests)
}

// identityError is an Identity Toolkit error body (google.rpc.Status as Identity Toolkit writes it); message is JSON.
func identityError(status int, message string) string {
	return fmt.Sprintf(`{"error":{"code":%d,"message":%s,"errors":[{"message":%s,"domain":"global","reason":"invalid"}]}}`,
		status, message, message)
}

func authDeletionScenario(s *S) {
	s.AuthAdmin()
	n := 0
	// deletion signs a new user up and deletes the account, scripts the fake's answers, and runs a housekeeping pass past
	// the push grace (Rights.kt DELETION_PUSH_GRACE, 10 minutes). A job that is not done is deleted by the next pass, at
	// the fake's usual 200.
	deletion := func(label string, requests int, done bool, answers ...fcmAnswer) {
		s.t.Helper()
		n++
		subject := fmt.Sprintf("user%02d", n)
		p := signUp(s, subject, fmt.Sprintf("User %d", n))
		reauth(s, label+": a recent sign-in", subject, p)
		job := s.Do(label+": the deletion request", 202, post("/account/deletion", `{"confirm":true}`, p.auth,
			key(fmt.Sprintf("adel-key-%04d", n)))).Field("jobId")
		s.AuthAdmin(answers...)
		s.Advance(10 * time.Minute)
		s.RightsJobs(label+": housekeeping", "0/1")
		s.assert(label+": requests", fmt.Sprint(s.AuthAdminRequests(label+" at Identity Toolkit")), fmt.Sprint(requests))
		want := "COMPLETED 0 -"
		if !done {
			want = "PENDING 1 AUTH_PROVIDER"
		}
		s.assert(label+": the job", deletionJob(s, job), want)
		if done {
			return
		}
		s.Advance(time.Second)
		s.RightsJobs(label+": the next pass", "0/1")
		s.assert(label+": the next pass's requests", fmt.Sprint(s.AuthAdminRequests(label+", again at Identity Toolkit")), "1")
		s.assert(label+": the job after the next pass", deletionJob(s, job), "COMPLETED 1 AUTH_PROVIDER")
	}
	notFound := identityError(400, `"USER_NOT_FOUND"`)
	unavailable := fcmAnswer{Status: 503, Body: identityError(503, `"UNAVAILABLE"`)}
	ok := fcmAnswer{Status: 200, Body: `{"kind":"identitytoolkit#DeleteAccountResponse"}`}

	deletion("deleted", 1, true)
	// A 2xx body is read as GenericJson: an object or null is done; nothing, or another JSON value, fails the parse with an
	// unchecked exception; a body that is not JSON is read for an error code like an error answer.
	deletion("200 null", 1, true, fcmAnswer{Status: 200, Body: "null"})
	deletion("200 with an empty body", 1, false, fcmAnswer{Status: 200})
	deletion("200 with an array", 1, false, fcmAnswer{Status: 200, Body: `[]`})
	deletion("200 not JSON", 1, false, fcmAnswer{Status: 200, Body: `<html>`})
	deletion("200 not JSON after a USER_NOT_FOUND error", 1, true, fcmAnswer{Status: 200, Body: `{"error":{"message":"USER_NOT_FOUND"},}`})
	// The account already gone is done: error.message's code (up to a ':', trimmed) is USER_NOT_FOUND, whatever the status.
	deletion("400 USER_NOT_FOUND", 1, true, fcmAnswer{Status: 400, Body: notFound})
	deletion("404 USER_NOT_FOUND : detail", 1, true, fcmAnswer{Status: 404, Body: identityError(404, `"USER_NOT_FOUND : no user record"`)})
	deletion("400 USER_NOT_FOUND after a space, no colon", 1, false, fcmAnswer{Status: 400, Body: identityError(400, `" USER_NOT_FOUND"`)})
	deletion("400 another code", 1, false, fcmAnswer{Status: 400, Body: identityError(400, `"INSUFFICIENT_PERMISSION"`)})
	deletion("400 USER_NOT_FOUND, then a syntax error", 1, true, fcmAnswer{Status: 400, Body: `{"error":{"message":"USER_NOT_FOUND"},"x":}`})
	deletion("400 cut short", 1, false, fcmAnswer{Status: 400, Body: `{"error":{"message":"USER_NOT_FOUND"`})
	deletion("400 with error a string", 1, false, fcmAnswer{Status: 400, Body: `{"error":"USER_NOT_FOUND"}`})
	deletion("400 with message a number", 1, false, fcmAnswer{Status: 400, Body: `{"error":{"message":7}}`})
	deletion("302 without Location", 1, true, fcmAnswer{Status: 302, Body: notFound})
	// The SDKs' own retries: 503 only, four more times at most (0.5 s, 1 s, 2 s, 4 s), none past a Retry-After over 60 s;
	// a 401 with a Bearer challenge without invalid_token refreshes nothing. A broken connection is not retried.
	deletion("503, then 200", 2, true, unavailable, ok)
	deletion("503 five times", 5, false, unavailable, unavailable, unavailable, unavailable, unavailable)
	deletion("503 five times, USER_NOT_FOUND in the last", 5, true, unavailable, unavailable, unavailable, unavailable,
		fcmAnswer{Status: 503, Body: notFound})
	deletion("503 with Retry-After 61", 1, false, fcmAnswer{Status: 503, Headers: map[string]string{"Retry-After": "61"},
		Body: identityError(503, `"UNAVAILABLE"`)})
	deletion("401 with a Bearer challenge, USER_NOT_FOUND", 1, true, fcmAnswer{Status: 401,
		Headers: map[string]string{"WWW-Authenticate": `Bearer realm="parity"`}, Body: notFound})
	deletion("a broken connection", 1, false, fcmAnswer{IO: true})
}

// deletionJob is a deletion job as "status attempts last_error".
func deletionJob(s *S, job string) string {
	s.t.Helper()
	return s.Stored(`SELECT status || ' ' || attempts || ' ' || coalesce(last_error, '-') FROM deletion_jobs WHERE id = $1`, job)
}
