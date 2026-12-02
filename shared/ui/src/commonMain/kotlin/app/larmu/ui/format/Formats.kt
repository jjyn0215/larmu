package app.larmu.ui.format

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import app.larmu.shared.domain.WeekdaySet
import app.larmu.ui.app.LocalWallClock
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.platform.DateStyle
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_ago_now
import app.larmu.ui.resources.app_ago_yesterday
import app.larmu.ui.resources.app_date_today
import app.larmu.ui.resources.app_date_tomorrow
import app.larmu.ui.resources.app_date_yesterday
import app.larmu.ui.resources.app_remain_soon
import app.larmu.ui.resources.days_every
import app.larmu.ui.resources.days_once
import app.larmu.ui.resources.days_weekdays
import app.larmu.ui.resources.days_weekend
import app.larmu.ui.resources.time_am
import app.larmu.ui.resources.time_pm
import app.larmu.ui.text.UiText
import app.larmu.ui.text.resolve
import app.larmu.ui.text.LocalAppLanguage
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.daysUntil
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToLong

/*
 * Display formats of design/final (js/i18n.js `fmt`): only how a time or date reads. Which instant rings is the engine's
 * (AlarmsPort); these never compute a schedule. Words come from the string contract, date patterns and weekday and zone
 * names from the platform (LocaleFormat, CLDR on Android).
 */

/** Time until [at] (design `fmt.remain`): whole minutes, rounded; under one minute it is 곧 · soon. */
fun remainText(at: Instant, now: Instant): UiText {
    val minutes = ((at - now).inWholeMilliseconds / 60_000.0).roundToLong().coerceAtLeast(0).toInt()
    if (minutes < 1) return UiText.of(Res.string.app_remain_soon)
    if (minutes < 60) return LarmuText.app_remain_min(n = minutes)
    val days = minutes / 1440
    val hours = minutes % 1440 / 60
    val rest = minutes % 60
    return when {
        days >= 1 && hours > 0 -> LarmuText.app_remain_dayHour(n = days, h = hours)
        days >= 1 -> LarmuText.app_remain_day(n = days)
        rest > 0 -> LarmuText.app_remain_hourMin(h = hours, m = rest)
        else -> LarmuText.app_remain_hour(h = hours)
    }
}

/** design `fmt.ago`: 지금 under 2 minutes, then minutes, hours, 어제, days. */
fun agoText(minutes: Long): UiText = when {
    minutes < 2 -> UiText.of(Res.string.app_ago_now)
    minutes < 60 -> LarmuText.app_ago_min(n = minutes)
    minutes < 1440 -> LarmuText.app_ago_hour(n = (minutes / 60.0).roundToLong())
    (minutes / 1440.0).roundToLong() == 1L -> UiText.of(Res.string.app_ago_yesterday)
    else -> LarmuText.app_ago_days(n = (minutes / 1440.0).roundToLong())
}

/** A wall time split for the big thin numerals: 24-hour `07:00`, or 12-hour `7:00` with a small 오전/AM ([apFirst] in ko). */
@Immutable
data class TimeParts(val main: String, val ap: String?, val apFirst: Boolean) {
    val text: String get() = when {
        ap == null -> main
        apFirst -> "$ap $main"
        else -> "$main $ap"
    }
}

/** The 12/24-hour setting and the language's AM/PM order, read again every minute (a settings change shows soon). */
@Immutable
class TimeFormat internal constructor(val h24: Boolean, private val am: String, private val pm: String, private val apFirst: Boolean) {
    fun parts(time: LocalTime): TimeParts {
        if (h24) return TimeParts("${pad(time.hour)}:${pad(time.minute)}", null, apFirst)
        val hour = (time.hour % 12).let { if (it == 0) 12 else it }
        return TimeParts("$hour:${pad(time.minute)}", if (time.hour < 12) am else pm, apFirst)
    }

