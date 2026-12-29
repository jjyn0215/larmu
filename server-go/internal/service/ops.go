package service

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"math"
	"os"
	"path/filepath"
	"regexp"
	"slices"
	"strconv"
	"strings"
	"time"
	"unicode/utf8"

	"github.com/google/uuid"

	"larmu.app/server/internal/api"
	"larmu.app/server/internal/crypto"
	"larmu.app/server/internal/domain"
	"larmu.app/server/internal/store"
)

// The maintenance commands' work (Application.kt runCommand, run with the service stopped): opening sealed receipts for a
// rollback, re-applying the revocation journal after a restore, and starting a new sync generation after that.

// ---------------------------------------------------------------- unseal-receipts (Core.kt unsealReceipts)

// sealedLike is ReceiptSeal.SEALED_SQL_LIKE: every sealed body, of any version.
const sealedLike = sealedPrefix + "%"

// UnsealReceipts is Core.kt unsealReceipts, the rollback aid: every sealed receipt opened back into clear in one
// transaction, so an image without the seal replays it. Returns (opened, left sealed because they do not open).
func (a *App) UnsealReceipts(ctx context.Context) (opened, unreadable int, err error) {
	err = a.Tx(ctx, func(q *store.Queries) error {
		opened, unreadable = 0, 0
		rows, err := q.SealedReceiptsForUpdate(ctx, sealedLike)
		if err != nil {
			return err
		}
		for _, r := range rows {
			clear, ok := OpenReceipt(a.Keys.Receipt, r.UserID, r.IdemKey, deref(r.ResponseBody))
			if !ok {
				continue
			}
			if err := q.SetReceiptBody(ctx, store.SetReceiptBodyParams{UserID: r.UserID, IdemKey: r.IdemKey, ResponseBody: &clear}); err != nil {
				return err
			}
			opened++
		}
		unreadable = len(rows) - opened
		return nil
	})
	return opened, unreadable, err
}

func deref(s *string) string {
	if s == nil {
		return ""
	}
	return *s
}

// ---------------------------------------------------------------- start-sync-generation (Sync.kt)

// maxSyncGeneration is SyncCursor.MAX_GENERATION.
const maxSyncGeneration = math.MaxInt64>>syncGenerationShift - 1

// ErrSyncGenerationRange is SyncCursor.base's refusal: the next generation would not fit a cursor.
var ErrSyncGenerationRange = errors.New("sync generation out of range")

// StartSyncGeneration is Sync.kt startSyncGeneration (S1-d6): a new generation above the database's highest and above
// atLeast (the highest ever started, kept outside the database), and every user's sync log moved up to its first cursor,
// so every cursor handed out before a restore is below every log floor (410 SERVER_RESTORED). record runs with the new
// generation before the transaction commits; its error rolls the change back. Returns the generation.
func (a *App) StartSyncGeneration(ctx context.Context, atLeast int64, record func(int64) error) (int64, error) {
	var generation int64
	err := a.Tx(ctx, func(q *store.Queries) error {
		current, err := q.MaxSyncGeneration(ctx)
		if err != nil {
			return err
		}
		generation = max(current, atLeast) + 1 // wraps as Kotlin's Long does; the range check below refuses it then
		if generation < 0 || generation > maxSyncGeneration {
			return ErrSyncGenerationRange
		}
		if err := q.RaiseSyncLogs(ctx, generation<<syncGenerationShift); err != nil {
			return err
		}
		return record(generation)
	})
	return generation, err
}

// SyncGenerationFile is Sync.kt SyncGenerationFile's name: the highest sync generation ever started, next to the journal.
const SyncGenerationFile = "sync-generation"

