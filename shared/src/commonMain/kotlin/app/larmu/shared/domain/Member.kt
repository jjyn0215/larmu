package app.larmu.shared.domain

import kotlinx.datetime.Instant
import kotlin.time.Duration.Companion.minutes

/**
 * Effective per-member status of one occurrence (PRD 7.1 MemberOccurrenceState + device execution).
 * Terminal: DISMISSED (user or applied group effect), MISSED (ring cycle unanswered or late window passed),
 * EXPIRED (plannedAt+60min). Terminal states never ring again (PRD 3.1 종료 기준).
 */
enum class MemberStatus {
    SCHEDULED, RINGING, SNOOZED, DISMISSED, MISSED, EXPIRED;
    val isTerminal: Boolean get() = this == DISMISSED || this == MISSED || this == EXPIRED
}

/** The user's own USER-action state; server-authoritative via memberStateRevision. Never written by others. */
enum class OwnKind { NONE, SNOOZED, DISMISSED }

data class OwnState(
    val kind: OwnKind = OwnKind.NONE,
    val snoozeUntil: Instant? = null,
    val ownSnoozeCount: Int = 0,
    /** MemberActionGate remote counter echoed by the server (accepted, not necessarily applied). */
    val remoteSnoozeCount: Int = 0,
    val revision: Long = 0,
    val actionAt: Instant? = null,
    val lastActionId: String? = null,
)

/** Remote effect as delivered to the target (PRD 7.1 RemoteEffect, 7.3 STOP/SNOOZE_OCCURRENCE GROUP_REMOTE). */
data class RemoteEffect(
    val effectId: String,
    val originActionId: String,
    val occurrenceId: String,
    val targetUserId: String,
    val type: ActionType,
    val targetConsentEpoch: Long,
    val membershipEpoch: Long?,
    /** Control TTL (≤120s, ≤ snoozeUntil, ≤ occurrence expiry). */
    val expiresAt: Instant,
    val snoozeUntil: Instant? = null,
    val snoozeCount: Int? = null,
    val remoteSnoozeCount: Int? = null,
    val ringingCycleId: String? = null,
)

enum class EffectRejection {
    WRONG_TARGET, MEMBERSHIP_EPOCH, TTL_EXPIRED, OCCURRENCE_CLOSED, PENDING_REVOKE, CONSENT_OFF, CONSENT_EPOCH,
    TERMINAL, NOT_RINGING, CYCLE_MISMATCH, INVALID_SNOOZE, REVOKED,
}

enum class JournalStatus { PENDING, ACCEPTED, REJECTED }

/** Local action journal entry; executed immediately, uploaded later (PRD 6.4 오프라인 행동). */
data class JournalEntry(
    val actionId: String,
    val type: ActionType,
    val scope: ActionScope,
    val at: Instant,
    val snoozeUntil: Instant?,
    val baseRevision: Long,
    val status: JournalStatus,
    val seq: Long,
)

/** Device-local EffectApplication ledger row. A rejected or revoked effect is remembered so replays stay no-ops. */
data class EffectRecord(
    val effectId: String,
    val type: ActionType?,
    val applied: Boolean,
    val rejection: EffectRejection?,
    val revoked: Boolean,
    val snoozeUntil: Instant?,
    val snoozeCount: Int?,
    val remoteSnoozeCount: Int?,
    val seq: Long,
    val learnedAt: Instant,
)

/** Device-local execution marks. Ordering uses a local sequence, not cross-device clocks. */
sealed interface Mark {
    val seq: Long
    data class Ring(val cycleId: String, val at: Instant, override val seq: Long) : Mark
    data class Miss(val at: Instant, override val seq: Long) : Mark
    /** 이 기기만 해제 ([MemberEvent.DismissedHere]): this device's end of the occurrence, known to no one else. */
    data class DismissedHere(val at: Instant, override val seq: Long) : Mark
}

