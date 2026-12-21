package app.larmu.core.logic.time

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Instants as the wire and the fixtures write them (shared/fixtures SPEC.md 2.3). */
object Instants {
    /** RFC 3339: `Z` or an offset, up to nine fraction digits; every form of one moment reads as that moment. */
    fun parse(text: String): Instant = OffsetDateTime.parse(text, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant()

    /**
     * UTC `YYYY-MM-DDTHH:MM:SSZ`; a fraction as `.SSS` when it is whole milliseconds, else all nine digits
     * (`…00.5Z` → `…00.500Z`, `…00.000001Z` → `…00.000001000Z`).
     */
    fun format(instant: Instant): String {
        val t = LocalDateTime.ofInstant(instant, ZoneOffset.UTC)
        val nanos = t.nano
        val fraction = when {
            nanos == 0 -> ""
            nanos % 1_000_000 == 0 -> "." + (nanos / 1_000_000).digits(3)
            else -> "." + nanos.digits(9)
        }
        return "${dateTime(t.toLocalDate(), t.hour, t.minute)}:${t.second.digits(2)}${fraction}Z"
    }
}

/**
 * ASCII digits whatever the device's locale: `String.format("%d")` writes the locale's digits (Arabic-Indic under ar-EG),
 * which would change occurrence IDs and wire text from one device to the next. [width] zeros in front.
 */
internal fun Int.digits(width: Int): String = if (this < 0) toString() else toString().padStart(width, '0')

/** `YYYY-MM-DDTHH:MM`, ASCII. */
internal fun dateTime(date: LocalDate, hour: Int, minute: Int): String =
    "${date.year.digits(4)}-${date.monthValue.digits(2)}-${date.dayOfMonth.digits(2)}T${hour.digits(2)}:${minute.digits(2)}"

/** Wall clock ↔ instant in a fixed IANA zone (PRD 6.3.8, SPEC.md 2.4). */
object WallClock {
    /**
     * The moment of [date] [time] in [zone]: a time that exists once is that moment; one in a gap moves later by the gap (read
     * with the offset before the transition); one in an overlap is the earlier moment. A day that does not exist at all
     * (Pacific/Apia 2011-12-30) is a gap of a day. This is java.time's `ZonedDateTime.of`.
     */
    fun toInstant(date: LocalDate, time: LocalTime, zone: ZoneId): Instant = ZonedDateTime.of(date, time, zone).toInstant()

    fun toInstant(local: LocalDateTime, zone: ZoneId): Instant = ZonedDateTime.of(local, zone).toInstant()

    fun local(instant: Instant, zone: ZoneId): LocalDateTime = LocalDateTime.ofInstant(instant, zone)

    /** `YYYY-MM-DDTHH:MM` of [instant] on [zone]'s clock. */
    fun minuteLabel(instant: Instant, zone: ZoneId): String = local(instant, zone).let { dateTime(it.toLocalDate(), it.hour, it.minute) }
}
