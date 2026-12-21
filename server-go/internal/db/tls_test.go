package db

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/pem"
	"math/big"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

// testCA writes one self-signed CA certificate as PEM and as DER and returns both paths.
func testCA(t *testing.T) (pemPath, derPath string) {
	t.Helper()
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	tmpl := &x509.Certificate{
		SerialNumber: big.NewInt(1), Subject: pkix.Name{CommonName: "larmu test CA"},
		NotBefore: time.Now().Add(-time.Hour), NotAfter: time.Now().Add(time.Hour),
		IsCA: true, BasicConstraintsValid: true, KeyUsage: x509.KeyUsageCertSign,
	}
	der, err := x509.CreateCertificate(rand.Reader, tmpl, tmpl, &key.PublicKey, key)
	if err != nil {
		t.Fatal(err)
	}
	dir := t.TempDir()
	pemPath, derPath = filepath.Join(dir, "ca.pem"), filepath.Join(dir, "ca.der")
	if err := os.WriteFile(pemPath, pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: der}), 0o600); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(derPath, der, 0o600); err != nil {
		t.Fatal(err)
	}
	return pemPath, derPath
}

// tlsAttempts is what pgx will try, in order: nil for a plain connection.
type tlsAttempt struct {
	plain        bool
	verifyChain  bool // pgx checks the chain against RootCAs (InsecureSkipVerify off, or its verify-ca callback)
	verifyHost   string
	clientCert   bool
	rootsPresent bool
}

func attemptOf(c *tls.Config) tlsAttempt {
	if c == nil {
		return tlsAttempt{plain: true}
	}
	return tlsAttempt{
		verifyChain:  !c.InsecureSkipVerify || c.VerifyPeerCertificate != nil,
		verifyHost:   map[bool]string{true: c.ServerName}[!c.InsecureSkipVerify],
		clientCert:   len(c.Certificates) > 0 || c.GetClientCertificate != nil,
		rootsPresent: c.RootCAs != nil,
	}
}

func attempts(t *testing.T, url string) []tlsAttempt {
	t.Helper()
	cfg, err := PoolConfig(url, "alarm", "x", 16)
	if err != nil {
		t.Fatalf("%s: %v", url, err)
	}
	out := []tlsAttempt{attemptOf(cfg.ConnConfig.TLSConfig)}
	for _, f := range cfg.ConnConfig.Fallbacks {
		out = append(out, attemptOf(f.TLSConfig))
	}
	return out
}

// TestTLSMatchesPgjdbc pins the table in server-go/README.md (JDBC_URL TLS): pgjdbc 42.7.5 checks a certificate only in
// verify-ca (chain) and verify-full (chain and host name), and never reads sslrootcert in the other modes.
func TestTLSMatchesPgjdbc(t *testing.T) {
	caPEM, _ := testCA(t)
	missing := filepath.Join(t.TempDir(), "missing.pem")
	noCheck := tlsAttempt{}
	plain := tlsAttempt{plain: true}
	chain := tlsAttempt{verifyChain: true, rootsPresent: true}
	full := tlsAttempt{verifyChain: true, verifyHost: "db.example", rootsPresent: true}
	cases := []struct {
		query string
		want  []tlsAttempt
	}{
		{"", []tlsAttempt{noCheck, plain}},
		{"?sslmode=disable", []tlsAttempt{plain}},
		{"?sslmode=allow", []tlsAttempt{plain, noCheck}},
		{"?sslmode=prefer", []tlsAttempt{noCheck, plain}},
		{"?sslmode=require", []tlsAttempt{noCheck}},
		{"?sslmode=REQUIRE", []tlsAttempt{noCheck}},
		{"?sslmode=Require&sslrootcert=" + caPEM, []tlsAttempt{noCheck}},   // pgx alone would check the chain here
		{"?sslmode=require&sslrootcert=" + missing, []tlsAttempt{noCheck}}, // pgjdbc does not read it, nor does the Go server
		{"?sslmode=prefer&sslrootcert=" + missing, []tlsAttempt{noCheck, plain}},
		{"?sslmode=require&sslrootcert=system", []tlsAttempt{noCheck}},
		{"?ssl=false&sslrootcert=" + caPEM, []tlsAttempt{noCheck, plain}},
		{"?sslmode=verify-ca&sslrootcert=" + caPEM, []tlsAttempt{chain}},
		{"?sslmode=VERIFY-CA&sslrootcert=" + caPEM, []tlsAttempt{chain}},
		{"?sslmode=verify-full&sslrootcert=" + caPEM, []tlsAttempt{full}},
		{"?sslmode=Verify-Full&sslrootcert=" + caPEM, []tlsAttempt{full}},
		{"?ssl=true&sslrootcert=" + caPEM, []tlsAttempt{full}},
		{"?ssl&sslrootcert=" + caPEM, []tlsAttempt{full}},
		{"?ssl=true&sslmode=require&sslrootcert=" + caPEM, []tlsAttempt{noCheck}},
	}
	for _, c := range cases {
		got := attempts(t, "jdbc:postgresql://db.example:5432/alarm"+c.query)
		if len(got) != len(c.want) {
			t.Errorf("%s: %d attempts %+v, want %+v", c.query, len(got), got, c.want)
			continue
		}
		for i := range got {
			if got[i] != c.want[i] {
				t.Errorf("%s: attempt %d = %+v, want %+v", c.query, i, got[i], c.want[i])
			}
		}
	}
}

