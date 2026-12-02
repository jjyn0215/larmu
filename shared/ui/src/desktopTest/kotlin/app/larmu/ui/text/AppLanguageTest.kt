package app.larmu.ui.text

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.set_lang
import app.larmu.ui.withLocale
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.ResourceEnvironment
import org.jetbrains.compose.resources.rememberResourceEnvironment
import org.jetbrains.compose.resources.stringResource
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * lang-flicker: a language change inside the composition. The platform default alone reaches nothing that skips; a new
 * [ProvideAppLanguage] tag composes everything below again — a skipping child, a lazy item, a popup's own composition, a
 * message loaded in the composition's environment, what is remembered under [LocalAppLanguage] — with the language's
 * direction, and what the screen remembers stays.
 */
@OptIn(ExperimentalTestApi::class)
class AppLanguageTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    private var tag by mutableStateOf("ko")

    private fun ComposeUiTest.texts() = listOf("skipping", "lazy", "popup").map { node ->
        onNodeWithTag(node, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }
    }

    private fun switchTo(language: String, retag: Boolean) {
        Locale.setDefault(Locale.forLanguageTag(language)) // first, as the app does
        if (retag) tag = language
    }

    @Test fun aNewTagReachesEveryStringAndKeepsWhatIsRemembered() = withLocale("ko") {
        val remembered = mutableSetOf<Any>()
        var environment: ResourceEnvironment? = null
        var keyed = ""
        var direction: LayoutDirection? = null
        runComposeUiTest {
            setContent {
                ProvideAppLanguage(tag, if (tag == "ar") LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    remembered += remember { Any() }
                    keyed = remember(LocalAppLanguage.current) { Locale.getDefault().language }
                    direction = LocalLayoutDirection.current
                    environment = rememberResourceEnvironment()
                    SkippingLabel()
                    LazyColumn { item { BasicText(stringResource(Res.string.set_lang), Modifier.testTag("lazy")) } }
                    Popup { BasicText(stringResource(Res.string.set_lang), Modifier.testTag("popup")) }
                }
            }
            val loaded = { runBlocking { UiText.of(Res.string.set_lang).load(environment!!) } }
            waitForIdle()
            assertEquals(List(3) { "언어" }, texts())

            switchTo("en", retag = false)
            waitForIdle()
            assertEquals("언어", texts().first(), "the default alone: a skipping child keeps the old language")

            switchTo("en", retag = true)
            waitForIdle()
            assertEquals(List(3) { "Language" }, texts(), "every string in the new language")
            assertEquals("Language", loaded(), "a message loaded in the composition's environment")
            assertEquals(1, remembered.size, "what the screen remembers stays")
            assertEquals("en", keyed, "what is remembered with the language as a key is read again")

            switchTo("ko", retag = true)
            waitForIdle()
            assertEquals(List(3) { "언어" }, texts(), "and back")
            assertEquals(1, remembered.size)
            assertEquals(LayoutDirection.Ltr, direction)

            switchTo("ar", retag = true)
            waitForIdle()
            assertEquals(LayoutDirection.Rtl, direction, "the language's direction")
        }
    }
}

/** Top level and without parameters, so it skips unless something it reads changes. */
@Composable
private fun SkippingLabel() = BasicText(stringResource(Res.string.set_lang), Modifier.testTag("skipping"))
