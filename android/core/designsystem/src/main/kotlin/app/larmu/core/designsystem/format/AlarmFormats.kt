package app.larmu.core.designsystem.format

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import app.larmu.core.designsystem.R
import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

/**
 * How the screens write alarm times, repeat days and time left, from the contract strings and the device's locale and 12/24-hour
 * setting (PRD 5.1 글로벌 형식: the plan never depends on the locale, only what is shown does).
 */
object AlarmFormats {
    @Composable
    @ReadOnlyComposable
    fun locale(): Locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()

    fun time(context: Context, locale: Locale, time: LocalTime): String {
        val skeleton = if (DateFormat.is24HourFormat(context)) "Hm" else "hm"
        return DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(time)
    }

    @Composable
    @ReadOnlyComposable
    fun time(time: LocalTime): String = time(LocalContext.current, locale(), time)

    /** The weekdays in the locale's week order (Monday first in Korea, Sunday first in the US). */
    fun weekOrder(locale: Locale): List<DayOfWeek> {
        val first = WeekFields.of(locale).firstDayOfWeek
        return (0 until 7).map { first.plus(it.toLong()) }
    }

    fun dayName(day: DayOfWeek, locale: Locale): String = day.getDisplayName(TextStyle.SHORT, locale)

    /** 매일, 평일, 주말, 한 번, or the days in week order joined (`app.days.join`). */
    fun repeat(context: Context, locale: Locale, days: Set<DayOfWeek>): String = when (days) {
        emptySet<DayOfWeek>() -> context.getString(R.string.days_once)
        DayOfWeek.entries.toSet() -> context.getString(R.string.days_every)
        WEEKDAYS -> context.getString(R.string.days_weekdays)
        WEEKEND -> context.getString(R.string.days_weekend)
        else -> weekOrder(locale).filter { it in days }.map { dayName(it, locale) }
            .reduce { a, b -> context.getString(R.string.app_days_join, a, b) }
    }

    @Composable
    @ReadOnlyComposable
    fun repeat(days: Set<DayOfWeek>): String = repeat(LocalContext.current, locale(), days)

    /** 곧, N분 후, N시간 M분 후, N일 M시간 후 (`app.remain.*`), rounded down to the minute. */
    fun remaining(context: Context, locale: Locale, left: Duration): String {
        val number = NumberFormat.getIntegerInstance(locale)
        val minutes = left.toMinutes()
        val days = minutes / (24 * 60)
        val hours = (minutes / 60) % 24
        val mins = minutes % 60
        val res = context.resources
        return when {
            minutes < 1 -> context.getString(R.string.app_remain_soon)
            days == 0L && hours == 0L -> context.getString(R.string.app_remain_min, number.format(mins))
            days == 0L && mins == 0L -> context.getString(R.string.app_remain_hour, number.format(hours))
            days == 0L -> context.getString(R.string.app_remain_hourMin, number.format(hours), number.format(mins))
            hours == 0L -> res.getQuantityString(R.plurals.app_remain_day, days.toInt(), number.format(days))
            else -> res.getQuantityString(R.plurals.app_remain_dayHour, days.toInt(), number.format(days), number.format(hours))
        }
    }

    /** 오늘, 내일, or the date (`app.date.*`) of [date] seen from [today]. */
    fun day(context: Context, locale: Locale, date: LocalDate, today: LocalDate): String = when (date) {
        today -> context.getString(R.string.app_date_today)
        today.plusDays(1) -> context.getString(R.string.app_date_tomorrow)
        else -> DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "MMMdE"), locale).format(date)
    }

    fun minutes(context: Context, locale: Locale, n: Int): String = context.getString(R.string.common_min, NumberFormat.getIntegerInstance(locale).format(n))

    private val WEEKDAYS = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
    private val WEEKEND = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
}
