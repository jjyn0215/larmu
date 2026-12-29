package auth

import (
	"bytes"
	"context"
	"crypto"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/rsa"
	"crypto/sha256"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/base64"
	"encoding/json"
	"encoding/pem"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"math/big"
	"net/http"
	"net/http/httptest"
	"strings"
	"sync"
	"testing"
	"time"

	"larmu.app/server/internal/httpx"
)

// The keys are made here, once per test binary: no key material is stored or printed.
var (
	testKeysOnce              sync.Once
	signKey1, signKey2, saKey *rsa.PrivateKey
	ecKey                     *ecdsa.PrivateKey
	cert1, cert2, certEC      string
)

func testKeys(t *testing.T) {
	t.Helper()
	testKeysOnce.Do(func() {
		gen := func() *rsa.PrivateKey {
			k, err := rsa.GenerateKey(rand.Reader, 2048)
			if err != nil {
				panic(err)
			}
			return k
		}
		signKey1, signKey2, saKey = gen(), gen(), gen()
		var err error
		if ecKey, err = ecdsa.GenerateKey(elliptic.P256(), rand.Reader); err != nil {
			panic(err)
		}
		cert1, cert2, certEC = selfSigned(signKey1, &signKey1.PublicKey), selfSigned(signKey2, &signKey2.PublicKey), selfSigned(ecKey, &ecKey.PublicKey)
	})
}

func selfSigned(priv crypto.Signer, pub crypto.PublicKey) string {
	tmpl := &x509.Certificate{
		SerialNumber: big.NewInt(1), Subject: pkix.Name{CommonName: "securetoken.system.gserviceaccount.com"},
		NotBefore: time.Unix(0, 0), NotAfter: time.Unix(1, 0), // dates are not checked
	}
	der, err := x509.CreateCertificate(rand.Reader, tmpl, tmpl, pub, priv)
	if err != nil {
		panic(err)
	}
	return string(pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: der}))
}

const project = "larmu-test"

// The verification time: 2026-12-22T00:00:00Z.
var t0 = time.Unix(1797897600, 0).UTC()

func b64(s string) string { return base64.RawURLEncoding.EncodeToString([]byte(s)) }

// rawToken signs header.payload (raw JSON text) with key.
func rawToken(key *rsa.PrivateKey, header, payload string) string {
	signed := b64(header) + "." + b64(payload)
	digest := sha256.Sum256([]byte(signed))
	sig, err := rsa.SignPKCS1v15(rand.Reader, key, crypto.SHA256, digest[:])
	if err != nil {
		panic(err)
	}
	return signed + "." + base64.RawURLEncoding.EncodeToString(sig)
}

func mustJSON(v any) string {
	b, err := json.Marshal(v)
	if err != nil {
		panic(err)
	}
	return string(b)
}

func header(edit func(map[string]any)) string {
	h := map[string]any{"alg": "RS256", "kid": "k1", "typ": "JWT"}
	if edit != nil {
		edit(h)
	}
	return mustJSON(h)
}

func claims(edit func(map[string]any)) string {
	now := t0.Unix()
	c := map[string]any{
		"iss": "https://securetoken.google.com/" + project, "aud": project, "sub": "uid-1", "user_id": "uid-1",
		"exp": now + 3600, "iat": now - 10, "auth_time": now - 20, "email": "a@example.com",
		"firebase": map[string]any{"sign_in_provider": "google.com", "identities": map[string]any{}},
	}
	if edit != nil {
		edit(c)
	}
	return mustJSON(c)
}

func token(editHeader, editClaims func(map[string]any)) string {
	return rawToken(signKey1, header(editHeader), claims(editClaims))
}

type answer struct {
	status int
	header map[string]string
	body   string
}

// fakeGoogle serves the key document, the token endpoint and accounts:lookup.
type fakeGoogle struct {
	t   *testing.T
	srv *httptest.Server

	mu            sync.Mutex
	certs         func(w http.ResponseWriter)
	certFetches   int
	tokenAnswers  []answer // scripted, then 200
	tokenFetches  int
	assertions    []string
	lookups       []answer // scripted, then lookupDefault
	lookupDefault answer
	lookupCalls   int
	lookupBodies  []string
	lookupAuth    []string
	lookupQuota   []string
	redirected    int
}

func newFakeGoogle(t *testing.T) *fakeGoogle {
	testKeys(t)
	g := &fakeGoogle{t: t}
	g.certs = keyDocument("public, max-age=3600, must-revalidate", `{"k1":`+mustJSON(cert1)+`,"k2":`+mustJSON(cert2)+`}`)
	g.lookupDefault = answer{200, nil, `{"kind":"identitytoolkit#GetAccountInfoResponse","users":[{"localId":"uid-1","validSince":"1797890000","disabled":false}]}`}
	mux := http.NewServeMux()
	mux.HandleFunc("GET /certs", func(w http.ResponseWriter, r *http.Request) {
		g.mu.Lock()
		g.certFetches++
		serve := g.certs
		g.mu.Unlock()
		serve(w)
	})
	mux.HandleFunc("POST /token", func(w http.ResponseWriter, r *http.Request) {
		_ = r.ParseForm()
		g.mu.Lock()
		g.tokenFetches++
		g.assertions = append(g.assertions, r.PostForm.Get("assertion"))
		if r.PostForm.Get("grant_type") != "urn:ietf:params:oauth:grant-type:jwt-bearer" {
			g.t.Errorf("grant_type %q", r.PostForm.Get("grant_type"))
		}
		var a answer
		if len(g.tokenAnswers) > 0 {
			a, g.tokenAnswers = g.tokenAnswers[0], g.tokenAnswers[1:]
		} else {
			a = answer{200, nil, fmt.Sprintf(`{"access_token":"at-%d","expires_in":3600,"token_type":"Bearer"}`, g.tokenFetches)}
		}
		g.mu.Unlock()
		write(w, a)
	})
	mux.HandleFunc("POST /v1/projects/"+project+"/accounts:lookup", func(w http.ResponseWriter, r *http.Request) {
		body, _ := io.ReadAll(r.Body)
		g.mu.Lock()
		g.lookupCalls++
		g.lookupBodies = append(g.lookupBodies, string(body))
		g.lookupAuth = append(g.lookupAuth, r.Header.Get("Authorization"))
		g.lookupQuota = append(g.lookupQuota, r.Header.Get("x-goog-user-project"))
		if ct := r.Header.Get("Content-Type"); ct != "application/json; charset=UTF-8" {
			g.t.Errorf("lookup Content-Type %q", ct)
		}
		var a answer
		if len(g.lookups) > 0 {
			a, g.lookups = g.lookups[0], g.lookups[1:]
		} else {
			a = g.lookupDefault
		}
		g.mu.Unlock()
		write(w, a)
	})
	mux.HandleFunc("/elsewhere", func(w http.ResponseWriter, r *http.Request) {
		g.mu.Lock()
		g.redirected++
		g.mu.Unlock()
		write(w, g.lookupDefault)
	})
	g.srv = httptest.NewServer(mux)
	t.Cleanup(g.srv.Close)
	return g
}

