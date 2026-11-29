package app.larmu.shared.domain

import kotlinx.datetime.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/** PRD 3.1 종료 기준·6.3.9 지연 복구. Platform adapters read these, never redefine them. */
object RingingContract {
    /** One Android/Desktop ringing cycle auto-stops (unanswered) after this. */
    val MAX_RINGING: Duration = 10.minutes
    /** A skipped or reboot-delayed occurrence may ring once late within this window. */
    val LATE_RING_WINDOW: Duration = 10.minutes
    /** Domain occurrence closes this long after the first planned instant. */
    val OCCURRENCE_EXPIRY: Duration = 60.minutes

    /** A ringing cycle stops after 10 minutes or at the occurrence expiry, whichever comes first. */
    fun ringDeadline(startedAt: Instant, expiresAt: Instant): Instant = minOf(startedAt + MAX_RINGING, expiresAt)

    /**
     * S1-d9: whether an occurrence is the account's to ring — on time, late (≤10분) or as missed (≤60분) — on every platform.
     * An alarm owns its occurrences from the moment it came to the server ([ringableFrom], the server's acceptance of an
     * import): an earlier one belonged to the device that had the alarm then, so it counts only where something [recorded] it
     * (that device's local ledger, or a member state a device reported). Not-yet-due occurrences by this clock ([plannedAt] >
     * [now]) are always kept: a clock behind the server's may move an alarm, never drop it. `null` [ringableFrom]: no bound.
     */
    fun ringable(plannedAt: Instant, now: Instant, ringableFrom: Instant?, recorded: Boolean): Boolean =
        recorded || ringableFrom == null || plannedAt > ringableFrom || plannedAt > now

    /**
     * S1-d9: the one lower bound [ringable] reads — the latest of the bounds that apply (null ones don't): the alarm's
     * `ringableFrom` (it came to the server), the member's `optedInAt` (a group alarm taken part in only since then) and, for a
     * browser, its ringing registration (it rang nothing before). A phone combines the first two.
     */
    fun boundOf(vararg bounds: Instant?): Instant? = bounds.filterNotNull().maxOrNull()
}

enum class RecoveryAction {
    /** Planned instant still in the future: register it. */
    SCHEDULE,
    /** Due and unhandled within the late-ring window: ring once now. */
    LATE_RING,
    /** Past the late-ring window but the occurrence is still open: record unanswered/missed, no ring. */
    MISSED,
    /** Domain occurrence closed: record expiry, never ring again (PRD 3.1). */
    EXPIRED,
    /** Already started, dismissed or cancelled: nothing to do even if the clock moved back. */
    ALREADY_HANDLED,
}

/**
 * Timing decision for one due-or-future instant; [Reconciler] applies it with ledger/reducer state.
 * With `late = now - plannedAt` (fixtures/recovery.json pins every boundary):
 * - `now < plannedAt` → SCHEDULE.
 * - `0 <= late <= 10min` → LATE_RING. `now == plannedAt` is already due: the OS alarm should be
 *   firing, and registering a trigger at a non-future instant only fires it immediately anyway, so
 *   it is treated as a zero-late ring through the same alarm-trigger path.
 * - `10min < late < 60min` → MISSED.
 * - `late >= 60min` → EXPIRED; the domain occurrence closes at exactly plannedAt+60min.
 * [handled] wins over every other case.
 */
object RecoveryPolicy {
    fun decide(plannedAt: Instant, now: Instant, handled: Boolean): RecoveryAction {
        if (handled) return RecoveryAction.ALREADY_HANDLED
        if (now < plannedAt) return RecoveryAction.SCHEDULE
        val late = now - plannedAt
        return when {
            late <= RingingContract.LATE_RING_WINDOW -> RecoveryAction.LATE_RING
            late < RingingContract.OCCURRENCE_EXPIRY -> RecoveryAction.MISSED
            else -> RecoveryAction.EXPIRED
        }
    }
}

/** One locally known occurrence of an alarm (PRD 6.2 로컬 원장: desired/applied, tombstone, outcome). */
data class LedgerEntry(
    val occurrence: PlannedOccurrence,
    /** Tombstone: superseded/deleted/duplicate. A cancelled ID is never registered again. */
    val cancelled: Boolean = false,
    /** Outcome recorded and OS reservation released; nothing more to do. */
    val finalized: Boolean = false,
    val member: MemberOccurrence? = null,
)

