//go:build parity

package parity

import (
	"encoding/json"
	"fmt"
	"strings"
	"time"

	"larmu.app/server/internal/domain"
)

// G7 stage 2, the authorization matrix (AuthorizationMatrixTest.everyRouteEveryRole): every route by every kind of caller,
// in the Kotlin test's order and with its bodies, each answer compared whole (the codes the test names are also asserted).
var g7Part2Matrix = []scenario{
	{name: "authorization-matrix", cross: true, run: authorizationMatrixScenario},
	{name: "fanout-twenty", cross: true, run: fanoutTwentyScenario},
}

// matrixCase is one row: who calls method path (with {g}, {ga}, ... standing for the IDs) with body (left out of a GET).
type matrixCase struct {
	who, method, path, body string
	want                    int
	code                    string
}

func authorizationMatrixScenario(s *S) {
	own := signUp(s, "own", "Own")
	s.Advance(time.Second)
	adm := signUp(s, "adm", "Adm")
	s.Advance(time.Second)
	mem := signUp(s, "mem", "Mem")
	s.Advance(time.Second)
	out := signUp(s, "out", "Out")
	rev := signUp(s, "rev", "Rev")
	s.Do("rev signs out", 204, post("/sessions/revoke", `{"scope":"CURRENT"}`, rev.auth, key("am-key-0001")))
	s.Advance(time.Second)
	g := s.Do("own creates the group", 201, post("/groups", `{"name":"Matrix","color":1}`, own.auth, key("am-key-0002"))).Field("groupId")
	tok := s.Do("own invites", 201, post("/groups/"+g+"/invites", `{"maxUses":2}`, own.auth, key("am-key-0003"))).Field("token")
	s.Do("adm joins", 200, post("/invites/accept", tokenBody(tok), adm.auth, key("am-key-0004")))
	s.Advance(time.Second)
	s.Do("mem joins", 200, post("/invites/accept", tokenBody(tok), mem.auth, key("am-key-0005")))
	s.Do("adm becomes Admin", 200, patch("/groups/"+g+"/members/"+adm.id, `{"role":"ADMIN"}`, own.auth, key("am-key-0006")))
	ga := s.Do("own creates the group alarm", 201, post("/alarms", groupAlarmIn(g, "Wake"), own.auth, key("am-key-0007"))).Field("definition.alarmId")
	pa := s.Do("own creates a personal alarm", 201, post("/alarms", personal("Mine", daily), own.auth, key("am-key-0008"))).Field("definition.alarmId")
	for i, p := range []person{own, adm, mem} {
		optIn(s, fmt.Sprintf("takes part %d", i), p, ga, false, fmt.Sprintf("am-key-001%d", i))
	}
	invite := s.Do("own makes an invite", 201, post("/groups/"+g+"/invites", "{}", own.auth, key("am-key-0020"))).Field("inviteId")
	w := browser(s, "mem's browser", "dev:mem")
	at(s, "2026-12-22T22:30:30Z")
	o := occ(s, ga, "2026-12-22T22:30:00Z")
	ids := strings.NewReplacer("{g}", g, "{ga}", ga, "{pa}", pa, "{occ}", o, "{invite}", invite, "{own}", own.id, "{adm}", adm.id,
		"{mem}", mem.id, "{ownDevice}", own.device, "{memDevice}", mem.device, "{web}", w.device, "{export}", aid(0xe0))
	n := 0
	act := func(scope string) string {
		n++
		return action(aid(0xa00+n), "DISMISS", scope, "0", domainNow(s), "")
	}
	participation := `{"optedIn":true,"snoozeMinutes":5,"dismissScope":"SELF_DEVICES","snoozeScope":"SELF_DEVICES","allowRemoteDismiss":false,"allowRemoteSnooze":false,"baseRevision":"0"}`
	alarmPatch := alarmEdit("X", daily, "1")
	groupAlarmCreate := groupAlarmIn(g, "X")
	acks := `{"acks":[]}`

	var cases []matrixCase
	// Anonymous and signed-out callers: 401 wherever a session is needed.
	for _, r := range [][2]string{{"GET", "/devices"}, {"GET", "/groups"}, {"GET", "/groups/{g}"}, {"GET", "/alarms/{ga}"}, {"GET", "/alarms"},
		{"GET", "/today"}, {"GET", "/sync"}, {"GET", "/sync/snapshot"}, {"GET", "/events"}, {"GET", "/history/me"}, {"GET", "/account/data"},
		{"GET", "/account/profile"}, {"POST", "/groups"}, {"POST", "/alarms"}, {"POST", "/occurrences/{occ}/actions"}, {"POST", "/sync/acks"},
		{"POST", "/invites/accept"}, {"PATCH", "/account/preferences"}, {"POST", "/account/deletion"}, {"PUT", "/alarms/{ga}/participation"},
		{"POST", "/sessions/revoke"}, {"GET", "/alarms/{ga}/devices"}, {"GET", "/groups/{g}/invites"}, {"GET", "/account/export/{export}/status"},
		{"GET", "/groups/{g}/succession-preview"}, {"GET", "/plan"}, {"GET", "/ring-plan"}, {"POST", "/devices/{ownDevice}/resync"},
		{"PUT", "/devices/{ownDevice}/ringer"}, {"DELETE", "/groups/{g}"}} {
		cases = append(cases, matrixCase{"anon", r[0], r[1], "{}", 401, ""}, matrixCase{"revoked", r[0], r[1], "{}", 401, ""})
	}
	// An outsider: others' groups, alarms and devices are not found (404), whatever is asked.
	for _, r := range [][2]string{{"GET", "/groups/{g}"}, {"PATCH", "/groups/{g}"}, {"POST", "/groups/{g}/invites"}, {"GET", "/alarms/{ga}"},
		{"PATCH", "/alarms/{ga}"}, {"DELETE", "/alarms/{ga}?baseRevision=1"}, {"PUT", "/alarms/{ga}/participation"},
		{"POST", "/alarms/{ga}/consents/revoke"}, {"GET", "/alarms/{ga}/plan"}, {"GET", "/groups/{g}/occurrences"},
		{"PUT", "/groups/{g}/members/me/sharing"}, {"DELETE", "/groups/{g}/members/me"}, {"PATCH", "/groups/{g}/members/{mem}"},
		{"PATCH", "/groups/{g}/members/me"}, {"GET", "/alarms/{pa}"}, {"PATCH", "/devices/{ownDevice}"}, {"DELETE", "/devices/{ownDevice}"},
		{"PUT", "/devices/{ownDevice}/alarm-bindings/{ga}"}, {"POST", "/occurrences/{occ}/actions"}, {"DELETE", "/invites/{invite}"},
		{"GET", "/alarms/{ga}/devices"}, {"GET", "/groups/{g}/invites"}, {"DELETE", "/groups/{g}/members/me?archive=true"},
		{"GET", "/groups/{g}/succession-preview"}, {"POST", "/devices/{ownDevice}/resync"}, {"PUT", "/devices/{web}/ringer"},
		{"DELETE", "/groups/{g}"}} {
		m, path := r[0], r[1]
		body := ""
		switch {
		case strings.HasSuffix(path, "/participation"):
			body = participation
		case strings.HasSuffix(path, "/actions"):
			body = "action:" + self
		case strings.HasSuffix(path, "/consents/revoke"):
			body = `{"type":"BOTH"}`
		case strings.HasSuffix(path, "/sharing"):
			body = `{"shareResponse":true,"baseShareRevision":"0"}`
		case strings.Contains(path, "/members/me") && m == "PATCH":
			body = `{"successorConsent":true}`
		case strings.Contains(path, "/members/"):
			body = `{"role":"ADMIN"}`
		case strings.HasSuffix(path, "/invites"):
			body = "{}"
		case m == "PATCH" && strings.HasPrefix(path, "/groups/"):
			body = `{"name":"Hijack","baseRevision":"1"}`
		case m == "PATCH" && strings.HasPrefix(path, "/alarms/"):
			body = alarmPatch
		case strings.Contains(path, "alarm-bindings"):
			body = `{"enabled":true,"baseRevision":"0"}`
		case m == "PATCH" && strings.HasPrefix(path, "/devices/"):
			body = `{"pushToken":"stolen-token-0123456789"}`
		case strings.HasSuffix(path, "/ringer"):
			body = `{"enabled":false}`
		}
		cases = append(cases, matrixCase{"outsider", m, path, body, 404, ""})
	}
	// A Member reads, is refused management (403), and does not find others' personal alarms and devices (404).
	cases = append(cases,
		matrixCase{"member", "GET", "/groups/{g}", "", 200, ""},
		matrixCase{"member", "GET", "/alarms/{ga}", "", 200, ""},
		matrixCase{"member", "GET", "/groups/{g}/occurrences", "", 200, ""},
		matrixCase{"member", "PATCH", "/groups/{g}", `{"name":"Mine","baseRevision":"2"}`, 403, "ROLE_REQUIRED"},
		matrixCase{"member", "POST", "/groups/{g}/invites", "{}", 403, "ROLE_REQUIRED"},
		matrixCase{"member", "DELETE", "/invites/{invite}", "", 403, "ROLE_REQUIRED"},
		matrixCase{"member", "PATCH", "/groups/{g}/members/{adm}", `{"role":"MEMBER"}`, 403, "OWNER_REQUIRED"},
		matrixCase{"member", "PATCH", "/alarms/{ga}", alarmPatch, 403, "ROLE_REQUIRED"},
		matrixCase{"member", "DELETE", "/alarms/{ga}?baseRevision=1", "", 403, "ROLE_REQUIRED"},
		matrixCase{"member", "POST", "/alarms", groupAlarmCreate, 403, "ROLE_REQUIRED"},
		matrixCase{"member", "GET", "/alarms/{pa}", "", 404, ""},
		matrixCase{"member", "PUT", "/devices/{ownDevice}/alarm-bindings/{ga}", `{"enabled":true,"baseRevision":"0"}`, 404, ""},
		matrixCase{"member", "POST", "/occurrences/{occ}/actions", "action:" + self, 200, ""},
		matrixCase{"member", "POST", "/sync/acks", acks, 200, ""},
		matrixCase{"member", "GET", "/alarms/{ga}/devices", "", 200, ""},
		matrixCase{"member", "GET", "/alarms/{pa}/devices", "", 404, ""},
		matrixCase{"member", "GET", "/groups/{g}/invites", "", 403, "ROLE_REQUIRED"},
		matrixCase{"member", "GET", "/groups/{g}/succession-preview", "", 403, "OWNER_REQUIRED"},
		matrixCase{"member", "DELETE", "/groups/{g}/members/me?archive=true", "", 403, "OWNER_REQUIRED"},
		matrixCase{"member", "DELETE", "/groups/{g}/members/me?successorUserId={adm}", "", 403, "OWNER_REQUIRED"},
		matrixCase{"member", "DELETE", "/groups/{g}", "", 403, "OWNER_REQUIRED"},
		matrixCase{"member", "GET", "/plan", "", 200, ""},
		matrixCase{"member", "GET", "/ring-plan", "", 200, ""},
		matrixCase{"member", "POST", "/devices/{ownDevice}/resync", "{}", 404, ""},
		matrixCase{"member", "POST", "/devices/{memDevice}/resync", "{}", 204, ""},
		// The app may release the member's own browser, never arm it; a phone has no ringer.
		matrixCase{"member", "PUT", "/devices/{web}/ringer", `{"enabled":false}`, 200, ""},
		matrixCase{"member", "PUT", "/devices/{web}/ringer", `{"enabled":true}`, 403, "RINGER_SELF_ONLY"},
		matrixCase{"member", "PUT", "/devices/{memDevice}/ringer", `{"enabled":false}`, 422, "RINGER_WEB_ONLY"},
	)
	// An Admin manages the group and its alarms, never roles or ownership.
	cases = append(cases,
		matrixCase{"admin", "POST", "/groups/{g}/invites", "{}", 201, ""},
		matrixCase{"admin", "PATCH", "/groups/{g}/members/{mem}", `{"role":"ADMIN"}`, 403, "OWNER_REQUIRED"},
		matrixCase{"admin", "PATCH", "/groups/{g}/members/{own}", `{"role":"MEMBER"}`, 403, "OWNER_REQUIRED"},
		matrixCase{"admin", "PATCH", "/alarms/{ga}", alarmPatch, 200, ""},
		matrixCase{"admin", "GET", "/alarms/{pa}", "", 404, ""},
		matrixCase{"admin", "GET", "/groups/{g}/invites", "", 200, ""},
		matrixCase{"admin", "GET", "/groups/{g}/succession-preview", "", 403, "OWNER_REQUIRED"},
		matrixCase{"admin", "DELETE", "/groups/{g}", "", 403, "OWNER_REQUIRED"},
	)
	// The Owner; not alone (no deleting) and someone can take over (no archiving).
	cases = append(cases,
		matrixCase{"owner", "PATCH", "/groups/{g}/members/{mem}", `{"role":"MEMBER"}`, 200, ""},
		matrixCase{"owner", "GET", "/alarms/{pa}", "", 200, ""},
		matrixCase{"owner", "GET", "/groups/{g}/succession-preview", "", 200, ""},
		matrixCase{"owner", "PATCH", "/groups/{g}/members/{own}", `{"role":"MEMBER"}`, 422, "CANNOT_CHANGE_OWN_ROLE"},
		matrixCase{"owner", "DELETE", "/groups/{g}", "", 422, "GROUP_NOT_EMPTY"},
		matrixCase{"owner", "DELETE", "/groups/{g}/members/me?archive=true", "", 422, "ARCHIVE_NOT_ALLOWED"},
	)
	// A browser: management with CSRF, the SELF action on its own occurrence (the member dismissed it from the phone, so an
	// idempotent 200), never GROUP control or execution ACKs; the ring plan only while it rings, which it turns on itself.
	cases = append(cases,
		matrixCase{"web", "GET", "/groups/{g}", "", 200, ""},
		matrixCase{"web", "POST", "/occurrences/{occ}/actions", "action:" + self, 200, ""},
		matrixCase{"web", "POST", "/occurrences/{occ}/actions", "action:" + cg, 403, "WEB_ACTION_NOT_SUPPORTED"},
		matrixCase{"web", "GET", "/ring-plan", "", 403, "RINGER_NOT_ENABLED"},
		matrixCase{"web", "PUT", "/devices/{web}/ringer", `{"enabled":true}`, 200, ""},
		matrixCase{"web", "GET", "/ring-plan", "", 200, ""},
		matrixCase{"web", "POST", "/sync/acks", acks, 403, "WEB_ACTION_NOT_SUPPORTED"},
		matrixCase{"web", "PATCH", "/devices/{web}", `{"alarmEnabled":true}`, 422, "WEB_CANNOT_RECEIVE_ALARMS"},
		matrixCase{"web", "PUT", "/devices/{web}/alarm-bindings/{ga}", `{"enabled":true,"baseRevision":"0"}`, 422, "WEB_CANNOT_RECEIVE_ALARMS"},
		matrixCase{"web", "PUT", "/groups/{g}/members/me/sharing", `{"shareResponse":true,"baseShareRevision":"0"}`, 200, ""},
		matrixCase{"web", "GET", "/alarms/{ga}/devices", "", 200, ""},
		matrixCase{"web", "GET", "/plan", "", 200, ""},
		matrixCase{"web", "POST", "/devices/{web}/resync", "{}", 422, "WEB_CANNOT_RECEIVE_ALARMS"},
		matrixCase{"web", "POST", "/devices/{memDevice}/resync", "{}", 204, ""},
	)
	s.Switch()
	personalRow := `SELECT title || ' ' || revision FROM alarms WHERE id = $1::uuid`
	s.state("own's personal alarm before", personalRow, "Mine 1", pa)
	actors := map[string]person{"revoked": rev, "outsider": out, "member": mem, "admin": adm, "owner": own}
	for i, c := range cases {
		path := ids.Replace(c.path)
		body := c.body
		if strings.HasPrefix(body, "action:") {
			body = act(strings.TrimPrefix(body, "action:"))
		}
		var headers [][2]string
		switch c.who {
		case "anon":
		case "web":
			if c.method == "GET" {
				headers = w.noKey()
			} else {
				headers = w.unsafe(fmt.Sprintf("am-case-%04d", i))
			}
		default:
			headers = [][2]string{actors[c.who].auth}
			if c.method != "GET" {
				headers = append(headers, key(fmt.Sprintf("am-case-%04d", i)))
			}
		}
		if c.method == "GET" {
			body = ""
		}
		label := fmt.Sprintf("%03d %s %s %s", i, c.who, c.method, c.path)
		r := Req{Method: c.method, Path: path, Body: body, Headers: headers}
		if c.code != "" {
			s.Refuse(label, c.want, c.code, r)
		} else {
			s.Do(label, c.want, r)
		}
	}
	s.assert("the matrix's rows", fmt.Sprint(len(cases)), "143")
	s.state("own's personal alarm after", personalRow, "Mine 1", pa)
}

