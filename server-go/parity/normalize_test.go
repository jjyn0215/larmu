package parity

import (
	"crypto/hmac"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"fmt"
	"strings"
	"testing"
	"time"

	"github.com/google/uuid"

	"larmu.app/server/internal/domain"
)

func hmacHex(key []byte, s string) string {
	m := hmac.New(sha256.New, key)
	m.Write([]byte(s))
	return hex.EncodeToString(m.Sum(nil))
}

func sha(s string) string { h := sha256.Sum256([]byte(s)); return hex.EncodeToString(h[:]) }

func subKey(master []byte, label string) []byte {
	for _, k := range DeriveSubKeys(master) {
		if k.Label == label {
			return k.Key
		}
	}
	panic(label)
}

// run is what a server could leave behind for one scenario, with its own random ids and token.
func run(master []byte, csrfKey []byte) Observation {
	user, dev, sess, req := uuid.NewString(), uuid.NewString(), uuid.NewString(), uuid.NewString()
	tok := "las_" + strings.Repeat("A", 20) + uuid.NewString()[:23]
	audit := subKey(master, "audit-ref")
	install := subKey(master, "install-key")
	return Observation{
		Exchanges: []Exchange{{
			Label: "login", Method: "POST", Path: "/api/v1/devices",
			ReqBody: `{"idToken":"dev:alice","installKey":"key-a"}`, Status: 201,
			RespHeader: [][2]string{{"x-request-id", req}},
			RespBody:   `{"device":{"deviceId":"` + dev + `"},"session":{"userId":"` + user + `","sessionToken":"` + tok + `","csrf":"` + hmacHex(csrfKey, sess) + `"}}`,
		}},
		Tables: map[string][]string{
			// Two rows whose order is the database's: by random id.
			"sessions": {`{"id":"` + sess + `","token_hash":"` + sha(tok) + `"}`, `{"id":"` + uuid.NewString() + `","token_hash":null}`},
			"devices":  {`{"id":"` + dev + `","install_key_hash":"` + hmacHex(install, user+":key-a") + `","cipher":"\\x0011223344"}`},
			"audit_events": {`{"request_id":"` + req + `","actor_ref":"` + hmacHex(audit, user)[:24] + `","client_ref":"` +
				hmacHex(audit, "ip:127.0.0.1")[:24] + `"}`},
		},
		Plaintexts: map[string]*string{"devices.push_token_cipher/" + dev: ptr("push-a")},
	}
}

func ptr(s string) *string { return &s }

func TestRenderNamesRandomValuesAndRecomputesHashes(t *testing.T) {
	master := []byte("0123456789abcdef0123456789abcdef")
	csrf := subKey(master, "csrf")
	a := NewNormalizer(master).Render(run(master, csrf))
	b := NewNormalizer(master).Render(run(master, csrf))
	if d := FirstDifference(a, b); d != "" {
		t.Fatalf("two runs of the same behaviour differ:\n%s\n%s", d, a)
	}
	for _, want := range []string{
		`"sessionToken":"token#1"`, `<hmac:csrf(uuid4#4)>`, `<sha256(token#1)>`, `<hmac:install-key(uuid4#3:key-a)>`,
		`<ref:audit-ref(uuid4#3)>`, `<ref:audit-ref(ip:127.0.0.1)>`, `"cipher":"<bytes:5>"`, `devices.push_token_cipher/uuid4#2 = push-a`,
	} {
		if !strings.Contains(a, want) {
			t.Errorf("render lacks %s:\n%s", want, a)
		}
	}
}

