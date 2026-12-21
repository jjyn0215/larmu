package db

import (
	"strings"
	"testing"
)

func TestParseJDBCURL(t *testing.T) {
	cases := []struct {
		url      string
		hosts    string
		ports    []int
		database string
		params   map[string]string
	}{
		{"jdbc:postgresql://postgres:5432/alarm", "postgres", []int{5432}, "alarm", nil},
		{"jdbc:postgresql://db.example/alarm", "db.example", []int{5432}, "alarm", nil},
		{"jdbc:postgresql://localhost:32768/test?loggerLevel=OFF", "localhost", []int{32768}, "test", nil},
		{"jdbc:postgresql://[::1]:5740/accounting", "::1", []int{5740}, "accounting", nil},
		{"jdbc:postgresql://[fe80::1]/x", "fe80::1", []int{5432}, "x", nil},
		{"jdbc:postgresql://h1:5432,h2:5433/db", "h1,h2", []int{5432, 5433}, "db", nil},
		{"jdbc:postgresql://host/", "host", []int{5432}, "", nil},
		{"jdbc:postgresql:alarm", "localhost", []int{5432}, "alarm", nil},
		{"jdbc:postgresql://host/my%20db+x", "host", []int{5432}, "my db x", nil},
		{"jdbc:postgresql://host/db?sslmode=require&ApplicationName=larmu+go&connectTimeout=3&currentSchema=s1",
			"host", []int{5432}, "db", map[string]string{"sslmode": "require", "application_name": "larmu go", "connect_timeout": "3", "search_path": "s1"}},
		{"jdbc:postgresql://host/db?ssl=true&sslrootcert=/ca.pem", "host", []int{5432}, "db", map[string]string{"sslmode": "verify-full", "sslrootcert": "/ca.pem"}},
		{"jdbc:postgresql://host/db?ssl&sslrootcert=/ca.pem", "host", []int{5432}, "db", map[string]string{"sslmode": "verify-full", "sslrootcert": "/ca.pem"}},
		{"jdbc:postgresql://host/db?sslmode=REQUIRE&sslrootcert=/ca.pem", "host", []int{5432}, "db", map[string]string{"sslmode": "require"}},
		{"jdbc:postgresql://host/db?ssl=false", "host", []int{5432}, "db", map[string]string{"sslmode": "prefer"}},
		{"jdbc:postgresql://host/db?ssl=true&sslmode=disable", "host", []int{5432}, "db", map[string]string{"sslmode": "disable"}},
	}
	for _, c := range cases {
		spec, err := parseJDBCURL(c.url)
		if err != nil {
			t.Errorf("%s: %v", c.url, err)
			continue
		}
		if strings.Join(spec.hosts, ",") != c.hosts || len(spec.ports) != len(c.ports) || spec.database != c.database {
			t.Errorf("%s: hosts %v ports %v db %q", c.url, spec.hosts, spec.ports, spec.database)
			continue
		}
		for i := range c.ports {
			if spec.ports[i] != c.ports[i] {
				t.Errorf("%s: ports %v", c.url, spec.ports)
			}
		}
		want := map[string]string{"sslmode": "prefer", "connect_timeout": "10", "sslrootcert": "", "sslcert": "", "sslkey": "",
			"sslpassword": "", "sslcertmode": "allow", "sslsni": "0", "sslnegotiation": "postgres"}
		for k, v := range c.params {
			want[k] = v
		}
		for k, v := range want {
			if spec.params[k] != v {
				t.Errorf("%s: %s = %q, want %q", c.url, k, spec.params[k], v)
			}
		}
		if len(spec.params) != len(want) {
			t.Errorf("%s: params %v, want %v", c.url, spec.params, want)
		}
	}
}

