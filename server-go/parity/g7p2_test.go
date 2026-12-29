//go:build parity

package parity

import (
	"encoding/json"
	"fmt"
	"strings"
	"time"
)

// G7 part 2 (docs/server-go-plan.md 4.2 1): the Kotlin server's tests the earlier scenarios left out (parity/coverage.md
// names, for each Kotlin test, what sees it), as scenarios through both servers. Each asserts what it expects, so a run of
// the Go server alone checks the values too; the comparison with the Kotlin server checks every byte.
var g7Part2 = []scenario{
	{name: "device-relogin", cross: true, run: deviceReloginScenario},
	{name: "device-install-keys", cross: true, run: deviceInstallKeysScenario},
	{name: "expected-user", cross: true, run: expectedUserScenario},
	{name: "device-limit-lowered", cross: true, run: deviceLimitLoweredScenario},
	{name: "device-names", cross: true, run: deviceNamesScenario},
	{name: "web-names", cross: true, run: webNamesScenario},
	{name: "web-replace", run: webReplaceScenario}, // an open stream does not cross a switch
	{name: "web-session-limit", cross: true, run: webSessionLimitScenario},
	{name: "rate-limit-forwarded", run: rateLimitForwardedScenario}, // the buckets are in memory
}

// member is the JSON text of a member of a JSON answer ("device.alarmEnabled"), compact; "" when absent.
func member(r Resp, path string) string {
	var v any
	if json.Unmarshal([]byte(r.Body), &v) != nil {
		return ""
	}
	for _, p := range strings.Split(path, ".") {
		m, ok := v.(map[string]any)
		if !ok {
			return ""
		}
		if v, ok = m[p]; !ok {
			return ""
		}
	}
	b, _ := json.Marshal(v)
	return string(b)
}

// deviceList is a GET /devices answer as "active/limit" and each device "platform:alarmEnabled:hasPushToken" (with
// ":current" for the asking one), in the answer's order: the table's row order on both servers (no ORDER BY, as
// Accounts.kt listDevices), which the same statements leave the same.
func deviceList(s *S, r Resp, label, want string) {
	s.t.Helper()
	var l struct {
		Devices []struct {
			Platform     string `json:"platform"`
			AlarmEnabled bool   `json:"alarmEnabled"`
			HasPushToken bool   `json:"hasPushToken"`
			Current      bool   `json:"current"`
		} `json:"devices"`
		Active int `json:"activeAlarmDevices"`
		Limit  int `json:"alarmDeviceLimit"`
	}
	if !decodeInto(s, r, label, &l) {
		return
	}
	parts := []string{fmt.Sprintf("%d/%d", l.Active, l.Limit)}
	for _, d := range l.Devices {
		p := fmt.Sprintf("%s:%t:%t", d.Platform, d.AlarmEnabled, d.HasPushToken)
		if d.Current {
			p += ":current"
		}
		parts = append(parts, p)
	}
	s.assert(label, strings.Join(parts, " "), want)
}

// signIn is POST /devices for subject's Android device on installation, a second after the last request, so that each
// sign-in has an instant of its own.
func signIn(s *S, label, subject, installation, extra string, want int) Resp {
	s.t.Helper()
	s.Advance(time.Second)
	return s.expectCode(label, want, post("/devices", deviceBody("dev:"+subject, installation, "ANDROID", extra)))
}

// expectCode is Do for a success, Refuse with the code the label's table entry or the default gives.
func (s *S) expectCode(label string, want int, r Req) Resp {
	s.t.Helper()
	if want < 400 {
		return s.Do(label, want, r)
	}
	if code, ok := g7Refusals[label]; ok {
		return s.Refuse(label, want, code, r)
	}
	return s.expect(label, want, r)
}

// g7Refusals are the error codes of this file's refusals (Kotlin's, by hand).
var g7Refusals = map[string]string{
	"a fourth installation switched on":            "DEVICE_LIMIT_EXCEEDED",
	"bob edits alice's phone":                      "NOT_FOUND",
	"bob removes alice's phone":                    "NOT_FOUND",
	"another key with alarms":                      "DEVICE_LIMIT_EXCEEDED",
	"a short install key":                          "INVALID_INSTALL_KEY",
	"bob's alarm with alice's CSRF token":          "ACCOUNT_MISMATCH",
	"bob's alarm for alice":                        "ACCOUNT_MISMATCH",
	"bob's participation for alice":                "ACCOUNT_MISMATCH",
	"bob's alarms for alice":                       "ACCOUNT_MISMATCH",
	"bob's bearer alarm for alice":                 "ACCOUNT_MISMATCH",
	"bob's bearer alarm for alice, without a key":  "ACCOUNT_MISMATCH",
	"a sixth phone on":                             "DEVICE_LIMIT_EXCEEDED",
	"the fifth on again":                           "DEVICE_LIMIT_EXCEEDED",
	"the fourth on again":                          "DEVICE_LIMIT_EXCEEDED",
	"the office rings over the plan":               "RINGER_LIMIT_EXCEEDED",
	"the replaced browser's devices":               "SESSION_REVOKED",
	"the replaced browser's ring plan":             "SESSION_REVOKED",
	"the replaced browser rings":                   "SESSION_REVOKED",
	"the second browser's ring plan":               "RINGER_NOT_ENABLED",
	"the signed-out browser's devices":             "SESSION_REVOKED",
	"the oldest browser":                           "SESSION_REVOKED",
	"the browser after the phone signed out all":   "SESSION_REVOKED",
	"enroll attempt 31 from another first address": "RATE_LIMITED",
}

