//go:build parity

package parity

import (
	"fmt"
	"strconv"
	"strings"
	"time"
)

// G6 part 1 (docs/server-go-plan.md 5): QR sign-in of a PC and of a browser (service/Pairings.kt, Routes.kt
// pairingRoutes). The pairing codes are random there (a SecureRandom made when PairingsKt loads) and here (crypto/rand):
// every pairing a scenario makes is preceded by its draws (S.PairingDraws), so both make the same code and choices. The
// expected statuses and codes are the Kotlin server's, by hand; the comparison checks the rest.
var g6Part1 = []scenario{
	{name: "pairing-desktop", cross: true, run: pairingDesktopScenario},
	{name: "pairing-rejections", cross: true, run: pairingRejectionsScenario},
	{name: "pairing-web", cross: true, run: pairingWebScenario},
	{name: "pairing-approval-checks", cross: true, run: pairingApprovalChecksScenario},
	// The waits and the limits live in one process: a switch would only restart them.
	{name: "pairing-polls", run: pairingPollsScenario},
	{name: "pairing-limits", run: pairingLimitsScenario},
}

// pcBody is a PC's POST /pairings body.
func pcBody(installation, extra string) string {
	return fmt.Sprintf(`{"installationId":%q,"platform":"DESKTOP","planAlgorithmVersion":1,"schemaVersion":1%s}`, installation, extra)
}

// pairing is what the requester keeps of a new pairing.
type pairing struct{ id, qr, secret, code string }

func (p pairing) auth() [2]string { return H("Authorization", "Pairing "+p.secret) }
func (p pairing) path() string    { return "/pairings/" + p.id }

// pairingDraws is the script of pairing n: its code 11+n, then two other codes, then the shuffle's two draws
// (Collections.shuffle: nextInt(3) = 1, nextInt(2) = 0), so the choices are [code+2, code, code+1].
func pairingDraws(n int) (draws []int32, code string, choices []string) {
	c := int32(11 + n%80)
	two := func(v int32) string { return strconv.Itoa(int(v)) }
	return []int32{c, c + 1, c + 2, 1, 0}, two(c), []string{two(c + 2), two(c), two(c + 1)}
}

// newPairing scripts pairing n's draws and makes it (POST /pairings, or /pairings/web when web): the code must be the
// script's.
func newPairing(s *S, label string, n int, web bool, body string, headers ...[2]string) pairing {
	s.t.Helper()
	draws, code, _ := pairingDraws(n)
	s.PairingDraws(draws...)
	path := "/pairings"
	if web {
		path = "/pairings/web"
	}
	r := s.Do(label, 201, post(path, body, headers...))
	p := pairing{id: r.Field("pairingId"), qr: r.Field("qrToken"), secret: r.Field("pollSecret"), code: r.Field("code")}
	if p.code != code || len(p.qr) != 43 || len(p.secret) != 43 {
		s.t.Errorf("%s/%s %s: code %q (want %s), token lengths %d %d", s.mode, s.current().name, label, p.code, code, len(p.qr), len(p.secret))
	}
	return p
}

func qrBody(qr string) string { return fmt.Sprintf(`{"qrToken":%q}`, qr) }

func approveBody(qr, code string, alarm bool) string {
	return fmt.Sprintf(`{"qrToken":%q,"code":%q,"alarmEnabled":%t}`, qr, code, alarm)
}

// statusOf is the state a GET /pairings/{id} answer holds.
func statusOf(r Resp) string { return r.Field("status") }

func (s *S) wantField(label string, r Resp, field, want string) {
	s.t.Helper()
	if got := r.Field(field); got != want {
		s.t.Errorf("%s/%s %s: %s %q, want %q: %s", s.mode, s.current().name, label, field, got, want, r.Body)
	}
}

func (s *S) wantStored(label, query, want string, args ...any) {
	s.t.Helper()
	if got := s.Stored(query, args...); got != want {
		s.t.Errorf("%s/%s %s: %s = %q, want %q", s.mode, s.current().name, label, query, got, want)
	}
}

// pcAddress is the X-Forwarded-For of every request that sends none (S.ForwardedFor): the rows keep the client's address
// and network references, which without the header differ by design (README known difference 2).
const pcAddress = "192.0.2.1"

// otherSecret is a poll secret of the right shape that no pairing has.
const otherSecret = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"

