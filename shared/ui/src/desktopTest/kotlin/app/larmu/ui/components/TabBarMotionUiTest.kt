package app.larmu.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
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
import app.larmu.ui.nav.ShareWay
import app.larmu.ui.nav.SharedKeys
import app.larmu.ui.nav.SharedTransitionHost
import app.larmu.ui.nav.TabPreview
import app.larmu.ui.nav.isTab
import app.larmu.ui.nav.sharedNavBounds
import app.larmu.ui.theme.SkyStage
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The tab bar and the FAB in motion, frame by frame (S24+ 2026-12-01, DI-01 · DI-04 · DI-06): the FAB becoming the new
 * alarm's dial, the bar and the FAB coming in with a back gesture's commit, and the indicator going with a gesture between
 * tab roots. Over black, so a pixel says what is drawn there.
 */
@OptIn(ExperimentalTestApi::class)
class TabBarMotionUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    private val tabs = listOf(TabItem(LarmuIcons.sunrise, "오늘"), TabItem(LarmuIcons.users, "함께"), TabItem(LarmuIcons.history, "기록"))

    private fun SkikoComposeUiTest.frame() = mainClock.advanceTimeBy(16)
    private fun SkikoComposeUiTest.pixels() = onRoot().captureToImage().toPixelMap()
    private fun Color.lum() = (red + green + blue) / 3f

    /** Where the morphing bounds are in one frame: over black, whatever is drawn (the FAB's surface, then the dial). */
    private class Bounds(val left: Int, val right: Int, val top: Int, val bottom: Int) {
        val width get() = right - left + 1
        val cx get() = (left + right) / 2
        val cy get() = (top + bottom) / 2
    }

    private fun PixelMap.drawn(): Bounds? {
        var l = Int.MAX_VALUE; var r = -1; var t = Int.MAX_VALUE; var b = -1
        for (y in 0 until height) for (x in 0 until width) {
            if (this[x, y].lum() > 0.03f) { if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > b) b = y }
        }
        return if (r < 0) null else Bounds(l, r, t, b)
    }

    /**
     * DI-01: the FAB becoming the dial. Its surface grows with the morphing bounds; the + keeps its size at their centre and
     * is gone before the dial's content starts to show. Scaled with the bounds as one picture it grew to four times its size
     * and lay over the dial's time for some frames.
     */
    @Test fun theFabsSurfaceGrowsIntoTheDialAndItsPlusNeverDoes() {
        val nav = Navigator.start()
        val state = NavHostState(nav.top)
        runSkikoComposeUiTest(size = Size(400f, 800f), density = Density(1f)) {
            setContent {
                TestScreen(stage = SkyStage.NIGHT) {
                    SharedTransitionHost {
                        Box(Modifier.fillMaxSize().background(Color.Black)) {
                            LarmuNavHost(nav, state = state) { entry ->
                                Box(Modifier.fillMaxSize()) {
                                    // The dial's stand-in: where the editor has it, drawn as one blue disc.
                                    if (entry.route == Route.Edit()) {
                                        Box(Modifier.align(Alignment.TopCenter).padding(top = 100.dp).size(280.dp)
                                            .sharedNavBounds(SharedKeys.NEW_DIAL, way = ShareWay.IN, zIndex = 1f).background(Color.Blue, CircleShape))
                                    }
                                }
                            }
                            val top = state.top
                            Fab("add", { nav.push(Route.Edit()) }, LarmuIcons.plus, visible = top.route.isTab, sharedKey = SharedKeys.NEW_DIAL,
                                morphing = top.route == Route.Edit(), modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp))
                        }
                    }
                }
            }
            waitForIdle()
            // At rest: a 68 px disc at the bottom end, the + dark on it. Its arms end 8 px from the centre.
            val rest = pixels()
            val disc = rest.drawn()!!
            assertTrue(abs(disc.width - 68) <= 2 && abs(disc.cx - 350) <= 2 && abs(disc.cy - 750) <= 2, "the FAB at rest: ${disc.width} at ${disc.cx},${disc.cy}")
            val accent = rest[disc.cx + 12, disc.cy + 12]
            assertTrue(accent.red > 0.5f && accent.red > accent.blue * 1.2f, "its accent: $accent")
            assertTrue(rest[disc.cx, disc.cy].lum() < accent.lum() * 0.6f, "the + is dark on the accent")
            assertTrue(abs(rest[disc.cx, disc.cy - 14].lum() - accent.lum()) < 0.05f, "and ends well inside 14 px of the centre")

            mainClock.autoAdvance = false
            nav.push(Route.Edit())
            class Seen(val width: Int, val surface: Float, val plus: Boolean, val armReaches: Boolean, val dial: Boolean)
            val seen = mutableListOf<Seen>()
            repeat(20) {
                frame()
                val img = pixels()
                val b = img.drawn()!!
                val side = img[b.cx + 12, b.cy + 12]              // beside the +, never on an arm
                // How much of the accent surface shows there (the dial's blue disc has no red).
                val surface = side.red / accent.red
                val readable = surface > 0.15f                    // enough of it to read a + on
                val plus = readable && img[b.cx, b.cy].lum() < side.lum() * 0.75f
                // An arm of a + grown with the bounds passes 14 px from the centre, on the axes.
                val armReaches = readable && (img[b.cx, b.cy - 14].lum() < side.lum() * 0.75f || img[b.cx + 14, b.cy].lum() < side.lum() * 0.75f)
                // The dial's blue over the surface: more blue than the accent alone has for its red.
                val dial = side.blue - side.red * (accent.blue / accent.red) > 0.04f
                seen += Seen(b.width, surface, plus, armReaches, dial)
            }
            val widths = seen.map { it.width }
            val moving = widths.indexOfFirst { it > 70 }
            assertTrue(moving >= 0 && widths[moving] < 100, "the bounds start to grow from the FAB's own size, not with a jump: $widths")
            assertTrue(widths.zipWithNext().all { (a, b) -> b >= a - 2 }, "and only grow: $widths")
            // spring(0.42, 0.9): about three quarters of the way after 160 ms, there within its 392.
            assertTrue(widths[moving + 10] in 215..250 && widths.last() > 262, "to the dial's 280 on the morph spring: $widths")
            assertTrue(seen.none { it.armReaches }, "the + never grows with them: ${seen.map { it.armReaches }} at $widths")
            assertTrue(seen.none { it.plus && it.dial }, "and is never over the dial's content: + ${seen.map { it.plus }}, dial ${seen.map { it.dial }}")
            assertTrue(seen.take(moving + 1).any { it.plus }, "it is there when the FAB starts out: ${seen.map { it.plus }}")
            assertTrue(seen.drop(moving + 6).none { it.plus }, "and gone 80 ms in (+ a frame or two): ${seen.map { it.plus }}")
            // The surface is what grows: still there, fading, when the bounds are twice the FAB's size.
            val grown = seen.first { it.width >= 136 }
            assertTrue(grown.surface in 0.2f..0.9f, "the surface fills the grown bounds, fading (${grown.surface} at ${grown.width})")
            val surfaces = seen.map { it.surface }
            assertTrue(surfaces.drop(moving).zipWithNext().all { (a, b) -> b <= a + 0.02f }, "it only fades: $surfaces")
            assertTrue(surfaces.last() < 0.03f, "and is gone at the end: $surfaces")
            assertTrue(seen.any { it.dial }, "the dial comes in over it: ${seen.map { it.dial }}")
            mainClock.autoAdvance = true
            waitForIdle()
            assertEquals(Route.Edit(), nav.top.route)
            val end = pixels()
            assertTrue(end[200, 240].blue > 0.98f && end[200, 240].red < 0.02f && end[350, 750].lum() < 0.02f, "landed: the dial where it belongs, the FAB gone")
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
                    assertTrue(fabIn[7] < 0.1f && barIn[6] < 0.1f, "by itself: the bar slides in 120 ms later, the FAB pops in after 140: FAB $fabIn, bar $barIn")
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
