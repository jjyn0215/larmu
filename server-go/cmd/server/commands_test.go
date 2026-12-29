package main

import (
	"bytes"
	"context"
	"crypto/rand"
	"encoding/base64"
	"errors"
	"log/slog"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"testing"

	"github.com/google/uuid"

	"larmu.app/server/internal/config"
	"larmu.app/server/internal/service"
	"larmu.app/server/internal/testdb"
)

// TestParseMaintenance pins runCommand's command lines and messages (Application.kt), and the arguments Go refuses where
// Kotlin ignores them.
func TestParseMaintenance(t *testing.T) {
	const usage = "usage: start-sync-generation <journal-dir> --after-restore"
	for _, c := range []struct {
		args    []string
		want    maintenance
		refused string
	}{
		{args: []string{"unseal-receipts"}, want: maintenance{name: "unseal-receipts"}},
		{args: []string{"reapply-revocations", "/j"}, want: maintenance{name: "reapply-revocations", dir: "/j"}},
		{args: []string{"reapply-revocations"}, refused: "usage: reapply-revocations <journal-dir>"},
		{args: []string{"start-sync-generation", "/j", "--after-restore"}, want: maintenance{name: "start-sync-generation", dir: "/j"}},
		{args: []string{"start-sync-generation", "--after-restore", "/j", "--after-restore"}, want: maintenance{name: "start-sync-generation", dir: "/j"}},
		{args: []string{"start-sync-generation", "-x", "--after-restore"}, want: maintenance{name: "start-sync-generation", dir: "-x"}},
		{args: []string{"start-sync-generation"}, refused: usage + " (one journal directory, got 0)"},
		{args: []string{"start-sync-generation", "--after-restore"}, refused: usage + " (one journal directory, got 0)"},
		{args: []string{"start-sync-generation", "/a", "/b", "--after-restore"}, refused: usage + " (one journal directory, got 2)"},
		{args: []string{"start-sync-generation", "/a", "--after-restore", "--force"}, refused: usage + " (unknown option --force)"},
		{args: []string{"start-sync-generation", "/a", "--after-restor", "--after-restore"}, refused: usage + " (unknown option --after-restor)"},
		{args: []string{"start-sync-generation", "/a"}, refused: startSyncGenerationEffect + "\nRe-run with --after-restore to confirm."},
		// Go only: Kotlin ignores these.
		{args: []string{"unseal-receipts", "now"}, refused: "usage: unseal-receipts (no arguments, got 1)"},
		{args: []string{"reapply-revocations", "/a", "/b"}, refused: "usage: reapply-revocations <journal-dir> (one journal directory, got 2)"},
	} {
		got, err := parseMaintenance(c.args)
		if c.refused != "" {
			var ue *usageError
			if !errors.As(err, &ue) || ue.msg != c.refused {
				t.Errorf("%q: %v, want refused %q", c.args, err, c.refused)
			}
			continue
		}
		if err != nil || got != c.want {
			t.Errorf("%q: %+v %v, want %+v", c.args, got, err, c.want)
		}
	}
	// Application.kt START_SYNC_GENERATION_EFFECT, word for word (the parity comparison reads the refusal).
	if !strings.HasPrefix(startSyncGenerationEffect, "start-sync-generation starts a new sync generation (S1-d6)") ||
		!strings.HasSuffix(startSyncGenerationEffect, "(deploy/README restore runbook). Never without a restore.") {
		t.Error("the effect text changed")
	}
}

// maintenanceEnv is a database with alice's account (event_seq 5, floor 0) and runMaintenance on it: command runs one
// command line (exit code, JSON logs, stderr); exec and value run SQL on the database.
type maintenanceEnv struct {
	env     map[string]string
	command func(args ...string) (int, string, string)
	exec    func(q string, args ...any)
	value   func(q string, args ...any) string
	user    uuid.UUID
}

