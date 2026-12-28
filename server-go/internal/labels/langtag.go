package labels

import "strings"

// locale is what the label rules read of a java.util.Locale: its base fields as the JDK normalizes them (language lower
// case with the withdrawn ISO codes replaced, script title case, region upper case, variant as written), whether it has
// extensions (Locale.hasExtensions), and the type of its Unicode "rg" keyword ("" when there is none).
type locale struct {
	lang, script, region, variant string
	ext                           bool
	rg                            string
}

// legacy is JDK 17 LanguageTag.LEGACY: a whole tag (lower-cased) is parsed as its preferred value instead.
var legacy = map[string]string{
	"art-lojban": "jbo", "cel-gaulish": "xtg-x-cel-gaulish", "en-gb-oed": "en-GB-x-oed", "i-ami": "ami", "i-bnn": "bnn",
	"i-default": "en-x-i-default", "i-enochian": "und-x-i-enochian", "i-hak": "hak", "i-klingon": "tlh", "i-lux": "lb",
	"i-mingo": "see-x-i-mingo", "i-navajo": "nv", "i-pwn": "pwn", "i-tao": "tao", "i-tay": "tay", "i-tsu": "tsu",
	"no-bok": "nb", "no-nyn": "nn", "sgn-be-fr": "sfb", "sgn-be-nl": "vgt", "sgn-ch-de": "sgg", "zh-guoyu": "cmn",
	"zh-hakka": "hak", "zh-min": "nan-x-zh-min", "zh-min-nan": "nan", "zh-xiang": "hsn",
}

// oldCodes is BaseLocale.convertOldISOCodes since JDK 17: the withdrawn ISO 639 codes become the current ones.
var oldCodes = map[string]string{"iw": "he", "ji": "yi", "in": "id"}

// forLanguageTag is java.util.Locale.forLanguageTag on JDK 17: LanguageTag.parse (well-formed subtags in order, stopping
// at the first that does not fit), InternalLocaleBuilder.setLanguageTag/getBaseLocale/getLocaleExtensions (the first
// extlang as the language, "und" dropped case-sensitively, the first duplicate extension singleton kept, the Unicode
// extension's attributes then keywords with later duplicates ignored, private-use subtags after "lvariant" appended to the
// variant) and the ja_JP_JP/th_TH_TH compatibility extensions.
func forLanguageTag(tag string) locale {
	src := tag
	if pref, ok := legacy[strings.ToLower(tag)]; ok {
		src = pref
	}
	toks := strings.Split(src, "-")
	i := 0
	var lang, script, region string
	var extlangs, variants, exts []string
	failed := false
	if i < len(toks) && isLanguage(toks[i]) {
		lang = toks[i]
		i++
		for i < len(toks) && len(extlangs) < 3 && isAlpha(toks[i], 3, 3) {
			extlangs = append(extlangs, toks[i])
			i++
		}
		if i < len(toks) && isAlpha(toks[i], 4, 4) {
			script = toks[i]
			i++
		}
		if i < len(toks) && isRegion(toks[i]) {
			region = toks[i]
			i++
		}
		for i < len(toks) && isVariant(toks[i]) {
			variants = append(variants, toks[i])
			i++
		}
		for i < len(toks) && isSingleton(toks[i]) {
			singleton := toks[i]
			i++
			start := i
			for i < len(toks) && isAlnum(toks[i], 2, 8) {
				i++
			}
			if i == start {
				failed = true // "Incomplete extension": parsing stops, the private use is not read either
				break
			}
			exts = append(exts, singleton+"-"+strings.Join(toks[start:i], "-"))
		}
	}
	private := ""
	if !failed && i < len(toks) && strings.EqualFold(toks[i], "x") {
		i++
		start := i
		for i < len(toks) && isAlnum(toks[i], 1, 8) {
			i++
		}
		if i > start {
			private = strings.Join(toks[start:i], "-")
		}
	}

	l := locale{script: titleCase(script), region: strings.ToUpper(region), variant: strings.Join(variants, "_")}
	switch {
	case len(extlangs) > 0:
		l.lang = extlangs[0]
	case lang != "und":
		l.lang = lang
	}
	l.lang = strings.ToLower(l.lang)
	if n, ok := oldCodes[l.lang]; ok {
		l.lang = n
	}

	seen := map[byte]bool{}
	for _, e := range exts {
		key := lower(e[0])
		if seen[key] {
			continue
		}
		seen[key] = true
		l.ext = true // a Unicode extension always leaves an attribute or a keyword; any other is kept as it is
		if key == 'u' {
			l.rg = unicodeRG(e[2:])
		}
	}
	if private != "" {
		// getBaseLocale: the subtags after the first "lvariant" join the variant; getLocaleExtensions keeps the private use
		// before it (none if "lvariant" came first) — only when something follows "lvariant".
		ps := strings.Split(private, "-")
		cut := -1
		for k := 0; k+1 < len(ps); k++ {
			if strings.EqualFold(ps[k], "lvariant") {
				cut = k
				break
			}
		}
		if cut == -1 {
			l.ext = true
		} else {
			v := strings.Join(ps[cut+1:], "_")
			if l.variant != "" {
				l.variant += "_" + v
			} else {
				l.variant = v
			}
			if cut > 0 {
				l.ext = true
			}
		}
	}
	if !l.ext && l.variant != "" && l.script == "" &&
		(l.lang == "ja" && l.region == "JP" && l.variant == "JP" || l.lang == "th" && l.region == "TH" && l.variant == "TH") {
		l.ext = true // Locale.getCompatibilityExtensions: u-ca-japanese, u-nu-thai
	}
	return l
}

