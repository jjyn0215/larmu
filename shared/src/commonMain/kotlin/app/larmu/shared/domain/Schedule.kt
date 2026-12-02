package app.larmu.shared.domain

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.isoDayNumber
import kotlin.time.Duration.Companion.milliseconds

/** ISO weekdays as a 7-bit set, bit0 = MONDAY … bit6 = SUNDAY (PRD 7.1 "요일 비트셋"). Empty = one-time. */
data class WeekdaySet(val bits: Int) {
    init { require(bits in 0..0x7F) { "weekday bits must be 0..127" } }
    operator fun contains(day: DayOfWeek): Boolean = bits and (1 shl (day.isoDayNumber - 1)) != 0
    val isEmpty: Boolean get() = bits == 0

    companion object {
        val NONE = WeekdaySet(0)
        val EVERY_DAY = WeekdaySet(0x7F)
        fun of(vararg days: DayOfWeek) = WeekdaySet(days.fold(0) { acc, d -> acc or (1 shl (d.isoDayNumber - 1)) })
    }
}

object Zones {
    /**
     * Fixed IANA region/link IDs only (PRD 6.3.8). Offset IDs (`+09:00`, `UTC+9`, `GMT-3`) are rejected
     * because they never follow DST and would silently diverge from the user's chosen place.
     */
    fun requireIana(zoneId: String): TimeZone {
        require(zoneId.isNotBlank() && zoneId.first().isLetter()) { "zoneId must be an IANA name" }
        require(!Regex("^(UTC|GMT|UT)[+-].*").matches(zoneId)) { "offset zone IDs are not IANA region IDs" }
        val zone = runCatching { TimeZone.of(zoneId) }.getOrElse { throw IllegalArgumentException("unknown zone $zoneId") }
        require(zone.id == zoneId) { "zoneId must be normalized (${zone.id})" }
        return zone
    }
}

/**
 * The time rule of one schedule version (PRD 7.1 AlarmDefinition time fields).
 * - [localTime] minute precision wall time in [zoneId].
 * - [weekdays] empty means one-time on [startDate]; then [endDate] must be null.
 * - [endDate] inclusive, null = no end.
 * - [enabled] is part of the rule: toggling it creates a new schedule version, so cancelled occurrence IDs
 *   are never regenerated when the alarm is re-enabled (PRD 7.1 "취소된 회차 재생성 금지").
 */
data class ScheduleRule(
    val localTime: LocalTime,
    val weekdays: WeekdaySet,
    val zoneId: String,
    val startDate: LocalDate,
    val endDate: LocalDate? = null,
    val enabled: Boolean = true,
) {
    init {
        require(localTime.second == 0 && localTime.nanosecond == 0) { "localTime must be whole minutes" }
        Zones.requireIana(zoneId)
        if (endDate != null) require(endDate >= startDate) { "endDate before startDate" }
        if (weekdays.isEmpty) require(endDate == null) { "one-time rule has no endDate" }
    }
    val isOneTime: Boolean get() = weekdays.isEmpty
    val zone: TimeZone get() = TimeZone.of(zoneId)
    fun matches(date: LocalDate): Boolean = date >= startDate && (endDate == null || date <= endDate) &&
        if (isOneTime) date == startDate else date.dayOfWeek in weekdays

    /**
     * A one-time rule whose one wall time is not after [now]: its occurrence is behind it (rang, missed or closed). With no
     * open occurrence left it rings nothing more, so it shows as off; switching it on moves it to today or tomorrow (DI-05).
     */
    fun isPast(now: Instant): Boolean = isOneTime && WallTime.toInstant(startDate.atTime(localTime), zone) <= now
}

/**
 * Version `k` owns occurrences with `effectiveAt_k < plannedAt <= effectiveAt_(k+1)` (PRD 6.3 last
 * paragraph): a change applies only to occurrences strictly after acceptance, earlier/started ones keep
 * their version. There is no alarm-wide `lastTriggeredDate`; a same-day edit to a later time yields a
 * new occurrence that day because it is a different (version, plannedAt).
 */
data class ScheduleVersion(val version: Long, val effectiveAt: Instant, val rule: ScheduleRule) {
    init { require(version > 0) { "scheduleVersion must be positive" } }
}

enum class AlarmScope { PERSONAL, GROUP }

