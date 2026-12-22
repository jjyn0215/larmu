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

// validLocale is Accounts.kt validLocale (:737-739): 2..35 UTF-16 units of the shape above, and
// Locale.forLanguageTag(tag).language not empty (javaLanguage).
func validLocale(tag string) error {
	if n := utf16Len(tag); n < 2 || n > 35 || !localeShape.MatchString(tag) || javaLanguage(tag) == "" {
		return httpx.BadRequest("INVALID_LOCALE")
	}
	return nil
}

// javaLegacy is JDK 17 LanguageTag.LEGACY for the tags localeShape lets through (not the i-* ones, whose first subtag
// is one letter): the whole tag, lower-cased, to the language of its preferred value.
var javaLegacy = map[string]string{
	"art-lojban": "jbo", "cel-gaulish": "xtg", "en-gb-oed": "en", "no-bok": "nb", "no-nyn": "nn", "sgn-be-fr": "sfb",
	"sgn-be-nl": "vgt", "sgn-ch-de": "sgg", "zh-guoyu": "cmn", "zh-hakka": "hak", "zh-min": "nan", "zh-min-nan": "nan",
	"zh-xiang": "hsn",
}

// javaOldCodes is BaseLocale's mapping of the withdrawn ISO 639 codes, to the new ones since JDK 17.
var javaOldCodes = map[string]string{"iw": "he", "ji": "yi", "in": "id"}

// javaLanguage is Locale.forLanguageTag(tag).getLanguage() on JDK 17 for a tag of localeShape. LanguageTag.parse looks
// the whole tag up in LEGACY (case-insensitively) and otherwise takes the first subtag as the language (always one for
// this shape: 2..8 letters) and up to three 3-letter extlangs after it; InternalLocaleBuilder.setLanguageTag keeps the
// first extlang if there is one, else the language unless it equals "und", case-sensitively (so "UND" and "Und" stay and
// become "und", while "und", "und-KR" and "und-x-foo" have no language); the result is lower-cased.
func javaLanguage(tag string) string {
	if l, ok := javaLegacy[strings.ToLower(tag)]; ok {
		return l
	}
	subtags := strings.Split(tag, "-")
	lang := ""
	switch {
	case len(subtags) > 1 && len(subtags[1]) == 3 && isAlpha(subtags[1]):
		lang = subtags[1]
	case subtags[0] != "und":
		lang = subtags[0]
	}
	lang = strings.ToLower(lang)
	if n, ok := javaOldCodes[lang]; ok {
		return n
	}
	return lang
}

func isAlpha(s string) bool {
	for _, c := range s {
		if (c < 'a' || c > 'z') && (c < 'A' || c > 'Z') {
			return false
		}
	}
	return true
}

// KotlinTrim is String.trim() for the routes (header values).
func KotlinTrim(s string) string { return kotlinTrim(s) }
