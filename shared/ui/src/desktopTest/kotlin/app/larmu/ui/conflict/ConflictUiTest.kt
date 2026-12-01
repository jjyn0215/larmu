package app.larmu.ui.conflict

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
import app.larmu.shared.domain.DefinitionMerge.Side
import app.larmu.shared.domain.DraftContent
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.WeekdaySet
import app.larmu.ui.TestScreen
import app.larmu.ui.accessibleName
import app.larmu.ui.result.DraftResultScreen
import app.larmu.ui.withLocale
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A3 409 3-way comparison (shared DefinitionMerge) and the offline group draft result, ahead of their wiring (I3). */
@OptIn(ExperimentalTestApi::class)
class ConflictUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    private fun rule(h: Int, m: Int, days: WeekdaySet = WeekdaySet.EVERY_DAY, start: LocalDate = LocalDate(2026, 10, 1), end: LocalDate? = null) =
        ScheduleRule(LocalTime(h, m), days, "UTC", start, end)

    /** design 05: base 07:30 가족 아침 식사 (rev 42), mine 07:15 with a new name, latest 07:40 by 엄마 (rev 43). */
    private val design = ConflictCase(
        "a-1", DraftContent("가족 아침 식사", rule(7, 30)), 42, DraftContent("가족 아침 (주말 늦게)", rule(7, 15)),
        DraftContent("가족 아침 식사", rule(7, 40)), 43, "엄마", Instant.parse("2026-10-23T21:58:00Z"), fromDraft = false,
    )

    @Test fun theModelComparesOnlyChangedFieldsAndKeepsTheLatestUntilPicked() {
        val rows = conflictRows(design, emptyMap())
        assertEquals(listOf(ConflictRowField.TIME, ConflictRowField.TITLE), rows.map { it.field })
        assertTrue(rows[0].conflict && rows[0].side == Side.LATEST)
        assertTrue(!rows[1].conflict && rows[1].mineChanged)
        assertEquals(DraftContent("가족 아침 (주말 늦게)", rule(7, 40)), resolveConflict(design, emptyMap()), "one-sided name applies, time keeps the latest")
        assertEquals(LocalTime(7, 15), resolveConflict(design, mapOf(ConflictRowField.TIME to Side.MINE))!!.rule.localTime)
        assertEquals(44, nextRevision(design, resolveConflict(design, emptyMap())))
        val onlyTheirs = design.copy(mine = design.base)
        assertEquals(43, nextRevision(onlyTheirs, resolveConflict(onlyTheirs, emptyMap())), "keeping the latest as is makes no new revision")
    }

    /**
     * A combination that is not a valid rule is never saved: every field on which the two differ gets a choice
     * (DefinitionMerge.needsChoice), starting on its default side as in the web's W2 dialog, until the picks make a rule.
     */
    @Test fun anInvalidCombinationAsksForAnotherPick() {
        val case = design.copy(
            base = DraftContent("가족", rule(7, 0, WeekdaySet.EVERY_DAY)),
            mine = DraftContent("가족", rule(7, 0, WeekdaySet.EVERY_DAY, end = LocalDate(2026, 10, 10))),
            latest = DraftContent("가족", rule(7, 0, WeekdaySet.EVERY_DAY, start = LocalDate(2026, 10, 20))),
        )
        assertNull(resolveConflict(case, emptyMap()), "start 20 Oct with end 10 Oct is no rule")
        val rows = conflictRows(case, emptyMap())
        assertEquals(listOf(ConflictRowField.REPEAT, ConflictRowField.START_DATE), rows.map { it.field })
        assertTrue(rows.all { it.mustChoose })
        assertEquals(listOf(Side.MINE, Side.LATEST), rows.map { it.side }, "each on its default side, as on the web")
        assertNull(resolveConflict(case, mapOf(ConflictRowField.REPEAT to Side.MINE)), "the start date still the latest's")
        assertEquals(rule(7, 0, end = LocalDate(2026, 10, 10)),
            resolveConflict(case, mapOf(ConflictRowField.REPEAT to Side.MINE, ConflictRowField.START_DATE to Side.MINE))!!.rule)
        assertEquals(rule(7, 0, start = LocalDate(2026, 10, 20)), resolveConflict(case, mapOf(ConflictRowField.REPEAT to Side.LATEST))!!.rule)
    }

    /** I3 start condition ① (A3 review M-a): the on/off switch is a field the user may have to choose — it has its own row. */
    @Test fun theOnOffSwitchIsARowWhenItMustBeChosen() {
        val case = design.copy(
            base = DraftContent("가족", rule(7, 0)),
            mine = DraftContent("가족", rule(7, 0, end = LocalDate(2026, 10, 10)).copy(enabled = false)),
            latest = DraftContent("가족", rule(7, 0, start = LocalDate(2026, 10, 20))),
        )
        val enabled = conflictRows(case, emptyMap()).single { it.field == ConflictRowField.ENABLED }
        assertTrue(enabled.mustChoose && enabled.side == Side.MINE)
        val picks = mapOf(ConflictRowField.REPEAT to Side.LATEST)
        assertEquals(false, resolveConflict(case, picks)!!.rule.enabled, "turned off by me, kept unless picked")
        assertEquals(true, resolveConflict(case, picks + (ConflictRowField.ENABLED to Side.LATEST))!!.rule.enabled)
    }

    /**
     * I3 start condition ② (A3 review M-a): the days and the start date are separate rows, as on the web — a collision on the
     * days keeps the latest days without taking my start date with it (a one-sided change wins).
     */
    @Test fun aCollisionOnTheDaysLeavesMyStartDate() {
        val case = design.copy(
            base = DraftContent("가족", rule(7, 0, WeekdaySet.EVERY_DAY)),
            mine = DraftContent("가족", rule(7, 0, WeekdaySet(0x1F), start = LocalDate(2026, 10, 5))),
            latest = DraftContent("가족", rule(7, 0, WeekdaySet(0x60))),
        )
        val rows = conflictRows(case, emptyMap())
        assertEquals(listOf(ConflictRowField.REPEAT, ConflictRowField.START_DATE), rows.map { it.field })
        assertTrue(rows[0].conflict && !rows[1].conflict && rows[1].mineChanged)
        assertEquals(rule(7, 0, WeekdaySet(0x60), start = LocalDate(2026, 10, 5)), resolveConflict(case, emptyMap())!!.rule)
    }

    private fun conflict(case: ConflictCase, fontScale: Float = 1f, height: Float = 2400f, block: SkikoComposeUiTest.(MutableList<Any>) -> Unit) {
        val calls = mutableListOf<Any>()
        runSkikoComposeUiTest(size = Size(720f, height), density = Density(2f, fontScale)) {
            setContent { TestScreen { ConflictScreen(case, { calls += it }, { calls += "keep" }, { calls += "reedit" }) } }
            waitForIdle()
            block(calls)
        }
    }

    private fun SkikoComposeUiTest.has(text: String) = onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun theScreenShowsWhoChangedWhatAndSavesThePicks() = withLocale("ko") {
        conflict(design) { calls ->
            assertTrue(has("일정이 먼저 바뀌었어요") && has("편집 중 일정이 바뀌었어요."))
            assertFalse(has("409") || onAllNodes(hasText("rev", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(), "copy-diet: no 409 badge, no revision on screen")
            assertTrue(has("겹친 항목 1개") && has("원래 07:30"))
            assertTrue(has("최신 유지 (엄마)") && has("07:40") && has("내 변경") && has("07:15"))
            assertTrue(has("가족 아침 (주말 늦게)") && has("내 변경 적용"))
            assertFalse(has("자동으로 합치지 않아요. 고른 값만 최신 일정 위에 다시 적용해 저장하고, 멤버 기기에는 저장 뒤에 전달돼요."), "the rule is in the help")
            onNodeWithContentDescription("일정이 먼저 바뀌었어요 도움말").performScrollTo().performClick()
            waitForIdle()
            assertTrue(has("자동으로 합치지 않아요. 고른 값만 최신 일정 위에 다시 적용해 저장하고, 멤버 기기에는 저장 뒤에 전달돼요."))
            onNodeWithText("닫기").performClick()
            waitForIdle()
            val latest = onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, androidx.compose.ui.semantics.Role.RadioButton)).fetchSemanticsNodes()
            assertEquals(listOf(true, false), latest.map { it.config[SemanticsProperties.Selected] }, "latest by default")
            onNodeWithText("고른 값 저장").performScrollTo().performClick()
            assertEquals(DraftContent("가족 아침 (주말 늦게)", rule(7, 40)), calls.single())
            calls.clear()
            onNodeWithText("내 변경").performScrollTo().performClick()
            onNodeWithText("고른 값 저장").performScrollTo().performClick()
            assertEquals(LocalTime(7, 15), (calls.single() as DraftContent).rule.localTime)
            calls.clear()
            onNodeWithText("최신 유지").performScrollTo().performClick()
            onAllNodes(hasText("다시 편집") and hasClickAction())[0].performScrollTo().performClick()
            assertEquals(listOf<Any>("keep", "reedit"), calls)
        }
    }

    @Test fun aDraftConflictAndAnInvalidPickBlockSaving() = withLocale("ko") {
        val invalid = design.copy(
            base = DraftContent("가족", rule(7, 0)), mine = DraftContent("가족", rule(7, 0, end = LocalDate(2026, 10, 10))),
            latest = DraftContent("가족", rule(7, 0, start = LocalDate(2026, 10, 20))), latestBy = null, fromDraft = true,
        )
        conflict(invalid) { calls ->
            assertTrue(has("초안을 저장한 뒤 일정이 바뀌었어요."))
            assertTrue(has("최신 유지 (다른 관리자)"), "no name: 다른 관리자")
            assertTrue(has("일정이 유효하지 않아요. 겹친 값을 다시 골라 주세요."))
            assertTrue(has("시작일") && onAllNodes(hasText("~10월 10일", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(), "the start date has its own row, the end date goes with the days")
            onNodeWithText("고른 값 저장").performScrollTo().performClick()
            assertTrue(calls.isEmpty(), "disabled while invalid")
            onAllNodes(hasText("내 변경"))[1].performScrollTo().performClick() // the start date: mine
            assertFalse(has("일정이 유효하지 않아요. 겹친 값을 다시 골라 주세요."))
            onNodeWithText("고른 값 저장").performScrollTo().performClick()
            assertEquals(LocalDate(2026, 10, 10), (calls.single() as DraftContent).rule.endDate)
        }
    }

    @Test fun theDraftResultSaysWaitingNotScheduled() = withLocale("ko") {
        for ((isNew, rejected) in listOf(false to false, true to false, false to true, true to true)) {
            runSkikoComposeUiTest(size = Size(720f, 2400f), density = Density(2f)) {
                setContent { TestScreen { DraftResultScreen(isNew, rejected, LocalTime(7, 15), if (isNew) null else LocalTime(7, 30), if (isNew) null else 42, {}) } }
                waitForIdle()
                fun has(t: String) = onAllNodes(hasText(t), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                val title = when {
                    isNew && rejected -> "07:15 알람 생성 실패"
                    isNew -> "07:15 알람 생성 대기"
                    rejected -> "07:15 변경 전송 실패"
                    else -> "07:15 변경 전송 대기"
                }
                assertTrue(has(title), "$isNew $rejected: $title")
                assertTrue(has("멤버에게는 아직 공유되지 않았어요"))
                if (!isNew) assertTrue(has("확정 일정 07:30으로 울려요."))
                if (isNew) assertTrue(has(if (rejected) "울리지 않아요." else "서버에 저장되면 울려요."))
                assertTrue(has(if (rejected) "전송 거절" else "연결되면 보내요"), "the sending state once, no face, no dot")
                assertFalse(has("예약했어요"), "never “scheduled”")
            }
        }
    }

    @Test fun nothingIsCutAndEveryControlIsNamedAtFontScale2() {
        for (lang in listOf("ko", "en")) withLocale(lang) {
            conflict(design, fontScale = 2f, height = 9000f) {
                val min = with(density) { 48.dp.toPx() } - 0.5f
                onAllNodes(hasClickAction()).fetchSemanticsNodes().forEach {
                    assertTrue(it.accessibleName.isNotBlank(), "$lang unnamed ${it.config}")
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
