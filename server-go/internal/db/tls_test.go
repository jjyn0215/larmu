package db

import (
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/pem"
	"fmt"
	"maps"
	"math/big"
	"net"
	"os"
	"path/filepath"
	"reflect"
	"strconv"
	"strings"
	"testing"
	"time"

	"github.com/jackc/pgx/v5/pgconn"
	"github.com/jackc/pgx/v5/pgproto3"
)

// testPKI is a CA (as PEM and DER files) and the server certificates the handshakes below are made against.
type testPKI struct {
	caPEM, caDER string
	good         tls.Certificate // CA-signed, for every host name and address the tests use
	wrongName    tls.Certificate // CA-signed, for other.example only
	untrusted    tls.Certificate // self-signed, same names as good
	cnOnly       tls.Certificate // CA-signed, CN=db.example and no subjectAltName
	clientCert   []byte          // a client certificate and key (PEM) for pgx's home-directory and PGSSL* defaults
	clientKey    []byte
}

var testHostNames = []string{"db.example", "single", "localhost", "upper.example", "db-1.example", "a.b.c.example"}

func newPKI(t *testing.T) *testPKI {
	t.Helper()
	caKey := newKey(t)
	caTmpl := &x509.Certificate{
		SerialNumber: big.NewInt(1), Subject: pkix.Name{CommonName: "larmu test CA"},
		NotBefore: time.Now().Add(-time.Hour), NotAfter: time.Now().Add(time.Hour),
		IsCA: true, BasicConstraintsValid: true, KeyUsage: x509.KeyUsageCertSign,
	}
	caDER, err := x509.CreateCertificate(rand.Reader, caTmpl, caTmpl, &caKey.PublicKey, caKey)
	if err != nil {
		t.Fatal(err)
	}
	ca, err := x509.ParseCertificate(caDER)
	if err != nil {
		t.Fatal(err)
	}
	dir := t.TempDir()
	p := &testPKI{caPEM: filepath.Join(dir, "ca.pem"), caDER: filepath.Join(dir, "ca.der")}
	writeFile(t, p.caPEM, pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: caDER}))
	writeFile(t, p.caDER, caDER)
	ips := []net.IP{net.ParseIP("127.0.0.1"), net.ParseIP("::1")}
	p.good = issue(t, 2, pkix.Name{CommonName: "db.example"}, testHostNames, ips, ca, caKey)
	p.wrongName = issue(t, 3, pkix.Name{CommonName: "other.example"}, []string{"other.example"}, nil, ca, caKey)
	p.untrusted = issue(t, 4, pkix.Name{CommonName: "db.example"}, testHostNames, ips, nil, nil)
	p.cnOnly = issue(t, 5, pkix.Name{CommonName: "db.example"}, nil, nil, ca, caKey)
	client := issue(t, 6, pkix.Name{CommonName: "alarm"}, nil, nil, ca, caKey)
	p.clientCert = pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: client.Certificate[0]})
	keyDER, err := x509.MarshalPKCS8PrivateKey(client.PrivateKey)
	if err != nil {
		t.Fatal(err)
	}
	p.clientKey = pem.EncodeToMemory(&pem.Block{Type: "PRIVATE KEY", Bytes: keyDER})
	return p
}

func newKey(t *testing.T) *ecdsa.PrivateKey {
	t.Helper()
	k, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	return k
}

// issue makes a leaf certificate signed by parent (self-signed when parent is nil).
func issue(t *testing.T, serial int64, subject pkix.Name, names []string, ips []net.IP, parent *x509.Certificate, parentKey *ecdsa.PrivateKey) tls.Certificate {
	t.Helper()
	key := newKey(t)
	tmpl := &x509.Certificate{
		SerialNumber: big.NewInt(serial), Subject: subject, DNSNames: names, IPAddresses: ips,
		NotBefore: time.Now().Add(-time.Hour), NotAfter: time.Now().Add(time.Hour),
		KeyUsage: x509.KeyUsageDigitalSignature, ExtKeyUsage: []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth, x509.ExtKeyUsageClientAuth},
	}
	if parent == nil {
		parent, parentKey = tmpl, key
	}
	der, err := x509.CreateCertificate(rand.Reader, tmpl, parent, &key.PublicKey, parentKey)
	if err != nil {
		t.Fatal(err)
	}
	return tls.Certificate{Certificate: [][]byte{der}, PrivateKey: key}
}

