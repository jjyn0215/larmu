package domain_test

// The Go server's shared/fixtures runner (shared/fixtures/SPEC.md 7, docs/server-go-plan.md 3.1). It reads every top-level
// fixture file as it is, checks the suite list against fixture-manifest.json, judges each applied section with the domain
// package and counts what it judged (SPEC.md 7.1). All failures are collected and reported together as
// "suite/case: what 기대 <x> 실제 <y>".

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"reflect"
	"slices"
	"sort"
	"strings"
	"testing"
	"time"

	"larmu.app/server/internal/domain"
)

// fixturesDir is shared/fixtures in this repository (LARMU_FIXTURES overrides it).
func fixturesDir(t *testing.T) string {
	dir := os.Getenv("LARMU_FIXTURES")
	if dir == "" {
		dir = filepath.Join("..", "..", "..", "shared", "fixtures")
	}
	if _, err := os.Stat(filepath.Join(dir, "SPEC.md")); err != nil {
		t.Fatalf("shared/fixtures not found at %s (set LARMU_FIXTURES): %v", dir, err)
	}
	return dir
}

// suiteRule is a manifest entry (SPEC.md 7.2): the whole suite, none of it, or a split by section.
type suiteRule struct {
	all     bool
	skipAll string
	apply   []string
	skip    map[string]string
}

func readManifest(t *testing.T) (string, map[string]suiteRule) {
	raw, err := os.ReadFile("fixture-manifest.json")
	if err != nil {
		t.Fatalf("manifest: %v", err)
	}
	var m struct {
		Runner      string                     `json:"runner"`
		Description string                     `json:"description"`
		Suites      map[string]json.RawMessage `json:"suites"`
	}
	dec := json.NewDecoder(bytes.NewReader(raw))
	dec.DisallowUnknownFields()
	if err := dec.Decode(&m); err != nil {
		t.Fatalf("manifest: %v", err)
	}
	rules := map[string]suiteRule{}
	for name, v := range m.Suites {
		var r suiteRule
		var s string
		var split struct {
			Apply json.RawMessage `json:"apply"`
			Skip  json.RawMessage `json:"skip"`
		}
		switch {
		case json.Unmarshal(v, &s) == nil && s == "apply":
			r.all = true
		case json.Unmarshal(v, &split) == nil && split.Apply == nil && json.Unmarshal(split.Skip, &s) == nil && s != "":
			r.skipAll = s
		case json.Unmarshal(v, &split) == nil && json.Unmarshal(split.Apply, &r.apply) == nil &&
			json.Unmarshal(split.Skip, &r.skip) == nil && len(r.apply) > 0 && len(r.skip) > 0:
		default:
			t.Fatalf("manifest: suite %s: %s is not \"apply\", {\"skip\": reason} or {\"apply\": [...], \"skip\": {...}}", name, v)
		}
		rules[name] = r
	}
	return m.Runner, rules
}

// tzdb older than 2025b (which added America/Coyhaique) lacks rules the fixtures assume (SPEC.md 8 tzdata 버전).
func requireTzdb2025b(t *testing.T) {
	if _, err := time.LoadLocation("America/Coyhaique"); err != nil {
		t.Fatalf("the tzdb in use is older than 2025b (no America/Coyhaique): %v", err)
	}
	src := "system"
	if z := os.Getenv("ZONEINFO"); z != "" {
		src = "ZONEINFO=" + z
	}
	if b, err := os.ReadFile("/usr/share/zoneinfo/tzdata.zi"); err == nil && os.Getenv("ZONEINFO") == "" {
		if line, _, _ := strings.Cut(string(b), "\n"); strings.HasPrefix(line, "# version ") {
			src += " " + strings.TrimPrefix(line, "# version ")
		}
	}
	t.Logf("tzdb: %s", src)
}

func TestFixtureConformance(t *testing.T) {
	requireTzdb2025b(t)
	dir := fixturesDir(t)
	runner, rules := readManifest(t)
	paths, err := filepath.Glob(filepath.Join(dir, "*.json"))
	if err != nil {
		t.Fatal(err)
	}
	var onDisk []string
	for _, p := range paths {
		onDisk = append(onDisk, strings.TrimSuffix(filepath.Base(p), ".json"))
	}
	sort.Strings(onDisk)
	var listed []string
	for name := range rules {
		listed = append(listed, name)
	}
	sort.Strings(listed)
	if !slices.Equal(onDisk, listed) {
		t.Fatalf("fixture suites %v and the manifest's %v differ", onDisk, listed)
	}

	rep := &report{}
	for _, name := range onDisk {
		rule := rules[name]
		if rule.skipAll != "" {
			t.Logf("%-15s skip: %s", name, rule.skipAll)
			continue
		}
		judge, ok := suiteJudges[name]
		if !ok {
			rep.fail(name, "the manifest applies it and this runner has no judge for it")
			continue
		}
		counts := runSuite(t, rep, dir, name, rule, judge)
		t.Logf("%-15s %s", name, counts)
	}
	if len(rep.failures) > 0 {
		t.Errorf("%s: %d fixture failure(s):\n%s", runner, len(rep.failures), strings.Join(rep.failures, "\n"))
	}
}

