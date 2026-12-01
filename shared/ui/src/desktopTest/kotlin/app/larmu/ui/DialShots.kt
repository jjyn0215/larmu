package app.larmu.ui

import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import app.larmu.shared.domain.WeekdaySet
import app.larmu.ui.app.LarmuApp
import app.larmu.ui.nav.Navigator
import app.larmu.ui.nav.Route
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.NextRing
import app.larmu.ui.platform.PreviewAlarms
import app.larmu.ui.platform.PreviewLocaleFormat
import app.larmu.ui.platform.PreviewParticipation
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.Clock
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import org.junit.Assume
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * design/dial-12h before/after captures, only when `LARMU_SHOTS` names a directory (otherwise skipped): 오늘, the editor in
 * 오전 and 오후, a 24-hour clock, and English at 200%, at Wednesday 2026-12-02 22:00 in Seoul, 360 dp wide at 2×.
 */
@OptIn(ExperimentalTestApi::class)
class DialShots {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = hangGuard()

    private val dir = System.getenv("LARMU_SHOTS")
    private val seoul = "Asia/Seoul"

    private fun app(name: String, alarms: List<AlarmItem>, nav: Navigator = Navigator.start(), lang: String = "ko", h24: Boolean = false,
                    fontScale: Float = 1f, height: Float = 1800f, action: (androidx.compose.ui.test.SkikoComposeUiTest.() -> Unit)? = null) {
        Assume.assumeTrue(dir != null)
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            withLocale(lang) {
                runSkikoComposeUiTest(size = Size(720f, height), density = Density(2f, fontScale)) {
                    setContent {
                        val p = remember {
                            val list = PreviewAlarms(alarms)
                            PreviewPorts(alarms = list, participation = PreviewParticipation(list), localeFormat = PreviewLocaleFormat(h24 = h24))
                        }
                        ProvideResumedLifecycle {
                            LarmuApp(p, ThemeMode.FOLLOW_SKY, reduceMotion = true, navigator = nav, clock = object : Clock { override fun now() = Instant.parse("2026-12-02T13:00:00Z") },
                                zone = { TimeZone.of(seoul) }, fontFamily = TestPretendard)
                        }
                    }
                    waitForIdle()
                    action?.invoke(this)
                    waitForIdle()
                    ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(dir, "$name.png").also { it.parentFile.mkdirs() })
                }
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    private val weekdays = WeekdaySet.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
    private val work = AlarmItem("a-work", "출근 준비", LocalTime(7, 30), weekdays, seoul, enabled = true, next = NextRing(Instant.parse("2026-12-02T22:30:00Z")))
    private val evening = AlarmItem("a-eve", "저녁 약", LocalTime(19, 30), WeekdaySet.EVERY_DAY, seoul, enabled = true, next = NextRing(Instant.parse("2026-12-03T10:30:00Z")))
    private fun edit(id: String) = Navigator.start().apply { push(Route.Edit(id)) }

    @Test fun today() = app("today", listOf(work, evening))
    @Test fun todayEmpty() = app("today-empty", emptyList())
    @Test fun editAm() = app("edit-am", listOf(work, evening), edit("a-work"))
    @Test fun editPm() = app("edit-pm", listOf(work, evening), edit("a-eve"))
    @Test fun edit24h() = app("edit-24h-pm", listOf(work, evening), edit("a-eve"), h24 = true)
    @Test fun todayEn200() = app("today-en-200pct", listOf(work, evening), lang = "en", fontScale = 2f, height = 3200f)
    @Test fun editEn200() = app("edit-en-200pct", listOf(work, evening), edit("a-eve"), lang = "en", fontScale = 2f, height = 3200f)
    @Test fun result() = app("result", listOf(work), Navigator.start().apply { push(Route.Result("a-work", first = true)) })
    /** The repeat area and what is under it (the editor scrolled down by a tall capture). */
    @Test fun editRepeat() = app("edit-repeat-full", listOf(work, evening), edit("a-work"), height = 4400f)
    @Test fun editNew() = app("edit-new-full", listOf(work, evening), Navigator.start().apply { push(Route.Edit()) }, height = 4400f)
    @Test fun zoneSheet() = app("zone-sheet", listOf(work, evening.copy(zoneId = "America/New_York")), edit("a-work")) {
        onNodeWithText("시간대").performScrollTo().performClick()
    }
    @Test fun editOtherZone() = app("edit-other-zone-full", listOf(work, evening.copy(zoneId = "America/New_York")), edit("a-eve"), height = 4400f)
}