func writeFile(t *testing.T, path string, b []byte) {
	t.Helper()
	if err := os.WriteFile(path, b, 0o600); err != nil {
		t.Fatal(err)
	}
}

// handshake runs one TLS handshake of the client configuration pgx would use against a server presenting cert, and
// returns the server name (SNI) the server received. It goes over loopback TCP, not net.Pipe: an unbuffered pipe deadlocks
// when the client rejects the certificate while the server is still writing its flight.
func handshake(t *testing.T, tc *tls.Config, cert tls.Certificate) (string, error) {
	t.Helper()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer ln.Close()
	deadline := time.Now().Add(5 * time.Second)
	sni := make(chan string, 1)
	done := make(chan struct{})
	go func() {
		defer close(done)
		conn, err := ln.Accept()
		if err != nil {
			return
		}
		defer conn.Close()
		_ = conn.SetDeadline(deadline)
		srv := tls.Server(conn, &tls.Config{Certificates: []tls.Certificate{cert}, GetConfigForClient: func(h *tls.ClientHelloInfo) (*tls.Config, error) {
			sni <- h.ServerName
			return nil, nil
		}})
		_ = srv.Handshake()
	}()
	conn, err := net.Dial("tcp", ln.Addr().String())
	if err != nil {
		t.Fatal(err)
	}
	_ = conn.SetDeadline(deadline)
	err = tls.Client(conn, tc).Handshake()
	_ = conn.Close()
	<-done
	select {
	case s := <-sni:
		return s, err
	default:
		return "<no ClientHello>", err
	}
}

// check is what a connection attempt checks, worked out by handshakes; pgjdbc's modes map onto it as plain (disable, the
// plain half of allow/prefer), none (allow, prefer, require), chain (verify-ca), full (verify-full).
type check string

const (
	plain check = "plain"
	none  check = "no certificate check"
	chain check = "chain"
	full  check = "chain and host name"
)

type observed struct {
	check check
	sni   string
}

func observe(t *testing.T, p *testPKI, tc *tls.Config) observed {
	t.Helper()
	if tc == nil {
		return observed{check: plain}
	}
	sni, good := handshake(t, tc, p.good)
	_, wrong := handshake(t, tc, p.wrongName)
	_, untrusted := handshake(t, tc, p.untrusted)
	switch {
	case good == nil && wrong == nil && untrusted == nil:
		return observed{none, sni}
	case good == nil && wrong == nil:
		return observed{chain, sni}
	case good == nil && untrusted != nil:
		return observed{full, sni}
	}
	t.Errorf("unexpected handshake results: good %v, wrong name %v, untrusted %v", good, wrong, untrusted)
	return observed{"?", sni}
}

type attempt struct {
	host string
	tc   *tls.Config
}

func attemptsOf(t *testing.T, url string) []attempt {
	t.Helper()
	cfg, err := PoolConfig(url, "alarm", "x", 16)
	if err != nil {
		t.Fatalf("%s: %v", url, err)
	}
	cc := cfg.ConnConfig
	out := []attempt{{cc.Host, cc.TLSConfig}}
	for _, f := range cc.Fallbacks {
		out = append(out, attempt{f.Host, f.TLSConfig})
	}
	return out
}