sealed interface MemberEvent {
    /** This device started a ringing cycle (alarm trigger, late ring or snooze due). */
    data class RingStarted(val cycleId: String, val at: Instant) : MemberEvent
    /** 10-minute (or expiry) auto stop with no response: unanswered, never a user dismissal. */
    data class RingTimedOut(val cycleId: String, val at: Instant) : MemberEvent
    /** Reconcile found the occurrence past its late-ring window without ringing. */
    data class RecoveryMissed(val at: Instant) : MemberEvent
    /**
     * 이 기기만 해제 (PRD 4 울림 화면 원칙, A5): the user ended a ringing or snoozed occurrence on this device only. Sent
     * nowhere — no server state, no history or group view elsewhere — and terminal here: a later snooze from another own
     * device (SELF) or the group does not ring this device again (web '이 브라우저만 해제', web-ringing-plan 2.4 ④).
     */
    data class DismissedHere(val at: Instant) : MemberEvent
    /** The user's own dismiss/snooze on this device. */
    data class LocalAction(val actionId: String, val type: ActionType, val scope: ActionScope, val at: Instant, val snoozeMinutes: Int? = null) : MemberEvent
    /** Server response to an uploaded action: accepted, or 409/422 with the confirmed state to reconcile. */
    data class ActionResult(val actionId: String, val accepted: Boolean, val state: OwnState?, val at: Instant) : MemberEvent
    /** MEMBER_STATE_CHANGED or an own-device (SELF) STOP/SNOOZE command carrying memberStateRevision. */
    data class ServerState(val eventId: String, val membershipEpoch: Long?, val state: OwnState, val at: Instant) : MemberEvent
    /** GROUP_REMOTE STOP/SNOOZE for this user, checked against the local consent at receipt. */
    data class EffectDelivered(val eventId: String, val effect: RemoteEffect, val consent: ReceiverConsent, val at: Instant) : MemberEvent
    /** REMOTE_EFFECT_REVOKED: blocks a not-yet-applied effect; an applied one is not undone (no auto re-ring). */
    data class EffectRevoked(val eventId: String, val effectId: String, val at: Instant) : MemberEvent
}

/**
 * Per (occurrence, user) state on one device. Own state (confirmed + journal) and applied remote effects are
 * kept apart (PRD 6.4 effect와 상태 분리); [status] derives the effective view.
 */
data class MemberOccurrence(
    val occurrenceId: String,
    val userId: String,
    val plannedAt: Instant,
    val membershipEpoch: Long?,
    val confirmed: OwnState = OwnState(),
    val confirmedSeq: Long = 0,
    val confirmedLearnedAt: Instant? = null,
    val journal: List<JournalEntry> = emptyList(),
    val effects: List<EffectRecord> = emptyList(),
    val marks: List<Mark> = emptyList(),
    val seq: Long = 0,
    val seen: SeenEvents = SeenEvents(),
) {
    val expiresAt: Instant get() = plannedAt + RingingContract.OCCURRENCE_EXPIRY

    /** Effective dismissal source: own (any device) beats an applied group effect for history. */
    val dismissSource: ResponseVisibility.Source? get() = when {
        confirmed.kind == OwnKind.DISMISSED || journal.any { it.type == ActionType.DISMISS } -> ResponseVisibility.Source.SELF
        effects.any { it.applied && it.type == ActionType.DISMISS } -> ResponseVisibility.Source.GROUP_APPLIED
        else -> null
    }

    internal data class Snooze(val until: Instant, val seq: Long, val learnedAt: Instant)

    internal fun snoozes(): List<Snooze> = buildList {
        if (confirmed.kind == OwnKind.SNOOZED && confirmed.snoozeUntil != null) add(Snooze(confirmed.snoozeUntil, confirmedSeq, confirmedLearnedAt ?: confirmed.actionAt ?: plannedAt))
        journal.filter { it.type == ActionType.SNOOZE }.forEach { add(Snooze(it.snoozeUntil!!, it.seq, it.at)) }
        effects.filter { it.applied && it.type == ActionType.SNOOZE }.forEach { add(Snooze(it.snoozeUntil!!, it.seq, it.learnedAt)) }
    }

    /** Latest phase by local sequence: a ring, a miss, or a snooze. */
    private fun latestPhase(): Any? {
        val snooze = snoozes().maxByOrNull { it.seq }
        val mark = marks.maxByOrNull { it.seq }
        return when {
            snooze == null -> mark
            mark == null -> snooze
            snooze.seq > mark.seq -> snooze
            else -> mark
        }
    }

    /** Ended here only ([MemberEvent.DismissedHere]); [dismissSource] stays the shared view (own or group, as others know it). */
    val dismissedHere: Boolean get() = marks.any { it is Mark.DismissedHere }

    fun status(now: Instant): MemberStatus {
        if (dismissSource != null || dismissedHere) return MemberStatus.DISMISSED
        val latest = latestPhase()
        if (latest is Mark.Miss) return MemberStatus.MISSED
        if (now >= expiresAt) return MemberStatus.EXPIRED
        return when (latest) {
            is Mark.Ring -> MemberStatus.RINGING
            is Snooze -> MemberStatus.SNOOZED
            else -> MemberStatus.SCHEDULED
        }
    }

    val currentRing: Mark.Ring? get() = latestPhase() as? Mark.Ring

    /** The snooze that is the latest phase, if any (copied by [CompactOccurrence]). */
    internal val currentSnooze: Snooze? get() = latestPhase() as? Snooze

    /**
     * When this device should (re)start ringing: plannedAt while SCHEDULED; snoozeUntil while SNOOZED unless the
     * snooze was learned after it passed (PRD 6.4: 지난 스누즈로 새 울림 금지). Late/missed handling is the
     * [Reconciler]'s job.
     */
    fun nextRingAt(now: Instant): Instant? = when (status(now)) {
        MemberStatus.SCHEDULED -> plannedAt
        MemberStatus.SNOOZED -> (latestPhase() as Snooze).let { if (it.learnedAt < it.until && it.until < expiresAt) it.until else null }
        else -> null
    }

    val remoteSnoozeCount: Int get() = maxOf(confirmed.remoteSnoozeCount, effects.maxOfOrNull { it.remoteSnoozeCount ?: 0 } ?: 0)

    /**
     * Conservative total (own + remote) used to gate a new own snooze: local executions are never forgotten
     * and server counts only raise it (PRD 7.1: 재접속 시 원격 충돌을 합쳐 신규 허용을 차단).
     */
    val totalSnoozeCount: Int get() {
        val pending = journal.count { it.type == ActionType.SNOOZE && it.status == JournalStatus.PENDING }
        val executed = journal.count { it.type == ActionType.SNOOZE }
        val own = maxOf(confirmed.ownSnoozeCount + pending, executed)
        return maxOf(own + remoteSnoozeCount, effects.maxOfOrNull { it.snoozeCount ?: 0 } ?: 0)
    }

    fun canSnooze(now: Instant, minutes: Int): Boolean =
        status(now) == MemberStatus.RINGING && minutes in Participation.SNOOZE_MINUTES &&
            totalSnoozeCount < MemberActionGate.MAX_TOTAL_SNOOZES && now + minutes.minutes < expiresAt
}