// ReadSyncGeneration is SyncGenerationFile.read: the number in dir's sync-generation file, 0 when that is not a regular
// file (none yet) or does not hold a number. Kotlin's toLongOrNull also takes digits of other scripts (Character.digit);
// only ASCII ones here, and the server writes nothing else. An unreadable file is an error, as there.
func ReadSyncGeneration(dir string) (int64, error) {
	path := filepath.Join(dir, SyncGenerationFile)
	info, err := os.Stat(path)
	if err != nil || !info.Mode().IsRegular() {
		return 0, nil // File.isFile: false for a missing file, a directory, a broken link
	}
	b, err := os.ReadFile(path)
	if err != nil {
		return 0, err
	}
	n, err := strconv.ParseInt(KotlinTrim(string(b)), 10, 64)
	if err != nil {
		return 0, nil
	}
	return n, nil
}

// WriteSyncGeneration is SyncGenerationFile.write: the file written whole (a temporary file, fsync, atomic rename), before
// the database change commits. The directory is synced after the rename too (Kotlin stops at the rename), so the new name
// survives a crash right after the commit.
func WriteSyncGeneration(dir string, generation int64) error {
	if err := os.MkdirAll(dir, 0o777); err != nil {
		return err
	}
	tmp := filepath.Join(dir, SyncGenerationFile+".tmp")
	f, err := os.OpenFile(tmp, os.O_WRONLY|os.O_CREATE|os.O_TRUNC, 0o666)
	if err != nil {
		return err
	}
	_, err = f.WriteString(strconv.FormatInt(generation, 10) + "\n")
	if err == nil {
		err = f.Sync()
	}
	if cerr := f.Close(); err == nil {
		err = cerr
	}
	if err != nil {
		return err
	}
	if err := os.Rename(tmp, filepath.Join(dir, SyncGenerationFile)); err != nil {
		return err
	}
	d, err := os.Open(dir)
	if err != nil {
		return err
	}
	err = d.Sync()
	if cerr := d.Close(); err == nil {
		err = cerr
	}
	return err
}

// ---------------------------------------------------------------- the journal files (Rights.kt readJournal)

// JournalEntry is Rights.kt JournalEntry: one line of an exported revocation journal file (JournalLine writes it).
type JournalEntry struct {
	Seq       int64
	Kind      string
	UserID    string
	SubjectID *string
	Detail    *string
	Epoch     *int64
	At        string
}

// JournalRepair is a cut-off entry ReadJournal dropped: the export that wrote it stopped part-way through the line, the
// next export appended after it, and the journal holds the entry of that seq in full.
type JournalRepair struct {
	File    string
	Line    int
	Seq     int64 // the cut entry's
	Dropped int   // bytes
}

// JournalError is a journal file ReadJournal cannot read; nothing is applied.
type JournalError struct {
	File   string
	Line   int
	Reason string
}

func (e *JournalError) Error() string {
	if e.Line == 0 {
		return fmt.Sprintf("revocation journal %s: %s", e.File, e.Reason)
	}
	return fmt.Sprintf("revocation journal %s line %d: %s", e.File, e.Line, e.Reason)
}

// journalEntryStart is how JournalLine (and the Kotlin export) starts every entry. Inside an entry it never appears again:
// a string writes its quotes escaped.
var journalEntryStart = []byte(`{"seq":`)