func TestParseJDBCURLRefusals(t *testing.T) {
	const secret = "hunter2-secret"
	cases := map[string]string{
		"postgres://u:" + secret + "@host/db":                "must start with jdbc:postgresql:",
		"jdbc:mysql://host/db":                               "must start with jdbc:postgresql:",
		"jdbc:postgresql://host:5432":                        "must contain a / after the host",
		"jdbc:postgresql://host:port/db":                     "port is not a number",
		"jdbc:postgresql://host:70000/db":                    "port is not a number",
		"jdbc:postgresql://[::1/db":                          "unterminated",
		"jdbc:postgresql://host/db?sslmode=on":               "sslmode must be",
		"jdbc:postgresql://host/db?sslfactory=" + secret:     `parameter "sslfactory" is not supported`,
		"jdbc:postgresql://host/db?targetServerType=primary": `parameter "targetServerType" is not supported`,
		"jdbc:postgresql://host/db?connectTimeout=" + secret: "connectTimeout must be",
		"jdbc:postgresql://host/db?password=%zz" + secret:    "not URL-encoded correctly",
	}
	for url, want := range cases {
		_, err := parseJDBCURL(url)
		if err == nil || !strings.Contains(err.Error(), want) {
			t.Errorf("%s: error %v, want %q", url, err, want)
			continue
		}
		if strings.Contains(err.Error(), secret) {
			t.Errorf("%s: error repeats the URL: %v", url, err)
		}
	}
}

func TestURLCredentialsOverrideEnvironment(t *testing.T) {
	// pgjdbc: properties in the URL win over the ones the pool passes (DB_USER/DB_PASSWORD).
	spec, err := parseJDBCURL("jdbc:postgresql://host/db?user=url-user&password=p%40ss")
	if err != nil {
		t.Fatal(err)
	}
	cfg, err := PoolConfig("jdbc:postgresql://host/db?user=url-user&password=p%40ss", "env-user", "env-pass", 16)
	if err != nil {
		t.Fatal(err)
	}
	if *spec.user != "url-user" || cfg.ConnConfig.User != "url-user" || cfg.ConnConfig.Password != "p@ss" {
		t.Errorf("user %q password override %v", cfg.ConnConfig.User, cfg.ConnConfig.Password == "p@ss")
	}
}

func TestPoolConfig(t *testing.T) {
	password := `pa'ss\word with spaces`
	cfg, err := PoolConfig("jdbc:postgresql://h1:5432,[::1]:5433/my'db?sslmode=disable&ApplicationName=larmu&options=-c%20statement_timeout%3D5000", "alarm", password, 16)
	if err != nil {
		t.Fatal(err)
	}
	cc := cfg.ConnConfig
	if cc.Host != "h1" || cc.Port != 5432 || len(cc.Fallbacks) != 1 || cc.Fallbacks[0].Host != "::1" || cc.Fallbacks[0].Port != 5433 {
		t.Errorf("hosts: %s:%d fallbacks %d", cc.Host, cc.Port, len(cc.Fallbacks))
	}
	if cc.Database != "my'db" || cc.User != "alarm" || cc.Password != password {
		t.Errorf("database %q user %q password escaped correctly: %v", cc.Database, cc.User, cc.Password == password)
	}
	if cc.RuntimeParams["application_name"] != "larmu" || cc.RuntimeParams["options"] != "-c statement_timeout=5000" ||
		cc.RuntimeParams["default_transaction_isolation"] != "read committed" {
		t.Errorf("runtime params %v", cc.RuntimeParams)
	}
	if cc.ConnectTimeout.Seconds() != 10 {
		t.Errorf("connect timeout %v", cc.ConnectTimeout)
	}
	if cfg.MaxConns != 16 || cfg.MinConns != 1 {
		t.Errorf("pool %d/%d", cfg.MinConns, cfg.MaxConns)
	}
}

func TestDefaultSSLModeIsPrefer(t *testing.T) {
	// pgjdbc's default sslmode=prefer: TLS first (not verified), then a plain connection.
	cfg, err := PoolConfig("jdbc:postgresql://postgres:5432/alarm", "alarm", "x", 16)
	if err != nil {
		t.Fatal(err)
	}
	cc := cfg.ConnConfig
	if cc.TLSConfig == nil || len(cc.Fallbacks) != 1 || cc.Fallbacks[0].TLSConfig != nil {
		t.Errorf("prefer: tls %v fallbacks %d", cc.TLSConfig != nil, len(cc.Fallbacks))
	}
}
