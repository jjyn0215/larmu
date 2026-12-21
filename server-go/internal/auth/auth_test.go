package auth

import (
	"context"
	"errors"
	"strings"
	"testing"
	"time"

	"larmu.app/server/internal/httpx"
)

func TestDevInsecure(t *testing.T) {
	now := time.Date(2026, 12, 22, 0, 0, 0, 123_000_000, time.UTC)
	v := DevInsecure{Now: func() time.Time { return now }}
	cases := []struct {
		token, subject, provider string
		authTime                 time.Time
	}{
		{"dev:alice", "alice", "google.com", now},
		{"dev:A_b-9", "A_b-9", "google.com", now},
		{"dev:alice:1766361600", "alice", "google.com", time.Unix(1766361600, 0).UTC()},
		{"dev:alice:+5", "alice", "google.com", time.Unix(5, 0).UTC()}, // toLongOrNull takes a sign
		{"dev:alice:-5", "alice", "google.com", time.Unix(-5, 0).UTC()},
		{"dev:alice:abc", "alice", "google.com", now}, // unreadable: now
		{"dev:alice::password", "alice", "password", now},
		{"dev:alice:1766361600:", "alice", "", time.Unix(1766361600, 0).UTC()},
		{"dev:" + strings.Repeat("a", 64), strings.Repeat("a", 64), "google.com", now},
	}
	for _, c := range cases {
		id, err := v.Verify(context.Background(), c.token)
		if err != nil {
			t.Errorf("%s: %v", c.token, err)
			continue
		}
		if id.Subject != c.subject || id.SignInProvider != c.provider || !id.AuthTime.Equal(c.authTime) ||
			id.Email == nil || *id.Email != c.subject+"@dev.invalid" {
			t.Errorf("%s: %+v (email %v)", c.token, id, id.Email)
		}
	}
	for _, bad := range []string{"", "dev", "dev:", "x:alice", "dev:al ice", "dev:a:b:c:d", "dev:" + strings.Repeat("a", 65), "dev:é", "Dev:alice"} {
		_, err := v.Verify(context.Background(), bad)
		var he *httpx.Error
		if !errors.As(err, &he) || he.Status != 401 || he.Code != "INVALID_ID_TOKEN" {
			t.Errorf("%q: %v, want 401 INVALID_ID_TOKEN", bad, err)
		}
	}
}

func TestDisabledAndRedaction(t *testing.T) {
	_, err := Disabled{}.Verify(context.Background(), "dev:alice")
	var he *httpx.Error
	if !errors.As(err, &he) || he.Status != 503 || he.Code != "AUTH_NOT_CONFIGURED" {
		t.Fatalf("disabled: %v", err)
	}
	email := "alice@example.com"
	id := Identity{Subject: "secret-subject", Email: &email, SignInProvider: "google.com"}
	for _, s := range []string{id.String(), id.GoString()} {
		if strings.Contains(s, "secret-subject") || strings.Contains(s, "alice@") {
			t.Fatalf("identity rendered its subject or e-mail: %s", s)
		}
	}
}
