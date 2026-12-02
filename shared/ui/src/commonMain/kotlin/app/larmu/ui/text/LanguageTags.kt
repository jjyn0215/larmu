package app.larmu.ui.text

import app.larmu.ui.contract.LarmuLanguages

/**
 * The app's language IDs (ui-contract/i18n/languages.json: BCP 47 without a region — ko, en, ja, zh-Hans, zh-Hant, es, de,
 * fr) from system tags, and the tag applied for one (docs/i18n-plan.md 2.3). Same rules as the web's
 * ui-contract/scripts/languages.mjs; both run ui-contract/i18n/resolve-cases.json.
 *
 * Compose MP resources (1.9.3) pick a directory by the locale's language and region only — there is no script qualifier,
 * and a missing plural category falls back to `other`. So Simplified Chinese is generated as `values-zh` and Traditional as
 * `values-zh-rTW`/`-rHK`/`-rMO`, and the app applies Chinese with a region of its script ([platformTag]).
 */
object LanguageTags {
    /** Chinese regions written in Traditional characters; any other region (or none) reads Simplified. */
    val HANT_REGIONS = setOf("TW", "HK", "MO")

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
     * The language ID for a system tag if [available] has it: Chinese by script, else by region (TW, HK, MO Traditional,
     * anything else Simplified); every other language by its primary subtag (es-419 → es). Null otherwise.
     */
    fun resolve(tag: String?, available: Collection<String> = LarmuLanguages.ids): String? {
        val (language, script, region) = split(tag)
        if (language.isEmpty()) return null
        val id = if (language != "zh") language
        else if (script == "Hant" || (script != "Hans" && region in HANT_REGIONS)) "zh-Hant" else "zh-Hans"
        return id.takeIf { it in available }
    }

    /** The first of [preferred] that [available] has, else en (the default resources). */
    fun pick(preferred: List<String>, available: Collection<String> = LarmuLanguages.ids): String =
        preferred.firstNotNullOfOrNull { resolve(it, available) } ?: "en"

    /**
     * The tag the app applies for [id] (Android per-app language, desktop default locale, locales_config.xml with no region).
     * Chinese carries a region of its script — the system's when it is one, else TW / CN — so Compose resources find the
     * right directory (a Simplified choice in Taiwan must not read values-zh-rTW). Other languages stay without a region.
     */
    fun platformTag(id: String, systemRegion: String?): String {
        val region = systemRegion.orEmpty().uppercase()
        return when (id) {
            "zh-Hant" -> "zh-Hant-" + (region.takeIf { it in HANT_REGIONS } ?: "TW")
            "zh-Hans" -> "zh-Hans-" + (region.takeIf { it.isNotEmpty() && it !in HANT_REGIONS } ?: "CN")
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

    /** Whether [tag]'s language sets body text in the system font (CJK, languages.json `font`); time digits stay Pretendard. */
    fun systemFont(tag: String?): Boolean = resolve(tag)?.let { LarmuLanguages.byId(it)?.systemFont } == true
}