func TestTLSRefusals(t *testing.T) {
	caPEM, caDER := testCA(t)
	missing := filepath.Join(t.TempDir(), "missing.pem")
	cases := map[string]string{
		"?sslmode=verify-full":            "needs sslrootcert",
		"?sslmode=verify-ca&sslrootcert=": "needs sslrootcert",
		"?ssl=true":                       "needs sslrootcert",
		"?ssl":                            "needs sslrootcert",
		"?sslmode=verify-full&sslrootcert=system":   "sslrootcert=system",
		"?sslmode=verify-ca&sslrootcert=" + missing: "cannot be read",
		"?sslmode=verify-full&sslrootcert=" + caDER: "PEM only",
		"?sslmode=": "sslmode must be",
		"?sslmode=verify_full&sslrootcert=" + caPEM:           "sslmode must be",
		"?sslMode=require":                                    `parameter "sslMode" is not supported`,
		"?sslcert=/c.pem&sslkey=/k.pem":                       `parameter "sslcert" is not supported`,
		"?sslpassword=x":                                      `parameter "sslpassword" is not supported`,
		"?sslNegotiation=direct":                              `parameter "sslNegotiation" is not supported`,
		"?sslhostnameverifier=x":                              `parameter "sslhostnameverifier" is not supported`,
		"?sslfactory=org.postgresql.ssl.NonValidatingFactory": `parameter "sslfactory" is not supported`,
	}
	for query, want := range cases {
		_, err := PoolConfig("jdbc:postgresql://db.example/alarm"+query, "alarm", "x", 16)
		if err == nil || !strings.Contains(err.Error(), want) {
			t.Errorf("%s: error %v, want %q", query, err, want)
		}
	}
}

// TestTLSIgnoresPgxDefaults: pgx would pick up ~/.postgresql/{root.crt,postgresql.crt,postgresql.key} and PGSSL* variables;
// pgjdbc reads none of the variables, and the deploy has no such files. The written settings win over both.
func TestTLSIgnoresPgxDefaults(t *testing.T) {
	caPEM, _ := testCA(t)
	home := t.TempDir()
	dir := filepath.Join(home, ".postgresql")
	if err := os.MkdirAll(dir, 0o700); err != nil {
		t.Fatal(err)
	}
	raw, err := os.ReadFile(caPEM)
	if err != nil {
		t.Fatal(err)
	}
	for _, name := range []string{"root.crt", "postgresql.crt", "postgresql.key"} {
		if err := os.WriteFile(filepath.Join(dir, name), raw, 0o600); err != nil {
			t.Fatal(err)
		}
	}
	t.Setenv("HOME", home)
	t.Setenv("PGSSLMODE", "verify-full")
	t.Setenv("PGSSLROOTCERT", "system")
	t.Setenv("PGSSLCERT", filepath.Join(dir, "postgresql.crt"))
	t.Setenv("PGSSLKEY", filepath.Join(dir, "postgresql.key"))
	t.Setenv("PGSSLNEGOTIATION", "direct")
	for query, want := range map[string]tlsAttempt{
		"?sslmode=require":                          {},
		"?sslmode=verify-full&sslrootcert=" + caPEM: {verifyChain: true, verifyHost: "db.example", rootsPresent: true},
	} {
		cfg, err := PoolConfig("jdbc:postgresql://db.example/alarm"+query, "alarm", "x", 16)
		if err != nil {
			t.Fatalf("%s: %v", query, err)
		}
		if got := attemptOf(cfg.ConnConfig.TLSConfig); got != want || len(cfg.ConnConfig.Fallbacks) != 0 {
			t.Errorf("%s: %+v (fallbacks %d), want %+v", query, got, len(cfg.ConnConfig.Fallbacks), want)
		}
		if cfg.ConnConfig.SSLNegotiation != "postgres" {
			t.Errorf("%s: sslnegotiation %q", query, cfg.ConnConfig.SSLNegotiation)
		}
	}
}
