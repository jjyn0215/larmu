package app.larmu.shared.domain

import kotlinx.datetime.Instant

enum class CompactPhase { SCHEDULED, RINGING, SNOOZED }

/**
 * Minimal copy of one open occurrence for storage readable before the full ledger: the Android Direct Boot (DE) store
 * (PRD 6.3.7 "최소 시각/회차ID/…") or a limited-execution journal (6.5). It carries no rule, title, account or consent.
 *
 * This is a state transfer, not a decision: [seed] rebuilds a [MemberOccurrence] that the shared [MemberReducer] and
 * [Reconciler.reconcilePinned] judge exactly like the source state (status, next ring, ring deadline, snooze limit).
 * Terminal occurrences are never copied, so a dismissed/missed/expired occurrence cannot ring from the copy.
 */
data class CompactOccurrence(
    val occurrence: PlannedOccurrence,
    val phase: CompactPhase,
    val snoozeUntil: Instant? = null,
    /** When the snooze became known on this device; a snooze learned after it passed never rings (PRD 6.4). */
    val snoozeLearnedAt: Instant? = null,
    val ringCycleId: String? = null,
    val ringAt: Instant? = null,
    /** Conservative own+remote snooze total of the source ([MemberOccurrence.totalSnoozeCount]). */
    val totalSnoozes: Int = 0,
) {
    init {
        require(totalSnoozes in 0..MemberActionGate.MAX_TOTAL_SNOOZES) { "totalSnoozes out of range" }
        when (phase) {
            CompactPhase.SCHEDULED -> require(snoozeUntil == null && ringCycleId == null) { "scheduled copy has no snooze/ring" }
            CompactPhase.RINGING -> require(ringCycleId != null && ringAt != null && snoozeUntil == null) { "ringing copy needs cycle and start" }
            CompactPhase.SNOOZED -> require(snoozeUntil != null && snoozeLearnedAt != null && ringCycleId == null) { "snoozed copy needs until and learnedAt" }
        }
    }

    fun seed(userId: String): MemberOccurrence {
        val o = occurrence
        val base = MemberOccurrence(o.id, userId, o.plannedAt, null, confirmed = OwnState(ownSnoozeCount = totalSnoozes))
        return when (phase) {
            CompactPhase.SCHEDULED -> base
            CompactPhase.RINGING -> base.copy(marks = listOf(Mark.Ring(ringCycleId!!, ringAt!!, 1)), seq = 1)
            CompactPhase.SNOOZED -> base.copy(
                confirmed = OwnState(OwnKind.SNOOZED, snoozeUntil, ownSnoozeCount = totalSnoozes),
                confirmedSeq = 1, confirmedLearnedAt = snoozeLearnedAt, seq = 1,
            )
        }
    }

    companion object {
        /** Copy of [member] (null = never acted on) at [now]; null when the occurrence is terminal there. */
        fun of(occurrence: PlannedOccurrence, member: MemberOccurrence?, now: Instant): CompactOccurrence? {
            if (member == null) return if (now >= occurrence.expiresAt) null else CompactOccurrence(occurrence, CompactPhase.SCHEDULED)
            val total = member.totalSnoozeCount.coerceAtMost(MemberActionGate.MAX_TOTAL_SNOOZES)
            return when (member.status(now)) {
                MemberStatus.SCHEDULED -> CompactOccurrence(occurrence, CompactPhase.SCHEDULED, totalSnoozes = total)
                MemberStatus.RINGING -> member.currentRing!!.let {
                    CompactOccurrence(occurrence, CompactPhase.RINGING, ringCycleId = it.cycleId, ringAt = it.at, totalSnoozes = total)
                }
                MemberStatus.SNOOZED -> member.currentSnooze!!.let {
                    CompactOccurrence(occurrence, CompactPhase.SNOOZED, snoozeUntil = it.until, snoozeLearnedAt = it.learnedAt, totalSnoozes = total)
                }
                MemberStatus.DISMISSED, MemberStatus.MISSED, MemberStatus.EXPIRED -> null
            }
        }
    }
}
