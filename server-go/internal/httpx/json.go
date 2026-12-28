package httpx

import (
	"bytes"
	"encoding"
	"encoding/json"
	"errors"
	"reflect"
	"strings"
	"sync"
	"unicode/utf8"
)

// ErrInvalidRequest marks a request body the strict decoder refused; the router answers 400 INVALID_REQUEST
// (Http.kt: SerializationException, BadRequestException and IllegalArgumentException).
var ErrInvalidRequest = errors.New("invalid request")

// decodeError says where a body broke the rules. Its text names schema paths only, never the input's values or keys,
// and is not sent to the client.
type decodeError struct{ path, reason string }

func (e *decodeError) Error() string        { return "invalid request at " + e.path + ": " + e.reason }
func (e *decodeError) Is(target error) bool { return target == ErrInvalidRequest }

func invalidAt(path, reason string) error { return &decodeError{path, reason} }

// DecodeStrict decodes exactly one JSON value into v (a non-nil pointer) with the rules of the Kotlin server's
// ProtocolJson.strict (shared/.../protocol/Serializers.kt: kotlinx, ignoreUnknownKeys=false, explicitNulls=false,
// coerceInputValues=false), checked against the Kotlin server on 2026-12-21:
//
//   - member names match exactly (encoding/json alone would also take "IdToken" for "idToken"); an unknown name is refused;
//   - a member without a default must be present, and null is refused unless the member is nullable;
//   - list elements and map values are non-null unless their type is a pointer;
//   - nothing but whitespace may follow the value;
//   - a repeated name is taken and the last occurrence kept whole, but every occurrence must be a valid value of the
//     member's type: kotlinx decodes the member again each time and replaces it, so an earlier occurrence runs its
//     serializer too (an unknown enum name, a bad time, an Int out of range or a broken nested object is refused even when
//     a valid one follows). Here each occurrence's shape is checked first, then the body is decoded once as written, which
//     calls every occurrence's Unmarshaler and range check (into a value thrown away: encoding/json would merge a repeated
//     object, map or list element into the earlier one), and then decoded for v from a copy that keeps only the last
//     occurrence of each name.
//
// The Go field declares the Kotlin member:
//
//	Name string    `json:"name"`                        // val name: String          (required, non-null)
//	Note *string   `json:"note,omitempty"`              // val note: String? = null  (optional, nullable)
//	Mode string    `json:"mode" strict:"optional"`      // val mode: Mode = H23      (optional, non-null; see below)
//	Seen *string   `json:"seen" strict:"required"`      // val seen: String?         (required, nullable)
//
// A member with a default keeps the value already in v when it is absent, so a type with defaults implements
// json.Unmarshaler by filling them into an alias value and calling DecodeStrict on it; DecodeStrict leaves the inside of
// any json.Unmarshaler to that method, which it calls for every occurrence of a repeated member (see above). Kotlin Int is int32 here (its range is part of the rule), Long is int64, and a
// Long with DecimalLongSerializer is DecimalLong (checked here with its path); `json:",string"` is refused (a panic: a
// programming error), since encoding/json reads it loosely.
//
// Known differences, all where Go refuses input the Kotlin server took (no client sends it): numbers or booleans in quotes
// ("1", "true"), integers written with an exponent (1e0) or leading zeros (01), and raw control characters inside strings.
func DecodeStrict(data []byte, v any) error {
	rv := reflect.ValueOf(v)
	if rv.Kind() != reflect.Pointer || rv.IsNil() {
		panic("httpx.DecodeStrict needs a non-nil pointer")
	}
	if !json.Valid(data) {
		return invalidAt("$", "not one JSON value")
	}
	dec := json.NewDecoder(bytes.NewReader(data))
	dec.UseNumber()
	tok, err := dec.Token()
	if err != nil {
		return invalidAt("$", "not one JSON value")
	}
	if err := checkValue(dec, tok, rv.Type().Elem(), "$"); err != nil {
		return err
	}
	// Every occurrence of a repeated member, decoded as kotlinx decodes it (the result is thrown away).
	if err := decodeInto(data, reflect.New(rv.Type().Elem()).Interface()); err != nil {
		return err
	}
	last, err := lastWins(data)
	if err != nil {
		return invalidAt("$", "not one JSON value")
	}
	return decodeInto(last, v)
}

