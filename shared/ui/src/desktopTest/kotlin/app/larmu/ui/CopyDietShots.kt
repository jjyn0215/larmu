package app.larmu.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import app.larmu.shared.domain.WeekdaySet
import app.larmu.ui.app.LarmuApp
import app.larmu.ui.nav.Navigator
import app.larmu.ui.platform.AlarmGroupRef
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.AlarmSync
import app.larmu.ui.platform.AccountPort
import app.larmu.ui.platform.AccountSummary
import app.larmu.ui.platform.GroupMember
import app.larmu.shared.protocol.GroupRole
import app.larmu.ui.platform.GroupSummary
import app.larmu.ui.platform.GroupView
import app.larmu.ui.platform.HistoryDelivery
import app.larmu.ui.platform.HistoryEntry
import app.larmu.ui.platform.HistoryKind
import app.larmu.ui.platform.HistorySource
import app.larmu.ui.platform.PreviewGroups
import app.larmu.ui.platform.PreviewHistory
import kotlinx.coroutines.flow.MutableStateFlow
import app.larmu.ui.platform.GroupAlarmEdit
import app.larmu.ui.platform.MySettings
import app.larmu.ui.platform.PreviewParticipation
import app.larmu.ui.platform.previewGroupAlarm
import app.larmu.ui.nav.Route
import app.larmu.ui.conflict.ConflictCase
import app.larmu.ui.conflict.ConflictScreen
import app.larmu.ui.result.DraftResultScreen
import app.larmu.shared.domain.DraftContent
import app.larmu.shared.domain.ScheduleRule
import app.larmu.ui.platform.NextRing
import app.larmu.ui.platform.PreviewAlarms
import app.larmu.ui.platform.PreviewEngine
import app.larmu.ui.platform.ReadinessIssue
import app.larmu.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.TimeZone
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import app.larmu.shared.domain.ActionScope
import app.larmu.ui.platform.PreviewLocaleFormat
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.ring.RingItem
import app.larmu.ui.ring.RingScreen
import app.larmu.ui.theme.SkyStage
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import org.junit.Assume
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * design/copy-diet before/after captures, only when `LARMU_SHOTS` names a directory (otherwise skipped): the same screens
 * and data on master and on the branch, 360×800 dp at 2×.
 */
@OptIn(ExperimentalTestApi::class)
class CopyDietShots {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = hangGuard()

    private val dir = System.getenv("LARMU_SHOTS")

