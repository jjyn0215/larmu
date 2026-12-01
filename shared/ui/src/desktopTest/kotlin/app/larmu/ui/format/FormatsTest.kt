package app.larmu.ui.format

import androidx.compose.runtime.remember
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runSkikoComposeUiTest
import app.larmu.shared.domain.WeekdaySet
import app.larmu.ui.TestScreen
import app.larmu.ui.platform.PreviewLocaleFormat
import app.larmu.ui.platform.PreviewPorts
import app.larmu.ui.text.resolve
import app.larmu.ui.withLocale
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** design/final js/i18n.js `fmt`: remaining time, 12/24-hour parts, spoken time, days and dates in ko and en. */
@OptIn(ExperimentalTestApi::class)
class FormatsTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    private val now = Instant.parse("2026-10-23T22:00:00Z")

    private fun remain(lang: String, cases: List<Duration>): List<String> = withLocale(lang) {
        lateinit var shown: List<String>
        runSkikoComposeUiTest { setContent { shown = cases.map { remainText(now + it, now).resolve() } }; waitForIdle() }
        shown
    }

    @Test fun remainingTimeReadsLikeTheDesign() {
        val cases = listOf(20.seconds, 29.seconds + 31.seconds, 30.minutes, 2.hours, 2.hours + 5.minutes, 1.days, 1.days + 3.hours, 2.days, 2.days + 59.seconds)
        assertEquals(listOf("곧", "1분 후", "30분 후", "2시간 후", "2시간 5분 후", "1일 후", "1일 3시간 후", "2일 후", "2일 후"), remain("ko", cases))
        assertEquals(listOf("soon", "in 1 min", "in 30 min", "in 2 hr", "in 2 hr 5 min", "in 1 day", "in 1 day 3 hr", "in 2 days", "in 2 days"), remain("en", cases))
    }

    private data class Shown(val parts24: TimeParts, val parts12: TimeParts, val noon: TimeParts, val spoken: List<String>, val days: List<String>, val dates: List<String>)

    private fun shown(lang: String): Shown = withLocale(lang) {
        lateinit var result: Shown
        runSkikoComposeUiTest {
            setContent {
                TestScreen(ports = remember { PreviewPorts(localeFormat = PreviewLocaleFormat(h24 = false, firstDay = DayOfWeek.MONDAY)) }) {
                    val f = rememberTimeFormat()
                    val h24 = TimeFormat(true, "", "", false)
                    val today = LocalDate(2026, 10, 23)
                    result = Shown(
                        h24.parts(LocalTime(7, 5)), f.parts(LocalTime(7, 5)), f.parts(LocalTime(0, 0)),
                        listOf(spokenTime(LocalTime(7, 30)), spokenTime(LocalTime(19, 0)), spokenTime(LocalTime(0, 5))),
                        listOf(
                            daysText(WeekdaySet.NONE), daysText(WeekdaySet.EVERY_DAY),
                            daysText(WeekdaySet.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)),
                            daysText(WeekdaySet.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)),
                            daysText(WeekdaySet.of(DayOfWeek.SUNDAY, DayOfWeek.WEDNESDAY, DayOfWeek.MONDAY)),
                        ),
                        listOf(dayText(today, today), dayText(LocalDate(2026, 10, 24), today), dayText(LocalDate(2026, 10, 22), today), dayText(LocalDate(2026, 10, 25), today), longDateText(today)),
                    )
                }
            }
            waitForIdle()
        }
        result
    }

    @Test fun timesDaysAndDatesInKorean() {
        val s = shown("ko")
        assertEquals("07:05", s.parts24.text)
        assertEquals("오전 7:05", s.parts12.text)
        assertEquals(TimeParts("12:00", "오전", true), s.noon)
        assertEquals(listOf("오전 7시 30분", "오후 7시", "오전 12시 05분"), s.spoken)
        assertEquals(listOf("한 번", "매일", "평일", "주말", "월, 수, 일"), s.days, "from the region's first day (Monday here)")
        assertEquals(listOf("오늘", "내일", "어제", "10월 25일 (일)", "10월 23일 금요일"), s.dates)
    }

    @Test fun timesDaysAndDatesInEnglish() {
        val s = shown("en")
        assertEquals("7:05 AM", s.parts12.text)
        assertEquals(TimeParts("12:00", "AM", false), s.noon)
        assertEquals(listOf("7:30 AM", "7 PM", "12:05 AM"), s.spoken)
        assertEquals(listOf("Once", "Every day", "Weekdays", "Weekends", "Mon, Wed, Sun"), s.days)
        assertEquals(listOf("Today", "Tomorrow", "Yesterday", "Sun, Oct 25", "Friday, Oct 23"), s.dates)
    }
}