object MemberReducer {
    data class Reduced(val state: MemberOccurrence, val outcome: Outcome, val reason: String? = null)

    fun reduce(s: MemberOccurrence, event: MemberEvent): Reduced = when (event) {
        is MemberEvent.RingStarted -> ringStarted(s, event)
        is MemberEvent.RingTimedOut -> ringTimedOut(s, event)
        is MemberEvent.RecoveryMissed -> recoveryMissed(s, event)
        is MemberEvent.DismissedHere -> dismissedHere(s, event)
        is MemberEvent.LocalAction -> localAction(s, event)
        is MemberEvent.ActionResult -> actionResult(s, event)
        is MemberEvent.ServerState -> serverState(s, event)
        is MemberEvent.EffectDelivered -> effectDelivered(s, event)
        is MemberEvent.EffectRevoked -> effectRevoked(s, event)
    }

    fun reduceAll(s: MemberOccurrence, events: List<MemberEvent>): Pair<MemberOccurrence, List<Reduced>> {
        var state = s
        val results = events.map { e -> reduce(state, e).also { state = it.state } }
        return state to results
    }

    private fun rejected(s: MemberOccurrence, reason: String) = Reduced(s, Outcome.REJECTED, reason)

    private fun ringStarted(s: MemberOccurrence, e: MemberEvent.RingStarted): Reduced {
        if (s.marks.any { it is Mark.Ring && it.cycleId == e.cycleId }) return Reduced(s, Outcome.DUPLICATE)
        when (val status = s.status(e.at)) {
            MemberStatus.SCHEDULED, MemberStatus.SNOOZED -> Unit
            MemberStatus.RINGING -> return rejected(s, "ALREADY_RINGING")
            else -> return rejected(s, status.name)
        }
        val seq = s.seq + 1
        return Reduced(s.copy(marks = s.marks + Mark.Ring(e.cycleId, e.at, seq), seq = seq), Outcome.APPLIED)
    }

    private fun ringTimedOut(s: MemberOccurrence, e: MemberEvent.RingTimedOut): Reduced {
        val ring = s.currentRing
        if (ring == null || ring.cycleId != e.cycleId || s.status(e.at) != MemberStatus.RINGING) return Reduced(s, Outcome.STALE)
        val seq = s.seq + 1
        return Reduced(s.copy(marks = s.marks + Mark.Miss(e.at, seq), seq = seq), Outcome.APPLIED)
    }

