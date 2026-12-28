//go:build parity

package parity

import (
	"encoding/json"
	"fmt"
	"strings"
	"time"

	"larmu.app/server/internal/domain"
)

// G4 part 3b (docs/server-go-plan.md 5): occurrence actions (Routes.kt:482-490, Actions.kt act, fanOut), the own history
// (Alarms.kt history) and a group's day (groupOccurrences), and the ring plan over the states they leave. Device execution
// reports and effect applications have no route before G5: they are written directly, the same statements in every mode.
// The expected statuses and codes are the Kotlin server's; answers are asserted where both modes may run one implementation.
var g4Part3b = []scenario{
	{name: "actions", cross: true, run: actionsScenario},
	{name: "group-actions", cross: true, run: groupActionsScenario},
	{name: "group-occurrences", cross: true, run: groupOccurrencesScenario},
	{name: "ring-plan-states", cross: true, run: ringPlanStatesScenario},
}

var g4p3bRefusals = map[string]string{
	"act before the occurrence":                        "NOT_FOUND",
	"act from an iPhone":                               "PLATFORM_NOT_SUPPORTED",
	"act from a quiet android":                         "DEVICE_NOT_ALARM_ENABLED",
	"act from a browser for the group":                 "WEB_ACTION_NOT_SUPPORTED",
	"act from a browser for the group, broken body":    "INVALID_REQUEST",
	"act with a broken body":                           "INVALID_REQUEST",
	"act with an unknown type":                         "INVALID_REQUEST",
	"act with a numeric base":                          "INVALID_REQUEST",
	"act on a bad id":                                  "NOT_FOUND",
	"act on a bad id with a broken body":               "INVALID_REQUEST",
	"act without a key":                                "IDEMPOTENCY_KEY_REQUIRED",
	"act without a session":                            "UNAUTHENTICATED",
	"act with an upper-case actionId":                  "INVALID_REQUEST",
	"the 61st action with a bad actionId":              "RATE_LIMITED",
	"the 62nd action":                                  "RATE_LIMITED",
	"a browser's group action over the limit":          "WEB_ACTION_NOT_SUPPORTED",
	"a browser's action over the limit":                "RATE_LIMITED",
	"a bad actionId a minute later":                    "INVALID_REQUEST",
	"snooze for 7 minutes":                             "INVALID_SNOOZE",
	"snooze without an end":                            "INVALID_SNOOZE",
	"snooze 6 minutes ahead":                           "CLIENT_TIME_RANGE",
	"snooze before the occurrence":                     "NOT_STARTED",
	"snooze replayed with another body":                "IDEMPOTENCY_CONFLICT",
	"snooze on a stale revision":                       "MEMBER_REVISION_CONFLICT",
	"snooze a fourth time":                             "SNOOZE_LIMIT",
	"snooze after the dismiss":                         "OCCURRENCE_DISMISSED",
	"bob acts on alice's occurrence":                   "NOT_FOUND",
	"act on a forged occurrence":                       "NOT_FOUND",
	"dismiss after the expiry":                         "OCCURRENCE_CLOSED",
	"snooze to the expiry":                             "INVALID_SNOOZE",
	"web snooze before the occurrence":                 "NOT_STARTED",
	"web dismiss before the occurrence":                "NOT_STARTED",
	"web dismiss 6 minutes behind":                     "CLIENT_TIME_RANGE",
	"web dismiss 6 minutes ahead":                      "CLIENT_TIME_RANGE",
	"web dismiss from year 1":                          "CLIENT_TIME_RANGE",
	"an app dismiss from year 1":                       "NOT_FOUND",
	"web dismiss from year 9999":                       "CLIENT_TIME_RANGE",
	"web dismiss of a recorded occurrence from year 1": "CLIENT_TIME_RANGE",
	"an app dismiss of a recorded one from year 1":     "CLIENT_TIME_RANGE",
	"web snooze of the first id again":                 "OCCURRENCE_DISMISSED",
	"web dismiss after the expiry":                     "OCCURRENCE_CLOSED",
	"web dismiss of Nap after its expiry":              "OCCURRENCE_CLOSED",
	"history with cursor -1":                           "INVALID_CURSOR",
	"history with cursor x":                            "INVALID_CURSOR",
	"history with limit 0":                             "INVALID_LIMIT",
	"history with limit 101":                           "INVALID_LIMIT",
	"history with a bad cursor and limit":              "INVALID_CURSOR",
	"history without a session":                        "UNAUTHENTICATED",
	"dave acts without taking part":                    "NOT_PARTICIPATING",
	"group day on a bad date":                          "INVALID_DATE",
	"group day on an empty date":                       "INVALID_DATE",
	"group day with cursor -1":                         "INVALID_CURSOR",
	"group day with limit 0":                           "INVALID_LIMIT",
	"group day with limit 101":                         "INVALID_LIMIT",
	"group day in zone EST":                            "INVALID_REQUEST",
	"group day in a bad locale":                        "INVALID_LOCALE",
	"group day with a bad cursor in zone EST":          "INVALID_CURSOR",
	"group day on a bad date with a bad cursor":        "INVALID_DATE",
	"group day of a stranger":                          "NOT_FOUND",
	"group day of a stranger in zone EST":              "INVALID_REQUEST",
	"group day of a stranger on a bad date":            "INVALID_DATE",
	"group day of a stranger with a bad cursor":        "INVALID_CURSOR",
	"group day of a bad group":                         "NOT_FOUND",
	"group day of a bad group on a bad date":           "NOT_FOUND",
	"group day without a session":                      "UNAUTHENTICATED",
	"group day of dave after leaving":                  "NOT_FOUND",
	"ring plan of the browser before ringing":          "RINGER_NOT_ENABLED",
	"an offline dismiss of a deleted alarm's old day":  "NOT_FOUND",
}

func init() {
	for label, code := range g4p3bRefusals {
		if old, ok := refusals[label]; ok && old != code {
			panic(fmt.Sprintf("refusal %q has the codes %s and %s", label, old, code))
		}
		refusals[label] = code
	}
}

// occ is the occurrence ID of an alarm's first version at plannedAt (SPEC.md 2.6), as a client computes it.
func occ(s *S, alarm, plannedAt string) string {
	s.t.Helper()
	t, err := time.Parse(time.RFC3339, plannedAt)
	if err != nil {
		s.t.Fatal(err)
	}
	id, err := domain.OccurrenceID(alarm, 1, t)
	if err != nil {
		s.t.Fatal(err)
	}
	return id
}

// aid is a fixed action ID.
func aid(n int) string { return fmt.Sprintf("00000000-0000-4000-a000-%012x", n) }

