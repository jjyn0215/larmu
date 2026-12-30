package domain_test

// CheckZoneinfo against Go's own lib/time/zoneinfo.zip (what the production image ships as $ZONEINFO, ADR 0042) and against
// copies of it made wrong on purpose.

import (
	"archive/zip"
	"io"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"testing"

	"larmu.app/server/internal/domain"
)

// goZipEntries reads every entry of GOROOT's zoneinfo.zip; it fails in CI and skips elsewhere when there is none.
func goZipEntries(t *testing.T) (string, map[string][]byte) {
	t.Helper()
	goroot := goRoot()
	path := goZip(goroot)
	r, err := zip.OpenReader(path)
	if err != nil {
		if os.Getenv("CI") != "" {
			t.Fatalf("no Go zoneinfo.zip (GOROOT %q): %v", goroot, err)
		}
		t.Skipf("no Go zoneinfo.zip (GOROOT %q): %v", goroot, err)
	}
	defer r.Close()
	out := map[string][]byte{}
	for _, f := range r.File {
		rc, err := f.Open()
		if err != nil {
			t.Fatal(err)
		}
		b, err := io.ReadAll(rc)
		rc.Close()
		if err != nil {
			t.Fatal(err)
		}
		out[f.Name] = b
	}
	return goroot, out
}

// writeZip writes entries to a new zip in dir, stored unless compress names the entry.
func writeZip(t *testing.T, dir string, entries map[string][]byte, compress string) string {
	t.Helper()
	path := filepath.Join(dir, "zoneinfo.zip")
	f, err := os.Create(path)
	if err != nil {
		t.Fatal(err)
	}
	w := zip.NewWriter(f)
	for name, b := range entries {
		method := zip.Store
		if name == compress {
			method = zip.Deflate
		}
		e, err := w.CreateHeader(&zip.FileHeader{Name: name, Method: method})
		if err != nil {
			t.Fatal(err)
		}
		if _, err := e.Write(b); err != nil {
			t.Fatal(err)
		}
	}
	if err := w.Close(); err != nil {
		t.Fatal(err)
	}
	if err := f.Close(); err != nil {
		t.Fatal(err)
	}
	return path
}

func TestCheckZoneinfo(t *testing.T) {
	goroot, entries := goZipEntries(t)

	rep, err := domain.CheckZoneinfo(goZip(goroot))
	if err != nil {
		t.Fatalf("Go's own zoneinfo.zip: %v", err)
	}
	if rep.Zones < 500 || !regexp.MustCompile(`^[0-9a-f]{64}$`).MatchString(rep.SHA256) {
		t.Fatalf("report %+v", rep)
	}
	// The release the name list was taken from is the release of the toolchain that builds and tests it, as the image
	// build checks (deploy/server-go.Dockerfile): bumping Go without regenerating zonenames.go fails here.
	update, err := os.ReadFile(filepath.Join(goroot, "lib", "time", "update.bash"))
	if err != nil {
		t.Fatal(err)
	}
	m := regexp.MustCompile(`(?m)^DATA=(\S+)$`).FindSubmatch(update)
	if m == nil || string(m[1]) != rep.Tzdb {
		t.Fatalf("GOROOT's tzdb is %q, the zone list's %q: regenerate zonenames.go (go generate ./internal/domain)", m, rep.Tzdb)
	}

	without := func(drop string) map[string][]byte {
		out := map[string][]byte{}
		for k, v := range entries {
			if k != drop {
				out[k] = v
			}
		}
		return out
	}
	broken := without("")
	broken["Asia/Seoul"] = []byte("not TZif data")
	for _, c := range []struct {
		name, path, want string
	}{
		{"unset", "", "ZONEINFO is not set"},
		{"missing file", filepath.Join(t.TempDir(), "none.zip"), "no such file"},
		{"not a zip", func() string {
			p := filepath.Join(t.TempDir(), "zoneinfo.zip")
			if err := os.WriteFile(p, []byte("plain text"), 0o600); err != nil {
				t.Fatal(err)
			}
			return p
		}(), "is not a zip"},
		{"a name missing", writeZip(t, t.TempDir(), without("Asia/Seoul"), ""), "has no Asia/Seoul"},
		{"a compressed entry", writeZip(t, t.TempDir(), without(""), "Europe/London"), "Europe/London is compressed"},
		{"data Go cannot read", writeZip(t, t.TempDir(), broken, ""), "Asia/Seoul is not zone data"},
	} {
		if _, err := domain.CheckZoneinfo(c.path); err == nil || !strings.Contains(err.Error(), c.want) {
			t.Errorf("%s: error %v, want one with %q", c.name, err, c.want)
		}
	}
	// A copy with every entry, stored, passes: the check is about what Go reads, not the file's name or place.
	if _, err := domain.CheckZoneinfo(writeZip(t, t.TempDir(), entries, "")); err != nil {
		t.Errorf("a stored copy of every entry: %v", err)
	}
}
