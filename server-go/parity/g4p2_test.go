//go:build parity

package parity

import (
	"fmt"
	"strconv"
	"strings"
	"time"
)

// G4 part 2 (docs/server-go-plan.md 5): groups, invites, members and sharing (Routes.kt groupRoutes, Groups.kt). Every
// scenario switches servers once, so a database (invite HMACs, sealed receipts, memberships, the ownership record) one
// implementation wrote is served by the other. The expected statuses are the Kotlin server's; the comparison checks the rest.
var g4Part2 = []scenario{
	{name: "groups", cross: true, run: groupsScenario},
	{name: "invites", cross: true, run: invitesScenario},
	{name: "members", cross: true, run: membersScenario},
	{name: "succession", cross: true, run: successionScenario},
	{name: "group-delete", cross: true, run: groupDeleteScenario},
}

var g4p2Refusals = map[string]string{
	"create without a name":                        "INVALID_GROUP_NAME",
	"create with a long name":                      "INVALID_GROUP_NAME",
	"create with a control character":              "INVALID_GROUP_NAME",
	"create with a bad name and colour":            "INVALID_GROUP_NAME",
	"create with a bad colour":                     "INVALID_COLOR",
	"create with a fractional colour":              "INVALID_REQUEST",
	"create without a key":                         "IDEMPOTENCY_KEY_REQUIRED",
	"dave gets Family":                             "NOT_FOUND",
	"get a bad group id":                           "NOT_FOUND",
	"dave renames Family":                          "NOT_FOUND",
	"bob renames Family":                           "ROLE_REQUIRED",
	"rename with a bad colour on a stale revision": "INVALID_COLOR",
	"rename on a stale revision":                   "REVISION_CONFLICT",
	"rename with a blank name":                     "INVALID_GROUP_NAME",
	"rename without a base revision":               "INVALID_REQUEST",
	"the 11th group":                               "GROUP_LIMIT_EXCEEDED",
	"alice accepts over her limit":                 "GROUP_LIMIT_EXCEEDED",
	"invite for no time":                           "INVALID_INVITE",
	"invite for too long":                          "INVALID_INVITE",
	"invite no one":                                "INVALID_INVITE",
	"invite too many":                              "INVALID_INVITE",
	"dave invites to Family":                       "NOT_FOUND",
	"bob invites to Family":                        "ROLE_REQUIRED",
	"carol accepts the used invite":                "INVITE_EXHAUSTED",
	"bob lists the invites":                        "ROLE_REQUIRED",
	"dave lists the invites":                       "NOT_FOUND",
	"bob revokes carol's invite":                   "ROLE_REQUIRED",
	"dave revokes carol's invite":                  "NOT_FOUND",
	"revoke a missing invite":                      "NOT_FOUND",
	"bob previews the revoked invite":              "INVITE_EXPIRED",
	"preview the expired invite":                   "INVITE_EXPIRED",
	"accept the expired invite":                    "INVITE_EXPIRED",
	"preview a short token":                        "INVITE_NOT_FOUND",
	"preview an unknown token":                     "INVITE_NOT_FOUND",
	"accept an unknown token":                      "INVITE_NOT_FOUND",
	"preview a 65-character token":                 "INVITE_NOT_FOUND",
	"preview a token with a non-ASCII letter":      "INVITE_NOT_FOUND",
	"preview over the failure budget":              "RATE_LIMITED",
	"preview without a token":                      "INVALID_REQUEST",
	"carol previews once too often":                "RATE_LIMITED",
	"erin joins a full group":                      "GROUP_FULL",
	"bob makes himself an admin":                   "OWNER_REQUIRED",
	"carol makes bob an admin":                     "OWNER_REQUIRED",
	"alice changes her own role":                   "CANNOT_CHANGE_OWN_ROLE",
	"alice promotes a stranger":                    "NOT_FOUND",
	"alice sets a bogus role":                      "INVALID_REQUEST",
	"alice promotes on a bad user id":              "NOT_FOUND",
	"bob shares on a stale revision":               "REVISION_CONFLICT",
	"bob shares again on a stale revision":         "REVISION_CONFLICT",
	"dave shares in a group he is not in":          "NOT_FOUND",
	"bob leaves with a bad successor":              "INVALID_SUCCESSOR",
	"bob leaves with a bad archive flag":           "INVALID_ARCHIVE",
	"bob leaves naming a successor and archiving":  "SUCCESSOR_WITH_ARCHIVE",
	"bob leaves naming a successor":                "OWNER_REQUIRED",
	"bob leaves archiving":                         "OWNER_REQUIRED",
	"bob gets Family after leaving":                "NOT_FOUND",
	"bob reads the alarm after leaving":            "NOT_FOUND",
	"bob leaves again":                             "NOT_FOUND",
	"bob asks for the succession":                  "OWNER_REQUIRED",
	"carol asks for the succession as an admin":    "OWNER_REQUIRED",
	"alice asks once too often":                    "RATE_LIMITED",
	"alice archives a group someone can take":      "ARCHIVE_NOT_ALLOWED",
	"alice leaves to a stranger":                   "SUCCESSOR_NOT_AVAILABLE",
	"alice leaves to herself":                      "SUCCESSOR_NOT_AVAILABLE",
	"alice leaves to a leaving account":            "SUCCESSOR_NOT_AVAILABLE",
	"dave renames the archived group":              "GROUP_ARCHIVED",
	"dave invites to the archived group":           "GROUP_ARCHIVED",
	"dave changes a role in the archived group":    "OWNER_REQUIRED",
	"preview an archived group's invite":           "INVITE_EXPIRED",
	"bob deletes Family":                           "OWNER_REQUIRED",
	"alice deletes Family with bob in it":          "GROUP_NOT_EMPTY",
	"alice gets the deleted group":                 "NOT_FOUND",
	"alice gets the deleted group's alarm":         "NOT_FOUND",
	"alice deletes Family again":                   "NOT_FOUND",
	"alice deletes Solo after leaving":             "NOT_FOUND",
	"alice deletes the archived group":             "GROUP_ARCHIVED",
	"alice changes a role in the archived group":   "GROUP_ARCHIVED",
}

