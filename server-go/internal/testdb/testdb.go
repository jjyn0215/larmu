// Package testdb starts PostgreSQL for tests with testcontainers-go: the same image as the Kotlin server's tests
// (server/src/test/kotlin/app/larmu/server/TestSupport.kt), one container per test binary, a fresh database per test, and
// Flyway's own CLI image to migrate one the way the migrate service does. Only _test.go files import it.
package testdb

import (
	"context"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"runtime"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/testcontainers/testcontainers-go"
	"github.com/testcontainers/testcontainers-go/modules/postgres"
	"github.com/testcontainers/testcontainers-go/network"
	"github.com/testcontainers/testcontainers-go/wait"
)

const (
	// PostgresImage is TestSupport.kt's image, pinned to the digest deploy/postgres-pitr.Dockerfile builds on.
	PostgresImage = "postgres:17.5-bookworm@sha256:fbcea1bd13b6a882cd6caa6b58db3ae5c102efe50ec625b3e2a5cbc50db5bfe4"
	// FlywayImage is the migrate service's image (deploy/compose.server-go.yaml): Flyway 11.8.1, the same minor as the Kotlin
	// server's flyway-core 11.8.2 (gradle/libs.versions.toml), so checksums and history rows are written the same way.
	FlywayImage = "flyway/flyway:11.8.1-alpine@sha256:e5c941be8cda7f641cdd80f267bc45297fb6d04ea9275f60d408cd4ba4f52354"

	user     = "alarm"
	password = "test-only-password"
	alias    = "pg"
)

// Instance is the running PostgreSQL.
type Instance struct {
	Host    string
	Port    int
	network string
}

var (
	once     sync.Once
	instance *Instance
	startErr error
	counter  atomic.Int64
)

// Postgres returns the shared PostgreSQL, starting it on first use. Without Docker the test is skipped, except on CI
// (CI=true) where it fails; -short skips it as well.
func Postgres(t testing.TB) *Instance {
	t.Helper()
	if testing.Short() {
		t.Skip("database test (-short)")
	}
	once.Do(func() { instance, startErr = start() })
	if startErr != nil {
		if os.Getenv("CI") != "" {
			t.Fatalf("PostgreSQL container: %v", startErr)
		}
		t.Skipf("PostgreSQL container unavailable (Docker?): %v", startErr)
	}
	return instance
}

func start() (*Instance, error) {
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Minute)
	defer cancel()
	nw, err := network.New(ctx)
	if err != nil {
		return nil, err
	}
	// Containers are removed by testcontainers' reaper when the test binary exits.
	c, err := postgres.Run(ctx, PostgresImage,
		postgres.WithDatabase("postgres"), postgres.WithUsername(user), postgres.WithPassword(password),
		network.WithNetwork([]string{alias}, nw),
		postgres.BasicWaitStrategies(),
	)
	if err != nil {
		return nil, err
	}
	host, err := c.Host(ctx)
	if err != nil {
		return nil, err
	}
	port, err := c.MappedPort(ctx, "5432/tcp")
	if err != nil {
		return nil, err
	}
	return &Instance{Host: host, Port: int(port.Num()), network: nw.Name}, nil
}

// User and Password are the test role's credentials (DB_USER, DB_PASSWORD).
func (i *Instance) User() string     { return user }
func (i *Instance) Password() string { return password }

// NewDatabase creates an empty database and returns its JDBC_URL as the host sees it, and its name.
func (i *Instance) NewDatabase(t testing.TB) (jdbcURL, name string) {
	t.Helper()
	name = fmt.Sprintf("t%d_%d", os.Getpid(), counter.Add(1))
	conn := i.Connect(t, "postgres")
	defer conn.Close(context.Background())
	if _, err := conn.Exec(context.Background(), "CREATE DATABASE "+pgx.Identifier{name}.Sanitize()); err != nil {
		t.Fatalf("create database: %v", err)
	}
	return i.JDBCURL(name), name
}

// JDBCURL is the host-side JDBC_URL of database name.
func (i *Instance) JDBCURL(name string) string {
	return fmt.Sprintf("jdbc:postgresql://%s:%d/%s", i.Host, i.Port, name)
}

// Connect opens a plain connection to database name (for test setup and inspection).
func (i *Instance) Connect(t testing.TB, name string) *pgx.Conn {
	t.Helper()
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	conn, err := pgx.Connect(ctx, fmt.Sprintf("postgres://%s:%s@%s:%d/%s?sslmode=disable", user, password, i.Host, i.Port, name))
	if err != nil {
		t.Fatalf("connect: %v", err)
	}
	return conn
}

// MigrationsDir is the Flyway SQL the Kotlin server ships (server/src/main/resources/db/migration).
func MigrationsDir(t testing.TB) string {
	t.Helper()
	_, file, _, _ := runtime.Caller(0)
	dir := filepath.Join(filepath.Dir(file), "..", "..", "..", "server", "src", "main", "resources", "db", "migration")
	if _, err := os.Stat(dir); err != nil {
		t.Fatalf("migrations: %v", err)
	}
	return dir
}

