package parity

import (
	"bytes"
	"encoding/json"
	"fmt"
	"mime"
	"sort"
	"strings"
)

// The wire to FCM (G5 part 3b): each implementation's production FCM sender (Kotlin FcmPushSender over the Firebase Admin
// Java SDK, Go push.FCM over the Firebase Admin Go SDK and auth.API) sends to a fake FCM in its parity build, which records
// every request it gets (hooks.go fakeFCM, ParityServer.kt FakeFcm). renderFCM writes one recorded request as the text the
// comparison holds both to: the method and URL, the headers FCM acts on, and the body as canonical JSON (keys sorted, one
// escaping: the Java SDK's JSON writer and Go's encoding/json escape differently, which FCM does not see).

// fcmCompared are the headers the comparison holds both implementations to, in the order they are written; an absent one
// reads <absent>. content-type is compared as its media type: the Java SDK adds "; charset=UTF-8", the Go SDK sends none,
// and JSON is UTF-8 either way (RFC 8259 8.1).
var fcmCompared = []string{"authorization", "content-type", "x-goog-api-format-version", "x-goog-user-project"}

// fcmIgnored are the headers each SDK adds for itself, which FCM does not act on: the client's name and version
// (user-agent, x-firebase-client, x-goog-api-client), the transport's compression offer and the body's length. Any other
// header fails the comparison, so a header one SDK starts to send shows up.
var fcmIgnored = map[string]bool{"user-agent": true, "x-firebase-client": true, "x-goog-api-client": true,
	"accept-encoding": true, "content-length": true}

// fcmRequest is one request as a fake FCM recorded it: header names in lower case.
type fcmRequest struct {
	Method  string            `json:"method"`
	URL     string            `json:"url"`
	Headers map[string]string `json:"headers"`
	Body    string            `json:"body"`
}

// renderFCM is one recorded FCM request as the comparison's text.
func renderFCM(r fcmRequest) (string, error) { return renderGoogle(r, fcmCompared, fcmIgnored) }

// The wire to Identity Toolkit (G6 part 2b): each implementation's production FirebaseAuthAdmin (Kotlin over the Firebase
// Admin Java SDK, Go auth.FirebaseAdmin over the Firebase Admin Go SDK and auth.API) deletes accounts at a fake Identity
// Toolkit in its parity build (hooks.go useAuthAdmin, ParityServer.kt useAuthAdmin), rendered as for FCM.

// identityCompared are the headers Identity Toolkit acts on (content-type as its media type, as for FCM).
var identityCompared = []string{"authorization", "content-type", "x-goog-user-project"}

// identityIgnored are the headers each SDK adds for itself: the client's name and version (user-agent, x-client-version:
// "Java/Admin/9.11.0" and "Go/Admin/4.23.0", x-goog-api-client), the compression offer and the body's length.
var identityIgnored = map[string]bool{"user-agent": true, "x-client-version": true, "x-goog-api-client": true,
	"accept-encoding": true, "content-length": true}

// renderIdentity is one recorded Identity Toolkit request as the comparison's text.
func renderIdentity(r fcmRequest) (string, error) {
	return renderGoogle(r, identityCompared, identityIgnored)
}

// renderGoogle is one recorded request as the comparison's text: the method and URL, the compared headers (an absent one
// reads <absent>; a header in neither list is an error), the body as canonical JSON.
func renderGoogle(r fcmRequest, compared []string, ignored map[string]bool) (string, error) {
	var b strings.Builder
	fmt.Fprintf(&b, "%s %s\n", r.Method, r.URL)
	var unknown []string
	for name := range r.Headers {
		if name != strings.ToLower(name) {
			return "", fmt.Errorf("header %q not in lower case", name)
		}
		if !ignored[name] && !contains(compared, name) {
			unknown = append(unknown, name)
		}
	}
	if len(unknown) > 0 {
		sort.Strings(unknown)
		return "", fmt.Errorf("headers outside the compared and ignored lists: %s", strings.Join(unknown, ", "))
	}
	for _, name := range compared {
		value, ok := r.Headers[name]
		switch {
		case !ok:
			value = "<absent>"
		case name == "content-type":
			media, params, err := mime.ParseMediaType(value)
			if err != nil {
				return "", fmt.Errorf("content-type %q: %w", value, err)
			}
			for k, v := range params {
				if k != "charset" || !strings.EqualFold(v, "utf-8") {
					return "", fmt.Errorf("content-type %q: a parameter other than charset=UTF-8", value)
				}
			}
			value = media
		}
		fmt.Fprintf(&b, "%s: %s\n", name, value)
	}
	body, err := canonicalJSON(r.Body)
	if err != nil {
		return "", fmt.Errorf("body %q: %w", r.Body, err)
	}
	b.WriteString(body)
	return b.String(), nil
}

// canonicalJSON is one JSON value with object keys sorted, numbers as written, and encoding/json's escaping; trailing
// content is an error.
func canonicalJSON(s string) (string, error) {
	d := json.NewDecoder(strings.NewReader(s))
	d.UseNumber()
	var v any
	if err := d.Decode(&v); err != nil {
		return "", err
	}
	if rest := strings.Trim(s[d.InputOffset():], " \t\r\n"); rest != "" {
		return "", fmt.Errorf("content after the value")
	}
	var out bytes.Buffer
	e := json.NewEncoder(&out)
	e.SetEscapeHTML(false)
	if err := e.Encode(v); err != nil {
		return "", err
	}
	return strings.TrimSuffix(out.String(), "\n"), nil
}

func contains(list []string, s string) bool {
	for _, x := range list {
		if x == s {
			return true
		}
	}
	return false
}

// fcmError is an FCM error body (google.rpc.Status) with one FcmError detail when code is set.
func fcmError(status int, rpcStatus, code string) string {
	details := ""
	if code != "" {
		details = `,"details":[{"@type":"type.googleapis.com/google.firebase.fcm.v1.FcmError","errorCode":"` + code + `"}]`
	}
	return fmt.Sprintf(`{"error":{"code":%d,"message":"parity","status":%q%s}}`, status, rpcStatus, details)
}