func write(w http.ResponseWriter, a answer) {
	for k, v := range a.header {
		w.Header().Set(k, v)
	}
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(a.status)
	_, _ = io.WriteString(w, a.body)
}

func keyDocument(cacheControl, body string) func(http.ResponseWriter) {
	return func(w http.ResponseWriter) {
		if cacheControl != "" {
			w.Header().Set("Cache-Control", cacheControl)
		}
		w.Header().Set("Content-Type", "application/json")
		_, _ = io.WriteString(w, body)
	}
}

func (g *fakeGoogle) counts() (certs, tokens, lookups int) {
	g.mu.Lock()
	defer g.mu.Unlock()
	return g.certFetches, g.tokenFetches, g.lookupCalls
}

func serviceAccountJSON(tokenURI string, edit func(map[string]any)) []byte {
	der, err := x509.MarshalPKCS8PrivateKey(saKey)
	if err != nil {
		panic(err)
	}
	m := map[string]any{
		"type": "service_account", "project_id": "from-credentials", "private_key_id": "sa-key-1",
		"private_key":  string(pem.EncodeToMemory(&pem.Block{Type: "PRIVATE KEY", Bytes: der})),
		"client_email": "firebase-adminsdk@" + project + ".iam.gserviceaccount.com", "client_id": "1234567890",
		"auth_uri": "https://accounts.google.com/o/oauth2/auth", "token_uri": tokenURI,
	}
	if edit != nil {
		edit(m)
	}
	return []byte(mustJSON(m))
}

// rig is a verifier against a fakeGoogle with a settable clock and recorded sleeps.
type rig struct {
	*fakeGoogle
	v      *Firebase
	now    time.Time
	sleeps []time.Duration
	logs   *bytes.Buffer
}

func newRig(t *testing.T, editAccount func(map[string]any)) *rig {
	g := newFakeGoogle(t)
	sa, err := ParseServiceAccount(serviceAccountJSON(g.srv.URL+"/token", editAccount))
	if err != nil {
		t.Fatal(err)
	}
	r := &rig{fakeGoogle: g, now: t0, logs: &bytes.Buffer{}}
	v, err := NewFirebase(FirebaseOptions{
		ProjectID: project, Credentials: sa,
		CertsURL: g.srv.URL + "/certs", LookupURL: g.srv.URL + "/v1/projects/" + project,
		CertsClient: g.srv.Client(), APIClient: g.srv.Client(),
		Now:   func() time.Time { return r.now },
		Sleep: func(_ context.Context, d time.Duration) error { r.sleeps = append(r.sleeps, d); return nil },
		Log:   slog.New(slog.NewTextHandler(r.logs, nil)),
	})
	if err != nil {
		t.Fatal(err)
	}
	r.v = v
	return r
}

// outcome renders a Verify result: "ok" or "<status> <code>".
func outcome(err error) string {
	if err == nil {
		return "ok"
	}
	var e *httpx.Error
	if errors.As(err, &e) {
		return fmt.Sprintf("%d %s", e.Status, e.Code)
	}
	return "unexpected " + err.Error()
}

const (
	ok      = "ok"
	invalid = "401 INVALID_ID_TOKEN"
	expired = "401 ID_TOKEN_EXPIRED"
	revoked = "401 ID_TOKEN_REVOKED"
	unavail = "503 AUTH_UNAVAILABLE"
)

func TestFirebaseVerifies(t *testing.T) {
	r := newRig(t, nil)
	id, err := r.v.Verify(context.Background(), token(nil, nil))
	if err != nil {
		t.Fatal(err)
	}
	if id.Subject != "uid-1" || id.Email == nil || *id.Email != "a@example.com" || id.SignInProvider != "google.com" ||
		!id.AuthTime.Equal(t0.Add(-20*time.Second)) {
		t.Errorf("identity %+v", id)
	}
	if c, tk, l := r.counts(); c != 1 || tk != 1 || l != 1 {
		t.Errorf("fetches certs=%d tokens=%d lookups=%d", c, tk, l)
	}
	if r.lookupBodies[0] != `{"localId":["uid-1"]}` || r.lookupAuth[0] != "Bearer at-1" || r.lookupQuota[0] != "" {
		t.Errorf("lookup request %q %q %q", r.lookupBodies[0], r.lookupAuth[0], r.lookupQuota[0])
	}
	// Keys and the access token are cached; the account is looked up every time.
	if _, err := r.v.Verify(context.Background(), token(nil, nil)); err != nil {
		t.Fatal(err)
	}
	if c, tk, l := r.counts(); c != 1 || tk != 1 || l != 2 {
		t.Errorf("second verification fetched certs=%d tokens=%d lookups=%d", c, tk, l)
	}
	// No email and no firebase claim: a nil e-mail and the provider "unknown" (identityOf).
	id, err = r.v.Verify(context.Background(), token(nil, func(c map[string]any) { delete(c, "email"); delete(c, "firebase") }))
	if err != nil || id.Email != nil || id.SignInProvider != "unknown" {
		t.Errorf("bare token: %+v %v", id, err)
	}
	if strings.Contains(id.String(), "uid-1") {
		t.Errorf("String shows the subject: %s", id)
	}
}

