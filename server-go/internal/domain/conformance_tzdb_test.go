package domain_test

// Which tzdb served the zones this run used (SPEC.md 2.4, 8 tzdata 버전), judged by the data Go actually loaded.
//
// time.LoadLocation (Go 1.27.5 src/time/zoneinfo.go LoadLocation, zoneinfo_read.go loadLocation) tries, per name: $ZONEINFO
// (a path ending in ".zip" is a zip with stored entries, anything else a directory), then the platform directories
// (zoneinfo_unix.go platformZoneSources), then the copy time/tzdata embeds (the domain imports it). A source that does not
// have the name (ENOENT) is passed over, and so is one whose bytes cannot be read or are not TZif data
// LoadLocationFromTZData accepts: Go goes on to the next source and keeps the first that loads.
//
// The runner replays that order with the same reads and LoadLocationFromTZData, and requires
//   - no source before the one that served the name to hold the name in a form Go passes over (a broken file, a compressed
//     zip entry, …): such a tzdb is broken, even when Go quietly falls back;
//   - the served data to be the zone the domain really uses: the zone periods 1900..2100 (start, abbreviation, offset, DST)
//     of the location domain.LoadZone returned equal those of the replayed source's data;
//   - every zone used to come from one source, whose version is known and at least 2025b (checkSources).
// time/tzdata's data is src/time/tzdata/zzipdata.go, which cmd/dist builds from GOROOT's lib/time/zoneinfo.zip
// (cmd/dist/buildgo.go mktzdata), so the embedded copy is read from that zip of the GOROOT whose VERSION is this binary's.

import (
	"archive/zip"
	"bufio"
	"bytes"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"runtime"
	"slices"
	"sort"
	"strings"
	"testing"
	"time"

	"larmu.app/server/internal/domain"
)

var usedZones = map[string]bool{}

// useZone records a zone name handed to the domain.
func useZone(name string) string {
	usedZones[name] = true
	return name
}

// platformZoneSources of Go 1.27.5 (src/time/zoneinfo_unix.go), in order.
var platformZoneSources = []string{"/usr/share/zoneinfo/", "/usr/share/lib/zoneinfo/", "/usr/lib/locale/TZ/", "/etc/zoneinfo"}

const minimumTzdb = "2025b"

// minimumTzdbZone is new in tzdb 2025b; a source that claims 2025b or later must serve it.
const minimumTzdbZone = "America/Coyhaique"

var tzdbVersion = regexp.MustCompile(`^[0-9]{4}[a-z]$`)

// tzdbEnv is where time.LoadLocation looks: $ZONEINFO, the platform directories, and the GOROOT of the embedded copy.
type tzdbEnv struct {
	zoneinfo   string
	systemDirs []string
	goroot     string
}

type sourceKind int

const (
	zoneinfoSource sourceKind = iota // $ZONEINFO
	systemSource                     // a platform directory
	embeddedSource                   // time/tzdata
)

type zoneSource struct {
	kind  sourceKind
	where string // a directory or a zip ("" for the embedded copy)
}

func (s zoneSource) String() string {
	switch s.kind {
	case zoneinfoSource:
		return "ZONEINFO=" + s.where
	case systemSource:
		return s.where
	}
	return "time/tzdata (embedded)"
}

func checkTzdb(t *testing.T) {
	env := tzdbEnv{zoneinfo: os.Getenv("ZONEINFO"), systemDirs: platformZoneSources, goroot: goRoot()}
	served := map[string]zoneSource{}
	for name := range usedZones {
		if name == "UTC" {
			continue // LoadLocation answers "UTC" itself, without a tzdb
		}
		loc, err := domain.LoadZone(name) // the location the domain used (it keeps what it loaded)
		if err != nil {
			continue // refused names were not served by any tzdb
		}
		src, err := env.servedBy(name, loc)
		if err != nil {
			t.Fatalf("tzdb: %v", err)
		}
		served[name] = src
	}
	src, version, err := env.checkSources(served)
	if err != nil {
		t.Fatalf("tzdb: %v", err)
	}
	t.Logf("tzdb: %s %s served all %d zones used", src, version, len(served))
}