// A receipt of a route that reads no body is over "METHOD path\n" whatever was sent: it is still recomputed, and told
// apart from one over the body sent.
func TestRenderRecomputesBodilessReceiptHashes(t *testing.T) {
	run := func(device, hashed string) Observation {
		path := "/api/v1/devices/" + device + "/resync"
		return Observation{
			Exchanges: []Exchange{{Label: "resync", Method: "POST", Path: path, ReqBody: "{}", Status: 204}},
			Tables:    map[string][]string{"action_receipts": {`{"request_hash":"` + sha("POST "+path+"\n"+hashed) + `"}`}},
		}
	}
	master := []byte("0123456789abcdef0123456789abcdef")
	a := NewNormalizer(master).Render(run("0b8f8b1e-2a1c-4c7e-9a52-3f1d2e4c5b6a", ""))
	b := NewNormalizer(master).Render(run("5d3c2b1a-9e8f-4a7b-8c6d-1e2f3a4b5c6d", ""))
	if d := FirstDifference(a, b); d != "" {
		t.Fatalf("two runs of the same behaviour differ:\n%s\n%s", d, a)
	}
	if !strings.Contains(a, "\"<sha256(POST /api/v1/devices/uuid4#1/resync\n)>\"") {
		t.Fatalf("bodiless receipt hash not recomputed:\n%s", a)
	}
	if c := NewNormalizer(master).Render(run("0b8f8b1e-2a1c-4c7e-9a52-3f1d2e4c5b6a", "{}")); FirstDifference(a, c) == "" {
		t.Fatalf("a hash over the body and one over none render alike:\n%s", c)
	}
}

// A hash made with another key (a key-derivation difference) is not recognised, so it stays raw and the runs differ.
func TestRenderKeepsUnrecognisedHashes(t *testing.T) {
	master := []byte("0123456789abcdef0123456789abcdef")
	a := NewNormalizer(master).Render(run(master, subKey(master, "csrf")))
	b := NewNormalizer(master).Render(run(master, subKey(master, "audit-ref")))
	if FirstDifference(a, b) == "" {
		t.Fatal("a CSRF token made with the wrong subkey was normalised away")
	}
	if strings.Count(b, "<hmac:csrf(") != 0 {
		t.Fatalf("wrong-key CSRF token recognised:\n%s", b)
	}
}

// hashOf is a run whose row holds the SHA-256 of one of two values the client sent: which one must stay visible, even
// when the values themselves have no name (here: hex strings, which are never renamed).
func hashOf(which string) Observation {
	a, b := strings.Repeat("a", 64), strings.Repeat("b", 64)
	return Observation{
		Exchanges: []Exchange{{Label: "send", Method: "POST", Path: "/x", ReqHeaders: [][2]string{{"X-A", a}, {"X-B", b}}, Status: 204}},
		Tables:    map[string][]string{"t": {`{"h":"` + sha(map[string]string{"a": a, "b": b}[which]) + `"}`}},
	}
}

func TestRenderTellsHashesOfUnnamedInputsApart(t *testing.T) {
	master := []byte("0123456789abcdef0123456789abcdef")
	a, b := NewNormalizer(master).Render(hashOf("a")), NewNormalizer(master).Render(hashOf("b"))
	if FirstDifference(a, b) == "" {
		t.Fatalf("the SHA-256 of two different inputs rendered alike:\n%s", a)
	}
	if !strings.Contains(a, "<sha256("+strings.Repeat("a", 64)+")>") || !strings.Contains(b, "<sha256("+strings.Repeat("b", 64)+")>") {
		t.Fatalf("hash inputs not named as they are:\n%s\n%s", a, b)
	}
}

// idField is a run whose row's id field is a random v4 id, or a v5 id recomputable from the run's values, or a v5 id that
// is not: the three must render differently, and the recomputable one by its namespace and name.
func idField(kind string) Observation {
	alarm := uuid.NewString()
	var id string
	switch kind {
	case "v4":
		id = uuid.NewString()
	case "v5":
		id = uuid.NewSHA1(uuid.MustParse(uuid5Namespaces[0].ns), []byte(alarm)).String()
	case "v5-other":
		id = uuid.NewSHA1(uuid.MustParse(uuid5Namespaces[0].ns), []byte("something else")).String()
	}
	return Observation{
		Exchanges: []Exchange{{Label: "create", Method: "POST", Path: "/x", Status: 201, RespBody: `{"alarmId":"` + alarm + `"}`}},
		Tables:    map[string][]string{"t": {`{"id":"` + id + `"}`}},
	}
}

