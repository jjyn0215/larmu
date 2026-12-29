package main

import (
	"context"
	"errors"
	"fmt"
	"io"
	"log/slog"
	"os"
	"os/signal"
	"strconv"
	"strings"
	"syscall"

	"larmu.app/server/internal/auth"
	"larmu.app/server/internal/clock"
	"larmu.app/server/internal/config"
	"larmu.app/server/internal/db"
	"larmu.app/server/internal/redact"
	"larmu.app/server/internal/service"
)

// The maintenance commands (Application.kt runCommand), run with the service stopped, by the rollback and restore
// runbooks (deploy/README, docs/deploy-plan.md 4.2):
//
//	server unseal-receipts                                 sealed receipts back into clear, before starting an image without the seal
//	server reapply-revocations <journal-dir>               the revocation journal re-applied after a restore (idempotent)
//	server start-sync-generation <journal-dir> --after-restore   a new sync generation, once, right after that
//
// None builds the service: no Firebase, no push, no listener, no worker; the real clock. None migrates the database: each
// checks the schema version as the server does (Kotlin's reapply-revocations migrates the restored database first; Go
// leaves that to the migrate service, which the runbook runs before it).

// afterRestore is Application.kt AFTER_RESTORE: start-sync-generation runs only with it.
const afterRestore = "--after-restore"

// startSyncGenerationEffect is Application.kt START_SYNC_GENERATION_EFFECT, word for word: logged before the command runs
// and in its refusal without --after-restore.
const startSyncGenerationEffect = "start-sync-generation starts a new sync generation (S1-d6): every user's sync log jumps to it, so every device and browser " +
	"gets 410 FULL_SYNC_REQUIRED (SERVER_RESTORED) on its next sync and takes its next snapshot as a restored server's — the " +
	"server's values replace what a device holds, whatever the revisions, and changes still queued on a device (for example a " +
	"consent grant) can be lost. Run it exactly once, right after restoring the database (PITR or a dump), after " +
	"reapply-revocations, with the service stopped (deploy/README restore runbook). Never without a restore."

// maintenance is a parsed command line: which command, and its journal directory.
type maintenance struct {
	name string
	dir  string
}

// usageError is a refused command line (Kotlin: the require message of an IllegalArgumentException); exit status 2.
type usageError struct{ msg string }

func (e *usageError) Error() string { return e.msg }

// isMaintenance reports whether args name a maintenance command.
func isMaintenance(args []string) bool {
	if len(args) == 0 {
		return false
	}
	switch args[0] {
	case "unseal-receipts", "reapply-revocations", "start-sync-generation":
		return true
	}
	return false
}

// parseMaintenance checks the command line as runCommand does, with the same messages. Unlike runCommand, an argument it
// would ignore is refused (a second directory after reapply-revocations, anything after unseal-receipts), as
// start-sync-generation already refuses one there (s1d7 review): a runbook line that does not say what it means stops.
func parseMaintenance(args []string) (maintenance, error) {
	switch args[0] {
	case "unseal-receipts":
		if len(args) != 1 {
			return maintenance{}, &usageError{"usage: unseal-receipts (no arguments, got " + strconv.Itoa(len(args)-1) + ")"}
		}
		return maintenance{name: args[0]}, nil
	case "reapply-revocations":
		const usage = "usage: reapply-revocations <journal-dir>"
		if len(args) < 2 {
			return maintenance{}, &usageError{usage}
		}
		if len(args) > 2 {
			return maintenance{}, &usageError{usage + " (one journal directory, got " + strconv.Itoa(len(args)-1) + ")"}
		}
		return maintenance{name: args[0], dir: args[1]}, nil
	case "start-sync-generation":
		const usage = "usage: start-sync-generation <journal-dir> " + afterRestore
		var flags, positional []string
		for _, a := range args[1:] {
			if strings.HasPrefix(a, "--") {
				flags = append(flags, a)
			} else {
				positional = append(positional, a)
			}
		}
		if len(positional) != 1 {
			return maintenance{}, &usageError{usage + " (one journal directory, got " + strconv.Itoa(len(positional)) + ")"}
		}
		confirmed := false
		for _, f := range flags {
			if f != afterRestore {
				return maintenance{}, &usageError{usage + " (unknown option " + f + ")"}
			}
			confirmed = true
		}
		if !confirmed {
			return maintenance{}, &usageError{startSyncGenerationEffect + "\nRe-run with " + afterRestore + " to confirm."}
		}
		return maintenance{name: args[0], dir: positional[0]}, nil
	}
	return maintenance{}, &usageError{"unknown command " + args[0]}
}

// summaryItem is one number a command reports (Kotlin: a `name={}` of its log line).
type summaryItem struct {
	Name  string
	Value int64
}