// pairingDesktopScenario: a PC's pairing from creation to its session, every refusal on the way, and the completion on
// the other implementation (cross).
func pairingDesktopScenario(s *S) {
	s.ForwardedFor(pcAddress)
	alice := signUp(s, "alice", "Alice")
	bob := signUp(s, "bob", "Bob")
	browser, _ := signInWeb(s, "alice's browser", "dev:alice", "", 201)

	// The device fields get a device sign-in's checks before anyone scans (Pairings.kt create).
	s.Refuse("create for a phone", 400, "PAIRING_PLATFORM_UNSUPPORTED", post("/pairings",
		`{"installationId":"desktop-alice-0001","platform":"ANDROID","planAlgorithmVersion":1,"schemaVersion":1}`))
	s.Refuse("create with a bad installation", 400, "INVALID_INSTALLATION_ID", post("/pairings", pcBody("short", "")))
	s.Refuse("create with a newer plan algorithm", 422, "PLAN_ALGORITHM_UNSUPPORTED", post("/pairings",
		`{"installationId":"desktop-alice-0001","planAlgorithmVersion":2,"schemaVersion":1}`))
	s.Refuse("create with an unknown member", 400, "INVALID_REQUEST", post("/pairings", pcBody("desktop-alice-0001", `,"idToken":"dev:alice"`)))
	s.Refuse("create with too many capabilities", 400, "INVALID_REQUEST", post("/pairings",
		pcBody("desktop-alice-0001", `,"capabilities":[`+strings.TrimSuffix(strings.Repeat(`"c",`, 33), ",")+`]`)))
	// The platform defaults to DESKTOP; a long version is kept cut, the name as given.
	p := newPairing(s, "create", 1, false, `{"installationId":"desktop-alice-0001","planAlgorithmVersion":1,"schemaVersion":1,`+
		`"capabilities":["ring","tray"],"displayName":"Alice's PC","osVersion":"Ubuntu 24.04","appVersion":"`+strings.Repeat("9", 70)+`"}`)
	_, _, choices := pairingDraws(1)
	// By hand (Collections.shuffle over [12 13 14]: swap(2, nextInt(3) = 1), then swap(1, nextInt(2) = 0)).
	if got := []string{"14", "12", "13"}; strings.Join(choices, ",") != strings.Join(got, ",") {
		s.t.Fatalf("pairingDraws(1) choices %v, want %v", choices, got)
	}

	// The PC polls with its secret.
	s.wantField("status", s.Do("status", 200, get(p.path()+"?wait=0", p.auth())), "status", "PENDING")
	s.Refuse("status without the secret", 401, "PAIRING_UNAUTHORIZED", get(p.path()+"?wait=0"))
	s.Refuse("status with another secret", 401, "PAIRING_UNAUTHORIZED", get(p.path()+"?wait=0", H("Authorization", "Pairing "+otherSecret)))
	s.Refuse("status with a short secret", 401, "PAIRING_UNAUTHORIZED", get(p.path()+"?wait=0", H("Authorization", "Pairing  abc ")))
	s.Refuse("status with a bearer", 401, "PAIRING_UNAUTHORIZED", get(p.path()+"?wait=0", alice.auth))
	s.Refuse("status of an unknown pairing", 404, "PAIRING_NOT_FOUND", get("/pairings/"+otherUser+"?wait=0", p.auth()))
	s.Refuse("status with a bad id", 404, "NOT_FOUND", get("/pairings/nope?wait=0", p.auth()))
	s.Refuse("status with a long wait", 400, "INVALID_WAIT", get(p.path()+"?wait=26", p.auth()))
	s.Refuse("status with a negative wait", 400, "INVALID_WAIT", get(p.path()+"?wait=-1", p.auth()))
	s.Refuse("status with a word for wait", 400, "INVALID_WAIT", get(p.path()+"?wait=soon", p.auth()))
	s.Refuse("status with a lower-case seen", 400, "INVALID_SEEN", get(p.path()+"?seen=pending", p.auth()))
	s.wantField("status with a signed wait", s.Do("status with a signed wait", 200, get(p.path()+"?wait=%2B0&seen=APPROVED", p.auth())),
		"status", "PENDING")

	// The phone previews: who asks, from which network, and the three codes.
	s.Refuse("preview a malformed token", 404, "PAIRING_NOT_FOUND", post("/pairings/preview", qrBody("short"), alice.auth))
	s.Refuse("preview an unknown token", 404, "PAIRING_NOT_FOUND", post("/pairings/preview", qrBody(otherSecret), alice.auth))
	s.Refuse("preview from a browser", 403, "PAIRING_APPROVER_UNSUPPORTED", post("/pairings/preview", qrBody(p.qr), browser.noKey()...))
	s.Refuse("preview without a session", 401, "UNAUTHENTICATED", post("/pairings/preview", qrBody(p.qr)))
	preview := s.Do("alice previews from another network", 200, post("/pairings/preview", qrBody(p.qr), alice.auth, H("X-Forwarded-For", "203.0.113.9")))
	if !strings.Contains(preview.Body, `"codeChoices":["14","12","13"]`) || !strings.Contains(preview.Body, `"sameNetwork":false`) {
		s.t.Errorf("%s/%s preview: %s", s.mode, s.current().name, preview.Body)
	}
	again := s.Do("alice previews again", 200, post("/pairings/preview", qrBody(p.qr), alice.auth))
	if !strings.Contains(again.Body, `"codeChoices":["14","12","13"]`) || !strings.Contains(again.Body, `"sameNetwork":true`) {
		s.t.Errorf("%s/%s preview again: %s", s.mode, s.current().name, again.Body)
	}
	s.Refuse("bob previews alice's scan", 409, "PAIRING_IN_USE", post("/pairings/preview", qrBody(p.qr), bob.auth))
	s.wantField("status after the scan", s.Do("status after the scan", 200, get(p.path()+"?wait=0", p.auth())), "status", "SCANNED")

	// The approval.
	s.Refuse("complete before the approval", 409, "PAIRING_NOT_APPROVED", post(p.path()+"/complete", "", p.auth()))
	s.Refuse("bob approves alice's scan", 409, "PAIRING_IN_USE", post("/pairings/approve", approveBody(p.qr, p.code, true), bob.auth, key("pair-key-0001")))
	s.Refuse("approve without a key", 400, "IDEMPOTENCY_KEY_REQUIRED", post("/pairings/approve", approveBody(p.qr, p.code, true), alice.auth))
	s.Refuse("approve with a missing member", 400, "INVALID_REQUEST", post("/pairings/approve", qrBody(p.qr), alice.auth, key("pair-key-0002")))
	s.wantField("alice approves", s.Do("alice approves", 200, post("/pairings/approve", approveBody(p.qr, p.code, true), alice.auth,
		key("pair-key-0003"))), "status", "APPROVED")
	s.wantField("alice approves again", s.Do("alice approves again", 200, post("/pairings/approve", approveBody(p.qr, "00", false), alice.auth,
		key("pair-key-0004"))), "status", "APPROVED")
	if r := s.Do("the approval replayed", 200, post("/pairings/approve", approveBody(p.qr, p.code, true), alice.auth, key("pair-key-0003"))); r.Header.Get("Idempotency-Replayed") != "true" {
		s.t.Errorf("%s/%s the approval replayed: not a replay", s.mode, s.current().name)
	}

	// The other implementation completes what this one approved.
	s.Switch()
	s.wantField("status after the approval", s.Do("status after the approval", 200, get(p.path()+"?wait=0&seen=SCANNED", p.auth())),
		"status", "APPROVED")
	s.Refuse("complete with another secret", 401, "PAIRING_UNAUTHORIZED", post(p.path()+"/complete", "", H("Authorization", "Pairing "+otherSecret)))
	done := s.Do("the PC completes", 201, post(p.path()+"/complete", "", p.auth()))
	s.wantField("the PC completes", done, "device.platform", "DESKTOP")
	if !strings.Contains(done.Body, `"alarmEnabled":true`) || done.Header.Get("Set-Cookie") != "" {
		s.t.Errorf("%s/%s the PC completes: %s (cookie %q)", s.mode, s.current().name, done.Body, done.Header.Get("Set-Cookie"))
	}
	s.Refuse("complete again", 410, "PAIRING_EXPIRED", post(p.path()+"/complete", "", p.auth()))
	s.Refuse("status after the completion", 410, "PAIRING_EXPIRED", get(p.path()+"?wait=0", p.auth()))
	s.Refuse("cancel after the completion", 410, "PAIRING_EXPIRED", post(p.path()+"/cancel", "", p.auth()))
	s.Refuse("preview after the completion", 410, "PAIRING_EXPIRED", post("/pairings/preview", qrBody(p.qr), alice.auth))
	s.Refuse("approve after the completion", 410, "PAIRING_EXPIRED", post("/pairings/approve", approveBody(p.qr, p.code, true), alice.auth,
		key("pair-key-0005")))
	s.Do("the PC's device list", 200, get("/devices", bearer(done.Field("session.sessionToken"))))
	s.wantStored("the PC's device", `SELECT platform || ' ' || alarm_enabled || ' ' || coalesce(display_name, '-') || ' ' || app_version
		FROM devices WHERE installation_id = 'desktop-alice-0001'`, "DESKTOP true Alice's PC "+strings.Repeat("9", 64))
	s.wantStored("the pairing", `SELECT status || ' ' || alarm_enabled FROM device_pairings`, "CONSUMED true")
}