// Everything decided before the signature is answered without fetching a key or calling Google.
func TestFirebaseRefusesBeforeFetching(t *testing.T) {
	r := newRig(t, nil)
	now := t0.Unix()
	set := func(k string, v any) func(map[string]any) { return func(m map[string]any) { m[k] = v } }
	del := func(k string) func(map[string]any) { return func(m map[string]any) { delete(m, k) } }
	rawClaims := func(s string) string { return rawToken(signKey1, header(nil), s) }
	rawHeader := func(s string) string { return rawToken(signKey1, s, claims(nil)) }
	good := token(nil, nil)
	parts := strings.Split(good, ".")
	cases := []struct {
		name, token, want string
	}{
		// validateFormat
		{"empty", "", invalid},
		{"over 4096", good + strings.Repeat("A", 4097-len(good)), invalid},
		{"two parts", parts[0] + "." + parts[1], invalid},
		{"four parts", good + ".AAAA", invalid},
		{"empty part", parts[0] + ".." + parts[2], invalid},
		{"padding", parts[0] + "=." + parts[1] + "." + parts[2], invalid},
		{"standard alphabet", parts[0] + "." + parts[1] + "+." + parts[2], invalid},
		{"base64 length", parts[0] + ".AAAAA." + parts[2], invalid},
		{"not UTF-8", rawToken(signKey1, header(nil), strings.Replace(claims(nil), "a@example.com", "a\xff@example.com", 1)), invalid},
		{"UTF-8 surrogate", rawToken(signKey1, header(nil), strings.Replace(claims(nil), "a@example.com", "a\xed\xa0\x80@example.com", 1)), invalid},
		{"header not an object", rawHeader(`["RS256"]`), invalid},
		{"header null", rawHeader(`null`), invalid},
		{"claims not JSON", rawClaims(`{"sub":`), invalid},
		{"trailing data", rawClaims(claims(nil) + ` {}`), invalid},
		{"alg number", token(set("alg", 256), nil), invalid},
		{"kid null", token(set("kid", nil), nil), invalid},
		{"iss number", token(nil, set("iss", 1)), invalid},
		{"sub object", token(nil, set("sub", map[string]any{})), invalid},
		{"email null", token(nil, set("email", nil)), invalid},
		{"aud number", token(nil, set("aud", 1)), invalid},
		{"aud array with a number", token(nil, set("aud", []any{project, 1})), invalid},
		{"exp quoted", token(nil, set("exp", fmt.Sprint(now+3600))), invalid},
		{"exp fraction", rawClaims(strings.Replace(claims(nil), fmt.Sprintf(`"exp":%d`, now+3600), fmt.Sprintf(`"exp":%d.0`, now+3600), 1)), invalid},
		{"exp exponent", rawClaims(strings.Replace(claims(nil), fmt.Sprintf(`"exp":%d`, now+3600), `"exp":2e9`, 1)), invalid},
		{"exp out of range", rawClaims(strings.Replace(claims(nil), fmt.Sprintf(`"exp":%d`, now+3600), `"exp":9223372036854775808`, 1)), invalid},
		{"exp missing", token(nil, del("exp")), invalid},
		{"iat missing", token(nil, del("iat")), invalid},
		{"auth_time missing", token(nil, del("auth_time")), invalid},
		{"auth_time null", token(nil, set("auth_time", nil)), invalid},
		{"firebase not an object", token(nil, set("firebase", "google.com")), invalid},
		{"sign_in_provider number", token(nil, set("firebase", map[string]any{"sign_in_provider": 1})), invalid},
		{"tenant null", token(nil, set("firebase", map[string]any{"tenant": nil})), invalid},
		// the SDK's typed parse
		{"no alg", token(del("alg"), nil), invalid},
		{"typ number", token(set("typ", 1), nil), invalid},
		{"x5c string", token(set("x5c", "a"), nil), invalid},
		{"crit with a number", token(set("crit", []any{"a", 1}), nil), invalid},
		{"nbf quoted", token(nil, set("nbf", "5")), invalid},
		{"nbf fraction", rawClaims(strings.Replace(claims(nil), `"email"`, `"nbf":1.5,"email"`, 1)), invalid},
		{"jti number", token(nil, set("jti", 7)), invalid},
		{"azp true", token(nil, set("azp", true)), invalid},
		{"nonce array", token(nil, set("nonce", []any{"n"})), invalid},
		{"amr string", token(nil, set("amr", "pwd")), invalid},
		{"amr object", token(nil, set("amr", map[string]any{})), invalid},
		// checkContents, in its order
		{"no kid", token(del("kid"), nil), invalid},
		{"alg RS512", token(set("alg", "RS512"), nil), invalid},
		{"alg none", token(set("alg", "none"), nil), invalid},
		{"other audience", token(nil, set("aud", "other")), invalid},
		{"no audience", token(nil, del("aud")), invalid},
		{"empty audience", token(nil, set("aud", []any{})), invalid},
		{"one audience too many", token(nil, set("aud", []any{project, "other"})), invalid},
		{"other issuer", token(nil, set("iss", "https://securetoken.google.com/other")), invalid},
		{"no issuer", token(nil, del("iss")), invalid},
		{"no subject", token(nil, del("sub")), invalid},
		{"empty subject", token(nil, set("sub", "")), invalid},
		{"subject of 129 UTF-16 units", token(nil, set("sub", strings.Repeat("😀", 64)+"a")), invalid},
		{"expired", token(nil, set("exp", now-301)), expired},
		{"audience beats expiry", token(nil, func(m map[string]any) { m["aud"] = "other"; m["exp"] = now - 301 }), invalid},
		{"subject beats expiry", token(nil, func(m map[string]any) { m["sub"] = ""; m["exp"] = now - 301 }), invalid},
		{"expired beats iat", token(nil, func(m map[string]any) { m["exp"] = now - 301; m["iat"] = now + 400 }), expired},
		{"issued in the future", token(nil, set("iat", now+301)), invalid},
		{"exp wraps negative", token(nil, set("exp", int64(9223372036854775807)-299)), expired},
		// FirebaseRuntimeTest's own inputs, as it writes them (invalidInputIs401WithoutNetwork,
		// sdkTokenParseFailureOnUncheckedClaimIs401WithoutNetwork, malformedClaimsAre401BeforeAnyHttpCall).
		{"kotlin: x times 4097", strings.Repeat("x", 4097), invalid},
		{"kotlin: not-a-jwt", "not-a-jwt", invalid},
		{"kotlin: exp an hour ago", token(nil, set("exp", now-3600)), expired},
		{"kotlin: some-other-project", token(nil, set("aud", "some-other-project")), invalid},
		{"kotlin: HS256", token(set("alg", "HS256"), nil), invalid},
		{"kotlin: nbf x", token(nil, set("nbf", "x")), invalid},
		{"kotlin: wrong.invalid issuer", token(nil, set("iss", "https://wrong.invalid")), invalid},
		{"kotlin: sub x times 129", token(nil, set("sub", strings.Repeat("x", 129))), invalid},
		{"kotlin: iat an hour ahead", token(nil, set("iat", now+3600)), invalid},
		{"kotlin: iat not-a-number", token(nil, set("iat", "not-a-number")), invalid},
		{"kotlin: auth_time not-a-number", token(nil, set("auth_time", "not-a-number")), invalid},
		{"kotlin: firebase invalid", token(nil, set("firebase", "invalid")), invalid},
		{"kotlin: aud 123", token(nil, set("aud", 123)), invalid},
		{"kotlin: email 123", token(nil, set("email", 123)), invalid},
		{"kotlin: e30.e30.AA", "e30.e30.AA", invalid},
		{"kotlin: W10.e30.AA", "W10.e30.AA", invalid},
		{"kotlin: ew.e30.AA", "ew.e30.AA", invalid},
		{"kotlin: e30.ew.AA", "e30.ew.AA", invalid},
		{"kotlin: _w.e30.AA", "_w.e30.AA", invalid},
		{"kotlin: e30.e30.!", "e30.e30.!", invalid},
	}
	for _, c := range cases {
		_, err := r.v.Verify(context.Background(), c.token)
		if got := outcome(err); got != c.want {
			t.Errorf("%s: %s, want %s", c.name, got, c.want)
		}
	}
	if c, tk, l := r.counts(); c != 0 || tk != 0 || l != 0 {
		t.Errorf("refusals reached Google: certs=%d tokens=%d lookups=%d", c, tk, l)
	}
}

