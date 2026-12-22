package auth

import (
	"context"
	"crypto"
	"crypto/rsa"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"errors"
	"log/slog"
	"net/http"
	"regexp"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"

	"larmu.app/server/internal/httpx"
)

// Firebase verifies Firebase ID tokens with checkRevoked=true, as server/.../auth/Identity.kt FirebaseIdTokenVerifier
// does through Firebase Admin Java SDK 9.11.0 (ADR 0036: written here with the standard library, read from the SDK
// sources: FirebaseTokenVerifierImpl, RevocationCheckDecorator, FirebaseUserManager, AuthErrorHandler, with
// google-oauth-client's IdToken, google-http-client's JsonWebSignature and google-api-client's GooglePublicKeysManager).
//
// The steps and their answers are Kotlin's:
//  1. the token's syntax and claim types (validateFormat, then the SDK's typed parse) → 401 INVALID_ID_TOKEN;
//  2. the SDK's checkContents in its order: kid, alg RS256, aud, iss, sub, exp (→ 401 ID_TOKEN_EXPIRED), iat → 401;
//  3. the signature against every cached Google key, whatever the kid → 401 INVALID_ID_TOKEN; a key fetch failure or a
//     key that is not RSA → 503 AUTH_UNAVAILABLE;
//  4. the account lookup (Identity Toolkit accounts:lookup): no such user → 401 INVALID_ID_TOKEN, disabled or
//     validSince after iat → 401 ID_TOKEN_REVOKED, anything else that fails → 503 AUTH_UNAVAILABLE.
//
// Errors never carry the token, the SDK-equivalent message or an HTTP body (Identity.kt: "never attach the SDK
// exception"); the log line names only the step.
type Firebase struct {
	projectID string
	issuer    string
	keys      *publicKeys
	lookup    *accountLookup
	now       func() time.Time
	log       *slog.Logger
}

// FirebaseOptions configures NewFirebase. The URLs exist for tests (a fake key server and Identity Toolkit); production
// leaves them empty and gets Google's.
type FirebaseOptions struct {
	ProjectID   string          // required (ResolveProjectID)
	Credentials *ServiceAccount // required: the lookup is authorized with it
	// CertsURL replaces the securetoken key URL; LookupURL replaces "https://identitytoolkit.googleapis.com/v1/projects/<project>".
	CertsURL, LookupURL string
	// CertsClient fetches the keys (redirects followed, like google-http-client's GET); APIClient calls the token
	// endpoint and Identity Toolkit (no redirects: a bearer token never follows one). nil: 20-second clients.
	CertsClient, APIClient *http.Client
	Now                    func() time.Time                                 // nil: time.Now (the SDK's Clock.SYSTEM)
	Sleep                  func(ctx context.Context, d time.Duration) error // nil: a timer that honours ctx
	Log                    *slog.Logger
}

const (
	googleCertsURL     = "https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com"
	identityToolkitURL = "https://identitytoolkit.googleapis.com/v1/projects/"
	firebaseIssuer     = "https://securetoken.google.com/"
	// clockSkewSeconds is the SDK's acceptable skew for exp and iat (FirebaseTokenUtils: 5 minutes).
	clockSkewSeconds = 300
	// requestTimeout bounds each outbound call, connect to the end of the body. The SDK's key fetch and the auth
	// library's token exchange use google-http-client's defaults (20 s connect, 20 s per read); its account lookup
	// uses FirebaseOptions' 0 (no timeout), which Go does not copy (README).
	requestTimeout = 20 * time.Second
)

// NewFirebase builds the verifier. It does no network call: keys and access tokens are fetched on first use, as the SDK.
func NewFirebase(o FirebaseOptions) (*Firebase, error) {
	if o.ProjectID == "" {
		return nil, errors.New("firebase: a project ID is required")
	}
	if o.Credentials == nil {
		return nil, errors.New("firebase: service-account credentials are required")
	}
	now := o.Now
	if now == nil {
		now = time.Now
	}
	sleep := o.Sleep
	if sleep == nil {
		sleep = sleepCtx
	}
	log := o.Log
	if log == nil {
		log = slog.Default()
	}
	certsClient := o.CertsClient
	if certsClient == nil {
		certsClient = &http.Client{Timeout: requestTimeout}
	}
	apiClient := o.APIClient
	if apiClient == nil {
		apiClient = &http.Client{Timeout: requestTimeout}
	}
	// A copy: the caller's client is not changed.
	noRedirect := *apiClient
	noRedirect.CheckRedirect = func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse }
	certsURL := o.CertsURL
	if certsURL == "" {
		certsURL = googleCertsURL
	}
	lookupURL := o.LookupURL
	if lookupURL == "" {
		lookupURL = identityToolkitURL + o.ProjectID
	}
	tokens := &accessTokens{account: o.Credentials, client: &noRedirect, now: now, sleep: sleep}
	return &Firebase{
		projectID: o.ProjectID,
		issuer:    firebaseIssuer + o.ProjectID,
		keys:      &publicKeys{url: certsURL, client: certsClient, now: now},
		lookup: &accountLookup{url: lookupURL + "/accounts:lookup", client: &noRedirect, tokens: tokens,
			quotaProject: o.Credentials.QuotaProjectID, now: now, sleep: sleep},
		now: now,
		log: log,
	}, nil
}