// pairingRejectionsScenario: a wrong code ends the pairing (committed, replayed), the PC cancels a pending one, the phone
// rejects a scanned one; nobody else may.
func pairingRejectionsScenario(s *S) {
	s.ForwardedFor(pcAddress)
	alice := signUp(s, "alice", "Alice")
	bob := signUp(s, "bob", "Bob")
	browser, _ := signInWeb(s, "alice's browser", "dev:alice", "", 201)

	p := newPairing(s, "create", 1, false, pcBody("desktop-alice-0001", ""))
	s.Refuse("approve before the scan", 409, "PAIRING_NOT_SCANNED", post("/pairings/approve", approveBody(p.qr, p.code, true), alice.auth, key("pair-key-0001")))
	s.Do("alice previews", 200, post("/pairings/preview", qrBody(p.qr), alice.auth))
	wrong := s.Refuse("alice picks another code", 422, "PAIRING_CODE_MISMATCH", post("/pairings/approve", approveBody(p.qr, "14", true),
		alice.auth, key("pair-key-0002")))
	replay := s.Refuse("the wrong code replayed", 422, "PAIRING_CODE_MISMATCH", post("/pairings/approve", approveBody(p.qr, "14", true),
		alice.auth, key("pair-key-0002")))
	if replay.Header.Get("Idempotency-Replayed") != "true" || replay.Body != wrong.Body {
		s.t.Errorf("%s/%s the wrong code replayed: %s", s.mode, s.current().name, replay.Body)
	}
	s.Switch()
	s.wantField("status after the wrong code", s.Do("status after the wrong code", 200, get(p.path()+"?wait=0", p.auth())), "status", "REJECTED")
	s.Refuse("approve after the wrong code", 410, "PAIRING_EXPIRED", post("/pairings/approve", approveBody(p.qr, p.code, true), alice.auth,
		key("pair-key-0003")))
	s.Refuse("complete after the wrong code", 410, "PAIRING_EXPIRED", post(p.path()+"/complete", "", p.auth()))
	s.Do("cancel after the wrong code", 204, post(p.path()+"/cancel", "", p.auth()))
	s.Do("alice rejects after the wrong code", 204, post(p.path()+"/cancel", "", alice.auth, key("pair-key-0004")))

	// The PC cancels a pending pairing.
	p2 := newPairing(s, "create a second", 2, false, pcBody("desktop-alice-0001", ""))
	s.Refuse("cancel with another secret", 401, "PAIRING_UNAUTHORIZED", post(p2.path()+"/cancel", "", H("Authorization", "Pairing "+otherSecret)))
	s.Refuse("cancel without a secret or a session", 401, "UNAUTHENTICATED", post(p2.path()+"/cancel", ""))
	s.Refuse("bob rejects a pairing nobody scanned", 404, "PAIRING_NOT_FOUND", post(p2.path()+"/cancel", "", bob.auth, key("pair-key-0005")))
	s.Do("the PC cancels", 204, post(p2.path()+"/cancel", `{"ignored":true}`, p2.auth()))
	s.wantField("status after the cancel", s.Do("status after the cancel", 200, get(p2.path()+"?wait=0", p2.auth())), "status", "REJECTED")
	s.Refuse("preview after the cancel", 410, "PAIRING_EXPIRED", post("/pairings/preview", qrBody(p2.qr), alice.auth))

	// The phone that scanned rejects.
	p3 := newPairing(s, "create a third", 3, false, pcBody("desktop-alice-0001", ""))
	s.Do("alice previews the third", 200, post("/pairings/preview", qrBody(p3.qr), alice.auth))
	s.Refuse("bob rejects alice's scan", 404, "PAIRING_NOT_FOUND", post(p3.path()+"/cancel", "", bob.auth, key("pair-key-0006")))
	s.Refuse("a browser rejects", 403, "PAIRING_APPROVER_UNSUPPORTED", post(p3.path()+"/cancel", "", browser.unsafe("pair-key-0007")...))
	s.Refuse("reject an unknown pairing", 404, "PAIRING_NOT_FOUND", post("/pairings/"+otherUser+"/cancel", "", alice.auth, key("pair-key-0008")))
	s.Refuse("reject without a key", 400, "IDEMPOTENCY_KEY_REQUIRED", post(p3.path()+"/cancel", "", alice.auth))
	s.Do("alice rejects", 204, post(p3.path()+"/cancel", `{"body":"not read"}`, alice.auth, key("pair-key-0009")))
	if r := s.Do("the rejection replayed", 204, post(p3.path()+"/cancel", "", alice.auth, key("pair-key-0009"))); r.Header.Get("Idempotency-Replayed") != "true" {
		s.t.Errorf("%s/%s the rejection replayed: not a replay", s.mode, s.current().name)
	}
	s.wantField("status after the rejection", s.Do("status after the rejection", 200, get(p3.path()+"?wait=0", p3.auth())), "status", "REJECTED")
	s.wantStored("the pairings", `SELECT string_agg(status || ' ' || closed_reason, ', ' ORDER BY closed_reason) FROM device_pairings`,
		"REJECTED BY_APPROVER, REJECTED BY_REQUESTER, REJECTED CODE_MISMATCH")
}

