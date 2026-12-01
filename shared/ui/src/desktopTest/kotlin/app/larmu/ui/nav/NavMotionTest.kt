package app.larmu.ui.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.larmu.ui.TestScreen
import app.larmu.ui.platform.BackPort
import app.larmu.ui.platform.BackProgress
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.theme.Motion
import app.larmu.ui.theme.SkyStage
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The one screen change (2026-12-01 사용자 결정, [Motion.SCREEN_MILLIS] and its kin): push, pop and tab are the same M3 shared
 * axis X — both screens 24 dp along X over 300 ms, the old one fading out in the first 90, the new one in over the rest —, and
 * only the direction differs: forward for a push or a tab to the right, back for a pop or a tab to the left. Reduced motion:
 * a 150 ms crossfade, nothing moves. Every screen here is one flat colour over the night sky, tagged with its route.
 */
@OptIn(ExperimentalTestApi::class)
class NavMotionTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    @Test fun theTokens() {
        assertEquals(300, Motion.SCREEN_MILLIS)
        assertEquals(90, Motion.SCREEN_OUT_MILLIS)
        assertEquals(24, Motion.SCREEN_SHIFT_DP)
        assertEquals(150, Motion.REDUCED_FADE_MILLIS)
        assertEquals(Motion.REDUCED_FADE_MILLIS, BACK_REDUCED_MILLIS, "a reduced back gesture settles on the same crossfade")
    }

    @Test fun pushesAndTabsToTheRightGoForwardPopsAndTabsToTheLeftGoBack() {
        assertEquals(1, screenDirection(NavChange.PUSH, Route.Today, Route.Settings), "push")
        assertEquals(-1, screenDirection(NavChange.POP, Route.Settings, Route.Today), "pop")
        assertEquals(1, screenDirection(NavChange.TAB, Route.Today, Route.History), "a tab to the right")
        assertEquals(-1, screenDirection(NavChange.TAB, Route.History, Route.Together), "a tab to the left")
        assertEquals(-1, screenDirection(NavChange.TAB, Route.Together, Route.Today), "back from 함께 to 오늘 is a tab to the left")
        // Design `navInfo`: a tab only between tab roots; leaving a pushed screen for another tab's root goes back.
        assertEquals(-1, screenDirection(NavChange.TAB, Route.Group("g"), Route.History))
    }

    private class NoBack : BackPort {
        @androidx.compose.runtime.Composable override fun Handler(enabled: Boolean, onBack: () -> Unit) = Unit
        @androidx.compose.runtime.Composable override fun PredictiveHandler(enabled: Boolean, onProgress: (BackProgress) -> Unit, onCancel: () -> Unit, onBack: () -> Unit) = Unit
    }

    private val colors = mapOf(Route.Today to Color.Red, Route.Settings to Color.Green, Route.History to Color.Blue, Route.Together to Color.Green)

    private fun host(nav: Navigator, reduce: Boolean = false, block: SkikoComposeUiTest.() -> Unit) =
        runSkikoComposeUiTest(size = Size(400f, 800f), density = Density(1f)) {
            setContent {
                TestScreen(stage = SkyStage.NIGHT, reduceMotion = reduce, ports = remember { PreviewPorts(back = NoBack()) }) {
                    LarmuNavHost(nav) { entry -> Box(Modifier.size(400.dp, 800.dp).background(colors.getValue(entry.route)).testTag(entry.route.key)) }
                }
            }
            waitForIdle()
            block()
        }

    private fun SkikoComposeUiTest.frame() = mainClock.advanceTimeBy(16)
    private fun SkikoComposeUiTest.x(route: Route) = onAllNodes(hasTestTag(route.key)).fetchSemanticsNodes().singleOrNull()?.positionInRoot?.x

    /** One frame of a change: where the new and the old screen are along X (null: not composed), and the centre pixel. */
    private class Frame(val new: Float?, val old: Float?, val centre: Color)

    private fun SkikoComposeUiTest.change(from: Route, to: Route, frames: Int = 24, go: () -> Unit): List<Frame> {
        mainClock.autoAdvance = false
        go()
        val seen = (1..frames).map { frame(); Frame(x(to), x(from), onRoot().captureToImage().toPixelMap()[200, 400]) }
        mainClock.autoAdvance = true
        waitForIdle()
        return seen
    }

    /** Where the screens are, signed by [direction] so that forward is +: the same for every change that is the same. */
    private fun List<Frame>.along(direction: Int) = map { f -> f.new?.times(direction) to f.old?.times(direction) }

    private fun near(a: Float?, b: Float?) = (a == null && b == null) || (a != null && b != null && abs(a - b) < 0.6f)

    @Test fun pushPopAndTabAreOneChangeInTwoDirections() {
        val nav = Navigator.start()
        host(nav) {
            val push = change(Route.Today, Route.Settings) { nav.push(Route.Settings) }
            val changes = listOf(
                "pop" to (-1 to change(Route.Settings, Route.Today) { nav.back() }),
                "a tab to the right" to (1 to change(Route.Today, Route.History) { nav.selectTab(Route.History) }),
                "a tab to the left" to (-1 to change(Route.History, Route.Together) { nav.selectTab(Route.Together) }),
                "back from 함께 to 오늘" to (-1 to change(Route.Together, Route.Today) { nav.back() }),
            )
            val way = push.along(1)
            // The push itself: the new screen from +24 dp to its place, the old one towards −24 and gone with the change.
            val new = way.mapNotNull { it.first }
            assertTrue(new.first() in 18f..24.6f && new.zipWithNext().all { (a, b) -> b <= a + 0.01f } && abs(new.last()) < 0.6f, "push: the new screen from +24 dp to its place: $way")
            val old = way.mapNotNull { it.second }
            assertTrue(old.first() > -6f && old.zipWithNext().all { (a, b) -> b <= a + 0.01f } && old.last() < -20f && way.last().second == null, "push: the old one towards −24 dp, then gone: $way")
            // Fade-through: the old screen is gone in its 90 ms before the new one shows; the new one is there by the end.
            val red = push.map { it.centre.red }
            val green = push.map { it.centre.green }
            val oldGone = red.indexOfFirst { it < 0.15f }
            assertTrue(oldGone in 3..8, "the old screen fades out in 90 ms: $red")
            assertTrue(green.take(oldGone).all { it < 0.15f } && green.last() > 0.98f && green.count { it > 0.05f && it < 0.95f } >= 3, "the new one fades in after it, over the rest: $green")
            for ((name, change) in changes) {
                val (direction, frames) = change
                val other = frames.along(direction)
                assertTrue(way.indices.all { near(way[it].first, other[it].first) && near(way[it].second, other[it].second) }, "$name is the push's change, the other way: push $way, $name $other")
            }
        }
    }

    @Test fun reducedMotionIsOneCrossfadeForEveryChange() {
        val nav = Navigator.start()
        host(nav, reduce = true) {
            for ((name, step) in listOf<Pair<String, () -> List<Frame>>>(
                "push" to { change(Route.Today, Route.Settings) { nav.push(Route.Settings) } },
                "pop" to { change(Route.Settings, Route.Today) { nav.back() } },
                "tab" to { change(Route.Today, Route.History) { nav.selectTab(Route.History) } },
            )) {
                val frames = step()
                assertTrue(frames.all { (it.new ?: 0f) == 0f && (it.old ?: 0f) == 0f }, "$name: nothing moves: ${frames.map { it.new to it.old }}")
                val both = frames.indexOfFirst { it.new != null && it.old != null && it.centre.red + it.centre.green + it.centre.blue in 0.3f..2f }
                val mixed = frames.filter { f -> listOf(f.centre.red, f.centre.green, f.centre.blue).count { it > 0.1f } >= 2 }
                assertTrue(both >= 0 && mixed.size >= 3, "$name: the two screens crossfade over several frames: ${frames.map { it.centre }}")
                assertTrue(frames.last().old == null, "$name: and the old one is gone at the end")
            }
        }
    }
}
