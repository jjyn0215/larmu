package auth

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"testing"
	"time"
)

func adminRig(t *testing.T, script ...reply) (*FirebaseAdmin, *fakeAPI, *scriptedTokens, *[]time.Duration) {
	t.Helper()
	api, f, tokens, slept := apiRig(script...)
	admin, err := NewFirebaseAdmin(context.Background(), FirebaseAdminOptions{ProjectID: "parity-project", API: api})
	if err != nil {
		t.Fatal(err)
	}
	return admin, f, tokens, slept
}

// identityError is an Identity Toolkit error body; message is JSON.
func identityError(status int, message string) string {
	return fmt.Sprintf(`{"error":{"code":%d,"message":%s,"errors":[{"message":"x","domain":"global","reason":"invalid"}]}}`,
		status, message)
}

// TestFirebaseAdminWire: the request FirebaseUserManager.deleteUser makes (POST accounts:delete {"localId": uid}).
func TestFirebaseAdminWire(t *testing.T) {
	admin, f, _, _ := adminRig(t, reply{status: 200, body: `{"kind":"identitytoolkit#DeleteAccountResponse"}`})
	done, err := admin.DeleteUser(context.Background(), "alice")
	if !done || err != nil {
		t.Fatalf("%v %v", done, err)
	}
	if len(f.seen) != 1 {
		t.Fatalf("%d requests", len(f.seen))
	}
	r := f.seen[0]
	if r.Method != "POST" || r.URL.String() != "https://identitytoolkit.googleapis.com/v1/projects/parity-project/accounts:delete" {
		t.Errorf("%s %s", r.Method, r.URL)
	}
	if r.Header.Get("Authorization") != "Bearer t1" || r.Header.Get("Content-Type") != "application/json" {
		t.Errorf("headers %v", r.Header)
	}
	var body map[string]any
	if err := json.Unmarshal([]byte(f.bodies[0]), &body); err != nil || len(body) != 1 || body["localId"] != "alice" {
		t.Errorf("body %s", f.bodies[0])
	}
}

// TestFirebaseAdminDeleteUser: each final answer as FirebaseAuthAdmin comes to it over the Java SDK (deleted), with the
// Java SDK's retries once and the Go SDK's settled.
func TestFirebaseAdminDeleteUser(t *testing.T) {
	notFound := identityError(400, `"USER_NOT_FOUND"`)
	unavailable := reply{status: 503, body: `{"error":{"code":503,"message":"UNAVAILABLE"}}`}
	ok := reply{status: 200, body: `{"kind":"identitytoolkit#DeleteAccountResponse"}`}
	cases := []struct {
		name     string
		script   []reply
		done     bool
		logged   bool
		requests int
		slept    string
		forced   int
	}{
		{"200", []reply{ok}, true, false, 1, "[]", 0},
		{"200 null", []reply{{status: 200, body: "null"}}, true, false, 1, "[]", 0},
		{"200 {} and more", []reply{{status: 200, body: `{} trailing`}}, true, false, 1, "[]", 0},
		{"204 empty", []reply{{status: 204}}, false, true, 1, "[]", 0},
		{"200 whitespace", []reply{{status: 200, body: " \n"}}, false, true, 1, "[]", 0},
		{"200 array", []reply{{status: 200, body: `[]`}}, false, true, 1, "[]", 0},
		{"200 string", []reply{{status: 200, body: `"ok"`}}, false, true, 1, "[]", 0},
		{"200 not JSON", []reply{{status: 200, body: `<html>`}}, false, false, 1, "[]", 0},
		{"200 not JSON after a USER_NOT_FOUND error", []reply{{status: 200, body: `{"error":{"message":"USER_NOT_FOUND"},}`}}, true, false, 1, "[]", 0},
		{"400 USER_NOT_FOUND", []reply{{status: 400, body: notFound}}, true, false, 1, "[]", 0},
		{"404 USER_NOT_FOUND", []reply{{status: 404, body: notFound}}, true, false, 1, "[]", 0},
		{"500 USER_NOT_FOUND : detail", []reply{{status: 500, body: identityError(500, `"USER_NOT_FOUND : no user record"`)}}, true, false, 1, "[]", 0},
		{"400 another code", []reply{{status: 400, body: identityError(400, `"INSUFFICIENT_PERMISSION"`)}}, false, false, 1, "[]", 0},
		{"400 message a number", []reply{{status: 400, body: `{"error":{"message":7}}`}}, false, true, 1, "[]", 0},
		{"400 empty", []reply{{status: 400}}, false, false, 1, "[]", 0},
		{"302 without Location", []reply{{status: 302, body: notFound}}, true, false, 1, "[]", 0},
		{"a broken connection, not retried", []reply{{fail: true}, ok}, false, false, 1, "[]", 0},
		{"503, then 200", []reply{unavailable, ok}, true, false, 2, "[500ms]", 0},
		{"503 five times", []reply{unavailable, unavailable, unavailable, unavailable, unavailable, ok}, false, false, 5,
			"[500ms 1s 2s 4s]", 0},
		{"503 five times, USER_NOT_FOUND in the last", []reply{unavailable, unavailable, unavailable, unavailable,
			{status: 503, body: notFound}}, true, false, 5, "[500ms 1s 2s 4s]", 0},
		{"401 refreshes the token", []reply{{status: 401, body: identityError(401, `"CREDENTIAL_TOO_OLD"`)}, ok}, true, false, 2, "[]", 1},
		{"401 with a Bearer challenge without invalid_token", []reply{{status: 401, header: h("WWW-Authenticate", `Bearer realm="x"`),
			body: notFound}, ok}, true, false, 1, "[]", 0},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			admin, f, tokens, slept := adminRig(t, c.script...)
			done, err := admin.DeleteUser(context.Background(), "alice")
			if done != c.done || (err != nil) != c.logged {
				t.Errorf("done %v err %v; want %v logged %v", done, err, c.done, c.logged)
			}
			if len(f.seen) != c.requests {
				t.Errorf("%d requests; want %d", len(f.seen), c.requests)
			}
			if got := durations(*slept); got != c.slept {
				t.Errorf("slept %s; want %s", got, c.slept)
			}
			if tokens.forced != c.forced {
				t.Errorf("forced %d; want %d", tokens.forced, c.forced)
			}
		})
	}
}

