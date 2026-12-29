package domain

// JSON for the wire (SPEC.md 6.3): written in a fixed field order without spaces, null fields left out; read strictly.

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"regexp"
	"strconv"
	"time"
)

// jsonString is s as a JSON string: `"`, `\` and control characters escaped (newline as \n), non-ASCII as UTF-8. Characters
// SPEC.md 6.3 leaves open (other control characters, U+2028, U+2029) follow encoding/json; HTML characters are not escaped.
func jsonString(s string) []byte {
	var b bytes.Buffer
	enc := json.NewEncoder(&b)
	enc.SetEscapeHTML(false)
	_ = enc.Encode(s) // a string always encodes
	return bytes.TrimSuffix(b.Bytes(), []byte("\n"))
}

// WireString is jsonString for writers outside the package (the revocation journal's lines).
func WireString(s string) []byte { return jsonString(s) }

// wireObject writes one JSON object field by field.
type wireObject struct {
	b     *bytes.Buffer
	empty bool
}

func newWireObject(b *bytes.Buffer) *wireObject {
	b.WriteByte('{')
	return &wireObject{b: b, empty: true}
}

func (o *wireObject) key(k string) {
	if !o.empty {
		o.b.WriteByte(',')
	}
	o.empty = false
	o.b.Write(jsonString(k))
	o.b.WriteByte(':')
}

func (o *wireObject) str(k, v string) { o.key(k); o.b.Write(jsonString(v)) }

func (o *wireObject) strOpt(k string, v *string) {
	if v != nil {
		o.str(k, *v)
	}
}

func (o *wireObject) dec(k string, v int64) { o.str(k, strconv.FormatInt(v, 10)) }

func (o *wireObject) decOpt(k string, v *int64) {
	if v != nil {
		o.dec(k, *v)
	}
}

func (o *wireObject) int(k string, v int) { o.key(k); o.b.WriteString(strconv.Itoa(v)) }

func (o *wireObject) intOpt(k string, v *int) {
	if v != nil {
		o.int(k, *v)
	}
}

func (o *wireObject) boolean(k string, v bool) { o.key(k); o.b.WriteString(strconv.FormatBool(v)) }

func (o *wireObject) instant(k string, v time.Time) { o.str(k, FormatInstant(v)) }

func (o *wireObject) instantOpt(k string, v *time.Time) {
	if v != nil {
		o.instant(k, *v)
	}
}

func (o *wireObject) strs(k string, v []string) {
	o.key(k)
	o.b.WriteByte('[')
	for i, s := range v {
		if i > 0 {
			o.b.WriteByte(',')
		}
		o.b.Write(jsonString(s))
	}
	o.b.WriteByte(']')
}

func (o *wireObject) object(k string, write func(*wireObject)) {
	o.key(k)
	write(newWireObject(o.b))
}

func (o *wireObject) objects(k string, n int, write func(i int, w *wireObject)) {
	o.key(k)
	o.b.WriteByte('[')
	for i := 0; i < n; i++ {
		if i > 0 {
			o.b.WriteByte(',')
		}
		write(i, newWireObject(o.b))
	}
	o.b.WriteByte(']')
}

func (o *wireObject) end() { o.b.WriteByte('}') }

// wireReader reads JSON objects strictly and keeps the first problem: a duplicate or unknown key, a missing required field,
// a value of the wrong kind (a 64-bit integer must be a canonical decimal string, a 32-bit one a JSON integer), or anything
// after the value. An optional field may be absent or null.
type wireReader struct{ err error }

func (r *wireReader) fail(path, format string, args ...any) {
	if r.err == nil {
		r.err = invalidf("%s: %s", path, fmt.Sprintf(format, args...))
	}
}

type wireFields struct {
	r      *wireReader
	path   string
	fields map[string]json.RawMessage
	used   map[string]bool
}

// object reads raw as one JSON object (nothing before or after it).
func (r *wireReader) object(path string, raw []byte) *wireFields {
	o := &wireFields{r: r, path: path, fields: map[string]json.RawMessage{}, used: map[string]bool{}}
	if r.err != nil {
		return o
	}
	dec := json.NewDecoder(bytes.NewReader(raw))
	if tok, err := dec.Token(); err != nil || tok != json.Delim('{') {
		r.fail(path, "not a JSON object")
		return o
	}
	for dec.More() {
		tok, err := dec.Token()
		k, ok := tok.(string)
		if err != nil || !ok {
			r.fail(path, "not a JSON object")
			return o
		}
		var v json.RawMessage
		if err := dec.Decode(&v); err != nil {
			r.fail(path+"."+k, "not JSON: %v", err)
			return o
		}
		if _, dup := o.fields[k]; dup {
			r.fail(path, "key %s appears twice", k)
			return o
		}
		o.fields[k] = v
	}
	if tok, err := dec.Token(); err != nil || tok != json.Delim('}') {
		r.fail(path, "not a JSON object")
		return o
	}
	if _, err := dec.Token(); !errors.Is(err, io.EOF) {
		r.fail(path, "data after the object")
	}
	return o
}

