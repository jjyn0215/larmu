package db

import (
	"crypto/x509"
	"errors"
	"fmt"
	"maps"
	"net/url"
	"os"
	"slices"
	"strconv"
	"strings"
)

// connSpec is a JDBC_URL taken apart: what pgjdbc (the Kotlin server's driver) would connect to.
type connSpec struct {
	hosts    []string
	ports    []int
	database string
	// params are libpq/pgx keyword settings (sslmode, application_name, connect_timeout, search_path, options, …).
	params map[string]string
	// user and password are set only when the URL itself carries them (pgjdbc lets them override DB_USER/DB_PASSWORD).
	user, password *string
}

const jdbcPrefix = "jdbc:postgresql:"

// pgjdbc's defaults that differ from pgx's: connectTimeout is 10 seconds there, none in pgx.
const defaultConnectTimeoutSeconds = "10"

// parseJDBCURL reads the pgjdbc URL forms the deploy uses (jdbc:postgresql://host:port/db, also several hosts, [IPv6],
// jdbc:postgresql:db and query parameters) the way org.postgresql.Driver.parseURL does: the database name and parameter
// values are URL-decoded (+ is a space there too), a missing port is 5432, a missing host localhost. Parameters the Go
// server cannot honour the same way are refused rather than dropped; errors never repeat the URL (it can hold a password).
func parseJDBCURL(raw string) (*connSpec, error) {
	if !strings.HasPrefix(raw, jdbcPrefix) {
		return nil, errors.New("JDBC_URL must start with jdbc:postgresql:")
	}
	rest := raw[len(jdbcPrefix):]
	query := ""
	if i := strings.IndexByte(rest, '?'); i >= 0 {
		rest, query = rest[:i], rest[i+1:]
	}
	spec := &connSpec{params: map[string]string{"sslmode": "prefer", "connect_timeout": defaultConnectTimeoutSeconds}}
	dbPart := rest
	if strings.HasPrefix(rest, "//") {
		server := rest[2:]
		slash := strings.IndexByte(server, '/')
		if slash < 0 {
			// pgjdbc refuses it as well ("JDBC URL must contain a / at the end of the host or port").
			return nil, errors.New("JDBC_URL must contain a / after the host or port")
		}
		hostList, db := server[:slash], server[slash+1:]
		dbPart = db
		for _, hp := range strings.Split(hostList, ",") {
			host, port, err := splitHostPort(hp)
			if err != nil {
				return nil, err
			}
			if err := checkHost(host); err != nil {
				return nil, err
			}
			spec.hosts = append(spec.hosts, host)
			spec.ports = append(spec.ports, port)
		}
	} else {
		spec.hosts, spec.ports = []string{"localhost"}, []int{5432}
	}
	db, err := url.QueryUnescape(dbPart)
	if err != nil {
		return nil, errors.New("JDBC_URL: the database name is not URL-encoded correctly")
	}
	spec.database = db
	if err := spec.applyQuery(query); err != nil {
		return nil, err
	}
	return spec, nil
}

func splitHostPort(hp string) (string, int, error) {
	host, portText := hp, ""
	if strings.HasPrefix(hp, "[") {
		end := strings.IndexByte(hp, ']')
		if end < 0 {
			return "", 0, errors.New("JDBC_URL: unterminated [IPv6] host")
		}
		host, portText = hp[1:end], strings.TrimPrefix(hp[end+1:], ":")
		if hp[end+1:] != "" && !strings.HasPrefix(hp[end+1:], ":") {
			return "", 0, errors.New("JDBC_URL: unexpected text after the [IPv6] host")
		}
	} else if i := strings.LastIndexByte(hp, ':'); i >= 0 {
		host, portText = hp[:i], hp[i+1:]
	}
	if host == "" {
		host = "localhost"
	}
	port := 5432
	if portText != "" {
		p, err := strconv.Atoi(portText)
		if err != nil || p < 1 || p > 65535 {
			return "", 0, errors.New("JDBC_URL: the port is not a number in 1..65535")
		}
		port = p
	}
	return host, port, nil
}

// applyQuery maps pgjdbc parameters onto pgx settings.
func (s *connSpec) applyQuery(query string) error {
	sslSet, ssl := false, false
	rootCert, hasRootCert := "", false
	for _, token := range strings.Split(query, "&") {
		if token == "" {
			continue
		}
		name, value, hasValue := strings.Cut(token, "=")
		if hasValue {
			v, err := url.QueryUnescape(value)
			if err != nil {
				return fmt.Errorf("JDBC_URL: the value of %s is not URL-encoded correctly", safeName(name))
			}
			value = v
		}
		switch name {
		case "user":
			if value == "" {
				// pgx would skip an empty user and take PGUSER or the OS account; pgjdbc sends the empty name, which the
				// server refuses. Neither connects, so say so at startup.
				return errors.New("JDBC_URL: user is empty")
			}
			s.user = &value
		case "password":
			s.password = &value
		case "sslmode":
			// pgjdbc SslMode.of compares with equalsIgnoreCase (REQUIRE is require); an empty value is refused there too.
			switch mode := strings.ToLower(value); mode {
			case "disable", "allow", "prefer", "require", "verify-ca", "verify-full":
				s.params["sslmode"] = mode
				sslSet = true
			default:
				return errors.New("JDBC_URL: sslmode must be disable, allow, prefer, require, verify-ca or verify-full (any case)")
			}
		case "ssl":
			// pgjdbc SslMode.of: without sslmode, ssl=true or a bare ssl means verify-full; anything else keeps prefer.
			ssl = !hasValue || value == "" || strings.EqualFold(value, "true")
		case "sslrootcert":
			rootCert, hasRootCert = value, true
		case "ApplicationName":
			s.params["application_name"] = value
		case "connectTimeout":
			n, err := strconv.Atoi(value)
			if err != nil || n < 0 {
				return errors.New("JDBC_URL: connectTimeout must be a whole number of seconds")
			}
			s.params["connect_timeout"] = strconv.Itoa(n)
		case "currentSchema":
			s.params["search_path"] = value
		case "options":
			s.params["options"] = value
		case "loggerLevel", "loggerFile":
			// pgjdbc's own logging (the Kotlin tests' Testcontainers URL carries loggerLevel=OFF): nothing to do here.
		default:
			return fmt.Errorf("JDBC_URL: parameter %s is not supported by the Go server", safeName(name))
		}
	}
	if ssl && !sslSet {
		s.params["sslmode"] = "verify-full"
	}
	return s.applyTLS(rootCert, hasRootCert)
}

