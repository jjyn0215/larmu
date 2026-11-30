package app.larmu.ui.app

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import app.larmu.shared.domain.WeekdaySet
import app.larmu.shared.protocol.GroupRole
import app.larmu.ui.ProvideResumedLifecycle
import app.larmu.ui.TestPretendard
import app.larmu.ui.editor.WEEKDAYS
import app.larmu.ui.nav.LocalSharedTransitionScope
import app.larmu.ui.nav.Navigator
import app.larmu.ui.nav.Route
import app.larmu.ui.platform.AccountPort
import app.larmu.ui.platform.AccountSummary
import app.larmu.ui.platform.AlarmGroupRef
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.AlarmsPort
import app.larmu.ui.platform.GroupMember
import app.larmu.ui.platform.GroupSummary
import app.larmu.ui.platform.GroupView
import app.larmu.ui.platform.GroupsPort
import app.larmu.ui.platform.NextRing
import app.larmu.ui.platform.ParticipationPort
import app.larmu.ui.platform.PreviewAlarms
import app.larmu.ui.platform.PreviewEngine
import app.larmu.ui.platform.PreviewGroups
import app.larmu.ui.platform.PreviewParticipation
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.platform.previewGroupAlarm
import app.larmu.ui.theme.LocalSky
import app.larmu.ui.theme.SkyStage
import app.larmu.ui.theme.ThemeMode
import app.larmu.ui.withLocale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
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
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days

