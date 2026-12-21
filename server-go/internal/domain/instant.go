package domain

import (
	"regexp"
	"time"
)

// RFC 3339 with the seconds field, at most nine fraction digits and an offset (SPEC.md 2.3). time.Parse alone is looser
// about the fraction separator and lower-case letters, so the shape is checked first.
var instantShape = regexp.MustCompile(`^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\.[0-9]{1,9})?(Z|[+-][0-9]{2}:[0-9]{2})$`)

// ParseInstant reads an RFC 3339 instant, keeping every fraction digit; offsets name the same moment (SPEC.md 2.3).
func ParseInstant(s string) (time.Time, error) {
	if !instantShape.MatchString(s) {
		return time.Time{}, invalidf("instant %q is not RFC 3339 with seconds and an offset", s)
	}
	t, err := time.Parse(time.RFC3339Nano, s)
	if err != nil {
		return time.Time{}, invalidf("instant %q: %v", s, err)
	}
	return t.UTC(), nil
}

// FormatInstant writes an instant in UTC as YYYY-MM-DDTHH:MM:SSZ, with .SSS when the fraction is whole milliseconds and
// nine digits otherwise (SPEC.md 2.3).
func FormatInstant(t time.Time) string {
	t = t.UTC()
	switch ns := t.Nanosecond(); {
	case ns == 0:
		return t.Format("2006-01-02T15:04:05Z")
	case ns%int(time.Millisecond) == 0:
		return t.Format("2006-01-02T15:04:05.000Z")
	default:
		return t.Format("2006-01-02T15:04:05.000000000Z")
	}
}