// suiteJudge judges one suite: params (counted in no section, SPEC.md 7.1-3) and a judge per section.
type suiteJudge struct {
	params   func(s *suite, it *item)
	sections map[string]func(s *suite, sec *section, value any)
}

var suiteJudges = map[string]suiteJudge{}

// suite is one fixture file being judged.
type suite struct {
	name string
	dir  string
	root *obj
}

func runSuite(t *testing.T, rep *report, dir, name string, rule suiteRule, judge suiteJudge) string {
	raw, err := os.ReadFile(filepath.Join(dir, name+".json"))
	if err != nil {
		rep.fail(name, err.Error())
		return "unreadable"
	}
	dec := json.NewDecoder(bytes.NewReader(raw))
	dec.UseNumber()
	var v any
	if err := dec.Decode(&v); err != nil {
		rep.fail(name, "not JSON: "+err.Error())
		return "unreadable"
	}
	m, ok := v.(map[string]any)
	if !ok {
		rep.fail(name, "not a JSON object")
		return "unreadable"
	}
	s := &suite{name: name, dir: dir}
	var sectionNames []string
	for k, val := range m {
		switch val.(type) {
		case []any, map[string]any:
			sectionNames = append(sectionNames, k)
		}
	}
	sort.Strings(sectionNames)
	applies := func(sec string) (bool, string) {
		if rule.all || slices.Contains(rule.apply, sec) {
			return true, ""
		}
		if reason, ok := rule.skip[sec]; ok {
			return false, reason
		}
		return false, ""
	}
	for _, sec := range rule.apply {
		if !slices.Contains(sectionNames, sec) {
			rep.fail(name, fmt.Sprintf("the manifest applies section %s and the fixture has none", sec))
		}
	}
	for sec := range rule.skip {
		if !slices.Contains(sectionNames, sec) {
			rep.fail(name, fmt.Sprintf("the manifest skips section %s and the fixture has none", sec))
		}
	}
	for sec := range judge.sections {
		if !slices.Contains(sectionNames, sec) {
			rep.fail(name, fmt.Sprintf("section %s this runner judges is missing from the fixture", sec))
		}
	}

	// Params: everything that is not a section, judged by the suite's params function (description is prose).
	params := map[string]any{}
	for k, val := range m {
		if !slices.Contains(sectionNames, k) && k != "description" {
			params[k] = val
		}
	}
	s.root = &obj{path: name, m: params, used: map[string]bool{}}
	if judge.params != nil {
		it := &item{path: name, rep: rep}
		it.run(func() { judge.params(s, it) })
	}

	var parts []string
	for _, secName := range sectionNames {
		ok, reason := applies(secName)
		if !ok {
			if reason == "" {
				rep.fail(name, fmt.Sprintf("the manifest does not mention section %s", secName))
			}
			parts = append(parts, secName+":skip")
			continue
		}
		fn, known := judge.sections[secName]
		if !known {
			rep.fail(name, fmt.Sprintf("section %s is applied and this runner does not know it", secName))
			continue
		}
		sec := &section{suite: s, name: secName, rep: rep}
		val := m[secName]
		if arr, isArr := val.([]any); isArr {
			sec.expect = len(arr)
		} else {
			sec.expect = -1
		}
		fn(s, sec, val)
		parts = append(parts, sec.verify())
	}
	for _, k := range s.root.unused() {
		rep.fail(name, fmt.Sprintf("parameter %s is not read by this runner", k))
	}
	return strings.Join(parts, " ")
}

// section counts the items judged in one section (SPEC.md 7.1-3).
type section struct {
	suite   *suite
	name    string
	rep     *report
	expect  int // array length, -1 for an object section
	created int
	judged  int
	topObj  *obj // an object section's own keys, read by its items
}

// top is an object section as an obj; its keys not read by any item are reported when the section ends.
func (sec *section) top(value any) *obj {
	if sec.topObj == nil {
		m, ok := value.(map[string]any)
		if !ok {
			sec.rep.fail(sec.suite.name+"/"+sec.name, "not an object")
			m = map[string]any{}
		}
		sec.topObj = &obj{path: sec.suite.name + "/" + sec.name, m: m, used: map[string]bool{}}
	}
	return sec.topObj
}

// items judges the elements of the list key of an object section (prune cases, edits steps) as object items.
func (sec *section) items(value any, key string, fn func(it *item, top, o *obj)) {
	top := sec.top(value)
	list, ok := top.m[key].([]any)
	top.used[key] = true
	if !ok {
		sec.created++
		sec.rep.fail(top.path, key+" is not an array")
		return
	}
	for i, e := range list {
		label := fmt.Sprintf("%s/%s[%d]", sec.name, key, i)
		sec.item(label, func(it *item) { fn(it, top, it.obj(label, e)) })
	}
}