func TestRenderKeepsUUIDVersions(t *testing.T) {
	master := []byte("0123456789abcdef0123456789abcdef")
	v4, v5, other := NewNormalizer(master).Render(idField("v4")), NewNormalizer(master).Render(idField("v5")),
		NewNormalizer(master).Render(idField("v5-other"))
	if FirstDifference(v4, v5) == "" || FirstDifference(v5, other) == "" || FirstDifference(v4, other) == "" {
		t.Fatalf("v4, recomputable v5 and other v5 ids rendered alike:\n%s\n%s\n%s", v4, v5, other)
	}
	if !strings.Contains(v4, `{"id":"uuid4#2"}`) || !strings.Contains(v5, `{"id":"<uuid5:occurrence(uuid4#1)>"}`) {
		t.Fatalf("names:\n%s\n%s", v4, v5)
	}
	// Two runs with different random v4 ids, and two runs of the same recomputable v5 id, still compare equal.
	if FirstDifference(v4, NewNormalizer(master).Render(idField("v4"))) != "" || FirstDifference(v5, NewNormalizer(master).Render(idField("v5"))) != "" {
		t.Fatal("random values left after normalization")
	}
	// A v4-shaped id with another variant, and other versions, are not random ids: kept as they are.
	for _, raw := range []string{"00000000-0000-4000-0000-000000000000", "00000000-0000-1000-8000-000000000000", "00000000-0000-7000-8000-000000000000"} {
		out := NewNormalizer(master).Render(Observation{Tables: map[string][]string{"t": {`{"id":"` + raw + `"}`}}})
		if !strings.Contains(out, raw) {
			t.Errorf("%s renamed:\n%s", raw, out)
		}
	}
}

// An upper-case copy of a named id in a path (Http.kt parseUuid takes either case) is named after it, and so is the hash
// of the request that carries it; one whose lower-case form has no name, or of mixed case, is kept as it is.
func TestRenderNamesUpperCaseCopies(t *testing.T) {
	master := []byte("0123456789abcdef0123456789abcdef")
	obs := func(device string) Observation {
		path := "/api/v1/devices/" + strings.ToUpper(device)
		return Observation{
			Exchanges: []Exchange{
				{Label: "login", Method: "POST", Path: "/api/v1/devices", Status: 201, RespBody: `{"deviceId":"` + device + `"}`},
				{Label: "edit", Method: "PATCH", Path: path, ReqBody: `{}`, Status: 200},
			},
			Tables: map[string][]string{"action_receipts": {`{"request_hash":"` + sha("PATCH "+path+"\n{}") + `"}`}},
		}
	}
	a, b := NewNormalizer(master).Render(obs(uuid.NewString())), NewNormalizer(master).Render(obs(uuid.NewString()))
	if d := FirstDifference(a, b); d != "" {
		t.Fatalf("random values left after normalization:\n%s", d)
	}
	if !strings.Contains(a, "/api/v1/devices/upper(uuid4#1)") || !strings.Contains(a, `<sha256(PATCH /api/v1/devices/upper(uuid4#1)`) {
		t.Fatalf("upper-case copy not named:\n%s", a)
	}
	// The same id sent in lower case is another request: told apart.
	lower := func(device string) Observation {
		o := obs(device)
		o.Exchanges[1].Path = "/api/v1/devices/" + device
		return o
	}
	if FirstDifference(a, NewNormalizer(master).Render(lower(uuid.NewString()))) == "" {
		t.Fatal("upper- and lower-case paths rendered alike")
	}
	for _, raw := range []string{"6F1D2C3B-4A59-4E68-9D7C-0B1A2F3E4D5C", "6f1d2c3b-4A59-4e68-9d7c-0b1a2f3e4d5c"} {
		out := NewNormalizer(master).Render(Observation{Exchanges: []Exchange{{Label: "x", Method: "GET", Path: "/api/v1/devices/" + raw, Status: 404}}})
		if !strings.Contains(out, raw) {
			t.Errorf("%s renamed:\n%s", raw, out)
		}
	}
}

