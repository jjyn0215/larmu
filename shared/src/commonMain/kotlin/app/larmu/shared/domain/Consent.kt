package app.larmu.shared.domain

import kotlinx.datetime.Instant

/** PRD 3.1 행동별 전파 범위: dismiss and snooze are consented and scoped separately. */
enum class ActionType { DISMISS, SNOOZE }

enum class ActionScope { SELF_DEVICES, CONSENTED_GROUP }

/**
 * PRD 7.1 Participation. Only the member edits it. `allowRemote*` is both "others may do this to me" and
 * the precondition for sending this action to the group (FR-010: A 동의 OFF면 GROUP 거부).
 */
data class Participation(
    val alarmId: String,
    val userId: String,
    val optedIn: Boolean,
    val revision: Long,
    /** Group membership epoch at which this participation is valid; null for personal alarms. */
    val membershipEpoch: Long?,
    val snoozeMinutes: Int = DEFAULT_SNOOZE_MINUTES,
    val dismissScope: ActionScope = ActionScope.SELF_DEVICES,
    val snoozeScope: ActionScope = ActionScope.SELF_DEVICES,
    val allowRemoteDismiss: Boolean = false,
    val allowRemoteSnooze: Boolean = false,
    val dismissConsentEpoch: Long = 0,
    val snoozeConsentEpoch: Long = 0,
    /**
     * S1-d9: server time of the latest opt-in of a group alarm in the current membership period (null while opted out, for a personal
     * alarm, and for a participation kept before it was recorded). Occurrences planned before it are not the member's to ring
     * ([RingingContract.boundOf], [RingingContract.ringable]).
     */
    val optedInAt: Instant? = null,
    /** The sound I ring this alarm with ([AlarmSound]); an id from a newer version is kept as it is. */
    val sound: String = AlarmSound.DEFAULT,
) {
    init {
        Uuids.requireCanonical(alarmId, "alarmId")
        Uuids.requireCanonical(userId, "userId")
        require(snoozeMinutes in SNOOZE_MINUTES) { "snoozeMinutes must be 5, 10 or 15" }
        require(AlarmSound.isWellFormed(sound)) { "sound must be a sound id" }
        require(dismissScope == ActionScope.SELF_DEVICES || allowRemoteDismiss) { "GROUP dismiss needs own consent" }
        require(snoozeScope == ActionScope.SELF_DEVICES || allowRemoteSnooze) { "GROUP snooze needs own consent" }
    }

    /**
     * Whether [other] is the same participation state, leaving out [optedInAt] (S1-d9 re-review 2): a server time a device's copy
     * may not keep, and which the server clears on an opt-out. Compare participations with this, never with `==`.
     */
    fun sameState(other: Participation): Boolean = copy(optedInAt = null) == other.copy(optedInAt = null)

    fun allows(type: ActionType) = if (type == ActionType.DISMISS) allowRemoteDismiss else allowRemoteSnooze
    fun consentEpoch(type: ActionType) = if (type == ActionType.DISMISS) dismissConsentEpoch else snoozeConsentEpoch
    fun scope(type: ActionType) = if (type == ActionType.DISMISS) dismissScope else snoozeScope

    companion object {
        const val DEFAULT_SNOOZE_MINUTES = 5
        /** The alarm's snooze length as set (PRD 3.1): where each snooze starts. */
        val SNOOZE_MINUTES = setOf(5, 10, 15)
        /**
         * One snooze's length as chosen on the ringing screen with −/+ (PRD 3.1, 개정 10): by the minute up to 5, then by 5
         * up to 30. Includes every [SNOOZE_MINUTES], so an app that only sends its setting is always accepted.
         */
        val SNOOZE_STEPS = listOf(1, 2, 3, 4, 5, 10, 15, 20, 25, 30)
    }
}

object ConsentPolicy {
    sealed interface Result {
        data class Ok(val participation: Participation) : Result
        data class Rejected(val code: String) : Result
    }

    /**
     * Grant or revoke receiving one action type. Every real change bumps that type's consentEpoch (re-consent
     * never revives commands issued under an older epoch); revoking also shrinks the scope to SELF in the
     * same write. Revocation needs no baseRevision (fail-safe, PRD 6.4 동의 revision / 철회).
     */
    fun setAllow(p: Participation, type: ActionType, allow: Boolean): Participation {
        if (p.allows(type) == allow) return p
        return when (type) {
            ActionType.DISMISS -> p.copy(
                allowRemoteDismiss = allow, dismissConsentEpoch = p.dismissConsentEpoch + 1,
                dismissScope = if (allow) p.dismissScope else ActionScope.SELF_DEVICES, revision = p.revision + 1,
            )
            ActionType.SNOOZE -> p.copy(
                allowRemoteSnooze = allow, snoozeConsentEpoch = p.snoozeConsentEpoch + 1,
                snoozeScope = if (allow) p.snoozeScope else ActionScope.SELF_DEVICES, revision = p.revision + 1,
            )
        }
    }

