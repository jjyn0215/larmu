package httpx

import (
	"encoding/json"
	"errors"
	"strings"
	"testing"
)

// hourCycle is an enum as kotlinx decodes one: the exact constant name only.
type hourCycle string

func (h *hourCycle) UnmarshalJSON(b []byte) error {
	var s string
	if err := json.Unmarshal(b, &s); err != nil || (s != "H12" && s != "H23") {
		return ErrInvalidRequest
	}
	*h = hourCycle(s)
	return nil
}

// enrollRequest mirrors shared/.../protocol/Api.kt EnrollRequest (the DTO the Kotlin server was probed with).
type enrollRequest struct {
	IDToken          string    `json:"idToken"`
	Age16Confirmed   *bool     `json:"age16Confirmed,omitempty"`
	AgePolicyVersion *string   `json:"agePolicyVersion,omitempty"`
	TermsVersion     string    `json:"termsVersion"`
	PrivacyVersion   string    `json:"privacyVersion"`
	DisplayName      string    `json:"displayName"`
	UILanguage       string    `json:"uiLanguage"`
	FormatLocale     string    `json:"formatLocale"`
	DisplayZoneID    string    `json:"displayZoneId"`
	HourCycle        hourCycle `json:"hourCycle" strict:"optional"` // = HourCycle.H23
}

// UnmarshalJSON fills the default and decodes strictly: the pattern DecodeStrict documents.
func (e *enrollRequest) UnmarshalJSON(b []byte) error {
	type plain enrollRequest
	v := plain{HourCycle: "H23"}
	if err := DecodeStrict(b, &v); err != nil {
		return err
	}
	*e = enrollRequest(v)
	return nil
}

// deviceRegistration mirrors the members of DeviceRegistration the Kotlin server was probed with.
type deviceRegistration struct {
	IDToken              string   `json:"idToken"`
	InstallationID       string   `json:"installationId"`
	Platform             string   `json:"platform"`
	AlarmEnabled         *bool    `json:"alarmEnabled,omitempty"`
	Capabilities         []string `json:"capabilities" strict:"optional"` // = emptyList()
	EngineVersion        *string  `json:"engineVersion,omitempty"`
	PlanAlgorithmVersion int32    `json:"planAlgorithmVersion"`
	SchemaVersion        int32    `json:"schemaVersion"`
}

const enrollBase = `"idToken":"t","termsVersion":"2026-10-23","privacyVersion":"2026-10-23","displayName":"n","uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul"`

func device(plan, extra string) string {
	return `{"idToken":"t","installationId":"i","platform":"ANDROID","planAlgorithmVersion":` + plan + `,"schemaVersion":1` + extra + `}`
}

