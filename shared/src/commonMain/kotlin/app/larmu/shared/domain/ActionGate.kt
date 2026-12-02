package app.larmu.shared.domain

import kotlinx.datetime.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Server MemberActionGate (PRD 7.1): counts are consumed at acceptance and never refunded, even if the effect
 * is later revoked/expired/unapplied. The server wraps these pure decisions in one conditional UPDATE +
 * receipt + effect/outbox transaction (M3).
 */
data class ActionGate(
    val actionRevision: Long = 0,
    /** Total accepted snoozes (own + remote). */
    val snoozeCount: Int = 0,
    val remoteSnoozeCount: Int = 0,
    /** Per actor: last accepted remote snooze on this target/occurrence (60s cooldown). */
    val lastRemoteByActor: Map<String, Instant> = emptyMap(),
)

object MemberActionGate {
    const val MAX_TOTAL_SNOOZES = 3
    /** Limit-1: others can never consume the target's last slot before the target snoozed directly. */
    const val MAX_REMOTE_SNOOZES = 2
    val REMOTE_COOLDOWN: Duration = 60.seconds
    val RINGING_EVIDENCE_MAX_AGE: Duration = 30.seconds
    /** GROUP fan-out only if the action reaches the server within this window (PRD 6.4 오프라인 행동). */
    val GROUP_FANOUT_WINDOW: Duration = 120.seconds
    /** Control command TTL ceiling (PRD 7.3). */
    val CONTROL_TTL: Duration = 120.seconds
    /** Offline own actions are recordable for this long; client clocks may be ahead at most [CLOCK_SKEW]. */
    val OFFLINE_RECORD_WINDOW: Duration = 30.days
    val CLOCK_SKEW: Duration = 5.minutes

    enum class Skip { REMOTE_LIMIT, TOTAL_LIMIT, COOLDOWN }

    fun remoteSkip(gate: ActionGate, actorId: String, now: Instant): Skip? = when {
        gate.remoteSnoozeCount >= MAX_REMOTE_SNOOZES -> Skip.REMOTE_LIMIT
        gate.snoozeCount >= MAX_TOTAL_SNOOZES -> Skip.TOTAL_LIMIT
        gate.lastRemoteByActor[actorId]?.let { now - it < REMOTE_COOLDOWN } == true -> Skip.COOLDOWN
        else -> null
    }

    fun consumeRemote(gate: ActionGate, actorId: String, now: Instant) = gate.copy(
        actionRevision = gate.actionRevision + 1, snoozeCount = gate.snoozeCount + 1,
        remoteSnoozeCount = gate.remoteSnoozeCount + 1, lastRemoteByActor = gate.lastRemoteByActor + (actorId to now),
    )

    fun consumeOwn(gate: ActionGate) = gate.copy(actionRevision = gate.actionRevision + 1, snoozeCount = gate.snoozeCount + 1)
}

/** POST /occurrences/{id}/actions body as seen by domain logic. No target list exists by design. */
data class OwnActionRequest(
    val actionId: String,
    val type: ActionType,
    val requestedScope: ActionScope,
    val baseMemberRevision: Long,
    val clientActionAt: Instant,
    val snoozeUntil: Instant? = null,
)

/** Server acceptance of the actor's own action (PRD 6.4 행동 reducer, 7.2 action API). */
object ServerMemberReducer {
    sealed interface Result {
        data class Accepted(val own: OwnState, val gate: ActionGate) : Result
        /** Dismiss on an already dismissed occurrence: idempotent success, nothing changes. */
        data class AlreadyDismissed(val own: OwnState) : Result
        /** 409: stale baseMemberRevision for a snooze, or snooze after dismissal. Client reconciles to [own]. */
        data class Conflict(val own: OwnState, val code: String) : Result
        /** 400/410/422 policy rejection. */
        data class Rejected(val code: String) : Result
    }

