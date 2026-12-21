package domain_test

// Which tzdb served the zones this run used (SPEC.md 2.4, 8 tzdata 버전). time.LoadLocation looks a name up in its sources
// in order: $ZONEINFO (a directory or an uncompressed zip), the system's zoneinfo directories, then the copy time/tzdata
// embeds (the domain imports it); the first that has the name serves it, so one run can mix tzdb versions. The run passes
// only if every zone came from one source whose version is known and is 2025b or later (what the fixtures assume).

import (
	"archive/zip"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"runtime"
	"sort"
	"strings"
	"testing"
)

var usedZones = map[string]bool{}

// useZone records a zone name handed to the domain.
func useZone(name string) string {
	usedZones[name] = true
	return name
}

// The system sources of time.LoadLocation on Unix (the time package's platformZoneSources).
var systemZoneDirs = []string{"/usr/share/zoneinfo/", "/usr/share/lib/zoneinfo/", "/usr/lib/locale/TZ/", "/etc/zoneinfo/"}

const minimumTzdb = "2025b"

var tzdbVersion = regexp.MustCompile(`^[0-9]{4}[a-z]$`)

type zoneSource struct{ where, version string }

func checkTzdb(t *testing.T) {
	goroot := goRoot()
	bySource := map[zoneSource][]string{}
	for name := range usedZones {
		s := sourceOf(name, goroot)
		bySource[s] = append(bySource[s], name)
	}
	if len(bySource) == 0 {
		t.Fatal("tzdb: no zone was used")
	}
	if len(bySource) > 1 {
		var parts []string
		for s, names := range bySource {
			sort.Strings(names)
			parts = append(parts, s.where+" "+s.version+": "+strings.Join(names, ","))
		}
		sort.Strings(parts)
		t.Fatalf("tzdb: the zones came from more than one tzdb, set ZONEINFO to one:\n%s", strings.Join(parts, "\n"))
	}
	for s, names := range bySource {
		switch {
		case !tzdbVersion.MatchString(s.version):
			t.Fatalf("tzdb: cannot tell the version of %s (%q); set ZONEINFO to Go's lib/time/zoneinfo.zip or a zoneinfo directory with tzdata.zi", s.where, s.version)
		case s.version < minimumTzdb:
			t.Fatalf("tzdb: %s is %s, older than the %s the fixtures assume", s.where, s.version, minimumTzdb)
		default:
			t.Logf("tzdb: %s %s served all %d zones used", s.where, s.version, len(names))
		}
	}
}

func sourceOf(name, goroot string) zoneSource {
	if z := os.Getenv("ZONEINFO"); z != "" {
		if hasZone(z, name) {
			return zoneSource{"ZONEINFO=" + z, versionOf(z, goroot)}
		}
	}
	for _, dir := range systemZoneDirs {
		if fi, err := os.Stat(dir + name); err == nil && fi.Mode().IsRegular() {
			return zoneSource{dir, dirVersion(dir)}
		}
	}
	return zoneSource{"time/tzdata (embedded)", gorootVersion(goroot)}
}

func hasZone(source, name string) bool {
	if fi, err := os.Stat(source); err == nil && fi.IsDir() {
		fi, err := os.Stat(filepath.Join(source, name))
		return err == nil && fi.Mode().IsRegular()
	}
	r, err := zip.OpenReader(source)
	if err != nil {
		return false
	}
	defer r.Close()
	for _, f := range r.File {
		if f.Name == name {
			return true
		}
	}
	return false
}

func versionOf(source, goroot string) string {
	if fi, err := os.Stat(source); err == nil && fi.IsDir() {
		return dirVersion(source)
	}
	if goroot != "" && filepath.Clean(source) == filepath.Join(goroot, "lib", "time", "zoneinfo.zip") {
		return gorootVersion(goroot)
	}
	return "unknown"
}

// dirVersion is the "# version" line of the tzdata.zi a zoneinfo directory ships.
func dirVersion(dir string) string {
	b, err := os.ReadFile(filepath.Join(dir, "tzdata.zi"))
	if err != nil {
		return "unknown"
	}
	line, _, _ := strings.Cut(string(b), "\n")
	return strings.TrimPrefix(line, "# version ")
}

// gorootVersion is the tzdb release of GOROOT's lib/time/zoneinfo.zip, which time/tzdata embeds (update.bash DATA=).
func gorootVersion(goroot string) string {
	b, err := os.ReadFile(filepath.Join(goroot, "lib", "time", "update.bash"))
	if err != nil {
		return "unknown"
	}
	if m := regexp.MustCompile(`(?m)^DATA=(\S+)`).FindSubmatch(b); m != nil {
		return string(m[1])
	}
	return "unknown"
}

func goRoot() string {
	if out, err := exec.Command("go", "env", "GOROOT").Output(); err == nil {
		return strings.TrimSpace(string(out))
	}
	return runtime.GOROOT() //nolint:staticcheck // only a fallback when the go command is not on PATH
}
