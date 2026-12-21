package httpx

import (
	"net/http/httptest"
	"testing"

	"larmu.app/server/internal/crypto"
)

func TestClientAddress(t *testing.T) {
	cases := []struct {
		name    string
		remote  string
		headers []string
		want    string
	}{
		{"no header: the peer", "192.0.2.10:5555", nil, "192.0.2.10"},
		{"IPv6 peer", "[2001:db8::7]:5555", nil, "2001:db8::7"},
		{"only the last entry", "192.0.2.10:5555", []string{"198.51.100.1, 203.0.113.7"}, "203.0.113.7"},
		{"last of several headers", "192.0.2.10:5555", []string{"198.51.100.1", "203.0.113.8 , 203.0.113.9 "}, "203.0.113.9"},
		{"blank last entry: the peer", "192.0.2.10:5555", []string{"203.0.113.7, "}, "192.0.2.10"},
		{"empty header: the peer", "192.0.2.10:5555", []string{""}, "192.0.2.10"},
	}
	for _, c := range cases {
		r := httptest.NewRequest("GET", "/", nil)
		r.RemoteAddr = c.remote
		for _, h := range c.headers {
			r.Header.Add("X-Forwarded-For", h)
		}
		if got := ClientAddress(r); got != c.want {
			t.Errorf("%s: %q, want %q", c.name, got, c.want)
		}
	}
}

func TestNetworkOf(t *testing.T) {
	cases := map[string]string{
		"203.0.113.7":         "203.0.113.7",
		"2001:db8::1":         "20:01:0d:b8:00:00:00:00::/64",
		"2001:DB8:0:0:ffff::": "20:01:0d:b8:00:00:00:00::/64",
		"[2001:db8::1]":       "20:01:0d:b8:00:00:00:00::/64",
		"fe80::1%eth0":        "fe:80:00:00:00:00:00:00::/64",
		"::ffff:192.0.2.1":    "192.0.2.1",
		"::1":                 "00:00:00:00:00:00:00:00::/64",
		"host.example":        "host.example",
		"1.2.3.4:80":          "1.2.3.4:80",
		"abc:xyz":             "abc:xyz",
		"":                    "",
	}
	for in, want := range cases {
		if got := NetworkOf(in); got != want {
			t.Errorf("NetworkOf(%q) = %q, want %q", in, got, want)
		}
	}
}

// Expected references come from Python's hmac (master = bytes 0..31), as in the crypto tests.
func TestClientRefs(t *testing.T) {
	master := make([]byte, 32)
	for i := range master {
		master[i] = byte(i)
	}
	audit := crypto.DeriveKeys(master).Audit
	r := httptest.NewRequest("GET", "/", nil)
	r.Header.Set("X-Forwarded-For", "10.0.0.1, 203.0.113.7")
	if got := ClientRef(audit, r); got != "182e9d559c49b3701220d2cd" {
		t.Errorf("ClientRef = %s", got)
	}
	r.Header.Set("X-Forwarded-For", "2001:db8::1")
	if got := ClientNetworkRef(audit, r); got != "1f70422b29182d27ce206247" {
		t.Errorf("ClientNetworkRef v6 = %s", got)
	}
	r.Header.Set("X-Forwarded-For", "::ffff:192.0.2.1")
	if got := ClientNetworkRef(audit, r); got != "6f781b06c16716369a274026" {
		t.Errorf("ClientNetworkRef mapped = %s", got)
	}
}
