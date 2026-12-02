package app.larmu.ui.today

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Density
import app.larmu.shared.domain.WeekdaySet
import app.larmu.shared.protocol.GroupRole
import app.larmu.ui.ProvideResumedLifecycle
import app.larmu.ui.TestPretendard
import app.larmu.ui.app.LarmuApp
import app.larmu.ui.nav.Navigator
import app.larmu.ui.platform.AlarmGroupRef
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.AlarmsPort
import app.larmu.ui.platform.GroupsPort
import app.larmu.ui.nav.Route
import app.larmu.ui.platform.BackPort
import app.larmu.ui.platform.BackProgress
import app.larmu.ui.platform.ConnectivityPort
import app.larmu.ui.platform.GroupMember
import app.larmu.ui.platform.GroupSummary
import app.larmu.ui.platform.GroupView
import app.larmu.ui.platform.NextRing
import app.larmu.ui.platform.PreviewAlarms
import app.larmu.ui.platform.PreviewEngine
import app.larmu.ui.platform.PreviewGroups
import app.larmu.ui.platform.PreviewParticipation
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.platform.PreviewSchedules
import app.larmu.ui.platform.previewGroupAlarm
import app.larmu.ui.theme.ThemeMode
import app.larmu.ui.withLocale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.Clock
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 2026-12-02: deleting from 오늘 — a long press selects (the bar: how many, 전체 선택, 삭제, ✕; back ends it), a swipe deletes one
 * (across only, never from the back edge), personal ones at once with 실행 취소 that makes them again, group ones only by their
 * Owners and Admins after a dialog and online, a member's not at all.
 */
