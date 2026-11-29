package app.larmu.ui.contract

import app.larmu.ui.resources.Res
import app.larmu.ui.resources.allPluralStringResources
import app.larmu.ui.resources.allStringResources
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import org.jetbrains.compose.resources.ResourceEnvironment
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.rememberResourceEnvironment
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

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