// inviteRun creates two invites and accepts one: the tokens are random, the row keeps the HMAC of each, and which token
// was accepted must stay visible.
func inviteRun(master []byte, accepted int) Observation {
	key := subKey(master, "invite-code")
	tokens := [2]string{randomInviteToken(), randomInviteToken()}
	return Observation{
		Exchanges: []Exchange{
			{Label: "create 1", Method: "POST", Path: "/api/v1/groups/x/invites", Status: 201, RespBody: `{"token":"` + tokens[0] + `"}`},
			{Label: "create 2", Method: "POST", Path: "/api/v1/groups/x/invites", Status: 201, RespBody: `{"token":"` + tokens[1] + `"}`},
			{Label: "accept", Method: "POST", Path: "/api/v1/invites/accept", ReqBody: `{"token":"` + tokens[accepted] + `"}`, Status: 200},
		},
		Tables: map[string][]string{"invites": {`{"code_hmac":"` + hmacHex(key, tokens[0]) + `","n":1}`, `{"code_hmac":"` + hmacHex(key, tokens[1]) + `","n":2}`}},
	}
}

func randomInviteToken() string {
	return strings.NewReplacer("+", "-", "/", "_").Replace(strings.TrimRight(uuidBase64(), "="))
}

func uuidBase64() string {
	id := uuid.New()
	return base64.StdEncoding.EncodeToString(id[:])
}

func TestRenderNamesInviteTokens(t *testing.T) {
	master := []byte("0123456789abcdef0123456789abcdef")
	a, b := NewNormalizer(master).Render(inviteRun(master, 0)), NewNormalizer(master).Render(inviteRun(master, 0))
	if d := FirstDifference(a, b); d != "" {
		t.Fatalf("two runs of the same behaviour differ:\n%s\n%s", d, a)
	}
	for _, want := range []string{`{"token":"invite#1"}`, `{"token":"invite#2"}`, `> {"token":"invite#1"}`,
		`"code_hmac":"<hmac:invite-code(invite#1)>","n":1`, `"code_hmac":"<hmac:invite-code(invite#2)>","n":2`} {
		if !strings.Contains(a, want) {
			t.Errorf("render lacks %s:\n%s", want, a)
		}
	}
	if c := NewNormalizer(master).Render(inviteRun(master, 1)); FirstDifference(a, c) == "" {
		t.Fatal("accepting the other invite was normalised away")
	}
}

// TestRenderNamesUnsealedInviteTokens: a receipt unseal-receipts opened keeps the invite's answer as a JSON string in its
// row (row_to_json escapes it); the token there has the name it has in the answer, and another token stays apart.
func TestRenderNamesUnsealedInviteTokens(t *testing.T) {
	master := []byte("0123456789abcdef0123456789abcdef")
	run := func(receiptOf int) Observation {
		o := inviteRun(master, 0)
		tokens := []string{o.Exchanges[0].RespBody[10:32], o.Exchanges[1].RespBody[10:32]}
		o.Tables["action_receipts"] = []string{`{"response_body":"{\"inviteId\":\"x\",\"token\":\"` + tokens[receiptOf] + `\",\"maxUses\":3}"}`}
		return o
	}
	a, b := NewNormalizer(master).Render(run(1)), NewNormalizer(master).Render(run(1))
	if d := FirstDifference(a, b); d != "" {
		t.Fatalf("two runs of the same behaviour differ:\n%s\n%s", d, a)
	}
	if want := `{"response_body":"{\"inviteId\":\"x\",\"token\":\"invite#2\",\"maxUses\":3}"}`; !strings.Contains(a, want) {
		t.Errorf("render lacks %s:\n%s", want, a)
	}
	if c := NewNormalizer(master).Render(run(0)); FirstDifference(a, c) == "" {
		t.Fatal("the receipt of the other invite was normalised away")
	}
}