    private fun shot(name: String, lang: String = "ko", fontScale: Float = 1f, height: Float = 1600f, stage: SkyStage = SkyStage.DAWN, h24: Boolean = true,
                     content: @Composable () -> Unit) {
        Assume.assumeTrue(dir != null)
        withLocale(lang) {
            runSkikoComposeUiTest(size = Size(720f, height), density = Density(2f, fontScale)) {
                setContent {
                    TestScreen(stage = stage, reduceMotion = true, ports = remember { PreviewPorts(localeFormat = PreviewLocaleFormat(h24 = h24)) }, content = content)
                }
                waitForIdle()
                ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(dir, "$name.png").also { it.parentFile.mkdirs() })
            }
        }
    }

    /** The whole app on 오늘 (or [nav]'s screen) over [alarms], at Friday 2026-10-23 22:00 UTC. */
    private fun app(name: String, alarms: List<AlarmItem>, lang: String = "ko", issues: Set<ReadinessIssue> = emptySet(), nav: Navigator = Navigator.start(),
                    height: Float = 2400f, fontScale: Float = 1f, at: String = "2026-10-23T22:00:00Z", ports: (PreviewPorts.() -> PreviewPorts)? = null,
                    groupAlarms: List<GroupAlarmEdit> = emptyList(), groups: List<GroupView>? = null, history: PreviewHistory? = null) {
        Assume.assumeTrue(dir != null)
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            withLocale(lang) {
                runSkikoComposeUiTest(size = Size(720f, height), density = Density(2f, fontScale)) {
                    setContent {
                        val p = remember {
                            val list = PreviewAlarms(alarms)
                            val signedIn = groups != null
                            PreviewPorts(alarms = list, participation = PreviewParticipation(list, groupAlarms), engine = PreviewEngine.withIssues(issues),
                                groups = PreviewGroups(groups.orEmpty(), signedIn = signedIn, me = me), history = history ?: PreviewHistory(),
                                account = object : AccountPort {
                                    override val account = MutableStateFlow(if (signedIn) AccountSummary("acct-1", "지윤") else null)
                                }).let { base -> ports?.invoke(base) ?: base }
                        }
                        ProvideResumedLifecycle {
                            LarmuApp(p, ThemeMode.FOLLOW_SKY, reduceMotion = true, navigator = nav, clock = object : Clock { override fun now() = Instant.parse(at) },
                                zone = { TimeZone.of("UTC") }, fontFamily = TestPretendard)
                        }
                    }
                    waitForIdle()
                    ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(dir, "$name.png").also { it.parentFile.mkdirs() })
                }
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    private val weekdays = WeekdaySet.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
    private val work = AlarmItem("a-work", "출근 준비", LocalTime(7, 30), weekdays, "UTC", enabled = true, next = NextRing(Instant.parse("2026-10-26T07:30:00Z")))
    private val gymA = AlarmItem("a-gym", "운동", LocalTime(6, 0), WeekdaySet.NONE, "UTC", enabled = true,
        next = NextRing(Instant.parse("2026-10-23T22:09:00Z"), snoozed = true, snoozeCount = 1))
    private val nap = AlarmItem("a-nap", "낮잠", LocalTime(14, 0), WeekdaySet.EVERY_DAY, "UTC", enabled = false)
    private val la = AlarmItem("a-la", "LA call", LocalTime(9, 0), WeekdaySet.EVERY_DAY, "America/Los_Angeles", enabled = true,
        next = NextRing(Instant.parse("2026-10-24T16:00:00Z")), sync = AlarmSync.FAILED)
    private val camp = AlarmItem("a-camp", "캠프 기상", LocalTime(6, 30), weekdays, "UTC", enabled = true, next = NextRing(Instant.parse("2026-10-26T06:30:00Z")),
        group = AlarmGroupRef("g", "스터디 모임"), participating = false)

    @Test fun today() = app("02-today", listOf(gymA, work, nap, la, camp), issues = setOf(ReadinessIssue.NOTIFICATIONS, ReadinessIssue.EXACT_ALARM), height = 3400f)
    @Test fun todayGroupHero() = app("02-today-group-hero", listOf(camp.copy(participating = true, devices = 2, sync = AlarmSync.WAITING), work))
    @Test fun todayRefused() = app("02-today-refused", listOf(work.copy(next = NextRing(Instant.parse("2026-10-24T07:30:00Z"), failed = true), sync = AlarmSync.FAILED)))
    @Test fun todayEmpty() = app("02-today-empty", emptyList(), ports = { this })
    @Test fun todayEn200() = app("02-today-en-200pct", listOf(work, nap, la), lang = "en", fontScale = 2f, height = 5200f, issues = setOf(ReadinessIssue.BATTERY_OPTIMIZATION))

    private fun pushed(route: Route) = Navigator.start().apply { push(route) }
    private val study = AlarmItem("g-1", "스터디", LocalTime(7, 0), weekdays, "UTC", true, group = AlarmGroupRef("grp", "스터디 모임"), participating = true,
        next = NextRing(Instant.parse("2026-10-26T07:00:00Z")))

    @Test fun editNew() = app("03-edit-new", emptyList(), nav = pushed(Route.Edit()), height = 4200f)
    @Test fun editOtherZone() = app("03-edit-other-zone", listOf(la.copy(sync = AlarmSync.NONE)), nav = pushed(Route.Edit("a-la")), height = 4600f)
    @Test fun editGroupMember() = app("03-edit-group-member", listOf(study), nav = pushed(Route.Edit("g-1")), height = 5600f,
        groupAlarms = listOf(previewGroupAlarm(study, mine = MySettings(optedIn = true, allowDismiss = true))))
    @Test fun result() = app("03-result-first", listOf(work), nav = pushed(Route.Result("a-work", first = true)))
    @Test fun conflict() = shot("03-conflict-409", height = 2600f) {
        val rule = { h: Int, m: Int -> ScheduleRule(LocalTime(h, m), weekdays, "UTC", kotlinx.datetime.LocalDate(2026, 10, 1)) }
        ConflictScreen(ConflictCase("a-1", DraftContent("가족 아침 식사", rule(7, 30)), 42, DraftContent("가족 아침 (주말 늦게)", rule(7, 15)),
            DraftContent("가족 아침 식사", rule(7, 40)), 43, "엄마", Instant.parse("2026-10-23T21:58:00Z"), fromDraft = false), {}, {}, {})
    }
    @Test fun draftResult() = shot("03-draft-result") { DraftResultScreen(false, false, LocalTime(7, 15), LocalTime(7, 30), 42, {}) }

    private val me = "00000000-0000-4000-8000-0000000000aa"
    private val familyId = "00000000-0000-4000-8000-00000000f00d"
    private val joined = Instant.parse("2026-09-01T00:00:00Z")
    private val family = GroupView(GroupSummary(familyId, "우리 가족", 2, GroupRole.OWNER, 3), listOf(
        GroupMember(me, "지윤", GroupRole.OWNER, joined, me = true), GroupMember("00000000-0000-4000-8000-0000000000b1", "민준", GroupRole.ADMIN, joined),
        GroupMember("00000000-0000-4000-8000-0000000000b2", "서연", GroupRole.MEMBER, joined)))
    private val familyWake = AlarmItem("g-1", "기상", LocalTime(7, 0), weekdays, "UTC", true, group = AlarmGroupRef(familyId, "우리 가족"), participating = true,
        next = NextRing(Instant.parse("2026-10-26T07:00:00Z")))

    @Test fun together() = app("04-together", listOf(familyWake), nav = Navigator.start(Route.Together), groups = listOf(family))
    @Test fun group() = app("04-group", listOf(familyWake), nav = Navigator.start(Route.Together).apply { push(Route.Group(familyId)) }, groups = listOf(family), height = 3600f)
    @Test fun members() = app("04-members", listOf(familyWake), nav = Navigator.start(Route.Together).apply { push(Route.Members(familyId)) }, groups = listOf(family))
    @Test fun history() = app("05-history", emptyList(), nav = Navigator.start(Route.History), height = 3000f, history = PreviewHistory(device = listOf(
        HistoryEntry("a1", Instant.parse("2026-10-23T21:00:00Z"), "al-1", "출근", HistoryKind.SNOOZE, HistorySource.DEVICE, scope = ActionScope.CONSENTED_GROUP,
            snoozeCount = 2, snoozeMinutes = 10, delivery = HistoryDelivery.PENDING),
        HistoryEntry("here", Instant.parse("2026-10-23T20:00:00Z"), "al-1", "출근", HistoryKind.DISMISS, HistorySource.DEVICE, here = true),
        HistoryEntry("e1", Instant.parse("2026-10-23T19:00:00Z"), "al-2", "스터디", HistoryKind.APPLIED, HistorySource.DEVICE, applied = app.larmu.shared.domain.ActionType.DISMISS),
        HistoryEntry("x9", Instant.parse("2026-10-23T18:00:00Z"), "al-2", "스터디", HistoryKind.UNKNOWN, HistorySource.ACCOUNT, device = "태블릿"),
        HistoryEntry("t1", Instant.parse("2026-10-22T09:00:00Z"), "t", "시험 알람", HistoryKind.TEST, HistorySource.DEVICE, heard = true),
    )))

    @Test fun settings() = app("06-settings", emptyList(), nav = Navigator.start().apply { push(Route.Settings) }, height = 4000f)
    @Test fun settingsSignedIn() = app("06-settings-signed-in", listOf(familyWake), nav = Navigator.start().apply { push(Route.Settings) }, groups = listOf(family), height = 4800f)
    @Test fun devices() = app("06-devices", emptyList(), nav = Navigator.start().apply { push(Route.Devices) })
    @Test fun data() = app("06-data", emptyList(), nav = Navigator.start().apply { push(Route.Data) }, height = 3000f)
    @Test fun welcome() = shot("07-welcome") { app.larmu.ui.start.WelcomeScreen({}, {}, {}) }
    @Test fun readiness() = shot("07-readiness-sheet", height = 2400f) {
        app.larmu.ui.readiness.ReadinessSheet(true, false, mapOf(ReadinessIssue.EXACT_ALARM to app.larmu.ui.platform.ReadinessState.OFF,
            ReadinessIssue.NOTIFICATIONS to app.larmu.ui.platform.ReadinessState.ASK, ReadinessIssue.BATTERY_OPTIMIZATION to app.larmu.ui.platform.ReadinessState.CHECK), {}, {}, {})
    }

    private val started = Instant.parse("2026-10-24T07:00:00Z")
    private val clock = object : Clock { override fun now() = started + kotlin.time.Duration.parse("60s") }
    private val wake = RingItem("o1", LocalTime(7, 0), "출근 준비", RingItem.Kind.PERSONAL, snoozeMinutes = 5, snoozesUsed = 1,
        snoozeAllowed = true, dismissScope = ActionScope.SELF_DEVICES, snoozeScope = ActionScope.SELF_DEVICES, startedAt = started,
        ringUntil = started + kotlin.time.Duration.parse("10m"))
    private val gym = wake.copy(occurrenceId = "o2", time = LocalTime(7, 5), title = "운동")
    private val studyRing = wake.copy(kind = RingItem.Kind.GROUP, groupName = "스터디 모임", dismissScope = ActionScope.CONSENTED_GROUP, snoozeScope = ActionScope.CONSENTED_GROUP)

    @Composable private fun ring(rings: List<RingItem>, locked: Boolean = false, online: Boolean = true) =
        RingScreen(rings, locked, online, onDismiss = {}, onSnooze = {}, onDismissHere = {}, onDismissAllHere = {}, clock = clock)

    @Test fun ringOne() = shot("01-ring-one") { ring(listOf(wake)) }
    @Test fun ringMulti() = shot("01-ring-multi") { ring(listOf(wake, gym)) }
    @Test fun ringGroupOffline() = shot("01-ring-group-offline") { ring(listOf(studyRing), online = false) }
    @Test fun ringLocked() = shot("01-ring-locked") { ring(listOf(wake.copy(title = null), gym.copy(title = null)), locked = true) }
    @Test fun ringTest() = shot("01-ring-test") { ring(listOf(wake.copy(kind = RingItem.Kind.TEST, title = null))) }
    @Test fun ringLimited() = shot("01-ring-limited") { ring(listOf(wake.copy(limited = true))) }
    @Test fun ringSpent() = shot("01-ring-snooze-spent") { ring(listOf(wake.copy(snoozesUsed = 3, snoozeAllowed = false))) }
    @Test fun ringEn12h200() = shot("01-ring-en-12h-200pct", lang = "en", fontScale = 2f, height = 3200f, h24 = false) {
        ring(listOf(wake.copy(time = LocalTime(19, 30), title = "Get ready"), gym.copy(title = "Gym")))
    }
}