// deviceReloginScenario (AccountDeviceTest reloginWithoutAlarmEnabledKeepsTheStoredReceiving,
// onlySwitchingOnCountsAgainstTheDeviceLimit, pushTokenMovesBetweenAccountsAndIsNeverReturned; S1d5Test
// theNextAccountOnTheInstallationTakesTheAddress): a sign-in without alarmEnabled keeps what the row has (a new one starts
// off), only switching on counts against the plan (also above a lowered limit), one push address routes to one row across
// accounts, another account's devices are 404, and the next account on an installation takes its address from the
// removed row, whose SESSION_REVOKED then goes nowhere.
func deviceReloginScenario(s *S) {
	s.Do("enroll Alice", 200, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
	enabled := func(label, installation, extra, want string) Resp {
		s.t.Helper()
		r := signIn(s, label, "alice", installation, extra, 201)
		s.assert(label+": alarmEnabled", member(r, "device.alarmEnabled"), want)
		return r
	}
	phone := enabled("a new installation without the value", "inst-alice-01", "", "false")
	phoneID := phone.Field("device.deviceId")
	enabled("the phone switched on", "inst-alice-01", `,"alarmEnabled":true`, "true")
	enabled("the phone renews without the value", "inst-alice-01", "", "true")
	tablet := enabled("the tablet", "inst-alice-02", `,"alarmEnabled":false`, "false")
	tab := bearer(tablet.Field("session.sessionToken"))
	s.Do("the tablet switches the phone off", 200, patch("/devices/"+phoneID, `{"alarmEnabled":false}`, tab, key("relogin-key-0001")))
	enabled("the phone renews after it was switched off", "inst-alice-01", "", "false")
	enabled("the phone switched on again", "inst-alice-01", `,"alarmEnabled":true`, "true")
	enabled("the phone switched off by itself", "inst-alice-01", `,"alarmEnabled":false`, "false")
	enabled("the phone on before its removal", "inst-alice-01", `,"alarmEnabled":true`, "true")
	s.Do("the tablet removes the phone", 204, del("/devices/"+phoneID, tab, key("relogin-key-0002")))
	enabled("the removed installation without the value", "inst-alice-01", "", "false")

	// The buckets are in memory: the switch starts the sign-in limit (30 an address) again.
	s.Switch()
	s.Advance(time.Minute)
	enabled("the phone on", "inst-alice-01", `,"alarmEnabled":true`, "true")
	enabled("a third installation on", "inst-alice-03", `,"alarmEnabled":true`, "true")
	four := enabled("a fourth installation on", "inst-alice-04", `,"alarmEnabled":true`, "true")
	enabled("a fifth installation without the value", "inst-alice-05", "", "false")
	enabled("the fifth renews without the value", "inst-alice-05", "", "false")
	signIn(s, "a fourth installation switched on", "alice", "inst-alice-05", `,"alarmEnabled":true`, 422)
	s.Exec(`UPDATE users SET plan = 'PAID' WHERE auth_subject = 'alice'`)
	enabled("the fifth on under PAID", "inst-alice-05", `,"alarmEnabled":true`, "true")
	s.Exec(`UPDATE users SET plan = 'FREE' WHERE auth_subject = 'alice'`)
	kept := enabled("the fifth renews above the lowered limit", "inst-alice-05", "", "true")
	enabled("the phone switched on above the lowered limit", "inst-alice-01", `,"alarmEnabled":true`, "true")
	deviceList(s, s.Do("alice's devices", 200, get("/devices", bearer(kept.Field("session.sessionToken")))), "alice's devices",
		"4/3 ANDROID:false:false ANDROID:true:false ANDROID:true:false ANDROID:true:false ANDROID:true:false:current")
	enabled("a sixth installation without the value", "inst-alice-06", "", "false")

	// One push address, one row: bob on the same installation takes it from alice's row.
	s.Do("enroll Bob", 200, post("/account/enroll", enrollBody("dev:bob", "Bob", "")))
	alice := bearer(four.Field("session.sessionToken"))
	aliceFour := four.Field("device.deviceId")
	s.Do("alice's push address", 200, patch("/devices/"+aliceFour, `{"pushToken":"same-physical-token-0123456789"}`, alice, key("relogin-key-0003")))
	b := signIn(s, "bob on alice's installation", "bob", "inst-alice-04", "", 201)
	bob := bearer(b.Field("session.sessionToken"))
	s.Do("bob's push address", 200, patch("/devices/"+b.Field("device.deviceId"), `{"pushToken":"same-physical-token-0123456789"}`, bob, key("relogin-key-0004")))
	s.state("alice's row lost the address", `SELECT (push_token_hash IS NOT NULL)::text FROM devices WHERE id = $1`, "false", aliceFour)
	deviceList(s, s.Do("bob's devices", 200, get("/devices", bob)), "bob's devices", "0/3 ANDROID:false:true:current")
	s.Do("bob edits alice's phone", 404, patch("/devices/"+aliceFour, `{"pushToken":"stolen-token-0123456789"}`, bob, key("relogin-key-0005")))
	s.Do("bob removes alice's phone", 404, del("/devices/"+aliceFour, bob, key("relogin-key-0006")))

	// The removed row keeps its address for its SESSION_REVOKED until the next account on the installation takes it.
	seven := signIn(s, "alice's seventh installation", "alice", "inst-alice-07", `,"pushToken":"push-token-shared-0000001"`, 201)
	sevenID := seven.Field("device.deviceId")
	s.Do("alice removes the seventh", 204, del("/devices/"+sevenID, alice, key("relogin-key-0007")))
	s.state("the removed row's address", `SELECT (push_token_hash IS NOT NULL)::text FROM devices WHERE id = $1`, "true", sevenID)
	signIn(s, "bob on the removed installation", "bob", "inst-alice-07", `,"pushToken":"push-token-shared-0000001"`, 201)
	s.state("the removed row's address after bob", `SELECT (push_token_hash IS NOT NULL)::text FROM devices WHERE id = $1`, "false", sevenID)
	for _, p := range s.Drain("drain") {
		if strings.Contains(p, "push-token-shared-0000001") && strings.Contains(p, "SESSION_REVOKED") {
			s.t.Errorf("%s/%s: the removed row's SESSION_REVOKED went to bob's address: %s", s.mode, s.current().name, p)
		}
	}
}

// deviceInstallKeysScenario (AccountDeviceTest reinstalledAppTakesItsDeviceOver): a reinstall with the same install key
// takes its device row over (receiving as it was, the old address gone, a new session epoch, the old session over); the
// key is per platform and account; another key is a new installation; a removed row gives its key up; a short key is 400;
// only a keyed hash is stored.
func deviceInstallKeysScenario(s *S) {
	s.Do("enroll Alice", 200, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
	k := strings.Repeat("a", 64)
	withKey := func(extra string) string { return `,"alarmEnabled":true,"installKey":"` + k + `"` + extra }
	first := signIn(s, "the phone", "alice", "inst-alice-01", withKey(`,"pushToken":"push-token-alice-0000001"`), 201)
	firstID := first.Field("device.deviceId")
	signIn(s, "the second", "alice", "inst-alice-02", `,"alarmEnabled":true`, 201)
	signIn(s, "the third", "alice", "inst-alice-03", `,"alarmEnabled":true`, 201)
	old := bearer(first.Field("session.sessionToken"))
	again := signIn(s, "the phone reinstalled", "alice", "inst-alice-1b", withKey(""), 201)
	s.wantField("the phone reinstalled", again, "device.deviceId", firstID)
	s.assert("the phone reinstalled: receiving, no address", member(again, "device.alarmEnabled")+" "+member(again, "device.hasPushToken"), "true false")
	if a, b := member(first, "session.sessionEpoch"), member(again, "session.sessionEpoch"); a >= b {
		s.t.Errorf("%s/%s: session epoch %s, then %s", s.mode, s.current().name, a, b)
	}
	deviceList(s, s.Do("the devices after the reinstall", 200, get("/devices", bearer(again.Field("session.sessionToken")))),
		"the devices after the reinstall", "3/3 ANDROID:true:false ANDROID:true:false ANDROID:true:false:current")
	s.Do("the old session", 401, get("/devices", old))
	s.Switch()
	s.Advance(time.Second)
	ios := s.Do("an iPhone with the same key", 201, post("/devices", deviceBody("dev:alice", "inst-alice-ios", "IOS", `,"alarmEnabled":false,"installKey":"`+k+`"`)))
	iosID := ios.Field("device.deviceId")
	if iosID == firstID {
		s.t.Errorf("%s/%s: the iPhone took the phone's row", s.mode, s.current().name)
	}
	s.wantField("the phone reinstalled again", signIn(s, "the phone reinstalled again", "alice", "inst-alice-1d", withKey(""), 201), "device.deviceId", firstID)
	s.Advance(time.Second)
	s.wantField("the iPhone reinstalled", s.Do("the iPhone reinstalled", 201, post("/devices", deviceBody("dev:alice", "inst-alice-ios-b", "IOS",
		`,"alarmEnabled":false,"installKey":"`+k+`"`))), "device.deviceId", iosID)
	s.state("each platform's row keeps the key", `SELECT (a.install_key_hash = b.install_key_hash AND a.install_key_hash IS NOT NULL)::text
		FROM devices a, devices b WHERE a.id = $1 AND b.id = $2`, "true", firstID, iosID)
	later := signIn(s, "the phone's own installation later", "alice", "inst-alice-1d", withKey(""), 201)
	s.wantField("the phone's own installation later", later, "device.deviceId", firstID)
	alice := bearer(later.Field("session.sessionToken"))
	b64 := strings.Repeat("b", 64)
	signIn(s, "another key with alarms", "alice", "inst-alice-04", `,"alarmEnabled":true,"installKey":"`+b64+`"`, 422)
	if id := signIn(s, "another key without alarms", "alice", "inst-alice-04", `,"alarmEnabled":false,"installKey":"`+b64+`"`, 201).Field("device.deviceId"); id == firstID {
		s.t.Errorf("%s/%s: another key took the phone's row", s.mode, s.current().name)
	}
	s.Do("enroll Bob", 200, post("/account/enroll", enrollBody("dev:bob", "Bob", "")))
	if id := signIn(s, "bob with the same key", "bob", "inst-bob-01", withKey(""), 201).Field("device.deviceId"); id == firstID {
		s.t.Errorf("%s/%s: bob took alice's row", s.mode, s.current().name)
	}
	deviceList(s, s.Do("alice's devices", 200, get("/devices", alice)), "alice's devices",
		"3/3 ANDROID:true:false ANDROID:true:false ANDROID:true:false:current IOS:false:false ANDROID:false:false")
	tablet := signIn(s, "the second again", "alice", "inst-alice-02", "", 201)
	s.Do("the second removes the phone", 204, del("/devices/"+firstID, bearer(tablet.Field("session.sessionToken")), key("keys-key-0001")))
	fresh := signIn(s, "a reinstall after the removal", "alice", "inst-alice-1c", withKey(""), 201)
	freshID := fresh.Field("device.deviceId")
	if freshID == firstID {
		s.t.Errorf("%s/%s: the removed row was taken over", s.mode, s.current().name)
	}
	s.state("the removed row gave its key up", `SELECT (install_key_hash IS NULL)::text FROM devices WHERE id = $1`, "true", firstID)
	s.state("the new row and the iPhone keep the key", `SELECT (a.install_key_hash = b.install_key_hash)::text
		FROM devices a, devices b WHERE a.id = $1 AND b.id = $2`, "true", freshID, iosID)
	signIn(s, "a short install key", "alice", "inst-alice-05", `,"installKey":"short"`, 400)
	s.state("the stored key", `SELECT (install_key_hash <> $2)::text || ' ' || length(install_key_hash) FROM devices WHERE id = $1`,
		"true 64", freshID, k)
}

// expectedUserScenario (ExpectedUserTest aRequestForAnotherAccountWritesNothingThere): with X-Expected-User naming another
// account a write or a read is 409 ACCOUNT_MISMATCH before anything else (alice's CSRF token on bob's cookie included),
// nothing is written and no receipt kept; the same key then makes the alarm in alice's own session; without the header
// nothing changes. The bearer path the same.
func expectedUserScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	signUp(s, "bob", "Bob")
	aw := browser(s, "alice's browser", "dev:alice")
	bw := browser(s, "bob's browser", "dev:bob")
	forAlice := H("X-Expected-User", a.id)
	body := personal("Back", daily)
	s.expectCode("bob's alarm with alice's CSRF token", 409, post("/alarms", body, cookie(bw.cookie), H("X-CSRF-Token", aw.csrf),
		H("Origin", origin), key("expected-key-0001"), forAlice))
	s.expectCode("bob's alarm for alice", 409, post("/alarms", body, append(bw.unsafe("expected-key-0001"), forAlice)...))
	bobs := s.Do("bob's own alarm", 201, post("/alarms", personal("Bob's", daily), bw.unsafe("expected-key-0002")...))
	bobsID := bobs.Field("definition.alarmId")
	rev := bobs.Field("participation.revision")
	s.expectCode("bob's participation for alice", 409, put("/alarms/"+bobsID+"/participation", selfOnly(true, 10, rev, ""),
		append(bw.unsafe("expected-key-0003"), forAlice)...))
	s.expectCode("bob's alarms for alice", 409, get("/alarms", cookie(bw.cookie), forAlice))
	s.Switch()
	s.state("bob's alarms", `SELECT string_agg(title, ',' ORDER BY title) FROM alarms a JOIN users u ON u.id = a.owner_user_id
		WHERE u.auth_subject = 'bob'`, "Bob's")
	s.state("bob's participation", `SELECT p.revision || ' ' || p.snooze_minutes FROM participations p JOIN users u ON u.id = p.user_id
		WHERE u.auth_subject = 'bob'`, rev+" 5")
	s.state("receipts of the refusals", `SELECT count(*)::text FROM action_receipts WHERE idem_key IN ('expected-key-0001', 'expected-key-0003')`, "0")
	s.Do("alice's alarm with the same key", 201, post("/alarms", body, append(aw.unsafe("expected-key-0001"), forAlice)...))
	s.Do("alice's alarms", 200, get("/alarms", cookie(aw.cookie), forAlice))
	s.Do("bob's alarm without the header", 201, post("/alarms", body, bw.unsafe("expected-key-0004")...))
	// The app's bearer session is checked the same way.
	s.expectCode("bob's bearer alarm for alice", 409, post("/alarms", body, signUpAgain(s, "bob"), key("expected-key-0005"), forAlice))
	s.expectCode("bob's bearer alarm for alice, without a key", 409, post("/alarms", body, signUpAgain(s, "bob"), forAlice))
}

// signUpAgain is a new session of subject's Android phone (inst-<subject>-01), as its Authorization header.
func signUpAgain(s *S, subject string) [2]string {
	s.t.Helper()
	r := s.Do("sign in "+subject+" again", 201, post("/devices", deviceBody("dev:"+subject, "inst-"+subject+"-01", "ANDROID", "")))
	return bearer(r.Field("session.sessionToken"))
}

// displayNameOf is the displayName (JSON: a string or null) of device id in a GET /devices answer; "<none>" without it.
func displayNameOf(s *S, r Resp, id string) string {
	s.t.Helper()
	if v := deviceField(s, r, id, "displayName"); v != "<absent>" {
		return v
	}
	return "null"
}

// deviceField is a member (JSON text) of device id in a GET /devices answer: "<absent>" without the member, "<none>"
// without the device.
func deviceField(s *S, r Resp, id, field string) string {
	s.t.Helper()
	var l struct {
		Devices []map[string]json.RawMessage `json:"devices"`
	}
	if !decodeInto(s, r, "devices", &l) {
		return ""
	}
	for _, d := range l.Devices {
		var got string
		if json.Unmarshal(d["deviceId"], &got) == nil && got == id {
			if v, ok := d[field]; ok {
				return string(v)
			}
			return "<absent>"
		}
	}
	return "<none>"
}

// webDevices is the WEB rows of a GET /devices answer as "ringerEnabled" values, and the active web ringers.
func webDevices(s *S, r Resp, label, want string) {
	s.t.Helper()
	var l struct {
		Devices []struct {
			Platform      string `json:"platform"`
			RingerEnabled *bool  `json:"ringerEnabled"`
		} `json:"devices"`
		Ringers *int `json:"activeWebRingers"`
	}
	if !decodeInto(s, r, label, &l) {
		return
	}
	var parts []string
	for _, d := range l.Devices {
		if d.Platform == "WEB" {
			parts = append(parts, fmt.Sprint(d.RingerEnabled != nil && *d.RingerEnabled))
		}
	}
	ringers := -1
	if l.Ringers != nil {
		ringers = *l.Ringers
	}
	s.assert(label, fmt.Sprintf("web %s ringers %d", strings.Join(parts, ","), ringers), want)
}

func ringer(on bool) string { return fmt.Sprintf(`{"enabled":%t}`, on) }

// deviceLimitLoweredScenario (S1dTest aLowerLimitKeepsReceivingDevicesAndRefusesNewOnes): five phones receive on PAID;
// back on FREE (three) they all keep receiving and a receiving installation's renewal keeps it, a new one is refused;
// switching one off frees nothing while still at or above the limit, below it one may come back.
func deviceLimitLoweredScenario(s *S) {
	s.Do("enroll Alice", 200, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
	s.Exec(`UPDATE users SET plan = 'PAID' WHERE auth_subject = 'alice'`)
	var phones []string
	var first [2]string
	for i := 1; i <= 5; i++ {
		r := signIn(s, fmt.Sprintf("phone %d", i), "alice", fmt.Sprintf("inst-alice-%02d", i), `,"alarmEnabled":true`, 201)
		phones = append(phones, r.Field("device.deviceId"))
		if i == 1 {
			first = bearer(r.Field("session.sessionToken"))
		}
	}
	paid := s.Do("the devices on PAID", 200, get("/devices", first))
	s.assert("the devices on PAID: limits", member(paid, "activeAlarmDevices")+"/"+member(paid, "alarmDeviceLimit")+" web "+member(paid, "webSessionLimit"), "5/5 web 3")
	s.Exec(`UPDATE users SET plan = 'FREE' WHERE auth_subject = 'alice'`)
	s.Switch()
	deviceList(s, s.Do("the devices on FREE", 200, get("/devices", first)), "the devices on FREE",
		"5/3 ANDROID:true:false:current ANDROID:true:false ANDROID:true:false ANDROID:true:false ANDROID:true:false")
	s.assert("phone 2 renews", member(signIn(s, "phone 2 renews", "alice", "inst-alice-02", "", 201), "device.alarmEnabled"), "true")
	signIn(s, "a sixth phone on", "alice", "inst-alice-06", `,"alarmEnabled":true`, 422)
	edit := func(label string, want int, id string, on bool, k string) {
		s.t.Helper()
		s.expectCode(label, want, patch("/devices/"+id, fmt.Sprintf(`{"alarmEnabled":%t}`, on), first, key(k)))
	}
	edit("the fifth off", 200, phones[4], false, "lowered-key-0001")
	edit("the fifth on again", 422, phones[4], true, "lowered-key-0002")
	edit("the fourth off", 200, phones[3], false, "lowered-key-0003")
	edit("the third off", 200, phones[2], false, "lowered-key-0004")
	edit("the fifth on below the limit", 200, phones[4], true, "lowered-key-0005")
	edit("the fourth on again", 422, phones[3], true, "lowered-key-0006")
	s.assert("receiving at the end", member(s.Do("the devices at the end", 200, get("/devices", first)), "activeAlarmDevices"), "3")
}

// deviceNamesScenario (S1dTest deviceNamesRefuseInvisibleAndBidiCharacters): names that could reorder, hide or break where
// they are shown (bidi controls, zero-width and other Cf, line and paragraph separators, a control character) are 400 on
// PATCH and dropped at a browser's sign-in; 40 emoji are 40 code points (kept), 41 too long; null is no name; a
// non-string deviceName is a malformed body. Lone surrogates are README known difference 14, left out here.
func deviceNamesScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	n := 0
	signInNamed := func(label, deviceName string, want int) string {
		s.t.Helper()
		s.Advance(time.Second)
		r := s.Do(label, want, post("/sessions/web", `{"idToken":"dev:alice","deviceName":`+deviceName+`}`, H("Origin", origin)))
		return r.Field("deviceId")
	}
	nameOf := func(label, id string) string {
		s.t.Helper()
		return displayNameOf(s, s.Do(label, 200, get("/devices", a.auth)), id)
	}
	for _, name := range []string{`evil\u202eexe.txt`, `a\u2066b`, `a\u200bb`, `a\u200db`, `a\u2028b`, `a\u2029b`, `\ufeffname`, `a\u0007b`} {
		n++
		s.Refuse("rename to "+name, 400, "INVALID_DEVICE_NAME", patch("/devices/"+a.device, `{"displayName":"`+name+`"}`, a.auth, key(fmt.Sprintf("names-key-%04d", n))))
		id := signInNamed("a browser named "+name, `"`+name+`"`, 201)
		s.assert("a browser named "+name, nameOf("the name of the browser named "+name, id), "null")
	}
	emoji := "😀"
	forty := strings.Repeat(emoji, 40)
	s.assert("a browser named 40 emoji", nameOf("the name of 40 emoji", signInNamed("a browser named 40 emoji", `"`+forty+`"`, 201)), `"`+forty+`"`)
	s.assert("a browser named 41 emoji", nameOf("the name of 41 emoji", signInNamed("a browser named 41 emoji", `"`+forty+emoji+`"`, 201)), "null")
	s.Refuse("rename to 41 emoji", 400, "INVALID_DEVICE_NAME", patch("/devices/"+a.device, `{"displayName":"`+forty+emoji+`"}`, a.auth, key("names-key-0101")))
	s.Do("rename to 40 emoji", 200, patch("/devices/"+a.device, `{"displayName":"`+forty+`"}`, a.auth, key("names-key-0102")))
	s.Switch()
	s.assert("the phone's name", nameOf("the phone's name", a.device), `"`+forty+`"`)
	s.assert("a browser named null", nameOf("the name of null", signInNamed("a browser named null", "null", 201)), "null")
	for _, bad := range []string{"5", "true", "{}", `["Chrome"]`} {
		s.Advance(time.Second)
		s.Refuse("a browser named "+bad, 400, "INVALID_REQUEST", post("/sessions/web", `{"idToken":"dev:alice","deviceName":`+bad+`}`, H("Origin", origin)))
	}
}

// webNamesScenario (S1dTest webSignInNamesTheBrowserRow, on the real plans): a browser names its row at sign-in (trimmed;
// a name the device rule refuses is dropped, never a 400). The name reaches the device list, a RINGER_LIMIT_EXCEEDED's
// activeRingers and the next sign-in's replaced; a later rename stays on that row and is not carried to the next one.
func webNamesScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Exec(`UPDATE users SET plan = 'PAID' WHERE auth_subject = 'alice'`)
	nameOf := func(label, id string) string {
		s.t.Helper()
		return displayNameOf(s, s.Do(label, 200, get("/devices", a.auth)), id)
	}
	s.Advance(time.Second)
	home, _ := signInWeb(s, "the home browser", "dev:alice", "  Chrome on Windows  ", 201)
	s.assert("the home browser's name", nameOf("the home browser's name", home.device), `"Chrome on Windows"`)
	s.Do("the home browser rings", 200, put("/devices/"+home.device+"/ringer", ringer(true), home.unsafe("webnames-key-0001")...))
	s.Advance(time.Second)
	office, _ := signInWeb(s, "the office browser", "dev:alice", "Safari on macOS", 201)
	s.Exec(`UPDATE users SET plan = 'FREE' WHERE auth_subject = 'alice'`)
	refused := s.expectCode("the office rings over the plan", 422, put("/devices/"+office.device+"/ringer", ringer(true), office.unsafe("webnames-key-0002")...))
	var ringers struct {
		Active []struct {
			Name *string `json:"displayName"`
		} `json:"activeRingers"`
	}
	if decodeInto(s, refused, "the office rings over the plan", &ringers) && (len(ringers.Active) != 1 || ringers.Active[0].Name == nil ||
		*ringers.Active[0].Name != "Chrome on Windows") {
		s.t.Errorf("%s/%s: activeRingers %s", s.mode, s.current().name, refused.Body)
	}
	s.Do("the home browser renamed", 200, patch("/devices/"+home.device, `{"displayName":"집 PC"}`, home.unsafe("webnames-key-0003")...))
	s.Switch()
	s.Advance(time.Second)
	third, r := signInWeb(s, "a third browser", "dev:alice", "", 201)
	var replaced struct {
		N        int `json:"replacedWebSessions"`
		Replaced []struct {
			Name    *string `json:"deviceName"`
			Ringing bool    `json:"wasRinging"`
		} `json:"replaced"`
	}
	if decodeInto(s, r, "a third browser", &replaced) {
		var got []string
		for _, x := range replaced.Replaced {
			name := "null"
			if x.Name != nil {
				name = *x.Name
			}
			got = append(got, fmt.Sprintf("%s/%t", name, x.Ringing))
		}
		s.assert("a third browser replaced", fmt.Sprintf("%d %s", replaced.N, strings.Join(got, ", ")), "2 Safari on macOS/false, 집 PC/true")
	}
	s.assert("the third browser's name", nameOf("the third browser's name", third.device), "null")
	for i, bad := range []string{`""`, `"   "`, `"` + strings.Repeat("x", 41) + `"`, `"Chrome\u0007"`} {
		s.Advance(time.Second)
		r := s.Do(fmt.Sprintf("a browser named badly %d", i+1), 201, post("/sessions/web", `{"idToken":"dev:alice","deviceName":`+bad+`}`, H("Origin", origin)))
		s.assert(fmt.Sprintf("a browser named badly %d", i+1), nameOf(fmt.Sprintf("the name of bad name %d", i+1), r.Field("deviceId")), "null")
	}
	s.Advance(time.Second)
	forty, _ := signInWeb(s, "a browser named 40 syllables", "dev:alice", strings.Repeat("가", 40), 201)
	s.assert("the name of 40 syllables", nameOf("the name of 40 syllables", forty.device), `"`+strings.Repeat("가", 40)+`"`)
}

