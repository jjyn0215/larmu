package httpx

import (
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

// decimalFixture is the decimal section of shared/fixtures/protocol.json (SPEC.md 7: valid round-trips, invalid is refused).
func decimalFixture(t *testing.T) (valid, invalid []string) {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join("..", "..", "..", "shared", "fixtures", "protocol.json"))
	if err != nil {
		t.Fatal(err)
	}
	var f struct {
		Decimal struct{ Valid, Invalid []string } `json:"decimal"`
	}
	if err := json.Unmarshal(raw, &f); err != nil {
		t.Fatal(err)
	}
	if len(f.Decimal.Valid) == 0 || len(f.Decimal.Invalid) == 0 {
		t.Fatal("protocol.json has no decimal cases")
	}
	return f.Decimal.Valid, f.Decimal.Invalid
}

// Beyond the fixture: what encoding/json's `,string` let through, and the edges of DecimalLongSerializer's regex
// 0|[1-9][0-9]{0,18} with toLongOrNull (BoundsTest.kt:52-54 has 9999999999999999999 and 99999999999999999999 too).
var extraInvalidDecimals = []string{
	"null", "00", "-0", "1 ", "\t1", "1\n", "+0", "1_000", "9999999999999999999", "99999999999999999999",
	"10000000000000000000", "١", "１", "0.0", "1E3", "true",
}

func TestParseDecimalLong(t *testing.T) {
	valid, invalid := decimalFixture(t)
	for _, s := range valid {
		n, err := ParseDecimalLong(s)
		if err != nil {
			t.Errorf("%q: %v", s, err)
			continue
		}
		out, err := DecimalLong(n).MarshalJSON()
		if err != nil || string(out) != `"`+s+`"` {
			t.Errorf("%q round trip = %s, %v", s, out, err)
		}
	}
	for _, s := range append(invalid, extraInvalidDecimals...) {
		if n, err := ParseDecimalLong(s); err == nil {
			t.Errorf("%q accepted as %d", s, n)
		}
	}
	if _, err := ParseDecimalLong("9223372036854775808"); !errors.Is(err, errDecimalRange) {
		t.Errorf("2^63: %v, want the range error", err)
	}
}

type revisionRequest struct {
	BaseRevision DecimalLong            `json:"baseRevision"`
	Cursor       *DecimalLong           `json:"cursor,omitempty"`
	Versions     []DecimalLong          `json:"versions" strict:"optional"`
	Epochs       map[string]DecimalLong `json:"epochs" strict:"optional"`
}

