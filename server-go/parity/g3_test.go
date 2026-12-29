//go:build parity

package parity

import (
	"fmt"
	"strconv"
	"strings"
	"time"
)

// G3 part 1 (docs/server-go-plan.md 5): enrolment, native and browser sign-in, the session's principal (bearer, cookie,
// CSRF, Origin, X-Expected-User), re-authentication, refresh with its replay, revocation, and the sign-in rate limit.
// The expected statuses are the Kotlin server's (Routes.kt, Accounts.kt); the comparison checks the rest.
var scenarios = append(append([]scenario{
	{name: "enroll", run: enrollScenario},
	{name: "locales", cross: true, run: localesScenario},
	{name: "devices", cross: true, run: devicesScenario},
	{name: "web", cross: true, run: webScenario},
	{name: "reauth", cross: true, run: reauthScenario},
	{name: "refresh", cross: true, run: refreshScenario},
	{name: "revoke", cross: true, run: revokeScenario},
	{name: "rate-limit", cross: true, run: rateLimitScenario},
}, append(append(append(append(g3Part2, zoneScenarios()...), g4Part1...), g4Part2...), append(append(append(g4Part3, g4Part3b...), g4Part4...), append(append(append(g5Part1, g5Part2...), g5Part3...), append(append(append(append(g6Part1, g6Part2...), g6Part2b...), g6Part3...), g6Part3b...)...)...)...)...), append(append(append(append(g7Part1, g7Part2...), g7Part2Sync...), g7Part2More...), append(append(append(append(g7Part2Time, g7Part2Gaps...), g7Part2Groups...), g7Part2Races...), g7Part2Matrix...)...)...)

const (
	origin     = "https://app.example"
	cookieName = "__Host-la_session"
	otherUser  = "00000000-0000-4000-8000-000000000000"
)

func enrollBody(token, name, extra string) string {
	return fmt.Sprintf(`{"idToken":%q,"termsVersion":"terms-2026-10","privacyVersion":"privacy-2026-10","displayName":%q,`+
		`"uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul"%s}`, token, name, extra)
}

func post(path, body string, headers ...[2]string) Req {
	return Req{Method: "POST", Path: path, Body: body, Headers: headers}
}

func get(path string, headers ...[2]string) Req {
	return Req{Method: "GET", Path: path, Headers: headers}
}

func bearer(token string) [2]string { return H("Authorization", "Bearer "+token) }

func cookie(value string) [2]string { return H("Cookie", cookieName+"="+value) }

func deviceBody(token, installation, platform, extra string) string {
	return fmt.Sprintf(`{"idToken":%q,"installationId":%q,"platform":%q,"planAlgorithmVersion":1,"schemaVersion":1%s}`,
		token, installation, platform, extra)
}

func unix(t time.Time) string { return strconv.FormatInt(t.Unix(), 10) }

func enrollScenario(s *S) {
	s.Do("profile without a session", 401, get("/account/profile"))
	s.Do("enroll with a bad token", 401, post("/account/enroll", enrollBody("nope", "Alice", "")))
	s.Do("enroll with another provider", 403, post("/account/enroll", enrollBody("dev:alice:"+unix(s.Now())+":password", "Alice", "")))
	s.Do("enroll with an unknown member", 400, post("/account/enroll", enrollBody("dev:alice", "Alice", `,"extra":1`)))
	s.Do("enroll without terms", 400, post("/account/enroll", `{"idToken":"dev:alice","privacyVersion":"p","displayName":"A","uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul"}`))
	s.Do("enroll with a bad zone", 400, post("/account/enroll", fmt.Sprintf(`{"idToken":"dev:alice","termsVersion":"t","privacyVersion":"p","displayName":"A","uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":%q}`, "Mars/Olympus")))
	s.Do("enroll with a blank name", 400, post("/account/enroll", enrollBody("dev:alice", " \t ", "")))
	s.Do("enroll with an unknown language", 400, post("/account/enroll", `{"idToken":"dev:alice","termsVersion":"t","privacyVersion":"p","displayName":"A","uiLanguage":"und","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul"}`))
	s.Do("enroll with a bad policy version", 400, post("/account/enroll", `{"idToken":"dev:alice","termsVersion":"t 1","privacyVersion":"p","displayName":"A","uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul"}`))
	s.Do("enroll with a bad hour cycle", 400, post("/account/enroll", enrollBody("dev:alice", "Alice", `,"hourCycle":"H24"`)))
	s.Do("enroll", 200, post("/account/enroll", enrollBody("dev:alice", "  Alice  ", "")))
	s.Advance(time.Minute)
	s.Do("enroll again with new versions", 200, post("/account/enroll", `{"idToken":"dev:alice","termsVersion":"terms-2026-12","privacyVersion":"privacy-2026-12","displayName":"Other","uiLanguage":"en","formatLocale":"en-US","displayZoneId":"UTC"}`))
	s.Do("enroll an older app's age", 200, post("/account/enroll", enrollBody("dev:bob", "Bob 🙂", `,"age16Confirmed":true,"agePolicyVersion":"age-1","hourCycle":"H12"`)))
	// 1..40 code points after trimming (Accounts.kt validName): an emoji is one, though two UTF-16 units.
	s.Do("enroll a 41-code-point name", 400, post("/account/enroll", enrollBody("dev:carol", longName(40)+"🙂", "")))
	s.Do("enroll a 40-code-point name", 200, post("/account/enroll", enrollBody("dev:carol", longName(39)+"🙂", "")))
}