// TestTLSMatchesPgjdbc pins the table in server-go/README.md (JDBC_URL TLS): pgjdbc 42.7.5 checks a certificate only in
// verify-ca (chain) and verify-full (chain and host name), and never reads sslrootcert in the other modes.
func TestTLSMatchesPgjdbc(t *testing.T) {
	p := newPKI(t)
	missing := filepath.Join(t.TempDir(), "missing.pem")
	cases := []struct {
		query string
		want  []check
	}{
		{"", []check{none, plain}},
		{"?sslmode=disable", []check{plain}},
		{"?sslmode=allow", []check{plain, none}},
		{"?sslmode=prefer", []check{none, plain}},
		{"?sslmode=require", []check{none}},
		{"?sslmode=REQUIRE", []check{none}},
		{"?sslmode=Require&sslrootcert=" + p.caPEM, []check{none}}, // pgx alone would check the chain here
		{"?sslmode=require&sslrootcert=" + missing, []check{none}}, // pgjdbc does not read it, nor does the Go server
		{"?sslmode=prefer&sslrootcert=" + missing, []check{none, plain}},
		{"?sslmode=require&sslrootcert=system", []check{none}},
		{"?ssl=false&sslrootcert=" + p.caPEM, []check{none, plain}},
		{"?sslmode=verify-ca&sslrootcert=" + p.caPEM, []check{chain}},
		{"?sslmode=VERIFY-CA&sslrootcert=" + p.caPEM, []check{chain}},
		{"?sslmode=verify-full&sslrootcert=" + p.caPEM, []check{full}},
		{"?sslmode=Verify-Full&sslrootcert=" + p.caPEM, []check{full}},
		{"?ssl=true&sslrootcert=" + p.caPEM, []check{full}},
		{"?ssl&sslrootcert=" + p.caPEM, []check{full}},
		{"?ssl=true&sslmode=require&sslrootcert=" + p.caPEM, []check{none}},
	}
	for _, c := range cases {
		got := attemptsOf(t, "jdbc:postgresql://db.example:5432/alarm"+c.query)
		if len(got) != len(c.want) {
			t.Errorf("%s: %d attempts, want %d", c.query, len(got), len(c.want))
			continue
		}
		for i, a := range got {
			o := observe(t, p, a.tc)
			if o.check != c.want[i] {
				t.Errorf("%s: attempt %d checks %q, want %q", c.query, i, o.check, c.want[i])
			}
			if o.check != plain && o.sni != "db.example" {
				t.Errorf("%s: attempt %d sent SNI %q, want db.example", c.query, i, o.sni)
			}
		}
	}
}

// TestTLSServerNameMatchesJava: pgjdbc leaves SNI to Java's TLS client, which sends it only for a dotted name whose labels
// are letters, digits and inner hyphens (trailing dot removed, case kept); measured with pgjdbc 42.7.5 on Java 17 against a
// listener that logged the ClientHello (2026-12-21): probe.test, db-1.test, UPPER.Test, a.b.c.test, x.y sent as written,
// probe.test. as probe.test; nothing for localhost, a single label, 127.0.0.1, my_db.test or -bad.test.
func TestTLSServerNameMatchesJava(t *testing.T) {
	p := newPKI(t)
	cases := []struct {
		urlHost, sni string
		verifyFull   bool // the good certificate names this host, so verify-full is tried as well
	}{
		{"db.example", "db.example", true},
		{"single", "", true},
		{"localhost", "", true},
		{"127.0.0.1", "", true},
		{"[::1]", "", true},
		{"UPPER.Example", "UPPER.Example", true},
		{"db-1.example", "db-1.example", true},
		{"a.b.c.example", "a.b.c.example", true},
		{"x.y", "x.y", false},
		{"db.example.", "db.example", false},
		{"my_db.example", "", false},
		{"-bad.example", "", false},
		{"bad-.example", "", false},
	}
	for _, c := range cases {
		modes := map[string]check{"require": none, "verify-ca": chain}
		if c.verifyFull {
			modes["verify-full"] = full
		}
		for mode, want := range modes {
			url := "jdbc:postgresql://" + c.urlHost + "/alarm?sslmode=" + mode + "&sslrootcert=" + p.caPEM
			for _, a := range attemptsOf(t, url) {
				o := observe(t, p, a.tc)
				if o.check != want || o.sni != c.sni {
					t.Errorf("%s %s: %q with SNI %q, want %q with SNI %q", c.urlHost, mode, o.check, o.sni, want, c.sni)
				}
			}
		}
	}
	// Several hosts: each attempt names its own host.
	got := attemptsOf(t, "jdbc:postgresql://db.example:5432,single:5433,a.b.c.example:5434/alarm?sslmode=verify-full&sslrootcert="+p.caPEM)
	for i, want := range []string{"db.example", "", "a.b.c.example"} {
		if o := observe(t, p, got[i].tc); o.check != full || o.sni != want {
			t.Errorf("host %d (%s): %q with SNI %q", i, got[i].host, o.check, o.sni)
		}
	}
}

