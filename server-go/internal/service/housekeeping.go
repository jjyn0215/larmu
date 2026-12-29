package service

import (
	"bytes"
	"context"
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"strconv"
	"sync"
	"time"

	"larmu.app/server/internal/domain"
	"larmu.app/server/internal/redact"
	"larmu.app/server/internal/store"
)

// Housekeeping is Housekeeping.kt: the background maintenance with the delivery worker (WORKER_ENABLED) — the rights jobs,
// the revocation journal's export and retention (PRD 5.3: 기록 30일, 로그/감사 90일, 90일 미접속 기기 비활성화; PRD 7.2:
// receipt 30일; QR 페어링 24시간). The periods are the privacy policy's (docs/legal privacy 4): a change here changes it.
// Every statement is batch-limited, as there.
type Housekeeping struct {
	App *App
	// JournalDir is REVOCATION_JOURNAL_DIR: the external journal's directory, "" for none (no export, no file pruning).
	JournalDir string

	mu sync.Mutex
	// legacySealed: the receipts kept in clear before the seal are sealed once per process start, until a pass comes back
	// short, then not scanned again (Housekeeping.kt legacyReceiptsSealed).
	legacySealed bool
}

const (
	// HousekeepingInterval is Housekeeping's interval: a pass a minute, the first one a minute after the start.
	HousekeepingInterval = time.Minute
	// legacySealBatch is LEGACY_SEAL_BATCH.
	legacySealBatch = 500
	// journalRetention keeps the revocation journal (rows and exported files) and finished deletions well past the 30-day
	// backup window (PRD 6.7, JOURNAL_RETENTION).
	journalRetention = 90 * 24 * time.Hour
	// journalExportBatch is exportJournal(limit = 500).
	journalExportBatch = 500
	// pairingExpiryBatch is expirePairings(limit = 500).
	pairingExpiryBatch = 500
	days               = 24 * time.Hour
)

// legacySecretPattern is ReceiptSeal.SECRET_MEMBER_SQL: a body with a secret member (PostgreSQL ~). A sealed body is base64
// and never matches.
const legacySecretPattern = `"[A-Za-z0-9_]*[tT]oken":"`

// HousekeepingCounts are the rows each statement changed (Housekeeping.kt's log map, in its order).
type HousekeepingCounts []struct {
	Name  string
	Count int64
}

// Changed is the counts above zero, as "name=count" in order.
func (c HousekeepingCounts) Changed() []string {
	var out []string
	for _, n := range c {
		if n.Count > 0 {
			out = append(out, n.Name+"="+strconv.FormatInt(n.Count, 10))
		}
	}
	return out
}