func init() {
	for label, code := range g4p2Refusals {
		if old, ok := refusals[label]; ok && old != code {
			panic(fmt.Sprintf("refusal %q has the codes %s and %s", label, old, code))
		}
		refusals[label] = code
	}
}

// baseOf is the participation revision an AlarmDto answer holds; a group member without a row reads none, and its base is 0
// (Alarms.kt currentParticipation).
func baseOf(r Resp) string {
	if v := r.Field("participation.revision"); v != "" {
		return v
	}
	return "0"
}

func tokenBody(token string) string { return fmt.Sprintf(`{"token":%q}`, token) }

func groupAlarmIn(gid, title string) string {
	return fmt.Sprintf(`{"scope":"GROUP","groupId":%q,"title":%q,"schedule":%s}`, gid, title, daily)
}

// family is Family with alice its Owner, carol an Admin, bob and dave Members, all through the routes (joined in that
// order, a second apart).
func family(s *S) (string, person, person, person, person) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	s.Advance(time.Second)
	c := signUp(s, "carol", "Carol")
	s.Advance(time.Second)
	d := signUp(s, "dave", "Dave")
	s.Advance(time.Second)
	fam := s.Do("alice creates Family", 201, post("/groups", `{"name":"Family","color":2}`, a.auth, key("family-key-0001"))).Field("groupId")
	t := s.Do("alice invites three", 201, post("/groups/"+fam+"/invites", `{"maxUses":3}`, a.auth, key("family-key-0002"))).Field("token")
	for i, p := range []person{b, c, d} {
		s.Advance(time.Second)
		s.Do("join Family "+strconv.Itoa(i+1), 200, post("/invites/accept", tokenBody(t), p.auth, key(fmt.Sprintf("family-key-%04d", 3+i))))
	}
	s.Do("alice makes carol an admin", 200, patch("/groups/"+fam+"/members/"+c.id, `{"role":"ADMIN"}`, a.auth, key("family-key-0006")))
	return fam, a, b, c, d
}

func groupsScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	s.Advance(time.Second)
	c := signUp(s, "carol", "Carol")
	s.Advance(time.Second)
	d := signUp(s, "dave", "Dave")
	create := func(label string, want int, p person, body, k string) Resp {
		return s.expect(label, want, post("/groups", body, p.auth, key(k)))
	}
	create("create without a name", 400, a, `{"name":" \t "}`, "groups-key-0001")
	create("create with a long name", 400, a, `{"name":"`+strings.Repeat("가", 61)+`"}`, "groups-key-0001")
	create("create with a control character", 400, a, `{"name":"Fam\u0085ily"}`, "groups-key-0001")
	create("create with a bad name and colour", 400, a, `{"name":"","color":9}`, "groups-key-0001")
	create("create with a bad colour", 400, a, `{"name":"Family","color":6}`, "groups-key-0001")
	create("create with a fractional colour", 400, a, `{"name":"Family","color":1.5}`, "groups-key-0001")
	s.expect("create without a key", 400, post("/groups", `{"name":"Family"}`, a.auth))
	s.Advance(time.Second)
	fam := create("create Family", 201, a, `{"name":" Family ","color":2}`, "groups-key-0002").Field("groupId")
	create("replay the create", 201, a, `{"name":" Family ","color":2}`, "groups-key-0002")
	s.Advance(time.Second)
	// 60 code points, 120 UTF-16 units; String order is by UTF-16 unit: 𝔸 (D835) < 😀 (D83D) < Ａ (FF21).
	create("create the emoji group", 201, a, `{"name":"`+strings.Repeat("😀", 60)+`"}`, "groups-key-0003")
	create("create the wide group", 201, a, `{"name":"Ａ wide","color":0}`, "groups-key-0004")
	create("create the math group", 201, a, `{"name":"𝔸 math","color":5}`, "groups-key-0005")
	s.Do("alice lists her groups", 200, get("/groups", a.auth))
	s.Do("alice gets Family", 200, get("/groups/"+fam, a.auth))
	s.expect("dave gets Family", 404, get("/groups/"+fam, d.auth))
	s.expect("get a bad group id", 404, get("/groups/"+strings.ToUpper(fam)+"0", a.auth))
	s.Do("alice gets Family by its upper-case id", 200, get("/groups/"+strings.ToUpper(fam), a.auth))

	t := s.Do("alice invites bob and carol", 201, post("/groups/"+fam+"/invites", `{"maxUses":2}`, a.auth, key("groups-key-0010"))).Field("token")
	s.Switch()
	s.Advance(time.Second)
	s.Do("bob joins", 200, post("/invites/accept", tokenBody(t), b.auth, key("groups-key-0011")))
	s.Advance(time.Second)
	s.Do("carol joins", 200, post("/invites/accept", tokenBody(t), c.auth, key("groups-key-0012")))
	s.Do("alice makes carol an admin", 200, patch("/groups/"+fam+"/members/"+c.id, `{"role":"ADMIN"}`, a.auth, key("groups-key-0013")))
	s.Do("bob gets Family with its members", 200, get("/groups/"+fam, b.auth))

	rename := func(label string, want int, p person, body, k string) Resp {
		return s.expect(label, want, patch("/groups/"+fam, body, p.auth, key(k)))
	}
	rename("dave renames Family", 404, d, `{"name":"Mine","baseRevision":"2"}`, "groups-key-0020")
	rename("bob renames Family", 403, b, `{"name":"Mine","baseRevision":"2"}`, "groups-key-0020")
	rename("rename with a bad colour on a stale revision", 400, a, `{"name":"Fam","baseRevision":"7","color":-1}`, "groups-key-0020")
	rename("rename on a stale revision", 409, a, `{"name":"Fam","baseRevision":"7"}`, "groups-key-0020")
	rename("rename with a blank name", 400, a, `{"name":"\u3000","baseRevision":"2"}`, "groups-key-0020")
	rename("rename without a base revision", 400, a, `{"name":"Fam"}`, "groups-key-0020")
	s.Advance(time.Second)
	// An absent colour keeps the stored one; an Admin may rename.
	rename("carol renames Family", 200, c, `{"name":"Our family","baseRevision":"2"}`, "groups-key-0021")
	s.Advance(time.Second)
	rename("alice recolours Family", 200, a, `{"name":"Our family","baseRevision":"3","color":4}`, "groups-key-0022")
	s.Do("bob lists his groups", 200, get("/groups", b.auth))

	// alice is in 4 groups; 6 more written directly reach the FREE limit of 10.
	s.Exec(`INSERT INTO groups (id, name, created_at, updated_at)
		SELECT ('00000000-0000-4000-8000-3000' || lpad(to_hex(i), 8, '0'))::uuid, 'Filler ' || i, '2026-12-21T00:00:00Z', '2026-12-21T00:00:00Z'
		FROM generate_series(1, 6) i`)
	s.Exec(`INSERT INTO memberships (group_id, user_id, role, membership_epoch, joined_at)
		SELECT g.id, u.id, 'OWNER', 1, '2026-12-21T00:00:00Z' FROM groups g, users u WHERE g.name LIKE 'Filler %' AND u.auth_subject = 'alice'`)
	create("the 11th group", 422, a, `{"name":"Eleven"}`, "groups-key-0030")
	dg := s.Do("dave creates his group", 201, post("/groups", `{"name":"Dave's"}`, d.auth, key("groups-key-0031"))).Field("groupId")
	dt := s.Do("dave invites alice", 201, post("/groups/"+dg+"/invites", "", d.auth, key("groups-key-0032"))).Field("token")
	s.expect("alice accepts over her limit", 422, post("/invites/accept", tokenBody(dt), a.auth, key("groups-key-0033")))
	s.Do("alice lists her ten groups", 200, get("/groups", a.auth))
}

func invitesScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	s.Advance(time.Second)
	c := signUp(s, "carol", "Carol")
	s.Advance(time.Second)
	d := signUp(s, "dave", "Dave")
	s.Advance(time.Second)
	e := signUp(s, "erin", "Erin")
	fam := s.Do("alice creates Family", 201, post("/groups", `{"name":"Family","color":3}`, a.auth, key("invites-key-0001"))).Field("groupId")
	s.Do("alice creates a group alarm", 201, post("/alarms", groupAlarmIn(fam, "Wake"), a.auth, key("invites-key-0002")))
	inv := func(label string, want int, p person, body, k string) Resp {
		return s.expect(label, want, post("/groups/"+fam+"/invites", body, p.auth, key(k)))
	}
	inv("invite for no time", 400, a, `{"ttlHours":0}`, "invites-key-0010")
	inv("invite for too long", 400, a, `{"ttlHours":169,"maxUses":0}`, "invites-key-0010")
	inv("invite no one", 400, a, `{"maxUses":0}`, "invites-key-0010")
	inv("invite too many", 400, a, `{"maxUses":21}`, "invites-key-0010")
	inv("dave invites to Family", 404, d, ``, "invites-key-0010")
	s.Advance(time.Second)
	one := inv("invite with a blank body", 201, a, ``, "invites-key-0011").Field("token")
	inv("replay the invite", 201, a, ``, "invites-key-0011")
	s.Advance(time.Second)
	three := inv("invite three for a week", 201, a, `{"maxUses":3,"ttlHours":168}`, "invites-key-0012").Field("token")
	inv("invite with a whitespace body", 201, a, " \n ", "invites-key-0013")
	inv("invite twenty", 201, a, `{"maxUses":20}`, "invites-key-0014")

	// The next server finds the invites by their HMAC and opens the sealed receipt the first one wrote.
	s.Switch()
	s.Advance(time.Second)
	inv("replay the invite after the switch", 201, a, ``, "invites-key-0011")
	preview := func(label string, want int, p person, token string) Resp {
		return s.expect(label, want, post("/invites/preview", tokenBody(token), p.auth))
	}
	accept := func(label string, want int, p person, token, k string) Resp {
		return s.expect(label, want, post("/invites/accept", tokenBody(token), p.auth, key(k)))
	}
	preview("bob previews the invite", 200, b, one)
	accept("bob accepts", 200, b, one, "invites-key-0020")
	accept("replay bob's accept", 200, b, one, "invites-key-0020")
	preview("bob previews as a member", 200, b, one)
	accept("bob accepts again", 200, b, one, "invites-key-0021")
	accept("carol accepts the used invite", 410, c, one, "invites-key-0022")
	s.Advance(time.Second)
	accept("carol accepts", 200, c, three, "invites-key-0023")
	s.Do("alice makes carol an admin", 200, patch("/groups/"+fam+"/members/"+c.id, `{"role":"ADMIN"}`, a.auth, key("invites-key-0024")))

	s.Do("alice lists the invites", 200, get("/groups/"+fam+"/invites", a.auth))
	s.expect("bob lists the invites", 403, get("/groups/"+fam+"/invites", b.auth))
	s.expect("dave lists the invites", 404, get("/groups/"+fam+"/invites", d.auth))
	inv("bob invites to Family", 403, b, ``, "invites-key-0030")
	s.Advance(time.Second)
	r := inv("carol invites", 201, c, `{"maxUses":2}`, "invites-key-0031")
	carols, id := r.Field("token"), r.Field("inviteId")
	s.expect("bob revokes carol's invite", 403, del("/invites/"+id, b.auth, key("invites-key-0032")))
	s.expect("dave revokes carol's invite", 404, del("/invites/"+id, d.auth, key("invites-key-0032")))
	s.Advance(time.Second)
	s.Do("carol revokes her invite", 204, del("/invites/"+id, c.auth, key("invites-key-0033")))
	s.Do("alice revokes it again", 204, del("/invites/"+id, a.auth, key("invites-key-0034")))
	s.expect("revoke a missing invite", 404, del("/invites/"+otherUser, a.auth, key("invites-key-0035")))
	preview("bob previews the revoked invite", 410, b, carols)
	s.Do("carol lists the invites", 200, get("/groups/"+fam+"/invites", c.auth))

	hour := inv("invite for an hour", 201, a, `{"ttlHours":1}`, "invites-key-0040").Field("token")
	s.Advance(time.Hour)
	preview("preview the expired invite", 410, d, hour)
	accept("accept the expired invite", 410, d, hour, "invites-key-0041")

	// Five failed lookups by one account use up its budget (15 minutes): then even a good token is 429.
	preview("preview a short token", 404, d, "short")
	preview("preview an unknown token", 404, d, strings.Repeat("A", 22))
	accept("accept an unknown token", 404, d, strings.Repeat("B", 30), "invites-key-0042")
	preview("preview a 65-character token", 404, d, strings.Repeat("C", 65))
	// 16 UTF-16 units, as the length check counts them, but not a token any invite has.
	preview("preview a token with a non-ASCII letter", 404, d, "é"+strings.Repeat("D", 15))
	preview("preview over the failure budget", 429, d, three)
	s.expect("preview without a token", 400, post("/invites/preview", `{}`, d.auth))
	s.Advance(16 * time.Minute)
	preview("dave previews after the window", 200, d, three)

	// 30 previews of one invite per account and hour.
	for i := 1; i <= 30; i++ {
		preview("carol previews "+strconv.Itoa(i), 200, c, three)
	}
	preview("carol previews once too often", 429, c, three)

	// Family is full at 20 members: 17 written directly join the three.
	s.Exec(`INSERT INTO users (id, auth_subject, ui_language, format_locale, display_zone_id, hour_cycle, age16_confirmed_at,
		age_policy_version, terms_version, privacy_version, created_at, updated_at)
		SELECT ('00000000-0000-4000-8000-4000' || lpad(to_hex(i), 8, '0'))::uuid, 'filler-' || i, 'ko', 'ko-KR', 'Asia/Seoul', 'H23',
			'2026-12-21T00:00:00Z', 'v1', 'v1', 'v1', '2026-12-21T00:00:00Z', '2026-12-21T00:00:00Z'
		FROM generate_series(1, 17) i`)
	s.Exec(`INSERT INTO memberships (group_id, user_id, role, membership_epoch, joined_at)
		SELECT $1::uuid, id, 'MEMBER', 1, '2026-12-21T00:00:00Z' FROM users WHERE auth_subject LIKE 'filler-%'`, fam)
	accept("erin joins a full group", 422, e, three, "invites-key-0050")
	s.Do("dave previews a full group", 200, post("/invites/preview", tokenBody(three), d.auth))
}

