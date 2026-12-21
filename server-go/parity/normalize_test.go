package parity

import (
	"crypto/hmac"
	"crypto/sha256"
	"encoding/hex"
	"strings"
	"testing"

	"github.com/google/uuid"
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
		`"sessionToken":"token#1"`, `<hmac:csrf(id#4)>`, `<sha256(token#1)>`, `<hmac:install-key(id#3:key-a)>`,
		`<ref:audit-ref(id#3)>`, `<ref:audit-ref(ip:127.0.0.1)>`, `"cipher":"<bytes:5>"`, `devices.push_token_cipher/id#2 = push-a`,
	} {
		if !strings.Contains(a, want) {
			t.Errorf("render lacks %s:\n%s", want, a)
		}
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
