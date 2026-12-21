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