// ReadJournal is Rights.kt readJournal: every "revocations-*.jsonl" file of dir by name (String.compareTo), every line that
// is not blank (BufferedReader's line ends: LF, CRLF or CR), decoded as ProtocolJson.tolerant decodes a JournalEntry,
// the first of each seq kept.
//
// Two departures, both refusing or repairing where the Kotlin server reads nothing at all (any line it cannot decode
// fails the command there, so a crash during an export blocks the restore until the file is edited by hand):
//
//   - The export appends whole lines and marks the rows exported only after the fsync, in the same transaction. A crash
//     while writing leaves an entry cut off without its line end; the rows stay unexported, and a later export writes
//     them again in full, the first ones right after the cut part. Such a line — entries that do not decode followed by
//     one that does, split where each entry starts — keeps the entries that decode and drops a cut part (a JournalRepair,
//     for the command's warning) only when the part still shows its seq whole (`{"seq":N,`) and the journal holds the
//     entry of that seq in full, in any file. Not a proof that the cut entry was written again: the next export takes the
//     500 lowest unexported seqs, and a smaller seq committed late can push the cut one out of it; were the database lost
//     before the export after, that entry would be in no file. So a cut part whose seq cannot be read, or whose seq no
//     whole entry has, refuses the whole journal (G6 3b review), as Kotlin does.
//   - A line that still does not decode after that (a cut-off last line no export followed, or anything else) refuses
//     the whole journal (*JournalError with the file and line), before any change: its entry may hold a revocation found
//     nowhere else, so the operator has to look at it.
//
// A directory that does not exist (or is not one) is refused too, where Kotlin reads no files and re-applies nothing:
// at a restore that is a wrong path, not a journal without revocations.
func ReadJournal(dir string) ([]JournalEntry, []JournalRepair, error) {
	info, err := os.Stat(dir)
	if err != nil {
		return nil, nil, &JournalError{File: dir, Reason: "the journal directory cannot be read: " + errReason(err)}
	}
	if !info.IsDir() {
		return nil, nil, &JournalError{File: dir, Reason: "not a directory"}
	}
	list, err := os.ReadDir(dir)
	if err != nil {
		return nil, nil, &JournalError{File: dir, Reason: "the journal directory cannot be listed: " + errReason(err)}
	}
	var names []string
	for _, e := range list {
		if n := e.Name(); strings.HasPrefix(n, "revocations-") && strings.HasSuffix(n, ".jsonl") {
			names = append(names, n)
		}
	}
	slices.SortFunc(names, compareUTF16)
	var entries []JournalEntry
	var repairs []JournalRepair
	seen := map[int64]bool{}
	for _, name := range names {
		b, err := os.ReadFile(filepath.Join(dir, name)) // follows a link; a directory under that name fails, as there
		if err != nil {
			return nil, nil, &JournalError{File: name, Reason: "cannot be read: " + errReason(err)}
		}
		for i, line := range javaLines(b) {
			if isBlankLine(line) {
				continue
			}
			got, cuts, ok := decodeJournalLine(line)
			if !ok {
				return nil, nil, &JournalError{File: name, Line: i + 1, Reason: "an entry that cannot be read (cut off by a crash " +
					"during an export, or edited); its revocation may be recorded nowhere else — check it, fix or remove the line, then run again"}
			}
			for _, c := range cuts {
				if !c.known {
					return nil, nil, &JournalError{File: name, Line: i + 1, Reason: "an entry cut off by a crash during an export before its " +
						"seq is whole; its revocation may be recorded nowhere else — check it, fix or remove the line, then run again"}
				}
				repairs = append(repairs, JournalRepair{File: name, Line: i + 1, Seq: c.seq, Dropped: c.bytes})
			}
			for _, e := range got {
				if !seen[e.Seq] {
					seen[e.Seq] = true
					entries = append(entries, e)
				}
			}
		}
	}
	// Every dropped entry is in the journal in full (in any file): else it may be in none.
	for _, r := range repairs {
		if !seen[r.Seq] {
			return nil, nil, &JournalError{File: r.File, Line: r.Line, Reason: fmt.Sprintf("the entry of seq %d is cut off by a crash during "+
				"an export and no file holds it in full (a later export can miss it when a smaller seq commits late); its revocation "+
				"may be recorded nowhere else — check it, fix or remove the line, then run again", r.Seq)}
		}
	}
	return entries, repairs, nil
}

func errReason(err error) string {
	var pe *os.PathError
	if errors.As(err, &pe) {
		return pe.Err.Error() // the path is in the message already
	}
	return err.Error()
}

// javaLines splits b as BufferedReader.readLine does: at LF, CRLF or a lone CR; no empty last line after a final end.
func javaLines(b []byte) [][]byte {
	var lines [][]byte
	for len(b) > 0 {
		i := bytes.IndexAny(b, "\r\n")
		if i < 0 {
			lines = append(lines, b)
			break
		}
		lines = append(lines, b[:i])
		if b[i] == '\r' && i+1 < len(b) && b[i+1] == '\n' {
			i++
		}
		b = b[i+1:]
	}
	return lines
}