// action is an OccurrenceActionRequest; until is left out when empty.
func action(id, typ, scope, base, at, until string) string {
	b := fmt.Sprintf(`{"actionId":%q,"type":%q,"requestedScope":%q,"baseMemberRevision":%q,"clientActionAt":%q`, id, typ, scope, base, at)
	if until != "" {
		b += fmt.Sprintf(`,"snoozeUntil":%q`, until)
	}
	return b + "}"
}

const (
	self = "SELF_DEVICES"
	cg   = "CONSENTED_GROUP"
)

func decodeInto(s *S, r Resp, label string, v any) bool {
	s.t.Helper()
	if err := json.Unmarshal([]byte(r.Body), v); err != nil {
		s.t.Errorf("%s/%s %s: %v: %s", s.mode, s.current().name, label, err, r.Body)
		return false
	}
	return true
}

func (s *S) assert(label, got, want string) {
	s.t.Helper()
	if got != want {
		s.t.Errorf("%s/%s %s:\n got  %s\n want %s", s.mode, s.current().name, label, got, want)
	}
}

// acted is an ActionResponse as "kind/revision fanOutStatus[:reason] targeted/skipped".
func acted(s *S, r Resp, label, want string) {
	s.t.Helper()
	var out struct {
		State struct {
			Kind     string `json:"kind"`
			Revision string `json:"revision"`
		} `json:"state"`
		FanOut struct {
			Status   string  `json:"status"`
			Reason   *string `json:"reason"`
			Targeted int     `json:"targeted"`
			Skipped  int     `json:"skipped"`
		} `json:"fanOut"`
	}
	if !decodeInto(s, r, label, &out) {
		return
	}
	status := out.FanOut.Status
	if out.FanOut.Reason != nil {
		status += ":" + *out.FanOut.Reason
	}
	s.assert(label, fmt.Sprintf("%s/%s %s %d/%d", out.State.Kind, out.State.Revision, status, out.FanOut.Targeted, out.FanOut.Skipped), want)
}

// ringPlanned is a ring plan's items as "title@plannedAt kind/revision[@snoozeUntil] snoozes/remote[ stop TYPE[@until]]".
func ringPlanned(s *S, r Resp, label, want string) {
	s.t.Helper()
	var out struct {
		Items []struct {
			Title             string  `json:"title"`
			PlannedAt         string  `json:"plannedAt"`
			OwnState          string  `json:"ownState"`
			SnoozeUntil       *string `json:"snoozeUntil"`
			MemberRevision    string  `json:"memberRevision"`
			SnoozeCount       int     `json:"snoozeCount"`
			RemoteSnoozeCount int     `json:"remoteSnoozeCount"`
			RemoteStopped     *struct {
				Type  string  `json:"type"`
				Until *string `json:"until"`
			} `json:"remoteStopped"`
		} `json:"items"`
	}
	if !decodeInto(s, r, label, &out) {
		return
	}
	got := make([]string, len(out.Items))
	for i, it := range out.Items {
		g := fmt.Sprintf("%s@%s %s/%s", it.Title, it.PlannedAt, it.OwnState, it.MemberRevision)
		if it.SnoozeUntil != nil {
			g += "@" + *it.SnoozeUntil
		}
		g += fmt.Sprintf(" %d/%d", it.SnoozeCount, it.RemoteSnoozeCount)
		if st := it.RemoteStopped; st != nil {
			g += " stop " + st.Type
			if st.Until != nil {
				g += "@" + *st.Until
			}
		}
		got[i] = g
	}
	s.assert(label, strings.Join(got, " | "), want)
}

// historyOf is a history page as "title@plannedAt status[/source] kind/revision[ TYPE[(sender)]…]" items and its next
// cursor; a title the caller may not see is "-".
func historyOf(s *S, r Resp, label, want string) {
	s.t.Helper()
	var out struct {
		Items []struct {
			Title     *string `json:"title"`
			PlannedAt string  `json:"plannedAt"`
			Status    string  `json:"status"`
			Source    *string `json:"source"`
			OwnState  struct {
				Kind     string `json:"kind"`
				Revision string `json:"revision"`
			} `json:"ownState"`
			AppliedEffects []string `json:"appliedEffects"`
			Effects        []struct {
				Type             string  `json:"type"`
				ActorDisplayName *string `json:"actorDisplayName"`
			} `json:"effects"`
		} `json:"items"`
		NextCursor *string `json:"nextCursor"`
	}
	if !decodeInto(s, r, label, &out) {
		return
	}
	got := make([]string, len(out.Items))
	for i, it := range out.Items {
		title := "-"
		if it.Title != nil {
			title = *it.Title
		}
		g := title + "@" + it.PlannedAt + " " + it.Status
		if it.Source != nil {
			g += "/" + *it.Source
		}
		g += " " + it.OwnState.Kind + "/" + it.OwnState.Revision
		if len(it.AppliedEffects) != len(it.Effects) {
			s.t.Errorf("%s/%s %s: appliedEffects %v, effects %v", s.mode, s.current().name, label, it.AppliedEffects, it.Effects)
		}
		for j, e := range it.Effects {
			g += " " + e.Type
			if e.ActorDisplayName != nil {
				g += "(" + *e.ActorDisplayName + ")"
			}
			if j < len(it.AppliedEffects) && it.AppliedEffects[j] != e.Type {
				s.t.Errorf("%s/%s %s: appliedEffects %v, effects %v", s.mode, s.current().name, label, it.AppliedEffects, it.Effects)
			}
		}
		got[i] = g
	}
	g := strings.Join(got, " | ")
	if out.NextCursor != nil {
		g += " next " + *out.NextCursor
	}
	s.assert(label, g, want)
}

// groupDay is a group's day as "title@plannedAt date [name:status[/source][@respondedAt]…] +hidden[ public@…]" items and
// the next cursor.
func groupDay(s *S, r Resp, label, want string) {
	s.t.Helper()
	var out struct {
		Items []struct {
			Title            string `json:"title"`
			PlannedAt        string `json:"plannedAt"`
			DisplayLocalDate string `json:"displayLocalDate"`
			Members          []struct {
				DisplayName string  `json:"displayName"`
				Status      *string `json:"status"`
				Source      *string `json:"source"`
				RespondedAt *string `json:"respondedAt"`
			} `json:"members"`
			HiddenCount     int     `json:"hiddenCount"`
			PublicUpdatedAt *string `json:"publicUpdatedAt"`
		} `json:"items"`
		NextCursor *string `json:"nextCursor"`
	}
	if !decodeInto(s, r, label, &out) {
		return
	}
	got := make([]string, len(out.Items))
	for i, it := range out.Items {
		var rows []string
		for _, m := range it.Members {
			row := m.DisplayName + ":"
			if m.Status != nil {
				row += *m.Status
			}
			if m.Source != nil {
				row += "/" + *m.Source
			}
			if m.RespondedAt != nil {
				row += "@" + *m.RespondedAt
			}
			rows = append(rows, row)
		}
		g := fmt.Sprintf("%s@%s %s [%s] +%d", it.Title, it.PlannedAt, it.DisplayLocalDate, strings.Join(rows, " "), it.HiddenCount)
		if it.PublicUpdatedAt != nil {
			g += " public@" + *it.PublicUpdatedAt
		}
		got[i] = g
	}
	g := strings.Join(got, " | ")
	if out.NextCursor != nil {
		g += " next " + *out.NextCursor
	}
	s.assert(label, g, want)
}

