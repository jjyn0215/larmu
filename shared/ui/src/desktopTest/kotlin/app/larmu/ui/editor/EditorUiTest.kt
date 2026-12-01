package app.larmu.ui.editor

import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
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
import app.larmu.ui.platform.ConnectivityPort
import app.larmu.ui.platform.NextRing
import app.larmu.ui.platform.PreviewAlarms
import app.larmu.ui.platform.PreviewEngine
import app.larmu.ui.platform.PreviewLocaleFormat
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.platform.PreviewSettings
import app.larmu.ui.platform.ReadinessIssue
import app.larmu.ui.platform.RingStyle
import app.larmu.ui.theme.ThemeMode
import app.larmu.ui.withLocale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.Clock
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A3 알람 편집 for personal alarms: dial, typed time, days, name, zone, preview, how it rings, save · undo · delete. */
@OptIn(ExperimentalTestApi::class)
class EditorUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    @BeforeTest fun main() = Dispatchers.setMain(Dispatchers.Unconfined)
    @AfterTest fun noMain() = Dispatchers.resetMain()

    private val now = Instant.parse("2026-10-23T22:00:00Z") // Friday 22:00, device zone UTC
    private val clock = object : Clock { override fun now() = now }
    private val wake = AlarmItem("a-1", "출근 준비", LocalTime(7, 0), WeekdaySet.EVERY_DAY, "UTC", true, next = NextRing(Instant.parse("2026-10-24T07:00:00Z")))

    /** The engine's plan for a saved alarm: its next time today or tomorrow in UTC. */
    private fun planned(edit: app.larmu.ui.platform.AlarmEdit): NextRing {
        val t = edit.rule.localTime
        val today = Instant.parse("2026-10-23T%02d:%02d:00Z".format(t.hour, t.minute))
        return NextRing(if (today > now) today else Instant.parse("2026-10-24T%02d:%02d:00Z".format(t.hour, t.minute)))
    }

    private fun editor(
        alarms: PreviewAlarms,
        nav: Navigator,
        onboarded: Boolean = true,
        online: Boolean = true,
        h24: Boolean = true,
        fontScale: Float = 1f,
        height: Float = 1800f,
        rtl: Boolean = false,
        reduceMotion: Boolean = true,
        issues: Set<ReadinessIssue> = emptySet(),
        block: SkikoComposeUiTest.() -> Unit,
    ) = runSkikoComposeUiTest(size = Size(720f, height), density = Density(2f, fontScale)) {
        alarms.nextOf = ::planned
        setContent {
            val ports = remember {
                PreviewPorts(
                    engine = PreviewEngine.withIssues(issues, clock), alarms = alarms, settings = PreviewSettings(onboarded),
                    localeFormat = PreviewLocaleFormat(h24 = h24),
                    connectivity = object : ConnectivityPort { override val online = MutableStateFlow(online) },
                )
            }
            val direction = if (rtl) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides direction) {
                ProvideResumedLifecycle {
                    // Reduced motion keeps the sky change and ripples to a few frames (a tall editor is slow to draw per frame).
                    LarmuApp(ports, ThemeMode.FOLLOW_SKY, reduceMotion = reduceMotion, navigator = nav, clock = clock, zone = { TimeZone.of("UTC") }, fontFamily = TestPretendard)
                }
            }
        }
        waitForIdle()
        block()
    }

    private fun SkikoComposeUiTest.has(text: String) = onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.dial() = onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
    /** Lower parts of the editor scroll into view before a tap. */
    private fun SkikoComposeUiTest.tap(text: String) = onNodeWithText(text).performScrollTo().performClick()
    private fun SkikoComposeUiTest.tapNamed(name: String) = onNodeWithContentDescription(name).performScrollTo().performClick()
    private fun SkikoComposeUiTest.dialValue() = dial().fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)

    @Test fun theFirstSaveOfANewAlarmShowsTheResult() = withLocale("ko") {
        val alarms = PreviewAlarms(emptyList())
        val nav = Navigator.start().apply { push(Route.Edit()) }
        editor(alarms, nav, onboarded = false) {
            assertTrue(has("새 알람") && has("평일"), "design defaults: 07:00 on weekdays")
            assertEquals("오전 7시", dialValue())
            onNodeWithText("저장").performClick()
            waitForIdle()
            val saved = alarms.saved.single()
            assertEquals("알람", saved.title, "no name: the default")
            assertEquals(LocalTime(7, 0), saved.rule.localTime)
            assertEquals(WEEKDAYS, saved.rule.weekdays)
            assertEquals("UTC", saved.rule.zoneId)
            assertEquals(LocalDate(2026, 10, 23), saved.rule.startDate)
            assertEquals(RingStyle.SOUND_AND_VIBRATION, saved.style)
            assertEquals(5, saved.snoozeMinutes)
            assertEquals(listOf(Route.Today, Route.Result(alarms.state.value!!.single().id, first = true)), nav.backStack.map { it.route })
            assertTrue(has("저장했어요. 울림 준비를 확인할까요?") || has("울림 준비 확인"), "the first save offers readiness")
        }
    }

    @Test fun aLaterSaveReturnsToTodayWithUndo() = withLocale("ko") {
        val alarms = PreviewAlarms(listOf(wake))
        val nav = Navigator.start().apply { push(Route.Edit("a-1")) }
        editor(alarms, nav) {
            assertTrue(has("알람 편집"))
            tapNamed("분 늘리기")
            waitForIdle()
            assertEquals("오전 7시 01분", dialValue())
            onNodeWithText("저장").performClick()
            waitForIdle()
            assertEquals(listOf(Route.Today), nav.backStack.map { it.route })
            assertTrue(has("내일 07:01 예약됨"))
            onNodeWithText("실행 취소").performClick()
            waitForIdle()
            assertEquals(LocalTime(7, 0), alarms.saved.last().rule.localTime, "undo saves the fields as they were")
            assertTrue(has("저장을 되돌렸어요. 동의는 바뀌지 않았어요."))
        }
        val fresh = PreviewAlarms(listOf(wake))
        val nav2 = Navigator.start().apply { push(Route.Edit()) }
        editor(fresh, nav2) {
            onNodeWithText("저장").performClick()
            waitForIdle()
            assertEquals(2, fresh.state.value!!.size)
            onNodeWithText("실행 취소").performClick()
            waitForIdle()
            assertEquals(listOf("a-1"), fresh.state.value!!.map { it.id }, "undoing a new alarm deletes it again")
        }
    }

    @Test fun closingAChangedDraftAsksFirst() = withLocale("ko") {
        val alarms = PreviewAlarms(emptyList())
        val nav = Navigator.start().apply { push(Route.Edit()) }
        editor(alarms, nav) {
            tap("주말")
            waitForIdle()
            onNodeWithContentDescription("닫기").performClick()
            waitForIdle()
            assertTrue(has("변경 사항을 버릴까요?") && has("저장하지 않은 변경은 사라져요."))
            onNodeWithText("계속 편집").performClick()
            waitForIdle()
            assertEquals(Route.Edit(), nav.top.route)
            onNodeWithContentDescription("닫기").performClick()
            waitForIdle()
            onNodeWithText("버리기").performClick()
            waitForIdle()
            assertEquals(listOf(Route.Today), nav.backStack.map { it.route })
            assertTrue(alarms.saved.isEmpty())
        }
    }

    @Test fun theDialTurnsByKeysSliderStepsAndDrag() = withLocale("ko") {
        val nav = Navigator.start().apply { push(Route.Edit()) }
        editor(PreviewAlarms(emptyList()), nav) {
            val range = dial().fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
            assertEquals(420f, range.current)
            assertEquals(0f..1435f, range.range)
            dial().performSemanticsAction(SemanticsActions.SetProgress) { it(457f) }
            waitForIdle()
            assertEquals("오전 7시 35분", dialValue(), "TalkBack steps snap to 5 minutes")
            dial().requestFocus()
            dial().performKeyInput { pressKey(Key.DirectionRight) }
            waitForIdle()
            assertEquals("오전 7시 40분", dialValue())
            dial().performKeyInput { pressKey(Key.PageDown) }
            waitForIdle()
            assertEquals("오전 6시 40분", dialValue())
            // Dragging on the 12-hour face: a touch at 3 o'clock is 3 in the same half (오전), the hand follows the finger to
            // 6 o'clock; held still before letting go, it stays where it was let go.
            dial().performTouchInput {
                down(Offset(width - 2f, height / 2f))
                moveTo(Offset(width / 2f, height - 2f))
                advanceEventTime(200)
                up()
            }
            waitForIdle()
            assertEquals("오전 6시", dialValue())
        }
    }

    /** 2026-12-02: one turn is 12 hours; past 12 the time goes on into the other half, both ways, like a clock's hand. */
    @Test fun aTurnPastTwelveChangesTheHalf() = withLocale("ko") {
        val nav = Navigator.start().apply { push(Route.Edit()) }
        editor(PreviewAlarms(emptyList()), nav) {
            dial().performTouchInput {
                down(Offset(2f, height / 2f)) // 9 o'clock in 오전 (07:00 now)
                moveTo(Offset(width / 2f, 2f)) // up to 12: noon
                moveTo(Offset(width - 2f, height / 2f)) // on to 3: 15:00
                advanceEventTime(200)
                up()
            }
            waitForIdle()
            assertEquals("오후 3시", dialValue(), "clockwise past 12: 오전 → 오후")
            dial().performTouchInput {
                down(Offset(width - 2f, height / 2f)) // 3 in 오후
                moveTo(Offset(width / 2f, 2f)) // back to 12
                moveTo(Offset(2f, height / 2f)) // on to 9: 09:00
                advanceEventTime(200)
                up()
            }
            waitForIdle()
            assertEquals("오전 9시", dialValue(), "counter-clockwise past 12: 오후 → 오전")
            // A touch keeps the half it is in.
            dial().performTouchInput {
                down(Offset(width / 2f, height - 2f)) // 6 o'clock
                advanceEventTime(200)
                up()
            }
            waitForIdle()
            assertEquals("오전 6시", dialValue())
        }
    }

    /** The half under the face (for 24-hour clocks too) and TalkBack's actions: an hour later or earlier, the other half. */
    @Test fun theHalfToggleAndTheDialsActions() = withLocale("ko") {
        val nav = Navigator.start().apply { push(Route.Edit()) }
        editor(PreviewAlarms(emptyList()), nav) {
            onAllNodes(hasText("오후") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))[0].performClick()
            waitForIdle()
            assertEquals("오후 7시", dialValue())
            val actions = dial().fetchSemanticsNode().config[SemanticsActions.CustomActions]
            assertEquals(listOf("1시간 늦게", "1시간 일찍", "오전/오후 바꾸기"), actions.map { it.label })
            actions[0].action()
            waitForIdle()
            assertEquals("오후 8시", dialValue())
            actions[2].action()
            waitForIdle()
            assertEquals("오전 8시", dialValue())
            dial().fetchSemanticsNode().config[SemanticsActions.CustomActions][1].action()
            waitForIdle()
            assertEquals("오전 7시", dialValue())
            assertTrue(onAllNodes(hasText("오전") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).fetchSemanticsNodes()
                .single().config[SemanticsProperties.Selected], "the toggle follows the face")
        }
    }

    /** A quick flick keeps turning (design `motion.decay`, at most 4 hours) and settles on 5 minutes; not with reduced motion. */
    @Test fun aFlickKeepsTheDialTurning() = withLocale("ko") {
        for (reduce in listOf(false, true)) {
            val nav = Navigator.start().apply { push(Route.Edit()) }
            editor(PreviewAlarms(emptyList()), nav, reduceMotion = reduce) {
                dial().performTouchInput {
                    down(Offset(width - 2f, height / 2f)) // 03:00
                    moveTo(Offset(width / 2f, height - 2f)) // 06:00 within one frame: fast
                    up()
                }
                waitForIdle()
                assertEquals(if (reduce) "오전 6시" else "오전 10시", dialValue(), "reduce=$reduce")
            }
        }
    }

    @Test fun typingTheTimeAndTheAmPmSwitch() = withLocale("en") {
        val nav = Navigator.start().apply { push(Route.Edit()) }
        editor(PreviewAlarms(emptyList()), nav, h24 = false) {
            onNodeWithContentDescription("Type the time").performClick()
            waitForIdle()
            onNode(hasSetTextAction() and hasContentDescription("Hour (1–12)")).performTextReplacement("9")
            onNode(hasSetTextAction() and hasContentDescription("Minute (0–59)")).performTextReplacement("45")
            waitForIdle()
            onAllNodes(hasText("PM") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))[0].performClick()
            waitForIdle()
            onNodeWithContentDescription("Pick on the dial").performClick()
            waitForIdle()
            assertEquals("9:45 PM", dialValue())
            onNodeWithContentDescription("Increase Hour").performClick()
            onNodeWithContentDescription("Increase Hour").performClick()
            onNodeWithContentDescription("Increase Hour").performClick()
            waitForIdle()
            assertEquals("12:45 PM", dialValue(), "the hour wraps within its half of the day")
        }
    }

    @Test fun daysNameZoneAndTheNextRings() = withLocale("ko") {
        val alarms = PreviewAlarms(emptyList())
        val nav = Navigator.start().apply { push(Route.Edit()) }
        editor(alarms, nav) {
            tapNamed("토요일")
            tapNamed("월요일")
            waitForIdle()
            assertTrue(has("화, 수, 목, 금, 토"), "from the region's first day (Sunday here)")
            tap("한 번")
            onNode(hasSetTextAction() and hasContentDescription("이름")).performScrollTo().performTextReplacement("x".repeat(50))
            waitForIdle()
            tap("시간대")
            waitForIdle()
            onNode(hasSetTextAction() and hasContentDescription("도시나 시간대 검색")).performTextReplacement("los ang")
            waitForIdle()
            onNodeWithText("Los Angeles").performClick()
            waitForIdle()
            assertTrue(has("Los Angeles") && has("UTC−7"), "city and UTC as two pieces")
            assertTrue(has("Los Angeles 07:00 기준") && has("위 시각은 UTC 기준"))
            assertTrue(has("Los Angeles 서머타임이 11월 1일 (일)에 끝나요."), "the DST note within two weeks")
            assertTrue(has("내일 14:00"), "07:00 in LA is 14:00 here")
            tap("진동")
            tap("10분")
            onNodeWithText("저장").performClick()
            waitForIdle()
            val saved = alarms.saved.single()
            assertEquals(WeekdaySet.NONE, saved.rule.weekdays)
            assertEquals("x".repeat(40), saved.title, "40 characters at most")
            assertEquals("America/Los_Angeles", saved.rule.zoneId)
            assertEquals(LocalDate(2026, 10, 24), saved.rule.startDate, "07:00 in LA is still ahead: 24 Oct there")
            assertEquals(RingStyle.VIBRATION, saved.style)
            assertEquals(10, saved.snoozeMinutes)
        }
    }

    /** 소리만 (2026-10-24): three choices in the design's order; the middle one saves sound without vibration and reopens selected. */
    @Test fun soundOnlyIsTheMiddleChoiceAndReopensSelected() = withLocale("ko") {
        val alarms = PreviewAlarms(listOf(wake))
        editor(alarms, Navigator.start().apply { push(Route.Edit("a-1")) }) {
            onNodeWithText("소리+진동").performScrollTo().assertIsSelected()
            assertTrue(has("소리") && has("진동"))
            tap("소리")
            waitForIdle()
            onNodeWithText("소리").assertIsSelected()
            onNodeWithText("저장").performClick()
            waitForIdle()
            assertEquals(RingStyle.SOUND_ONLY, alarms.saved.single().style)
        }
        editor(alarms, Navigator.start().apply { push(Route.Edit("a-1")) }) {
            onNodeWithText("소리").performScrollTo().assertIsSelected()
            onNodeWithText("소리+진동").assertIsNotSelected()
            onNodeWithText("진동").assertIsNotSelected()
        }
    }

    /** Review M1: sound only at alarm volume 0 says it is not heard and vibrates instead; the other choices say nothing. */
    @Test fun soundOnlyAtAlarmVolumeZeroSaysItVibratesInstead() = withLocale("ko") {
        val note = "알람 음량이 0이라 진동으로 알려요."
        editor(PreviewAlarms(listOf(wake)), Navigator.start().apply { push(Route.Edit("a-1")) }, issues = setOf(ReadinessIssue.ALARM_VOLUME)) {
            assertFalse(has(note), "sound with vibration is heard as vibration anyway")
            tap("소리")
            waitForIdle()
            assertTrue(has(note))
            tap("진동")
            waitForIdle()
            assertFalse(has(note))
        }
        editor(PreviewAlarms(listOf(wake)), Navigator.start().apply { push(Route.Edit("a-1")) }) {
            tap("소리")
            waitForIdle()
            assertFalse(has(note), "volume is up: no note")
        }
    }

    /** A1 review: a personal alarm saves on this device; offline never blocks it (FR-015, no requireOnline). */
    @Test fun offlineALocalAlarmStillSaves() = withLocale("ko") {
        val alarms = PreviewAlarms(listOf(wake))
        val nav = Navigator.start().apply { push(Route.Edit()) }
        editor(alarms, nav, online = false) {
            onNodeWithText("저장").performClick()
            waitForIdle()
            assertEquals(1, alarms.saved.size)
            assertFalse(has("연결 후 다시 시도하세요."), "no online guard on the local path")
            assertEquals(listOf(Route.Today), nav.backStack.map { it.route })
        }
    }

    @Test fun deletingAnAlarmAsksAndReturnsToToday() = withLocale("ko") {
        val alarms = PreviewAlarms(listOf(wake))
        val nav = Navigator.start().apply { push(Route.Edit("a-1")) }
        editor(alarms, nav) {
            tap("알람 삭제")
            waitForIdle()
            assertTrue(has("‘출근 준비’을 삭제할까요?") && has("앞으로 울릴 알람을 취소해요. 기록은 남아요."))
            onNodeWithText("삭제").performClick()
            waitForIdle()
            assertTrue(alarms.state.value!!.isEmpty())
            assertEquals(listOf(Route.Today), nav.backStack.map { it.route })
            assertTrue(has("삭제했어요"))
        }
    }

    /** A2 review M1 on save: a reservation the OS refused goes to the result screen, never “예약했어요 · …”. */
    @Test fun aRefusedSaveShowsTheResultInsteadOfScheduled() = withLocale("ko") {
        val alarms = PreviewAlarms(listOf(wake))
        val nav = Navigator.start().apply { push(Route.Edit("a-1")) }
        editor(alarms, nav) {
            alarms.nextOf = { NextRing(Instant.parse("2026-10-24T07:00:00Z"), failed = true) }
            onNodeWithText("저장").performClick()
            waitForIdle()
            assertEquals(Route.Result("a-1", updated = true), nav.top.route)
            assertFalse(has("내일 07:00 예약됨"))
            assertTrue(has("예약에 실패했어요. 울림 준비를 확인하세요."))
        }
    }

    @Test fun nothingIsCutAndEveryControlIsNamedAtFontScale2() {
        for (lang in listOf("ko", "en")) withLocale(lang) {
            for (keyboard in listOf(false, true)) {
                val nav = Navigator.start().apply { push(Route.Edit("a-1")) }
                editor(PreviewAlarms(listOf(wake.copy(zoneId = "America/Los_Angeles"))), nav, h24 = false, fontScale = 2f, height = 12000f) {
                    if (keyboard) onNodeWithContentDescription(if (lang == "ko") "숫자로 직접 입력" else "Type the time").performClick()
                    waitForIdle()
                    val min = with(density) { 48.dp.toPx() } - 0.5f
                    onAllNodes(hasClickAction()).fetchSemanticsNodes().forEach {
                        assertTrue(it.accessibleName.isNotBlank(), "$lang kb=$keyboard unnamed control ${it.config}")
                        assertTrue(it.size.width >= min && it.size.height >= min, "$lang kb=$keyboard ${it.accessibleName} ${it.size}")
                    }
                    onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes().forEach { n ->
                        val clipped = n.boundsInRoot
                        assertTrue(clipped.width >= n.size.width - 1f && clipped.height >= n.size.height - 1f, "$lang kb=$keyboard cut: ${n.accessibleName} ${n.size} → ${clipped.size}")
                    }
                }
            }
        }
    }

    /** RTL pseudo-locale: hour:minute keeps its order, the ✕ sits at the start (right). */
    @Test fun rightToLeftKeepsHourBeforeMinute() = withLocale("en") {
        val nav = Navigator.start().apply { push(Route.Edit()) }
        editor(PreviewAlarms(emptyList()), nav, rtl = true) {
            val hour = onNode(hasSetTextAction() and hasContentDescription("Hour (0–23)")).fetchSemanticsNode().boundsInRoot
            val minute = onNode(hasSetTextAction() and hasContentDescription("Minute (0–59)")).fetchSemanticsNode().boundsInRoot
            // Reading order hour → minute (a narrow screen may put them on two lines): never minute first.
            assertTrue(hour.top < minute.top - 1f || (kotlin.math.abs(hour.top - minute.top) < 1f && hour.left < minute.left), "hour before minute in RTL too: $hour $minute")
            assertTrue(onNodeWithContentDescription("Close").fetchSemanticsNode().boundsInRoot.left > 360f, "✕ at the start (right) in RTL")
        }
    }
}