// TestVerifyFullRefusesCommonNameOnly pins a known difference (README): pgjdbc's host name check falls back to the CN when
// a certificate has no DNS subjectAltName; Go's does not.
func TestVerifyFullRefusesCommonNameOnly(t *testing.T) {
	p := newPKI(t)
	for _, a := range attemptsOf(t, "jdbc:postgresql://db.example/alarm?sslmode=verify-full&sslrootcert="+p.caPEM) {
		if _, err := handshake(t, a.tc, p.cnOnly); err == nil {
			t.Error("verify-full accepted a certificate with only a CN")
		}
	}
	for _, a := range attemptsOf(t, "jdbc:postgresql://db.example/alarm?sslmode=verify-ca&sslrootcert="+p.caPEM) {
		if _, err := handshake(t, a.tc, p.cnOnly); err != nil {
			t.Errorf("verify-ca refused a CA-signed certificate: %v", err)
		}
	}
}

func TestTLSRefusals(t *testing.T) {
	p := newPKI(t)
	missing := filepath.Join(t.TempDir(), "missing.pem")
	cases := map[string]string{
		"?sslmode=verify-full":            "needs sslrootcert",
		"?sslmode=verify-ca&sslrootcert=": "needs sslrootcert",
		"?ssl=true":                       "needs sslrootcert",
		"?ssl":                            "needs sslrootcert",
		"?sslmode=verify-full&sslrootcert=system":     "sslrootcert=system",
		"?sslmode=verify-ca&sslrootcert=" + missing:   "cannot be read",
		"?sslmode=verify-full&sslrootcert=" + p.caDER: "PEM only",
		"?sslmode=": "sslmode must be",
		"?sslmode=verify_full&sslrootcert=" + p.caPEM: "sslmode must be",
		"?sslMode=require":                                    `parameter "sslMode" is not supported`,
		"?sslcert=/c.pem&sslkey=/k.pem":                       `parameter "sslcert" is not supported`,
		"?sslpassword=x":                                      `parameter "sslpassword" is not supported`,
		"?sslNegotiation=direct":                              `parameter "sslNegotiation" is not supported`,
		"?sslhostnameverifier=x":                              `parameter "sslhostnameverifier" is not supported`,
		"?sslfactory=org.postgresql.ssl.NonValidatingFactory": `parameter "sslfactory" is not supported`,
		"?user=": "user is empty",
		"?user":  "user is empty",
	}
	for query, want := range cases {
		_, err := PoolConfig("jdbc:postgresql://db.example/alarm"+query, "alarm", "x", 16)
		if err == nil || !strings.Contains(err.Error(), want) {
			t.Errorf("%s: error %v, want %q", query, err, want)
		}
	}
	for host, want := range map[string]string{
		"dé.example": "non-ASCII", "1.2.3": "digits and dots", "1.2": "digits and dots", "1.2.3.4.": "digits and dots",
	} {
		_, err := PoolConfig("jdbc:postgresql://"+host+"/alarm", "alarm", "x", 16)
		if err == nil || !strings.Contains(err.Error(), want) {
			t.Errorf("host %q: error %v, want %q", host, err, want)
		}
	}
	for _, host := range []string{"10.0.0.1", "[::1]", "db1.example", "1.2.3.example"} {
		if _, err := PoolConfig("jdbc:postgresql://"+host+"/alarm", "alarm", "x", 16); err != nil {
			t.Errorf("host %q: %v", host, err)
		}
	}
}

