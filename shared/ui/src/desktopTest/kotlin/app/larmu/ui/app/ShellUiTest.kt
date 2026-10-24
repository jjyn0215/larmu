package app.larmu.ui.app

import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.larmu.ui.TestPretendard
import app.larmu.ui.accessibleName
import app.larmu.ui.components.LarmuSnackbarState
import app.larmu.ui.nav.Navigator
import app.larmu.ui.nav.Route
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
            assertFalse(onAllNodes(hasContentDescription("알람 추가")).fetchSemanticsNodes().isNotEmpty(), "the FAB is on 오늘 only")
            assertTrue(has("그룹 알람") && has("함께"))
        }
    }

    @Test fun headerActionsAreNamedAndOpenSettings() = withLocale("ko") {
        for (issues in listOf(emptySet(), setOf(ReadinessIssue.NOTIFICATIONS, ReadinessIssue.BATTERY_OPTIMIZATION))) {
            val nav = Navigator.start()
            shell(nav, issues) {
                val readiness = if (issues.isEmpty()) "울림 준비 상태 · 모두 정상" else "울림 준비 상태 · 확인 필요 2개"
                onNodeWithContentDescription(readiness).fetchSemanticsNode()
                onNodeWithContentDescription("계정·설정 (로그인 전)").performClick()
                waitForIdle()
                assertEquals(Route.Settings, nav.top.route)
                assertTrue(has("계정·설정"))
            }
        }
    }

    @Test fun theSkyAndKickerFollowTheClock() = withLocale("ko") {
        val cases = listOf(
            Triple("2026-10-23T07:30:00Z", ThemeMode.FOLLOW_SKY, SkyStage.DAWN to "10월 23일 금요일 · 새벽"),
            Triple("2026-10-23T12:00:00Z", ThemeMode.FOLLOW_SKY, SkyStage.DAY to "10월 23일 금요일 · 아침"),
            Triple("2026-10-23T12:00:00Z", ThemeMode.ALWAYS_DARK, SkyStage.NIGHT to "10월 23일 금요일 · 아침"), // dark sky, the hour keeps its name
            Triple("2026-10-23T22:15:00Z", ThemeMode.FOLLOW_SKY, SkyStage.NIGHT to "10월 23일 금요일 · 밤"),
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

    /** A1 review L6: the tab bar and the FAB step aside while the keyboard shows (a field on a tab root, A3/A4). */
    @Test fun barsHideWhileTheKeyboardShows() {
        assertTrue(showTabBar(Route.Together, todayIsToday = true, imeVisible = false))
        assertFalse(showTabBar(Route.Together, todayIsToday = true, imeVisible = true), "keyboard up")
        assertFalse(showTabBar(Route.Today, todayIsToday = false, imeVisible = false), "첫 시작")
        assertFalse(showTabBar(Route.Settings, todayIsToday = true, imeVisible = false), "a pushed screen")
        assertTrue(showFab(Route.Today, todayIsToday = true, imeVisible = false))
        assertFalse(showFab(Route.Today, todayIsToday = true, imeVisible = true))
        assertFalse(showFab(Route.History, todayIsToday = true, imeVisible = false))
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