    /**
     * A snooze is accepted when its length (`snoozeUntil − clientActionAt`) is one of [Participation.SNOOZE_STEPS] and it
     * ends before the occurrence closes (PRD 3.1·7.2, 개정 10: no longer the member's set length).
     */
    fun acceptOwn(own: OwnState, gate: ActionGate, request: OwnActionRequest, occurrence: PlannedOccurrence, now: Instant): Result {
        val at = request.clientActionAt
        if (at > now + MemberActionGate.CLOCK_SKEW || now - at > MemberActionGate.OFFLINE_RECORD_WINDOW) return Result.Rejected("CLIENT_TIME_RANGE")
        if (at >= occurrence.expiresAt) return Result.Rejected("OCCURRENCE_CLOSED")
        return when (request.type) {
            ActionType.DISMISS -> {
                if (own.kind == OwnKind.DISMISSED) Result.AlreadyDismissed(own)
                // Dismiss is terminal and commutes with concurrent snoozes, so a stale base is fine.
                else Result.Accepted(own.copy(kind = OwnKind.DISMISSED, snoozeUntil = null, revision = own.revision + 1, actionAt = at, lastActionId = request.actionId), gate.copy(actionRevision = gate.actionRevision + 1))
            }
            ActionType.SNOOZE -> {
                val until = request.snoozeUntil ?: return Result.Rejected("INVALID_SNOOZE")
                if (own.kind == OwnKind.DISMISSED) return Result.Conflict(own, "TERMINAL")
                if (request.baseMemberRevision != own.revision) return Result.Conflict(own, "REVISION")
                if (at < occurrence.plannedAt) return Result.Rejected("NOT_STARTED")
                if (Participation.SNOOZE_STEPS.none { until - at == it.minutes } || until >= occurrence.expiresAt) return Result.Rejected("INVALID_SNOOZE")
                if (gate.snoozeCount >= MemberActionGate.MAX_TOTAL_SNOOZES) return Result.Rejected("SNOOZE_LIMIT")
                val nextGate = MemberActionGate.consumeOwn(gate)
                Result.Accepted(
                    own.copy(kind = OwnKind.SNOOZED, snoozeUntil = until, ownSnoozeCount = own.ownSnoozeCount + 1,
                        remoteSnoozeCount = nextGate.remoteSnoozeCount, revision = own.revision + 1, actionAt = at, lastActionId = request.actionId),
                    nextGate,
                )
            }
        }
    }
}

/** Effect identity: UNIQUE(originActionId, targetUserId, type) as a UUIDv5 so retries map to one effect. */
object EffectId {
    /** `uuid5(NAMESPACE_URL, "urn:letsalarm:effect:v1")`. */
    const val NAMESPACE = "a61a50bd-9854-51e1-857a-376681c7f649"
    fun of(originActionId: String, targetUserId: String, type: ActionType): String =
        Uuids.v5(NAMESPACE, "${Uuids.canonical(originActionId)}|${Uuids.canonical(targetUserId)}|${type.name}".encodeToByteArray())
}

/**
 * Server-only target selection for a GROUP action (PRD 6.4 동의 기반 fan-out, 7.2). Targets are derived from
 * current opted-in members who allow that action type; client-supplied target lists do not exist. Each target is
 * independent: a skip never blocks the actor's own action. Response sharing does not participate here.
 */
object FanOutPlanner {
    data class Actor(val userId: String, val participation: Participation, val membershipActive: Boolean, val shareResponse: Boolean)

    data class RingingEvidence(val reportedAt: Instant, val ringing: Boolean, val ringingCycleId: String)

    data class Candidate(
        val participation: Participation,
        val membershipActive: Boolean,
        val currentMembershipEpoch: Long?,
        val own: OwnState,
        val gate: ActionGate,
        val ringing: RingingEvidence?,
    )

    data class PlannedEffect(
        val effectId: String,
        val targetUserId: String,
        val type: ActionType,
        val targetConsentEpoch: Long,
        val membershipEpoch: Long?,
        val expiresAt: Instant,
        val snoozeUntil: Instant?,
        val snoozeCount: Int?,
        val remoteSnoozeCount: Int?,
        val ringingCycleId: String?,
        /** Only when the actor shares responses; otherwise the actor stays server-only (PRD 7.1 RemoteEffect). */
        val visibleActorId: String?,
    )

    enum class SkipReason { NOT_PARTICIPATING, CONSENT_OFF, TERMINAL, NOT_RINGING, ALREADY_SNOOZED, REMOTE_LIMIT, TOTAL_LIMIT, COOLDOWN, PAST_EXPIRY }

    data class Plan(
        val noFanOut: String?,
        val effects: List<PlannedEffect>,
        val skipped: Map<String, SkipReason>,
        val gates: Map<String, ActionGate>,
    ) {
        /** What the actor may see: aggregate counts only, never per-target status (PRD 6.4 공개 OFF). */
        val actorSummary: Pair<Int, Int> get() = effects.size to skipped.size
    }