// ResolveProjectID is FirebaseApp.getProjectId: FIREBASE_PROJECT_ID (FirebaseOptions.setProjectId), else the service
// account's project_id, else GOOGLE_CLOUD_PROJECT, else GCLOUD_PROJECT; empty values are skipped (isNullOrEmpty).
func ResolveProjectID(explicit string, account *ServiceAccount, getenv func(string) string) string {
	if explicit != "" {
		return explicit
	}
	if account != nil && account.ProjectID != "" {
		return account.ProjectID
	}
	for _, name := range []string{"GOOGLE_CLOUD_PROJECT", "GCLOUD_PROJECT"} {
		if v := getenv(name); v != "" {
			return v
		}
	}
	return ""
}

// Verify checks the token and the account behind it.
func (f *Firebase) Verify(ctx context.Context, idToken string) (Identity, error) {
	tok, ok := parseIDToken(idToken)
	if !ok {
		return Identity{}, httpx.Unauthorized("INVALID_ID_TOKEN")
	}
	if code := f.checkContents(tok, f.now().UnixMilli()); code != "" {
		return Identity{}, httpx.Unauthorized(code)
	}
	keys, err := f.keys.get(ctx)
	if err != nil {
		return Identity{}, f.unavailable("CERTIFICATE_FETCH_FAILED")
	}
	switch verifySignature(tok, keys) {
	case signatureInvalid:
		return Identity{}, httpx.Unauthorized("INVALID_ID_TOKEN")
	case signatureError:
		return Identity{}, f.unavailable("SIGNATURE_KEY")
	}
	if err := f.lookup.checkAccount(ctx, *tok.sub, tok.iat); err != nil {
		var answer *httpx.Error
		if errors.As(err, &answer) {
			return Identity{}, answer
		}
		var unavailable lookupUnavailable
		reason := "LOOKUP"
		if errors.As(err, &unavailable) {
			reason = string(unavailable)
		}
		return Identity{}, f.unavailable(reason)
	}
	return tok.identity(), nil
}

// unavailable logs the step (never the token or a response) and answers 503 AUTH_UNAVAILABLE.
func (f *Firebase) unavailable(reason string) error {
	f.log.Warn("firebase id token verification unavailable", "reason", reason)
	return httpx.Unavailable("AUTH_UNAVAILABLE")
}

// idToken is a token that passed the syntax and type checks. Absent string claims are nil.
type idToken struct {
	signed, signature []byte
	alg, kid          *string
	aud               []string
	iss, sub, email   *string
	exp, iat          int64
	authTime          int64
	provider          string
}

var jwtPart = regexp.MustCompile(`^[A-Za-z0-9_-]+$`)

