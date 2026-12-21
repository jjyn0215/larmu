// Package auth verifies the identity a client signs in with (server/.../auth/Identity.kt): AUTH_VERIFIER picks the
// verifier. disabled answers 503 AUTH_NOT_CONFIGURED; dev-insecure reads local test tokens and is refused in production
// (config); firebase verifies Firebase ID tokens (G3 part 2).
package auth

import (
	"context"
	"regexp"
	"strconv"
	"strings"
	"time"

	"larmu.app/server/internal/httpx"
)

// Identity is what the server trusts after verification. Subject is the Firebase UID.
type Identity struct {
	Subject        string
	Email          *string
	AuthTime       time.Time
	SignInProvider string
}

// String never renders the subject or the e-mail address (VerifiedIdentity.toString).
func (i Identity) String() string {
	return "VerifiedIdentity(<redacted>, provider=" + i.SignInProvider + ")"
}

// GoString is String.
func (i Identity) GoString() string { return i.String() }

// Verifier checks an ID token. Its errors are *httpx.Error answers (401 INVALID_ID_TOKEN …, 503 AUTH_UNAVAILABLE).
type Verifier interface {
	Verify(ctx context.Context, idToken string) (Identity, error)
}

// Disabled is AUTH_VERIFIER=disabled.
type Disabled struct{}

// Verify always answers 503 AUTH_NOT_CONFIGURED.
func (Disabled) Verify(context.Context, string) (Identity, error) {
	return Identity{}, httpx.Unavailable("AUTH_NOT_CONFIGURED")
}

var devSubject = regexp.MustCompile(`^[A-Za-z0-9_-]{1,64}$`)

// DevInsecure is AUTH_VERIFIER=dev-insecure (DevInsecureIdTokenVerifier): `dev:<subject>[:<authTimeEpochSeconds>[:<provider>]]`.
// A missing or unreadable auth time is now; the provider defaults to google.com so the Google-only gate is exercised.
type DevInsecure struct {
	// Now is the server's raw clock (Application.kt passes the unwrapped Clock).
	Now func() time.Time
}

// Verify reads the token.
func (d DevInsecure) Verify(_ context.Context, idToken string) (Identity, error) {
	parts := strings.Split(idToken, ":")
	if len(parts) < 2 || len(parts) > 4 || parts[0] != "dev" || !devSubject.MatchString(parts[1]) {
		return Identity{}, httpx.Unauthorized("INVALID_ID_TOKEN")
	}
	authTime := d.Now()
	if len(parts) > 2 {
		// toLongOrNull: an optional sign, decimal digits, in range; anything else is null (now). Instant.fromEpochSeconds
		// clamps to its range; a test token never comes near it.
		if s, err := strconv.ParseInt(parts[2], 10, 64); err == nil && validKotlinLong(parts[2]) {
			authTime = time.Unix(s, 0).UTC()
		}
	}
	provider := "google.com"
	if len(parts) > 3 {
		provider = parts[3]
	}
	email := parts[1] + "@dev.invalid"
	return Identity{Subject: parts[1], Email: &email, AuthTime: authTime, SignInProvider: provider}, nil
}

// validKotlinLong is the shape String.toLongOrNull accepts: an optional + or - and at least one ASCII digit
// (strconv.ParseInt also takes "0x…"-free decimal only with base 10, and no underscores, so only the sign rule differs).
func validKotlinLong(s string) bool {
	if s == "" {
		return false
	}
	if s[0] == '+' || s[0] == '-' {
		s = s[1:]
	}
	if s == "" {
		return false
	}
	for i := 0; i < len(s); i++ {
		if s[i] < '0' || s[i] > '9' {
			return false
		}
	}
	return true
}
