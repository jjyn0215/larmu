//go:build parity

package parity

import (
	"encoding/json"
	"fmt"
	"strings"
	"time"
)

// G4 part 3a (docs/server-go-plan.md 5): the server-computed schedules (Routes.kt:450-473, Alarms.kt plan, schedulePlan,
// ringPlan, today and prefs) and their labels (Labels.label). Every scenario switches servers once. Alarms that share an
// instant have fixed IDs (an import's): the plans order one instant by alarm ID, which a random ID would make the run's
// choice. The expected statuses are the Kotlin server's; the comparison checks the rest, labels included.
var g4Part3 = []scenario{
	{name: "plans", cross: true, run: plansScenario},
	{name: "plan-labels", cross: true, run: planLabelsScenario},
	{name: "group-plans", cross: true, run: groupPlansScenario},
	{name: "ring-plan", cross: true, run: ringPlanScenario},
	{name: "plan-caps", cross: true, run: planCapsScenario},
	// README 알려진 차이 17 on the read path: an account or an alarm Kotlin stored in a SystemV/* zone (planted here) plans
	// there and is 400 INVALID_REQUEST here, each side pinned on its own (first).
	{name: "plan-zones/kotlin", first: "K", run: planZones(200)},
	{name: "plan-zones/go", first: "G", run: planZones(400)},
}

var g4p3Refusals = map[string]string{
	"plan of 31 days and a millisecond":            "PLAN_WINDOW_TOO_LARGE",
	"plan ending before it starts":                 "PLAN_WINDOW_TOO_LARGE",
	"plan from a date":                             "INVALID_FROM",
	"plan to a word":                               "INVALID_TO",
	"plan from and to both bad":                    "INVALID_FROM",
	"plan to a bad time in a bad zone":             "INVALID_TO",
	"plan of an unknown alarm in a bad zone":       "INVALID_REQUEST",
	"plan of an unknown alarm":                     "NOT_FOUND",
	"plan of bob's alarm":                          "NOT_FOUND",
	"plan of a bad id from a bad time":             "NOT_FOUND",
	"plan without a session":                       "UNAUTHENTICATED",
	"plan in zone EST":                             "INVALID_REQUEST",
	"plan in zone MST":                             "INVALID_REQUEST",
	"plan in an unknown zone":                      "INVALID_REQUEST",
	"plan in a bad locale":                         "INVALID_LOCALE",
	"plan in a locale of one letter":               "INVALID_LOCALE",
	"plan in a bad hour cycle":                     "INVALID_HOUR_CYCLE",
	"plan in a bad ui language":                    "INVALID_LOCALE",
	"plan in a bad locale and hour cycle":          "INVALID_LOCALE",
	"plan in a bad zone and locale":                "INVALID_REQUEST",
	"plan in a bad hour cycle and ui language":     "INVALID_HOUR_CYCLE",
	"schedule plan of 31 days and a millisecond":   "PLAN_WINDOW_TOO_LARGE",
	"schedule plan from a bad time":                "INVALID_FROM",
	"schedule plan in zone ROC":                    "INVALID_REQUEST",
	"schedule plan without a session":              "UNAUTHENTICATED",
	"today in zone HST":                            "INVALID_REQUEST",
	"today in a bad hour cycle":                    "INVALID_HOUR_CYCLE",
	"today in a bad ui language":                   "INVALID_LOCALE",
	"today without a session":                      "UNAUTHENTICATED",
	"ring plan of a browser not ringing":           "RINGER_NOT_ENABLED",
	"ring plan of a browser not ringing, bad zone": "RINGER_NOT_ENABLED",
	"ring plan of a browser not ringing, bad from": "INVALID_FROM",
	"ring plan of 7 days and a millisecond":        "PLAN_WINDOW_TOO_LARGE",
	"ring plan ending before it starts":            "PLAN_WINDOW_TOO_LARGE",
	"ring plan to a bad time":                      "INVALID_TO",
	"ring plan in a bad locale":                    "INVALID_LOCALE",
	"ring plan in zone EST":                        "INVALID_REQUEST",
	"ring plan without a session":                  "UNAUTHENTICATED",
	"ring plan of the browser after ringer off":    "RINGER_NOT_ENABLED",
	"plan of bob's old group alarm":                "NOT_FOUND",
	"plans in a stored SystemV/EST5":               "INVALID_REQUEST",
	"today in a stored SystemV/EST5":               "INVALID_REQUEST",
	"ring plan in a stored SystemV/EST5":           "INVALID_REQUEST",
	"alarm plan in a stored SystemV/EST5":          "INVALID_REQUEST",
	"plans of an alarm in SystemV/EST5":            "INVALID_REQUEST",
	"today with an alarm in SystemV/EST5":          "INVALID_REQUEST",
	"ring plan with an alarm in SystemV/EST5":      "INVALID_REQUEST",
	"alarm plan of an alarm in SystemV/EST5":       "INVALID_REQUEST",
	"plans asked in SystemV/PST8":                  "INVALID_REQUEST",
}