// actionsScenario: alice's own actions on her personal alarms from her Android phone and a browser, in Kotlin's order of
// checks (Routes.kt:482-490 then Actions.kt act): the platform before the body, the body, the path ID and a web session's
// scope before the receipt, then the user's rate limit (60 a minute) before the actionId's form, a web action's clock, the
// occurrence, a web action only while it is open, and the domain's acceptance. Then her history.
func actionsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	s.Advance(time.Second)
	ios := bearer(s.Do("sign in an iPhone", 201, post("/devices", deviceBody("dev:alice", "inst-alice-ios", "IOS", ""))).Field("session.sessionToken"))
	quiet := bearer(s.Do("sign in a quiet android", 201, post("/devices", deviceBody("dev:alice", "inst-alice-02", "ANDROID",
		`,"alarmEnabled":false`))).Field("session.sessionToken"))
	w := browser(s, "Firefox", "dev:alice")
	s.Advance(time.Second)
	wake := s.Do("create Wake", 201, post("/alarms", personal("Wake", daily), a.auth, key("act-key-0001"))).Field("definition.alarmId")
	nap := s.Do("create Nap", 201, post("/alarms", personal("Nap", rule("08:00", 127, "Asia/Seoul", "2026-12-22", "")), a.auth,
		key("act-key-0002"))).Field("definition.alarmId")
	// The plan shows every occurrence's plannedAt, so the normalizer names the IDs the actions send.
	s.Do("alice's plan", 200, get("/plan?from=2026-12-22T00:00:00Z&to=2026-12-25T00:00:00Z", a.auth))
	o1, o2 := occ(s, wake, "2026-12-22T22:30:00Z"), occ(s, wake, "2026-12-23T22:30:00Z")
	n1, n2 := occ(s, nap, "2026-12-22T23:00:00Z"), occ(s, nap, "2026-12-23T23:00:00Z")
	path := func(o string) string { return "/occurrences/" + o + "/actions" }
	do := func(label string, want int, o, body string, h ...[2]string) Resp {
		s.t.Helper()
		return s.expect(label, want, post(path(o), body, h...))
	}
	now := func() string { return instant(s.Now()) }

	// Hours before the occurrence: none of alice's alarms plans it around now (404).
	do("act before the occurrence", 404, o1, action(aid(1), "DISMISS", self, "0", now(), ""), a.auth, key("act-key-0010"))
	do("act from an iPhone", 403, o1, "{", ios, key("act-key-0011"))
	do("act from a quiet android", 403, o1, "{", quiet, key("act-key-0011"))
	do("act from a browser for the group", 403, o1, action(aid(1), "DISMISS", cg, "0", now(), ""), w.unsafe("act-key-0011")...)
	do("act from a browser for the group, broken body", 400, o1, "{", w.unsafe("act-key-0011")...)
	do("act with a broken body", 400, o1, "{", a.auth, key("act-key-0011"))
	do("act with an unknown type", 400, o1, action(aid(1), "STOP", self, "0", now(), ""), a.auth, key("act-key-0011"))
	do("act with a numeric base", 400, o1, strings.Replace(action(aid(1), "DISMISS", self, "0", now(), ""), `"0"`, "0", 1), a.auth, key("act-key-0011"))
	do("act on a bad id", 404, "nope", action(aid(1), "DISMISS", self, "0", now(), ""), a.auth, key("act-key-0011"))
	do("act on a bad id with a broken body", 400, "nope", "{", a.auth, key("act-key-0011"))
	do("act without a key", 400, o1, action(aid(1), "DISMISS", self, "0", now(), ""), a.auth)
	do("act without a session", 401, o1, action(aid(1), "DISMISS", self, "0", now(), ""), key("act-key-0011"))
	do("act with an upper-case actionId", 400, o1, action(strings.ToUpper(aid(1)), "DISMISS", self, "0", now(), ""), a.auth, key("act-key-0012"))
	// Every action that reaches Actions.kt act counts against the minute's 60 before its actionId is checked: two so far.
	for i := 3; i <= 60; i++ {
		s.Refuse(fmt.Sprintf("flood %02d", i), 400, "INVALID_REQUEST", post(path(o1), action("not-a-uuid", "DISMISS", self, "0", now(), ""),
			a.auth, key(fmt.Sprintf("act-flood-%04d", i))))
	}
	do("the 61st action with a bad actionId", 429, o1, action("not-a-uuid", "DISMISS", self, "0", now(), ""), a.auth, key("act-key-0013"))
	do("the 62nd action", 429, o1, action(aid(1), "DISMISS", self, "0", now(), ""), a.auth, key("act-key-0014"))
	do("a browser's group action over the limit", 403, o1, action(aid(1), "DISMISS", cg, "0", now(), ""), w.unsafe("act-key-0015")...)
	do("a browser's action over the limit", 429, o1, action(aid(1), "DISMISS", self, "0", now(), ""), w.unsafe("act-key-0015")...)
	s.Advance(61 * time.Second)
	do("a bad actionId a minute later", 400, o1, action("not-a-uuid", "DISMISS", self, "0", now(), ""), a.auth, key("act-key-0016"))

	// The phone rings Wake at 07:30 in Seoul (22:30Z): its own snoozes and dismisses.
	at(s, "2026-12-22T22:31:00Z")
	do("snooze for 7 minutes", 422, o1, action(aid(10), "SNOOZE", self, "0", "2026-12-22T22:31:00Z", "2026-12-22T22:38:00Z"), a.auth, key("act-key-0020"))
	do("snooze without an end", 422, o1, action(aid(10), "SNOOZE", self, "0", "2026-12-22T22:31:00Z", ""), a.auth, key("act-key-0020"))
	do("snooze 6 minutes ahead", 422, o1, action(aid(10), "SNOOZE", self, "0", "2026-12-22T22:37:00Z", "2026-12-22T22:42:00Z"), a.auth, key("act-key-0020"))
	do("snooze before the occurrence", 422, o1, action(aid(10), "SNOOZE", self, "0", "2026-12-22T22:29:00Z", "2026-12-22T22:34:00Z"), a.auth, key("act-key-0020"))
	first := action(aid(10), "SNOOZE", self, "0", "2026-12-22T22:31:00Z", "2026-12-22T22:36:00Z")
	acted(s, do("snooze", 200, o1, first, a.auth, key("act-key-0020")), "snooze", "SNOOZED/1 NONE:SELF_SCOPE 0/0")
	acted(s, do("snooze replayed", 200, o1, first, a.auth, key("act-key-0020")), "snooze replayed", "SNOOZED/1 NONE:SELF_SCOPE 0/0")
	do("snooze replayed with another body", 409, o1, action(aid(10), "SNOOZE", self, "0", "2026-12-22T22:31:00Z", "2026-12-22T22:41:00Z"), a.auth, key("act-key-0020"))
	s.Advance(30 * time.Second)
	do("snooze on a stale revision", 409, o1, action(aid(11), "SNOOZE", self, "0", "2026-12-22T22:31:30Z", "2026-12-22T22:36:30Z"), a.auth, key("act-key-0021"))
	s.Advance(30 * time.Second)
	acted(s, do("snooze for the group on a personal alarm", 200, o1, action(aid(12), "SNOOZE", cg, "1", "2026-12-22T22:32:00Z", "2026-12-22T22:42:00Z"),
		a.auth, key("act-key-0022")), "group snooze on a personal alarm", "SNOOZED/2 NONE:PERSONAL_ALARM 0/0")
	s.Switch()
	s.Advance(time.Minute)
	acted(s, do("snooze a third time", 200, o1, action(aid(13), "SNOOZE", self, "2", "2026-12-22T22:33:00Z", "2026-12-22T22:48:00Z"), a.auth, key("act-key-0023")),
		"third snooze", "SNOOZED/3 NONE:SELF_SCOPE 0/0")
	do("snooze a fourth time", 422, o1, action(aid(14), "SNOOZE", self, "3", "2026-12-22T22:33:00Z", "2026-12-22T22:38:00Z"), a.auth, key("act-key-0024"))
	acted(s, do("dismiss on a stale revision", 200, o1, action(aid(15), "DISMISS", self, "0", "2026-12-22T22:33:00Z", ""), a.auth, key("act-key-0025")),
		"dismiss", "DISMISSED/4 NONE:SELF_SCOPE 0/0")
	acted(s, do("dismiss again", 200, o1, action(aid(16), "DISMISS", self, "4", "2026-12-22T22:33:00Z", ""), a.auth, key("act-key-0026")),
		"dismiss again", "DISMISSED/4 NONE:ALREADY_DISMISSED 0/0")
	do("snooze after the dismiss", 409, o1, action(aid(17), "SNOOZE", self, "4", "2026-12-22T22:33:00Z", "2026-12-22T22:38:00Z"), a.auth, key("act-key-0027"))
	do("bob acts on alice's occurrence", 404, o1, action(aid(18), "DISMISS", self, "0", "2026-12-22T22:33:00Z", ""), b.auth, key("act-key-0028"))
	do("act on a forged occurrence", 404, "00000000-0000-4000-8000-0000000000ff", action(aid(18), "DISMISS", self, "0", "2026-12-22T22:33:00Z", ""),
		a.auth, key("act-key-0028"))
	at(s, "2026-12-22T23:05:00Z")
	do("snooze to the expiry", 422, n1, action(aid(19), "SNOOZE", self, "0", "2026-12-22T23:05:00Z", "2026-12-23T00:00:00Z"), a.auth, key("act-key-0029"))
	at(s, "2026-12-22T23:31:00Z")
	do("dismiss after the expiry", 422, o1, action(aid(20), "DISMISS", self, "4", "2026-12-22T23:31:00Z", ""), a.auth, key("act-key-0030"))
	// An offline dismiss: the phone dismissed Nap at 08:10 in Seoul and reached the server at 10:00.
	at(s, "2026-12-23T01:00:00Z")
	acted(s, do("an offline dismiss of Nap", 200, n1, action(aid(21), "DISMISS", self, "0", "2026-12-22T23:10:00Z", ""), a.auth, key("act-key-0031")),
		"offline dismiss", "DISMISSED/1 NONE:SELF_SCOPE 0/0")

	// The next morning from the browser: online only, its own devices only; tabs share an actionId under their own keys.
	at(s, "2026-12-23T22:28:00Z")
	do("web snooze before the occurrence", 422, o2, action(aid(30), "SNOOZE", self, "0", "2026-12-23T22:28:00Z", "2026-12-23T22:33:00Z"), w.unsafe("act-key-0040")...)
	// For a dismiss the web rule is the only one (ActionGate.kt acceptOwn checks NOT_STARTED for a snooze only).
	do("web dismiss before the occurrence", 422, o2, action(aid(30), "DISMISS", self, "0", "2026-12-23T22:28:00Z", ""), w.unsafe("act-key-0040")...)
	at(s, "2026-12-23T22:31:00Z")
	do("web dismiss 6 minutes behind", 422, o2, action(aid(31), "DISMISS", self, "0", "2026-12-23T22:25:00Z", ""), w.unsafe("act-key-0041")...)
	do("web dismiss 6 minutes ahead", 422, o2, action(aid(31), "DISMISS", self, "0", "2026-12-23T22:37:00Z", ""), w.unsafe("act-key-0041")...)
	// However far off: a Duration difference would saturate 292 years back and pass (G4 3b review). o2 is not recorded yet
	// (the refusals before rolled back), o1 is.
	do("web dismiss from year 1", 422, o2, action(aid(37), "DISMISS", self, "0", "0001-01-01T00:00:00Z", ""), w.unsafe("act-key-0050")...)
	do("web dismiss from year 9999", 422, o2, action(aid(37), "DISMISS", self, "0", "9999-12-31T23:59:59Z", ""), w.unsafe("act-key-0050")...)
	do("web dismiss of a recorded occurrence from year 1", 422, o1, action(aid(37), "DISMISS", self, "4", "0001-01-01T00:00:00Z", ""),
		w.unsafe("act-key-0050")...)
	// An app's action is offline-capable: around year 1 no alarm plans o2 (404); the recorded o1 refuses the time (Actions.kt
	// acceptOwn's offline window).
	do("an app dismiss from year 1", 404, o2, action(aid(37), "DISMISS", self, "0", "0001-01-01T00:00:00Z", ""), a.auth, key("act-key-0051"))
	do("an app dismiss of a recorded one from year 1", 422, o1, action(aid(37), "DISMISS", self, "4", "0001-01-01T00:00:00Z", ""), a.auth,
		key("act-key-0051"))
	snooze := action(aid(32), "SNOOZE", self, "0", "2026-12-23T22:31:00Z", "2026-12-23T22:36:00Z")
	acted(s, do("web snooze", 200, o2, snooze, w.unsafe("act-key-0042")...), "web snooze", "SNOOZED/1 NONE:SELF_SCOPE 0/0")
	acted(s, do("web snooze from another tab", 200, o2, snooze, w.unsafe("act-key-0043")...), "web snooze again", "SNOOZED/1 NONE:SELF_SCOPE 0/0")
	s.Advance(10 * time.Second)
	dismiss := action(aid(33), "DISMISS", self, "1", "2026-12-23T22:31:10Z", "")
	acted(s, do("web dismiss", 200, o2, dismiss, w.unsafe("act-key-0044")...), "web dismiss", "DISMISSED/2 NONE:SELF_SCOPE 0/0")
	acted(s, do("web dismiss from another tab", 200, o2, dismiss, w.unsafe("act-key-0045")...), "web dismiss again", "DISMISSED/2 NONE:SELF_SCOPE 0/0")
	acted(s, do("the phone dismisses too", 200, o2, action(aid(34), "DISMISS", self, "2", "2026-12-23T22:31:10Z", ""), a.auth, key("act-key-0046")),
		"phone dismiss", "DISMISSED/2 NONE:ALREADY_DISMISSED 0/0")
	do("web snooze of the first id again", 409, o2, action(aid(32), "SNOOZE", self, "1", "2026-12-23T22:31:10Z", "2026-12-23T22:36:10Z"), w.unsafe("act-key-0047")...)
	at(s, "2026-12-23T23:31:00Z")
	do("web dismiss after the expiry", 422, o2, action(aid(35), "DISMISS", self, "2", "2026-12-23T23:31:00Z", ""), w.unsafe("act-key-0048")...)
	at(s, "2026-12-24T00:01:00Z")
	do("web dismiss of Nap after its expiry", 422, n2, action(aid(36), "DISMISS", self, "0", "2026-12-24T00:01:00Z", ""), w.unsafe("act-key-0049")...)

	// Her history, newest first.
	hist := func(label string, want int, query string, h ...[2]string) Resp {
		s.t.Helper()
		return s.expect(label, want, get("/history/me"+query, h...))
	}
	all := "Wake@2026-12-23T22:30:00Z DISMISSED/SELF DISMISSED/2 | Nap@2026-12-22T23:00:00Z DISMISSED/SELF DISMISSED/1 | " +
		"Wake@2026-12-22T22:30:00Z DISMISSED/SELF DISMISSED/4"
	historyOf(s, hist("history", 200, "", a.auth), "history", all)
	historyOf(s, hist("history from the browser", 200, "", cookie(w.cookie)), "history from the browser", all)
	historyOf(s, hist("history with limit 2", 200, "?limit=2", a.auth), "history limit 2",
		"Wake@2026-12-23T22:30:00Z DISMISSED/SELF DISMISSED/2 | Nap@2026-12-22T23:00:00Z DISMISSED/SELF DISMISSED/1 next 2")
	historyOf(s, hist("history from cursor 2", 200, "?cursor=2&limit=2", a.auth), "history cursor 2", "Wake@2026-12-22T22:30:00Z DISMISSED/SELF DISMISSED/4")
	historyOf(s, hist("history from cursor 9", 200, "?cursor=9", a.auth), "history cursor 9", "")
	historyOf(s, hist("bob's history", 200, "", b.auth), "bob's history", "")
	hist("history with cursor -1", 400, "?cursor=-1", a.auth)
	hist("history with cursor x", 400, "?cursor=x", a.auth)
	hist("history with limit 0", 400, "?limit=0", a.auth)
	hist("history with limit 101", 400, "?limit=101", a.auth)
	hist("history with a bad cursor and limit", 400, "?limit=0&cursor=-1", a.auth)
	hist("history without a session", 401, "")
	// 30 days on, the records planned before then are gone.
	at(s, "2027-01-22T00:00:00Z")
	historyOf(s, hist("history 30 days later", 200, "", a.auth), "history 30 days later", "Wake@2026-12-23T22:30:00Z DISMISSED/SELF DISMISSED/2")
}

