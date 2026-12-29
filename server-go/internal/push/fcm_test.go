package push

import (
	"context"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"strings"
	"testing"
	"time"

	"larmu.app/server/internal/auth"
	"larmu.app/server/internal/domain"
)

type staticTokens struct{ fail bool }

func (s staticTokens) Token(context.Context, bool) (string, error) {
	if s.fail {
		return "", errors.New("no token")
	}
	return "test-access-token", nil
}

// answer is one scripted FCM answer: a status with headers and body, or a transport error.
type answer struct {
	status int
	header http.Header
	body   string
	fail   bool
}

// fakeFCM records each HTTP request and answers from its script (past it: 200 with a message name).
type fakeFCM struct {
	script []answer
	seen   []*http.Request
	bodies []string
}

func (f *fakeFCM) RoundTrip(req *http.Request) (*http.Response, error) {
	b, _ := io.ReadAll(req.Body)
	f.seen = append(f.seen, req)
	f.bodies = append(f.bodies, string(b))
	a := answer{status: 200, body: `{"name":"projects/p/messages/1"}`}
	if len(f.script) > 0 {
		a, f.script = f.script[0], f.script[1:]
	}
	if a.fail {
		return nil, errors.New("connection reset")
	}
	h := a.header
	if h == nil {
		h = http.Header{}
	}
	return &http.Response{StatusCode: a.status, Header: h, Body: io.NopCloser(strings.NewReader(a.body)), Request: req}, nil
}

func fcmRig(t *testing.T, tokens auth.TokenSource, script ...answer) (*FCM, *fakeFCM, *[]time.Duration) {
	t.Helper()
	f := &fakeFCM{script: script}
	var slept []time.Duration
	sender, err := NewFCM(context.Background(), FCMOptions{ProjectID: "parity-project", API: &auth.API{
		Tokens: tokens, Client: &http.Client{Transport: f},
		Sleep: func(ctx context.Context, d time.Duration) error { slept = append(slept, d); return ctx.Err() },
	}})
	if err != nil {
		t.Fatal(err)
	}
	return sender, f, &slept
}

const testFID = "cAbCdEfGhIjKlMnOpQrStU"

func message(token string, priority domain.DeliveryPriority, ttl time.Duration) Message {
	return Message{Token: token, Data: map[string]string{"type": "ALARM_UPSERT", "envelope": `{"a":"<b>&"}`}, Priority: priority,
		TTL: ttl, EventType: "ALARM_UPSERT"}
}

// canonical re-encodes JSON with sorted keys.
func canonical(t *testing.T, s string) string {
	t.Helper()
	var v any
	if err := json.Unmarshal([]byte(s), &v); err != nil {
		t.Fatalf("%v: %s", err, s)
	}
	b, _ := json.Marshal(v)
	return string(b)
}

