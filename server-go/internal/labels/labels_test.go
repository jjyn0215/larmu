package labels

import (
	"bufio"
	"errors"
	"os"
	"strconv"
	"strings"
	"testing"
	"time"
)

// TestGolden: every label and locale in testdata/labels.golden, which gen/LabelData.java writes from the Kotlin code
// (Alarms.kt Labels) on a JDK 17: each of the JDK's locales alone, the shipped UI languages over generated format
// locales, and generated pairs built to hit legacy tags, extlangs, CLDR aliases, unknown languages and scripts,
// numeric regions, variants, private use, "rg" overrides and subtags of any shape (digit singletons among them); then the
// locale alone of 20,000 more generated pairs.
func TestGolden(t *testing.T) {
	f, err := os.Open("testdata/labels.golden")
	if err != nil {
		t.Fatal(err)
	}
	defer f.Close()
	sc := bufio.NewScanner(f)
	sc.Buffer(make([]byte, 1<<16), 1<<20)
	zones := map[string]*time.Location{}
	var locales, labels, bad int
	for n := 1; sc.Scan(); n++ {
		line := sc.Text()
		if line == "" || line[0] == '#' {
			continue
		}
		p := strings.Split(line, "\t")
		var ui *string
		if p[2] != "-" {
			ui = &p[2]
		}
		switch p[0] {
		case "C":
			locales++
			l := viewLocale(ui, p[1])
			ext := "0"
			if l.ext {
				ext = "1"
			}
			pl := "!ERROR"
			if x, ok := patternLocale(l); ok {
				pl = x.lang + "_" + x.region + "_" + x.variant
			}
			got := strings.Join([]string{l.lang, l.script, l.region, l.variant, ext, pl}, "\t")
			if want := strings.Join(p[3:], "\t"); got != want {
				bad++
				t.Errorf("line %d: locale of format %q ui %q\n got  %q\n want %q", n, p[1], p[2], got, want)
			}
		case "L":
			labels++
			at, err := strconv.ParseInt(p[4], 10, 64)
			if err != nil {
				t.Fatal(err)
			}
			loc := zones[p[5]]
			if loc == nil {
				if loc, err = time.LoadLocation(p[5]); err != nil {
					t.Fatal(err)
				}
				zones[p[5]] = loc
			}
			got, err := Label(time.Unix(at, 0), loc, p[1], p[3] == "H23", ui)
			if errors.Is(err, ErrLocale) {
				got = "!ERROR"
			} else if err != nil {
				t.Fatal(err)
			}
			if got != p[6] {
				bad++
				t.Errorf("line %d: label of format %q ui %q %s at %s in %s\n got  %q\n want %q", n, p[1], p[2], p[3], p[4], p[5], got, p[6])
			}
		default:
			t.Fatalf("line %d: unknown kind %q", n, p[0])
		}
		if bad > 20 {
			t.Fatal("too many differences")
		}
	}
	if err := sc.Err(); err != nil {
		t.Fatal(err)
	}
	if locales < 20000 || labels < 2500 {
		t.Fatalf("golden too small: %d locales, %d labels", locales, labels)
	}
}

// A format locale with a digit singleton labels as the tag before it (the JDK stops there): tl keeps its CLDR alias to fil
// and the rg override after the digit is not read (review of G4 part 3a: 471 labels of 300,000 differed, and this one was
// a 500 here).
func TestNumericSingletonLabels(t *testing.T) {
	seoul, err := time.LoadLocation("Asia/Seoul")
	if err != nil {
		t.Fatal(err)
	}
	at := time.Date(2026, 12, 24, 3, 5, 0, 0, time.UTC)
	for _, c := range [][2]string{{"tl-1-abc", "tl"}, {"sh-1-abc", "sh"}, {"en-1-ab-u-rg-gbzzzz-x-lvariant-ab", "en"}, {"en-US-1-x-u-rg-gbzzzz", "en-US"}} {
		got, err := Label(at, seoul, c[0], false, nil)
		want, err2 := Label(at, seoul, c[1], false, nil)
		if err != nil || err2 != nil || got != want {
			t.Errorf("%s: %q %v, want %q (%s) %v", c[0], got, err, want, c[1], err2)
		}
	}
}

// TestFormat: pattern parts the golden labels may not all reach.
func TestFormat(t *testing.T) {
	rec := records[rootRecord]
	z := time.Date(2026, 3, 5, 0, 7, 0, 0, time.UTC)
	for _, c := range []struct{ p, want string }{
		{"''", "'"},
		{"'o''clock' h", "o'clock 12"},
		{"y-MM-dd HH:mm", "2026-03-05 00:07"},
		{"M/d H:m", "3/5 0:7"},
		{"h:mm a", "12:07 AM"},
		{"MMM", "Mar"},
		{"y. 'gada' d. MMM", "2026. gada 5. Mar"},
	} {
		if got := format(c.p, z, rec); got != c.want {
			t.Errorf("format(%q) = %q, want %q", c.p, got, c.want)
		}
	}
	if got := hourRuns("HH 'h' mm a kk KK"); got != "h 'h' mm a h h" {
		t.Errorf("hourRuns = %q", got)
	}
}