// groupActionsScenario: Family's 07:30 group alarm, alice granting both remote actions, bob too, carol remote dismisses
// only, dave not taking part; alice and bob share their responses. Ringing reports (no route before G5) decide who a remote
// snooze reaches. Then the members' ring plans, histories (with the senders' names under G13) and dave's after leaving.
func groupActionsScenario(s *S) {
	fam, a, b, c, d := family(s)
	s.Advance(time.Second)
	gid := s.Do("alice creates Family", 201, post("/alarms", groupAlarmIn(fam, "Family"), a.auth, key("gact-key-0001"))).Field("definition.alarmId")
	opt := func(label string, p person, snooze int, dismissScope, snoozeScope string, k string) {
		s.t.Helper()
		base := baseOf(s.Do(label+": read", 200, get("/alarms/"+gid, p.auth)))
		s.Advance(time.Second)
		s.Do(label, 200, put("/alarms/"+gid+"/participation", participation(true, snooze, dismissScope, snoozeScope, dismissScope == cg,
			snoozeScope == cg, base, `,"consentConfirmed":true`), p.auth, key(k)))
	}
	opt("alice grants both", a, 5, cg, cg, "gact-key-0002")
	opt("bob grants both", b, 10, cg, cg, "gact-key-0003")
	opt("carol grants dismiss", c, 5, cg, self, "gact-key-0004")
	s.Advance(time.Second)
	s.Do("alice shares", 200, put("/groups/"+fam+"/members/me/sharing", `{"shareResponse":true,"baseShareRevision":"0"}`, a.auth, key("gact-key-0005")))
	s.Do("bob shares", 200, put("/groups/"+fam+"/members/me/sharing", `{"shareResponse":true,"baseShareRevision":"0"}`, b.auth, key("gact-key-0006")))
	o := occ(s, gid, "2026-12-22T22:30:00Z")
	path := "/occurrences/" + o + "/actions"
	do := func(label string, want int, p person, body, k string) Resp {
		s.t.Helper()
		return s.expect(label, want, post(path, body, p.auth, key(k)))
	}
	ring := func(p person, cycle, at string) {
		s.t.Helper()
		s.Exec(`INSERT INTO device_executions (device_id, occurrence_id, user_id, status, started_at, execution_seq, ringing_cycle_id, reported_at)
			VALUES ($1::uuid, $2::uuid, $3::uuid, 'RINGING', '2026-12-22T22:30:00Z', 1, $4, $5::timestamptz)
			ON CONFLICT (device_id, occurrence_id) DO UPDATE SET reported_at = EXCLUDED.reported_at, execution_seq = device_executions.execution_seq + 1`,
			p.device, o, p.id, cycle, at)
	}
	rp := func(label string, p person, want string) {
		s.t.Helper()
		ringPlanned(s, s.Do(label, 200, get("/ring-plan?to=2026-12-23T00:00:00Z", p.auth)), label, want)
	}

	at(s, "2026-12-22T22:30:00Z")
	// A ringing phone's report materializes the occurrence (G5's route).
	s.Exec(`INSERT INTO occurrences (id, alarm_id, schedule_version, planned_at, local_date, expires_at, created_at)
		VALUES ($1::uuid, $2::uuid, 1, '2026-12-22T22:30:00Z', '2026-12-23', '2026-12-22T23:30:00Z', '2026-12-22T22:30:00Z')`, o, gid)
	ring(b, "cycle-b1", "2026-12-22T22:30:10Z")
	at(s, "2026-12-22T22:30:20Z")
	do("dave acts without taking part", 403, d, action(aid(1), "DISMISS", self, "0", "2026-12-22T22:30:20Z", ""), "gact-key-0010")
	// Bob's phone rang 10 s ago: the remote snooze reaches him; carol has not consented to it.
	acted(s, do("alice snoozes for the group", 200, a, action(aid(2), "SNOOZE", cg, "0", "2026-12-22T22:30:20Z", "2026-12-22T22:35:20Z"), "gact-key-0011"),
		"alice's group snooze", "SNOOZED/1 ACCEPTED 1/1")
	acted(s, do("alice's group snooze replayed", 200, a, action(aid(2), "SNOOZE", cg, "0", "2026-12-22T22:30:20Z", "2026-12-22T22:35:20Z"), "gact-key-0011"),
		"alice's group snooze replayed", "SNOOZED/1 ACCEPTED 1/1")
	rp("bob's ring plan after the remote snooze", b, "Family@2026-12-22T22:30:00Z NONE/0 1/1 stop SNOOZE@2026-12-22T22:40:20Z")
	rp("alice's ring plan after her snooze", a, "Family@2026-12-22T22:30:00Z SNOOZED/1@2026-12-22T22:35:20Z 1/0")
	// Within the minute alice's next remote snooze of bob waits (cooldown).
	at(s, "2026-12-22T22:30:50Z")
	ring(b, "cycle-b1", "2026-12-22T22:30:45Z")
	acted(s, do("alice snoozes again within the minute", 200, a, action(aid(3), "SNOOZE", cg, "1", "2026-12-22T22:30:50Z", "2026-12-22T22:35:50Z"), "gact-key-0012"),
		"alice's second group snooze", "SNOOZED/2 ACCEPTED 0/2")
	// Under her first actionId again: the effect to bob is there already, never sent twice.
	at(s, "2026-12-22T22:31:30Z")
	ring(b, "cycle-b1", "2026-12-22T22:31:25Z")
	acted(s, do("alice snoozes under her first actionId", 200, a, action(aid(2), "SNOOZE", cg, "2", "2026-12-22T22:31:30Z", "2026-12-22T22:36:30Z"), "gact-key-0013"),
		"alice's third group snooze", "SNOOZED/3 ACCEPTED 0/1")
	at(s, "2026-12-22T22:31:50Z")
	acted(s, do("bob dismisses", 200, b, action(aid(4), "DISMISS", self, "0", "2026-12-22T22:31:50Z", ""), "gact-key-0014"), "bob's dismiss",
		"DISMISSED/1 NONE:SELF_SCOPE 0/0")
	s.Switch()
	at(s, "2026-12-22T22:32:00Z")
	// Carol's dismiss reaches alice; bob is dismissed already.
	acted(s, do("carol dismisses for the group", 200, c, action(aid(5), "DISMISS", cg, "0", "2026-12-22T22:32:00Z", ""), "gact-key-0015"),
		"carol's group dismiss", "DISMISSED/1 ACCEPTED 1/1")
	rp("alice's ring plan after carol's dismiss", a, "Family@2026-12-22T22:30:00Z SNOOZED/3@2026-12-22T22:36:30Z 3/0 stop DISMISS")
	rp("bob's ring plan after his dismiss", b, "Family@2026-12-22T22:30:00Z DISMISSED/1 1/1 stop SNOOZE@2026-12-22T22:40:20Z")
	// Dave's phone rang it although he does not take part: he may close it, and it reaches nobody.
	ring(d, "cycle-d1", "2026-12-22T22:32:05Z")
	at(s, "2026-12-22T22:32:10Z")
	acted(s, do("dave dismisses for the group after ringing", 200, d, action(aid(6), "DISMISS", cg, "0", "2026-12-22T22:32:10Z", ""), "gact-key-0016"),
		"dave's group dismiss", "DISMISSED/1 NONE:ACTOR_NOT_PARTICIPATING 0/0")
	at(s, "2026-12-22T22:32:30Z")
	rp("bob's ring plan after the command's ttl", b, "Family@2026-12-22T22:30:00Z DISMISSED/1 1/1")

	// The phones applied the commands (G5's acks).
	apply := func(p person, at string) {
		s.t.Helper()
		s.Exec(`INSERT INTO effect_applications (effect_id, device_id, consent_epoch, result, applied_at)
			SELECT id, $2::uuid, target_consent_epoch, 'APPLIED', $3::timestamptz FROM remote_effects WHERE target_user_id = $1::uuid`, p.id, p.device, at)
		s.Exec(`UPDATE remote_effects SET status = 'APPLIED', updated_at = $2::timestamptz WHERE target_user_id = $1::uuid`, p.id, at)
	}
	apply(b, "2026-12-22T22:30:30Z")
	apply(a, "2026-12-22T22:32:05Z")
	at(s, "2026-12-22T22:40:00Z")
	hist := func(label string, p person, want string) {
		s.t.Helper()
		historyOf(s, s.Do(label, 200, get("/history/me", p.auth)), label, want)
	}
	hist("bob's history", b, "Family@2026-12-22T22:30:00Z DISMISSED/SELF DISMISSED/1 SNOOZE(Alice)")
	hist("alice's history", a, "Family@2026-12-22T22:30:00Z DISMISSED/GROUP_APPLIED SNOOZED/3 DISMISS")
	hist("carol's history", c, "Family@2026-12-22T22:30:00Z DISMISSED/SELF DISMISSED/1")
	hist("dave's history", d, "Family@2026-12-22T22:30:00Z DISMISSED/SELF DISMISSED/1")
	s.Advance(time.Second)
	s.Do("alice stops sharing", 200, put("/groups/"+fam+"/members/me/sharing", `{"shareResponse":false,"baseShareRevision":"1"}`, a.auth, key("gact-key-0020")))
	hist("bob's history after alice stops sharing", b, "Family@2026-12-22T22:30:00Z DISMISSED/SELF DISMISSED/1 SNOOZE")
	s.Advance(time.Second)
	s.Do("dave leaves", 204, del("/groups/"+fam+"/members/me?archive=false", d.auth, key("gact-key-0021")))
	hist("dave's history after leaving", d, "-@2026-12-22T22:30:00Z DISMISSED/SELF DISMISSED/1")
}

