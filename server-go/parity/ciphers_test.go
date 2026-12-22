package parity

import (
	"strings"
	"testing"
)

func cipherTables() map[string][]string {
	return map[string][]string{
		"devices": {`{"id":"d1","push_token_cipher":"\\x00112233","display_name":"sealed:v1:Alice"}`,
			`{"id":"d2","push_token_cipher":null,"display_name":"\\x00ff"}`},
		"sessions": {`{"id":"s1","rotated_grant":"\\x0aff","token_hash":"ab"}`},
		"action_receipts": {`{"user_id":"u1","idem_key":"k1","response_body":"sealed:v1:AAAA"}`,
			`{"user_id":"u1","idem_key":"k2","response_body":"{\"ok\":true}"}`},
		"users": {`{"id":"u1","display_name":"sealed:v1:Alice","email":"\\xdead"}`},
	}
}

func opened(keys ...string) map[string]*string {
	m := map[string]*string{}
	for _, k := range keys {
		m[k] = ptr("plain")
	}
	return m
}

// TestCipherKeysReadOnlyTheListedColumns: review 2026-12-22, a display name "sealed:v1:Alice" was counted as a ciphertext.
func TestCipherKeysReadOnlyTheListedColumns(t *testing.T) {
	all := opened("devices.push_token_cipher/d1", "sessions.rotated_grant/s1", "action_receipts.response_body/u1/k1")
	if err := checkCipherKeys(cipherTables(), all); err != nil {
		t.Fatalf("the listed ciphertexts do not match what was opened: %v", err)
	}
	for _, c := range []struct {
		name   string
		opened map[string]*string
		edit   func(map[string][]string)
		want   string
	}{
		{"a ciphertext not opened", opened("devices.push_token_cipher/d1", "sessions.rotated_grant/s1"), nil,
			"did not open [action_receipts.response_body/u1/k1]"},
		{"opened but not in a listed column", opened("devices.push_token_cipher/d1", "sessions.rotated_grant/s1",
			"action_receipts.response_body/u1/k1", "users.display_name/u1"), nil, "not in the listed columns [users.display_name/u1]"},
		{"a listed bytea column holding text", all, func(m map[string][]string) {
			m["devices"][0] = strings.Replace(m["devices"][0], `"\\x00112233"`, `"plain"`, 1)
		}, "devices.push_token_cipher is not a bytea"},
		{"a listed column missing from the rows", all, func(m map[string][]string) {
			m["sessions"][0] = `{"id":"s1"}`
		}, "sessions has no column rotated_grant"},
	} {
		t.Run(c.name, func(t *testing.T) {
			tables := cipherTables()
			if c.edit != nil {
				c.edit(tables)
			}
			err := checkCipherKeys(tables, c.opened)
			if err == nil || !strings.Contains(err.Error(), c.want) {
				t.Errorf("got %v, want an error with %q", err, c.want)
			}
		})
	}
}

func TestCipherSchema(t *testing.T) {
	bytea := []string{"devices.push_token_cipher", "sessions.rotated_grant"}
	types := map[string]string{"devices.push_token_cipher": "bytea", "sessions.rotated_grant": "bytea", "action_receipts.response_body": "text"}
	if err := checkCipherSchema(bytea, types); err != nil {
		t.Fatalf("the schema of V13 does not match: %v", err)
	}
	if err := checkCipherSchema(append(bytea, "imports.payload_cipher"), types); err == nil || !strings.Contains(err.Error(), "imports.payload_cipher is bytea but not in cipherColumns") {
		t.Errorf("a new bytea column passes: %v", err)
	}
	if err := checkCipherSchema(bytea[:1], types); err == nil || !strings.Contains(err.Error(), "sessions.rotated_grant is listed as bytea") {
		t.Errorf("a listed bytea column gone from the schema passes: %v", err)
	}
	types["action_receipts.response_body"] = "jsonb"
	if err := checkCipherSchema(bytea, types); err == nil || !strings.Contains(err.Error(), `action_receipts.response_body is "jsonb", want text`) {
		t.Errorf("a sealed column of another type passes: %v", err)
	}
}
