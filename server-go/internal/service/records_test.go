package service

import (
	"testing"

	"github.com/google/uuid"
)

// TestReceiptSeal holds the Kotlin ReceiptSecretsTest cases the parity scenarios cannot reach: the seal rule on the bodies
// that test names, a fresh nonce on every seal, and a sealed body bound to its own master key, user and idempotency key.
func TestReceiptSeal(t *testing.T) {
	for _, c := range []struct {
		body string
		want bool
	}{
		{`{"invite":{"inviteId":"i","token":"t"}}`, true}, // nested
		{`{"jobId":"j","statusToken":"s"}`, true},
		{`{"jobId":"j","status":"PENDING","statusToken":null,"expiresAt":"2026-10-23T00:00:00Z"}`, false},
		{`{"jobId":"j","statusToken":null}`, false},
		{`{"jobId":"j"}`, false},
		{`{"hasPushToken":true}`, false},
		{`{"title":"a\",\"token\":\"b"}`, false}, // a user-chosen title cannot fake a member: its quotes are escaped
	} {
		if got := NeedsSeal(c.body); got != c.want {
			t.Errorf("NeedsSeal(%s) = %v, want %v", c.body, got, c.want)
		}
	}
	key := make([]byte, 32)
	for i := range key {
		key[i] = 1
	}
	other := make([]byte, 32)
	for i := range other {
		other[i] = 9
	}
	user, someone := uuid.MustParse("00000000-0000-0000-0000-000000000001"), uuid.MustParse("00000000-0000-0000-0000-000000000002")
	a, b := SealReceipt(key, user, "k-12345678", "{}"), SealReceipt(key, user, "k-12345678", "{}")
	if a == b {
		t.Errorf("two seals of one body are equal (no fresh nonce): %s", a)
	}
	for _, sealed := range []string{a, b} {
		if got, ok := OpenReceipt(key, user, "k-12345678", sealed); !ok || got != "{}" {
			t.Errorf("does not open: %q %v", got, ok)
		}
	}
	for name, open := range map[string]func() (string, bool){
		"another master key":      func() (string, bool) { return OpenReceipt(other, user, "k-12345678", a) },
		"another user":            func() (string, bool) { return OpenReceipt(key, someone, "k-12345678", a) },
		"another idempotency key": func() (string, bool) { return OpenReceipt(key, user, "k-87654321", a) },
		"another version":         func() (string, bool) { return OpenReceipt(key, user, "k-12345678", "sealed:v2:"+a[len("sealed:v1:"):]) },
	} {
		if got, ok := open(); ok {
			t.Errorf("%s opens the receipt: %q", name, got)
		}
	}
	if got, ok := OpenReceipt(key, user, "k-12345678", `{"clear":true}`); !ok || got != `{"clear":true}` {
		t.Errorf("a receipt in clear: %q %v", got, ok)
	}
}