// webReplaceScenario (S1dTest aNewWebSignInReplacesTheOldSessionAndItsRinging, aReplacedBrowsersStreamEndsWithTheReason):
// on FREE the next browser sign-in replaces the ringing one and is told what it signed out (its name, when it was last seen, that
// it rang); the replaced browser learns why on every request (the ring plan and the ringer included) and its open stream
// ends with the reason; its ringing ends with it; signing out says so too; an ended session is not replaced again.
func webReplaceScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	first, _ := signInWeb(s, "the first browser", "dev:alice", "", 201)
	s.Do("the first browser renamed", 200, patch("/devices/"+first.device, `{"displayName":"Chrome (home)"}`, first.unsafe("replace-key-0001")...))
	rang := s.Do("the first browser rings", 200, put("/devices/"+first.device+"/ringer", ringer(true), first.unsafe("replace-key-0002")...))
	s.assert("the first browser rings", member(rang, "ringerEnabled"), "true")
	s.Do("the first browser's ring plan", 200, get("/ring-plan", cookie(first.cookie)))
	webDevices(s, s.Do("the phone's devices", 200, get("/devices", a.auth)), "the phone's devices", "web true ringers 1")
	stream := s.Open("the first browser streams", get("/events", cookie(first.cookie)))
	s.Advance(time.Second)
	second, r := signInWeb(s, "the second browser", "dev:alice", "", 201)
	s.assert("the second browser replaced", member(r, "replacedWebSessions")+" "+member(r, "replaced"),
		`1 [{"deviceName":"Chrome (home)","lastSeenAt":"2026-12-22T00:00:01Z","wasRinging":true}]`)
	s.assert("the first browser's stream", framesOf(stream.End("the first browser's stream")),
		`event: session-revoked|data: {"reason":"REPLACED_BY_NEW_WEB_SESSION"}`)
	for _, c := range []struct {
		label string
		r     Req
	}{
		{"the replaced browser's devices", get("/devices", cookie(first.cookie))},
		{"the replaced browser's ring plan", get("/ring-plan", cookie(first.cookie))},
		{"the replaced browser rings", put("/devices/"+first.device+"/ringer", ringer(true), first.unsafe("replace-key-0003")...)},
	} {
		s.wantField(c.label, s.expectCode(c.label, 401, c.r), "reason", "REPLACED_BY_NEW_WEB_SESSION")
	}
	s.state("ringing browsers", `SELECT count(*)::text FROM devices WHERE ringer_enabled_at IS NOT NULL`, "0")
	s.state("the first browser's row", `SELECT (revoked_at IS NOT NULL)::text FROM devices WHERE id = $1`, "true", first.device)
	s.state("replacements", `SELECT count(*)::text FROM audit_events WHERE action = 'WEB_SESSION_REPLACED'`, "1")
	list := s.Do("the phone's devices after", 200, get("/devices", a.auth))
	webDevices(s, list, "the phone's devices after", "web false ringers 0")
	s.assert("the phone carries no ringer flag", deviceField(s, list, a.device, "ringerEnabled"), "<absent>")
	s.expectCode("the second browser's ring plan", 403, get("/ring-plan", cookie(second.cookie)))
	s.Do("the second browser signs out", 204, post("/sessions/revoke", `{"scope":"CURRENT"}`, second.unsafe("replace-key-0004")...))
	s.wantField("the signed-out browser's devices", s.expectCode("the signed-out browser's devices", 401, get("/devices", cookie(second.cookie))),
		"reason", "SIGNED_OUT")
	s.Advance(time.Second)
	_, r = signInWeb(s, "a third browser", "dev:alice", "", 201)
	s.assert("a third browser replaced nothing", member(r, "replacedWebSessions"), "")
}