// TestFCMWire: what fcmMessage and the Java SDK put on the wire (Message.wrapForTransport, AndroidConfig): the target
// field, the lower-case priority, the TTL from whole milliseconds, the data map; the URL and the API headers.
func TestFCMWire(t *testing.T) {
	cases := []struct {
		name string
		m    Message
		want string
	}{
		{"an FID, high, 120 s", message(testFID, domain.PriorityHigh, 120*time.Second),
			`{"message":{"android":{"priority":"high","ttl":"120s"},"data":{"envelope":"{\"a\":\"\u003cb\u003e\u0026\"}","type":"ALARM_UPSERT"},"fid":"` + testFID + `"}}`},
		{"a registration token, normal, a fraction", message("push-token-alice-000001", domain.PriorityNormal, 1500*time.Millisecond),
			`{"message":{"android":{"priority":"normal","ttl":"1.500000000s"},"data":{"envelope":"{\"a\":\"\u003cb\u003e\u0026\"}","type":"ALARM_UPSERT"},"token":"push-token-alice-000001"}}`},
		{"below a millisecond is cut", message(testFID, domain.PriorityNormal, 1999*time.Microsecond),
			`{"message":{"android":{"priority":"normal","ttl":"0.001000000s"},"data":{"envelope":"{\"a\":\"\u003cb\u003e\u0026\"}","type":"ALARM_UPSERT"},"fid":"` + testFID + `"}}`},
		{"zero", message(testFID, domain.PriorityNormal, 0),
			`{"message":{"android":{"priority":"normal","ttl":"0s"},"data":{"envelope":"{\"a\":\"\u003cb\u003e\u0026\"}","type":"ALARM_UPSERT"},"fid":"` + testFID + `"}}`},
		{"negative is zero", message(testFID, domain.PriorityNormal, -5*time.Second),
			`{"message":{"android":{"priority":"normal","ttl":"0s"},"data":{"envelope":"{\"a\":\"\u003cb\u003e\u0026\"}","type":"ALARM_UPSERT"},"fid":"` + testFID + `"}}`},
		{"one character off an FID is a token", message("cAbCdEfGhIjKlMnOpQrStUv", domain.PriorityNormal, time.Second),
			`{"message":{"android":{"priority":"normal","ttl":"1s"},"data":{"envelope":"{\"a\":\"\u003cb\u003e\u0026\"}","type":"ALARM_UPSERT"},"token":"cAbCdEfGhIjKlMnOpQrStUv"}}`},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			sender, f, _ := fcmRig(t, staticTokens{})
			if r := sender.Send(context.Background(), c.m); r != (Result{Outcome: Sent}) {
				t.Fatalf("result %+v", r)
			}
			if len(f.seen) != 1 {
				t.Fatalf("%d requests", len(f.seen))
			}
			r := f.seen[0]
			if r.Method != "POST" || r.URL.String() != "https://fcm.googleapis.com/v1/projects/parity-project/messages:send" {
				t.Errorf("%s %s", r.Method, r.URL)
			}
			if r.Header.Get("Authorization") != "Bearer test-access-token" || r.Header.Get("X-GOOG-API-FORMAT-VERSION") != "2" ||
				r.Header.Get("Content-Type") != "application/json" {
				t.Errorf("headers %v", r.Header)
			}
			if got := canonical(t, f.bodies[0]); got != canonical(t, c.want) {
				t.Errorf("body\n got %s\nwant %s", got, canonical(t, c.want))
			}
		})
	}
}

func fcmError(status, code string) string {
	return `{"error":{"code":` + status + `,"message":"m","status":"S","details":[{"@type":"type.googleapis.com/google.firebase.fcm.v1.FcmError","errorCode":"` + code + `"}]}}`
}

