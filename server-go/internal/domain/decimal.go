package domain

import "strconv"

// ParseDecimal reads a 64-bit value written as a decimal string (SPEC.md 2.2): 0|[1-9][0-9]*, ASCII digits only, no sign,
// leading zero, exponent, fraction or space, at most 2^63−1.
func ParseDecimal(s string) (int64, error) {
	if s == "" || len(s) > 19 || (s[0] == '0' && len(s) > 1) {
		return 0, invalidf("%q is not a canonical decimal string", s)
	}
	for i := 0; i < len(s); i++ {
		if s[i] < '0' || s[i] > '9' {
			return 0, invalidf("%q is not a canonical decimal string", s)
		}
	}
	n, err := strconv.ParseInt(s, 10, 64)
	if err != nil {
		return 0, invalidf("%q exceeds 2^63-1", s)
	}
	return n, nil
}
