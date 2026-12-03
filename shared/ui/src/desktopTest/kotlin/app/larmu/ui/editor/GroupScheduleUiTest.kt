package app.larmu.ui.editor

import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.lifecycle.SavedStateHandle
import app.larmu.shared.domain.DraftContent
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.protocol.GroupRole
import app.larmu.ui.ProvideResumedLifecycle
import app.larmu.ui.TestPretendard
import app.larmu.ui.app.LarmuApp
import app.larmu.ui.nav.Navigator
import app.larmu.ui.nav.Route
import app.larmu.ui.platform.AccountPort
import app.larmu.ui.platform.AccountSummary
import app.larmu.ui.platform.SignInResult
import app.larmu.ui.platform.AlarmGroupRef
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.ConnectivityPort
import app.larmu.ui.platform.GroupMember
import app.larmu.ui.platform.GroupSchedulePort
import app.larmu.ui.platform.GroupSummary
import app.larmu.ui.platform.GroupView
import app.larmu.ui.platform.NextRing
import app.larmu.ui.platform.PreviewAlarms
import app.larmu.ui.platform.PreviewEngine
import app.larmu.ui.platform.PreviewGroups
import app.larmu.ui.platform.PreviewParticipation
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.platform.PreviewSchedules
import app.larmu.ui.platform.ScheduleDraft
import app.larmu.ui.platform.ScheduleSave
import app.larmu.ui.platform.previewGroupAlarm
import app.larmu.ui.theme.ThemeMode
import app.larmu.ui.withLocale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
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
import kotlinx.coroutines.launch
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A6 a group's schedule in the editor (design/final `edit` `kindSec`, `draft-note`, `saveDraft`): a new alarm is a group's
 * only for its Owners and Admins (the group picked, nobody joined), an Admin changes a group alarm's schedule and a member
 * cannot, offline the change is kept as a draft (보내기 대기) that the editor then says and can throw away.
 */