// RunOnce is Housekeeping.runOnce: each step in its own transaction, in Kotlin's order. An error ends the pass there (the
// loop logs it and tries again at the next pass), as an exception does in Kotlin.
func (h *Housekeeping) RunOnce(ctx context.Context) (HousekeepingCounts, error) {
	a := h.App
	var counts HousekeepingCounts
	add := func(name string, n int64) {
		counts = append(counts, struct {
			Name  string
			Count int64
		}{name, n})
	}
	if _, err := a.CompleteExports(ctx); err != nil {
		return counts, fmt.Errorf("exports: %w", err)
	}
	if _, err := a.ProcessDeletions(ctx); err != nil {
		return counts, fmt.Errorf("deletions: %w", err)
	}
	if h.JournalDir != "" {
		if err := a.Tx(ctx, func(q *store.Queries) error {
			_, err := a.exportJournal(ctx, q, h.JournalDir, journalExportBatch)
			return err
		}); err != nil {
			return counts, fmt.Errorf("journal export: %w", err)
		}
	}
	h.mu.Lock()
	sealDone := h.legacySealed
	h.mu.Unlock()
	if !sealDone {
		var sealed int
		if err := a.Tx(ctx, func(q *store.Queries) error {
			var err error
			sealed, err = a.sealLegacyReceipts(ctx, q, legacySealBatch)
			return err
		}); err != nil {
			return counts, fmt.Errorf("legacy receipts: %w", err)
		}
		if sealed < legacySealBatch {
			h.mu.Lock()
			h.legacySealed = true
			h.mu.Unlock()
		}
		if sealed > 0 {
			a.Log.Info("housekeeping sealed legacy receipts", "count", sealed)
		}
	}
	now := a.Now()
	if err := a.Tx(ctx, func(q *store.Queries) error {
		counts = counts[:0]
		steps := []struct {
			name string
			run  func() (int64, error)
		}{
			{"effectsExpired", func() (int64, error) { return q.HousekeepExpireEffects(ctx, now) }},
			{"receipts", func() (int64, error) { return q.HousekeepReceipts(ctx, now.Add(-30*days)) }},
			{"events", func() (int64, error) { return q.HousekeepEvents(ctx, now.Add(-30*days)) }},
			{"outbox", func() (int64, error) { return q.HousekeepOutbox(ctx, now.Add(-7*days)) }},
			{"occurrences", func() (int64, error) { return q.HousekeepOccurrences(ctx, now.Add(-30*days)) }},
			{"audit", func() (int64, error) { return q.HousekeepAudit(ctx, now.Add(-90*days)) }},
			// U14: a refreshed session's sealed answer is for a lost-answer replay within 2 minutes only.
			{"refreshAnswers", func() (int64, error) { return q.HousekeepRefreshAnswers(ctx, ptr(now.Add(-refreshReplayWindow))) }},
			{"journal", func() (int64, error) { return q.HousekeepJournal(ctx, now.Add(-journalRetention)) }},
			// Request records (privacy policy 4): an ACK counts only while its event is kept, an import's map only answers a
			// retried import, an export's file is gone after 15 minutes; a finished deletion's record is kept as long as the
			// journal entry that re-applies it after a restore.
			{"deliveryAcks", func() (int64, error) { return q.HousekeepDeliveryAcks(ctx, now.Add(-30*days)) }},
			{"imports", func() (int64, error) { return q.HousekeepImports(ctx, now.Add(-30*days)) }},
			{"exportJobs", func() (int64, error) { return q.HousekeepExportJobs(ctx, now.Add(-30*days)) }},
			{"deletionJobs", func() (int64, error) { return q.HousekeepDeletionJobs(ctx, ptr(now.Add(-journalRetention))) }},
			{"inactiveDevices", func() (int64, error) {
				return q.HousekeepInactiveDevices(ctx, store.HousekeepInactiveDevicesParams{UpdatedAt: now, LastSeenAt: ptr(now.Add(-90 * days))})
			}},
			// S1-d: a browser whose session expired (or ended without a revocation path) is no longer registered to ring.
			{"webRingers", func() (int64, error) { return q.HousekeepWebRingers(ctx, now) }},
			// A revoked device keeps its token only until SESSION_REVOKED could be delivered (PRD 5.3 철회 즉시 라우팅 제외).
			{"revokedTokens", func() (int64, error) { return q.HousekeepRevokedTokens(ctx, ptr(now.Add(-1*days))) }},
			{"webDevices", func() (int64, error) { return deleteEndedBrowsers(ctx, q, now.Add(-30*days)) }},
		}
		for _, s := range steps {
			n, err := s.run()
			if err != nil {
				return fmt.Errorf("%s: %w", s.name, err)
			}
			add(s.name, n)
		}
		return nil
	}); err != nil {
		return counts, err
	}
	// The exported journal's files go with its rows: a day's file once its last entry is past the retention.
	if h.JournalDir != "" {
		add("journalFiles", int64(pruneJournal(h.JournalDir, now.Add(-journalRetention))))
	}
	// QR sign-in: open pairings past their two minutes end as EXPIRED (audited), rows go 24 hours after they were made.
	var expired, deleted int64
	if err := a.Tx(ctx, func(q *store.Queries) error {
		var err error
		expired, deleted, err = a.expirePairings(ctx, q, pairingExpiryBatch)
		return err
	}); err != nil {
		return counts, fmt.Errorf("pairings: %w", err)
	}
	add("pairingsExpired", expired)
	add("pairingsDeleted", deleted)
	// Rate-limit keys whose window has passed (per pairing, per address): the limiter keeps nothing it no longer needs.
	a.Limiter.Prune()
	return counts, nil
}

// Run is Housekeeping.start (`while (isActive) { delay(interval); runOnce() }`): it waits an interval, runs a pass,
// and waits again from the end of that pass, until ctx ends. The interval is the rest between passes, not the spacing
// of their starts, so a slow pass delays the next one rather than starting it early. A failed pass is logged
// ("housekeeping failed") and the next one runs as usual.
func (h *Housekeeping) Run(ctx context.Context, interval time.Duration) {
	restEvery(ctx, interval, h.pass)
}