// TestFirebaseAdminNothingSent: no access token is a FirebaseAuthException without a code (handleIOException); a subject
// the Go SDK refuses sends nothing (logged; the Java SDK throws IllegalArgumentException for an empty one).
func TestFirebaseAdminNothingSent(t *testing.T) {
	admin, f, tokens, _ := adminRig(t)
	tokens.failFirst = true
	if done, err := admin.DeleteUser(context.Background(), "alice"); done || err != nil || len(f.seen) != 0 {
		t.Errorf("no token: %v %v %d", done, err, len(f.seen))
	}
	tokens.failFirst = false
	for _, uid := range []string{"", strings.Repeat("u", 129)} {
		if done, err := admin.DeleteUser(context.Background(), uid); done || err == nil || len(f.seen) != 0 {
			t.Errorf("uid of %d: %v %v %d", len(uid), done, err, len(f.seen))
		}
	}
	if done, err := admin.DeleteUser(context.Background(), strings.Repeat("u", 128)); !done || err != nil || len(f.seen) != 1 {
		t.Errorf("uid of 128: %v %v %d", done, err, len(f.seen))
	}
}

// TestFirebaseAdminCancelled: the caller's context ending is a failed attempt, not logged, and the SDK does not retry it.
func TestFirebaseAdminCancelled(t *testing.T) {
	admin, f, _, _ := adminRig(t, reply{status: 503, body: `{}`})
	ctx, cancel := context.WithCancel(context.Background())
	cancel() // the rig's Sleep returns ctx.Err(): the first retry's wait ends the call
	if done, err := admin.DeleteUser(ctx, "alice"); done || err != nil || len(f.seen) > 1 {
		t.Errorf("%v %v %d", done, err, len(f.seen))
	}
}

func TestNewFirebaseAdmin(t *testing.T) {
	api, _, _, _ := apiRig()
	if _, err := NewFirebaseAdmin(context.Background(), FirebaseAdminOptions{API: api}); err == nil {
		t.Error("no project")
	}
	if _, err := NewFirebaseAdmin(context.Background(), FirebaseAdminOptions{ProjectID: "p"}); err == nil {
		t.Error("no API")
	}
	t.Setenv(authEmulatorEnv, "127.0.0.1:9099")
	if _, err := NewFirebaseAdmin(context.Background(), FirebaseAdminOptions{ProjectID: "p", API: api}); err == nil ||
		!strings.Contains(err.Error(), authEmulatorEnv) {
		t.Errorf("emulator: %v", err)
	}
}

