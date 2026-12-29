package parity

import (
	"strings"
	"testing"
)

// TestRenderFCM: the same request as each SDK writes it renders the same; what FCM acts on, and any header outside the
// two lists, does not pass.
func TestRenderFCM(t *testing.T) {
	const url = "https://fcm.googleapis.com/v1/projects/parity-project/messages:send"
	java := fcmRequest{Method: "POST", URL: url, Headers: map[string]string{
		"authorization": "Bearer parity-fcm-token", "content-type": "application/json; charset=UTF-8",
		"x-goog-api-format-version": "2", "x-firebase-client": "fire-admin-java/9.11.0", "user-agent": "Google-HTTP-Java-Client/2.2.0 (gzip)",
		"accept-encoding": "gzip", "content-length": "99",
	}, Body: `{"message":{"android":{"priority":"high","ttl":"120s"},"data":{"a":"\u003c"},"token":"t"}}`}
	golang := fcmRequest{Method: "POST", URL: url, Headers: map[string]string{
		"authorization": "Bearer parity-fcm-token", "content-type": "application/json", "x-goog-api-format-version": "2",
		"x-firebase-client": "fire-admin-go/4.23.0", "x-goog-api-client": "gl-go/1.27.5 fire-admin/4.23.0",
	}, Body: `{"message":{"token":"t","data":{"a":"<"},"android":{"ttl":"120s","priority":"high"}}}`}
	j, err := renderFCM(java)
	if err != nil {
		t.Fatal(err)
	}
	g, err := renderFCM(golang)
	if err != nil {
		t.Fatal(err)
	}
	if j != g {
		t.Fatalf("the same request renders differently:\n%s\n---\n%s", j, g)
	}
	want := "POST " + url + "\nauthorization: Bearer parity-fcm-token\ncontent-type: application/json\nx-goog-api-format-version: 2\n" +
		`x-goog-user-project: <absent>` + "\n" + `{"message":{"android":{"priority":"high","ttl":"120s"},"data":{"a":"<"},"token":"t"}}`
	if g != want {
		t.Fatalf("render:\n%s\nwant:\n%s", g, want)
	}

	differ := func(name string, change func(*fcmRequest)) {
		t.Helper()
		r := golang
		r.Headers = map[string]string{}
		for k, v := range golang.Headers {
			r.Headers[k] = v
		}
		change(&r)
		got, err := renderFCM(r)
		if err == nil && got == g {
			t.Errorf("%s: renders the same", name)
		}
	}
	differ("another token", func(r *fcmRequest) { r.Headers["authorization"] = "Bearer other" })
	differ("no authorization", func(r *fcmRequest) { delete(r.Headers, "authorization") })
	differ("a quota project", func(r *fcmRequest) { r.Headers["x-goog-user-project"] = "q" })
	differ("another format version", func(r *fcmRequest) { r.Headers["x-goog-api-format-version"] = "1" })
	differ("another media type", func(r *fcmRequest) { r.Headers["content-type"] = "text/plain" })
	differ("another charset", func(r *fcmRequest) { r.Headers["content-type"] = "application/json; charset=ISO-8859-1" })
	differ("another URL", func(r *fcmRequest) { r.URL = strings.Replace(url, "parity-project", "other", 1) })
	differ("another method", func(r *fcmRequest) { r.Method = "PUT" })
	differ("another TTL", func(r *fcmRequest) { r.Body = strings.Replace(r.Body, "120s", "120.000000000s", 1) })
	differ("a fid instead of a token", func(r *fcmRequest) { r.Body = strings.Replace(r.Body, `"token"`, `"fid"`, 1) })
	differ("validate_only", func(r *fcmRequest) {
		r.Body = strings.Replace(r.Body, `{"message"`, `{"validate_only":true,"message"`, 1)
	})
	differ("a gzip body", func(r *fcmRequest) { r.Headers["content-encoding"] = "gzip" })
	differ("an unknown header", func(r *fcmRequest) { r.Headers["x-new"] = "1" })
	differ("a header not in lower case", func(r *fcmRequest) { r.Headers["X-New"] = "1" })
	differ("content after the body", func(r *fcmRequest) { r.Body += " {}" })
	differ("junk after the body", func(r *fcmRequest) { r.Body += " x" })
	differ("no body", func(r *fcmRequest) { r.Body = "" })
}

func TestFCMError(t *testing.T) {
	if got, want := fcmError(404, "NOT_FOUND", "UNREGISTERED"),
		`{"error":{"code":404,"message":"parity","status":"NOT_FOUND","details":[{"@type":"type.googleapis.com/google.firebase.fcm.v1.FcmError","errorCode":"UNREGISTERED"}]}}`; got != want {
		t.Fatalf("fcmError = %s", got)
	}
	if got := fcmError(400, "INVALID_ARGUMENT", ""); strings.Contains(got, "details") {
		t.Fatalf("details without a code: %s", got)
	}
}