func init() {
	for label, code := range g4p3Refusals {
		if old, ok := refusals[label]; ok && old != code {
			panic(fmt.Sprintf("refusal %q has the codes %s and %s", label, old, code))
		}
		refusals[label] = code
	}
}

// planned is what a plan answer holds: its items as "title@plannedAt" in order, whether truncated and its to. Asserted,
// not only compared, where both modes may run the same implementation.
func planned(s *S, r Resp, label, want string, truncated bool, to string) {
	s.t.Helper()
	var out struct {
		Items []struct {
			Title     string `json:"title"`
			PlannedAt string `json:"plannedAt"`
		} `json:"items"`
		Truncated bool   `json:"truncated"`
		To        string `json:"to"`
	}
	if err := json.Unmarshal([]byte(r.Body), &out); err != nil {
		s.t.Errorf("%s/%s %s: %v", s.mode, s.current().name, label, err)
		return
	}
	got := make([]string, len(out.Items))
	for i, it := range out.Items {
		got[i] = it.Title + "@" + it.PlannedAt
	}
	g := strings.Join(got, " ")
	if strings.HasPrefix(want, "#") {
		g = fmt.Sprintf("#%d", len(got))
	}
	if g != want || out.Truncated != truncated || (to != "" && out.To != to) {
		s.t.Errorf("%s/%s %s: items %s truncated %v to %s, want %s %v %s", s.mode, s.current().name, label, g, out.Truncated, out.To, want, truncated, to)
	}
}

// at moves the scenario clock forward to t (RFC 3339).
func at(s *S, t string) {
	s.t.Helper()
	to, err := time.Parse(time.RFC3339, t)
	if err != nil || to.Before(s.Now()) {
		s.t.Fatalf("clock to %s from %s: %v", t, s.Now(), err)
	}
	s.Advance(to.Sub(s.Now()))
}