func newMaintenanceEnv(t *testing.T) maintenanceEnv {
	t.Helper()
	pg := testdb.Postgres(t)
	jdbcURL, name := pg.NewDatabase(t)
	pg.ApplySQL(t, name)
	master := make([]byte, 32)
	if _, err := rand.Read(master); err != nil {
		t.Fatal(err)
	}
	env := map[string]string{"JDBC_URL": jdbcURL, "DB_USER": pg.User(), "DB_PASSWORD": pg.Password(), "APP_MASTER_KEY": base64.StdEncoding.EncodeToString(master),
		"DEPLOY_ENV": "dev", "AUTH_VERIFIER": "dev-insecure", "PUSH_SENDER": "log"}
	command := func(args ...string) (int, string, string) {
		t.Helper()
		var logs, stderr bytes.Buffer
		code := runMaintenance(args, slog.New(slog.NewJSONHandler(&logs, nil)), &stderr, envOf(env))
		return code, logs.String(), stderr.String()
	}
	conn := pg.Connect(t, name)
	t.Cleanup(func() { conn.Close(context.Background()) })
	exec := func(q string, args ...any) {
		t.Helper()
		if _, err := conn.Exec(context.Background(), q, args...); err != nil {
			t.Fatalf("%s: %v", q, err)
		}
	}
	value := func(q string, args ...any) string {
		t.Helper()
		var v string
		if err := conn.QueryRow(context.Background(), q, args...).Scan(&v); err != nil {
			t.Fatalf("%s: %v", q, err)
		}
		return v
	}
	user := uuid.New()
	exec(`INSERT INTO users (id, auth_subject, display_name, ui_language, format_locale, display_zone_id, hour_cycle, age16_confirmed_at,
		age_policy_version, terms_version, privacy_version, account_epoch, event_seq, event_floor, created_at, updated_at)
		VALUES ($1, 'dev:alice', 'Alice', 'ko', 'ko-KR', 'Asia/Seoul', 'H23', now(), 'a', 't', 'p', 1, 5, 0, now(), now())`, user)
	return maintenanceEnv{env: env, command: command, exec: exec, value: value, user: user}
}

// TestGenerationRollsBackWhenTheJournalCannotBeWritten (MaintenanceCommandTest.kt
// startSyncGenerationRollsBackWhenTheJournalDirectoryCannotBeWritten): when the sync-generation file cannot be written
// next to the journal, start-sync-generation fails (exit 1) and its database change is rolled back — the user's log as
// it was, no file; once the directory is writable the next run starts generation 1, not 2.
func TestGenerationRollsBackWhenTheJournalCannotBeWritten(t *testing.T) {
	if testing.Short() {
		t.Skip("database test")
	}
	if os.Geteuid() == 0 {
		// root writes into a read-only directory anyway, so there the failure cannot be made: skipped, not passed.
		t.Skip("needs a non-root user")
	}
	m := newMaintenanceEnv(t)
	m.exec(`UPDATE users SET event_seq = 42, event_floor = 0`)
	dir := t.TempDir()
	if err := os.Chmod(dir, 0o555); err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { os.Chmod(dir, 0o755) })
	code, logs, _ := m.command("start-sync-generation", dir, "--after-restore")
	if code != 1 || !strings.Contains(logs, `"msg":"start-sync-generation failed"`) || !strings.Contains(logs, "permission_denied") {
		t.Fatalf("exit %d\n%s", code, logs)
	}
	if got := m.value(`SELECT event_seq || ' ' || event_floor FROM users`); got != "42 0" {
		t.Errorf("the user's log after the failed run: %s", got)
	}
	if entries, err := os.ReadDir(dir); err != nil || len(entries) != 0 {
		t.Errorf("the journal directory after the failed run: %v %v", entries, err)
	}
	if err := os.Chmod(dir, 0o755); err != nil {
		t.Fatal(err)
	}
	if code, logs, _ := m.command("start-sync-generation", dir, "--after-restore"); code != 0 ||
		!strings.Contains(logs, `"generation":1,"recorded-before":0`) {
		t.Errorf("once writable: exit %d\n%s", code, logs)
	}
}