// isBlankLine is String.isNotBlank's negation: every char is whitespace to Char.isWhitespace (undecodable bytes read as
// U+FFFD, which is not).
func isBlankLine(b []byte) bool {
	for len(b) > 0 {
		r, n := utf8.DecodeRune(b)
		if !kotlinWhitespace(r) {
			return false
		}
		b = b[n:]
	}
	return true
}

// journalCut is a part of a line that does not decode, before one that does: an entry an export's crash cut off. known
// when the part shows its seq whole (journalCutSeq).
type journalCut struct {
	seq   int64
	known bool
	bytes int
}

// journalCutSeq is the seq of a cut part that is whole up to the comma after it, as JournalLine writes it: `{"seq":N,`
// with N in the export's form (a seq cut short would read as a smaller one).
var journalCutSeq = regexp.MustCompile(`^\{"seq":(0|-?[1-9][0-9]*),`)

func cutOf(part []byte) journalCut {
	c := journalCut{bytes: len(part)}
	if m := journalCutSeq.FindSubmatch(part); m != nil {
		if n, err := strconv.ParseInt(string(m[1]), 10, 64); err == nil {
			c.seq, c.known = n, true
		}
	}
	return c
}

// decodeJournalLine is one line's entries: the line itself, or else the entries of a line an export appended to after a
// cut-off entry (ReadJournal), with the cut parts. False when the line is not one of those.
func decodeJournalLine(line []byte) (entries []JournalEntry, cuts []journalCut, ok bool) {
	if e, err := decodeJournalEntry(line); err == nil {
		return []JournalEntry{e}, nil, true
	}
	var starts []int
	for at := 0; ; {
		i := bytes.Index(line[at:], journalEntryStart)
		if i < 0 {
			break
		}
		starts = append(starts, at+i)
		at += i + len(journalEntryStart)
	}
	if len(starts) == 0 {
		return nil, nil, false
	}
	if starts[0] > 0 {
		starts = append([]int{0}, starts...) // the cut part of an entry from before its "seq"
	}
	for k, from := range starts {
		to := len(line)
		if k+1 < len(starts) {
			to = starts[k+1]
		}
		e, err := decodeJournalEntry(line[from:to])
		switch {
		case err == nil:
			entries = append(entries, e)
		case k == len(starts)-1:
			return nil, nil, false // the last part is cut off: no export wrote after it
		default:
			cuts = append(cuts, cutOf(line[from:to]))
		}
	}
	return entries, cuts, true
}

var errJournalEntry = errors.New("not a journal entry")

// decodeJournalEntry decodes one JournalEntry as ProtocolJson.tolerant does (kotlinx: unknown members ignored, null
// only for the nullable members, the required ones present, a repeated member's every occurrence a valid value and the
// last one kept, nothing after the object). Numbers take the forms httpx.DecodeStrict takes (no quotes, exponent or
// fraction); the export writes nothing else.
func decodeJournalEntry(b []byte) (JournalEntry, error) {
	var e JournalEntry
	if !json.Valid(b) {
		return e, errJournalEntry
	}
	dec := json.NewDecoder(bytes.NewReader(b))
	dec.UseNumber()
	if tok, err := dec.Token(); err != nil || tok != json.Delim('{') {
		return e, errJournalEntry
	}
	seen := map[string]bool{}
	for dec.More() {
		kt, err := dec.Token()
		if err != nil {
			return e, errJournalEntry
		}
		name, _ := kt.(string)
		var raw json.RawMessage
		if err := dec.Decode(&raw); err != nil {
			return e, errJournalEntry
		}
		null := string(raw) == "null"
		switch name {
		case "seq":
			if e.Seq, err = journalLong(raw); err != nil {
				return e, err
			}
		case "kind", "userId", "at":
			s, err := journalString(raw)
			if err != nil {
				return e, err
			}
			switch name {
			case "kind":
				e.Kind = s
			case "userId":
				e.UserID = s
			default:
				e.At = s
			}
		case "subjectId", "detail":
			var s *string
			if !null {
				v, err := journalString(raw)
				if err != nil {
					return e, err
				}
				s = &v
			}
			if name == "subjectId" {
				e.SubjectID = s
			} else {
				e.Detail = s
			}
		case "epoch":
			e.Epoch = nil
			if !null {
				v, err := journalLong(raw)
				if err != nil {
					return e, err
				}
				e.Epoch = &v
			}
		default:
			continue // ignoreUnknownKeys
		}
		seen[name] = true
	}
	for _, name := range []string{"seq", "kind", "userId", "at"} {
		if !seen[name] {
			return e, errJournalEntry
		}
	}
	return e, nil
}