// groupOccurrencesScenario: Family's day as its members see it (Alarms.kt groupOccurrences): Family at 07:30 and Late at
// 08:00 in Seoul, the viewer's own row and the sharing participants' rows of the current period, the rest counted; the
// date in the viewer's zone. The checks in Kotlin's order: the path ID, the date, then the cursor, the limit, the prefs and
// the membership.
func groupOccurrencesScenario(s *S) {
	fam, a, b, c, d := family(s)
	e := signUp(s, "erin", "Erin")
	s.Advance(time.Second)
	fid := s.Do("alice creates Family", 201, post("/alarms", groupAlarmIn(fam, "Family"), a.auth, key("gday-key-0001"))).Field("definition.alarmId")
	late := s.Do("alice creates Late", 201, post("/alarms", fmt.Sprintf(`{"scope":"GROUP","groupId":%q,"title":"Late","schedule":%s}`, fam,
		rule("08:00", 127, "Asia/Seoul", "2026-12-22", "")), a.auth, key("gday-key-0002"))).Field("definition.alarmId")
	for i, p := range []person{a, b, c, d} {
		base := baseOf(s.Do(fmt.Sprintf("member %d reads Family", i+1), 200, get("/alarms/"+fid, p.auth)))
		s.Advance(time.Second)
		s.Do(fmt.Sprintf("member %d opts in", i+1), 200, put("/alarms/"+fid+"/participation", selfOnly(true, 5, base, ""), p.auth,
			key(fmt.Sprintf("gday-key-%04d", 10+i))))
	}
	s.Do("alice shares", 200, put("/groups/"+fam+"/members/me/sharing", `{"shareResponse":true,"baseShareRevision":"0"}`, a.auth, key("gday-key-0020")))
	s.Do("bob shares", 200, put("/groups/"+fam+"/members/me/sharing", `{"shareResponse":true,"baseShareRevision":"0"}`, b.auth, key("gday-key-0021")))
	o := occ(s, fid, "2026-12-22T22:30:00Z")
	at(s, "2026-12-22T22:31:00Z")
	s.Do("alice snoozes", 200, post("/occurrences/"+o+"/actions", action(aid(1), "SNOOZE", self, "0", "2026-12-22T22:31:00Z", "2026-12-22T22:36:00Z"),
		a.auth, key("gday-key-0030")))
	at(s, "2026-12-22T22:31:30Z")
	s.Do("bob dismisses", 200, post("/occurrences/"+o+"/actions", action(aid(2), "DISMISS", self, "0", "2026-12-22T22:31:30Z", ""), b.auth, key("gday-key-0031")))
	at(s, "2026-12-22T22:32:00Z")
	day := func(label string, want int, p [2]string, gid, query string) Resp {
		s.t.Helper()
		return s.expect(label, want, get("/groups/"+gid+"/occurrences"+query, p))
	}
	familyRows := func(own string) string {
		return "Family@2026-12-22T22:30:00Z 2026-12-23 [" + own + "] "
	}
	carolSees := familyRows("Alice:SNOOZED@2026-12-22T22:31:00Z Bob:DISMISSED/SELF@2026-12-22T22:31:30Z Carol:SCHEDULED") +
		"+1 public@2026-12-22T22:31:30Z | Late@2026-12-22T23:00:00Z 2026-12-23 [] +0"
	groupDay(s, day("carol's group day", 200, c.auth, fam, ""), "carol's day", carolSees)
	groupDay(s, day("carol's group day by date", 200, c.auth, fam, "?date=2026-12-23"), "carol's day by date", carolSees)
	groupDay(s, day("carol's day before", 200, c.auth, fam, "?date=2026-12-22"), "carol's day before", "")
	groupDay(s, day("carol's day in New York", 200, c.auth, fam, "?date=2026-12-22&displayZoneId=America%2FNew_York&formatLocale=en-US"), "carol's day in New York",
		"Family@2026-12-22T22:30:00Z 2026-12-22 [Alice:SNOOZED@2026-12-22T22:31:00Z Bob:DISMISSED/SELF@2026-12-22T22:31:30Z Carol:SCHEDULED] +1 public@2026-12-22T22:31:30Z | "+
			"Late@2026-12-22T23:00:00Z 2026-12-22 [] +0")
	groupDay(s, day("carol's day, one item", 200, c.auth, fam, "?limit=1"), "carol's day, one item",
		familyRows("Alice:SNOOZED@2026-12-22T22:31:00Z Bob:DISMISSED/SELF@2026-12-22T22:31:30Z Carol:SCHEDULED")+"+1 public@2026-12-22T22:31:30Z next 1")
	groupDay(s, day("carol's day from cursor 1", 200, c.auth, fam, "?cursor=1&limit=1"), "carol's day from cursor 1", "Late@2026-12-22T23:00:00Z 2026-12-23 [] +0")
	groupDay(s, day("carol's day from cursor 2", 200, c.auth, fam, "?cursor=2"), "carol's day from cursor 2", "")
	groupDay(s, day("bob's group day", 200, b.auth, fam, ""), "bob's day",
		familyRows("Alice:SNOOZED@2026-12-22T22:31:00Z Bob:DISMISSED/SELF@2026-12-22T22:31:30Z")+"+2 public@2026-12-22T22:31:30Z | Late@2026-12-22T23:00:00Z 2026-12-23 [] +0")
	w := browser(s, "Firefox", "dev:carol")
	groupDay(s, day("carol's group day from a browser", 200, cookie(w.cookie), fam, ""), "carol's day from a browser", carolSees)

	day("group day on a bad date", 400, c.auth, fam, "?date=2026-02-30")
	day("group day on an empty date", 400, c.auth, fam, "?date=")
	day("group day with cursor -1", 400, c.auth, fam, "?cursor=-1")
	day("group day with limit 0", 400, c.auth, fam, "?limit=0")
	day("group day with limit 101", 400, c.auth, fam, "?limit=101")
	day("group day in zone EST", 400, c.auth, fam, "?displayZoneId=EST")
	day("group day in a bad locale", 400, c.auth, fam, "?formatLocale=und")
	day("group day with a bad cursor in zone EST", 400, c.auth, fam, "?displayZoneId=EST&cursor=-1")
	day("group day on a bad date with a bad cursor", 400, c.auth, fam, "?cursor=-1&date=x")
	day("group day of a stranger", 404, e.auth, fam, "")
	day("group day of a stranger in zone EST", 400, e.auth, fam, "?displayZoneId=EST")
	day("group day of a stranger on a bad date", 400, e.auth, fam, "?date=x")
	day("group day of a stranger with a bad cursor", 400, e.auth, fam, "?cursor=x")
	day("group day of a bad group", 404, c.auth, "nope", "")
	day("group day of a bad group on a bad date", 404, c.auth, "nope", "?date=x")
	s.expect("group day without a session", 401, get("/groups/"+fam+"/occurrences"))

	s.Switch()
	// Dave's row leaves with a new membership period (his participation stays in the old one).
	s.Exec(`UPDATE memberships SET membership_epoch = 2 WHERE user_id = $1::uuid`, d.id)
	groupDay(s, day("carol's day after dave's new period", 200, c.auth, fam, ""), "carol's day after dave's new period",
		familyRows("Alice:SNOOZED@2026-12-22T22:31:00Z Bob:DISMISSED/SELF@2026-12-22T22:31:30Z Carol:SCHEDULED")+
			"+0 public@2026-12-22T22:31:30Z | Late@2026-12-22T23:00:00Z 2026-12-23 [] +0")
	// Late deleted after today's 08:00 keeps that occurrence in today's view and leaves the next day's.
	at(s, "2026-12-22T23:01:00Z")
	s.Do("alice deletes Late", 200, del("/alarms/"+late+"?baseRevision=1", a.auth, key("gday-key-0040")))
	groupDay(s, day("alice's day after deleting Late", 200, a.auth, fam, ""), "alice's day after deleting Late",
		familyRows("Alice:SNOOZED@2026-12-22T22:31:00Z Bob:DISMISSED/SELF@2026-12-22T22:31:30Z")+
			"+1 public@2026-12-22T22:31:30Z | Late@2026-12-22T23:00:00Z 2026-12-23 [] +0")
	groupDay(s, day("alice's next day", 200, a.auth, fam, "?date=2026-12-24"), "alice's next day",
		"Family@2026-12-23T22:30:00Z 2026-12-24 [Alice:SCHEDULED Bob:SCHEDULED] +1")
	s.Advance(time.Second)
	s.Do("dave leaves", 204, del("/groups/"+fam+"/members/me?archive=false", d.auth, key("gday-key-0041")))
	day("group day of dave after leaving", 404, d.auth, fam, "")
}