// pairingWebScenario: a browser's pairing (web-qr): an allowed Origin to start and to complete, the browser's name, never
// alarms, and the session cookie at the end.
func pairingWebScenario(s *S) {
	s.ForwardedFor(pcAddress)
	alice := signUp(s, "alice", "Alice")
	s.Refuse("a browser's pairing without an Origin", 403, "ORIGIN_REQUIRED", post("/pairings/web", ""))
	s.Refuse("a browser's pairing from another Origin", 403, "ORIGIN_DENIED", post("/pairings/web", "", H("Origin", "https://evil.example")))
	s.Refuse("a browser's pairing with an unknown member", 400, "INVALID_REQUEST", post("/pairings/web", `{"name":"Edge"}`, H("Origin", origin)))
	blank := newPairing(s, "a browser's pairing without a body", 1, true, "", H("Origin", origin))
	unnamed := newPairing(s, "a browser's pairing with a blank name", 2, true, `{"deviceName":"   "}`, H("Origin", origin))
	p := newPairing(s, "a browser's pairing", 3, true, `{"deviceName":"Edge (Windows)"}`, H("Origin", origin))

	preview := s.Do("alice previews the browser", 200, post("/pairings/preview", qrBody(p.qr), alice.auth))
	s.wantField("alice previews the browser", preview, "platform", "WEB")
	s.wantField("alice previews the browser", preview, "displayName", "Edge (Windows)")
	if r := s.Do("alice previews the unnamed browser", 200, post("/pairings/preview", qrBody(unnamed.qr), alice.auth)); strings.Contains(r.Body, "displayName") {
		s.t.Errorf("%s/%s a blank name was kept: %s", s.mode, s.current().name, r.Body)
	}
	// A browser never receives alarms, whatever the switch said.
	s.Do("alice approves the browser with alarms on", 200, post("/pairings/approve", approveBody(p.qr, p.code, true), alice.auth, key("pair-key-0001")))

	s.Switch()
	s.Refuse("complete without an Origin", 403, "ORIGIN_REQUIRED", post(p.path()+"/complete", "", p.auth()))
	s.Refuse("complete from another Origin", 403, "ORIGIN_DENIED", post(p.path()+"/complete", "", p.auth(), H("Origin", "https://evil.example")))
	// The secret before the Origin.
	s.Refuse("complete with another secret and no Origin", 401, "PAIRING_UNAUTHORIZED", post(p.path()+"/complete", "",
		H("Authorization", "Pairing "+otherSecret)))
	s.Refuse("complete the unapproved browser", 409, "PAIRING_NOT_APPROVED", post(unnamed.path()+"/complete", "", unnamed.auth(), H("Origin", origin)))
	done := s.Do("the browser completes", 201, post(p.path()+"/complete", "", p.auth(), H("Origin", origin)))
	jar := done.Cookie(cookieName)
	if jar == "" || done.Field("csrfToken") == "" {
		s.t.Fatalf("%s/%s the browser completes: no session: %s", s.mode, s.current().name, done.Body)
	}
	devices := s.Do("the browser's device list", 200, get("/devices", cookie(jar)))
	if !strings.Contains(devices.Body, `"displayName":"Edge (Windows)"`) {
		s.t.Errorf("%s/%s the browser's device list: %s", s.mode, s.current().name, devices.Body)
	}
	s.wantStored("the browser's row", `SELECT d.platform || ' ' || d.alarm_enabled || ' ' || (d.installation_id = p.installation_id)
		FROM devices d JOIN device_pairings p ON p.device_id = d.id`, "WEB false true")
	s.wantStored("the approval", `SELECT alarm_enabled::text FROM device_pairings WHERE status = 'CONSUMED'`, "false")
	s.Do("the PC cancels the blank one", 204, post(blank.path()+"/cancel", "", blank.auth()))
	s.Do("the PC cancels the unnamed one", 204, post(unnamed.path()+"/cancel", "", unnamed.auth()))
}