// localesScenario: Accounts.kt validLocale takes a tag of the shape whose Locale.forLanguageTag(tag).language is not
// empty (JDK 17, measured): "und" only in lower case, an extlang names the language, a legacy tag maps whole.
func localesScenario(s *S) {
	body := func(subject, ui, format string) string {
		return fmt.Sprintf(`{"idToken":%q,"termsVersion":"terms-2026-10","privacyVersion":"privacy-2026-10","displayName":"L",`+
			`"uiLanguage":%q,"formatLocale":%q,"displayZoneId":"Asia/Seoul"}`, subject, ui, format)
	}
	taken := []string{"UND", "Und-KR", "und-cmn-Hans", "zh-min-nan", "ZH-MIN-NAN", "art-lojban", "EN-us", "iw", "abcd-efg"}
	tokens := make([]string, len(taken))
	for i, tag := range taken {
		subject := fmt.Sprintf("dev:loc%02d", i)
		s.Do("enroll in "+tag, 200, post("/account/enroll", body(subject, tag, tag)))
		tokens[i] = s.Do("sign in "+tag, 201, post("/devices", deviceBody(subject, fmt.Sprintf("inst-loc-%02d", i), "ANDROID", ""))).Field("session.sessionToken")
	}
	for _, tag := range []string{"und", "und-KR", "und-Hans", "und-x-foo", "und-001", "und-ab-cde"} {
		s.Do("language "+tag, 400, post("/account/enroll", body("dev:locbad", tag, "ko-KR")))
		s.Do("format "+tag, 400, post("/account/enroll", body("dev:locbad", "ko", tag)))
	}
	s.Switch()
	for i, tag := range taken {
		s.Do("profile in "+tag, 200, get("/account/profile", bearer(tokens[i])))
	}
}

func longName(n int) string {
	b := make([]rune, n)
	for i := range b {
		b[i] = '가'
	}
	return string(b)
}

