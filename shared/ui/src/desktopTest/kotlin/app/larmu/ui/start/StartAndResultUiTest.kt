package app.larmu.ui.start

import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.larmu.shared.domain.WeekdaySet
import app.larmu.ui.ProvideResumedLifecycle
import app.larmu.ui.TestPretendard
import app.larmu.ui.accessibleName
import app.larmu.ui.app.LarmuApp
import app.larmu.ui.nav.Navigator
import app.larmu.ui.nav.Route
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.NextRing
import app.larmu.ui.platform.PreviewAlarms
import app.larmu.ui.platform.PreviewEngine
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.platform.PreviewSettings
import app.larmu.ui.platform.ReadinessIssue
import app.larmu.ui.platform.ReadinessState
import app.larmu.ui.theme.ThemeMode
import app.larmu.ui.withLocale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A2 첫 시작 (no age question for the local path) and 저장 결과 (a schedule, not a ring; readiness after the first save). */
@OptIn(ExperimentalTestApi::class)
class StartAndResultUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    @BeforeTest fun main() = Dispatchers.setMain(Dispatchers.Unconfined)
    @AfterTest fun noMain() = Dispatchers.resetMain()

    private val clock = object : Clock { override fun now() = Instant.parse("2026-10-23T22:00:00Z") }
    private val wake = AlarmItem("a-1", "출근 준비", LocalTime(7, 0), WeekdaySet.EVERY_DAY, "UTC", true, next = NextRing(Instant.parse("2026-10-24T07:00:00Z")))

    private fun app(
        alarms: List<AlarmItem>?,
        onboarded: Boolean,
        nav: Navigator = Navigator.start(),
        engine: PreviewEngine = PreviewEngine.withIssues(emptySet(), clock),
        fontScale: Float = 1f,
        height: Float = 3200f,
        block: SkikoComposeUiTest.() -> Unit,
    ) = runSkikoComposeUiTest(size = Size(720f, height), density = Density(2f, fontScale)) {
        setContent {
            val ports = remember { PreviewPorts(engine = engine, alarms = PreviewAlarms(alarms), settings = PreviewSettings(onboarded)) }
            ProvideResumedLifecycle {
                LarmuApp(ports, ThemeMode.FOLLOW_SKY, reduceMotion = false, navigator = nav, clock = clock, zone = { TimeZone.of("UTC") }, fontFamily = TestPretendard)
            }
        }
        waitForIdle()
        block()
    }

    private fun SkikoComposeUiTest.has(text: String) = onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.tabs() = onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).fetchSemanticsNodes()

    @Test fun theFirstStartOffersAnAlarmRightAwayWithoutTabs() = withLocale("ko") {
        val nav = Navigator.start()
        app(emptyList(), onboarded = false, nav = nav) {
            assertTrue(has("Larmu") && has("같이 깨우고, 각자 끄는 알람"), "the wordmark and its line (design/welcome)")
            assertFalse(has("함께, 같은 아침") || has("계정은 그룹을 쓸 때만 필요해요."), "copy-diet: no dial subline, no footnote")
            assertTrue(tabs().isEmpty(), "no tab bar on 첫 시작")
            assertFalse(has("오늘"), "no header")
            onNodeWithText("계정으로 시작").performClick()
            waitForIdle()
            assertFalse(has("만 16세 이상인가요?"), "no age question (PRD rev 9): the account path goes to Google at once")
            assertTrue(has("알람 만들기") && tabs().isEmpty(), "not signed in here (no Google): still 첫 시작")
            onNodeWithText("알람 만들기").performClick()
            waitForIdle()
            assertEquals(Route.Edit(), nav.top.route)
            nav.back()
            waitForIdle()
            assertTrue(has("알람 만들기") && tabs().isEmpty(), "back from the editor without saving: still 첫 시작")
        }
    }

    @Test fun pastTheFirstStartOrWithAlarmsItIsToday() = withLocale("ko") {
        app(emptyList(), onboarded = true) {
            assertTrue(has("알람 만들기") && tabs().size == 3, "onboarded: 오늘's own empty state")
            assertEquals(3, tabs().size)
        }
        app(listOf(wake), onboarded = false) {
            assertTrue(has("출근 준비") && !has("알람 만들기"), "alarms already there (e.g. an older install)")
        }
        app(null, onboarded = false) {
            assertFalse(has("알람 만들기") || has("오늘"), "while the ledger is read: neither")
            assertTrue(tabs().isEmpty())
        }
    }

    @Test fun theFirstSaveOffersReadiness() = withLocale("ko") {
        val nav = Navigator.start()
        nav.resetTo(Route.Result("a-1", first = true))
        app(listOf(wake), onboarded = true, nav = nav) {
            assertTrue(has("매일 07:00 예약됨"), "a schedule, not a ring")
            assertTrue(has("내일 07:00 다음 울림") && has("이 기기에 예약됨"))
            assertFalse(has("예약됐다고 꼭 울리는 건 아니에요."), "copy-diet: the test button says it")
            assertFalse(has("제때 울리도록 울림 준비를 확인하세요."), "nothing at risk")
            assertTrue(tabs().isEmpty())
            onNodeWithText("울림 준비 확인").performClick()
            waitForIdle()
            assertEquals(listOf(Route.Today), nav.backStack.map { it.route })
            assertTrue(has("제때 울리도록 권한과 음량을 확인하세요."), "the readiness sheet")
        }
    }

    @Test fun anEditWithoutRiskJustConfirmsAndARiskSaysSo() = withLocale("ko") {
        val nav = Navigator.start()
        nav.resetTo(Route.Result("a-1", updated = true))
        app(listOf(wake), onboarded = true, nav = nav, engine = PreviewEngine.withIssues(setOf(ReadinessIssue.BATTERY_OPTIMIZATION), clock)) {
            assertTrue(has("07:00으로 변경"))
            assertFalse(has("울림 준비 확인"), "battery optimization alone is not a risk")
            onNodeWithText("출근 준비").performClick()
            waitForIdle()
            assertEquals(Route.Edit("a-1"), nav.top.route, "the name chip edits through the editor (A3)")
            nav.back()
            waitForIdle()
            onNodeWithText("확인").performClick()
            waitForIdle()
            assertEquals(listOf(Route.Today), nav.backStack.map { it.route })
        }
        val risky = Navigator.start().apply { resetTo(Route.Result("a-1", updated = true)) }
        app(listOf(wake.copy(enabled = false, next = null)), onboarded = true, nav = risky, engine = PreviewEngine.withIssues(setOf(ReadinessIssue.EXACT_ALARM), clock)) {
            assertTrue(has("제때 울리도록 울림 준비를 확인하세요.") && has("울림 준비 확인") && has("나중에 할게요"))
            assertTrue(has("꺼짐"))
            onNodeWithText("나중에 할게요").performClick()
            waitForIdle()
            assertEquals(listOf(Route.Today), risky.backStack.map { it.route })
            assertFalse(has("제때 울리도록 권한과 음량을 확인하세요."), "later: no readiness sheet")
        }
    }

    /** M10 review 2-9: 오늘 says under the next ring that a PC asleep or off does not ring; a phone never says it. */
    @Test fun todaySaysThatASleepingPcDoesNotRing() = withLocale("ko") {
        val desktop = ReadinessIssue.entries.filter { it !in ReadinessIssue.PHONE }.associateWith { ReadinessState.OK } + (ReadinessIssue.SLEEP to ReadinessState.LIMITED)
        app(listOf(wake), onboarded = true, engine = PreviewEngine(desktop, clock)) {
            assertTrue(has("PC가 잠자거나 꺼지면 울리지 않아요"))
        }
        app(listOf(wake), onboarded = true) { assertFalse(has("PC가 잠자거나 꺼지면 울리지 않아요")) }
    }

    /** M10 review 1: the desktop's SLEEP notice (always limited, nothing to fix) is never a risk on a save's result; a desktop check off is. */
    @Test fun aNoticeIsNotARiskOnTheResult() = withLocale("ko") {
        val desktop = ReadinessIssue.entries.filter { it !in ReadinessIssue.PHONE }.associateWith { ReadinessState.OK } + (ReadinessIssue.SLEEP to ReadinessState.LIMITED)
        val nav = Navigator.start().apply { resetTo(Route.Result("a-1", first = true)) }
        app(listOf(wake), onboarded = true, nav = nav, engine = PreviewEngine(desktop, clock)) {
            assertTrue(has("매일 07:00 예약됨"))
            assertFalse(has("제때 울리도록 울림 준비를 확인하세요."), "SLEEP alone is not a risk")
        }
        val off = Navigator.start().apply { resetTo(Route.Result("a-1", first = true)) }
        app(listOf(wake), onboarded = true, nav = off, engine = PreviewEngine(desktop + (ReadinessIssue.AUTOSTART to ReadinessState.OFF), clock)) {
            assertTrue(has("제때 울리도록 울림 준비를 확인하세요."), "autostart off is")
        }
    }

    /** A2 review M1: when the OS refused the reservation the result does not say 예약했어요 and points to readiness. */
    @Test fun aRefusedReservationIsNotReportedAsScheduled() = withLocale("ko") {
        val nav = Navigator.start().apply { resetTo(Route.Result("a-1")) }
        val refused = wake.copy(next = NextRing(Instant.parse("2026-10-24T07:00:00Z"), failed = true))
        app(listOf(refused), onboarded = true, nav = nav) {
            assertFalse(has("매일 07:00 예약됨"))
            assertTrue(has("매일 07:00 저장됨"))
            assertTrue(has("예약에 실패했어요. 울림 준비를 확인하세요."))
            assertFalse(has("내일 07:00 다음 울림"))
            assertTrue(has("울림 준비 확인"), "readiness is offered even after a non-first save")
        }
    }

    @Test fun theTestLinkAndAGoneAlarm() = withLocale("ko") {
        val engine = PreviewEngine.withIssues(emptySet(), clock)
        val nav = Navigator.start().apply { resetTo(Route.Result("a-1")) }
        app(listOf(wake), onboarded = true, nav = nav, engine = engine) {
            onNodeWithText("1분 시험 울림").performClick()
            waitForIdle()
            // 2026-12-02 (S24+ 보고 "진동인데 소리도 남"): the result's test rings the way this device rings the saved alarm.
            assertEquals(listOf("a-1"), engine.testRingsLike, "rung like the saved alarm")
            assertEquals(listOf(true), engine.testRings)
            assertTrue(has("22:01 시험 울림 예약"), "22:00:00 + 60 s is already a whole minute")
        }
        val gone = Navigator.start().apply { resetTo(Route.Result("deleted")) }
        app(listOf(wake), onboarded = true, nav = gone) {
            assertEquals(listOf(Route.Today), gone.backStack.map { it.route }, "deleted meanwhile: back to 오늘")
        }
    }

    @Test fun nothingIsCutAndEveryControlIsNamedAtFontScale2() {
        for (lang in listOf("ko", "en")) withLocale(lang) {
            for (result in listOf(false, true)) {
                val nav = Navigator.start().apply { if (result) resetTo(Route.Result("a-1", first = true)) }
                app(listOf(wake).takeIf { result } ?: emptyList(), onboarded = result, nav = nav, engine = PreviewEngine.withIssues(setOf(ReadinessIssue.EXACT_ALARM), clock), fontScale = 2f, height = 7000f) {
                    val min = with(density) { 48.dp.toPx() } - 0.5f
                    val controls = onAllNodes(hasClickAction()).fetchSemanticsNodes()
                    assertTrue(controls.isNotEmpty())
                    controls.forEach {
                        assertTrue(it.accessibleName.isNotBlank(), "$lang result=$result unnamed control ${it.config}")
                        assertTrue(it.size.width >= min && it.size.height >= min, "$lang result=$result ${it.accessibleName} ${it.size}")
                    }
                    onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes().forEach { n ->
                        val clipped = n.boundsInRoot
                        assertTrue(clipped.width >= n.size.width - 1f && clipped.height >= n.size.height - 1f, "$lang result=$result cut: ${n.accessibleName} ${n.size} → ${clipped.size}")
                    }
                }
            }
        }
    }
}