// decodeInto decodes data into v with encoding/json (the shape is checked already), so Unmarshalers and number ranges run.
func decodeInto(data []byte, v any) error {
	dec := json.NewDecoder(bytes.NewReader(data))
	dec.DisallowUnknownFields()
	if err := dec.Decode(v); err != nil {
		var de *decodeError
		if errors.As(err, &de) {
			return de
		}
		return invalidAt("$", "a value does not fit its type")
	}
	return nil
}

var (
	jsonUnmarshaler = reflect.TypeFor[json.Unmarshaler]()
	textUnmarshaler = reflect.TypeFor[encoding.TextUnmarshaler]()
	decimalLongType = reflect.TypeFor[DecimalLong]()
)

func implements(t, iface reflect.Type) bool {
	return t.Implements(iface) || reflect.PointerTo(t).Implements(iface)
}

func nullableType(t reflect.Type) bool {
	return t.Kind() == reflect.Pointer || t.Kind() == reflect.Interface
}

// checkValue checks the value starting at tok (already read) against t and consumes it.
func checkValue(dec *json.Decoder, tok json.Token, t reflect.Type, path string) error {
	if tok == nil {
		if nullableType(t) {
			return nil
		}
		return invalidAt(path, "null for a non-null value")
	}
	if t.Kind() == reflect.Pointer {
		// *T: null was handled above; the value itself is checked as a T (a pointer-receiver Unmarshaler is found there too).
		return checkValue(dec, tok, t.Elem(), path)
	}
	if t == decimalLongType {
		s, ok := tok.(string)
		if !ok {
			return invalidAt(path, "expected a decimal string")
		}
		if _, err := ParseDecimalLong(s); err != nil {
			return invalidAt(path, err.Error())
		}
		return nil
	}
	if implements(t, jsonUnmarshaler) || t.Kind() == reflect.Interface {
		return skipValue(dec, tok)
	}
	if implements(t, textUnmarshaler) {
		if _, ok := tok.(string); !ok {
			return invalidAt(path, "expected a string")
		}
		return nil
	}
	switch t.Kind() {
	case reflect.Struct:
		return checkObject(dec, tok, t, path)
	case reflect.Slice, reflect.Array:
		if d, ok := tok.(json.Delim); !ok || d != '[' {
			return invalidAt(path, "expected a list")
		}
		for dec.More() {
			et, err := dec.Token()
			if err != nil {
				return invalidAt(path, "broken list")
			}
			if err := checkValue(dec, et, t.Elem(), path+"[]"); err != nil {
				return err
			}
		}
		_, err := dec.Token()
		return wrapSyntax(err, path)
	case reflect.Map:
		if d, ok := tok.(json.Delim); !ok || d != '{' {
			return invalidAt(path, "expected an object")
		}
		for dec.More() {
			if _, err := dec.Token(); err != nil {
				return invalidAt(path, "broken object")
			}
			vt, err := dec.Token()
			if err != nil {
				return invalidAt(path, "broken object")
			}
			if err := checkValue(dec, vt, t.Elem(), path+"{}"); err != nil {
				return err
			}
		}
		_, err := dec.Token()
		return wrapSyntax(err, path)
	case reflect.String:
		if _, ok := tok.(string); !ok {
			return invalidAt(path, "expected a string")
		}
	case reflect.Bool:
		if _, ok := tok.(bool); !ok {
			return invalidAt(path, "expected a boolean")
		}
	case reflect.Int, reflect.Int8, reflect.Int16, reflect.Int32, reflect.Int64,
		reflect.Uint, reflect.Uint8, reflect.Uint16, reflect.Uint32, reflect.Uint64, reflect.Float32, reflect.Float64:
		if _, ok := tok.(json.Number); !ok {
			return invalidAt(path, "expected a number")
		}
	default:
		return invalidAt(path, "unsupported type "+t.Kind().String())
	}
	return nil
}

