package app.larmu.ui.nav

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import app.larmu.ui.TestScreen
import app.larmu.ui.platform.BackPort
import app.larmu.ui.platform.BackProgress
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.theme.AppText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The screen host: each entry keeps its saved UI state and ViewModel until it leaves the stack; the predictive back
 * gesture shows the previous screen underneath, cancels back or commits to it.
 */
@OptIn(ExperimentalTestApi::class)
class NavHostUiTest {
    private class FakeBack : BackPort {
        var enabled = false
        var progress: ((BackProgress) -> Unit)? = null
        var cancel: (() -> Unit)? = null
        var commit: (() -> Unit)? = null

        @Composable override fun Handler(enabled: Boolean, onBack: () -> Unit) = Unit

        @Composable override fun PredictiveHandler(enabled: Boolean, onProgress: (BackProgress) -> Unit, onCancel: () -> Unit, onBack: () -> Unit) {
            this.enabled = enabled
            progress = onProgress; cancel = onCancel; commit = onBack
        }
    }

    /** Counts its own clearing, like a screen's state holder. */
    class Probe(private val cleared: MutableList<String>, private val name: String) : ViewModel() {
        var created = 0
        override fun onCleared() { cleared += name }
    }

    private fun SkikoComposeUiTest.shown(text: String) = onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun host(back: FakeBack, nav: Navigator, cleared: MutableList<String>, reduce: Boolean = false, block: SkikoComposeUiTest.() -> Unit) =
        runSkikoComposeUiTest(size = Size(400f, 800f), density = Density(1f)) {
            setContent {
                TestScreen(reduceMotion = reduce, ports = androidx.compose.runtime.remember { PreviewPorts(back = back) }) {
                    LarmuNavHost(nav) { entry ->
                        val probe = viewModel { Probe(cleared, entry.route.key) }
                        var taps by rememberSaveable { mutableStateOf(0) }
                        Column {
                            AppText("${entry.route.key} taps=$taps", Modifier.clickable { taps++ })
                            AppText("vm ${probe.hashCode()}")
                        }
                    }
                }
            }
            waitForIdle()
            block()
        }

    @Test fun savedStateAndViewModelsFollowTheStack() {
        val back = FakeBack()
        val nav = Navigator.start()
        val cleared = mutableListOf<String>()
        host(back, nav, cleared) {
            assertFalse(back.enabled, "오늘 root: the system handles back")
            onNodeWithText("today taps=0").performClick()
            onNodeWithText("today taps=1").performClick()
            waitForIdle()
            nav.push(Route.Settings)
            waitForIdle()
            assertTrue(shown("settings taps=0"))
            assertFalse(shown("today taps=2"), "the previous screen is not composed once the push settled")
            assertTrue(back.enabled)
            nav.back()
            waitForIdle()
            assertTrue(shown("today taps=2"), "the root kept its saved UI state")
            assertEquals(listOf("settings"), cleared, "the popped screen's ViewModel is cleared, the root's is not")
            nav.selectTab(Route.Together)
            waitForIdle()
            nav.selectTab(Route.Today)
            waitForIdle()
            assertTrue(shown("today taps=2"), "a tab root keeps its state across tab switches")
            assertEquals(listOf("settings"), cleared)
        }
    }

    @Test fun predictiveBackPreviewsCancelsAndCommits() {
        for (reduce in listOf(false, true)) {
            val back = FakeBack()
            val nav = Navigator.start()
            val cleared = mutableListOf<String>()
            host(back, nav, cleared, reduce) {
                nav.push(Route.Edit())
                waitForIdle()
                mainClock.autoAdvance = false
                back.progress!!(BackProgress(0.5f, fromLeftEdge = true))
                mainClock.advanceTimeBy(32)
                assertTrue(shown("today taps=0") && shown("edit taps=0"), "reduce=$reduce: the previous screen shows underneath while dragging")
                back.cancel!!()
                mainClock.autoAdvance = true
                waitForIdle()
                assertTrue(shown("edit taps=0") && !shown("today taps=0"), "reduce=$reduce: cancel returns to the screen")
                assertEquals(Route.Edit(), nav.top.route)
                mainClock.autoAdvance = false
                back.progress!!(BackProgress(0.3f, fromLeftEdge = false))
                mainClock.advanceTimeBy(32)
                back.progress!!(BackProgress(0.7f, fromLeftEdge = false))
                mainClock.advanceTimeBy(32)
                back.commit!!()
                mainClock.autoAdvance = true
                waitForIdle()
                assertEquals(Route.Today, nav.top.route)
                assertTrue(shown("today taps=0") && !shown("edit taps=0"), "reduce=$reduce: commit lands on the previous screen")
                assertEquals(listOf("edit"), cleared)
            }
        }
    }