enum class ReconcileAction {
    /** Arm (or idempotently re-arm) the OS alarm at plannedAt. */
    REGISTER,
    /** Arm the snooze re-ring at snoozeUntil. */
    REGISTER_SNOOZE,
    /** Ring once now (≤10 min late), PRD 6.3.9. */
    LATE_RING,
    /** Ringing cycle interrupted (process death/reboot) and still inside its deadline: resume. */
    RESUME_RING,
    /** Ringing cycle passed its deadline: feed [MemberEvent.RingTimedOut]. */
    TIME_OUT,
    /** Late window passed without ringing: feed [MemberEvent.RecoveryMissed]. */
    MARK_MISSED,
    /** Terminal status: record the outcome once and release the OS reservation. */
    FINALIZE,
    /** Not part of the plan anymore and never started: cancel and keep the tombstone. */
    CANCEL,
    NONE,
}

enum class CancelReason { SUPERSEDED, DELETED, OUT_OF_PLAN, DUPLICATE_INSTANT }

/**
 * Same-boot snooze countdown (PRD 6.3.9): the platform measured [dueAt] on its monotonic clock and expressed it in the
 * current wall time. It applies only while the member's current snooze still ends at [snoozeUntil] (the UTC value the
 * action recorded); after a reboot or a different snooze the UTC value is used.
 */
data class MonotonicSnooze(val snoozeUntil: Instant, val dueAt: Instant)

data class ReconcileDecision(
    val occurrence: PlannedOccurrence,
    val action: ReconcileAction,
    /** Trigger instant for REGISTER/REGISTER_SNOOZE, `now` for LATE_RING/RESUME_RING. */
    val at: Instant? = null,
    val cancelReason: CancelReason? = null,
    /** LATE_RING/RESUME_RING: when this ringing cycle must stop (10 min or occurrence expiry). */
    val ringUntil: Instant? = null,
)

/**
 * Self-healing reconcile of one alarm (PRD 6.3.6/6.3.9, 6.3 마지막 단락, FR-014). Inputs are the shared plan and
 * the local ledger; the result is idempotent so it can run on every app start, push, boot or time change.
 * - The plan decides future occurrences; started/responded ones keep their schedule version.
 * - Never-started ledger entries that the plan no longer produces are cancelled (tombstone, no regeneration).
 * - Due occurrences go through [RecoveryPolicy] (10 min late ring, MISSED, 60 min expiry).
 * - A new-version occurrence at the same instant as a started/responded one of the same alarm is suppressed.
 * - S1-d9: a due occurrence planned at or before the timeline's `ringableFrom` is not generated from the plan — no late ring, no
 *   missed mark ([RingingContract.ringable]); a ledger entry for it still decides as above.
 */
object Reconciler {
    const val ARMED_AHEAD = 2

    fun reconcile(
        timeline: ScheduleTimeline?, ledger: List<LedgerEntry>, now: Instant, armedAhead: Int = ARMED_AHEAD,
        snoozeClock: Map<String, MonotonicSnooze> = emptyMap(),
    ): List<ReconcileDecision> = decide(timeline, ledger, now, armedAhead, pinned = false, snoozeClock)

    /**
     * Reconcile without the rule, for storage readable before the full ledger (Android Direct Boot DE copy, PRD 6.3.7).
     * Every entry is trusted as still planned: nothing new is generated (the copy already holds the next armed
     * occurrences) and nothing is cancelled as out of plan (explicit cancels never reach this list). All other decisions
     * (late ring, resume, timeout, missed, snooze, expiry, same-instant dedupe) take the same path as [reconcile].
     */
    fun reconcilePinned(ledger: List<LedgerEntry>, now: Instant, snoozeClock: Map<String, MonotonicSnooze> = emptyMap()): List<ReconcileDecision> =
        decide(null, ledger, now, 0, pinned = true, snoozeClock)