// fanoutTwentyScenario (DeliveryWorkerTest.twentyMembersFiveDevicesEachGetOwnBoundedMessage): a group of twenty, each with
// five alarm devices (PAID), takes part in an alarm with the longest title; the Owner edits its schedule. Every device but
// the editing one gets its own ALARM_UPSERT (99), each within the FCM budget and naming no other member. The messages go
// out in the order of the members' random IDs, so they are recorded relabelled (m<i>, m<i>/<k>) and sorted
// (DrainSorted); the outbox rows hold no order of their own once counted without their serial IDs.
func fanoutTwentyScenario(s *S) {
	s.Count("delivery_outbox", map[string]string{"id": ""})
	names := map[string]string{}
	members := make([]person, 20)
	for i := range members {
		// Six sign-ins each from an address of their own (30 per address in 10 minutes).
		s.ForwardedFor(fmt.Sprintf("198.51.100.%d", 10+i))
		subject := fmt.Sprintf("m%d", i)
		members[i] = signUp(s, subject, fmt.Sprintf("M%d", i))
		names[members[i].id] = subject
		names[members[i].device] = subject + "/1"
	}
	s.Exec(`UPDATE users SET plan = 'PAID'`)
	own := members[0]
	g := s.Do("m0 creates the group", 201, post("/groups", `{"name":"Twenty","color":1}`, own.auth, key("f20-key-0001"))).Field("groupId")
	names[g] = "group"
	tok := s.Do("m0 invites nineteen", 201, post("/groups/"+g+"/invites", `{"maxUses":20}`, own.auth, key("f20-key-0002"))).Field("token")
	for i, m := range members[1:] {
		s.ForwardedFor(fmt.Sprintf("198.51.100.%d", 11+i))
		s.Do(fmt.Sprintf("m%d joins", i+1), 200, post("/invites/accept", tokenBody(tok), m.auth, key(fmt.Sprintf("f20-key-1%03d", i))))
	}
	for i, m := range members {
		s.ForwardedFor(fmt.Sprintf("198.51.100.%d", 10+i))
		for d := 2; d <= 5; d++ {
			subject := fmt.Sprintf("m%d", i)
			r := s.Do(fmt.Sprintf("%s signs in on device %d", subject, d), 201, post("/devices", deviceBody("dev:"+subject,
				fmt.Sprintf("inst-%s-%02d", subject, d), "ANDROID", fmt.Sprintf(`,"alarmEnabled":true,"pushToken":"push-token-%s-%06d"`, subject, d))))
			names[r.Field("device.deviceId")] = fmt.Sprintf("%s/%d", subject, d)
		}
		_ = m
	}
	s.ForwardedFor("")
	title := strings.Repeat("⏰", 80)
	a := s.Do("m0 creates the alarm", 201, post("/alarms", groupAlarmIn(g, title), own.auth, key("f20-key-0003"))).Field("definition.alarmId")
	names[a] = "alarm"
	for i, m := range members {
		optIn(s, fmt.Sprintf("m%d takes part", i), m, a, false, fmt.Sprintf("f20-key-2%03d", i))
	}
	s.Exec(`UPDATE delivery_outbox SET status = 'sent' WHERE status = 'pending'`)
	s.Switch()
	s.Advance(time.Second)
	s.Do("m0 moves the alarm to 07:35", 200, patch("/alarms/"+a, alarmEdit(title, rule("07:35", 127, "Asia/Seoul", "2026-12-22", ""), "1"),
		own.auth, key("f20-key-0004")))
	sent := s.DrainSorted("the worker sends the edit", names)
	ids := make([]string, len(members))
	for i, m := range members {
		ids[i] = m.id
	}
	upserts, fits, own2 := 0, true, true
	targets := map[string]int{}
	for _, raw := range sent {
		var p struct {
			Data map[string]string `json:"data"`
		}
		if err := json.Unmarshal([]byte(raw), &p); err != nil {
			s.t.Fatal(err)
		}
		if p.Data["type"] != "ALARM_UPSERT" {
			continue
		}
		upserts++
		fits = fits && domain.FitsFCM(p.Data)
		targets[p.Data["targetUserId"]]++
		all := ""
		for _, v := range p.Data {
			all += v + " "
		}
		for _, id := range ids {
			if id != p.Data["targetUserId"] && strings.Contains(all, id) {
				own2 = false
			}
		}
	}
	s.invariant("ALARM_UPSERT messages: twenty members × five devices, but the editing one", fmt.Sprint(upserts), "99")
	s.invariant("each within the FCM budget", fmt.Sprint(fits), "true")
	s.invariant("no other member's ID in a message", fmt.Sprint(own2), "true")
	s.invariant("members reached, the editor on four devices", fmt.Sprintf("%d %d", len(targets), targets[own.id]), "20 4")
}