// pairingApprovalChecksScenario: the approval's checks against the account (the installation's platform, the plan's
// receiving devices), a completion on a plan filled since, and an approval whose phone signed out.
func pairingApprovalChecksScenario(s *S) {
	s.ForwardedFor(pcAddress)
	alice := signUp(s, "alice", "Alice")

	// The PC claims the phone's installation: refused with alarms off as well.
	pm := newPairing(s, "a PC with the phone's installation", 1, false, pcBody("inst-alice-01", ""))
	s.Do("alice previews it", 200, post("/pairings/preview", qrBody(pm.qr), alice.auth))
	s.Refuse("approve the phone's installation", 409, "PLATFORM_MISMATCH", post("/pairings/approve", approveBody(pm.qr, pm.code, false), alice.auth,
		key("pair-key-0001")))
	s.Do("alice rejects it", 204, post(pm.path()+"/cancel", "", alice.auth, key("pair-key-0002")))

	// FREE receives on three devices: two more phones fill the plan.
	s.Do("a second phone", 201, post("/devices", deviceBody("dev:alice", "inst-alice-02", "ANDROID", `,"alarmEnabled":true`)))
	third := s.Do("a third phone", 201, post("/devices", deviceBody("dev:alice", "inst-alice-03", "ANDROID", `,"alarmEnabled":true`)))
	full := newPairing(s, "a PC on the full plan", 2, false, pcBody("desktop-alice-0002", ""))
	s.Do("alice previews the PC", 200, post("/pairings/preview", qrBody(full.qr), alice.auth))
	s.Refuse("approve alarms on the full plan", 422, "DEVICE_LIMIT_EXCEEDED", post("/pairings/approve", approveBody(full.qr, full.code, true),
		alice.auth, key("pair-key-0003")))
	s.Do("approve without alarms", 200, post("/pairings/approve", approveBody(full.qr, full.code, false), alice.auth, key("pair-key-0004")))
	off := s.Do("the PC completes without alarms", 201, post(full.path()+"/complete", "", full.auth()))
	if !strings.Contains(off.Body, `"alarmEnabled":false`) {
		s.t.Errorf("%s/%s the PC completes without alarms: %s", s.mode, s.current().name, off.Body)
	}

	// Approved with a free slot; the plan fills before the completion, which signs in without alarms.
	s.Do("remove the third phone", 204, del("/devices/"+third.Field("device.deviceId"), alice.auth, key("pair-key-0005")))
	late := newPairing(s, "a PC with a free slot", 3, false, pcBody("desktop-alice-0003", ""))
	s.Do("alice previews the late PC", 200, post("/pairings/preview", qrBody(late.qr), alice.auth))
	s.Do("approve alarms with a free slot", 200, post("/pairings/approve", approveBody(late.qr, late.code, true), alice.auth, key("pair-key-0006")))
	s.Do("a fourth phone takes the slot", 201, post("/devices", deviceBody("dev:alice", "inst-alice-04", "ANDROID", `,"alarmEnabled":true`)))
	s.Switch()
	signedOff := s.Do("the PC completes on the full plan", 201, post(late.path()+"/complete", "", late.auth()))
	if !strings.Contains(signedOff.Body, `"alarmEnabled":false`) {
		s.t.Errorf("%s/%s the PC completes on the full plan: %s", s.mode, s.current().name, signedOff.Body)
	}
	s.wantStored("the late approval", `SELECT alarm_enabled::text FROM device_pairings WHERE installation_id = 'desktop-alice-0003'`, "true")

	// The approval stands only while the approving phone's session does.
	gone := newPairing(s, "a PC whose approver signs out", 4, false, pcBody("desktop-alice-0004", ""))
	s.Do("alice previews the last PC", 200, post("/pairings/preview", qrBody(gone.qr), alice.auth))
	s.Do("approve the last PC", 200, post("/pairings/approve", approveBody(gone.qr, gone.code, false), alice.auth, key("pair-key-0007")))
	s.Do("alice's phone signs out", 204, post("/sessions/revoke", `{"scope":"CURRENT"}`, alice.auth, key("pair-key-0008")))
	s.Refuse("complete after the phone signed out", 410, "PAIRING_EXPIRED", post(gone.path()+"/complete", "", gone.auth()))
	s.wantField("status after the phone signed out", s.Do("status after the phone signed out", 200, get(gone.path()+"?wait=0", gone.auth())),
		"status", "APPROVED")
}

