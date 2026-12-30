// Command server is the Larmu API server (Go). It reads the same environment as the Kotlin server
// (server/src/main/kotlin/app/larmu/server/Application.kt main), checks that Flyway has migrated the database to the
// expected version instead of migrating it, and serves until SIGTERM.
//
//	server                   serve
//	server healthcheck       exit 0 when http://localhost:$SERVER_PORT/api/health/ready answers 200 (the image has no curl)
//	server check-zone-names  what this server does with each zone name read from stdin (tzdb.go)
package main

import (
	"context"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"net"
	"net/http"
	"os"
	"os/signal"
	"strconv"
	"syscall"
	"time"

	"github.com/jackc/pgx/v5/pgxpool"

	"larmu.app/server/internal/auth"
	"larmu.app/server/internal/clock"
	"larmu.app/server/internal/config"
	"larmu.app/server/internal/db"
	"larmu.app/server/internal/hub"
	"larmu.app/server/internal/push"
	"larmu.app/server/internal/redact"
	"larmu.app/server/internal/server"
	"larmu.app/server/internal/service"
	"larmu.app/server/internal/worker"
)

// shutdownTimeout is Application.kt's server.stop(1_000, 10_000) upper bound; Compose's stop_grace_period is 20 s.
const shutdownTimeout = 10 * time.Second

func main() {
	os.Exit(run(os.Args[1:], os.Stdout, os.Stderr))
}

func run(args []string, stdout, stderr io.Writer) int {
	log := slog.New(slog.NewJSONHandler(stdout, &slog.HandlerOptions{Level: slog.LevelInfo}))
	if len(args) > 0 {
		switch {
		case args[0] == "healthcheck":
			return healthcheck(os.Getenv("SERVER_PORT"))
		case args[0] == "check-zone-names":
			return checkZoneNames(args[1:], os.Stdin, stdout, stderr, os.Getenv)
		case isMaintenance(args):
			return runMaintenance(args, log, stderr, os.Getenv)
		default:
			// Unlike the Kotlin main (an unknown word starts the service), a mistyped runbook command must not start a second
			// server on the same database.
			fmt.Fprintln(stderr, "usage: server [healthcheck | check-zone-names | unseal-receipts | reapply-revocations <journal-dir> | "+
				"start-sync-generation <journal-dir> "+afterRestore+"]")
			return 2
		}
	}
	ctx, stop := signal.NotifyContext(context.Background(), syscall.SIGTERM, os.Interrupt)
	defer stop()
	if err := serve(ctx, log, os.Getenv); err != nil {
		log.Error("server stopped", "error", err.Error())
		return 1
	}
	return 0
}