    private fun recoveryMissed(s: MemberOccurrence, e: MemberEvent.RecoveryMissed): Reduced {
        val status = s.status(e.at)
        if (status == MemberStatus.MISSED) return Reduced(s, Outcome.DUPLICATE)
        if (status != MemberStatus.SCHEDULED && status != MemberStatus.SNOOZED) return rejected(s, status.name)
        val seq = s.seq + 1
        return Reduced(s.copy(marks = s.marks + Mark.Miss(e.at, seq), seq = seq), Outcome.APPLIED)
    }

    /** Only a ringing or snoozed occurrence ends here; once is enough. */
    private fun dismissedHere(s: MemberOccurrence, e: MemberEvent.DismissedHere): Reduced {
        if (s.dismissedHere) return Reduced(s, Outcome.DUPLICATE)
        val status = s.status(e.at)
        if (status != MemberStatus.RINGING && status != MemberStatus.SNOOZED) return rejected(s, status.name)
        val seq = s.seq + 1
        return Reduced(s.copy(marks = s.marks + Mark.DismissedHere(e.at, seq), seq = seq), Outcome.APPLIED)
    }

    private fun localAction(s: MemberOccurrence, e: MemberEvent.LocalAction): Reduced {
        if (s.journal.any { it.actionId == e.actionId }) return Reduced(s, Outcome.DUPLICATE)
        val status = s.status(e.at)
        if (status.isTerminal) return rejected(s, "TERMINAL")
        val until = when (e.type) {
            ActionType.DISMISS -> null
            ActionType.SNOOZE -> {
                val minutes = e.snoozeMinutes ?: return rejected(s, "INVALID_SNOOZE")
                if (status != MemberStatus.RINGING) return rejected(s, "NOT_RINGING")
                if (minutes !in Participation.SNOOZE_MINUTES) return rejected(s, "INVALID_SNOOZE")
                if (s.totalSnoozeCount >= MemberActionGate.MAX_TOTAL_SNOOZES) return rejected(s, "SNOOZE_LIMIT")
                (e.at + minutes.minutes).also { if (it >= s.expiresAt) return rejected(s, "PAST_EXPIRY") }
            }
        }
        val seq = s.seq + 1
        val entry = JournalEntry(e.actionId, e.type, e.scope, e.at, until, s.confirmed.revision, JournalStatus.PENDING, seq)
        return Reduced(s.copy(journal = s.journal + entry, seq = seq), Outcome.APPLIED)
    }

    private fun actionResult(s: MemberOccurrence, e: MemberEvent.ActionResult): Reduced {
        val entry = s.journal.firstOrNull { it.actionId == e.actionId } ?: return rejected(s, "UNKNOWN_ACTION")
        val status = if (e.accepted) JournalStatus.ACCEPTED else JournalStatus.REJECTED
        val marked = s.copy(journal = s.journal.map { if (it.actionId == e.actionId && it.status == JournalStatus.PENDING) it.copy(status = status) else it })
        if (e.state == null) return Reduced(marked, if (entry.status == JournalStatus.PENDING) Outcome.APPLIED else Outcome.DUPLICATE)
        val applied = applyConfirmed(marked, e.state, e.at)
        return Reduced(applied.state, if (entry.status == JournalStatus.PENDING) Outcome.APPLIED else applied.outcome, applied.reason)
    }

    private fun serverState(s: MemberOccurrence, e: MemberEvent.ServerState): Reduced {
        if (e.eventId in s.seen) return Reduced(s, Outcome.DUPLICATE)
        val seen = s.copy(seen = s.seen + e.eventId)
        if (Epochs.check(s.membershipEpoch, e.membershipEpoch) != Epochs.Check.MATCH) return rejected(seen, "MEMBERSHIP_EPOCH")
        return applyConfirmed(seen, e.state, e.at)
    }

