package app.larmu.ui.editor

import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.ui.ProvideResumedLifecycle
import app.larmu.ui.TestPretendard
import app.larmu.ui.accessibleName
import app.larmu.ui.app.LarmuApp
import app.larmu.ui.nav.Navigator
import app.larmu.ui.nav.Route
import app.larmu.ui.platform.AlarmGroupRef
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.ConsentState
import app.larmu.ui.platform.MySettings
import app.larmu.ui.platform.NextRing
import app.larmu.ui.platform.PreviewAlarms
import app.larmu.ui.platform.PreviewEngine
import app.larmu.ui.platform.PreviewParticipation
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.platform.previewGroupAlarm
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

/**
 * A4 my part in a group alarm: the member's editor (schedule locked, my settings), the two-step consent, revoke at the switch,
 * leaving, what needs the server, the 오늘 participation switch, and 재동의 미반영 said once (result screen or snackbar).
 */
@OptIn(ExperimentalTestApi::class)
class GroupAlarmUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    @BeforeTest fun main() = Dispatchers.setMain(Dispatchers.Unconfined)
    @AfterTest fun noMain() = Dispatchers.resetMain()

    private val now = Instant.parse("2026-10-23T22:00:00Z")
    private val clock = object : Clock { override fun now() = now }
    private val study = AlarmItem("g-1", "스터디", LocalTime(7, 0), WEEKDAYS, "UTC", true, group = AlarmGroupRef("grp", "스터디 모임"), participating = true,
        next = NextRing(Instant.parse("2026-10-26T07:00:00Z")))

    private class Rig(val alarms: PreviewAlarms, val participation: PreviewParticipation)

    private fun rig(item: AlarmItem = study, mine: MySettings = MySettings(optedIn = item.participating, allowDismiss = true)): Rig {
        val alarms = PreviewAlarms(listOf(item))
        return Rig(alarms, PreviewParticipation(alarms, listOf(previewGroupAlarm(item, mine = mine))))
    }

    private fun app(rig: Rig, nav: Navigator, fontScale: Float = 1f, height: Float = 1800f, block: SkikoComposeUiTest.() -> Unit) =
        runSkikoComposeUiTest(size = Size(720f, height), density = Density(2f, fontScale)) {
            setContent {
                val ports = remember { PreviewPorts(engine = PreviewEngine.withIssues(emptySet(), clock), alarms = rig.alarms, participation = rig.participation) }
                ProvideResumedLifecycle {
                    LarmuApp(ports, ThemeMode.FOLLOW_SKY, reduceMotion = true, navigator = nav, clock = clock, zone = { TimeZone.of("UTC") }, fontFamily = TestPretendard)
                }
            }
            waitForIdle()
            block()
        }

    private fun SkikoComposeUiTest.has(text: String, substring: Boolean = false) =
        onAllNodes(hasText(text, substring = substring), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.tap(text: String) { onNodeWithText(text).performScrollTo().performClick(); waitForIdle() }
    /** Snackbar actions are not in a scrolling column. */
    private fun SkikoComposeUiTest.click(text: String) { onNodeWithText(text).performClick(); waitForIdle() }
    private fun SkikoComposeUiTest.tapNamed(name: String) { onNodeWithContentDescription(name).performScrollTo().performClick(); waitForIdle() }
    private fun SkikoComposeUiTest.switchOn(name: String) = onNodeWithContentDescription(name).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.On
    private fun SkikoComposeUiTest.enabled(matcher: SemanticsMatcher) = onNode(matcher).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Disabled) == null

    private fun editing(id: String = "g-1") = Navigator.start().apply { push(Route.Edit(id)) }

    @Test fun aMemberSeesTheScheduleLockedAndChangesOnlyTheirOwnSettings() = withLocale("ko") {
        app(rig(), editing()) {
            assertTrue(has("소유자와 관리자만 일정을 바꿀 수 있어요."), "who may change the schedule")
            assertTrue(onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).fetchSemanticsNodes().isEmpty(), "the dial only shows the time")
            assertTrue(onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty() && has("스터디"), "the name is the group's: shown, not editable")
            assertFalse(enabled(hasContentDescription("월요일")), "so are the days")
            assertTrue(has("스터디 모임") && !has("그룹 · 스터디 모임 · 일정 rev 3"), "copy-diet: the group by name, no revision")
            assertTrue(switchOn("내 참여") && switchOn("다른 멤버가 내 알람을 해제하는 것 허용") && !switchOn("다른 멤버가 내 알람을 스누즈하는 것 허용"))
            assertTrue(has("그룹에 보내려면 스누즈 받기를 허용하세요."), "the whole group needs that consent first")
            assertFalse(has("내 폰과 태블릿 등 내 기기만 멈춰요."), "what a scope means is in the card's help")
            onNodeWithContentDescription("조작 범위 도움말").performScrollTo().performClick()
            waitForIdle()
            assertTrue(has("내 폰과 태블릿 등 내 기기만 멈춰요."))
        }
    }

    @Test fun aConsentTakesTwoStepsAndSaveLeavesItProvisional() = withLocale("ko") {
        val rig = rig()
        val nav = editing()
        app(rig, nav) {
            tapNamed("다른 멤버가 내 알람을 스누즈하는 것 허용")
            assertTrue(has("1/2 위험 확인") && has("다른 멤버가 내 알람을 스누즈해도 될까요?") && has("‘스터디’에만 적용돼요."))
            onNodeWithText("울리는 중에만 적용돼요. 스누즈 중엔 받지 않아요.", substring = true).performClick()
            waitForIdle()
            assertEquals(1, onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Role))
                .fetchSemanticsNodes().count { it.config.getOrNull(SemanticsProperties.Role) == androidx.compose.ui.semantics.Role.Checkbox })
            tap("모두 확인했어요")
            tap("다음")
            assertTrue(has("2/2 최종 확인") && has("‘스터디’에서만 원격 스누즈를 받을게요") && has("평일 07:00") && has("저장한 뒤부터"))
            tap("허용하기")
            assertTrue(has("스누즈 받기는 저장 후 적용돼요."))
            assertTrue(switchOn("다른 멤버가 내 알람을 스누즈하는 것 허용"))
            assertTrue(rig.participation.saves.isEmpty(), "not applied before 저장")
            onNodeWithText("저장").performClick()
            waitForIdle()
            assertTrue(rig.participation.saves.single().second.allowSnooze)
            assertEquals(ConsentState.PROVISIONAL, rig.participation.groups.getValue("g-1").consent[ActionType.SNOOZE])
            assertEquals(listOf(Route.Today), nav.backStack.map { it.route })
            assertTrue(has("예약됨", substring = true))
            nav.push(Route.Edit("g-1"))
            waitForIdle()
            assertTrue(has("동의 승인 대기. 연결 후 다른 기기에 반영돼요."), "the state line")
        }
        // 동의하지 않을래요 or closing at step 2: nothing changes, and it opens at step 1 again.
        val other = rig()
        app(other, editing()) {
            tapNamed("다른 멤버가 내 알람을 스누즈하는 것 허용")
            tap("동의하지 않을래요")
            assertFalse(switchOn("다른 멤버가 내 알람을 스누즈하는 것 허용"))
            tapNamed("다른 멤버가 내 알람을 스누즈하는 것 허용")
            tap("모두 확인했어요")
            tap("다음")
            onNodeWithContentDescription("시트 닫기", substring = true).performClick()
            waitForIdle()
            assertFalse(switchOn("다른 멤버가 내 알람을 스누즈하는 것 허용"))
            tapNamed("다른 멤버가 내 알람을 스누즈하는 것 허용")
            assertTrue(has("1/2 위험 확인") && has("모두 확인했어요"), "a new start, nothing ticked")
        }
    }

    @Test fun turningAConsentOffRevokesAtOnceAndThrowingTheEditAwayKeepsIt() = withLocale("ko") {
        val rig = rig()
        val nav = editing()
        app(rig, nav) {
            tapNamed("다른 멤버가 내 알람을 해제하는 것 허용")
            assertEquals(listOf("g-1" to setOf(ActionType.DISMISS)), rig.participation.revokes, "at the switch, not at 저장")
            assertTrue(has("이 기기에서 철회했어요. 다른 기기는 연결되면 반영돼요."))
            assertTrue(has("이 기기는 차단됐어요. 다른 기기는 연결 전까지 받을 수 있어요."))
            onNodeWithContentDescription("닫기").performClick()
            waitForIdle()
            assertEquals(listOf(Route.Today), nav.backStack.map { it.route }, "nothing left to throw away: the revoke is done")
            assertEquals(ConsentState.REVOKING, rig.participation.groups.getValue("g-1").consent[ActionType.DISMISS])
        }
    }

    @Test fun leavingFromTheEditorSaysTheConsentsWentWithIt() = withLocale("ko") {
        val rig = rig()
        val nav = editing()
        app(rig, nav) {
            tapNamed("내 참여")
            assertTrue(has("참여를 끄고 저장하면 원격 수신도 꺼져요. 다시 참여해도 꺼진 채예요."))
            onNodeWithText("저장").performClick()
            waitForIdle()
            assertEquals(listOf(Route.Today), nav.backStack.map { it.route })
            assertTrue(has("참여와 원격 수신을 껐어요."))
            assertFalse(rig.alarms.state.value!!.single().participating)
        }
    }

    /** A4 review L2: leaving is never held up by a scope change made with it, and the snackbar says that change was dropped. */
    @Test fun leavingWithAScopeChangeSaysOnlyTheLeaveApplied() = withLocale("ko") {
        val rig = rig()
        val nav = editing()
        app(rig, nav) {
            onAllNodes(hasText("그룹 전체") and hasClickAction())[0].performScrollTo().performClick()
            waitForIdle()
            tapNamed("내 참여")
            onNodeWithText("저장").performClick()
            waitForIdle()
            assertEquals(listOf(Route.Today), nav.backStack.map { it.route })
            assertTrue(has("참여를 껐어요 · 원격 해제·스누즈 받기 허용도 철회했어요 · 끄기만 적용했어요(범위·간격 변경은 적용하지 않았어요)"))
            assertEquals(ActionScope.SELF_DEVICES, rig.participation.groups.getValue("g-1").mine.dismissScope)
        }
    }

    @Test fun aChangeOnlyTheServerCanMakeKeepsTheEditorOpen() = withLocale("ko") {
        val rig = rig()
        val nav = editing()
        app(rig, nav) {
            // The dismiss scope's 그룹 전체 (its consent is on); the snooze one is off without its consent.
            onAllNodes(hasText("그룹 전체") and hasClickAction())[0].performScrollTo().performClick()
            waitForIdle()
            assertFalse(has("그룹 전체 = 같은 동의를 켠 참여 멤버만. 모두에게 즉시 전달된다고 보장하지 않아요."), "in the card's help")
            onNodeWithText("저장").performClick()
            waitForIdle()
            assertTrue(has("연결 후 다시 시도하세요."))
            assertEquals(Route.Edit("g-1"), nav.top.route, "the draft stays")
            assertTrue(rig.participation.saves.isEmpty())
            assertEquals(ActionScope.SELF_DEVICES, rig.participation.groups.getValue("g-1").mine.dismissScope)
        }
    }

    @Test fun aRefusedReconsentSaysWhereItStands() = withLocale("ko") {
        val rig = rig(mine = MySettings(optedIn = true))
        app(rig, Navigator.start()) {
            rig.participation.groups["g-1"] = rig.participation.groups.getValue("g-1").let { it.copy(consent = it.consent + (ActionType.SNOOZE to ConsentState.PROVISIONAL), mine = it.mine.allow(ActionType.SNOOZE, true)) }
            runOnIdle { rig.participation.rejectGrant("g-1") }
            waitForIdle()
            // On 오늘: one sentence with 보기, and the card's badge.
            assertTrue(has("‘스터디’ 재동의가 반영되지 않았어요") && has("재동의 미반영"))
            click("보기")
            assertTrue(has("재동의 실패. 꺼짐을 확인하고 다시 동의하세요."), "the editor's state line")
            tapNamed("다른 멤버가 내 알람을 스누즈하는 것 허용")
            tap("모두 확인했어요")
            tap("다음")
            tap("허용하기")
            assertTrue(has("저장하면 다시 요청해요"))
        }
        // On the alarm's result screen the note says it; no snackbar as well (이관 2).
        val onResult = rig(mine = MySettings(optedIn = true))
        app(onResult, Navigator.start().apply { push(Route.Result("g-1")) }) {
            onResult.participation.groups["g-1"] = onResult.participation.groups.getValue("g-1").let { it.copy(consent = it.consent + (ActionType.SNOOZE to ConsentState.PROVISIONAL)) }
            runOnIdle { onResult.participation.rejectGrant("g-1") }
            waitForIdle()
            assertTrue(has("재동의 실패. 꺼짐을 확인하고 다시 동의하세요."))
            assertFalse(has("‘스터디’ 재동의가 반영되지 않았어요"), "one or the other")
        }
    }

    @Test fun theGroupCardSwitchIsMyParticipation() = withLocale("ko") {
        val rig = rig()
        app(rig, Navigator.start()) {
            tapNamed("스터디 내 참여")
            assertTrue(has("참여와 원격 수신을 껐어요."))
            assertFalse(switchOn("스터디 내 참여"))
            assertTrue(has("참여 안 함"))
            click("실행 취소")
            assertTrue(has("참여했어요"), "joining again before it was sent needs no server")
            assertTrue(switchOn("스터디 내 참여"))
            assertFalse(rig.participation.groups.getValue("g-1").mine.allowDismiss, "the consent does not come back")
        }
        val notJoined = rig(study.copy(participating = false, next = null), MySettings(optedIn = false))
        app(notJoined, Navigator.start()) {
            tapNamed("스터디 내 참여")
            assertTrue(has("연결 후 다시 시도하세요."), "joining is the server's write")
            assertFalse(switchOn("스터디 내 참여"))
        }
        val off = rig(study.copy(enabled = false))
        app(off, Navigator.start()) {
            assertFalse(enabled(hasContentDescription("스터디 내 참여")), "a group alarm switched off cannot be joined")
        }
    }

    @Test fun theConsentSheetIsNamedAndUncutAtFontScale2() {
        for (lang in listOf("ko", "en")) withLocale(lang) {
            app(rig(), editing(), fontScale = 2f, height = 7000f) {
                tapNamed(if (lang == "ko") "다른 멤버가 내 알람을 스누즈하는 것 허용" else "Allow other members to snooze my alarm")
                val min = with(density) { 48.dp.toPx() } - 0.5f
                fun check() {
                    onAllNodes(hasClickAction()).fetchSemanticsNodes().forEach {
                        assertTrue(it.accessibleName.isNotBlank(), "$lang unnamed control ${it.config}")
                        assertTrue(it.size.width >= min && it.size.height >= min, "$lang ${it.accessibleName} ${it.size}")
                    }
                }
                check()
                tap(if (lang == "ko") "모두 확인했어요" else "I’ve read all of these")
                tap(if (lang == "ko") "다음" else "Next")
                check()
            }
        }
    }
}
