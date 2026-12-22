package crypto

import (
	"encoding/hex"
	"fmt"
	"testing"
)

// Expected values come from Python's hmac/hashlib (an independent reference), master = bytes 0..31.
func TestDeriveKeysMatchesReference(t *testing.T) {
	master := make([]byte, 32)
	for i := range master {
		master[i] = byte(i)
	}
	k := DeriveKeys(master)
	cases := map[string][]byte{
		"f557922d92541ee86bab129919264fcdcc160c8b01314058f46a0a47abc9e342": k.Invite,
		"02abbf959d72bd5dfd688f64a99b14e88accf666d2f198df2683d81c5e527672": k.Audit,
		"0d081b93ad58a0903b41f28e47255ed9e4a99009224435deae1aadcd85e05f1d": k.InstallKey,
		"aaf5094e934aad210e5e2e49ddcd76e4bfcc8def1ecad60eac111dd4240f4b40": k.SessionReplay,
	}
	for want, got := range cases {
		if hex.EncodeToString(got) != want {
			t.Errorf("subkey = %x, want %s", got, want)
		}
	}
	if got := Ref(k.Audit, "ip:203.0.113.7"); got != "182e9d559c49b3701220d2cd" {
		t.Errorf("Ref = %s", got)
	}
}

func TestKeysNeverRendered(t *testing.T) {
	k := DeriveKeys(make([]byte, 32))
	for _, s := range []string{fmt.Sprint(k), fmt.Sprintf("%v", k), fmt.Sprintf("%+v", k), fmt.Sprintf("%#v", k), fmt.Sprintf("%s", k)} {
		if s != "Keys(<redacted>)" {
			t.Errorf("rendered %q", s)
		}
	}
}

func TestRandomBytes(t *testing.T) {
	a, b := RandomBytes(32), RandomBytes(32)
	if len(a) != 32 || string(a) == string(b) {
		t.Fatal("random bytes are not random")
	}
}

func TestTokenAndHashes(t *testing.T) {
	tok := Token(32)
	if len(tok) != 43 || Token(32) == tok {
		t.Fatalf("Token(32) = %d characters", len(tok))
	}
	for _, c := range tok {
		if !(c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c == '-' || c == '_') {
			t.Fatalf("Token is not unpadded base64url")
		}
	}
	if len(Token(12)) != 16 {
		t.Fatal("Token(12) is not 16 characters")
	}
	// SHA-256 of "abc" (FIPS 180-2 example).
	if got := SHA256Hex("abc"); got != "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad" {
		t.Fatalf("SHA256Hex = %s", got)
	}
	if !ConstantTimeEquals("abc", "abc") || ConstantTimeEquals("abc", "abd") || ConstantTimeEquals("abc", "abcd") {
		t.Fatal("ConstantTimeEquals")
	}
}

// The stored form is nonce ‖ ciphertext ‖ tag (Crypto.kt); compatibility with the Kotlin server's own ciphertexts, both
// ways, is the parity harness's (server-go/parity, ciphertext checks). The key is made here, for this test only.
func TestEncryptFormatAndBinding(t *testing.T) {
	key := RandomBytes(32)
	aad := []byte("session_refresh:v1\nrow\nkey")
	c := Encrypt(key, "가나다 plain", aad)
	if len(c) != 12+len("가나다 plain")+16 {
		t.Fatalf("ciphertext length %d", len(c))
	}
	if string(Encrypt(key, "x", nil)[:12]) == string(Encrypt(key, "x", nil)[:12]) {
		t.Fatal("nonce repeats")
	}
	if got, err := Decrypt(key, c, aad); err != nil || got != "가나다 plain" {
		t.Fatalf("Decrypt = %q, %v", got, err)
	}
	if _, err := Decrypt(key, c, []byte("other")); err != ErrDecrypt {
		t.Fatal("other associated data opened")
	}
	if _, err := Decrypt(RandomBytes(32), c, aad); err != ErrDecrypt {
		t.Fatal("other key opened")
	}
	bad := append([]byte(nil), c...)
	bad[len(bad)-1] ^= 1
	if _, err := Decrypt(key, bad, aad); err != ErrDecrypt {
		t.Fatal("altered ciphertext opened")
	}
	for _, short := range [][]byte{nil, c[:12], c[:20]} {
		if _, err := Decrypt(key, short, aad); err != ErrDecrypt {
			t.Fatalf("%d bytes opened", len(short))
		}
	}
	// nil and empty associated data are the same (Kotlin passes none when aad is null).
	n := Encrypt(key, "p", nil)
	if got, err := Decrypt(key, n, []byte{}); err != nil || got != "p" {
		t.Fatal("nil and empty associated data differ")
	}
}