    private fun decide(
        timeline: ScheduleTimeline?, ledger: List<LedgerEntry>, now: Instant, armedAhead: Int, pinned: Boolean,
        snoozeClock: Map<String, MonotonicSnooze>,
    ): List<ReconcileDecision> {
        val byId = ledger.associateBy { it.occurrence.id }
        val candidates = linkedMapOf<String, PlannedOccurrence>()
        ledger.forEach { candidates[it.occurrence.id] = it.occurrence }
        if (timeline != null) {
            OccurrencePlanner.plan(timeline, now - RingingContract.OCCURRENCE_EXPIRY, now + 1.milliseconds)
                .filter { RingingContract.ringable(it.plannedAt, now, timeline.ringableFrom, recorded = it.id in byId) }
                .forEach { candidates.getOrPut(it.id) { it } }
            OccurrencePlanner.next(timeline, now, armedAhead).forEach { candidates.getOrPut(it.id) { it } }
        }
        // One status function for both the dedupe set and the per-candidate decision. Only SCHEDULED candidates
        // are deduplicated, so an expired entry without member state could never suppress anything: a candidate at
        // the same instant is expired too (reconcile.json review #5 scenarios pin this).
        val respondedInstants = ledger.filter { e -> !e.cancelled && statusOf(e.occurrence, e, now) != MemberStatus.SCHEDULED }
            .map { it.occurrence.plannedAt to it.occurrence.id }

        return candidates.values.sortedWith(compareBy({ it.plannedAt }, { it.id })).map { o ->
            val entry = byId[o.id]
            val status = statusOf(o, entry, now)
            when {
                entry?.cancelled == true -> ReconcileDecision(o, ReconcileAction.NONE)
                entry?.finalized == true -> ReconcileDecision(o, ReconcileAction.NONE)
                status == MemberStatus.SCHEDULED -> scheduled(if (pinned) null else cancelReason(timeline, o), o, now, respondedInstants)
                status.isTerminal -> ReconcileDecision(o, if (entry == null && status == MemberStatus.EXPIRED) ReconcileAction.NONE else ReconcileAction.FINALIZE)
                status == MemberStatus.RINGING -> {
                    val ring = entry!!.member!!.currentRing!!
                    val deadline = RingingContract.ringDeadline(ring.at, o.expiresAt)
                    if (now < deadline) ReconcileDecision(o, ReconcileAction.RESUME_RING, now, ringUntil = deadline) else ReconcileDecision(o, ReconcileAction.TIME_OUT)
                }
                else -> snoozed(entry!!.member!!, o, now, snoozeClock[o.id])
            }
        }
    }

    /** Member status if known, otherwise time alone: unstarted until expiry, then EXPIRED. */
    private fun statusOf(o: PlannedOccurrence, entry: LedgerEntry?, now: Instant): MemberStatus =
        entry?.member?.status(now) ?: if (now >= o.expiresAt) MemberStatus.EXPIRED else MemberStatus.SCHEDULED

    private fun scheduled(reason: CancelReason?, o: PlannedOccurrence, now: Instant, responded: List<Pair<Instant, String>>): ReconcileDecision {
        if (reason != null) return ReconcileDecision(o, ReconcileAction.CANCEL, cancelReason = reason)
        if (responded.any { (at, id) -> at == o.plannedAt && id != o.id }) return ReconcileDecision(o, ReconcileAction.CANCEL, cancelReason = CancelReason.DUPLICATE_INSTANT)
        return when (RecoveryPolicy.decide(o.plannedAt, now, handled = false)) {
            RecoveryAction.SCHEDULE -> ReconcileDecision(o, ReconcileAction.REGISTER, o.plannedAt)
            RecoveryAction.LATE_RING -> lateRing(o, now)
            RecoveryAction.MISSED -> ReconcileDecision(o, ReconcileAction.MARK_MISSED)
            RecoveryAction.EXPIRED, RecoveryAction.ALREADY_HANDLED -> ReconcileDecision(o, ReconcileAction.FINALIZE)
        }
    }

    private fun snoozed(member: MemberOccurrence, o: PlannedOccurrence, now: Instant, clock: MonotonicSnooze?): ReconcileDecision {
        // A snooze learned only after it was due never creates a new ring; it closes at expiry.
        val stored = member.nextRingAt(now) ?: return ReconcileDecision(o, ReconcileAction.NONE)
        // Within the boot that recorded it, the countdown is monotonic: a wall-clock change neither delays nor skips it.
        val until = clock?.takeIf { it.snoozeUntil == stored }?.dueAt ?: stored
        if (now < until) return ReconcileDecision(o, ReconcileAction.REGISTER_SNOOZE, until)
        return when (RecoveryPolicy.decide(until, now, handled = false)) {
            RecoveryAction.LATE_RING -> lateRing(o, now)
            else -> ReconcileDecision(o, ReconcileAction.MARK_MISSED)
        }
    }

    private fun lateRing(o: PlannedOccurrence, now: Instant) =
        ReconcileDecision(o, ReconcileAction.LATE_RING, now, ringUntil = RingingContract.ringDeadline(now, o.expiresAt))

    private fun cancelReason(timeline: ScheduleTimeline?, o: PlannedOccurrence): CancelReason? {
        if (timeline == null) return CancelReason.OUT_OF_PLAN
        if (OccurrencePlanner.verify(timeline, o.scheduleVersion, o.plannedAt) != null) return null
        val deleted = timeline.deletedAt
        return when {
            deleted != null && o.plannedAt > deleted -> CancelReason.DELETED
            timeline.versions.any { it.version > o.scheduleVersion && it.effectiveAt < o.plannedAt } -> CancelReason.SUPERSEDED
            else -> CancelReason.OUT_OF_PLAN
        }
    }
}