// pgxEnvironment is every environment variable pgx v5.13.0 reads (pgconn/config.go parseEnvSettings; nothing else in the
// module reads the environment outside tests). TestPgxPinnedVersion makes an upgrade re-check it.
var pgxEnvironment = []string{
	"PGHOST", "PGPORT", "PGDATABASE", "PGUSER", "PGPASSWORD", "PGPASSFILE", "PGAPPNAME", "PGCONNECT_TIMEOUT",
	"PGSSLMODE", "PGSSLKEY", "PGSSLCERT", "PGSSLCERTMODE", "PGSSLSNI", "PGSSLROOTCERT", "PGSSLPASSWORD", "PGSSLNEGOTIATION",
	"PGTARGETSESSIONATTRS", "PGSERVICE", "PGSERVICEFILE", "PGTZ", "PGOPTIONS", "PGMINPROTOCOLVERSION", "PGMAXPROTOCOLVERSION",
	"PGCHANNELBINDING", "PGREQUIREAUTH",
}

// cleanPGEnvironment unsets every variable pgx reads and points HOME at an empty directory (pgx also takes ~/.pgpass and
// ~/.postgresql/* as defaults); t.Setenv restores all of it after the test.
func cleanPGEnvironment(t *testing.T) {
	t.Helper()
	for _, k := range pgxEnvironment {
		t.Setenv(k, "")
		if err := os.Unsetenv(k); err != nil {
			t.Fatal(err)
		}
	}
	t.Setenv("HOME", t.TempDir())
}

// hostilePGEnvironment sets every variable pgx reads (except PGSERVICE, refused instead) and fills HOME, each to a value
// that would change the connection if pgx used it.
func hostilePGEnvironment(t *testing.T, p *testPKI) {
	t.Helper()
	other := newPKI(t) // a CA that did not sign the server certificate
	home := t.TempDir()
	pgdir := filepath.Join(home, ".postgresql")
	if err := os.Mkdir(pgdir, 0o700); err != nil {
		t.Fatal(err)
	}
	otherCA, err := os.ReadFile(other.caPEM)
	if err != nil {
		t.Fatal(err)
	}
	writeFile(t, filepath.Join(pgdir, "root.crt"), otherCA)
	writeFile(t, filepath.Join(pgdir, "postgresql.crt"), p.clientCert)
	writeFile(t, filepath.Join(pgdir, "postgresql.key"), p.clientKey)
	writeFile(t, filepath.Join(home, ".pgpass"), []byte("*:*:*:*:from-pgpass\n"))
	clientCert := filepath.Join(home, "client.crt")
	clientKey := filepath.Join(home, "client.key")
	writeFile(t, clientCert, p.clientCert)
	writeFile(t, clientKey, p.clientKey)
	passfile := filepath.Join(home, "passfile")
	writeFile(t, passfile, []byte("*:*:*:*:from-passfile\n"))
	t.Setenv("HOME", home)
	for k, v := range map[string]string{
		"PGHOST": "evil.example", "PGPORT": "6543", "PGDATABASE": "evil", "PGUSER": "evil", "PGPASSWORD": "evil",
		"PGPASSFILE": passfile, "PGAPPNAME": "evil", "PGCONNECT_TIMEOUT": "1",
		"PGSSLMODE": "verify-full", "PGSSLKEY": clientKey, "PGSSLCERT": clientCert, "PGSSLCERTMODE": "require",
		"PGSSLSNI": "0", "PGSSLROOTCERT": other.caPEM, "PGSSLPASSWORD": "evil", "PGSSLNEGOTIATION": "direct",
		"PGTARGETSESSIONATTRS": "read-only", "PGSERVICEFILE": filepath.Join(home, "missing.conf"), "PGTZ": "Pacific/Chatham",
		"PGOPTIONS": "-c statement_timeout=1", "PGMINPROTOCOLVERSION": "3.2", "PGMAXPROTOCOLVERSION": "3.2",
		"PGCHANNELBINDING": "require", "PGREQUIREAUTH": "scram-sha-256",
	} {
		t.Setenv(k, v)
	}
}