// restEvery calls pass after interval, then again an interval after each call returns, until ctx ends.
func restEvery(ctx context.Context, interval time.Duration, pass func(context.Context)) {
	t := time.NewTimer(interval)
	defer t.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-t.C:
		}
		pass(ctx)
		if ctx.Err() != nil {
			return
		}
		t.Reset(interval)
	}
}

// pass is one turn of Run: the pass and its log line.
func (h *Housekeeping) pass(ctx context.Context) {
	counts, err := h.RunOnce(ctx)
	if err != nil {
		if ctx.Err() == nil {
			h.App.Log.Warn("housekeeping failed", "error", redact.Error(err))
		}
		return
	}
	h.App.Log.Info("housekeeping", "changed", counts.Changed(), "sse", h.App.Hub.Connections())
}

// deleteEndedBrowsers is Housekeeping.kt deleteEndedBrowsers: a browser's rows go 30 days after its sign-in ended (privacy
// policy 4) — signed out, removed or replaced, and also a sign-in left to lapse or ended by a sign-out everywhere. Sessions
// first (no cascade), then the row with what cascades from it.
func deleteEndedBrowsers(ctx context.Context, q *store.Queries, before time.Time) (int64, error) {
	ended, err := q.EndedBrowsers(ctx, &before)
	if err != nil || len(ended) == 0 {
		return 0, err
	}
	if err := q.DeleteSessionsOfDevices(ctx, ended); err != nil {
		return 0, err
	}
	return q.DeleteDevicesByID(ctx, ended)
}

// sealLegacyReceipts is Core.kt sealLegacyReceipts: seals up to limit receipts written in clear before the seal existed.
func (a *App) sealLegacyReceipts(ctx context.Context, q *store.Queries, limit int) (int, error) {
	rows, err := q.LegacyReceiptsForUpdate(ctx, store.LegacyReceiptsForUpdateParams{Pattern: legacySecretPattern, Max: int32(limit)})
	if err != nil {
		return 0, err
	}
	for _, r := range rows {
		body := ""
		if r.ResponseBody != nil {
			body = *r.ResponseBody
		}
		sealed := SealReceipt(a.Keys.Receipt, r.UserID, r.IdemKey, body)
		if err := q.SetReceiptBody(ctx, store.SetReceiptBodyParams{UserID: r.UserID, IdemKey: r.IdemKey, ResponseBody: &sealed}); err != nil {
			return 0, err
		}
	}
	return len(rows), nil
}

// expirePairings is Pairings.kt expirePairings → (expired, deleted).
func (a *App) expirePairings(ctx context.Context, q *store.Queries, limit int) (int64, int64, error) {
	now := a.Now()
	due, err := q.DuePairingsForUpdate(ctx, store.DuePairingsForUpdateParams{ExpiresAt: now, Limit: int32(limit)})
	if err != nil {
		return 0, 0, err
	}
	for _, p := range due {
		status := p.Status
		if err := q.ExpirePairing(ctx, store.ExpirePairingParams{ID: p.ID, ClosedReason: &status, ClosedAt: &now}); err != nil {
			return 0, 0, err
		}
		if err := a.Audit(ctx, q, "", "PAIRING_EXPIRE", p.ApproverUserID, ptr("pairing"), ptr(p.ID.String()), status); err != nil {
			return 0, 0, err
		}
	}
	deleted, err := q.DeleteOldPairings(ctx, now.Add(-PairingRetention))
	return int64(len(due)), deleted, err
}

// ---------------------------------------------------------------- the revocation journal's export (Rights.kt, PRD 6.7)

// journalFile is an exported journal file: one UTC day (Rights.kt JOURNAL_FILE).
var journalFile = regexp.MustCompile(`^revocations-(\d{4}-\d{2}-\d{2})\.jsonl$`)

