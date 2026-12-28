// Package labels makes the Kotlin server's display label of an instant (Alarms.kt Labels, the `localLabel` of plans,
// today and ring-plan items): "<medium date> (<short weekday>) <time>" in the viewer's zone, locale and hour cycle.
//
// The Kotlin server reads its words and patterns from the JDK 17 locale data (CLDR provider). cldr.go is that data as
// gen/LabelData.java reads it from a JDK 17 — every language the JDK has data for, with its scripts and the regions that
// change it — and testdata/labels.golden is a set of labels that JDK makes with the Kotlin code (labels_test.go). The
// generator checks its table against the JDK's own labels on 200,000 tags before writing; the CI parity job runs it again
// in check mode on the JDK the Kotlin server runs there. README "알려진 차이" says what is not covered.
package labels

import (
	"errors"
	"strconv"
	"strings"
	"time"
)

// record is one locale's data: indexes into datePatterns, timePatterns, monthNames, dayNames (Monday first), ampmNames.
type record struct{ date, time, months, days, ampm uint16 }

// row is the record of every region for one (language, script, with or without a variant or extension).
type row struct {
	def uint16
	ex  map[string]uint16
}

// special is a variant the JDK or CLDR treats apart (no_NO_NY; the CLDR aliases with a variant, such as zh-xiang, which
// apply to the exact tag only, so not with an extension).
type special struct {
	lang, region, variant string
	ext                   bool
}

type languageRow struct {
	lang, script string
	plain, other uint16
}

type specialRow struct {
	key special
	rec uint16
}

// languages is languageRows by language and script; specialVariants is specialRows by key.
var (
	languages       = map[string]map[string][2]uint16{}
	specialVariants = map[special]uint16{}
)

func init() {
	for _, r := range languageRows {
		if languages[r.lang] == nil {
			languages[r.lang] = map[string][2]uint16{}
		}
		languages[r.lang][r.script] = [2]uint16{r.plain, r.other}
	}
	for _, r := range specialRows {
		specialVariants[r.key] = r.rec
	}
}

// unknownScript stands for every script the JDK has no data with for that language.
const unknownScript = "Qaaa"

// ErrLocale is where the Kotlin label throws (an unhandled exception, 500): an "rg" region override on a locale whose
// variant Locale.Builder refuses (CalendarDataUtility.findRegionOverride).
var ErrLocale = errors.New("labels: locale the JDK cannot build")

// Label is Labels.label (Alarms.kt:116-123): [uiLanguage]'s words in [formatLocale]'s region (Labels.locale), the MEDIUM
// date pattern and the short weekday, then the time (timePattern: HH:mm for H23, else the locale's SHORT time pattern
// with every hour field as h when it has a day period, or "ah:mm" for ko/ja/zh and "h:mm a" otherwise). The patterns
// are those of the locale's "rg" region where it names one (findRegionOverride).
func Label(at time.Time, loc *time.Location, formatLocale string, h23 bool, uiLanguage *string) (string, error) {
	l := viewLocale(uiLanguage, formatLocale)
	pl, ok := patternLocale(l)
	if !ok {
		return "", ErrLocale
	}
	names, patterns := lookup(l), lookup(pl)
	z := at.In(loc)
	var tp string
	switch short := timePatterns[patterns.time]; {
	case h23:
		tp = "HH:mm"
	case strings.ContainsRune(short, 'a'):
		tp = hourRuns(short)
	case l.lang == "ko" || l.lang == "ja" || l.lang == "zh":
		tp = "ah:mm"
	default:
		tp = "h:mm a"
	}
	days := dayNames[names.days]
	return format(datePatterns[patterns.date], z, names) + " (" + days[(int(z.Weekday())+6)%7] + ") " + format(tp, z, names), nil
}

// viewLocale is Labels.locale (Alarms.kt:125-129): the format locale alone without a usable UI language, else the UI
// language's locale with the format locale's region (Locale.Builder; the format locale where the Builder refuses it).
func viewLocale(uiLanguage *string, formatLocale string) locale {
	format := forLanguageTag(formatLocale)
	if uiLanguage == nil {
		return format
	}
	ui := forLanguageTag(*uiLanguage)
	if ui.lang == "" {
		return format
	}
	if l, ok := withRegion(ui, format.region); ok {
		return l
	}
	return format
}

