package domain_test

// The tzdb check of the fixture runner (conformance_tzdb_test.go) against sources made broken on purpose. time.LoadLocation
// reads $ZONEINFO once per process, so these cases call the check with an explicit tzdbEnv and the location Go would serve.

import (
	"archive/zip"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func TestTzdbCheck(t *testing.T) {
	goroot := goRoot()
	names := []string{"Asia/Seoul", "Europe/London"}
	real := map[string][]byte{}
	for _, n := range append(names, minimumTzdbZone) {
		b, found, err := readZip(goZip(goroot), n)
		if !found || err != nil {
			// CI has Go's zoneinfo.zip (actions/setup-go), so there this check must run, not skip.
			if os.Getenv("CI") != "" {
				t.Fatalf("no Go zoneinfo.zip to take TZif data from (GOROOT %q): %v", goroot, err)
			}
			t.Skipf("no Go zoneinfo.zip to take TZif data from (GOROOT %q): %v", goroot, err)
		}
		real[n] = b
	}
	// What Go serves when it falls through to its own copy, and what a good source holds.
	goLoc := map[string]*time.Location{}
	for n, b := range real {
		loc, err := time.LoadLocationFromTZData(n, b)
		if err != nil {
			t.Fatal(err)
		}
		goLoc[n] = loc
	}
	zi := func(version string, zones ...string) string {
		s := "# version " + version + "\n# made by TestTzdbCheck\n"
		for _, z := range zones {
			s += "Z " + z + " 0 - TEST\n"
		}
		return s
	}
	all := append(names, minimumTzdbZone)
	dir := func(files map[string][]byte, tzdataZi string) string {
		d := t.TempDir()
		for n, b := range files {
			if err := os.MkdirAll(filepath.Dir(filepath.Join(d, n)), 0o755); err != nil {
				t.Fatal(err)
			}
			if err := os.WriteFile(filepath.Join(d, n), b, 0o644); err != nil {
				t.Fatal(err)
			}
		}
		if tzdataZi != "" {
			if err := os.WriteFile(filepath.Join(d, "tzdata.zi"), []byte(tzdataZi), 0o644); err != nil {
				t.Fatal(err)
			}
		}
		return d
	}
	files := func(zones ...string) map[string][]byte {
		m := map[string][]byte{}
		for _, z := range zones {
			m[z] = real[z]
		}
		return m
	}
	zipOf := func(method uint16, zones ...string) string {
		p := filepath.Join(t.TempDir(), "zones.zip")
		f, err := os.Create(p)
		if err != nil {
			t.Fatal(err)
		}
		w := zip.NewWriter(f)
		for _, z := range zones {
			e, err := w.CreateHeader(&zip.FileHeader{Name: z, Method: method})
			if err != nil {
				t.Fatal(err)
			}
			if _, err := e.Write(real[z]); err != nil {
				t.Fatal(err)
			}
		}
		if err := w.Close(); err != nil {
			t.Fatal(err)
		}
		if err := f.Close(); err != nil {
			t.Fatal(err)
		}
		return p
	}
	notThisGo := dir(map[string][]byte{"VERSION": []byte("go1.0\n")}, "")
	if err := os.MkdirAll(filepath.Join(notThisGo, "lib", "time"), 0o755); err != nil {
		t.Fatal(err)
	}
	if b, err := os.ReadFile(goZip(goroot)); err != nil || os.WriteFile(goZip(notThisGo), b, 0o644) != nil {
		t.Fatal("cannot copy Go's zoneinfo.zip", err)
	}

	cases := []struct {
		name string
		env  tzdbEnv
		// loaded: what the domain got for each name (default: Go's own copy, where Go falls through to).
		loaded map[string]*time.Location
		want   string // a part of the error; "" passes
	}{
		{name: "review repro: no valid TZif, tzdata.zi says 2026c",
			env:  tzdbEnv{zoneinfo: dir(map[string][]byte{"Asia/Seoul": []byte("not TZif"), "Europe/London": []byte("not TZif")}, "# version 2026c\n"), goroot: goroot},
			want: "Go cannot load it"},
		{name: "truncated TZif",
			env:  tzdbEnv{zoneinfo: dir(map[string][]byte{"Asia/Seoul": real["Asia/Seoul"][:40], "Europe/London": real["Europe/London"]}, zi("2026c", all...)), goroot: goroot},
			want: "Go cannot load it"},
		{name: "a broken system directory before Go's copy",
			env:  tzdbEnv{systemDirs: []string{dir(map[string][]byte{"Asia/Seoul": {}, "Europe/London": {}}, "")}, goroot: goroot},
			want: "Go cannot load it"},
		{name: "a directory in the place of a file",
			env:  tzdbEnv{zoneinfo: dir(map[string][]byte{"Asia/Seoul/x": real["Asia/Seoul"]}, zi("2026c", all...)), goroot: goroot},
			want: "Go cannot load it"},
		{name: "a zone file over Go's 10 MiB limit",
			env:  tzdbEnv{zoneinfo: dir(map[string][]byte{"Asia/Seoul": padded(real["Asia/Seoul"], goMaxZoneFile+1), "Europe/London": real["Europe/London"]}, zi("2026c", all...)), goroot: goroot},
			want: "Go cannot load it"},
		{name: "compressed zip entries", env: tzdbEnv{zoneinfo: zipOf(zip.Deflate, all...), goroot: goroot}, want: "compressed"},
		{name: "valid TZif with only a version line",
			env:  tzdbEnv{zoneinfo: dir(files(all...), "# version 2026c\n"), goroot: goroot},
			want: "does not describe"},
		{name: "mixed: only Asia/Seoul in ZONEINFO",
			env:  tzdbEnv{zoneinfo: dir(files("Asia/Seoul"), zi("2026c", all...)), goroot: goroot},
			want: "more than one tzdb"},
		{name: "older than 2025b", env: tzdbEnv{zoneinfo: dir(files(all...), zi("2024a", all...)), goroot: goroot}, want: "older than"},
		{name: "says 2026c without America/Coyhaique", env: tzdbEnv{zoneinfo: dir(files(names...), zi("2026c", all...)), goroot: goroot},
			want: "does not serve America/Coyhaique"},
		{name: "a version line that is no release", env: tzdbEnv{zoneinfo: dir(files(all...), zi("latest", all...)), goroot: goroot}, want: "not a tzdb release"},
		{name: "a stored zip that is not Go's", env: tzdbEnv{zoneinfo: zipOf(zip.Store, all...), goroot: goroot}, want: "only Go's own"},
		{name: "the domain's data is not the source's",
			env:    tzdbEnv{zoneinfo: goZip(goroot), goroot: goroot},
			loaded: map[string]*time.Location{"Asia/Seoul": goLoc["Europe/London"], "Europe/London": goLoc["Europe/London"]},
			want:   "is not the data of"},
		{name: "a GOROOT that is not this binary's", env: tzdbEnv{goroot: notThisGo}, want: "not what time/tzdata embedded"},

		{name: "embedded copy", env: tzdbEnv{goroot: goroot}},
		{name: "ZONEINFO = Go's zoneinfo.zip", env: tzdbEnv{zoneinfo: goZip(goroot), goroot: goroot}},
		{name: "a zone file of exactly 10 MiB",
			env: tzdbEnv{zoneinfo: dir(map[string][]byte{"Asia/Seoul": padded(real["Asia/Seoul"], goMaxZoneFile), "Europe/London": real["Europe/London"],
				minimumTzdbZone: real[minimumTzdbZone]}, zi("2026c", all...)), goroot: goroot}},
		{name: "a complete directory", env: tzdbEnv{zoneinfo: dir(files(all...), zi("2026c", all...)), goroot: goroot}},
		{name: "a name ZONEINFO lacks comes from the system directory",
			env: tzdbEnv{zoneinfo: dir(nil, zi("2026c", all...)), systemDirs: []string{dir(files(all...), zi("2026c", all...))}, goroot: goroot}},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			served := map[string]zoneSource{}
			var err error
			for _, n := range names {
				loaded := goLoc[n]
				if c.loaded != nil {
					loaded = c.loaded[n]
				}
				var src zoneSource
				if src, err = c.env.servedBy(n, loaded); err != nil {
					break
				}
				served[n] = src
			}
			var version string
			if err == nil {
				_, version, err = c.env.checkSources(served)
			}
			switch {
			case c.want == "" && err != nil:
				t.Fatalf("refused: %v", err)
			case c.want != "" && err == nil:
				t.Fatalf("passed (%s), want an error with %q", version, c.want)
			case c.want != "" && !strings.Contains(err.Error(), c.want):
				t.Fatalf("error %q, want one with %q", err, c.want)
			}
		})
	}
}

// padded is TZif data with zero bytes after it up to n bytes (LoadLocationFromTZData does not read past the footer).
func padded(b []byte, n int) []byte {
	out := make([]byte, n)
	copy(out, b)
	return out
}
