package app.larmu.ui.readiness

import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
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
import app.larmu.ui.app.ShellViewModel
import app.larmu.ui.nav.Navigator
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.EndedTestRing
import app.larmu.ui.platform.NextRing
import app.larmu.ui.platform.PreviewAlarms
import app.larmu.ui.platform.PreviewEngine
import app.larmu.ui.platform.PreviewPermissions
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.platform.ReadinessIssue
import app.larmu.ui.platform.ReadinessState
import app.larmu.ui.platform.TestRingStart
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

/** A2 준비 상태 and the 1-minute test (FR-002): the six checks with their state and fixes, the test, 들렸나요. */
@OptIn(ExperimentalTestApi::class)
class ReadinessUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    @BeforeTest fun main() = Dispatchers.setMain(Dispatchers.Unconfined)
    @AfterTest fun noMain() = Dispatchers.resetMain()

    private val clock = object : Clock { override fun now() = Instant.parse("2026-10-23T22:00:10Z") }
    private val alarm = AlarmItem("a", "출근 준비", LocalTime(7, 0), WeekdaySet.EVERY_DAY, "UTC", true, next = NextRing(Instant.parse("2026-10-24T07:00:00Z")))
    private val mixed = mapOf(
        ReadinessIssue.EXACT_ALARM to ReadinessState.OFF, ReadinessIssue.NOTIFICATIONS to ReadinessState.ASK,
        ReadinessIssue.FULL_SCREEN_INTENT to ReadinessState.OK, ReadinessIssue.ALARM_VOLUME to ReadinessState.OK,
        ReadinessIssue.BATTERY_OPTIMIZATION to ReadinessState.CHECK, ReadinessIssue.DO_NOT_DISTURB to ReadinessState.LIMITED,
    )

    /**
     * Motion is off unless a test is about it (A3 review L4): the time went into rendering every frame of the sheet's
     * animation in a tall window — the virtual clock moves about 2 s per test, nothing waits on real time.
     */
    private fun app(
        engine: PreviewEngine,
        permissions: PreviewPermissions = PreviewPermissions(),
        alarms: PreviewAlarms = PreviewAlarms(listOf(alarm)),
        nav: Navigator = Navigator.start(),
        fontScale: Float = 1f,
        height: Float = 3600f,
        rtl: Boolean = false,
        reduceMotion: Boolean = true,
        block: SkikoComposeUiTest.() -> Unit,
    ) =
        runSkikoComposeUiTest(size = Size(720f, height), density = Density(2f, fontScale)) {
            setContent {
                val ports = remember { PreviewPorts(engine = engine, permissions = permissions, alarms = alarms) }
                val direction = if (rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides direction) {
                    ProvideResumedLifecycle {
                        LarmuApp(ports, ThemeMode.FOLLOW_SKY, reduceMotion = reduceMotion, navigator = nav, clock = clock, zone = { TimeZone.of("UTC") }, fontFamily = TestPretendard)
                    }
                }
            }
            waitForIdle()
            block()
        }

    /** Only the readiness sheet says this (설정 has a 울림 준비 상태 row too). */
    private val SHEET_BODY = "제때 울리도록 권한과 음량을 확인하세요."

    private fun SkikoComposeUiTest.has(text: String) = onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun theSheetShowsEveryCheckAndOpensItsFix() = withLocale("ko") {
        val permissions = PreviewPermissions()
        app(PreviewEngine(mixed, clock), permissions) {
            assertTrue(has("울림 설정 4개 확인"))
            onNodeWithText("울림 설정 4개 확인").performClick()
            waitForIdle()
            assertTrue(has("울림 준비 상태") && has("제때 울리도록 권한과 음량을 확인하세요."))
            // copy-diet 3 C: the name and the state are two texts; a fine check shows no state word, only its ✓.
            listOf("정확한 알람", "꺼짐", "알림", "허용 필요", "전체 화면 알림", "알람 음량", "배터리 최적화", "확인 필요", "방해 금지", "제한됨").forEach { assertTrue(has(it), it) }
            assertFalse(has("정상"), "no state word for the fine ones")
            val fixes = onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.accessibleName }.filter { it.endsWith("설정 열기") }
            assertEquals(listOf("알림 설정 열기", "정확한 알람 설정 열기", "배터리 최적화 설정 열기", "방해 금지 설정 열기"), fixes, "notifications first (P0 2026-12-02), then the design order, only where not fine")
            assertEquals(2, onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("정상"))).fetchSemanticsNodes().size, "✓ for the fine ones")
            // An alarm rings here and notifications were never asked: Android's prompt came first, by itself (RingReadinessAsk).
            assertEquals(listOf(ReadinessIssue.NOTIFICATIONS), permissions.opened)
            onNodeWithContentDescription("알림 설정 열기").performClick()
            onNodeWithContentDescription("방해 금지 설정 열기").performClick()
            assertEquals(listOf(ReadinessIssue.NOTIFICATIONS, ReadinessIssue.NOTIFICATIONS, ReadinessIssue.DO_NOT_DISTURB), permissions.opened)
            assertTrue(has("울림 준비 상태"), "the sheet stays open: the state is read again on return")
        }
    }

    /**
     * P0 2026-12-02: notifications never asked and an alarm that rings here — Android's prompt shows by itself, once; with no
     * alarm here nothing is asked (PRD 5.2: in the context of an alarm). Notifications are marked 필수 with what they are for.
     */
    @Test fun notificationsNeverAskedArePromptedOnceAnAlarmRingsHere() = withLocale("ko") {
        val ask = ReadinessIssue.entries.associateWith { ReadinessState.OK } + (ReadinessIssue.NOTIFICATIONS to ReadinessState.ASK)
        val permissions = PreviewPermissions()
        app(PreviewEngine(ask, clock), permissions) {
            assertEquals(listOf(ReadinessIssue.NOTIFICATIONS), permissions.opened)
            assertTrue(has("알림이 꺼져 있어 울릴 때 화면이 안 떠요"), "the next ring says it is limited")
            onNodeWithText("울림 설정 1개 확인").performClick()
            waitForIdle()
            assertTrue(has("필수") && has("꺼져 있으면 울릴 때 화면이 뜨지 않아요."))
            assertEquals(listOf(ReadinessIssue.NOTIFICATIONS), permissions.opened, "asked once")
        }
        val none = PreviewPermissions()
        app(PreviewEngine(ask, clock), none, alarms = PreviewAlarms(listOf(alarm.copy(enabled = false, next = null)))) {
            assertEquals(emptyList<ReadinessIssue>(), none.opened, "no alarm rings here: not asked")
        }
    }

    /**
     * P0 2026-12-02: an alarm the account brings (sync) while notifications are off opens the readiness sheet, once in the
     * session; one already there when the app started does not.
     */
    @Test fun anAlarmTheAccountBringsOpensTheSheetWhileNotificationsAreOff() = withLocale("ko") {
        val alarms = PreviewAlarms(listOf(alarm))
        val permissions = PreviewPermissions()
        app(PreviewEngine.withIssues(setOf(ReadinessIssue.NOTIFICATIONS), clock), permissions, alarms) {
            assertFalse(has("울림 준비 상태"), "nothing new yet")
            assertEquals(emptyList<ReadinessIssue>(), permissions.opened, "denied before: no prompt")
            alarms.state.value = listOf(alarm, alarm.copy(id = "b", title = "운동"))
            waitForIdle()
            assertTrue(has("울림 준비 상태"), "the sheet opened for the new alarm")
            onNodeWithText("닫기").performClick()
            waitForIdle()
            alarms.state.value = listOf(alarm, alarm.copy(id = "b", title = "운동"), alarm.copy(id = "c", title = "산책"))
            waitForIdle()
            assertFalse(has("울림 준비 상태"), "once in the session")
        }
    }

    /** Review 2026-12-02 1(c): an alarm the account brings while another screen is open waits for the tab root, then the sheet. */
    @Test fun anArrivalOnAnotherScreenOpensTheSheetBackAtTheRoot() = withLocale("ko") {
        val alarms = PreviewAlarms(listOf(alarm))
        val nav = Navigator.start()
        app(PreviewEngine.withIssues(setOf(ReadinessIssue.NOTIFICATIONS), clock), alarms = alarms, nav = nav) {
            nav.push(app.larmu.ui.nav.Route.Settings)
            waitForIdle()
            alarms.state.value = listOf(alarm, alarm.copy(id = "b", title = "운동"))
            waitForIdle()
            assertFalse(has(SHEET_BODY), "not over 설정")
            nav.back()
            waitForIdle()
            assertTrue(has(SHEET_BODY), "back at 오늘: the sheet for the alarm that came meanwhile")
        }
    }

    /** Review 2026-12-02 2: never over another sheet (들렸나요 here) — it waits until that one closed. */
    @Test fun theSheetWaitsForAnotherSheetToClose() = withLocale("ko") {
        val alarms = PreviewAlarms(listOf(alarm))
        val engine = PreviewEngine.withIssues(setOf(ReadinessIssue.NOTIFICATIONS), clock).apply { ended = EndedTestRing("t1", timedOut = false) }
        app(engine, alarms = alarms) {
            assertTrue(has("실제로 소리가 들렸나요?"))
            alarms.state.value = listOf(alarm, alarm.copy(id = "b", title = "운동"))
            waitForIdle()
            assertFalse(has(SHEET_BODY), "not over 들렸나요")
            onNodeWithText("들렸어요").performClick()
            waitForIdle()
            assertTrue(has(SHEET_BODY), "after it closed")
        }
    }

    @Test fun aFixThatCannotOpenSaysSo() = withLocale("ko") {
        app(PreviewEngine(mixed, clock), PreviewPermissions(available = false)) {
            onNodeWithContentDescription("울림 준비 확인 4개").performClick() // the header shield opens the same sheet
            waitForIdle()
            onNodeWithContentDescription("정확한 알람 설정 열기").performClick()
            waitForIdle()
            assertTrue(has("설정 앱에서 직접 확인하세요."))
        }
    }

    @Test fun theTestIsScheduledAndTheSheetSaysWhen() = withLocale("ko") {
        val engine = PreviewEngine.withIssues(emptySet(), clock)
        app(engine) {
            // 2026-11-29 decision: all ready, 오늘 has no readiness card; the shield (no dot) leads to the sheet and its test.
            assertFalse(has("울림 준비 완료") || has("1분 시험 울림으로 실제 소리를 확인해 보세요"), "no card when all is ready")
            onNodeWithContentDescription("울림 준비 완료").performClick() // all ready: the shield (no card, 2026-11-29)
            waitForIdle()
            onNodeWithText("시험 알람").performClick()
            waitForIdle()
            assertEquals(listOf(true), engine.testRings, "with sound")
            assertEquals(emptyList(), engine.testRingsLike, "not like any alarm")
            assertFalse(has("울림 준비 상태"), "the sheet closes")
            assertTrue(has("22:02 시험 울림 예약"), "the next whole minute at least 60 s away")
        }
    }

    /** A2 review M2: the sheet says when the test rings only once the engine scheduled it. */
    @Test fun aTestThatCouldNotBeScheduledSaysSo() = withLocale("ko") {
        val engine = PreviewEngine.withIssues(emptySet(), clock).apply { testResult = { TestRingStart.Refused } }
        app(engine) {
            onNodeWithContentDescription("울림 준비 완료").performClick() // all ready: the shield (no card, 2026-11-29)
            waitForIdle()
            onNodeWithText("시험 알람").performClick()
            waitForIdle()
            assertTrue(has("시험 예약 실패. 울림 준비를 확인하세요."))
            assertFalse(has("22:02 시험 울림 예약"))
        }
        val locked = PreviewEngine.withIssues(emptySet(), clock).apply { testResult = { TestRingStart.Locked } }
        app(locked) {
            onNodeWithContentDescription("울림 준비 완료").performClick() // all ready: the shield (no card, 2026-11-29)
            waitForIdle()
            onNodeWithText("시험 알람").performClick()
            waitForIdle()
            assertTrue(has("잠금을 풀고 다시 시도하세요."))
        }
    }

    @Test fun afterATestRingHeardIsAskedOnceAndRecorded() = withLocale("ko") {
        val engine = PreviewEngine.withIssues(emptySet(), clock).apply { ended = EndedTestRing("t1", timedOut = false) }
        app(engine) {
            assertTrue(has("실제로 소리가 들렸나요?") && has("들렸다고 답하면 시험 성공으로 기록해요."))
            onNodeWithText("들렸어요").performClick()
            waitForIdle()
            assertEquals(listOf<Pair<String, Boolean?>>("t1" to true), engine.answers)
            assertTrue(has("들린 것을 기록했어요."))
            assertFalse(has("실제로 소리가 들렸나요?"))
        }
        val no = PreviewEngine.withIssues(emptySet(), clock).apply { ended = EndedTestRing("t2", timedOut = false) }
        app(no) {
            onNodeWithText("안 들렸어요").performClick()
            waitForIdle()
            assertEquals(listOf<Pair<String, Boolean?>>("t2" to false), no.answers)
            assertTrue(has("알람 음량과 방해 금지를 확인하세요."))
        }
    }

    @Test fun aTestThatRangOutOnlyGetsTheNotice() = withLocale("ko") {
        val engine = PreviewEngine.withIssues(emptySet(), clock).apply { ended = EndedTestRing("t3", timedOut = true) }
        app(engine) {
            assertTrue(has("10분 후 자동 종료됐어요."))
            assertFalse(has("실제로 소리가 들렸나요?"))
            assertEquals(listOf<Pair<String, Boolean?>>("t3" to null), engine.answers)
        }
    }

    /** RTL pseudo-locale: each check's 해결 sits at the end of its row (left in RTL). */
    @Test fun rightToLeftPutsTheFixAtTheEnd() = withLocale("en") {
        for (rtl in listOf(false, true)) {
            app(PreviewEngine(mixed, clock), rtl = rtl) {
                onNodeWithText("Check 4 alarm settings").performClick()
                waitForIdle()
                val fix = onNodeWithContentDescription("Open Exact alarms settings").fetchSemanticsNode().boundsInRoot
                val name = onAllNodes(hasText("Exact alarms"), useUnmergedTree = true).fetchSemanticsNodes().single().boundsInRoot
                if (rtl) assertTrue(fix.right < name.left, "RTL: 해결 left of the text") else assertTrue(fix.left > name.right, "LTR: 해결 right of the text")
            }
        }
    }

    @Test fun returningFromTheSystemScreenReadsTheStateAgain() {
        val engine = PreviewEngine(mixed, clock)
        val shell = ShellViewModel(engine)
        shell.onForeground()
        assertEquals(setOf(ReadinessIssue.EXACT_ALARM, ReadinessIssue.NOTIFICATIONS, ReadinessIssue.BATTERY_OPTIMIZATION, ReadinessIssue.DO_NOT_DISTURB), shell.readinessIssues.value)
        engine.states = mixed + (ReadinessIssue.EXACT_ALARM to ReadinessState.OK)
        shell.onForeground() // the activity resumed: no callback is needed
        assertEquals(ReadinessState.OK, shell.readiness.value[ReadinessIssue.EXACT_ALARM])
        assertFalse(ReadinessIssue.EXACT_ALARM in shell.readinessIssues.value)
    }

    @Test fun nothingIsCutAndEveryControlIsNamedAtFontScale2() {
        for (lang in listOf("ko", "en")) withLocale(lang) {
            // Tall enough that the sheet does not scroll: a scrolled-away line would look cut to this check.
            app(PreviewEngine(mixed, clock), fontScale = 2f, height = 9000f) {
                onNodeWithText(if (lang == "ko") "울림 설정 4개 확인" else "Check 4 alarm settings").performClick()
                waitForIdle()
                val min = with(density) { 48.dp.toPx() } - 0.5f
                onAllNodes(hasClickAction()).fetchSemanticsNodes().forEach {
                    assertTrue(it.accessibleName.isNotBlank(), "$lang unnamed control ${it.config}")
                    assertTrue(it.size.width >= min && it.size.height >= min, "$lang ${it.accessibleName} ${it.size}")
                }
                onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes().forEach { n ->
                    val clipped = n.boundsInRoot
                    assertTrue(clipped.width >= n.size.width - 1f && clipped.height >= n.size.height - 1f, "$lang cut: ${n.accessibleName} ${n.size} → ${clipped.size}")
                }
            }
        }
    }
}
