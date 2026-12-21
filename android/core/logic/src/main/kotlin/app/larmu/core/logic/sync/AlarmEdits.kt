package app.larmu.core.logic.sync

import app.larmu.core.logic.AlarmRules
import app.larmu.core.logic.plan.ScheduleVersion
import java.time.Instant

/** A personal alarm as its owner edits it: [version] is the current rule version. */
data class EditableAlarm(val revision: Long, val title: String, val version: ScheduleVersion, val deletedAt: Instant? = null)

/** A rule as an edit gives it (a version without its number and moment). */
data class AlarmRule(
    val localTime: java.time.LocalTime,
    val weekdays: Set<java.time.DayOfWeek>,
    val zone: java.time.ZoneId,
    val startDate: java.time.LocalDate,
    val endDate: java.time.LocalDate? = null,
    val enabled: Boolean = true,
)

fun ScheduleVersion.rule() = AlarmRule(localTime, weekdays, zone, startDate, endDate, enabled)

sealed interface EditResult {
    data class Accepted(val alarm: EditableAlarm, val newScheduleVersion: Boolean) : EditResult
    data class Conflict(val currentRevision: Long) : EditResult
    data object Gone : EditResult
}

/** Conditional edits of a personal alarm (baseRevision compare-and-set; SPEC.md 5.1 `edits`). */
object AlarmEdits {
    /**
     * Gone once deleted; a base that is not the current revision conflicts. Accepted: revision + 1; a changed rule makes a new
     * version (number + 1) effective at `max(acceptedAt, previous + 1 ms)` — strictly later even when the local clock went
     * back — while a new title alone keeps the version and its occurrence IDs. A title outside 1..80 code points is refused
     * ([AlarmRules.isValidTitle], SPEC.md 5.1).
     */
    fun edit(current: EditableAlarm, baseRevision: Long, title: String, rule: AlarmRule, acceptedAt: Instant): EditResult {
        if (current.deletedAt != null) return EditResult.Gone
        if (baseRevision != current.revision) return EditResult.Conflict(current.revision)
        require(AlarmRules.isValidTitle(title)) { "title must be ${AlarmRules.TITLE_CODE_POINTS} code points" }
        val changed = rule != current.version.rule()
        val version = if (!changed) current.version else ScheduleVersion(
            version = current.version.version + 1,
            effectiveAt = maxOf(acceptedAt, current.version.effectiveAt.plusMillis(1)),
            localTime = rule.localTime, weekdays = rule.weekdays, zone = rule.zone,
            startDate = rule.startDate, endDate = rule.endDate, enabled = rule.enabled,
        )
        return EditResult.Accepted(current.copy(revision = current.revision + 1, title = title, version = version), changed)
    }

    fun delete(current: EditableAlarm, baseRevision: Long, acceptedAt: Instant): EditResult {
        if (current.deletedAt != null) return EditResult.Gone
        if (baseRevision != current.revision) return EditResult.Conflict(current.revision)
        return EditResult.Accepted(current.copy(revision = current.revision + 1, deletedAt = acceptedAt), newScheduleVersion = false)
    }
}