// pairingRun makes two pairings, polls one with its secret and approves one by its QR token from another network: the
// tokens are random, the row keeps the QR token's HMAC, the secret's SHA-256 and the network references, and which pairing
// was polled and approved must stay visible.
func pairingRun(master []byte, polled, approved int) Observation {
	pairing, audit := subKey(master, "pairing-token"), subKey(master, "audit-ref")
	token := func() string { return randomInviteToken() + randomInviteToken()[:21] }
	qr, secret := [2]string{token(), token()}, [2]string{token(), token()}
	created := func(i int) Exchange {
		return Exchange{Label: "create", Method: "POST", Path: "/api/v1/pairings", Status: 201,
			RespBody: `{"pairingId":"p` + fmt.Sprint(i) + `","qrToken":"` + qr[i] + `","pollSecret":"` + secret[i] + `","code":"42"}`}
	}
	row := func(i int) string {
		return `{"n":` + fmt.Sprint(i) + `,"qr_token_hash":"` + hmacHex(pairing, qr[i]) + `","poll_secret_hash":"` + sha256Hex(secret[i]) +
			`","requester_net_ref":"` + hmacHex(audit, "net:127.0.0.1")[:24] + `"}`
	}
	return Observation{
		Exchanges: []Exchange{created(0), created(1),
			{Label: "poll", Method: "GET", Path: "/api/v1/pairings/p", ReqHeaders: [][2]string{{"Authorization", "Pairing " + secret[polled]}}, Status: 200},
			{Label: "approve", Method: "POST", Path: "/api/v1/pairings/approve", ReqHeaders: [][2]string{{"X-Forwarded-For", "203.0.113.7"}},
				ReqBody: `{"qrToken":"` + qr[approved] + `","code":"42","alarmEnabled":false}`, Status: 200},
		},
		Tables: map[string][]string{
			"device_pairings": {row(0), row(1)},
			"audit_events":    {`{"result":"` + hmacHex(audit, "net:203.0.113.7")[:24] + `"}`, `{"result":"` + hmacHex(audit, "net:2001:db8:1:2::/64")[:24] + `"}`},
		},
	}
}

func TestRenderNamesPairingSecrets(t *testing.T) {
	master := []byte("0123456789abcdef0123456789abcdef")
	a, b := NewNormalizer(master).Render(pairingRun(master, 0, 1)), NewNormalizer(master).Render(pairingRun(master, 0, 1))
	if d := FirstDifference(a, b); d != "" {
		t.Fatalf("two runs of the same behaviour differ:\n%s\n%s", d, a)
	}
	for _, want := range []string{`"qrToken":"qr#1","pollSecret":"poll#1"`, `"qrToken":"qr#2","pollSecret":"poll#2"`,
		`> Authorization: Pairing poll#1`, `> {"qrToken":"qr#2","code":"42"`, `"qr_token_hash":"<hmac:pairing-token(qr#1)>"`,
		`"poll_secret_hash":"<sha256(poll#2)>"`, `"requester_net_ref":"<ref:audit-ref(net:127.0.0.1)>"`,
		`"result":"<ref:audit-ref(net:203.0.113.7)>"`} {
		if !strings.Contains(a, want) {
			t.Errorf("render lacks %s:\n%s", want, a)
		}
	}
	// A network the run never showed keeps its raw reference.
	if raw := hmacHex(subKey(master, "audit-ref"), "net:2001:db8:1:2::/64")[:24]; !strings.Contains(a, `"result":"`+raw+`"`) {
		t.Errorf("an unseen network was renamed:\n%s", a)
	}
	for _, other := range []Observation{pairingRun(master, 1, 1), pairingRun(master, 0, 0)} {
		if c := NewNormalizer(master).Render(other); FirstDifference(a, c) == "" {
			t.Fatal("polling or approving the other pairing was normalised away")
		}
	}
}

// deletionRun requests two account deletions and reads one's status with its token: the tokens are random, the job row keeps
// the token's SHA-256, and which job was read must stay visible.
func deletionRun(read int) Observation {
	token := func() string { return randomInviteToken() + randomInviteToken()[:10] }
	tokens := [2]string{token(), token()}
	accepted := func(i int) Exchange {
		return Exchange{Label: "delete", Method: "POST", Path: "/api/v1/account/deletion", Status: 202,
			RespBody: `{"jobId":"j` + fmt.Sprint(i) + `","status":"PENDING","statusToken":"` + tokens[i] + `","acceptedAt":"2026-12-01T00:00:00Z"}`}
	}
	row := func(i int) string {
		return `{"n":` + fmt.Sprint(i) + `,"status_token_hash":"` + sha256Hex(tokens[i]) + `"}`
	}
	return Observation{
		Exchanges: []Exchange{accepted(0), accepted(1),
			{Label: "status", Method: "GET", Path: "/api/v1/account/deletion/j", ReqHeaders: [][2]string{{"X-Deletion-Token", tokens[read]}}, Status: 200},
			{Label: "status with another token", Method: "GET", Path: "/api/v1/account/deletion/j", ReqHeaders: [][2]string{{"X-Deletion-Token", "wrong"}},
				Status: 404},
		},
		Tables: map[string][]string{"deletion_jobs": {row(0), row(1)}},
	}
}

