// P4 UI contract generator (m4-m5-plan P4, 2.3): ui-contract/tokens.json and ui-contract/i18n/strings.json (key → ko/en),
// the single source shared with web, become LarmuTokens.kt, LarmuStringArgs.kt, LarmuText.kt (named-argument builders) and
// Compose MP values{,-ko}/strings.xml (with <plurals> for keys that have a `.one` form).
// Other languages (docs/i18n-plan.md 2.1–2.3): ui-contract/i18n/languages.json lists them and l10n/<id>.json holds their
// translations; each becomes values-<dir>/strings.xml for its Compose directories with only the keys translated from the
// current en text (everything else falls back to values/, en), and LarmuLanguages.kt carries the list. Only shipped
// languages are generated unless -Plarmu.i18n.drafts=true (a draft must not show to anyone whose system language it is).
// Output is deterministic (sorted keys, fixed formatting, no timestamps). The task fails instead of generating when a
// key lacks ko or en, placeholders differ, a key cannot become a resource name, {app} is left in, or a name collides
// with the engine strings that stay in androidApp res/values*, a translation is malformed, or a shipped language has
// missing or stale keys (unless languages.json allows it). ui-contract/scripts/strings.mjs checks the same rules.
import groovy.json.JsonSlurper
import java.math.BigDecimal
import java.math.RoundingMode
import java.security.MessageDigest