// pairingPollsScenario: the PC's long-poll — answered at once on another state, after its wait without a change, at once
// on a scan or an approval (the wake) — and the end of a pairing at its two minutes, then the reads of one pairing.
func pairingPollsScenario(s *S) {
	s.ForwardedFor(pcAddress)
	alice := signUp(s, "alice", "Alice")
	p := newPairing(s, "create", 1, false, pcBody("desktop-alice-0001", ""))

	start := time.Now()
	s.wantField("seen another state", s.Do("seen another state", 200, get(p.path()+"?wait=25&seen=SCANNED", p.auth())), "status", "PENDING")
	if d := time.Since(start); d > 5*time.Second {
		s.t.Errorf("%s/%s seen another state: answered after %s", s.mode, s.current().name, d)
	}
	start = time.Now()
	s.wantField("a poll without a change", s.Do("a poll without a change", 200, get(p.path()+"?wait=1", p.auth())), "status", "PENDING")
	if d := time.Since(start); d < time.Second || d > 6*time.Second {
		s.t.Errorf("%s/%s a poll without a change: answered after %s", s.mode, s.current().name, d)
	}
	scanned := s.Async("a poll the scan wakes", 200, get(p.path()+"?wait=25", p.auth()))
	time.Sleep(300 * time.Millisecond)
	s.Do("alice previews", 200, post("/pairings/preview", qrBody(p.qr), alice.auth))
	start = time.Now()
	s.wantField("a poll the scan wakes", scanned(), "status", "SCANNED")
	if d := time.Since(start); d > 2*time.Second {
		s.t.Errorf("%s/%s a poll the scan wakes: answered %s after the scan", s.mode, s.current().name, d)
	}
	approved := s.Async("a poll the approval wakes", 200, get(p.path()+"?wait=25&seen=SCANNED", p.auth()))
	time.Sleep(300 * time.Millisecond)
	s.Do("alice approves", 200, post("/pairings/approve", approveBody(p.qr, p.code, false), alice.auth, key("pair-key-0001")))
	start = time.Now()
	s.wantField("a poll the approval wakes", approved(), "status", "APPROVED")
	if d := time.Since(start); d > 2*time.Second {
		s.t.Errorf("%s/%s a poll the approval wakes: answered %s after the approval", s.mode, s.current().name, d)
	}

	// Two minutes: every open pairing has ended.
	p2 := newPairing(s, "create a second", 2, false, pcBody("desktop-alice-0002", ""))
	s.Advance(2 * time.Minute)
	s.Refuse("status at two minutes", 410, "PAIRING_EXPIRED", get(p2.path()+"?wait=0", p2.auth()))
	s.Refuse("preview at two minutes", 410, "PAIRING_EXPIRED", post("/pairings/preview", qrBody(p2.qr), alice.auth))
	s.Refuse("complete the approval at two minutes", 410, "PAIRING_EXPIRED", post(p.path()+"/complete", "", p.auth()))
	s.Do("cancel at two minutes", 204, post(p2.path()+"/cancel", "", p2.auth()))
	s.Do("alice rejects at two minutes", 204, post(p.path()+"/cancel", "", alice.auth, key("pair-key-0002")))
	s.wantStored("the ended pairings", `SELECT string_agg(status, ' ' ORDER BY created_at) FROM device_pairings`, "APPROVED PENDING")

	// One pairing is read at most 120 times in its life (its creation does not count).
	p3 := newPairing(s, "create a third", 3, false, pcBody("desktop-alice-0003", ""))
	for i := 1; i <= 120; i++ {
		s.Do(fmt.Sprintf("read %d", i), 200, get(p3.path()+"?wait=0", p3.auth()))
	}
	s.Refuse("read 121", 429, "RATE_LIMITED", get(p3.path()+"?wait=0", p3.auth()))
	// A refused secret is not a read.
	s.Refuse("read with another secret", 401, "PAIRING_UNAUTHORIZED", get(p3.path()+"?wait=0", H("Authorization", "Pairing "+otherSecret)))
	s.Do("complete is no read", 409, post(p3.path()+"/complete", "", p3.auth()))
}

