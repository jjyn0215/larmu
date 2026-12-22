package app.larmu.core.logic.plan

import app.larmu.core.logic.AlarmRules
import app.larmu.core.logic.time.WallClock
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * One version of an alarm's rule (PRD 6.3, FR-017). [weekdays] empty: once, on [startDate]; else every [startDate] ≤ d ≤
 * [endDate] (inclusive, null: no end) whose weekday on [zone]'s calendar is listed. A disabled version has no occurrences.
 */
data class ScheduleVersion(
    val version: Long,
    val effectiveAt: Instant,
    val localTime: LocalTime,
    val weekdays: Set<DayOfWeek>,
    val zone: ZoneId,
    val startDate: LocalDate,
    val endDate: LocalDate? = null,
    val enabled: Boolean = true,
) {
    init {
        require(version > 0) { "version must be positive: $version" }
        require(weekdays.isNotEmpty() || endDate == null) { "a one-time version has no endDate" }
        require(endDate == null || endDate >= startDate) { "endDate before startDate" }
    }

    val oneTime: Boolean get() = weekdays.isEmpty()
}

/** An occurrence: one ring of one alarm version at one moment. [localDate] is the date on the alarm zone's calendar. */
data class Occurrence(
    val id: String,
    val alarmId: String,
    val scheduleVersion: Long,
    val plannedAt: Instant,
    val localDate: LocalDate,
)

/**
 * An alarm's occurrences from its versions (SPEC.md 3.2). Version k has the occurrences with
 * `effectiveAt_k < plannedAt ≤ min(effectiveAt_k+1, deletedAt)`: none at the first version's own moment, one at a later
 * version's moment belongs to the version before, one at [deletedAt] stays. No per-alarm "last triggered" day: an edit to a
 * later time the same day makes a new occurrence that day.
 */
class AlarmPlan(alarmId: String, versions: List<ScheduleVersion>, val deletedAt: Instant? = null) {
    val alarmId: String = Uuids.canonical(alarmId)
    val versions: List<ScheduleVersion> = versions.sortedBy { it.version }

    init {
        this.versions.zipWithNext().forEach { (a, b) ->
            require(a.version < b.version) { "duplicate version ${a.version}" }
            require(a.effectiveAt < b.effectiveAt) { "effectiveAt must grow with the version (${a.version} → ${b.version})" }
        }
    }

    /**
     * `from ≤ plannedAt < until`, ascending, across versions. The window is 0..366 days ([AlarmRules.MAX_PLAN_WINDOW]); a
     * longer or reversed one is refused, never cut short (SPEC.md 3.2).
     */
    fun between(from: Instant, until: Instant): List<Occurrence> {
        require(!from.isAfter(until)) { "plan window reversed: $from after $until" }
        require(Duration.between(from, until) <= AlarmRules.MAX_PLAN_WINDOW) { "plan window over ${AlarmRules.MAX_PLAN_WINDOW}: $from .. $until" }
        return planBetween(from, until)
    }

    private fun planBetween(from: Instant, until: Instant): List<Occurrence> = versions.indices.flatMap { k ->
        val v = versions[k]
        val upper = upper(k)
        occurrences(v, firstDate(v, maxOf(from, v.effectiveAt)))
            .takeWhile { it.plannedAt < until && (upper == null || it.plannedAt <= upper) }
            .filter { it.plannedAt >= from && it.plannedAt > v.effectiveAt }
            .toList()
    }.sortedBy { it.plannedAt }

    /** The first [count] occurrences with `plannedAt > after`, ascending, across versions; [count] is 0..100 (SPEC.md 3.2). */
    fun next(after: Instant, count: Int): List<Occurrence> {
        require(count in 0..AlarmRules.MAX_NEXT_COUNT) { "count must be 0..${AlarmRules.MAX_NEXT_COUNT}: $count" }
        val found = mutableListOf<Occurrence>()
        for (k in versions.indices) {
            if (found.size >= count) break
            val v = versions[k]
            val upper = upper(k)
            found += occurrences(v, firstDate(v, maxOf(after, v.effectiveAt)))
                .takeWhile { upper == null || it.plannedAt <= upper }
                .filter { it.plannedAt > after && it.plannedAt > v.effectiveAt }
                .take(count - found.size)
                .toList()
        }
        return found
    }

    /**
     * The occurrence of [scheduleVersion] at exactly [plannedAt], or null: how a forged or stale occurrence is told apart (a
     * version that does not make it, a moment outside that version's window).
     */
    fun find(scheduleVersion: Long, plannedAt: Instant): Occurrence? {
        val k = versions.indexOfFirst { it.version == scheduleVersion }
        if (k < 0) return null
        val v = versions[k]
        val upper = upper(k)
        if (plannedAt <= v.effectiveAt || (upper != null && plannedAt > upper)) return null
        return occurrences(v, firstDate(v, plannedAt))
            .takeWhile { it.plannedAt <= plannedAt }
            .firstOrNull { it.plannedAt == plannedAt }
    }

    /** Whether [scheduleVersion] at [plannedAt] is one of this plan's occurrences. */
    fun makes(scheduleVersion: Long, plannedAt: Instant): Boolean = find(scheduleVersion, plannedAt) != null

    /** The closed upper end of version [k]'s window: the next version's moment or the deletion, whichever is first; null: none. */
    private fun upper(k: Int): Instant? {
        val nextAt = versions.getOrNull(k + 1)?.effectiveAt
        return listOfNotNull(nextAt, deletedAt).minOrNull()
    }

    /** A date safely before any occurrence at or after [at]: a wall time moves at most a day (a skipped day) from its date. */
    private fun firstDate(v: ScheduleVersion, at: Instant): LocalDate = WallClock.local(at, v.zone).toLocalDate().minusDays(2)

    /**
     * The version's occurrences from [firstDate] on, ascending. Two dates that are one moment (a skipped day: Apia 2011-12-30
     * 07:00 is 12-31 07:00) make one occurrence with the later date.
     */
    private fun occurrences(v: ScheduleVersion, firstDate: LocalDate): Sequence<Occurrence> {
        if (!v.enabled) return emptySequence()
        val dates: Sequence<LocalDate> = if (v.oneTime) {
            if (v.startDate >= firstDate) sequenceOf(v.startDate) else emptySequence()
        } else {
            val end = v.endDate
            generateSequence(maxOf(v.startDate, firstDate)) { it.plusDays(1) }
                .takeWhile { end == null || it <= end }
                .filter { it.dayOfWeek in v.weekdays }
        }
        val timed = dates.map { d -> d to WallClock.toInstant(d, v.localTime, v.zone) }
        return sequence {
            var held: Pair<LocalDate, Instant>? = null
            for (next in timed) {
                val h = held
                if (h != null && h.second != next.second) yield(occurrence(v, h))
                held = next
            }
            held?.let { yield(occurrence(v, it)) }
        }
    }

    private fun occurrence(v: ScheduleVersion, at: Pair<LocalDate, Instant>) =
        Occurrence(OccurrenceIds.occurrenceId(alarmId, v.version, at.second), alarmId, v.version, at.second, at.first)
}
