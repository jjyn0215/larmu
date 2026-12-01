package app.larmu.ui.app

import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import app.larmu.shared.domain.WeekdaySet
import app.larmu.shared.protocol.GroupRole
import app.larmu.ui.ProvideResumedLifecycle
import app.larmu.ui.TestPretendard
import app.larmu.ui.editor.WEEKDAYS
import app.larmu.ui.nav.Navigator
import app.larmu.ui.nav.Route
import app.larmu.ui.platform.AccountPort
import app.larmu.ui.platform.AccountSummary
import app.larmu.ui.platform.AlarmGroupRef
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.GroupMember
import app.larmu.ui.platform.GroupSummary
import app.larmu.ui.platform.GroupView
import app.larmu.ui.platform.NextRing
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days

/**
 * 2026-12-01 사용자 결정 on the app's own screens: no shared elements and no part of a screen moving on its own — a card's time
 * does not rise into the editor's, the FAB does not become the dial, the orb does not travel. A screen comes in and goes out as
 * one piece on the one screen change (M3 shared axis X), and the FAB, pressed, neither moves, grows nor turns: it goes with
 * its screen as the tab bar does. Read frame by frame from where each part is laid out and drawn.
 */
@OptIn(ExperimentalTestApi::class)
class ScreenMotionUiTest {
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

    /** 24 dp at the test's density 2. */
    private val shift = 48f

    private fun app(nav: Navigator, inTheme: @androidx.compose.runtime.Composable () -> Unit = {}, block: SkikoComposeUiTest.() -> Unit) =
        runSkikoComposeUiTest(size = Size(720f, 2000f), density = Density(2f)) {
            setContent {
                val ports = remember {
                    val alarms = PreviewAlarms(listOf(wake, study))
                    PreviewPorts(engine = PreviewEngine.withIssues(emptySet(), clock), alarms = alarms, groups = PreviewGroups(listOf(family), me = me, clock = clock),
                        participation = PreviewParticipation(alarms, listOf(previewGroupAlarm(study))),
                        account = object : AccountPort { override val account = MutableStateFlow<AccountSummary?>(AccountSummary("acct-1", "지윤")) })
                }
                ProvideResumedLifecycle {
                    LarmuApp(ports, ThemeMode.FOLLOW_SKY, reduceMotion = false, navigator = nav, clock = clock, zone = { TimeZone.UTC }, fontFamily = TestPretendard, inTheme = inTheme)
                }
            }
            waitForIdle()
            block()
        }

    private fun SkikoComposeUiTest.settle() {
        mainClock.autoAdvance = true
        waitForIdle()
    }

    private fun SkikoComposeUiTest.frame() = mainClock.advanceTimeBy(16)

    /** Where each node [matcher] finds is laid out and drawn (its origin through every layer above it) and its size. */
    private class Place(val at: Offset, val size: IntSize)

    private fun SkikoComposeUiTest.places(matcher: SemanticsMatcher) =
        onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().map { Place(it.positionInRoot, it.size) }

    /** A part of a screen, found by [matcher]; where it rests on that screen is read once the screen has settled. */
    private class Part(val name: String, val matcher: SemanticsMatcher) {
        lateinit var rest: Place
    }

    /**
     * How far the screen [parts] belong to is from its place in each frame of a change ([change] → [frames] frames), along X;
     * null in a frame it is not composed in. A part counts as there only at its own size and at its own height on its screen —
     * a part that moved, grew or turned on its own is not found, and the parts of one screen must all be equally far.
     */
    private fun SkikoComposeUiTest.track(parts: List<Part>, frames: Int, change: () -> Unit): List<Float?> {
        mainClock.autoAdvance = false
        change()
        return (1..frames).map { f ->
            frame()
            val offsets = parts.map { p ->
                places(p.matcher).filter { it.size == p.rest.size && abs(it.at.y - p.rest.at.y) < 0.5f }.map { it.at.x - p.rest.at.x }
            }
            if (offsets.all { it.isEmpty() }) return@map null
            // Each part at its own place on its screen, all of them the same way off it.
            val common = offsets.first().firstOrNull { x -> offsets.all { o -> o.any { abs(it - x) < 0.6f } } }
            assertTrue(common != null, "frame $f: every part where it is on its screen, all as far off it (${parts.map { it.name }}: $offsets)")
            common
        }
    }

    private fun SkikoComposeUiTest.rest(parts: List<Part>) = parts.forEach { p ->
        val found = places(p.matcher).filter { it.at.x >= 0f && it.at.x < 720f }
        assertTrue(found.isNotEmpty(), "${p.name} is on the screen")
        p.rest = found.first()
    }

    /** Comes in from +24 dp (forward) to its place, never back the other way, and is there at the end. */
    private fun comesIn(name: String, xs: List<Float?>, from: Float = shift) {
        val seen = xs.filterNotNull()
        assertTrue(seen.isNotEmpty() && seen.first() <= from + 0.6f && seen.first() > from * 0.5f, "$name: from about ${from / 2} dp: $xs")
        assertTrue(seen.zipWithNext().all { (a, b) -> abs(b) <= abs(a) + 0.6f }, "$name: only towards its place: $xs")
        assertTrue(abs(seen.last()) < 0.6f, "$name: at its place at the end: $xs")
    }

