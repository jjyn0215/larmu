package domain_test

import (
	"encoding/json"
	"fmt"
	"regexp"
	"sort"
	"strconv"
	"time"
)

// obj reads one fixture object strictly: a missing key or a value of the wrong notation (SPEC.md 2.2) is a fixtureError,
// and keys never read (other than name and note) are reported as unknown when the item ends (SPEC.md 7.1-5).
// The readers here are the runner's own, independent of the domain code under test.
type obj struct {
	path string
	m    map[string]any
	used map[string]bool
}

func (it *item) obj(path string, v any) *obj {
	m, ok := v.(map[string]any)
	if !ok {
		panic(fixtureError{fmt.Sprintf("%s is not an object", path)})
	}
	o := &obj{path: path, m: m, used: map[string]bool{}}
	it.objs = append(it.objs, o)
	return o
}

func (o *obj) unused() []string {
	var keys []string
	for k := range o.m {
		if !o.used[k] && k != "name" && k != "note" {
			keys = append(keys, k)
		}
	}
	sort.Strings(keys)
	return keys
}

func (o *obj) has(k string) bool { _, ok := o.m[k]; return ok }

func (o *obj) bad(k, want string) {
	panic(fixtureError{fmt.Sprintf("%s.%s: expected %s, was %v", o.path, k, want, o.m[k])})
}

func (o *obj) req(k string) any {
	v, ok := o.m[k]
	if !ok {
		panic(fixtureError{fmt.Sprintf("%s: missing key %s", o.path, k)})
	}
	o.used[k] = true
	return v
}

// isNull reads a present key and tells whether it is null.
func (o *obj) isNull(k string) bool { return o.req(k) == nil }

func (o *obj) str(k string) string {
	s, ok := o.req(k).(string)
	if !ok {
		o.bad(k, "a string")
	}
	return s
}

// enum reads a string that must be one of the listed values (SPEC.md 7.1-5: an unknown enumerated input fails).
func (o *obj) enum(k string, values ...string) string {
	s := o.str(k)
	for _, v := range values {
		if s == v {
			return s
		}
	}
	o.bad(k, fmt.Sprintf("one of %v", values))
	return ""
}

func (o *obj) strOrNil(k string) *string {
	if o.isNull(k) {
		return nil
	}
	s := o.str(k)
	return &s
}

func (o *obj) boolean(k string) bool {
	b, ok := o.req(k).(bool)
	if !ok {
		o.bad(k, "a boolean")
	}
	return b
}

// optBool is the value of k, or def when the key is absent.
func (o *obj) optBool(k string, def bool) bool {
	if !o.has(k) {
		return def
	}
	return o.boolean(k)
}

var decimalText = regexp.MustCompile(`^(0|[1-9][0-9]*)$`)

// dec reads a 64-bit integer, a decimal string (SPEC.md 2.2).
func (o *obj) dec(k string) int64 {
	s, ok := o.req(k).(string)
	if !ok || !decimalText.MatchString(s) {
		o.bad(k, "a decimal string")
	}
	n, err := strconv.ParseInt(s, 10, 64)
	if err != nil {
		o.bad(k, "a decimal string within 2^63-1")
	}
	return n
}

func (o *obj) decOrNil(k string) *int64 {
	if o.isNull(k) {
		return nil
	}
	n := o.dec(k)
	return &n
}

// i32 reads a 32-bit integer, a JSON integer (SPEC.md 2.2).
func (o *obj) i32(k string) int {
	num, ok := o.req(k).(json.Number)
	if !ok {
		o.bad(k, "a JSON integer")
	}
	n, err := strconv.ParseInt(string(num), 10, 32)
	if err != nil {
		o.bad(k, "a 32-bit JSON integer")
	}
	return int(n)
}

var rfc3339 = regexp.MustCompile(`^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\.[0-9]{1,9})?(Z|[+-]([0-9]{2}):([0-9]{2}))$`)

// instant reads an RFC 3339 instant at full precision (SPEC.md 2.3); the offset is 00:00..23:59 (time.Parse takes more).
func (o *obj) instant(k string) time.Time {
	s, ok := o.req(k).(string)
	m := rfc3339.FindStringSubmatch(s)
	if !ok || m == nil || m[2] != "Z" && (m[3] > "23" || m[4] > "59") {
		o.bad(k, "an RFC 3339 instant")
	}
	t, err := time.Parse(time.RFC3339Nano, s)
	if err != nil {
		o.bad(k, "an RFC 3339 instant")
	}
	return t
}

func (o *obj) instantOrNil(k string) *time.Time {
	if o.isNull(k) {
		return nil
	}
	t := o.instant(k)
	return &t
}