func membersScenario(s *S) {
	fam, a, b, c, d := family(s)
	roles := func(label string, want int, p person, uid, body, k string) Resp {
		return s.expect(label, want, patch("/groups/"+fam+"/members/"+uid, body, p.auth, key(k)))
	}
	roles("bob makes himself an admin", 403, b, b.id, `{"role":"ADMIN"}`, "members-key-0001")
	roles("carol makes bob an admin", 403, c, b.id, `{"role":"ADMIN"}`, "members-key-0001")
	roles("alice changes her own role", 422, a, a.id, `{"role":"ADMIN"}`, "members-key-0001")
	roles("alice promotes a stranger", 404, a, otherUser, `{"role":"ADMIN"}`, "members-key-0001")
	roles("alice sets a bogus role", 400, a, c.id, `{"role":"BOSS"}`, "members-key-0001")
	roles("alice promotes on a bad user id", 404, a, "me1", `{"role":"ADMIN"}`, "members-key-0001")
	s.Advance(time.Second)
	roles("alice keeps carol an admin", 200, a, c.id, `{"role":"ADMIN"}`, "members-key-0002")
	roles("alice makes dave an admin", 200, a, d.id, `{"role":"ADMIN"}`, "members-key-0003")
	s.Advance(time.Second)
	roles("alice makes dave a member again", 200, a, d.id, `{"role":"MEMBER"}`, "members-key-0004")
	s.Do("bob's succession flag", 200, patch("/groups/"+fam+"/members/me", `{"successorConsent":true}`, b.auth, key("members-key-0005")))

	share := func(label string, want int, p person, gid, body, k string) Resp {
		return s.expect(label, want, put("/groups/"+gid+"/members/me/sharing", body, p.auth, key(k)))
	}
	share("bob shares on a stale revision", 409, b, fam, `{"shareResponse":true,"baseShareRevision":"3"}`, "members-key-0010")
	s.Advance(time.Second)
	share("bob shares", 200, b, fam, `{"shareResponse":true,"baseShareRevision":"0"}`, "members-key-0011")
	share("bob shares once more", 200, b, fam, `{"shareResponse":true,"baseShareRevision":"0"}`, "members-key-0012")
	s.Switch()
	s.Advance(time.Second)
	share("bob stops sharing on a stale revision", 200, b, fam, `{"shareResponse":false,"baseShareRevision":"0"}`, "members-key-0013")
	share("bob shares again on a stale revision", 409, b, fam, `{"shareResponse":true,"baseShareRevision":"1"}`, "members-key-0014")
	share("bob shares again", 200, b, fam, `{"shareResponse":true,"baseShareRevision":"2"}`, "members-key-0015")
	share("dave shares in a group he is not in", 404, d, otherUser, `{"shareResponse":true,"baseShareRevision":"0"}`, "members-key-0016")

	// Bob takes part in a group alarm with both remote consents, then leaves: the membership period ends.
	alarm := s.Do("carol creates a group alarm", 201, post("/alarms", groupAlarmIn(fam, "Wake"), c.auth, key("members-key-0020"))).Field("definition.alarmId")
	rev := baseOf(s.Do("bob reads the alarm", 200, get("/alarms/"+alarm, b.auth)))
	s.Advance(time.Second)
	rev = s.Do("bob takes part", 200, put("/alarms/"+alarm+"/participation", selfOnly(true, 5, rev, ""), b.auth, key("members-key-0021"))).Field("revision")
	s.Do("bob grants both", 200, put("/alarms/"+alarm+"/participation",
		participation(true, 10, "CONSENTED_GROUP", "CONSENTED_GROUP", true, true, rev, `,"consentConfirmed":true`), b.auth, key("members-key-0022")))
	leave := func(label string, want int, p person, query, k string) Resp {
		return s.expect(label, want, del("/groups/"+fam+"/members/me"+query, p.auth, key(k)))
	}
	leave("bob leaves with a bad successor", 400, b, "?successorUserId=nobody&archive=maybe", "members-key-0030")
	leave("bob leaves with a bad archive flag", 400, b, "?archive=yes", "members-key-0030")
	leave("bob leaves naming a successor and archiving", 400, b, "?successorUserId="+c.id+"&archive=true", "members-key-0030")
	leave("bob leaves naming a successor", 403, b, "?successorUserId="+c.id, "members-key-0030")
	leave("bob leaves archiving", 403, b, "?archive=true", "members-key-0030")
	s.Advance(time.Second)
	leave("bob leaves", 204, b, "?archive=false", "members-key-0031")
	leave("replay bob's leave", 204, b, "?archive=false", "members-key-0031")
	leave("bob leaves again", 404, b, "", "members-key-0032")
	s.expect("bob gets Family after leaving", 404, get("/groups/"+fam, b.auth))
	s.expect("bob reads the alarm after leaving", 404, get("/alarms/"+alarm, b.auth))
	s.Do("bob lists his groups after leaving", 200, get("/groups", b.auth))
	s.Do("alice gets Family without bob", 200, get("/groups/"+fam, a.auth))

	// Rejoining is a new period: a new epoch, sharing off, no role or succession flag, participation off.
	t := s.Do("carol invites bob back", 201, post("/groups/"+fam+"/invites", "", c.auth, key("members-key-0040"))).Field("token")
	s.Advance(time.Second)
	s.Do("bob rejoins", 200, post("/invites/accept", tokenBody(t), b.auth, key("members-key-0041")))
	s.Do("bob reads the alarm after rejoining", 200, get("/alarms/"+alarm, b.auth))
	s.Do("bob gets Family after rejoining", 200, get("/groups/"+fam, b.auth))
}