// plansScenario: alice's personal alarms of several rules (one edited, one deleted, three imported at one instant) read
// through GET /alarms/{id}/plan, /plan and /today, with their window and rendering checks in Kotlin's order: the path ID,
// then from, then to, then (in the transaction) the zone, the format locale, the hour cycle, the UI language, and only then
// the alarm (prefs is an argument of plan, evaluated first).
func plansScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	s.Advance(time.Second)
	create := func(label, body, k string) Resp { return s.Do(label, 201, post("/alarms", body, a.auth, key(k))) }
	wake := create("create Wake", personal("Wake", rule("06:45", 127, "Asia/Seoul", "2026-12-22", "")), "plans-key-0001").Field("definition.alarmId")
	nightR := create("create Night", personal("Night", rule("22:00", 5, "America/New_York", "2026-12-22", "")), "plans-key-0002")
	night := nightR.Field("definition.alarmId")
	once := create("create Once", personal("Once", rule("00:05", 0, "Asia/Seoul", "2026-12-24", "")), "plans-key-0003").Field("definition.alarmId")
	create("create Noon", personal("Noon", rule("12:00", 0, "Asia/Seoul", "2026-12-24", "")), "plans-key-0004")
	gone := create("create Gone", personal("Gone", rule("18:00", 127, "Asia/Seoul", "2026-12-22", "")), "plans-key-0005").Field("definition.alarmId")
	bobs := s.Do("bob creates his alarm", 201, post("/alarms", personal("Bob's", daily), b.auth, key("plans-key-0006"))).Field("definition.alarmId")
	importFixed(s, a, "plans-key-0007")
	s.Advance(time.Hour)
	s.Do("alice edits Night", 200, patch("/alarms/"+night, alarmEdit("Night", rule("23:15", 5, "America/New_York", "2026-12-22", ""),
		revisionOf(nightR)), a.auth, key("plans-key-0008")))
	s.Do("alice deletes Gone", 200, del("/alarms/"+gone+"?baseRevision=1", a.auth, key("plans-key-0009")))
	s.Switch()

	plan := func(label string, want int, id, query string) Resp {
		return s.expect(label, want, get("/alarms/"+id+"/plan"+query, a.auth))
	}
	plan("plan of Wake", 200, wake, "")
	plan("plan of Night over its edit", 200, night, "?from=2026-12-21T00:00:00Z&to=2027-01-21T00:00:00Z")
	plan("plan of 31 days and a millisecond", 400, night, "?from=2026-12-21T00:00:00Z&to=2027-01-21T00:00:00.001Z")
	plan("plan ending before it starts", 400, wake, "?from=2026-12-23T00:00:00Z&to=2026-12-22T23:59:59.999Z")
	plan("plan of an empty window", 200, wake, "?from=2026-12-22T21:45:00Z&to=2026-12-22T21:45:00Z")
	plan("plan to a time", 200, wake, "?to=2026-12-25T00:00:00Z")
	plan("plan from a time with an offset and a fraction", 200, once, "?from=2026-12-23T00:00:00.5%2B09:00")
	plan("plan of the deleted alarm", 200, gone, "")
	plan("plan from a date", 400, wake, "?from=2026-12-22")
	plan("plan to a word", 400, wake, "?to=tomorrow")
	plan("plan from and to both bad", 400, wake, "?to=x&from=y")
	plan("plan to a bad time in a bad zone", 400, wake, "?to=x&displayZoneId=Mars%2FOlympus")
	plan("plan of an unknown alarm in a bad zone", 400, lowID(99), "?displayZoneId=Mars%2FOlympus")
	plan("plan of an unknown alarm", 404, lowID(99), "")
	plan("plan of bob's alarm", 404, bobs, "")
	plan("plan of a bad id from a bad time", 404, "nope", "?from=x")
	s.expect("plan without a session", 401, get("/alarms/"+wake+"/plan"))
	plan("plan in zone EST", 400, wake, "?displayZoneId=EST")
	plan("plan in zone MST", 400, wake, "?displayZoneId=MST")
	plan("plan in an unknown zone", 400, wake, "?displayZoneId=Asia%2FNowhere")
	plan("plan in a bad locale", 400, wake, "?formatLocale=und")
	plan("plan in a locale of one letter", 400, wake, "?formatLocale=k")
	plan("plan in a bad hour cycle", 400, wake, "?hourCycle=H24")
	plan("plan in a bad ui language", 400, wake, "?uiLanguage=und-KR")
	plan("plan in a bad locale and hour cycle", 400, wake, "?hourCycle=x&formatLocale=und")
	plan("plan in a bad zone and locale", 400, wake, "?formatLocale=und&displayZoneId=Nowhere")
	plan("plan in a bad hour cycle and ui language", 400, wake, "?uiLanguage=und&hourCycle=x")
	plan("plan in a lower-case hour cycle", 200, wake, "?hourCycle=h12")
	plan("plan with repeated values", 200, wake, "?displayZoneId=Europe%2FParis&displayZoneId=Nowhere&formatLocale=fr-FR&formatLocale=und")
	plan("plan in Kathmandu", 200, wake, "?displayZoneId=Asia%2FKathmandu&formatLocale=ne-NP")
	plan("plan in Pago Pago", 200, wake, "?displayZoneId=Pacific%2FPago_Pago&formatLocale=en-AS&hourCycle=H12")

	sched := func(label string, want int, query string) Resp {
		return s.expect(label, want, get("/plan"+query, a.auth))
	}
	sched("schedule plan", 200, "")
	sched("schedule plan of 31 days", 200, "?from=2026-12-21T00:00:00Z&to=2027-01-21T00:00:00Z&hourCycle=H12")
	sched("schedule plan of 31 days and a millisecond", 400, "?from=2026-12-21T00:00:00Z&to=2027-01-21T00:00:00.001Z")
	sched("schedule plan from a bad time", 400, "?from=now")
	sched("schedule plan in zone ROC", 400, "?displayZoneId=ROC")
	s.expect("schedule plan without a session", 401, get("/plan"))

	today := func(label string, want int, query string) Resp {
		return s.expect(label, want, get("/today"+query, a.auth))
	}
	at(s, "2026-12-22T21:50:00Z")
	today("today", 200, "")
	today("today in New York, 12-hour", 200, "?displayZoneId=America%2FNew_York&hourCycle=H12&formatLocale=en-US")
	today("today in zone HST", 400, "?displayZoneId=HST")
	today("today in a bad hour cycle", 400, "?hourCycle=24")
	today("today in a bad ui language", 400, "?uiLanguage=1")
	s.expect("today without a session", 401, get("/today"))
	// The account's rendering when the query gives none.
	s.Do("alice prefers London", 200, patch("/account/preferences",
		`{"uiLanguage":"en","formatLocale":"en-GB","displayZoneId":"Europe/London","hourCycle":"H12","baseRevision":"1"}`, a.auth, key("plans-key-0010")))
	today("today in her preferences", 200, "")
	sched("schedule plan in her preferences", 200, "")
	sched("schedule plan in her preferences but Korean", 200, "?uiLanguage=ko")
	plan("plan in her preferences but 24-hour", 200, once, "?hourCycle=H23")
}

