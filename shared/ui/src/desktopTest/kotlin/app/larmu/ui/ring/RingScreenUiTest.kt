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
import app.larmu.ui.withLocale
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A5 울림 (design/final `ring`·`ring-multi`): what rings, its scopes as set, the way out, several at once, lock, offline. */
@OptIn(ExperimentalTestApi::class)
class RingScreenUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    private val started = Instant.parse("2026-10-24T07:00:00Z")
    private val clock = object : Clock { override fun now() = started + kotlin.time.Duration.parse("60s") }
    private val wake = RingItem("o1", LocalTime(7, 0), "출근 준비", RingItem.Kind.PERSONAL, snoozeMinutes = 5, snoozesUsed = 1,
        snoozeAllowed = true, dismissScope = ActionScope.SELF_DEVICES, snoozeScope = ActionScope.SELF_DEVICES, startedAt = started,
        ringUntil = started + kotlin.time.Duration.parse("10m"))

    private class Taps { val log = mutableListOf<String>() }

    private fun ring(
        rings: List<RingItem>,
        locked: Boolean = false,
        online: Boolean = true,
        h24: Boolean = true,
        fontScale: Float = 1f,
        height: Float = 2400f,
        block: SkikoComposeUiTest.(Taps) -> Unit,
    ) = runSkikoComposeUiTest(size = Size(720f, height), density = Density(2f, fontScale)) {
        val taps = Taps()
        setContent {
            TestScreen(reduceMotion = true, ports = remember { PreviewPorts(localeFormat = PreviewLocaleFormat(h24 = h24)) }) {
                RingScreen(rings, locked, online, onDismiss = { taps.log += "dismiss:${it.occurrenceId}" }, onSnooze = { taps.log += "snooze:${it.occurrenceId}" },
                    onDismissHere = { taps.log += "here:${it.occurrenceId}" }, onDismissAllHere = { taps.log += "all" }, clock = clock)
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

    @Test fun oneRingShowsItsScopesAndTheWayOut() = withLocale("ko") {
        ring(listOf(wake)) { taps ->
            assertTrue(has("출근 준비") && has("내 기기만"))
            assertFalse(has("울리는 중") || has("개인") || has("평일"), "울리는 중 is the window title only; no kind badge, no days")
            assertFalse(has("남은 2회") || has("9:00 후 자동 종료"), "the count is in the label and the dots, the auto-stop is the orbit")
            val time = named("오전 7시").single()
            assertEquals("9분 후 자동 종료", time.config[SemanticsProperties.StateDescription], "the auto-stop reads on focus, in whole minutes")
            noDots()
            onNodeWithContentDescription("스누즈 5분, 내 기기만, 남은 2회").performScrollTo().performClick()
            onNodeWithContentDescription("해제, 내 기기만").performScrollTo().performClick()
            onNodeWithText("이 기기만 해제").performScrollTo().performClick()
            waitForIdle()
            assertEquals(listOf("snooze:o1", "dismiss:o1", "here:o1"), taps.log)
        }
    }

    /** M10 review 2-3: a short window (the desktop's ring window, 1366×768 at 150 %) keeps every button in view without scrolling. */
    @Test fun aShortWindowKeepsTheButtonsInView() = withLocale("ko") {
        ring(listOf(wake), height = 896f) { // 448 dp
            for (label in listOf("스누즈 5분, 내 기기만, 남은 2회", "해제, 내 기기만")) {
                val bounds = onNodeWithContentDescription(label).fetchSemanticsNode().boundsInRoot
                assertTrue(bounds.top >= 0f && bounds.bottom <= 896f, "$label at $bounds")
            }
            val here = onNodeWithText("이 기기만 해제").fetchSemanticsNode().boundsInRoot
            assertTrue(here.bottom <= 896f, "이 기기만 해제 at $here")
        }
    }

    @Test fun onTheLockScreenOnlyTheGenericNameShows() = withLocale("ko") {
        val gym = wake.copy(occurrenceId = "o2", time = LocalTime(7, 5), title = null)
        ring(listOf(wake.copy(title = null), gym), locked = true) {
            assertTrue(has("알람"))
            assertFalse(has("출근 준비") || has("운동") || has("개인") || has("내 기기만"), "nothing about the alarm before unlock")
            assertTrue(named("해제").isNotEmpty(), "no scope text either")
            assertTrue(named("스누즈 5분, 남은 2회").isNotEmpty(), "A5 review L1: no empty scope in the label (\"5분, , 남은\")")
            noDots()
        }
    }

    /** A5 review L2 (design `M.dismiss`·`M.snooze`): acting on one of several says which still rings — the generic name when locked. */
    @Test fun oneOfSeveralSaysWhichStillRings() = withLocale("ko") {
        val gym = wake.copy(occurrenceId = "o2", time = LocalTime(7, 5), title = "운동")
        val study = wake.copy(kind = RingItem.Kind.GROUP, groupName = "스터디 모임", dismissScope = ActionScope.CONSENTED_GROUP, snoozeScope = ActionScope.CONSENTED_GROUP)
        runSkikoComposeUiTest(size = Size(720f, 1600f), density = Density(2f)) {
            val said = mutableListOf<RingFeedback>()
            setContent {
                TestScreen(reduceMotion = true, ports = remember { PreviewPorts() }) {
                    said += ringFeedback(wake, 2, online = true, next = gym)
                    said += ringFeedback(wake.copy(title = null), 2, online = true, next = gym.copy(title = null))
                    said += ringFeedback(wake, 1, online = true, next = null)
                    said += ringFeedback(study, 1, online = true)
                    said += ringFeedback(study, 1, online = false)
                }
            }
            waitForIdle()
            assertEquals("‘운동’은 아직 울리고 있어요", said[0].nextStill)
            assertEquals("‘알람’은 아직 울리고 있어요", said[1].nextStill)
            assertNull(said[2].nextStill, "the last one: the screen closes with its toast")
            assertNull(said[2].dismissed, "copy-diet 1: a plain dismiss says nothing")
            assertEquals("5분 후 다시 울려요.", said[2].snoozed)
            assertEquals("이 기기에서 2개를 해제했어요.", said[0].all)
            assertEquals("그룹 해제를 서버에 보냈어요.", said[3].dismissed, "a group dismiss says it went to the server, not that the group stopped")
            assertEquals("이 기기는 멈췄어요. 그룹 전송은 2분 내 연결이 필요해요.", said[4].dismissed, "the 2-minute limit is said only once tried")
            assertEquals("이 기기에서 5분 스누즈. 그룹 전송은 2분 내 연결이 필요해요.", said[4].snoozed)
        }
    }

    @Test fun severalRingingAreListedAndCanAllEndHere() = withLocale("ko") {
        val gym = wake.copy(occurrenceId = "o2", time = LocalTime(7, 5), title = "운동")
        ring(listOf(wake, gym)) { taps ->
            assertTrue(has("같이 울리는 알람 1개") && has("운동") && has("07:05"))
            noDots()
            onNodeWithText("이 기기에서 2개 해제").performScrollTo().performClick()
            waitForIdle()
            assertEquals(listOf("all"), taps.log)
        }
        ring(listOf(wake)) { assertFalse(has("이 기기에서 1개 해제"), "only when two or more ring") }
    }

    @Test fun aGroupScopeSaysWhoItReachesAndOfflineWhatWaits() = withLocale("ko") {
        val study = wake.copy(kind = RingItem.Kind.GROUP, groupName = "스터디 모임", dismissScope = ActionScope.CONSENTED_GROUP, snoozeScope = ActionScope.CONSENTED_GROUP)
        ring(listOf(study), online = false) {
            assertFalse(has("스터디 모임") || has("오프라인"), "no group or offline badge on top")
            assertTrue(has("동의한 멤버") && has("연결되면 전송"))
            assertTrue(named("해제, 동의한 멤버, 연결되면 전송").isNotEmpty())
            assertTrue(named("스누즈 5분, 동의한 멤버, 연결되면 전송, 남은 2회").isNotEmpty())
            assertTrue(has("이 기기만 해제"), "the way out is always there")
            noDots()
        }
        ring(listOf(study.copy(snoozeScope = ActionScope.SELF_DEVICES))) {
            assertTrue(named("해제, 동의한 멤버").isNotEmpty() && named("스누즈 5분, 내 기기만, 남은 2회").isNotEmpty(), "each button its own scope")
            assertFalse(has("연결되면 전송"))
        }
    }

    @Test fun spentSnoozesTheTestRingAndLimitedMode() = withLocale("ko") {
        ring(listOf(wake.copy(snoozesUsed = 3, snoozeAllowed = false))) { taps ->
            assertTrue(has("스누즈 한도 도달"))
            val snooze = named("스누즈 3회를 모두 사용했어요").single()
            assertTrue(SemanticsProperties.Disabled in snooze.config)
            onNodeWithContentDescription("스누즈 3회를 모두 사용했어요").performClick()
            waitForIdle()
            assertTrue(taps.log.isEmpty())
        }
        ring(listOf(wake.copy(kind = RingItem.Kind.TEST, title = null))) {
            assertTrue(has("시험 알람") && named("해제").isNotEmpty(), "a test: its name and its dismiss")
            assertFalse(has("이 기기만 해제") || has("스누즈 5분") || has("실제 소리가 들리는지 확인하세요") || has("이 기기만"), "a test has only its dismiss")
        }
        ring(listOf(wake.copy(limited = true))) {
            assertTrue(has("알림으로만 울려요.\n울림 준비에서 정확한 알람을 허용하세요."), "limited mode: what is limited and what to do, one line")
        }
    }

    @Test fun twelveHourTimeStacksTheHourOverTheMinute() = withLocale("en") {
        ring(listOf(wake.copy(time = LocalTime(19, 30))), h24 = false) {
            assertTrue(has("PM") && has("07") && has("30"))
        }
    }

    @Test fun nothingIsCutAndEveryControlIsNamedAtFontScale2() {
        for (lang in listOf("ko", "en")) withLocale(lang) {
            val gym = wake.copy(occurrenceId = "o2", title = "Gym")
            ring(listOf(wake, gym), fontScale = 2f, height = 7000f) {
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