// servedBy replays time.LoadLocation for name and checks that the source it lands on holds exactly loaded.
func (e tzdbEnv) servedBy(name string, loaded *time.Location) (zoneSource, error) {
	var candidates []zoneSource
	if e.zoneinfo != "" {
		candidates = append(candidates, zoneSource{zoneinfoSource, e.zoneinfo})
	}
	for _, dir := range e.systemDirs {
		candidates = append(candidates, zoneSource{systemSource, dir})
	}
	candidates = append(candidates, zoneSource{kind: embeddedSource})
	for _, src := range candidates {
		loc, found, err := e.load(src, name)
		switch {
		case !found:
			continue
		case err != nil && src.kind == embeddedSource:
			return zoneSource{}, fmt.Errorf("cannot check what time/tzdata embeds for %s: %v", name, err)
		case err != nil:
			return zoneSource{}, fmt.Errorf("%s has %s but Go cannot load it and would fall through to the next source: %v", src, name, err)
		}
		if want, got := zonePeriods(loc), zonePeriods(loaded); !slices.Equal(want, got) {
			return zoneSource{}, fmt.Errorf("the %s the domain uses is not the data of %s, the first source Go loads it from (%d and %d periods 1900..2100)",
				name, src, len(got), len(want))
		}
		return src, nil
	}
	return zoneSource{}, fmt.Errorf("no source has %s", name)
}

// load reads name from src as time.LoadLocation does. found is false when src does not have it (Go's ENOENT).
func (e tzdbEnv) load(src zoneSource, name string) (loc *time.Location, found bool, err error) {
	var data []byte
	switch {
	case src.kind == embeddedSource:
		if e.goroot == "" {
			return nil, true, errors.New("no GOROOT to read time/tzdata's zoneinfo.zip from")
		}
		if v := firstLine(filepath.Join(e.goroot, "VERSION")); v != runtime.Version() {
			return nil, true, fmt.Errorf("GOROOT %s is %q, this binary %s: its zoneinfo.zip is not what time/tzdata embedded", e.goroot, v, runtime.Version())
		}
		data, found, err = readZip(goZip(e.goroot), name)
		if !found && err == nil {
			return nil, false, nil
		}
	case strings.HasSuffix(src.where, ".zip") && len(src.where) > 4:
		data, found, err = readZip(src.where, name)
	default:
		data, err = readZoneFile(src.where + "/" + name)
		found = !errors.Is(err, fs.ErrNotExist)
	}
	if !found || err != nil {
		return nil, found, err
	}
	loc, err = time.LoadLocationFromTZData(name, data)
	return loc, true, err
}

// goMaxZoneFile is Go's limit on a zone file read from a directory (time/zoneinfo_read.go maxFileSize, used by readFile):
// a larger file is an error, and LoadLocation goes on to the next source. Entries of a zip have no such limit.
const goMaxZoneFile = 10 << 20

// readZoneFile reads a zone file from a directory the way Go's readFile does, refusing one over goMaxZoneFile bytes.
func readZoneFile(path string) ([]byte, error) {
	f, err := os.Open(path)
	if err != nil {
		return nil, err
	}
	defer f.Close()
	b, err := io.ReadAll(io.LimitReader(f, goMaxZoneFile+1))
	if err == nil && len(b) > goMaxZoneFile {
		return nil, fmt.Errorf("%s is over Go's %d-byte limit for a zone file", path, goMaxZoneFile)
	}
	return b, err
}

// readZip reads entry name the way Go's loadTzinfoFromZip does: a missing zip or entry is ENOENT, an entry must be stored.
func readZip(path, name string) ([]byte, bool, error) {
	r, err := zip.OpenReader(path)
	if errors.Is(err, fs.ErrNotExist) {
		return nil, false, nil
	}
	if err != nil {
		return nil, true, err
	}
	defer r.Close()
	for _, f := range r.File {
		if f.Name != name {
			continue
		}
		if f.Method != zip.Store {
			return nil, true, fmt.Errorf("entry %s of %s is compressed (method %d); Go reads only stored entries", name, path, f.Method)
		}
		rc, err := f.Open()
		if err != nil {
			return nil, true, err
		}
		defer rc.Close()
		b, err := io.ReadAll(rc)
		return b, true, err
	}
	return nil, false, nil
}

// zonePeriods lists loc's zone periods from 1900 to 2100 as "start abbreviation offset dst".
func zonePeriods(loc *time.Location) []string {
	var out []string
	t, stop := time.Date(1900, 1, 1, 0, 0, 0, 0, time.UTC), time.Date(2100, 1, 1, 0, 0, 0, 0, time.UTC)
	for len(out) < 100000 && t.Before(stop) {
		lt := t.In(loc)
		name, offset := lt.Zone()
		start, end := lt.ZoneBounds()
		from := "-"
		if !start.IsZero() {
			from = fmt.Sprint(start.Unix())
		}
		out = append(out, fmt.Sprintf("%s %s %d %t", from, name, offset, lt.IsDST()))
		if end.IsZero() || !end.After(t) {
			break
		}
		t = end
	}
	return out
}

