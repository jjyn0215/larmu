package app.larmu.ui.contract

import app.larmu.ui.resources.Res
import app.larmu.ui.resources.allPluralStringResources
import app.larmu.ui.resources.allStringResources
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import org.jetbrains.compose.resources.ResourceEnvironment
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.rememberResourceEnvironment
import androidx.compose.ui.unit.dp
import app.larmu.ui.text.LanguageTags
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** P4 → P10 pipeline: every ui-contract string comes back verbatim from the generated Compose MP resources, per locale. */
class UiContractResourcesTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    /** generateUiContract's copy of the strings.json it generated from (the live file may be edited meanwhile). */
    private val source = File(requireNotNull(System.getProperty("larmu.uiContractStrings")) { "larmu.uiContractStrings not set" })
    private fun strings(lang: String) = Json.parseToJsonElement(source.readText()).jsonObject
        .mapValues { it.value.jsonObject.getValue(lang).jsonPrimitive.content }

    // The environment a composition sees for [lang]. getSystemResourceEnvironment() reads the screen DPI through AWT,
    // which a headless test JVM does not have, and the ResourceEnvironment constructor is internal.
    @OptIn(ExperimentalTestApi::class)
    private fun environment(lang: String): ResourceEnvironment {
        val default = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(lang))
        try {
            var environment: ResourceEnvironment? = null
            runComposeUiTest { setContent { environment = rememberResourceEnvironment() }; waitForIdle() }
            return requireNotNull(environment)
        } finally {
            Locale.setDefault(default)
        }
    }

    /** generateUiContract's copy of languages.json and l10n/ (docs/i18n-plan.md 2.1–2.2). */
    private val sourceDir = File(requireNotNull(System.getProperty("larmu.uiContractSource")) { "larmu.uiContractSource not set" })

    /** What a translated language shows: its translation made from the current en text, else en (plurals as a whole). */
    private fun shown(language: LarmuLanguages.Language): Map<String, String> {
        val en = strings("en")
        val file = sourceDir.resolve("l10n/${language.id}.json")
        val entries = if (file.exists()) Json.parseToJsonElement(file.readText()).jsonObject else JsonObject(emptyMap())
        fun hash(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(8)
        val fresh = entries.filter { (k, v) -> en[k] != null && v.jsonObject.getValue("src").jsonPrimitive.content == hash(en.getValue(k)) }
            .mapValues { it.value.jsonObject.getValue("t").jsonPrimitive.content }.toMutableMap()
        if ("one" in language.plural) for (one in en.keys.filter { it.endsWith(".one") }) {
            val base = one.removeSuffix(".one")
            if (one !in fresh || base !in fresh) { fresh.remove(one); fresh.remove(base) }
        }
        return en.mapValues { (k, v) -> fresh[k] ?: v }
    }

    @Test fun everyLanguageResolvesItsStringsOrEnglish() = runBlocking {
        val en = strings("en")
        // Every translated language: an offered one shows its fresh translations and en for the rest; one not packaged
        // (a draft) shows en throughout — the platform falls back to values/.
        val translated = LarmuLanguages.all.filter { it.id != "ko" && it.id != "en" }
        assertEquals(6, translated.size)
        for (language in translated) {
            val env = environment(LanguageTags.platformTag(language.id, ""))
            val expected = if (language in LarmuLanguages.offered) shown(language) else en
            for ((key, value) in expected) {
                if (key.endsWith(".one")) continue
                val name = key.replace('.', '_').replace('-', '_')
                val args = LarmuStringArgs.order[name].orEmpty().map { "{$it}" }.toTypedArray()
                val plural = Res.allPluralStringResources[name]
                if (plural != null) assertEquals(value, getPluralString(env, plural, 2, *args), "${language.id} $key other")
                else assertEquals(value, getString(env, assertNotNull(Res.allStringResources[name], name), *args), "${language.id} $key")
            }
            assertEquals(en.size, expected.size)
        }
    }

    @Test fun draftLanguagesAreNotPackaged() {
        // A packaged draft would show to everyone whose system language it is (docs/i18n-plan.md 2.1 status).
        for (language in LarmuLanguages.all.filter { it !in LarmuLanguages.offered }) for (dir in language.resourceDirs) {
            val packaged = javaClass.classLoader.getResource("composeResources/app.larmu.ui.resources/$dir/strings.commonMain.cvr")
            assertEquals(null, packaged, "draft ${language.id} packaged as $dir")
        }
        // Chinese has region directories only: a region-less values-zh would show one script to the other's readers.
        assertEquals(listOf("values-zh-rCN", "values-zh-rSG"), LarmuLanguages.byId("zh-Hans")?.resourceDirs)
        assertEquals(listOf("values-zh-rTW", "values-zh-rHK", "values-zh-rMO"), LarmuLanguages.byId("zh-Hant")?.resourceDirs)
        assertNotNull(javaClass.classLoader.getResource("composeResources/app.larmu.ui.resources/values-ko/strings.commonMain.cvr"), "values-ko is where this test looks")
    }

    @Test fun thePseudoLocaleIsEnglishStretchedInDraftsBuildsOnly() = runBlocking {
        val packaged = javaClass.classLoader.getResource("composeResources/app.larmu.ui.resources/values-en-rXA/strings.commonMain.cvr") != null
        assertEquals(LarmuLanguages.DRAFTS, packaged, "en-XA is packaged exactly in drafts builds")
        assertEquals(LarmuLanguages.DRAFTS, LarmuLanguages.PSEUDO in LarmuLanguages.offered)
        if (!LarmuLanguages.DRAFTS) return@runBlocking
        // The generator's pseudo rule is the web's (ui-contract/i18n/pseudo-cases.json): the keys whose en is a case.
        val cases = Json.parseToJsonElement(File(requireNotNull(System.getProperty("larmu.pseudoCases"))).readText()).jsonObject.getValue("cases").jsonArray
            .associate { it.jsonArray[0].jsonPrimitive.content to it.jsonArray[1].jsonPrimitive.content }
        val env = environment("en-XA")
        var n = 0
        for ((key, en) in strings("en")) {
            val expected = cases[en] ?: continue
            val name = key.replace('.', '_').replace('-', '_')
            val resource = Res.allStringResources[name] ?: continue
            val args = LarmuStringArgs.order[name].orEmpty().map { "{$it}" }.toTypedArray()
            assertEquals(expected, getString(env, resource, *args), key); n++
        }
        assertTrue(n >= 2, "only $n pseudo cases checked")
    }

    @Test fun aMissingPluralCategoryFallsBackToOther() = runBlocking {
        // fr has `many` (1 000 000) and the contract only one/other: Compose MP takes `other` (docs/i18n-plan.md 2.1 plural).
        // Without fr resources the en plural answers, with fr's plural rule.
        val env = environment("fr")
        val plural = assertNotNull(Res.allPluralStringResources["tg_kicker"])
        assertEquals("1000000 groups", getPluralString(env, plural, 1_000_000, 1_000_000))
        assertEquals("0 group", getPluralString(env, plural, 0, 0)) // fr `one` is 0 and 1: en's singular here
    }

    @Test fun everyStringResolvesVerbatimInKoAndEn() = runBlocking {
        for (lang in listOf("en", "ko")) {
            val env = environment(lang)
            val expected = strings(lang)
            // `<base>.one` keys are the en singular of a plural, never strings of their own (ui-contract/README 복수형).
            val forms = expected.keys.filter { it.endsWith(".one") }.toSet()
            val plurals = forms.map { it.removeSuffix(".one") }.toSet()
            assertEquals(expected.size - forms.size - plurals.size, Res.allStringResources.size, "string count ($lang)")
            assertEquals(plurals.size, Res.allPluralStringResources.size, "plural count ($lang)")
            for ((key, value) in expected) {
                if (key in forms) continue
                val name = key.replace('.', '_').replace('-', '_')
                // Passing "{name}" back for %N$s restores the contract text, so whitespace, escapes and order are all checked.
                val args = LarmuStringArgs.order[name].orEmpty().map { "{$it}" }.toTypedArray()
                if (key in plurals) {
                    val plural = assertNotNull(Res.allPluralStringResources[name], "missing plural $name")
                    assertEquals(value, getPluralString(env, plural, 2, *args), "$lang $key other")
                    assertEquals(if (lang == "en") expected.getValue("$key.one") else value, getPluralString(env, plural, 1, *args), "$lang $key one")
                    continue
                }
                val resource = assertNotNull(Res.allStringResources[name], "missing resource $name")
                assertEquals(value, getString(env, resource, *args), "$lang $key")
            }
        }
    }

    @Test fun tokensFollowTheContract() {
        val dark = LarmuTokens.Theme.dark
        assertEquals(dark.glassSolid, dark.withoutBlur().glass)
        assertEquals(dark.sheetSolid, dark.withoutBlur().sheet)
        assertEquals(LarmuTokens.Sky.night, LarmuTokens.Sky.alwaysDark)
        assertEquals(listOf("night", "dawn", "day", "dusk"), LarmuTokens.Sky.order.map { it.name })
        assertEquals("light", LarmuTokens.Sky.day.theme)
        assertEquals(100f, LarmuTokens.Type.fsRing.value)
        assertEquals((2 * PI / 0.46).let { it * it }.toFloat(), LarmuTokens.Motion.nav.stiffness, 1e-3f)
        assertEquals(LarmuTokens.BackdropStyle(22.dp, 1.4f), LarmuTokens.Backdrop.glass)
    }
}