// done reports the first key no reader took.
func (o *wireFields) done() {
	for k := range o.fields {
		if !o.used[k] {
			o.r.fail(o.path, "unknown field %s", k)
			return
		}
	}
}

// raw is field k; ok is false when it is absent or null (a missing required field is reported).
func (o *wireFields) raw(k string, required bool) (json.RawMessage, bool) {
	v, present := o.fields[k]
	o.used[k] = true
	if !present || string(v) == "null" {
		if required {
			o.r.fail(o.path, "missing field %s", k)
		}
		return nil, false
	}
	return v, true
}

func (o *wireFields) strField(k string, required bool) (string, bool) {
	v, ok := o.raw(k, required)
	if !ok {
		return "", false
	}
	var s string
	if len(v) == 0 || v[0] != '"' || json.Unmarshal(v, &s) != nil {
		o.r.fail(o.path+"."+k, "not a string")
		return "", false
	}
	return s, true
}

func (o *wireFields) str(k string) string { s, _ := o.strField(k, true); return s }

func (o *wireFields) strOpt(k string) *string {
	if s, ok := o.strField(k, false); ok {
		return &s
	}
	return nil
}

func (o *wireFields) dec(k string) int64 {
	s, ok := o.strField(k, true)
	if !ok {
		return 0
	}
	n, err := ParseDecimal(s)
	if err != nil {
		o.r.fail(o.path+"."+k, "%v", err)
	}
	return n
}

func (o *wireFields) decOpt(k string) *int64 {
	s, ok := o.strField(k, false)
	if !ok {
		return nil
	}
	n, err := ParseDecimal(s)
	if err != nil {
		o.r.fail(o.path+"."+k, "%v", err)
	}
	return &n
}

var jsonInteger = regexp.MustCompile(`^-?(0|[1-9][0-9]*)$`)

func (o *wireFields) intField(k string, required bool) (int, bool) {
	v, ok := o.raw(k, required)
	if !ok {
		return 0, false
	}
	n, err := strconv.ParseInt(string(v), 10, 32)
	if !jsonInteger.Match(v) || err != nil {
		o.r.fail(o.path+"."+k, "not a 32-bit JSON integer")
		return 0, false
	}
	return int(n), true
}

func (o *wireFields) int(k string) int { n, _ := o.intField(k, true); return n }

func (o *wireFields) intOpt(k string) *int {
	if n, ok := o.intField(k, false); ok {
		return &n
	}
	return nil
}

func (o *wireFields) boolean(k string) bool {
	v, ok := o.raw(k, true)
	switch {
	case !ok:
		return false
	case string(v) == "true":
		return true
	case string(v) != "false":
		o.r.fail(o.path+"."+k, "not a boolean")
	}
	return false
}

func (o *wireFields) instant(k string) time.Time {
	s, ok := o.strField(k, true)
	if !ok {
		return time.Time{}
	}
	t, err := ParseInstant(s)
	if err != nil {
		o.r.fail(o.path+"."+k, "%v", err)
	}
	return t
}

func (o *wireFields) instantOpt(k string) *time.Time {
	s, ok := o.strField(k, false)
	if !ok {
		return nil
	}
	t, err := ParseInstant(s)
	if err != nil {
		o.r.fail(o.path+"."+k, "%v", err)
	}
	return &t
}

func (o *wireFields) array(k string) []json.RawMessage {
	v, ok := o.raw(k, true)
	if !ok {
		return nil
	}
	var items []json.RawMessage
	if v[0] != '[' || json.Unmarshal(v, &items) != nil {
		o.r.fail(o.path+"."+k, "not an array")
		return nil
	}
	return items
}

func (o *wireFields) strs(k string) []string {
	out := []string{}
	for i, v := range o.array(k) {
		var s string
		if len(v) == 0 || v[0] != '"' || json.Unmarshal(v, &s) != nil {
			o.r.fail(fmt.Sprintf("%s.%s[%d]", o.path, k, i), "not a string")
			return out
		}
		out = append(out, s)
	}
	return out
}

func (o *wireFields) object(k string, required bool) (*wireFields, bool) {
	v, ok := o.raw(k, required)
	if !ok {
		return nil, false
	}
	return o.r.object(o.path+"."+k, v), true
}

func (o *wireFields) objects(k string) []*wireFields {
	var out []*wireFields
	for i, v := range o.array(k) {
		out = append(out, o.r.object(fmt.Sprintf("%s.%s[%d]", o.path, k, i), v))
	}
	return out
}

// DecimalJSON is n as a wire 64-bit integer, a JSON decimal string (SPEC.md 2.2).
func DecimalJSON(n int64) []byte { return jsonString(strconv.FormatInt(n, 10)) }

// ParseDecimalJSON reads a wire 64-bit integer: a JSON string holding a canonical decimal within 2^63-1.
func ParseDecimalJSON(raw []byte) (int64, error) {
	var s string
	if len(raw) == 0 || raw[0] != '"' || json.Unmarshal(raw, &s) != nil {
		return 0, invalidf("%s is not a JSON string", raw)
	}
	return ParseDecimal(s)
}