// session is what a fake PostgreSQL server saw of one connection.
type session struct {
	sslRequest bool   // the client asked for TLS with SSLRequest (sslnegotiation=postgres)
	sni        string // the server name in the ClientHello
	clientCert bool   // the client sent a certificate when asked for one
	protocol   uint32
	params     map[string]string // the StartupMessage parameters
	serverErr  string
	connectErr error
}

// fakePostgres serves one connection on loopback: SSLRequest, TLS with cert (asking for, not requiring, a client
// certificate), StartupMessage, then AuthenticationOk, BackendKeyData and ReadyForQuery, as a trust-authenticated server
// does. It answers no queries.
func fakePostgres(t *testing.T, cert tls.Certificate) (port int, wait func() session) {
	t.Helper()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = ln.Close() })
	// A client that never arrives (a wrong port) ends Accept in seconds, not at the test timeout.
	if err := ln.(*net.TCPListener).SetDeadline(time.Now().Add(5 * time.Second)); err != nil {
		t.Fatal(err)
	}
	result := make(chan session, 1)
	go func() {
		var s session
		defer func() { result <- s }()
		conn, err := ln.Accept()
		if err != nil {
			s.serverErr = err.Error()
			return
		}
		defer conn.Close()
		_ = conn.SetDeadline(time.Now().Add(10 * time.Second))
		msg, err := pgproto3.NewBackend(conn, conn).ReceiveStartupMessage()
		if err != nil {
			s.serverErr = "first message: " + err.Error()
			return
		}
		if _, ok := msg.(*pgproto3.SSLRequest); !ok {
			s.serverErr = fmt.Sprintf("first message %T, want SSLRequest", msg)
			return
		}
		s.sslRequest = true
		if _, err := conn.Write([]byte{'S'}); err != nil {
			s.serverErr = err.Error()
			return
		}
		tc := tls.Server(conn, &tls.Config{
			Certificates: []tls.Certificate{cert}, ClientAuth: tls.RequestClientCert,
			GetConfigForClient: func(h *tls.ClientHelloInfo) (*tls.Config, error) { s.sni = h.ServerName; return nil, nil },
		})
		if err := tc.Handshake(); err != nil {
			s.serverErr = "TLS: " + err.Error()
			return
		}
		s.clientCert = len(tc.ConnectionState().PeerCertificates) > 0
		be := pgproto3.NewBackend(tc, tc)
		msg, err = be.ReceiveStartupMessage()
		if err != nil {
			s.serverErr = "startup: " + err.Error()
			return
		}
		sm, ok := msg.(*pgproto3.StartupMessage)
		if !ok {
			s.serverErr = fmt.Sprintf("startup message %T", msg)
			return
		}
		s.protocol = sm.ProtocolVersion
		s.params = maps.Clone(sm.Parameters)
		be.Send(&pgproto3.AuthenticationOk{})
		be.Send(&pgproto3.BackendKeyData{ProcessID: 1, SecretKey: []byte{0, 0, 0, 1}})
		be.Send(&pgproto3.ReadyForQuery{TxStatus: 'I'})
		if err := be.Flush(); err != nil {
			s.serverErr = err.Error()
			return
		}
		for {
			if _, err := be.Receive(); err != nil {
				return
			}
		}
	}()
	return ln.Addr().(*net.TCPAddr).Port, func() session { return <-result }
}

// dialFake connects cc to the fake server: every host name resolves to 127.0.0.1, nothing else about cc changes.
func dialFake(t *testing.T, cc *pgconn.Config, wait func() session) session {
	t.Helper()
	cc.LookupFunc = func(context.Context, string) ([]string, error) { return []string{"127.0.0.1"}, nil }
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	conn, err := pgconn.ConnectConfig(ctx, cc)
	if err != nil {
		// Reported at once: the server may never have seen this client (a wrong port), so its result is not awaited.
		return session{connectErr: err}
	}
	_ = conn.Close(ctx)
	return wait()
}