func successionScenario(s *S) {
	fam, a, b, c, d := family(s)
	alarm := s.Do("alice creates a group alarm", 201, post("/alarms", groupAlarmIn(fam, "Wake"), a.auth, key("succession-key-0001"))).Field("definition.alarmId")
	rev := baseOf(s.Do("dave reads the alarm", 200, get("/alarms/"+alarm, d.auth)))
	s.Do("dave takes part", 200, put("/alarms/"+alarm+"/participation", selfOnly(true, 5, rev, ""), d.auth, key("succession-key-0002")))
	pending := s.Do("alice invites someone", 201, post("/groups/"+fam+"/invites", "", a.auth, key("succession-key-0003"))).Field("token")
	preview := func(label string, want int, p person) Resp {
		return s.expect(label, want, get("/groups/"+fam+"/succession-preview", p.auth))
	}
	leave := func(label string, want int, p person, query, k string) Resp {
		return s.expect(label, want, del("/groups/"+fam+"/members/me"+query, p.auth, key(k)))
	}
	preview("bob asks for the succession", 403, b)
	preview("carol asks for the succession as an admin", 403, c)
	// Admins first: carol.
	preview("alice asks for the succession", 200, a)
	leave("alice archives a group someone can take", 422, a, "?archive=true", "succession-key-0010")
	leave("alice leaves to a stranger", 422, a, "?successorUserId="+otherUser, "succession-key-0010")
	leave("alice leaves to herself", 422, a, "?successorUserId="+a.id, "succession-key-0010")
	s.Exec(`UPDATE users SET deletion_status = 'PENDING' WHERE auth_subject = 'bob'`)
	leave("alice leaves to a leaving account", 422, a, "?successorUserId="+b.id, "succession-key-0010")
	// A member whose account is being deleted is skipped by the automatic rule too; the answer is kept a day unless the
	// membership changes, and this is not a membership change.
	preview("alice asks again while bob is leaving", 200, a)
	s.Exec(`UPDATE users SET deletion_status = 'ACTIVE' WHERE auth_subject = 'bob'`)
	for i := 3; i <= 20; i++ {
		preview("alice asks "+strconv.Itoa(i), 200, a)
	}
	preview("alice asks once too often", 429, a)
	s.Advance(time.Second)
	leave("alice leaves to dave", 204, a, "?successorUserId="+d.id, "succession-key-0011")
	s.Do("dave sees why he owns Family", 200, get("/groups/"+fam, d.auth))
	s.Do("carol sees Family without the reason", 200, get("/groups/"+fam, c.auth))

	s.Switch()
	s.Advance(time.Second)
	// A direct transfer: the old Owner stays as an Admin and both are told.
	s.Do("dave hands Family to carol", 200, patch("/groups/"+fam+"/members/"+c.id, `{"role":"OWNER"}`, d.auth, key("succession-key-0020")))
	s.Do("carol sees why she owns Family", 200, get("/groups/"+fam, c.auth))
	s.Do("dave gets Family as an admin", 200, get("/groups/"+fam, d.auth))
	preview("carol asks for the succession", 200, c)
	// A month on nobody else has been seen: the answer is to archive. Bob comes back; the kept answer stays (no membership
	// change), but leaving decides with the live rule: bob, the only active member (dave, an Admin, is skipped).
	s.Advance(31 * 24 * time.Hour)
	preview("carol asks after a month", 200, c)
	s.Do("bob comes back", 200, get("/groups", b.auth))
	preview("carol asks again the same day", 200, c)
	leave("carol leaves", 204, c, "", "succession-key-0021")
	s.Do("bob sees why he owns Family", 200, get("/groups/"+fam, b.auth))
	// Nobody active is left to take it: the group is archived, its alarms tombstoned, its invites revoked.
	s.Advance(31 * 24 * time.Hour)
	preview("bob asks for the succession", 200, b)
	leave("bob leaves the group nobody can take", 204, b, "", "succession-key-0022")
	s.Do("dave gets the archived group", 200, get("/groups/"+fam, d.auth))
	s.Do("dave reads the archived group's alarm", 200, get("/alarms/"+alarm, d.auth))
	s.expect("dave renames the archived group", 422, patch("/groups/"+fam, `{"name":"Gone","baseRevision":"1"}`, d.auth, key("succession-key-0030")))
	s.expect("dave invites to the archived group", 422, post("/groups/"+fam+"/invites", "", d.auth, key("succession-key-0030")))
	s.expect("dave changes a role in the archived group", 403, patch("/groups/"+fam+"/members/"+d.id, `{"role":"MEMBER"}`, d.auth, key("succession-key-0030")))
	s.expect("preview an archived group's invite", 410, post("/invites/preview", tokenBody(pending), b.auth))
	s.Do("dave shares in the archived group", 200, put("/groups/"+fam+"/members/me/sharing", `{"shareResponse":true,"baseShareRevision":"0"}`, d.auth, key("succession-key-0031")))
	leave("dave leaves the archived group", 204, d, "", "succession-key-0032")
}