// parseIDToken is Identity.kt validateFormat followed by the SDK's IdToken.parse; both refuse with INVALID_ID_TOKEN.
func parseIDToken(s string) (*idToken, bool) {
	// idToken.length counts UTF-16 units; a non-ASCII token fails the part pattern below either way.
	if s == "" || len(s) > 4096 {
		return nil, false
	}
	parts := strings.Split(s, ".")
	if len(parts) != 3 {
		return nil, false
	}
	var decoded [3][]byte
	for i, p := range parts {
		if !jwtPart.MatchString(p) {
			return nil, false
		}
		// Base64.getUrlDecoder() takes unpadded input and does not check the unused low bits; neither does
		// RawURLEncoding without Strict.
		b, err := base64.RawURLEncoding.DecodeString(p)
		if err != nil {
			return nil, false
		}
		decoded[i] = b
	}
	header, ok := jsonObject(decoded[0])
	if !ok {
		return nil, false
	}
	claims, ok := jsonObject(decoded[1])
	if !ok {
		return nil, false
	}
	t := &idToken{signed: []byte(parts[0] + "." + parts[1]), signature: decoded[2], provider: "unknown"}

	// validateFormat: alg and kid, iss, sub and email are strings when present; aud is a string or an array of
	// strings; exp, iat and auth_time are JSON integers (longOrNull, not quoted); firebase is an object whose tenant
	// and sign_in_provider are strings when present.
	var good bool
	if t.alg, good = optString(header, "alg"); !good {
		return nil, false
	}
	if t.kid, good = optString(header, "kid"); !good {
		return nil, false
	}
	if t.iss, good = optString(claims, "iss"); !good {
		return nil, false
	}
	if t.sub, good = optString(claims, "sub"); !good {
		return nil, false
	}
	if t.email, good = optString(claims, "email"); !good {
		return nil, false
	}
	if raw, present := claims["aud"]; present {
		switch kindOf(raw) {
		case kindString:
			var a string
			_ = json.Unmarshal(raw, &a)
			t.aud = []string{a}
		case kindArray:
			var items []json.RawMessage
			_ = json.Unmarshal(raw, &items)
			t.aud = make([]string, 0, len(items))
			for _, item := range items {
				if kindOf(item) != kindString {
					return nil, false
				}
				var a string
				_ = json.Unmarshal(item, &a)
				t.aud = append(t.aud, a)
			}
		default:
			return nil, false
		}
	}
	for name, into := range map[string]*int64{"exp": &t.exp, "iat": &t.iat, "auth_time": &t.authTime} {
		raw, present := claims[name]
		if !present {
			return nil, false
		}
		n, ok := jsonLong(raw)
		if !ok {
			return nil, false
		}
		*into = n
	}
	if raw, present := claims["firebase"]; present {
		fb, ok := jsonObject(raw)
		if !ok {
			return nil, false
		}
		if _, good := optString(fb, "tenant"); !good {
			return nil, false
		}
		provider, good := optString(fb, "sign_in_provider")
		if !good {
			return nil, false
		}
		if provider != nil {
			t.provider = *provider
		}
	}

	// IdToken.parse: google-http-client binds the header and payload to typed fields, refusing a value of the wrong
	// JSON type (IllegalArgumentException → INVALID_ID_TOKEN), and requires an algorithm.
	if !typedFields(header, headerFieldTypes) || !typedFields(claims, payloadFieldTypes) || t.alg == nil {
		return nil, false
	}
	return t, true
}

// checkContents is FirebaseTokenVerifierImpl.checkContents (not emulator mode): the first failing check decides.
func (f *Firebase) checkContents(t *idToken, nowMillis int64) string {
	switch {
	case t.kid == nil:
		return "INVALID_ID_TOKEN"
	case *t.alg != "RS256":
		return "INVALID_ID_TOKEN"
	case !audienceIs(t.aud, f.projectID): // IdToken.verifyAudience: non-empty and every entry trusted
		return "INVALID_ID_TOKEN"
	case t.iss == nil || *t.iss != f.issuer:
		return "INVALID_ID_TOKEN"
	case t.sub == nil || *t.sub == "" || utf16Len(*t.sub) > 128:
		return "INVALID_ID_TOKEN"
	// IdToken.verifyExpirationTime / verifyIssuedAtTime in Java long arithmetic (Go's int64 wraps the same way).
	case !(nowMillis <= (t.exp+clockSkewSeconds)*1000):
		return "ID_TOKEN_EXPIRED"
	case !(nowMillis >= (t.iat-clockSkewSeconds)*1000):
		return "INVALID_ID_TOKEN"
	}
	return ""
}

func audienceIs(aud []string, projectID string) bool {
	if len(aud) == 0 {
		return false
	}
	for _, a := range aud {
		if a != projectID {
			return false
		}
	}
	return true
}

type signatureResult int

const (
	signatureValid signatureResult = iota
	signatureInvalid
	signatureError
)

// verifySignature tries every key in the order the key document listed them (FirebaseTokenVerifierImpl.isSignatureValid);
// a wrong-length or wrong signature is just "not this key" (SecurityUtils.verify catches SignatureException), while a
// key SHA256withRSA cannot take fails the verification (InvalidKeyException → ErrorCode.UNKNOWN → 503).
func verifySignature(t *idToken, keys []crypto.PublicKey) signatureResult {
	digest := sha256.Sum256(t.signed)
	for _, k := range keys {
		pub, ok := k.(*rsa.PublicKey)
		if !ok {
			return signatureError
		}
		if rsa.VerifyPKCS1v15(pub, crypto.SHA256, digest[:], t.signature) == nil {
			return signatureValid
		}
	}
	return signatureInvalid
}

// identity is FirebaseIdTokenVerifier.identityOf.
func (t *idToken) identity() Identity {
	return Identity{Subject: *t.sub, Email: t.email, AuthTime: time.Unix(t.authTime, 0).UTC(), SignInProvider: t.provider}
}

// utf16Len is Java's String.length().
func utf16Len(s string) int {
	n := 0
	for _, r := range s {
		if r > 0xFFFF {
			n += 2
		} else {
			n++
		}
	}
	return n
}

type jsonKind int

const (
	kindNumber jsonKind = iota
	kindString
	kindBool
	kindNull
	kindObject
	kindArray
)