// Values the SDK binds without complaint go on to the signature.
func TestFirebaseTolerates(t *testing.T) {
	r := newRig(t, nil)
	now := t0.Unix()
	set := func(k string, v any) func(map[string]any) { return func(m map[string]any) { m[k] = v } }
	cases := []struct {
		name  string
		token string
	}{
		{"aud list", token(nil, set("aud", []any{project, project}))},
		{"subject of 128 UTF-16 units", token(nil, set("sub", strings.Repeat("😀", 64)))},
		{"jti object (bound to an empty String)", token(nil, set("jti", map[string]any{"a": 1}))},
		{"nbf null", token(nil, set("nbf", nil))},
		{"nbf far future (not checked)", token(nil, set("nbf", now+86400))},
		{"amr list with null", token(nil, set("amr", []any{"pwd", nil}))},
		{"unknown header member", token(set("x5t#S256", 5), nil)},
		{"typ other", token(set("typ", "at+jwt"), nil)},
		{"kid of no key", token(set("kid", "unknown"), nil)},
		{"repeated claim, last wins", rawToken(signKey1, header(nil), strings.Replace(claims(nil), `"aud":"`+project+`"`, `"aud":"other","aud":"`+project+`"`, 1))},
		{"nbf -0", rawToken(signKey1, header(nil), strings.Replace(claims(nil), `"email"`, `"nbf":-0,"email"`, 1))},
	}
	for _, c := range cases {
		// The fake answers the same user for any uid (the SDK does not compare localId with sub either).
		_, err := r.v.Verify(context.Background(), c.token)
		if got := outcome(err); got != ok {
			t.Errorf("%s: %s", c.name, got)
		}
	}
}

func TestFirebaseTimeBoundaries(t *testing.T) {
	r := newRig(t, nil)
	exp, iat := t0.Unix()+100, t0.Unix()-100
	tok := token(nil, func(m map[string]any) { m["exp"] = exp; m["iat"] = iat })
	cases := []struct {
		at   time.Time
		want string
	}{
		{time.UnixMilli((exp + 300) * 1000), ok}, // now <= (exp + 300) * 1000
		{time.UnixMilli((exp+300)*1000 + 1), expired},
		{time.UnixMilli((iat - 300) * 1000), ok}, // now >= (iat - 300) * 1000
		{time.UnixMilli((iat-300)*1000 - 1), invalid},
	}
	for _, c := range cases {
		r.now = c.at
		// Keep the key cache fresh across the jumps.
		r.v.keys.expiresMs = c.at.UnixMilli() + 3600_000
		if got := outcome(func() error { _, err := r.v.Verify(context.Background(), tok); return err }()); got != c.want {
			t.Errorf("at %v: %s, want %s", c.at.UTC(), got, c.want)
		}
	}
}

func TestFirebaseSignature(t *testing.T) {
	testKeys(t) // the table below holds certificates
	rsa1, rsa2, ec := mustJSON(cert1), mustJSON(cert2), mustJSON(certEC)
	cases := []struct {
		name, doc, token, want string
	}{
		{"signed by the first key", `{"k1":` + rsa1 + `,"k2":` + rsa2 + `}`, token(nil, nil), ok},
		{"signed by the second key, kid names the first", `{"k1":` + rsa1 + `,"k2":` + rsa2 + `}`,
			rawToken(signKey2, header(nil), claims(nil)), ok},
		{"signed by no listed key", `{"k2":` + rsa2 + `}`, token(nil, nil), invalid},
		{"no keys at all", `{}`, token(nil, nil), invalid},
		{"repeated name keeps both keys", `{"k":` + rsa2 + `,"k":` + rsa1 + `}`, token(nil, nil), ok},
		{"signature of the wrong length", `{"k1":` + rsa1 + `}`, token(nil, nil)[:len(token(nil, nil))-4], invalid},
		{"signature over other content", `{"k1":` + rsa1 + `}`,
			strings.Join(append(strings.Split(token(nil, nil), ".")[:2], strings.Split(token(nil, func(m map[string]any) { m["sub"] = "x" }), ".")[2]), "."), invalid},
		{"a non-RSA key before the signer", `{"e":` + ec + `,"k1":` + rsa1 + `}`, token(nil, nil), unavail},
		{"a non-RSA key after the signer", `{"k1":` + rsa1 + `,"e":` + ec + `}`, token(nil, nil), ok},
		// The SDK stops at the closing brace; Go fails the fetch (README 알려진 차이 16).
		{"trailing data after the document", `{"k1":` + rsa1 + `} trailing`, token(nil, nil), unavail},
	}
	for _, c := range cases {
		r := newRig(t, nil)
		r.certs = keyDocument("max-age=3600", c.doc)
		_, err := r.v.Verify(context.Background(), c.token)
		if got := outcome(err); got != c.want {
			t.Errorf("%s: %s, want %s", c.name, got, c.want)
		}
		if c.want == invalid {
			if _, _, l := r.counts(); l != 0 {
				t.Errorf("%s: looked the account up after a bad signature", c.name)
			}
		}
	}
}

func TestFirebaseKeyFetchFailures(t *testing.T) {
	testKeys(t) // the table below holds certificates
	cases := []struct {
		name  string
		serve func(http.ResponseWriter)
	}{
		{"status 500", func(w http.ResponseWriter) { w.WriteHeader(500) }},
		{"status 304", func(w http.ResponseWriter) { w.WriteHeader(304) }},
		{"empty body", keyDocument("max-age=60", ``)},
		{"an array", keyDocument("max-age=60", `[]`)},
		{"a number value", keyDocument("max-age=60", `{"k":5}`)},
		{"an object value", keyDocument("max-age=60", `{"k":{}}`)},
		{"not PEM", keyDocument("max-age=60", `{"k":"MIIB"}`)},
		{"a PEM key, not a certificate", keyDocument("max-age=60", `{"k":"-----BEGIN PUBLIC KEY-----\nAAAA\n-----END PUBLIC KEY-----\n"}`)},
		{"kotlin: not-a-certificate", keyDocument("max-age=60", `{"test":"not-a-certificate"}`)}, // publicKeyInvalidCertificateIs503
		{"truncated", keyDocument("max-age=60", `{"k1":`+mustJSON(cert1))},
		// The bound counts the whole body: a good object followed by whitespace past 1 MiB fails.
		{"one byte over 1 MiB", keyDocument("max-age=60", padded(maxKeyDocument+1))},
		{"two bytes over 1 MiB", keyDocument("max-age=60", padded(maxKeyDocument+2))},
		{"content after the object", keyDocument("max-age=60", goodDocument()+"x")},
		{"a second object", keyDocument("max-age=60", goodDocument()+"{}")},
		{"a comma after the object", keyDocument("max-age=60", goodDocument()+",")},
		{"a brace after whitespace", keyDocument("max-age=60", goodDocument()+" \n}")},
		{"content after the whitespace padding", keyDocument("max-age=60", padded(maxKeyDocument-1)+"x")},
		{"max-age out of range", keyDocument("max-age=9223372036854775808", `{}`)},
		{"unreadable Age", func(w http.ResponseWriter) {
			w.Header().Set("Age", "soon")
			keyDocument("max-age=60", `{}`)(w)
		}},
	}
	for _, c := range cases {
		r := newRig(t, nil)
		r.certs = c.serve
		_, err := r.v.Verify(context.Background(), token(nil, nil))
		if got := outcome(err); got != unavail {
			t.Errorf("%s: %s, want %s", c.name, got, unavail)
		}
		// Nothing is cached from a failed fetch: the next verification fetches again and succeeds.
		r.certs = keyDocument("max-age=3600", `{"k1":`+mustJSON(cert1)+`}`)
		_, err = r.v.Verify(context.Background(), token(nil, nil))
		if got := outcome(err); got != ok {
			t.Errorf("%s, then a good document: %s", c.name, got)
		}
		if certs, _, _ := r.counts(); certs != 2 {
			t.Errorf("%s: %d key fetches, want 2", c.name, certs)
		}
		if strings.Contains(r.logs.String(), "BEGIN") || !strings.Contains(r.logs.String(), "CERTIFICATE_FETCH_FAILED") {
			t.Errorf("%s: log %q", c.name, r.logs.String())
		}
	}
	// An unreachable key server.
	r := newRig(t, nil)
	r.v.keys.url = "http://127.0.0.1:1/certs"
	if got := outcome(func() error { _, err := r.v.Verify(context.Background(), token(nil, nil)); return err }()); got != unavail {
		t.Errorf("unreachable: %s", got)
	}
}

