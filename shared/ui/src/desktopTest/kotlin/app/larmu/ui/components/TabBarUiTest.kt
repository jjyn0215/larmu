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
     * Review round 2 [Medium]: going anywhere but into the dial, it spins out in 160 ms (css `vt-fab-out`) and is gone then —
     * not left on screen invisible and tappable while a spin on the pop's timing (140 ms late, ~400 ms) finishes.
     */
    @Test fun theFabIsGoneOnceItsSpinOutEnds() = bar { setShown ->
        mainClock.autoAdvance = false
        setShown(false)
        mainClock.advanceTimeBy(64)
        assertTrue(fabWidth() != null, "still leaving at 64 ms")
        mainClock.advanceTimeBy(160)
        assertEquals(null, fabWidth(), "gone after its 160 ms exit: nothing left to tap")
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals(null, fabWidth())
    }

    @Test fun theFabPopsInAgainWhenItComesBack() = bar { setShown ->
        assertEquals(68, fabWidth())
        setShown(false)
        waitForIdle()
        mainClock.autoAdvance = false
        setShown(true)
        mainClock.advanceTimeBy(64) // inside the 140 ms before the pop starts
        val early = fabWidth()
        assertTrue(early != null && early < 40, "still small (scale .4) at the start of its pop: $early")
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals(68, fabWidth())
    }
}
