package app.larmu.ui.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import app.larmu.ui.ProvideResumedLifecycle
import app.larmu.ui.TestPretendard
import app.larmu.ui.nav.AppEntry
import app.larmu.ui.nav.Navigator
import app.larmu.ui.nav.Route
import app.larmu.ui.platform.PreviewAlarms
import app.larmu.ui.platform.PreviewEngine
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.theme.ThemeMode
import app.larmu.ui.withLocale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** O9 on the shared side: `LarmuApp(entry)` is applied once, over the stack that is there, and handed back. */
@OptIn(ExperimentalTestApi::class)
class OutsideEntryUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    @BeforeTest fun main() = Dispatchers.setMain(Dispatchers.Unconfined)
    @AfterTest fun noMain() = Dispatchers.resetMain()

    private val clock = object : Clock { override fun now() = Instant.parse("2026-10-23T22:00:00Z") }

    private class Host {
        var entry by mutableStateOf<AppEntry?>(null)
        val consumed = mutableListOf<String>()
    }

    private fun app(nav: Navigator, host: Host, block: SkikoComposeUiTest.() -> Unit) =
        runSkikoComposeUiTest(size = Size(720f, 1600f), density = Density(2f)) {
            setContent {
                val ports = remember { PreviewPorts(engine = PreviewEngine.withIssues(emptySet(), clock), alarms = PreviewAlarms(emptyList())) }
                ProvideResumedLifecycle {
                    LarmuApp(ports, ThemeMode.FOLLOW_SKY, reduceMotion = true, navigator = nav, clock = clock, zone = { TimeZone.of("UTC") }, fontFamily = TestPretendard,
                        entry = host.entry, onEntry = { id -> host.consumed += id; if (host.entry?.id == id) host.entry = null })
                }
            }
            waitForIdle()
            block()
        }

    private fun SkikoComposeUiTest.has(text: String) = onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun anEntryIsAppliedOnceOverTheStackThatIsThere() = withLocale("ko") {
        val nav = Navigator.start(Route.History) // as restored
        val host = Host()
        app(nav, host) {
            host.entry = AppEntry("n1", Route.Settings)
            waitForIdle()
            assertEquals(listOf(Route.History, Route.Settings), nav.backStack.map { it.route })
            assertEquals(listOf("n1"), host.consumed)
            nav.back()
            waitForIdle()
            // The same entry handed in again (a host that kept it, a recreated one): not applied twice.
            host.entry = AppEntry("n1", Route.Settings)
            waitForIdle()
            assertEquals(listOf(Route.History), nav.backStack.map { it.route })
            assertEquals(listOf("n1", "n1"), host.consumed, "handed back so the host can let go of it")
        }
    }

    @Test fun aLinkThatCannotBeReadOpensTodayWithANote() = withLocale("ko") {
        val nav = Navigator.start(Route.Together)
        val host = Host()
        app(nav, host) {
            host.entry = AppEntry("n2", null)
            waitForIdle()
            assertEquals(listOf(Route.Today), nav.backStack.map { it.route })
            assertTrue(has("링크를 열 수 없어요."))
            host.entry = AppEntry("n3", Route.Result("a-1")) // not a way in from outside
            waitForIdle()
            assertEquals(listOf(Route.Today), nav.backStack.map { it.route })
        }
    }

    /**
     * A5 review M1: an entry never closes an open screen. Another tab goes under the editor (its draft stays, said once);
     * a link that cannot be read leaves the open screens as they are and says so instead of claiming 오늘 is open.
     */
    @Test fun anEntryKeepsTheOpenEditorAndItsDraft() = withLocale("ko") {
        val nav = Navigator.start().apply { push(Route.Edit()) }
        val host = Host()
        app(nav, host) {
            onNode(hasSetTextAction() and hasContentDescription("이름")).performScrollTo().performTextReplacement("새벽 수영")
            waitForIdle()
            host.entry = AppEntry("n4", Route.History)
            waitForIdle()
            assertEquals(listOf(Route.History, Route.Edit()), nav.backStack.map { it.route })
            assertTrue(has("새벽 수영"), "the draft is still in the editor")
            assertTrue(has("열려 있던 화면은 그대로 두었어요."))
            mainClock.advanceTimeBy(6_000) // the snackbar before goes first
            waitForIdle()
            host.entry = AppEntry("n5", null)
            waitForIdle()
            assertEquals(listOf(Route.History, Route.Edit()), nav.backStack.map { it.route }, "not even the tab underneath changes")
            assertTrue(has("링크를 열 수 없어요."))
            assertTrue(onAllNodes(androidx.compose.ui.test.hasText("링크를 열 수 없어요.")).fetchSemanticsNodes().size == 1, "said once")
            assertTrue(has("새벽 수영"))
        }
    }
}
