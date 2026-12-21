package service

import (
	"regexp"
	"strings"
	"unicode"
	"unicode/utf16"
	"unicode/utf8"

	"larmu.app/server/internal/httpx"
)

// The request rules of Accounts.kt, on Kotlin's String: UTF-16 code units for lengths and take(n), code points for
// counted names. A Go string from the strict decoder is valid UTF-8 (a lone surrogate escape already became U+FFFD there,
// README 알려진 차이).

// kotlinTrim is String.trim(): drops leading and trailing chars that Char.isWhitespace() takes on the JVM —
// Character.isWhitespace (tab, LF, VT, FF, CR, U+001C..U+001F and the space separators but no-break spaces) or
// Character.isSpaceChar (every Zs, Zl and Zp, no-break spaces included).
func kotlinTrim(s string) string { return strings.TrimFunc(s, kotlinWhitespace) }

func kotlinWhitespace(r rune) bool {
	switch {
	case r >= '\t' && r <= '\r', r >= 0x1c && r <= 0x1f:
		return true
	}
	return unicode.In(r, unicode.Zs, unicode.Zl, unicode.Zp)
}

// utf16Len is String.length.
func utf16Len(s string) int {
	n := 0
	for _, r := range s {
		n += utf16.RuneLen(r)
	}
	return n
}

// take16 is String.take(n) as the database receives it: the first n UTF-16 code units; a surrogate pair cut in half leaves
// a lone high surrogate, which the JDBC driver's UTF-8 encoder writes as '?'.
func take16(s string, n int) string {
	if utf16Len(s) <= n {
		return s
	}
	var b strings.Builder
	units := 0
	for _, r := range s {
		w := utf16.RuneLen(r)
		if units+w > n {
			if units < n { // one unit left: the high half of a pair
				b.WriteByte('?')
			}
			break
		}
		b.WriteRune(r)
		units += w
	}
	return b.String()
}

func take16Ptr(s *string, n int) *string {
	if s == nil {
		return nil
	}
	v := take16(*s, n)
	return &v
}

// validName is the account display name: 1..40 code points after trimming, no ISO control char (Accounts.kt validName).
func validName(name string) (string, error) {
	t := kotlinTrim(name)
	if n := utf8.RuneCountInString(t); n < 1 || n > 40 || strings.IndexFunc(t, isISOControl) >= 0 {
		return "", httpx.BadRequest("INVALID_DISPLAY_NAME")
	}
	return t, nil
}

// isISOControl is Char.isISOControl: U+0000..U+001F and U+007F..U+009F.
func isISOControl(r rune) bool { return r <= 0x1f || r >= 0x7f && r <= 0x9f }

// deviceNameOrNull is the G3 device-name rule without the 400 (Accounts.kt deviceNameOrNull): 1..40 code points after
// trimming, none of Cc, Cf, Zl, Zp or an unpaired surrogate (Cs; none reaches here, see above). Unicode tables: Go's
// unicode package (its version: README) against the JDK's Character.getType.
func deviceNameOrNull(name string) *string {
	t := kotlinTrim(name)
	if n := utf8.RuneCountInString(t); n < 1 || n > 40 {
		return nil
	}
	if strings.IndexFunc(t, func(r rune) bool { return unicode.In(r, unicode.Cc, unicode.Cf, unicode.Zl, unicode.Zp, unicode.Cs) }) >= 0 {
		return nil
	}
	return &t
}

var localeShape = regexp.MustCompile(`^[A-Za-z]{2,8}(-[A-Za-z0-9]{1,8})*$`)

// validLocale is Accounts.kt validLocale: 2..35 chars of the shape above, and Locale.forLanguageTag(tag).language not
// empty. For that shape the first subtag is always a well-formed language subtag (2..8 letters), which Java keeps except
// "und" (the undetermined language, Locale.ROOT's empty language) in any case.
func validLocale(tag string) error {
	if n := utf16Len(tag); n < 2 || n > 35 || !localeShape.MatchString(tag) {
		return httpx.BadRequest("INVALID_LOCALE")
	}
	first, _, _ := strings.Cut(tag, "-")
	if strings.EqualFold(first, "und") {
		return httpx.BadRequest("INVALID_LOCALE")
	}
	return nil
}

// KotlinTrim is String.trim() for the routes (header values).
func KotlinTrim(s string) string { return kotlinTrim(s) }
