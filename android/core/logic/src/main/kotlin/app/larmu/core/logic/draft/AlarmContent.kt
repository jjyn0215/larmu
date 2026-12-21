package app.larmu.core.logic.draft

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/**
 * What a person edits in an alarm: title, time, repeat (weekdays as the wire's bitset — bit0 = MON … bit6 = SUN, 0 = once,
 * 127 = every day — and the end date), zone, start date, on/off.
 */
data class AlarmContent(
    val title: String,
    val time: LocalTime,
    val weekdays: Int,
    val zone: String,
    val startDate: LocalDate,
    val endDate: LocalDate? = null,
    val enabled: Boolean = true,
) {
    /**
     * A rule the server takes: weekdays within the bitset, a one-time alarm without an end date, an end not before the start.
     * (Title and zone are checked where they are entered.)
     */
    val isValidRule: Boolean
        get() = weekdays in 0..127 && !(weekdays == 0 && endDate != null) && (endDate == null || endDate >= startDate)

    companion object {
        fun weekdaySet(bits: Int): Set<DayOfWeek> = DayOfWeek.entries.filter { bits and (1 shl (it.value - 1)) != 0 }.toSet()
        fun weekdayBits(days: Set<DayOfWeek>): Int = days.fold(0) { acc, d -> acc or (1 shl (d.value - 1)) }
    }
}
