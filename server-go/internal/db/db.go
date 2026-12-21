// Package db opens the PostgreSQL pool and checks that Flyway has brought the schema to the version this server expects.
// The Go server never migrates (server-go-plan S3): the Flyway CLI container applies server/src/main/resources/db/migration
// before the server starts, so flyway_schema_history stays exactly what the Kotlin server (and a rollback to it) reads.
package db

import (
	"context"
	"errors"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
)

// PoolConfig converts JDBC_URL, DB_USER and DB_PASSWORD (server/.../db/Db.kt open: HikariCP with maximumPoolSize, minimumIdle
// 1, READ COMMITTED) into a pgx pool configuration. pgx also reads PG* environment variables and files under $HOME as
// defaults; none of them can change the result (pgxpin.go lists each and how it is kept out).
func PoolConfig(jdbcURL, user, password string, poolSize int32) (*pgxpool.Config, error) {
	spec, err := parseJDBCURL(jdbcURL)
	if err != nil {
		return nil, err
	}
	if err := checkPGEnvironment(); err != nil {
		return nil, err
	}
	if root := spec.params["sslrootcert"]; root != "" {
		if err := checkRootCert(root); err != nil {
			return nil, err
		}
	}
	cfg, err := pgxpool.ParseConfig(spec.keywordString(user, password))
	if err != nil {
		// pgx's message may quote the settings: say only that the conversion failed.
		return nil, errors.New("JDBC_URL: the converted connection settings were refused")
	}
	cfg.MaxConns = poolSize
	cfg.MinConns = 1
	cfg.ConnConfig.RuntimeParams = spec.runtimeParams()
	cfg.ConnConfig.RuntimeParams["default_transaction_isolation"] = "read committed"
	matchJavaTLS(&cfg.ConnConfig.Config, spec.params["sslmode"])
	return cfg, nil
}

// Open connects and pings once, so a wrong address or password stops startup as Hikari's first connection does.
func Open(ctx context.Context, jdbcURL, user, password string, poolSize int32) (*pgxpool.Pool, error) {
	cfg, err := PoolConfig(jdbcURL, user, password, poolSize)
	if err != nil {
		return nil, err
	}
	pool, err := pgxpool.NewWithConfig(ctx, cfg)
	if err != nil {
		return nil, err
	}
	if err := pool.Ping(ctx); err != nil {
		pool.Close()
		return nil, err
	}
	return pool, nil
}

// Ping is the readiness probe's database check (Routes.kt /api/health/ready: SELECT 1 in a read-only transaction).
func Ping(ctx context.Context, pool *pgxpool.Pool) error {
	return pgx.BeginTxFunc(ctx, pool, pgx.TxOptions{AccessMode: pgx.ReadOnly}, func(tx pgx.Tx) error {
		_, err := tx.Exec(ctx, "SELECT 1")
		return err
	})
}
