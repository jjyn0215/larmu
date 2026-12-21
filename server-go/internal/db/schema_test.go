package db

import (
	"context"
	"errors"
	"os"
	"regexp"
	"strconv"
	"strings"
	"testing"

	"larmu.app/server/internal/testdb"
)

func TestExpectedVersionIsNewestMigration(t *testing.T) {
	entries, err := os.ReadDir(testdb.MigrationsDir(t))
	if err != nil {
		t.Fatal(err)
	}
	name := regexp.MustCompile(`^V([0-9]+)__[a-z0-9_]+\.sql$`)
	seen := map[int]bool{}
	newest := 0
	for _, e := range entries {
		m := name.FindStringSubmatch(e.Name())
		if m == nil {
			t.Errorf("%s is not a V<n>__name.sql migration", e.Name())
			continue
		}
		v, _ := strconv.Atoi(m[1])
		if seen[v] {
			t.Errorf("V%d appears twice", v)
		}
		seen[v] = true
		newest = max(newest, v)
	}
	if newest != ExpectedSchemaVersion {
		t.Errorf("newest migration is V%d, ExpectedSchemaVersion is %d: update it with the SQL this server needs", newest, ExpectedSchemaVersion)
	}
}

func TestCheckSchema(t *testing.T) {
	pg := testdb.Postgres(t)
	released := testdb.Released()
	v13failed := "13"
	cases := []struct {
		name    string
		noTable bool
		rows    []testdb.HistoryRow
		want    string // "" = accepted
	}{
		{"no history table", true, nil, "flyway_schema_history not found"},
		{"empty history", false, nil, "no applied migration"},
		{"released V1–V13 without V10", false, released, ""},
		{"behind", false, released[:len(released)-1], "database schema is at V12, this server needs V13"},
		{"ahead", false, append(append([]testdb.HistoryRow{}, released...), testdb.V("14")), "newer than this server's V13"},
		{"failed newest", false, append(append([]testdb.HistoryRow{}, released[:len(released)-1]...), testdb.HistoryRow{Version: &v13failed}), "failed migration V13"},
		{"repeatable rows ignored", false, append(append([]testdb.HistoryRow{}, released...), testdb.HistoryRow{Success: true}), ""},
		{"Flyway's schema marker V0", false, append([]testdb.HistoryRow{testdb.V("0")}, released...), ""},
		{"dotted version", false, append(append([]testdb.HistoryRow{}, released...), testdb.V("13.1")), "not V<integer>"},
	}
	ctx := context.Background()
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			jdbcURL, name := pg.NewDatabase(t)
			if !c.noTable {
				pg.WriteHistory(t, name, c.rows...)
			}
			pool, err := Open(ctx, jdbcURL, pg.User(), pg.Password(), 2)
			if err != nil {
				t.Fatal(err)
			}
			defer pool.Close()
			err = CheckSchema(ctx, pool, ExpectedSchemaVersion)
			if c.want == "" {
				if err != nil {
					t.Fatalf("refused: %v", err)
				}
				return
			}
			var se *SchemaError
			if !errors.As(err, &se) || !strings.Contains(se.Reason, c.want) {
				t.Fatalf("error %v, want a SchemaError with %q", err, c.want)
			}
			if c.noTable {
				var exists bool
				_ = pool.QueryRow(ctx, "SELECT to_regclass('flyway_schema_history') IS NOT NULL").Scan(&exists)
				if exists {
					t.Error("the check created the history table")
				}
			}
		})
	}
}

