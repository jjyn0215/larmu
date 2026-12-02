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
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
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
import app.larmu.ui.components.WHEEL_ROW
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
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
        width: Float = 720f,
        zone: () -> TimeZone = { TimeZone.of("UTC") },
        timeChanges: Flow<Unit> = emptyFlow(),
        block: SkikoComposeUiTest.() -> Unit,
    ) = runSkikoComposeUiTest(size = Size(width, height), density = Density(2f, fontScale)) {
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
                    LarmuApp(ports, ThemeMode.FOLLOW_SKY, reduceMotion = reduceMotion, navigator = nav, clock = clock, zone = zone, timeChanges = timeChanges, fontFamily = TestPretendard)
                }
            }
        }
        waitForIdle()
        block()
    }

    private fun SkikoComposeUiTest.has(text: String) = onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    /** A time wheel by its TalkBack name (시 · 분 · 오전/오후, Hour · Minute · AM/PM). */
    private fun SkikoComposeUiTest.wheel(label: String) = onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo) and hasContentDescription(label))
    private fun SkikoComposeUiTest.wheelValue(label: String) = wheel(label).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
    /** The row a wheel shows in its middle (its test tag), to hold against its value. */
    private fun SkikoComposeUiTest.shown(label: String): String? =
        onAllNodes(SemanticsMatcher("shown $label") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("$WHEEL_ROW$label=") == true }, useUnmergedTree = true)
            .fetchSemanticsNodes().singleOrNull()?.config?.getOrNull(SemanticsProperties.TestTag)?.substringAfter("=")
    private fun SkikoComposeUiTest.minuteValue() = wheelValue("분")!!.removeSuffix("분").toInt()
    /** TalkBack's adjust: the wheel steps to [index]. */
    private fun SkikoComposeUiTest.setWheel(label: String, index: Int) {
        wheel(label).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(index.toFloat()) }
        waitForIdle()
    }
    /** Lower parts of the editor scroll into view before a tap. */
    private fun SkikoComposeUiTest.tap(text: String) = onNodeWithText(text).performScrollTo().performClick()
    private fun SkikoComposeUiTest.tapNamed(name: String) = onNodeWithContentDescription(name).performScrollTo().performClick()

    @Test fun theFirstSaveOfANewAlarmShowsTheResult() = withLocale("ko") {
        val alarms = PreviewAlarms(emptyList())
        val nav = Navigator.start().apply { push(Route.Edit()) }
        editor(alarms, nav, onboarded = false) {
            assertTrue(has("새 알람"), "a new alarm")
            assertEquals(listOf("22시", "0분"), listOf(wheelValue("시"), wheelValue("분")), "2026-12-02: it starts at now (22:00), not 07:00")
            onNodeWithText("저장").performClick()
            waitForIdle()
            val saved = alarms.saved.single()
            assertEquals("알람", saved.title, "no name: the default")
            assertEquals(LocalTime(22, 0), saved.rule.localTime)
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
            setWheel("분", 1)
            assertEquals(listOf("7시", "1분"), listOf(wheelValue("시"), wheelValue("분")))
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

    /**
     * 2026-12-02 user decision: the time is turned on wheels — swipe, flick, a tap on a row, ↑/↓, a mouse wheel, TalkBack's
     * adjust; nothing typed, no − / +. Every minute; the minute goes round on its own.
     */
    @Test fun theWheelsFollowASwipeATapKeysAndTalkBack() = withLocale("ko") {
        val nav = Navigator.start().apply { push(Route.Edit("a-1")) }
        editor(PreviewAlarms(listOf(wake)), nav) {
            assertTrue(onAllNodes(hasContentDescription("숫자로 직접 입력") or hasContentDescription("분 늘리기")).fetchSemanticsNodes().isEmpty(), "no typing, no − / +")
            val range = wheel("분").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
            assertEquals(0f..59f, range.range)
            val row = wheel("분").fetchSemanticsNode().size.height / 5f
            wheel("분").performTouchInput {
                down(center)
                moveBy(Offset(0f, -row * 2.3f))
                advanceEventTime(300)
                up()
            }
            waitForIdle()
            assertEquals("2분", wheelValue("분"), "two rows up: the next two minutes")
            wheel("분").performTouchInput { click(Offset(width / 2f, height / 2f + row)) }
            waitForIdle()
            assertEquals("3분", wheelValue("분"), "a tap on the row below brings it to the middle")
            wheel("분").performTouchInput { down(Offset(width / 2f, height / 2f + row)); moveBy(Offset(row * 1.5f, 0f)); up() }
            waitForIdle()
            assertEquals("3분", wheelValue("분"), "a sideways swipe is no tap")
            wheel("분").requestFocus()
            wheel("분").performKeyInput { pressKey(Key.DirectionDown) }
            waitForIdle()
            assertEquals("4분", wheelValue("분"))
            wheel("분").performKeyInput { pressKey(Key.DirectionUp); pressKey(Key.DirectionUp); pressKey(Key.DirectionUp); pressKey(Key.DirectionUp); pressKey(Key.DirectionUp) }
            waitForIdle()
            assertEquals("59분", wheelValue("분"), "round past 00")
            assertEquals("7시", wheelValue("시"), "the hour stays")
            setWheel("시", 8)
            assertEquals("8시", wheelValue("시"))
        }
    }

    /** A quick flick keeps the wheel turning and it settles on a row; not with reduced motion. */
    @Test fun aFlickKeepsTheWheelTurning() = withLocale("ko") {
        for (reduce in listOf(false, true)) {
            val nav = Navigator.start().apply { push(Route.Edit("a-1")) }
            editor(PreviewAlarms(listOf(wake)), nav, reduceMotion = reduce) {
                val row = wheel("분").fetchSemanticsNode().size.height / 5f
                wheel("분").performTouchInput {
                    down(center)
                    moveBy(Offset(0f, -row * 1.2f), delayMillis = 8)
                    moveBy(Offset(0f, -row * 1.2f), delayMillis = 8)
                    up()
                }
                waitForIdle()
                val minute = wheelValue("분")!!.removeSuffix("분").toInt()
                if (reduce) assertEquals(2, minute, "reduced motion: where it was let go") else assertTrue(minute > 4, "flicked on to $minute")
            }
        }
    }

    /** 12-hour clocks: 오전/오후 is a wheel where the language writes it; an hour past 11 crosses into the other half. */
    @Test fun twelveHourWheelsAndTheHalf() {
        withLocale("en") {
            val nav = Navigator.start().apply { push(Route.Edit()) }
            editor(PreviewAlarms(emptyList()), nav, h24 = false) {
                assertEquals(listOf("10", "0 min", "PM"), listOf(wheelValue("Hour"), wheelValue("Minute"), wheelValue("AM/PM")), "now: 10:00 PM")
                val order = listOf("Hour", "Minute", "AM/PM").map { wheel(it).fetchSemanticsNode().boundsInRoot.left }
                assertEquals(order.sorted(), order, "en: hour, minute, then AM/PM")
                setWheel("Hour", 11)
                assertEquals(listOf("11", "PM"), listOf(wheelValue("Hour"), wheelValue("AM/PM")))
                wheel("Hour").requestFocus()
                wheel("Hour").performKeyInput { pressKey(Key.DirectionDown) }
                waitForIdle()
                assertEquals(listOf("12", "AM"), listOf(wheelValue("Hour"), wheelValue("AM/PM")), "11 PM → 12 AM, as a clock goes")
                setWheel("AM/PM", 1)
                assertEquals(listOf("12", "PM"), listOf(wheelValue("Hour"), wheelValue("AM/PM")))
                wheel("Hour").performKeyInput { pressKey(Key.DirectionUp) }
                waitForIdle()
                assertEquals(listOf("11", "AM"), listOf(wheelValue("Hour"), wheelValue("AM/PM")), "back past 12: 12 PM → 11 AM")
                wheel("Hour").performKeyInput { pressKey(Key.DirectionDown) }
                setWheel("AM/PM", 0)
                assertEquals(listOf("12", "AM"), listOf(wheelValue("Hour"), wheelValue("AM/PM")))
                wheel("Hour").performKeyInput { pressKey(Key.DirectionUp) }
                waitForIdle()
                assertEquals(listOf("11", "PM"), listOf(wheelValue("Hour"), wheelValue("AM/PM")), "12 AM → 11 PM, the day before's")
            }
        }
        withLocale("ko") {
            val nav = Navigator.start().apply { push(Route.Edit()) }
            editor(PreviewAlarms(emptyList()), nav, h24 = false) {
                assertEquals(listOf("오후", "10시"), listOf(wheelValue("오전/오후"), wheelValue("시")))
                assertTrue(wheel("오전/오후").fetchSemanticsNode().boundsInRoot.left < wheel("시").fetchSemanticsNode().boundsInRoot.left, "ko: 오전/오후 first")
            }
        }
    }

    /** Review: a wheel takes its drag (the editor does not scroll), the face shows only and a drag on it scrolls the editor. */
    @Test fun aWheelTurnsWithoutScrollingTheEditorAndTheFaceScrollsIt() = withLocale("ko") {
        editor(PreviewAlarms(listOf(wake)), Navigator.start().apply { push(Route.Edit("a-1")) }, height = 1400f) {
            fun top() = onNodeWithText("반복").fetchSemanticsNode().boundsInRoot.top
            val before = top()
            val row = wheel("분").fetchSemanticsNode().size.height / 5f
            wheel("분").performTouchInput { down(center); moveBy(Offset(0f, -row * 2.3f)); advanceEventTime(300); up() }
            waitForIdle()
            assertEquals("2분", wheelValue("분"))
            assertEquals(before, top(), "the wheel took the drag: the editor did not scroll")
            val under = onNodeWithText("후 울려요", substring = true).fetchSemanticsNode().boundsInRoot
            onRoot().performTouchInput { down(Offset(width / 2f, under.top - 150f)); moveBy(Offset(0f, -300f)); advanceEventTime(300); up() }
            waitForIdle()
            assertTrue(top() < before - 100f, "a drag on the face scrolls the editor: ${top()} vs $before")
            assertEquals("2분", wheelValue("분"), "and changes nothing")
        }
    }

    /** Review: a flick cut short by a tap or a new drag leaves the row in the middle and the value the same, and counts on from it. */
    @Test fun aFlingCutShortKeepsWhatIsShownAndTheValueTogether() = withLocale("ko") {
        for (cut in listOf("tap", "drag")) {
            editor(PreviewAlarms(listOf(wake)), Navigator.start().apply { push(Route.Edit("a-1")) }, reduceMotion = false) {
                val row = wheel("분").fetchSemanticsNode().size.height / 5f
                mainClock.autoAdvance = false
                wheel("분").performTouchInput {
                    down(center)
                    moveBy(Offset(0f, -row * 1.2f), delayMillis = 8)
                    moveBy(Offset(0f, -row * 1.2f), delayMillis = 8)
                    up()
                }
                mainClock.advanceTimeBy(64) // still turning
                if (cut == "tap") wheel("분").performTouchInput { click(center) }
                else wheel("분").performTouchInput { down(center); moveBy(Offset(0f, -row * 1.3f)); advanceEventTime(300); up() }
                mainClock.autoAdvance = true
                waitForIdle()
                val value = minuteValue()
                assertEquals(value, shown("분")?.toInt(), "$cut: the middle row is the value")
                wheel("분").performTouchInput { down(center); moveBy(Offset(0f, -row * 2.3f)); advanceEventTime(300); up() }
                waitForIdle()
                assertEquals((value + 2) % 60, minuteValue(), "$cut: two rows on are two minutes on")
                assertEquals(minuteValue(), shown("분")?.toInt())
            }
        }
    }

    /** Review: on a 320dp screen the seven days do not fit 48dp each in one row: four and three, none smaller, none overlapping. */
    @Test fun theDaysKeep48dpTargetsOnA320dpScreen() = withLocale("ko") {
        editor(PreviewAlarms(listOf(wake)), Navigator.start().apply { push(Route.Edit("a-1")) }, width = 640f, height = 3600f) {
            val min = with(density) { 48.dp.toPx() } - 0.5f
            val days = listOf("일요일", "월요일", "화요일", "수요일", "목요일", "금요일", "토요일").map { onNodeWithContentDescription(it).fetchSemanticsNode().boundsInRoot }
            days.forEach { assertTrue(it.width >= min && it.height >= min && it.left >= 0f && it.right <= 640f, "a day target $it") }
            for (i in days.indices) for (j in i + 1 until days.size) {
                val o = days[i].intersect(days[j])
                assertTrue(o.width <= 0.5f || o.height <= 0.5f, "days $i and $j overlap: ${days[i]} ${days[j]}")
            }
        }
        editor(PreviewAlarms(listOf(wake)), Navigator.start().apply { push(Route.Edit("a-1")) }, height = 3600f) {
            val tops = listOf("일요일", "토요일").map { onNodeWithContentDescription(it).fetchSemanticsNode().boundsInRoot.top }
            assertEquals(tops[0], tops[1], "360dp: one row")
        }
    }

    /** 반복 in two rows apart (2026-12-02): the quick picks as words, the days as round toggles; each follows the other. */
    @Test fun theRepeatPicksAndTheDaysAreTwoGroups() = withLocale("ko") {
        val nav = Navigator.start().apply { push(Route.Edit("a-1")) }
        editor(PreviewAlarms(listOf(wake)), nav) {
            assertTrue(onAllNodes(hasContentDescription("빠른 선택")).fetchSemanticsNodes().isNotEmpty() && onAllNodes(hasContentDescription("반복 요일")).fetchSemanticsNodes().isNotEmpty(),
                "TalkBack reads two named groups")
            onNodeWithText("매일").performScrollTo().assertIsSelected()
            assertFalse(has("일, 월, 화, 수, 목, 금, 토") || has("매일 울려요"), "no line repeating the choice")
            tap("평일")
            waitForIdle()
            onNodeWithText("평일").assertIsSelected()
            onNodeWithContentDescription("월요일").assertIsOn()
            onNodeWithContentDescription("토요일").assertIsOff()
            tapNamed("토요일")
            waitForIdle()
            for (pick in listOf("한 번", "매일", "평일", "주말")) onNodeWithText(pick).assertIsNotSelected()
            tapNamed("토요일")
            waitForIdle()
            onNodeWithText("평일").assertIsSelected()
            val quick = onNodeWithText("평일").fetchSemanticsNode().boundsInRoot
            val days = onNodeWithContentDescription("월요일").fetchSemanticsNode().boundsInRoot
            assertTrue(days.top - quick.bottom >= with(density) { 20.dp.toPx() }, "the rows stand apart: ${days.top - quick.bottom}")
        }
    }

    @Test fun daysNameZoneAndTheNextRings() = withLocale("ko") {
        val alarms = PreviewAlarms(emptyList())
        val nav = Navigator.start().apply { push(Route.Edit()) }
        editor(alarms, nav) {
            setWheel("시", 7)
            tapNamed("토요일")
            tapNamed("월요일")
            waitForIdle()
            onNodeWithContentDescription("월요일").assertIsOff()
            onNodeWithContentDescription("토요일").assertIsOn()
            assertFalse(has("다음 울림"), "the next rings are what the time and days say: not listed")
            tap("한 번")
            onNode(hasSetTextAction() and hasContentDescription("이름")).performScrollTo().performTextReplacement("x".repeat(50))
            waitForIdle()
            tap("시간대")
            waitForIdle()
            onNode(hasSetTextAction() and hasContentDescription("도시, 나라, UTC 검색")).performTextReplacement("los ang")
            waitForIdle()
            onNodeWithText("Los Angeles").performClick()
            waitForIdle()
            assertTrue(has("Los Angeles") && has("UTC−7"), "city and UTC as two pieces")
            assertTrue(has("UTC 14:00"), "another zone: the zone row says the time here (07:00 in LA is 14:00 UTC)")
            assertFalse(has("Los Angeles 07:00 기준") || has("위 시각은 UTC 기준"), "nothing beside 다음 울림")
            assertTrue(has("다음 울림") && has("Los Angeles 서머타임이 11월 1일 (일)에 끝나요."), "the DST note within two weeks")
            assertTrue(has("내일 07:00"), "the rows in the alarm's zone, as picked")
            tap("진동")
            tap("10분")
            onNodeWithText("저장").performClick()
            waitForIdle()
            val saved = alarms.saved.single()
            assertEquals(WeekdaySet.NONE, saved.rule.weekdays)
            assertEquals("x".repeat(40), saved.title, "40 characters at most")
            assertEquals("America/Los_Angeles", saved.rule.zoneId)
            assertEquals(LocalTime(7, 0), saved.rule.localTime)
            assertEquals(LocalDate(2026, 10, 24), saved.rule.startDate, "07:00 in LA is still ahead: 24 Oct there")
            assertEquals(RingStyle.VIBRATION, saved.style)
            assertEquals(10, saved.snoozeMinutes)
        }
    }

    /**
     * DI-06 (S24+ F10-06): the device's zone changes while the app is open — a new alarm starts in the zone it is in now (it was
     * the old one until a new process), and the zone sheet's 이 기기 is that zone.
     */
    @Test fun afterAZoneChangeANewAlarmStartsThereAndTheSheetsThisDeviceIsIt() = withLocale("ko") {
        var here = TimeZone.of("UTC")
        val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val nav = Navigator.start()
        val alarms = PreviewAlarms(emptyList())
        editor(alarms, nav, zone = { here }, timeChanges = changes) {
            here = TimeZone.of("Asia/Seoul")
            assertTrue(changes.tryEmit(Unit))
            waitForIdle()
            runOnIdle { nav.push(Route.Edit()) }
            waitForIdle()
            tap("시간대")
            waitForIdle()
            assertTrue(has("이 기기") && has("Seoul"), "이 기기 is the zone the device is in now")
            onNodeWithContentDescription("시트 닫기").performClick() // closed without picking one
            waitForIdle()
            onNodeWithText("저장").performClick()
            waitForIdle()
            assertEquals("Asia/Seoul", alarms.saved.single().rule.zoneId, "a new alarm starts in the zone the device is in now")
        }
    }

    /** The whole list (2026-12-02): this device's zone first, then every zone; search by city, country or offset. */
    @Test fun theZoneSheetListsEveryZoneAndSearchesCityCountryAndOffset() = withLocale("ko") {
        val nav = Navigator.start().apply { push(Route.Edit("a-1")) }
        editor(PreviewAlarms(listOf(wake, wake.copy(id = "a-2", zoneId = "Asia/Kolkata"))), nav) {
            tap("시간대")
            waitForIdle()
            assertTrue(has("이 기기") && has("최근 사용") && has("전체") && has("Kolkata"), "this device's, the ones my alarms use, then all")
            val search = onNode(hasSetTextAction() and hasContentDescription("도시, 나라, UTC 검색"))
            search.performTextReplacement("UTC+9")
            waitForIdle()
            assertTrue(has("Seoul") && has("Tokyo") && !has("Kolkata"), "by offset")
            search.performTextReplacement("+5:30")
            waitForIdle()
            assertTrue(has("Kolkata") && !has("Seoul"))
            search.performTextReplacement("대한민국")
            waitForIdle()
            assertTrue(has("Seoul"), "by country")
            search.performTextReplacement("reykjav")
            waitForIdle()
            assertTrue(has("Reykjavik") && has("아이슬란드"), "by city, with its country")
            search.performTextReplacement("Etc/GMT")
            waitForIdle()
            assertTrue(has("찾는 시간대가 없어요."), "no fixed offsets")
        }
    }

    /** 울릴 기기 only when something is wrong here (2026-12-02): one warning line, nothing said twice. */
    @Test fun theDevicesLineOnlyWhenSomethingIsWrong() = withLocale("ko") {
        editor(PreviewAlarms(listOf(wake)), Navigator.start().apply { push(Route.Edit("a-1")) }) {
            assertFalse(has("울릴 기기") || has("적용됨") || has("이 기기"), "applied: nothing to say")
        }
        editor(PreviewAlarms(emptyList()), Navigator.start().apply { push(Route.Edit()) }) {
            assertFalse(has("울릴 기기") || has("저장하면 바로 이 기기에 예약"), "a new alarm is scheduled on save anyway")
        }
        editor(PreviewAlarms(listOf(wake.copy(next = NextRing(Instant.parse("2026-10-24T07:00:00Z"), failed = true)))), Navigator.start().apply { push(Route.Edit("a-1")) }) {
            assertTrue(has("이 기기에 예약하지 못했어요. 알람 권한을 확인하세요."))
        }
        editor(PreviewAlarms(listOf(wake.copy(receiving = false))), Navigator.start().apply { push(Route.Edit("a-1")) }) {
            assertTrue(has("이 기기는 알람 받기가 꺼져 있어 울리지 않아요."))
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
            run {
                val keyboard = false // name kept for the messages; there is no typing mode since 2026-12-02
                val nav = Navigator.start().apply { push(Route.Edit("a-1")) }
                editor(PreviewAlarms(listOf(wake.copy(zoneId = "America/Los_Angeles"))), nav, h24 = false, fontScale = 2f, height = 12000f) {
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
            val hour = wheel("Hour").fetchSemanticsNode().boundsInRoot
            val minute = wheel("Minute").fetchSemanticsNode().boundsInRoot
            assertTrue(hour.left < minute.left, "hour before minute in RTL too: $hour $minute")
            assertTrue(onNodeWithContentDescription("Close").fetchSemanticsNode().boundsInRoot.left > 360f, "✕ at the start (right) in RTL")
        }
    }
}
