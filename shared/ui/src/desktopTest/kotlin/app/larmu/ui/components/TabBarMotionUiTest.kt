package app.larmu.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.larmu.ui.TestScreen
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.nav.LarmuNavHost
import app.larmu.ui.nav.NavHostState
import app.larmu.ui.nav.Navigator
import app.larmu.ui.nav.Route
import app.larmu.ui.nav.TabPreview
import app.larmu.ui.nav.isTab
import app.larmu.ui.theme.SkyStage
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The tab bar and the FAB in motion, frame by frame (S24+ 2026-12-01, DI-04 · DI-06; 2026-12-01 사용자 결정): the FAB going and
 * coming as the bar does, the bar and the FAB coming in with a back gesture's commit, and the indicator going with a gesture
 * between tab roots. Over black, so a pixel says what is drawn there.
 */
@OptIn(ExperimentalTestApi::class)
class TabBarMotionUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    private val tabs = listOf(TabItem(LarmuIcons.sunrise, "오늘"), TabItem(LarmuIcons.users, "함께"), TabItem(LarmuIcons.history, "기록"))

    private fun SkikoComposeUiTest.frame() = mainClock.advanceTimeBy(16)
    private fun SkikoComposeUiTest.pixels() = onRoot().captureToImage().toPixelMap()
    private fun Color.lum() = (red + green + blue) / 3f

    /**
     * 2026-12-01 사용자 결정: the FAB follows the tab bar's rule. Going (its screen pushed over), it neither moves, grows nor
     * turns — it fades with the bar on the screen change's fade and is gone in the same frame; coming back, the same.
     */
    @Test fun theFabGoesAndComesAsTheBarDoesAsItIs() {
        var visible by mutableStateOf(true)
        runSkikoComposeUiTest(size = Size(400f, 800f), density = Density(1f)) {
            setContent {
                TestScreen(stage = SkyStage.NIGHT) {
                    Box(Modifier.fillMaxSize().background(Color.Black)) {
                        FloatingTabBar(visible, tabs, selected = 0, onSelect = {}, fab = {
                            Fab("add", {}, LarmuIcons.plus, visible = visible, modifier = Modifier.align(Alignment.CenterEnd))
                        })
                    }
                }
            }
            waitForIdle()
            val node = onNode(hasContentDescription("add")).fetchSemanticsNode()
            val at = node.positionInRoot
            val size = node.size
            val fx = (node.boundsInRoot.center.x + 14).roundToInt(); val fy = (node.boundsInRoot.center.y + 14).roundToInt()
            val bx = 60; val by = fy // on the pill, in the selected tab
            val rest = pixels()
            val fabRest = rest[fx, fy]; val barRest = rest[bx, by]
            for (going in listOf(true, false)) {
                val way = if (going) "going" else "coming"
                mainClock.autoAdvance = false
                visible = !going
                val fab = mutableListOf<Float>()
                val bar = mutableListOf<Float>()
                repeat(24) {
                    frame()
                    onAllNodes(hasContentDescription("add")).fetchSemanticsNodes().forEach {
                        assertTrue(abs(it.positionInRoot.x - at.x) < 0.1f && abs(it.positionInRoot.y - at.y) < 0.1f && it.size == size, "$way: the FAB where it is, at its size, upright (${it.positionInRoot} ${it.size})")
                    }
                    val img = pixels()
                    fab += img[fx, fy].red / fabRest.red
                    bar += img[bx, by].lum() / barRest.lum()
                }
                assertTrue(fab.indices.all { abs(fab[it] - bar[it]) < 0.08f }, "$way: the FAB fades as the bar does, frame by frame: FAB $fab, bar $bar")
                if (going) assertTrue(fab.indexOfFirst { it < 0.02f } in 2..8, "going: gone with the old screen's 90 ms: $fab")
                else assertTrue(fab.take(5).all { it < 0.02f } && fab.count { it > 0.05f && it < 0.95f } >= 3 && fab.last() > 0.98f, "coming: with the new screen, after the old one is gone: $fab")
                mainClock.autoAdvance = true
                waitForIdle()
            }
        }
    }

    /**
     * Review 2026-12-01 (Low): a push undone at once — back within the old screen's 90 ms fade. The change plays backwards from
     * where it is: the screen comes back the way it went (as a new change it went out to 0 for some frames first — a blink),
     * and the tab bar and the FAB with it, never behind it and without the new screen's 90 ms wait.
     * 오늘 is red over the top of the window, the bar and the FAB below it over black.
     */
    @Test fun aPushUndoneAtOnceBringsTheBarBackWithItsScreen() {
        val nav = Navigator.start()
        val state = NavHostState(nav.top)
        runSkikoComposeUiTest(size = Size(400f, 800f), density = Density(1f)) {
            setContent {
                TestScreen(stage = SkyStage.NIGHT) {
                    Box(Modifier.fillMaxSize().background(Color.Black)) {
                        LarmuNavHost(nav, state = state) { entry ->
                            Box(Modifier.size(400.dp, 560.dp).background(if (entry.route == Route.Today) Color.Red else Color.Green))
                        }
                        // As the app has them: what the screen shown has, coming in with it as the host says.
                        val tabRoot = state.top.route.isTab
                        val arriving = state.arrivingByBack { it.route.isTab }
                        FloatingTabBar(tabRoot, tabs, selected = 0, onSelect = {}, arriving = arriving, fab = {
                            Fab("add", {}, LarmuIcons.plus, visible = tabRoot, arriving = arriving, modifier = Modifier.align(Alignment.CenterEnd))
                        })
                    }
                }
            }
            waitForIdle()
            val node = onNode(hasContentDescription("add")).fetchSemanticsNode()
            val fx = (node.boundsInRoot.center.x + 14).roundToInt(); val fy = (node.boundsInRoot.center.y + 14).roundToInt()
            val bx = 60; val by = fy
            val rest = pixels()
            val fabRest = rest[fx, fy]; val barRest = rest[bx, by]
            for (undoAfter in listOf(1, 3, 5)) {
                mainClock.autoAdvance = false
                nav.push(Route.Settings)
                repeat(undoAfter) { frame() }
                nav.back()
                val screen = mutableListOf<Float>()
                val fab = mutableListOf<Float>()
                val bar = mutableListOf<Float>()
                repeat(30) {
                    frame()
                    val img = pixels()
                    screen += img[200, 280].red
                    fab += img[fx, fy].red / fabRest.red
                    bar += img[bx, by].lum() / barRest.lum()
                }
                val step = "back ${undoAfter * 16} ms into the push"
                assertTrue(screen.indices.all { fab[it] >= screen[it] - 0.1f && bar[it] >= screen[it] - 0.1f },
                    "$step: the bar and the FAB never behind their screen: screen $screen, FAB $fab, bar $bar")
                fun rises(xs: List<Float>) = xs.zipWithNext().all { (a, b) -> b >= a - 0.02f }
                assertTrue(rises(screen) && rises(fab) && rises(bar), "$step: played backwards from where they are, no dip on the way (a blink): screen $screen, FAB $fab, bar $bar")
                assertTrue(screen.drop(6).all { it > 0.98f } && fab.drop(6).all { it > 0.98f }, "$step: back within the time it had run (+ the bar's 90 ms): screen $screen, FAB $fab")
                assertTrue(screen.last() > 0.98f && fab.last() > 0.98f && bar.last() > 0.98f, "$step: all back: screen $screen, FAB $fab, bar $bar")
                mainClock.autoAdvance = true
                waitForIdle()
                assertEquals(Route.Today, state.top.route)
            }
        }
    }

    /**
     * DI-04: after a back gesture's commit the bar and the FAB are the screen under's — there, in place, showing by how far
     * the one above has gone (the commit's own frames), not sliding in 120 ms later and popping in after 140.
     */
    @Test fun theBarAndTheFabComeInPlaceWithABackGesturesCommit() {
        for (byBack in listOf(true, false)) {
            var visible by mutableStateOf(true)
            var gone by mutableFloatStateOf(0f)
            var committing by mutableStateOf(false)
            runSkikoComposeUiTest(size = Size(400f, 800f), density = Density(1f)) {
                setContent {
                    TestScreen(stage = SkyStage.NIGHT) {
                        Box(Modifier.fillMaxSize().background(Color.Black)) {
                            val arriving = remember { { gone } }.takeIf { committing }
                            FloatingTabBar(visible, tabs, selected = 0, onSelect = {}, arriving = arriving, fab = {
                                Fab("add", {}, LarmuIcons.plus, visible = visible, arriving = arriving, modifier = Modifier.align(Alignment.CenterEnd))
                            })
                        }
                    }
                }
                waitForIdle()
                val fab = onNode(hasContentDescription("add")).fetchSemanticsNode().boundsInRoot
                val fx = (fab.center.x + 14).roundToInt(); val fy = (fab.center.y + 14).roundToInt()
                val bx = 60; val by = fy // on the pill, in the selected tab
                val rest = pixels()
                val fabRest = rest[fx, fy]; val barRest = rest[bx, by]
                assertTrue(fabRest.red > 0.5f && barRest.lum() > 0.03f, "at rest: the FAB's accent and the pill ($fabRest, $barRest)")
                visible = false
                waitForIdle()
                assertTrue(pixels()[fx, fy].lum() < 0.02f && pixels()[bx, by].lum() < 0.02f, "gone")
                mainClock.autoAdvance = false
                if (byBack) {
                    gone = 0f; committing = true; visible = true
                    for (step in listOf(0f, 0.1f, 0.35f, 0.7f, 1f)) {
                        gone = step
                        frame()
                        val img = pixels()
                        assertEquals(step, img[fx, fy].red / fabRest.red, 0.04f, "the FAB shows by how far the screen above has gone ($step)")
                        assertEquals(step, img[bx, by].lum() / barRest.lum(), 0.06f, "and the bar, in place ($step)")
                    }
                    committing = false
                    frame()
                    assertEquals(1f, pixels()[fx, fy].red / fabRest.red, 0.02f, "the commit over: there, as it was")
                } else {
                    visible = true
                    val fabIn = mutableListOf<Float>()
                    val barIn = mutableListOf<Float>()
                    repeat(9) { frame(); val img = pixels(); fabIn += img[fx, fy].red / fabRest.red; barIn += img[bx, by].lum() / barRest.lum() }
                    assertTrue(fabIn[4] < 0.1f && barIn[4] < 0.1f, "by itself: both come in with a new screen, after the old one's 90 ms: FAB $fabIn, bar $barIn")
                }
                mainClock.autoAdvance = true
                waitForIdle()
                val back = pixels()
                assertTrue(abs(back[fx, fy].red - fabRest.red) < 0.02f && abs(back[bx, by].lum() - barRest.lum()) < 0.02f, "and both as they were")
            }
        }
    }

    /**
     * DI-06: a back gesture between tab roots. The indicator goes with the finger towards the tab it leads to, then on its
     * spring from there — on to that tab if the gesture commits, back if not. It stood still through the gesture.
     */
    @Test fun theIndicatorGoesWithABackGestureBetweenTabRoots() {
        var selected by mutableStateOf(2)
        var preview by mutableStateOf<TabPreview?>(null)
        var fraction by mutableFloatStateOf(0f)
        runSkikoComposeUiTest(size = Size(400f, 800f), density = Density(1f)) {
            setContent {
                TestScreen(stage = SkyStage.NIGHT) {
                    Box(Modifier.fillMaxSize().background(Color.Black)) {
                        FloatingTabBar(true, tabs, selected = selected, onSelect = {}, preview = preview, fab = { Box(Modifier.size(68.dp)) })
                    }
                }
            }
            waitForIdle()
            // The pill: 16 px from each side, the FAB's 78 px kept at its end, 6 px of padding: three tabs of 92 px from x = 22.
            val item = (400 - 32 - 78 - 12) / 3
            val row = 800 - 10 - 68 + 6 + 5 // 5 px into the indicator's own height: above every icon
            fun at(): Float {
                val img = pixels()
                // The indicator is the long lighter stretch of that row inside the pill (the pill's own edge is lit too, for
                // a pixel or two); its middle, in tabs from the first.
                var best = 0 until 0
                var from = -1
                for (x in 22..22 + item * 3) {
                    val on = x < 22 + item * 3 && img[x, row].lum() > lit
                    if (on && from < 0) from = x
                    if (!on && from >= 0) { if (x - from > best.last - best.first + 1) best = from until x; from = -1 }
                }
                assertTrue(best.last - best.first > item / 2, "an indicator in the row: $best")
                return ((best.first + best.last) / 2f - 22 - item / 2f) / item
            }
            val restImg = pixels()
            lit = (restImg[22 + item * 2 + item / 2, row].lum() + restImg[22 + item / 2, row].lum()) / 2f
            assertTrue(restImg[22 + item * 2 + item / 2, row].lum() > restImg[22 + item / 2, row].lum() + 0.02f, "the indicator is lighter than the pill")
            assertEquals(2f, at(), 0.05f, "at rest on 기록")
            mainClock.autoAdvance = false
            preview = TabPreview(0) { fraction }
            for (f in listOf(0.1f, 0.25f, 0.4f, 0.6f, 0.8f)) {
                fraction = f
                repeat(2) { frame() }
                assertEquals(2f - 2f * f, at(), 0.06f, "with the finger at $f of the way to 오늘")
            }
            // Cancelled: back on its spring.
            preview = null
            repeat(5) { frame() }
            val backing = at()
            assertTrue(backing > 0.45f && backing < 1.9f, "on its way back on the tab spring, not there in a frame ($backing)")
            mainClock.autoAdvance = true
            waitForIdle()
            assertEquals(2f, at(), 0.05f, "cancelled: back on 기록")
            // Committed: on to 오늘 from where the finger left it.
            mainClock.autoAdvance = false
            preview = TabPreview(0) { fraction }
            fraction = 0.5f
            repeat(2) { frame() }
            assertEquals(1f, at(), 0.06f)
            preview = null
            selected = 0
            repeat(5) { frame() }
            val going = at()
            assertTrue(going > 0.05f && going < 0.97f, "on from there on the tab spring, not there in a frame ($going)")
            mainClock.autoAdvance = true
            waitForIdle()
            assertEquals(0f, at(), 0.05f, "committed: on 오늘")
            // Review 2026-12-01 [3]: a tab chosen while the gesture drags ends the preview with that change — the indicator
            // goes on from where it is to the chosen tab, never by way of the gesture's tab from the new one.
            selected = 2
            waitForIdle()
            mainClock.autoAdvance = false
            preview = TabPreview(0) { fraction }
            fraction = 0.25f
            repeat(2) { frame() }
            assertEquals(1.5f, at(), 0.06f)
            preview = null
            selected = 1
            val way = (1..6).map { frame(); at() }
            assertTrue(way.all { it in 0.9f..1.56f } && way.zipWithNext().all { (a, b) -> b <= a + 0.02f }, "from 1.5 on to 함께 on the tab spring, no jump: $way")
            mainClock.autoAdvance = true
            waitForIdle()
            assertEquals(1f, at(), 0.05f, "on 함께")
        }
    }

    private var lit = 0f
}
