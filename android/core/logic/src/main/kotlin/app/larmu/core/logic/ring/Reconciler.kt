package app.larmu.core.logic.ring

import app.larmu.core.logic.AlarmRules
import app.larmu.core.logic.plan.AlarmPlan
import app.larmu.core.logic.plan.OccurrenceIds
import java.time.Duration
import java.time.Instant

/** What to do with one occurrence now (SPEC.md 4.3). */
enum class ReconcileAction { NONE, CANCEL, REGISTER, LATE_RING, MARK_MISSED, FINALIZE, RESUME_RING, TIME_OUT, REGISTER_SNOOZE }

/** [at]: when to ring (REGISTER, REGISTER_SNOOZE) or from when (LATE_RING, RESUME_RING); [until]: the ring's end. */
data class Decision(val action: ReconcileAction, val at: Instant? = null, val until: Instant? = null, val reason: String? = null) {
    companion object { val NONE = Decision(ReconcileAction.NONE) }
}

/** An occurrence by version and moment (the ledger's key; its ID follows from the alarm). */
data class OccurrenceKey(val version: Long, val plannedAt: Instant)

/**
 * An occurrence in this device's ledger: [cancelled] is a cancel tombstone, [finalized] its end recorded; [member] its state
 * (null: none yet).
 */
data class LedgerOccurrence(
    val version: Long,
    val plannedAt: Instant,
    val cancelled: Boolean = false,
    val finalized: Boolean = false,
    val member: MemberReducer? = null,
) {
    val key: OccurrenceKey get() = OccurrenceKey(version, plannedAt)
}

/** A snooze counting down on the monotonic clock of this boot: due at [dueAt] while the stored snooze still ends at [snoozeUntil]. */
data class MonotonicSnooze(val snoozeUntil: Instant, val dueAt: Instant)

/**
 * Brings one alarm's plan and this device's ledger together (PRD 6.3.6, 6.3.7, 6.3.9; FR-014): a decision for every candidate.
 * Idempotent: it may run at every start, push, boot and clock change.
 */
object Reconciler {
    /**
     * [plan] null: the rule is not known. [pinned]: the Direct Boot copy that trusts the ledger alone — nothing is generated
     * and nothing is cancelled as outside the plan. [ringableFrom] (S1-d9): when the alarm reached the server; a due occurrence
     * at or before it that the ledger does not hold is not generated.
     */
    fun reconcile(
        alarmId: String,
        plan: AlarmPlan?,
        ledger: List<LedgerOccurrence>,
        now: Instant,
        ringableFrom: Instant? = null,
        monotonicSnooze: Map<OccurrenceKey, MonotonicSnooze> = emptyMap(),
        pinned: Boolean = false,
    ): Map<OccurrenceKey, Decision> {
        val rule = if (pinned) null else plan
        val held = ledger.associateBy { it.key }
        val candidates = LinkedHashSet<OccurrenceKey>()
        ledger.forEach { candidates += it.key }
        if (rule != null) {
            rule.between(now - AlarmRules.OCCURRENCE_LIFETIME, now.plusNanos(1))
                .filter { o -> OccurrenceKey(o.scheduleVersion, o.plannedAt) in held || ringableFrom == null || o.plannedAt > ringableFrom || o.plannedAt > now }
                .forEach { candidates += OccurrenceKey(it.scheduleVersion, it.plannedAt) }
            rule.next(now, AlarmRules.SCHEDULED_AHEAD).forEach { candidates += OccurrenceKey(it.scheduleVersion, it.plannedAt) }
        }
        fun status(key: OccurrenceKey): OccurrenceStatus = held[key]?.member?.status(now)
            ?: if (now >= AlarmRules.expiresAt(key.plannedAt)) OccurrenceStatus.EXPIRED else OccurrenceStatus.SCHEDULED
        fun id(key: OccurrenceKey) = OccurrenceIds.occurrenceId(alarmId, key.version, key.plannedAt)
        // The moments someone answered on this device: ledger entries not cancelled and past SCHEDULED.
        val answered: List<Pair<Instant, String>> = ledger.filter { !it.cancelled && status(it.key) != OccurrenceStatus.SCHEDULED }
            .map { it.plannedAt to id(it.key) }

        return candidates.associateWith { key ->
            val entry = held[key]
            val expiresAt = AlarmRules.expiresAt(key.plannedAt)
            if (entry != null && (entry.cancelled || entry.finalized)) return@associateWith Decision.NONE
            when (val s = status(key)) {
                OccurrenceStatus.SCHEDULED -> {
                    val reason = if (pinned) null else cancelReason(rule, key)
                    when {
                        reason != null -> Decision(ReconcileAction.CANCEL, reason = reason)
                        answered.any { (at, other) -> at == key.plannedAt && other != id(key) } -> Decision(ReconcileAction.CANCEL, reason = "DUPLICATE_INSTANT")
                        else -> fromRecovery(key.plannedAt, now)
                    }
                }
                OccurrenceStatus.DISMISSED, OccurrenceStatus.MISSED, OccurrenceStatus.EXPIRED ->
                    if (entry == null && s == OccurrenceStatus.EXPIRED) Decision.NONE else Decision(ReconcileAction.FINALIZE)
                OccurrenceStatus.RINGING -> {
                    val started = entry?.member?.ringStartedAt() ?: key.plannedAt
                    val deadline = minOf(started + AlarmRules.RING_CYCLE_MAX, expiresAt)
                    if (now < deadline) Decision(ReconcileAction.RESUME_RING, at = now, until = deadline) else Decision(ReconcileAction.TIME_OUT)
                }
                OccurrenceStatus.SNOOZED -> {
                    val stored = entry?.member?.nextRingAt(now) ?: return@associateWith Decision.NONE
                    val countdown = monotonicSnooze[key]
                    val end = if (countdown != null && countdown.snoozeUntil == stored) countdown.dueAt else stored
                    when {
                        now < end -> Decision(ReconcileAction.REGISTER_SNOOZE, at = end)
                        Duration.between(end, now) <= AlarmRules.LATE_RING_WINDOW -> lateRing(now, expiresAt)
                        else -> Decision(ReconcileAction.MARK_MISSED)
                    }
                }
            }
        }
    }

    /** Why a SCHEDULED occurrence goes, or null when the rule makes it. */
    private fun cancelReason(rule: AlarmPlan?, key: OccurrenceKey): String? = when {
        rule == null -> "OUT_OF_PLAN"
        rule.makes(key.version, key.plannedAt) -> null
        rule.deletedAt != null && key.plannedAt > rule.deletedAt -> "DELETED"
        rule.versions.any { it.version > key.version && it.effectiveAt < key.plannedAt } -> "SUPERSEDED"
        else -> "OUT_OF_PLAN"
    }

    private fun fromRecovery(plannedAt: Instant, now: Instant): Decision = when (Recovery.decide(plannedAt, now, handled = false)) {
        RecoveryAction.SCHEDULE -> Decision(ReconcileAction.REGISTER, at = plannedAt)
        RecoveryAction.LATE_RING -> lateRing(now, AlarmRules.expiresAt(plannedAt))
        RecoveryAction.MISSED -> Decision(ReconcileAction.MARK_MISSED)
        RecoveryAction.EXPIRED -> Decision(ReconcileAction.FINALIZE)
        RecoveryAction.ALREADY_HANDLED -> Decision.NONE
    }

    private fun lateRing(now: Instant, expiresAt: Instant) =
        Decision(ReconcileAction.LATE_RING, at = now, until = minOf(now + AlarmRules.LATE_RING_WINDOW, expiresAt))
}