@OptIn(ExperimentalTestApi::class)
class GroupScheduleUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    @BeforeTest fun main() = Dispatchers.setMain(Dispatchers.Unconfined)
    @AfterTest fun noMain() = Dispatchers.resetMain()

    private val now = Instant.parse("2026-10-23T22:00:00Z")
    private val clock = object : Clock { override fun now() = now }
    private val me = "00000000-0000-4000-8000-0000000000aa"
    private val familyId = "00000000-0000-4000-8000-00000000f00d"
    private val clubId = "00000000-0000-4000-8000-00000000c1b0"
    private val oldId = "00000000-0000-4000-8000-00000000a7c4"

    private fun view(id: String, name: String, role: GroupRole, archived: Boolean = false) =
        GroupView(GroupSummary(id, name, 1, role, 2, archived = archived), listOf(GroupMember(me, "지윤", role, now, me = true)))

    private val study = AlarmItem("g-1", "스터디", LocalTime(7, 0), WEEKDAYS, "UTC", true, group = AlarmGroupRef(familyId, "우리 가족"), participating = true,
        next = NextRing(Instant.parse("2026-10-26T07:00:00Z")))

    private class Rig(val groups: PreviewGroups, val schedules: PreviewSchedules, val alarms: PreviewAlarms, val participation: PreviewParticipation, signedIn: Boolean) {
        val account = MutableStateFlow(if (signedIn) AccountSummary("acct-1", "지윤") else null)
        val online = MutableStateFlow(true)
    }

    private fun rig(familyRole: GroupRole = GroupRole.ADMIN, signedIn: Boolean = true, views: List<GroupView>? = null): Rig {
        val alarms = PreviewAlarms(listOf(study))
        val all = views ?: listOf(view(familyId, "우리 가족", familyRole), view(clubId, "동아리", GroupRole.MEMBER), view(oldId, "옛 모임", GroupRole.OWNER, archived = true))
        return Rig(PreviewGroups(all, signedIn = signedIn, me = me, clock = clock), PreviewSchedules(), alarms, PreviewParticipation(alarms, listOf(previewGroupAlarm(study))), signedIn)
    }

    private fun app(rig: Rig, nav: Navigator, block: SkikoComposeUiTest.() -> Unit) =
        runSkikoComposeUiTest(size = Size(720f, 2400f), density = Density(2f)) {
            setContent {
                val ports = remember {
                    PreviewPorts(
                        engine = PreviewEngine.withIssues(emptySet(), clock), alarms = rig.alarms, participation = rig.participation, groups = rig.groups,
                        schedules = rig.schedules,
                        account = object : AccountPort {
                            override val account = rig.account
                            override suspend fun signIn(): SignInResult {
                                rig.groups.signedIn = true; rig.groups.refresh(); rig.account.value = AccountSummary("acct-1", "지윤")
                                return SignInResult.Done(emptyList())
                            }
                        },
                        connectivity = object : ConnectivityPort { override val online = rig.online },
                    )
                }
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
    private fun SkikoComposeUiTest.save() { onNodeWithText("저장").performClick(); waitForIdle() }
    private fun SkikoComposeUiTest.name(text: String) {
        onNode(hasSetTextAction() and hasContentDescription("이름")).performScrollTo().performTextReplacement(text)
        waitForIdle()
    }
    /** The radio buttons that choose a kind or a group (not the repeat's quick picks). */
    private fun SkikoComposeUiTest.radios() =
        onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton), useUnmergedTree = false).fetchSemanticsNodes()
            .mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString() } - setOf("한 번", "매일", "평일", "주말")
    private fun SkikoComposeUiTest.editable() = onAllNodes(hasSetTextAction() and hasContentDescription("이름")).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.nameEnabled() =
        onNode(hasSetTextAction() and hasContentDescription("이름")).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Disabled) == null
    private fun editing(id: String? = null) = Navigator.start().apply { push(Route.Edit(id)) }

    @Test fun aNewAlarmIsAGroupsOnlyWhereIAmOwnerOrAdmin() = withLocale("ko") {
        val rig = rig()
        val nav = editing()
        app(rig, nav) {
            tap("그룹")
            assertEquals(listOf("우리 가족"), radios() - setOf("개인", "그룹"), "not where I am a member, not an archived group")
            onNodeWithContentDescription("알람 범위 도움말").performScrollTo().performClick()
            waitForIdle()
            assertTrue(has("참여는 멤버마다 따로 켜요. 만든 사람도 기본은 꺼짐이에요."), "in the section's help")
            onNodeWithText("닫기").performClick()
            waitForIdle()
            assertFalse(has("울림 방식") || has("울릴 기기"), "nobody joined it yet: nothing rings here")
            name("가족 기상")
            save()
            // A new alarm starts at now (22:00 here), not 07:00 (2026-12-02).
            assertEquals(listOf(Triple<String?, String, DraftContent>(null, familyId, DraftContent("가족 기상", ScheduleRule(LocalTime(22, 0), WEEKDAYS, "UTC", LocalDate(2026, 10, 23))))),
                rig.schedules.saved.toList())
            assertEquals(listOf(Route.Today), nav.backStack.map { it.route })
            assertTrue(has("우리 가족에 저장했어요. 울리려면 참여를 켜세요."))
        }
    }

    @Test fun whyAGroupCannotBePicked() = withLocale("ko") {
        app(rig(signedIn = false), editing()) {
            assertTrue(has("그룹 알람은 로그인 후 만들 수 있어요.") && has("계정으로 시작"))
        }
        app(rig(views = listOf(view(clubId, "동아리", GroupRole.MEMBER))), editing()) {
            assertTrue(has("관리자인 그룹이 없어요."))
            tap("그룹")
            assertFalse("동아리" in radios(), "the segment does not switch: no group to pick")
        }
    }

    /** Gemini review of 56ad86d (#4): a new alarm's 계정으로 시작 signs in at once; the editor stays and its group can be picked. */
    @Test fun signingInFromANewAlarmLetsItPickAGroup() = withLocale("ko") {
        val nav = editing()
        app(rig(signedIn = false), nav) {
            tap("계정으로 시작")
            assertFalse(has("그룹 알람은 로그인 후 만들 수 있어요."))
            assertEquals(Route.Edit(), nav.top.route, "the editor stays")
            tap("그룹")
            assertEquals(listOf("우리 가족"), radios() - setOf("개인", "그룹"))
        }
    }

    @Test fun offlineANewGroupAlarmIsKeptAsADraftThatDoesNotRing() = withLocale("ko") {
        val rig = rig()
        rig.schedules.online = false
        val nav = editing()
        app(rig, nav) {
            tap("그룹")
            save()
            val id = rig.schedules.drafts.keys.single()
            assertEquals(listOf(Route.Today, Route.DraftResult(id, isNew = true)), nav.backStack.map { it.route })
            assertTrue(has("서버에 저장되면 울려요."))
        }
    }

    @Test fun anAdminChangesTheScheduleAndAMemberCannot() = withLocale("ko") {
        val rig = rig()
        val nav = editing("g-1")
        app(rig, nav) {
            assertFalse(has("소유자와 관리자만 일정을 바꿀 수 있어요."), "an Admin's schedule is not locked")
            assertTrue(nameEnabled())
            name("가족 스터디")
            save()
            assertEquals(listOf("g-1" to "가족 스터디"), rig.schedules.saved.map { it.first to it.third.title })
            assertEquals(familyId, rig.schedules.saved.single().second)
            assertEquals(listOf(Route.Today), nav.backStack.map { it.route })
        }
        app(rig(familyRole = GroupRole.MEMBER), editing("g-1")) {
            assertTrue(has("소유자와 관리자만 일정을 바꿀 수 있어요."))
            assertTrue(!editable() || !nameEnabled(), "a member's name field is shown, not changed")
        }
    }

    @Test fun offlineAnAdminsChangeIsKeptSaidInTheEditorAndCanBeThrownAway() = withLocale("ko") {
        val rig = rig()
        rig.schedules.online = false
        rig.online.value = false
        val nav = editing("g-1")
        app(rig, nav) {
            assertTrue(has("오프라인에서는 초안만 저장돼요. 확정 일정으로 울려요."))
            name("새벽 스터디")
            save()
            assertEquals(listOf(Route.Today, Route.DraftResult("g-1", isNew = false)), nav.backStack.map { it.route })
            assertTrue(has("확정 일정 07:00으로 울려요."), "the confirmed schedule keeps ringing")
            assertTrue(rig.schedules.saved.isEmpty())
            nav.push(Route.Edit("g-1"))
            waitForIdle()
            assertTrue(has("확정 일정 07:00으로 울려요.") && has("초안 버리기"), "a kept draft: what still rings, and the way to drop it")
            assertTrue(has("새벽 스터디"), "the editor starts from the kept draft")
            tap("초안 버리기")
            assertTrue(has("초안을 버렸어요."))
            assertTrue(rig.schedules.drafts.isEmpty() && has("스터디"))
            assertFalse(has("확정 일정 07:00으로 울려요.") || has("초안 버리기"))
        }
    }

    @Test fun aRefusedDraftSaysSoAndTheConfirmedScheduleKeepsRinging() = withLocale("ko") {
        val rig = rig(familyRole = GroupRole.MEMBER)
        rig.schedules.drafts["g-1"] = ScheduleDraft(DraftContent("바뀐 스터디", ScheduleRule(LocalTime(6, 30), WEEKDAYS, "UTC", LocalDate(2026, 10, 1))), 3, rejected = true)
        app(rig, editing("g-1")) {
            assertTrue(has("권한이 없어 전송하지 못했어요. 초안은 보관했어요.") && has("확정 일정 07:00으로 울려요."))
            assertTrue(has("초안 버리기"))
        }
    }

    /** DraftPolicy.reedit: a kept draft edited again goes out on its own base, so a newer confirmed schedule is compared (409). */
    @Test fun aKeptDraftIsSentAgainOnItsOwnBase() {
        val bases = mutableListOf<Long>()
        val schedules = object : GroupSchedulePort {
            override suspend fun draft(alarmId: String) = ScheduleDraft(DraftContent("스터디", ScheduleRule(LocalTime(6, 30), WEEKDAYS, "UTC", LocalDate(2026, 10, 1))), 2, rejected = false)
            override suspend fun save(alarmId: String?, groupId: String, content: DraftContent, baseRevision: Long, base: DraftContent?): ScheduleSave {
                bases += baseRevision
                return ScheduleSave.Drafted(alarmId!!, isNew = false)
            }
            override suspend fun dropDraft(alarmId: String) = true
        }
        val model = GroupEditorViewModel(rig().participation, "g-1", SavedStateHandle(), schedules, clock)
        assertEquals(LocalTime(6, 30), model.schedule.value?.time, "it starts from the kept draft")
        model.updateSchedule { it.copy(title = "새벽 스터디") }
        model.save("알람")
        assertEquals(listOf(2L), bases, "the draft's base (2), not the confirmed revision (3)")
    }

    /**
     * A6 review High-1: one 저장 keeps all it was asked to or nothing. Offline, a schedule change with a change of mine the
     * server must make (the snooze length) keeps neither — the editor stays with both and says why; with only what applies
     * here (how it rings) the draft is kept, said, and known to the editor at once (its base too).
     */
    @Test fun offlineASaveKeepsBothOrNeither() = withLocale("ko") {
        val rig = rig()
        rig.schedules.online = false
        rig.online.value = false
        val nav = editing("g-1")
        app(rig, nav) {
            name("새벽 스터디")
            tap("10분")
            save()
            assertTrue(rig.schedules.drafts.isEmpty(), "no draft kept when my part cannot be saved")
            assertTrue(rig.participation.saves.isEmpty())
            assertEquals(Route.Edit("g-1"), nav.top.route, "the editor stays with both changes")
            assertTrue(has("초안을 저장하지 못했어요. 연결 후 다시 저장하세요."))
            mainClock.advanceTimeBy(4_000) // that snackbar goes first: it takes the taps on it (DI-07), and 5분 scrolls in under it
            tap("5분")
            tap("진동")
            save()
            assertEquals(listOf("새벽 스터디"), rig.schedules.drafts.values.map { it.content.title })
            assertEquals(listOf(Route.Today, Route.DraftResult("g-1", isNew = false)), nav.backStack.map { it.route })
        }
    }

    @Test fun aDraftKeptFromTheEditorIsKnownToItAtOnceWithItsBase() {
        val schedules = PreviewSchedules(online = false)
        val model = GroupEditorViewModel(rig().participation, "g-1", SavedStateHandle(), schedules, clock)
        model.updateSchedule { it.copy(title = "새벽 스터디") }
        model.save("알람")
        assertEquals(3L, model.kept.value?.baseRevision, "the editor knows the draft it kept, on the confirmed revision 3")
        model.updateSchedule { it.copy(title = "새벽 스터디 2") }
        model.save("알람")
        assertEquals(listOf(3L), schedules.drafts.values.map { it.baseRevision }, "re-edited on the same base")
        assertEquals("새벽 스터디 2", schedules.drafts.values.single().content.title)
    }

    /** A6 review L6: an Admin who has not joined saves the schedule — 저장했어요 · 참여를 켜야…, not 예약 꺼짐. */
    @Test fun anAdminWhoHasNotJoinedIsToldItRingsOnlyOnceJoined() = withLocale("ko") {
        val alarms = PreviewAlarms(listOf(study.copy(participating = false, next = null)))
        val off = previewGroupAlarm(study.copy(participating = false))
        val base = rig()
        val rig = Rig(base.groups, base.schedules, alarms, PreviewParticipation(alarms, listOf(off)), signedIn = true)
        val nav = editing("g-1")
        app(rig, nav) {
            name("가족 스터디")
            save()
            assertEquals(listOf(Route.Today), nav.backStack.map { it.route })
            assertTrue(has("울리려면 참여를 켜세요."))
            assertFalse(has("꺼진 채로 저장했어요."))
        }
    }

    /** I3-5: the schedule changed on the server first (409): the editor hands over to the comparison, no draft kept. */
    @Test fun aScheduleThatChangedFirstOpensItsComparison() {
        val schedules = PreviewSchedules().also { it.conflicted += "g-1" }
        val model = GroupEditorViewModel(rig().participation, "g-1", SavedStateHandle(), schedules, clock)
        val seen = mutableListOf<GroupEditorViewModel.Outcome>()
        val watching = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).launch { model.events.collect { seen += it } }
        model.updateSchedule { it.copy(title = "새벽 스터디") }
        model.save("알람")
        watching.cancel()
        assertEquals(listOf<GroupEditorViewModel.Outcome>(GroupEditorViewModel.Outcome.Conflict("g-1")), seen)
        assertEquals(null, model.kept.value)
        assertTrue(schedules.drafts.isEmpty())
    }
}
