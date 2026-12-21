package httpx

import (
	"encoding/json"
	"errors"
	"strconv"
)

// DecimalLong is a 64-bit protocol value (revision, eventSeq, epoch, cursor, …; shared/fixtures/SPEC.md value table) that
// travels as a decimal string, with the rules of DecimalLongSerializer (shared/.../protocol/Serializers.kt:19-33):
//
//   - only a JSON string is read; its text must match 0|[1-9][0-9]{0,18} (ASCII digits, no sign, no leading zero, no
//     exponent, fraction or space) and be at most 2^63−1;
//   - only non-negative values are written.
//
// A required member is DecimalLong, a nullable one *DecimalLong. Use it instead of `json:",string"`, which encoding/json
// reads loosely ("01", "-1", and "null" leaving the old value); DecodeStrict refuses that option.
type DecimalLong int64

var (
	errNotDecimal      = errors.New("not a canonical non-negative decimal string")
	errDecimalRange    = errors.New("decimal string exceeds the 64-bit range")
	errNegativeDecimal = errors.New("decimal-string values are non-negative")
)

// ParseDecimalLong reads the text of a decimal string (the JSON string already unquoted).
func ParseDecimalLong(s string) (int64, error) {
	if len(s) == 0 || len(s) > 19 || (s[0] == '0' && len(s) > 1) {
		return 0, errNotDecimal
	}
	for i := 0; i < len(s); i++ {
		if s[i] < '0' || s[i] > '9' {
			return 0, errNotDecimal
		}
	}
	n, err := strconv.ParseInt(s, 10, 64)
	if err != nil {
		// 19 digits above 9223372036854775807: the only way ParseInt fails here.
		return 0, errDecimalRange
	}
	return n, nil
}

// UnmarshalJSON takes a JSON string only; null is refused as well (a nullable member is *DecimalLong, which encoding/json
// sets to nil without calling this). Inside DecodeStrict the same check already ran with the member's path.
func (d *DecimalLong) UnmarshalJSON(b []byte) error {
	if len(b) == 0 || b[0] != '"' {
		return invalidAt("$", "expected a decimal string")
	}
	var s string
	if err := json.Unmarshal(b, &s); err != nil {
		return invalidAt("$", "expected a decimal string")
	}
	n, err := ParseDecimalLong(s)
	if err != nil {
		return invalidAt("$", err.Error())
	}
	*d = DecimalLong(n)
	return nil
}

// MarshalJSON writes the decimal string; a negative value is an error (Kotlin's serialize fails its require the same way),
// which the router turns into 500.
func (d DecimalLong) MarshalJSON() ([]byte, error) {
	if d < 0 {
		return nil, errNegativeDecimal
	}
	b := make([]byte, 0, 21)
	b = append(b, '"')
	b = strconv.AppendInt(b, int64(d), 10)
	return append(b, '"'), nil
}
