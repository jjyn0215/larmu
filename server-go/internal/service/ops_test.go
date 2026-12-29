package service

import (
	"errors"
	"os"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"testing"

	"github.com/google/uuid"
)

const (
	userA = "0b5c7a52-4c33-4b9e-9c1c-7d0f2a1e4b10"
	userB = "6f1d0c3e-2a8b-4f7e-8d9a-1b2c3d4e5f60"
)

func line(seq int, kind, user, extra string) string {
	return `{"seq":` + itoa(seq) + `,"kind":"` + kind + `","userId":"` + user + `"` + extra + `,"at":"2026-12-29T00:00:00Z"}`
}

func itoa(n int) string { return strconv.Itoa(n) }

func writeJournal(t *testing.T, dir string, files map[string]string) {
	t.Helper()
	for name, content := range files {
		if err := os.WriteFile(filepath.Join(dir, name), []byte(content), 0o644); err != nil {
			t.Fatal(err)
		}
	}
}

func seqs(entries []JournalEntry) string {
	var b strings.Builder
	for i, e := range entries {
		if i > 0 {
			b.WriteByte(' ')
		}
		b.WriteString(itoa(int(e.Seq)) + ":" + e.Kind)
	}
	return b.String()
}

// TestReadJournal pins readJournal: the matching files by name, the non-blank lines (LF, CRLF, CR), the first entry of each
// seq, unknown members ignored and nulls taken where the member is nullable.
func TestReadJournal(t *testing.T) {
	dir := t.TempDir()
	writeJournal(t, dir, map[string]string{
		"revocations-2026-12-02.jsonl": line(3, "SHARING_OFF", userB, `,"subjectId":null,"detail":null,"epoch":null`) + "\r\n" +
			line(1, "DUPLICATE", userB, "") + "\n",
		"revocations-2026-12-01.jsonl": line(1, "SESSION_REVOKED", userA, `,"subjectId":"`+userB+`","epoch":2,"extra":{"a":[1,2]}`) + "\n\n  \t\n" +
			line(2, "ACCOUNT_DELETED", userA, `,"epoch":5`) + "\r" + "\u2003\n",
		"revocations-.jsonl":     line(4, "ODD_NAME", userA, ""),
		"other.jsonl":            "garbage",
		"revocations-2026.json":  "garbage",
		"Revocations-2026.jsonl": "garbage",
	})
	entries, repairs, err := ReadJournal(dir)
	if err != nil {
		t.Fatal(err)
	}
	if len(repairs) != 0 {
		t.Errorf("repairs %v", repairs)
	}
	// "revocations-.jsonl" sorts first ('.' < '2'); seq 1 of the 12-02 file is a duplicate of the 12-01 one and dropped.
	if got, want := seqs(entries), "4:ODD_NAME 1:SESSION_REVOKED 2:ACCOUNT_DELETED 3:SHARING_OFF"; got != want {
		t.Fatalf("entries %q, want %q", got, want)
	}
	e := entries[1]
	if e.UserID != userA || e.SubjectID == nil || *e.SubjectID != userB || e.Epoch == nil || *e.Epoch != 2 || e.Detail != nil || e.At != "2026-12-29T00:00:00Z" {
		t.Errorf("entry %+v", e)
	}
	if e := entries[3]; e.SubjectID != nil || e.Detail != nil || e.Epoch != nil {
		t.Errorf("nulls %+v", e)
	}
}

