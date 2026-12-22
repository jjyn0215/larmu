package app.larmu.core.data

import app.larmu.core.logic.AlarmRules
import app.larmu.core.logic.plan.AlarmPlan
import app.larmu.core.logic.plan.Occurrence
import app.larmu.core.logic.plan.ScheduleVersion
import app.larmu.core.logic.sound.AlarmSounds
import app.larmu.core.logic.sync.AlarmRule
import app.larmu.core.logic.time.WallClock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** How this device rings an alarm (ADR 0015). */
enum class RingMode { SOUND, SOUND_ONLY, VIBRATE_ONLY }

/** The person's settings of an alarm and this device's ring mode. */
data class AlarmSettings(
    val snoozeMinutes: Int = AlarmRules.DEFAULT_SNOOZE_MINUTES,
    val soundId: String = AlarmSounds.DEFAULT,
    val ringMode: RingMode = RingMode.SOUND,
) {
    init {
        require(snoozeMinutes in AlarmRules.ALARM_SNOOZE_MINUTES) { "snooze minutes must be one of ${AlarmRules.ALARM_SNOOZE_MINUTES}: $snoozeMinutes" }
        require(AlarmSounds.isWellFormed(soundId)) { "malformed sound id" }
    }
}

/** A local alarm (no account): its rule versions (ascending), settings and tombstone. */
data class LocalAlarm(
    val id: String,
    val title: String,
    val revision: Long,
    val versions: List<ScheduleVersion>,
    val settings: AlarmSettings,
    val createdAt: Instant,
    val deletedAt: Instant? = null,
) {
    init {
        require(versions.isNotEmpty()) { "an alarm has at least one version" }
    }

    val current: ScheduleVersion get() = versions.last()
    val rule: AlarmRule get() = current.let { AlarmRule(it.localTime, it.weekdays, it.zone, it.startDate, it.endDate, it.enabled) }

    fun plan(): AlarmPlan = AlarmPlan(id, versions, deletedAt)

    /** A one-time alarm whose one occurrence is not after [now]: shown and edited as off (it will not ring again). */
    fun spent(now: Instant): Boolean = current.oneTime && current.enabled && plan().next(now, 1).isEmpty()

    /** Whether it will ring: on, not spent, not deleted. */
    fun armed(now: Instant): Boolean = deletedAt == null && current.enabled && !spent(now)

    /** The next planned occurrence after [now] (snoozes and rings are the alarm core's). */
    fun nextOccurrence(now: Instant): Occurrence? = if (deletedAt != null) null else plan().next(now, 1).firstOrNull()
}

/** What the editor saves. [title] is already trimmed and non-empty (the editor puts the default name in for a blank one). */
data class AlarmDraft(
    val title: String,
    val localTime: LocalTime,
    val weekdays: Set<java.time.DayOfWeek>,
    val settings: AlarmSettings,
) {
    init {
        require(title.isNotBlank() && title.codePointCount(0, title.length) <= MAX_TITLE) { "title must be 1..$MAX_TITLE characters" }
        require(localTime.second == 0 && localTime.nano == 0) { "a wall time in whole minutes" }
    }

    companion object {
        /** PRD 7.1 AlarmDefinition: 제목 1~80자. */
        const val MAX_TITLE = 80
    }
}

/** The outcome of an edit (compare-and-set on the revision, SPEC.md 5.1 `edits`). */
sealed interface EditOutcome {
    data class Saved(val alarm: LocalAlarm, val newScheduleVersion: Boolean) : EditOutcome
    data class Conflict(val currentRevision: Long) : EditOutcome
    data object Gone : EditOutcome
    data object NotFound : EditOutcome
}

object OneTimeDates {
    /** The date a one-time alarm at [time] in [zone] rings next after [now]: today while that moment is ahead, else tomorrow. */
    fun next(time: LocalTime, zone: ZoneId, now: Instant): LocalDate {
        val today = WallClock.local(now, zone).toLocalDate()
        return if (WallClock.toInstant(today, time, zone) > now) today else today.plusDays(1)
    }
}