    fun text(time: LocalTime): String = parts(time).text
}

@Composable
fun rememberTimeFormat(): TimeFormat {
    val minute = LocalWallClock.current.value.minuteOfDay
    val format = LocalPlatformPorts.current.localeFormat
    val am = stringResource(Res.string.time_am)
    val pm = stringResource(Res.string.time_pm)
    val order = LarmuText.app_time_order(ap = AP_MARK, time = TIME_MARK).resolve()
    val h24 = remember(format, minute, LocalAppLanguage.current) { format.is24Hour() } // the language's default too
    return remember(h24, am, pm, order) { TimeFormat(h24, am, pm, order.indexOf(AP_MARK) < order.indexOf(TIME_MARK)) }
}

/** What TalkBack reads for a time (design `fmt.spoken`): 오전 7시 30분 · 7:30 AM, whatever the 12/24-hour setting. */
@Composable
fun spokenTime(time: LocalTime): String {
    val ap = stringResource(if (time.hour < 12) Res.string.time_am else Res.string.time_pm)
    val hour = (time.hour % 12).let { if (it == 0) 12 else it }
    return if (time.minute == 0) LarmuText.app_time_spokenHour(ap = ap, h = hour).resolve()
    else LarmuText.app_time_spoken(ap = ap, h = hour, m = pad(time.minute)).resolve()
}

/** design `fmt.date`: 오늘 · 내일 · 어제, otherwise the weekday and date. */
@Composable
fun dayText(date: LocalDate, today: LocalDate): String = dayUiText(date, today, LocalPlatformPorts.current.localeFormat).resolve()

/** [dayText] for a message built outside composition (a snackbar's “내일 07:00”). */
fun dayUiText(date: LocalDate, today: LocalDate, format: app.larmu.ui.platform.LocaleFormat): UiText = when (today.daysUntil(date)) {
    0 -> UiText.of(Res.string.app_date_today)
    1 -> UiText.of(Res.string.app_date_tomorrow)
    -1 -> UiText.of(Res.string.app_date_yesterday)
    else -> UiText.Raw(format.formatDate(date, DateStyle.WEEKDAY_SHORT))
}

/** design `fmt.dateLong` (the 오늘 kicker): 10월 24일 토요일 · Saturday, Oct 24. */
@Composable
fun longDateText(date: LocalDate): String = LocalPlatformPorts.current.localeFormat.formatDate(date, DateStyle.WEEKDAY_LONG)

/**
 * design `fmt.days`: 한 번 · 매일 · 평일 · 주말, otherwise the weekdays from the region's first day of the week
 * (월·화·수 · Mon, Tue, Wed).
 */
@Composable
fun daysText(days: WeekdaySet): String {
    val format = LocalPlatformPorts.current.localeFormat
    return when (days) {
        WeekdaySet.NONE -> stringResource(Res.string.days_once)
        WeekdaySet.EVERY_DAY -> stringResource(Res.string.days_every)
        WEEKDAYS -> stringResource(Res.string.days_weekdays)
        WEEKEND -> stringResource(Res.string.days_weekend)
        else -> {
            val first = format.firstDayOfWeek()
            val ordered = (0 until 7).map { DayOfWeek.entries[(first.ordinal + it) % 7] }.filter { it in days }.map { format.weekdayShort(it) }
            ordered.drop(1).fold(ordered.first()) { a, b -> LarmuText.app_days_join(a = a, b = b).resolve() }
        }
    }
}

/** A zone's place name for badges (design `fmt.zone`). */
@Composable
fun zoneText(zoneId: String): String = LocalPlatformPorts.current.localeFormat.zoneName(zoneId)

private val WEEKDAYS = WeekdaySet.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
private val WEEKEND = WeekdaySet.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
private const val AP_MARK = "\u0001"
private const val TIME_MARK = "\u0002"

private fun pad(n: Int) = n.toString().padStart(2, '0')