/**
 * The design's shared elements on the app's own screens (main.js `shareOf`, 2026-11-30 decisions; review round 2): a card's or
 * a group row's time becomes the editor's and back, 함께's orb the group's and back — also when the screen's read lands in the
 * middle of the change — and the FAB becomes the new alarm's dial one way only. Whether a morph runs is read from the shared
 * transition scope the app is given.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalSharedTransitionApi::class)
class SharedElementsUiTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    // collectAsStateWithLifecycle and viewModelScope run on Main; the skiko test host has none.
    @BeforeTest fun main() = Dispatchers.setMain(Dispatchers.Unconfined)
    @AfterTest fun noMain() = Dispatchers.resetMain()

    private val now = Instant.parse("2026-10-23T22:00:00Z")
    private val clock = object : Clock { override fun now() = now }
    private val me = "00000000-0000-4000-8000-0000000000aa"
    private val familyId = "00000000-0000-4000-8000-00000000f00d"
    private val wake = AlarmItem("a-1", "출근 준비", LocalTime(7, 30), WeekdaySet.EVERY_DAY, "UTC", true, next = NextRing(Instant.parse("2026-10-24T07:30:00Z")))
    private val study = AlarmItem("g-1", "스터디", LocalTime(6, 0), WEEKDAYS, "UTC", true, group = AlarmGroupRef(familyId, "우리 가족"), participating = true,
        next = NextRing(Instant.parse("2026-10-26T06:00:00Z")))
    private val family = GroupView(
        GroupSummary(familyId, "우리 가족", 2, GroupRole.MEMBER, 2),
        listOf(GroupMember(me, "지윤", GroupRole.MEMBER, now - 30.days, me = true), GroupMember("00000000-0000-4000-8000-0000000000b1", "민준", GroupRole.OWNER, now - 20.days)),
    )

    /** Holds a read back until [open]: the screen that asked is still loading meanwhile. Open from the start. */
    private class Gate {
        private var latch = CompletableDeferred(Unit)
        fun close() { latch = CompletableDeferred() }
        fun open() { latch.complete(Unit) }
        suspend fun <T> pass(read: suspend () -> T): T { latch.await(); return read() }
    }

    private class Rig(alarms: List<AlarmItem>, groups: List<GroupView>, me: String, clock: Clock) {
        val alarmReads = Gate()
        val groupReads = Gate()
        val groupAlarmReads = Gate()
        private val list = PreviewAlarms(alarms)
        private val preview = PreviewGroups(groups, me = me, clock = clock)
        private val joined = PreviewParticipation(list, alarms.filter { it.group != null }.map { previewGroupAlarm(it) })
        val alarms: AlarmsPort = object : AlarmsPort by list {
            override suspend fun editable(alarmId: String) = alarmReads.pass { list.editable(alarmId) }
        }
        val groups: GroupsPort = object : GroupsPort by preview {
            override suspend fun group(groupId: String) = groupReads.pass { preview.group(groupId) }
        }
        val participation: ParticipationPort = object : ParticipationPort by joined {
            override suspend fun groupAlarm(alarmId: String) = groupAlarmReads.pass { joined.groupAlarm(alarmId) }
        }
        val account = MutableStateFlow<AccountSummary?>(AccountSummary("acct-1", "지윤"))
    }

    private fun rig() = Rig(listOf(wake, study), listOf(family), me, clock)

    private fun app(rig: Rig, nav: Navigator, inTheme: @androidx.compose.runtime.Composable () -> Unit = {}, block: SkikoComposeUiTest.(active: () -> Boolean) -> Unit) =
        runSkikoComposeUiTest(size = Size(720f, 2000f), density = Density(2f)) {
            var scope: SharedTransitionScope? = null
            setContent {
                val ports = remember {
                    PreviewPorts(engine = PreviewEngine.withIssues(emptySet(), clock), alarms = rig.alarms, groups = rig.groups, participation = rig.participation,
                        account = object : AccountPort { override val account = rig.account })
                }
                SharedTransitionLayout {
                    scope = this
                    CompositionLocalProvider(LocalSharedTransitionScope provides this) {
                        ProvideResumedLifecycle {
                            LarmuApp(ports, ThemeMode.FOLLOW_SKY, reduceMotion = false, navigator = nav, clock = clock, zone = { TimeZone.UTC }, fontFamily = TestPretendard, inTheme = inTheme)
                        }
                    }
                }
            }
            waitForIdle()
            block { scope?.isTransitionActive == true }
        }

    private fun SkikoComposeUiTest.has(text: String) = onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun SkikoComposeUiTest.settle() {
        mainClock.autoAdvance = true
        waitForIdle()
    }

    /** Whether a morph runs [at] ms after [change]; then it settles. */
    private fun SkikoComposeUiTest.midway(active: () -> Boolean, at: Long = 96, change: () -> Unit): Boolean {
        mainClock.autoAdvance = false
        runOnUiThread(change)
        mainClock.advanceTimeBy(at)
        val now = active()
        settle()
        return now
    }

    /**
     * Opens [route] while its screen's read is held, lets the read land [landsAt] ms in, and says whether the morph ran before
     * and after it landed (one node from the first frame: only its content changes when the data comes).
     */
    private fun SkikoComposeUiTest.openWhileReading(gate: Gate, active: () -> Boolean, nav: Navigator, route: Route, landsAt: Long = 64): Pair<Boolean, Boolean> {
        gate.close()
        mainClock.autoAdvance = false
        runOnUiThread { nav.push(route) }
        mainClock.advanceTimeBy(landsAt - 16)
        val before = active()
        runOnUiThread { gate.open() }
        mainClock.advanceTimeBy(160) // the shared spring is 392 ms: well inside it
        val after = active()
        settle()
        assertEquals(route, nav.top.route)
        return before to after
    }

    /** Review round 2 [High]: the draft is read while the card's time becomes the editor's; then back to the card. */
    @Test fun aCardsTimeBecomesTheEditorsWhileTheDraftIsReadAndGoesBack() = withLocale("ko") {
        val rig = rig()
        val nav = Navigator.start()
        app(rig, nav) { active ->
            val (before, after) = openWhileReading(rig.alarmReads, active, nav, Route.Edit(wake.id))
            assertTrue(before, "the card's time morphs from the first frames: the editor draws it before the draft is read")
            assertTrue(after, "and goes on once the draft came in the middle of it")
            assertTrue(has("반복"), "the editor itself is there")
            assertTrue(midway(active) { nav.back() }, "pop: the editor's time becomes the card's again")
            assertEquals(Route.Today, nav.top.route)
        }
    }

    /** The same for 함께's orb and the group read while it becomes the group's. */
    @Test fun theListsOrbBecomesTheGroupsWhileTheGroupIsReadAndGoesBack() = withLocale("ko") {
        val rig = rig()
        val nav = Navigator.start(Route.Together)
        app(rig, nav) { active ->
            val (before, after) = openWhileReading(rig.groupReads, active, nav, Route.Group(familyId))
            assertTrue(before, "the card's orb morphs from the first frames: the group screen draws it before the group is read")
            assertTrue(after, "and goes on once the group came in the middle of it")
            assertTrue(has("알람과 내 참여"), "the group itself is there")
            assertTrue(midway(active) { nav.back() }, "pop: the group's orb becomes the card's again")
            assertEquals(Route.Together, nav.top.route)
        }
    }

    /** A group row's time and the group alarm's editor (A4), read while it becomes the editor's. */
    @Test fun aGroupRowsTimeBecomesTheGroupEditorsWhileItIsReadAndGoesBack() = withLocale("ko") {
        val rig = rig()
        val nav = Navigator.start(Route.Together).apply { push(Route.Group(familyId)) }
        app(rig, nav) { active ->
            assertTrue(has("알람과 내 참여"))
            val (before, after) = openWhileReading(rig.groupAlarmReads, active, nav, Route.Edit(study.id))
            assertTrue(before, "the row's time morphs from the first frames: the group editor draws it before the alarm is read")
            assertTrue(after, "and goes on once the alarm came in the middle of it")
            assertTrue(has("반복"), "the group editor itself is there")
            assertTrue(midway(active) { nav.back() }, "pop: the editor's time becomes the row's again")
            assertEquals(Route.Group(familyId), nav.top.route)
        }
    }

    /**
     * 2026-11-30 decision: every tab root's FAB grows into the new alarm's dial, the morph running to its end; on ✕ or 저장
     * nothing morphs back into it — it pops in as itself.
     */
    @Test fun theFabBecomesTheDialOneWayOnly() = withLocale("ko") {
        for ((tab, leave) in listOf(Route.Today to "닫기", Route.Today to "저장", Route.History to "닫기")) {
            val rig = rig()
            val nav = Navigator.start(tab)
            app(rig, nav) { active ->
                val step = "${tab.key} → ${leave}"
                mainClock.autoAdvance = false
                onNodeWithContentDescription("알람 추가").performClick()
                mainClock.advanceTimeBy(48)
                assertTrue(active(), "$step: the FAB grows into the dial")
                mainClock.advanceTimeBy(256)
                assertTrue(active(), "$step: past the FAB's 200 ms fade the morph still runs (it is not cut)")
                settle()
                assertEquals(Route.Edit(), nav.top.route)
                mainClock.autoAdvance = false
                if (leave == "닫기") onNodeWithContentDescription("닫기").performClick() else onNodeWithText("저장").performClick()
                val seen = (1..12).map { mainClock.advanceTimeBy(16); active() }
                assertTrue(seen.none { it }, "$step: nothing morphs back into the FAB ($seen)")
                val fab = onAllNodes(hasContentDescription("알람 추가")).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.width
                assertTrue(fab != null, "$step: the FAB is back")
                settle()
                assertEquals(tab.takeIf { leave == "닫기" } ?: Route.Today, nav.top.route)
            }
        }
    }

    /** It comes back with its own pop (scale .4, 140 ms late), not at the dial's size. */
    @Test fun theFabPopsInAsItselfWhenTheEditorCloses() = withLocale("ko") {
        val rig = rig()
        val nav = Navigator.start()
        app(rig, nav) { _ ->
            onNodeWithContentDescription("알람 추가").performClick()
            settle()
            mainClock.autoAdvance = false
            onNodeWithContentDescription("닫기").performClick()
            mainClock.advanceTimeBy(80) // inside the 140 ms before its pop starts
            val fab = onAllNodes(hasContentDescription("알람 추가")).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.width
            assertTrue(fab != null && fab < 68 * 2 * 0.5f, "still small at the start of its pop: $fab")
            settle()
            assertEquals(68f * 2, onAllNodes(hasContentDescription("알람 추가")).fetchSemanticsNodes().first().boundsInRoot.width)
        }
    }

    /**
     * redroid 2026-11-30: the edited hour's sky is the editor's while it is the top screen; closed or saved, the sky turns back
     * with that change — not once the editor has gone (결과·기록 came up under the edited hour's sky first).
     */
    @Test fun theEditedHoursSkyLastsOnlyWhileTheEditorIsOnTop() = withLocale("ko") {
        val edited = SkyStage.ofMinute(7 * 60 + 30)
        val now = SkyStage.ofMinute(22 * 60)
        assertTrue(edited != now, "the test needs two skies")
        for (leave in listOf("닫기", "저장")) {
            val rig = rig()
            val nav = Navigator.start()
            var stage: SkyStage? = null
            app(rig, nav, inTheme = { stage = LocalSky.current.stage }) { _ ->
                assertEquals(now, stage)
                runOnUiThread { nav.push(Route.Edit(wake.id)) }
                settle()
                assertEquals(edited, stage, "$leave: the editor shows its hour's sky")
                mainClock.autoAdvance = false
                if (leave == "닫기") onNodeWithContentDescription("닫기").performClick() else onNodeWithText("저장").performClick()
                mainClock.advanceTimeBy(48)
                assertEquals(now, stage, "$leave: the sky turns back with the change, while the editor is still leaving")
                settle()
                assertEquals(Route.Today, nav.top.route)
            }
        }
    }
}