func checkObject(dec *json.Decoder, tok json.Token, t reflect.Type, path string) error {
	if d, ok := tok.(json.Delim); !ok || d != '{' {
		return invalidAt(path, "expected an object")
	}
	fields := fieldsOf(t)
	seen := make(map[string]bool, len(fields))
	for dec.More() {
		kt, err := dec.Token()
		if err != nil {
			return invalidAt(path, "broken object")
		}
		name, _ := kt.(string)
		f, ok := fields[name]
		if !ok {
			return invalidAt(path, "unknown member")
		}
		vt, err := dec.Token()
		if err != nil {
			return invalidAt(path, "broken object")
		}
		member := path + "." + name
		switch {
		case vt == nil && !f.nullable:
			return invalidAt(member, "null for a non-null member")
		case vt == nil:
		default:
			if err := checkValue(dec, vt, f.typ, member); err != nil {
				return err
			}
		}
		seen[name] = true
	}
	if _, err := dec.Token(); err != nil {
		return invalidAt(path, "broken object")
	}
	for name, f := range fields {
		if f.required && !seen[name] {
			return invalidAt(path+"."+name, "missing member")
		}
	}
	return nil
}

func wrapSyntax(err error, path string) error {
	if err != nil {
		return invalidAt(path, "broken JSON")
	}
	return nil
}

// lastWins writes one valid JSON value again with every object keeping only the last occurrence of each member name, in
// the place it occurred last. Strings and numbers keep their meaning (a string is escaped again, a number keeps its text).
func lastWins(data []byte) ([]byte, error) {
	dec := json.NewDecoder(bytes.NewReader(data))
	dec.UseNumber()
	tok, err := dec.Token()
	if err != nil {
		return nil, err
	}
	var out bytes.Buffer
	if err := rewrite(dec, tok, &out); err != nil {
		return nil, err
	}
	return out.Bytes(), nil
}

func rewrite(dec *json.Decoder, tok json.Token, out *bytes.Buffer) error {
	switch t := tok.(type) {
	case json.Delim:
		if t == '[' {
			out.WriteByte('[')
			for i := 0; dec.More(); i++ {
				if i > 0 {
					out.WriteByte(',')
				}
				et, err := dec.Token()
				if err != nil {
					return err
				}
				if err := rewrite(dec, et, out); err != nil {
					return err
				}
			}
			out.WriteByte(']')
			_, err := dec.Token()
			return err
		}
		type member struct {
			name  string
			value []byte
		}
		var members []member
		last := map[string]int{}
		for dec.More() {
			kt, err := dec.Token()
			if err != nil {
				return err
			}
			name, _ := kt.(string)
			vt, err := dec.Token()
			if err != nil {
				return err
			}
			var v bytes.Buffer
			if err := rewrite(dec, vt, &v); err != nil {
				return err
			}
			last[name] = len(members)
			members = append(members, member{name, v.Bytes()})
		}
		out.WriteByte('{')
		written := 0
		for i, m := range members {
			if last[m.name] != i {
				continue
			}
			if written > 0 {
				out.WriteByte(',')
			}
			written++
			if err := writeJSONString(out, m.name); err != nil {
				return err
			}
			out.WriteByte(':')
			out.Write(m.value)
		}
		out.WriteByte('}')
		_, err := dec.Token()
		return err
	case string:
		return writeJSONString(out, t)
	case json.Number:
		out.WriteString(t.String())
	case bool:
		if t {
			out.WriteString("true")
		} else {
			out.WriteString("false")
		}
	case nil:
		out.WriteString("null")
	}
	return nil
}

func writeJSONString(out *bytes.Buffer, s string) error {
	b, err := json.Marshal(s)
	out.Write(b)
	return err
}