func groupDeleteScenario(s *S) {
	a := signUp(s, "alice", "Alice")
	s.Do("alice signs in on a tablet", 201, post("/devices", deviceBody("dev:alice", "inst-alice-02", "ANDROID",
		`,"alarmEnabled":true,"pushToken":"push-token-alice-000002"`)))
	s.Advance(time.Second)
	b := signUp(s, "bob", "Bob")
	s.Advance(time.Second)
	fam := s.Do("alice creates Family", 201, post("/groups", `{"name":"Family"}`, a.auth, key("delete-key-0001"))).Field("groupId")
	t := s.Do("alice invites bob", 201, post("/groups/"+fam+"/invites", "", a.auth, key("delete-key-0002"))).Field("token")
	s.Do("bob joins", 200, post("/invites/accept", tokenBody(t), b.auth, key("delete-key-0003")))
	alarm := s.Do("alice creates a group alarm", 201, post("/alarms", groupAlarmIn(fam, "Wake"), a.auth, key("delete-key-0004"))).Field("definition.alarmId")
	rev := baseOf(s.Do("alice reads the alarm", 200, get("/alarms/"+alarm, a.auth)))
	s.Do("alice takes part", 200, put("/alarms/"+alarm+"/participation", selfOnly(true, 5, rev, ""), a.auth, key("delete-key-0005")))
	s.expect("bob deletes Family", 403, del("/groups/"+fam, b.auth, key("delete-key-0010")))
	s.expect("alice deletes Family with bob in it", 422, del("/groups/"+fam, a.auth, key("delete-key-0010")))
	s.Advance(time.Second)
	s.Do("bob leaves", 204, del("/groups/"+fam+"/members/me", b.auth, key("delete-key-0011")))

	s.Switch()
	s.Advance(time.Second)
	s.Do("alice deletes Family", 204, del("/groups/"+fam, a.auth, key("delete-key-0012")))
	s.Do("replay the delete", 204, del("/groups/"+fam, a.auth, key("delete-key-0012")))
	s.expect("alice gets the deleted group", 404, get("/groups/"+fam, a.auth))
	s.expect("alice gets the deleted group's alarm", 404, get("/alarms/"+alarm, a.auth))
	s.expect("alice deletes Family again", 404, del("/groups/"+fam, a.auth, key("delete-key-0013")))
	s.Do("alice lists her groups after the delete", 200, get("/groups", a.auth))

	// Alone, the Owner may archive on leaving (the preview names nobody); the group stays, without her.
	solo := s.Do("alice creates Solo", 201, post("/groups", `{"name":"Solo"}`, a.auth, key("delete-key-0020"))).Field("groupId")
	s.Do("alice asks for Solo's succession", 200, get("/groups/"+solo+"/succession-preview", a.auth))
	s.Advance(time.Second)
	s.Do("alice leaves Solo archiving it", 204, del("/groups/"+solo+"/members/me?archive=true", a.auth, key("delete-key-0021")))
	s.expect("alice deletes Solo after leaving", 404, del("/groups/"+solo, a.auth, key("delete-key-0022")))

	// Archiving on leaving is judged by the kept preview answer: bob's account deletion made it ARCHIVE, and his cancelling it
	// is not a membership change, so the answer stands until the day is over (the live rule would now name bob).
	pair := s.Do("alice creates Pair", 201, post("/groups", `{"name":"Pair"}`, a.auth, key("delete-key-0040"))).Field("groupId")
	pt := s.Do("alice invites bob to Pair", 201, post("/groups/"+pair+"/invites", "", a.auth, key("delete-key-0041"))).Field("token")
	s.Do("bob joins Pair", 200, post("/invites/accept", tokenBody(pt), b.auth, key("delete-key-0042")))
	s.Exec(`UPDATE users SET deletion_status = 'PENDING' WHERE auth_subject = 'bob'`)
	s.Do("alice asks for Pair's succession", 200, get("/groups/"+pair+"/succession-preview", a.auth))
	s.Exec(`UPDATE users SET deletion_status = 'ACTIVE' WHERE auth_subject = 'bob'`)
	s.Do("alice asks again after bob stayed", 200, get("/groups/"+pair+"/succession-preview", a.auth))
	s.Advance(time.Second)
	s.Do("alice leaves Pair archiving it", 204, del("/groups/"+pair+"/members/me?archive=true", a.auth, key("delete-key-0043")))
	s.Do("bob gets the archived Pair", 200, get("/groups/"+pair, b.auth))

	// An archived group its Owner is still in (written directly) cannot be deleted or changed; she may leave it.
	old := s.Do("alice creates Old", 201, post("/groups", `{"name":"Old"}`, a.auth, key("delete-key-0030"))).Field("groupId")
	s.Exec(`UPDATE groups SET archived_at = '2026-12-22T03:00:00Z' WHERE id = $1::uuid`, old)
	s.expect("alice deletes the archived group", 422, del("/groups/"+old, a.auth, key("delete-key-0031")))
	s.expect("alice changes a role in the archived group", 422, patch("/groups/"+old+"/members/"+b.id, `{"role":"ADMIN"}`, a.auth, key("delete-key-0031")))
	s.Do("alice leaves the archived group", 204, del("/groups/"+old+"/members/me", a.auth, key("delete-key-0032")))
}