// labelLocales are format locales for the labels: shipped and other languages, scripts, regions, legacy and withdrawn
// codes, an extlang, a capitalised und, Unicode extensions (rg overrides the region of the patterns), CLDR aliases and
// digit singletons.
var labelLocales = []string{
	"ko-KR", "en-US", "en-GB", "en-IN", "ja-JP", "zh-Hant-TW", "zh-Hans-CN", "zh-HK", "zh-TW", "de-DE", "de-CH", "fr-FR", "fr-CA",
	"es-ES", "es-419", "es-MX", "pt-BR", "pt-PT", "it-IT", "nl-NL", "sv-SE", "fi-FI", "da-DK", "pl-PL", "cs-CZ", "ru-RU", "uk-UA",
	"ar-EG", "ar-SA", "fa-IR", "he-IL", "iw-IL", "hi-IN", "bn-BD", "ta-IN", "th-TH", "vi-VN", "id-ID", "in-ID", "ms-MY", "tr-TR",
	"el-GR", "nb-NO", "nn-NO", "no-NO", "no-bok", "sr-Latn-RS", "sr-Cyrl-RS", "UND-KR", "zh-cmn-Hans-CN", "zh-yue-HK",
	"en-US-u-rg-gbzzzz", "de-CH-u-rg-atzzzz", "ja-JP-u-ca-japanese", "th-TH-u-nu-thai", "tl-PH", "fil-PH", "sw-Arab", "art-lojban",
	"en-x-private", "xx-YY",
	// A digit is no singleton on the JDK: the tag ends before it (tl keeps its alias to fil, the rg after it is not read).
	"tl-1-abc", "sh-1-abc", "en-1-ab-u-rg-gbzzzz-x-lvariant-ab",
}