abstract class GenerateUiContract : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.RELATIVE) abstract val tokens: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.RELATIVE) abstract val strings: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.RELATIVE) abstract val languages: RegularFileProperty
    /** ui-contract/i18n/l10n/<id>.json, one per translated language. */
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val translations: ConfigurableFileCollection
    /** -Plarmu.i18n.drafts=true: draft languages are generated and offered too (development builds only). */
    @get:Input abstract val includeDrafts: Property<Boolean>
    /**
     * A release build (a requested task names Release or bundle): languages.json `allowStale` is refused — a shipped language
     * goes out only fully translated from the current en text (ui-contract/README 번역 3).
     */
    @get:Input abstract val release: Property<Boolean>
    /** androidApp res/values(-ko)/strings.xml: engine notification and ringing Activity strings keep living there. */
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val engineStrings: ConfigurableFileCollection
    @get:OutputDirectory abstract val kotlinDir: DirectoryProperty
    @get:OutputDirectory abstract val resourcesDir: DirectoryProperty
    /**
     * The exact strings.json, languages.json and l10n/ bytes this run generated from: tests compare with them, not with files
     * others may edit meanwhile.
     */
    @get:OutputDirectory abstract val sourceSnapshot: DirectoryProperty

    @TaskAction fun generate() {
        val source = this.strings.get().asFile.readText()
        val strings = Strings.load(source, engineStrings.files)
        val languagesSource = languages.get().asFile.readText()
        val drafts = includeDrafts.get()
        val list = Languages.load(languagesSource)
        // A release never carries drafts or en-XA, the pseudo-locale (i18n S2 review): refused here, not only in the APK check.
        if (release.get() && drafts) throw GradleException("-Plarmu.i18n.drafts=true in a release build: drafts and en-XA are for development builds only")
        if (release.get()) list.filter { it.allowStale }.takeIf { it.isNotEmpty() }?.let { stale ->
            throw GradleException("ui-contract/i18n/languages.json: allowStale on ${stale.map { it.id }} — a release needs them fully translated (remove allowStale)")
        }
        val translationFiles = translations.files.associateBy { it.name.removeSuffix(".json") }
        val translated = Languages.translations(list, translationFiles, strings, drafts)
        val snapshot = sourceSnapshot.get().asFile.apply { deleteRecursively() }.apply { mkdirs() }
        snapshot.resolve("strings.json").writeText(source)
        snapshot.resolve("languages.json").writeText(languagesSource)
        snapshot.resolve("l10n").apply { mkdirs() }.let { dir -> translationFiles.values.sortedBy { it.name }.forEach { dir.resolve(it.name).writeText(it.readText()) } }
        val kotlin = kotlinDir.get().asFile.apply { deleteRecursively() }.resolve("app/larmu/ui/contract").apply { mkdirs() }
        kotlin.resolve("LarmuTokens.kt").writeText(Tokens.kotlin(JsonSlurper().parse(tokens.get().asFile) as Map<*, *>))
        kotlin.resolve("LarmuStringArgs.kt").writeText(strings.argsKotlin())
        kotlin.resolve("LarmuText.kt").writeText(strings.textKotlin())
        kotlin.resolve("LarmuLanguages.kt").writeText(Languages.kotlin(list, drafts))
        val res = resourcesDir.get().asFile.apply { deleteRecursively() }
        // en is the default (values/), like androidApp res/values; ko is values-ko/.
        for ((dir, lang) in listOf("values" to "en", "values-ko" to "ko")) {
            res.resolve(dir).apply { mkdirs() }.resolve("strings.xml").writeText(strings.xml(lang))
        }
        // A translated language: its Compose directories (Chinese by region, Compose MP has no script qualifier), its fresh keys.
        for ((language, texts) in translated) {
            if (texts.isEmpty()) continue
            for (dir in language.compose) {
                res.resolve("values-$dir").apply { mkdirs() }.resolve("strings.xml").writeText(strings.xml(language.id, texts, language.plural))
            }
        }
        // en-XA, the pseudo-locale (docs/i18n-plan.md 2.7): en stretched 40 % with accents and [brackets], drafts builds only —
        // a text that shows without brackets is not from the contract, one that is cut does not fit a longer language.
        if (drafts) {
            val en = strings.values.getValue("en")
            res.resolve("values-en-rXA").apply { mkdirs() }.resolve("strings.xml").writeText(strings.xml(Pseudo.ID, en.mapValues { Pseudo.of(it.value) }, listOf("one", "other")))
        }
        val coverage = translated.joinToString("") { (l, t) -> ", ${l.id} ${t.size}/${strings.names.size}" }
        logger.lifecycle("generateUiContract: ${strings.names.size} keys × ko/en (${strings.plurals.size} plurals)$coverage, ${strings.args.size} formatted, " +
            "languages ${list.filter { it.shipped || drafts }.map { it.id }}, tokens → LarmuTokens.kt")
    }

    /**
     * en-XA: every letter accented, 40 % longer (vowels doubled, then short `ẋ` words so lines can still break), in [ ];
     * `{name}` placeholders untouched. The web makes the same (ui-contract/scripts/pseudo.mjs, same cases in both tests).
     */
    object Pseudo {
        const val ID = "en-XA"
        private const val FROM = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
        private const val TO = "áƀçđéƒĝĥíĵķĺɱñóþǫŕšţúṽŵẋýžÁƁÇĐÉƑĜĤÍĴĶĹṀÑÓÞǪŔŠŢÚṼŴẊÝŽ"
        private val placeholder = Regex("""\{\w+}""")
        fun of(text: String): String {
            var budget = Math.ceil(placeholder.replace(text, "").length * 0.4).toInt()
            val out = StringBuilder("[")
            var last = 0
            fun plain(part: String) {
                for (c in part) {
                    val i = FROM.indexOf(c)
                    val m = if (i >= 0) TO[i] else c
                    out.append(m)
                    if (budget > 0 && c in "aeiouAEIOU") { out.append(m); budget-- }
                }
            }
            for (match in placeholder.findAll(text)) { plain(text.substring(last, match.range.first)); out.append(match.value); last = match.range.last + 1 }
            plain(text.substring(last))
            while (budget > 0) { val n = minOf(budget, 5); out.append(' ').append("ẋ".repeat(n)); budget -= n }
            return out.append(']').toString()
        }
    }

    /** ui-contract/i18n/languages.json (ui-contract/scripts/languages.mjs validates every field; this reads what generation needs). */
    data class Language(val id: String, val native: String, val shipped: Boolean, val plural: List<String>, val compose: List<String>,
                        val systemFont: Boolean, val allowStale: Boolean)

    object Languages {
        @Suppress("UNCHECKED_CAST")
        fun load(source: String): List<Language> {
            val list = (JsonSlurper().parseText(source) as List<Map<String, Any?>>).map { l ->
                Language(l["id"] as String, l["native"] as String, l["status"] == "shipped", l["plural"] as List<String>, l["compose"] as List<String>,
                    l["font"] == "system", l["allowStale"] == true)
            }
            val problems = mutableListOf<String>()
            if (list.map { it.id }.toSet().size != list.size) problems += "duplicate ids"
            val dirs = list.flatMap { it.compose }
            if (dirs.toSet().size != dirs.size) problems += "a Compose directory is used twice: $dirs"
            for (base in listOf("ko", "en")) if (list.none { it.id == base && it.shipped }) problems += "$base must be listed and shipped"
            if (list.first { it.id == "en" }.compose != listOf("")) problems += "en is the default resources (compose [\"\"])"
            if (list.first { it.id == "ko" }.compose != listOf("ko")) problems += "ko is values-ko (compose [\"ko\"])"
            list.forEach { l -> if (l.plural.any { it != "one" && it != "other" } || "other" !in l.plural) problems += "${l.id}: plural must be one/other" }
            // Compose MP has no script qualifier: a script language (zh-Hans) only has region directories, and the languages of
            // one primary language ship together — else a reader of the other script would see this one (review 2026-12-02).
            list.filter { '-' in it.id && it.compose.any { d -> "-r" !in d } }.forEach { problems += "${it.id}: Compose directories need a region (values-zh-rTW…)" }
            list.groupBy { it.id.substringBefore('-') }.values.filter { g -> g.map { it.shipped }.toSet().size > 1 }
                .forEach { g -> problems += "${g.map { it.id }} must have the same status" }
            if (problems.isNotEmpty()) throw GradleException("ui-contract/i18n/languages.json: ${problems.joinToString("; ")}")
            return list
        }

        /** First 8 hex digits of the SHA-256 of the en text (ui-contract/scripts/strings.mjs sourceHash). */
        fun sourceHash(en: String): String = MessageDigest.getInstance("SHA-256").digest(en.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }.take(8)

        /**
         * Each generated translated language → its shown texts (key → text): well-formed, made from the current en text, and for
         * a plural every form the language has. A malformed file fails; missing or stale keys fail for a shipped language
         * (unless allowStale) and fall back to en otherwise.
         */
        @Suppress("UNCHECKED_CAST")
        fun translations(list: List<Language>, files: Map<String, File>, strings: Strings, drafts: Boolean): List<Pair<Language, Map<String, String>>> {
            val problems = mutableListOf<String>()
            val en = strings.values.getValue("en")
            val placeholder = Regex("""\{(\w+)}""")
            val set = { s: String -> placeholder.findAll(s).map { it.groupValues[1] }.toSet() }
            val out = mutableListOf<Pair<Language, Map<String, String>>>()
            files.keys.filter { id -> list.none { it.id == id && id != "ko" && id != "en" } }.forEach { problems += "l10n/$it.json: not a translated language in languages.json" }
            for (language in list) {
                if (language.id == "ko" || language.id == "en") continue
                val file = files[language.id]
                if (file == null) { if (language.shipped) problems += "l10n/${language.id}.json: missing for shipped ${language.id}"; continue }
                val entries = JsonSlurper().parseText(file.readText()) as Map<String, Any?>
                val hasOne = "one" in language.plural
                val ok = mutableMapOf<String, String>()
                var stale = 0
                for ((key, value) in entries) {
                    val where = "l10n/${language.id}.json $key"
                    val source = en[key]
                    if (source == null) { problems += "$where: not in strings.json"; continue }
                    val entry = value as? Map<String, Any?>
                    val t = entry?.get("t") as? String
                    val src = entry?.get("src") as? String
                    if (entry == null || t == null || src == null || entry.keys != setOf("t", "src")) { problems += "$where: must be { \"t\": text, \"src\": hash }"; continue }
                    if (key.endsWith(".one") && !hasOne) { problems += "$where: ${language.id} has no plural form one"; continue }
                    if (t.isBlank()) problems += "$where: empty translation"
                    if ("{app}" in t) problems += "$where: write Larmu instead of {app}"
                    if (Regex("""%\d+\${'$'}[ds]""").containsMatchIn(t)) problems += "$where: literal %N\$s/%N\$d would be read as a format argument"
                    if ('{' in placeholder.replace(t, "") || '}' in placeholder.replace(t, "")) problems += "$where: stray brace"
                    if (set(t) != set(source)) problems += "$where: placeholders differ (en ${set(source)}, ${language.id} ${set(t)})"
                    if (src != sourceHash(source)) { stale++; continue }
                    ok[key] = t
                }
                // A plural shows only with all the forms the language has (else the whole plural is en).
                for (formKey in strings.plurals.values.flatMap { it.values }) {
                    if (!hasOne) continue
                    val base = formKey.removeSuffix(".one")
                    if (formKey !in ok || base !in ok) { ok.remove(formKey); ok.remove(base) }
                }
                val required = en.keys.count { hasOne || !it.endsWith(".one") }
                val shown = ok.keys.count { hasOne || !it.endsWith(".one") }
                if (language.shipped && shown < required && !language.allowStale) {
                    problems += "l10n/${language.id}.json: shipped with ${required - shown} key(s) missing or stale ($stale stale)"
                }
                if (language.shipped || drafts) out += language to ok.toSortedMap()
            }
            if (problems.isNotEmpty()) throw GradleException("ui-contract/i18n/l10n: ${problems.size} problem(s)\n" + problems.joinToString("\n"))
            return out
        }

        fun kotlin(list: List<Language>, drafts: Boolean): String = buildString {
            fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("${'$'}", "\\${'$'}") + "\""
            append("// Generated from ui-contract/i18n/languages.json by generateUiContract (gradle/ui-contract.gradle.kts). Do not edit.\n")
            append("package app.larmu.ui.contract\n\n")
            append("/**\n * The app's languages (ui-contract/i18n/languages.json, docs/i18n-plan.md 2.1). [offered] is what the language list shows:\n")
            append(" * the shipped languages, and the drafts too only in a build made with -Plarmu.i18n.drafts=true (their strings are packaged\n")
            append(" * only then). [Language.systemFont]: body text in the system font (CJK), the big time digits stay Pretendard.\n */\n")
            append("object LarmuLanguages {\n")
            append("    /** [resourceDirs]: its Compose resource directories (values-zh-rTW…: Compose MP has no script qualifier). */\n")
            append("    data class Language(val id: String, val native: String, val shipped: Boolean, val plural: List<String>, val systemFont: Boolean,\n")
            append("                        val resourceDirs: List<String>)\n\n")
            append("    /** Whether this build packages and offers the draft languages. */\n")
            append("    const val DRAFTS: Boolean = ").append(drafts).append("\n\n")
            append("    val all: List<Language> = listOf(\n")
            for (l in list) {
                append("        Language(").append(q(l.id)).append(", ").append(q(l.native)).append(", ").append(l.shipped).append(", listOf(")
                append(l.plural.joinToString(", ") { q(it) }).append("), ").append(l.systemFont).append(", listOf(")
                append(l.compose.joinToString(", ") { q(if (it.isEmpty()) "values" else "values-$it") }).append(")),\n")
            }
            append("    )\n\n")
            append("    /** en-XA, the pseudo-locale of drafts builds (en stretched and accented, values-en-rXA): debug only. */\n")
            append("    val PSEUDO: Language = Language(\"en-XA\", \"[Éñĝĺíšĥ]\", false, listOf(\"one\", \"other\"), false, listOf(\"values-en-rXA\"))\n\n")
            append("    val offered: List<Language> = all.filter { it.shipped || DRAFTS } + listOfNotNull(PSEUDO.takeIf { DRAFTS })\n\n")
            append("    /** [offered]'s IDs: what the app stores, applies and sends as `uiLanguage`. */\n")
            append("    val ids: List<String> = offered.map { it.id }\n\n")
            append("    fun byId(id: String): Language? = all.firstOrNull { it.id == id } ?: PSEUDO.takeIf { id == it.id }\n")
            append("}\n")
        }
    }

    /**
     * [plurals]: base key → its extra CLDR forms (`one` → key `<base>.one`); the base text is `other` and `{n}` the quantity.
     * Form keys become items of the base `<plurals>`, never strings of their own. ko has only `other` (CLDR).
     */
    class Strings(
        val names: Map<String, String>, val values: Map<String, Map<String, String>>, val args: Map<String, List<String>>,
        val plurals: Map<String, Map<String, String>>,
    ) {
        private val formKeys = plurals.values.flatMap { it.values }.toSet()

        private fun format(name: String, text: String): String {
            var t = text
            args[name]?.forEachIndexed { i, arg -> t = t.replace("{$arg}", "%${i + 1}\$s") }
            return escape(t)
        }

        /** ko and en: every key, from strings.json (ko has CLDR `other` only, en `one` and `other`). */
        fun xml(lang: String): String = xml(lang, values.getValue(lang), if (lang == "ko") listOf("other") else listOf("one", "other"))

        /**
         * [texts]: the keys this language shows (a translated language: only its fresh ones; the rest falls back to values/, en).
         * [pluralForms]: the language's CLDR categories (languages.json `plural`); a form it lacks is not written.
         */
        fun xml(lang: String, texts: Map<String, String>, pluralForms: List<String>): String = buildString {
            append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
            val from = when (lang) {
                "ko", "en" -> "ui-contract/i18n/strings.json ($lang)"
                Pseudo.ID -> "ui-contract/i18n/strings.json (en as the pseudo-locale $lang)"
                else -> "ui-contract/i18n/l10n/$lang.json ($lang, en where missing)"
            }
            append("<!-- Generated from $from by generateUiContract. Do not edit. -->\n<resources>\n")
            for ((key, name) in names) {
                if (key in formKeys) continue
                val text = texts[key] ?: continue
                val forms = plurals[key]
                if (forms == null) {
                    append("    <string name=\"").append(name).append("\">").append(format(name, text)).append("</string>\n")
                    continue
                }
                append("    <plurals name=\"").append(name).append("\">\n")
                forms.filterKeys { it in pluralForms }.forEach { (form, formKey) ->
                    append("        <item quantity=\"").append(form).append("\">").append(format(name, texts.getValue(formKey))).append("</item>\n")
                }
                append("        <item quantity=\"other\">").append(format(name, text)).append("</item>\n")
                append("    </plurals>\n")
            }
            append("</resources>\n")
        }

        /** L4 (P4·P10 review): one builder per formatted key whose parameters are the {name}s, so call sites name them. */
        fun textKotlin(): String = buildString {
            append("// Generated from ui-contract/i18n/strings.json by generateUiContract (gradle/ui-contract.gradle.kts). Do not edit.\n")
            append("package app.larmu.ui.contract\n\n")
            append("import app.larmu.ui.resources.*\nimport app.larmu.ui.text.UiText\n\n")
            append("/**\n * Formatted contract strings built from named arguments: `LarmuText.badge_otherTz(zone = z, here = h, time = t)`.\n")
            append(" * Each parameter is one {name} of the contract text, so nobody has to remember the %N\$s order ([LarmuStringArgs]).\n")
            append(" * Plurals (keys with a `.one` form) take the quantity as `n: Int`. Keys without placeholders are plain `Res.string.<name>`.\n */\n")
            append("object LarmuText {\n")
            val pluralNames = plurals.keys.map { names.getValue(it) }.toSet()
            for ((name, order) in args) {
                val plural = name in pluralNames
                val params = order.joinToString(", ") { "${ident(it)}: ${if (plural && it == "n") "Int" else "Any"}" }
                val list = order.joinToString(", ") { ident(it) }
                append("    fun ").append(name).append("(").append(params).append("): UiText = ")
                if (plural) append("UiText.Plural(Res.plurals.").append(name).append(", n, listOf(").append(list).append("))\n")
                else append("UiText.Resource(Res.string.").append(name).append(", listOf(").append(list).append("))\n")
            }
            append("}\n")
        }

        fun argsKotlin(): String = buildString {
            append("// Generated from ui-contract/i18n/strings.json by generateUiContract (gradle/ui-contract.gradle.kts). Do not edit.\n")
            append("package app.larmu.ui.contract\n\n")
            append("/**\n * Placeholder order of every formatted string resource: `%1\$s` is the first name and so on, fixed by the order of\n")
            append(" * first appearance in the en text (ko may repeat or reorder them). Keys are resource names (`res.snack` → `res_snack`).\n */\n")
            append("object LarmuStringArgs {\n    val order: Map<String, List<String>> = mapOf(\n")
            for ((name, list) in args) append("        \"").append(name).append("\" to listOf(").append(list.joinToString(", ") { "\"$it\"" }).append("),\n")
            append("    )\n}\n")
        }

        companion object {
            private val placeholder = Regex("""\{(\w+)}""")
            private val composeFormat = Regex("""%\d+\$[ds]""")
            private val resourceName = Regex("[A-Za-z][A-Za-z0-9_]*")
            private val pluralSuffix = Regex("""^(.+)\.(zero|one|two|few|many|other)$""")
            /** CLDR forms a key may add besides `other` (ui-contract/scripts/strings.mjs PLURAL_FORMS). */
            private val pluralForms = listOf("one")
            private val keywords = setOf("as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in", "interface", "is",
                "null", "object", "package", "return", "super", "this", "throw", "true", "try", "typealias", "typeof", "val", "var", "when", "while")
            fun ident(name: String) = if (name in keywords) "`$name`" else name

            /** Compose MP keeps text verbatim apart from \uXXXX, \n, \t and \\ (XmlValuesConverterTask, 1.9.x). */
            fun escape(s: String): String = s.replace("\\", "\\\\").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\n", "\\n").replace("\t", "\\t")

            @Suppress("UNCHECKED_CAST")
            fun load(source: String, engine: Set<File>): Strings {
                val problems = mutableListOf<String>()
                val entries = JsonSlurper().parseText(source) as Map<String, Any?>
                val values = listOf("en", "ko").associateWith { lang ->
                    entries.mapNotNull { (k, v) ->
                        val text = (v as? Map<String, Any?>)?.get(lang) as? String
                        if (text == null) problems += "$k: missing $lang"
                        text?.let { k to it }
                    }.toMap()
                }
                val keys = values.getValue("en").keys.intersect(values.getValue("ko").keys).sorted()

                // a.b → a_b (and region.ko-KR → region_ko_KR): Compose MP accessors and Android resource names are identifiers.
                val names = keys.associateWith { it.replace('.', '_').replace('-', '_') }
                names.forEach { (k, n) -> if (!resourceName.matches(n)) problems += "$k: resource name $n is not an identifier" }
                names.entries.groupBy { it.value.lowercase() }.values.filter { it.size > 1 }
                    .forEach { group -> problems += "keys collide as resource names: ${group.map { it.key }}" }
                val engineNames = engine.flatMap { f -> Regex("""<(?:string|plurals|string-array)\s+name="([^"]+)"""").findAll(f.readText()).map { it.groupValues[1] }.toList() }
                    .map { it.lowercase() }.toSet()
                names.filterValues { it.lowercase() in engineNames }.forEach { (k, n) -> problems += "$k: $n collides with an androidApp res/values* string" }

                val args = sortedMapOf<String, List<String>>()
                for (k in keys) {
                    val perLang = values.mapValues { (_, m) -> m.getValue(k) }
                    perLang.forEach { (lang, v) ->
                        if ("{app}" in v) problems += "$lang $k: write Larmu instead of {app}"
                        if (composeFormat.containsMatchIn(v)) problems += "$lang $k: literal %N\$s/%N\$d would be read as a format argument"
                        if ('{' in placeholder.replace(v, "") || '}' in placeholder.replace(v, "")) problems += "$lang $k: stray brace"
                    }
                    val order = placeholder.findAll(perLang.getValue("en")).map { it.groupValues[1] }.distinct().toList()
                    val koSet = placeholder.findAll(perLang.getValue("ko")).map { it.groupValues[1] }.toSet()
                    if (koSet != order.toSet()) problems += "$k: placeholders differ (en $order, ko $koSet)"
                    if (order.isNotEmpty()) args[names.getValue(k)] = order
                }

                // Plurals: `<base>.one` is the en singular; ko repeats the base text (no `one` in ko); same placeholders, {n} = quantity.
                val plurals = sortedMapOf<String, MutableMap<String, String>>()
                for (k in keys) {
                    val m = pluralSuffix.matchEntire(k) ?: continue
                    val (base, form) = m.destructured
                    if (form !in pluralForms) { problems += "$k: plural form $form not supported (only $pluralForms)"; continue }
                    if (base !in keys) { problems += "$k: plural form without its base key $base"; continue }
                    val enBase = values.getValue("en").getValue(base)
                    if ("{n}" !in enBase) problems += "$k: base $base has no {n} quantity"
                    if (values.getValue("ko").getValue(k) != values.getValue("ko").getValue(base)) problems += "$k: ko has no $form form, repeat the text of $base"
                    val set = { s: String -> placeholder.findAll(s).map { it.groupValues[1] }.toSet() }
                    if (set(values.getValue("en").getValue(k)) != set(enBase)) problems += "$k: placeholders differ from $base"
                    plurals.getOrPut(base) { sortedMapOf() }[form] = k
                }
                plurals.values.flatMap { it.values }.forEach { args.remove(names.getValue(it)) }
                if (problems.isNotEmpty()) throw GradleException("ui-contract/i18n/strings.json: ${problems.size} problem(s)\n" + problems.joinToString("\n"))
                return Strings(names, values, args, plurals)
            }
        }
    }

    object Tokens {
        private fun camel(cssName: String) = cssName.split('-').mapIndexed { i, p -> if (i == 0) p else p.replaceFirstChar { it.uppercase() } }.joinToString("")
        private fun num(n: Any?) = BigDecimal(n.toString()).stripTrailingZeros().toPlainString()
        private fun float(n: Any?) = num(n) + "f"
        private fun dp(n: Any?) = num(n) + ".dp"

        /** #RRGGBB or rgba(r, g, b, a) → Color(0xAARRGGBB); alpha rounds half up like the browser's 8-bit channel. */
        fun color(css: Any?): String {
            val s = css.toString().trim()
            val argb = if (s.startsWith("#") && s.length == 7) "FF" + s.substring(1).uppercase() else {
                val m = Regex("""rgba\(\s*(\d+)\s*,\s*(\d+)\s*,\s*(\d+)\s*,\s*([\d.]+)\s*\)""").matchEntire(s) ?: throw GradleException("tokens.json: unsupported color $s")
                val (r, g, b, a) = m.destructured
                val alpha = BigDecimal(a).multiply(BigDecimal(255)).setScale(0, RoundingMode.HALF_UP).toInt()
                listOf(alpha, r.toInt(), g.toInt(), b.toInt()).joinToString("") { "%02X".format(it) }
            }
            return "Color(0x$argb)"
        }

        @Suppress("UNCHECKED_CAST")
        fun kotlin(t: Map<*, *>): String = buildString {
            fun map(m: Any?, vararg path: String): Map<String, Any?> = path.fold(m) { acc, p -> (acc as Map<*, *>)[p] } as Map<String, Any?>
            append("// Generated from ui-contract/tokens.json by generateUiContract (gradle/ui-contract.gradle.kts). Do not edit.\n")
            append("package app.larmu.ui.contract\n\n")
            append("import androidx.compose.animation.core.CubicBezierEasing\nimport androidx.compose.ui.graphics.Color\nimport androidx.compose.ui.unit.Dp\n")
            append("import androidx.compose.ui.unit.dp\nimport androidx.compose.ui.unit.sp\nimport kotlin.math.PI\n\n")
            append("/** Design tokens (design/final/css/tokens.css). Names are the CSS custom property names in camelCase (`--ink-2` → `ink2`). */\n")
            append("object LarmuTokens {\n")

            // Sky: 4 stops + glow + stars per stage, each stage tied to its theme; order is the clockwise interpolation path.
            val sky = map(t, "sky"); val stages = map(sky, "stages"); val skyKeys = listOf("s1", "s2", "s3", "s4", "glow")
            append("    /** [fromMinute]: local wall-clock minute of the day the stage starts (core.js phaseOf); it lasts until the next stage's. */\n")
            append("    data class SkyStage(val name: String, val theme: String, ")
            append(skyKeys.joinToString(", ") { "val $it: Color" }).append(", val stars: Float, val fromMinute: Int)\n\n")
            append("    object Sky {\n")
            for ((name, v) in stages) {
                val s = v as Map<String, Any?>
                val from = Regex("""([01][0-9]|2[0-3]):([0-5][0-9])""").matchEntire(s["from"]?.toString() ?: "")
                    ?: throw GradleException("tokens.json: sky.stages.$name.from must be HH:mm, got ${s["from"]}")
                val fromMinute = from.groupValues[1].toInt() * 60 + from.groupValues[2].toInt()
                append("        val $name = SkyStage(\"$name\", \"${s["theme"]}\", ").append(skyKeys.joinToString(", ") { color(s[it]) })
                append(", ${float(s["stars"])}, $fromMinute)\n")
            }
            append("        /** Clockwise path used when the stage changes. */\n")
            append("        val order: List<SkyStage> = listOf(${(sky["order"] as List<*>).joinToString(", ")})\n")
            append("        /** ‘항상 어둡게’ uses this stage at every hour. */\n        val alwaysDark: SkyStage = ${sky["alwaysDark"]}\n    }\n\n")

            // Themes: ink/glass/accent colours + shadows; withoutBlur() swaps glass tokens for the solid fallbacks.
            val theme = map(t, "theme"); val themes = map(theme, "themes")
            val first = themes.values.first() as Map<String, Any?>
            val colorKeys = map(first, "colors").keys.toList(); val shadowKeys = map(first, "shadows").keys.toList()
            themes.forEach { (name, v) ->
                val th = v as Map<String, Any?>
                if (map(th, "colors").keys.toList() != colorKeys || map(th, "shadows").keys.toList() != shadowKeys) throw GradleException("tokens.json: theme $name keys differ from ${themes.keys.first()}")
            }
            append("    data class Shadow(val y: Dp, val blur: Dp, val color: Color)\n\n")
            append("    data class ThemeColors(\n        val name: String,\n")
            colorKeys.forEach { append("        val ${camel(it)}: Color,\n") }
            shadowKeys.forEach { append("        val ${camel(it)}: Shadow,\n") }
            append("    ) {\n        /** Blur unavailable (API 29–30, low-RAM, battery saver): glass becomes a translucent solid. */\n")
            append("        fun withoutBlur(): ThemeColors = copy(")
            append(map(theme, "noBlur").entries.joinToString(", ") { (k, v) -> "${camel(k)} = ${camel(v.toString())}" }).append(")\n    }\n\n")
            append("    object Theme {\n")
            themes.forEach { (name, v) ->
                val th = v as Map<String, Any?>
                append("        val $name = ThemeColors(\n            name = \"$name\",\n")
                map(th, "colors").forEach { (k, c) -> append("            ${camel(k)} = ${color(c)},\n") }
                map(th, "shadows").forEach { (k, s) ->
                    val sh = s as Map<String, Any?>
                    append("            ${camel(k)} = Shadow(${dp(sh["y"])}, ${dp(sh["blur"])}, ${color(sh["color"])}),\n")
                }
                append("        )\n")
            }
            append("    }\n\n")

            // Type: rem → sp (1rem = 16sp); big numerals also carry a dp cap (CSS min(rem, px)).
            val type = map(t, "typography")
            append("    object Type {\n")
            append("        val fontFamilies: List<String> = listOf(${(type["font"] as List<*>).joinToString(", ") { "\"$it\"" }})\n")
            map(type, "size").forEach { (k, v) ->
                val s = v as Map<String, Any?>
                append("        val ${camel(k)} = ${num(BigDecimal(s["rem"].toString()).multiply(BigDecimal(16)))}.sp\n")
                if (s["maxPx"] != null) append("        val ${camel(k)}Max = ${dp(s["maxPx"])}\n")
            }
            map(type, "weight").forEach { (k, v) -> append("        const val ${camel(k)}: Int = ${num(v)}\n") }
            append("    }\n\n")

            for ((obj, group) in listOf("Spacing" to "spacing", "Radius" to "radius", "Size" to "size", "Blur" to "blur")) {
                append("    object $obj {\n")
                map(t, group).forEach { (k, v) -> append("        val ${camel(k)} = ${dp(v)}\n") }
                append("    }\n\n")
            }

            // Backdrop roles (L2): which blur radius and saturate(%) each glass surface uses; selectors are checked by check-tokens.mjs.
            val blur = map(t, "blur")
            append("    /** Backdrop of a glass surface: CSS `blur(<blur>px) saturate(<saturation × 100>%)`; blur is a Gaussian standard deviation. */\n")
            append("    data class BackdropStyle(val blur: Dp, val saturation: Float)\n\n")
            append("    object Backdrop {\n")
            map(t, "backdrop").forEach { (role, v) ->
                val r = v as Map<String, Any?>
                val radius = blur[r["blur"].toString()] ?: throw GradleException("tokens.json: backdrop $role uses unknown blur ${r["blur"]}")
                val saturation = BigDecimal((r["saturate"] ?: 100).toString()).divide(BigDecimal(100))
                append("        val ${camel(role)} = BackdropStyle(${dp(radius)}, ${float(saturation)})\n")
            }
            append("    }\n\n")

            // Group orbs (A6, D2): palette per stored index, and the shared fallback examples both platforms test against.
            val orb = map(t, "orb")
            append("    /** Group orbs: light → mid → deep per stored colour index; [examples] follow tokens.json orb.fallback (tests). */\n")
            append("    object Orb {\n")
            append("        val palette: List<List<Color>> = listOf(\n")
            (orb["palette"] as List<*>).forEach { o -> append("            listOf(${(o as List<*>).joinToString(", ") { color(it) }}),\n") }
            append("        )\n")
            append("        data class Example(val groupId: String, val color: Int?, val index: Int)\n")
            append("        val examples: List<Example> = listOf(\n")
            (orb["examples"] as List<*>).forEach { e ->
                val x = e as Map<String, Any?>
                append("            Example(\"${x["groupId"]}\", ${x["color"]?.toString() ?: "null"}, ${x["index"]}),\n")
            }
            append("        )\n    }\n\n")

            // Motion: named springs are (response s, damping ratio); Compose spring(dampingRatio, stiffness = (2π / response)²).
            val motion = map(t, "motion")
            append("    data class Spring(val response: Float, val dampingRatio: Float) {\n")
            append("        val stiffness: Float get() = (2 * PI / response).let { (it * it).toFloat() }\n    }\n\n")
            append("    object Motion {\n")
            map(motion, "easing").forEach { (k, v) -> append("        val ${camel(k)} = CubicBezierEasing(${(v as List<*>).joinToString(", ") { float(it) }})\n") }
            map(motion, "springs").forEach { (k, v) ->
                val s = v as Map<String, Any?>
                append("        val ${camel(k)} = Spring(${float(s["response"])}, ${float(s["damping"])})\n")
            }
            append("    }\n}\n")
        }
    }
}