    @Test fun backFromAnotherTabRootGoesToToday() {
        val back = FakeBack()
        val nav = Navigator.start(Route.History)
        host(back, nav, mutableListOf()) {
            assertTrue(back.enabled)
            mainClock.autoAdvance = false
            back.progress!!(BackProgress(0.6f, fromLeftEdge = true))
            mainClock.advanceTimeBy(32)
            assertTrue(shown("today taps=0") && shown("history taps=0"))
            back.commit!!()
            mainClock.autoAdvance = true
            waitForIdle()
            assertEquals(listOf(Route.Today), nav.backStack.map { it.route })
            assertFalse(back.enabled)
        }
    }

    /** A1 review L5: every back counts, even while the previous commit still animates (gesture or key). */
    @Test fun quickSuccessiveBacksPopEachTime() {
        for (gestureFirst in listOf(true, false)) {
            val back = FakeBack()
            val nav = Navigator.start()
            val cleared = mutableListOf<String>()
            host(back, nav, cleared) {
                nav.push(Route.Settings)
                waitForIdle()
                nav.push(Route.Edit())
                waitForIdle()
                mainClock.autoAdvance = false
                if (gestureFirst) {
                    back.progress!!(BackProgress(0.6f, fromLeftEdge = true))
                    mainClock.advanceTimeBy(32)
                }
                back.commit!!()
                mainClock.advanceTimeBy(48) // the first commit is still animating
                back.commit!!()
                mainClock.autoAdvance = true
                waitForIdle()
                assertEquals(listOf(Route.Today), nav.backStack.map { it.route }, "gestureFirst=$gestureFirst")
                assertTrue(shown("today taps=0") && !shown("settings taps=0") && !shown("edit taps=0"), "gestureFirst=$gestureFirst: lands on 오늘")
                assertEquals(setOf("edit", "settings"), cleared.toSet())
            }
        }
    }

    @Test fun backWithoutAGesturePops() {
        val back = FakeBack()
        val nav = Navigator.start()
        host(back, nav, mutableListOf()) {
            nav.push(Route.Settings)
            waitForIdle()
            back.commit!!() // a key or button back: no progress came first
            waitForIdle()
            assertEquals(Route.Today, nav.top.route)
            assertTrue(shown("today taps=0") && !shown("settings taps=0"))
        }
    }
    /** Shared elements (구슬) ride the host's transition and the gesture without breaking either. */
    @Test fun sharedElementsFollowPushAndPredictiveBack() {
        val back = FakeBack()
        val nav = Navigator.start()
        runSkikoComposeUiTest(size = Size(400f, 800f), density = Density(1f)) {
            setContent {
                TestScreen(ports = androidx.compose.runtime.remember { PreviewPorts(back = back) }) {
                    LarmuNavHost(nav) { entry ->
                        val big = entry.route != Route.Today
                        androidx.compose.foundation.layout.Box(
                            Modifier.size(if (big) 120.dp else 40.dp).sharedNavElement("orb").testTag("orb ${entry.route.key}"),
                        )
                    }
                }
            }
            waitForIdle()
            nav.push(Route.Settings)
            waitForIdle()
            onNodeWithTag("orb settings").fetchSemanticsNode()
            mainClock.autoAdvance = false
            back.progress!!(BackProgress(0.5f, fromLeftEdge = true))
            mainClock.advanceTimeBy(32)
            onNodeWithTag("orb today").fetchSemanticsNode()
            back.commit!!()
            mainClock.autoAdvance = true
            waitForIdle()
            assertEquals(Route.Today, nav.top.route)
            assertTrue(onAllNodes(hasTestTag("orb settings")).fetchSemanticsNodes().isEmpty())
        }
    }
}