// TestReadJournalRepairs: a line an export appended to after an entry a crash cut off keeps the entries that decode and
// drops a cut part only when it shows its seq whole and the journal holds that seq's entry in full (in any file); a cut
// part without that, or a line that still does not decode, refuses the whole journal with its file and line.
func TestReadJournalRepairs(t *testing.T) {
	full := line(7, "SESSION_REVOKED", userA, `,"epoch":3`)
	cut := full[:25]
	const file = "revocations-2026-12-01.jsonl"
	for _, c := range []struct {
		name, content string
		want          string
		dropped       []int // the bytes of each cut part, all of seq 7
	}{
		{"cut, then the next export", cut + full + "\n" + line(8, "SHARING_OFF", userA, "") + "\n", "7:SESSION_REVOKED 8:SHARING_OFF", []int{25}},
		{"cut right after seq's comma", full[:9] + full + "\n", "7:SESSION_REVOKED", []int{9}},
		{"two cuts in a row", cut + full[:40] + full + "\n", "7:SESSION_REVOKED", []int{25, 40}},
		{"a whole entry without its line end", line(6, "SHARING_OFF", userA, "") + full + "\n", "6:SHARING_OFF 7:SESSION_REVOKED", nil},
		{"cut between two whole entries", line(6, "SHARING_OFF", userA, "") + cut + full + "\n", "6:SHARING_OFF 7:SESSION_REVOKED", []int{25}},
		{"cut, its seq written in full on a later line", cut + line(6, "SHARING_OFF", userA, "") + "\n" + full + "\n",
			"6:SHARING_OFF 7:SESSION_REVOKED", []int{25}},
	} {
		t.Run(c.name, func(t *testing.T) {
			dir := t.TempDir()
			writeJournal(t, dir, map[string]string{"revocations-2026-12-01.jsonl": c.content})
			entries, repairs, err := ReadJournal(dir)
			if err != nil {
				t.Fatal(err)
			}
			if got := seqs(entries); got != c.want {
				t.Errorf("entries %q, want %q", got, c.want)
			}
			var want []JournalRepair
			for _, d := range c.dropped {
				want = append(want, JournalRepair{File: file, Line: 1, Seq: 7, Dropped: d})
			}
			if !slices.Equal(repairs, want) {
				t.Errorf("repairs %+v, want %+v", repairs, want)
			}
		})
	}
	t.Run("cut, its seq written in full in a later file", func(t *testing.T) {
		dir := t.TempDir()
		writeJournal(t, dir, map[string]string{file: cut + line(6, "SHARING_OFF", userA, "") + "\n", "revocations-2026-12-02.jsonl": full + "\n"})
		entries, repairs, err := ReadJournal(dir)
		if err != nil || seqs(entries) != "6:SHARING_OFF 7:SESSION_REVOKED" ||
			!slices.Equal(repairs, []JournalRepair{{File: file, Line: 1, Seq: 7, Dropped: 25}}) {
			t.Errorf("%v %q %+v", err, seqs(entries), repairs)
		}
	})
	const unseen, short, unread = "the entry of seq ", "an entry cut off by a crash during an export before its seq is whole", "an entry that cannot be read"
	for _, c := range []struct{ name, content, where, reason string }{
		// G6 3b review: the export after a crash takes the 500 lowest unexported seqs; a smaller one committed late can push
		// the cut entry (seq 500) out of it, and the database can be lost before the export after: 500 is in no file.
		{"the cut entry pushed out of the next export by a smaller seq committed late", line(500, "SESSION_REVOKED", userA, `,"epoch":3`)[:27] +
			line(499, "SHARING_OFF", userA, "") + "\n" + line(501, "SHARING_OFF", userA, "") + "\n", "line 1", unseen + "500 "},
		{"a seq kept only as cut parts", cut + line(6, "SHARING_OFF", userA, "") + "\n" + full[:30] + line(8, "SHARING_OFF", userA, "") + "\n", "line 1",
			unseen + "7 "},
		// A seq that cannot be read refuses even where a whole entry has the seq an unread one would default to.
		{"cut before seq's colon", line(0, "SHARING_OFF", userA, "") + "\n" + `{"se` + full + "\n", "line 2", short},
		{"cut inside the seq", line(0, "SHARING_OFF", userA, "") + "\n" + full[:8] + full + "\n", "line 2", short},
		{"a cut seq written as a string", line(0, "SHARING_OFF", userA, "") + "\n" + `{"seq":"7","kind":"SES` + full + "\n", "line 2", short},
		{"a cut-off last line", line(6, "SHARING_OFF", userA, "") + "\n" + cut, "line 2", unread},
		{"a cut-off last part", full + cut + "\n", "line 1", unread},
		{"garbage", "not json\n", "line 1", unread},
		{"a seq written as a string", `{"seq":"7","kind":"SHARING_OFF","userId":"` + userA + `","at":"x"}` + "\n", "line 1", unread},
		{"a required member missing", `{"seq":7,"kind":"SHARING_OFF","at":"x"}` + "\n", "line 1", unread},
		{"null for a required member", `{"seq":7,"kind":null,"userId":"` + userA + `","at":"x"}` + "\n", "line 1", unread},
		{"a number for a string", `{"seq":7,"kind":7,"userId":"` + userA + `","at":"x"}` + "\n", "line 1", unread},
		{"an exponent", `{"seq":7e0,"kind":"K","userId":"` + userA + `","at":"x"}` + "\n", "line 1", unread},
		{"something after the object", full + " x\n", "line 1", unread},
		{"an invalid earlier occurrence", `{"seq":"x","seq":7,"kind":"K","userId":"` + userA + `","at":"x"}` + "\n", "line 1", unread},
	} {
		t.Run(c.name, func(t *testing.T) {
			dir := t.TempDir()
			writeJournal(t, dir, map[string]string{"revocations-2026-12-01.jsonl": c.content})
			entries, _, err := ReadJournal(dir)
			var je *JournalError
			if !errors.As(err, &je) || !strings.Contains(err.Error(), "revocations-2026-12-01.jsonl "+c.where+": "+c.reason) || entries != nil {
				t.Fatalf("err %v (entries %q), want a JournalError at %s: %s…", err, seqs(entries), c.where, c.reason)
			}
		})
	}
}

