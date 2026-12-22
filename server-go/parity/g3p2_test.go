//go:build parity

package parity

import (
	"encoding/json"
	"fmt"
	"strings"
	"testing"
	"time"

	"github.com/google/uuid"

	"larmu.app/server/internal/crypto"
	"larmu.app/server/internal/service"
)

// G3 part 2 (docs/server-go-plan.md 5): the profile's own edits, the device screens (list, edit, removal, resync and its
// limit, a browser's ringer and its plan limit), and receipts one implementation sealed replayed by the other. The
// expected statuses are the Kotlin server's (Routes.kt, Accounts.kt); the comparison checks the rest.
var g3Part2 = []scenario{
	{name: "profile-edits", cross: true, run: profileEditsScenario},
	{name: "device-edits", cross: true, run: deviceEditsScenario},
	{name: "device-removal", cross: true, run: deviceRemovalScenario},
	{name: "resync", cross: true, run: resyncScenario},
	{name: "ringer", cross: true, run: ringerScenario},
	{name: "sealed-receipts", cross: true, run: sealedReceiptsScenario},
	{name: "refresh-limit", cross: true, run: refreshLimitScenario},
	{name: "cookie-encoding", run: cookieEncodingScenario},
	// README 알려진 차이 15, measured in CI #89: a malformed escape is Ktor's unhandled URLDecodeException there, the raw
	// value (no session) here. Each side is pinned on its own (first), so a change on either is noticed.
	{name: "cookie-malformed-escape/kotlin", first: "K", run: malformedCookie(500, "INTERNAL")},
	{name: "cookie-malformed-escape/go", first: "G", run: malformedCookie(401, "UNAUTHENTICATED")},
}

// refusals is the error code of every refusal these scenarios expect, by label (Accounts.kt, Routes.kt, Http.kt).
var refusals = map[string]string{
	"preferences without a session":             "UNAUTHENTICATED",
	"preferences without a key":                 "IDEMPOTENCY_KEY_REQUIRED",
	"preferences with an unknown member":        "INVALID_REQUEST",
	"preferences without a base revision":       "INVALID_REQUEST",
	"preferences with a base revision of 01":    "INVALID_REQUEST",
	"preferences with a numeric base revision":  "INVALID_REQUEST",
	"preferences with a bad language":           "INVALID_LOCALE",
	"preferences with a bad zone":               "INVALID_REQUEST",
	"preferences with a bad hour cycle":         "INVALID_REQUEST",
	"preferences on a stale revision":           "REVISION_CONFLICT",
	"preferences replayed with another body":    "IDEMPOTENCY_CONFLICT",
	"preferences on the old revision":           "REVISION_CONFLICT",
	"name blank":                                "INVALID_DISPLAY_NAME",
	"name of 41 code points":                    "INVALID_DISPLAY_NAME",
	"name with a control character":             "INVALID_DISPLAY_NAME",
	"name without a base revision":              "INVALID_REQUEST",
	"name on a stale revision":                  "REVISION_CONFLICT",
	"name by a browser without CSRF":            "CSRF_REQUIRED",
	"edit with a bad body and a bad id":         "INVALID_REQUEST",
	"edit a bad id":                             "NOT_FOUND",
	"edit an id with braces":                    "NOT_FOUND",
	"edit an id without dashes":                 "NOT_FOUND",
	"edit an id with a sign":                    "NOT_FOUND",
	"edit another user's id":                    "NOT_FOUND",
	"edit without a key":                        "IDEMPOTENCY_KEY_REQUIRED",
	"a fourth alarm device":                     "DEVICE_LIMIT_EXCEEDED",
	"a browser receiving alarms":                "WEB_CANNOT_RECEIVE_ALARMS",
	"a browser's push token":                    "WEB_HAS_NO_PUSH",
	"a newer plan algorithm":                    "PLAN_ALGORITHM_UNSUPPORTED",
	"a name with a control character":           "INVALID_DEVICE_NAME",
	"a blank name":                              "INVALID_DEVICE_NAME",
	"33 capabilities":                           "INVALID_REQUEST",
	"an empty capability":                       "INVALID_REQUEST",
	"a null capability":                         "INVALID_REQUEST",
	"a short push token":                        "INVALID_PUSH_TOKEN",
	"remove a bad id":                           "NOT_FOUND",
	"remove bob's device":                       "NOT_FOUND",
	"remove without a key":                      "IDEMPOTENCY_KEY_REQUIRED",
	"the removed android":                       "SESSION_REVOKED",
	"the removed desktop":                       "SESSION_REVOKED",
	"the removed browser":                       "SESSION_REVOKED",
	"after removing itself":                     "SESSION_REVOKED",
	"resync without a key":                      "IDEMPOTENCY_KEY_REQUIRED",
	"resync a bad id":                           "NOT_FOUND",
	"resync a browser":                          "WEB_CANNOT_RECEIVE_ALARMS",
	"resync a device not receiving":             "DEVICE_NOT_ALARM_ENABLED",
	"resync 4 is limited":                       "RATE_LIMITED",
	"still limited":                             "RATE_LIMITED",
	"after restart 4":                           "RATE_LIMITED",
	"ringer with a bad body":                    "INVALID_REQUEST",
	"ringer with a bad id":                      "NOT_FOUND",
	"ringer on an app":                          "RINGER_WEB_ONLY",
	"ringer on from the app":                    "RINGER_SELF_ONLY",
	"ringer on from another browser":            "RINGER_SELF_ONLY",
	"ringer over the plan":                      "RINGER_LIMIT_EXCEEDED",
	"ringer still over the plan":                "RINGER_LIMIT_EXCEEDED",
	"ringer of a browser whose session expired": "NOT_FOUND",
	"refresh 11 is limited":                     "RATE_LIMITED",
	"refresh still limited":                     "RATE_LIMITED",
	"refresh after restart 11":                  "RATE_LIMITED",
	"ringer of a signed-out browser":            "NOT_FOUND",
	"replay a receipt sealed for another key":   "IDEMPOTENCY_RECEIPT_UNREADABLE",
}

