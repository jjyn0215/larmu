package app.larmu.core.logic.sync

import app.larmu.core.logic.AlarmScope
import app.larmu.core.logic.ApplyResult
import app.larmu.core.logic.Outcome
import app.larmu.core.logic.plan.AlarmPlan
import app.larmu.core.logic.plan.ScheduleVersion
import app.larmu.core.logic.plan.Uuids
import java.time.Instant

/** An alarm's definition as the server sends it: who it belongs to, its title, and its current rule version. */
data class AlarmDefinition(val scope: AlarmScope, val title: String, val version: ScheduleVersion)

/**
 * This device's copy of an alarm, built from the server's upserts and deletes in any order (PRD 6.4; SPEC.md 5.1
 * `alarmSequences`). It starts absent (revision 0). A delete leaves a tombstone that nothing brings back, and keeps the
 * highest revision seen.
 */
class AlarmCopy(alarmId: String) {
    val alarmId: String = Uuids.canonical(alarmId)

    var revision: Long = 0
        private set
    var definition: AlarmDefinition? = null
        private set
    /** Every version known, ascending. */
    var versions: List<ScheduleVersion> = emptyList()
        private set
    var tombstoned: Boolean = false
        private set
    var deletedAt: Instant? = null
        private set
    private val seenEvents = mutableSetOf<String>()

    val title: String? get() = definition?.title

    fun upsert(eventId: String, revision: Long, definition: AlarmDefinition): Outcome {
        if (!seenEvents.add(eventId)) return Outcome.DUPLICATE
        if (tombstoned) return Outcome.rejected("GONE")
        when (Revisions.guard(this.revision.takeIf { it != 0L }, revision)) {
            ApplyResult.DUPLICATE -> return Outcome.DUPLICATE
            ApplyResult.STALE -> return Outcome.STALE
            else -> Unit
        }
        val merged = (versions.filter { it.version != definition.version.version } + definition.version).sortedBy { it.version }
        if (merged.zipWithNext().any { (a, b) -> a.effectiveAt >= b.effectiveAt }) return Outcome.rejected("SCHEDULE_ORDER")
        this.revision = revision
        this.definition = definition
        versions = merged
        return Outcome.APPLIED
    }

    fun delete(eventId: String, revision: Long, deletedAt: Instant): Outcome {
        if (!seenEvents.add(eventId)) return Outcome.DUPLICATE
        if (tombstoned) return Outcome.DUPLICATE
        if (revision <= this.revision) return Outcome.STALE
        tombstoned = true
        this.revision = revision
        this.deletedAt = deletedAt
        return Outcome.APPLIED
    }

    /** The plan of what is known (null: nothing yet). */
    fun plan(): AlarmPlan? = if (versions.isEmpty()) null else AlarmPlan(alarmId, versions, deletedAt)
}

object AlarmVersions {
    /**
     * The versions still needed once nothing at or before [retainAfter] matters: a version stays when its window's upper end
     * (the next version's moment or the deletion, whichever is first) is after [retainAfter], when it has none, or when it is
     * the last.
     */
    fun prune(versions: List<ScheduleVersion>, deletedAt: Instant?, retainAfter: Instant): List<ScheduleVersion> {
        val sorted = versions.sortedBy { it.version }
        return sorted.filterIndexed { k, _ ->
            if (k == sorted.lastIndex) return@filterIndexed true
            val upper = listOfNotNull(sorted[k + 1].effectiveAt, deletedAt).minOrNull()
            upper == null || upper > retainAfter
        }
    }
}