// kindOf classifies a value json.Unmarshal already accepted.
func kindOf(raw json.RawMessage) jsonKind {
	s := strings.TrimLeft(string(raw), " \t\r\n")
	if s == "" {
		return kindNull
	}
	switch s[0] {
	case '"':
		return kindString
	case '{':
		return kindObject
	case '[':
		return kindArray
	case 't', 'f':
		return kindBool
	case 'n':
		return kindNull
	}
	return kindNumber
}

// jsonObject reads strict UTF-8 JSON that must be an object (decodeToString(throwOnInvalidSequence) and `as? JsonObject`);
// a repeated key keeps its last value, as kotlinx's JsonObject and google-http-client's binding both do.
func jsonObject(b []byte) (map[string]json.RawMessage, bool) {
	if !utf8.Valid(b) || kindOf(b) != kindObject {
		return nil, false
	}
	var m map[string]json.RawMessage
	if err := json.Unmarshal(b, &m); err != nil || m == nil {
		return nil, false
	}
	return m, true
}

// optString is `name !in obj || obj[name].isText()`: absent is nil, a JSON string is its value, null or anything else fails.
func optString(obj map[string]json.RawMessage, name string) (*string, bool) {
	raw, present := obj[name]
	if !present {
		return nil, true
	}
	if kindOf(raw) != kindString {
		return nil, false
	}
	var s string
	if err := json.Unmarshal(raw, &s); err != nil {
		return nil, false
	}
	return &s, true
}

var integerLiteral = regexp.MustCompile(`^-?(0|[1-9][0-9]*)$`)

// jsonLong is an unquoted JSON integer in the signed 64-bit range (kotlinx longOrNull of a non-string primitive, and
// Gson's Long.parseLong of the number text): 1.0, 1e3 and quoted numbers are refused.
func jsonLong(raw json.RawMessage) (int64, bool) {
	if kindOf(raw) != kindNumber {
		return 0, false
	}
	text := strings.TrimSpace(string(raw))
	if !integerLiteral.MatchString(text) {
		return 0, false
	}
	n, err := strconv.ParseInt(text, 10, 64)
	return n, err == nil
}

type fieldType int

const (
	typeString  fieldType = iota // a Java String field
	typeLong                     // a java.lang.Long field
	typeStrings                  // a List<String> field
	typeAny                      // an Object field
)

// The @Key fields of google-http-client's JsonWebSignature.Header (with JsonWebToken.Header) and google-oauth-client's
// IdToken.Payload (with JsonWebToken.Payload); any other member is free-form GenericData.
var (
	headerFieldTypes = map[string]fieldType{
		"alg": typeString, "jku": typeString, "jwk": typeString, "kid": typeString, "x5u": typeString,
		"x5t": typeString, "x5c": typeStrings, "crit": typeStrings, "typ": typeString, "cty": typeString,
	}
	payloadFieldTypes = map[string]fieldType{
		"exp": typeLong, "nbf": typeLong, "iat": typeLong, "iss": typeString, "aud": typeAny, "jti": typeString,
		"typ": typeString, "sub": typeString, "auth_time": typeLong, "azp": typeString, "nonce": typeString,
		"at_hash": typeString, "acr": typeString, "amr": typeStrings,
	}
)

// typedFields is google-http-client JsonParser.parseValue for those fields: a String takes a string, null or an object
// (bound to an empty String); a Long takes an integer or null (a quoted number needs @JsonString, which these lack); a
// List<String> takes null or an array of such String values.
func typedFields(obj map[string]json.RawMessage, types map[string]fieldType) bool {
	for name, raw := range obj {
		t, typed := types[name]
		if !typed {
			continue
		}
		if !typedValue(raw, t) {
			return false
		}
	}
	return true
}

func typedValue(raw json.RawMessage, t fieldType) bool {
	k := kindOf(raw)
	switch t {
	case typeString:
		return k == kindString || k == kindNull || k == kindObject
	case typeLong:
		if k == kindNull {
			return true
		}
		_, ok := jsonLong(raw)
		return ok
	case typeStrings:
		if k == kindNull {
			return true
		}
		if k != kindArray {
			return false
		}
		var items []json.RawMessage
		if err := json.Unmarshal(raw, &items); err != nil {
			return false
		}
		for _, item := range items {
			if !typedValue(item, typeString) {
				return false
			}
		}
		return true
	}
	return true
}

// sleepCtx waits d or until ctx ends.
func sleepCtx(ctx context.Context, d time.Duration) error {
	if d <= 0 {
		return ctx.Err()
	}
	t := time.NewTimer(d)
	defer t.Stop()
	select {
	case <-t.C:
		return nil
	case <-ctx.Done():
		return ctx.Err()
	}
}