// pairingLimitsScenario: the per-network limits (three open, ten made per ten minutes), each network its own, and the
// approving account's ten previews per ten minutes.
func pairingLimitsScenario(s *S) {
	s.ForwardedFor(pcAddress)
	alice := signUp(s, "alice", "Alice")
	open := []pairing{
		newPairing(s, "open 1", 1, false, pcBody("desktop-alice-0001", "")),
		newPairing(s, "open 2", 2, true, "", H("Origin", origin)),
		newPairing(s, "open 3", 3, false, pcBody("desktop-alice-0003", "")),
	}
	// Refused after its draws (the count is inside the transaction): those are random, nothing keeps them.
	s.Refuse("open 4", 429, "RATE_LIMITED", post("/pairings", pcBody("desktop-alice-0004", "")))
	other := H("X-Forwarded-For", "198.51.100.4")
	newPairing(s, "open on another network", 4, false, pcBody("desktop-alice-0004", ""), other)
	s.Do("cancel open 1", 204, post(open[0].path()+"/cancel", "", open[0].auth()))
	newPairing(s, "open 4 after a cancel", 5, false, pcBody("desktop-alice-0005", ""))

	// Ten made per ten minutes on one network (refused before the draws), whatever became of them.
	busy := H("X-Forwarded-For", "192.0.2.10")
	for i := 1; i <= 10; i++ {
		p := newPairing(s, fmt.Sprintf("make %d", i), 10+i, false, pcBody("desktop-alice-0010", ""), busy)
		s.Do(fmt.Sprintf("cancel %d", i), 204, post(p.path()+"/cancel", "", p.auth(), busy))
	}
	s.Refuse("make 11", 429, "RATE_LIMITED", post("/pairings", pcBody("desktop-alice-0010", ""), busy))
	s.Refuse("make 11 for a browser", 429, "RATE_LIMITED", post("/pairings/web", "", H("Origin", origin), busy))
	s.Advance(10 * time.Minute)
	p := newPairing(s, "make after ten minutes", 30, false, pcBody("desktop-alice-0010", ""), busy)

	// The approver's ten per ten minutes: previews, approvals and rejections alike.
	for i := 1; i <= 9; i++ {
		s.Do(fmt.Sprintf("alice previews %d", i), 200, post("/pairings/preview", qrBody(p.qr), alice.auth))
	}
	s.Do("alice approves (the tenth)", 200, post("/pairings/approve", approveBody(p.qr, p.code, false), alice.auth, key("pair-key-0001")))
	s.Refuse("alice previews 11", 429, "RATE_LIMITED", post("/pairings/preview", qrBody(p.qr), alice.auth))
	s.Refuse("alice rejects 12", 429, "RATE_LIMITED", post(p.path()+"/cancel", "", alice.auth, key("pair-key-0002")))
}