// TestReadJournalDirectory: a missing directory or a file in its place is refused (Kotlin reads no files); a directory or
// a broken link under a journal file's name fails, a link to a file is read.
func TestReadJournalDirectory(t *testing.T) {
	root := t.TempDir()
	if _, _, err := ReadJournal(filepath.Join(root, "missing")); err == nil {
		t.Error("a missing directory was read")
	}
	file := filepath.Join(root, "file")
	writeJournal(t, root, map[string]string{"file": ""})
	if _, _, err := ReadJournal(file); err == nil {
		t.Error("a file was read as the directory")
	}
	dir := filepath.Join(root, "journal")
	if err := os.MkdirAll(filepath.Join(dir, "revocations-2026-12-01.jsonl"), 0o755); err != nil {
		t.Fatal(err)
	}
	if _, _, err := ReadJournal(dir); err == nil {
		t.Error("a directory under a journal name was read")
	}
	linked := filepath.Join(root, "linked")
	if err := os.MkdirAll(linked, 0o755); err != nil {
		t.Fatal(err)
	}
	writeJournal(t, root, map[string]string{"target": line(1, "SHARING_OFF", userA, "") + "\n"})
	if err := os.Symlink(filepath.Join(root, "target"), filepath.Join(linked, "revocations-2026-12-01.jsonl")); err != nil {
		t.Fatal(err)
	}
	if entries, _, err := ReadJournal(linked); err != nil || seqs(entries) != "1:SHARING_OFF" {
		t.Errorf("linked file: %v %v", seqs(entries), err)
	}
	empty := filepath.Join(root, "empty")
	if err := os.MkdirAll(empty, 0o755); err != nil {
		t.Fatal(err)
	}
	if entries, _, err := ReadJournal(empty); err != nil || len(entries) != 0 {
		t.Errorf("empty directory: %v %v", entries, err)
	}
}

func TestJavaLines(t *testing.T) {
	for in, want := range map[string]string{"": "", "a": "a", "a\n": "a", "a\nb": "a|b", "a\r\nb\rc\n\nd": "a|b|c||d", "\n": "", "a\r": "a", "a\r\r\n": "a|"} {
		var parts []string
		for _, l := range javaLines([]byte(in)) {
			parts = append(parts, string(l))
		}
		if got := strings.Join(parts, "|"); got != want {
			t.Errorf("javaLines(%q) = %q, want %q", in, got, want)
		}
	}
}

