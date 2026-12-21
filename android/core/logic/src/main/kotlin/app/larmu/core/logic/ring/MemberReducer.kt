package app.larmu.core.logic.ring

import app.larmu.core.logic.ActionScope
import app.larmu.core.logic.ActionType
import app.larmu.core.logic.AlarmRules
import app.larmu.core.logic.ApplyResult
import app.larmu.core.logic.Outcome
import app.larmu.core.logic.plan.Uuids
import app.larmu.core.logic.sync.Revisions
import java.time.Duration
import java.time.Instant

enum class OwnKind { NONE, SNOOZED, DISMISSED }

/** A person's own confirmed state of an occurrence as the server holds it (PRD 7.1). */
data class OwnState(
    val kind: OwnKind = OwnKind.NONE,
    val snoozeUntil: Instant? = null,
    val ownSnoozeCount: Int = 0,
    val remoteSnoozeCount: Int = 0,
    val revision: Long = 0,
    val actionAt: Instant? = null,
    val lastActionId: String? = null,
)

enum class OccurrenceStatus { SCHEDULED, RINGING, SNOOZED, DISMISSED, MISSED, EXPIRED }

/** Who ended the occurrence for this person: they did (on any of their devices), or a group member's applied action. */
enum class DismissSource { SELF, GROUP_APPLIED }

enum class JournalStatus { PENDING, ACCEPTED, REJECTED }

/** A group member's action on this person's occurrence, as delivered (PRD 7.1 effect). */
data class GroupEffect(
    val effectId: String,
    val type: ActionType,
    val occurrenceId: String,
    val targetUserId: String,
    val membershipEpoch: Long?,
    val targetConsentEpoch: Long,
    val expiresAt: Instant,
    val originActionId: String? = null,
    val snoozeUntil: Instant? = null,
    val snoozeCount: Int? = null,
    val remoteSnoozeCount: Int? = null,
    val ringingCycleId: String? = null,
)

/** This device's consent to receive one kind of group action, as it is now (PRD 3.1). */
data class ReceiverConsent(val allow: Boolean, val epoch: Long, val pendingRevoke: Boolean, val membershipEpoch: Long?)

/**
 * The state machine of one (occurrence, person) on one device and what follows from it (PRD 6.4, 7.1; SPEC.md 4.2): the
 * confirmed own state, this device's action journal, the group effects it received, and its marks (a ring started, a ring
 * missed, ended on this device only).
 *
 * Every change takes the next number of a counter on this device, and "latest" means the highest number: devices' clocks are
 * never compared. [membershipEpoch] is the person's membership epoch in the alarm's group as this device knows it (null: none).
 */
