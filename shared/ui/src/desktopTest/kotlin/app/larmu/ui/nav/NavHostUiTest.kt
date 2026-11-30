package app.larmu.ui.nav

import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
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
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    private class FakeBack(override val drawsBackArrow: Boolean = false) : BackPort {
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

    /**
     * redroid 2026-11-30: while a back gesture leaves a screen, the one under it must not show through (css `.phone.backing
     * .screen`: a card with the sky under its content). Here the screen under it is solid red and the one on top draws nothing.
     */
    @Test fun theScreenABackGestureLeavesIsACardOfItsOwn() {
        for (reduce in listOf(false, true)) {
            val back = FakeBack()
            val nav = Navigator.start()
            runSkikoComposeUiTest(size = Size(400f, 800f), density = Density(1f)) {
                setContent {
                    TestScreen(reduceMotion = reduce, ports = androidx.compose.runtime.remember { PreviewPorts(back = back) }) {
                        LarmuNavHost(nav) { entry ->
                            if (entry.route == Route.Today) androidx.compose.foundation.layout.Box(Modifier.size(400.dp, 800.dp).background(androidx.compose.ui.graphics.Color.Red))
                        }
                    }
                }
                waitForIdle()
                nav.push(Route.Settings)
                waitForIdle()
                mainClock.autoAdvance = false
                back.progress!!(BackProgress(0.5f, fromLeftEdge = true))
                mainClock.advanceTimeBy(48)
                val px = onRoot().captureToImage().toPixelMap()[200, 400]
                assertTrue(px.red < 0.5f, "reduce=$reduce: the leaving screen covers the red one under it ($px)")
                back.cancel!!()
                mainClock.autoAdvance = true
                waitForIdle()
                assertEquals(Route.Settings, nav.top.route)
            }
        }
    }

    /**
     * 2026-11-30 decision: where the platform draws its own arrow while a back gesture drags (Android's system affordance — two
     * showed on redroid) the app draws none; elsewhere (desktop) its edge arrow stays. Both screens are black here; the arrow's
     * glass is what lights the left edge.
     */
    @Test fun theAppDrawsItsBackArrowOnlyWhereThePlatformDrawsNone() {
        fun edge(platformArrow: Boolean): Float {
            val back = FakeBack(drawsBackArrow = platformArrow)
            val nav = Navigator.start()
            var brightness = 0f
            runSkikoComposeUiTest(size = Size(400f, 800f), density = Density(1f)) {
                setContent {
                    TestScreen(ports = androidx.compose.runtime.remember { PreviewPorts(back = back) }) {
                        LarmuNavHost(nav) { androidx.compose.foundation.layout.Box(Modifier.size(400.dp, 800.dp).background(androidx.compose.ui.graphics.Color.Black)) }
                    }
                }
                waitForIdle()
                nav.push(Route.Settings)
                waitForIdle()
                mainClock.autoAdvance = false
                back.progress!!(BackProgress(0.5f, fromLeftEdge = true))
                mainClock.advanceTimeBy(48)
                // The brightest pixel where the 40×64 tab sits at half progress (9 dp out, at .85): its chevron is drawn in the
                // light ink, so it stands far above the dark screens around it.
                val pixels = onRoot().captureToImage().toPixelMap()
                brightness = (0..26).maxOf { x -> (380..420).maxOf { y -> pixels[x, y].let { it.red + it.green + it.blue } } }
                back.cancel!!()
                mainClock.autoAdvance = true
                waitForIdle()
                assertEquals(Route.Settings, nav.top.route)
            }
            return brightness
        }
        val own = edge(platformArrow = false)
        val none = edge(platformArrow = true)
        assertTrue(own - none > 0.8f, "the app's arrow on the edge only without the platform's: own=$own, with the platform's=$none")
    }

    /** Review round 1: released (cancel or commit), the edge arrow fades out over 120 ms where it is (motion.js `backEnd`), not stopping. */
    @Test fun theBackArrowFadesOutWhereItIsWhenReleased() = runSkikoComposeUiTest(size = Size(400f, 800f), density = Density(1f)) {
        var released by mutableStateOf(false)
        setContent {
            TestScreen {
                androidx.compose.foundation.layout.Box(Modifier.size(400.dp, 800.dp).background(androidx.compose.ui.graphics.Color.Black)) {
                    BackArrow(1f, fromLeftEdge = true, released = released, modifier = Modifier.align(androidx.compose.ui.Alignment.CenterStart))
                }
            }
        }
        waitForIdle()
        // Inside the 40×64 tab at the left edge, above its chevron: the glass fill over black, or black once it is gone.
        fun lit() = onRoot().captureToImage().toPixelMap()[20, 376].let { it.red + it.green + it.blue > 0.15f }
        assertTrue(lit(), "shown while the finger is down")
        mainClock.autoAdvance = false
        released = true
        mainClock.advanceTimeBy(48)
        assertTrue(lit(), "still fading at 48 ms")
        mainClock.advanceTimeBy(112)
        assertFalse(lit(), "gone by 160 ms")
        mainClock.autoAdvance = true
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
                            Modifier.size(if (big) 120.dp else 40.dp).sharedNavMorph("orb").testTag("orb ${entry.route.key}"),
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

    /**
     * S24+ report (2026-11-29): after a back gesture the screen showed 오늘 while the tab bar (the stack) said 함께, and back
     * stayed the app's. What shows must be the stack's top once it settles — whatever came in between: a gesture during a
     * push or tab animation, a commit during one, a tab chosen during a gesture or its commit, backs in a row, a cancel then a
     * commit — and back is the app's only while there is something to go back to.
     */
    private fun SkikoComposeUiTest.settledOn(nav: Navigator, back: FakeBack, step: String) {
        mainClock.autoAdvance = true
        waitForIdle()
        val keys = listOf("today", "together", "history", "settings", "edit", "devices")
        val top = nav.top.route.key
        assertTrue(shown("$top taps=0"), "$step: the stack's top $top shows")
        keys.filter { it != top }.forEach { assertFalse(shown("$it taps=0"), "$step: $it is not left on screen (top $top)") }
        assertEquals(nav.canGoBack, back.enabled, "$step: back is the app's only with something to go back to")
    }

    private fun SkikoComposeUiTest.gesture(back: FakeBack, vararg fractions: Float) {
        for (f in fractions) { back.progress!!(BackProgress(f, fromLeftEdge = true)); mainClock.advanceTimeBy(16) }
    }

    @Test fun aGestureDuringAPushStillLetsLaterNavigationShow() {
        val back = FakeBack()
        val nav = Navigator.start()
        host(back, nav, mutableListOf()) {
            mainClock.autoAdvance = false
            nav.push(Route.Settings)
            mainClock.advanceTimeBy(48) // the push is still animating
            gesture(back, 0.2f, 0.5f)
            back.commit!!()
            settledOn(nav, back, "back during the push")
            nav.selectTab(Route.Together)
            settledOn(nav, back, "a tab chosen after it")
            nav.push(Route.Devices)
            settledOn(nav, back, "a push after it")
            back.commit!!()
            settledOn(nav, back, "a key back after it")
        }
    }

    @Test fun aCommitDuringATabSwitchStillLetsLaterNavigationShow() {
        val back = FakeBack()
        val nav = Navigator.start()
        host(back, nav, mutableListOf()) {
            nav.selectTab(Route.Together)
            settledOn(nav, back, "함께")
            nav.push(Route.Settings)
            settledOn(nav, back, "a screen over 함께")
            gesture(back, 0.3f, 0.6f)
            mainClock.autoAdvance = false
            nav.selectTab(Route.History) // a tab chosen while the finger is down
            mainClock.advanceTimeBy(32)
            back.commit!!()
            settledOn(nav, back, "a tab chosen during the gesture")
            mainClock.autoAdvance = false
            nav.selectTab(Route.Together)
            mainClock.advanceTimeBy(40) // the tab switch still animates
            gesture(back, 0.4f)
            back.commit!!()
            mainClock.advanceTimeBy(40) // the commit still animates
            nav.selectTab(Route.History)
            settledOn(nav, back, "a tab chosen during the commit")
            nav.selectTab(Route.Today)
            settledOn(nav, back, "오늘 again")
        }
    }

    @Test fun backsInARowCancelsAndCommitsLandOnTheStack() {
        val back = FakeBack()
        val nav = Navigator.start()
        host(back, nav, mutableListOf()) {
            nav.push(Route.Settings); settledOn(nav, back, "settings")
            nav.push(Route.Edit()); settledOn(nav, back, "edit")
            mainClock.autoAdvance = false
            gesture(back, 0.2f, 0.4f)
            back.cancel!!()
            mainClock.advanceTimeBy(24) // the cancel still springs back
            gesture(back, 0.3f)
            back.commit!!()
            mainClock.advanceTimeBy(24)
            gesture(back, 0.5f)
            back.commit!!()
            mainClock.advanceTimeBy(24)
            back.commit!!() // 오늘 root: the system's
            settledOn(nav, back, "three backs and a cancel")
            assertEquals(listOf(Route.Today), nav.backStack.map { it.route })
            nav.selectTab(Route.History)
            settledOn(nav, back, "기록 after them")
            gesture(back, 0.5f)
            back.cancel!!()
            settledOn(nav, back, "cancelled at 기록")
            gesture(back, 0.5f)
            back.commit!!()
            settledOn(nav, back, "기록 → 오늘")
        }
    }

    /**
     * Shared elements (2026-11-30): a morph both ways; the new alarm's dial only on the way in; none during a back gesture, with
     * reduced motion, or for an element that appears after its screen's transition began. Read from the transition scope.
     */
    @OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
    private fun sharing(back: FakeBack, nav: Navigator, reduce: Boolean = false, oneWay: Boolean = false, lateOn: Route? = null,
                        block: SkikoComposeUiTest.(active: () -> Boolean) -> Unit) =
        runSkikoComposeUiTest(size = Size(400f, 800f), density = Density(1f)) {
            var scope: androidx.compose.animation.SharedTransitionScope? = null
            setContent {
                TestScreen(reduceMotion = reduce, ports = androidx.compose.runtime.remember { PreviewPorts(back = back) }) {
                    LarmuNavHost(nav) { entry ->
                        scope = LocalSharedTransitionScope.current
                        var there by androidx.compose.runtime.remember { mutableStateOf(entry.route != lateOn) }
                        androidx.compose.runtime.LaunchedEffect(Unit) { kotlinx.coroutines.delay(120); there = true }
                        val big = entry.route != Route.Today
                        if (there) androidx.compose.foundation.layout.Box(
                            Modifier.size(if (big) 120.dp else 40.dp).then(if (oneWay) Modifier.sharedNavBounds("dial", way = if (big) ShareWay.IN else ShareWay.OUT) else Modifier.sharedNavMorph("orb")),
                        )
                    }
                }
            }
            waitForIdle()
            block { scope?.isTransitionActive == true }
        }

    private fun SkikoComposeUiTest.midway(change: () -> Unit, active: () -> Boolean, at: Long = 96): Boolean {
        mainClock.autoAdvance = false
        change()
        mainClock.advanceTimeBy(at)
        val now = active()
        mainClock.autoAdvance = true
        waitForIdle()
        return now
    }

    /**
     * redroid 2026-11-30 (e7fda10): matched, the card's time sat where it was and then jumped into the dial. A shared element
     * must travel: mid-way it is drawn between where it was and where it goes, not at either end ("active" alone does not say so).
     */
    @Test fun aSharedElementTravelsBetweenItsTwoPlaces() {
        val nav = Navigator.start()
        runSkikoComposeUiTest(size = Size(400f, 800f), density = Density(1f)) {
            setContent {
                TestScreen(ports = androidx.compose.runtime.remember { PreviewPorts(back = FakeBack()) }) {
                    LarmuNavHost(nav) { entry ->
                        val start = entry.route == Route.Today
                        androidx.compose.foundation.layout.Box(Modifier.size(400.dp, 800.dp)) {
                            androidx.compose.foundation.layout.Box(
                                Modifier.align(if (start) androidx.compose.ui.Alignment.TopStart else androidx.compose.ui.Alignment.BottomEnd)
                                    .size(if (start) 40.dp else 120.dp).sharedNavMorph("orb").background(androidx.compose.ui.graphics.Color.Red),
                            )
                        }
                    }
                }
            }
            waitForIdle()
            fun red(x: Int, y: Int) = onRoot().captureToImage().toPixelMap()[x, y].let { it.red > 0.6f && it.green < 0.35f && it.red > it.blue + 0.3f }
            assertTrue(red(20, 20) && !red(340, 740), "at rest on 오늘: top left")
            mainClock.autoAdvance = false
            nav.push(Route.Settings)
            mainClock.advanceTimeBy(160)
            val path = (1..19).map { k -> (20 + (340 - 20) * k / 20) to (20 + (740 - 20) * k / 20) }
            assertTrue(!red(20, 20) && !red(340, 740) && path.any { (x, y) -> red(x, y) }, "mid-way it is on its way, at neither end")
            mainClock.autoAdvance = true
            waitForIdle()
            assertTrue(red(340, 740) && !red(20, 20), "landed: bottom right")
        }
    }

    /**
     * redroid 2026-11-30: the 07:00 card (오늘 under the day sky) held while 08:00 (same sky) travelled — the editor turns the sky
     * to its hour at once. The theme flipping light → dark under a morph must not stop it here (on Android the hold was the bar
     * icons' window relayout on those first frames; SystemBarsFollowSky now turns them half-way through the sky's change).
     */
    @Test fun aSharedElementTravelsWhileTheSkyTurnsUnderIt() {
        val nav = Navigator.start()
        runSkikoComposeUiTest(size = Size(400f, 800f), density = Density(1f)) {
            var stage by mutableStateOf(app.larmu.ui.theme.SkyStage.DAY)
            setContent {
                TestScreen(stage = stage, ports = androidx.compose.runtime.remember { PreviewPorts(back = FakeBack()) }) {
                    LarmuNavHost(nav) { entry ->
                        val start = entry.route == Route.Today
                        if (!start) androidx.compose.runtime.SideEffect { stage = app.larmu.ui.theme.SkyStage.DAWN } // like SkyFollows
                        androidx.compose.foundation.layout.Box(Modifier.size(400.dp, 800.dp)) {
                            androidx.compose.foundation.layout.Box(
                                Modifier.align(if (start) androidx.compose.ui.Alignment.TopStart else androidx.compose.ui.Alignment.BottomEnd)
                                    .size(if (start) 40.dp else 120.dp).sharedNavMorph("orb").background(androidx.compose.ui.graphics.Color.Red),
                            )
                        }
                    }
                }
            }
            waitForIdle()
            fun red(x: Int, y: Int) = onRoot().captureToImage().toPixelMap()[x, y].let { it.red > 0.6f && it.green < 0.35f && it.red > it.blue + 0.3f }
            mainClock.autoAdvance = false
            nav.push(Route.Settings)
            mainClock.advanceTimeBy(160)
            val path = (1..19).map { k -> (20 + (340 - 20) * k / 20) to (20 + (740 - 20) * k / 20) }
            assertTrue(!red(20, 20) && path.any { (x, y) -> red(x, y) }, "mid-way it is on its way, though the theme turned dark under it")
            mainClock.autoAdvance = true
            waitForIdle()
            assertTrue(red(340, 740) && !red(20, 20), "landed: bottom right")
        }
    }

    @Test fun aMorphRunsBothWays() {
        val nav = Navigator.start()
        sharing(FakeBack(), nav) { active ->
            assertTrue(midway({ nav.push(Route.Settings) }, active), "push: the orb morphs")
            assertTrue(midway({ nav.back() }, active), "pop: it morphs back")
        }
    }

    /** 2026-11-30 decision: the FAB (OUT) grows into the new alarm's dial (IN); on save or close nothing morphs back into it. */
    @Test fun theNewAlarmsDialMorphsOnlyOnTheWayIn() {
        val nav = Navigator.start()
        sharing(FakeBack(), nav, oneWay = true) { active ->
            assertTrue(midway({ nav.push(Route.Settings) }, active), "in: morphs")
            assertFalse(midway({ nav.back() }, active), "back: none")
        }
    }

    @Test fun noSharingDuringABackGestureOrWithReducedMotion() {
        val back = FakeBack()
        val nav = Navigator.start()
        sharing(back, nav) { active ->
            nav.push(Route.Settings)
            waitForIdle()
            mainClock.autoAdvance = false
            back.progress!!(BackProgress(0.5f, fromLeftEdge = true))
            mainClock.advanceTimeBy(48)
            assertFalse(active(), "while dragging")
            back.commit!!()
            mainClock.advanceTimeBy(48)
            assertFalse(active(), "while it settles")
            mainClock.autoAdvance = true
            waitForIdle()
            assertEquals(Route.Today, nav.top.route)
        }
        val reduced = Navigator.start()
        sharing(FakeBack(), reduced, reduce = true) { active -> assertFalse(midway({ reduced.push(Route.Settings) }, active), "reduced motion") }
    }

    /**
     * A screen still loading draws its element later: matched then, it would jump from wherever the other one got to. It sits
     * out only that entrance (review round 2 [High]): on the way back it morphs like any other.
     */
    @Test fun anElementThatAppearsAfterTheTransitionBeganIsNotMatched() {
        val nav = Navigator.start()
        sharing(FakeBack(), nav, lateOn = Route.Settings) { active ->
            assertFalse(midway({ nav.push(Route.Settings) }, active, at = 240), "it came 120 ms late")
            assertTrue(midway({ nav.back() }, active), "pop after that late entrance: it morphs back")
            assertFalse(midway({ nav.push(Route.Settings) }, active, at = 240), "a new entry whose element comes late again: not matched")
        }
    }
}