// exportJournal is Rights.kt exportJournal: unexported rows in seq order, appended to the external sink (JSONL per UTC day
// of their time, each file synced), then marked exported in the same transaction. A failed commit leaves them to the next
// pass, which writes them again: readJournal keeps one entry per seq.
func (a *App) exportJournal(ctx context.Context, q *store.Queries, dir string, limit int) (int, error) {
	rows, err := q.UnexportedJournalForUpdate(ctx, int32(limit))
	if err != nil || len(rows) == 0 {
		return 0, err
	}
	if err := os.MkdirAll(dir, 0o777); err != nil { // dir.mkdirs(): the process umask applies
		return 0, err
	}
	var days []string
	byDay := map[string][]store.RevocationJournal{}
	for _, r := range rows {
		day := javaInstant(r.At)[:10]
		if _, ok := byDay[day]; !ok {
			days = append(days, day)
		}
		byDay[day] = append(byDay[day], r)
	}
	for _, day := range days {
		var b bytes.Buffer
		for _, r := range byDay[day] {
			b.Write(JournalLine(r))
			b.WriteByte('\n')
		}
		if err := appendSynced(filepath.Join(dir, "revocations-"+day+".jsonl"), b.Bytes()); err != nil {
			return 0, err
		}
	}
	now := a.Now()
	for _, r := range rows {
		if err := q.MarkJournalExported(ctx, store.MarkJournalExportedParams{Seq: r.Seq, ExportedAt: &now}); err != nil {
			return 0, err
		}
	}
	return len(rows), nil
}

// JournalLine is one exported journal line: Rights.kt JournalEntry in ProtocolJson.strict (members in declared order, null
// members left out, seq and epoch as JSON numbers, at as Instant.toString).
func JournalLine(r store.RevocationJournal) []byte {
	var b bytes.Buffer
	b.WriteString(`{"seq":`)
	b.WriteString(strconv.FormatInt(r.Seq, 10))
	b.WriteString(`,"kind":`)
	b.Write(domain.WireString(r.Kind))
	b.WriteString(`,"userId":`)
	b.Write(domain.WireString(r.UserID.String()))
	if r.SubjectID != nil {
		b.WriteString(`,"subjectId":`)
		b.Write(domain.WireString(*r.SubjectID))
	}
	if r.Detail != nil {
		b.WriteString(`,"detail":`)
		b.Write(domain.WireString(*r.Detail))
	}
	if r.Epoch != nil {
		b.WriteString(`,"epoch":`)
		b.WriteString(strconv.FormatInt(*r.Epoch, 10))
	}
	b.WriteString(`,"at":`)
	b.Write(domain.WireString(javaInstant(r.At)))
	b.WriteByte('}')
	return b.Bytes()
}

// javaInstant is java.time.Instant.toString (kotlinx Instant.toString on the JVM) for a time in years 0000-9999: no
// fraction for a whole second, else the fraction in groups of three digits (milli, micro or nanoseconds).
func javaInstant(t time.Time) string {
	t = t.UTC()
	switch ns := t.Nanosecond(); {
	case ns == 0:
		return t.Format("2006-01-02T15:04:05Z")
	case ns%int(time.Millisecond) == 0:
		return t.Format("2006-01-02T15:04:05.000Z")
	case ns%int(time.Microsecond) == 0:
		return t.Format("2006-01-02T15:04:05.000000Z")
	default:
		return t.Format("2006-01-02T15:04:05.000000000Z")
	}
}

// appendSynced appends data to the file (made if missing, mode 0666 under the umask as FileOutputStream) and syncs it.
func appendSynced(name string, data []byte) error {
	f, err := os.OpenFile(name, os.O_WRONLY|os.O_APPEND|os.O_CREATE, 0o666)
	if err != nil {
		return err
	}
	if _, err := f.Write(data); err != nil {
		_ = f.Close()
		return err
	}
	if err := f.Sync(); err != nil {
		_ = f.Close()
		return err
	}
	return f.Close()
}

// pruneJournal is Rights.kt pruneJournal: deletes the day files whose last possible entry is before `before` (the day's end
// at or before it); a link or a directory under such a name, and every other file, is left alone. Returns how many went; a
// directory that is missing or cannot be read is none (listFiles() == null).
func pruneJournal(dir string, before time.Time) int {
	entries, err := os.ReadDir(dir)
	if err != nil { // listFiles() is null: no directory, or it cannot be read
		return 0
	}
	n := 0
	for _, e := range entries {
		m := journalFile.FindStringSubmatch(e.Name())
		if m == nil {
			continue
		}
		day, err := time.Parse("2006-01-02", m[1])
		if err != nil {
			continue
		}
		if day.AddDate(0, 0, 1).After(before) {
			continue
		}
		if !e.Type().IsRegular() { // NOFOLLOW_LINKS: a link is not a regular file
			continue
		}
		if os.Remove(filepath.Join(dir, e.Name())) == nil {
			n++
		}
	}
	return n
}
