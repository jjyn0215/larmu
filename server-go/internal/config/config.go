// Package config reads the process configuration from the same environment variables, with the same defaults and checks,
// as the Kotlin server (server/src/main/kotlin/app/larmu/server/Config.kt ServerConfig.fromEnvironment), so one deploy/.env
// serves either image. Secrets never appear in String, GoString or LogValue.
package config

import (
	"encoding/base64"
	"errors"
	"fmt"
	"log/slog"
	"math"
	"os"
	"strconv"
	"strings"
	"time"

	"larmu.app/server/internal/crypto"
)

// AuthVerifierMode is AUTH_VERIFIER: firebase, dev-insecure (local only, refused in production) or disabled.
type AuthVerifierMode string

const (
	AuthFirebase    AuthVerifierMode = "FIREBASE"
	AuthDevInsecure AuthVerifierMode = "DEV_INSECURE"
	AuthDisabled    AuthVerifierMode = "DISABLED"
)

// PushMode is PUSH_SENDER: fcm, log or disabled.
type PushMode string

const (
	PushFCM      PushMode = "FCM"
	PushLog      PushMode = "LOG"
	PushDisabled PushMode = "DISABLED"
)

// Constants of the Kotlin ServerConfig that have no environment variable.
const (
	MaxSSEConnections = 200 // GET /events across the server
	MaxPairingWaits   = 100 // QR sign-in long-polls across the server
	DBPoolSize        = 16
	// DefaultSuccessionInactiveAfter is OwnershipSuccession.INACTIVE_AFTER (shared/.../domain/Succession.kt).
	DefaultSuccessionInactiveAfter = 30 * 24 * time.Hour
)

// maxSuccessionDays is the most days a time.Duration holds (106751).
const maxSuccessionDays = int(math.MaxInt64 / int64(24*time.Hour))

// EphemeralKeyWarning is logged when dev runs without a master key (Config.kt: the same text on stderr).
const EphemeralKeyWarning = "APP_MASTER_KEY not set: using an ephemeral key (sessions/invites reset on restart)"

// Config is the parsed environment. Fields holding secrets are unexported, and every rendering (String, GoString, LogValue,
// on the value and the pointer alike) leaves them out.
type Config struct {
	Host                    string
	Port                    int
	JDBCURL                 string
	DBUser                  string
	dbPassword              string
	DeployEnv               string
	AuthVerifier            AuthVerifierMode
	PushMode                PushMode
	FirebaseCredentialsFile string
	firebaseCredentialsJSON []byte
	FirebaseProjectID       string
	Keys                    crypto.Keys
	WebOrigins              map[string]struct{}
	WebCookieSecure         bool
	RevocationJournalDir    string
	WorkerEnabled           bool
	PollInterval            time.Duration
	SuccessionInactiveAfter time.Duration
}

// DBPassword is DB_PASSWORD (never rendered by String/LogValue).
func (c *Config) DBPassword() string { return c.dbPassword }

// FirebaseCredentialsJSON is FIREBASE_CREDENTIALS_B64 decoded, or nil.
func (c *Config) FirebaseCredentialsJSON() []byte { return c.firebaseCredentialsJSON }

// IsProduction is DEPLOY_ENV=production.
func (c *Config) IsProduction() bool { return c.DeployEnv == "production" }

// AllowsWebOrigin reports whether origin is one of WEB_ORIGINS, compared exactly.
func (c *Config) AllowsWebOrigin(origin string) bool { _, ok := c.WebOrigins[origin]; return ok }

// String is Config.kt ServerConfig.toString: no database address, credentials or keys.
func (c Config) String() string {
	return fmt.Sprintf("ServerConfig(host=%s, port=%d, env=%s, auth=%s, push=%s, database=<redacted>, keys=<redacted>)",
		c.Host, c.Port, c.DeployEnv, c.AuthVerifier, c.PushMode)
}

// GoString keeps %#v from printing the secret fields.
func (c Config) GoString() string { return c.String() }

// LogValue renders the same safe subset as String for slog.
func (c Config) LogValue() slog.Value {
	return slog.GroupValue(
		slog.String("host", c.Host), slog.Int("port", c.Port), slog.String("env", c.DeployEnv),
		slog.String("auth", string(c.AuthVerifier)), slog.String("push", string(c.PushMode)),
		slog.Bool("worker", c.WorkerEnabled),
	)
}