data class AlarmDefinition(
    val id: String,
    val scope: AlarmScope,
    /** PERSONAL: account user ID or pre-login local owner ID. GROUP: null. */
    val ownerUserId: String?,
    /** GROUP only. */
    val groupId: String?,
    val title: String,
    val revision: Long,
    val schedule: ScheduleVersion,
    val deletedAt: Instant? = null,
    /** S1-d9: see [ScheduleTimeline.ringableFrom]. */
    val ringableFrom: Instant? = null,
) {
    init {
        Uuids.requireCanonical(id, "alarmId")
        require(revision > 0) { "revision must be positive" }
        when (scope) {
            AlarmScope.PERSONAL -> require(ownerUserId != null && groupId == null) { "personal alarm needs exactly ownerUserId" }
            AlarmScope.GROUP -> require(groupId != null && ownerUserId == null) { "group alarm needs exactly groupId" }
        }
        require(Text.codePoints(title) in 1..80) { "title must be 1..80 characters" }
    }
    val scheduleVersion: Long get() = schedule.version
    val effectiveAt: Instant get() = schedule.effectiveAt
    val isDeleted: Boolean get() = deletedAt != null
}

/** Result of a conditional definition write (PRD 6.4 충돌: baseRevision CAS, no client-timestamp LWW). */
sealed interface EditResult {
    data class Accepted(val definition: AlarmDefinition, val newScheduleVersion: Boolean) : EditResult
    data class Conflict(val currentRevision: Long) : EditResult
    data object Gone : EditResult
}

object AlarmEditor {
    /**
     * Applies an accepted edit at [acceptedAt] (server acceptance, or local time for an offline personal
     * edit). A changed rule starts a new schedule version; title-only edits keep occurrence IDs.
     * effectiveAt is kept strictly increasing even if a local clock moved back.
     */
    fun edit(current: AlarmDefinition, baseRevision: Long, title: String, rule: ScheduleRule, acceptedAt: Instant): EditResult {
        if (current.isDeleted) return EditResult.Gone
        if (baseRevision != current.revision) return EditResult.Conflict(current.revision)
        val ruleChanged = rule != current.schedule.rule
        val schedule = if (!ruleChanged) current.schedule else ScheduleVersion(
            current.schedule.version + 1,
            maxOf(acceptedAt, current.schedule.effectiveAt + 1.milliseconds),
            rule,
        )
        return EditResult.Accepted(current.copy(title = title, revision = current.revision + 1, schedule = schedule), ruleChanged)
    }

    /** Deletion closes future occurrences only (tombstone); started ones stay open (PRD 6.3). */
    fun delete(current: AlarmDefinition, baseRevision: Long, deletedAt: Instant): EditResult {
        if (current.isDeleted) return EditResult.Gone
        if (baseRevision != current.revision) return EditResult.Conflict(current.revision)
        return EditResult.Accepted(current.copy(revision = current.revision + 1, deletedAt = deletedAt), false)
    }
}

/**
 * Ordered schedule versions of one alarm plus its deletion tombstone.
 *
 * [ringableFrom] (S1-d9): when the alarm came to the account's server copy, if its schedule reaches back before that — a
 * `POST /imports` keeps the device's schedule version and effectiveAt so occurrence IDs stay. The planner still plans those
 * earlier occurrences (a device may report on them), but they are not the account's to ring: see [RingingContract.ringable].
 * `null` for an alarm whose schedule started on the server (creation) or a pre-login local alarm.
 */
class ScheduleTimeline(
    val alarmId: String,
    versions: List<ScheduleVersion>,
    val deletedAt: Instant? = null,
    val ringableFrom: Instant? = null,
) {
    val versions: List<ScheduleVersion> = versions.sortedBy { it.version }

    init {
        Uuids.requireCanonical(alarmId, "alarmId")
        require(this.versions.isNotEmpty()) { "timeline needs a version" }
        this.versions.zipWithNext().forEach { (a, b) ->
            require(b.version > a.version) { "duplicate scheduleVersion" }
            require(b.effectiveAt > a.effectiveAt) { "effectiveAt must increase with scheduleVersion" }
        }
    }

    /** Exclusive lower / inclusive upper bound of the instants owned by [index]. */
    internal fun window(index: Int): Pair<Instant, Instant?> {
        val lower = versions[index].effectiveAt
        val next = versions.getOrNull(index + 1)?.effectiveAt
        val upper = listOfNotNull(next, deletedAt).minOrNull()
        return lower to upper
    }

    companion object {
        fun of(definition: AlarmDefinition) = ScheduleTimeline(definition.id, listOf(definition.schedule), definition.deletedAt, definition.ringableFrom)
    }
}

internal object Text {
    /** Unicode code point count (surrogate pairs count once). */
    fun codePoints(s: String): Int {
        var n = 0
        var i = 0
        while (i < s.length) {
            i += if (s[i].isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) 2 else 1
            n++
        }
        return n
    }
}