class MemberReducer(
    occurrenceId: String,
    self: String,
    val plannedAt: Instant,
    val membershipEpoch: Long?,
) {
    val occurrenceId: String = Uuids.canonical(occurrenceId)
    val self: String = Uuids.canonical(self)
    val expiresAt: Instant = AlarmRules.expiresAt(plannedAt)

    private var counter = 0L
    private fun next() = ++counter

    var confirmed: OwnState? = null
        private set
    /** The confirmed state's place in this device's order: the journal entry it confirmed, or when it came. */
    private var confirmedSeq = 0L
    private var confirmedArrivedAt: Instant? = null

    private class Entry(val actionId: String, val type: ActionType, val scope: ActionScope, val at: Instant, val snoozeUntil: Instant?, val seq: Long) {
        var status = JournalStatus.PENDING
    }

    private class EffectRecord(val effectId: String) {
        var effect: GroupEffect? = null
        var applied = false
        /** The counts every delivery of this effect carried, applied or refused (SPEC.md 4.2 거부의 흔적). */
        var snoozeCount = 0
        var remoteSnoozeCount = 0
        var reason: String? = null
        var revoked = false
        var seq = 0L
        var arrivedAt: Instant? = null
    }

    private class Ring(val cycleId: String, val at: Instant, val seq: Long)

    private val journal = mutableListOf<Entry>()
    private val effects = linkedMapOf<String, EffectRecord>()
    private val rings = mutableListOf<Ring>()
    private val misses = mutableListOf<Long>()
    private var dismissedHereSeq: Long? = null
    private val seenEvents = EventMemory()

    // ---- What follows from the state at a moment.

    val ownKind: OwnKind get() = confirmed?.kind ?: OwnKind.NONE
    val dismissedHere: Boolean get() = dismissedHereSeq != null

    fun journalStatus(actionId: String): JournalStatus? = journal.firstOrNull { it.actionId == actionId }?.status

    /** Whether the effect was applied; null when this device has no record of it. */
    fun effectApplied(effectId: String): Boolean? = effects[effectId]?.applied

    /** SELF when they ended it themselves (confirmed or in the journal, whatever its answer), else GROUP_APPLIED, else null. */
    fun dismissSource(): DismissSource? = when {
        confirmed?.kind == OwnKind.DISMISSED || journal.any { it.type == ActionType.DISMISS } -> DismissSource.SELF
        effects.values.any { it.applied && it.effect?.type == ActionType.DISMISS } -> DismissSource.GROUP_APPLIED
        else -> null
    }

    private sealed interface Step { val seq: Long }
    private class RingStep(val ring: Ring) : Step { override val seq get() = ring.seq }
    private class MissStep(override val seq: Long) : Step
    private class SnoozeStep(override val seq: Long, val until: Instant, val knownAt: Instant, val rank: Int) : Step

    /** The snoozes: the confirmed SNOOZED, journal SNOOZEs (any answer), applied SNOOZE effects. */
    private fun snoozes(): List<SnoozeStep> = buildList {
        val c = confirmed
        if (c != null && c.kind == OwnKind.SNOOZED && c.snoozeUntil != null) {
            add(SnoozeStep(confirmedSeq, c.snoozeUntil, confirmedArrivedAt ?: c.actionAt ?: plannedAt, rank = 1))
        }
        journal.filter { it.type == ActionType.SNOOZE && it.snoozeUntil != null }.forEach { add(SnoozeStep(it.seq, it.snoozeUntil!!, it.at, rank = 0)) }
        effects.values.filter { it.applied && it.effect?.type == ActionType.SNOOZE && it.effect?.snoozeUntil != null }
            .forEach { add(SnoozeStep(it.seq, it.effect!!.snoozeUntil!!, it.arrivedAt!!, rank = 0)) }
    }

    /**
     * The latest of the ring marks, miss marks and snoozes. A confirmed snooze shares its number with the journal entry it
     * confirmed; on that tie the confirmed snooze is the step, with its own end and the moment it arrived (SPEC.md 4.2).
     */
    private fun latestStep(): Step? {
        val steps: List<Step> = rings.map { RingStep(it) } + misses.map { MissStep(it) } + snoozes()
        return steps.maxWithOrNull(compareBy<Step> { it.seq }.thenBy { (it as? SnoozeStep)?.rank ?: 0 })
    }

    fun status(now: Instant): OccurrenceStatus {
        if (dismissSource() != null || dismissedHere) return OccurrenceStatus.DISMISSED
        val latest = latestStep()
        if (latest is MissStep) return OccurrenceStatus.MISSED
        if (now >= expiresAt) return OccurrenceStatus.EXPIRED
        return when (latest) {
            is RingStep -> OccurrenceStatus.RINGING
            is SnoozeStep -> OccurrenceStatus.SNOOZED
            else -> OccurrenceStatus.SCHEDULED
        }
    }

    /**
     * SCHEDULED: [plannedAt]. SNOOZED: the latest snooze's end, when this device knew it before it ended and it ends before the
     * close (a snooze learned late never makes a new ring). Else null.
     */
    fun nextRingAt(now: Instant): Instant? = when (status(now)) {
        OccurrenceStatus.SCHEDULED -> plannedAt
        OccurrenceStatus.SNOOZED -> (latestStep() as? SnoozeStep)?.takeIf { it.knownAt < it.until && it.until < expiresAt }?.until
        else -> null
    }

    /** When the ring of the latest step started (RINGING); null otherwise. */
    fun ringStartedAt(): Instant? = (latestStep() as? RingStep)?.ring?.at

    private fun currentCycle(): String? = (latestStep() as? RingStep)?.ring?.cycleId

    fun remoteSnoozeCount(): Int = maxOf(confirmed?.remoteSnoozeCount ?: 0, effects.values.maxOfOrNull { it.remoteSnoozeCount } ?: 0)

    fun totalSnoozeCount(): Int {
        val journalSnoozes = journal.count { it.type == ActionType.SNOOZE }
        val pendingSnoozes = journal.count { it.type == ActionType.SNOOZE && it.status == JournalStatus.PENDING }
        val own = maxOf((confirmed?.ownSnoozeCount ?: 0) + pendingSnoozes, journalSnoozes)
        return maxOf(own + remoteSnoozeCount(), effects.values.maxOfOrNull { it.snoozeCount } ?: 0)
    }

    fun canSnooze(now: Instant, minutes: Int): Boolean =
        status(now) == OccurrenceStatus.RINGING && minutes in AlarmRules.SNOOZE_STEPS &&
            totalSnoozeCount() < AlarmRules.TOTAL_SNOOZE_LIMIT && now + Duration.ofMinutes(minutes.toLong()) < expiresAt

    // ---- Events (SPEC.md 4.2 table): the first rule that matches decides.

    fun ringStarted(cycleId: String, at: Instant): Outcome {
        if (rings.any { it.cycleId == cycleId }) return Outcome.DUPLICATE
        val s = status(at)
        if (s == OccurrenceStatus.RINGING) return Outcome.rejected("ALREADY_RINGING")
        if (s != OccurrenceStatus.SCHEDULED && s != OccurrenceStatus.SNOOZED) return Outcome.rejected(s.name)
        rings += Ring(cycleId, at, next())
        return Outcome.APPLIED
    }

    /** The ring of [cycleId] ran its 10 minutes unanswered: missed, not dismissed. */
    fun ringTimedOut(cycleId: String, at: Instant): Outcome {
        val latest = latestStep()
        if (latest !is RingStep || latest.ring.cycleId != cycleId || status(at) != OccurrenceStatus.RINGING) return Outcome.STALE
        misses += next()
        return Outcome.APPLIED
    }

    /** Recovery found it missed (SPEC.md 4.1 MISSED). */
    fun recoveryMissed(at: Instant): Outcome {
        val s = status(at)
        if (s == OccurrenceStatus.MISSED) return Outcome.DUPLICATE
        if (s != OccurrenceStatus.SCHEDULED && s != OccurrenceStatus.SNOOZED) return Outcome.rejected(s.name)
        misses += next()
        return Outcome.APPLIED
    }

    /** 이 기기만 해제: it ends on this device only and is sent nowhere; [dismissSource] stays. */
    fun dismissedHere(at: Instant): Outcome {
        if (dismissedHere) return Outcome.DUPLICATE
        val s = status(at)
        if (s != OccurrenceStatus.RINGING && s != OccurrenceStatus.SNOOZED) return Outcome.rejected(s.name)
        dismissedHereSeq = next()
        return Outcome.APPLIED
    }

    /** The person acts on this device; a SNOOZE ends `at + snoozeMinutes`. */
    fun localAction(actionId: String, type: ActionType, at: Instant, snoozeMinutes: Int? = null, scope: ActionScope = ActionScope.SELF_DEVICES): Outcome {
        if (journal.any { it.actionId == actionId }) return Outcome.DUPLICATE
        val s = status(at)
        if (s == OccurrenceStatus.DISMISSED || s == OccurrenceStatus.MISSED || s == OccurrenceStatus.EXPIRED) return Outcome.rejected("TERMINAL")
        var until: Instant? = null
        if (type == ActionType.SNOOZE) {
            if (snoozeMinutes == null) return Outcome.rejected("INVALID_SNOOZE")
            if (s != OccurrenceStatus.RINGING) return Outcome.rejected("NOT_RINGING")
            if (snoozeMinutes !in AlarmRules.SNOOZE_STEPS) return Outcome.rejected("INVALID_SNOOZE")
            if (totalSnoozeCount() >= AlarmRules.TOTAL_SNOOZE_LIMIT) return Outcome.rejected("SNOOZE_LIMIT")
            until = at + Duration.ofMinutes(snoozeMinutes.toLong())
            if (until >= expiresAt) return Outcome.rejected("PAST_EXPIRY")
        }
        journal += Entry(actionId, type, scope, at, until, next())
        return Outcome.APPLIED
    }

    /** The server's answer to this device's action, with the confirmed state when it sent one. */
    fun actionResult(actionId: String, accepted: Boolean, at: Instant, state: OwnState? = null): Outcome {
        val entry = journal.firstOrNull { it.actionId == actionId } ?: return Outcome.rejected("UNKNOWN_ACTION")
        val wasPending = entry.status == JournalStatus.PENDING
        if (wasPending) entry.status = if (accepted) JournalStatus.ACCEPTED else JournalStatus.REJECTED
        val confirmedOutcome = state?.let { confirm(it, at) }
        return if (wasPending) Outcome.APPLIED else confirmedOutcome ?: Outcome.DUPLICATE
    }

    /** The confirmed state pushed by the server. [eventMembershipEpoch] must equal this device's exactly (null with null). */
    fun serverState(eventId: String, eventMembershipEpoch: Long?, state: OwnState, at: Instant): Outcome {
        if (!seenEvents.firstSighting(eventId)) return Outcome.DUPLICATE
        if (eventMembershipEpoch != membershipEpoch) return Outcome.rejected("MEMBERSHIP_EPOCH")
        return confirm(state, at)
    }

    /** A group member's action delivered to this device, judged with this device's consent now. */
    fun effect(eventId: String, effect: GroupEffect, consent: ReceiverConsent, at: Instant): Outcome {
        if (!seenEvents.firstSighting(eventId)) return Outcome.DUPLICATE
        val known = effects[effect.effectId]
        if (known != null && !known.revoked) return Outcome.DUPLICATE
        if (known != null) {
            // Revoked (before it came or after it was applied): refused, but its counts still count; an applied one stays applied.
            known.count(effect)
            if (known.effect == null) { known.effect = effect; known.arrivedAt = at; known.reason = "REVOKED" }
            return Outcome.rejected("REVOKED")
        }
        val record = EffectRecord(effect.effectId).also { it.effect = effect; it.arrivedAt = at; it.count(effect) }
        effects[effect.effectId] = record
        val reason = receiveCheck(effect, consent, at)
        if (reason != null) {
            record.reason = reason
            return Outcome.rejected(reason)
        }
        record.applied = true
        record.seq = next()
        return Outcome.APPLIED
    }

    /** The sender took the action back: an applied effect stays (no ring again), one not yet here is refused when it comes. */
    fun effectRevoked(eventId: String, effectId: String, at: Instant): Outcome {
        if (!seenEvents.firstSighting(eventId)) return Outcome.DUPLICATE
        val record = effects.getOrPut(effectId) { EffectRecord(effectId) }
        if (record.revoked) return Outcome.DUPLICATE
        record.revoked = true
        return Outcome.APPLIED
    }

    private fun EffectRecord.count(e: GroupEffect) {
        snoozeCount = maxOf(snoozeCount, e.snoozeCount ?: 0)
        remoteSnoozeCount = maxOf(remoteSnoozeCount, e.remoteSnoozeCount ?: 0)
    }

    /** SPEC.md 4.2 수신 검사, in order. */
    private fun receiveCheck(e: GroupEffect, consent: ReceiverConsent, at: Instant): String? {
        val s = status(at)
        return when {
            !sameId(e.occurrenceId, occurrenceId) || !sameId(e.targetUserId, self) -> "WRONG_TARGET"
            e.membershipEpoch != membershipEpoch || consent.membershipEpoch != e.membershipEpoch -> "MEMBERSHIP_EPOCH"
            at >= e.expiresAt -> "TTL_EXPIRED"
            at >= expiresAt -> "OCCURRENCE_CLOSED"
            consent.pendingRevoke -> "PENDING_REVOKE"
            !consent.allow -> "CONSENT_OFF"
            consent.epoch != e.targetConsentEpoch -> "CONSENT_EPOCH"
            s == OccurrenceStatus.DISMISSED || s == OccurrenceStatus.MISSED || s == OccurrenceStatus.EXPIRED -> "TERMINAL"
            e.type == ActionType.SNOOZE && s != OccurrenceStatus.RINGING -> "NOT_RINGING"
            e.type == ActionType.SNOOZE && currentCycle() != e.ringingCycleId -> "CYCLE_MISMATCH"
            e.type == ActionType.SNOOZE && (e.snoozeUntil == null || e.snoozeUntil <= at || e.snoozeUntil >= expiresAt) -> "INVALID_SNOOZE"
            else -> null
        }
    }

    /**
     * 확정 반영: the revision guard (a current revision 0 counts as none); a confirmed DISMISSED is never replaced by anything
     * else. A taken state confirms the pending journal entries up to the one it names (lastActionId) and stands at that entry
     * in this device's order (when came, if it names none): later local actions are newer.
     */
    private fun confirm(state: OwnState, at: Instant): Outcome {
        val current = confirmed?.revision?.takeIf { it != 0L }
        when (Revisions.guard(current, state.revision)) {
            ApplyResult.DUPLICATE -> return Outcome.DUPLICATE
            ApplyResult.STALE -> return Outcome.STALE
            else -> Unit
        }
        if (confirmed?.kind == OwnKind.DISMISSED && state.kind != OwnKind.DISMISSED) return Outcome.rejected("TERMINAL")
        confirmed = state
        confirmedArrivedAt = at
        val named = state.lastActionId?.let { id -> journal.firstOrNull { it.actionId == id } }
        if (named != null) {
            journal.filter { it.seq <= named.seq && it.status == JournalStatus.PENDING }.forEach { it.status = JournalStatus.ACCEPTED }
            confirmedSeq = named.seq
        } else {
            confirmedSeq = next()
        }
        return Outcome.APPLIED
    }

    private fun sameId(a: String, b: String) = a.equals(b, ignoreCase = true)
}

/**
 * The eventIds seen for the first time, the most recent [AlarmRules.EVENT_MEMORY] of them (SPEC.md 4.2): the 65th new one forgets
 * the oldest, and one seen again keeps its place. A forgotten eventId counts as new when it comes back.
 */
private class EventMemory {
    private val ids = LinkedHashSet<String>()

    /** Remembers [eventId] and returns true the first time; false while it is remembered. */
    fun firstSighting(eventId: String): Boolean {
        if (eventId in ids) return false
        ids += eventId
        if (ids.size > AlarmRules.EVENT_MEMORY) ids.remove(ids.first())
        return true
    }
}
