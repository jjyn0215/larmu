package app.larmu.ui.text

import app.larmu.ui.contract.LarmuLanguages

/**
 * The app's language IDs (ui-contract/i18n/languages.json: BCP 47 without a region — ko, en, ja, zh-Hans, zh-Hant, es, de,
 * fr) from system tags, and the tag applied for one (docs/i18n-plan.md 2.3). Same rules as the web's
 * ui-contract/scripts/languages.mjs; both run ui-contract/i18n/resolve-cases.json.
 *
 * Compose MP resources (1.9.3) pick a directory by the locale's language and region only — there is no script qualifier,
 * and a missing plural category falls back to `other`. So Chinese has region directories only (Simplified `values-zh-rCN`/
 * `-rSG`, Traditional `values-zh-rTW`/`-rHK`/`-rMO`, no region-less `values-zh`), the app applies Chinese with a region of
 * its script ([platformTag]), and following the system it corrects a tag whose region is the other script's ([followSystem]).
 * A Chinese tag whose script cannot be told (zh, zh-US) matches no directory and reads en: better English than the wrong
 * script (review 2026-12-02). zh-Hans and zh-Hant ship together (languages.json check).
 */
object LanguageTags {
    /** Chinese by region when the tag has no script: Traditional in these, Simplified in [HANS_REGIONS], else unknown. */
    val HANT_REGIONS = setOf("TW", "HK", "MO")
    val HANS_REGIONS = setOf("CN", "SG", "MY")

    data class Tag(val language: String, val script: String, val region: String)

    /** [tag] as language (lower case), script (Title case), region (upper case); `_` reads as `-`. */
    fun split(tag: String?): Tag {
        // Index-based on purpose: MutableList.removeFirst() resolves to Java 21's List.removeFirst on Android (API 35+ only).
        val parts = tag.orEmpty().trim().replace('_', '-').split('-').filter { it.isNotEmpty() }
        val language = parts.getOrNull(0)?.lowercase().orEmpty()
        var next = 1
        val script = parts.getOrNull(next)?.takeIf { it.length == 4 && it.all(Char::isLetter) }
            ?.also { next++ }?.lowercase()?.replaceFirstChar { it.uppercaseChar() }.orEmpty()
        val region = parts.getOrNull(next)?.takeIf { (it.length == 2 && it.all(Char::isLetter)) || (it.length == 3 && it.all(Char::isDigit)) }
            ?.uppercase().orEmpty()
        return Tag(language, script, region)
    }

    /**
     * The language ID for a system tag if [available] has it: Chinese by script, else by region ([HANT_REGIONS],
     * [HANS_REGIONS]; another region or none is unknown); every other language by its primary subtag (es-419 → es).
     */
    fun resolve(tag: String?, available: Collection<String> = LarmuLanguages.ids): String? {
        val (language, script, region) = split(tag)
        if (language.isEmpty()) return null
        // A whole ID the list has (en-XA, the pseudo-locale of drafts builds) before the language rules.
        listOf(language, script, region).filter { it.isNotEmpty() }.joinToString("-").takeIf { '-' in it && it in available }?.let { return it }
        val id = when {
            language != "zh" -> language
            script == "Hant" || (script.isEmpty() && region in HANT_REGIONS) -> "zh-Hant"
            script == "Hans" || (script.isEmpty() && region in HANS_REGIONS) -> "zh-Hans"
            else -> return null
        }
        return id.takeIf { it in available }
    }

    /** The first of [preferred] that [available] has, else en (the default resources). */
    fun pick(preferred: List<String>, available: Collection<String> = LarmuLanguages.ids): String =
        preferred.firstNotNullOfOrNull { resolve(it, available) } ?: "en"

    /**
     * The tag the app applies for [id] (Android per-app language, desktop default locale, locales_config.xml with no region).
     * Chinese carries one of its script's directory regions — the system's when it is one, else TW / CN — so Compose
     * resources find it (a Simplified choice in Taiwan must not read values-zh-rTW). Other languages stay without a region.
     */
    fun platformTag(id: String, systemRegion: String?): String {
        val region = systemRegion.orEmpty().uppercase()
        return when (id) {
            "zh-Hant" -> "zh-Hant-" + (region.takeIf { it in HANT_REGIONS } ?: "TW")
            "zh-Hans" -> "zh-Hans-" + (if (region == "SG") "SG" else "CN")
            else -> id
        }
    }

    /**
     * Compose resource language and region for any [tag] (a system locale that follows the system, too): its language among
     * [available] (else en) as [platformTag] applies it; the region matters for Chinese only.
     */
    fun resourceQualifiers(tag: String?, available: Collection<String> = LarmuLanguages.ids): Pair<String, String> {
        val id = resolve(tag, available) ?: "en"
        val applied = split(platformTag(id, split(tag).region))
        return applied.language to (if (id.startsWith("zh-")) applied.region else "")
    }

    /**
     * Following the system language: the tag to apply instead of [systemTag] so Compose resources (which read the platform's
     * default locale) find its script's directory — zh-Hans-HK → zh-Hans-CN, zh-Hant-US → zh-Hant-TW — or null when
     * [systemTag] already finds it: every other language, and a Chinese tag that cannot be told (zh, zh-US: no directory, en).
     */
    fun followSystem(systemTag: String?, available: Collection<String> = LarmuLanguages.ids): String? {
        val id = resolve(systemTag, available)?.takeIf { it.startsWith("zh-") } ?: return null
        val system = split(systemTag)
        val qualifiers = resourceQualifiers(systemTag, available)
        return if (qualifiers == system.language to system.region) null else platformTag(id, system.region)
    }

    /** Whether [tag]'s language sets body text in the system font (CJK, languages.json `font`); time digits stay Pretendard. */
    fun systemFont(tag: String?, available: Collection<String> = LarmuLanguages.ids): Boolean =
        resolve(tag, available)?.let { LarmuLanguages.byId(it)?.systemFont } == true
}