// skipValue consumes the rest of a value whose first token was tok.
func skipValue(dec *json.Decoder, tok json.Token) error {
	d, ok := tok.(json.Delim)
	if !ok || d == '}' || d == ']' {
		return nil
	}
	for depth := 1; depth > 0; {
		t, err := dec.Token()
		if err != nil {
			return invalidAt("$", "broken JSON")
		}
		switch t {
		case json.Delim('{'), json.Delim('['):
			depth++
		case json.Delim('}'), json.Delim(']'):
			depth--
		}
	}
	return nil
}

type fieldInfo struct {
	typ                reflect.Type
	required, nullable bool
}

var fieldCache sync.Map // reflect.Type → map[string]fieldInfo

// fieldsOf lists a struct's JSON members by their exact names, flattening embedded structs as encoding/json does.
func fieldsOf(t reflect.Type) map[string]fieldInfo {
	if f, ok := fieldCache.Load(t); ok {
		return f.(map[string]fieldInfo)
	}
	fields := map[string]fieldInfo{}
	collectFields(t, fields)
	fieldCache.Store(t, fields)
	return fields
}

func collectFields(t reflect.Type, into map[string]fieldInfo) {
	for i := range t.NumField() {
		sf := t.Field(i)
		tag := sf.Tag.Get("json")
		if tag == "-" {
			continue
		}
		name, opts, _ := strings.Cut(tag, ",")
		if sf.Anonymous && name == "" {
			et := sf.Type
			if et.Kind() == reflect.Pointer {
				et = et.Elem()
			}
			if et.Kind() == reflect.Struct {
				collectFields(et, into)
				continue
			}
		}
		if !sf.IsExported() {
			continue
		}
		if name == "" {
			name = sf.Name
		}
		nullable := nullableType(sf.Type)
		info := fieldInfo{typ: sf.Type, required: !nullable, nullable: nullable}
		for _, o := range strings.Split(opts, ",") {
			if o == "string" {
				panic("httpx.DecodeStrict: " + t.String() + "." + sf.Name + " uses `json:\",string\"`; use httpx.DecimalLong")
			}
		}
		switch sf.Tag.Get("strict") {
		case "optional":
			info.required = false
		case "required":
			info.required = true
		}
		into[name] = info
	}
}

// Encode writes v the way ProtocolJson.strict does (encodeDefaults=true, explicitNulls=false): nullable members are pointers
// tagged omitempty, every other member is written. Unlike encoding/json's defaults, <, > and & stay as they are and
// U+2028/U+2029 are not escaped, so the bytes match kotlinx's; there is no trailing newline.
func Encode(v any) ([]byte, error) {
	var buf bytes.Buffer
	enc := json.NewEncoder(&buf)
	enc.SetEscapeHTML(false)
	if err := enc.Encode(v); err != nil {
		return nil, err
	}
	return unescapeLineSeparators(bytes.TrimSuffix(buf.Bytes(), []byte{'\n'})), nil
}

// unescapeLineSeparators turns encoding/json's \u2028 and \u2029 escapes back into the characters. Every backslash in
// encoding/json's output starts an escape inside a string (\\ for a backslash itself), so stepping over escapes is exact.
func unescapeLineSeparators(b []byte) []byte {
	if !bytes.Contains(b, []byte(`\u202`)) {
		return b
	}
	out := make([]byte, 0, len(b))
	for i := 0; i < len(b); i++ {
		if b[i] != '\\' || i+1 >= len(b) {
			out = append(out, b[i])
			continue
		}
		if b[i+1] == 'u' && i+5 < len(b) && string(b[i+2:i+5]) == "202" && (b[i+5] == '8' || b[i+5] == '9') {
			out = utf8.AppendRune(out, rune(0x2020+int(b[i+5]-'0')))
			i += 5
			continue
		}
		out = append(out, b[i], b[i+1])
		i++
	}
	return out
}
