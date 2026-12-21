package db

import (
	"crypto/tls"
	"crypto/x509"
	"errors"
	"net"
	"os"
	"strings"

	"github.com/jackc/pgx/v5/pgconn"
)

// What pgx v5.13.0 would take from outside JDBC_URL, DB_USER and DB_PASSWORD, and how the Go server keeps it out. pgx reads
// these environment variables as defaults under the connection string (pgconn/config.go parseEnvSettings), and files under
// $HOME (defaults.go). pgjdbc 42.7.5 reads none of the variables (only PGPASSFILE without a password and PGSERVICEFILE/
// PGSYSCONFDIR for a service parameter, neither of which applies here). Re-check this list when pgx is upgraded
// (TestPgxPinnedVersion fails then).
//
//	PGHOST PGPORT PGUSER PGPASSWORD PGCONNECT_TIMEOUT  written in every connection string (an empty URL user is refused)
//	PGDATABASE                                         dbname written, also when empty
//	PGSSLMODE PGSSLROOTCERT PGSSLCERT PGSSLKEY          written by applyTLS (with ~/.postgresql/* defaults)
//	PGSSLPASSWORD PGSSLCERTMODE PGSSLSNI PGSSLNEGOTIATION
//	PGPASSFILE (and ~/.pgpass)                         passfile='' (pgjdbc with the pool's password reads no pgpass)
//	PGTARGETSESSIONATTRS PGMINPROTOCOLVERSION          pgxPinned: pgjdbc's targetServerType=any, protocol 3.0 only,
//	PGMAXPROTOCOLVERSION PGCHANNELBINDING PGREQUIREAUTH channelBinding=prefer, no require_auth
//	PGAPPNAME PGOPTIONS PGTZ                           runtime parameters are replaced by JDBC_URL's own (PoolConfig)
//	PGSERVICE (and PGSERVICEFILE)                      refused: a service file cannot be overridden from the string
var pgxPinned = map[string]string{
	"passfile":             "",
	"target_session_attrs": "any",
	"min_protocol_version": "3.0",
	"max_protocol_version": "3.0",
	"channel_binding":      "prefer",
	"require_auth":         "",
}

// checkPGEnvironment refuses what cannot be overridden: with PGSERVICE set, pgx reads a service file before the connection
// string applies (and fails when the file or the service is missing).
func checkPGEnvironment() error {
	if os.Getenv("PGSERVICE") != "" {
		return errors.New("PGSERVICE is set: pgx would read a connection service file; the Go server connects by JDBC_URL only (unset it)")
	}
	return nil
}

// runtimeParams are the startup parameters JDBC_URL asked for (ApplicationName, currentSchema, options) and nothing that pgx
// took from PGAPPNAME, PGOPTIONS or PGTZ.
func (s *connSpec) runtimeParams() map[string]string {
	out := map[string]string{}
	for _, k := range []string{"application_name", "search_path", "options"} {
		if v, ok := s.params[k]; ok {
			out[k] = v
		}
	}
	return out
}

// checkHost refuses host names Java and Go would read differently: non-ASCII names (Java resolves and names them in
// punycode) and all-number names that are not a plain IP address ("1.2.3" is an address to Java, a DNS name to Go).
func checkHost(host string) error {
	for i := 0; i < len(host); i++ {
		if host[i] >= 0x80 {
			return errors.New("JDBC_URL: non-ASCII host names are not supported")
		}
	}
	if net.ParseIP(host) == nil && host != "" && strings.Trim(host, "0123456789.") == "" {
		return errors.New("JDBC_URL: a host made of digits and dots must be a plain IPv4 address")
	}
	return nil
}

// javaSNI is the server name Java's TLS client sends for host (pgjdbc leaves SNI to JSSE; measured with pgjdbc 42.7.5 on
// Java 17, 2026-12-21): one trailing dot removed, then only a name with a dot whose labels are all letters, digits and inner
// hyphens (IDN STD3), as written; nothing for IP addresses, single-label names (localhost, postgres) or names with '_'.
func javaSNI(host string) string {
	h := strings.TrimSuffix(host, ".")
	if net.ParseIP(h) != nil || !strings.Contains(h, ".") {
		return ""
	}
	for _, label := range strings.Split(h, ".") {
		if !ldhLabel(label) {
			return ""
		}
	}
	return h
}

func ldhLabel(l string) bool {
	if len(l) == 0 || len(l) > 63 || l[0] == '-' || l[len(l)-1] == '-' {
		return false
	}
	for i := 0; i < len(l); i++ {
		c := l[i]
		if !(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '-') {
			return false
		}
	}
	return true
}

// matchJavaTLS makes every TLS attempt send the server name Java would. In verify-full pgx needs ServerName for its host
// check, which would also send it as SNI; there the same check (chain against sslrootcert, then the host name) runs in
// VerifyConnection instead, so ServerName can carry Java's SNI or nothing. The other modes use ServerName for SNI only.
func matchJavaTLS(cc *pgconn.Config, sslmode string) {
	apply := func(host string, tc *tls.Config) {
		if tc == nil {
			return
		}
		if sslmode == "verify-full" {
			roots := tc.RootCAs
			tc.InsecureSkipVerify = true
			tc.VerifyConnection = func(cs tls.ConnectionState) error { return verifyServer(cs, roots, host) }
		}
		tc.ServerName = javaSNI(host)
	}
	apply(cc.Host, cc.TLSConfig)
	for _, f := range cc.Fallbacks {
		apply(f.Host, f.TLSConfig)
	}
}

// verifyServer is crypto/tls's own server check (handshake_client.go verifyServerCertificate) with the host name given
// here rather than taken from ServerName: the chain up to roots (server-auth usage), then the name or IP address.
func verifyServer(cs tls.ConnectionState, roots *x509.CertPool, host string) error {
	if len(cs.PeerCertificates) == 0 {
		return errors.New("the server sent no certificate")
	}
	opts := x509.VerifyOptions{Roots: roots, DNSName: host, Intermediates: x509.NewCertPool()}
	for _, c := range cs.PeerCertificates[1:] {
		opts.Intermediates.AddCert(c)
	}
	_, err := cs.PeerCertificates[0].Verify(opts)
	return err
}
