package app.larmu.ui.nav

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** design/final js/mobile.js navigation: tabs reset the stack, back pops, 함께/기록 go back to 오늘, 오늘 root is the system's. */
class NavigatorTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    @Test fun pushAndPopAboveATabRoot() {
        val nav = Navigator.start()
        assertEquals(Route.Today, nav.top.route)
        assertFalse(nav.canGoBack, "오늘 root: back belongs to the system (home)")
        assertNull(nav.backTarget())
        nav.push(Route.Settings)
        nav.push(Route.Edit("a1"))
        assertEquals(listOf(Route.Today, Route.Settings, Route.Edit("a1")), nav.backStack.map { it.route })
        assertEquals(NavChange.PUSH, nav.lastChange)
        assertEquals(Route.Settings, nav.backTarget()?.route)
        assertTrue(nav.back())
        assertEquals(NavChange.POP, nav.lastChange)
        assertTrue(nav.back())
        assertEquals(Route.Today, nav.top.route)
        assertFalse(nav.back())
    }

    /**
     * O9: an outside entry lands on top of what is there; the current tab or the screen already on top is left alone, and
     * no open screen is closed (A5 review M1): another tab goes under them, so they close onto it.
     */
    @Test fun anEntryGoesOnTopWithoutRepeatingTheTopOrClosingAnOpenScreen() {
        val nav = Navigator.start()
        nav.push(Route.Edit("a1"))
        val editor = nav.top
        assertEquals(EntryOutcome.UNDER_OPEN_SCREENS, nav.enter(Route.Today), "the current tab: the editor (and its draft) stays")
        assertEquals(listOf(Route.Today, Route.Edit("a1")), nav.backStack.map { it.route })
        assertEquals(EntryOutcome.ALREADY_OPEN, nav.enter(Route.Edit("a1")), "already on top")
        assertEquals(EntryOutcome.OPENED, nav.enter(Route.Settings))
        assertEquals(listOf(Route.Today, Route.Edit("a1"), Route.Settings), nav.backStack.map { it.route })
        assertEquals(EntryOutcome.UNDER_OPEN_SCREENS, nav.enter(Route.History), "another tab goes under the open screens")
        assertEquals(listOf(Route.History, Route.Edit("a1"), Route.Settings), nav.backStack.map { it.route })
        assertSame(editor, nav.backStack[1], "the same entry: its saved state (the draft) stays")
        assertTrue(nav.back() && nav.back())
        assertEquals(listOf(Route.History), nav.backStack.map { it.route }, "closing them shows where the entry led")
        assertEquals(EntryOutcome.ALREADY_OPEN, nav.enter(Route.History))
        assertEquals(EntryOutcome.OPENED, nav.enter(Route.Today))
        assertEquals(listOf(Route.Today), nav.backStack.map { it.route })
        assertTrue(AppEntry.allowed(Route.Edit()) && AppEntry.allowed(Route.Settings) && !AppEntry.allowed(Route.Result("a1")))
    }

    @Test fun tabsResetTheStackAndGoBackToToday() {
        val nav = Navigator.start()
        nav.push(Route.Settings)
        nav.selectTab(Route.Together)
        assertEquals(listOf(Route.Together), nav.backStack.map { it.route })
        assertEquals(NavChange.TAB, nav.lastChange)
        assertEquals(0, nav.previousTabIndex)
        assertTrue(nav.canGoBack)
        assertEquals(nav.tabRoot(Route.Today), nav.backTarget())
        assertTrue(nav.back())
        assertEquals(listOf(Route.Today), nav.backStack.map { it.route })
        assertEquals(NavChange.TAB, nav.lastChange)
        nav.navigate(Route.History)
        assertEquals(Route.History, nav.currentTab)
    }

    @Test fun tabRootsKeepTheirIdsPushedScreensGetNewOnes() {
        val nav = Navigator.start()
        val today = nav.top
        nav.push(Route.Edit())
        val first = nav.top
        nav.back()
        nav.push(Route.Edit())
        assertNotEquals(first.id, nav.top.id, "a pushed screen is a new entry (its state starts fresh)")
        nav.selectTab(Route.History)
        nav.selectTab(Route.Today)
        assertEquals(today, nav.top)
        assertTrue(today.isTabRoot)
        assertFalse(first.isTabRoot)
    }

    @Test fun selectingTheShownTabRootChangesNothing() {
        val nav = Navigator.start()
        nav.push(Route.Settings)
        nav.selectTab(Route.Today) // from a pushed screen: back to the root
        assertEquals(NavChange.POP, nav.lastChange)
        val stack = nav.backStack.toList()
        nav.selectTab(Route.Today)
        assertEquals(stack, nav.backStack.toList())
    }

    /** A save ends the editor: whatever was open, 오늘 with the result on top (design `completeSave`: stack = [today]). */
    @Test fun resetToPutsTheResultOverToday() {
        val nav = Navigator.start(Route.History)
        nav.push(Route.Settings)
        nav.push(Route.Edit())
        nav.resetTo(Route.Result("a-1", first = true))
        assertEquals(listOf(Route.Today, Route.Result("a-1", first = true)), nav.backStack.map { it.route })
        assertEquals(NavChange.PUSH, nav.lastChange)
        assertTrue(nav.back())
        assertEquals(listOf(Route.Today), nav.backStack.map { it.route }, "back from the result: 오늘")
    }

    @Test fun theStackSurvivesSaveAndRestore() {
        val nav = Navigator.start(Route.Together)
        nav.push(Route.Settings)
        nav.push(Route.Edit("alarm-7"))
        val restored = Navigator.restore(nav.save())!!
        assertEquals(nav.backStack.map { it.id to it.route }, restored.backStack.map { it.id to it.route })
        restored.push(Route.Edit())
        assertTrue(restored.top.id !in nav.backStack.map { it.id }, "ids keep counting after restore")
        assertNull(Navigator.restore(listOf("1", "e9|nowhere")))
        assertNull(Navigator.restore(listOf("1", "e1|settings")), "the bottom must be a tab root")
        assertNull(Navigator.restore(listOf("x")))
    }

    @Test fun routesParseBackFromTheirKeys() {
        val routes = listOf(Route.Today, Route.Together, Route.History, Route.Settings, Route.Edit(), Route.Edit("id-1"),
            Route.Result("a-1"), Route.Result("a-1", updated = true), Route.Result("a-1", first = true), Route.Result("a/1", updated = true, first = true))
        for (r in routes) assertEquals(r, Route.parse(r.key))
        assertNull(Route.parse("result/c/"))
        assertNull(Route.parse("result/x"))
        assertEquals(listOf(0, 1, 2, -1), listOf(Route.Today, Route.Together, Route.History, Route.Settings).map { it.tabIndex })
    }
}