func devicesScenario(s *S) {
	s.Do("enroll", 200, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
	s.Do("sign in before enrolment", 403, post("/devices", deviceBody("dev:carol", "inst-carol-01", "ANDROID", "")))
	s.Do("sign in with a short installation id", 400, post("/devices", deviceBody("dev:alice", "short", "ANDROID", "")))
	s.Do("sign in with a newer plan algorithm", 422, post("/devices", `{"idToken":"dev:alice","installationId":"inst-alice-01","platform":"ANDROID","planAlgorithmVersion":2,"schemaVersion":1}`))
	s.Do("sign in as a browser", 400, post("/devices", deviceBody("dev:alice", "inst-alice-01", "WEB", "")))
	a := s.Do("sign in android", 201, post("/devices", deviceBody("dev:alice", "inst-alice-01", "ANDROID",
		`,"alarmEnabled":true,"capabilities":["ring","snooze"],"engineVersion":"engine-1","tzdbVersion":"2025b","appVersion":"0.3.0","osVersion":"Android 15",`+
			`"pushToken":"push-token-alice-000001","pushEnvironment":"production","displayName":"Pixel 9","installKey":"install-key-alice-01"`)))
	tokA, user := a.Field("session.sessionToken"), a.Field("session.userId")
	s.Do("profile", 200, get("/account/profile", bearer(tokA)))
	s.Do("profile for another user", 409, get("/account/profile", bearer(tokA), H("X-Expected-User", otherUser)))
	s.Do("profile for this user", 200, get("/account/profile", bearer(tokA), H("X-Expected-User", user)))
	s.Do("profile with a bad token", 401, get("/account/profile", bearer("las_not-a-token-at-all")))
	s.Advance(time.Minute)
	s.Do("sign in ios with the same push token", 201, post("/devices", deviceBody("dev:alice", "inst-alice-02", "IOS",
		`,"alarmEnabled":true,"pushToken":"push-token-alice-000001","pushEnvironment":"sandbox"`)))
	s.Switch()
	s.Advance(time.Minute)
	s.Do("a device name with a control character", 400, post("/devices", deviceBody("dev:alice", "inst-alice-03", "DESKTOP", `,"displayName":"PC\u0007"`)))
	s.Do("sign in desktop", 201, post("/devices", deviceBody("dev:alice", "inst-alice-03", "DESKTOP", `,"alarmEnabled":true,"displayName":"내 PC 🙂"`)))
	s.Do("a fourth alarm device", 422, post("/devices", deviceBody("dev:alice", "inst-alice-04", "ANDROID", `,"alarmEnabled":true`)))
	s.Do("a fourth device without alarms", 201, post("/devices", deviceBody("dev:alice", "inst-alice-04", "ANDROID", `,"alarmEnabled":false`)))
	s.Do("the same installation as another platform", 409, post("/devices", deviceBody("dev:alice", "inst-alice-04", "IOS", "")))
	s.Advance(time.Minute)
	s.Do("reinstall with the install key", 201, post("/devices", deviceBody("dev:alice", "inst-alice-05", "ANDROID",
		`,"alarmEnabled":true,"installKey":"install-key-alice-01","pushToken":"push-token-alice-000002"`)))
	s.Do("the reinstalled device's old session", 401, get("/account/profile", bearer(tokA)))
	s.Do("sign in again on the same installation", 201, post("/devices", deviceBody("dev:alice", "inst-alice-05", "ANDROID",
		`,"pushToken":"push-token-alice-000001"`)))
}

func webScenario(s *S) {
	s.Do("enroll", 200, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
	native := s.Do("sign in android", 201, post("/devices", deviceBody("dev:alice", "inst-alice-01", "ANDROID", `,"alarmEnabled":true`)))
	s.Do("csrf with a bearer", 400, get("/sessions/csrf", bearer(native.Field("session.sessionToken"))))
	s.Do("browser without Origin", 403, post("/sessions/web", `{"idToken":"dev:alice"}`))
	s.Do("browser from another origin", 403, post("/sessions/web", `{"idToken":"dev:alice"}`, H("Origin", "https://evil.example")))
	w1 := s.Do("browser sign-in", 201, post("/sessions/web", `{"idToken":"dev:alice","deviceName":"Firefox"}`, H("Origin", origin)))
	c1, csrf1 := w1.Cookie(cookieName), w1.Field("csrfToken")
	s.Do("csrf", 200, get("/sessions/csrf", cookie(c1)))
	s.Do("profile by cookie", 200, get("/account/profile", cookie(c1)))
	s.Switch()
	s.Do("csrf after the switch", 200, get("/sessions/csrf", cookie(c1)))
	s.Do("unsafe request without CSRF", 403, post("/sessions/revoke", `{}`, cookie(c1), H("Origin", origin), H("Idempotency-Key", "revoke-key-0001")))
	s.Do("unsafe request with a wrong CSRF", 403, post("/sessions/revoke", `{}`, cookie(c1), H("Origin", origin), H("X-CSRF-Token", "0000"), H("Idempotency-Key", "revoke-key-0001")))
	s.Do("unsafe request without Origin", 403, post("/sessions/revoke", `{}`, cookie(c1), H("X-CSRF-Token", csrf1), H("Idempotency-Key", "revoke-key-0001")))
	s.Advance(time.Minute)
	w2 := s.Do("a second browser replaces the first", 201, post("/sessions/web", `{"idToken":"dev:alice"}`, H("Origin", origin)))
	c2, csrf2 := w2.Cookie(cookieName), w2.Field("csrfToken")
	s.Do("the replaced browser", 401, get("/account/profile", cookie(c1)))
	s.Do("sign out", 204, post("/sessions/revoke", "", cookie(c2), H("Origin", origin), H("X-CSRF-Token", csrf2), H("Idempotency-Key", "revoke-key-0002")))
	s.Do("after sign-out", 401, get("/sessions/csrf", cookie(c2)))
}

func reauthScenario(s *S) {
	s.Do("enroll", 200, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
	a := s.Do("sign in", 201, post("/devices", deviceBody("dev:alice", "inst-alice-01", "ANDROID", `,"alarmEnabled":true`)))
	tok := a.Field("session.sessionToken")
	signedIn := s.Now()
	s.Do("reauth", 200, post("/sessions/reauth", `{"idToken":"dev:alice:`+unix(signedIn)+`"}`, bearer(tok)))
	s.Do("reauth as someone else", 403, post("/sessions/reauth", `{"idToken":"dev:bob:`+unix(signedIn)+`"}`, bearer(tok)))
	s.Do("reauth with a bad token", 401, post("/sessions/reauth", `{"idToken":"bad"}`, bearer(tok)))
	s.Switch()
	s.Advance(11 * time.Minute)
	s.Do("reauth with an old sign-in", 401, post("/sessions/reauth", `{"idToken":"dev:alice:`+unix(signedIn)+`"}`, bearer(tok)))
	s.Do("reauth from the future", 401, post("/sessions/reauth", `{"idToken":"dev:alice:`+unix(s.Now().Add(2*time.Minute))+`"}`, bearer(tok)))
	s.Do("reauth again", 200, post("/sessions/reauth", `{"idToken":"dev:alice:`+unix(s.Now())+`"}`, bearer(tok)))
	s.Do("reauth without a session", 401, post("/sessions/reauth", `{"idToken":"dev:alice"}`))
}

func refreshScenario(s *S) {
	s.Do("enroll", 200, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
	pc := s.Do("sign in desktop", 201, post("/devices", deviceBody("dev:alice", "inst-alice-pc", "DESKTOP", `,"alarmEnabled":true`)))
	phone := s.Do("sign in android", 201, post("/devices", deviceBody("dev:alice", "inst-alice-01", "ANDROID", `,"alarmEnabled":true`)))
	old := pc.Field("session.sessionToken")
	s.Do("refresh without a key", 400, post("/sessions/refresh", "", bearer(old)))
	s.Do("refresh an android session", 403, post("/sessions/refresh", "", bearer(phone.Field("session.sessionToken")), H("Idempotency-Key", "refresh-key-0001")))
	s.Advance(time.Second)
	r := s.Do("refresh", 200, post("/sessions/refresh", "", bearer(old), H("Idempotency-Key", "refresh-key-0001")))
	s.Switch()
	s.Advance(time.Minute)
	s.Do("replay the lost answer", 200, post("/sessions/refresh", "", bearer(old), H("Idempotency-Key", "refresh-key-0001")))
	s.Do("replay with another key", 401, post("/sessions/refresh", "", bearer(old), H("Idempotency-Key", "refresh-key-0002")))
	s.Do("the new session", 200, get("/account/profile", bearer(r.Field("sessionToken"))))
	s.Advance(2 * time.Minute)
	s.Do("replay after the window", 401, post("/sessions/refresh", "", bearer(old), H("Idempotency-Key", "refresh-key-0001")))
}

func revokeScenario(s *S) {
	s.Do("enroll", 200, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
	a := s.Do("sign in android", 201, post("/devices", deviceBody("dev:alice", "inst-alice-01", "ANDROID", `,"alarmEnabled":true,"pushToken":"push-token-alice-000001"`)))
	b := s.Do("sign in ios", 201, post("/devices", deviceBody("dev:alice", "inst-alice-02", "IOS", `,"alarmEnabled":true,"pushToken":"push-token-alice-000002"`)))
	c := s.Do("sign in desktop", 201, post("/devices", deviceBody("dev:alice", "inst-alice-03", "DESKTOP", `,"alarmEnabled":true`)))
	w := s.Do("browser sign-in", 201, post("/sessions/web", `{"idToken":"dev:alice"}`, H("Origin", origin)))
	tokA, tokB, tokC := a.Field("session.sessionToken"), b.Field("session.sessionToken"), c.Field("session.sessionToken")
	s.Do("revoke without a key", 400, post("/sessions/revoke", `{}`, bearer(tokA)))
	s.Do("revoke an unknown scope", 400, post("/sessions/revoke", `{"scope":"OTHERS"}`, bearer(tokA), H("Idempotency-Key", "revoke-key-0001")))
	s.Advance(time.Second)
	s.Do("sign out android", 204, post("/sessions/revoke", `{"scope":"CURRENT"}`, bearer(tokA), H("Idempotency-Key", "revoke-key-0002")))
	s.Do("the signed-out session", 401, get("/account/profile", bearer(tokA)))
	s.Switch()
	s.Advance(time.Second)
	s.Do("sign out everywhere", 204, post("/sessions/revoke", `{"scope":"ALL"}`, bearer(tokB), H("Idempotency-Key", "revoke-key-0003")))
	s.Do("ios after sign-out everywhere", 401, get("/account/profile", bearer(tokB)))
	s.Do("desktop after sign-out everywhere", 401, get("/account/profile", bearer(tokC)))
	s.Do("browser after sign-out everywhere", 401, get("/account/profile", cookie(w.Cookie(cookieName))))
	again := s.Do("sign in again", 201, post("/devices", deviceBody("dev:alice", "inst-alice-01", "ANDROID", `,"alarmEnabled":true`)))
	s.Do("the fresh session works", 200, get("/devices", bearer(again.Field("session.sessionToken"))))
}

func rateLimitScenario(s *S) {
	// 30 sign-in attempts per address in 10 minutes (Accounts.kt limitIp); failed ones count, the 31st is 429 with an audit row.
	for i := 1; i <= 30; i++ {
		s.Do(fmt.Sprintf("enroll attempt %d", i), 401, post("/account/enroll", enrollBody("bad", "A", "")))
	}
	s.Do("enroll attempt 31", 429, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
	s.Do("sign-in is its own bucket", 403, post("/devices", deviceBody("dev:alice", "inst-alice-01", "ANDROID", "")))
	s.Advance(10*time.Minute - time.Millisecond)
	s.Do("still limited", 429, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
	s.Advance(time.Millisecond)
	s.Do("the window has passed", 200, post("/account/enroll", enrollBody("dev:alice", "Alice", "")))
	s.Switch() // the buckets are in memory: a restarted server starts empty
	for i := 1; i <= 30; i++ {
		s.Do(fmt.Sprintf("after restart %d", i), 401, post("/account/enroll", enrollBody("bad", "A", "")))
	}
}

// The zone names the two tzdb lists do not share (README 알려진 차이 17, docs/server-go-plan.md 3.2 6): java.time takes the
// 13 SystemV/* links (Schedule.kt Zones.requireIana), which Go's list lacks; Go's list (internal/domain zonenames.go) has
// four old tzdb zones java.time lacks, which Go too refuses on every write until S10 (user decision 2026-12-28,
// internal/service zones.go).
var (
	onlyKotlinZones = []string{"SystemV/AST4", "SystemV/AST4ADT", "SystemV/CST6", "SystemV/CST6CDT", "SystemV/EST5",
		"SystemV/EST5EDT", "SystemV/HST10", "SystemV/MST7", "SystemV/MST7MDT", "SystemV/PST8", "SystemV/PST8PDT",
		"SystemV/YST9", "SystemV/YST9YDT"}
	refusedUntilS10 = []string{"EST", "HST", "MST", "ROC"}
)

// zoneScenarios: per SystemV/* name, the known difference on an empty database (Kotlin enrolls the account as it would in
// Asia/Seoul, Go answers 400 INVALID_REQUEST and writes nothing); then, strictly, what Kotlin stored read, signed in to and
// enrolled again elsewhere by Go (sending the same name to Go again is the known difference itself); and the four names
// both refuse until S10.
func zoneScenarios() []scenario {
	var out []scenario
	for _, z := range onlyKotlinZones {
		out = append(out, scenario{name: "zone-known/" + z, run: zoneEnroll, known: &known{
			note: "README 알려진 차이 17, Kotlin만 받는 시간대 이름", label: "enroll", takes: "kotlin", value: z,
			control: "Asia/Seoul", refusal: answer{400, "INVALID_REQUEST"}, rows: map[string]int{"users": 1, "audit_events": 1},
			answerField: "displayZoneId", storedIn: map[string]string{"users": "display_zone_id"},
		}})
	}
	return append(out,
		scenario{name: "zone-stored-by-kotlin", cross: true, first: "K", run: zoneStored(onlyKotlinZones)},
		scenario{name: "zones-refused-until-s10", cross: true, run: zonesUntilS10})
}

// zonesUntilS10: both servers refuse the four names on every displayZoneId write (enroll, preferences) with 400
// INVALID_REQUEST and write nothing; the account keeps its zone.
func zonesUntilS10(s *S) {
	for i, z := range refusedUntilS10 {
		s.Refuse("enroll in "+z, 400, "INVALID_REQUEST", post("/account/enroll", zoneEnrollBody(fmt.Sprintf("dev:zone%02d", i), z)))
	}
	if n := s.Stored(`SELECT count(*) FROM users`); n != "0" {
		s.t.Errorf("%s/%s: %s accounts after the refusals", s.mode, s.current().name, n)
	}
	s.Do("enroll", 200, post("/account/enroll", zoneEnrollBody("dev:zed", "Asia/Seoul")))
	auth := bearer(s.Do("sign in", 201, post("/devices", deviceBody("dev:zed", "inst-zed-01", "ANDROID", ""))).Field("session.sessionToken"))
	s.Switch()
	for i, z := range refusedUntilS10 {
		s.Refuse("preferences in "+z, 400, "INVALID_REQUEST", patch("/account/preferences", fmt.Sprintf(`{"displayZoneId":%q,"baseRevision":"1"}`, z),
			auth, key(fmt.Sprintf("zone-key-%04d", i))))
	}
	if got := s.Do("profile", 200, get("/account/profile", auth)).Field("displayZoneId"); got != "Asia/Seoul" {
		s.t.Errorf("%s/%s: displayZoneId %q after the refusals", s.mode, s.current().name, got)
	}
	if got := s.Stored(`SELECT display_zone_id || ' ' || profile_revision FROM users WHERE auth_subject = 'zed'`); got != "Asia/Seoul 1" {
		s.t.Errorf("%s/%s: users holds %q after the refusals", s.mode, s.current().name, got)
	}
}

func zoneEnrollBody(token, zone string) string {
	return fmt.Sprintf(`{"idToken":%q,"termsVersion":"terms-2026-10","privacyVersion":"privacy-2026-10","displayName":"Z",`+
		`"uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":%q}`, token, zone)
}

func zoneEnroll(s *S) {
	s.Do("enroll", 0, post("/account/enroll", zoneEnrollBody("dev:zed", s.Value)))
}

func zoneStored(zones []string) func(*S) {
	return func(s *S) {
		// What the first server kept is asserted, not only compared: K and KG (G and GK) both start on it.
		kept := func(step, subject, answer, want string) {
			s.t.Helper()
			if answer != want {
				s.t.Errorf("%s/%s %s: answer displayZoneId %q, want %q", s.mode, s.current().name, step, answer, want)
			}
			if got := s.Stored(`SELECT display_zone_id FROM users WHERE auth_subject = $1`, strings.TrimPrefix(subject, "dev:")); got != want {
				s.t.Errorf("%s/%s %s: users.display_zone_id %q, want %q", s.mode, s.current().name, step, got, want)
			}
		}
		tokens := make([]string, len(zones))
		for i, z := range zones {
			subject := fmt.Sprintf("dev:zone%02d", i)
			kept("enroll in "+z, subject, s.Do("enroll in "+z, 200, post("/account/enroll", zoneEnrollBody(subject, z))).Field("displayZoneId"), z)
			tokens[i] = s.Do("sign in "+z, 201, post("/devices", deviceBody(subject, fmt.Sprintf("inst-zone-%02d", i), "ANDROID", ""))).Field("session.sessionToken")
		}
		s.Switch()
		for i, z := range zones {
			subject := fmt.Sprintf("dev:zone%02d", i)
			kept("profile stored in "+z, subject, s.Do("profile stored in "+z, 200, get("/account/profile", bearer(tokens[i]))).Field("displayZoneId"), z)
			s.Do("sign in again in "+z, 201, post("/devices", deviceBody(subject, fmt.Sprintf("inst-zone-%02d", i), "ANDROID", "")))
			// An existing account keeps its profile; enrolling again changes only versions, age and email (Accounts.kt:191-198).
			kept("enroll again elsewhere", subject, s.Do("enroll again elsewhere", 200, post("/account/enroll", zoneEnrollBody(subject, "Asia/Seoul"))).Field("displayZoneId"), z)
		}
	}
}