func TestRenderNamesDeletionTokens(t *testing.T) {
	master := []byte("0123456789abcdef0123456789abcdef")
	a, b := NewNormalizer(master).Render(deletionRun(1)), NewNormalizer(master).Render(deletionRun(1))
	if d := FirstDifference(a, b); d != "" {
		t.Fatalf("two runs of the same behaviour differ:\n%s\n%s", d, a)
	}
	for _, want := range []string{`"statusToken":"deletion#1"`, `"statusToken":"deletion#2"`, `> X-Deletion-Token: deletion#2`,
		`> X-Deletion-Token: wrong`, `"status_token_hash":"<sha256(deletion#1)>"`, `"status_token_hash":"<sha256(deletion#2)>"`} {
		if !strings.Contains(a, want) {
			t.Errorf("render lacks %s:\n%s", want, a)
		}
	}
	if c := NewNormalizer(master).Render(deletionRun(0)); FirstDifference(a, c) == "" {
		t.Fatal("reading the other job was normalised away")
	}
}

func TestNetworkOf(t *testing.T) {
	for in, want := range map[string]string{"203.0.113.7": "203.0.113.7", "::ffff:203.0.113.7": "203.0.113.7",
		"2001:db8:1:2:3:4:5:6": "20:01:0d:b8:00:01:00:02::/64", "::1": "00:00:00:00:00:00:00:00::/64"} {
		if got, ok := networkOf(in); !ok || got != want {
			t.Errorf("networkOf(%s) = %s %v, want %s", in, got, ok, want)
		}
	}
	for _, in := range []string{"07", "Asia/Seoul", "fe80::1%eth0", ""} {
		if got, ok := networkOf(in); ok {
			t.Errorf("networkOf(%s) = %s", in, got)
		}
	}
}

// occurrenceRun is a run that shows one alarm's two occurrences and a group command's effect on a member, with its own
// random ids; wrong swaps one occurrence ID for that of another version or instant, or the effect's for another type.
func occurrenceRun(t *testing.T, wrong string, reverse bool) Observation {
	t.Helper()
	alarm, user, action := uuid.NewString(), uuid.NewString(), uuid.NewString()
	at1, _ := time.Parse(time.RFC3339, "2026-03-02T22:00:00Z")
	at2 := at1.Add(24 * time.Hour)
	o1, err := domain.OccurrenceID(alarm, 2, at1)
	if err != nil {
		t.Fatal(err)
	}
	o2, _ := domain.OccurrenceID(alarm, 2, at2)
	effect, _ := domain.EffectID(action, user, domain.Snooze)
	switch wrong {
	case "version":
		o2, _ = domain.OccurrenceID(alarm, 3, at2)
	case "instant":
		o2, _ = domain.OccurrenceID(alarm, 2, at2.Add(time.Minute))
	case "type":
		effect, _ = domain.EffectID(action, user, domain.Dismiss)
	}
	rows := []string{`{"occurrence_id":"` + o1 + `","user_id":"` + user + `"}`, `{"occurrence_id":"` + o2 + `","user_id":"` + user + `"}`}
	if reverse {
		rows[0], rows[1] = rows[1], rows[0]
	}
	return Observation{
		Exchanges: []Exchange{
			{Label: "create", Method: "POST", Path: "/api/v1/alarms", Status: 201, RespBody: `{"alarmId":"` + alarm + `","ownerUserId":"` + user + `"}`},
			{Label: "plan", Method: "GET", Path: "/api/v1/alarms/" + alarm + "/plan", Status: 200,
				RespBody: `{"scheduleVersion":"2","occurrences":[{"occurrenceId":"` + o1 + `","plannedAt":"2026-03-02T22:00:00Z"},` +
					`{"occurrenceId":"` + o2 + `","plannedAt":"2026-03-03T22:00:00Z"}]}`},
			{Label: "act", Method: "POST", Path: "/api/v1/occurrences/" + o1 + "/actions", ReqBody: `{"actionId":"` + action + `"}`, Status: 200},
			{Label: "report", Method: "POST", Path: "/api/v1/sync/acks", ReqBody: `{"executions":[{"occurrenceId":"` + strings.ToUpper(o2) + `"}]}`, Status: 200},
		},
		Tables: map[string][]string{"member_states": rows, "remote_effects": {`{"id":"` + effect + `","target_user_id":"` + user + `"}`},
			"action_receipts": {`{"request_hash":"` + sha256Hex("POST /api/v1/occurrences/"+o1+"/actions\n"+`{"actionId":"`+action+`"}`) + `"}`},
			"audit_events":    {`{"target_type":"occurrence","target_ref":"` + auditRef(o2) + `"}`}},
	}
}