// FromEnvironment reads the process environment.
func FromEnvironment() (*Config, []string, error) { return FromLookup(os.Getenv) }

// FromLookup parses the configuration from getenv (Config.kt fromEnvironment). A blank value counts as unset, as there.
// The second result holds warnings to log (the ephemeral dev key). Errors name the variable, never its value.
func FromLookup(getenv func(string) string) (*Config, []string, error) {
	opt := func(name string) (string, bool) {
		v := getenv(name)
		if strings.TrimSpace(v) == "" {
			return "", false
		}
		return v, true
	}
	optOr := func(name, def string) string {
		if v, ok := opt(name); ok {
			return v
		}
		return def
	}
	var warnings []string
	deployEnv := optOr("DEPLOY_ENV", "dev")

	var master []byte
	if path, ok := opt("APP_MASTER_KEY_FILE"); ok {
		text, err := os.ReadFile(path)
		if err != nil {
			return nil, nil, errors.New("APP_MASTER_KEY_FILE: cannot read the file")
		}
		if master, err = decodeKey(strings.TrimSpace(string(text))); err != nil {
			return nil, nil, fmt.Errorf("APP_MASTER_KEY_FILE: %w", err)
		}
	} else if v, ok := opt("APP_MASTER_KEY"); ok {
		var err error
		if master, err = decodeKey(v); err != nil {
			return nil, nil, fmt.Errorf("APP_MASTER_KEY: %w", err)
		}
	} else {
		if deployEnv == "production" {
			return nil, nil, errors.New("APP_MASTER_KEY_FILE is required in production")
		}
		warnings = append(warnings, EphemeralKeyWarning)
		master = crypto.RandomBytes(32)
	}

	port, err := parseInt("SERVER_PORT", optOr("SERVER_PORT", "8080"))
	if err != nil {
		return nil, nil, err
	}
	required := func(name string) (string, error) {
		if v, ok := opt(name); ok {
			return v, nil
		}
		return "", fmt.Errorf("%s is required", name)
	}
	jdbcURL, err := required("JDBC_URL")
	if err != nil {
		return nil, nil, err
	}
	dbUser, err := required("DB_USER")
	if err != nil {
		return nil, nil, err
	}
	dbPassword, err := required("DB_PASSWORD")
	if err != nil {
		return nil, nil, err
	}

	// Kotlin: AuthVerifierMode.valueOf(value.uppercase().replace('-', '_')), PushMode.valueOf(value.uppercase()).
	auth := AuthVerifierMode(strings.ReplaceAll(strings.ToUpper(optOr("AUTH_VERIFIER", "disabled")), "-", "_"))
	switch auth {
	case AuthFirebase, AuthDevInsecure, AuthDisabled:
	default:
		return nil, nil, errors.New("AUTH_VERIFIER must be firebase, dev-insecure or disabled")
	}
	push := PushMode(strings.ToUpper(optOr("PUSH_SENDER", "disabled")))
	switch push {
	case PushFCM, PushLog, PushDisabled:
	default:
		return nil, nil, errors.New("PUSH_SENDER must be fcm, log or disabled")
	}

	var firebaseJSON []byte
	if v, ok := opt("FIREBASE_CREDENTIALS_B64"); ok {
		if firebaseJSON, err = decodeBase64(strings.TrimSpace(v)); err != nil {
			return nil, nil, errors.New("FIREBASE_CREDENTIALS_B64: not base64")
		}
	}

	origins := map[string]struct{}{}
	if v, ok := opt("WEB_ORIGINS"); ok {
		for _, o := range strings.Split(v, ",") {
			if o = strings.TrimSpace(o); o != "" {
				origins[o] = struct{}{}
			}
		}
	}

	pollSeconds, err := parseInt("WORKER_POLL_SECONDS", optOr("WORKER_POLL_SECONDS", "20"))
	if err != nil {
		return nil, nil, err
	}
	succession := DefaultSuccessionInactiveAfter
	if v, ok := opt("SUCCESSION_INACTIVE_DAYS"); ok {
		days, err := parseInt("SUCCESSION_INACTIVE_DAYS", v)
		if err != nil {
			return nil, nil, err
		}
		// Checked before converting: time.Duration ends at about 292 years, so a larger value would wrap, and a large
		// negative one (-1000000000) would wrap to a positive duration and pass validate. Kotlin's Int.days takes the
		// whole Int range (Config.kt:89, then require isPositive at :50); README "알려진 차이" 9.
		if days < 1 {
			return nil, nil, errors.New("SUCCESSION_INACTIVE_DAYS must be positive")
		}
		if days > maxSuccessionDays {
			return nil, nil, fmt.Errorf("SUCCESSION_INACTIVE_DAYS must be at most %d (about 292 years, the limit of a Go duration)", maxSuccessionDays)
		}
		succession = time.Duration(days) * 24 * time.Hour
	}

	c := &Config{
		Host:                    optOr("SERVER_HOST", "127.0.0.1"),
		Port:                    port,
		JDBCURL:                 jdbcURL,
		DBUser:                  dbUser,
		dbPassword:              dbPassword,
		DeployEnv:               deployEnv,
		AuthVerifier:            auth,
		PushMode:                push,
		FirebaseCredentialsFile: optOr("FIREBASE_CREDENTIALS_FILE", ""),
		firebaseCredentialsJSON: firebaseJSON,
		FirebaseProjectID:       optOr("FIREBASE_PROJECT_ID", ""),
		Keys:                    crypto.DeriveKeys(master),
		WebOrigins:              origins,
		WebCookieSecure:         kotlinBool(optOr("WEB_COOKIE_SECURE", "true")),
		RevocationJournalDir:    optOr("REVOCATION_JOURNAL_DIR", ""),
		WorkerEnabled:           kotlinBool(optOr("WORKER_ENABLED", "true")),
		PollInterval:            time.Duration(pollSeconds) * time.Second,
		SuccessionInactiveAfter: succession,
	}
	if err := c.validate(); err != nil {
		return nil, nil, err
	}
	return c, warnings, nil
}

