package app.larmu.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import app.larmu.ui.TestScreen
import app.larmu.ui.icons.LarmuIcons
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 2026-11-29: the tab pill's width follows the FAB as it comes and goes (keyboard, a tab root without it) with the nav
 * spring — no jump — and at once with reduced motion.
 */
@OptIn(ExperimentalTestApi::class)
class TabBarUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    private fun SkikoComposeUiTest.tabWidth(): Int =
        onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).fetchSemanticsNodes().first().size.width

    private fun bar(reduce: Boolean, block: SkikoComposeUiTest.(setFab: (Boolean) -> Unit) -> Unit) =
        runSkikoComposeUiTest(size = Size(400f, 800f), density = Density(1f)) {
            var fab by mutableStateOf(true)
            setContent {
                TestScreen(reduceMotion = reduce) {
                    Box(Modifier.fillMaxSize()) {
                        FloatingTabBar(true, listOf(TabItem(LarmuIcons.sunrise, "오늘"), TabItem(LarmuIcons.users, "함께"), TabItem(LarmuIcons.history, "기록")), 0, {},
                            fab = { Fab("알람 추가", {}, LarmuIcons.plus, visible = fab) })
                    }
                }
            }
            waitForIdle()
            block { fab = it }
        }

    @Test fun thePillWidensAndNarrowsWithTheFabSmoothly() = bar(reduce = false) { setFab ->
        val withFab = tabWidth()
        mainClock.autoAdvance = false
        setFab(false)
        mainClock.advanceTimeBy(96)
        val between = tabWidth()
        mainClock.autoAdvance = true
        waitForIdle()
        val without = tabWidth()
        // The FAB and its gap (68 + 10 dp) shared over three tabs.
        assertTrue(abs((without - withFab) - 78 / 3) <= 1, "with $withFab, without $without")
        assertTrue(between in (withFab + 1) until without, "on its way: $between between $withFab and $without")
        mainClock.autoAdvance = false
        setFab(true)
        mainClock.advanceTimeBy(96)
        val narrowing = tabWidth()
        assertTrue(narrowing in (withFab + 1) until without, "narrowing on its way: $narrowing")
        mainClock.autoAdvance = true
        waitForIdle()
        assertEquals(withFab, tabWidth())
    }

    @Test fun reducedMotionChangesTheWidthAtOnce() = bar(reduce = true) { setFab ->
        val withFab = tabWidth()
        mainClock.autoAdvance = false
        setFab(false)
        mainClock.advanceTimeBy(32)
        val without = tabWidth()
        assertTrue(abs((without - withFab) - 78 / 3) <= 1, "at once: with $withFab, then $without")
        setFab(true)
        mainClock.advanceTimeBy(32)
        assertEquals(withFab, tabWidth())
    }
}
