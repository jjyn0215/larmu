// Package crypto holds the server's secret-handling primitives, byte-for-byte the same as the Kotlin server's
// (server/src/main/kotlin/app/larmu/server/Crypto.kt): HMAC-SHA256, its truncated hex reference, random bytes, and the
// purpose-bound subkeys derived from the master key (Config.kt Keys).
package crypto

import (
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
)

// RandomBytes returns n bytes from the operating system's CSPRNG.
func RandomBytes(n int) []byte {
	b := make([]byte, n)
	// crypto/rand.Read never returns an error on supported platforms (it crashes the program instead).
	_, _ = rand.Read(b)
	return b
}

// HMAC is HMAC-SHA256(key, text) over text's UTF-8 bytes (Crypto.hmac).
func HMAC(key []byte, text string) []byte {
	m := hmac.New(sha256.New, key)
	m.Write([]byte(text))
	return m.Sum(nil)
}

// HMACHex is HMAC as lowercase hex (Crypto.hmacHex).
func HMACHex(key []byte, text string) string { return hex.EncodeToString(HMAC(key, text)) }

// Ref is the truncated keyed reference for audit rows and rate-limit buckets: the first 24 hex characters of HMACHex,
// stable per subject and not reversible without the key (Crypto.ref).
func Ref(key []byte, text string) string { return HMACHex(key, text)[:24] }

// Keys are the purpose-bound subkeys HMAC-SHA256(master, label) (Config.kt Keys): rotating the master rotates all.
// The labels are part of the stored data's format (ciphertexts, lookup hashes), so they never change.
type Keys struct {
	Invite         []byte // invite-code-v1
	PushToken      []byte // push-token-aes-v1
	PushTokenIndex []byte // push-token-index-v1
	Audit          []byte // audit-ref-v1
	CSRF           []byte // csrf-v1
	Receipt        []byte // receipt-aes-v1
	Pairing        []byte // pairing-token-v1
	SessionReplay  []byte // session-refresh-replay-v1
	InstallKey     []byte // install-key-v1
}

// DeriveKeys derives every subkey from the master key.
func DeriveKeys(master []byte) Keys {
	return Keys{
		Invite:         HMAC(master, "invite-code-v1"),
		PushToken:      HMAC(master, "push-token-aes-v1"),
		PushTokenIndex: HMAC(master, "push-token-index-v1"),
		Audit:          HMAC(master, "audit-ref-v1"),
		CSRF:           HMAC(master, "csrf-v1"),
		Receipt:        HMAC(master, "receipt-aes-v1"),
		Pairing:        HMAC(master, "pairing-token-v1"),
		SessionReplay:  HMAC(master, "session-refresh-replay-v1"),
		InstallKey:     HMAC(master, "install-key-v1"),
	}
}

// String never renders key material.
func (Keys) String() string { return "Keys(<redacted>)" }

// GoString never renders key material (%#v).
func (Keys) GoString() string { return "Keys(<redacted>)" }