// goodDocument is a key document with cert1 (made after the test keys are).
func goodDocument() string {
	if cert1 == "" {
		panic("goodDocument before testKeys")
	}
	return `{"k1":` + mustJSON(cert1) + `}`
}

// padded is goodDocument followed by whitespace to n bytes.
func padded(n int) string {
	return goodDocument() + strings.Repeat(" \t\r\n", n)[:n-len(goodDocument())]
}

// A document of exactly 1 MiB, and whitespace after the object, are read.
func TestFirebaseKeyDocumentBound(t *testing.T) {
	testKeys(t)
	for _, body := range []string{padded(maxKeyDocument), goodDocument() + "\n", " \n" + goodDocument() + " "} {
		r := newRig(t, nil)
		r.certs = keyDocument("max-age=3600", body)
		_, err := r.v.Verify(context.Background(), token(nil, nil))
		if got := outcome(err); got != ok {
			t.Errorf("document of %d bytes: %s", len(body), got)
		}
	}
	if n := len(padded(maxKeyDocument + 2)); n != 1048578 {
		t.Fatalf("padded: %d bytes", n)
	}
}

func TestCacheSeconds(t *testing.T) {
	cases := []struct {
		cacheControl []string
		age          []string
		want         int64
		fails        bool
	}{
		{nil, nil, 0, false},
		{[]string{"public, max-age=600, must-revalidate"}, nil, 600, false},
		{[]string{"max-age=600"}, []string{"100"}, 500, false},
		{[]string{"max-age=600"}, []string{"+100"}, 500, false},
		{[]string{"max-age=600"}, []string{"-100"}, 700, false},
		{[]string{"max-age=600"}, []string{"700"}, 0, false},
		{[]string{"max-age=600"}, []string{"100", "300"}, 500, false},
		{[]string{" max-age = 60 "}, nil, 60, false},
		{[]string{"\x0bmax-age=60\x0b"}, nil, 60, false},
		{[]string{"MAX-AGE=60"}, nil, 0, false},
		{[]string{"max-age=60s"}, nil, 0, false},
		{[]string{`max-age="60"`}, nil, 0, false},
		{[]string{"max-age=-1"}, nil, 0, false},
		{[]string{"s-maxage=10, max-age=1, max-age=2"}, nil, 1, false},
		{[]string{"no-store", "max-age=60"}, nil, 0, false},
		{[]string{"max-age=0060"}, nil, 60, false},
		{[]string{"max-age=9223372036854775807"}, nil, 9223372036854775807, false},
		{[]string{"max-age=9223372036854775808"}, nil, 0, true},
		{[]string{"max-age=60"}, []string{"1.5"}, 0, true},
		{[]string{"max-age=60"}, []string{" 5"}, 0, true},
	}
	for _, c := range cases {
		h := http.Header{}
		for _, v := range c.cacheControl {
			h.Add("Cache-Control", v)
		}
		for _, v := range c.age {
			h.Add("Age", v)
		}
		got, err := cacheSeconds(h)
		if (err != nil) != c.fails || got != c.want {
			t.Errorf("Cache-Control %q Age %q: %d %v, want %d (fails %v)", c.cacheControl, c.age, got, err, c.want, c.fails)
		}
	}
}

// The keys are fetched again once now + 5 minutes passes now(fetch) + max-age − Age.
func TestFirebaseKeyRefresh(t *testing.T) {
	r := newRig(t, nil)
	r.certs = func(w http.ResponseWriter) {
		w.Header().Set("Age", "100")
		keyDocument("public, max-age=600", `{"k1":`+mustJSON(cert1)+`}`)(w)
	}
	verify := func(at time.Time) {
		t.Helper()
		r.now = at
		tok := token(nil, func(m map[string]any) {
			m["exp"], m["iat"], m["auth_time"] = at.Unix()+3600, at.Unix(), at.Unix()
		})
		if _, err := r.v.Verify(context.Background(), tok); err != nil {
			t.Fatalf("at %v: %v", at, err)
		}
	}
	verify(t0)
	verify(t0.Add(200 * time.Second)) // 200 s + 300 s = 500 s: not past the expiry
	if c, _, _ := r.counts(); c != 1 {
		t.Errorf("refetched at the expiry boundary: %d", c)
	}
	verify(t0.Add(200*time.Second + time.Millisecond))
	if c, _, _ := r.counts(); c != 2 {
		t.Errorf("not refetched past the boundary: %d", c)
	}
	// No Cache-Control: max-age 0, so every verification fetches.
	r.certs = keyDocument("", `{"k1":`+mustJSON(cert1)+`}`)
	verify(t0.Add(time.Hour))
	verify(t0.Add(time.Hour))
	if c, _, _ := r.counts(); c != 4 {
		t.Errorf("without max-age: %d fetches, want 4", c)
	}
}