// Each case is what the Kotlin server answered on 2026-12-21 (accept = decoded, refuse = 400 INVALID_REQUEST), except the
// marked differences where Go refuses what kotlinx took.
func TestDecodeStrictMatchesKotlin(t *testing.T) {
	enroll := func(s string) string { return "{" + s + "}" }
	cases := []struct {
		name   string
		body   string
		accept bool
		device bool
	}{
		{"valid", enroll(enrollBase), true, false},
		{"unknown key", enroll(enrollBase + `,"bogus":1`), false, false},
		{"case-variant key", enroll(enrollBase + `,"IdToken":"t"`), false, false},
		{"duplicate key", enroll(enrollBase + `,"idToken":"u"`), true, false},
		{"missing required", `{"idToken":"t"}`, false, false},
		{"null required", enroll(strings.Replace(enrollBase, `"displayName":"n"`, `"displayName":null`, 1)), false, false},
		{"null optional nullable", enroll(enrollBase + `,"agePolicyVersion":null`), true, false},
		{"null default non-null", enroll(enrollBase + `,"hourCycle":null`), false, false},
		{"enum lower case", enroll(enrollBase + `,"hourCycle":"h23"`), false, false},
		{"enum", enroll(enrollBase + `,"hourCycle":"H12"`), true, false},
		{"number for boolean", enroll(enrollBase + `,"age16Confirmed":1`), false, false},
		{"trailing garbage", enroll(enrollBase) + ` x`, false, false},
		{"trailing whitespace", enroll(enrollBase) + " \n\t ", true, false},
		{"two objects", enroll(enrollBase) + `{}`, false, false},
		{"empty body", ``, false, false},
		{"top-level list", `[]`, false, false},
		{"top-level null", `null`, false, false},
		{"number for string", enroll(strings.Replace(enrollBase, `"idToken":"t"`, `"idToken":123`, 1)), false, false},
		{"comment", enroll(enrollBase + ` /*c*/`), false, false},
		{"escaped key", enroll(strings.Replace(enrollBase, `"idToken"`, `"idToken"`, 1)), true, false},
		{"single quotes", enroll(strings.Replace(enrollBase, `"idToken":"t"`, `'idToken':"t"`, 1)), false, false},
		{"unquoted value", enroll(strings.Replace(enrollBase, `"idToken":"t"`, `"idToken":t`, 1)), false, false},
		{"trailing comma", enroll(enrollBase + `,`), false, false},
		{"byte order mark", "\ufeff" + enroll(enrollBase), false, false},

		{"int", device("1", ""), true, true},
		{"int float", device("1.0", ""), false, true},
		{"int plus sign", device("+1", ""), false, true},
		{"int negative", device("-1", ""), true, true},
		{"int above Int.MAX_VALUE", device("2147483648", ""), false, true},
		{"int null", device("null", ""), false, true},
		{"list null", device("1", `,"capabilities":null`), false, true},
		{"list null element", device("1", `,"capabilities":[null]`), false, true},
		{"list number element", device("1", `,"capabilities":[1]`), false, true},
		{"list as object", device("1", `,"capabilities":{}`), false, true},
		{"boolean for string", device("1", `,"engineVersion":true`), false, true},
		{"bad escape", device("1", `,"engineVersion":"\x"`), false, true},
		{"invalid UTF-8", device("1", ",\"engineVersion\":\"a\xffb\""), true, true},
		{"lone surrogate", device("1", `,"engineVersion":"\ud800"`), true, true},
		{"duplicate of another type", device("1", `,"schemaVersion":"x"`), false, true},

		// Differences: kotlinx took these, Go refuses them.
		{"DIFF quoted boolean", enroll(enrollBase + `,"age16Confirmed":"true"`), false, false},
		{"DIFF quoted int", device(`"1"`, ""), false, true},
		{"DIFF int with exponent", device("1e0", ""), false, true},
		{"DIFF int with leading zero", device("01", ""), false, true},
		{"DIFF raw tab in string", device("1", ",\"engineVersion\":\"a\tb\""), false, true},
	}
	for _, c := range cases {
		var err error
		if c.device {
			var v deviceRegistration
			err = DecodeStrict([]byte(c.body), &v)
		} else {
			var v enrollRequest
			err = DecodeStrict([]byte(c.body), &v)
		}
		if (err == nil) != c.accept {
			t.Errorf("%s: err = %v, want accept = %v", c.name, err, c.accept)
		}
		if err != nil && !errors.Is(err, ErrInvalidRequest) {
			t.Errorf("%s: %v is not ErrInvalidRequest", c.name, err)
		}
	}
}

func TestDecodeStrictValues(t *testing.T) {
	var e enrollRequest
	if err := DecodeStrict([]byte(`{`+enrollBase+`,"idToken":"last"}`), &e); err != nil {
		t.Fatal(err)
	}
	if e.IDToken != "last" || e.HourCycle != "H23" || e.Age16Confirmed != nil {
		t.Errorf("decoded %+v", e)
	}
	var d deviceRegistration
	d.Capabilities = []string{}
	if err := DecodeStrict([]byte(device("-1", `,"alarmEnabled":true`)), &d); err != nil {
		t.Fatal(err)
	}
	if d.PlanAlgorithmVersion != -1 || d.Capabilities == nil || len(d.Capabilities) != 0 || d.AlarmEnabled == nil || !*d.AlarmEnabled {
		t.Errorf("decoded %+v", d)
	}
}

type inner struct {
	A int32  `json:"a" strict:"optional"` // = 5
	B string `json:"b"`
}

func (i *inner) UnmarshalJSON(b []byte) error {
	type plain inner
	v := plain{A: 5}
	if err := DecodeStrict(b, &v); err != nil {
		return err
	}
	*i = inner(v)
	return nil
}

type Embedded struct {
	E string `json:"e"`
}

type outer struct {
	Embedded
	Items    []inner          `json:"items"`
	Rev      *DecimalLong     `json:"rev,omitempty"`
	Tags     map[string]int32 `json:"tags" strict:"optional"`
	Nullable *string          `json:"nullable" strict:"required"`
	Raw      json.RawMessage  `json:"raw" strict:"optional"`
	Skipped  string           `json:"-"`
}

