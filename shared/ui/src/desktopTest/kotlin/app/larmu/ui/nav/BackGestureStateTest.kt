package app.larmu.ui.nav

import app.larmu.ui.theme.Motion
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A back gesture's two layers against design/final's table (README 모션 스펙, motion.js `backMove` · `backEnd`): with the finger
 * the screen on top scale 1 → .9, X ±20, corners 0 → 36 and the one under opacity .35 → 1, scale .96 → 1, brightness .82; a
 * commit from there to .86 and gone on (.3,0,.8,.15) while the one under lands on (.2,0,0,1); a cancel back where it was.
 */
class BackGestureStateTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    private val today = NavEntry(NavEntry.tabId(Route.Today), Route.Today)
    private val settings = NavEntry("e1", Route.Settings)

    private fun dragging(progress: Float, leftEdge: Boolean = true) = BackGestureState().apply {
        start(settings, today, leftEdge)
        engage = 1f
        this.progress = progress
    }

    private fun near(expected: Float, actual: Float, what: String) = assertEquals(expected, actual, 0.0005f, what)

    @Test fun theFingerMovesTheTwoScreensAsTheDesignSays() {
        for (p in listOf(0f, 0.25f, 0.5f, 1f)) {
            val g = dragging(p)
            near(1f - 0.1f * p, g.cardScale(false), "scale at $p")
            near(20f * p, g.cardShift(false), "X at $p")
            near(36f * p, g.cardCorner(false), "corners at $p")
            near(1f, g.cardAlpha(false), "opaque at $p")
            near(0.35f + 0.65f * p, g.underAlpha(false), "the screen under's opacity at $p")
            near(0.96f + 0.04f * p, g.underScale(false), "its scale at $p")
            near(0.82f, g.underBrightness(false), "its brightness at $p")
            near(0f, g.reveal, "nothing of its bar yet at $p")
        }
        near(-20f, dragging(1f, leftEdge = false).cardShift(false), "from the right edge it moves left")
        near(1f, dragging(1.4f).drag, "progress past 1 is 1")
    }

    @Test fun aGestureComesInOnceTheScreenUnderIsThere() {
        val g = BackGestureState().apply { start(settings, today, true); progress = 0.8f }
        near(1f, g.cardScale(false), "not before: the screen on top stays where it is")
        g.engage = 0.5f
        near(1f - 0.1f * 0.4f, g.cardScale(false), "half in")
        g.engage = 1f
        near(0.92f, g.cardScale(false), "with the finger")
    }

    @Test fun aCommitGoesFromWhereTheFingerLeftIt() {
        for (p in listOf(0.2f, 0.5f, 1f)) {
            val g = dragging(p)
            g.release(commit = true)
            near(1f - 0.1f * p, g.cardScale(false), "released at $p: where it was")
            near(1f, g.cardAlpha(false), "still opaque")
            near(0.35f + 0.65f * p, g.underAlpha(false), "the screen under where it was")
            near(0.82f, g.underBrightness(false), "still dimmed")
            for (t in listOf(0.25f, 0.5f, 0.75f)) {
                g.settle = t
                val leave = Motion.emphasizedAccelerate.transform(t)
                val arrive = Motion.ease.transform(t)
                near((1f - 0.1f * p) + (0.86f - (1f - 0.1f * p)) * leave, g.cardScale(false), "scale at $t from $p")
                near(1f - leave, g.cardAlpha(false), "opacity at $t from $p")
                near(20f * p, g.cardShift(false), "X stays")
                near((0.35f + 0.65f * p) + (1f - (0.35f + 0.65f * p)) * arrive, g.underAlpha(false), "the screen under's opacity at $t from $p")
                near(0.82f + 0.18f * arrive, g.underBrightness(false), "its brightness at $t")
                near(leave, g.reveal, "its bar comes as the card goes")
            }
            g.settle = 1f
            near(0.86f, g.cardScale(false), "ends at .86")
            near(0f, g.cardAlpha(false), "and gone")
            near(1f, g.underAlpha(false), "the screen under: there")
            near(1f, g.underScale(false), "at its size")
            near(1f, g.underBrightness(false), "at full brightness")
        }
        // The commit's curve itself: slow to leave, then quick — but over the whole length, never a step.
        val steps = (0..10).map { 1f - Motion.emphasizedAccelerate.transform(it / 10f) }
        assertTrue(steps.zipWithNext().all { (a, b) -> b < a } && steps.zipWithNext().maxOf { (a, b) -> a - b } < 0.4f, "$steps")
    }

    @Test fun aCancelGoesBackWhileTheScreenUnderFades() {
        val g = dragging(0.6f)
        g.release(commit = false)
        near(0.94f, g.cardScale(false), "released: where it was")
        near(0.35f + 0.65f * 0.6f, g.underAlpha(false), "the screen under where it was")
        g.rest = 0.3f; g.settle = 0.5f
        near(0.97f, g.cardScale(false), "on its way back")
        near(1f, g.cardAlpha(false), "opaque all the way")
        near((0.35f + 0.65f * 0.6f) * 0.5f, g.underAlpha(false), "the screen under half faded")
        near(0.82f, g.underBrightness(false), "still dimmed")
        g.rest = -0.02f
        assertTrue(g.cardScale(false) > 1f && g.cardShift(false) == 0f && g.cardCorner(false) == 0f, "the spring's overshoot only grows it a little")
        g.rest = 0f; g.settle = 1f
        near(1f, g.cardScale(false), "back")
        near(0f, g.underAlpha(false), "the screen under gone")
    }

    @Test fun reducedMotionOnlyFades() {
        val g = dragging(0.8f)
        near(1f, g.cardScale(true), "no scale"); near(0f, g.cardShift(true), "no move"); near(0f, g.cardCorner(true), "no corners")
        near(0.6f, g.cardAlpha(true), "half at the end, by the finger")
        near(1f, g.underAlpha(true), "the screen under whole"); near(1f, g.underScale(true), "and at its size")
        g.release(commit = true); g.settle = 0.5f
        near(0.3f, g.cardAlpha(true), "committed: on out")
        near(0.91f, g.underBrightness(true), "the one under brightening")
        val r = BackGestureState().apply { start(settings, today, true, reduce = true); engage = 1f; progress = 0.8f; release(commit = true); settle = 0.5f }
        near(0.5f, r.reveal, "its bar as the screen above goes: linear with reduced motion")
        val c = dragging(0.8f)
        c.release(commit = false); c.settle = 0.5f
        near(0.8f, c.cardAlpha(true), "cancelled: back in")
    }

    @Test fun whatTheHostDoesFollowsTheGesture() {
        val g = BackGestureState()
        assertEquals(BackDrive.Follow(settings), g.drive(settings))
        g.start(settings, today, true)
        assertEquals(BackDrive.Drag(settings, today), g.drive(settings))
        assertEquals(BackDrive.Follow(today), g.drive(today), "the stack left the screen it drags: dropped")
        g.release(commit = true)
        assertEquals(BackDrive.Settle(settings, today, commit = true), g.drive(today), "a commit settles whatever the stack does next")
        g.clear()
        assertEquals(BackDrive.Follow(today), g.drive(today))
        // Review 2026-12-01 [1]: a cancel springs back only while the stack stays on the screen it springs back to.
        val c = BackGestureState().apply { start(settings, today, true); engage = 1f; progress = 0.5f; release(commit = false) }
        assertEquals(BackDrive.Settle(settings, today, commit = false), c.drive(settings), "a cancel springs back while the stack stays")
        assertEquals(BackDrive.Follow(today), c.drive(today), "and is dropped, the stack followed at once, when it moves on")
        val first = g.serial
        g.start(settings, today, true)
        assertTrue(g.serial > first, "each gesture's screen under goes below the last one's")
    }
}
