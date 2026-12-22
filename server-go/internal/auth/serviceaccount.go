package auth

import (
	"context"
	"crypto"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/x509"
	"encoding/base64"
	"encoding/json"
	"encoding/pem"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"
)

// ServiceAccount is the part of a Google service-account key file the verifier uses
// (google-auth-library 1.52.0 ServiceAccountCredentials.fromJson). String never renders the key.
type ServiceAccount struct {
	ClientEmail    string
	PrivateKeyID   string
	ProjectID      string
	QuotaProjectID string
	TokenURI       string
	key            *rsa.PrivateKey
}

// String names only the account.
func (s *ServiceAccount) String() string { return "ServiceAccount(" + s.ClientEmail + ")" }

// GoString is String.
func (s *ServiceAccount) GoString() string { return s.String() }

// googleTokenURI is OAuth2Utils.TOKEN_SERVER_URI: the default token_uri, and always the assertion's audience.
const googleTokenURI = "https://oauth2.googleapis.com/token"

// firebaseScopes is FirebaseOptions.FIREBASE_SCOPES, in its order (the token request's scope claim).
var firebaseScopes = []string{
	"https://www.googleapis.com/auth/firebase.database",
	"https://www.googleapis.com/auth/userinfo.email",
	"https://www.googleapis.com/auth/identitytoolkit",
	"https://www.googleapis.com/auth/devstorage.full_control",
	"https://www.googleapis.com/auth/cloud-platform",
	"https://www.googleapis.com/auth/datastore",
}

// ParseServiceAccount reads a service-account key file. GoogleCredentials.fromStream also takes user, external and
// impersonated credentials; the Go server takes only a service account in Google's default universe (README). Errors
// never quote the file.
func ParseServiceAccount(data []byte) (*ServiceAccount, error) {
	var m map[string]json.RawMessage
	if err := json.Unmarshal(data, &m); err != nil || m == nil {
		return nil, errors.New("firebase credentials: not a JSON object")
	}
	str := func(name string, required bool) (string, error) {
		raw, present := m[name]
		if !present || kindOf(raw) == kindNull {
			if required {
				return "", fmt.Errorf("firebase credentials: %s is missing", name)
			}
			return "", nil
		}
		var s string
		if kindOf(raw) != kindString || json.Unmarshal(raw, &s) != nil {
			return "", fmt.Errorf("firebase credentials: %s is not a string", name)
		}
		return s, nil
	}
	typ, err := str("type", true)
	if err != nil {
		return nil, err
	}
	if typ != "service_account" {
		return nil, errors.New("firebase credentials: only a service_account key file is supported")
	}
	sa := &ServiceAccount{}
	// fromJson requires client_id, client_email, private_key and private_key_id.
	if _, err := str("client_id", true); err != nil {
		return nil, err
	}
	if sa.ClientEmail, err = str("client_email", true); err != nil {
		return nil, err
	}
	if sa.PrivateKeyID, err = str("private_key_id", true); err != nil {
		return nil, err
	}
	keyPEM, err := str("private_key", true)
	if err != nil {
		return nil, err
	}
	if sa.ProjectID, err = str("project_id", false); err != nil {
		return nil, err
	}
	if sa.QuotaProjectID, err = str("quota_project_id", false); err != nil {
		return nil, err
	}
	if sa.TokenURI, err = str("token_uri", false); err != nil {
		return nil, err
	}
	if sa.TokenURI == "" {
		sa.TokenURI = googleTokenURI
	}
	if u, err := url.Parse(sa.TokenURI); err != nil || (u.Scheme != "https" && u.Scheme != "http") || u.Host == "" {
		return nil, errors.New("firebase credentials: token_uri is not an absolute http(s) URL")
	}
	universe, err := str("universe_domain", false)
	if err != nil {
		return nil, err
	}
	if universe != "" && universe != "googleapis.com" {
		// Outside the default universe the library signs its own JWTs instead of asking the token endpoint.
		return nil, errors.New("firebase credentials: only the googleapis.com universe is supported")
	}
	// OAuth2Utils.privateKeyFromPkcs8: a PKCS#8 "PRIVATE KEY" section with an RSA key.
	block, _ := pem.Decode([]byte(keyPEM))
	if block == nil || block.Type != "PRIVATE KEY" {
		return nil, errors.New("firebase credentials: private_key is not a PKCS#8 PEM key")
	}
	parsed, err := x509.ParsePKCS8PrivateKey(block.Bytes)
	if err != nil {
		return nil, errors.New("firebase credentials: private_key is unreadable")
	}
	key, ok := parsed.(*rsa.PrivateKey)
	if !ok {
		return nil, errors.New("firebase credentials: private_key is not an RSA key")
	}
	sa.key = key
	return sa, nil
}

// accessTokens is OAuth2Credentials' token cache over ServiceAccountCredentials.refreshAccessToken: a JWT-bearer
// assertion (RS256, kid = private_key_id, iss = client_email, the Firebase scopes, aud = Google's token URI, one hour)
// posted to token_uri. A token with at most 3 min 45 s left is refreshed; if that refresh fails while more than 3 min
// are left the old token is still used (the library refreshes it in the background then), after that the call fails.
type accessTokens struct {
	account *ServiceAccount
	client  *http.Client
	now     func() time.Time
	sleep   func(context.Context, time.Duration) error

	mu      sync.Mutex
	token   string
	expires time.Time
}