func journalLong(raw json.RawMessage) (int64, error) {
	if len(raw) == 0 || raw[0] == '"' || raw[0] == 'n' || raw[0] == 't' || raw[0] == 'f' || raw[0] == '{' || raw[0] == '[' {
		return 0, errJournalEntry
	}
	n, err := strconv.ParseInt(string(raw), 10, 64)
	if err != nil {
		return 0, errJournalEntry
	}
	return n, nil
}

func journalString(raw json.RawMessage) (string, error) {
	if len(raw) == 0 || raw[0] != '"' {
		return "", errJournalEntry
	}
	var s string
	if err := json.Unmarshal(raw, &s); err != nil {
		return "", errJournalEntry
	}
	return s, nil
}

// ---------------------------------------------------------------- reapply-revocations (Rights.kt reapply)

// accountDeletedReason is the MEMBERSHIP_ENDED reason of an account deletion, which reapply looks for among the detail's
// words (with groupDeleted).
const accountDeletedReason = "ACCOUNT_DELETED"

// ownerChoice is Groups.kt OwnerChoice, as journaled with a MEMBERSHIP_ENDED: `archive` or `successor=<uuid>`.
type ownerChoice struct {
	successor *uuid.UUID
	archive   bool
}

// decodeOwnerChoice is OwnerChoice.decode: "archive" among the detail's words (split at single spaces), else the first
// word starting with "successor=" holding an ID; nil otherwise. unreadable reports a first "successor=" word whose ID
// journalUUID does not read (the choice is then ignored, for the caller's warning).
func decodeOwnerChoice(detail *string) (choice *ownerChoice, unreadable bool) {
	words := detailWords(detail)
	if slices.Contains(words, "archive") {
		return &ownerChoice{archive: true}, false
	}
	for _, w := range words {
		if rest, ok := strings.CutPrefix(w, "successor="); ok {
			id, err := journalUUID(rest)
			if err != nil {
				return nil, true
			}
			return &ownerChoice{successor: &id}, false
		}
	}
	return nil, false
}

// detailWords is `detail?.split(' ').orEmpty()`.
func detailWords(detail *string) []string {
	if detail == nil {
		return nil
	}
	return strings.Split(*detail, " ")
}

// journalUUID is `UUID.fromString` on a journal value: the 8-4-4-4-12 hex form in either case, as the export writes it.
// java.util.UUID.fromString also takes shortened or signed groups ("1-2-3-4-5") and overlong ones cut to size; such a
// value is skipped here, as an unreadable one is there (README).
func journalUUID(s string) (uuid.UUID, error) {
	if len(s) != 36 {
		return uuid.UUID{}, errJournalEntry
	}
	return uuid.Parse(s)
}

// handOverOnRestore is Groups.kt handOverOnRestore: a member who is Owner again in the restored state hands the group over
// first — the journaled explicit choice while still valid, else the automatic rule — unless the group is archived.
func (a *App) handOverOnRestore(ctx context.Context, q *store.Queries, groupID, owner uuid.UUID, choice *ownerChoice, deleting bool) error {
	g, err := groupRow(ctx, q, groupID, true)
	if err != nil || g == nil {
		return err
	}
	m, err := lockedActiveMembership(ctx, q, groupID, owner)
	if err != nil || m == nil {
		return err
	}
	if memberRole(m) != api.RoleOwner || g.ArchivedAt != nil {
		return nil
	}
	var chosen *uuid.UUID
	archive := false
	if choice != nil {
		chosen, archive = choice.successor, choice.archive
	}
	_, err = a.handOver(ctx, q, groupID, owner, chosen, archive, false, deleting, "")
	return err
}