// Migrate runs the Flyway CLI image against database name, as the migrate service does, and returns its output.
func (i *Instance) Migrate(t testing.TB, name string) string {
	t.Helper()
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Minute)
	defer cancel()
	c, err := testcontainers.GenericContainer(ctx, testcontainers.GenericContainerRequest{
		ContainerRequest: testcontainers.ContainerRequest{
			Image:    FlywayImage,
			Networks: []string{i.network},
			Env: map[string]string{
				"FLYWAY_URL":                fmt.Sprintf("jdbc:postgresql://%s:5432/%s", alias, name),
				"FLYWAY_USER":               user,
				"FLYWAY_PASSWORD":           password,
				"FLYWAY_LOCATIONS":          "filesystem:/flyway/migration",
				"REDGATE_DISABLE_TELEMETRY": "true",
			},
			Cmd: []string{"migrate"},
			// A directory lands under the target's parent with its own name: /flyway/migration.
			Files:      []testcontainers.ContainerFile{{HostFilePath: MigrationsDir(t), ContainerFilePath: "/flyway/migration", FileMode: 0o755}},
			WaitingFor: wait.ForExit().WithExitTimeout(4 * time.Minute),
		},
		Started: true,
	})
	if err != nil {
		t.Fatalf("flyway: %v", err)
	}
	defer func() { _ = c.Terminate(context.Background()) }()
	logs := ""
	if r, err := c.Logs(ctx); err == nil {
		b, _ := io.ReadAll(io.LimitReader(r, 64<<10))
		_ = r.Close()
		logs = string(b)
	}
	state, err := c.State(ctx)
	if err != nil || state.ExitCode != 0 {
		t.Fatalf("flyway migrate failed (state %v, err %v):\n%s", state, err, logs)
	}
	return logs
}

// FlywayHistoryDDL is the table Flyway 11 creates (read from a database the Kotlin server migrated, 2026-12-21), for tests
// that write a history by hand.
const FlywayHistoryDDL = `CREATE TABLE flyway_schema_history (
	installed_rank integer NOT NULL PRIMARY KEY,
	version varchar(50),
	description varchar(200) NOT NULL,
	type varchar(20) NOT NULL,
	script varchar(1000) NOT NULL,
	checksum integer,
	installed_by varchar(100) NOT NULL,
	installed_on timestamp NOT NULL DEFAULT now(),
	execution_time integer NOT NULL,
	success boolean NOT NULL
)`

// HistoryRow is one hand-written flyway_schema_history row; a nil Version is a repeatable migration.
type HistoryRow struct {
	Version *string
	Success bool
}

// V is a successful versioned row.
func V(version string) HistoryRow { return HistoryRow{Version: &version, Success: true} }

// WriteHistory creates flyway_schema_history in database name with rows in order.
func (i *Instance) WriteHistory(t testing.TB, name string, rows ...HistoryRow) {
	t.Helper()
	conn := i.Connect(t, name)
	defer conn.Close(context.Background())
	ctx := context.Background()
	if _, err := conn.Exec(ctx, FlywayHistoryDDL); err != nil {
		t.Fatalf("history table: %v", err)
	}
	for rank, r := range rows {
		_, err := conn.Exec(ctx, `INSERT INTO flyway_schema_history (installed_rank, version, description, type, script, checksum, installed_by, execution_time, success)
			VALUES ($1, $2, 'test', 'SQL', 'test.sql', 0, 'alarm', 1, $3)`, rank+1, r.Version, r.Success)
		if err != nil {
			t.Fatalf("history row: %v", err)
		}
	}
}

// ApplySQL migrates database name without the Flyway image: every released migration's SQL in version order, then the
// history Flyway would have written (local runs; CI applies them with Flyway, Migrate).
func (i *Instance) ApplySQL(t testing.TB, name string) {
	t.Helper()
	conn := i.Connect(t, name)
	defer conn.Close(context.Background())
	for _, r := range Released() {
		files, _ := filepath.Glob(filepath.Join(MigrationsDir(t), "V"+*r.Version+"__*.sql"))
		if len(files) != 1 {
			t.Fatalf("migration V%s: %v", *r.Version, files)
		}
		sql, err := os.ReadFile(files[0])
		if err != nil {
			t.Fatal(err)
		}
		if _, err := conn.Exec(context.Background(), string(sql)); err != nil {
			t.Fatalf("migration V%s: %v", *r.Version, err)
		}
	}
	i.WriteHistory(t, name, Released()...)
}

// Released is the history of every migration in the repository: V1–V9, V11, V12, V13 (V10 is empty on purpose).
func Released() []HistoryRow {
	var rows []HistoryRow
	for _, v := range []string{"1", "2", "3", "4", "5", "6", "7", "8", "9", "11", "12", "13"} {
		rows = append(rows, V(v))
	}
	return rows
}