func TestFirebaseAccountLookup(t *testing.T) {
	iat := t0.Unix() - 10
	user := func(fields string) answer {
		return answer{200, nil, `{"users":[{"localId":"uid-1"` + fields + `}]}`}
	}
	notFound := func(status int, message string) answer {
		return answer{status, nil, `{"error":{"code":` + fmt.Sprint(status) + `,"message":` + mustJSON(message) + `}}`}
	}
	unavailable := answer{503, nil, `{"error":{"code":503,"message":"UNAVAILABLE"}}`}
	cases := []struct {
		name    string
		answers []answer
		want    string
		calls   int
		sleeps  []time.Duration
		tokens  int
	}{
		{"active user", []answer{user(``)}, ok, 1, nil, 1},
		{"validSince equals iat", []answer{user(`,"validSince":"` + fmt.Sprint(iat) + `"`)}, ok, 1, nil, 1},
		{"validSince after iat", []answer{user(`,"validSince":"` + fmt.Sprint(iat+1) + `"`)}, revoked, 1, nil, 1},
		{"validSince as a number", []answer{user(`,"validSince":` + fmt.Sprint(iat+1))}, revoked, 1, nil, 1},
		{"validSince with a sign", []answer{user(`,"validSince":"+` + fmt.Sprint(iat+1) + `"`)}, revoked, 1, nil, 1},
		{"validSince wraps", []answer{user(`,"validSince":"9223372036854776"`)}, ok, 1, nil, 1}, // ×1000 overflows negative
		{"disabled", []answer{user(`,"disabled":true`)}, revoked, 1, nil, 1},
		{"disabled as TRUE", []answer{user(`,"disabled":"TRUE"`)}, revoked, 1, nil, 1},
		{"disabled as yes", []answer{user(`,"disabled":"yes"`)}, ok, 1, nil, 1},
		{"disabled beats validSince", []answer{user(`,"disabled":true,"validSince":"0"`)}, revoked, 1, nil, 1},
		{"no users", []answer{{200, nil, `{"kind":"identitytoolkit#GetAccountInfoResponse"}`}}, invalid, 1, nil, 1},
		{"users null", []answer{{200, nil, `{"users":null}`}}, invalid, 1, nil, 1},
		{"users empty", []answer{{200, nil, `{"users":[]}`}}, invalid, 1, nil, 1},
		{"users an object", []answer{{200, nil, `{"users":{}}`}}, unavail, 1, nil, 1},
		{"a user that is not an object", []answer{{200, nil, `{"users":[{"localId":"uid-1"},5]}`}}, unavail, 1, nil, 1},
		{"empty localId", []answer{{200, nil, `{"users":[{"localId":""}]}`}}, unavail, 1, nil, 1},
		{"no localId", []answer{{200, nil, `{"users":[{}]}`}}, unavail, 1, nil, 1},
		{"validSince unreadable", []answer{user(`,"validSince":"soon"`)}, unavail, 1, nil, 1},
		{"validSince null", []answer{user(`,"validSince":null`)}, unavail, 1, nil, 1},
		{"validSince fraction", []answer{user(`,"validSince":1.5`)}, unavail, 1, nil, 1},
		{"disabled null", []answer{user(`,"disabled":null`)}, unavail, 1, nil, 1},
		{"disabled number", []answer{user(`,"disabled":1`)}, unavail, 1, nil, 1},
		{"not JSON", []answer{{200, nil, `<html>`}}, unavail, 1, nil, 1},
		{"400 USER_NOT_FOUND", []answer{notFound(400, "USER_NOT_FOUND")}, invalid, 1, nil, 1},
		{"404 USER_NOT_FOUND with detail", []answer{notFound(404, "USER_NOT_FOUND : no user")}, invalid, 1, nil, 1},
		{"400 padded code with a colon", []answer{notFound(400, " USER_NOT_FOUND\t: x")}, invalid, 1, nil, 1},
		{"400 padded code without a colon", []answer{notFound(400, "USER_NOT_FOUND ")}, unavail, 1, nil, 1},
		{"500 USER_NOT_FOUND", []answer{notFound(500, "USER_NOT_FOUND")}, unavail, 1, nil, 1},
		{"400 another code", []answer{notFound(400, "INVALID_ID_TOKEN")}, unavail, 1, nil, 1},
		{"400 not JSON", []answer{{400, nil, `bad`}}, unavail, 1, nil, 1},
		{"400 message not a string", []answer{{400, nil, `{"error":{"message":5}}`}}, unavail, 1, nil, 1},
		{"403", []answer{notFound(403, "PERMISSION_DENIED")}, unavail, 1, nil, 1},
		{"503 four times then an answer", []answer{unavailable, unavailable, unavailable, unavailable, user(``)}, ok, 5,
			[]time.Duration{500 * time.Millisecond, time.Second, 2 * time.Second, 4 * time.Second}, 1},
		{"503 five times", []answer{unavailable, unavailable, unavailable, unavailable, unavailable}, unavail, 5,
			[]time.Duration{500 * time.Millisecond, time.Second, 2 * time.Second, 4 * time.Second}, 1},
		{"503 with Retry-After 2", []answer{{503, map[string]string{"Retry-After": "2"}, ``}, user(``)}, ok, 2,
			[]time.Duration{2 * time.Second}, 1},
		{"503 with Retry-After 60", []answer{{503, map[string]string{"Retry-After": "60"}, ``}, user(``)}, ok, 2,
			[]time.Duration{60 * time.Second}, 1},
		{"503 with Retry-After 61: no retry", []answer{{503, map[string]string{"Retry-After": "61"}, ``}}, unavail, 1, nil, 1},
		{"503 with Retry-After 0: the back-off", []answer{{503, map[string]string{"Retry-After": "0"}, ``}, user(``)}, ok, 2,
			[]time.Duration{500 * time.Millisecond}, 1},
		{"503 with an unreadable Retry-After", []answer{{503, map[string]string{"Retry-After": "later"}, ``}, user(``)}, ok, 2,
			[]time.Duration{500 * time.Millisecond}, 1},
		{"503 with a Retry-After date", []answer{{503, map[string]string{"Retry-After": t0.Add(10 * time.Second).Format(http.TimeFormat)}, ``}, user(``)}, ok, 2,
			[]time.Duration{10 * time.Second}, 1},
		{"Retry-After does not advance the back-off", []answer{{503, map[string]string{"Retry-After": "3"}, ``}, unavailable, user(``)}, ok, 3,
			[]time.Duration{3 * time.Second, 500 * time.Millisecond}, 1},
		{"500 is not retried", []answer{{500, nil, ``}}, unavail, 1, nil, 1},
		{"401: a new access token and a retry", []answer{{401, nil, ``}, user(``)}, ok, 2, nil, 2},
		{"401 with a Bearer challenge without invalid_token", []answer{{401, map[string]string{"WWW-Authenticate": `Bearer realm="x"`}, ``}}, unavail, 1, nil, 1},
		{"401 with a bare Bearer challenge", []answer{{401, map[string]string{"WWW-Authenticate": `Bearer`}, ``}}, unavail, 1, nil, 1},
		{"401 with invalid_token", []answer{{401, map[string]string{"WWW-Authenticate": `Bearer realm="x", error="invalid_token"`}, ``}, user(``)}, ok, 2, nil, 2},
		{"403 with invalid_token refreshes too", []answer{{403, map[string]string{"WWW-Authenticate": `Bearer error=invalid_token`}, ``}, user(``)}, ok, 2, nil, 2},
		{"401 forever", []answer{{401, nil, ``}, {401, nil, ``}, {401, nil, ``}, {401, nil, ``}, {401, nil, ``}}, unavail, 5, nil, 5},
		{"a redirect is not followed", []answer{{307, map[string]string{"Location": "/elsewhere"}, ``}}, unavail, 1, nil, 1},
	}
	for _, c := range cases {
		r := newRig(t, nil)
		r.lookups = c.answers
		r.lookupDefault = answer{599, nil, `unexpected call`}
		_, err := r.v.Verify(context.Background(), token(nil, nil))
		_, tokens, calls := r.counts()
		if got := outcome(err); got != c.want || calls != c.calls || tokens != c.tokens || fmt.Sprint(r.sleeps) != fmt.Sprint(c.sleeps) {
			t.Errorf("%s: %s after %d calls, %d tokens, sleeps %v; want %s, %d, %d, %v", c.name, got, calls, tokens, r.sleeps, c.want, c.calls, c.tokens, c.sleeps)
		}
		if r.redirected != 0 {
			t.Errorf("%s: followed a redirect", c.name)
		}
		if strings.Contains(r.logs.String(), "at-") || strings.Contains(r.logs.String(), "uid-1") {
			t.Errorf("%s: the log shows a token or the subject: %q", c.name, r.logs.String())
		}
	}
	// An unreachable Identity Toolkit is not retried.
	r := newRig(t, nil)
	r.v.lookup.url = "http://127.0.0.1:1/accounts:lookup"
	if got := outcome(func() error { _, err := r.v.Verify(context.Background(), token(nil, nil)); return err }()); got != unavail {
		t.Errorf("unreachable: %s", got)
	}
	if len(r.sleeps) != 0 {
		t.Errorf("unreachable: retried %v", r.sleeps)
	}
}

