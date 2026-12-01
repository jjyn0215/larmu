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
import app.larmu.ui.theme.SkyStage
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The predictive back gesture and a plain change, frame by frame (S24+ 2026-12-01, 120 Hz recordings DI-02 … DI-06): what is
 * drawn at each frame, not only where it ends. Every screen is one flat colour — 오늘 red, 계정·설정 green, 기기 blue — over the
 * night sky, so a pixel's channels say which screen shows there and how opaque it is: the centre is the screen on top, a point
 * near the left edge is the screen under once the one on top has shrunk away from it.
 */
@OptIn(ExperimentalTestApi::class)
class BackGestureUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    /** Like Android's: the platform draws the edge arrow, so the app draws none over the pixels read here. */
    private class FakeBack : BackPort {
        override val drawsBackArrow: Boolean get() = true
        var progress: ((BackProgress) -> Unit)? = null
        var cancel: (() -> Unit)? = null
        var commit: (() -> Unit)? = null

        @androidx.compose.runtime.Composable override fun Handler(enabled: Boolean, onBack: () -> Unit) = Unit

        @androidx.compose.runtime.Composable override fun PredictiveHandler(enabled: Boolean, onProgress: (BackProgress) -> Unit, onCancel: () -> Unit, onBack: () -> Unit) {
            progress = onProgress; cancel = onCancel; commit = onBack
        }
    }

    private val colors = mapOf(Route.Today to Color.Red, Route.Settings to Color.Green, Route.Devices to Color.Blue, Route.History to Color.Yellow, Route.Together to Color.Magenta)

    private fun host(nav: Navigator, reduce: Boolean = false, state: NavHostState = NavHostState(nav.top), block: SkikoComposeUiTest.(FakeBack) -> Unit) {
        val back = FakeBack()
        runSkikoComposeUiTest(size = Size(400f, 800f), density = Density(1f)) {
            setContent {
                TestScreen(stage = SkyStage.NIGHT, reduceMotion = reduce, ports = remember { PreviewPorts(back = back) }) {
                    LarmuNavHost(nav, state = state) { entry ->
                        Box(Modifier.size(400.dp, 800.dp).background(colors.getValue(entry.route)).testTag(entry.route.key))
                    }
                }
            }
            waitForIdle()
            block(back)
        }
    }

    private fun SkikoComposeUiTest.pixel(x: Int, y: Int): Color = onRoot().captureToImage().toPixelMap()[x, y]
    private fun SkikoComposeUiTest.centre() = pixel(200, 400)
    /** Left of a screen that has shrunk (at half the way its left edge is 20 px in): the screen under shows here. */
    private fun SkikoComposeUiTest.edge() = pixel(4, 400)
    private fun SkikoComposeUiTest.composed(route: Route) = onAllNodes(hasTestTag(route.key)).fetchSemanticsNodes().isNotEmpty()
    /** The top right corner: a screen at its own size covers it (going back it moves right), a gesture's shrunk card never does. */
    private fun SkikoComposeUiTest.corner() = pixel(398, 2)

    /** One frame of the test clock. */
    private fun SkikoComposeUiTest.frame() = mainClock.advanceTimeBy(16)

    /** The finger moving to [to] over [frames] frames, then held there until the gesture has fully come in. */
    private fun SkikoComposeUiTest.drag(back: FakeBack, to: Float, frames: Int = 6, leftEdge: Boolean = true, hold: Int = 10) {
        for (i in 1..frames) { back.progress!!(BackProgress(to * i / frames, leftEdge)); frame() }
        repeat(hold) { back.progress!!(BackProgress(to, leftEdge)); frame() }
    }

    /**
     * DI-03: a commit is its own 160 ms from where the finger left the screens — the screen on top fading and shrinking over
     * all of it. As the last fifth of a seeked timeline it first replayed the rest of the drag and then fell from opaque to gone
     * within a frame or two. DI-04: the screen under comes to full brightness with it, not in one frame once it has landed.
     */
    @Test fun aCommitFadesTheScreenOverItsWholeLengthAndTheOneUnderBrightensWithIt() {
        val nav = Navigator.start()
        host(nav) { back ->
            nav.push(Route.Settings)
            waitForIdle()
            mainClock.autoAdvance = false
            drag(back, 0.5f)
            assertTrue(centre().green > 0.98f && centre().red < 0.02f, "dragging: the screen on top is opaque (${centre()})")
            val dimmed = edge().red
            assertTrue(dimmed in 0.35f..0.65f, "dragging at half way: the screen under at .675 opacity and .82 brightness ($dimmed)")
            back.commit!!()
            assertEquals(Route.Today, nav.top.route, "the stack pops at once")
            val top = mutableListOf<Float>()
            val under = mutableListOf<Float>()
            repeat(16) { frame(); top += centre().green; under += edge().red }
            mainClock.autoAdvance = true
            waitForIdle()
            val settled = edge().red
            assertTrue(settled > 0.98f && centre().red > 0.98f && centre().green < 0.02f, "landed on 오늘 at full brightness")

            val fading = top.count { it > 0.02f && it < 0.98f }
            assertTrue(fading >= 6, "the screen on top fades over the commit's 160 ms — $fading frames between opaque and gone: $top")
            assertTrue(top.zipWithNext().all { (a, b) -> b <= a + 0.01f }, "it only fades: $top")
            assertTrue(top.zipWithNext().maxOf { (a, b) -> a - b } <= 0.4f, "no frame takes most of the fade (a blink): $top")
            assertTrue(top.last() < 0.02f, "and it is gone at the end: $top")
            // Half-way through (.3,0,.8,.15) it has barely begun; three quarters in it is about half gone.
            val gone = top.indexOfFirst { it < 0.02f }
            assertTrue(gone in 9..13, "gone 160 ms after the release, give or take the frames it starts and ends in ($gone): $top")

            assertTrue(under.zipWithNext().all { (a, b) -> b >= a - 0.01f }, "the screen under only brightens: $under")
            assertTrue(under.zipWithNext().maxOf { (a, b) -> b - a } <= 0.3f, "and not in one step: $under")
            assertTrue(abs(under[gone] - settled) <= 0.03f, "it is at full brightness when the one on top is gone — nothing left to pop a frame later (${under[gone]} then $settled)")
        }
    }

    /**
     * DI-02: two backs in a row (오늘 → 계정·설정 → 기기). The screen a first gesture landed on kept the z it came in with, so in
     * the second gesture the one under it tied with it and was drawn on top — 오늘 over 계정·설정 for the whole drag.
     */
    @Test fun theScreenUnderStaysUnderOnEveryBackInARow() {
        val nav = Navigator.start()
        host(nav) { back ->
            nav.push(Route.Settings)
            waitForIdle()
            nav.push(Route.Devices)
            waitForIdle()
            mainClock.autoAdvance = false
            for (round in 1..3) {
                // 기기 → 계정·설정
                for (i in 1..8) {
                    back.progress!!(BackProgress(i / 8f, true)); frame()
                    assertTrue(centre().blue > 0.98f && centre().green < 0.02f, "round $round, first back at ${i}/8: 기기 on top, 계정·설정 under it (${centre()})")
                }
                repeat(8) { back.progress!!(BackProgress(1f, true)); frame() }
                assertTrue(edge().green > 0.5f && edge().blue < 0.2f, "round $round: 계정·설정 shows beside the shrunk 기기 (${edge()})")
                back.commit!!()
                mainClock.autoAdvance = true
                waitForIdle()
                assertEquals(Route.Settings, nav.top.route)
                mainClock.autoAdvance = false
                // 계정·설정 → 오늘, right after it
                for (i in 1..8) {
                    back.progress!!(BackProgress(i / 8f, true)); frame()
                    assertTrue(centre().green > 0.98f && centre().red < 0.02f, "round $round, second back at ${i}/8: 계정·설정 on top, 오늘 under it (${centre()})")
                }
                repeat(8) { back.progress!!(BackProgress(1f, true)); frame() }
                assertTrue(edge().red > 0.5f && edge().green < 0.2f, "round $round: 오늘 shows beside the shrunk 계정·설정 (${edge()})")
                if (round == 2) {
                    // Cancelled, then again: still under.
                    back.cancel!!()
                    mainClock.autoAdvance = true
                    waitForIdle()
                    mainClock.autoAdvance = false
                    assertEquals(Route.Settings, nav.top.route)
                    assertTrue(centre().green > 0.98f, "cancelled: back on 계정·설정")
                    for (i in 1..8) {
                        back.progress!!(BackProgress(i / 8f, true)); frame()
                        assertTrue(centre().green > 0.98f && centre().red < 0.02f, "round $round, after a cancel at ${i}/8: 계정·설정 on top (${centre()})")
                    }
                }
                back.commit!!()
                mainClock.autoAdvance = true
                waitForIdle()
                assertEquals(Route.Today, nav.top.route)
                assertTrue(centre().red > 0.98f)
                // And the same again from the top: the screens come back by plain pushes.
                nav.push(Route.Settings); waitForIdle()
                nav.push(Route.Devices); waitForIdle()
                mainClock.autoAdvance = false
            }
        }
    }

    /**
     * DI-05: an edge handle that reports only the release (One Hand Operation+) sends a progress and the commit together. No
     * gesture was shown, so it is a plain pop — the one screen change: the old screen fading out at its own size in 90 ms, the
     * new one coming in over 300 — not the tail of a gesture played in a blink (33 ms on the phone).
     */
    @Test fun aBackWhoseGestureNeverShowedIsAPlainPop() {
        val nav = Navigator.start()
        host(nav) { back ->
            nav.push(Route.Settings)
            waitForIdle()
            mainClock.autoAdvance = false
            back.progress!!(BackProgress(0.7f, true))
            back.commit!!()
            assertEquals(Route.Today, nav.top.route)
            repeat(3) { frame() } // 48 ms
            assertTrue(corner().green > 0.2f, "48 ms in: the old screen is leaving at its own size, not as a shrunk card (${corner()})")
            val old = mutableListOf<Float>()
            val new = mutableListOf<Float>()
            repeat(20) { frame(); centre().let { old += it.green; new += it.red } }
            val gone = old.indexOfFirst { it < 0.02f }
            assertTrue(gone in 1..6 && old.zipWithNext().all { (a, b) -> b <= a + 0.01f }, "the old screen fades out within its 90 ms: $old")
            assertTrue(new.zipWithNext().all { (a, b) -> b >= a - 0.01f } && new[gone] < 0.9f && new.last() > 0.98f, "the new one comes in after it, over the rest of the 300: $new")
            mainClock.autoAdvance = true
            waitForIdle()
            assertTrue(centre().red > 0.98f && centre().green < 0.02f)
        }
    }

    /** A key or 3-button back the same: a plain pop. And a cancel that never showed changes nothing. */
    @Test fun aBackWithNoProgressIsAPlainPopAndAnUnshownCancelIsNothing() {
        val nav = Navigator.start()
        host(nav) { back ->
            nav.push(Route.Settings)
            waitForIdle()
            mainClock.autoAdvance = false
            back.progress!!(BackProgress(0.4f, true))
            back.cancel!!()
            repeat(3) { frame(); assertTrue(centre().green > 0.98f && pixel(5, 400).green > 0.98f, "nothing moved") }
            back.commit!!()
            repeat(3) { frame() }
            assertTrue(corner().green > 0.2f, "a plain pop (${corner()})")
            mainClock.autoAdvance = true
            waitForIdle()
            assertEquals(Route.Today, nav.top.route)
            assertTrue(centre().red > 0.98f)
        }
    }

    /** A cancel: the screen on top springs back to its place and stays opaque; the one under fades away under it and is gone. */
    @Test fun aCancelSpringsBackWhileTheScreenUnderFades() {
        val nav = Navigator.start()
        host(nav) { back ->
            nav.push(Route.Settings)
            waitForIdle()
            mainClock.autoAdvance = false
            drag(back, 1f)
            val shown = edge().red
            assertTrue(shown > 0.6f, "at the end of the drag the screen under shows beside the card ($shown)")
            assertTrue(pixel(30, 400).green < 0.5f, "the card has shrunk past x = 30 (${pixel(30, 400)})")
            back.cancel!!()
            val under = mutableListOf<Float>()
            repeat(12) { frame(); under += edge().red; assertTrue(centre().green > 0.98f, "the screen on top stays opaque") }
            assertTrue(under.zipWithNext().all { (a, b) -> b <= a + 0.01f } && under.count { it > 0.05f && it < shown - 0.05f } >= 4, "the screen under fades over 160 ms: $under")
            mainClock.autoAdvance = true
            waitForIdle()
            assertEquals(Route.Settings, nav.top.route)
            assertTrue(!composed(Route.Today) && centre().green > 0.98f && pixel(5, 400).green > 0.98f, "back in place, the screen under gone")
        }
    }

    /**
     * A release before the screen under was composed (a fast flick): the commit waits for it and then plays from the screens'
     * places — not a cut, and nothing drawn half way.
     */
    @Test fun aCommitBeforeTheScreenUnderIsThereStillPlays() {
        val nav = Navigator.start()
        host(nav) { back ->
            nav.push(Route.Settings)
            waitForIdle()
            mainClock.autoAdvance = false
            back.progress!!(BackProgress(0.2f, true)); frame()
            back.progress!!(BackProgress(0.6f, true))
            back.commit!!()
            val top = mutableListOf<Float>()
            repeat(16) { frame(); top += centre().green }
            assertTrue(top.count { it > 0.02f && it < 0.98f } >= 5, "it fades over several frames: $top")
            assertTrue(top.zipWithNext().all { (a, b) -> b <= a + 0.01f }, "and only fades: $top")
            mainClock.autoAdvance = true
            waitForIdle()
            assertEquals(Route.Today, nav.top.route)
            assertTrue(centre().red > 0.98f)
        }
    }

    /** Reduced motion: no movement — the screen on top only fades to half over the other, then out (or back). */
    @Test fun reducedMotionOnlyFades() {
        val nav = Navigator.start()
        host(nav, reduce = true) { back ->
            nav.push(Route.Settings)
            waitForIdle()
            mainClock.autoAdvance = false
            drag(back, 1f)
            assertTrue(pixel(5, 400).green in 0.4f..0.6f && centre().green in 0.4f..0.6f, "at the end of the drag: half there, where it was (${pixel(5, 400)})")
            back.cancel!!()
            mainClock.autoAdvance = true
            waitForIdle()
            assertTrue(centre().green > 0.98f && !composed(Route.Today), "cancelled: back")
            mainClock.autoAdvance = false
            drag(back, 1f)
            back.commit!!()
            val top = mutableListOf<Float>()
            repeat(10) { frame(); top += centre().green }
            assertTrue(top.zipWithNext().all { (a, b) -> b <= a + 0.01f } && top.count { it > 0.02f && it < 0.48f } >= 3, "committed: it fades out over 150 ms: $top")
            mainClock.autoAdvance = true
            waitForIdle()
            assertEquals(Route.Today, nav.top.route)
            assertTrue(centre().red > 0.98f)
        }
    }

    /**
     * DI-06: a plain change counts its time from the frame after the new screen was composed. Counted from before, the time the
     * composition took (the editor: ~58 ms on the phone) was already gone from the transition when its first frame was drawn —
     * a stop, then a jump. Here every frame is 16 ms, so it shows as one frame more at the start.
     */
    @Test fun aPlainChangeCountsItsTimeFromAfterTheNewScreenIsComposed() {
        val nav = Navigator.start()
        val state = NavHostState(nav.top)
        host(nav, state = state) { _ ->
            for ((step, change) in listOf<Pair<String, () -> Unit>>("push" to { nav.push(Route.Settings) }, "pop" to { nav.back() }, "tab" to { nav.selectTab(Route.History) })) {
                mainClock.autoAdvance = false
                val before = nav.top.route
                change()
                val seen = mutableListOf<Pair<Boolean, Float>>()
                repeat(8) { frame(); seen += composed(nav.top.route) to state.seekable.fraction }
                val first = seen.indexOfFirst { it.first }
                assertTrue(first >= 0, "$step: the new screen is composed within a few frames: $seen")
                assertEquals(0f, seen[first].second, "$step: composed at the start of the change: $seen")
                assertEquals(0f, seen[first + 1].second, "$step: the frame after it is the one time is counted from: $seen")
                assertTrue(seen[first + 2].second > 0f && seen[first + 2].second < 0.06f, "$step: then it runs, one frame at a time: $seen")
                assertTrue(composed(before), "$step: the old screen is still leaving")
                mainClock.autoAdvance = true
                waitForIdle()
            }
        }
    }

    /**
     * Review 2026-12-01 [1]: while a cancelled gesture springs back (~300 ms) the stack may move on — a tab chosen, a push, a
     * back. The host then drops the gesture and follows the stack at once; it used to spring back to the end first, the old
     * screen up under a tab bar already on the new tab.
     */
    @Test fun whatTheStackDoesWhileACancelSpringsBackIsFollowedAtOnce() {
        val changes = listOf<Pair<String, (Navigator, FakeBack) -> Unit>>(
            "a tab chosen" to { nav, _ -> nav.selectTab(Route.History) },
            "a push" to { nav, _ -> nav.push(Route.Devices) },
            "a key back" to { _, back -> back.commit!!() },
        )
        for ((step, change) in changes) {
            val nav = Navigator.start()
            val state = NavHostState(nav.top)
            host(nav, state = state) { back ->
                nav.push(Route.Settings)
                waitForIdle()
                mainClock.autoAdvance = false
                drag(back, 1f)
                back.cancel!!()
                repeat(2) { frame() }
                assertTrue(state.back.releasing && state.top.route == Route.Settings && pixel(30, 200).green < 0.5f, "$step: the cancel has only begun to spring back")
                change(nav, back)
                repeat(4) { frame() }
                assertTrue(!state.back.active, "$step: the gesture is dropped")
                assertEquals(nav.top.route, state.top.route, "$step: the host follows the stack at once, not once the spring has ended")
                mainClock.autoAdvance = true
                waitForIdle()
                assertTrue(composed(nav.top.route) && !composed(Route.Settings), "$step: settled on the stack's top")
                val want = colors.getValue(nav.top.route)
                val shows = centre()
                assertTrue(abs(shows.red - want.red) < 0.02f && abs(shows.green - want.green) < 0.02f && abs(shows.blue - want.blue) < 0.02f, "$step: and it shows ($shows)")
            }
        }
    }

    /**
     * Review 2026-12-01 [1]: a cancel of a gesture that has moved nothing (the screen under only just composed) has nothing
     * to spring back or fade, so it ends at once — settling it kept the next gesture out for the settle's 160 ms.
     */
    @Test fun aCancelThatMovedNothingEndsAtOnceAndTheNextGestureIsTaken() {
        val nav = Navigator.start()
        val state = NavHostState(nav.top)
        host(nav, state = state) { back ->
            nav.push(Route.Settings)
            waitForIdle()
            mainClock.autoAdvance = false
            back.progress!!(BackProgress(0.3f, true)); frame()
            assertTrue(state.holdsGesture && state.back.drag == 0f, "held, and nothing has moved yet")
            back.cancel!!()
            assertTrue(!state.back.active, "nothing to undo: the gesture is over with the cancel")
            back.progress!!(BackProgress(0.1f, true))
            assertTrue(state.back.dragging, "and the next one is taken, not ignored while the last settles")
            drag(back, 1f)
            assertTrue(edge().red > 0.6f && centre().green > 0.98f, "it draws as any other (${edge()})")
            back.commit!!()
            mainClock.autoAdvance = true
            waitForIdle()
            assertEquals(Route.Today, nav.top.route)
            assertTrue(centre().red > 0.98f && !composed(Route.Settings))
        }
    }

    /**
     * Review 2026-12-01 [2]: the host's hold belongs to one gesture. While it lets go of a dropped gesture's hold (a frame)
     * the next gesture may begin and end — an edge handle that reports only the release. That one was never held, so it is a
     * plain pop; read as a flag the old hold made it a gesture's commit.
     */
    @Test fun theHoldOfADroppedGestureIsNotTheNextOnes() {
        val nav = Navigator.start()
        val state = NavHostState(nav.top)
        host(nav, state = state) { back ->
            nav.push(Route.Settings)
            waitForIdle()
            mainClock.autoAdvance = false
            back.progress!!(BackProgress(0.3f, true)); frame()
            assertTrue(state.holdsGesture && state.back.drag == 0f)
            back.cancel!!()
            assertTrue(state.parked && !state.back.active, "dropped; the host still holds its screen under until the next frame")
            // The next gesture, begun and released in that very frame.
            back.progress!!(BackProgress(0.7f, true))
            assertTrue(state.back.dragging && !state.holdsGesture, "the hold is the dropped gesture's, not this one's")
            back.commit!!()
            assertEquals(Route.Today, nav.top.route)
            assertTrue(!state.back.active, "never held: it ends as a plain pop, not as a commit from where it is")
            repeat(3) { frame() }
            assertTrue(corner().green > 0.2f, "48 ms in: the old screen is leaving at its own size (${corner()})")
            mainClock.autoAdvance = true
            waitForIdle()
            assertTrue(centre().red > 0.98f && centre().green < 0.02f && !state.parked)
        }
    }

    /**
     * Review 2026-12-01 [3]: a tab chosen while a gesture drags between tab roots ends the gesture's preview with that very
     * change — a frame later the indicator would have gone towards the old gesture's tab from the newly selected one.
     */
    @Test fun aTabChosenWhileAGestureDragsEndsItsPreviewWithThatChange() {
        val nav = Navigator.start(Route.History)
        val state = NavHostState(nav.top)
        host(nav, state = state) { back ->
            mainClock.autoAdvance = false
            drag(back, 0.5f)
            assertTrue(state.tabPreview(nav.top)?.toward == 0, "기록 → 오늘: the indicator goes with it")
            nav.selectTab(Route.Together)
            assertTrue(state.tabPreview(nav.top) == null, "the stack has left the screen it drags: no preview, from this change on")
            mainClock.autoAdvance = true
            waitForIdle()
            assertEquals(Route.Together, state.top.route)
            assertTrue(!state.back.active && composed(Route.Together) && !composed(Route.History))
        }
    }

    /** What the tab bar and the FAB read: the screen shown, a commit bringing it in, and a gesture between tab roots. */
    @Test fun theHostSaysWhatShowsAndHowABackGestureMovesIt() {
        val nav = Navigator.start(Route.History)
        val state = NavHostState(nav.top)
        val back = FakeBack()
        runSkikoComposeUiTest(size = Size(400f, 800f), density = Density(1f)) {
            setContent {
                TestScreen(stage = SkyStage.NIGHT, ports = remember { PreviewPorts(back = back) }) {
                    LarmuNavHost(nav, state = state) { entry -> Box(Modifier.size(400.dp, 800.dp).testTag(entry.route.key)) }
                }
            }
            waitForIdle()
            assertEquals(Route.History, state.top.route)
            mainClock.autoAdvance = false
            // 기록 → 오늘: between tab roots, the indicator's way.
            for (i in 1..6) { back.progress!!(BackProgress(i / 6f, true)); frame() }
            repeat(10) { back.progress!!(BackProgress(1f, true)); frame() }
            val preview = state.tabPreview(nav.top)
            assertTrue(preview != null && preview.toward == 0, "a gesture between tab roots leads to 오늘")
            assertEquals(BACK_PREVIEW_SHARE, preview!!.fraction(), 0.001f, "at the end of the drag: the screens' share of the way")
            assertEquals(Route.History, state.top.route, "while it drags the screen shown is the one being left")
            assertTrue(state.arrivingByBack { false } == null)
            back.cancel!!()
            assertTrue(state.tabPreview(nav.top) == null, "released: the indicator is its own again")
            assertEquals(Route.History, state.top.route)
            mainClock.autoAdvance = true
            waitForIdle()
            mainClock.autoAdvance = false
            for (i in 1..6) { back.progress!!(BackProgress(i / 6f, true)); frame() }
            back.commit!!()
            assertEquals(Route.Today, state.top.route, "committed: the screen under is the one shown")
            assertTrue(state.tabPreview(nav.top) == null)
            val arriving = state.arrivingByBack { false }
            assertTrue(arriving != null && arriving() == 0f, "what the screen being left did not have comes with the commit, from nothing")
            assertTrue(state.arrivingByBack { it.route.isTab } == null, "what it had already (the bar, between tab roots) does not arrive: it is there")
            val shown = (1..12).map { frame(); if (state.arrivingByBack { false } != null) arriving!!() else 1f }
            assertTrue(shown.zipWithNext().all { (a, b) -> b >= a } && shown.count { it > 0f && it < 1f } >= 6 && shown.last() == 1f, "it shows as the screen above goes, over the commit: $shown")
            mainClock.autoAdvance = true
            waitForIdle()
            assertTrue(state.arrivingByBack { false } == null)
            // A pushed screen: no tab preview; a plain change shows the stack's top from the frame the host takes it up.
            mainClock.autoAdvance = false
            nav.push(Route.Settings)
            assertEquals(Route.Today, state.top.route, "not before the host has taken the change up")
            repeat(3) { frame() }
            assertEquals(Route.Settings, state.top.route)
            assertTrue(composed(Route.Settings), "and the new screen is composed by then")
            mainClock.autoAdvance = true
            waitForIdle()
            mainClock.autoAdvance = false
            for (i in 1..6) { back.progress!!(BackProgress(i / 6f, true)); frame() }
            assertTrue(state.tabPreview(nav.top) == null, "from a pushed screen: no tab moves")
            assertEquals(Route.Settings, state.top.route)
            back.cancel!!()
            mainClock.autoAdvance = true
            waitForIdle()
        }
    }
}