// summary is what a command did: the Kotlin server's log line, as a message and its numbers in order.
type summary struct {
	Msg   string
	Items []summaryItem
}

func (s summary) attrs() []any {
	var out []any
	for _, it := range s.Items {
		out = append(out, it.Name, it.Value)
	}
	return out
}

// runMaintenance is the command's process: the configuration (as the service reads it), the command line, the database
// with its schema checked, then the command. Exit status 0 done, 1 failed, 2 refused command line.
func runMaintenance(args []string, log *slog.Logger, stderr io.Writer, getenv func(string) string) int {
	cfg, warnings, err := config.FromLookup(getenv)
	if err != nil {
		log.Error("configuration", "error", err.Error()) // names the variable, never its value
		return 1
	}
	for _, w := range warnings {
		log.Warn(w)
	}
	log.Info("starting", "config", cfg)
	cmd, err := parseMaintenance(args)
	if err != nil {
		fmt.Fprintln(stderr, err.Error())
		return 2
	}
	if cmd.name == "start-sync-generation" {
		log.Info("start-sync-generation", "effect", startSyncGenerationEffect)
	}
	ctx, stop := signal.NotifyContext(context.Background(), syscall.SIGTERM, os.Interrupt)
	defer stop()
	pool, err := db.Open(ctx, cfg.JDBCURL, cfg.DBUser, cfg.DBPassword(), 2)
	if err != nil {
		log.Error("database connection failed", "error", redact.Error(err))
		return 1
	}
	defer pool.Close()
	if err := db.CheckSchema(ctx, pool, db.ExpectedSchemaVersion); err != nil {
		var se *db.SchemaError
		if errors.As(err, &se) {
			log.Error("database schema", "error", se.Reason)
		} else {
			log.Error("database schema check failed", "error", redact.Error(err))
		}
		return 1
	}
	app := service.NewApp(cfg, pool, clock.System{}, auth.Disabled{}, log)
	done, err := execMaintenance(ctx, cmd, app)
	if err != nil {
		log.Error(cmd.name+" failed", "error", failure(err))
		return 1
	}
	log.Info(done.Msg, done.attrs()...)
	return 0
}

// dirError is a journal directory start-sync-generation does not find.
type dirError struct{ dir string }

func (e *dirError) Error() string {
	return "journal directory " + e.dir + ": not an existing directory"
}

// failure is a command's error as runMaintenance logs it: the text of the errors the command writes for the operator (a
// journal it cannot read, a missing directory, a generation out of range), else redacted as in every other log line (a
// database error's message can carry values). Kotlin prints the exception, message and all.
func failure(err error) string {
	var je *service.JournalError
	var de *dirError
	if errors.As(err, &je) || errors.As(err, &de) || errors.Is(err, service.ErrSyncGenerationRange) {
		return err.Error()
	}
	return redact.Error(err)
}

// execMaintenance runs a parsed command on app (the parity hooks call it with the scenario's app and clock).
func execMaintenance(ctx context.Context, cmd maintenance, app *service.App) (summary, error) {
	switch cmd.name {
	case "unseal-receipts":
		opened, unreadable, err := app.UnsealReceipts(ctx)
		if err != nil {
			return summary{}, err
		}
		return summary{"unsealed receipts", []summaryItem{{"opened", int64(opened)}, {"unreadable", int64(unreadable)}}}, nil
	case "reapply-revocations":
		entries, repairs, err := service.ReadJournal(cmd.dir)
		if err != nil {
			return summary{}, err
		}
		for _, r := range repairs {
			app.Log.Warn("revocation journal: dropped an entry cut off by a crash during an export (the journal holds that seq in full)",
				"file", r.File, "line", r.Line, "seq", r.Seq, "bytes", r.Dropped)
		}
		applied, err := app.ReapplyRevocations(ctx, entries)
		if err != nil {
			return summary{}, err
		}
		return summary{"reapplied revocations", []summaryItem{{"entries", int64(len(entries))}, {"applied", int64(applied)}}}, nil
	case "start-sync-generation":
		info, err := os.Stat(cmd.dir)
		if err != nil || !info.IsDir() {
			// Kotlin creates a missing directory (mkdirs) and records the generation there: at a restore a wrong path, and the
			// real journal directory would miss the generation.
			return summary{}, &dirError{cmd.dir}
		}
		before, err := service.ReadSyncGeneration(cmd.dir)
		if err != nil {
			return summary{}, err
		}
		generation, err := app.StartSyncGeneration(ctx, before, func(g int64) error { return service.WriteSyncGeneration(cmd.dir, g) })
		if err != nil {
			return summary{}, err
		}
		return summary{"sync generation started", []summaryItem{{"generation", generation}, {"recorded-before", before}}}, nil
	}
	return summary{}, fmt.Errorf("unknown command %s", cmd.name)
}