// TestForLanguageTag: the parser on the cases the label rules depend on (each checked on JDK 17.0.19).
func TestForLanguageTag(t *testing.T) {
	for _, c := range []struct {
		tag  string
		want locale
	}{
		{"ko-KR", locale{lang: "ko", region: "KR"}},
		{"zh-hant-tw", locale{lang: "zh", script: "Hant", region: "TW"}},
		{"iw-IL", locale{lang: "he", region: "IL"}},
		{"zh-yue-HK", locale{lang: "yue", region: "HK"}},
		{"UND-us", locale{lang: "und", region: "US"}},
		{"und-US", locale{region: "US"}},
		{"art-lojban", locale{lang: "jbo"}},
		{"ZH-MIN-NAN", locale{lang: "nan"}},
		{"zh-xiang-CN", locale{lang: "zh", variant: "xiang"}},
		{"en-US-posix", locale{lang: "en", region: "US", variant: "posix"}},
		{"en-US-x-lvariant-POSIX", locale{lang: "en", region: "US", variant: "POSIX"}},
		{"no-NO-x-lvariant-NY", locale{lang: "no", region: "NO", variant: "NY"}},
		{"ja-JP-x-lvariant-JP", locale{lang: "ja", region: "JP", variant: "JP", ext: true}},
		{"en-x-foo-lvariant", locale{lang: "en", ext: true}},
		{"en-x-foo-lvariant-ab-cd", locale{lang: "en", variant: "ab_cd", ext: true}},
		{"en-a-x-lvariant-ab", locale{lang: "en"}},
		{"en-US-u-rg-GBZZZZ", locale{lang: "en", region: "US", ext: true, rg: "gbzzzz"}},
		{"en-u-attr-rg-frzzzz-rg-dezzzz", locale{lang: "en", ext: true, rg: "frzzzz"}},
		{"en-u-rg-krzzzz-u-rg-uszzzz", locale{lang: "en", ext: true, rg: "krzzzz"}},
		{"en-u-ca-gregory-rg", locale{lang: "en", ext: true}},
		{"en-u-rg-gbzzzz-abc", locale{lang: "en", ext: true, rg: "gbzzzz-abc"}},
		// A digit is no extension singleton on the JDK (isExtensionSingleton takes letters only): the parse stops at it.
		{"en-1-abc", locale{lang: "en"}},
		{"tl-1-abc", locale{lang: "tl"}},
		{"sh-1-abc", locale{lang: "sh"}},
		{"en-1-ab-u-rg-gbzzzz-x-lvariant-ab", locale{lang: "en"}},
		{"en-US-1-abc-u-rg-gbzzzz", locale{lang: "en", region: "US"}},
		{"EN-9-XYZ-x-lvariant-NY", locale{lang: "en"}},
		{"en-1", locale{lang: "en"}},
		{"en-a-bc-1-de", locale{lang: "en", ext: true}},
		{"en-u-rg-gbzzzz-1-ab", locale{lang: "en", ext: true, rg: "gbzzzz"}},
		{"en-x-1-ab", locale{lang: "en", ext: true}},
	} {
		if got := forLanguageTag(c.tag); got != c.want {
			t.Errorf("forLanguageTag(%q) = %+v, want %+v", c.tag, got, c.want)
		}
	}
}

// TestKotlinLabelsTest: the label assertions of the Kotlin LabelsTest, literally (the instant is 15:00 in Seoul and Tokyo,
// 14:00 in Taipei, 07:00 in Berlin). TestGolden holds the rest against the JDK's own output.
func TestKotlinLabelsTest(t *testing.T) {
	at := time.Date(2026, 12, 2, 6, 0, 0, 0, time.UTC)
	zone := func(name string) *time.Location {
		loc, err := time.LoadLocation(name)
		if err != nil {
			t.Fatal(err)
		}
		return loc
	}
	str := func(s string) *string { return &s }
	for _, c := range []struct {
		zone, locale string
		h23          bool
		ui           *string
		suffix       string
	}{
		{"Asia/Seoul", "ko-KR", false, nil, "(수) 오후 3:00"},
		{"Asia/Seoul", "en-US", false, nil, "(Wed) 3:00 PM"},
		{"Asia/Seoul", "ko-KR", true, nil, " 15:00"},
		{"Asia/Seoul", "en-US", true, nil, " 15:00"},
		{"Asia/Seoul", "ja-JP", true, nil, " 15:00"},
		{"Asia/Seoul", "zh-CN", true, nil, " 15:00"},
		{"Asia/Seoul", "de-DE", true, nil, " 15:00"},
		{"Asia/Tokyo", "ja-JP", false, nil, "午後3:00"},
		{"Asia/Taipei", "zh-Hant-TW", false, nil, "下午2:00"},
		{"Europe/Berlin", "de-DE", true, nil, " 07:00"},
		// Words in the UI language, formats in the format locale's region (ko + en-US → ko-US, en + ko-KR → en-KR).
		{"Asia/Seoul", "en-US", false, str("ko"), "(수) 오후 3:00"},
		{"Asia/Seoul", "ko-KR", false, str("en"), "(Wed) 3:00 PM"},
		// A well-formed tag the JDK has no data for: root patterns, the time still there.
		{"UTC", "xx-YY", true, str("xx"), "06:00"},
		{"UTC", "tlh", true, str("xx"), "06:00"},
		{"UTC", "en-150", true, str("xx"), "06:00"},
	} {
		got, err := Label(at, zone(c.zone), c.locale, c.h23, c.ui)
		if err != nil || !strings.HasSuffix(got, c.suffix) {
			t.Errorf("%s %s h23=%v ui=%v: %q %v, want …%q", c.zone, c.locale, c.h23, c.ui, got, err, c.suffix)
		}
	}
	// No UI language, or an unusable one: the format locale alone.
	for _, locale := range []string{"ko-KR", "en-US"} {
		alone, err1 := Label(at, zone("Asia/Seoul"), locale, false, nil)
		empty, err2 := Label(at, zone("Asia/Seoul"), locale, false, str(""))
		if err1 != nil || err2 != nil || alone != empty {
			t.Errorf("%s: %q %v and with an empty UI language %q %v", locale, alone, err1, empty, err2)
		}
	}
}
