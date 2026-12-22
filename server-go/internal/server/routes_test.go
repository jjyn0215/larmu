package server

import (
	"errors"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"

	"larmu.app/server/internal/config"
	"larmu.app/server/internal/httpx"
	"larmu.app/server/internal/service"
)

func TestSessionCookies(t *testing.T) {
	secure := &routes{app: &service.App{Cfg: &config.Config{WebCookieSecure: true}}}
	if got, want := secure.sessionCookie("las_abc"), "__Host-la_session=las_abc; Max-Age=604800; Path=/; Secure; HttpOnly; SameSite=Strict; $x-enc=RAW"; got != want {
		t.Errorf("secure cookie\n got %s\nwant %s", got, want)
	}
	if got, want := secure.clearedCookie(), "__Host-la_session=; Max-Age=0; Path=/; Secure; HttpOnly; $x-enc=URI_ENCODING"; got != want {
		t.Errorf("cleared cookie\n got %s\nwant %s", got, want)
	}
	plain := &routes{app: &service.App{Cfg: &config.Config{WebCookieSecure: false}}}
	if got, want := plain.sessionCookie("t"), "la_session=t; Max-Age=604800; Path=/; HttpOnly; SameSite=Strict; $x-enc=RAW"; got != want {
		t.Errorf("local cookie\n got %s\nwant %s", got, want)
	}
}

func TestBearerAndCookie(t *testing.T) {
	r := httptest.NewRequest("GET", "/", nil)
	if bearerOf(r) != nil {
		t.Error("no header")
	}
	for header, want := range map[string]string{"Bearer abc": "abc", "Bearer  abc \t": "abc", "Bearer ": ""} {
		r.Header.Set("Authorization", header)
		if b := bearerOf(r); b == nil || *b != want {
			t.Errorf("%q: %v", header, b)
		}
	}
	for _, header := range []string{"bearer abc", "Basic abc", "Bearer"} {
		r.Header.Set("Authorization", header)
		if b := bearerOf(r); b != nil {
			t.Errorf("%q: %q", header, *b)
		}
	}
	for header, want := range map[string]*string{
		"la_session=v1":                ptr("v1"),
		"a=1; la_session=v1; b=2":      ptr("v1"),
		`la_session="v1"`:              ptr("v1"),
		"la_session=v1; la_session=v2": ptr("v2"), // a later cookie of the same name wins
		"$la_session=v1":               nil,
		"la_session_x=v1":              nil,
		"la_session=a%2Fb":             ptr("a/b"),
		"la_session=":                  ptr(""),
		"other=1":                      nil,
	} {
		r := httptest.NewRequest("GET", "/", nil)
		r.Header.Set("Cookie", header)
		got := requestCookie(r, "la_session")
		if (got == nil) != (want == nil) || got != nil && *got != *want {
			t.Errorf("%q: %v, want %v", header, got, want)
		}
	}
}

// TestPathID is Http.kt parseUuid: 36 characters java.util.UUID.fromString (JDK 17) takes and writes back the same but
// for case; everything else 404 NOT_FOUND.
func TestPathID(t *testing.T) {
	const id = "6f1d2c3b-4a59-4e68-9d7c-0b1a2f3e4d5c"
	for value, ok := range map[string]bool{
		id:                                      true,
		"6F1D2C3B-4A59-4E68-9D7C-0B1A2F3E4D5C":  true,
		"6f1D2c3B-4a59-4E68-9d7c-0b1a2f3e4d5C":  true,
		"00000000-0000-0000-0000-000000000000":  true,
		"":                                      false,
		"nope":                                  false,
		"6f1d2c3b-4a59-4e68-9d7c-0b1a2f3e4d5":   false, // 35
		"6f1d2c3b-4a59-4e68-9d7c-0b1a2f3e4d5c0": false, // 37
		"{6f1d2c3b-4a59-4e68-9d7c-0b1a2f3e4d}":  false,
		"+f1d2c3b-4a59-4e68-9d7c-0b1a2f3e4d5c":  false, // fromString1 parses the sign; toString differs
		"6f1d2c3b-4a59-4e68-9d7c-+b1a2f3e4d5c":  false,
		"6f1d2c3b4a594e689d7c0b1a2f3e4d5c0000":  false,
		// Forms uuid.Parse takes at other lengths: refused by the length first, as there.
		"6f1d2c3b4a594e689d7c0b1a2f3e4d5c":              false,
		"{6f1d2c3b-4a59-4e68-9d7c-0b1a2f3e4d5c}":        false,
		"urn:uuid:6f1d2c3b-4a59-4e68-9d7c-0b1a2f3e4d5c": false,
		"6f1d2c3b-4a59-4e68-9d7c_0b1a2f3e4d5c":          false,
		"6f1d2c3g-4a59-4e68-9d7c-0b1a2f3e4d5c":          false,
		"6f1d2c3b-4a59-4e68-9d7c-0b1a2f3e4d5ｃ":          false, // a full-width letter: 36 UTF-16 units, not hex
	} {
		r := httptest.NewRequest("GET", "/", nil)
		r.SetPathValue("id", value)
		got, err := pathID(r, "id")
		if ok {
			if err != nil || !strings.EqualFold(got.String(), value) {
				t.Errorf("%q: %v, %v", value, got, err)
			}
			continue
		}
		var e *httpx.Error
		if !errors.As(err, &e) || e.Status != http.StatusNotFound || e.Code != "NOT_FOUND" {
			t.Errorf("%q: %v, %v, want 404 NOT_FOUND", value, got, err)
		}
	}
}
