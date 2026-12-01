package app.larmu.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import app.larmu.ui.TestScreen
import app.larmu.ui.icons.LarmuIcons
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The FAB beside the tab pill (2026-11-29/30): on every tab root, so the pill keeps its place and its width never changes;
 * the FAB is its own layer, so it pops in again each time it comes back with the bar (not appearing as already shown).
 */
@OptIn(ExperimentalTestApi::class)
class TabBarUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    private fun SkikoComposeUiTest.tabWidth(): Int =
        onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).fetchSemanticsNodes().first().size.width
    private fun SkikoComposeUiTest.fabWidth(): Int? = onAllNodes(hasContentDescription("알람 추가")).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.width?.toInt()

    private fun bar(reduce: Boolean = false, block: SkikoComposeUiTest.(setShown: (Boolean) -> Unit) -> Unit) =
        runSkikoComposeUiTest(size = Size(400f, 800f), density = Density(1f)) {
            var shown by mutableStateOf(true)
            setContent {
                TestScreen(reduceMotion = reduce) {
                    Box(Modifier.fillMaxSize()) {
                        FloatingTabBar(shown, listOf(TabItem(LarmuIcons.sunrise, "오늘"), TabItem(LarmuIcons.users, "함께"), TabItem(LarmuIcons.history, "기록")), 0, {},
                            fab = { Fab("알람 추가", {}, LarmuIcons.plus, visible = shown, modifier = Modifier.align(Alignment.CenterEnd)) })
                    }
                }
            }
            waitForIdle()
            block { shown = it }
        }

    @Test fun thePillKeepsTheFabsPlace() = bar { setShown ->
        val width = tabWidth()
        // 400 − 2 × 16 gutter − 78 for the FAB and its gap, less the pill's 6 dp padding, over three tabs.
        assertEquals((400 - 32 - 78 - 12) / 3, width)
        setShown(false); waitForIdle(); setShown(true); waitForIdle()
        assertEquals(width, tabWidth(), "the same width every time it shows")
    }

    /**
     * 2026-12-01 사용자 결정: the FAB goes with its screen on the screen change's 90 ms fade and is gone then — at its own size
     * all the while, nothing left on screen invisible and tappable.
     */
    @Test fun theFabIsGoneWithItsScreensFade() = bar { setShown ->
        mainClock.autoAdvance = false
        setShown(false)
        mainClock.advanceTimeBy(32)
        assertEquals(68, fabWidth(), "still leaving at 32 ms, at its own size")
        mainClock.advanceTimeBy(96)
        assertEquals(null, fabWidth(), "gone after the 90 ms fade: nothing left to tap")
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals(null, fabWidth())
    }

    /** It comes back as itself: no pop, no scale — at its own size from the first frame, fading in with its screen. */
    @Test fun theFabComesBackAtItsOwnSize() = bar { setShown ->
        assertEquals(68, fabWidth())
        setShown(false)
        waitForIdle()
        mainClock.autoAdvance = false
        setShown(true)
        val widths = (1..20).map { mainClock.advanceTimeBy(16); fabWidth() }
        assertTrue(widths.all { it == 68 }, "at its own size all the way in: $widths")
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals(68, fabWidth())
    }
}
