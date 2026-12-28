import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.chrono.IsoChronology;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Writes internal/labels/cldr.go (the locale data of the Kotlin server's labels, read from this JDK) and
 * internal/labels/testdata/labels.golden (labels this JDK makes with the Kotlin code, for labels_test.go).
 *
 * <p>The Kotlin server's `Labels.label` (server/.../Alarms.kt:110-152) reads four things from the JDK's locale data: the
 * MEDIUM date pattern and the SHORT time pattern (with a `-u-rg-` region override), and the short month, short weekday
 * and AM/PM names. How the JDK finds them for a locale (CLDR aliases on the exact tag, ResourceBundle candidates, CLDR
 * parent locales, the zh and Norwegian special cases, adapter fallback) is not ported: this program asks the JDK for every
 * language it has data for, every script it has with that language plus one unknown script, every region that occurs in
 * its locale list plus any other region found to matter, with and without a variant or extension, and the special variants
 * — and then checks the table against the JDK's own labels on a large set of tags, built to cover the odd ones.
 *
 * <p>Run from the repository root with a JDK 17 (the Kotlin server's runtime):
 * <pre>java --add-opens java.base/java.time.format=ALL-UNNAMED --add-exports java.base/sun.util.cldr=ALL-UNNAMED \
 *     server-go/internal/labels/gen/LabelData.java write server-go/internal/labels</pre>
 * `check` instead of `write` compares the files with what this JDK makes and fails on any difference (CI parity job).
 * The --add-opens is only for emptying java.time's name cache, which otherwise keeps every locale asked (memory); the
 * --add-exports reads CLDR's parent locales and language aliases (which scripts and variants to ask for).
 */
public class LabelData {
    static final Pattern SHAPE = Pattern.compile("[A-Za-z]{2,8}(-[A-Za-z0-9]{1,8})*");
    static final Set<String> PERIOD_FIRST = Set.of("ko", "ja", "zh");
    static final Pattern HOUR = Pattern.compile("H+|h+|k+|K+");
    static final String UNKNOWN_SCRIPT = "Qaaa";

    // ------------------------------------------------------------------ the Kotlin code (Alarms.kt Labels), verbatim in Java

    static Locale ktLocale(String uiLanguage, String formatLocale) {
        Locale format = Locale.forLanguageTag(formatLocale);
        if (uiLanguage == null) return format;
        Locale ui = Locale.forLanguageTag(uiLanguage);
        if (ui.getLanguage().isEmpty()) return format;
        try {
            return new Locale.Builder().setLocale(ui).setRegion(format.getCountry()).build();
        } catch (Throwable e) {
            return format;
        }
    }

    static String ktTimePattern(Locale locale, boolean h23) {
        if (h23) return "HH:mm";
        String s = DateTimeFormatterBuilder.getLocalizedDateTimePattern(null, FormatStyle.SHORT, IsoChronology.INSTANCE, locale);
        if (s.indexOf('a') >= 0) return HOUR.matcher(s).replaceAll("h");
        return PERIOD_FIRST.contains(locale.getLanguage()) ? "ah:mm" : "h:mm a";
    }

    /** Labels.label; "!ERROR" where it throws (an rg override on a locale whose variant the Builder refuses). */
    static String ktLabel(Instant at, String zoneId, String formatLocale, boolean h23, String uiLanguage) {
        try {
            Locale locale = ktLocale(uiLanguage, formatLocale);
            ZonedDateTime zoned = at.atZone(ZoneId.of(zoneId));
            String date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(zoned);
            String weekday = DateTimeFormatter.ofPattern("EEE", locale).format(zoned);
            String time = DateTimeFormatter.ofPattern(ktTimePattern(locale, h23), locale).format(zoned);
            return date + " (" + weekday + ") " + time;
        } catch (RuntimeException e) {
            return "!ERROR";
        }
    }

    /** CalendarDataUtility.findRegionOverride (JDK 17): the region the patterns are read for, or null where it throws. */
    static Locale patternLocale(Locale l) {
        String rg = l.getUnicodeLocaleType("rg");
        if (rg != null && rg.length() == 6) {
            rg = rg.toUpperCase(Locale.ROOT);
            if (rg.charAt(0) >= 'A' && rg.charAt(0) <= 'Z' && rg.charAt(1) >= 'A' && rg.charAt(1) <= 'Z' && rg.substring(2).equals("ZZZZ")) {
                try {
                    return new Locale.Builder().setLocale(l).setRegion(rg.substring(0, 2)).build();
                } catch (RuntimeException e) {
                    return null;
                }
            }
        }
        return l;
    }

    // ------------------------------------------------------------------ one locale's data

    static final ZonedDateTime[] MONTHS = new ZonedDateTime[12], DAYS = new ZonedDateTime[7], AMPM = new ZonedDateTime[2];

    static {
        for (int i = 0; i < 12; i++) MONTHS[i] = ZonedDateTime.of(2026, i + 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);
        for (int i = 0; i < 7; i++) DAYS[i] = ZonedDateTime.of(2026, 1, 5 + i, 0, 0, 0, 0, ZoneOffset.UTC); // Monday first
        AMPM[0] = ZonedDateTime.of(2026, 1, 1, 1, 0, 0, 0, ZoneOffset.UTC);
        AMPM[1] = ZonedDateTime.of(2026, 1, 1, 13, 0, 0, 0, ZoneOffset.UTC);
    }

    /** A locale's data: date pattern, time pattern, months, weekdays, AM/PM (as java.time formats them). */
    record Rec(String date, String time, List<String> months, List<String> days, List<String> ampm) {}

    static int asked;
    static Field textCache;

    static Rec rec(Locale l) {
        if (++asked % 20000 == 0) clearTextCache();
        String date = DateTimeFormatterBuilder.getLocalizedDateTimePattern(FormatStyle.MEDIUM, null, IsoChronology.INSTANCE, l);
        String time = DateTimeFormatterBuilder.getLocalizedDateTimePattern(null, FormatStyle.SHORT, IsoChronology.INSTANCE, l);
        DateTimeFormatter m = DateTimeFormatter.ofPattern("MMM", l), e = DateTimeFormatter.ofPattern("EEE", l), a = DateTimeFormatter.ofPattern("a", l);
        List<String> months = new ArrayList<>(12), days = new ArrayList<>(7), ampm = new ArrayList<>(2);
        for (ZonedDateTime z : MONTHS) months.add(m.format(z));
        for (ZonedDateTime z : DAYS) days.add(e.format(z));
        for (ZonedDateTime z : AMPM) ampm.add(a.format(z));
        return new Rec(date, time, List.copyOf(months), List.copyOf(days), List.copyOf(ampm));
    }

    @SuppressWarnings("unchecked")
    static void clearTextCache() {
        try {
            if (textCache == null) {
                textCache = Class.forName("java.time.format.DateTimeTextProvider").getDeclaredField("CACHE");
                textCache.setAccessible(true);
            }
            ((Map<Object, Object>) textCache.get(null)).clear();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("run with --add-opens java.base/java.time.format=ALL-UNNAMED", e);
        }
    }

    // ------------------------------------------------------------------ the table

    static final List<Rec> recs = new ArrayList<>();
    static final Map<Rec, Integer> recIndex = new HashMap<>();

    static int id(Rec r) {
        return recIndex.computeIfAbsent(r, k -> { recs.add(k); return recs.size() - 1; });
    }

    /** A row: the record of every region of one (language, script, plain-or-not), as a default and the regions that differ. */
    record Row(int def, TreeMap<String, Integer> ex) {}

    static final List<Row> rows = new ArrayList<>();
    static final Map<Row, Integer> rowIndex = new HashMap<>();

    static int rowId(Row r) {
        return rowIndex.computeIfAbsent(r, k -> { rows.add(k); return rows.size() - 1; });
    }

    /** language → script ("" none, Qaaa any other) → {plain row, row with a variant or extension}. */
    static final TreeMap<String, TreeMap<String, int[]>> langs = new TreeMap<>();
    /** "language|region|variant|hasExtensions" → record, where the variant changes the data (no script). */
    static final TreeMap<String, Integer> specials = new TreeMap<>();
    static int rootRec;

    static List<String> allRegions() {
        List<String> r = new ArrayList<>();
        r.add("");
        for (char a = 'A'; a <= 'Z'; a++) for (char b = 'A'; b <= 'Z'; b++) r.add("" + a + b);
        for (int i = 0; i < 1000; i++) r.add(String.format("%03d", i));
        return r;
    }

    static Locale make(String lang, String script, String region, boolean plain) {
        Locale.Builder b = new Locale.Builder().setLanguage(lang).setScript(script).setRegion(region);
        if (!plain) b.setExtension('x', "foo");
        return b.build();
    }

    static TreeSet<String> knownLangs, scripts, regionsSeen;
    static List<String> reps;

    static void buildTable() {
        rootRec = id(rec(Locale.ROOT));
        Locale[] avail = Locale.getAvailableLocales();
        knownLangs = new TreeSet<>();
        scripts = new TreeSet<>();
        regionsSeen = new TreeSet<>(List.of("TW", "HK", "MO", "CN", "SG", "001", "150", "419"));
        Map<String, TreeSet<String>> scriptsOf = new HashMap<>(), regionsOf = new HashMap<>();
        // CLDR's own lists (sun.util.cldr.CLDRBaseLocaleDataMetaInfo, read only here): the locales whose parent is not the
        // truncated tag (root for many "language-Script" without data of their own, such as sat-Deva) and the language
        // aliases, which the JDK applies to an exact tag only (zh-xiang → hsn, but not zh-xiang-u-nu-latn).
        TreeSet<String> aliasVariants = new TreeSet<>();
        try {
            Class<?> c = Class.forName("sun.util.cldr.CLDRBaseLocaleDataMetaInfo");
            Object meta = c.getDeclaredConstructor().newInstance();
            @SuppressWarnings("unchecked") Map<Locale, String[]> parents = (Map<Locale, String[]>) c.getMethod("parentLocales").invoke(meta);
            for (String[] children : parents.values()) for (String t : children) {
                Locale l = Locale.forLanguageTag(t);
                if (!l.getScript().isEmpty()) {
                    scripts.add(l.getScript());
                    scriptsOf.computeIfAbsent(l.getLanguage(), k -> new TreeSet<>()).add(l.getScript());
                }
            }
            @SuppressWarnings("unchecked") Map<String, String> aliases = (Map<String, String>) c.getMethod("getLanguageAliasMap").invoke(meta);
            for (String k : aliases.keySet()) {
                String[] p = k.split("-");
                if (p.length == 2 && p[1].length() >= 5 && p[1].length() <= 8) aliasVariants.add(p[0] + "-" + p[1]);
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("run with --add-exports java.base/sun.util.cldr=ALL-UNNAMED", e);
        }
        for (Locale l : avail) {
            if (l.getLanguage().isEmpty()) continue;
            knownLangs.add(l.getLanguage());
            if (!l.getScript().isEmpty()) {
                scripts.add(l.getScript());
                scriptsOf.computeIfAbsent(l.getLanguage(), k -> new TreeSet<>()).add(l.getScript());
            }
            if (!l.getCountry().isEmpty()) {
                regionsSeen.add(l.getCountry());
                regionsOf.computeIfAbsent(l.getLanguage(), k -> new TreeSet<>()).add(l.getCountry());
            }
        }
        // Languages the JDK has data for under another name (CLDR aliases such as tl → fil): every 2- and 3-letter code.
        for (char a = 'a'; a <= 'z'; a++) for (char b = 'a'; b <= 'z'; b++) {
            probeLang("" + a + b);
            for (char c = 'a'; c <= 'z'; c++) probeLang("" + a + b + c);
        }
        // Regions: the ones of the locale list, plus every region that changes a language's plain row (a full scan).
        List<String> all = allRegions();
        reps = new ArrayList<>();
        for (String r : List.of("AA", "QM", "QZ", "XA", "XB", "ZZ", "000", "999", "123", "555")) if (!regionsSeen.contains(r)) reps.add(r);
        for (String lang : knownLangs) {
            int def = id(rec(make(lang, "", reps.get(0), true)));
            for (String r : all) {
                if (!r.isEmpty() && id(rec(make(lang, "", r, true))) != def) regionsSeen.add(r);
            }
        }
        for (String lang : knownLangs) {
            TreeMap<String, int[]> byScript = new TreeMap<>();
            List<String> ss = new ArrayList<>();
            ss.add("");
            ss.addAll(scriptsOf.getOrDefault(lang, new TreeSet<>()));
            ss.add(UNKNOWN_SCRIPT);
            for (String s : ss) byScript.put(s, new int[] {row(lang, s, true), row(lang, s, false)});
            langs.put(lang, byScript);
            // Variants: the ones the JDK or CLDR treats apart (no_NO_NY, ja_JP_JP, th_TH_TH, the CLDR alias keys with a
            // variant, the CLDR variant locales), in the cases a tag can give, against the row with a variant.
            TreeSet<String> rs = new TreeSet<>(regionsOf.getOrDefault(lang, new TreeSet<>()));
            rs.add("");
            rs.add("NO");
            rs.add(reps.get(0));
            List<String> vs = new ArrayList<>(List.of("NY", "ny", "Ny", "JP", "jp", "TH", "th", "POSIX", "posix", "VALENCIA", "valencia", "abcde", "1901"));
            for (String av : aliasVariants) {
                String[] p = av.split("-");
                if (!Locale.forLanguageTag(p[0]).getLanguage().equals(lang)) continue;
                vs.add(p[1].toLowerCase(Locale.ROOT));
                vs.add(p[1].toUpperCase(Locale.ROOT));
                vs.add(Character.toUpperCase(p[1].charAt(0)) + p[1].substring(1).toLowerCase(Locale.ROOT));
            }
            Row row = rows.get(byScript.get("")[1]);
            for (String r : rs) {
                String pre = lang + (r.isEmpty() ? "" : "-" + r);
                for (String v : vs) {
                    for (boolean ext : new boolean[] {false, true}) {
                        Locale l = Locale.forLanguageTag(pre + (ext ? "-x-foo" : "-x") + "-lvariant-" + v);
                        if (!l.getLanguage().equals(lang) || !l.getCountry().equals(r) || !l.getVariant().equals(v) || l.hasExtensions() != (ext || compat(l))) continue;
                        int got = id(rec(l));
                        if (got != row.ex.getOrDefault(r, row.def)) specials.put(lang + "|" + r + "|" + v + "|" + (l.hasExtensions() ? 1 : 0), got);
                        // A regular variant subtag (5-8 characters, or a digit and 3) gives the same locale; ask that way too.
                        Locale l2 = Locale.forLanguageTag(pre + "-" + v + (ext ? "-x-foo" : ""));
                        if (l2.equals(l) && id(rec(l2)) != got) throw new IllegalStateException("variant " + l + " differs by tag form");
                    }
                }
            }
        }
    }

    /** ja_JP_JP and th_TH_TH get a Unicode extension from Locale itself (getCompatibilityExtensions). */
    static boolean compat(Locale l) {
        return l.getScript().isEmpty() && (l.getLanguage().equals("ja") && l.getCountry().equals("JP") && l.getVariant().equals("JP")
            || l.getLanguage().equals("th") && l.getCountry().equals("TH") && l.getVariant().equals("TH"));
    }

    static void probeLang(String code) {
        Locale l = Locale.forLanguageTag(code);
        if (id(rec(l)) != rootRec) knownLangs.add(l.getLanguage());
    }

    static int row(String lang, String script, boolean plain) {
        int def = id(rec(make(lang, script, reps.get(0), plain)));
        for (String r : reps) {
            int got = id(rec(make(lang, script, r, plain)));
            if (got != def) throw new IllegalStateException("no single default region for " + make(lang, script, r, plain));
        }
        TreeMap<String, Integer> ex = new TreeMap<>();
        int none = id(rec(make(lang, script, "", plain)));
        if (none != def) ex.put("", none);
        for (String r : regionsSeen) {
            int got = id(rec(make(lang, script, r, plain)));
            if (got != def) ex.put(r, got);
        }
        return rowId(new Row(def, ex));
    }

    // ------------------------------------------------------------------ the model (what labels.go does), checked here

    static int model(Locale l) {
        String lang = l.getLanguage(), script = l.getScript(), region = l.getCountry(), variant = l.getVariant();
        if (script.isEmpty()) {
            Integer sp = specials.get(lang + "|" + region + "|" + variant + "|" + (l.hasExtensions() ? 1 : 0));
            if (sp != null) return sp;
        }
        TreeMap<String, int[]> byScript = langs.get(lang);
        if (byScript == null) return rootRec;
        int[] pair = byScript.get(script.isEmpty() ? "" : byScript.containsKey(script) ? script : UNKNOWN_SCRIPT);
        Row row = rows.get(pair[variant.isEmpty() && !l.hasExtensions() ? 0 : 1]);
        return row.ex.getOrDefault(region, row.def);
    }

    static String modelLabel(Instant at, String zoneId, String formatLocale, boolean h23, String uiLanguage) {
        Locale locale = ktLocale(uiLanguage, formatLocale);
        Locale pl = patternLocale(locale);
        if (pl == null) return "!ERROR";
        Rec names = recs.get(model(locale)), patterns = recs.get(model(pl));
        ZonedDateTime z = at.atZone(ZoneId.of(zoneId));
        String time;
        if (h23) time = "HH:mm";
        else if (patterns.time.indexOf('a') >= 0) time = HOUR.matcher(patterns.time).replaceAll("h");
        else time = PERIOD_FIRST.contains(locale.getLanguage()) ? "ah:mm" : "h:mm a";
        return format(patterns.date, z, names) + " (" + names.days.get(z.getDayOfWeek().getValue() - 1) + ") " + format(time, z, names);
    }

    /** The pattern letters the patterns use (checked: anything else fails), as DateTimeFormatterBuilder.appendPattern reads them. */
    static String format(String p, ZonedDateTime z, Rec names) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < p.length()) {
            char c = p.charAt(i);
            if (c == '\'') {
                int j = i + 1;
                StringBuilder lit = new StringBuilder();
                for (;;) {
                    if (j >= p.length()) throw new IllegalStateException("unclosed quote: " + p);
                    if (p.charAt(j) == '\'') {
                        if (j + 1 < p.length() && p.charAt(j + 1) == '\'') { lit.append('\''); j += 2; continue; }
                        break;
                    }
                    lit.append(p.charAt(j++));
                }
                out.append(j == i + 1 ? "'" : lit);
                i = j + 1;
                continue;
            }
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) {
                int j = i;
                while (j < p.length() && p.charAt(j) == c) j++;
                int n = j - i;
                switch (c + ":" + n) {
                    case "y:1" -> out.append(z.getYear());
                    case "M:1" -> out.append(z.getMonthValue());
                    case "M:2" -> out.append(String.format("%02d", z.getMonthValue()));
                    case "M:3" -> out.append(names.months.get(z.getMonthValue() - 1));
                    case "d:1" -> out.append(z.getDayOfMonth());
                    case "d:2" -> out.append(String.format("%02d", z.getDayOfMonth()));
                    case "a:1" -> out.append(names.ampm.get(z.getHour() < 12 ? 0 : 1));
                    case "h:1" -> out.append(z.getHour() % 12 == 0 ? 12 : z.getHour() % 12);
                    case "H:1" -> out.append(z.getHour());
                    case "H:2" -> out.append(String.format("%02d", z.getHour()));
                    case "m:1" -> out.append(z.getMinute());
                    case "m:2" -> out.append(String.format("%02d", z.getMinute()));
                    default -> throw new IllegalStateException("pattern letter " + c + " x" + n + " in " + p);
                }
                i = j;
                continue;
            }
            if ("[]{}#".indexOf(c) >= 0) throw new IllegalStateException("reserved character in " + p);
            out.append(c);
            i++;
        }
        return out.toString();
    }

    // ------------------------------------------------------------------ tags to check against

    static final String[] LEGACY_TAGS = {"art-lojban", "cel-gaulish", "en-GB-oed", "no-bok", "no-nyn", "sgn-BE-FR", "sgn-BE-NL",
        "sgn-CH-DE", "zh-guoyu", "zh-hakka", "zh-min", "zh-min-nan", "zh-xiang", "ART-LOJBAN", "Zh-Min-Nan", "NO-BOK"};
    static final String[] ALIAS_LIKE = {"tl", "sh", "mo", "iw", "in", "ji", "jw", "cnr", "drh", "drw", "adp", "scc", "scr", "tnf",
        "sgn", "hy", "aa", "zh", "no", "nb", "nn", "sr", "pa", "uz", "az", "ja", "th", "ko", "en", "es", "pt", "de", "fr", "yue", "cmn"};
    static final String[] SHIPPED_UI = {"ko", "en", "ja", "zh-Hans", "zh-Hant", "es", "de", "fr"};
    static final String[] ZONES = {"Asia/Seoul", "UTC", "America/New_York", "Europe/Berlin", "Asia/Kolkata", "Australia/Sydney"};

    /** Locale-only golden lines after the labelled ones. */
    static final int LOCALE_LINES = 20_000;

    static String pick(Random r, String[] a) { return a[r.nextInt(a.length)]; }

    static <T> T pick(Random r, List<T> a) { return a.get(r.nextInt(a.size())); }

    static String caseMix(Random r, String s) {
        return switch (r.nextInt(6)) {
            case 0 -> s.toUpperCase(Locale.ROOT);
            case 1 -> s.toLowerCase(Locale.ROOT);
            case 2 -> s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1).toLowerCase(Locale.ROOT);
            default -> s;
        };
    }

    static String alpha(Random r, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) b.append((char) ('a' + r.nextInt(26)));
        return b.toString();
    }

    static String digits(Random r, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) b.append((char) ('0' + r.nextInt(10)));
        return b.toString();
    }

    static String alnum(Random r, int n) {
        String cs = "abcdefghijklmnopqrstuvwxyz0123456789";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) b.append(cs.charAt(r.nextInt(cs.length())));
        return b.toString();
    }

    static String region(Random r, List<String> seen) {
        return switch (r.nextInt(5)) {
            case 0, 1 -> pick(r, seen);
            case 2 -> alpha(r, 2).toUpperCase(Locale.ROOT);
            case 3 -> pick(r, new String[] {"TW", "HK", "MO", "CN", "SG", "001", "150", "419", "NO", "US", "GB", "KR", "JP", "ES", "ME"});
            default -> String.format("%03d", r.nextInt(1000));
        };
    }

    /** One to five subtags of random shapes: singletons (letters, x, digits), alphanumerics of 1-8, digits, letters. */
    static String subtags(Random r) {
        StringBuilder b = new StringBuilder();
        for (int n = 1 + r.nextInt(5); n > 0; n--) {
            b.append('-').append(switch (r.nextInt(8)) {
                case 0 -> String.valueOf((char) ('0' + r.nextInt(10)));
                case 1 -> pick(r, new String[] {"u", "a", "t", "x", "X", "U"});
                case 2 -> alpha(r, 1);
                case 3 -> pick(r, new String[] {"rg", "gbzzzz", "lvariant", "ca", "japanese", "1901", "posix"});
                case 4 -> digits(r, 1 + r.nextInt(4));
                case 5 -> alpha(r, 2 + r.nextInt(7));
                default -> alnum(r, 1 + r.nextInt(8));
            });
        }
        return b.toString();
    }

    static String tag(Random r, boolean format, List<String> langList, List<String> scriptList, List<String> regionList) {
        for (;;) {
            StringBuilder b = new StringBuilder();
            int k = r.nextInt(100);
            if (k < 4) {
                b.append(pick(r, LEGACY_TAGS));
                if (r.nextInt(3) == 0) b.append('-').append(region(r, regionList));
            } else {
                if (k < 55) b.append(caseMix(r, pick(r, langList)));
                else if (k < 72) b.append(caseMix(r, pick(r, ALIAS_LIKE)));
                else if (k < 82) b.append(alpha(r, 2 + r.nextInt(2)));
                else if (k < 86) b.append(alpha(r, 4 + r.nextInt(5)));
                else if (k < 90) b.append(pick(r, new String[] {"und", "UND", "Und"}));
                else b.append(pick(r, SHIPPED_UI));
                int e = r.nextInt(100);
                if (e < 4) b.append('-').append(caseMix(r, pick(r, new String[] {"yue", "cmn", "nan", "hak", "abc"})));
                if (e < 1) b.append('-').append(alpha(r, 3)).append('-').append(alpha(r, 3));
                if (r.nextInt(100) < 30) b.append('-').append(caseMix(r, r.nextInt(5) == 0 ? alpha(r, 4) : pick(r, scriptList)));
                if (r.nextInt(100) < 65) b.append('-').append(caseMix(r, region(r, regionList)));
                if (r.nextInt(100) < 8) b.append('-').append(caseMix(r, pick(r, new String[] {"posix", "valencia", "1901", "arevmda", "arevela",
                    "saaho", "heploc", alnum(r, 5 + r.nextInt(4)), r.nextInt(10) + alnum(r, 3)})));
                int x = r.nextInt(100);
                if (x < 12) {
                    String rg = switch (r.nextInt(6)) {
                        case 0, 1, 2 -> region(r, regionList).replaceAll("[0-9]", "") + "zzzz";
                        case 3 -> "001zzz";
                        case 4 -> alpha(r, 2) + alpha(r, 4);
                        default -> pick(r, new String[] {"usca", "gbsct", "zzzzzz", "a1zzzz"});
                    };
                    b.append("-u-rg-").append(caseMix(r, rg));
                } else if (x < 20) {
                    b.append('-').append(pick(r, new String[] {"u-ca-japanese", "u-nu-latn", "u-nu-thai", "a-bcd", "u-attr-rg-frzzzz",
                        "u-rg-gbzzzz-ca-gregory", "u-ca-gregory-rg-dezzzz", "u-rg", "u-rg-gbzzzz-rg-frzzzz", "u-co-phonebk", "t-ja",
                        "u-rg-gbzzzz-a-bcd", "a-bcd-u-rg-jpzzzz", "u-rg-krzzzz-u-rg-uszzzz", "U-RG-GBZZZZ", "u-RG-dezzzz"}));
                }
                if (r.nextInt(100) < 10) b.append('-').append(pick(r, new String[] {"x-foo", "x-lvariant-NY", "x-lvariant-JP", "x-lvariant-TH",
                    "x-lvariant-POSIX", "x-lvariant-ab", "x-lvariant-ny", "x-foo-lvariant-bar", "x-a", "X-LVARIANT-NY", "x-lvariant-abc-de"}));
                // Subtags of any shape in any order, digit singletons among them (the JDK takes only letters as singletons:
                // review of G4 part 3a), so the golden's locale lines catch a parser that reads past where the JDK stops.
                if (r.nextInt(100) < 15) b.append(subtags(r));
            }
            String t = b.toString();
            if (t.length() < 2 || t.length() > 35 || !SHAPE.matcher(t).matches()) continue;
            if (format && Locale.forLanguageTag(t).getLanguage().isEmpty()) continue;
            return t;
        }
    }

    // ------------------------------------------------------------------ check and write

    record Case(String format, String ui, boolean h23, long at, String zone) {}

    static String locLine(Case c) {
        Locale l = ktLocale(c.ui, c.format);
        Locale pl = patternLocale(l);
        return String.join("\t", "C", c.format, c.ui == null ? "-" : c.ui, l.getLanguage(), l.getScript(), l.getCountry(), l.getVariant(),
            l.hasExtensions() ? "1" : "0", pl == null ? "!ERROR" : pl.getLanguage() + "_" + pl.getCountry() + "_" + pl.getVariant());
    }

    static String labelLine(Case c) {
        return String.join("\t", "L", c.format, c.ui == null ? "-" : c.ui, c.h23 ? "H23" : "H12", Long.toString(c.at), c.zone,
            ktLabel(Instant.ofEpochSecond(c.at), c.zone, c.format, c.h23, c.ui));
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 2 || !(args[0].equals("write") || args[0].equals("check"))) {
            System.err.println("usage: LabelData write|check <server-go/internal/labels>");
            System.exit(2);
        }
        Path dir = Path.of(args[1]);
        long t0 = System.nanoTime();
        buildTable();
        System.err.printf("table: %d languages, %d records, %d rows, %d regions, %d specials (%d s)%n", langs.size(), recs.size(), rows.size(),
            regionsSeen.size(), specials.size(), (System.nanoTime() - t0) / 1_000_000_000);

        List<String> langList = new ArrayList<>(knownLangs), scriptList = new ArrayList<>(scripts), regionList = new ArrayList<>(regionsSeen);
        Random r = new Random(20261228L);
        List<Case> cases = new ArrayList<>();
        TreeSet<String> availTags = new TreeSet<>();
        for (Locale l : Locale.getAvailableLocales()) if (!l.getLanguage().isEmpty()) availTags.add(l.toLanguageTag());
        int n = 0;
        for (String t : availTags) cases.add(new Case(t, null, n++ % 2 == 1, 1767225600L + r.nextInt(3 * 365 * 86400), pick(r, ZONES)));
        int plainCases = cases.size();
        for (String ui : SHIPPED_UI) for (int i = 0; i < 50; i++)
            cases.add(new Case(tag(r, true, langList, scriptList, regionList), ui, r.nextBoolean(), 1767225600L + r.nextInt(3 * 365 * 86400), pick(r, ZONES)));
        int golden = cases.size() + 1600;
        while (cases.size() < 200_000) {
            String ui = switch (r.nextInt(4)) {
                case 0 -> null;
                case 1 -> pick(r, SHIPPED_UI);
                default -> tag(r, false, langList, scriptList, regionList);
            };
            cases.add(new Case(tag(r, true, langList, scriptList, regionList), ui, r.nextBoolean(), 1577836800L + r.nextInt(15 * 365 * 86400), pick(r, ZONES)));
        }
        int bad = 0, i = 0;
        for (Case c : cases) {
            if (++i % 20000 == 0) clearTextCache();
            String want = ktLabel(Instant.ofEpochSecond(c.at), c.zone, c.format, c.h23, c.ui);
            String got = modelLabel(Instant.ofEpochSecond(c.at), c.zone, c.format, c.h23, c.ui);
            if (!want.equals(got) && bad++ < 30) System.err.println("MISMATCH " + c + "\n  jdk   " + want + "\n  table " + got);
        }
        if (bad > 0) throw new IllegalStateException(bad + " of " + cases.size() + " labels differ from the table");
        System.err.printf("checked %d labels against the table (%d s)%n", cases.size(), (System.nanoTime() - t0) / 1_000_000_000);

        StringBuilder g = new StringBuilder();
        g.append("# Labels this JDK makes with the Kotlin code (Alarms.kt Labels), written by gen/LabelData.java; labels_test.go reads it.\n");
        g.append("# C format ui language script region variant hasExtensions patternLocale(language_region_variant) | L format ui hourCycle epochSecond zone label\n");
        for (int k = 0; k < golden; k++) {
            if (k >= plainCases) g.append(locLine(cases.get(k))).append('\n');
            g.append(labelLine(cases.get(k))).append('\n');
        }
        // The locale alone (no label) of the next LOCALE_LINES generated pairs: the Go port of forLanguageTag, Locale.Builder
        // and findRegionOverride checked on far more tags than the labels are.
        for (int k = golden; k < golden + LOCALE_LINES; k++) g.append(locLine(cases.get(k))).append('\n');
        String table = goTable();
        if (args[0].equals("write")) {
            Files.createDirectories(dir.resolve("testdata"));
            Files.writeString(dir.resolve("cldr.go"), table, StandardCharsets.UTF_8);
            Files.writeString(dir.resolve("testdata/labels.golden"), g.toString(), StandardCharsets.UTF_8);
        } else {
            boolean same = table.equals(Files.readString(dir.resolve("cldr.go"), StandardCharsets.UTF_8))
                && g.toString().equals(Files.readString(dir.resolve("testdata/labels.golden"), StandardCharsets.UTF_8));
            if (!same) {
                System.err.println("cldr.go or testdata/labels.golden is not what this JDK makes (" + System.getProperty("java.runtime.version") + ")");
                System.exit(1);
            }
        }
        System.err.printf("done on %s (%d s)%n", System.getProperty("java.runtime.version"), (System.nanoTime() - t0) / 1_000_000_000);
    }

    static String q(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == '"' || cp == '\\') b.append('\\').appendCodePoint(cp);
            else if (cp < 0x20 || cp == 0x7f || (cp >= 0x80 && (Character.getType(cp) == Character.FORMAT || Character.isWhitespace(cp) || Character.isSpaceChar(cp))))
                b.append(cp > 0xffff ? String.format("\\U%08x", cp) : String.format("\\u%04x", cp));
            else b.appendCodePoint(cp);
        }
        return b.append('"').toString();
    }

    static <T> String pool(String name, String type, List<T> items, java.util.function.Function<T, String> lit) {
        StringBuilder b = new StringBuilder("var " + name + " = [...]" + type + "{\n");
        for (T t : items) b.append('\t').append(lit.apply(t)).append(",\n");
        return b.append("}\n\n").toString();
    }

    static String goTable() {
        List<String> dates = new ArrayList<>(new LinkedHashSet<>(recs.stream().map(Rec::date).toList()));
        List<String> times = new ArrayList<>(new LinkedHashSet<>(recs.stream().map(Rec::time).toList()));
        List<List<String>> months = new ArrayList<>(new LinkedHashSet<>(recs.stream().map(Rec::months).toList()));
        List<List<String>> days = new ArrayList<>(new LinkedHashSet<>(recs.stream().map(Rec::days).toList()));
        List<List<String>> ampms = new ArrayList<>(new LinkedHashSet<>(recs.stream().map(Rec::ampm).toList()));
        java.util.function.Function<List<String>, String> arr = l -> "{" + String.join(", ", l.stream().map(LabelData::q).toList()) + "}";
        StringBuilder b = new StringBuilder();
        b.append("// Code generated by gen/LabelData.java from the JDK 17 locale data (CLDR provider); DO NOT EDIT.\n\npackage labels\n\n");
        b.append(pool("datePatterns", "string", dates, LabelData::q));
        b.append(pool("timePatterns", "string", times, LabelData::q));
        b.append(pool("monthNames", "[12]string", months, arr));
        b.append(pool("dayNames", "[7]string", days, arr));
        b.append(pool("ampmNames", "[2]string", ampms, arr));
        b.append(pool("records", "record", recs, x -> String.format("{%d, %d, %d, %d, %d}", dates.indexOf(x.date), times.indexOf(x.time),
            months.indexOf(x.months), days.indexOf(x.days), ampms.indexOf(x.ampm))));
        b.append("const rootRecord = ").append(rootRec).append("\n\n");
        b.append(pool("rows", "row", rows, x -> {
            StringBuilder e = new StringBuilder();
            x.ex.forEach((k, v) -> e.append(e.length() == 0 ? "" : ", ").append(q(k)).append(": ").append(v));
            return "{" + x.def + ", map[string]uint16{" + e + "}}";
        }));
        b.append("// languageRows: a language, a script (\"\" none, Qaaa any other), its plain row and its row with a variant or extension.\n");
        b.append("var languageRows = [...]languageRow{\n");
        langs.forEach((lang, byScript) -> byScript.forEach((sc, p) ->
            b.append("\t{").append(q(lang)).append(", ").append(q(sc)).append(", ").append(p[0]).append(", ").append(p[1]).append("},\n")));
        b.append("}\n\n");
        b.append("var specialRows = [...]specialRow{\n");
        specials.forEach((k, v) -> {
            String[] p = k.split("\\|", -1);
            b.append("\t{special{").append(q(p[0])).append(", ").append(q(p[1])).append(", ").append(q(p[2])).append(", ").append(p[3].equals("1")).append("}, ").append(v).append("},\n");
        });
        b.append("}\n");
        return b.toString();
    }
}
