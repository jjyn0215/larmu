package app.larmu.ui.history

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.EffectRecord
import app.larmu.shared.domain.JournalEntry
import app.larmu.shared.domain.JournalStatus
import app.larmu.shared.domain.Mark
import app.larmu.shared.domain.MemberOccurrence
import app.larmu.ui.ProvideResumedLifecycle
import app.larmu.ui.TestPretendard
import app.larmu.ui.app.LarmuApp
import app.larmu.ui.nav.Navigator
import app.larmu.ui.nav.Route
import app.larmu.ui.platform.HistoryDelivery
import app.larmu.ui.platform.HistoryEntry
import app.larmu.ui.platform.HistoryKind
import app.larmu.ui.platform.HistorySource
import app.larmu.ui.platform.PreviewEngine
import app.larmu.ui.platform.PreviewHistory
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.platform.mergeHistory
import app.larmu.ui.theme.ThemeMode
import app.larmu.ui.withLocale
import kotlinx.coroutines.Dispatchers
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
import kotlin.time.Duration.Companion.minutes

/**
 * A7 기록 (design/final `history`): this device's lines from the shared member state (my presses in order, 이 기기만, what
 * rang out, group commands applied to me), the test's answer, one line per action across device and account, the filter
 * (자동 종료 with 결과 미확인), days newest first, where each line was read from.
 */
