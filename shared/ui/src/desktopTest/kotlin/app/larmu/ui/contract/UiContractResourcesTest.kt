package app.larmu.ui.contract

import app.larmu.ui.resources.Res
import app.larmu.ui.resources.allStringResources
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import org.jetbrains.compose.resources.ResourceEnvironment
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.rememberResourceEnvironment
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** P4 → P10 pipeline: every ui-contract string comes back verbatim from the generated Compose MP resources, per locale. */
class UiContractResourcesTest {
    private val contract = File(requireNotNull(System.getProperty("larmu.uiContract")) { "larmu.uiContract not set" })
    private fun strings(lang: String) = Json.parseToJsonElement(contract.resolve("i18n/strings.json").readText()).jsonObject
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
            assertEquals(expected.size, Res.allStringResources.size, "resource count ($lang)")
            for ((key, value) in expected) {
                val name = key.replace('.', '_').replace('-', '_')
                val resource = assertNotNull(Res.allStringResources[name], "missing resource $name")
                // Passing "{name}" back for %N$s restores the contract text, so whitespace, escapes and order are all checked.
                val args = LarmuStringArgs.order[name].orEmpty().map { "{$it}" }.toTypedArray()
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
    }
}