// auditRef is an audit reference as the servers write it: the audit key's HMAC, its first 24 hex digits.
func auditRef(s string) string {
	for _, k := range DeriveSubKeys([]byte("0123456789abcdef0123456789abcdef")) {
		if k.Label == "audit-ref" {
			m := hmac.New(sha256.New, k.Key)
			m.Write([]byte(s))
			return hex.EncodeToString(m.Sum(nil))[:24]
		}
	}
	panic("no audit-ref key")
}

func sha256Hex(s string) string {
	sum := sha256.Sum256([]byte(s))
	return hex.EncodeToString(sum[:])
}

// Occurrence and effect IDs (uuid5 over names made of the run's random ids, SPEC.md 3.3) are recomputed: two runs with
// different random ids render alike, rows keyed by them are ordered by their names, and an ID of another version,
// instant or type is not taken for the right one.
func TestRenderRecomputesOccurrenceAndEffectIDs(t *testing.T) {
	master := []byte("0123456789abcdef0123456789abcdef")
	good := NewNormalizer(master).Render(occurrenceRun(t, "", false))
	for _, want := range []string{
		`"occurrenceId":"<uuid5:occurrence(uuid4#1|2|2026-03-02T22:00:00Z)>"`,
		`"occurrenceId":"<uuid5:occurrence(uuid4#1|2|2026-03-03T22:00:00Z)>"`,
		`{"id":"<uuid5:effect(uuid4#3|uuid4#2|SNOOZE)>","target_user_id":"uuid4#2"}`,
		// A receipt's request hash over the action's path: the occurrence ID in its input is named too.
		`{"request_hash":"<sha256(POST /api/v1/occurrences/<uuid5:occurrence(uuid4#1|2|2026-03-02T22:00:00Z)>/actions`,
		// An audit row's reference to an occurrence (only the table shows the ID, so it is taken from the rows).
		`"target_ref":"<ref:audit-ref(<uuid5:occurrence(uuid4#1|2|2026-03-03T22:00:00Z)>)>"`,
		// A client's upper-case copy of one (an execution report the server ignores).
		`{"executions":[{"occurrenceId":"upper(<uuid5:occurrence(uuid4#1|2|2026-03-03T22:00:00Z)>)"}]}`,
	} {
		if !strings.Contains(good, want) {
			t.Fatalf("%s missing:\n%s", want, good)
		}
	}
	for i := range 8 {
		if d := FirstDifference(good, NewNormalizer(master).Render(occurrenceRun(t, "", i%2 == 0))); d != "" {
			t.Fatalf("two runs of the same behaviour differ:\n%s", d)
		}
	}
	for _, wrong := range []string{"version", "instant", "type"} {
		if FirstDifference(good, NewNormalizer(master).Render(occurrenceRun(t, wrong, false))) == "" {
			t.Errorf("an ID of another %s rendered as the right one", wrong)
		}
	}
}