// TestFCMClassify: FcmPushSender's mapping of the Java SDK's outcome, and how many requests each send made (the Java
// SDK's retries, once: the Go SDK never retries on top).
func TestFCMClassify(t *testing.T) {
	sent := Result{Outcome: Sent}
	retry := func(code string) Result { return Result{Outcome: Retry, Code: code} }
	terminal := func(code string, dead bool) Result { return Result{Outcome: Terminal, Code: code, TokenInvalid: dead} }
	bearer := http.Header{"Www-Authenticate": {`Bearer realm="https://accounts.google.com/"`}}
	s503 := answer{status: 503, body: fcmError("503", "UNAVAILABLE")}
	cases := []struct {
		name     string
		script   []answer
		tokens   auth.TokenSource
		want     Result
		requests int
		slept    int
	}{
		{"ok", nil, nil, sent, 1, 0},
		{"ok with more after the object", []answer{{status: 200, body: `{"name":"x"} trailing`}}, nil, sent, 1, 0},
		{"ok without a name", []answer{{status: 200, body: `{}`}}, nil, sent, 1, 0},
		{"ok with a null name", []answer{{status: 200, body: `{"name":null}`}}, nil, sent, 1, 0},
		{"a 2xx that does not parse", []answer{{status: 200, body: `{"name":`}}, nil, retry("FCM_ERROR"), 1, 0},
		{"an empty 2xx", []answer{{status: 200, body: ``}}, nil, retry("FCM_ERROR"), 1, 0},
		{"a 2xx array", []answer{{status: 200, body: `[]`}}, nil, retry("FCM_ERROR"), 1, 0},
		{"a 2xx with a number name", []answer{{status: 200, body: `{"name":5}`}}, nil, retry("FCM_ERROR"), 1, 0},
		{"204", []answer{{status: 204, body: `{}`}}, nil, sent, 1, 0},
		{"UNREGISTERED", []answer{{status: 404, body: fcmError("404", "UNREGISTERED")}}, nil, terminal("UNREGISTERED", true), 1, 0},
		{"SENDER_ID_MISMATCH", []answer{{status: 403, body: fcmError("403", "SENDER_ID_MISMATCH")}}, nil,
			terminal("SENDER_ID_MISMATCH", true), 1, 0},
		{"INVALID_ARGUMENT", []answer{{status: 400, body: fcmError("400", "INVALID_ARGUMENT")}}, nil, terminal("INVALID_ARGUMENT", false), 1, 0},
		{"THIRD_PARTY_AUTH_ERROR behind a Bearer challenge",
			[]answer{{status: 401, header: bearer, body: fcmError("401", "THIRD_PARTY_AUTH_ERROR")}}, nil,
			terminal("THIRD_PARTY_AUTH_ERROR", false), 1, 0},
		{"APNS_AUTH_ERROR is THIRD_PARTY_AUTH_ERROR", []answer{{status: 401, header: bearer, body: fcmError("401", "APNS_AUTH_ERROR")}}, nil,
			terminal("THIRD_PARTY_AUTH_ERROR", false), 1, 0},
		{"INTERNAL is not retried by the SDK", []answer{{status: 500, body: fcmError("500", "INTERNAL")}}, nil, retry("INTERNAL"), 1, 0},
		{"QUOTA_EXCEEDED", []answer{{status: 429, body: fcmError("429", "QUOTA_EXCEEDED")}}, nil, retry("QUOTA_EXCEEDED"), 1, 0},
		{"503 then ok", []answer{s503}, nil, sent, 2, 1},
		{"503 five times", []answer{s503, s503, s503, s503, s503}, nil, retry("UNAVAILABLE"), 5, 4},
		{"503 with a long Retry-After", []answer{{status: 503, header: http.Header{"Retry-After": {"61"}}, body: fcmError("503", "UNAVAILABLE")}},
			nil, retry("UNAVAILABLE"), 1, 0},
		{"503 without a detail", []answer{{status: 503}, {status: 503}, {status: 503}, {status: 503}, {status: 503}}, nil, retry("FCM_ERROR"), 5, 4},
		{"a transport error is not retried", []answer{{fail: true}}, nil, retry("FCM_ERROR"), 1, 0},
		{"no access token", nil, staticTokens{fail: true}, retry("FCM_ERROR"), 0, 0},
		{"no FcmError detail", []answer{{status: 400, body: `{"error":{"code":400,"status":"INVALID_ARGUMENT","details":[]}}`}}, nil,
			retry("FCM_ERROR"), 1, 0},
		{"an unknown code", []answer{{status: 400, body: fcmError("400", "SOMETHING_NEW")}}, nil, retry("FCM_ERROR"), 1, 0},
		{"the first FcmError decides", []answer{{status: 404, body: `{"error":{"details":[{"@type":"type.googleapis.com/google.rpc.BadRequest","errorCode":"INVALID_ARGUMENT"},` +
			`{"@type":"type.googleapis.com/google.firebase.fcm.v1.FcmError","errorCode":"SOMETHING_NEW"},` +
			`{"@type":"type.googleapis.com/google.firebase.fcm.v1.FcmError","errorCode":"UNREGISTERED"}]}}`}}, nil, retry("FCM_ERROR"), 1, 0},
		{"a body that is not JSON", []answer{{status: 404, body: `<html>not found</html>`}}, nil, retry("FCM_ERROR"), 1, 0},
		{"an unknown status", []answer{{status: 418, body: fcmError("418", "UNREGISTERED")}}, nil, terminal("UNREGISTERED", true), 1, 0},
		{"a redirect is not followed", []answer{{status: 302, header: http.Header{"Location": {"https://elsewhere.example/"}}}}, nil,
			retry("FCM_ERROR"), 1, 0},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			tokens := c.tokens
			if tokens == nil {
				tokens = staticTokens{}
			}
			sender, f, slept := fcmRig(t, tokens, c.script...)
			started := time.Now()
			got := sender.Send(context.Background(), message(testFID, domain.PriorityNormal, time.Minute))
			if got != c.want {
				t.Errorf("result %+v, want %+v", got, c.want)
			}
			if len(f.seen) != c.requests || len(*slept) != c.slept {
				t.Errorf("%d requests and %d waits, want %d and %d", len(f.seen), len(*slept), c.requests, c.slept)
			}
			if d := time.Since(started); d > 500*time.Millisecond { // the Go SDK's own retry waits (1 s, 2 s, 4 s) never ran
				t.Errorf("the send took %v", d)
			}
		})
	}
}