    /**
     * Applies a confirmed own state with the memberStateRevision guard. Its causal position is the journal
     * entry it acknowledges (lastActionId) when known, otherwise its arrival; later local actions stay newer.
     */
    private fun applyConfirmed(s: MemberOccurrence, state: OwnState, at: Instant): Reduced {
        val decision = RevisionGuard.decide(s.confirmed.revision.takeIf { it > 0 }, state.revision)
        if (decision != Outcome.APPLIED) return Reduced(s, decision)
        if (s.confirmed.kind == OwnKind.DISMISSED && state.kind != OwnKind.DISMISSED) return rejected(s, "TERMINAL")
        val acked = s.journal.firstOrNull { it.actionId == state.lastActionId }
        val seq = s.seq + 1
        val journal = if (acked == null) s.journal else s.journal.map {
            if (it.seq <= acked.seq && it.status == JournalStatus.PENDING) it.copy(status = JournalStatus.ACCEPTED) else it
        }
        return Reduced(s.copy(confirmed = state, confirmedSeq = acked?.seq ?: seq, confirmedLearnedAt = at, journal = journal, seq = seq), Outcome.APPLIED)
    }

    private fun effectDelivered(s: MemberOccurrence, e: MemberEvent.EffectDelivered): Reduced {
        if (e.eventId in s.seen) return Reduced(s, Outcome.DUPLICATE)
        val existing = s.effects.firstOrNull { it.effectId == e.effect.effectId }
        val seenState = s.copy(seen = s.seen + e.eventId)
        if (existing != null && !existing.revoked) return Reduced(seenState, Outcome.DUPLICATE)
        val rejection = if (existing?.revoked == true) EffectRejection.REVOKED else EffectGuard.check(s, e.effect, e.consent, e.at)
        val seq = s.seq + 1
        val effect = e.effect
        val record = EffectRecord(effect.effectId, effect.type, rejection == null, rejection, existing?.revoked ?: false,
            effect.snoozeUntil, effect.snoozeCount, effect.remoteSnoozeCount, seq, e.at)
        val effects = s.effects.filter { it.effectId != effect.effectId } + record
        val next = seenState.copy(effects = effects, seq = seq)
        return if (rejection == null) Reduced(next, Outcome.APPLIED) else Reduced(next, Outcome.REJECTED, rejection.name)
    }

    private fun effectRevoked(s: MemberOccurrence, e: MemberEvent.EffectRevoked): Reduced {
        if (e.eventId in s.seen) return Reduced(s, Outcome.DUPLICATE)
        val seenState = s.copy(seen = s.seen + e.eventId)
        val existing = s.effects.firstOrNull { it.effectId == e.effectId }
        if (existing?.revoked == true) return Reduced(seenState, Outcome.DUPLICATE)
        val seq = s.seq + 1
        val record = existing?.copy(revoked = true)
            ?: EffectRecord(e.effectId, null, false, EffectRejection.REVOKED, true, null, null, null, seq, e.at)
        // An already applied effect stays applied: revocation never auto re-rings (PRD 3.1 철회).
        return Reduced(seenState.copy(effects = s.effects.filter { it.effectId != e.effectId } + record, seq = seq), Outcome.APPLIED)
    }
}

/**
 * Receiver-side check of a GROUP_REMOTE effect against the *current local* consent and ringing state
 * (PRD 6.4 수신자별 행동, 7.3). The server already filtered, but stale or revoked commands still arrive.
 */
object EffectGuard {
    fun check(s: MemberOccurrence, effect: RemoteEffect, consent: ReceiverConsent, now: Instant): EffectRejection? {
        if (effect.occurrenceId != s.occurrenceId || effect.targetUserId != s.userId) return EffectRejection.WRONG_TARGET
        if (Epochs.check(s.membershipEpoch, effect.membershipEpoch) != Epochs.Check.MATCH ||
            Epochs.check(consent.membershipEpoch, effect.membershipEpoch) != Epochs.Check.MATCH) return EffectRejection.MEMBERSHIP_EPOCH
        if (now >= effect.expiresAt) return EffectRejection.TTL_EXPIRED
        if (now >= s.expiresAt) return EffectRejection.OCCURRENCE_CLOSED
        if (consent.pendingRevoke) return EffectRejection.PENDING_REVOKE
        if (!consent.allow) return EffectRejection.CONSENT_OFF
        if (consent.epoch != effect.targetConsentEpoch) return EffectRejection.CONSENT_EPOCH
        val status = s.status(now)
        if (status.isTerminal) return EffectRejection.TERMINAL
        if (effect.type == ActionType.SNOOZE) {
            if (status != MemberStatus.RINGING) return EffectRejection.NOT_RINGING
            if (s.currentRing?.cycleId != effect.ringingCycleId) return EffectRejection.CYCLE_MISMATCH
            val until = effect.snoozeUntil ?: return EffectRejection.INVALID_SNOOZE
            if (until <= now || until >= s.expiresAt) return EffectRejection.INVALID_SNOOZE
        }
        return null
    }
}