    fun revoke(p: Participation, types: Set<ActionType>): Participation = types.fold(p) { acc, t -> setAllow(acc, t, false) }

    /** GROUP scope only for group alarms and only with the sender's own consent for that action. */
    fun setScope(p: Participation, type: ActionType, scope: ActionScope, alarmScope: AlarmScope): Result {
        if (scope == ActionScope.CONSENTED_GROUP) {
            if (alarmScope == AlarmScope.PERSONAL) return Result.Rejected("PERSONAL_SELF_ONLY")
            if (!p.allows(type)) return Result.Rejected("CONSENT_REQUIRED")
        }
        if (p.scope(type) == scope) return Result.Ok(p)
        val next = if (type == ActionType.DISMISS) p.copy(dismissScope = scope) else p.copy(snoozeScope = scope)
        return Result.Ok(next.copy(revision = p.revision + 1))
    }
}

/**
 * An offline OFF→ON waiting for the server CAS (design/final consentPending, P8): [baseRevision] R0 and the types that were
 * ON at R0 (the confirmed state when the first offline grant was made), and every type revoked locally since R0.
 */
data class PendingGrant(val types: Set<ActionType>, val baseRevision: Long, val baseAllowed: Set<ActionType>, val revokedSince: Set<ActionType>)

/**
 * Device copy of the user's own participation, one source per fact:
 * - [confirmed] is the newest server value taken (sync, snapshot, event, a revoke's or a grant's answer). Only [isNewer]
 *   values replace it; nothing local is ever written into it.
 * - [pendingRevoke] is the set of types this device revoked that the server has not taken yet — on a device exactly the open
 *   CONSENT_REVOKE rows of the revocation outbox (storage reads it from there and never stores a copy). A server value never
 *   clears it, not even one showing the type OFF: that may be another device's revoke followed by a re-grant that this revoke
 *   must still turn off. Only the revoke's own answer ([revokeSettled]) or a terminal refusal ([revokeDropped]) does.
 * Receiving needs both: confirmed ON and no unsent revoke (PRD 6.4: 로컬 pending revoke 우선). A [pendingGrant] is shown as
 * "ON · 확인 대기" but never allows incoming commands: only the server's acceptance makes it [confirmed]. [unmet] keeps the
 * grants the server did not take ("재동의 미반영") until the next explicit save.
 */