func TestDecodeStrictDecimal(t *testing.T) {
	valid, invalid := decimalFixture(t)
	for _, s := range valid {
		var r revisionRequest
		if err := DecodeStrict([]byte(`{"baseRevision":"`+s+`","cursor":"`+s+`","versions":["`+s+`"],"epochs":{"g":"`+s+`"}}`), &r); err != nil {
			t.Errorf("%q: %v", s, err)
			continue
		}
		want, _ := ParseDecimalLong(s)
		if int64(r.BaseRevision) != want || r.Cursor == nil || int64(*r.Cursor) != want || int64(r.Versions[0]) != want || int64(r.Epochs["g"]) != want {
			t.Errorf("%q decoded %+v", s, r)
		}
	}
	for _, s := range append(invalid, extraInvalidDecimals...) {
		q, _ := json.Marshal(s)
		for _, body := range []string{
			`{"baseRevision":` + string(q) + `}`,
			`{"baseRevision":"1","cursor":` + string(q) + `}`,
			`{"baseRevision":"1","versions":["1",` + string(q) + `]}`,
			`{"baseRevision":"1","epochs":{"g":` + string(q) + `}}`,
		} {
			// A value already in the target must not survive a refused body ("null" kept it under `,string`).
			r := revisionRequest{BaseRevision: 7}
			if err := DecodeStrict([]byte(body), &r); !errors.Is(err, ErrInvalidRequest) {
				t.Errorf("%s: err = %v, decoded %+v", body, err, r)
			}
		}
	}
	refuse := map[string]string{
		"unquoted number":      `{"baseRevision":1}`,
		"null for required":    `{"baseRevision":null}`,
		"missing":              `{}`,
		"boolean":              `{"baseRevision":true}`,
		"object":               `{"baseRevision":{}}`,
		"null list element":    `{"baseRevision":"1","versions":[null]}`,
		"null map value":       `{"baseRevision":"1","epochs":{"g":null}}`,
		"unquoted cursor":      `{"baseRevision":"1","cursor":2}`,
		"unquoted in the list": `{"baseRevision":"1","versions":[1]}`,
	}
	for name, body := range refuse {
		var r revisionRequest
		err := DecodeStrict([]byte(body), &r)
		if !errors.Is(err, ErrInvalidRequest) {
			t.Errorf("%s: err = %v", name, err)
		} else if strings.Contains(err.Error(), "baseRevision\":") {
			t.Errorf("%s: error repeats input: %v", name, err)
		}
	}
	// A nullable member takes null; an escaped digit is the same text once unescaped (kotlinx decodeString unescapes too).
	var r revisionRequest
	if err := DecodeStrict([]byte(`{"baseRevision":"12","cursor":null}`), &r); err != nil || r.BaseRevision != 12 || r.Cursor != nil {
		t.Errorf("escaped/null cursor: %+v, %v", r, err)
	}
	for body, path := range map[string]string{
		`{"baseRevision":"01"}`:                  "$.baseRevision:",
		`{"baseRevision":"1","cursor":"01"}`:     "$.cursor:",
		`{"baseRevision":"1","cursor":3}`:        "$.cursor:",
		`{"baseRevision":"1","versions":["-1"]}`: "$.versions[]:",
		`{"baseRevision":"1","epochs":{"g":""}}`: "$.epochs{}:",
	} {
		if err := DecodeStrict([]byte(body), &r); err == nil || !strings.Contains(err.Error(), path) {
			t.Errorf("%s: error %v does not name %s", body, err, path)
		}
	}
}

func TestDecimalLongOutsideStrict(t *testing.T) {
	var d DecimalLong
	if err := json.Unmarshal([]byte(`"42"`), &d); err != nil || d != 42 {
		t.Errorf("42: %d, %v", d, err)
	}
	for _, in := range []string{`"01"`, `"-1"`, `"null"`, `null`, `42`, `"9223372036854775808"`} {
		d = 7
		if err := json.Unmarshal([]byte(in), &d); err == nil {
			t.Errorf("%s accepted as %d", in, d)
		}
	}
	if _, err := json.Marshal(DecimalLong(-1)); err == nil {
		t.Error("a negative value was written")
	}
	type dto struct {
		Rev  *DecimalLong `json:"rev,omitempty"`
		Seq  DecimalLong  `json:"seq"`
		None *DecimalLong `json:"none,omitempty"`
	}
	rev := DecimalLong(9223372036854775807)
	out, err := Encode(dto{Rev: &rev})
	if err != nil || string(out) != `{"rev":"9223372036854775807","seq":"0"}` {
		t.Errorf("Encode = %s, %v", out, err)
	}
	neg := int64(-3)
	if _, err := ErrorBody("rid", &Error{Status: 409, Code: "REVISION_CONFLICT", CurrentRevision: &neg}); err == nil {
		t.Error("a negative currentRevision was written")
	}
}

func TestDecodeStrictRefusesStringOption(t *testing.T) {
	type loose struct {
		Rev int64 `json:"rev,string"`
	}
	defer func() {
		if r := recover(); r == nil || !strings.Contains(r.(string), "DecimalLong") {
			t.Errorf("recover = %v, want a panic naming DecimalLong", r)
		}
	}()
	var v loose
	_ = DecodeStrict([]byte(`{"rev":"1"}`), &v)
}