// webSessionLimitScenario (S1dTest theThirdWebSessionRevokesTheOldest, planChangeChangesTheWebLimits,
// ringingEndsWithTheSession; ReviewFixesTest m3DeadWebSessionsAreNotListed, on the real plans): PAID keeps three browsers
// ringing; a fourth sign-in replaces the oldest only; back on FREE the next replaces all three, each told why; signing
// out everywhere from the phone ends a browser's ringing; an expired session stops counting at once and Housekeeping
// clears its ringer; dead browsers are in neither the device list nor the account's data.
func webSessionLimitScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Exec(`UPDATE users SET plan = 'PAID' WHERE auth_subject = 'alice'`)
	var tabs []web
	for i := 1; i <= 3; i++ {
		s.Advance(time.Second)
		w, _ := signInWeb(s, fmt.Sprintf("browser %d", i), "dev:alice", fmt.Sprintf("Browser %d", i), 201)
		s.Do(fmt.Sprintf("browser %d rings", i), 200, put("/devices/"+w.device+"/ringer", ringer(true), w.unsafe(fmt.Sprintf("limit-key-%04d", i))...))
		tabs = append(tabs, w)
	}
	l := s.Do("three ringing", 200, get("/devices", a.auth))
	s.assert("three ringing", member(l, "activeWebRingers")+"/"+member(l, "webRingerLimit"), "3/3")
	s.Advance(time.Second)
	fourth, r := signInWeb(s, "browser 4", "dev:alice", "Browser 4", 201)
	s.assert("browser 4 replaced", member(r, "replacedWebSessions")+" "+member(r, "replaced"),
		`1 [{"deviceName":"Browser 1","lastSeenAt":"2026-12-22T00:00:01Z","wasRinging":true}]`)
	s.expectCode("the oldest browser", 401, get("/devices", cookie(tabs[0].cookie)))
	s.Do("browser 2", 200, get("/devices", cookie(tabs[1].cookie)))
	s.Exec(`UPDATE users SET plan = 'FREE' WHERE auth_subject = 'alice'`)
	s.Switch()
	s.Advance(time.Second)
	only, r := signInWeb(s, "the only browser on FREE", "dev:alice", "Only", 201)
	var replaced struct {
		N        int `json:"replacedWebSessions"`
		Replaced []struct {
			Name    string `json:"deviceName"`
			Ringing bool   `json:"wasRinging"`
		} `json:"replaced"`
	}
	if decodeInto(s, r, "the only browser on FREE", &replaced) {
		var got []string
		for _, x := range replaced.Replaced {
			got = append(got, fmt.Sprintf("%s/%t", x.Name, x.Ringing))
		}
		s.assert("the only browser replaced", fmt.Sprintf("%d %s", replaced.N, strings.Join(got, ", ")),
			"3 Browser 4/false, Browser 3/true, Browser 2/true")
	}
	for i, w := range []web{tabs[1], tabs[2], fourth} {
		s.Do(fmt.Sprintf("the ring plan of replaced browser %d", i+2), 401, get("/ring-plan", cookie(w.cookie)))
	}
	webDevices(s, s.Do("one browser", 200, get("/devices", a.auth)), "one browser", "web false ringers 0")
	s.Do("the only browser rings", 200, put("/devices/"+only.device+"/ringer", ringer(true), only.unsafe("limit-key-0010")...))
	s.Do("the phone signs out everywhere", 204, post("/sessions/revoke", `{"scope":"ALL"}`, a.auth, key("limit-key-0013")))
	s.expectCode("the browser after the phone signed out all", 401, get("/ring-plan", cookie(only.cookie)))
	s.state("ringing after signing out all", `SELECT count(*)::text FROM devices WHERE ringer_enabled_at IS NOT NULL`, "0")
	s.Advance(time.Second)
	again, _ := signInWeb(s, "a browser again", "dev:alice", "Again", 201)
	s.Do("it rings", 200, put("/devices/"+again.device+"/ringer", ringer(true), again.unsafe("limit-key-0011")...))
	s.Advance(8 * 24 * time.Hour)
	phone := signUpAgain(s, "alice")
	l = s.Do("after the browser's session expired", 200, get("/devices", phone))
	webDevices(s, l, "after the browser's session expired", "web  ringers 0")
	s.Housekeeping("housekeeping")
	s.state("ringing after housekeeping", `SELECT count(*)::text FROM devices WHERE ringer_enabled_at IS NOT NULL`, "0")
	fresh, r := signInWeb(s, "a fresh browser", "dev:alice", "Fresh", 201)
	s.assert("a fresh browser replaced nothing", member(r, "replacedWebSessions"), "")
	s.Do("the fresh browser rings", 200, put("/devices/"+fresh.device+"/ringer", ringer(true), fresh.unsafe("limit-key-0012")...))
	webDevices(s, s.Do("the devices at the end", 200, get("/devices", phone)), "the devices at the end", "web true ringers 1")
	s.Do("a recent sign-in", 200, post("/sessions/reauth", `{"idToken":"dev:alice"}`, phone))
	data := s.Do("the account's data", 200, get("/account/data", phone))
	for _, w := range []web{tabs[0], tabs[1], tabs[2], fourth, only, again} {
		if strings.Contains(data.Body, w.device) {
			s.t.Errorf("%s/%s: the account's data lists a dead browser %s", s.mode, s.current().name, w.device)
		}
	}
	if !strings.Contains(data.Body, fresh.device) {
		s.t.Errorf("%s/%s: the account's data lacks the live browser", s.mode, s.current().name)
	}
}

// rateLimitForwardedScenario (ReviewFixesTest m1ForwardedForSpoofingDoesNotBypassRateLimits): the client's own first
// X-Forwarded-For entry makes no new bucket; the address is the proxy's last one (Caddy appends the peer).
func rateLimitForwardedScenario(s *S) {
	for i := 1; i <= 30; i++ {
		s.Do(fmt.Sprintf("enroll attempt %d from another first address", i), 401, post("/account/enroll", enrollBody("bad", "A", ""),
			H("X-Forwarded-For", fmt.Sprintf("198.51.100.%d, 203.0.113.7", i))))
	}
	s.expectCode("enroll attempt 31 from another first address", 429, post("/account/enroll", enrollBody("dev:alice", "Alice", ""),
		H("X-Forwarded-For", "198.51.100.31, 203.0.113.7")))
}