data class LocalConsent(
    val confirmed: Participation,
    val pendingRevoke: Set<ActionType> = emptySet(),
    val pendingGrant: PendingGrant? = null,
    val source: ConsentSource = ConsentSource.SNAPSHOT,
    val unmet: Set<ActionType> = emptySet(),
) {
    fun allows(type: ActionType) = confirmed.allows(type) && type !in pendingRevoke
    fun receiver(type: ActionType) = ReceiverConsent(confirmed.allows(type), confirmed.consentEpoch(type), type in pendingRevoke, confirmed.membershipEpoch)

    private fun requireSame(server: Participation) =
        require(server.alarmId == confirmed.alarmId && server.userId == confirmed.userId) { "response for another participation" }

    /** Local revoke: blocks immediately, server write is retried with an idempotency key. It also cancels a pending grant of that type. */
    fun revokeLocally(types: Set<ActionType>) = copy(
        pendingRevoke = pendingRevoke + types,
        pendingGrant = pendingGrant?.let { g -> g.copy(types = g.types - types, revokedSince = g.revokedSince + types).takeIf { it.types.isNotEmpty() } },
        source = ConsentSource.LOCAL_REVOKE,
        unmet = unmet - types,
    )

    /** Offline OFF→ON after the two-step consent: R0 is fixed at the first grant and never moves to the latest. */
    fun grantLocally(types: Set<ActionType>): LocalConsent {
        require(types.isNotEmpty()) { "nothing to grant" }
        val g = pendingGrant ?: PendingGrant(emptySet(), confirmed.revision, ActionType.entries.filter { confirmed.allows(it) }.toSet(), pendingRevoke)
        return copy(pendingGrant = g.copy(types = g.types + types), source = ConsentSource.EXPLICIT, unmet = unmet - types)
    }

    /**
     * The base for the grant CAS ([ReconsentCas]), once every revoke made since R0 has been answered (the grant goes after the
     * revocation outbox). [response] defaults to [confirmed], which already holds the last revoke answer or a newer server
     * value (that one then rejects the grant, as conservatively as the server would).
     */
    fun reconsentBase(response: Participation? = null): ReconsentCas.Base {
        val g = requireNotNull(pendingGrant) { "no pending grant" }
        require(pendingRevoke.isEmpty()) { "pending revokes must be answered first" }
        val server = response ?: confirmed
        requireSame(server)
        return ReconsentCas.base(g.baseRevision, g.baseAllowed, g.revokedSince, server)
    }

    /**
     * A server value is taken only if it is strictly newer by revision and lowers no consent epoch. Every answer path (sync,
     * revoke answer, grant 200, 409 body) goes through this, so a delayed answer can never roll a later revoke back.
     */
    fun isNewer(server: Participation): Boolean =
        RevisionGuard.decide(confirmed.revision, server.revision) == Outcome.APPLIED &&
            server.dismissConsentEpoch >= confirmed.dismissConsentEpoch && server.snoozeConsentEpoch >= confirmed.snoozeConsentEpoch

    /** A grant answer older than what is already confirmed: the grant is settled against the newer confirmed value. */
    private fun settledAgainstConfirmed(): LocalConsent =
        LocalConsent(confirmed, pendingRevoke, null, ConsentSource.SNAPSHOT, unmet + pendingGrant?.types.orEmpty().filterNot { confirmed.allows(it) })

    /** The grant PUT answered 200. */
    fun acceptGrant(response: Participation): LocalConsent {
        requireSame(response)
        if (!isNewer(response)) return settledAgainstConfirmed()
        val a = ReconsentCas.accepted(response, pendingGrant?.types.orEmpty())
        return LocalConsent(response, pendingRevoke, null, a.source, a.unmet)
    }

    /** Rejected before sending or by a 409 carrying the server participation: adopt it, ask again for the unmet types. */
    fun rejectGrant(server: Participation): LocalConsent {
        requireSame(server)
        if (!isNewer(server)) return settledAgainstConfirmed()
        val a = ReconsentCas.adopt(server, pendingGrant?.types.orEmpty())
        return LocalConsent(server, pendingRevoke, null, a.source, unmet + a.unmet)
    }

    /** A new explicit save clears the "재동의 미반영" badge. */
    fun clearUnmet() = copy(unmet = emptySet())

    /** A sync, snapshot or event value: taken only if [isNewer]. Unsent revokes and a pending grant wait for their own answers. */
    fun applyServer(server: Participation): Pair<LocalConsent, Outcome> {
        requireSame(server)
        val decision = RevisionGuard.decide(confirmed.revision, server.revision)
        if (decision != Outcome.APPLIED) return this to decision
        if (!isNewer(server)) return this to Outcome.STALE
        return copy(confirmed = server) to Outcome.APPLIED
    }

    /**
     * The server took this device's revoke of [types] (2xx) and answered [answer], the participation right after it: the types
     * are no longer unsent, and [answer] is taken if newer (an older one is already covered by the newer confirmed value, which
     * the server wrote after this revoke).
     */
    fun revokeSettled(types: Set<ActionType>, answer: Participation): LocalConsent {
        requireSame(answer)
        val settled = copy(pendingRevoke = pendingRevoke - types)
        return if (isNewer(answer)) settled.copy(confirmed = answer) else settled
    }

    /** The server refused this device's revoke for good (terminal 4xx: the alarm or membership is gone): the server value decides. */
    fun revokeDropped(types: Set<ActionType>): LocalConsent = copy(pendingRevoke = pendingRevoke - types)
}

/** What the receiving device knows about its own consent for one action type. */
data class ReceiverConsent(val allow: Boolean, val epoch: Long, val pendingRevoke: Boolean, val membershipEpoch: Long?)

/**
 * PRD 3.1 응답 공유 / FR-012: shareResponse is independent from fan-out consent. It only filters what
 * other members can read; the member always sees their own record.
 */
object ResponseVisibility {
    enum class Source { SELF, GROUP_APPLIED }
    data class MemberResponse(val userId: String, val status: MemberStatus, val source: Source?)
    data class View(val userId: String, val visible: Boolean, val status: MemberStatus?, val source: Source?)

    fun project(viewerId: String, response: MemberResponse, shareResponse: Boolean): View =
        if (viewerId == response.userId || shareResponse) View(response.userId, true, response.status, response.source)
        else View(response.userId, false, null, null)

    /** One participant of a group occurrence; [respondedAt] = time of the latest own action or applied group command. */
    data class GroupRow(val userId: String, val shareResponse: Boolean, val status: MemberStatus, val source: Source?, val respondedAt: Instant?)

    data class GroupView(val rows: List<GroupRow>, val hiddenCount: Int, val publicUpdatedAt: Instant?)

    /**
     * D4 + G5 (design/final 개인정보 점검): the viewer gets their own row and the rows of sharing members, in input order;
     * other participants only count in [GroupView.hiddenCount]. [GroupView.publicUpdatedAt] is the latest respondedAt of
     * sharing rows, so the viewer's own row counts only while the viewer shares and private activity never moves it.
     */
    fun groupView(viewerId: String, rows: List<GroupRow>): GroupView {
        val shown = rows.filter { it.userId == viewerId || it.shareResponse }
        val updated = rows.filter { it.shareResponse }.mapNotNull { it.respondedAt }.maxOrNull()
        return GroupView(shown, rows.size - shown.size, updated)
    }
}