// validate is the Kotlin ServerConfig init block.
func (c *Config) validate() error {
	if c.PollInterval < time.Second || c.PollInterval > 30*time.Second {
		return errors.New("WORKER_POLL_SECONDS must be 1..30 (PRD 6.2 10~30초)")
	}
	if c.SuccessionInactiveAfter <= 0 {
		return errors.New("SUCCESSION_INACTIVE_DAYS must be positive")
	}
	if c.IsProduction() && c.AuthVerifier == AuthDevInsecure {
		return errors.New("dev-insecure auth is not allowed in production")
	}
	if (c.AuthVerifier == AuthFirebase || c.PushMode == PushFCM) && c.FirebaseCredentialsFile == "" && c.firebaseCredentialsJSON == nil {
		return errors.New("FIREBASE_CREDENTIALS_FILE or FIREBASE_CREDENTIALS_B64 is required for firebase auth/FCM")
	}
	return nil
}

// kotlinBool is Kotlin String.toBoolean(): true only for "true" in any letter case, anything else false.
func kotlinBool(v string) bool { return strings.EqualFold(v, "true") }

// parseInt is Kotlin String.toInt(): optional sign, decimal digits, 32-bit range, no surrounding spaces.
func parseInt(name, v string) (int, error) {
	n, err := strconv.ParseInt(v, 10, 32)
	if err != nil {
		return 0, fmt.Errorf("%s must be an integer", name)
	}
	return int(n), nil
}

func decodeKey(text string) ([]byte, error) {
	key, err := decodeBase64(text)
	if err != nil || len(key) < 32 {
		return nil, errors.New("master key must be ≥32 bytes (base64)")
	}
	return key, nil
}

// decodeBase64 is java.util.Base64.getDecoder(): the standard alphabet, padding optional but correct when present, and no
// line breaks or other characters (Go's decoders skip CR/LF, Java's refuses them).
func decodeBase64(s string) ([]byte, error) {
	if strings.ContainsAny(s, "\r\n") {
		return nil, errors.New("line break in base64")
	}
	if strings.HasSuffix(s, "=") {
		return base64.StdEncoding.DecodeString(s)
	}
	return base64.RawStdEncoding.DecodeString(s)
}