// checkSources requires one source for every zone, a version it states, and that version at least 2025b.
func (e tzdbEnv) checkSources(served map[string]zoneSource) (zoneSource, string, error) {
	bySource := map[zoneSource][]string{}
	for name, src := range served {
		bySource[src] = append(bySource[src], name)
	}
	if len(bySource) != 1 {
		var parts []string
		for src, names := range bySource {
			sort.Strings(names)
			parts = append(parts, src.String()+": "+strings.Join(names, ","))
		}
		sort.Strings(parts)
		if len(parts) == 0 {
			return zoneSource{}, "", errors.New("no zone was used")
		}
		return zoneSource{}, "", fmt.Errorf("the zones came from more than one tzdb, set ZONEINFO to one:\n%s", strings.Join(parts, "\n"))
	}
	for src, names := range bySource {
		version, err := e.version(src, names)
		switch {
		case err != nil:
			return src, "", fmt.Errorf("cannot tell the version of %s: %v", src, err)
		case version < minimumTzdb:
			return src, version, fmt.Errorf("%s is %s, older than the %s the fixtures assume", src, version, minimumTzdb)
		}
		// A 2025b or later tzdb has America/Coyhaique: the stated version must not be all the source has of 2025b.
		if _, found, err := e.load(src, minimumTzdbZone); !found || err != nil {
			return src, version, fmt.Errorf("%s says %s but does not serve %s, new in %s (found %t, %v)", src, version, minimumTzdbZone, minimumTzdb, found, err)
		}
		return src, version, nil
	}
	panic("unreachable")
}

// version is the tzdb release src states: a directory's tzdata.zi (which must also describe the zones served from it and
// America/Coyhaique), or, for Go's own zoneinfo.zip and the embedded copy, GOROOT's lib/time/update.bash DATA=.
func (e tzdbEnv) version(src zoneSource, names []string) (string, error) {
	var v string
	switch {
	case src.kind == embeddedSource || e.goroot != "" && filepath.Clean(src.where) == filepath.Clean(goZip(e.goroot)):
		b, err := os.ReadFile(filepath.Join(e.goroot, "lib", "time", "update.bash"))
		if err != nil {
			return "", err
		}
		m := regexp.MustCompile(`(?m)^DATA=(\S+)$`).FindSubmatch(b)
		if m == nil {
			return "", errors.New("update.bash has no DATA= line")
		}
		v = string(m[1])
	case strings.HasSuffix(src.where, ".zip"):
		return "", errors.New("only Go's own lib/time/zoneinfo.zip has a known version")
	default:
		zi, err := os.ReadFile(src.where + "/tzdata.zi")
		if err != nil {
			return "", err
		}
		line, _, _ := bytes.Cut(zi, []byte("\n"))
		after, ok := bytes.CutPrefix(line, []byte("# version "))
		if !ok {
			return "", fmt.Errorf("tzdata.zi starts %q, not \"# version\"", line)
		}
		v = string(after)
		described := tzdataZiNames(zi)
		for _, name := range append(slices.Clone(names), minimumTzdbZone) {
			if !described[name] {
				return "", fmt.Errorf("its tzdata.zi does not describe %s, so its version line is not about these files", name)
			}
		}
	}
	if !tzdbVersion.MatchString(v) {
		return "", fmt.Errorf("%q is not a tzdb release", v)
	}
	return v, nil
}

// tzdataZiNames are the zones ("Z name …") and links ("L target name") of a tzdata.zi.
func tzdataZiNames(zi []byte) map[string]bool {
	names := map[string]bool{}
	sc := bufio.NewScanner(bytes.NewReader(zi))
	for sc.Scan() {
		f := strings.Fields(sc.Text())
		switch {
		case len(f) >= 2 && f[0] == "Z":
			names[f[1]] = true
		case len(f) == 3 && f[0] == "L":
			names[f[2]] = true
		}
	}
	return names
}

func goZip(goroot string) string { return filepath.Join(goroot, "lib", "time", "zoneinfo.zip") }

func firstLine(path string) string {
	b, err := os.ReadFile(path)
	if err != nil {
		return ""
	}
	line, _, _ := strings.Cut(string(b), "\n")
	return line
}

// goRoot is the go command's GOROOT (go test puts its own GOROOT/bin first on PATH, Go 1.19 release notes).
func goRoot() string {
	if out, err := exec.Command("go", "env", "GOROOT").Output(); err == nil {
		return strings.TrimSpace(string(out))
	}
	return ""
}