// serve runs the server until ctx ends (SIGTERM), then shuts down gracefully.
func serve(ctx context.Context, log *slog.Logger, getenv func(string) string) error {
	cfg, warnings, err := config.FromLookup(getenv)
	if err != nil {
		return fmt.Errorf("configuration: %w", err) // names the variable, never its value
	}
	for _, w := range warnings {
		log.Warn(w)
	}
	log.Info("starting", "config", cfg)
	if err := checkTzdb(log, cfg, getenv); err != nil {
		return err
	}
	if hooks := testHooks(getenv); hooks != nil {
		return hooks(ctx, log, cfg) // the parity build (-tags testhooks): per-scenario servers behind a control port
	}
	verifier, err := newVerifier(cfg, clock.System{}, log, getenv)
	if err != nil {
		return err
	}
	// Built whether or not this instance runs the worker, as buildApp does: a bad key file stops the start either way.
	sender, err := newSender(ctx, cfg, log, getenv)
	if err != nil {
		return err
	}
	admin, err := newAuthAdmin(ctx, verifier)
	if err != nil {
		return err
	}

	pool, err := db.Open(ctx, cfg.JDBCURL, cfg.DBUser, cfg.DBPassword(), config.DBPoolSize)
	if err != nil {
		return errors.New("database connection failed: " + redact.Error(err))
	}
	defer pool.Close()
	if err := db.CheckSchema(ctx, pool, db.ExpectedSchemaVersion); err != nil {
		var se *db.SchemaError
		if errors.As(err, &se) {
			return errors.New("database schema: " + se.Reason)
		}
		return errors.New("database schema check failed: " + redact.Error(err))
	}
	log.Info("database schema", "version", db.ExpectedSchemaVersion)

	app := buildApp(cfg, pool, clock.System{}, verifier, log)
	app.AuthAdmin = admin
	// Application.kt main: LISTEN (with the worker and housekeeping) runs only with WORKER_ENABLED, and readiness then
	// waits for it (ServerRuntime.ready).
	ready := func() bool { return true }
	if cfg.WorkerEnabled {
		delivery := worker.New(app, sender, log, worker.Options{})
		listener, err := newListener(cfg, app, log)
		if err != nil {
			return err
		}
		listener.OnOutbox = delivery.Wake // ServerRuntime: Listener(..., worker::wake, app.hub)
		go delivery.Run(ctx)
		go listener.Run(ctx)
		// ServerRuntime.start: housekeeping (the rights jobs, the journal's export, retention) with the worker.
		housekeeping := &service.Housekeeping{App: app, JournalDir: cfg.RevocationJournalDir}
		go housekeeping.Run(ctx, housekeepingInterval)
		ready = listener.Connected
	}
	handler := server.Handler(server.Deps{
		Log:    log,
		PingDB: func(ctx context.Context) error { return db.Ping(ctx, pool) },
		Ready:  ready,
		App:    app,
	})
	srv := &http.Server{
		Addr:              net.JoinHostPort(cfg.Host, strconv.Itoa(cfg.Port)),
		Handler:           handler,
		ReadHeaderTimeout: 10 * time.Second,
		IdleTimeout:       2 * time.Minute,
		// No read/write timeout: the event stream and the QR sign-in long-poll stay open (G5/G6).
		ErrorLog: slog.NewLogLogger(log.Handler(), slog.LevelWarn),
	}
	srv.RegisterOnShutdown(app.Hub.Shutdown)     // open event streams end, so Shutdown does not wait out their clients
	srv.RegisterOnShutdown(app.StopPairingWaits) // and the QR long-polls answer the state they read
	ln, err := net.Listen("tcp", srv.Addr)
	if err != nil {
		return fmt.Errorf("listen: %w", err)
	}
	log.Info("listening", "address", ln.Addr().String())
	served := make(chan error, 1)
	go func() { served <- srv.Serve(ln) }()
	select {
	case err := <-served:
		return err
	case <-ctx.Done():
	}
	log.Info("shutting down")
	shutdownCtx, cancel := context.WithTimeout(context.Background(), shutdownTimeout)
	defer cancel()
	if err := srv.Shutdown(shutdownCtx); err != nil {
		return fmt.Errorf("shutdown: %w", err)
	}
	return nil
}

// housekeepingInterval is Housekeeping's 60 seconds; the end-to-end test shortens it.
var housekeepingInterval = service.HousekeepingInterval

// buildApp wires the service over the pool, clock source and ID-token verifier.
func buildApp(cfg *config.Config, pool *pgxpool.Pool, src clock.Source, verifier auth.Verifier, log *slog.Logger) *service.App {
	return service.NewApp(cfg, pool, src, verifier, log)
}

// newListener is the LISTEN connection on the database the pool uses (same URL, user and TLS); serve sets its outbox
// callback to the delivery worker's wake.
func newListener(cfg *config.Config, app *service.App, log *slog.Logger) (*hub.Listener, error) {
	pc, err := db.PoolConfig(cfg.JDBCURL, cfg.DBUser, cfg.DBPassword(), 1)
	if err != nil {
		return nil, errors.New("database configuration: " + redact.Error(err))
	}
	return &hub.Listener{Config: pc.ConnConfig, Hub: app.Hub, Log: log}, nil
}

// newVerifier picks the ID-token verifier (Application.kt buildApp, FirebaseSupport.app). Firebase mode reads the
// service-account key file here, so a bad one stops the start instead of failing every sign-in.
func newVerifier(cfg *config.Config, src clock.Source, log *slog.Logger, getenv func(string) string) (auth.Verifier, error) {
	switch cfg.AuthVerifier {
	case config.AuthDevInsecure:
		log.Warn("AUTH_VERIFIER=dev-insecure: local development only, never production")
		return auth.DevInsecure{Now: src.Now}, nil // the raw clock, as there
	case config.AuthDisabled:
		return auth.Disabled{}, nil
	}
	// The SDK's emulator mode skips the kid, algorithm and signature checks; the Go server has none (README).
	if getenv("FIREBASE_AUTH_EMULATOR_HOST") != "" {
		return nil, errors.New("AUTH_VERIFIER=firebase: FIREBASE_AUTH_EMULATOR_HOST is set, and the Go server has no emulator mode")
	}
	account, project, err := firebaseAccount(cfg, getenv)
	if err != nil {
		return nil, fmt.Errorf("AUTH_VERIFIER=firebase: %w", err)
	}
	verifier, err := auth.NewFirebase(auth.FirebaseOptions{ProjectID: project, Credentials: account, Log: log})
	if err != nil {
		return nil, err
	}
	from := "FIREBASE_PROJECT_ID"
	if cfg.FirebaseProjectID == "" {
		from = "credentials or environment"
	}
	log.Info("firebase id token verifier ready", "project", project, "from", from)
	return verifier, nil
}

