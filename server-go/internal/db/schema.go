package db

import (
	"context"
	"fmt"
	"strconv"

	"github.com/jackc/pgx/v5"
)

// ExpectedSchemaVersion is the newest Flyway migration this server's SQL is written for
// (server/src/main/resources/db/migration/V13__web_pairings.sql). TestExpectedVersionIsNewestMigration keeps it in step.
const ExpectedSchemaVersion = 13

// SchemaError says why the database is not the schema this server expects; startup stops on it.
type SchemaError struct {
	Reason string
}

func (e *SchemaError) Error() string { return e.Reason }

// CheckSchema reads flyway_schema_history in a read-only transaction and returns a *SchemaError unless the newest
// successfully applied versioned migration is exactly expected and no failed migration is recorded. Older means the
// migrate service did not run, newer means this image is older than the database; both refuse to start (server-go-plan 2).
// Checksums are Flyway's own check (validateOnMigrate) in the migrate container, which reads the same SQL files.
func CheckSchema(ctx context.Context, pool interface {
	BeginTx(context.Context, pgx.TxOptions) (pgx.Tx, error)
}, expected int) error {
	tx, err := pool.BeginTx(ctx, pgx.TxOptions{AccessMode: pgx.ReadOnly})
	if err != nil {
		return err
	}
	defer tx.Rollback(ctx) //nolint:errcheck // read-only: nothing to keep

	var exists bool
	if err := tx.QueryRow(ctx, "SELECT to_regclass('flyway_schema_history') IS NOT NULL").Scan(&exists); err != nil {
		return err
	}
	if !exists {
		return &SchemaError{Reason: fmt.Sprintf("flyway_schema_history not found: run the migrate service (Flyway) to V%d first", expected)}
	}
	rows, err := tx.Query(ctx, "SELECT version, success FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank")
	if err != nil {
		return err
	}
	defer rows.Close()
	latest := -1
	for rows.Next() {
		var version string
		var success bool
		if err := rows.Scan(&version, &success); err != nil {
			return err
		}
		n, err := strconv.Atoi(version)
		if err != nil || n < 0 {
			// Every migration here is V<integer>; anything else was not made by this repository.
			return &SchemaError{Reason: fmt.Sprintf("flyway_schema_history holds version %q, which is not V<integer>", truncate(version))}
		}
		if !success {
			return &SchemaError{Reason: fmt.Sprintf("flyway_schema_history records a failed migration V%d: repair it with Flyway before starting", n)}
		}
		latest = max(latest, n)
	}
	if err := rows.Err(); err != nil {
		return err
	}
	switch {
	case latest < 0:
		return &SchemaError{Reason: fmt.Sprintf("flyway_schema_history has no applied migration: run the migrate service to V%d first", expected)}
	case latest < expected:
		return &SchemaError{Reason: fmt.Sprintf("database schema is at V%d, this server needs V%d: run the migrate service first", latest, expected)}
	case latest > expected:
		return &SchemaError{Reason: fmt.Sprintf("database schema is at V%d, newer than this server's V%d: use a server image built for V%d", latest, expected, latest)}
	}
	return nil
}

func truncate(s string) string {
	if len(s) > 50 {
		return s[:50]
	}
	return s
}