// expect is Do, and for a refusal Refuse with the code the table gives (a refusal without one fails).
func (s *S) expect(label string, want int, r Req) Resp {
	s.t.Helper()
	if want < 400 {
		return s.Do(label, want, r)
	}
	code, ok := refusals[label]
	if !ok {
		s.t.Errorf("%s: no error code for this refusal", label)
	}
	return s.Refuse(label, want, code, r)
}

func patch(path, body string, headers ...[2]string) Req {
	return Req{Method: "PATCH", Path: path, Body: body, Headers: headers}
}

func put(path, body string, headers ...[2]string) Req {
	return Req{Method: "PUT", Path: path, Body: body, Headers: headers}
}

func del(path string, headers ...[2]string) Req {
	return Req{Method: "DELETE", Path: path, Headers: headers}
}

func key(k string) [2]string { return H("Idempotency-Key", k) }

// web is one browser's session: the cookie, its CSRF token and the Origin an unsafe request needs.
type web struct{ cookie, csrf, device string }

func (w web) unsafe(k string) [][2]string {
	return [][2]string{cookie(w.cookie), H("X-CSRF-Token", w.csrf), H("Origin", origin), key(k)}
}

func browser(s *S, label, subject string) web {
	r := s.Do(label, 201, post("/sessions/web", fmt.Sprintf(`{"idToken":%q,"deviceName":%q}`, subject, label), H("Origin", origin)))
	return web{cookie: r.Cookie(cookieName), csrf: r.Field("csrfToken"), device: r.Field("deviceId")}
}