// ringPlanStatesScenario: the ring plan over alice's own states. Imported arrives after its 07:30, so it is not hers to
// ring then, until her phone's offline dismiss records it; Wake snoozed stays with its state; a browser registered to ring
// after 07:30 keeps both recorded occurrences only (Alarms.kt ringableOccurrences). An offline action on an occurrence of
// an alarm deleted before it is not found.
func ringPlanStatesScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	wake := s.Do("create Wake", 201, post("/alarms", personal("Wake", daily), a.auth, key("rps-key-0001"))).Field("definition.alarmId")
	gone := s.Do("create Gone", 201, post("/alarms", personal("Gone", rule("07:00", 127, "Asia/Seoul", "2026-12-22", "")), a.auth,
		key("rps-key-0002"))).Field("definition.alarmId")
	w := browser(s, "Firefox", "dev:alice")
	rp := func(label string, h [2]string, want string) {
		s.t.Helper()
		ringPlanned(s, s.Do(label, 200, get("/ring-plan?to=2026-12-23T00:00:00Z", h)), label, want)
	}
	s.expect("ring plan of the browser before ringing", 403, get("/ring-plan", cookie(w.cookie)))
	at(s, "2026-12-22T21:50:00Z")
	s.Do("delete Gone", 200, del("/alarms/"+gone+"?baseRevision=1", a.auth, key("rps-key-0003")))
	at(s, "2026-12-22T22:33:00Z")
	s.Do("import after 07:30", 200, post("/imports", importBody(importID, importItem(lowID(1), "Imported", "1", "2026-12-21T00:00:00Z", daily, "")),
		a.auth, key("rps-key-0004")))
	rp("ring plan before the records", a.auth, "Wake@2026-12-22T22:30:00Z NONE/0 0/0")
	imported := occ(s, lowID(1), "2026-12-22T22:30:00Z")
	s.Advance(time.Minute)
	acted(s, s.Do("an offline dismiss of Imported", 200, post("/occurrences/"+imported+"/actions", action(aid(1), "DISMISS", self, "0",
		"2026-12-22T22:31:00Z", ""), a.auth, key("rps-key-0005"))), "offline dismiss", "DISMISSED/1 NONE:SELF_SCOPE 0/0")
	// At the instant it would have been planned (the action names it, so the normalizer can).
	s.expect("an offline dismiss of a deleted alarm's old day", 404, post("/occurrences/"+occ(s, gone, "2026-12-22T22:00:00Z")+"/actions",
		action(aid(2), "DISMISS", self, "0", "2026-12-22T22:00:00Z", ""), a.auth, key("rps-key-0006")))
	s.Advance(time.Minute)
	acted(s, s.Do("snooze Wake", 200, post("/occurrences/"+occ(s, wake, "2026-12-22T22:30:00Z")+"/actions", action(aid(3), "SNOOZE", self, "0",
		"2026-12-22T22:35:00Z", "2026-12-22T22:40:00Z"), a.auth, key("rps-key-0007"))), "snooze Wake", "SNOOZED/1 NONE:SELF_SCOPE 0/0")
	both := "Imported@2026-12-22T22:30:00Z DISMISSED/1 0/0 | Wake@2026-12-22T22:30:00Z SNOOZED/1@2026-12-22T22:40:00Z 1/0"
	rp("ring plan after the records", a.auth, both)
	s.Switch()
	s.Advance(time.Minute)
	s.Do("ringer on", 200, put("/devices/"+w.device+"/ringer", `{"enabled":true}`, w.unsafe("rps-key-0008")...))
	rp("ring plan of the app from the other server", a.auth, both)
	rp("ring plan of the browser registered after 07:30", cookie(w.cookie), both)
}