@OptIn(ExperimentalTestApi::class)
class TodayDeleteUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    @BeforeTest fun main() = Dispatchers.setMain(Dispatchers.Unconfined)
    @AfterTest fun noMain() = Dispatchers.resetMain()

    private val now = Instant.parse("2026-10-23T22:00:00Z")
    private val clock = object : Clock { override fun now() = now }
    private val me = "00000000-0000-4000-8000-0000000000aa"
    private val familyId = "00000000-0000-4000-8000-00000000f00d"
    private val clubId = "00000000-0000-4000-8000-00000000c1b0"

    private val work = AlarmItem("a-work", "출근 준비", LocalTime(7, 30), WeekdaySet.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY),
        "UTC", enabled = true, next = NextRing(Instant.parse("2026-10-26T07:30:00Z")))
    private val gym = AlarmItem("a-gym", "Gym", LocalTime(6, 0), WeekdaySet.NONE, "UTC", enabled = true, next = NextRing(Instant.parse("2026-10-24T06:00:00Z")))
    private val camp = AlarmItem("g-camp", "캠프", LocalTime(8, 0), WeekdaySet.EVERY_DAY, "UTC", enabled = true, group = AlarmGroupRef(familyId, "우리 가족"),
        participating = true, next = NextRing(Instant.parse("2026-10-24T08:00:00Z")))
    private val club = AlarmItem("g-club", "동아리 모임", LocalTime(9, 0), WeekdaySet.EVERY_DAY, "UTC", enabled = true, group = AlarmGroupRef(clubId, "동아리"),
        participating = true, next = NextRing(Instant.parse("2026-10-24T09:00:00Z")))

    private fun view(id: String, name: String, role: GroupRole) =
        GroupView(GroupSummary(id, name, 1, role, 2), listOf(GroupMember(me, "지윤", role, now, me = true)))

    /** Back as Android hands it out: the last enabled handler composed gets it; none enabled, the system takes it (false). */
    private class DispatcherBack : BackPort {
        private class Callback(var enabled: Boolean, var back: () -> Unit)
        private val callbacks = mutableListOf<Callback>()

        @Composable override fun Handler(enabled: Boolean, onBack: () -> Unit) = register(enabled, onBack)
        @Composable override fun PredictiveHandler(enabled: Boolean, onProgress: (BackProgress) -> Unit, onCancel: () -> Unit, onBack: () -> Unit) = register(enabled, onBack)

        @Composable
        private fun register(enabled: Boolean, back: () -> Unit) {
            val cb = remember { Callback(enabled, back) }
            SideEffect { cb.enabled = enabled; cb.back = back }
            DisposableEffect(cb) { callbacks += cb; onDispose { callbacks -= cb } }
        }

        fun back(): Boolean = callbacks.lastOrNull { it.enabled }?.let { it.back(); true } ?: false
    }

    private class Rig(val alarms: PreviewAlarms, val schedules: PreviewSchedules, val groups: PreviewGroups, val online: MutableStateFlow<Boolean>, val back: DispatcherBack)

    private fun today(
        items: List<AlarmItem>,
        online: Boolean = true,
        reduceMotion: Boolean = false,
        nav: Navigator = Navigator.start(),
        groupsPort: (PreviewGroups) -> GroupsPort = { it },
        alarmsPort: (PreviewAlarms) -> AlarmsPort = { it },
        block: SkikoComposeUiTest.(Rig) -> Unit,
    ) {
        val alarms = PreviewAlarms(items)
        val rig = Rig(alarms, PreviewSchedules(alarms = alarms), PreviewGroups(listOf(view(familyId, "우리 가족", GroupRole.ADMIN), view(clubId, "동아리", GroupRole.MEMBER)), me = me, clock = clock),
            MutableStateFlow(online), DispatcherBack())
        runSkikoComposeUiTest(size = Size(720f, 3000f), density = Density(2f)) {
            setContent {
                val ports = remember {
                    PreviewPorts(
                        engine = PreviewEngine.withIssues(emptySet(), clock), alarms = alarmsPort(alarms),
                        participation = PreviewParticipation(alarms, items.filter { it.group != null }.map { previewGroupAlarm(it) }),
                        groups = groupsPort(rig.groups), schedules = rig.schedules, back = rig.back,
                        connectivity = object : ConnectivityPort { override val online = rig.online },
                    )
                }
                ProvideResumedLifecycle {
                    LarmuApp(ports, ThemeMode.FOLLOW_SKY, reduceMotion = reduceMotion, navigator = nav, clock = clock, zone = { TimeZone.of("UTC") }, fontFamily = TestPretendard)
                }
            }
            waitForIdle()
            block(rig)
        }
    }

    private fun SkikoComposeUiTest.has(text: String) = onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun SkikoComposeUiTest.ids(rig: Rig) = rig.alarms.state.value!!.map { it.id }
    /** A card by its TalkBack name: “…, {name}, … 편집” (selecting: without 편집). */
    private fun SkikoComposeUiTest.card(name: String): SemanticsNode =
        onAllNodes(SemanticsMatcher("card $name") { n -> n.config.getOrNull(SemanticsProperties.ContentDescription)?.any { ", $name, " in it } == true })
            .fetchSemanticsNodes().single()
    private fun SkikoComposeUiTest.checks() = onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)).fetchSemanticsNodes()
    private fun SkikoComposeUiTest.switches() = onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).fetchSemanticsNodes()
    private fun SkikoComposeUiTest.longPress(name: String) {
        onNode(SemanticsMatcher("id") { it.id == card(name).id }).performTouchInput { longClick() }
        waitForIdle()
    }
    private fun SkikoComposeUiTest.tapCard(name: String) {
        onNode(SemanticsMatcher("id") { it.id == card(name).id }).performClick()
        waitForIdle()
    }
    /** A horizontal drag on [name]'s card from [fromX] (window px; default its middle) by [dx] px, [dy] px down. */
    private fun SkikoComposeUiTest.drag(name: String, dx: Float, dy: Float = 0f, fromX: Float? = null, millis: Long = 300) {
        val b = card(name).boundsInRoot
        val start = Offset(fromX ?: b.center.x, b.center.y)
        onRoot().performTouchInput { swipe(start, Offset(start.x + dx, start.y + dy), millis) }
        waitForIdle()
    }
    private fun SkikoComposeUiTest.noDots() = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes()
        .flatMap { it.config[SemanticsProperties.Text] }.forEach { assertFalse("·" in it.text, "dot in “${it.text}”") }

    @Test fun aLongPressSelectsAndTheBarCountsSelectsAllDeletesAndUndoes() = withLocale("ko") {
        today(listOf(work, gym, camp, club)) { rig ->
            longPress("출근 준비")
            assertTrue(has("1개 선택"), "the bar says how many")
            assertTrue(switches().isEmpty(), "selecting: checks take the switches' place")
            assertEquals(4, checks().size, "every card is a check, the member's one inert")
            assertEquals(ToggleableState.On, card("출근 준비").config[SemanticsProperties.ToggleableState])
            assertNotNull(card("동아리 모임").config.getOrNull(SemanticsProperties.Disabled), "a member's group alarm cannot be selected")
            tapCard("동아리 모임")
            assertTrue(has("1개 선택"))
            tapCard("Gym")
            assertTrue(has("2개 선택"))
            tapCard("Gym")
            assertTrue(has("1개 선택"), "a tap takes it out again")
            onNodeWithText("전체 선택").performClick(); waitForIdle()
            assertTrue(has("3개 선택") && has("전체 해제"), "all I may delete: personal two and the group I admin")
            onNodeWithText("전체 해제").performClick(); waitForIdle()
            assertTrue(has("0개 선택"), "still selecting, none selected")
            tapCard("출근 준비"); tapCard("Gym")
            noDots()
            onNodeWithText("삭제").performClick(); waitForIdle()
            assertEquals(listOf("g-camp", "g-club"), ids(rig), "personal only: at once, no dialog")
            assertFalse(has("2개 선택"), "the bar is gone with the selection")
            assertTrue(has("2개를 삭제했어요") && has("실행 취소"))
            onNodeWithText("실행 취소").performClick(); waitForIdle()
            val back = rig.alarms.state.value!!.filter { it.group == null }
            assertEquals(setOf("출근 준비", "Gym"), back.map { it.title }.toSet(), "made again as they were")
            assertTrue(back.none { it.id == "a-work" || it.id == "a-gym" }, "as new alarms: the deleted ones keep their tombstones")
            assertEquals(listOf(null, null), rig.alarms.saved.map { it.alarmId }, "saved as new, so a signed-in device moves them to the account")
            assertEquals(listOf(work.time, gym.time).toSet(), rig.alarms.saved.map { it.rule.localTime }.toSet())
        }
    }

    @Test fun backOrTheCloseEndsSelectingBeforeAnythingElse() = withLocale("ko") {
        today(listOf(work, gym)) { rig ->
            assertFalse(runOnUiThread { rig.back.back() }, "오늘 at rest: back is the system's")
            longPress("Gym")
            assertTrue(has("1개 선택"))
            assertTrue(runOnUiThread { rig.back.back() }, "selecting: back is the screen's")
            waitForIdle()
            assertFalse(has("1개 선택"))
            assertEquals(2, switches().size, "the switches are back")
            assertEquals(listOf("a-work", "a-gym"), ids(rig), "nothing deleted")
            longPress("Gym")
            onNodeWithContentDescription("선택 끝내기").performClick(); waitForIdle()
            assertFalse(has("1개 선택"))
        }
    }

    @Test fun aSwipeEitherWayDeletesAPersonalAlarmWithUndoAShortOneSpringsBack() = withLocale("ko") {
        today(listOf(work, gym)) { rig ->
            val width = card("Gym").boundsInRoot.width
            drag("Gym", -width * 0.25f, millis = 600)
            assertEquals(listOf("a-work", "a-gym"), ids(rig), "a quarter, slowly: back in its place")
            drag("Gym", -width * 0.6f)
            assertEquals(listOf("a-work"), ids(rig))
            assertTrue(has("삭제했어요") && has("실행 취소"))
            onNodeWithText("실행 취소").performClick(); waitForIdle()
            assertEquals(listOf("출근 준비", "Gym"), rig.alarms.state.value!!.map { it.title })
            drag("출근 준비", width * 0.6f)
            assertFalse(rig.alarms.state.value!!.any { it.title == "출근 준비" }, "to the right as well")
        }
    }

    @Test fun aSteepDragScrollsAndADragFromTheEdgeIsTheBackGestures() = withLocale("ko") {
        today(listOf(work, gym)) { rig ->
            val b = card("Gym").boundsInRoot
            drag("Gym", b.width * 0.5f, dy = b.width * 0.5f)
            assertEquals(listOf("a-work", "a-gym"), ids(rig), "45°: the list's, not a swipe")
            // The card starts 20 dp in (40 px); the back edge is 24 dp (48 px) from the window's side.
            drag("Gym", b.width * 0.6f, fromX = 44f)
            assertEquals(listOf("a-work", "a-gym"), ids(rig), "from the left edge: back, not delete")
            val right = onRoot().fetchSemanticsNode().boundsInRoot.width
            drag("Gym", -b.width * 0.6f, fromX = right - 44f)
            assertEquals(listOf("a-work", "a-gym"), ids(rig), "from the right edge either")
            drag("Gym", b.width * 0.6f, fromX = 60f)
            assertEquals(listOf("a-work"), ids(rig), "just past the edge it is the card's")
        }
    }

    @Test fun aGroupAlarmAsksItsAdminIsNeverUndoneAndNeedsAConnection() = withLocale("ko") {
        today(listOf(work, camp), online = false) { rig ->
            val width = card("캠프").boundsInRoot.width
            drag("캠프", -width * 0.6f)
            assertTrue(has("연결된 뒤 삭제할 수 있어요"), "offline: why, nothing asked")
            assertFalse(has("‘캠프’을 삭제할까요?"))
            assertEquals(listOf("a-work", "g-camp"), ids(rig))
            mainClock.advanceTimeBy(4_000); waitForIdle() // that snackbar's time
            assertFalse(has("연결된 뒤 삭제할 수 있어요"))
            rig.online.value = true
            drag("캠프", -width * 0.6f)
            assertTrue(has("‘캠프’을 삭제할까요?") && has("그룹 알람은 모든 멤버에게서 사라져요."))
            assertEquals(listOf("a-work", "g-camp"), ids(rig), "the card springs back while it asks")
            onNodeWithText("취소").performClick(); waitForIdle()
            assertEquals(listOf("a-work", "g-camp"), ids(rig))
            drag("캠프", -width * 0.6f)
            onNode(hasText("삭제") and SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)).performClick(); waitForIdle()
            assertEquals(listOf("g-camp"), rig.schedules.deleted, "deleted on the server, for every member")
            assertEquals(listOf("a-work"), ids(rig))
            assertTrue(has("삭제했어요"))
            assertFalse(has("실행 취소"), "a group deletion is not undone")
        }
    }

    @Test fun aMembersGroupAlarmCannotBeSwipedSelectedOrDeletedByTalkBack() = withLocale("ko") {
        today(listOf(work, club)) { rig ->
            val node = card("동아리 모임")
            assertNull(node.config.getOrNull(SemanticsActions.CustomActions), "no 삭제 action")
            assertNull(node.config.getOrNull(SemanticsActions.OnLongClick), "no 선택 action")
            drag("동아리 모임", -node.boundsInRoot.width * 0.6f)
            assertEquals(listOf("a-work", "g-club"), ids(rig), "not swiped away")
            assertTrue(rig.schedules.deleted.isEmpty())
            longPress("동아리 모임")
            assertFalse(has("1개 선택") || has("0개 선택"), "a long press does not select it")
        }
    }

    @Test fun talkBackHasDeleteAndSelectInsteadOfTheGestures() = withLocale("ko") {
        today(listOf(work, gym)) { rig ->
            val node = card("Gym")
            assertEquals("선택", node.config[SemanticsActions.OnLongClick].label)
            val actions = node.config[SemanticsActions.CustomActions]
            assertEquals(listOf("삭제"), actions.map { it.label })
            runOnUiThread { actions.single().action() }
            waitForIdle()
            assertEquals(listOf("a-work"), ids(rig))
            assertTrue(has("삭제했어요"))
            onNode(SemanticsMatcher("id") { it.id == card("출근 준비").id }).performSemanticsAction(SemanticsActions.OnLongClick)
            waitForIdle()
            assertTrue(has("1개 선택"))
            assertEquals("오전 7시 30분, 출근 준비, 평일", card("출근 준비").config[SemanticsProperties.ContentDescription].single(), "selecting: no 편집 in its name")
        }
    }

    @Test fun aMixedSelectionAsksOnceAndDeletesBothWithNoUndo() = withLocale("ko") {
        today(listOf(work, gym, camp)) { rig ->
            longPress("Gym")
            tapCard("캠프")
            assertTrue(has("2개 선택"))
            onNodeWithText("삭제").performClick(); waitForIdle()
            assertTrue(has("2개를 삭제할까요?"), "one dialog for all")
            assertTrue(has("2개 선택"), "still selecting until it is answered")
            onNode(hasText("삭제") and SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick) and SemanticsMatcher("in the dialog") { n ->
                n.boundsInRoot.top > 400f
            }).performClick()
            waitForIdle()
            assertEquals(listOf("a-work"), ids(rig))
            assertEquals(listOf("g-camp"), rig.schedules.deleted)
            assertTrue(has("2개를 삭제했어요"))
            assertFalse(has("실행 취소"), "never an undo that brings back only part of it")
        }
    }

    /** Review High 1: my roles come from the server, after the list: once they do, the admin's group card can be swiped and selected. */
    @Test fun rolesThatComeAfterTheListMakeTheGroupCardDeletable() = withLocale("ko") {
        val late = MutableStateFlow<List<GroupSummary>?>(null)
        today(listOf(work, camp), groupsPort = { g -> object : GroupsPort by g { override val groups = late } }) { rig ->
            assertNull(card("캠프").config.getOrNull(SemanticsActions.CustomActions), "roles not read yet: not deletable")
            drag("캠프", -card("캠프").boundsInRoot.width * 0.6f)
            assertFalse(has("‘캠프’을 삭제할까요?"))
            late.value = rig.groups.groups.value
            waitForIdle()
            assertEquals(listOf("삭제"), card("캠프").config[SemanticsActions.CustomActions].map { it.label }, "the card follows my roles")
            assertEquals("선택", card("캠프").config[SemanticsActions.OnLongClick].label)
            drag("캠프", -card("캠프").boundsInRoot.width * 0.6f)
            assertTrue(has("‘캠프’을 삭제할까요?"))
        }
    }

    /** Review High 3: a group alarm the server did not delete stops the rest — the personal one is not gone with no undo. */
    @Test fun aGroupDeletionThatFailsStopsTheMixedOneAndKeepsItSelected() = withLocale("ko") {
        today(listOf(work, gym, camp)) { rig ->
            longPress("Gym")
            tapCard("캠프")
            onNodeWithText("삭제").performClick(); waitForIdle()
            assertTrue(has("2개를 삭제할까요?"))
            rig.schedules.online = false // the connection went while the dialog was up
            onNode(hasText("삭제") and SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick) and SemanticsMatcher("in the dialog") { it.boundsInRoot.top > 400f }).performClick()
            waitForIdle()
            assertEquals(listOf("a-work", "a-gym", "g-camp"), ids(rig), "nothing deleted")
            assertTrue(has("연결된 뒤 삭제할 수 있어요"))
            assertFalse(has("0개를 삭제했어요") || has("삭제했어요"))
            assertTrue(has("2개 선택"), "still selected, to try again or leave the group one out")
        }
    }

    /** Review Medium 5: another screen on top drops a deletion still asking. */
    @Test fun leavingTheScreenDropsTheDialog() = withLocale("ko") {
        val nav = Navigator.start()
        today(listOf(work, camp), nav = nav) { rig ->
            drag("캠프", -card("캠프").boundsInRoot.width * 0.6f)
            assertTrue(has("‘캠프’을 삭제할까요?"))
            runOnUiThread { nav.push(Route.Settings) }
            waitForIdle()
            assertFalse(has("‘캠프’을 삭제할까요?"))
            runOnUiThread { nav.back() }
            waitForIdle()
            assertFalse(has("‘캠프’을 삭제할까요?"), "not back with the screen either")
            assertEquals(listOf("a-work", "g-camp"), ids(rig))
        }
    }

    /** Review Medium 6: a deletion the engine refused brings the card back; an undo that could not make it again says so. */
    @Test fun aRefusedDeletionComesBackAndAFailedUndoSaysSo() = withLocale("ko") {
        var refuse = true
        var undoFails = false
        today(listOf(work, gym), alarmsPort = { a ->
            object : AlarmsPort by a {
                override suspend fun delete(alarmId: String) = if (refuse) false else a.delete(alarmId)
                override suspend fun savePersonal(edit: app.larmu.ui.platform.AlarmEdit) = if (undoFails) null else a.savePersonal(edit)
            }
        }) { rig ->
            drag("Gym", -card("Gym").boundsInRoot.width * 0.6f)
            assertTrue(has("변경 실패. 다시 시도하세요."))
            mainClock.advanceTimeBy(4_000); waitForIdle()
            assertEquals(listOf("a-work", "a-gym"), ids(rig))
            assertTrue(onAllNodes(SemanticsMatcher("card Gym") { n -> n.config.getOrNull(SemanticsProperties.ContentDescription)?.any { ", Gym, " in it } == true })
                .fetchSemanticsNodes().isNotEmpty(), "the card is back in the list")
            refuse = false
            undoFails = true
            drag("Gym", -card("Gym").boundsInRoot.width * 0.6f)
            assertEquals(listOf("a-work"), ids(rig))
            onNodeWithText("실행 취소").performClick(); waitForIdle()
            assertTrue(has("되돌리지 못했어요"))
            assertEquals(listOf("a-work"), ids(rig))
        }
    }

    /** Review Low 8: two swipes in a row share one snackbar, and its undo brings both back. */
    @Test fun twoSwipesInARowShareOneUndo() = withLocale("ko") {
        val nap = AlarmItem("a-nap", "낮잠", LocalTime(14, 0), WeekdaySet.EVERY_DAY, "UTC", enabled = false)
        today(listOf(work, gym, nap)) { rig ->
            val width = card("Gym").boundsInRoot.width
            drag("Gym", -width * 0.6f)
            assertTrue(has("삭제했어요"))
            drag("출근 준비", -width * 0.6f)
            assertEquals(listOf("a-nap"), ids(rig))
            assertTrue(has("2개를 삭제했어요"), "one snackbar for both")
            assertEquals(1, onAllNodes(hasText("실행 취소")).fetchSemanticsNodes().size)
            onNodeWithText("실행 취소").performClick(); waitForIdle()
            assertEquals(setOf("낮잠", "출근 준비", "Gym"), rig.alarms.state.value!!.map { it.title }.toSet(), "both made again")
        }
    }
}