// The real thing: Flyway's CLI image (the migrate service) applies the repository's SQL, then the check accepts the result.
// It pulls the Flyway image, so it runs on CI or with LARMU_FLYWAY_TEST=1.
func TestCheckSchemaAfterFlywayMigrate(t *testing.T) {
	if os.Getenv("CI") == "" && os.Getenv("LARMU_FLYWAY_TEST") == "" {
		t.Skip("pulls the Flyway image: set LARMU_FLYWAY_TEST=1 (CI runs it)")
	}
	pg := testdb.Postgres(t)
	jdbcURL, name := pg.NewDatabase(t)
	first := pg.Migrate(t, name)
	if !strings.Contains(first, "now at version v13") {
		t.Errorf("first migrate output:\n%s", first)
	}
	ctx := context.Background()
	pool, err := Open(ctx, jdbcURL, pg.User(), pg.Password(), 2)
	if err != nil {
		t.Fatal(err)
	}
	defer pool.Close()
	if err := CheckSchema(ctx, pool, ExpectedSchemaVersion); err != nil {
		t.Fatalf("after flyway migrate: %v", err)
	}
	rows, err := pool.Query(ctx, "SELECT version, script, checksum, installed_by, success FROM flyway_schema_history ORDER BY installed_rank")
	if err != nil {
		t.Fatal(err)
	}
	var versions []string
	for rows.Next() {
		var version, script, by string
		var checksum int32
		var success bool
		if err := rows.Scan(&version, &script, &checksum, &by, &success); err != nil {
			t.Fatal(err)
		}
		versions = append(versions, version)
		// The Kotlin server's history (Flyway 11.8.2 in-process) has these values; checksums are Flyway's CRC32 over the
		// file's lines, recomputed independently in Python for V1 and V13.
		if (version == "1" && (script != "V1__outbox_skeleton.sql" || checksum != -1183049952)) ||
			(version == "13" && (script != "V13__web_pairings.sql" || checksum != 209360671)) || by != "alarm" || !success {
			t.Errorf("row V%s: %s %d %s %v", version, script, checksum, by, success)
		}
	}
	if strings.Join(versions, ",") != "1,2,3,4,5,6,7,8,9,11,12,13" {
		t.Errorf("versions %v", versions)
	}
	// A database already at V13 is "nothing to apply" (server-go-plan 4.3 step 2).
	again := pg.Migrate(t, name)
	if !strings.Contains(again, "is up to date. No migration necessary") {
		t.Errorf("second migrate output:\n%s", again)
	}
}

func TestOpenAgainstPostgres(t *testing.T) {
	pg := testdb.Postgres(t)
	ctx := context.Background()
	_, name := pg.NewDatabase(t)
	admin := pg.Connect(t, name)
	defer admin.Close(ctx)
	odd := `pa'ss\word "x" ü`
	for _, stmt := range []string{
		`CREATE ROLE odd_user LOGIN PASSWORD 'pa''ss\word "x" ü'`,
		`CREATE SCHEMA app AUTHORIZATION odd_user`,
	} {
		if _, err := admin.Exec(ctx, stmt); err != nil {
			t.Fatalf("%s: %v", stmt, err)
		}
	}
	pool, err := Open(ctx, pg.JDBCURL(name)+"?ApplicationName=larmu+go&currentSchema=app&loggerLevel=OFF", "odd_user", odd, 16)
	if err != nil {
		t.Fatalf("open with an odd password: %v", err)
	}
	defer pool.Close()
	var app, path, isolation, user string
	if err := pool.QueryRow(ctx, "SELECT current_setting('application_name'), current_setting('search_path'), current_setting('default_transaction_isolation'), current_user").
		Scan(&app, &path, &isolation, &user); err != nil {
		t.Fatal(err)
	}
	if app != "larmu go" || path != "app" || isolation != "read committed" || user != "odd_user" {
		t.Errorf("session: %q %q %q %q", app, path, isolation, user)
	}
	if pool.Config().MaxConns != 16 || pool.Config().MinConns != 1 {
		t.Errorf("pool %d/%d", pool.Config().MinConns, pool.Config().MaxConns)
	}
	if err := Ping(ctx, pool); err != nil {
		t.Errorf("ping: %v", err)
	}
	if _, err := Open(ctx, pg.JDBCURL(name), "odd_user", "wrong", 2); err == nil {
		t.Error("a wrong password connected")
	}
}
