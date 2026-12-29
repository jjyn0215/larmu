//go:build parity

package parity

import (
	"bufio"
	"io/fs"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"testing"
)

// The Kotlin server's tests (G7, docs/server-go-plan.md 4.2 1) and coverage.md, the table that names for each of them what
// sees its behaviour on the Go server.
const kotlinTests = "../../server/src/test/kotlin/app/larmu/server"

var (
	kotlinTest   = regexp.MustCompile(`(?m)^\s*@Test\s+fun\s+([A-Za-z0-9_]+)\s*\(`)
	coverageRow  = regexp.MustCompile("^\\| `([A-Za-z0-9_]+)\\.([A-Za-z0-9_]+)` \\| ([^|]*) \\|([^|]*)\\|$")
	goTestFunc   = regexp.MustCompile(`(?m)^func (Test[A-Za-z0-9_]*)\(t \*testing\.T\)`)
	coverageRefs = regexp.MustCompile(`^(s|go|g7):([A-Za-z0-9_/-]+)$`)
)

// readKotlinTests is every @Test of the Kotlin server's test sources, as File.test in file and line order.
func readKotlinTests(dir string) ([]string, error) {
	files, err := filepath.Glob(filepath.Join(dir, "*.kt"))
	if err != nil {
		return nil, err
	}
	sort.Strings(files)
	var out []string
	for _, f := range files {
		b, err := os.ReadFile(f)
		if err != nil {
			return nil, err
		}
		base := strings.TrimSuffix(filepath.Base(f), ".kt")
		for _, m := range kotlinTest.FindAllSubmatch(b, -1) {
			out = append(out, base+"."+string(m[1]))
		}
	}
	return out, nil
}

// readGoTests is every Test function of server-go's *_test.go files.
func readGoTests(root string) (map[string]bool, error) {
	out := map[string]bool{}
	err := filepath.WalkDir(root, func(path string, d fs.DirEntry, err error) error {
		if err != nil || d.IsDir() || !strings.HasSuffix(path, "_test.go") {
			return err
		}
		b, err := os.ReadFile(path)
		if err != nil {
			return err
		}
		for _, m := range goTestFunc.FindAllSubmatch(b, -1) {
			out[string(m[1])] = true
		}
		return nil
	})
	return out, err
}

type coverageEntry struct {
	test, note string
	refs       []string
	line       int
}

// readCoverage is coverage.md's table rows.
func readCoverage(path string) ([]coverageEntry, []string) {
	f, err := os.Open(path)
	if err != nil {
		return nil, []string{err.Error()}
	}
	defer f.Close()
	var out []coverageEntry
	var errs []string
	sc := bufio.NewScanner(f)
	n := 0
	inTable := false
	for sc.Scan() {
		n++
		line := sc.Text()
		if strings.HasPrefix(line, "|---") {
			inTable = true
			continue
		}
		if !inTable || !strings.HasPrefix(line, "| `") {
			if inTable && strings.HasPrefix(line, "|") {
				errs = append(errs, "line "+strconv.Itoa(n)+": not a row")
			}
			continue
		}
		m := coverageRow.FindStringSubmatch(line)
		if m == nil {
			errs = append(errs, "line "+strconv.Itoa(n)+": not a row")
			continue
		}
		out = append(out, coverageEntry{test: m[1] + "." + m[2], refs: strings.Fields(m[3]), note: strings.TrimSpace(m[4]), line: n})
	}
	if err := sc.Err(); err != nil {
		errs = append(errs, err.Error())
	}
	return out, errs
}

// checkCoverage is what is wrong with the table: a Kotlin test without its row (or with two), a row for no test, a row out
// of the tests' order, a reference to a scenario or a Go test that is not there, na without a note, na next to a reference.
// pending is the g7: references (scenarios of a later G7 stage).
func checkCoverage(tests []string, rows []coverageEntry, scenarioNames []string, goTests map[string]bool) (errs, pending []string) {
	names := map[string]bool{"receipt-seal-rule": true}
	for _, n := range scenarioNames {
		names[n] = true
		if i := strings.Index(n, "/"); i > 0 {
			names[n[:i]] = true
		}
	}
	want := map[string]int{}
	for i, t := range tests {
		want[t] = i
	}
	seen := map[string]bool{}
	last := -1
	for _, r := range rows {
		at := "line " + strconv.Itoa(r.line) + " " + r.test
		i, ok := want[r.test]
		switch {
		case !ok:
			errs = append(errs, at+": no such Kotlin test")
		case seen[r.test]:
			errs = append(errs, at+": a second row")
		case i < last:
			errs = append(errs, at+": out of the tests' order")
		}
		seen[r.test] = true
		if ok && i > last {
			last = i
		}
		if len(r.refs) == 0 {
			errs = append(errs, at+": nothing named")
		}
		for _, ref := range r.refs {
			if ref == "na" {
				if len(r.refs) > 1 {
					errs = append(errs, at+": na with a reference")
				}
				if r.note == "" {
					errs = append(errs, at+": na without a note")
				}
				continue
			}
			m := coverageRefs.FindStringSubmatch(ref)
			switch {
			case m == nil:
				errs = append(errs, at+": unknown reference "+ref)
			case m[1] == "s" && !names[m[2]]:
				errs = append(errs, at+": no scenario "+m[2])
			case m[1] == "go" && !goTests[m[2]]:
				errs = append(errs, at+": no Go test "+m[2])
			case m[1] == "g7":
				if names[m[2]] {
					errs = append(errs, at+": "+ref+" is a scenario now (s:)")
				}
				pending = append(pending, r.test+" "+ref)
			}
		}
	}
	for _, t := range tests {
		if !seen[t] {
			errs = append(errs, t+": no row")
		}
	}
	return errs, pending
}