// planLabelsScenario: one day of alarms at 00:05, 06:45, 07:30 (three), 12:00 and 13:15 in Seoul, labelled in every
// labelLocales entry (12- and 24-hour in turn), and with UI languages over format locales.
func planLabelsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	create := func(label, body, k string) { s.Do(label, 201, post("/alarms", body, a.auth, key(k))) }
	create("create Once", personal("Once", rule("00:05", 0, "Asia/Seoul", "2026-12-24", "")), "labels-key-0001")
	create("create Wake", personal("Wake", rule("06:45", 127, "Asia/Seoul", "2026-12-22", "")), "labels-key-0002")
	create("create Noon", personal("Noon", rule("12:00", 0, "Asia/Seoul", "2026-12-24", "")), "labels-key-0003")
	create("create Lunch", personal("Lunch", rule("13:15", 4, "Asia/Seoul", "2026-12-22", "")), "labels-key-0004")
	importFixed(s, a, "labels-key-0005")
	s.Switch()
	const day = "/plan?from=2026-12-23T15:00:00Z&to=2026-12-24T15:00:00Z"
	for i, loc := range labelLocales {
		hc := []string{"H12", "H23"}[i%2]
		s.Do("labels in "+loc+" "+hc, 200, get(day+"&formatLocale="+loc+"&hourCycle="+hc, a.auth))
	}
	for _, q := range []string{
		"formatLocale=en-US&uiLanguage=ko", "formatLocale=ja-JP&uiLanguage=en", "formatLocale=ko-KR&uiLanguage=zh-Hant",
		"formatLocale=de-AT&uiLanguage=fr-CH", "formatLocale=en-GB&uiLanguage=UND", "formatLocale=fr-FR&uiLanguage=en-u-rg-uszzzz",
		"formatLocale=zh-Hans-CN&uiLanguage=ja", "formatLocale=ar-EG&uiLanguage=en", "formatLocale=no-NO&uiLanguage=nn",
		"formatLocale=en-US-u-rg-krzzzz&uiLanguage=ko", "formatLocale=pt-BR&uiLanguage=es-419",
	} {
		s.Do("labels with "+q+" H12", 200, get(day+"&"+q+"&hourCycle=H12", a.auth))
	}
}

// groupPlansScenario: Family's two alarms through bob's opt-in, his leaving and his return (a new membership period, so
// the old opt-in no longer counts), read by the Owner (never opted in), bob and dave (no participation).
func groupPlansScenario(s *S) {
	fam, a, b, c, d := family(s)
	s.Advance(time.Second)
	group := func(label, title, schedule, k string) string {
		body := fmt.Sprintf(`{"scope":"GROUP","groupId":%q,"title":%q,"schedule":%s}`, fam, title, schedule)
		return s.Do(label, 201, post("/alarms", body, c.auth, key(k))).Field("definition.alarmId")
	}
	early := group("carol creates Early", "Early", rule("07:00", 127, "Asia/Seoul", "2026-12-22", ""), "gplans-key-0001")
	group("carol creates Late", "Late", rule("21:00", 127, "Asia/Seoul", "2026-12-22", ""), "gplans-key-0002")
	s.Do("bob creates his own", 201, post("/alarms", personal("Mine", rule("06:00", 127, "Asia/Seoul", "2026-12-22", "")), b.auth, key("gplans-key-0003")))
	s.Advance(time.Second)
	s.Do("bob opts in to Early", 200, put("/alarms/"+early+"/participation", selfOnly(true, 10, "0", ""), b.auth, key("gplans-key-0004")))
	read := func(who string, p person) {
		s.Do(who+" plans", 200, get("/plan", p.auth))
		s.Do(who+" today", 200, get("/today", p.auth))
		s.Do(who+" ring plan", 200, get("/ring-plan", p.auth))
	}
	read("alice", a)
	s.Switch()
	read("bob", b)
	read("dave", d)
	s.Do("bob reads Early's plan", 200, get("/alarms/"+early+"/plan", b.auth))
	s.Advance(time.Second)
	s.Do("bob leaves", 204, del("/groups/"+fam+"/members/me?archive=false", b.auth, key("gplans-key-0005")))
	read("bob after leaving", b)
	s.expect("plan of bob's old group alarm", 404, get("/alarms/"+early+"/plan", b.auth))
	s.Advance(time.Second)
	t := s.Do("alice invites bob back", 201, post("/groups/"+fam+"/invites", `{"maxUses":1}`, a.auth, key("gplans-key-0006"))).Field("token")
	s.Do("bob joins again", 200, post("/invites/accept", tokenBody(t), b.auth, key("gplans-key-0007")))
	read("bob back", b)
}

