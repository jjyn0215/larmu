package app.larmu.ui.app

import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.larmu.ui.TestPretendard
import app.larmu.ui.accessibleName
import app.larmu.ui.components.LarmuSnackbarState
import app.larmu.ui.nav.Navigator
import app.larmu.ui.nav.Route
import app.larmu.ui.nav.isTab
import app.larmu.ui.platform.ConnectivityPort
import app.larmu.ui.platform.PreviewEngine
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.platform.ReadinessIssue
import app.larmu.ui.theme.LocalSky
import app.larmu.ui.theme.SkyStage
import app.larmu.ui.theme.ThemeMode
import app.larmu.ui.withLocale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A1 app shell: floating tab bar and FAB, header actions, sub-screen bar, clock-driven sky, online guard. */
@OptIn(ExperimentalTestApi::class)
class ShellUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    // collectAsStateWithLifecycle and viewModelScope run on Main; the skiko test host has none.
    @BeforeTest fun main() = Dispatchers.setMain(Dispatchers.Unconfined)
    @AfterTest fun noMain() = Dispatchers.resetMain()

    private fun clockAt(iso: String) = object : Clock { override fun now() = Instant.parse(iso) }

    private fun engine(issues: Set<ReadinessIssue>) = PreviewEngine.withIssues(issues)

    private fun shell(
        nav: Navigator = Navigator.start(),
        issues: Set<ReadinessIssue> = emptySet(),
        at: String = "2026-10-23T07:30:00Z",
        mode: ThemeMode = ThemeMode.FOLLOW_SKY,
        fontScale: Float = 1f,
        height: Float = 1600f,
        onSky: (SkyStage) -> Unit = {},
        block: SkikoComposeUiTest.() -> Unit,
    ) = runSkikoComposeUiTest(size = Size(360f * 2, height), density = Density(2f, fontScale)) {
        setContent {
            val ports = remember { PreviewPorts(engine = engine(issues)) }
            LarmuAppForTest(ports, mode, nav, clockAt(at)) { onSky(LocalSky.current.stage) }
        }
        waitForIdle()
        block()
    }

    private fun SkikoComposeUiTest.has(text: String) = onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    /**
     * Back as Android's OnBackPressedDispatcher hands it out: every handler the screens compose is registered in composition
     * order, the last enabled one gets the back, a gesture stays with the handler it started on, and with none enabled the
     * system takes it (home).
     */
    private class DispatcherBack : app.larmu.ui.platform.BackPort {
        private class Callback(var enabled: Boolean, var progress: ((app.larmu.ui.platform.BackProgress) -> Unit)?, var cancel: (() -> Unit)?, var back: () -> Unit)
        private val callbacks = mutableListOf<Callback>()
        private var gesture: Callback? = null

        @androidx.compose.runtime.Composable override fun Handler(enabled: Boolean, onBack: () -> Unit) = register(enabled, null, null, onBack)

        @androidx.compose.runtime.Composable
        override fun PredictiveHandler(enabled: Boolean, onProgress: (app.larmu.ui.platform.BackProgress) -> Unit, onCancel: () -> Unit, onBack: () -> Unit) =
            register(enabled, onProgress, onCancel, onBack)

        @androidx.compose.runtime.Composable
        private fun register(enabled: Boolean, progress: ((app.larmu.ui.platform.BackProgress) -> Unit)?, cancel: (() -> Unit)?, back: () -> Unit) {
            val cb = remember { Callback(enabled, progress, cancel, back) }
            androidx.compose.runtime.SideEffect { cb.enabled = enabled; cb.progress = progress; cb.cancel = cancel; cb.back = back }
            androidx.compose.runtime.DisposableEffect(cb) { callbacks += cb; onDispose { callbacks -= cb; if (gesture == cb) gesture = null } }
        }

        /** Whether the app takes back now (else the system: home). */
        val appTakes: Boolean get() = callbacks.any { it.enabled }

        fun drag(fraction: Float) {
            val cb = gesture ?: callbacks.lastOrNull { it.enabled }?.also { gesture = it } ?: return
            cb.progress?.invoke(app.larmu.ui.platform.BackProgress(fraction, fromLeftEdge = true))
        }
        fun cancel() { gesture?.cancel?.invoke(); gesture = null }
        /** A gesture's release or a key back. False when the system took it. */
        fun back(): Boolean {
            val cb = gesture ?: callbacks.lastOrNull { it.enabled } ?: return false
            gesture = null
            cb.back()
            return true
        }
    }

    /** What shows of each place, to tell them apart on screen. */
    private val marks = mapOf(Route.Today to "10월 23일 금요일", Route.Together to "=그룹 알람", Route.History to "최근 7일", Route.Settings to "=설정", Route.Edit() to "새 알람")

    /** A mark starting with “=” is a whole text (함께's kicker 그룹 알람 is also part of the editor's 그룹 알람은 …); others are parts. */
    private fun SkikoComposeUiTest.hasMark(mark: String) =
        if (mark.startsWith("=")) onAllNodes(hasText(mark.drop(1))).fetchSemanticsNodes().isNotEmpty() else hasPart(mark)

    private fun SkikoComposeUiTest.hasPart(text: String) = onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    /** Settled: what shows is the stack's top, the selected tab is the stack's tab, and back is the app's only with somewhere to go. */
    private fun SkikoComposeUiTest.settled(nav: Navigator, back: DispatcherBack, step: String, appTakes: Boolean = nav.canGoBack) {
        mainClock.autoAdvance = true
        waitForIdle()
        val top = nav.top.route
        assertTrue(hasMark(marks.getValue(top)), "$step: ${top.key} shows")
        marks.filterKeys { it != top }.forEach { (route, mark) -> assertFalse(hasMark(mark), "$step: ${route.key} is not left on screen (top ${top.key})") }
        val selected = tabs().map { it.config[SemanticsProperties.Selected] }
        if (top.isTab) assertEquals(Route.tabs.map { it == nav.currentTab }, selected, "$step: the selected tab is the stack's")
        else assertTrue(selected.isEmpty(), "$step: no tab bar over a pushed screen")
        assertEquals(appTakes, back.appTakes, "$step: back is the app's only with somewhere to go")
    }

    private fun SkikoComposeUiTest.tap(tab: String) = onAllNodes(hasText(tab) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))[0].performClick()

    /** S24+ report (2026-11-29): tab switches, pushes, backs in a row and predictive back cancelled then committed, through the whole app. */
    @Test fun whatShowsIsTheStackAndTheTabThroughBacksAndTabs() = withLocale("ko") {
        val nav = Navigator.start()
        val back = DispatcherBack()
        runSkikoComposeUiTest(size = Size(720f, 1600f), density = Density(2f)) {
            setContent {
                val ports = remember { PreviewPorts(engine = engine(emptySet()), back = back) }
                LarmuAppForTest(ports, ThemeMode.FOLLOW_SKY, nav, clockAt("2026-10-23T07:30:00Z")) { }
            }
            settled(nav, back, "start")
            tap("함께"); settled(nav, back, "함께")
            onNodeWithContentDescription("설정").performClick(); settled(nav, back, "settings over 함께")
            mainClock.autoAdvance = false
            assertTrue(runOnUiThread { back.back() }); mainClock.advanceTimeBy(40)
            assertTrue(runOnUiThread { back.back() }) // back again while the first still animates: 함께 → 오늘
            settled(nav, back, "two backs in a row")
            assertEquals(listOf(Route.Today), nav.backStack.map { it.route })
            assertFalse(runOnUiThread { back.back() }, "오늘 root: the system's")
            tap("기록"); mainClock.autoAdvance = false; mainClock.advanceTimeBy(40)
            runOnUiThread { back.drag(0.3f) }; mainClock.advanceTimeBy(16); runOnUiThread { back.drag(0.6f) }; mainClock.advanceTimeBy(16)
            runOnUiThread { back.cancel() }; mainClock.advanceTimeBy(24)
            runOnUiThread { back.drag(0.5f) }; mainClock.advanceTimeBy(16)
            assertTrue(runOnUiThread { back.back() })
            settled(nav, back, "a gesture during the tab switch, cancelled, then committed")
            onNodeWithContentDescription("알람 추가").performClick(); mainClock.autoAdvance = false; mainClock.advanceTimeBy(48)
            runOnUiThread { back.drag(0.4f) }; mainClock.advanceTimeBy(16)
            assertTrue(runOnUiThread { back.back() })
            settled(nav, back, "a gesture during the push to the editor")
            tap("함께"); settled(nav, back, "a tab after it")
            tap("오늘"); settled(nav, back, "오늘 after it")
            onNodeWithContentDescription("알람 추가").performClick(); settled(nav, back, "the editor")
            assertTrue(runOnUiThread { back.back() }); settled(nav, back, "back from the editor (nothing changed)")
        }
    }

    /**
     * S24+ 2026-12-01 (DI-04 · DI-06), through the whole app: after a back gesture's commit onto a tab root the bar and the FAB
     * are there with the commit — not a bottom left empty until they slide and pop in —, and a gesture between tab roots takes
     * the indicator with it. Read from the pixels: the FAB's accent, and the indicator's lighter pill in a tab's cell.
     */
    @Test fun theBarComesWithABackGesturesCommitAndItsIndicatorGoesWithAGestureBetweenTabs() = withLocale("ko") {
        val nav = Navigator.start()
        val back = DispatcherBack()
        runSkikoComposeUiTest(size = Size(720f, 1600f), density = Density(2f)) {
            setContent {
                val ports = remember { PreviewPorts(engine = engine(emptySet()), back = back) }
                LarmuAppForTest(ports, ThemeMode.FOLLOW_SKY, nav, clockAt("2026-10-23T22:00:00Z")) { }
            }
            settled(nav, back, "start")
            fun image() = onRoot().captureToImage().toPixelMap()
            val fab = onNodeWithContentDescription("알람 추가").fetchSemanticsNode().boundsInRoot
            val fx = (fab.center.x + 28).toInt(); val fy = (fab.center.y + 28).toInt() // on the disc, beside the +
            val accent = image()[fx, fy]
            assertTrue(accent.red > 0.5f, "the FAB's accent at rest: $accent")
            // In each tab's cell, beside its icon (16 dp right of the middle, 20 dp down): inside the indicator when it covers
            // that part of the cell, on the pill when not.
            val cells = tabs().map { it.boundsInRoot }.map { (it.center.x + 32).toInt() to (it.top + 40).toInt() }
            fun lit(tab: Int, of: androidx.compose.ui.graphics.PixelMap = image()) = of[cells[tab].first, cells[tab].second].let { it.red + it.green + it.blue }
            val on = lit(0); val off = lit(2)
            assertTrue(on > off + 0.05f, "the indicator is lighter than the pill: $on on 오늘, $off on 기록")
            fun onTab(tab: Int, of: androidx.compose.ui.graphics.PixelMap) = lit(tab, of) > (on + off) / 2f

            // 계정·설정 → 오늘 by gesture: nothing of the bar while it drags, all of it with the commit.
            runOnUiThread { nav.push(Route.Settings) }
            settled(nav, back, "settings")
            assertTrue(image()[fx, fy].red < accent.red * 0.5f, "no FAB over a pushed screen")
            mainClock.autoAdvance = false
            for (i in 1..6) { runOnUiThread { back.drag(i / 6f) }; mainClock.advanceTimeBy(16) }
            repeat(8) { runOnUiThread { back.drag(1f) }; mainClock.advanceTimeBy(16) }
            assertTrue(tabs().isEmpty(), "while it drags the bar is the screen under's: not drawn over the card")
            assertTrue(runOnUiThread { back.back() })
            val shown = (1..14).map { mainClock.advanceTimeBy(16); image()[fx, fy].red / accent.red }
            assertTrue(shown.zipWithNext().all { (a, b) -> b >= a - 0.03f }, "the FAB comes in place with the commit: $shown")
            assertTrue(shown.count { it > 0.08f && it < 0.95f } >= 4, "over its length, as the screen above fades: $shown")
            assertTrue(shown[12] > 0.97f, "and is there when the commit is over (160 ms and the frames it starts in): $shown")
            assertEquals(Route.tabs.map { it == Route.Today }, tabs().map { it.config[SemanticsProperties.Selected] }, "the bar with it")
            settled(nav, back, "landed on 오늘")

            // 기록 → 오늘 by gesture: the indicator goes with the finger, comes back on a cancel, goes on with a commit.
            tap("기록"); settled(nav, back, "기록")
            assertTrue(onTab(2, image()) && !onTab(0, image()), "at rest: the indicator on 기록")
            mainClock.autoAdvance = false
            for (i in 1..6) { runOnUiThread { back.drag(i / 6f) }; mainClock.advanceTimeBy(16) }
            repeat(8) { runOnUiThread { back.drag(1f) }; mainClock.advanceTimeBy(16) }
            image().let { assertTrue(!onTab(2, it) && onTab(0, it), "dragged to the end: it has left 기록 and is most of the way to 오늘") }
            assertTrue(image()[fx, fy].red > accent.red * 0.95f, "the FAB stays: both are tab roots")
            runOnUiThread { back.cancel() }
            settled(nav, back, "cancelled at 기록")
            assertTrue(onTab(2, image()) && !onTab(0, image()), "cancelled: back on 기록")
            mainClock.autoAdvance = false
            for (i in 1..6) { runOnUiThread { back.drag(i / 6f) }; mainClock.advanceTimeBy(16) }
            assertTrue(runOnUiThread { back.back() })
            val bar = (1..12).map { mainClock.advanceTimeBy(16); image().let { it[fx, fy].red / accent.red } }
            assertTrue(bar.all { it > 0.95f }, "between tab roots the bar is there all along — it does not arrive: $bar")
            settled(nav, back, "기록 → 오늘")
            assertTrue(onTab(0, image()) && !onTab(2, image()), "committed: on 오늘")
        }
    }

    /** A sheet takes back before the screen; closed, back goes on as the stack says, and at the 오늘 root it is the system's. */
    @Test fun aSheetTakesBackFirstThenTheStack() = withLocale("ko") {
        val nav = Navigator.start()
        val back = DispatcherBack()
        runSkikoComposeUiTest(size = Size(720f, 1600f), density = Density(2f)) {
            setContent {
                val ports = remember { PreviewPorts(engine = engine(setOf(ReadinessIssue.NOTIFICATIONS)), back = back) }
                LarmuAppForTest(ports, ThemeMode.FOLLOW_SKY, nav, clockAt("2026-10-23T07:30:00Z")) { }
            }
            settled(nav, back, "start")
            onNodeWithContentDescription("울림 준비 확인 1개").performClick()
            waitForIdle()
            assertTrue(back.appTakes, "the open sheet takes back at the 오늘 root")
            runOnUiThread { back.drag(0.5f) }; mainClock.advanceTimeBy(16); runOnUiThread { back.cancel() }
            waitForIdle()
            assertTrue(hasPart("제때 울리도록 권한과 음량을 확인하세요"), "a cancelled gesture leaves the sheet open")
            assertTrue(runOnUiThread { back.back() })
            waitForIdle()
            assertFalse(hasPart("제때 울리도록 권한과 음량을 확인하세요"), "back closed the sheet")
            settled(nav, back, "the sheet closed")
            tap("기록"); settled(nav, back, "기록")
            assertTrue(runOnUiThread { back.back() }); settled(nav, back, "기록 → 오늘")
        }
    }
    private fun SkikoComposeUiTest.tabs() = onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).fetchSemanticsNodes()

    @Test fun tabBarAndFabFollowTheRoute() = withLocale("ko") {
        val nav = Navigator.start()
        shell(nav) {
            val tabs = tabs()
            assertEquals(listOf("오늘", "함께", "기록"), tabs.map { it.accessibleName })
            assertEquals(listOf(true, false, false), tabs.map { it.config[SemanticsProperties.Selected] })
            val min = with(density) { 48.dp.toPx() }
            tabs.forEach { assertTrue(it.size.height >= with(density) { 56.dp.toPx() } - 1 && it.size.width >= min, "${it.accessibleName} ${it.size}") }
            onNodeWithContentDescription("알람 추가").performClick()
            waitForIdle()
            assertEquals(Route.Edit(), nav.top.route)
            assertTrue(has("새 알람"))
            assertTrue(tabs().isEmpty(), "no tab bar on a pushed screen")
            onNodeWithContentDescription("닫기").performClick() // the editor closes with ✕ (nothing changed: no question)
            waitForIdle()
            assertEquals(Route.Today, nav.top.route)
            onAllNodes(hasText("함께") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))[0].performClick()
            waitForIdle()
            assertEquals(Route.Together, nav.top.route)
            assertEquals(listOf(false, true, false), tabs().map { it.config[SemanticsProperties.Selected] })
            onNodeWithContentDescription("알람 추가").performClick() // every tab root has it (2026-11-29)
            waitForIdle()
            assertEquals(Route.Edit(), nav.top.route, "a new alarm from 함께 too")
            nav.back()
            waitForIdle()
            assertTrue(has("그룹 알람") && has("함께"))
        }
    }

    @Test fun headerActionsAreNamedAndOpenSettings() = withLocale("ko") {
        for (issues in listOf(emptySet(), setOf(ReadinessIssue.NOTIFICATIONS, ReadinessIssue.BATTERY_OPTIMIZATION))) {
            val nav = Navigator.start()
            shell(nav, issues) {
                val readiness = if (issues.isEmpty()) "울림 준비 완료" else "울림 준비 확인 2개"
                onNodeWithContentDescription(readiness).fetchSemanticsNode()
                onNodeWithContentDescription("설정").performClick()
                waitForIdle()
                assertEquals(Route.Settings, nav.top.route)
                assertTrue(has("설정"))
            }
        }
    }

    @Test fun theSkyAndKickerFollowTheClock() = withLocale("ko") {
        val cases = listOf(
            Triple("2026-10-23T07:30:00Z", ThemeMode.FOLLOW_SKY, SkyStage.DAWN to "10월 23일 금요일"),
            Triple("2026-10-23T12:00:00Z", ThemeMode.FOLLOW_SKY, SkyStage.DAY to "10월 23일 금요일"),
            Triple("2026-10-23T12:00:00Z", ThemeMode.ALWAYS_DARK, SkyStage.NIGHT to "10월 23일 금요일"), // dark sky
            Triple("2026-10-23T22:15:00Z", ThemeMode.FOLLOW_SKY, SkyStage.NIGHT to "10월 23일 금요일"), // copy-diet: the date only, no sky name
        )
        for ((at, mode, expected) in cases) {
            var sky: SkyStage? = null
            shell(at = at, mode = mode, onSky = { sky = it }) {
                assertEquals(expected.first, sky, "$at $mode")
                assertTrue(has(expected.second), "$at kicker ${expected.second}")
            }
        }
    }

    @Test fun nothingIsCutAndEveryControlIsNamedAtFontScale2() {
        for (lang in listOf("en", "ko")) withLocale(lang) {
            for (route in listOf<Route>(Route.Today, Route.Settings)) {
                val nav = Navigator.start().also { if (route != Route.Today) it.push(route) }
                // Tall enough for the whole screen: this checks text cut by its own layout, not by the window's edge (A8 settings is long).
                shell(nav, setOf(ReadinessIssue.EXACT_ALARM), fontScale = 2f, height = if (route == Route.Settings) 14000f else 3000f) {
                    val min = with(density) { 48.dp.toPx() } - 0.5f
                    val controls = onAllNodes(hasClickAction()).fetchSemanticsNodes()
                    assertTrue(controls.isNotEmpty())
                    controls.forEach {
                        assertTrue(it.accessibleName.isNotBlank(), "$lang $route unnamed control ${it.config}")
                        assertTrue(it.size.width >= min && it.size.height >= min, "$lang $route ${it.accessibleName} ${it.size}")
                    }
                    val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes()
                    texts.forEach { n ->
                        val clipped = n.boundsInRoot
                        assertTrue(clipped.width >= n.size.width - 1f && clipped.height >= n.size.height - 1f, "$lang $route cut: ${n.accessibleName} ${n.size} → ${clipped.size}")
                    }
                }
            }
        }
    }

    /** RTL pseudo-locale (MVP regression): tabs run right to left, the back arrow mirrors, nothing is cut. */
    @Test fun rightToLeftMirrorsTheTabBar() = withLocale("en") {
        val nav = Navigator.start()
        runSkikoComposeUiTest(size = Size(720f, 1600f), density = Density(2f)) {
            setContent {
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Rtl) {
                    val ports = remember { PreviewPorts() }
                    LarmuAppForTest(ports, ThemeMode.FOLLOW_SKY, nav, clockAt("2026-10-23T07:30:00Z")) {}
                }
            }
            waitForIdle()
            val xs = tabs().map { it.accessibleName to it.boundsInRoot.left }
            assertEquals(listOf("Today", "Together", "History"), xs.map { it.first })
            assertTrue(xs[0].second > xs[1].second && xs[1].second > xs[2].second, "RTL order: $xs")
            nav.push(Route.Settings)
            waitForIdle()
            val back = onNodeWithContentDescription("Back").fetchSemanticsNode()
            assertTrue(back.boundsInRoot.left > 360f, "the back button sits at the start (right) in RTL: ${back.boundsInRoot}")
        }
    }

    /**
     * 2026-11-30 review: the FAB is not part of the tab bar's visibility — it stays while it grows into the new alarm's dial
     * (the bar leaves in 200 ms, the morph takes 392), from 함께 too, and is back when the editor closes.
     */
    @Test fun theFabStaysWhileItBecomesTheDial() = withLocale("ko") {
        for (tab in listOf("오늘", "함께")) {
            val nav = Navigator.start()
            shell(nav) {
                if (tab != "오늘") { tap(tab); waitForIdle() }
                mainClock.autoAdvance = false
                onNodeWithContentDescription("알람 추가").performClick()
                mainClock.advanceTimeBy(300)
                assertTrue(onAllNodes(hasContentDescription("알람 추가")).fetchSemanticsNodes().isNotEmpty(), "$tab: still there at 300 ms")
                mainClock.autoAdvance = true
                waitForIdle()
                assertEquals(Route.Edit(), nav.top.route)
                assertTrue(onAllNodes(hasContentDescription("알람 추가")).fetchSemanticsNodes().isEmpty(), "$tab: gone on the editor")
                onNodeWithContentDescription("닫기").performClick()
                waitForIdle()
                assertTrue(onAllNodes(hasContentDescription("알람 추가")).fetchSemanticsNodes().isNotEmpty(), "$tab: back with the tab root")
            }
        }
    }

    /** A1 review L6: the tab bar and the FAB step aside while the keyboard shows (a field on a tab root, A3/A4). */
    @Test fun barsHideWhileTheKeyboardShows() {
        assertTrue(showTabBar(Route.Together, todayIsToday = true, imeVisible = false))
        assertFalse(showTabBar(Route.Together, todayIsToday = true, imeVisible = true), "keyboard up")
        assertFalse(showTabBar(Route.Today, todayIsToday = false, imeVisible = false), "첫 시작")
        assertFalse(showTabBar(Route.Settings, todayIsToday = true, imeVisible = false), "a pushed screen")
        assertTrue(showFab(Route.Today, todayIsToday = true, imeVisible = false))
        assertFalse(showFab(Route.Today, todayIsToday = true, imeVisible = true))
    }

    /** 2026-11-29 decision: the FAB on every tab root, never on a pushed screen, under the keyboard or on 첫 시작's 오늘. */
    @Test fun theFabIsOnEveryTabRoot() {
        for (tab in Route.tabs) {
            assertTrue(showFab(tab, todayIsToday = true, imeVisible = false), tab.key)
            assertFalse(showFab(tab, todayIsToday = true, imeVisible = true), "${tab.key}: keyboard up")
        }
        assertFalse(showFab(Route.Today, todayIsToday = false, imeVisible = false), "첫 시작 has its own 알람 만들기")
        assertTrue(showFab(Route.Together, todayIsToday = false, imeVisible = false), "함께 while 첫 시작 still shows on 오늘")
        for (pushed in listOf(Route.Settings, Route.Edit(), Route.Group("g"), Route.Devices)) assertFalse(showFab(pushed, todayIsToday = true, imeVisible = false), pushed.key)
    }

    @Test fun onlineGuardBlocksServerWritesOfflineWithAReason() {
        val online = MutableStateFlow(true)
        val snackbar = LarmuSnackbarState()
        val guard = OnlineGuard(online, snackbar, CoroutineScope(Dispatchers.Unconfined), "offline")
        assertTrue(guard.requireOnline())
        assertEquals(null, snackbar.current)
        online.value = false
        assertFalse(guard.requireOnline())
        assertEquals("offline", snackbar.current?.text)
        snackbar.current?.dismiss()
        assertFalse(guard.requireOnline("그룹은 연결된 뒤 만들 수 있어요"))
        assertEquals("그룹은 연결된 뒤 만들 수 있어요", snackbar.current?.text)
        snackbar.current?.dismiss()
    }

    /** A1 review L2: tapping a blocked write again does not queue the same reason behind the one on screen. */
    @Test fun onlineGuardDoesNotStackTheSameReason() {
        val snackbar = LarmuSnackbarState()
        val guard = OnlineGuard(MutableStateFlow(false), snackbar, CoroutineScope(Dispatchers.Unconfined), "offline")
        assertFalse(guard.requireOnline())
        assertFalse(guard.requireOnline())
        assertFalse(guard.requireOnline("other"))
        assertFalse(guard.requireOnline("other"))
        assertEquals("offline", snackbar.current?.text)
        snackbar.current?.dismiss()
        assertEquals("other", snackbar.current?.text, "a different reason still follows")
        snackbar.current?.dismiss()
        assertEquals(null, snackbar.current, "each reason showed once")
        assertFalse(guard.requireOnline())
        assertEquals("offline", snackbar.current?.text, "after it went away the same reason can show again")
        snackbar.current?.dismiss()
    }
}

/** LarmuApp with the test font (the desktop resource font loads asynchronously) and a fixed UTC clock. */
@androidx.compose.runtime.Composable
private fun LarmuAppForTest(ports: PreviewPorts, mode: ThemeMode, nav: Navigator, clock: Clock, inTheme: @androidx.compose.runtime.Composable () -> Unit) {
    app.larmu.ui.ProvideResumedLifecycle {
        LarmuApp(ports, mode, reduceMotion = false, navigator = nav, clock = clock, zone = { TimeZone.UTC }, fontFamily = TestPretendard, inTheme = inTheme)
    }
}
