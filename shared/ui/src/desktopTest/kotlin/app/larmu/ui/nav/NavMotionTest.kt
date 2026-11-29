package app.larmu.ui.nav

import app.larmu.ui.theme.Motion
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Screen changes against design/final's motion table (README 모션 스펙, motion.css View Transitions, motion.js `MO.enter`):
 * old screen out on (.4,0,1,1) — push 170 ms Y−14, pop 190 ms Y+22, tab 150 ms X∓18 —, new screen in on the nav spring —
 * push Y+28 after 70 ms, pop Y−12 after 60, tab X±24 after 60 —, and reduced motion a 160 ms fade of the new screen only.
 */
class NavMotionTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    @Test fun pushPopAndTabMoveAsTheDesignSays() {
        assertEquals(ScreenMotion(170, 0, -14, 70, 0, 28), screenMotion(NavChange.PUSH, Route.Today, Route.Settings, reduce = false), "push")
        assertEquals(ScreenMotion(190, 0, 22, 60, 0, -12), screenMotion(NavChange.POP, Route.Settings, Route.Today, reduce = false), "pop")
        assertEquals(ScreenMotion(150, -18, 0, 60, 24, 0), screenMotion(NavChange.TAB, Route.Today, Route.History, reduce = false), "tab to the right")
        assertEquals(ScreenMotion(150, 18, 0, 60, -24, 0), screenMotion(NavChange.TAB, Route.History, Route.Together, reduce = false), "tab to the left")
        assertEquals(ScreenMotion(150, 18, 0, 60, -24, 0), screenMotion(NavChange.TAB, Route.Together, Route.Today, reduce = false), "back from 함께 to 오늘 is a tab change")
    }

    /** Design `navInfo`: a tab only between tab roots; leaving a pushed screen for another tab's root is a pop. */
    @Test fun aTabChangeFromAPushedScreenIsAPop() {
        assertEquals(screenMotion(NavChange.POP, Route.Group("g"), Route.Today, reduce = false), screenMotion(NavChange.TAB, Route.Group("g"), Route.Today, reduce = false))
    }

    @Test fun reducedMotionIsOnlyTheNewScreensFade() {
        for (change in NavChange.entries) assertTrue(screenMotion(change, Route.Today, Route.Settings, reduce = true).reduced, change.name)
        assertEquals(160, REDUCED_SCREEN_FADE_MILLIS)
    }

    /** The springs the transitions use, as long as the design's `linear()` curves (README: nav 621, sheet 671, shared 392 ms). */
    @Test fun theSpringsLastAsTheDesignSays() {
        assertEquals(621, Motion.springMillis(Motion.springs.nav))
        assertEquals(671, Motion.springMillis(Motion.springs.sheet))
        assertEquals(392, Motion.springMillis(Motion.springs.shared))
        assertEquals(0.46f to 1f, Motion.springs.nav.response to Motion.springs.nav.dampingRatio)
        assertEquals(0.42f to 0.9f, Motion.springs.shared.response to Motion.springs.shared.dampingRatio)
    }
}