// Registered here and wired by the consumer: kotlinDir is a Kotlin source dir, resourcesDir the Compose MP resources dir.
tasks.register<GenerateUiContract>("generateUiContract") {
    group = "build"
    description = "Generates LarmuTokens.kt, LarmuStringArgs.kt, LarmuText.kt and Compose MP strings from ui-contract/."
    val contract = rootProject.layout.projectDirectory.dir("ui-contract")
    tokens.set(contract.file("tokens.json"))
    strings.set(contract.file("i18n/strings.json"))
    languages.set(contract.file("i18n/languages.json"))
    translations.from(contract.dir("i18n/l10n").asFileTree.matching { include("*.json") })
    includeDrafts.set(providers.gradleProperty("larmu.i18n.drafts").map { it.toBoolean() }.orElse(false))
    val requested = gradle.startParameter.taskNames
    release.set(requested.any { it.contains("release", ignoreCase = true) || it.contains("bundle", ignoreCase = true) })
    engineStrings.from(rootProject.fileTree("androidApp/src/main/res") { include("values*/strings.xml") })
    kotlinDir.set(layout.buildDirectory.dir("generated/ui-contract/kotlin"))
    resourcesDir.set(layout.buildDirectory.dir("generated/ui-contract/composeResources"))
    sourceSnapshot.set(layout.buildDirectory.dir("generated/ui-contract/source"))
}