    private fun desc(text: String, substring: Boolean = false) = hasContentDescription(text, substring = substring)

    /** The editor of an alarm, wherever it is opened from. */
    private fun editorParts(time: String?) = listOfNotNull(
        Part("저장", hasText("저장")),
        Part("닫기", desc("닫기")),
        Part("다이얼", desc("울릴 시각", substring = true)),
        Part("반복", hasText("반복")),
        time?.let { Part("시각 $it", desc(it)) },
    )

    /**
     * The user's report: opening an alarm, its time rose into the editor's. Now the card's time leaves with 오늘 and the editor's
     * comes in with the editor — no part of either screen on its own way. And back, the same the other way.
     */
    @Test fun anAlarmsEditorComesInAsOnePiece() = withLocale("ko") {
        val nav = Navigator.start()
        app(nav) {
            val today = listOf(Part("카드 시각", desc("오전 7시 30분")), Part("카드 이름", hasText("출근 준비")))
            rest(today)
            runOnUiThread { nav.push(Route.Edit(wake.id)) }
            settle()
            val editor = editorParts("오전 7시 30분")
            rest(editor)
            runOnUiThread { nav.back() }
            settle()
            comesIn("pushed: the editor", track(editor, 22) { runOnUiThread { nav.push(Route.Edit(wake.id)) } })
            settle()
            val out = track(today, 22) { runOnUiThread { nav.back() } }
            comesIn("popped: 오늘 from the left", out.map { it?.let { x -> -x } })
            settle()
            assertEquals(Route.Today, nav.top.route)
        }
    }

    /** The same for a group and its group alarm's editor (함께 → 그룹 → 편집). */
    @Test fun aGroupAndItsAlarmsEditorComeInAsOnePiece() = withLocale("ko") {
        val nav = Navigator.start(Route.Together)
        app(nav) {
            runOnUiThread { nav.push(Route.Group(familyId)) }
            settle()
            val group = listOf(Part("뒤로", desc("뒤로")), Part("알람 이름", hasText("스터디")), Part("알람 시각", desc("오전 6시", substring = true)))
            rest(group)
            runOnUiThread { nav.back() }
            settle()
            comesIn("함께 → 그룹", track(group, 22) { runOnUiThread { nav.push(Route.Group(familyId)) } })
            settle()
            runOnUiThread { nav.push(Route.Edit(study.id)) }
            settle()
            val editor = listOf(Part("저장", hasText("저장")), Part("닫기", desc("닫기")), Part("시각", desc("오전 6시", substring = true)))
            rest(editor)
            runOnUiThread { nav.back() }
            settle()
            comesIn("그룹 → 그룹 알람 편집", track(editor, 22) { runOnUiThread { nav.push(Route.Edit(study.id)) } })
            settle()
        }
    }

    private val tab = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    /**
     * The user's report: pressing + made it flash as it grew into the dial. Pressed now, the FAB stays as it is — its place,
     * its size, upright — and goes with its screen exactly as the tab bar does; the new alarm's dial comes in with the editor.
     * Closed or saved, it is back as it was. From every tab root.
     */
    @Test fun pressingTheFabChangesNothingButItGoesWithItsScreen() = withLocale("ko") {
        for ((root, leave) in listOf(Route.Today to "닫기", Route.Together to "저장", Route.History to "닫기")) {
            val nav = Navigator.start(root)
            app(nav) {
                val step = "${root.key} → $leave"
                val fab = places(desc("알람 추가")).single()
                runOnUiThread { nav.push(Route.Edit()) }
                settle()
                val editor = editorParts(time = null)
                rest(editor)
                runOnUiThread { nav.back() }
                settle()
                mainClock.autoAdvance = false
                onNodeWithContentDescription("알람 추가").performClick()
                val seen = mutableListOf<Pair<List<Place>, Boolean>>()
                repeat(12) { frame(); seen += places(desc("알람 추가")) to places(tab).isNotEmpty() }
                assertTrue(seen.all { (f, _) -> f.all { abs(it.at.x - fab.at.x) < 0.1f && abs(it.at.y - fab.at.y) < 0.1f && it.size == fab.size } },
                    "$step: the FAB neither moves, grows nor turns: ${seen.map { (f, _) -> f.map { "${it.at} ${it.size}" } }}")
                val fabGone = seen.indexOfFirst { it.first.isEmpty() }
                val barGone = seen.indexOfFirst { !it.second }
                assertTrue(fabGone in 1..9 && fabGone == barGone, "$step: it goes with the tab bar, on the screen's fade (FAB $fabGone, bar $barGone)")
                settle()
                assertEquals(Route.Edit(), nav.top.route)
                runOnUiThread { nav.back() }
                settle()
                comesIn("$step: the new alarm's editor", track(editor, 22) { onNodeWithContentDescription("알람 추가").performClick() })
                settle()
                if (leave == "닫기") onNodeWithContentDescription("닫기").performClick() else onNodeWithText("저장").performClick()
                settle()
                val back = places(desc("알람 추가"))
                assertTrue(back.size == 1 && back[0].size == fab.size, "$step: the FAB is back as it was")
            }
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
            val nav = Navigator.start()
            var stage: SkyStage? = null
            app(nav, inTheme = { stage = LocalSky.current.stage }) {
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