// ReapplyRevocations is Rights.kt reapply, the restore step before the service opens again (PRD 6.7 복구 런북): every
// journaled revocation in seq order, idempotently (the latest epochs win, nothing is granted back), then the queue rows
// that expired dropped. One transaction; returns how many entries changed something.
func (a *App) ReapplyRevocations(ctx context.Context, entries []JournalEntry) (int, error) {
	sorted := slices.Clone(entries)
	slices.SortStableFunc(sorted, func(x, y JournalEntry) int { return cmpInt64(x.Seq, y.Seq) })
	var applied int
	err := a.Tx(ctx, func(q *store.Queries) error {
		applied = 0
		now := a.Now()
		for _, e := range sorted {
			n, err := a.reapplyEntry(ctx, q, e, now)
			if err != nil {
				return err
			}
			applied += n
		}
		// Queue hygiene after a restore: an expired row is never delivered, an expired effect never applied.
		if err := q.ExpireOutboxAfterRestore(ctx, now); err != nil {
			return err
		}
		return q.ExpireEffectsAfterRestore(ctx, now)
	})
	return applied, err
}

func cmpInt64(a, b int64) int {
	switch {
	case a < b:
		return -1
	case a > b:
		return 1
	}
	return 0
}

// skippedID warns of an entry reapply skips because its userId or subjectId is not a canonical UUID (journalUUID): its
// seq and kind, never the value (G6 3b review). Kotlin skips an ID UUID.fromString does not read, silently.
func (a *App) skippedID(e JournalEntry, field string) {
	a.Log.Warn("revocation journal: skipped an entry whose "+field+" is not a canonical UUID", "seq", e.Seq, "kind", e.Kind)
}