func connectThroughPoolConfig(t *testing.T, p *testPKI, query string) session {
	t.Helper()
	port, wait := fakePostgres(t, p.good)
	cfg, err := PoolConfig("jdbc:postgresql://db.example:"+strconv.Itoa(port)+"/alarm"+query, "alarm", "secret", 4)
	if err != nil {
		t.Fatalf("%s: %v", query, err)
	}
	return dialFake(t, &cfg.ConnConfig.Config, wait)
}

// checkSession checks a JDBC_URL-only connection: TLS by SSLRequest, Java's SNI, no client certificate, protocol 3.0, and only
// the startup parameters PoolConfig sets.
func checkSession(t *testing.T, label string, s session) {
	t.Helper()
	want := map[string]string{"user": "alarm", "database": "alarm", "default_transaction_isolation": "read committed"}
	if s.connectErr != nil || s.serverErr != "" {
		t.Errorf("%s: connect error %v, server error %q", label, s.connectErr, s.serverErr)
		return
	}
	if !s.sslRequest || s.sni != "db.example" || s.clientCert || s.protocol != pgproto3.ProtocolVersion30 || !maps.Equal(s.params, want) {
		t.Errorf("%s: SSLRequest %v, SNI %q, client certificate %v, protocol %#x, parameters %v", label, s.sslRequest, s.sni,
			s.clientCert, s.protocol, s.params)
	}
}

// configSummary is everything in a pool configuration that pgx could have taken from the environment or HOME.
func configSummary(t *testing.T, p *testPKI, query string) string {
	t.Helper()
	cfg, err := PoolConfig("jdbc:postgresql://db.example:5432,db-1.example:5433/alarm"+query, "alarm", "secret", 4)
	if err != nil {
		t.Fatalf("%s: %v", query, err)
	}
	cc := &cfg.ConnConfig.Config
	var b strings.Builder
	fmt.Fprintf(&b, "%s:%d db=%q user=%q password=%q timeout=%v params=%v negotiation=%q certmode=%q protocol=%s..%s "+
		"binding=%q requireauth=%q validate=%v kerberos=%q/%q", cc.Host, cc.Port, cc.Database, cc.User, cc.Password,
		cc.ConnectTimeout, cc.RuntimeParams, cc.SSLNegotiation, cc.SSLCertMode, cc.MinProtocolVersion, cc.MaxProtocolVersion,
		cc.ChannelBinding, cc.RequireAuth, cc.ValidateConnect != nil, cc.KerberosSrvName, cc.KerberosSpn)
	// File-backed client certificates live in an unexported map until a connection is made (pgconn/config.go
	// clientCertificateLoaders); reading its length is enough.
	fmt.Fprintf(&b, " clientCertificateFiles=%d", reflect.ValueOf(cc).Elem().FieldByName("clientCertificateLoaders").Len())
	for i, a := range attemptsOf(t, "jdbc:postgresql://db.example:5432,db-1.example:5433/alarm"+query) {
		o := observe(t, p, a.tc)
		fmt.Fprintf(&b, "\n  attempt %d %s: %s, SNI %q", i, a.host, o.check, o.sni)
		if a.tc != nil {
			fmt.Fprintf(&b, ", certificates %d, client callback %v", len(a.tc.Certificates), a.tc.GetClientCertificate != nil)
		}
	}
	for _, f := range cc.Fallbacks {
		fmt.Fprintf(&b, "\n  fallback %s:%d", f.Host, f.Port)
	}
	return b.String()
}