// ringPlanScenario: what an app and a browser may ring around 07:30 in Seoul. An alarm imported after 07:30 (its
// effectiveAt before it reached the server) and a browser registered after it leave that occurrence out; a created alarm
// keeps it for the app. A deleted alarm keeps the occurrences before its deletion while the window starts before it.
func ringPlanScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	wake := s.Do("create Wake", 201, post("/alarms", personal("Wake", daily), a.auth, key("rplan-key-0001"))).Field("definition.alarmId")
	w := browser(s, "Firefox", "dev:alice")
	rp := func(label string, want int, query string, h ...[2]string) Resp {
		return s.expect(label, want, get("/ring-plan"+query, h...))
	}
	app := a.auth
	tab := cookie(w.cookie)
	rp("ring plan of a browser not ringing", 403, "", tab)
	rp("ring plan of a browser not ringing, bad zone", 403, "?displayZoneId=EST", tab)
	rp("ring plan of a browser not ringing, bad from", 400, "?from=x", tab)
	rp("ring plan", 200, "", app)
	rp("ring plan of 7 days", 200, "?from=2026-12-22T00:00:00Z&to=2026-12-29T00:00:00Z", app)
	rp("ring plan of 7 days and a millisecond", 400, "?from=2026-12-22T00:00:00Z&to=2026-12-29T00:00:00.001Z", app)
	rp("ring plan ending before it starts", 400, "?from=2026-12-23T00:00:00Z&to=2026-12-22T00:00:00Z", app)
	rp("ring plan to a bad time", 400, "?to=2026-12-23", app)
	rp("ring plan in a bad locale", 400, "?formatLocale=und", app)
	rp("ring plan in zone EST", 400, "?displayZoneId=EST", app)
	rp("ring plan without a session", 401, "")

	at(s, "2026-12-22T22:33:00Z")
	s.Do("import after 07:30", 200, post("/imports", importBody(importID,
		importItem(lowID(1), "Imported", "1", "2026-12-21T00:00:00Z", daily, "")), app, key("rplan-key-0002")))
	s.Advance(time.Minute)
	s.Do("ringer on", 200, put("/devices/"+w.device+"/ringer", `{"enabled":true}`, w.unsafe("rplan-key-0003")...))
	s.Switch()
	at(s, "2026-12-22T22:36:00Z")
	planned(s, rp("ring plan of the app after 07:30", 200, "", app), "app after 07:30",
		"Wake@2026-12-22T22:30:00Z Imported@2026-12-23T22:30:00Z Wake@2026-12-23T22:30:00Z Imported@2026-12-24T22:30:00Z Wake@2026-12-24T22:30:00Z",
		false, "2026-12-24T22:36:00Z")
	planned(s, rp("ring plan of the browser after 07:30", 200, "", tab), "browser after 07:30",
		"Imported@2026-12-23T22:30:00Z Wake@2026-12-23T22:30:00Z Imported@2026-12-24T22:30:00Z Wake@2026-12-24T22:30:00Z", false, "")
	rp("ring plan of the browser in German", 200, "?displayZoneId=Europe%2FBerlin&formatLocale=de-DE&uiLanguage=en&hourCycle=h12", tab)
	rp("ring plan from before 07:30", 200, "?from=2026-12-22T22:00:00Z&to=2026-12-23T00:00:00Z", app)
	at(s, "2026-12-22T22:40:00Z")
	s.Do("delete Wake", 200, del("/alarms/"+wake+"?baseRevision=1", app, key("rplan-key-0004")))
	planned(s, rp("ring plan after the delete", 200, "", app), "after the delete",
		"Wake@2026-12-22T22:30:00Z Imported@2026-12-23T22:30:00Z Imported@2026-12-24T22:30:00Z", false, "")
	planned(s, rp("ring plan from after the delete", 200, "?from=2026-12-22T22:45:00Z", app), "from after the delete",
		"Imported@2026-12-23T22:30:00Z Imported@2026-12-24T22:30:00Z", false, "")
	s.Do("ringer off", 200, put("/devices/"+w.device+"/ringer", `{"enabled":false}`, w.unsafe("rplan-key-0005")...))
	rp("ring plan of the browser after ringer off", 403, "", tab)
	// After the occurrence's hour it is out of the default window.
	at(s, "2026-12-22T23:31:00Z")
	rp("ring plan after the hour", 200, "", app)
}