func TestDecodeStrictNested(t *testing.T) {
	var o outer
	err := DecodeStrict([]byte(`{"e":"x","items":[{"b":"1"},{"a":7,"b":"2"}],"rev":"42","tags":{"k":1},"nullable":null,"raw":{"any":[1,{"x":null}]}}`), &o)
	if err != nil {
		t.Fatal(err)
	}
	if o.E != "x" || len(o.Items) != 2 || o.Items[0].A != 5 || o.Items[1].A != 7 || o.Rev == nil || *o.Rev != 42 || o.Tags["k"] != 1 {
		t.Errorf("decoded %+v", o)
	}
	refuse := map[string]string{
		"nested unknown":         `{"e":"x","items":[{"b":"1","c":2}],"nullable":null}`,
		"nested missing":         `{"e":"x","items":[{"a":1}],"nullable":null}`,
		"nested null element":    `{"e":"x","items":[null],"nullable":null}`,
		"required nullable gone": `{"e":"x","items":[]}`,
		"quoted member unquoted": `{"e":"x","items":[],"nullable":null,"rev":42}`,
		"map null value":         `{"e":"x","items":[],"nullable":null,"tags":{"k":null}}`,
		"embedded missing":       `{"items":[],"nullable":null}`,
		"ignored member":         `{"e":"x","items":[],"nullable":null,"Skipped":"y"}`,
		"raw null":               `{"e":"x","items":[],"nullable":null,"raw":null}`,
	}
	for name, body := range refuse {
		var o outer
		if err := DecodeStrict([]byte(body), &o); !errors.Is(err, ErrInvalidRequest) {
			t.Errorf("%s: err = %v", name, err)
		}
	}
}

// bareInner has no Unmarshaler, so encoding/json alone would decode a repeated value into the earlier one.
type bareInner struct {
	A *int32 `json:"a,omitempty"`
	B string `json:"b"`
}

type repeated struct {
	Items []bareInner        `json:"items" strict:"optional"`
	Tags  map[string]int32   `json:"tags" strict:"optional"`
	Obj   *bareInner         `json:"obj,omitempty"`
	Deep  map[string][]int32 `json:"deep" strict:"optional"`
	S     string             `json:"s" strict:"optional"`
}

// A repeated member keeps its last value whole, as kotlinx replaces it (G4: README 알려진 차이 목록 밖, 이전 "G2~G7에서
// 다룰 항목"): nothing of an earlier object, map or list element survives.
func TestDecodeStrictRepeatedMemberKeepsLastWhole(t *testing.T) {
	var v repeated
	err := DecodeStrict([]byte(`{"items":[{"a":9,"b":"1"},{"a":8,"b":"x"}],"tags":{"k":1},"obj":{"a":9,"b":"1"},`+
		`"deep":{"d":[1,2]},"s":"\u00e9\n\"","items":[{"b":"2"}],"tags":{"j":2},"obj":{"b":"2"},"deep":{"d":[3]}}`), &v)
	if err != nil {
		t.Fatal(err)
	}
	if len(v.Items) != 1 || v.Items[0].A != nil || v.Items[0].B != "2" {
		t.Errorf("items = %+v", v.Items)
	}
	if len(v.Tags) != 1 || v.Tags["j"] != 2 {
		t.Errorf("tags = %v", v.Tags)
	}
	if v.Obj == nil || v.Obj.A != nil || v.Obj.B != "2" {
		t.Errorf("obj = %+v", v.Obj)
	}
	if len(v.Deep["d"]) != 1 || v.Deep["d"][0] != 3 {
		t.Errorf("deep = %v", v.Deep)
	}
	if v.S != "é\n\"" {
		t.Errorf("s = %q", v.S)
	}
	// Each occurrence is still checked: an earlier one that breaks the rules is refused.
	if err := DecodeStrict([]byte(`{"obj":{"b":1},"obj":{"b":"2"}}`), &repeated{}); !errors.Is(err, ErrInvalidRequest) {
		t.Errorf("a bad earlier occurrence: err = %v", err)
	}
}

func TestDecodeErrorNamesNoInput(t *testing.T) {
	var e enrollRequest
	err := DecodeStrict([]byte(`{`+enrollBase+`,"secret-key-name":"secret-value"}`), &e)
	if err == nil || strings.Contains(err.Error(), "secret") {
		t.Errorf("error %v", err)
	}
}