func (sec *section) verify() string {
	path := sec.suite.name + "/" + sec.name
	if sec.topObj != nil {
		for _, k := range sec.topObj.unused() {
			sec.rep.fail(path, "unknown key "+k)
		}
	}
	switch {
	case sec.expect >= 0 && (sec.judged != sec.expect || sec.created != sec.expect):
		sec.rep.fail(path, fmt.Sprintf("judged %d of %d items (%d visited)", sec.judged, sec.expect, sec.created))
	case sec.expect < 0 && (sec.judged == 0 || sec.judged != sec.created):
		sec.rep.fail(path, fmt.Sprintf("judged %d of %d items", sec.judged, sec.created))
	}
	return fmt.Sprintf("%s:%d", sec.name, sec.judged)
}

// item judges one item of the section; label names it in failures.
func (sec *section) item(label string, fn func(it *item)) {
	sec.created++
	it := &item{path: sec.suite.name + "/" + label, rep: sec.rep}
	if it.run(func() { fn(it) }) {
		sec.judged++
	}
}

// each judges every element of an array section as an object item named by its name (or note, or index).
func (sec *section) each(value any, fn func(it *item, o *obj)) {
	arr, ok := value.([]any)
	if !ok {
		sec.created++
		sec.rep.fail(sec.suite.name+"/"+sec.name, "not an array")
		return
	}
	for i, e := range arr {
		label := fmt.Sprintf("%s[%d]", sec.name, i)
		if m, ok := e.(map[string]any); ok {
			if n, ok := m["name"].(string); ok {
				label = sec.name + "/" + n
			}
		}
		sec.item(label, func(it *item) { fn(it, it.obj(label, e)) })
	}
}

// report collects failures.
type report struct{ failures []string }

func (r *report) fail(path, msg string) { r.failures = append(r.failures, path+": "+msg) }

// item is one judged unit: it counts only if it made a judgment and ended normally (SPEC.md 7.1-3; an item that panicked is
// already a failure and also leaves its section's count short).
type item struct {
	path   string
	rep    *report
	checks int
	objs   []*obj
}

// fixtureError is a fixture value this runner cannot read: the fixture's error, never a judgment.
type fixtureError struct{ msg string }

func (it *item) run(fn func()) (judged bool) {
	defer func() {
		if r := recover(); r != nil {
			if fe, ok := r.(fixtureError); ok {
				it.rep.fail(it.path, "fixture: "+fe.msg)
			} else {
				it.rep.fail(it.path, fmt.Sprintf("panic: %v", r))
			}
			judged = false
			return
		}
		for _, o := range it.objs {
			for _, k := range o.unused() {
				it.rep.fail(it.path, fmt.Sprintf("unknown key %s in %s", k, o.path))
			}
		}
		judged = it.checks > 0
	}()
	fn()
	return
}

func (it *item) eq(what string, want, got any) {
	it.checks++
	if !reflect.DeepEqual(want, got) {
		it.rep.fail(it.path, fmt.Sprintf("%s 기대 <%v> 실제 <%v>", what, show(want), show(got)))
	}
}

func (it *item) truth(what string, ok bool) {
	it.checks++
	if !ok {
		it.rep.fail(it.path, what)
	}
}

func (it *item) failf(format string, args ...any) {
	it.checks++
	it.rep.fail(it.path, fmt.Sprintf(format, args...))
}

// refusesInput: the operation must be refused as bad input, an error wrapping domain.ErrInvalidInput (SPEC.md 2.5). Success,
// any other error or a panic fails.
func (it *item) refusesInput(what string, fn func() error) {
	it.checks++
	var err error
	func() {
		defer func() {
			if r := recover(); r != nil {
				err = fmt.Errorf("panic: %v", r)
			}
		}()
		err = fn()
	}()
	switch {
	case err == nil:
		it.rep.fail(it.path, fmt.Sprintf("%s 기대 <입력 거부> 실제 <성공>", what))
	case !errors.Is(err, domain.ErrInvalidInput):
		it.rep.fail(it.path, fmt.Sprintf("%s 기대 <입력 거부> 실제 <%v>", what, err))
	}
}

// show renders values in failures: pointers by what they point to, instants in SPEC.md 2.3 form.
func show(v any) any {
	switch x := v.(type) {
	case nil:
		return "null"
	case *string:
		if x == nil {
			return "null"
		}
		return *x
	case *int64:
		if x == nil {
			return "null"
		}
		return *x
	case time.Time:
		return domain.FormatInstant(x)
	case *time.Time:
		if x == nil {
			return "null"
		}
		return domain.FormatInstant(*x)
	}
	return v
}