// healthcheck is the Compose healthcheck: the Kotlin image ran curl --fail on the same URL.
func healthcheck(port string) int {
	if port == "" {
		port = "8080"
	}
	if _, err := strconv.ParseUint(port, 10, 16); err != nil {
		return 1
	}
	client := &http.Client{Timeout: 4 * time.Second}
	resp, err := client.Get("http://" + net.JoinHostPort("localhost", port) + "/api/health/ready")
	if err != nil {
		return 1
	}
	defer resp.Body.Close()
	_, _ = io.Copy(io.Discard, resp.Body)
	if resp.StatusCode != http.StatusOK {
		return 1
	}
	return 0
}

// firebaseAccount is what FirebaseSupport.app reads for both the verifier and FCM: the service-account key file
// (FIREBASE_CREDENTIALS_B64, else FIREBASE_CREDENTIALS_FILE) and the project (FIREBASE_PROJECT_ID, the key file's
// project_id, GOOGLE_CLOUD_PROJECT, GCLOUD_PROJECT). A bad key file or no project stops the start.
func firebaseAccount(cfg *config.Config, getenv func(string) string) (*auth.ServiceAccount, string, error) {
	data := cfg.FirebaseCredentialsJSON()
	if data == nil {
		file, err := os.ReadFile(cfg.FirebaseCredentialsFile)
		if err != nil {
			return nil, "", errors.New("FIREBASE_CREDENTIALS_FILE is not readable")
		}
		data = file
	}
	account, err := auth.ParseServiceAccount(data)
	if err != nil {
		return nil, "", err // names the field, never the file
	}
	project := auth.ResolveProjectID(cfg.FirebaseProjectID, account, getenv)
	if project == "" {
		// The SDK starts and then fails every verifyIdToken (503) or every send; the Go server refuses to start instead.
		return nil, "", errors.New("no project ID (FIREBASE_PROJECT_ID, the key file's project_id, GOOGLE_CLOUD_PROJECT or GCLOUD_PROJECT)")
	}
	return account, project, nil
}

// newAuthAdmin is Application.kt:85: with the Firebase verifier, FirebaseAuthAdmin on its FirebaseApp (the Firebase
// Admin Go SDK's auth client over the verifier's access tokens, ADR 0039); otherwise NoopAuthAdmin.
func newAuthAdmin(ctx context.Context, verifier auth.Verifier) (service.AuthAdmin, error) {
	f, ok := verifier.(*auth.Firebase)
	if !ok {
		return service.NoopAuthAdmin{}, nil
	}
	admin, err := f.Admin(ctx)
	if err != nil {
		return nil, fmt.Errorf("AUTH_VERIFIER=firebase: %w", err)
	}
	return admin, nil
}

// newSender is PUSH_SENDER (Application.kt buildApp): disabled, log, or FCM through the Firebase Admin Go SDK (ADR 0039)
// with the service account's access tokens.
func newSender(ctx context.Context, cfg *config.Config, log *slog.Logger, getenv func(string) string) (push.Sender, error) {
	switch cfg.PushMode {
	case config.PushLog:
		return push.Log{Log: log}, nil
	case config.PushDisabled:
		return push.Disabled{}, nil
	}
	account, project, err := firebaseAccount(cfg, getenv)
	if err != nil {
		return nil, fmt.Errorf("PUSH_SENDER=fcm: %w", err)
	}
	sender, err := push.NewFCM(ctx, push.FCMOptions{ProjectID: project, API: &auth.API{
		Tokens: auth.ServiceAccountTokens(account, nil), QuotaProject: account.QuotaProjectID,
	}})
	if err != nil {
		return nil, fmt.Errorf("PUSH_SENDER=fcm: %w", err)
	}
	log.Info("fcm sender ready", "project", project)
	return sender, nil
}