// reapplyEntry is one turn of reapply's loop: how much it adds to applied.
func (a *App) reapplyEntry(ctx context.Context, q *store.Queries, e JournalEntry, now time.Time) (int, error) {
	user, err := journalUUID(e.UserID)
	if err != nil {
		a.skippedID(e, "userId")
		return 0, nil
	}
	userRow, err := q.UserByIDForUpdate(ctx, user)
	if found, err := noRows(err); err != nil || !found {
		return 0, err
	}
	var epoch int64
	if e.Epoch != nil {
		epoch = *e.Epoch
	}
	subject := func() (uuid.UUID, bool) {
		if e.SubjectID == nil {
			return uuid.UUID{}, false
		}
		id, err := journalUUID(*e.SubjectID)
		if err != nil {
			a.skippedID(e, "subjectId")
			return uuid.UUID{}, false
		}
		return id, true
	}
	switch e.Kind {
	case "ACCOUNT_DELETED":
		if userRow.DeletionStatus != "ACTIVE" {
			return 0, nil
		}
		// Every session of the account says ACCOUNT_DELETED, also those this pass already ended through the deletion's
		// earlier DEVICE_REVOKED entries (S1-d5 review L1).
		if err := q.ReapplyAccountDeletedSessions(ctx, store.ReapplyAccountDeletedSessionsParams{Now: now, Reason: api.ReasonAccountDeleted,
			UserID: user}); err != nil {
			return 0, err
		}
		if err := q.ReapplyAccountDeletedDevices(ctx, store.ReapplyAccountDeletedDevicesParams{Now: now, UserID: user}); err != nil {
			return 0, err
		}
		memberships, err := q.ActiveMembershipsOfUser(ctx, user)
		if err != nil {
			return 0, err
		}
		for _, m := range memberships {
			if err := a.departAccount(ctx, q, m.GroupID, user, nil, false); err != nil {
				return 0, err
			}
		}
		if err := q.ReapplyMarkDeletionPending(ctx, store.ReapplyMarkDeletionPendingParams{Now: now, AccountEpoch: max(userRow.AccountEpoch, epoch),
			ID: user}); err != nil {
			return 0, err
		}
		jobs, err := q.CountDeletionJobsOfUser(ctx, user)
		if err != nil {
			return 0, err
		}
		if jobs == 0 {
			if err := q.InsertReappliedDeletionJob(ctx, store.InsertReappliedDeletionJobParams{ID: a.NewID(), UserID: user,
				AuthSubject: userRow.AuthSubject, StatusTokenHash: crypto.SHA256Hex(crypto.Token(deletionTokenBytes)), RequestedAt: now}); err != nil {
				return 0, err
			}
		}
		return 1, nil
	case "ACCOUNT_SESSIONS_REVOKED":
		users, err := q.ReapplyAccountEpoch(ctx, store.ReapplyAccountEpochParams{Epoch: epoch, ID: user})
		if err != nil {
			return 0, err
		}
		sessions, err := q.ReapplyRemoteSignOut(ctx, store.ReapplyRemoteSignOutParams{Now: now, Reason: api.ReasonRemoteSignOut, UserID: user,
			Epoch: epoch})
		if err != nil {
			return 0, err
		}
		if users+sessions > 0 {
			return 1, nil
		}
		return 0, nil
	case "SESSION_REVOKED", "DEVICE_REVOKED":
		// Journal epoch = the device epoch right after the revocation. A device already at or past it (a sign-in before T, or
		// already re-applied) is a later state and stays untouched.
		device, ok := subject()
		if !ok {
			return 0, nil
		}
		current, err := q.DeviceSessionEpochForUpdate(ctx, store.DeviceSessionEpochForUpdateParams{ID: device, UserID: user})
		if found, err := noRows(err); err != nil || !found {
			return 0, err
		}
		if current >= epoch {
			return 0, nil
		}
		if err := q.ReapplyDeviceEpoch(ctx, store.ReapplyDeviceEpochParams{Epoch: epoch, ID: device}); err != nil {
			return 0, err
		}
		// S1-d5: the journal keeps no reason; the closest one keeps a restored session from being renewed silently.
		reason := api.ReasonSignedOut
		if e.Kind == "DEVICE_REVOKED" {
			reason = api.ReasonDeviceRemoved
		}
		if err := q.ReapplyDeviceSessions(ctx, store.ReapplyDeviceSessionsParams{Now: now, Reason: reason, DeviceID: device, Epoch: epoch}); err != nil {
			return 0, err
		}
		if e.Kind == "DEVICE_REVOKED" {
			if err := q.ReapplyDeviceRemoved(ctx, store.ReapplyDeviceRemovedParams{Now: now, ID: device}); err != nil {
				return 0, err
			}
		}
		return 1, nil
	case "MEMBERSHIP_ENDED":
		return a.reapplyMembershipEnded(ctx, q, e, user, epoch, now, subject)
	case "CONSENT_REVOKED":
		// Journal epoch = that type's consent epoch right after the revocation. An older restored state is revoked up to it,
		// a missing row (a participation created after T) is created opted out at that epoch, a newer state is kept.
		alarmID, ok := subject()
		if !ok || e.Detail == nil {
			return 0, nil
		}
		t := domain.ActionType(*e.Detail)
		if !slices.Contains(actionTypes, t) { // ActionType.valueOf
			return 0, nil
		}
		alarm, err := a.loadAlarm(ctx, q, alarmID, false)
		if err != nil || alarm == nil {
			return 0, err
		}
		current, err := loadParticipation(ctx, q, alarmID, user, true)
		if err != nil {
			return 0, err
		}
		var next participation
		switch {
		case current == nil:
			var epochOf *int64
			if alarm.row.GroupID != nil {
				m, err := loadMembership(ctx, q, *alarm.row.GroupID, user, false)
				if err != nil {
					return 0, err
				}
				if m != nil {
					epochOf = &m.MembershipEpoch
				}
			}
			next = newParticipation(alarmID, user, false, 1, epochOf)
			if t == domain.Dismiss {
				next.DismissConsentEpoch = epoch
			} else {
				next.SnoozeConsentEpoch = epoch
			}
		case current.ConsentEpoch(t) < epoch:
			revoked, err := revokeAll(*current, t)
			if err != nil {
				return 0, err
			}
			if t == domain.Dismiss {
				revoked.DismissConsentEpoch = epoch
			} else {
				revoked.SnoozeConsentEpoch = epoch
			}
			revoked.Revision = current.Revision + 1
			next = revoked
		default:
			return 0, nil
		}
		if err := saveParticipation(ctx, q, next, now, true); err != nil {
			return 0, err
		}
		if err := a.revokePendingEffects(ctx, q, alarmID, user, []domain.ActionType{t}, nil, nil, false); err != nil {
			return 0, err
		}
		return 1, nil
	case "SHARING_OFF":
		group, ok := subject()
		if !ok {
			return 0, nil
		}
		n, err := q.ReapplySharingOff(ctx, store.ReapplySharingOffParams{Epoch: epoch, GroupID: group, UserID: user})
		return int(n), err
	}
	return 0, nil
}

