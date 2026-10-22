package app.larmu.shared.domain

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds

/** PRD 7.1 Occurrence: deterministic ID, immutable plan. [localDate] is the alarm-zone date it belongs to. */
data class PlannedOccurrence(
    val id: String,
    val alarmId: String,
    val scheduleVersion: Long,
    val plannedAt: Instant,
    val localDate: LocalDate,
) {
    val expiresAt: Instant get() = plannedAt + RingingContract.OCCURRENCE_EXPIRY
}

object WallTime {
    /**
     * Resolves a wall time in a fixed IANA zone (PRD 6.3.8). A DST gap moves forward by the gap
     * length (02:30 → 03:30); an overlap picks the earlier instant. fixtures/wallTimeToUtc.json pins both.
     */
    fun toInstant(local: LocalDateTime, zone: TimeZone): Instant = local.toInstant(zone)
}

/**
 * Shared occurrence planner (PRD 6.3.1/6.3.8, FR-017). Pure function of the [ScheduleTimeline]; the
 * device clock/zone never enters except as the query window, so travel changes only local display.
 *
 * Two local dates resolving to the same instant (a whole skipped day such as Pacific/Apia 2011-12-30)
 * yield one occurrence, labelled with the later date where that wall time actually exists.
 */
object OccurrencePlanner {
    /** Largest [plan] window (API projections use ≤31 days); larger requests are rejected, never truncated. */
    val MAX_PLAN_WINDOW: Duration = 366.days

    /** Largest [next] count (Android arms 2). */
    const val MAX_NEXT_COUNT = 100

    /** Occurrences with `from <= plannedAt < until`, ascending. */
    fun plan(timeline: ScheduleTimeline, from: Instant, until: Instant): List<PlannedOccurrence> {
        require(from <= until) { "from after until" }
        require(until - from <= MAX_PLAN_WINDOW) { "plan window exceeds $MAX_PLAN_WINDOW" }
        return timeline.versions.indices.flatMap { index -> scan(timeline, index, from, until) { it >= from && it < until } }
    }

    /** First [count] occurrences with `plannedAt > after`, ascending (Android keeps the next two armed). */
    fun next(timeline: ScheduleTimeline, after: Instant, count: Int): List<PlannedOccurrence> {
        require(count in 0..MAX_NEXT_COUNT) { "count must be 0..$MAX_NEXT_COUNT" }
        val result = mutableListOf<PlannedOccurrence>()
        for (index in timeline.versions.indices) {
            if (result.size >= count) break
            result += scan(timeline, index, after, null, limit = count - result.size) { it > after }
        }
        return result
    }

    /**
     * Server/device validation of a claimed occurrence (version + plannedAt): returns the plan entry only if
     * the timeline really produces it, so forged or stale IDs are rejected.
     */
    fun verify(timeline: ScheduleTimeline, scheduleVersion: Long, plannedAt: Instant): PlannedOccurrence? =
        plan(timeline, plannedAt, plannedAt + 1.milliseconds)
            .firstOrNull { it.scheduleVersion == scheduleVersion && it.plannedAt == plannedAt }

    /**
     * Scans local dates of version [index] that may resolve inside its own window (`effectiveAt_k`,
     * `effectiveAt_(k+1)` or deletion] intersected with the query range [`queryFrom`, `queryUntil`]; [accept]
     * applies the exact query bounds. `queryUntil == null` is open-ended (rule end or scan cap).
     */
    private fun scan(
        timeline: ScheduleTimeline,
        index: Int,
        queryFrom: Instant,
        queryUntil: Instant?,
        limit: Int = Int.MAX_VALUE,
        accept: (Instant) -> Boolean,
    ): List<PlannedOccurrence> {
        val version = timeline.versions[index]
        val (ownLower, ownUpper) = timeline.window(index)
        val rule = version.rule
        val scanFrom = maxOf(ownLower, queryFrom)
        val scanUntil = listOfNotNull(ownUpper, queryUntil).minOrNull()
        if (!rule.enabled || limit <= 0 || (scanUntil != null && scanUntil < scanFrom)) return emptyList()
        val zone = rule.zone
        var date = maxOf(rule.startDate, scanFrom.toLocalDateTime(zone).date.minus(1, DateTimeUnit.DAY))
        val lastDate = listOfNotNull(
            rule.endDate,
            if (rule.isOneTime) rule.startDate else null,
            scanUntil?.toLocalDateTime(zone)?.date?.plus(1, DateTimeUnit.DAY),
        ).minOrNull()
        val out = ArrayList<PlannedOccurrence>()
        // A bounded range scans to its last date. Open-ended (`next` on the last version) needs a cap: a non-empty
        // weekly rule yields at least one instant per 7 days, so `limit*7+8` days always suffice; hitting the cap
        // means that invariant broke, which is an error rather than a silently shorter list.
        val maxDays = if (lastDate != null) Int.MAX_VALUE else limit.toLong().times(7).plus(8).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        var scanned = 0
        while (lastDate == null || date <= lastDate) {
            // Once full, only the next day can still merge into the last instant (skipped-day case).
            if (out.size >= limit && date > out.last().localDate.plus(1, DateTimeUnit.DAY)) break
            check(scanned < maxDays) { "occurrence scan exceeded $maxDays days without $limit matches" }
            if (rule.matches(date)) {
                val at = WallTime.toInstant(date.atTime(rule.localTime), zone)
                val owned = at > ownLower && (ownUpper == null || at <= ownUpper)
                if (owned && accept(at)) {
                    val occurrence = PlannedOccurrence(OccurrenceId.of(timeline.alarmId, version.version, at), timeline.alarmId, version.version, at, date)
                    if (out.lastOrNull()?.plannedAt == at) out[out.lastIndex] = occurrence
                    else if (out.size < limit) out += occurrence
                    else break
                }
            }
            date = date.plus(1, DateTimeUnit.DAY)
            scanned++
        }
        return out
    }
}