// TestMaintenanceCommands runs each command as the process does (run → runMaintenance: configuration, command line,
// schema check, then the command) on a database: exit statuses, what changed, and the log line with its numbers.
func TestMaintenanceCommands(t *testing.T) {
	if testing.Short() {
		t.Skip("database test")
	}
	m := newMaintenanceEnv(t)
	env, command, exec, value, user := m.env, m.command, m.exec, m.value, m.user

	cfg, _, err := config.FromLookup(envOf(env))
	if err != nil {
		t.Fatal(err)
	}

	t.Run("unseal-receipts", func(t *testing.T) {
		mine := service.SealReceipt(cfg.Keys.Receipt, user, "idem-1", `{"token":"secret"}`)
		other := make([]byte, 32)
		other[0] = 1
		exec(`INSERT INTO action_receipts (user_id, idem_key, request_hash, response_status, response_body, created_at) VALUES
			($1, 'idem-1', 'h', 201, $2, now()), ($1, 'idem-2', 'h', 201, $3, now()), ($1, 'idem-3', 'h', 201, 'sealed:v9:AAAA', now()),
			($1, 'idem-4', 'h', 200, '{"clear":true}', now())`, user, mine, service.SealReceipt(other, user, "idem-2", `{"token":"x"}`))
		code, logs, _ := command("unseal-receipts")
		if code != 0 || !strings.Contains(logs, `"msg":"unsealed receipts","opened":1,"unreadable":2`) {
			t.Fatalf("exit %d\n%s", code, logs)
		}
		if got := value(`SELECT response_body FROM action_receipts WHERE idem_key = 'idem-1'`); got != `{"token":"secret"}` {
			t.Errorf("opened body %q", got)
		}
		if got := value(`SELECT count(*)::text FROM action_receipts WHERE response_body LIKE 'sealed:%'`); got != "2" {
			t.Errorf("still sealed: %s", got)
		}
		if code, logs, _ := command("unseal-receipts"); code != 0 || !strings.Contains(logs, `"opened":0,"unreadable":2`) {
			t.Errorf("again: exit %d\n%s", code, logs)
		}
		if code, _, stderr := command("unseal-receipts", "x"); code != 2 || !strings.Contains(stderr, "usage: unseal-receipts") {
			t.Errorf("extra argument: exit %d %q", code, stderr)
		}
	})

	t.Run("start-sync-generation", func(t *testing.T) {
		dir := t.TempDir()
		if code, logs, _ := command("start-sync-generation", dir, "--after-restore"); code != 0 ||
			!strings.Contains(logs, `"msg":"sync generation started","generation":1,"recorded-before":0`) ||
			!strings.Contains(logs, `"msg":"start-sync-generation","effect":"start-sync-generation starts`) {
			t.Fatalf("exit %d\n%s", code, logs)
		}
		if got := value(`SELECT event_seq || ' ' || event_floor FROM users`); got != "1099511627776 1099511627776" {
			t.Errorf("the log after generation 1: %s", got)
		}
		if b, _ := os.ReadFile(filepath.Join(dir, service.SyncGenerationFile)); string(b) != "1\n" {
			t.Errorf("file %q", b)
		}
		if code, logs, _ := command("start-sync-generation", "--after-restore", dir); code != 0 || !strings.Contains(logs, `"generation":2,"recorded-before":1`) {
			t.Errorf("again: exit %d\n%s", code, logs)
		}
		// A recorded generation above the database's wins; one past the last a cursor holds is refused, nothing changed.
		if err := os.WriteFile(filepath.Join(dir, service.SyncGenerationFile), []byte("8388605\n"), 0o644); err != nil {
			t.Fatal(err)
		}
		if code, logs, _ := command("start-sync-generation", dir, "--after-restore"); code != 0 || !strings.Contains(logs, `"generation":8388606,"recorded-before":8388605`) {
			t.Errorf("the last generation: exit %d\n%s", code, logs)
		}
		before := value(`SELECT event_seq || ' ' || event_floor FROM users`)
		if code, logs, _ := command("start-sync-generation", dir, "--after-restore"); code != 1 || !strings.Contains(logs, "sync generation out of range") {
			t.Errorf("past the last generation: exit %d\n%s", code, logs)
		}
		if got := value(`SELECT event_seq || ' ' || event_floor FROM users`); got != before {
			t.Errorf("refused generation changed the log: %s → %s", before, got)
		}
		if b, _ := os.ReadFile(filepath.Join(dir, service.SyncGenerationFile)); string(b) != "8388606\n" {
			t.Errorf("refused generation changed the file: %q", b)
		}
		if code, _, stderr := command("start-sync-generation", dir); code != 2 || !strings.Contains(stderr, "Re-run with --after-restore to confirm.") {
			t.Errorf("without --after-restore: exit %d %q", code, stderr)
		}
		missing := filepath.Join(t.TempDir(), "missing")
		if code, logs, _ := command("start-sync-generation", missing, "--after-restore"); code != 1 || !strings.Contains(logs, "not an existing directory") {
			t.Errorf("a missing directory: exit %d\n%s", code, logs)
		}
		if _, err := os.Stat(missing); !os.IsNotExist(err) {
			t.Errorf("a missing directory was made: %v", err)
		}
	})

	t.Run("reapply-revocations", func(t *testing.T) {
		dir := t.TempDir()
		journal := `{"seq":1,"kind":"ACCOUNT_SESSIONS_REVOKED","userId":"` + user.String() + `","epoch":3,"at":"2026-12-29T00:00:00Z"}` + "\n" +
			`{"seq":2,"kind":"ACCOUNT_SESSIONS_REVOKED","userId":"` + uuid.NewString() + `","epoch":3,"at":"2026-12-29T00:00:00Z"}` + "\n"
		if err := os.WriteFile(filepath.Join(dir, "revocations-2026-12-29.jsonl"), []byte(journal), 0o644); err != nil {
			t.Fatal(err)
		}
		generation := `SELECT COALESCE(max(GREATEST(event_seq, event_floor) >> 40), 0)::text FROM users`
		before := value(generation)
		if code, logs, _ := command("reapply-revocations", dir); code != 0 || !strings.Contains(logs, `"msg":"reapplied revocations","entries":2,"applied":1`) {
			t.Fatalf("exit %d\n%s", code, logs)
		}
		if got := value(`SELECT account_epoch::text FROM users WHERE id = $1`, user); got != "3" {
			t.Errorf("account epoch %s", got)
		}
		if code, logs, _ := command("reapply-revocations", dir); code != 0 || !strings.Contains(logs, `"entries":2,"applied":0`) {
			t.Errorf("again: exit %d\n%s", code, logs)
		}
		// Re-applying starts no sync generation (Kotlin reapplyRevocationsMigratesToThisImageButNeedsNoFirebase).
		if _, err := os.Stat(filepath.Join(dir, "sync-generation")); !errors.Is(err, os.ErrNotExist) {
			t.Errorf("reapply wrote a sync-generation file: %v", err)
		}
		if got := value(generation); got != before {
			t.Errorf("reapply moved the sync generation: %s, was %s", got, before)
		}
		// A cut entry the next export wrote again is dropped with a warning; a cut-off last line refuses, nothing applied.
		cut := `{"seq":3,"kind":"ACCOUNT_SES`
		if err := os.WriteFile(filepath.Join(dir, "revocations-2026-12-30.jsonl"), []byte(cut+
			`{"seq":3,"kind":"ACCOUNT_SESSIONS_REVOKED","userId":"`+user.String()+`","epoch":4,"at":"2026-12-30T00:00:00Z"}`+"\n"), 0o644); err != nil {
			t.Fatal(err)
		}
		if code, logs, _ := command("reapply-revocations", dir); code != 0 || !strings.Contains(logs, `"entries":3,"applied":1`) ||
			!strings.Contains(logs, `"file":"revocations-2026-12-30.jsonl","line":1,"seq":3,"bytes":28`) {
			t.Errorf("a repaired line: exit %d\n%s", code, logs)
		}
		// A cut entry no file holds in full (a later export missed it, G6 3b review) refuses, nothing applied.
		lost := t.TempDir()
		if err := os.WriteFile(filepath.Join(lost, "revocations-2026-12-30.jsonl"), []byte(`{"seq":9,"kind":"ACCOUNT_SES`+
			`{"seq":8,"kind":"ACCOUNT_SESSIONS_REVOKED","userId":"`+user.String()+`","epoch":9,"at":"2026-12-30T00:00:00Z"}`+"\n"), 0o644); err != nil {
			t.Fatal(err)
		}
		if code, logs, _ := command("reapply-revocations", lost); code != 1 || !strings.Contains(logs, "revocations-2026-12-30.jsonl line 1: the entry of seq 9") {
			t.Errorf("a cut entry in no file: exit %d\n%s", code, logs)
		}
		if got := value(`SELECT account_epoch::text FROM users WHERE id = $1`, user); got != "4" {
			t.Errorf("account epoch after the refusal %s", got)
		}
		// An entry whose ID is not a canonical UUID is skipped with a warning naming its seq and kind, not the value.
		odd := t.TempDir()
		if err := os.WriteFile(filepath.Join(odd, "revocations-2026-12-30.jsonl"), []byte(
			`{"seq":4,"kind":"ACCOUNT_SESSIONS_REVOKED","userId":"1-2-3-4-5","epoch":9,"at":"2026-12-30T00:00:00Z"}`+"\n"+
				`{"seq":5,"kind":"SHARING_OFF","userId":"`+user.String()+`","subjectId":"0-0-0-0-77","epoch":9,"at":"2026-12-30T00:00:00Z"}`+"\n"), 0o644); err != nil {
			t.Fatal(err)
		}
		if code, logs, _ := command("reapply-revocations", odd); code != 0 || !strings.Contains(logs, `"entries":2,"applied":0`) ||
			!strings.Contains(logs, `"msg":"revocation journal: skipped an entry whose userId is not a canonical UUID","seq":4,"kind":"ACCOUNT_SESSIONS_REVOKED"`) ||
			!strings.Contains(logs, `"msg":"revocation journal: skipped an entry whose subjectId is not a canonical UUID","seq":5,"kind":"SHARING_OFF"`) ||
			strings.Contains(logs, "1-2-3-4-5") || strings.Contains(logs, "0-0-0-0-77") {
			t.Errorf("IDs not canonical: exit %d\n%s", code, logs)
		}
		if err := os.WriteFile(filepath.Join(dir, "revocations-2026-12-31.jsonl"), []byte(cut), 0o644); err != nil {
			t.Fatal(err)
		}
		if code, logs, _ := command("reapply-revocations", dir); code != 1 || !strings.Contains(logs, "revocations-2026-12-31.jsonl line 1") {
			t.Errorf("a cut-off last line: exit %d\n%s", code, logs)
		}
		if code, logs, _ := command("reapply-revocations", filepath.Join(dir, "missing")); code != 1 || !strings.Contains(logs, "cannot be read") {
			t.Errorf("a missing directory: exit %d\n%s", code, logs)
		}
		if code, _, stderr := command("reapply-revocations"); code != 2 || !strings.Contains(stderr, "usage: reapply-revocations <journal-dir>") {
			t.Errorf("no directory: exit %d %q", code, stderr)
		}
	})

	// G6 3b review: an owner choice whose successor= is not a canonical UUID is ignored for the automatic rule, with a warning
	// naming the entry's seq and kind (not the value); a readable one is honoured, without a warning. Followed from the
	// journal file through the command to the log and the rows.
	t.Run("reapply-revocations owner choice", func(t *testing.T) {
		carol := uuid.New()
		exec(`INSERT INTO users (id, auth_subject, display_name, ui_language, format_locale, display_zone_id, hour_cycle, age16_confirmed_at,
			age_policy_version, terms_version, privacy_version, account_epoch, event_seq, event_floor, created_at, updated_at)
			VALUES ($1, 'dev:carol', 'Carol', 'ko', 'ko-KR', 'Asia/Seoul', 'H23', now(), 'a', 't', 'p', 1, 0, 0, now(), now())`, carol)
		unread, chosen := uuid.New(), uuid.New()
		for _, g := range []uuid.UUID{unread, chosen} {
			exec(`INSERT INTO groups (id, name, created_at, updated_at) VALUES ($1, 'Family', now(), now())`, g)
			exec(`INSERT INTO memberships (group_id, user_id, role, membership_epoch, joined_at) VALUES ($1, $2, 'OWNER', 1, now()), ($1, $3, 'MEMBER', 1, now())`,
				g, user, carol)
		}
		dir := t.TempDir()
		entry := func(seq int, group uuid.UUID, detail string) string {
			return `{"seq":` + strconv.Itoa(seq) + `,"kind":"MEMBERSHIP_ENDED","userId":"` + user.String() + `","subjectId":"` + group.String() +
				`","detail":"` + detail + `","epoch":2,"at":"2026-12-30T00:00:00Z"}` + "\n"
		}
		if err := os.WriteFile(filepath.Join(dir, "revocations-2026-12-30.jsonl"), []byte(entry(10, unread, "LEFT successor=0-0-0-0-99")+
			entry(11, chosen, "LEFT successor="+carol.String())), 0o644); err != nil {
			t.Fatal(err)
		}
		code, logs, _ := command("reapply-revocations", dir)
		if code != 0 || !strings.Contains(logs, `"entries":2,"applied":2`) {
			t.Fatalf("exit %d\n%s", code, logs)
		}
		const warning = `"msg":"revocation journal: an owner choice's successor is not a canonical UUID; the automatic rule hands over"`
		if !strings.Contains(logs, warning+`,"seq":10,"kind":"MEMBERSHIP_ENDED"`) || strings.Count(logs, warning) != 1 || strings.Contains(logs, "0-0-0-0-99") {
			t.Errorf("the warning: one for seq 10, without the value\n%s", logs)
		}
		// The automatic rule: carol has never been seen (no device), so no heir — the group is archived; the readable choice
		// hands the other group to carol.
		member := func(g, u uuid.UUID) string {
			return value(`SELECT role || ' ' || membership_epoch || ' ' || (removed_at IS NULL)::text FROM memberships WHERE group_id = $1 AND user_id = $2`, g, u)
		}
		if got := value(`SELECT (archived_at IS NOT NULL)::text || ' ' || coalesce(owner_change_reason, '-') FROM groups WHERE id = $1`, unread); got != "true -" {
			t.Errorf("the group whose choice was unreadable: %s", got)
		}
		if got := member(unread, user) + ", " + member(unread, carol); got != "MEMBER 2 false, MEMBER 1 true" { // an ending Owner row is MEMBER (Groups.kt:574)
			t.Errorf("its members: %s", got)
		}
		if got := value(`SELECT (archived_at IS NULL)::text || ' ' || coalesce(owner_change_reason, '-') FROM groups WHERE id = $1`, chosen); got != "true TRANSFER" {
			t.Errorf("the group whose choice was readable: %s", got)
		}
		if got := member(chosen, user) + ", " + member(chosen, carol); got != "MEMBER 2 false, OWNER 1 true" {
			t.Errorf("its members: %s", got)
		}
	})

	t.Run("schema", func(t *testing.T) {
		exec(`UPDATE flyway_schema_history SET success = false WHERE version = '13'`)
		defer exec(`UPDATE flyway_schema_history SET success = true WHERE version = '13'`)
		if code, logs, _ := command("unseal-receipts"); code != 1 || !strings.Contains(logs, "database schema") {
			t.Errorf("a failed migration: exit %d\n%s", code, logs)
		}
	})
}