// reapplyMembershipEnded is reapply's MEMBERSHIP_ENDED: whatever the restored row looks like (active or already removed),
// its epoch ends up at least at the journal's, so a rejoin after the restore never reuses an epoch whose messages may still
// be around (PRD 6.4/6.7).
func (a *App) reapplyMembershipEnded(ctx context.Context, q *store.Queries, e JournalEntry, user uuid.UUID, epoch int64, now time.Time,
	subject func() (uuid.UUID, bool)) (int, error) {
	group, ok := subject()
	if !ok {
		return 0, nil
	}
	words := detailWords(e.Detail)
	// PRD rev 13: the Owner deleted the group (every earlier leave was journaled before it): a restored group goes again,
	// with whatever rows it had at the backup's time.
	if slices.Contains(words, groupDeleted) {
		g, err := groupRow(ctx, q, group, true)
		if err != nil || g == nil {
			return 0, err
		}
		if err := purgeGroup(ctx, q, group); err != nil {
			return 0, err
		}
		return 1, nil
	}
	// An Owner again in the restored state hands over first: the journaled explicit choice if still valid, else the
	// automatic rule (D1), so the restore never leaves the group without an Owner.
	m, err := loadMembership(ctx, q, group, user, false)
	if err != nil {
		return 0, err
	}
	if m != nil && m.RemovedAt == nil && m.MembershipEpoch < epoch && memberRole(m) == api.RoleOwner {
		choice, unreadable := decodeOwnerChoice(e.Detail)
		if unreadable {
			a.Log.Warn("revocation journal: an owner choice's successor is not a canonical UUID; the automatic rule hands over",
				"seq", e.Seq, "kind", e.Kind)
		}
		if err := a.handOverOnRestore(ctx, q, group, user, choice, slices.Contains(words, accountDeletedReason)); err != nil {
			return 0, err
		}
	}
	m, err = loadMembership(ctx, q, group, user, true)
	if err != nil {
		return 0, err
	}
	if m == nil {
		// First join and leave both after T: the ended period comes back, so a rejoin starts above the journal epoch.
		g, err := groupRow(ctx, q, group, false)
		if err != nil || g == nil {
			return 0, err
		}
		if err := q.InsertEndedMembership(ctx, store.InsertEndedMembershipParams{GroupID: group, UserID: user, Epoch: epoch, Now: now}); err != nil {
			return 0, err
		}
		return 1, nil
	}
	if m.MembershipEpoch >= epoch {
		return 0, nil
	}
	if m.RemovedAt == nil {
		if err := a.endMembership(ctx, q, group, user, "REAPPLIED", false, nil); err != nil {
			return 0, err
		}
	}
	if err := q.ReapplyMembershipEnded(ctx, store.ReapplyMembershipEndedParams{Epoch: epoch, Now: now, GroupID: group, UserID: user}); err != nil {
		return 0, err
	}
	return 1, nil
}