// unicodeRG is the "rg" type InternalLocaleBuilder.setUnicodeLocaleExtension leaves for a Unicode extension's subtags:
// attributes (3-8 characters) first, then keywords (a 2-character key and the 3-8 character subtags after it), a key seen
// again ignored with its type; the type lower-cased (LocaleExtensions).
func unicodeRG(subtags string) string {
	toks := strings.Split(subtags, "-")
	i := 0
	for i < len(toks) && isAlnum(toks[i], 3, 8) {
		i++
	}
	keys := map[string]string{}
	key, typ := "", []string(nil)
	emit := func() {
		if key != "" {
			keys[key] = strings.Join(typ, "-")
		}
	}
	for ; i < len(toks); i++ {
		t := toks[i]
		switch {
		case len(t) == 2 && isAlnum(t, 2, 2):
			emit()
			k := strings.ToLower(t)
			if _, dup := keys[k]; dup {
				key = ""
			} else {
				key = k
			}
			typ = nil
		case key != "":
			typ = append(typ, t)
		}
	}
	emit()
	return strings.ToLower(keys["rg"])
}

// withRegion is Locale.Builder().setLocale(l).setRegion(region).build(): setLocale's backward-compatibility cases
// (ja_JP_JP and th_TH_TH lose the variant, no_NO_NY becomes nn) and its refusal of a variant that is not well-formed
// (false: IllformedLocaleException), then the region replaced; the extensions stay.
func withRegion(l locale, region string) (locale, bool) {
	switch {
	case l.lang == "ja" && l.region == "JP" && l.variant == "JP", l.lang == "th" && l.region == "TH" && l.variant == "TH":
		l.variant = ""
	case l.lang == "no" && l.region == "NO" && l.variant == "NY":
		l.lang, l.variant = "nn", ""
	}
	if l.lang != "" && !isLanguage(l.lang) || l.script != "" && !isAlpha(l.script, 4, 4) || l.region != "" && !isRegion(l.region) {
		return locale{}, false
	}
	if l.variant != "" {
		for _, v := range strings.Split(l.variant, "_") {
			if !isVariant(v) {
				return locale{}, false
			}
		}
	}
	l.region = region
	return l, true
}

func isLanguage(s string) bool { return isAlpha(s, 2, 8) }

func isRegion(s string) bool { return isAlpha(s, 2, 2) || len(s) == 3 && isDigits(s) }

// isVariant: 5-8 alphanumerics, or a digit and 3 alphanumerics.
func isVariant(s string) bool {
	return isAlnum(s, 5, 8) || len(s) == 4 && s[0] >= '0' && s[0] <= '9' && isAlnum(s, 4, 4)
}

// isSingleton is LanguageTag.isExtensionSingleton on JDK 17: one letter other than x. BCP 47 also allows a digit, but the
// JDK takes letters only, so a digit stops the parse there (en-1-abc is en).
func isSingleton(s string) bool { return len(s) == 1 && isAlpha(s, 1, 1) && lower(s[0]) != 'x' }

func isAlpha(s string, min, max int) bool {
	if len(s) < min || len(s) > max {
		return false
	}
	for i := 0; i < len(s); i++ {
		if c := lower(s[i]); c < 'a' || c > 'z' {
			return false
		}
	}
	return true
}

func isAlnum(s string, min, max int) bool {
	if len(s) < min || len(s) > max {
		return false
	}
	for i := 0; i < len(s); i++ {
		if c := lower(s[i]); (c < 'a' || c > 'z') && (c < '0' || c > '9') {
			return false
		}
	}
	return true
}

func isDigits(s string) bool {
	for i := 0; i < len(s); i++ {
		if s[i] < '0' || s[i] > '9' {
			return false
		}
	}
	return true
}

func lower(c byte) byte {
	if c >= 'A' && c <= 'Z' {
		return c + 'a' - 'A'
	}
	return c
}

func titleCase(s string) string {
	if s == "" {
		return s
	}
	return strings.ToUpper(s[:1]) + strings.ToLower(s[1:])
}