// patternLocale is CalendarDataUtility.findRegionOverride: an "rg" type of six characters whose first two are letters and
// the rest "zzzz" (any case) puts its region in the locale's place; false where the Builder refuses the locale.
func patternLocale(l locale) (locale, bool) {
	if len(l.rg) != 6 {
		return l, true
	}
	rg := strings.ToUpper(l.rg)
	if rg[0] < 'A' || rg[0] > 'Z' || rg[1] < 'A' || rg[1] > 'Z' || rg[2:] != "ZZZZ" {
		return l, true
	}
	return withRegion(l, rg[:2])
}

// lookup finds a locale's record the way gen/LabelData.java checked it against the JDK: a special variant, else the row
// of its language (root data for a language the JDK has none for), script (Qaaa for one it has no data with) and
// plainness (no variant, no extension), at its region.
func lookup(l locale) record {
	if l.script == "" {
		if r, ok := specialVariants[special{l.lang, l.region, l.variant, l.ext}]; ok {
			return records[r]
		}
	}
	byScript, ok := languages[l.lang]
	if !ok {
		return records[rootRecord]
	}
	s := ""
	if l.script != "" {
		s = unknownScript
		if _, known := byScript[l.script]; known {
			s = l.script
		}
	}
	pair := byScript[s]
	r := rows[pair[0]]
	if l.variant != "" || l.ext {
		r = rows[pair[1]]
	}
	if i, ok := r.ex[l.region]; ok {
		return records[i]
	}
	return records[r.def]
}

// hourRuns is Regex("H+|h+|k+|K+").replace(pattern, "h"), quoted text included.
func hourRuns(p string) string {
	var b strings.Builder
	for i := 0; i < len(p); {
		c := p[i]
		if c == 'H' || c == 'h' || c == 'k' || c == 'K' {
			j := i
			for j < len(p) && p[j] == c {
				j++
			}
			b.WriteByte('h')
			i = j
			continue
		}
		b.WriteByte(c)
		i++
	}
	return b.String()
}

// format is DateTimeFormatter.ofPattern(p, locale).format(z) for the pattern letters the JDK's MEDIUM date and SHORT time
// patterns and the label's own time patterns use (the generator fails on any other): y, M, MM, MMM, d, dd, a, h, H, HH,
// m, mm; quoted text, a doubled quote standing for a quote; digits ASCII (DecimalStyle.STANDARD).
func format(p string, z time.Time, rec record) string {
	var b strings.Builder
	for i := 0; i < len(p); {
		c := p[i]
		if c == '\'' {
			j := i + 1
			var lit strings.Builder
			for j < len(p) {
				if p[j] == '\'' {
					if j+1 < len(p) && p[j+1] == '\'' {
						lit.WriteByte('\'')
						j += 2
						continue
					}
					break
				}
				lit.WriteByte(p[j])
				j++
			}
			if j == i+1 {
				b.WriteByte('\'')
			} else {
				b.WriteString(lit.String())
			}
			i = j + 1
			continue
		}
		if c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' {
			j := i
			for j < len(p) && p[j] == c {
				j++
			}
			n := j - i
			switch {
			case c == 'y' && n == 1:
				b.WriteString(strconv.Itoa(z.Year()))
			case c == 'M' && n == 3:
				b.WriteString(monthNames[rec.months][z.Month()-1])
			case c == 'M' && n <= 2:
				num(&b, int(z.Month()), n)
			case c == 'd' && n <= 2:
				num(&b, z.Day(), n)
			case c == 'a' && n == 1:
				b.WriteString(ampmNames[rec.ampm][z.Hour()/12])
			case c == 'h' && n == 1:
				h := z.Hour() % 12
				if h == 0 {
					h = 12
				}
				num(&b, h, 1)
			case c == 'H' && n <= 2:
				num(&b, z.Hour(), n)
			case c == 'm' && n <= 2:
				num(&b, z.Minute(), n)
			default:
				panic("labels: pattern letter " + p[i:j] + " in " + p)
			}
			i = j
			continue
		}
		b.WriteByte(c)
		i++
	}
	return b.String()
}

func num(b *strings.Builder, v, width int) {
	s := strconv.Itoa(v)
	for k := len(s); k < width; k++ {
		b.WriteByte('0')
	}
	b.WriteString(s)
}