@OptIn(ExperimentalTestApi::class)
class HistoryUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    @BeforeTest fun main() = Dispatchers.setMain(Dispatchers.Unconfined)
    @AfterTest fun noMain() = Dispatchers.resetMain()

    private val now = Instant.parse("2026-10-23T22:00:00Z")
    private val clock = object : Clock { override fun now() = now }
    private fun at(m: Int) = Instant.parse("2026-10-23T21:00:00Z") + m.minutes

    private fun journal(id: String, type: ActionType, m: Int, scope: ActionScope = ActionScope.SELF_DEVICES, until: Int? = null, status: JournalStatus = JournalStatus.PENDING, seq: Long) =
        JournalEntry(id, type, scope, at(m), until?.let(::at), 0, status, seq)

    @Test fun anOccurrenceGivesMyPressesInOrderWhatRangOutAndWhatWasAppliedToMe() {
        val m = MemberOccurrence("o-1", "me", at(0), null,
            journal = listOf(
                journal("a1", ActionType.SNOOZE, 1, ActionScope.CONSENTED_GROUP, until = 11, seq = 2),
                journal("a2", ActionType.SNOOZE, 11, until = 16, status = JournalStatus.ACCEPTED, seq = 4),
                journal("a3", ActionType.DISMISS, 17, ActionScope.CONSENTED_GROUP, status = JournalStatus.ACCEPTED, seq = 6),
            ),
            effects = listOf(EffectRecord("e1", ActionType.SNOOZE, true, null, false, at(20), 1, 1, 7, at(19)), EffectRecord("e2", ActionType.DISMISS, false, null, false, null, null, null, 8, at(19))),
            marks = listOf(Mark.Ring("c1", at(0), 1), Mark.Ring("c2", at(11), 3), Mark.Miss(at(30), 9), Mark.DismissedHere(at(18), 10)))
        val lines = deviceHistory("al-1", "출근", m)
        assertEquals(listOf("a1", "a2", "a3", "miss:o-1:9", "here:o-1:10", "e1"), lines.map { it.key }, "a refused effect is not a line")
        assertEquals(listOf(1, 2), lines.filter { it.kind == HistoryKind.SNOOZE }.map { it.snoozeCount })
        assertEquals(listOf(10, 5), lines.filter { it.kind == HistoryKind.SNOOZE }.map { it.snoozeMinutes })
        assertEquals(listOf(HistoryDelivery.PENDING, null, HistoryDelivery.ACCEPTED), lines.take(3).map { it.delivery }, "only a group send has a delivery")
        assertTrue(lines.single { it.key.startsWith("here:") }.here)
        assertEquals(HistoryKind.TIMEOUT, lines.single { it.key.startsWith("miss:") }.kind)
        assertEquals(ActionType.SNOOZE, lines.single { it.kind == HistoryKind.APPLIED }.applied)
        val never = MemberOccurrence("o-2", "me", at(0), null, marks = listOf(Mark.Miss(at(10), 1)))
        assertTrue(deviceHistory("al-1", "출근", never).isEmpty(), "it never got to ring: not a response")
    }

    @Test fun anActionReadFromTheDeviceAndTheAccountIsOneLine() {
        val mine = HistoryEntry("a3", at(17), "al-1", "출근", HistoryKind.DISMISS, HistorySource.DEVICE, scope = ActionScope.SELF_DEVICES)
        val same = mine.copy(source = HistorySource.ACCOUNT)
        val other = HistoryEntry("x9", at(40), "al-1", "출근", HistoryKind.UNKNOWN, HistorySource.ACCOUNT, device = "태블릿")
        assertEquals(listOf(other, mine), mergeHistory(listOf(mine), listOf(same, other)), "the device's own line, newest first")
    }

    /**
     * A7 review M1: one line per action keeps what only the account knows — who sent an applied command (G13: as the server
     * gives it, a sender who shares) and a group send's delivery the server has since taken.
     */
    @Test fun aMergedLineKeepsWhatOnlyTheAccountKnows() {
        val applied = HistoryEntry("e1", at(19), "al-2", "스터디", HistoryKind.APPLIED, HistorySource.DEVICE, applied = ActionType.SNOOZE)
        val named = applied.copy(source = HistorySource.ACCOUNT, by = "민준")
        val sent = HistoryEntry("a1", at(1), "al-1", "출근", HistoryKind.SNOOZE, HistorySource.DEVICE, scope = ActionScope.CONSENTED_GROUP, snoozeCount = 1,
            snoozeMinutes = 5, delivery = HistoryDelivery.PENDING)
        val taken = sent.copy(source = HistorySource.ACCOUNT, snoozeCount = null, snoozeMinutes = null, delivery = HistoryDelivery.ACCEPTED)
        val hidden = applied.copy(key = "e2", by = null)
        val merged = mergeHistory(listOf(applied, sent, hidden), listOf(named, taken, hidden.copy(source = HistorySource.ACCOUNT)))
        assertEquals(3, merged.size, "still one line each")
        val m1 = merged.single { it.key == "e1" }
        assertEquals(HistorySource.DEVICE to "민준", m1.source to m1.by, "the device's line, with the sender the account names")
        val m2 = merged.single { it.key == "a1" }
        assertEquals(HistoryDelivery.ACCEPTED, m2.delivery, "the server took it since")
        assertEquals(1 to 5, m2.snoozeCount to m2.snoozeMinutes, "the device's own details stay")
        assertEquals(null, merged.single { it.key == "e2" }.by, "a sender who does not share stays unnamed (G13, the server's call)")
    }

    private val lines = listOf(
        HistoryEntry("a1", at(1), "al-1", "출근", HistoryKind.SNOOZE, HistorySource.DEVICE, scope = ActionScope.CONSENTED_GROUP, snoozeCount = 2, snoozeMinutes = 10,
            delivery = HistoryDelivery.PENDING),
        HistoryEntry("here", at(18), "al-1", "출근", HistoryKind.DISMISS, HistorySource.DEVICE, here = true),
        HistoryEntry("e1", at(19), "al-2", "스터디", HistoryKind.APPLIED, HistorySource.DEVICE, applied = ActionType.DISMISS),
        HistoryEntry("x9", at(25), "al-2", "스터디", HistoryKind.UNKNOWN, HistorySource.ACCOUNT, device = "태블릿"),
        HistoryEntry("m1", at(30), "al-3", "운동", HistoryKind.TIMEOUT, HistorySource.DEVICE),
        HistoryEntry("t1", Instant.parse("2026-10-22T09:00:00Z"), "t", "1분 시험 울림", HistoryKind.TEST, HistorySource.DEVICE, heard = true),
    )

    private fun app(history: PreviewHistory, block: SkikoComposeUiTest.() -> Unit) =
        runSkikoComposeUiTest(size = Size(720f, 2600f), density = Density(2f)) {
            setContent {
                val ports = remember { PreviewPorts(engine = PreviewEngine.withIssues(emptySet(), clock), history = history) }
                ProvideResumedLifecycle {
                    LarmuApp(ports, ThemeMode.FOLLOW_SKY, reduceMotion = true, navigator = Navigator.start(Route.History), clock = clock, zone = { TimeZone.of("UTC") },
                        fontFamily = TestPretendard)
                }
            }
            waitForIdle()
            block()
        }

    private fun SkikoComposeUiTest.has(text: String, substring: Boolean = false) =
        onAllNodes(hasText(text, substring = substring), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.chip(label: String) {
        onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton) and hasText(label)).performScrollTo().performClick()
        waitForIdle()
    }

    /** One row (merged for TalkBack) that has all [parts] among its texts. */
    private fun SkikoComposeUiTest.row(vararg parts: String) = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes()
        .any { n -> val texts = n.config[SemanticsProperties.Text].map { it.text }; parts.all { it in texts } }

    @Test fun theHistoryReadsEachLineAndFilters() = withLocale("ko") {
        val history = PreviewHistory(device = lines)
        app(history) {
            assertTrue(history.refreshes >= 1, "read again whenever 기록 shows")
            assertTrue(has("최근 7일 (이 기기)") && has("오늘") && has("어제"))
            // copy-diet 3 B: what, which alarm and the details are separate pieces of one row, no dot.
            assertTrue(row("스누즈", "출근", "2회째 10분 스누즈", "그룹 전체", "그룹 전송: 연결되면"))
            assertTrue(row("해제", "출근", "이 기기만"))
            assertTrue(row("그룹 명령 적용", "스터디", "다른 멤버가 해제"))
            assertTrue(row("결과 미확인", "스터디", "태블릿 결과 미확인"))
            assertTrue(row("자동 종료", "운동", "10분 동안 응답 없음"))
            assertTrue(row("시험 울림", "1분 시험 울림", "소리 확인"))
            assertTrue(onAllNodes(hasContentDescription("출처: 계정")).fetchSemanticsNodes().size == 1 && onAllNodes(hasContentDescription("출처: 이 기기")).fetchSemanticsNodes().size == 5)
            onNodeWithContentDescription("그룹 명령 적용 도움말").performScrollTo().performClick() // by the filters
            waitForIdle()
            assertTrue(has("다른 멤버가 보낸 해제나 스누즈가", substring = true), "what a group action means, in the help")
            onNodeWithText("닫기").performClick()
            waitForIdle()
            chip("자동 종료")
            assertTrue(row("자동 종료", "운동") && row("결과 미확인", "스터디"), "결과 미확인 goes with 자동 종료")
            assertFalse(row("스누즈", "출근") || row("시험 울림", "1분 시험 울림"))
            chip("시험")
            assertTrue(row("시험 울림", "소리 확인") && !row("해제", "출근"))
        }
    }

    @Test fun nothingYetSaysWhatWillShowHere() = withLocale("ko") {
        app(PreviewHistory()) {
            assertTrue(has("기록이 없어요") && !has("알람을 해제하거나 스누즈하면 여기에 남아요."), "copy-diet: the title only")
        }
    }
}