// TestReadsAsGenericJSON: parseAndClose(GenericJson.class) over Jackson.
func TestReadsAsGenericJSON(t *testing.T) {
	for body, want := range map[string]jsonOutcome{
		`{}`: jsonRead, `{"kind":"x"}`: jsonRead, ` {"a":[1,{"b":null}]} `: jsonRead, `null`: jsonRead, `{}{`: jsonRead,
		`{} <html>`: jsonRead,
		``:          jsonUnchecked, " \t\r\n": jsonUnchecked, `[]`: jsonUnchecked, `[{}]`: jsonUnchecked, `"x"`: jsonUnchecked,
		`1`: jsonUnchecked, `true`: jsonUnchecked, `false`: jsonUnchecked,
		`{`: jsonMalformed, `{"a":}`: jsonMalformed, `{a:1}`: jsonMalformed, `<html>`: jsonMalformed, `{'a':1}`: jsonMalformed,
		`{"a":1,}`: jsonMalformed, "\ufeff{}": jsonMalformed, `nul`: jsonMalformed,
	} {
		if got := readsAsGenericJSON([]byte(body)); got != want {
			t.Errorf("%q: %v; want %v", body, got, want)
		}
	}
}

// TestAuthErrorCode: AuthErrorHandler's code (safeParse's member-by-member fill, getCode).
func TestAuthErrorCode(t *testing.T) {
	cases := []struct {
		body      string
		code      string
		unchecked bool
	}{
		{`{"error":{"code":400,"message":"USER_NOT_FOUND"}}`, "USER_NOT_FOUND", false},
		{`{"error":{"message":"USER_NOT_FOUND : no user record"}}`, "USER_NOT_FOUND", false},
		{`{"error":{"message":" USER_NOT_FOUND\t:x"}}`, "USER_NOT_FOUND", false},
		{`{"error":{"message":" USER_NOT_FOUND"}}`, " USER_NOT_FOUND", false},            // no ':': not trimmed
		{`{"error":{"message":"USER_NOT_FOUND "}}`, "USER_NOT_FOUND ", false},            // no ':': not trimmed
		{`{"error":{"message":"\u3000USER_NOT_FOUND:"}}`, "\u3000USER_NOT_FOUND", false}, // trim stops at U+0020
		{`{"error":{"message":":USER_NOT_FOUND"}}`, "", false},
		{`{"error":{"message":"A:B:C"}}`, "A", false},
		{`{"error":{"message":"USER_NOT_FOUND","message":"EMAIL_EXISTS"}}`, "EMAIL_EXISTS", false},
		{`{"error":{"message":"USER_NOT_FOUND"},"error":{"code":1}}`, "", false},
		{`{"error":{"message":"USER_NOT_FOUND"},"error":null}`, "", false},
		{`{"error":{"message":null}}`, "", false},
		{`{"error":{}}`, "", false},
		{`{"other":1}`, "", false},
		{`{}`, "", false},
		{``, "", false},
		{`[{"error":{"message":"USER_NOT_FOUND"}}]`, "", false},
		{`"USER_NOT_FOUND"`, "", false},
		{`<html>`, "", false},
		// what was read before a syntax error stays
		{`{"error":{"message":"USER_NOT_FOUND"},"x":}`, "USER_NOT_FOUND", false},
		{`{"error":{"message":"USER_NOT_FOUND"},}`, "USER_NOT_FOUND", false},
		{`{"error":{"message":"USER_NOT_FOUND"}} garbage`, "USER_NOT_FOUND", false},
		{`{"x":{"y":[}],"error":{"message":"USER_NOT_FOUND"}}`, "", false},
		{`{"error":{"message":"USER_NOT_FOUND"`, "", false},
		{`{"error":{"message":"USER_NOT_FOUND"},"error":{"message":`, "USER_NOT_FOUND", false},
		// unchecked: IllegalArgumentException, ClassCastException
		{" \n", "", true},
		{`{"error":"USER_NOT_FOUND"}`, "", true},
		{`{"error":["USER_NOT_FOUND"]}`, "", true},
		{`{"error":1}`, "", true},
		{`{"error":{"message":"USER_NOT_FOUND"},"error":true}`, "", true},
		{`{"error":{"message":7}}`, "", true},
		{`{"error":{"message":["USER_NOT_FOUND"]}}`, "", true},
		{`{"error":{"message":{"code":"USER_NOT_FOUND"}}}`, "", true},
	}
	for _, c := range cases {
		code, unchecked := authErrorCode([]byte(c.body))
		if code != c.code || unchecked != c.unchecked {
			t.Errorf("%q: %q %v; want %q %v", c.body, code, unchecked, c.code, c.unchecked)
		}
	}
}

func TestDeletedWithoutAnswer(t *testing.T) {
	if done, err := deleted(&SDKCall{Err: errors.New("x")}, nil); done || err != nil {
		t.Errorf("transport: %v %v", done, err)
	}
	if done, err := deleted(&SDKCall{}, nil); done || err == nil {
		t.Errorf("nothing sent: %v %v", done, err)
	}
}

// durations is the waits as fmt prints a []time.Duration.
func durations(d []time.Duration) string { return fmt.Sprint(d) }