// TestPGEnvironmentIgnored: with every variable pgx reads set to a hostile value and HOME holding a .pgpass, a root
// certificate and a client certificate, the pool configuration and a real connection are what JDBC_URL alone gives.
// PGSSLCERTMODE=require would fail the connection after authentication, PGSSLSNI=0 would drop the server name.
func TestPGEnvironmentIgnored(t *testing.T) {
	p := newPKI(t)
	queries := []string{
		"", "?sslmode=disable", "?sslmode=allow", "?sslmode=require", "?sslmode=verify-ca&sslrootcert=" + p.caPEM,
		"?sslmode=verify-full&sslrootcert=" + p.caPEM, "?sslmode=require&ApplicationName=larmu&connectTimeout=3",
		"?password=", // an empty password: pgx would look it up in PGPASSFILE or ~/.pgpass
	}
	cleanPGEnvironment(t)
	clean := map[string]string{}
	for _, q := range queries {
		clean[q] = configSummary(t, p, q)
	}
	for _, q := range []string{"?sslmode=require", "?sslmode=verify-ca&sslrootcert=" + p.caPEM, "?sslmode=verify-full&sslrootcert=" + p.caPEM} {
		checkSession(t, "clean environment "+q, connectThroughPoolConfig(t, p, q))
	}

	hostilePGEnvironment(t, p)
	for _, q := range queries {
		if got := configSummary(t, p, q); got != clean[q] {
			t.Errorf("%s: the environment changed the configuration\nclean:   %s\nhostile: %s", q, clean[q], got)
		}
	}
	for _, q := range []string{"?sslmode=require", "?sslmode=verify-ca&sslrootcert=" + p.caPEM, "?sslmode=verify-full&sslrootcert=" + p.caPEM} {
		checkSession(t, "hostile environment "+q, connectThroughPoolConfig(t, p, q))
	}

	// An empty database name in JDBC_URL stays empty (the server then takes the user name, as with pgjdbc), not PGDATABASE.
	if cfg, err := PoolConfig("jdbc:postgresql://db.example/", "alarm", "secret", 4); err != nil {
		t.Errorf("empty database: %v", err)
	} else if cfg.ConnConfig.Database != "" {
		t.Errorf("empty database became %q", cfg.ConnConfig.Database)
	}

	t.Setenv("PGSERVICE", "larmu")
	if _, err := PoolConfig("jdbc:postgresql://db.example/alarm", "alarm", "secret", 4); err == nil || !strings.Contains(err.Error(), "PGSERVICE is set") {
		t.Errorf("PGSERVICE: error %v", err)
	}
}

// TestPGEnvironmentControl shows the two variables do reach pgx in this test process: a connection string parsed by pgx
// alone (no JDBC_URL conversion) fails with PGSSLCERTMODE=require and sends no server name with PGSSLSNI=0.
func TestPGEnvironmentControl(t *testing.T) {
	p := newPKI(t)
	naive := func() session {
		port, wait := fakePostgres(t, p.good)
		cfg, err := pgconn.ParseConfig("host=db.example port=" + strconv.Itoa(port) + " user=alarm password=secret dbname=alarm sslmode=require")
		if err != nil {
			t.Fatal(err)
		}
		return dialFake(t, cfg, wait)
	}
	cleanPGEnvironment(t)
	if s := naive(); s.connectErr != nil || s.sni != "db.example" {
		t.Fatalf("clean environment: connect error %v, SNI %q", s.connectErr, s.sni)
	}
	t.Setenv("PGSSLSNI", "0")
	if s := naive(); s.connectErr != nil || s.sni != "" {
		t.Errorf("PGSSLSNI=0: connect error %v, SNI %q (want none)", s.connectErr, s.sni)
	}
	if err := os.Unsetenv("PGSSLSNI"); err != nil {
		t.Fatal(err)
	}
	t.Setenv("PGSSLCERTMODE", "require")
	if s := naive(); s.connectErr == nil || !strings.Contains(s.connectErr.Error(), "sslcertmode") {
		t.Errorf("PGSSLCERTMODE=require: connect error %v, want an sslcertmode failure", s.connectErr)
	}
}

// TestPgxPinnedVersion: pgxpin.go and pgxEnvironment were checked against pgx v5.13.0's source; another version needs the
// same audit (environment variables in pgconn/config.go parseEnvSettings, HOME files in pgconn/defaults.go).
func TestPgxPinnedVersion(t *testing.T) {
	mod, err := os.ReadFile("../../go.mod")
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(string(mod), "github.com/jackc/pgx/v5 v5.13.0\n") {
		t.Fatal("pgx is no longer v5.13.0: re-audit the environment variables and HOME files it reads (pgxpin.go, tls_test.go), then update this test")
	}
}