func TestDecodeOwnerChoice(t *testing.T) {
	id := uuid.MustParse(userB)
	for detail, want := range map[string]*ownerChoice{
		"LEFT successor=" + userB:                  {successor: &id},
		"ACCOUNT_DELETED successor=" + userB:       {successor: &id},
		"LEFT successor=" + strings.ToUpper(userB): {successor: &id},
		"LEFT archive":                             {archive: true},
		"LEFT successor=" + userB + " archive":     {archive: true},
		"LEFT successor=nope successor=" + userB:   nil, // the first such word only
		"LEFT":                                     nil,
		"LEFT  successor=" + userB:                 {successor: &id}, // split at each space: an empty word between
		"LEFT successor=1-2-3-4-5":                 nil,              // UUID.fromString takes it; skipped here (README)
	} {
		got, unreadable := decodeOwnerChoice(&detail)
		if (got == nil) != (want == nil) || got != nil && (got.archive != want.archive || (got.successor == nil) != (want.successor == nil) ||
			got.successor != nil && *got.successor != *want.successor) {
			t.Errorf("decodeOwnerChoice(%q) = %+v, want %+v", detail, got, want)
		}
		// Unreadable: a first successor= word whose ID is not read (the choice ignored, a warning).
		if wantUnreadable := strings.Contains(detail, "successor=nope") || strings.Contains(detail, "1-2-3-4-5"); unreadable != wantUnreadable {
			t.Errorf("decodeOwnerChoice(%q) unreadable %v, want %v", detail, unreadable, wantUnreadable)
		}
	}
	if got, unreadable := decodeOwnerChoice(nil); got != nil || unreadable {
		t.Error("nil detail")
	}
}

// TestSyncGenerationFile pins SyncGenerationFile: read is 0 without a regular file or a number (Kotlin trim and
// toLongOrNull), write leaves the number and a line end and no temporary file.
func TestSyncGenerationFile(t *testing.T) {
	dir := t.TempDir()
	if n, err := ReadSyncGeneration(dir); n != 0 || err != nil {
		t.Errorf("no file: %d %v", n, err)
	}
	for content, want := range map[string]int64{"12\n": 12, " +7 \n": 7, "-3": -3, "\u2003 5\u3000": 5, "007": 7, "x": 0, "": 0, "1 2": 0,
		"9223372036854775808": 0, "9223372036854775807": 9223372036854775807, "\u00a05": 5, "\u0085" + "5": 0} {
		writeJournal(t, dir, map[string]string{SyncGenerationFile: content})
		if n, err := ReadSyncGeneration(dir); n != want || err != nil {
			t.Errorf("ReadSyncGeneration(%q) = %d, %v; want %d", content, n, err, want)
		}
	}
	if err := WriteSyncGeneration(dir, 42); err != nil {
		t.Fatal(err)
	}
	if b, _ := os.ReadFile(filepath.Join(dir, SyncGenerationFile)); string(b) != "42\n" {
		t.Errorf("written %q", b)
	}
	if _, err := os.Stat(filepath.Join(dir, SyncGenerationFile+".tmp")); !os.IsNotExist(err) {
		t.Errorf("temporary file left: %v", err)
	}
	sub := filepath.Join(dir, "made", "here")
	if err := WriteSyncGeneration(sub, 1); err != nil {
		t.Fatal(err)
	}
	if n, _ := ReadSyncGeneration(sub); n != 1 {
		t.Errorf("made directory: %d", n)
	}
	asDir := t.TempDir()
	if err := os.Mkdir(filepath.Join(asDir, SyncGenerationFile), 0o755); err != nil {
		t.Fatal(err)
	}
	if n, err := ReadSyncGeneration(asDir); n != 0 || err != nil {
		t.Errorf("a directory under the name: %d %v", n, err)
	}
}
