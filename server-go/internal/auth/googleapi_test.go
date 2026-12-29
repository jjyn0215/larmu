package auth

import (
	"context"
	"errors"
	"io"
	"net/http"
	"strings"
	"testing"
	"time"
)

// scriptedTokens is a TokenSource: token n is "t<n>"; a forced refresh fails while failForce is set.
type scriptedTokens struct {
	issued, forced int
	failFirst      bool
	failForce      bool
}

func (s *scriptedTokens) Token(_ context.Context, force bool) (string, error) {
	if force {
		s.forced++
		if s.failForce {
			return "", errors.New("refresh failed")
		}
	} else if s.failFirst {
		return "", errors.New("no token")
	}
	s.issued++
	return "t" + string(rune('0'+s.issued)), nil
}

// reply is one scripted answer of a fakeAPI: a status with headers and body, or a transport error.
type reply struct {
	status int
	header http.Header
	body   string
	fail   bool
}

// fakeAPI is an http.RoundTripper that records each request and answers from its script (past it: 200 {}).
type fakeAPI struct {
	script []reply
	seen   []*http.Request
	bodies []string
}

func (f *fakeAPI) RoundTrip(req *http.Request) (*http.Response, error) {
	b, _ := io.ReadAll(req.Body)
	f.seen = append(f.seen, req)
	f.bodies = append(f.bodies, string(b))
	r := reply{status: 200, body: "{}"}
	if len(f.script) > 0 {
		r, f.script = f.script[0], f.script[1:]
	}
	if r.fail {
		return nil, errors.New("connection reset")
	}
	h := r.header
	if h == nil {
		h = http.Header{}
	}
	return &http.Response{StatusCode: r.status, Header: h, Body: io.NopCloser(strings.NewReader(r.body)), Request: req}, nil
}

func apiRig(script ...reply) (*API, *fakeAPI, *scriptedTokens, *[]time.Duration) {
	f := &fakeAPI{script: script}
	tokens := &scriptedTokens{}
	var slept []time.Duration
	api := &API{Tokens: tokens, Client: &http.Client{Transport: f},
		Now:   func() time.Time { return time.Date(2026, 12, 29, 0, 0, 0, 0, time.UTC) },
		Sleep: func(ctx context.Context, d time.Duration) error { slept = append(slept, d); return ctx.Err() }}
	return api, f, tokens, &slept
}

func h(kv ...string) http.Header {
	out := http.Header{}
	for i := 0; i < len(kv); i += 2 {
		out.Add(kv[i], kv[i+1])
	}
	return out
}