func profileEditsScenario(s *S) {
	s.Do("enroll", 200, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
	tok := s.Do("sign in", 201, post("/devices", deviceBody("dev:alice", "inst-alice-01", "ANDROID", ""))).Field("session.sessionToken")
	auth := bearer(tok)
	prefs := func(label string, want int, body, k string) Resp {
		return s.expect(label, want, patch("/account/preferences", body, auth, key(k)))
	}
	s.expect("preferences without a session", 401, patch("/account/preferences", `{"baseRevision":"1"}`, key("prefs-key-0000")))
	s.expect("preferences without a key", 400, patch("/account/preferences", `{"baseRevision":"1"}`, auth))
	prefs("preferences with an unknown member", 400, `{"baseRevision":"1","theme":"dark"}`, "prefs-key-0001")
	prefs("preferences without a base revision", 400, `{"uiLanguage":"en"}`, "prefs-key-0001")
	prefs("preferences with a base revision of 01", 400, `{"baseRevision":"01"}`, "prefs-key-0001")
	prefs("preferences with a numeric base revision", 400, `{"baseRevision":1}`, "prefs-key-0001")
	prefs("preferences with a bad language", 400, `{"uiLanguage":"und","baseRevision":"1"}`, "prefs-key-0001")
	prefs("preferences with a bad zone", 400, `{"displayZoneId":"Mars/Olympus","baseRevision":"1"}`, "prefs-key-0001")
	prefs("preferences with a bad hour cycle", 400, `{"hourCycle":"H24","baseRevision":"1"}`, "prefs-key-0001")
	prefs("preferences on a stale revision", 409, `{"uiLanguage":"en","baseRevision":"5"}`, "prefs-key-0001")
	s.Advance(time.Second)
	body := `{"uiLanguage":"en","formatLocale":"en-GB","displayZoneId":"Europe/London","hourCycle":"H12","baseRevision":"1"}`
	prefs("preferences", 200, body, "prefs-key-0002")
	prefs("preferences replayed", 200, body, "prefs-key-0002")
	prefs("preferences replayed with another body", 409, `{"uiLanguage":"ko","baseRevision":"1"}`, "prefs-key-0002")
	prefs("preferences on the old revision", 409, `{"uiLanguage":"ko","baseRevision":"1"}`, "prefs-key-0003")
	prefs("preferences changing nothing", 200, `{"baseRevision":"2"}`, "prefs-key-0004")
	prefs("preferences with nulls", 200, `{"uiLanguage":null,"formatLocale":null,"displayZoneId":null,"hourCycle":null,"baseRevision":"3"}`, "prefs-key-0005")
	s.Switch()
	s.Advance(time.Second)
	prefs("preferences after the switch", 200, `{"uiLanguage":"Und-KR","displayZoneId":"UTC","baseRevision":"4"}`, "prefs-key-0006")
	name := func(label string, want int, body, k string, headers ...[2]string) Resp {
		return s.expect(label, want, patch("/account/profile", body, append(headers, key(k))...))
	}
	name("name blank", 400, `{"displayName":" \t ","baseRevision":"5"}`, "name-key-0001", auth)
	name("name of 41 code points", 400, fmt.Sprintf(`{"displayName":%q,"baseRevision":"5"}`, longName(40)+"🙂"), "name-key-0001", auth)
	name("name with a control character", 400, `{"displayName":"A\u0007","baseRevision":"5"}`, "name-key-0001", auth)
	name("name without a base revision", 400, `{"displayName":"Alice"}`, "name-key-0001", auth)
	name("name on a stale revision", 409, `{"displayName":"Alice","baseRevision":"4"}`, "name-key-0001", auth)
	name("name", 200, `{"displayName":"  Alice 🙂  ","baseRevision":"5"}`, "name-key-0002", auth)
	name("name replayed", 200, `{"displayName":"  Alice 🙂  ","baseRevision":"5"}`, "name-key-0002", auth)
	s.Do("profile", 200, get("/account/profile", auth))
	w := browser(s, "Firefox", "dev:alice")
	s.expect("name by a browser without CSRF", 403, patch("/account/profile", `{"displayName":"Web","baseRevision":"6"}`, cookie(w.cookie), H("Origin", origin), key("name-key-0003")))
	s.Do("name by a browser", 200, patch("/account/profile", `{"displayName":"Web","baseRevision":"6"}`, w.unsafe("name-key-0003")...))
	// Receipts are the account's: the same key from another device of the account replays.
	name("name replayed from the app", 200, `{"displayName":"Web","baseRevision":"6"}`, "name-key-0003", auth)
}

func deviceEditsScenario(s *S) {
	s.Do("enroll", 200, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
	a := s.Do("sign in android", 201, post("/devices", deviceBody("dev:alice", "inst-alice-01", "ANDROID",
		`,"alarmEnabled":true,"pushToken":"push-token-alice-000001","pushEnvironment":"production","displayName":"Pixel"`)))
	b := s.Do("sign in a second android", 201, post("/devices", deviceBody("dev:alice", "inst-alice-02", "ANDROID",
		`,"alarmEnabled":true,"pushToken":"push-token-alice-000002"`)))
	c := s.Do("sign in desktop", 201, post("/devices", deviceBody("dev:alice", "inst-alice-03", "DESKTOP", `,"alarmEnabled":false`)))
	tokA := a.Field("session.sessionToken")
	idA, idB, idC := a.Field("device.deviceId"), b.Field("device.deviceId"), c.Field("device.deviceId")
	w := browser(s, "Firefox", "dev:alice")
	auth := bearer(tokA)
	edit := func(label string, want int, id, body, k string) Resp {
		return s.expect(label, want, patch("/devices/"+id, body, auth, key(k)))
	}
	s.Do("list", 200, get("/devices", auth))
	s.Do("list by the browser", 200, get("/devices", cookie(w.cookie)))
	edit("edit with a bad body and a bad id", 400, "nope", `{"alarmEnabled":1}`, "edit-key-0001")
	edit("edit a bad id", 404, "nope", `{}`, "edit-key-0001")
	// 36 characters java.util.UUID.fromString refuses or writes back otherwise (Http.kt parseUuid); fixed, so nothing random
	// is left in the rendering.
	edit("edit an id with braces", 404, "{6f1d2c3b-4a59-4e68-9d7c-0b1a2f3e4d}", `{}`, "edit-key-0001")
	edit("edit an id without dashes", 404, "6f1d2c3b4a594e689d7c0b1a2f3e4d5c0000", `{}`, "edit-key-0001")
	edit("edit an id with a sign", 404, "+f1d2c3b-4a59-4e68-9d7c-0b1a2f3e4d5c", `{}`, "edit-key-0001")
	edit("edit another user's id", 404, otherUser, `{}`, "edit-key-0001")
	s.expect("edit without a key", 400, patch("/devices/"+idB, `{}`, auth))
	edit("edit by an upper-case id", 200, strings.ToUpper(idB), `{"displayName":"Tablet"}`, "edit-key-0002")
	edit("switch the desktop on", 200, idC, `{"alarmEnabled":true}`, "edit-key-0003")
	d := s.Do("sign in a fourth device", 201, post("/devices", deviceBody("dev:alice", "inst-alice-04", "ANDROID", `,"alarmEnabled":false`)))
	edit("a fourth alarm device", 422, d.Field("device.deviceId"), `{"alarmEnabled":true}`, "edit-key-0004")
	edit("a browser receiving alarms", 422, w.device, `{"alarmEnabled":true}`, "edit-key-0004")
	edit("a browser's push token", 422, w.device, `{"pushToken":"push-token-browser-01"}`, "edit-key-0004")
	edit("a browser's push token, cleared", 200, w.device, `{"pushToken":"push-token-browser-01","clearPushToken":true}`, "edit-key-0005")
	edit("a newer plan algorithm", 422, idA, `{"planAlgorithmVersion":2}`, "edit-key-0006")
	edit("a name with a control character", 400, idA, `{"displayName":"A\u0007"}`, "edit-key-0006")
	edit("a blank name", 400, idA, `{"displayName":"   "}`, "edit-key-0006")
	caps := make([]string, 33)
	for i := range caps {
		caps[i] = fmt.Sprintf("cap%02d", i)
	}
	capsJSON, _ := json.Marshal(caps)
	edit("33 capabilities", 400, idA, `{"capabilities":`+string(capsJSON)+`}`, "edit-key-0006")
	edit("an empty capability", 400, idA, `{"capabilities":[""]}`, "edit-key-0006")
	edit("a null capability", 400, idA, `{"capabilities":[null]}`, "edit-key-0006")
	edit("a short push token", 400, idA, `{"pushToken":"short"}`, "edit-key-0006")
	s.Advance(time.Second)
	// take(64) and take(32) in UTF-16 units: an emoji across the boundary leaves '?' (validate.go take16).
	edit("every member", 200, idA, fmt.Sprintf(`{"capabilities":["ring","snooze"],"engineVersion":%q,"planAlgorithmVersion":1,`+
		`"tzdbVersion":%q,"schemaVersion":2,"appVersion":"0.4.0","osVersion":"Android 16","displayName":"  Pixel 10  ",`+
		`"pushToken":"push-token-alice-000003","pushEnvironment":"sandbox"}`, strings.Repeat("e", 63)+"🙂", strings.Repeat("t", 31)+"🙂"), "edit-key-0007")
	edit("every member replayed", 200, idA, fmt.Sprintf(`{"capabilities":["ring","snooze"],"engineVersion":%q,"planAlgorithmVersion":1,`+
		`"tzdbVersion":%q,"schemaVersion":2,"appVersion":"0.4.0","osVersion":"Android 16","displayName":"  Pixel 10  ",`+
		`"pushToken":"push-token-alice-000003","pushEnvironment":"sandbox"}`, strings.Repeat("e", 63)+"🙂", strings.Repeat("t", 31)+"🙂"), "edit-key-0007")
	s.Switch()
	s.Advance(time.Second)
	// Switching another device off tells it first (SYNC_FETCH_HINT DEVICE_DISABLED to it alone); switching one's own does not.
	edit("switch the other android off", 200, idB, `{"alarmEnabled":false}`, "edit-key-0009")
	edit("switch it off again", 200, idB, `{"alarmEnabled":false}`, "edit-key-0010")
	edit("take the other android's push token", 200, idA, `{"pushToken":"push-token-alice-000002"}`, "edit-key-0008")
	if r := edit("switch this android off", 200, idA, `{"alarmEnabled":false,"clearPushToken":true}`, "edit-key-0011"); !strings.Contains(r.Body, `"hasPushToken":false`) {
		s.t.Errorf("%s: clearPushToken left the token: %s", s.mode, r.Body)
	}
	edit("switch the desktop off", 200, idC, `{"alarmEnabled":false,"capabilities":[]}`, "edit-key-0012")
	edit("switch the fourth on", 200, d.Field("device.deviceId"), `{"alarmEnabled":true}`, "edit-key-0013")
	s.Do("edit by the browser", 200, patch("/devices/"+idB, `{"displayName":"Old tablet"}`, w.unsafe("edit-key-0014")...))
	s.Do("list after the edits", 200, get("/devices", auth))
}

func deviceRemovalScenario(s *S) {
	s.Do("enroll", 200, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
	s.Do("enroll bob", 200, post("/account/enroll", enrollBody("dev:bob", "Bob", "")))
	a := s.Do("sign in android", 201, post("/devices", deviceBody("dev:alice", "inst-alice-01", "ANDROID", `,"alarmEnabled":true,"pushToken":"push-token-alice-000001"`)))
	b := s.Do("sign in a second android", 201, post("/devices", deviceBody("dev:alice", "inst-alice-02", "ANDROID", `,"alarmEnabled":true,"pushToken":"push-token-alice-000002"`)))
	c := s.Do("sign in desktop", 201, post("/devices", deviceBody("dev:alice", "inst-alice-03", "DESKTOP", `,"alarmEnabled":true`)))
	bob := s.Do("sign in bob", 201, post("/devices", deviceBody("dev:bob", "inst-bob-01", "ANDROID", `,"alarmEnabled":true`)))
	tokA, tokB, tokC := a.Field("session.sessionToken"), b.Field("session.sessionToken"), c.Field("session.sessionToken")
	idA, idB, idC := a.Field("device.deviceId"), b.Field("device.deviceId"), c.Field("device.deviceId")
	w := browser(s, "Firefox", "dev:alice")
	auth := bearer(tokA)
	s.expect("remove a bad id", 404, del("/devices/nope", auth, key("remove-key-0001")))
	s.expect("remove bob's device", 404, del("/devices/"+bob.Field("device.deviceId"), auth, key("remove-key-0001")))
	s.expect("remove without a key", 400, del("/devices/"+idB, auth))
	s.Advance(time.Second)
	// The body is not read; the receipt is bound to an empty one.
	s.Do("remove the other android", 204, Req{Method: "DELETE", Path: "/devices/" + idB, Body: `{"ignored":true}`, Headers: [][2]string{auth, key("remove-key-0002")}})
	s.Do("remove it replayed", 204, del("/devices/"+idB, auth, key("remove-key-0002")))
	s.expect("the removed android", 401, get("/account/profile", bearer(tokB)))
	s.Switch()
	s.Advance(time.Second)
	s.Do("remove it again", 204, del("/devices/"+idB, auth, key("remove-key-0003")))
	s.Do("remove the desktop by the browser", 204, del("/devices/"+idC, w.unsafe("remove-key-0004")...))
	s.expect("the removed desktop", 401, get("/account/profile", bearer(tokC)))
	s.Do("list", 200, get("/devices", auth))
	s.Do("remove the browser from the app", 204, del("/devices/"+w.device, auth, key("remove-key-0005")))
	s.expect("the removed browser", 401, get("/sessions/csrf", cookie(w.cookie)))
	s.Advance(time.Second)
	s.Do("remove this android", 204, del("/devices/"+idA, auth, key("remove-key-0006")))
	s.expect("after removing itself", 401, get("/devices", auth))
	s.Do("sign in again", 201, post("/devices", deviceBody("dev:alice", "inst-alice-02", "ANDROID", `,"alarmEnabled":true`)))
}

func resyncScenario(s *S) {
	s.Do("enroll", 200, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
	a := s.Do("sign in android", 201, post("/devices", deviceBody("dev:alice", "inst-alice-01", "ANDROID", `,"alarmEnabled":true,"pushToken":"push-token-alice-000001"`)))
	b := s.Do("sign in a second android", 201, post("/devices", deviceBody("dev:alice", "inst-alice-02", "ANDROID", `,"alarmEnabled":false,"pushToken":"push-token-alice-000002"`)))
	c := s.Do("sign in desktop", 201, post("/devices", deviceBody("dev:alice", "inst-alice-03", "DESKTOP", `,"alarmEnabled":true`)))
	auth := bearer(a.Field("session.sessionToken"))
	idA, idB, idC := a.Field("device.deviceId"), b.Field("device.deviceId"), c.Field("device.deviceId")
	w := browser(s, "Firefox", "dev:alice")
	resync := func(label string, want int, id, k string, headers ...[2]string) Resp {
		if len(headers) == 0 {
			headers = [][2]string{auth}
		}
		return s.expect(label, want, post("/devices/"+id+"/resync", "", append(headers, key(k))...))
	}
	s.expect("resync without a key", 400, post("/devices/"+idA+"/resync", "", auth))
	resync("resync a bad id", 404, "nope", "resync-key-0001")
	resync("resync a browser", 422, w.device, "resync-key-0001")
	resync("resync a device not receiving", 422, idB, "resync-key-0001")
	for i := 1; i <= 3; i++ {
		s.Advance(time.Second)
		resync(fmt.Sprintf("resync %d", i), 204, idA, fmt.Sprintf("resync-key-%04d", 10+i))
	}
	resync("resync 4 is limited", 429, idA, "resync-key-0014")
	resync("resync 3 replayed", 204, idA, "resync-key-0013")
	resync("another device has its own bucket", 204, idC, "resync-key-0015", cookie(w.cookie), H("X-CSRF-Token", w.csrf), H("Origin", origin))
	// The first hit was 2s before now: it leaves the window ten minutes after it, not a millisecond earlier.
	s.Advance(10*time.Minute - 2*time.Second - time.Millisecond)
	resync("still limited", 429, idA, "resync-key-0016")
	s.Advance(time.Millisecond)
	resync("the first has left the window", 204, idA, "resync-key-0017")
	s.Switch() // the buckets are in memory: a restarted server starts empty
	for i := 1; i <= 3; i++ {
		resync(fmt.Sprintf("after restart %d", i), 204, idA, fmt.Sprintf("resync-key-%04d", 20+i))
	}
	resync("after restart 4", 429, idA, "resync-key-0024")
}

func ringerScenario(s *S) {
	s.Do("enroll", 200, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
	a := s.Do("sign in android", 201, post("/devices", deviceBody("dev:alice", "inst-alice-01", "ANDROID", `,"alarmEnabled":true`)))
	auth := bearer(a.Field("session.sessionToken"))
	idA := a.Field("device.deviceId")
	// PAID keeps three browsers and lets three ring; no G3 route changes the plan.
	s.Exec(`UPDATE users SET plan = 'PAID' WHERE auth_subject = 'alice'`)
	w1 := browser(s, "Firefox", "dev:alice")
	s.Advance(time.Second)
	w2 := browser(s, "Chrome", "dev:alice")
	s.Advance(time.Second)
	w3 := browser(s, "Safari", "dev:alice")
	ringer := func(label string, want int, id, body string, headers ...[2]string) Resp {
		return s.expect(label, want, put("/devices/"+id+"/ringer", body, headers...))
	}
	ringer("ringer with a bad body", 400, w1.device, `{"enabled":"yes"}`, w1.unsafe("ringer-key-0001")...)
	ringer("ringer with a bad id", 404, "nope", `{"enabled":true}`, w1.unsafe("ringer-key-0001")...)
	ringer("ringer on an app", 422, idA, `{"enabled":true}`, w1.unsafe("ringer-key-0001")...)
	ringer("ringer on from the app", 403, w1.device, `{"enabled":true}`, auth, key("ringer-key-0001"))
	ringer("ringer on from another browser", 403, w1.device, `{"enabled":true}`, w2.unsafe("ringer-key-0001")...)
	s.Advance(time.Second)
	ringer("ringer on", 200, w1.device, `{"enabled":true}`, w1.unsafe("ringer-key-0002")...)
	ringer("ringer on replayed", 200, w1.device, `{"enabled":true}`, w1.unsafe("ringer-key-0002")...)
	ringer("ringer on again", 200, w1.device, `{"enabled":true}`, w1.unsafe("ringer-key-0003")...)
	ringer("second ringer on", 200, w2.device, `{"enabled":true}`, w2.unsafe("ringer-key-0004")...)
	ringer("third ringer on", 200, w3.device, `{"enabled":true}`, w3.unsafe("ringer-key-0005")...)
	s.Do("list with three ringers", 200, get("/devices", auth))
	s.Exec(`UPDATE users SET plan = 'FREE' WHERE auth_subject = 'alice'`)
	s.Switch()
	s.Advance(time.Second)
	ringer("ringer off from the app", 200, w1.device, `{"enabled":false}`, auth, key("ringer-key-0006"))
	ringer("ringer off again", 200, w1.device, `{"enabled":false}`, auth, key("ringer-key-0007"))
	// FREE lets one browser ring: two others ring already, so the 422 names both.
	ringer("ringer over the plan", 422, w1.device, `{"enabled":true}`, w1.unsafe("ringer-key-0008")...)
	ringer("ringer off from another browser", 200, w3.device, `{"enabled":false}`, w2.unsafe("ringer-key-0009")...)
	ringer("ringer still over the plan", 422, w1.device, `{"enabled":true}`, w1.unsafe("ringer-key-0010")...)
	ringer("the ringing browser off", 200, w2.device, `{"enabled":false}`, w2.unsafe("ringer-key-0011")...)
	ringer("ringer within the plan", 200, w1.device, `{"enabled":true}`, w1.unsafe("ringer-key-0012")...)
	s.Do("list after", 200, get("/devices", cookie(w1.cookie)))
	// A browser whose session ended is not live: its ringer is not found.
	s.Do("sign the third browser out", 204, post("/sessions/revoke", "", w3.unsafe("ringer-key-0013")...))
	ringer("ringer of a signed-out browser", 404, w3.device, `{"enabled":false}`, auth, key("ringer-key-0014"))
	// Browsers whose sessions expired keep their rows (not revoked) but are not live: not listed, their ringer not found.
	s.Advance(7 * 24 * time.Hour)
	if r := s.Do("list after the browsers' sessions expired", 200, get("/devices", auth)); strings.Contains(r.Body, `"WEB"`) {
		s.t.Errorf("%s: a browser without a live session is listed: %s", s.mode, r.Body)
	}
	ringer("ringer of a browser whose session expired", 404, w1.device, `{"enabled":false}`, auth, key("ringer-key-0015"))
}

// refreshLimitScenario: a desktop's session refreshes ten times an hour (Accounts.kt SessionPolicy.REFRESH_PER_HOUR, per
// device, in memory); a lost answer's replay is not counted, and a restarted server starts with an empty bucket.
func refreshLimitScenario(s *S) {
	s.Do("enroll", 200, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
	tok := s.Do("sign in desktop", 201, post("/devices", deviceBody("dev:alice", "inst-alice-pc", "DESKTOP", `,"alarmEnabled":true`))).Field("session.sessionToken")
	refresh := func(label string, want int, n int) {
		s.t.Helper()
		r := s.expect(label, want, post("/sessions/refresh", "", bearer(tok), key(fmt.Sprintf("refresh-key-%04d", n))))
		if want == 200 {
			tok = r.Field("sessionToken")
		}
	}
	var last string
	for i := 1; i <= 10; i++ {
		s.Advance(time.Second)
		last = tok
		refresh(fmt.Sprintf("refresh %d", i), 200, i)
	}
	refresh("refresh 11 is limited", 429, 11)
	s.Do("replay the tenth answer", 200, post("/sessions/refresh", "", bearer(last), key("refresh-key-0010")))
	// The first refresh was 9s before now: it leaves the window an hour after it, not a millisecond earlier.
	s.Advance(time.Hour - 9*time.Second - time.Millisecond)
	refresh("refresh still limited", 429, 12)
	s.Advance(time.Millisecond)
	refresh("refresh after the first left the window", 200, 13)
	s.Switch() // a restarted server starts with an empty bucket
	for i := 1; i <= 10; i++ {
		refresh(fmt.Sprintf("refresh after restart %d", i), 200, 20+i)
	}
	refresh("refresh after restart 11", 429, 31)
}

// cookieEncodingScenario (README 알려진 차이 15): the session cookie's value as the servers decode it (Ktor
// CookieEncoding.URI_ENCODING there, routes.go requestCookie here). A real token with one character percent-encoded
// authenticates only if the value is decoded. Measured against the Kotlin server (CI #89): both decode it, both take the
// value in double quotes, and a '+' after the token is no session for either.
func cookieEncodingScenario(s *S) {
	s.Do("enroll", 200, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
	c := browser(s, "Firefox", "dev:alice").cookie
	// The encoded token has no name in the rendering, so the request is recorded with the header described (Req.Logged).
	described := func(label, value, how string, want int) {
		s.Do(label, want, Req{Method: "GET", Path: "/sessions/csrf", Headers: [][2]string{cookie(value)},
			Logged: [][2]string{H("Cookie", cookieName+"=<the session token, "+how+">")}})
	}
	encoded := strings.Replace(c, "las_", "las%5F", 1)
	described("cookie with a percent-encoded character", encoded, "its _ written %5F", 200)
	described("cookie with a lower-case escape", strings.Replace(c, "las_", "las%5f", 1), "its _ written %5f", 200)
	described("cookie in quotes, encoded", `"`+encoded+`"`, "its _ written %5F, in double quotes", 200)
	s.Refuse("cookie with a plus", 401, "UNAUTHENTICATED", get("/sessions/csrf", cookie(c+"+")))
	s.Do("cookie in quotes", 200, get("/sessions/csrf", cookie(`"`+c+`"`)))
	s.Do("the cookie as set", 200, get("/sessions/csrf", cookie(c)))
}

// malformedCookie sends a session cookie with a malformed escape after a real token, as only a broken or hostile client
// would, and expects one implementation's answer.
func malformedCookie(status int, code string) func(*S) {
	return func(s *S) {
		s.Do("enroll", 200, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
		c := browser(s, "Firefox", "dev:alice").cookie
		s.Refuse("cookie with a malformed escape", status, code, get("/sessions/csrf", cookie(c+"%zz")))
		s.Refuse("cookie with a trailing percent", status, code, get("/sessions/csrf", cookie(c+"%")))
		s.Do("the cookie as set", 200, get("/sessions/csrf", cookie(c)))
	}
}

// sealedReceiptsScenario: a receipt sealed by the implementation not serving is replayed by the serving one (Core.kt
// ReceiptSeal, records.go SealReceipt/OpenReceipt): the same master key, key derivation, format and associated data both
// ways. A receipt sealed for another key does not open (410), and the hooks then open what each implementation sealed.
func sealedReceiptsScenario(s *S) {
	s.Do("enroll", 200, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
	a := s.Do("sign in android", 201, post("/devices", deviceBody("dev:alice", "inst-alice-01", "ANDROID", "")))
	auth, user := bearer(a.Field("session.sessionToken")), a.Field("session.userId")
	const k = "sealed-key-0001"
	body := `{"displayName":"Alice 2","baseRevision":"1"}`
	clear := s.Do("name", 200, patch("/account/profile", body, auth, key(k))).Body
	stored := `SELECT response_body FROM action_receipts WHERE user_id::text = $1 AND idem_key = $2`
	if got := s.Stored(stored, user, k); got != clear {
		s.t.Errorf("%s: the receipt holds %q, want the answer %q in clear", s.mode, got, clear)
	}
	reseal := func(i *impl, idemKey string) {
		s.t.Helper()
		v := i.seal(s.t, user, idemKey, clear)
		if v.NeedsSeal || !strings.HasPrefix(v.Sealed, "sealed:v1:") {
			s.t.Errorf("%s: %s sealed %q as %+v", s.mode, i.name, clear, v)
		}
		s.Exec(`UPDATE action_receipts SET response_body = $3 WHERE user_id::text = $1 AND idem_key = $2`, user, k, v.Sealed)
	}
	replay := func(label string) {
		s.t.Helper()
		r := s.Do(label, 200, patch("/account/profile", body, auth, key(k)))
		if r.Body != clear || r.Header.Get("Idempotency-Replayed") != "true" {
			s.t.Errorf("%s/%s %s: %q (replayed %q), want %q replayed", s.mode, s.current().name, label, r.Body, r.Header.Get("Idempotency-Replayed"), clear)
		}
	}
	reseal(s.other(), k)
	replay("replay a receipt the other implementation sealed")
	reseal(s.other(), "sealed-key-9999")
	s.expect("replay a receipt sealed for another key", 410, patch("/account/profile", body, auth, key(k)))
	reseal(s.current(), k)
	replay("replay a receipt this implementation sealed")
	s.Switch()
	replay("replay after the switch")
	reseal(s.other(), k)
	replay("replay after the switch, sealed by the other")
}

// sealRule is ReceiptSeal's rule by hand: a body is sealed when it has a JSON string member named token or …Token
// ([A-Za-z0-9_]* then t or T, "oken", as the servers write JSON: no spaces).
var sealRule = []struct {
	body string
	want bool
}{
	{`{"token":"abc"}`, true},
	{`{"inviteId":"x","token":"abc","maxUses":1}`, true},
	{`{"jobId":"x","status":"PENDING","statusToken":"abc"}`, true},
	{`{"userId":"u","sessionToken":"las_x"}`, true},
	{`{"Token":"x"}`, true},
	{`{"a_9Token":"x"}`, true},
	{`{"device":{"pushToken":"x"}}`, true},
	{`"token":"`, true},
	{`{"hasPushToken":true}`, false},
	{`{"token":null}`, false},
	{`{"token": "x"}`, false},
	{`{"x-token":"y"}`, false},
	{`{"tokens":"x"}`, false},
	{`{"TOKEN":"x"}`, false},
	{`{"myTOken":"x"}`, false},
	{`{"émToken":"x"}`, false},
	{`{"note":"\"myToken\":\"x"}`, false},
	{`{"tokens":["a"]}`, false},
	{``, false},
}

// checkSealRule holds both implementations to the rule (no G3 route answers a body with a secret, so the scenarios cannot)
// and opens what each sealed with the Go code, for another row's key nothing.
func (h *harness) checkSealRule(t *testing.T) {
	impls := []*impl{h.golang}
	if h.kotlin != nil {
		impls = append(impls, h.kotlin)
	}
	keys := crypto.DeriveKeys(h.master)
	user := uuid.MustParse("6f1d2c3b-4a59-4e68-9d7c-0b1a2f3e4d5c")
	for _, i := range impls {
		for n, c := range sealRule {
			idemKey := fmt.Sprintf("rule-key-%04d", n)
			v := i.seal(t, user.String(), idemKey, c.body)
			if v.NeedsSeal != c.want {
				t.Errorf("%s: needsSeal(%q) = %v, want %v", i.name, c.body, v.NeedsSeal, c.want)
			}
			if got, ok := service.OpenReceipt(keys.Receipt, user, idemKey, v.Sealed); !ok || got != c.body {
				t.Errorf("%s: %q sealed does not open in Go (%v, %q)", i.name, c.body, ok, got)
			}
			if _, ok := service.OpenReceipt(keys.Receipt, user, idemKey+"x", v.Sealed); ok {
				t.Errorf("%s: %q sealed opens under another key", i.name, c.body)
			}
		}
	}
}