    fun plan(
        actor: Actor,
        alarmScope: AlarmScope,
        occurrence: PlannedOccurrence,
        request: OwnActionRequest,
        serverReceivedAt: Instant,
        candidates: List<Candidate>,
    ): Plan {
        fun none(reason: String) = Plan(reason, emptyList(), emptyMap(), emptyMap())
        val type = request.type
        if (request.requestedScope == ActionScope.SELF_DEVICES) return none("SELF_SCOPE")
        actorRefusal(actor, alarmScope, type)?.let { return none(it) }
        if (serverReceivedAt - request.clientActionAt > MemberActionGate.GROUP_FANOUT_WINDOW) return none("TOO_LATE")
        if (serverReceivedAt < occurrence.plannedAt) return none("NOT_STARTED")
        if (serverReceivedAt >= occurrence.expiresAt) return none("OCCURRENCE_CLOSED")

        val effects = mutableListOf<PlannedEffect>()
        val skipped = linkedMapOf<String, SkipReason>()
        val gates = linkedMapOf<String, ActionGate>()
        val ttl = minOf(serverReceivedAt + MemberActionGate.CONTROL_TTL, occurrence.expiresAt)
        for (c in candidates.sortedBy { it.participation.userId }) {
            val p = c.participation
            if (p.userId == actor.userId) continue
            val skip = standingSkip(c, type)
            if (skip != null) { skipped[p.userId] = skip; continue }
            val effectId = EffectId.of(request.actionId, p.userId, type)
            val visibleActor = if (actor.shareResponse) actor.userId else null
            if (type == ActionType.DISMISS) {
                effects += PlannedEffect(effectId, p.userId, type, p.consentEpoch(type), p.membershipEpoch, ttl, null, null, null, null, visibleActor)
                continue
            }
            val evidence = c.ringing
            val snoozeSkip = when {
                evidence == null || !evidence.ringing || serverReceivedAt - evidence.reportedAt > MemberActionGate.RINGING_EVIDENCE_MAX_AGE ->
                    if (c.own.kind == OwnKind.SNOOZED) SkipReason.ALREADY_SNOOZED else SkipReason.NOT_RINGING
                else -> when (MemberActionGate.remoteSkip(c.gate, actor.userId, serverReceivedAt)) {
                    MemberActionGate.Skip.REMOTE_LIMIT -> SkipReason.REMOTE_LIMIT
                    MemberActionGate.Skip.TOTAL_LIMIT -> SkipReason.TOTAL_LIMIT
                    MemberActionGate.Skip.COOLDOWN -> SkipReason.COOLDOWN
                    null -> if (serverReceivedAt + p.snoozeMinutes.minutes >= occurrence.expiresAt) SkipReason.PAST_EXPIRY else null
                }
            }
            if (snoozeSkip != null) { skipped[p.userId] = snoozeSkip; continue }
            val gate = MemberActionGate.consumeRemote(c.gate, actor.userId, serverReceivedAt)
            gates[p.userId] = gate
            val until = serverReceivedAt + p.snoozeMinutes.minutes
            effects += PlannedEffect(effectId, p.userId, type, p.consentEpoch(type), p.membershipEpoch, minOf(ttl, until),
                until, gate.snoozeCount, gate.remoteSnoozeCount, evidence!!.ringingCycleId, visibleActor)
        }
        return Plan(null, effects, skipped, gates)
    }

    /** Why [actor] may not send a group [type] of this alarm at all; null when they may. */
    private fun actorRefusal(actor: Actor, alarmScope: AlarmScope, type: ActionType): String? = when {
        alarmScope == AlarmScope.PERSONAL -> "PERSONAL_ALARM"
        !actor.membershipActive || !actor.participation.optedIn -> "ACTOR_NOT_PARTICIPATING"
        !actor.participation.allows(type) -> "ACTOR_CONSENT_OFF"
        actor.participation.scope(type) != ActionScope.CONSENTED_GROUP -> "ACTOR_SCOPE_SELF"
        else -> null
    }

    /** The checks of a target that do not depend on the moment the action comes (ringing evidence, counts, expiry do). */
    private fun standingSkip(c: Candidate, type: ActionType): SkipReason? {
        val p = c.participation
        return when {
            !c.membershipActive || !p.optedIn || Epochs.check(c.currentMembershipEpoch, p.membershipEpoch) != Epochs.Check.MATCH -> SkipReason.NOT_PARTICIPATING
            !p.allows(type) -> SkipReason.CONSENT_OFF
            c.own.kind == OwnKind.DISMISSED -> SkipReason.TERMINAL
            else -> null
        }
    }

    /**
     * [GroupReach]: whether a group [type] of [actor] on this occurrence would reach anyone else now — [plan]'s checks of the actor
     * and the targets that do not depend on the moment of the action. A snooze reaches a target only if it rings then (judged when
     * it comes), so true says "maybe"; false says no one, whatever the moment. An actor who may not send it learns only false.
     */
    fun reaches(actor: Actor, alarmScope: AlarmScope, type: ActionType, candidates: List<Candidate>): Boolean =
        actorRefusal(actor, alarmScope, type) == null && candidates.any { it.participation.userId != actor.userId && standingSkip(it, type) == null }
}
