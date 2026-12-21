// Package crypto holds the server's secret-handling primitives, byte-for-byte the same as the Kotlin server's
// (server/src/main/kotlin/app/larmu/server/Crypto.kt): HMAC-SHA256, its truncated hex reference, random bytes, and the
// purpose-bound subkeys derived from the master key (Config.kt Keys).
package crypto

import (
	"crypto/aes"
	"crypto/cipher"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/base64"
	"encoding/hex"
	"errors"
)

// RandomBytes returns n bytes from the operating system's CSPRNG.
func RandomBytes(n int) []byte {
	b := make([]byte, n)
	// crypto/rand.Read never returns an error on supported platforms (it crashes the program instead).
	_, _ = rand.Read(b)
	return b
}

// Token is n random bytes as unpadded base64url (Crypto.token): 32 bytes for sessions, 12 for a browser's installation ID.
func Token(n int) string { return base64.RawURLEncoding.EncodeToString(RandomBytes(n)) }

// SHA256Hex is SHA-256 over text's UTF-8 bytes as lowercase hex (Crypto.sha256Hex): session token and request hashes.
func SHA256Hex(text string) string {
	sum := sha256.Sum256([]byte(text))
	return hex.EncodeToString(sum[:])
}

// ConstantTimeEquals compares the UTF-8 bytes of a and b in time independent of their content (MessageDigest.isEqual):
// different lengths are unequal at once, as there.
func ConstantTimeEquals(a, b string) bool {
	return subtle.ConstantTimeCompare([]byte(a), []byte(b)) == 1
}

// nonceSize is AES-GCM's 96-bit nonce; the tag is 128 bits (GCMParameterSpec(128, nonce)).
const nonceSize = 12

// ErrDecrypt is any ciphertext that does not open: too short, another key, other associated data, or altered.
var ErrDecrypt = errors.New("ciphertext does not open")

// Encrypt is AES-GCM under key (32 bytes: AES-256) with a fresh random nonce, stored as nonce ‖ ciphertext ‖ tag
// (Crypto.encrypt). aad binds the ciphertext to its row; nil and empty are the same associated data, as there.
func Encrypt(key []byte, plain string, aad []byte) []byte {
	gcm := newGCM(key)
	nonce := RandomBytes(nonceSize)
	return gcm.Seal(nonce, nonce, []byte(plain), aad)
}

// Decrypt opens what Encrypt (or the Kotlin server) wrote (Crypto.decrypt). The plaintext is returned as its bytes; the
// Kotlin server decodes them as UTF-8 with replacement, the same text for everything either server encrypts.
func Decrypt(key []byte, data []byte, aad []byte) (string, error) {
	if len(data) <= nonceSize {
		return "", ErrDecrypt
	}
	plain, err := newGCM(key).Open(nil, data[:nonceSize], data[nonceSize:], aad)
	if err != nil {
		return "", ErrDecrypt
	}
	return string(plain), nil
}

func newGCM(key []byte) cipher.AEAD {
	block, err := aes.NewCipher(key)
	if err != nil {
		panic("crypto: AES key must be 16, 24 or 32 bytes") // the subkeys are HMAC-SHA256 outputs: always 32
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		panic(err)
	}
	return gcm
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