// planCapsScenario: 29, then 65, daily alarms at one instant (07:30 in Seoul, fixed IDs). The ring plan keeps 200 items
// at most and the schedule plan 2,000, without splitting an instant: to moves back to the first instant left out and
// truncated is set; from = to continues.
func planCapsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	items := func(from, to int) string {
		out := make([]string, 0, to-from+1)
		for i := from; i <= to; i++ {
			out = append(out, importItem(lowID(i), fmt.Sprintf("A%02d", i), "1", "2026-12-21T00:00:00Z", daily, ""))
		}
		return strings.Join(out, ",")
	}
	s.Do("import 29", 200, post("/imports", fmt.Sprintf(`{"importId":%q,"alarms":[%s]}`, importID, items(1, 29)), a.auth, key("caps-key-0001")))
	s.Switch()
	week := "?from=2026-12-22T00:00:00Z&to=2026-12-29T00:00:00Z"
	planned(s, s.Do("ring plan of 203", 200, get("/ring-plan"+week, a.auth)), "ring 203", "#174", true, "2026-12-28T22:30:00Z")
	planned(s, s.Do("ring plan of 203, next page", 200, get("/ring-plan?from=2026-12-28T22:30:00Z&to=2026-12-29T00:00:00Z", a.auth)), "ring next",
		"#29", false, "2026-12-29T00:00:00Z")
	planned(s, s.Do("schedule plan of 203", 200, get("/plan"+week, a.auth)), "plan 203", "#203", false, "2026-12-29T00:00:00Z")
	s.Do("import 36 more", 200, post("/imports", fmt.Sprintf(`{"importId":%q,"alarms":[%s]}`, importID2, items(30, 65)), a.auth, key("caps-key-0002")))
	planned(s, s.Do("ring plan of 65 a day", 200, get("/ring-plan"+week, a.auth)), "ring 65", "#195", true, "2026-12-25T22:30:00Z")
	planned(s, s.Do("schedule plan of 2015", 200, get("/plan?from=2026-12-22T00:00:00Z&to=2027-01-22T00:00:00Z", a.auth)), "plan 2015",
		"#1950", true, "2027-01-21T22:30:00Z")
	planned(s, s.Do("schedule plan of 2015, next page", 200, get("/plan?from=2027-01-21T22:30:00Z&to=2027-01-22T00:00:00Z", a.auth)), "plan next",
		"#65", false, "2027-01-22T00:00:00Z")
}

// planZones: alice's account and one of her alarms in SystemV/EST5 (written directly; only Kotlin takes the name), next to
// an alarm in Asia/Seoul; want is this side's status for every plan that renders in the stored zone or plans the alarm. The
// other alarm in a zone given by the query still plans.
func planZones(want int) func(*S) {
	return func(s *S) {
		a := signUp(s, "alice", "Alice")
		zone, other := lowID(1), lowID(2)
		s.Do("import two", 200, post("/imports", importBody(importID, importItem(zone, "Zone", "1", "2026-12-21T00:00:00Z", daily, ""),
			importItem(other, "Other", "1", "2026-12-21T00:00:00Z", daily, "")), a.auth, key("pzone-key-0001")))
		s.Exec(`UPDATE users SET display_zone_id = 'SystemV/EST5' WHERE auth_subject = 'alice'`)
		s.Do("plans asked in Asia/Seoul over a stored SystemV/EST5", 200, get("/plan?displayZoneId=Asia%2FSeoul", a.auth))
		s.expect("plans in a stored SystemV/EST5", want, get("/plan", a.auth))
		s.expect("today in a stored SystemV/EST5", want, get("/today", a.auth))
		s.expect("ring plan in a stored SystemV/EST5", want, get("/ring-plan", a.auth))
		s.expect("alarm plan in a stored SystemV/EST5", want, get("/alarms/"+other+"/plan", a.auth))
		s.expect("plans asked in SystemV/PST8", want, get("/plan?displayZoneId=SystemV%2FPST8", a.auth))
		s.Exec(`UPDATE users SET display_zone_id = 'Asia/Seoul' WHERE auth_subject = 'alice'`)
		s.Exec(`UPDATE alarm_versions SET zone_id = 'SystemV/EST5' WHERE alarm_id = $1::uuid`, zone)
		s.Do("alarm plan of the other alarm", 200, get("/alarms/"+other+"/plan", a.auth))
		s.expect("alarm plan of an alarm in SystemV/EST5", want, get("/alarms/"+zone+"/plan", a.auth))
		s.expect("plans of an alarm in SystemV/EST5", want, get("/plan", a.auth))
		s.expect("today with an alarm in SystemV/EST5", want, get("/today", a.auth))
		s.expect("ring plan with an alarm in SystemV/EST5", want, get("/ring-plan", a.auth))
	}
}