func TestAPIRetries(t *testing.T) {
	ra := func(v string) http.Header { return h("Retry-After", v) }
	s := 503
	cases := []struct {
		name    string
		script  []reply
		failF   bool
		status  int
		tokens  []string // the Authorization of each request, in order
		slept   []time.Duration
		refresh int
	}{
		{"ok", nil, false, 200, []string{"t1"}, nil, 0},
		{"503 then ok", []reply{{status: s}, {status: s}}, false, 200, []string{"t1", "t1", "t1"},
			[]time.Duration{500 * time.Millisecond, time.Second}, 0},
		{"503 five times", []reply{{status: s}, {status: s}, {status: s}, {status: s}, {status: s}}, false, s,
			[]string{"t1", "t1", "t1", "t1", "t1"}, []time.Duration{500 * time.Millisecond, time.Second, 2 * time.Second, 4 * time.Second}, 0},
		{"a Retry-After waits and keeps the back-off", []reply{{status: s, header: ra("3")}, {status: s}}, false, 200,
			[]string{"t1", "t1", "t1"}, []time.Duration{3 * time.Second, 500 * time.Millisecond}, 0},
		{"Retry-After 60 s is waited", []reply{{status: s, header: ra("60")}}, false, 200, []string{"t1", "t1"},
			[]time.Duration{60 * time.Second}, 0},
		{"Retry-After over 60 s: no retry", []reply{{status: s, header: ra("61")}}, false, s, []string{"t1"}, nil, 0},
		{"Retry-After 0 is the back-off", []reply{{status: s, header: ra("0")}}, false, 200, []string{"t1", "t1"},
			[]time.Duration{500 * time.Millisecond}, 0},
		{"Retry-After unreadable is the back-off", []reply{{status: s, header: ra("soon")}}, false, 200, []string{"t1", "t1"},
			[]time.Duration{500 * time.Millisecond}, 0},
		{"Retry-After as a date", []reply{{status: s, header: ra("Tue, 29 Dec 2026 00:00:02 GMT")}}, false, 200,
			[]string{"t1", "t1"}, []time.Duration{2 * time.Second}, 0},
		{"500 is not retried", []reply{{status: 500}}, false, 500, []string{"t1"}, nil, 0},
		{"429 is not retried", []reply{{status: 429, header: ra("1")}}, false, 429, []string{"t1"}, nil, 0},
		{"401 refreshes and retries", []reply{{status: 401}}, false, 200, []string{"t1", "t2"}, nil, 1},
		{"401 with a Bearer challenge without invalid_token: no refresh",
			[]reply{{status: 401, header: h("WWW-Authenticate", `Bearer realm="fcm"`)}}, false, 401, []string{"t1"}, nil, 0},
		{"401 with a bare Bearer challenge: no refresh (the prefix has no space)",
			[]reply{{status: 401, header: h("WWW-Authenticate", `Bearer`)}}, false, 401, []string{"t1"}, nil, 0},
		{"401 with Bearer and no space before a parameter: no refresh",
			[]reply{{status: 401, header: h("WWW-Authenticate", `Bearer,realm="x"`)}}, false, 401, []string{"t1"}, nil, 0},
		{"401 with a lower-case bearer challenge refreshes (startsWith is case-sensitive)",
			[]reply{{status: 401, header: h("WWW-Authenticate", `bearer realm="x"`)}}, false, 200, []string{"t1", "t2"}, nil, 1},
		{"401 with error=invalid_token refreshes",
			[]reply{{status: 401, header: h("WWW-Authenticate", `Bearer error="invalid_token"`)}}, false, 200, []string{"t1", "t2"}, nil, 1},
		{"403 with error=invalid_token refreshes too",
			[]reply{{status: 403, header: h("WWW-Authenticate", `Bearer error=invalid_token`)}}, false, 200, []string{"t1", "t2"}, nil, 1},
		{"a failed refresh leaves the 401", []reply{{status: 401}}, true, 401, []string{"t1"}, nil, 1},
		{"a failed refresh on a 503 falls to the back-off",
			[]reply{{status: s, header: h("WWW-Authenticate", `Bearer error="invalid_token"`)}}, true, 200, []string{"t1", "t1"},
			[]time.Duration{500 * time.Millisecond}, 1},
		{"401 five times", []reply{{status: 401}, {status: 401}, {status: 401}, {status: 401}, {status: 401}}, false, 401,
			[]string{"t1", "t2", "t3", "t4", "t5"}, nil, 4},
		{"the retries are shared", []reply{{status: 401}, {status: s}, {status: 401}, {status: s}, {status: s}}, false, s,
			[]string{"t1", "t2", "t2", "t3", "t3"}, []time.Duration{500 * time.Millisecond, time.Second}, 2},
		{"a redirect is not followed", []reply{{status: 302, header: h("Location", "https://elsewhere.example/")}}, false, 302,
			[]string{"t1"}, nil, 0},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			api, f, tokens, slept := apiRig(c.script...)
			tokens.failForce = c.failF
			answer, err := api.Do(context.Background(), "POST", "https://fcm.googleapis.com/v1/projects/p/messages:send",
				h("Content-Type", "application/json"), []byte(`{"m":1}`))
			if err != nil {
				t.Fatal(err)
			}
			if answer.Status != c.status {
				t.Errorf("status %d, want %d", answer.Status, c.status)
			}
			var got []string
			for i, r := range f.seen {
				got = append(got, strings.TrimPrefix(r.Header.Get("Authorization"), "Bearer "))
				if f.bodies[i] != `{"m":1}` || r.Header.Get("Content-Type") != "application/json" || r.Method != "POST" {
					t.Errorf("request %d: %s %q %q", i, r.Method, r.Header.Get("Content-Type"), f.bodies[i])
				}
			}
			if strings.Join(got, ",") != strings.Join(c.tokens, ",") {
				t.Errorf("tokens %v, want %v", got, c.tokens)
			}
			if len(*slept) != len(c.slept) {
				t.Fatalf("slept %v, want %v", *slept, c.slept)
			}
			for i := range c.slept {
				if (*slept)[i] != c.slept[i] {
					t.Errorf("slept %v, want %v", *slept, c.slept)
				}
			}
			if tokens.forced != c.refresh {
				t.Errorf("refreshes %d, want %d", tokens.forced, c.refresh)
			}
		})
	}
}

