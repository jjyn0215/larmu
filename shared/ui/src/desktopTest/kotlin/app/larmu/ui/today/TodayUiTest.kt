package app.larmu.ui.today

import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.larmu.shared.domain.WeekdaySet
import app.larmu.ui.ProvideResumedLifecycle
import app.larmu.ui.TestPretendard
import app.larmu.ui.accessibleName
import app.larmu.ui.app.LarmuApp
import app.larmu.ui.nav.Navigator
import app.larmu.ui.nav.Route
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.AlarmSync
import app.larmu.ui.platform.NextRing
import app.larmu.ui.platform.PreviewAlarms
import app.larmu.ui.platform.PreviewLocaleFormat
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.platform.ReadinessIssue
import app.larmu.ui.platform.PreviewEngine
import app.larmu.ui.theme.ThemeMode
import app.larmu.ui.withLocale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.Clock
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A2 오늘: hero, readiness strip, filter, cards and their switch, badges, empty state — as the engine's list says. */
@OptIn(ExperimentalTestApi::class)
class TodayUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    @BeforeTest fun main() = Dispatchers.setMain(Dispatchers.Unconfined)
    @AfterTest fun noMain() = Dispatchers.resetMain()

    /** Friday 2026-10-23 22:00 UTC; the device zone is the region ID `UTC` (kotlinx `TimeZone.UTC` is `Z`). */
    private val now = Instant.parse("2026-10-23T22:00:00Z")
    private val clock = object : Clock { override fun now() = now }

    private val work = AlarmItem(
        "a-work", "출근 준비", LocalTime(7, 30), WeekdaySet.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY),
        "UTC", enabled = true, next = NextRing(Instant.parse("2026-10-26T07:30:00Z")),
    )
    private val gym = AlarmItem("a-gym", "Gym", LocalTime(6, 0), WeekdaySet.NONE, "UTC", enabled = true, next = NextRing(Instant.parse("2026-10-24T06:00:00Z")))
    private val nap = AlarmItem("a-nap", "낮잠", LocalTime(14, 0), WeekdaySet.EVERY_DAY, "UTC", enabled = false)
    private val la = AlarmItem("a-la", "LA call", LocalTime(9, 0), WeekdaySet.EVERY_DAY, "America/Los_Angeles", enabled = true,
        next = NextRing(Instant.parse("2026-10-24T16:00:00Z")), sync = AlarmSync.FAILED)

    private fun today(
        alarms: PreviewAlarms,
        issues: Set<ReadinessIssue> = emptySet(),
        nav: Navigator = Navigator.start(),
        h24: Boolean = true,
        fontScale: Float = 1f,
        height: Float = 2400f,
        rtl: Boolean = false,
        zone: () -> TimeZone = { TimeZone.of("UTC") },
        timeChanges: Flow<Unit> = emptyFlow(),
        block: SkikoComposeUiTest.() -> Unit,
    ) = runSkikoComposeUiTest(size = Size(720f, height), density = Density(2f, fontScale)) {
        setContent {
            val ports = remember {
                PreviewPorts(
                    alarms = alarms,
                    localeFormat = PreviewLocaleFormat(h24 = h24),
                    engine = PreviewEngine.withIssues(issues),
                )
            }
            val direction = if (rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides direction) {
                ProvideResumedLifecycle {
                    LarmuApp(ports, ThemeMode.FOLLOW_SKY, reduceMotion = false, navigator = nav, clock = clock, zone = zone, timeChanges = timeChanges, fontFamily = TestPretendard)
                }
            }
        }
        waitForIdle()
        block()
    }

    private fun SkikoComposeUiTest.has(text: String, substring: Boolean = false) =
        onAllNodes(hasText(text, substring = substring), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    /** copy-diet 3: no dot separator in any text on the screen. */
    private fun SkikoComposeUiTest.noDots() = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes()
        .flatMap { it.config[SemanticsProperties.Text] }.forEach { assertFalse("·" in it.text, "dot in “${it.text}”") }
    private fun SkikoComposeUiTest.switches() = onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).fetchSemanticsNodes()

    @Test fun theHeroShowsTheSoonestRingWithItsTimeLeftAndTheListFollows() = withLocale("ko") {
        val alarms = PreviewAlarms(listOf(work, nap, gym))
        today(alarms) {
            assertTrue(has("10월 23일 금요일") && !has("밤"), "kicker: the date only (copy-diet: no sky name)")
            assertTrue(has("내일 다음 울림") && has("8시간 후") && has("Gym"), "hero = Gym tomorrow 06:00")
            onNodeWithContentDescription("오전 6시").fetchSemanticsNode() // the big time is read as spoken time
            assertFalse(has("이 기기") || has("내 기기 1대"), "copy-diet: no personal or this-device badge under the hero")
            noDots()
            // 2026-11-29 decision: nothing to check, no card — the header shield is the way in (and has the 1-minute test).
            assertFalse(has("울림 준비 완료") || has("1분 시험 울림으로 실제 소리를 확인해 보세요"), "all ready: no readiness card")
            val cards = onAllNodes(hasClickAction() and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                .fetchSemanticsNodes().map { it.accessibleName }.filter { it.endsWith("편집") }
            assertEquals(listOf("오전 6시, Gym, 한 번. 편집", "오전 7시 30분, 출근 준비, 평일. 편집", "오후 2시, 낮잠, 매일, 울리지 않음. 편집"), cards, "armed first, soonest first")
            assertFalse(has("꺼짐"), "a personal alarm that is off: the switch says it")
            assertEquals(listOf("Gym 켜기", "출근 준비 켜기", "낮잠 켜기"), switches().map { it.accessibleName })
            assertEquals(listOf(true, true, false), switches().map { it.config.getOrNull(SemanticsProperties.ToggleableState) == androidx.compose.ui.state.ToggleableState.On })
        }
    }

    /**
     * DI-06: the device's zone changes while 오늘 is open — the hero's time and the card's zone line follow at once (one frame),
     * not at the next minute or a new process.
     */
    @Test fun aZoneChangeShowsAtOnce() = withLocale("ko") {
        var here = TimeZone.of("UTC")
        val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        today(PreviewAlarms(listOf(gym)), zone = { here }, timeChanges = changes) {
            onNodeWithContentDescription("오전 6시").fetchSemanticsNode()
            assertFalse(has("기준", substring = true), "in its own zone: no zone line")
            mainClock.autoAdvance = false
            here = TimeZone.of("Asia/Seoul")
            assertTrue(changes.tryEmit(Unit))
            mainClock.advanceTimeByFrame()
            waitForIdle()
            onNodeWithContentDescription("오후 3시").fetchSemanticsNode() // 06:00 UTC is 15:00 in Seoul
            assertTrue(has("기준", substring = true), "now in another zone: its zone and its time here")
        }
    }

    /** DI-06: changed while the app was in the background (no broadcast here) — back in front, 오늘 reads the zone again at once. */
    @Test fun backInFrontTheZoneIsReadAgain() = withLocale("ko") {
        var here = TimeZone.of("UTC")
        val owner = object : LifecycleOwner { override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED } }
        runSkikoComposeUiTest(size = Size(720f, 2400f), density = Density(2f, 1f)) {
            setContent {
                val ports = remember { PreviewPorts(alarms = PreviewAlarms(listOf(gym)), localeFormat = PreviewLocaleFormat(h24 = true)) }
                androidx.compose.runtime.CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                    LarmuApp(ports, ThemeMode.FOLLOW_SKY, reduceMotion = false, clock = clock, zone = { here }, fontFamily = TestPretendard)
                }
            }
            waitForIdle()
            onNodeWithContentDescription("오전 6시").fetchSemanticsNode()
            mainClock.autoAdvance = false
            runOnIdle { owner.lifecycle.currentState = Lifecycle.State.STARTED }
            here = TimeZone.of("Asia/Seoul")
            runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
            mainClock.advanceTimeByFrame()
            waitForIdle()
            onNodeWithContentDescription("오후 3시").fetchSemanticsNode()
        }
    }

    /** DI-07 review: switches in a row — each toast takes the place of the one on screen instead of waiting out its 10 s. */
    @Test fun switchToastsInARowReplaceOneAnother() = withLocale("ko") {
        val alarms = PreviewAlarms(listOf(work)) { NextRing(Instant.parse("2026-10-26T07:30:00Z")) }
        today(alarms) {
            onNodeWithContentDescription("출근 준비 켜기").performClick()
            waitForIdle()
            assertTrue(has("껐어요"))
            onNodeWithContentDescription("출근 준비 켜기").performClick()
            waitForIdle()
            assertTrue(has("2일 9시간 후 울려요"), "the new one at once")
            assertFalse(has("껐어요"), "not queued behind the first")
        }
    }

    @Test fun theSwitchTurnsOffWithUndoAndOnSaysWhenItRings() = withLocale("ko") {
        val alarms = PreviewAlarms(listOf(work)) { NextRing(Instant.parse("2026-10-26T07:30:00Z")) }
        today(alarms) {
            onNodeWithContentDescription("출근 준비 켜기").performClick()
            waitForIdle()
            assertFalse(alarms.state.value!!.single().enabled)
            assertTrue(has("껐어요"))
            assertTrue(has("다음 울림") && has("켜진 알람 없음"), "no ring left: the empty hero")
            onNodeWithText("실행 취소").performClick()
            waitForIdle()
            assertTrue(alarms.state.value!!.single().enabled, "undo switches it back on")
            assertTrue(has("2일 9시간 후 울려요"), "a day or more drops the minutes (design fmt.remain)")
        }
    }

    @Test fun filterBadgesAndAnotherZone() = withLocale("ko") {
        val snoozed = gym.copy(next = NextRing(Instant.parse("2026-10-23T22:09:00Z"), snoozed = true, snoozeCount = 1))
        today(PreviewAlarms(listOf(snoozed, la)), issues = setOf(ReadinessIssue.NOTIFICATIONS, ReadinessIssue.EXACT_ALARM)) {
            assertTrue(has("스누즈 후 다시") && has("9분 후"))
            assertFalse(has("스누즈 1/3회 사용 · 22:09에 다시 울려요"), "copy-diet: no snooze-count line under the hero")
            assertTrue(has("22:09에 다시 울림"), "the card: when it rings again, as plain words")
            assertTrue(has("울림 설정 2개 확인") && has("알림, 정확한 알람"), "notifications first (P0 2026-12-02), then the design order")
            assertTrue(has("알림이 꺼져 있어 울릴 때 화면이 안 떠요"), "the next ring says it shows no screen (limited)")
            assertTrue(has("적용 실패"))
            assertTrue(has("Los Angeles 기준") && has("UTC 16:00"), "the other zone's alarm in device time, two pieces")
            // The card is one TalkBack node: what its quiet line says is in its name (the exception, another zone, a snooze).
            val names = onAllNodes(hasClickAction() and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).fetchSemanticsNodes().map { it.accessibleName }
            assertTrue(names.any { "LA call" in it && "적용 실패" in it && "Los Angeles 기준" in it && "UTC 16:00" in it }, "the failed card reads its exception: $names")
            assertTrue(names.any { "Gym" in it && "22:09에 다시 울림" in it }, "the snoozed card reads when it rings again: $names")
            noDots()
            assertTrue(has("서머타임 종료 11월 1일 (일)"), "LA falls back on 1 Nov")
            onAllNodes(hasText("그룹") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))[0].performClick()
            waitForIdle()
            assertTrue(has("해당 알람 없음"))
            assertTrue(has("스누즈 후 다시"), "the hero stays the soonest ring whatever the filter")
        }
    }

    /**
     * A2 review L5 → A4: a group card's switch is participation, never the alarm's on/off (the group's). Here the port knows
     * nothing of the alarm, so it is refused; joining and leaving are in GroupAlarmUiTest.
     */
    @Test fun aGroupCardSwitchIsParticipationNotOnOff() = withLocale("ko") {
        val group = gym.copy(id = "a-group", title = "캠프", group = app.larmu.ui.platform.AlarmGroupRef("g", "캠프 친구들"), participating = true)
        val alarms = PreviewAlarms(listOf(group))
        today(alarms) {
            val switch = onNodeWithContentDescription("캠프 내 참여").fetchSemanticsNode()
            assertFalse(SemanticsProperties.Disabled in switch.config)
            onNodeWithContentDescription("캠프 내 참여").performClick()
            waitForIdle()
            assertTrue(has("변경 실패. 다시 시도하세요."))
            assertTrue(alarms.state.value!!.single().let { it.enabled && it.participating }, "nothing was switched")
        }
    }

    /** A2 review M1: an occurrence the OS refused is not shown as a ring: the hero says it may not ring, no time left. */
    @Test fun aRefusedReservationIsNotShownAsARing() = withLocale("ko") {
        val refused = gym.copy(next = NextRing(Instant.parse("2026-10-24T06:00:00Z"), failed = true), sync = AlarmSync.FAILED)
        today(PreviewAlarms(listOf(refused))) {
            assertTrue(has("이 기기 예약 실패"), "the hero names the failure")
            assertFalse(has("내일 다음 울림"), "A2 re-check L-c: not “next ring”")
            assertFalse(has("8시간 후"), "no time left for a ring that may not happen")
            assertTrue(has("적용 실패"))
        }
    }

    /** A2 review M1: switching on an alarm the OS then refuses says so instead of “켰어요 · … 울려요”. */
    @Test fun switchingOnARefusedAlarmSaysItCouldNotSchedule() = withLocale("ko") {
        val alarms = PreviewAlarms(listOf(nap)) { NextRing(Instant.parse("2026-10-24T14:00:00Z"), failed = true) }
        today(alarms) {
            onNodeWithContentDescription("낮잠 켜기").performClick()
            waitForIdle()
            assertTrue(has("예약 실패. 울림 준비를 확인하세요."))
            assertFalse(has("16시간 후 울려요"))
        }
    }

    @Test fun emptyStateCreatesTheFirstAlarm() = withLocale("en") {
        val nav = Navigator.start()
        today(PreviewAlarms(emptyList()), nav = nav, h24 = false) {
            assertFalse(has("Make your first alarm") || has("It rings on this device right away—no account needed."), "copy-diet: the one action only")
            onNodeWithContentDescription("10 PM").fetchSemanticsNode() // the dial at now, read as spoken time
            onNodeWithText("Create alarm").performClick()
            waitForIdle()
            assertEquals(Route.Edit(), nav.top.route)
        }
    }

    @Test fun tappingACardEditsIt() = withLocale("en") {
        val nav = Navigator.start()
        today(PreviewAlarms(listOf(work)), nav = nav) {
            onNodeWithContentDescription("7:30 AM, 출근 준비, Weekdays. Edit").performClick()
            waitForIdle()
            assertEquals(Route.Edit("a-work"), nav.top.route)
        }
    }

    @Test fun nothingIsCutAndEveryControlIsNamedAtFontScale2() {
        for (lang in listOf("ko", "en")) withLocale(lang) {
            today(PreviewAlarms(listOf(work, nap, la)), issues = setOf(ReadinessIssue.BATTERY_OPTIMIZATION), h24 = false, fontScale = 2f, height = 6000f) {
                val min = with(density) { 48.dp.toPx() } - 0.5f
                onAllNodes(hasClickAction()).fetchSemanticsNodes().forEach {
                    assertTrue(it.accessibleName.isNotBlank(), "$lang unnamed control ${it.config}")
                    assertTrue(it.size.width >= min && it.size.height >= min, "$lang ${it.accessibleName} ${it.size}")
                }
                onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes().forEach { n ->
                    val clipped = n.boundsInRoot
                    assertTrue(clipped.width >= n.size.width - 1f && clipped.height >= n.size.height - 1f, "$lang cut: ${n.accessibleName} ${n.size} → ${clipped.size}")
                }
                assertTrue(onAllNodes(hasContentDescription(if (lang == "ko") "오전 7시 30분" else "7:30 AM"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
            }
        }
    }

    /** RTL pseudo-locale: the card's switch sits at the end (right in LTR, left in RTL). */
    @Test fun rightToLeftPutsTheSwitchAtTheStart() = withLocale("en") {
        for (rtl in listOf(false, true)) {
            today(PreviewAlarms(listOf(work)), rtl = rtl) {
                val card = onNodeWithContentDescription("7:30 AM, 출근 준비, Weekdays. Edit").fetchSemanticsNode().boundsInRoot
                val switch = onNodeWithContentDescription("출근 준비 on").fetchSemanticsNode().boundsInRoot
                if (rtl) assertTrue(switch.right < card.left, "RTL: switch left of the card text") else assertTrue(switch.left > card.right, "LTR: switch right of the card text")
            }
        }
    }
}
