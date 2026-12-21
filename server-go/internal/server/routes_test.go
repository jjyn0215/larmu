package server

import (
	"net/http/httptest"
	"testing"

	"larmu.app/server/internal/config"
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