const (
	tokenLifetimeSeconds = 3600                           // DEFAULT_LIFETIME_IN_SECONDS
	tokenRefreshMargin   = 3*time.Minute + 45*time.Second // DEFAULT_REFRESH_MARGIN
	tokenExpiryMargin    = 3 * time.Minute                // DEFAULT_EXPIRATION_MARGIN
	tokenRetries         = 3                              // OAuth2Utils.DEFAULT_NUMBER_OF_RETRIES
	maxTokenResponse     = 64 << 10
)

// get returns a usable access token; force drops the cached one first (HttpCredentialsAdapter's refresh on 401).
func (a *accessTokens) get(ctx context.Context, force bool) (string, error) {
	a.mu.Lock()
	defer a.mu.Unlock()
	if force {
		a.token = ""
	}
	left := a.expires.Sub(a.now())
	if a.token != "" && left > tokenRefreshMargin {
		return a.token, nil
	}
	token, expires, err := a.fetch(ctx)
	if err != nil {
		if a.token != "" && left > tokenExpiryMargin {
			return a.token, nil
		}
		a.token = ""
		return "", err
	}
	a.token, a.expires = token, expires
	return token, nil
}

// fetch posts the assertion. The library retries status 500, 503, 408 and 429 and transport errors up to 3 times with
// an exponential back-off starting at 1 s (×2); Go waits 1 s, 2 s and 4 s, without the library's 10 % jitter.
func (a *accessTokens) fetch(ctx context.Context) (string, time.Time, error) {
	backoff := time.Second
	for attempt := 0; ; attempt++ {
		token, expires, retry, err := a.fetchOnce(ctx)
		if err == nil {
			return token, expires, nil
		}
		if !retry || attempt == tokenRetries {
			return "", time.Time{}, err
		}
		if err := a.sleep(ctx, backoff); err != nil {
			return "", time.Time{}, err
		}
		backoff *= 2
	}
}

func (a *accessTokens) fetchOnce(ctx context.Context) (token string, expires time.Time, retry bool, err error) {
	assertion, err := a.assertion()
	if err != nil {
		return "", time.Time{}, false, err
	}
	form := url.Values{"grant_type": {"urn:ietf:params:oauth:grant-type:jwt-bearer"}, "assertion": {assertion}}
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, a.account.TokenURI, strings.NewReader(form.Encode()))
	if err != nil {
		return "", time.Time{}, false, err
	}
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	resp, err := a.client.Do(req)
	if err != nil {
		return "", time.Time{}, ctx.Err() == nil, errors.New("token endpoint unreachable")
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(io.LimitReader(resp.Body, maxTokenResponse))
	if err != nil {
		return "", time.Time{}, ctx.Err() == nil, errors.New("token endpoint unreadable")
	}
	if resp.StatusCode < 200 || resp.StatusCode > 299 {
		switch resp.StatusCode {
		case 500, 503, 408, 429: // TOKEN_ENDPOINT_RETRYABLE_STATUS_CODES
			return "", time.Time{}, true, fmt.Errorf("token endpoint: status %d", resp.StatusCode)
		}
		return "", time.Time{}, false, fmt.Errorf("token endpoint: status %d", resp.StatusCode)
	}
	var answer map[string]json.RawMessage
	if json.Unmarshal(body, &answer) != nil || answer == nil {
		return "", time.Time{}, false, errors.New("token endpoint: not a JSON object")
	}
	// validateString(access_token) and validateInt32(expires_in).
	at, ok := optString(answer, "access_token")
	if !ok || at == nil {
		return "", time.Time{}, false, errors.New("token endpoint: no access_token")
	}
	raw, present := answer["expires_in"]
	if !present {
		return "", time.Time{}, false, errors.New("token endpoint: no expires_in")
	}
	n, ok := jsonLong(raw)
	if !ok || n < -1<<31 || n > 1<<31-1 {
		return "", time.Time{}, false, errors.New("token endpoint: expires_in is not an int32")
	}
	return *at, a.now().Add(time.Duration(n) * time.Second), false, nil
}

// assertion is ServiceAccountCredentials.createAssertion.
func (a *accessTokens) assertion() (string, error) {
	now := a.now().Unix()
	header, _ := json.Marshal(map[string]string{"alg": "RS256", "typ": "JWT", "kid": a.account.PrivateKeyID})
	payload, _ := json.Marshal(map[string]any{
		"iss": a.account.ClientEmail, "iat": now, "exp": now + tokenLifetimeSeconds,
		"scope": strings.Join(firebaseScopes, " "), "aud": googleTokenURI,
	})
	signed := base64.RawURLEncoding.EncodeToString(header) + "." + base64.RawURLEncoding.EncodeToString(payload)
	digest := sha256.Sum256([]byte(signed))
	sig, err := rsa.SignPKCS1v15(rand.Reader, a.account.key, crypto.SHA256, digest[:])
	if err != nil {
		return "", errors.New("token assertion could not be signed")
	}
	return signed + "." + base64.RawURLEncoding.EncodeToString(sig), nil
}

// retryAfterMillis is RetryUnsuccessfulResponseHandler.parseRetryAfterHeaderIntoMillis: seconds × 1000 (Java long
// arithmetic), or an HTTP date minus now; -1 when unreadable.
func retryAfterMillis(value string, now time.Time) int64 {
	value = strings.TrimSpace(value)
	if n, err := javaLongValueOf(value); err == nil {
		return n * 1000
	}
	if t, err := http.ParseTime(value); err == nil {
		return t.UnixMilli() - now.UnixMilli()
	}
	return -1
}