func TestEncode(t *testing.T) {
	type dto struct {
		Title   string       `json:"title"`
		Count   int32        `json:"count"`
		Flag    bool         `json:"flag"`
		Note    *string      `json:"note,omitempty"`
		Items   []int        `json:"items"`
		Revised *DecimalLong `json:"revised,omitempty"`
	}
	rev := DecimalLong(9007199254740993)
	got, err := Encode(dto{Title: "A&B <x> \u2028\u2029 \\u2028 \b\f\n\r\t\x01 \"q\"", Items: []int{}, Revised: &rev})
	if err != nil {
		t.Fatal(err)
	}
	// kotlinx: only quotes, backslashes and control characters are escaped; null members are left out, defaults written.
	want := `{"title":"A&B <x> ` + "\u2028\u2029" + ` \\u2028 \b\f\n\r\t\u0001 \"q\"","count":0,"flag":false,"items":[],"revised":"9007199254740993"}`
	if string(got) != want {
		t.Errorf("Encode =\n%s\nwant\n%s", got, want)
	}
}

func TestErrorBody(t *testing.T) {
	rev := int64(7)
	reason := "ROTATED"
	b, err := ErrorBody("rid", &Error{Status: 409, Code: "REVISION_CONFLICT", CurrentRevision: &rev, Reason: &reason, ActiveRingers: []string{}})
	if err != nil {
		t.Fatal(err)
	}
	want := `{"code":"REVISION_CONFLICT","messageKey":"error.revision_conflict","requestId":"rid","currentRevision":"7","reason":"ROTATED","activeRingers":[]}`
	if string(b) != want {
		t.Errorf("ErrorBody = %s", b)
	}
}

// Types for the repeated-member rule: an enum and a time by their text, an Int, and a nested value with a default.
type repLevel string

func (l *repLevel) UnmarshalText(b []byte) error {
	if s := string(b); s == "LOW" || s == "HIGH" {
		*l = repLevel(s)
		return nil
	}
	return errors.New("unknown level")
}

type repClock string

func (c *repClock) UnmarshalText(b []byte) error {
	if s := string(b); s == "07:00" || s == "08:00" {
		*c = repClock(s)
		return nil
	}
	return errors.New("not a time")
}

type repInner struct {
	At    repClock `json:"at"`
	Count int32    `json:"count"`
	On    bool     `json:"on" strict:"optional"`
}

func (i *repInner) UnmarshalJSON(b []byte) error {
	type plain repInner
	v := plain{On: true}
	if err := DecodeStrict(b, &v); err != nil {
		return err
	}
	*i = repInner(v)
	return nil
}

type repOuter struct {
	Level  repLevel   `json:"level"`
	Inner  repInner   `json:"inner"`
	Count  int32      `json:"count"`
	Levels []repLevel `json:"levels" strict:"optional"`
}

// kotlinx decodes a repeated member every time it occurs, so an earlier occurrence that is no valid value of its type is
// refused even when a valid one follows; the last valid one is kept whole (G4 part 1 review).
func TestDecodeStrictDecodesEveryOccurrence(t *testing.T) {
	const inner = `{"at":"07:00","count":1}`
	refuse := map[string]string{
		"an unknown enum name first":   `{"level":"BOGUS","level":"LOW","inner":` + inner + `,"count":1}`,
		"a broken nested value first":  `{"level":"LOW","inner":{"bad":1},"inner":` + inner + `,"count":1}`,
		"a bad time first, nested":     `{"level":"LOW","inner":{"at":"99:99","at":"07:00","count":1},"count":1}`,
		"an Int out of range first":    `{"level":"LOW","inner":` + inner + `,"count":99999999999,"count":1}`,
		"an Int out of range, nested":  `{"level":"LOW","inner":{"at":"07:00","count":2147483648,"count":1},"count":1}`,
		"a bad list element first":     `{"level":"LOW","inner":` + inner + `,"count":1,"levels":["BOGUS"],"levels":["LOW"]}`,
		"a bad nested value, repeated": `{"level":"LOW","inner":{"at":"99:99","count":1},"inner":` + inner + `,"count":1}`,
	}
	for name, body := range refuse {
		if err := DecodeStrict([]byte(body), &repOuter{}); !errors.Is(err, ErrInvalidRequest) {
			t.Errorf("%s: err = %v", name, err)
		}
	}
	var v repOuter
	if err := DecodeStrict([]byte(`{"level":"HIGH","level":"LOW","inner":{"at":"08:00","count":2,"on":false},"inner":`+inner+
		`,"count":2147483647,"count":1,"levels":["HIGH","LOW"],"levels":["LOW"]}`), &v); err != nil {
		t.Fatal(err)
	}
	if v.Level != "LOW" || v.Inner != (repInner{At: "07:00", Count: 1, On: true}) || v.Count != 1 || len(v.Levels) != 1 || v.Levels[0] != "LOW" {
		t.Errorf("v = %+v", v)
	}
}