func (o *obj) arr(k string) []any {
	a, ok := o.req(k).([]any)
	if !ok {
		o.bad(k, "an array")
	}
	return a
}

func (o *obj) strs(k string) []string {
	var out []string
	for i, e := range o.arr(k) {
		s, ok := e.(string)
		if !ok {
			panic(fixtureError{fmt.Sprintf("%s.%s[%d]: expected a string", o.path, k, i)})
		}
		out = append(out, s)
	}
	return out
}

// decs reads an array of decimal strings.
func (o *obj) decs(k string) []int64 {
	out := []int64{}
	for i, s := range o.strs(k) {
		if !decimalText.MatchString(s) {
			panic(fixtureError{fmt.Sprintf("%s.%s[%d]: expected a decimal string", o.path, k, i)})
		}
		n, err := strconv.ParseInt(s, 10, 64)
		if err != nil {
			panic(fixtureError{fmt.Sprintf("%s.%s[%d]: beyond 2^63-1", o.path, k, i)})
		}
		out = append(out, n)
	}
	return out
}

// child reads a nested object, tracked by the same item.
func (o *obj) child(it *item, k string) *obj { return it.obj(o.path+"."+k, o.req(k)) }

// children reads an array of objects.
func (o *obj) children(it *item, k string) []*obj {
	var out []*obj
	for i, e := range o.arr(k) {
		out = append(out, it.obj(fmt.Sprintf("%s.%s[%d]", o.path, k, i), e))
	}
	return out
}

// Optional keys (SPEC.md 2.5 기본값): an absent key takes the suite's default. A present key is read as strictly as a required
// one, so null is accepted only where the value is nullable (and then means "no value", not the default).

func (o *obj) optStr(k, def string) string {
	if !o.has(k) {
		return def
	}
	return o.str(k)
}

func (o *obj) optStrOrNil(k string) *string {
	if !o.has(k) {
		return nil
	}
	return o.strOrNil(k)
}

func (o *obj) optEnum(k, def string, values ...string) string {
	if !o.has(k) {
		return def
	}
	return o.enum(k, values...)
}

// enumOrNil reads null or one of values.
func (o *obj) enumOrNil(k string, values ...string) *string {
	if o.isNull(k) {
		return nil
	}
	s := o.enum(k, values...)
	return &s
}

func (o *obj) optDec(k string, def int64) int64 {
	if !o.has(k) {
		return def
	}
	return o.dec(k)
}

// optDecOrNil is def when k is absent and nil when it is null (the epoch keys, SPEC.md 2.5).
func (o *obj) optDecOrNil(k string, def *int64) *int64 {
	if !o.has(k) {
		return def
	}
	return o.decOrNil(k)
}

func (o *obj) optI32(k string, def int) int {
	if !o.has(k) {
		return def
	}
	return o.i32(k)
}

// optI32OrNil is nil when k is absent or null.
func (o *obj) optI32OrNil(k string) *int {
	if !o.has(k) || o.isNull(k) {
		return nil
	}
	n := o.i32(k)
	return &n
}

// optInstantOrNil is nil when k is absent or null.
func (o *obj) optInstantOrNil(k string) *time.Time {
	if !o.has(k) {
		return nil
	}
	return o.instantOrNil(k)
}

// optChild is the nested object k, or nil when the key is absent.
func (o *obj) optChild(it *item, k string) *obj {
	if !o.has(k) {
		return nil
	}
	return o.child(it, k)
}

// instantsByKey reads an object whose values are instants ({actor: instant}).
func (o *obj) instantsByKey(it *item, k string) map[string]time.Time {
	c := o.child(it, k)
	out := map[string]time.Time{}
	for key := range c.m {
		out[key] = c.instant(key)
	}
	return out
}

// specInstant writes an instant in the SPEC.md 2.3 expected form, the runner's own: UTC, seconds, then .SSS when the
// fraction is whole milliseconds and .SSSSSSSSS otherwise.
func specInstant(t time.Time) string {
	t = t.UTC()
	base := t.Format("2006-01-02T15:04:05")
	switch ns := t.Nanosecond(); {
	case ns == 0:
		return base + "Z"
	case ns%1_000_000 == 0:
		return fmt.Sprintf("%s.%03dZ", base, ns/1_000_000)
	default:
		return fmt.Sprintf("%s.%09dZ", base, ns)
	}
}

func specInstantOrNull(t *time.Time) string {
	if t == nil {
		return "null"
	}
	return specInstant(*t)
}

func textOrNull(s *string) string {
	if s == nil {
		return "null"
	}
	return *s
}
