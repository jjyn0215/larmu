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
import app.larmu.ui.editor.WEEKDAYS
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
    private val wake = RingItem("o1", LocalTime(7, 0), "출근 준비", RingItem.Kind.PERSONAL, days = WEEKDAYS, snoozeMinutes = 5, snoozesUsed = 1,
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

    @Test fun oneRingShowsItsScopesAndTheWayOut() = withLocale("ko") {
        ring(listOf(wake)) { taps ->
            assertTrue(has("울리는 중") && has("개인"))
            assertTrue(has("출근 준비") && has("평일 · 스누즈 1/3회 사용"))
            assertTrue(named("오전 7시").isNotEmpty(), "the time reads as spoken")
            assertTrue(has("9:00 후 자동 종료"), "ten minutes from the start of this ring")
            assertTrue(has("내 기기만 · 남은 2회"))
            onNodeWithContentDescription("스누즈 5분, 내 기기만, 남은 2회").performScrollTo().performClick()
            onNodeWithContentDescription("해제, 내 기기만").performScrollTo().performClick()
            onNodeWithText("이 기기만 해제").performScrollTo().performClick()
            waitForIdle()
            assertEquals(listOf("snooze:o1", "dismiss:o1", "here:o1"), taps.log)
            assertFalse(has("오프라인이어도 이 기기의 해제·스누즈는 바로 돼요."))
        }
    }

    @Test fun onTheLockScreenOnlyTheGenericNameShows() = withLocale("ko") {
        ring(listOf(wake.copy(title = null)), locked = true) {
            assertTrue(has("알람") && has("자세한 내용은 잠금 해제 후 보여요"))
            assertFalse(has("출근 준비") || has("개인"), "nothing about the alarm before unlock")
            assertTrue(named("해제").isNotEmpty(), "no scope text either")
            assertTrue(named("스누즈 5분, 남은 2회").isNotEmpty(), "A5 review L1: no empty scope in the label (\"5분, , 남은\")")
        }
    }

    /** A5 review L2 (design `M.dismiss`·`M.snooze`): acting on one of several says which still rings — the generic name when locked. */
    @Test fun oneOfSeveralSaysWhichStillRings() = withLocale("ko") {
        val gym = wake.copy(occurrenceId = "o2", time = LocalTime(7, 5), title = "운동")
        runSkikoComposeUiTest(size = Size(720f, 1600f), density = Density(2f)) {
            val said = mutableListOf<RingFeedback>()
            setContent {
                TestScreen(reduceMotion = true, ports = remember { PreviewPorts() }) {
                    said += ringFeedback(wake, 2, online = true, next = gym)
                    said += ringFeedback(wake.copy(title = null), 2, online = true, next = gym.copy(title = null))
                    said += ringFeedback(wake, 1, online = true, next = null)
                }
            }
            waitForIdle()
            assertEquals("‘운동’은 아직 울리고 있어요", said[0].nextStill)
            assertEquals("‘알람’은 아직 울리고 있어요", said[1].nextStill)
            assertNull(said[2].nextStill, "the last one: the screen closes with its toast")
        }
    }

    @Test fun severalRingingAreListedAndCanAllEndHere() = withLocale("ko") {
        val gym = wake.copy(occurrenceId = "o2", time = LocalTime(7, 5), title = "운동")
        ring(listOf(wake, gym)) { taps ->
            assertTrue(has("같이 울리는 알람 1개") && has("운동") && has("07:05"))
            onNodeWithText("내 현재 알람 모두 해제 (이 기기만 · 2개)").performScrollTo().performClick()
            waitForIdle()
            assertTrue(has("그룹에는 보내지 않아요"))
            assertEquals(listOf("all"), taps.log)
        }
    }

    @Test fun aGroupScopeSaysWhoItReachesAndOfflineWhatWaits() = withLocale("ko") {
        val study = wake.copy(kind = RingItem.Kind.GROUP, groupName = "스터디 모임", dismissScope = ActionScope.CONSENTED_GROUP, snoozeScope = ActionScope.CONSENTED_GROUP)
        ring(listOf(study), online = false) {
            assertTrue(has("그룹 · 스터디 모임") && has("오프라인"))
            assertTrue(has("오프라인이에요. 이 기기의 해제·스누즈는 바로 되고, 그룹에는 연결되면 보내요. 2분 안에 연결되지 않으면 그룹에는 보내지 않아요. " +
                "원격 스누즈는 받는 사람마다 회차당 최대 2번이고, 이미 다 받았거나 스누즈 중인 사람에겐 적용되지 않아요. 결과는 공개한 멤버 것만 보여요."))
            assertTrue(named("해제, 그룹 전체(동의한 멤버) · 연결되면 그룹에").isNotEmpty())
            assertTrue(has("이 기기만 해제"), "the way out is always there")
        }
    }

    @Test fun spentSnoozesAndTheTestRing() = withLocale("ko") {
        ring(listOf(wake.copy(snoozesUsed = 3, snoozeAllowed = false))) { taps ->
            val snooze = named("스누즈 3회를 모두 사용했어요").single()
            assertTrue(SemanticsProperties.Disabled in snooze.config)
            onNodeWithContentDescription("스누즈 3회를 모두 사용했어요").performClick()
            waitForIdle()
            assertTrue(taps.log.isEmpty())
        }
        ring(listOf(wake.copy(kind = RingItem.Kind.TEST, title = null, days = null))) {
            assertTrue(has("1분 시험 울림") && has("실제 소리가 들리는지 확인하세요") && has("시험"))
            assertTrue(named("해제, 이 기기만").isNotEmpty())
            assertFalse(has("이 기기만 해제") || has("스누즈 5분"), "a test has only its dismiss")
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