func TestAPIFailures(t *testing.T) {
	t.Run("a transport error is not retried", func(t *testing.T) {
		api, f, _, _ := apiRig(reply{fail: true})
		if _, err := api.Do(context.Background(), "POST", "https://x.example/", nil, nil); err == nil || len(f.seen) != 1 {
			t.Fatalf("err %v after %d requests", err, len(f.seen))
		}
	})
	t.Run("no token: no request", func(t *testing.T) {
		api, f, tokens, _ := apiRig()
		tokens.failFirst = true
		if _, err := api.Do(context.Background(), "POST", "https://x.example/", nil, nil); err == nil || len(f.seen) != 0 {
			t.Fatalf("err %v after %d requests", err, len(f.seen))
		}
	})
	t.Run("the body limit", func(t *testing.T) {
		api, _, _, _ := apiRig(reply{status: 200, body: strings.Repeat(" ", maxAPIResponse)})
		if a, err := api.Do(context.Background(), "POST", "https://x.example/", nil, nil); err != nil || len(a.Body) != maxAPIResponse {
			t.Fatalf("exactly 1 MiB: %v", err)
		}
		api, _, _, _ = apiRig(reply{status: 200, body: strings.Repeat(" ", maxAPIResponse+1)})
		if _, err := api.Do(context.Background(), "POST", "https://x.example/", nil, nil); !errors.Is(err, ErrAPIResponseTooLarge) {
			t.Fatalf("1 MiB + 1: %v", err)
		}
	})
	t.Run("a cancelled wait ends the call", func(t *testing.T) {
		api, f, _, _ := apiRig(reply{status: 503}, reply{status: 503})
		ctx, cancel := context.WithCancel(context.Background())
		api.Sleep = func(context.Context, time.Duration) error { cancel(); return context.Canceled }
		if _, err := api.Do(ctx, "POST", "https://x.example/", nil, nil); !errors.Is(err, context.Canceled) || len(f.seen) != 1 {
			t.Fatalf("err %v after %d requests", err, len(f.seen))
		}
	})
	t.Run("the quota project and the caller's headers", func(t *testing.T) {
		api, f, _, _ := apiRig()
		api.QuotaProject = "quota-1"
		header := h("X-GOOG-API-FORMAT-VERSION", "2")
		if _, err := api.Do(context.Background(), "POST", "https://x.example/", header, nil); err != nil {
			t.Fatal(err)
		}
		r := f.seen[0]
		if r.Header.Get("x-goog-user-project") != "quota-1" || r.Header.Get("X-GOOG-API-FORMAT-VERSION") != "2" {
			t.Errorf("headers %v", r.Header)
		}
		if header.Get("Authorization") != "" {
			t.Error("the caller's header was changed")
		}
	})
	t.Run("the caller's client is not changed", func(t *testing.T) {
		api, _, _, _ := apiRig(reply{status: 302, header: h("Location", "https://elsewhere.example/")})
		if _, err := api.Do(context.Background(), "POST", "https://x.example/", nil, nil); err != nil || api.Client.CheckRedirect != nil {
			t.Fatalf("err %v, CheckRedirect set: %v", err, api.Client.CheckRedirect != nil)
		}
	})
}