// TestFCMDeadline: the worker's context ends a send that waits (a Retry-After); the worker reports TIMEOUT for it.
func TestFCMDeadline(t *testing.T) {
	f := &fakeFCM{script: []answer{{status: 503, header: http.Header{"Retry-After": {"30"}}}}}
	sender, err := NewFCM(context.Background(), FCMOptions{ProjectID: "p", API: &auth.API{Tokens: staticTokens{}, Client: &http.Client{Transport: f}}})
	if err != nil {
		t.Fatal(err)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 100*time.Millisecond)
	defer cancel()
	started := time.Now()
	if r := sender.Send(ctx, message(testFID, domain.PriorityNormal, time.Minute)); r != (Result{Outcome: Retry, Code: "FCM_ERROR"}) {
		t.Errorf("result %+v", r)
	}
	if d := time.Since(started); d > 2*time.Second || len(f.seen) != 1 {
		t.Errorf("took %v with %d requests", d, len(f.seen))
	}
}

func TestNewFCM(t *testing.T) {
	if _, err := NewFCM(context.Background(), FCMOptions{API: &auth.API{Tokens: staticTokens{}}}); err == nil {
		t.Error("no project accepted")
	}
	if _, err := NewFCM(context.Background(), FCMOptions{ProjectID: "p"}); err == nil {
		t.Error("no API accepted")
	}
}

func TestMessagingErrorCode(t *testing.T) {
	detail := func(typ, code string) string { return `{"@type":` + typ + `,"errorCode":` + code + `}` }
	fcm := `"type.googleapis.com/google.firebase.fcm.v1.FcmError"`
	cases := []struct {
		body  string
		code  string
		found bool
	}{
		{``, "", false},
		{`null`, "", false},
		{`{}`, "", false},
		{`{"error":null}`, "", false},
		{`{"error":"x"}`, "", false},
		{`{"error":{"details":null}}`, "", false},
		{`{"error":{"details":{}}}`, "", false},
		{`{"error":{"details":[1,"x",null,[]]}}`, "", false},
		{`{"error":{"details":[` + detail(fcm, `"UNREGISTERED"`) + `]}}`, "UNREGISTERED", true},
		{`{"error":{"details":[` + detail(fcm, `"UNREGISTERED"`) + `]}} {`, "UNREGISTERED", true},       // the first value only
		{`{"error":{"details":[` + detail(fcm, `"INTERNAL"`) + `]},"error":{"details":[]}}`, "", false}, // the last duplicate
		{`{"error":{"details":[` + detail(`"type.googleapis.com/google.firebase.fcm.v1.fcmerror"`, `"UNREGISTERED"`) + `]}}`, "", false},
		{`{"error":{"details":[` + detail(`5`, `"UNREGISTERED"`) + `]}}`, "", false},
		{`{"error":{"details":[{"@type":` + fcm + `}]}}`, "", true},
		{`{"error":{"details":[` + detail(fcm, `null`) + `]}}`, "", true},
		{`{"error":{"details":[` + detail(fcm, `7`) + `]}}`, "", true},
		{`{"error":{"details":[` + detail(fcm, `"unregistered"`) + `]}}`, "", true},
		{`{"error":{"details":[{"@type":` + fcm + `,"ErrorCode":"UNREGISTERED"}]}}`, "", true},
		{`{"error":{"details":[` + detail(fcm, `"APNS_AUTH_ERROR"`) + `]}}`, "THIRD_PARTY_AUTH_ERROR", true},
	}
	for _, c := range cases {
		code, found := MessagingErrorCode([]byte(c.body))
		if code != c.code || found != c.found {
			t.Errorf("%s: %q %v, want %q %v", c.body, code, found, c.code, c.found)
		}
	}
}
