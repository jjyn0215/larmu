package app.larmu.ui

import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.WeekdaySet
import app.larmu.shared.protocol.GroupRole
import app.larmu.ui.app.LarmuApp
import app.larmu.ui.nav.Navigator
import app.larmu.ui.nav.Route
import app.larmu.ui.platform.AccountPort
import app.larmu.ui.platform.AccountSummary
import app.larmu.ui.platform.AlarmGroupRef
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.AlarmSync
import app.larmu.ui.platform.GroupMember
import app.larmu.ui.platform.GroupSummary
import app.larmu.ui.platform.GroupView
import app.larmu.ui.platform.NextRing
import app.larmu.ui.platform.PreviewAlarms
import app.larmu.ui.platform.PreviewGroups
import app.larmu.ui.platform.PreviewHistory
import app.larmu.ui.platform.PreviewLocaleFormat
import app.larmu.ui.platform.PreviewParticipation
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.ring.RingItem
import app.larmu.ui.ring.RingScreen
import app.larmu.ui.theme.SkyStage
import app.larmu.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.Clock
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import org.junit.Assume
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * The landing's phone screens in the app's light theme (web/src/site/landing/screens/light/, design/landing-v4), only when
 * `LARMU_SHOTS` names a directory (otherwise skipped): the screens and data of the dark captures (CopyDietShots and the ring
 * screens), on the day sky — the light theme is the app's day stage (08:00–17:00), so the app's clock stands at noon of the
 * same Friday and the ringing screen is drawn on the day sky. 720 px wide at 2×, as tall as the dark captures were made (the
 * rings 1600, the app's screens 2400 and the group 3600); design/landing-v4/tools/screens.py keeps the top 1600 and writes webp.
 */
@OptIn(ExperimentalTestApi::class)
class LandingShots {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = hangGuard()

    private val dir = System.getenv("LARMU_SHOTS")

    private fun write(name: String, test: androidx.compose.ui.test.ComposeUiTest) =
        ImageIO.write(test.onRoot().captureToImage().toAwtImage(), "png", File(dir, "$name.png").also { it.parentFile.mkdirs() })

    private fun ring(name: String, item: RingItem) {
        Assume.assumeTrue(dir != null)
        withLocale("ko") {
            runSkikoComposeUiTest(size = Size(720f, 1600f), density = Density(2f, 1f)) {
                setContent {
                    TestScreen(stage = SkyStage.DAY, reduceMotion = true, ports = remember { PreviewPorts(localeFormat = PreviewLocaleFormat(h24 = true)) }) {
                        RingScreen(listOf(item), false, onDismiss = {}, onSnooze = { _, _ -> }, clock = ringClock)
                    }
                }
                waitForIdle()
                write(name, this)
            }
        }
    }

    /** The whole app on [nav]'s screen over [alarms], at noon (the day sky, the light theme) of Friday 2026-10-23 UTC. */
    private fun app(name: String, alarms: List<AlarmItem>, nav: Navigator = Navigator.start(), groups: List<GroupView>? = null, height: Float = 2400f) {
        Assume.assumeTrue(dir != null)
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            withLocale("ko") {
                runSkikoComposeUiTest(size = Size(720f, height), density = Density(2f, 1f)) {
                    setContent {
                        val p = remember {
                            val list = PreviewAlarms(alarms)
                            val signedIn = groups != null
                            PreviewPorts(alarms = list, participation = PreviewParticipation(list, emptyList()),
                                groups = PreviewGroups(groups.orEmpty(), signedIn = signedIn, me = me), history = PreviewHistory(),
                                account = object : AccountPort {
                                    override val account = MutableStateFlow(if (signedIn) AccountSummary("acct-1", "지윤") else null)
                                })
                        }
                        ProvideResumedLifecycle {
                            LarmuApp(p, ThemeMode.FOLLOW_SKY, reduceMotion = true, navigator = nav, clock = object : Clock { override fun now() = noon },
                                zone = { TimeZone.of("UTC") }, fontFamily = TestPretendard)
                        }
                    }
                    waitForIdle()
                    write(name, this)
                }
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    private val noon = Instant.parse("2026-10-23T12:00:00Z")
    private val weekdays = WeekdaySet.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
    private val work = AlarmItem("a-work", "출근 준비", LocalTime(7, 30), weekdays, "UTC", enabled = true, next = NextRing(Instant.parse("2026-10-26T07:30:00Z")))
    private val camp = AlarmItem("a-camp", "캠프 기상", LocalTime(6, 30), weekdays, "UTC", enabled = true, next = NextRing(Instant.parse("2026-10-26T06:30:00Z")),
        group = AlarmGroupRef("g", "스터디 모임"), participating = true, devices = 2, sync = AlarmSync.WAITING)

    private val me = "00000000-0000-4000-8000-0000000000aa"
    private val familyId = "00000000-0000-4000-8000-00000000f00d"
    private val joined = Instant.parse("2026-09-01T00:00:00Z")
    private val family = GroupView(GroupSummary(familyId, "우리 가족", 2, GroupRole.OWNER, 3), listOf(
        GroupMember(me, "지윤", GroupRole.OWNER, joined, me = true), GroupMember("00000000-0000-4000-8000-0000000000b1", "민준", GroupRole.ADMIN, joined),
        GroupMember("00000000-0000-4000-8000-0000000000b2", "서연", GroupRole.MEMBER, joined)))
    private val familyWake = AlarmItem("g-1", "기상", LocalTime(7, 0), weekdays, "UTC", true, group = AlarmGroupRef(familyId, "우리 가족"), participating = true,
        next = NextRing(Instant.parse("2026-10-26T07:00:00Z")))

    @Test fun today() = app("today", listOf(camp, work))
    @Test fun together() = app("together", listOf(familyWake), nav = Navigator.start(Route.Together), groups = listOf(family))
    @Test fun group() = app("group", listOf(familyWake), nav = Navigator.start(Route.Together).apply { push(Route.Group(familyId)) }, groups = listOf(family), height = 3600f)
    @Test fun members() = app("members", listOf(familyWake), nav = Navigator.start(Route.Together).apply { push(Route.Members(familyId)) }, groups = listOf(family))

    // The rings of the dark captures (design/ring-ux D): Saturday 24 October, 07:00, one snooze used, a minute in.
    private val started = Instant.parse("2026-10-24T07:00:00Z")
    private val ringClock = object : Clock { override fun now() = started + kotlin.time.Duration.parse("60s") }
    private val personal = RingItem("o1", LocalTime(7, 0), "출근 준비", RingItem.Kind.PERSONAL, snoozeMinutes = 5, snoozesUsed = 1,
        snoozeAllowed = true, dismissScope = ActionScope.SELF_DEVICES, snoozeScope = ActionScope.SELF_DEVICES, startedAt = started,
        ringUntil = started + kotlin.time.Duration.parse("10m"), date = LocalDate(2026, 10, 24))
    private val study = personal.copy(occurrenceId = "o2", title = "스터디 기상", kind = RingItem.Kind.GROUP, groupName = "스터디 모임",
        dismissScope = ActionScope.CONSENTED_GROUP, snoozeScope = ActionScope.CONSENTED_GROUP)

    @Test fun ringGroup() = ring("ring-group", study)
    @Test fun ringPersonal() = ring("ring-personal", personal)

}
