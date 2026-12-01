package app.larmu.ui.app

import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import app.larmu.shared.domain.DraftContent
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.WeekdaySet
import app.larmu.ui.ProvideResumedLifecycle
import app.larmu.ui.TestPretendard
import app.larmu.ui.conflict.ConflictCase
import app.larmu.ui.nav.Navigator
import app.larmu.ui.nav.Route
import app.larmu.ui.platform.AlarmEdit
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.AlarmSync
import app.larmu.ui.platform.ConflictPort
import app.larmu.ui.platform.PreviewAlarms
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.theme.ThemeMode
import app.larmu.ui.withLocale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * I3-5: a change of the account's alarm that met a newer one on the server is told on its card (일정 충돌) and opens its 409
 * comparison (design/final 충돌): the picks are saved on the latest, or the latest is kept; afterwards 오늘 again.
 */
@OptIn(ExperimentalTestApi::class)
class ConflictFlowUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    @BeforeTest fun main() = Dispatchers.setMain(Dispatchers.Unconfined)
    @AfterTest fun noMain() = Dispatchers.resetMain()

    private val rule = ScheduleRule(LocalTime(7, 0), WeekdaySet.EVERY_DAY, "UTC", LocalDate(2026, 10, 1))
    private val item = AlarmItem("a-1", "Gym", LocalTime(9, 0), WeekdaySet.EVERY_DAY, "UTC", enabled = true, sync = AlarmSync.CONFLICT,
        next = app.larmu.ui.platform.NextRing(Instant.parse("2026-10-23T09:00:00Z")))
    private val case = ConflictCase("a-1", DraftContent("Gym", rule), 3, DraftContent("Gym", rule.copy(localTime = LocalTime(6, 30))),
        DraftContent("Gym", rule.copy(localTime = LocalTime(9, 0))), 4, null, Instant.parse("2026-10-23T07:00:00Z"), fromDraft = false, personal = true)

    private inner class Conflicts(private val case: ConflictCase) : ConflictPort {
        var applied: DraftContent? = null
        var kept = 0
        var reedited: AlarmEdit? = null
        private var open = true
        override suspend fun conflict(alarmId: String) = case.takeIf { open && alarmId == it.alarmId }
        override suspend fun apply(alarmId: String, merged: DraftContent) = true.also { applied = merged; open = false }
        override suspend fun keepLatest(alarmId: String) = true.also { kept++; open = false }
        override suspend fun reedit(edit: AlarmEdit): AlarmItem = item.copy(time = edit.rule.localTime, sync = AlarmSync.WAITING).also { reedited = edit; open = false }
    }

    private fun app(conflicts: Conflicts, nav: Navigator, block: SkikoComposeUiTest.() -> Unit) = runSkikoComposeUiTest(size = Size(720f, 1800f), density = Density(2f)) {
        setContent {
            val ports = remember { PreviewPorts(alarms = PreviewAlarms(listOf(item)), conflicts = conflicts) }
            ProvideResumedLifecycle {
                LarmuApp(ports, ThemeMode.FOLLOW_SKY, reduceMotion = true, navigator = nav, clock = object : Clock { override fun now() = Instant.parse("2026-10-23T07:30:00Z") },
                    zone = { TimeZone.UTC }, fontFamily = TestPretendard)
            }
        }
        waitForIdle()
        block()
    }

    private fun SkikoComposeUiTest.has(text: String) = onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    @Test fun theCardOpensTheComparisonAndThePicksAreSaved() = withLocale("ko") {
        val conflicts = Conflicts(case)
        val nav = Navigator.start()
        app(conflicts, nav) {
            assertTrue(has("일정 충돌"), "the card says it")
            onAllNodes(hasContentDescription("Gym", substring = true) and hasClickAction())[0].performClick() // the card
            waitForIdle()
            assertEquals(Route.Conflict("a-1"), nav.top.route, "the comparison, not the editor")
            assertTrue(has("다른 기기나 웹"), "a personal alarm's latest came from another device or the web")
            onNodeWithText("내 변경").performScrollTo().performClick()
            onNodeWithText("고른 대로 저장 (rev 5)").performScrollTo().performClick()
            waitForIdle()
            assertEquals(LocalTime(6, 30), conflicts.applied?.rule?.localTime)
            assertEquals(Route.Today, nav.top.route)
        }
    }

    @Test fun keepingTheLatestDropsMine() = withLocale("ko") {
        val conflicts = Conflicts(case)
        val nav = Navigator.start().also { it.push(Route.Conflict("a-1")) }
        app(conflicts, nav) {
            onNodeWithText("최신 그대로 두기 (내 변경 버리기)").performScrollTo().performClick()
            waitForIdle()
            assertEquals(1, conflicts.kept)
            assertEquals(Route.Today, nav.top.route)
            assertTrue(has("최신 rev 4을 그대로 두었어요"))
        }
    }

    /**
     * 다시 편집 (review Medium 3): back to the editor with my edit, not the latest; 저장 hands it back to go on its original base
     * (the server compares again) — not as an edit of the latest.
     */
    @Test fun editingAgainStartsFromMineAndSavesItOnItsBase() = withLocale("ko") {
        val conflicts = Conflicts(case)
        val nav = Navigator.start().also { it.push(Route.Conflict("a-1")) }
        app(conflicts, nav) {
            onNodeWithText("다시 편집").performScrollTo().performClick()
            waitForIdle()
            assertEquals(Route.Edit("a-1", reedit = true), nav.top.route)
            onNodeWithText("저장").performClick()
            waitForIdle()
            assertEquals(LocalTime(6, 30) to "Gym", conflicts.reedited?.let { it.rule.localTime to it.title }, "mine (06:30), not the latest (09:00)")
        }
    }

    /** Who saved the latest and when is not known here: the line says the revision without a time. */
    @Test fun aLatestWithoutItsTimeSaysNoTime() = withLocale("ko") {
        val nav = Navigator.start().also { it.push(Route.Conflict("a-1")) }
        app(Conflicts(case.copy(latestAt = null)), nav) {
            assertTrue(has("다른 기기나 웹 · rev 4로 저장했어요"))
        }
    }

    /** Nothing kept for it any more (sent, or dropped elsewhere): the route closes. */
    @Test fun aComparisonNoLongerKeptCloses() = withLocale("ko") {
        val nav = Navigator.start().also { it.push(Route.Conflict("a-2")) }
        app(Conflicts(case), nav) {
            assertEquals(Route.Today, nav.top.route)
        }
    }
}