func TestFirebaseAccessToken(t *testing.T) {
	r := newRig(t, func(m map[string]any) { m["quota_project_id"] = "quota-1" })
	if _, err := r.v.Verify(context.Background(), token(nil, nil)); err != nil {
		t.Fatal(err)
	}
	if r.lookupQuota[0] != "quota-1" {
		t.Errorf("x-goog-user-project %q", r.lookupQuota[0])
	}
	// The assertion: RS256 by the service-account key, kid private_key_id, aud Google's token URI even though
	// token_uri points elsewhere, the Firebase scopes, one hour.
	parts := strings.Split(r.assertions[0], ".")
	if len(parts) != 3 {
		t.Fatalf("assertion has %d parts", len(parts))
	}
	digest := sha256.Sum256([]byte(parts[0] + "." + parts[1]))
	sig, _ := base64.RawURLEncoding.DecodeString(parts[2])
	if rsa.VerifyPKCS1v15(&saKey.PublicKey, crypto.SHA256, digest[:], sig) != nil {
		t.Error("assertion not signed by the service-account key")
	}
	var h, p map[string]any
	hb, _ := base64.RawURLEncoding.DecodeString(parts[0])
	pb, _ := base64.RawURLEncoding.DecodeString(parts[1])
	_ = json.Unmarshal(hb, &h)
	_ = json.Unmarshal(pb, &p)
	if h["alg"] != "RS256" || h["typ"] != "JWT" || h["kid"] != "sa-key-1" {
		t.Errorf("assertion header %v", h)
	}
	wantScope := "https://www.googleapis.com/auth/firebase.database https://www.googleapis.com/auth/userinfo.email " +
		"https://www.googleapis.com/auth/identitytoolkit https://www.googleapis.com/auth/devstorage.full_control " +
		"https://www.googleapis.com/auth/cloud-platform https://www.googleapis.com/auth/datastore"
	if p["iss"] != "firebase-adminsdk@"+project+".iam.gserviceaccount.com" || p["aud"] != "https://oauth2.googleapis.com/token" ||
		p["scope"] != wantScope || p["iat"] != float64(t0.Unix()) || p["exp"] != float64(t0.Unix()+3600) || p["sub"] != nil {
		t.Errorf("assertion payload %v", p)
	}

	verifyAt := func(at time.Time) string {
		r.now = at
		r.v.keys.expiresMs = at.UnixMilli() + 3600_000
		tok := token(nil, func(m map[string]any) { m["exp"], m["iat"] = at.Unix()+3600, at.Unix() })
		r.lookupDefault = answer{200, nil, `{"users":[{"localId":"uid-1"}]}`}
		_, err := r.v.Verify(context.Background(), tok)
		return outcome(err)
	}
	// Reused while more than 3 min 45 s are left (expires_in 3600).
	if got := verifyAt(t0.Add(56*time.Minute + 14*time.Second)); got != ok {
		t.Fatal(got)
	}
	if _, tk, _ := r.counts(); tk != 1 {
		t.Errorf("refreshed early: %d", tk)
	}
	if got := verifyAt(t0.Add(56*time.Minute + 15*time.Second)); got != ok {
		t.Fatal(got)
	}
	if _, tk, _ := r.counts(); tk != 2 || r.lookupAuth[len(r.lookupAuth)-1] != "Bearer at-2" {
		t.Errorf("not refreshed at the margin: %d tokens, %q", tk, r.lookupAuth[len(r.lookupAuth)-1])
	}
	// A failed refresh with more than 3 min left keeps the old token; with less, the call fails.
	base := t0.Add(56*time.Minute + 15*time.Second) // at-2 expires at base + 1 h
	r.tokenAnswers = []answer{{400, nil, `{"error":"invalid_grant"}`}}
	if got := verifyAt(base.Add(56*time.Minute + 30*time.Second)); got != ok || r.lookupAuth[len(r.lookupAuth)-1] != "Bearer at-2" {
		t.Errorf("stale token not kept: %s %q", got, r.lookupAuth[len(r.lookupAuth)-1])
	}
	r.tokenAnswers = []answer{{400, nil, `{"error":"invalid_grant"}`}}
	if got := verifyAt(base.Add(57 * time.Minute)); got != unavail {
		t.Errorf("expired token used: %s", got)
	}
}

func TestFirebaseTokenEndpoint(t *testing.T) {
	cases := []struct {
		name    string
		answers []answer
		want    string
		fetches int
		sleeps  []time.Duration
	}{
		{"500 then a token", []answer{{500, nil, ``}}, ok, 2, []time.Duration{time.Second}},
		{"408, 429, 503 then a token", []answer{{408, nil, ``}, {429, nil, ``}, {503, nil, ``}}, ok, 4,
			[]time.Duration{time.Second, 2 * time.Second, 4 * time.Second}},
		{"503 four times", []answer{{503, nil, ``}, {503, nil, ``}, {503, nil, ``}, {503, nil, ``}}, unavail, 4,
			[]time.Duration{time.Second, 2 * time.Second, 4 * time.Second}},
		{"400 is not retried", []answer{{400, nil, `{"error":"invalid_grant"}`}}, unavail, 1, nil},
		{"502 is not retried", []answer{{502, nil, ``}}, unavail, 1, nil},
		{"no access_token", []answer{{200, nil, `{"expires_in":3600}`}}, unavail, 1, nil},
		{"expires_in quoted", []answer{{200, nil, `{"access_token":"x","expires_in":"3600"}`}}, unavail, 1, nil},
		{"expires_in beyond int32", []answer{{200, nil, `{"access_token":"x","expires_in":2147483648}`}}, unavail, 1, nil},
		{"not JSON", []answer{{200, nil, `x`}}, unavail, 1, nil},
	}
	for _, c := range cases {
		r := newRig(t, nil)
		r.tokenAnswers = c.answers
		_, err := r.v.Verify(context.Background(), token(nil, nil))
		_, tokens, _ := r.counts()
		if got := outcome(err); got != c.want || tokens != c.fetches || fmt.Sprint(r.sleeps) != fmt.Sprint(c.sleeps) {
			t.Errorf("%s: %s after %d fetches, sleeps %v; want %s, %d, %v", c.name, got, tokens, r.sleeps, c.want, c.fetches, c.sleeps)
		}
		if strings.Contains(r.logs.String(), "invalid_grant") {
			t.Errorf("%s: the log shows the token endpoint's answer", c.name)
		}
	}
}