// applyTLS makes pgx check certificates exactly when pgjdbc 42.7.5 does (LibPQFactory, measured 2026-12-21):
//
//   - disable, allow, prefer, require: pgjdbc never reads or checks a certificate (NonValidatingTM), sslrootcert or not.
//     libpq and pgx turn require+sslrootcert into verify-ca, so the root file is not passed on in these modes.
//   - verify-ca (chain only), verify-full (chain and host name): the chain is checked against sslrootcert. Without it pgjdbc
//     reads ~/.postgresql/root.crt (and fails when it is missing) while pgx would take the system pool, so that is refused;
//     so is sslrootcert=system, a file name to pgjdbc but the system pool to pgx.
//
// Client certificates are not supported (sslcert, sslkey are refused as parameters), and every TLS setting is written
// explicitly so pgx's home-directory files (~/.postgresql/*) and PGSSL* environment variables cannot change any of this:
// sslcertmode and sslnegotiation get pgjdbc's and pgx's own defaults, sslsni is off here because PoolConfig sets the server
// name the way Java does (matchJavaTLS).
func (s *connSpec) applyTLS(rootCert string, hasRootCert bool) error {
	switch mode := s.params["sslmode"]; mode {
	case "verify-ca", "verify-full":
		switch {
		case !hasRootCert || rootCert == "":
			return fmt.Errorf("JDBC_URL: sslmode=%s needs sslrootcert (the Go server does not fall back to ~/.postgresql/root.crt as pgjdbc does)", mode)
		case rootCert == "system":
			return errors.New("JDBC_URL: sslrootcert=system is a file name to pgjdbc but the system CA pool to pgx: give the file's path")
		}
		s.params["sslrootcert"] = rootCert
	default:
		s.params["sslrootcert"] = ""
	}
	s.params["sslcert"] = ""
	s.params["sslkey"] = ""
	s.params["sslpassword"] = ""
	s.params["sslcertmode"] = "allow"
	s.params["sslsni"] = "0"
	s.params["sslnegotiation"] = "postgres"
	return nil
}

// checkRootCert reads the sslrootcert file before pgx does, to stop startup with a plain reason. pgx takes PEM only;
// pgjdbc's CertificateFactory also takes DER, which is refused here rather than left to fail at the first connection.
func checkRootCert(path string) error {
	raw, err := os.ReadFile(path)
	if err != nil {
		return errors.New("JDBC_URL: the sslrootcert file cannot be read")
	}
	if !x509.NewCertPool().AppendCertsFromPEM(raw) {
		return errors.New("JDBC_URL: the sslrootcert file holds no PEM certificate (the Go server reads PEM only, not DER)")
	}
	return nil
}

// safeName keeps a parameter name printable and short in an error (names are not secret, but they are input).
func safeName(name string) string {
	if len(name) > 40 {
		name = name[:40]
	}
	return strconv.Quote(name)
}

// keywordString is the libpq keyword/value form pgx parses, every value quoted and escaped.
func (s *connSpec) keywordString(user, password string) string {
	if s.user != nil {
		user = *s.user
	}
	if s.password != nil {
		password = *s.password
	}
	ports := make([]string, len(s.ports))
	for i, p := range s.ports {
		ports[i] = strconv.Itoa(p)
	}
	kv := []string{
		"host=" + quote(strings.Join(s.hosts, ",")),
		"port=" + quote(strings.Join(ports, ",")),
		"user=" + quote(user),
		"password=" + quote(password),
	}
	// Always written, also empty (pgjdbc's empty database name; the server then takes the user name), so PGDATABASE cannot
	// fill it in.
	kv = append(kv, "dbname="+quote(s.database))
	settings := maps.Clone(pgxPinned)
	maps.Copy(settings, s.params)
	for _, k := range slices.Sorted(maps.Keys(settings)) {
		kv = append(kv, k+"="+quote(settings[k]))
	}
	return strings.Join(kv, " ")
}

func quote(v string) string {
	return "'" + strings.NewReplacer(`\`, `\\`, `'`, `\'`).Replace(v) + "'"
}
