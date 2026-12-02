package app.larmu.ui.ring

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
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.larmu.shared.domain.ActionScope
import app.larmu.ui.TestScreen
import app.larmu.ui.accessibleName
import app.larmu.ui.platform.PreviewLocaleFormat
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.textLayout
import app.larmu.ui.withLocale
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 울림 (design/ring-ux D): the time, the date, one 끄기 and one N분 뒤 다시; nothing about scope; the snoozes left only once
 * one is used; one ring at a time with the next named on top; lock, test, limited, −/+ and 200 %.
 */
@OptIn(ExperimentalTestApi::class)
class RingScreenUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    private val started = Instant.parse("2026-10-24T07:00:00Z")
    private val clock = object : Clock { override fun now() = started + kotlin.time.Duration.parse("60s") }
    private val wake = RingItem("o1", LocalTime(7, 0), "출근 준비", RingItem.Kind.PERSONAL, snoozeMinutes = 5, snoozesUsed = 1,
        snoozeAllowed = true, dismissScope = ActionScope.SELF_DEVICES, snoozeScope = ActionScope.SELF_DEVICES, startedAt = started,
        ringUntil = started + kotlin.time.Duration.parse("10m"), date = LocalDate(2026, 10, 24))
    private val gym = wake.copy(occurrenceId = "o2", time = LocalTime(7, 5), title = "운동")
    private val study = wake.copy(occurrenceId = "o3", title = "스터디 기상", kind = RingItem.Kind.GROUP, groupName = "스터디 모임",
        dismissScope = ActionScope.CONSENTED_GROUP, snoozeScope = ActionScope.CONSENTED_GROUP)
    private val steps = listOf(1, 2, 3, 4, 5, 10, 15, 20, 25, 30)

    private class Taps { val log = mutableListOf<String>() }

    private fun ring(
        rings: List<RingItem>,
        locked: Boolean = false,
        h24: Boolean = true,
        fontScale: Float = 1f,
        height: Float = 1600f,
        snoozeSteps: List<Int>? = null,
        held: RingHold? = null,
        block: SkikoComposeUiTest.(Taps) -> Unit,
    ) = runSkikoComposeUiTest(size = Size(720f, height), density = Density(2f, fontScale)) {
        val taps = Taps()
        setContent {
            TestScreen(reduceMotion = true, ports = remember { PreviewPorts(localeFormat = PreviewLocaleFormat(h24 = h24)) }) {
                RingScreen(rings, locked, onDismiss = { taps.log += "dismiss:${it.occurrenceId}" }, onSnooze = { r, min -> taps.log += "snooze:${r.occurrenceId}:$min" },
                    snoozeSteps = snoozeSteps, held = held, onJustMe = { taps.log += "justMe" }, clock = clock)
            }
        }
        waitForIdle()
        block(taps)
    }

    private fun SkikoComposeUiTest.has(text: String) = onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.named(name: String) = onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(name))).fetchSemanticsNodes()

    /** copy-diet 1: no badge, no meta line, no dot separator anywhere on the screen. */
    private fun SkikoComposeUiTest.noDots() = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes()
        .flatMap { it.config[SemanticsProperties.Text] }.forEach { assertFalse("·" in it.text, "dot in “${it.text}”") }

    /** None of the old scope words or ways out on the first screen. */
    private fun SkikoComposeUiTest.noScope() =
        listOf("내 기기만", "동의한 멤버", "연결되면 전송", "이 기기만 해제", "해제", "스누즈").forEach { assertFalse(has(it), "“$it” on the ringing screen") }

    @Test fun oneRingIsTheTimeTheDateStopAndAgain() = withLocale("ko") {
        ring(listOf(wake)) { taps ->
            assertTrue(has("출근 준비") && has("07:00") && has("10월 24일 토요일"))
            assertTrue(has("2번 남음"), "one snooze used: the count under the pill")
            assertFalse(has("울리는 중") || has("개인") || has("9분 후 자동 종료"), "울리는 중 is the window title, the auto-stop is read on focus")
            val time = named("오전 7시").single()
            assertEquals("9분 후 자동 종료", time.config[SemanticsProperties.StateDescription], "the auto-stop reads on focus, in whole minutes")
            noScope()
            noDots()
            assertTrue(named("더 짧게").isEmpty() && named("더 길게").isEmpty(), "no −/+ without steps")
            onNodeWithContentDescription("5분 뒤 다시, 2번 남음").performScrollTo().performClick()
            onNodeWithContentDescription("끄기").performScrollTo().performClick()
            waitForIdle()
            assertEquals(listOf("snooze:o1:5", "dismiss:o1"), taps.log)
        }
    }

    /** M10 review 2-3: a short window (the desktop's ring window, 1366×768 at 150 %) keeps 끄기 and the pill in view without scrolling. */
    @Test fun aShortWindowKeepsTheButtonsInView() = withLocale("ko") {
        ring(listOf(wake), height = 896f) { // 448 dp
            for (label in listOf("끄기", "5분 뒤 다시, 2번 남음")) {
                val bounds = onNodeWithContentDescription(label).fetchSemanticsNode().boundsInRoot
                assertTrue(bounds.top >= 0f && bounds.bottom <= 896f, "$label at $bounds")
            }
        }
    }

    @Test fun theFirstRingSaysNothingAboutTheCount() = withLocale("ko") {
        ring(listOf(wake.copy(snoozesUsed = 0, snoozeMinutes = 10))) {
            assertTrue(named("10분 뒤 다시").isNotEmpty())
            assertFalse(has("3번 남음"), "all three left: nothing to say")
        }
    }

    @Test fun onTheLockScreenOnlyTheGenericName() = withLocale("ko") {
        ring(listOf(study.copy(title = null), gym.copy(title = null)), locked = true) {
            assertTrue(has("알람") && has("이어서 07:05 알람"))
            assertFalse(has("스터디 기상") || has("스터디 모임") || has("운동"), "nothing about the alarm before unlock")
            noScope()
        }
    }

    @Test fun aGroupAlarmShowsItsGroupAndNoScope() = withLocale("ko") {
        ring(listOf(study)) { taps ->
            assertTrue(has("스터디 기상") && has("스터디 모임"))
            noScope()
            onNodeWithContentDescription("끄기").performClick()
            waitForIdle()
            assertEquals(listOf("dismiss:o3"), taps.log)
        }
    }

    @Test fun severalRingOneAtATimeWithTheNextOnTop() = withLocale("ko") {
        ring(listOf(wake, gym)) { taps ->
            assertTrue(has("이어서 07:05 운동") && has("출근 준비"))
            assertFalse(has("같이 울리는 알람") || has("이 기기에서 2개 해제"), "no list and no dismiss-all")
            assertEquals(1, named("끄기").size, "one stop, for the one on top")
            onNodeWithContentDescription("끄기").performClick()
            waitForIdle()
            assertEquals(listOf("dismiss:o1"), taps.log)
        }
        ring(listOf(wake)) { assertFalse(has("이어서"), "only when another rings") }
    }

    @Test fun spentSnoozesTheTestRingAndLimitedMode() = withLocale("ko") {
        ring(listOf(wake.copy(snoozesUsed = 3, snoozeAllowed = false))) {
            assertTrue(has("더 미룰 수 없어요"))
            assertTrue(onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.accessibleName } == listOf("끄기"), "only 끄기 is left to press")
        }
        ring(listOf(wake.copy(kind = RingItem.Kind.TEST, title = null))) {
            assertTrue(has("시험 알람") && named("끄기").isNotEmpty(), "a test: its name and 끄기")
            assertFalse(has("분 뒤 다시") || has("더 미룰 수 없어요") || has("번 남음"), "a test has no snooze")
        }
        ring(listOf(wake.copy(limited = true))) {
            assertTrue(has("알림으로만 울려요.\n울림 준비에서 정확한 알람을 허용하세요."), "limited mode: what is limited and what to do")
        }
    }

    @Test fun minusAndPlusChangeThisSnoozeOnly() = withLocale("ko") {
        ring(listOf(wake), snoozeSteps = steps) { taps ->
            onNodeWithContentDescription("더 길게").performClick()
            waitForIdle()
            assertTrue(has("10분 뒤 다시"))
            onNodeWithContentDescription("10분 뒤 다시, 2번 남음").performClick()
            onNodeWithContentDescription("더 짧게").performClick()
            onNodeWithContentDescription("더 짧게").performClick()
            waitForIdle()
            onNodeWithContentDescription("4분 뒤 다시, 2번 남음").performClick()
            waitForIdle()
            assertEquals(listOf("snooze:o1:10", "snooze:o1:4"), taps.log)
        }
        ring(listOf(wake.copy(snoozeMinutes = 30)), snoozeSteps = steps) {
            assertTrue(SemanticsProperties.Disabled in named("더 길게").single().config, "30 is the end")
            assertFalse(SemanticsProperties.Disabled in named("더 짧게").single().config)
        }
    }

    /** A snooze must end before the occurrence closes: only lengths that fit are offered, the set one steps down. */
    @Test fun onlyLengthsThatEndBeforeTheOccurrenceClosesAreOffered() = withLocale("ko") {
        val closesSoon = wake.copy(snoozeMinutes = 15, expiresAt = clock.now() + kotlin.time.Duration.parse("12m"))
        ring(listOf(closesSoon), snoozeSteps = steps) { taps ->
            assertTrue(has("10분 뒤 다시"), "15 would end after the occurrence: 10 is offered")
            assertTrue(SemanticsProperties.Disabled in named("더 길게").single().config)
            onNodeWithContentDescription("10분 뒤 다시, 2번 남음").performClick()
            waitForIdle()
            assertEquals(listOf("snooze:o1:10"), taps.log)
        }
        ring(listOf(wake.copy(expiresAt = clock.now() + kotlin.time.Duration.parse("30s"))), snoozeSteps = steps) {
            assertTrue(has("더 미룰 수 없어요"), "not even a minute left")
        }
    }

    /** PRD 4 개정 10: a group action just taken — quiet here, its seconds, what it reaches and 나만; locked, “as set”. */
    @Test fun aHeldGroupActionShowsItsSecondsAndJustMe() = withLocale("ko") {
        val until = clock.now() + kotlin.time.Duration.parse("4s")
        ring(emptyList(), held = RingHold(study, app.larmu.shared.domain.ActionType.DISMISS, 5, until, online = true)) { taps ->
            assertTrue(has("07:00") && has("껐어요") && has("4초 뒤 스터디 모임의 동의한 멤버도 꺼져요"))
            assertTrue(named("4초 뒤 보내요").isNotEmpty(), "the countdown is read as such")
            assertFalse(has("5분 뒤 다시") || named("끄기").isNotEmpty(), "nothing rings: no stop, no snooze")
            onNodeWithText("나만 끄기").performClick()
            waitForIdle()
            assertEquals(listOf("justMe"), taps.log)
        }
        ring(emptyList(), held = RingHold(study, app.larmu.shared.domain.ActionType.SNOOZE, 10, until, online = false)) {
            assertTrue(has("10분 뒤 다시 울려요") && has("연결되면 동의한 멤버에게도 보내요. 2분이 지나면 보내지 않아요") && has("나만 미루기"))
        }
        ring(emptyList(), locked = true, held = RingHold(study.copy(title = null), app.larmu.shared.domain.ActionType.DISMISS, 5, until, online = true)) {
            assertTrue(has("알람") && has("4초 뒤 설정대로 보내요"))
            assertFalse(has("스터디 모임") || has("스터디 기상"), "no group before unlock")
        }
        ring(emptyList(), locked = true, held = RingHold(study.copy(title = null), app.larmu.shared.domain.ActionType.DISMISS, 5, until, online = false)) {
            assertTrue(has("연결되면 설정대로 보내요. 2분이 지나면 보내지 않아요"), "offline: the 2-minute rule, locked too")
        }
        ring(emptyList(), held = RingHold(study.copy(groupName = null), app.larmu.shared.domain.ActionType.DISMISS, 5, until, online = true)) {
            assertTrue(has("4초 뒤 동의한 멤버도 꺼져요"), "the group's name not known yet")
        }
        // Another still rings: a band over it, with 나만.
        ring(listOf(gym), held = RingHold(study, app.larmu.shared.domain.ActionType.DISMISS, 5, until, online = true)) { taps ->
            assertTrue(has("스터디 기상 껐어요") && has("운동") && named("끄기").isNotEmpty())
            onNodeWithText("나만").performClick()
            waitForIdle()
            assertEquals(listOf("justMe"), taps.log)
        }
    }

    @Test fun twelveHourTimeIsOneLineWithItsMark() = withLocale("en") {
        ring(listOf(wake.copy(time = LocalTime(19, 30))), h24 = false) {
            assertTrue(has("PM") && has("7:30") && has("Saturday, Oct 24"))
            assertTrue(named("Again in 5 min, 2 left").isNotEmpty() && named("Stop").isNotEmpty())
        }
    }

    /** A5 review L2 (design `M.dismiss`·`M.snooze`): acting on one of several says which still rings — the generic name when locked. */
    @Test fun whatIsSaidAfterwards() = withLocale("ko") {
        runSkikoComposeUiTest(size = Size(720f, 1600f), density = Density(2f)) {
            val said = mutableListOf<RingFeedback>()
            setContent {
                TestScreen(reduceMotion = true, ports = remember { PreviewPorts() }) {
                    said += ringFeedback(wake, online = true, next = gym)
                    said += ringFeedback(wake.copy(title = null), online = true, next = gym.copy(title = null))
                    said += ringFeedback(wake, online = true, next = null)
                    said += ringFeedback(study, online = true)
                    said += ringFeedback(study, online = false)
                }
            }
            waitForIdle()
            assertEquals("‘운동’은 아직 울리고 있어요", said[0].nextStill)
            assertEquals("‘알람’은 아직 울리고 있어요", said[1].nextStill)
            assertNull(said[2].nextStill, "the last one: the screen closes with its toast")
            assertNull(said[2].dismissed, "copy-diet 1: a plain dismiss says nothing")
            assertEquals("5분 후 다시 울려요.", said[2].snoozed(5))
            assertEquals("10분 후 다시 울려요.", said[2].snoozed(10), "the minutes chosen on the screen")
            assertEquals("끄거나 미루세요.", said[2].back)
            assertEquals("그룹 해제를 서버에 보냈어요.", said[3].dismissed, "a group dismiss says it went to the server, not that the group stopped")
            assertEquals("이 기기는 멈췄어요. 그룹 전송은 2분 내 연결이 필요해요.", said[4].dismissed, "the 2-minute limit is said only once tried")
            assertEquals("이 기기에서 5분 스누즈. 그룹 전송은 2분 내 연결이 필요해요.", said[4].snoozed(5))
        }
    }

    /** Re-review: only what was done is a live region (said once); the line whose seconds change is never part of it. */
    @Test fun onlyWhatWasDoneIsALiveRegion() = withLocale("ko") {
        val until = clock.now() + kotlin.time.Duration.parse("4s")
        val held = RingHold(study, app.larmu.shared.domain.ActionType.DISMISS, 5, until, online = true)
        fun SkikoComposeUiTest.live() = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)).fetchSemanticsNodes()
        ring(listOf(gym), held = held) {
            assertEquals(listOf("스터디 기상 껐어요"), live().map { it.accessibleName }, "the band: one live node, what was done only")
            val line = onAllNodes(hasText("4초 뒤 스터디 모임의 동의한 멤버도 꺼져요")).fetchSemanticsNodes().single()
            assertFalse(SemanticsProperties.LiveRegion in line.config, "the seconds are read on focus only")
        }
        ring(emptyList(), held = held) {
            assertTrue(live().isEmpty(), "the held screen: its pane title is said once, nothing is live")
        }
    }

    /** Every control named and 48 dp, nothing cut (also the held screen and the band). */
    private fun SkikoComposeUiTest.namedAndWhole(lang: String) {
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

    @Test fun aHeldActionAndItsBandAreWholeAndNamedAtFontScale2() {
        val until = clock.now() + kotlin.time.Duration.parse("4s")
        for (lang in listOf("ko", "en")) withLocale(lang) {
            val held = RingHold(study, app.larmu.shared.domain.ActionType.SNOOZE, 10, until, online = false)
            ring(emptyList(), fontScale = 2f, height = 3200f, h24 = lang == "ko", held = held) { namedAndWhole(lang) }
            ring(listOf(gym.copy(title = "Gym")), fontScale = 2f, height = 3200f, h24 = lang == "ko", snoozeSteps = steps, held = held) { namedAndWhole(lang) }
        }
    }

    @Test fun nothingIsCutEveryControlIsNamedAndAgainStaysOneLineAtFontScale2() {
        for (lang in listOf("ko", "en")) withLocale(lang) {
            ring(listOf(study, gym.copy(title = "Gym")), fontScale = 2f, height = 3200f, h24 = lang == "ko", snoozeSteps = steps) {
                namedAndWhole(lang)
                val again = if (lang == "ko") "5분 뒤 다시" else "Again in 5 min"
                val label = onAllNodes(hasText(again), useUnmergedTree = true).fetchSemanticsNodes().single()
                assertEquals(1, label.textLayout()?.lineCount, "$lang: “$again” on one line between − and +")
                val time = onAllNodes(hasText(if (lang == "ko") "07:00" else "7:00"), useUnmergedTree = true).fetchSemanticsNodes().single()
                assertEquals(1, time.textLayout()?.lineCount, "$lang: the time on one line")
            }
        }
    }
}