func TestParseServiceAccount(t *testing.T) {
	testKeys(t)
	good := serviceAccountJSON("", nil)
	sa, err := ParseServiceAccount(good)
	if err != nil {
		t.Fatal(err)
	}
	if sa.TokenURI != "https://oauth2.googleapis.com/token" || sa.ProjectID != "from-credentials" || sa.PrivateKeyID != "sa-key-1" {
		t.Errorf("parsed %+v", sa)
	}
	if strings.Contains(fmt.Sprintf("%v %+v %#v", sa, sa, sa), "PRIVATE") {
		t.Error("formatting shows the key")
	}
	ecDER, _ := x509.MarshalPKCS8PrivateKey(ecKey)
	pkcs1 := string(pem.EncodeToMemory(&pem.Block{Type: "RSA PRIVATE KEY", Bytes: x509.MarshalPKCS1PrivateKey(saKey)}))
	set := func(k string, v any) func(map[string]any) { return func(m map[string]any) { m[k] = v } }
	del := func(k string) func(map[string]any) { return func(m map[string]any) { delete(m, k) } }
	bad := map[string]func(map[string]any){
		"no type":            del("type"),
		"user credentials":   set("type", "authorized_user"),
		"no client_id":       del("client_id"),
		"no client_email":    del("client_email"),
		"no private_key_id":  del("private_key_id"),
		"no private_key":     del("private_key"),
		"client_id number":   set("client_id", 5),
		"PKCS#1 key":         set("private_key", pkcs1),
		"EC key":             set("private_key", string(pem.EncodeToMemory(&pem.Block{Type: "PRIVATE KEY", Bytes: ecDER}))),
		"not PEM":            set("private_key", "secret-material"),
		"relative token_uri": set("token_uri", "/token"),
		"other universe":     set("universe_domain", "example.com"),
	}
	for name, edit := range bad {
		_, err := ParseServiceAccount(serviceAccountJSON("", edit))
		if err == nil {
			t.Errorf("%s: accepted", name)
			continue
		}
		if strings.Contains(err.Error(), "secret-material") || strings.Contains(err.Error(), "BEGIN") {
			t.Errorf("%s: the error quotes the file: %v", name, err)
		}
	}
	if _, err := ParseServiceAccount([]byte(`[]`)); err == nil {
		t.Error("an array accepted")
	}
	if _, err := ParseServiceAccount(serviceAccountJSON("", set("universe_domain", "googleapis.com"))); err != nil {
		t.Errorf("default universe refused: %v", err)
	}
}

func TestResolveProjectID(t *testing.T) {
	env := map[string]string{}
	getenv := func(k string) string { return env[k] }
	sa := &ServiceAccount{ProjectID: "from-file"}
	if got := ResolveProjectID("explicit", sa, getenv); got != "explicit" {
		t.Error(got)
	}
	if got := ResolveProjectID("", sa, getenv); got != "from-file" {
		t.Error(got)
	}
	env["GCLOUD_PROJECT"] = "gcloud"
	if got := ResolveProjectID("", &ServiceAccount{}, getenv); got != "gcloud" {
		t.Error(got)
	}
	env["GOOGLE_CLOUD_PROJECT"] = "google-cloud"
	if got := ResolveProjectID("", &ServiceAccount{}, getenv); got != "google-cloud" {
		t.Error(got)
	}
	if got := ResolveProjectID("", &ServiceAccount{}, func(string) string { return "" }); got != "" {
		t.Error(got)
	}
	if _, err := NewFirebase(FirebaseOptions{Credentials: sa}); err == nil {
		t.Error("no project accepted")
	}
	if _, err := NewFirebase(FirebaseOptions{ProjectID: "p"}); err == nil {
		t.Error("no credentials accepted")
	}
}

// A cancelled request stops the retries.
func TestFirebaseCancelled(t *testing.T) {
	r := newRig(t, nil)
	r.lookups = []answer{{503, nil, ``}, {503, nil, ``}}
	ctx, cancel := context.WithCancel(context.Background())
	r.v.lookup.sleep = func(context.Context, time.Duration) error { cancel(); return context.Canceled }
	if got := outcome(func() error { _, err := r.v.Verify(ctx, token(nil, nil)); return err }()); got != unavail {
		t.Errorf("cancelled: %s", got)
	}
	if _, _, l := r.counts(); l != 1 {
		t.Errorf("retried after cancel: %d", l)
	}
}

// TestFirebaseNetworkFailures (FirebaseRuntimeTest.kt publicKeyTimeoutIs503, userLookupNetworkFailureIs503,
// userLookupTimeoutIs503): a key server or an Identity Toolkit that cannot be reached, or that does not answer within the
// client's time limit (20 seconds in the server, a fraction here), is 503 AUTH_UNAVAILABLE; neither is retried, and the
// log names neither the token nor the subject.
func TestFirebaseNetworkFailures(t *testing.T) {
	// It reads the body first: the server notices the client going away (and ends the request's context) only then.
	hanging := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		_, _ = io.Copy(io.Discard, r.Body)
		<-r.Context().Done()
	}))
	t.Cleanup(hanging.Close)
	for _, c := range []struct {
		name         string
		keys, lookup string // "" keeps the fake's
	}{
		{"keys refused", "http://127.0.0.1:1/certs", ""},
		{"keys time out", hanging.URL + "/certs", ""},
		{"lookup refused", "", "http://127.0.0.1:1/accounts:lookup"},
		{"lookup times out", "", hanging.URL + "/accounts:lookup"},
	} {
		g := newFakeGoogle(t)
		sa, err := ParseServiceAccount(serviceAccountJSON(g.srv.URL+"/token", nil))
		if err != nil {
			t.Fatal(err)
		}
		var sleeps []time.Duration
		logs := &bytes.Buffer{}
		client := &http.Client{Timeout: 300 * time.Millisecond}
		v, err := NewFirebase(FirebaseOptions{
			ProjectID: project, Credentials: sa,
			CertsURL: g.srv.URL + "/certs", LookupURL: g.srv.URL + "/v1/projects/" + project,
			CertsClient: client, APIClient: client,
			Now:   func() time.Time { return t0 },
			Sleep: func(_ context.Context, d time.Duration) error { sleeps = append(sleeps, d); return nil },
			Log:   slog.New(slog.NewTextHandler(logs, nil)),
		})
		if err != nil {
			t.Fatal(err)
		}
		if c.keys != "" {
			v.keys.url = c.keys
		}
		if c.lookup != "" {
			v.lookup.url = c.lookup
		}
		tok := token(nil, nil)
		started := time.Now()
		_, err = v.Verify(context.Background(), tok)
		if got := outcome(err); got != unavail {
			t.Errorf("%s: %s, want %s", c.name, got, unavail)
		}
		if took := time.Since(started); took > 5*time.Second {
			t.Errorf("%s: took %s", c.name, took)
		}
		if len(sleeps) != 0 {
			t.Errorf("%s: retried %v", c.name, sleeps)
		}
		if strings.Contains(logs.String(), tok) || strings.Contains(logs.String(), "uid-1") {
			t.Errorf("%s: the log shows the token or the subject: %q", c.name, logs.String())
		}
	}
}