// TestCoverageTable: coverage.md has one row per Kotlin @Test, in their order, and every scenario and Go test it names is
// there (runs in the parity job, which has the Kotlin sources).
func TestCoverageTable(t *testing.T) {
	tests, err := readKotlinTests(kotlinTests)
	if err != nil {
		t.Fatal(err)
	}
	if len(tests) < 280 {
		t.Fatalf("%d Kotlin tests under %s: not the server's test sources", len(tests), kotlinTests)
	}
	goTests, err := readGoTests("..")
	if err != nil {
		t.Fatal(err)
	}
	rows, errs := readCoverage("coverage.md")
	names := make([]string, len(scenarios))
	for i, sc := range scenarios {
		names[i] = sc.name
	}
	more, pending := checkCoverage(tests, rows, names, goTests)
	for _, e := range append(errs, more...) {
		t.Error(e)
	}
	t.Logf("%d Kotlin tests, %d rows; %d references to a later G7 stage", len(tests), len(rows), len(pending))
}

// TestCheckCoverage: the checker's refusals, on a small table.
func TestCheckCoverage(t *testing.T) {
	tests := []string{"ATest.one", "ATest.two", "BTest.three"}
	goTests := map[string]bool{"TestReal": true}
	names := []string{"real", "zone-known/EST"}
	row := func(test string, refs ...string) coverageEntry { return coverageEntry{test: test, refs: refs, line: 1} }
	ok := []coverageEntry{row("ATest.one", "s:real", "go:TestReal"), row("ATest.two", "s:zone-known"),
		{test: "BTest.three", refs: []string{"na"}, note: "why", line: 3}}
	if errs, _ := checkCoverage(tests, ok, names, goTests); len(errs) != 0 {
		t.Fatalf("a good table: %v", errs)
	}
	for _, c := range []struct {
		name string
		rows []coverageEntry
		want string
	}{
		{"missing row", ok[:2], "BTest.three: no row"},
		{"second row", append(append([]coverageEntry{}, ok...), row("ATest.one", "s:real")), "a second row"},
		{"order", []coverageEntry{ok[1], ok[0], ok[2]}, "out of the tests' order"},
		{"unknown test", append(append([]coverageEntry{}, ok...), row("CTest.four", "s:real")), "no such Kotlin test"},
		{"no scenario", []coverageEntry{row("ATest.one", "s:gone"), ok[1], ok[2]}, "no scenario gone"},
		{"no go test", []coverageEntry{row("ATest.one", "go:TestGone"), ok[1], ok[2]}, "no Go test TestGone"},
		{"nothing", []coverageEntry{row("ATest.one"), ok[1], ok[2]}, "nothing named"},
		{"na note", []coverageEntry{ok[0], ok[1], row("BTest.three", "na")}, "na without a note"},
		{"na and ref", []coverageEntry{ok[0], ok[1], {test: "BTest.three", refs: []string{"na", "s:real"}, note: "x"}}, "na with a reference"},
		{"bad ref", []coverageEntry{row("ATest.one", "x:real"), ok[1], ok[2]}, "unknown reference x:real"},
		{"pending done", []coverageEntry{row("ATest.one", "g7:real"), ok[1], ok[2]}, "g7:real is a scenario now"},
	} {
		errs, _ := checkCoverage(tests, c.rows, names, goTests)
		if !strings.Contains(strings.Join(errs, "\n"), c.want) {
			t.Errorf("%s: %v, want %q", c.name, errs, c.want)
		}
	}
	if _, pending := checkCoverage(tests, []coverageEntry{row("ATest.one", "g7:later"), ok[1], ok[2]}, names, goTests); len(pending) != 1 {
		t.Errorf("pending: %v", pending)
	}
}
