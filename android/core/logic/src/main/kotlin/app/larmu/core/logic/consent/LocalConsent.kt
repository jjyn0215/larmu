package app.larmu.core.logic.consent

import app.larmu.core.logic.ActionType
import app.larmu.core.logic.ApplyResult
import app.larmu.core.logic.sync.Revisions

/** What this device's receiver uses for one kind: the confirmed consent and whether this device revoked it unsent. */
data class ReceiverView(val type: ActionType, val allow: Boolean, val epoch: Long, val pendingRevoke: Boolean)

/** Where the device's view of its consent came from last (design/final 오프라인 재동의). */
enum class ConsentSource { SNAPSHOT, LOCAL_REVOKE, EXPLICIT }

/**
 * A grant made offline: the [types] to turn on, fixed against the confirmed value when it was made — [baseRevision] (R0),
 * the kinds on at R0 ([baseAllowed]) and the revokes since R0 ([revokedSince]).
 */
data class PendingGrant(val types: Set<ActionType>, val baseRevision: Long, val baseAllowed: Set<ActionType>, val revokedSince: Set<ActionType>)

/**
 * This device's copy of its own participation (SPEC.md 5.3 `localConsent`, 5.5 `local`): [confirmed] is the newest server
 * value taken; [pendingRevoke] the kinds this device revoked and the server has not answered yet. A revoke blocks at once and
 * until its own answer ([revokeSettled]) or a final refusal ([revokeDropped]): a server value never clears it (it may be a
 * re-grant after another device's revoke). An offline re-grant waits as [pendingGrant] and allows nothing until answered.
 */
class LocalConsent(confirmed: Participation) {
    var confirmed: Participation = confirmed
        private set
    var pendingRevoke: Set<ActionType> = emptySet()
        private set
    var pendingGrant: PendingGrant? = null
        private set
    var source: ConsentSource = ConsentSource.SNAPSHOT
        private set
    /** Kinds the person turned on that the server did not allow (to tell them once). */
    var unmet: Set<ActionType> = emptySet()
        private set

    fun allows(type: ActionType): Boolean = confirmed.allows(type) && type !in pendingRevoke

    fun receiver(type: ActionType) = ReceiverView(type, confirmed.allows(type), confirmed.consentEpoch(type), type in pendingRevoke)

    fun revokeLocally(types: Set<ActionType>) {
        pendingRevoke = pendingRevoke + types
        pendingGrant = pendingGrant?.let { g ->
            val left = g.types - types
            if (left.isEmpty()) null else g.copy(types = left, revokedSince = g.revokedSince + types)
        }
        source = ConsentSource.LOCAL_REVOKE
        unmet = unmet - types
    }

    /**
     * Every server answer must be about this participation (same alarm and person): one for another is refused before
     * anything changes (SPEC.md 5.3, 5.5).
     */
    private fun requireSame(answer: Participation) =
        require(answer.sameAs(confirmed)) { "an answer for another participation (${answer.alarmId}, ${answer.userId})" }

    /** A server value: the revision guard, then only a strictly newer one that lowers no epoch. */
    fun applyServer(server: Participation): ApplyResult {
        requireSame(server)
        val guard = Revisions.guard(confirmed.revision, server.revision)
        if (guard != ApplyResult.APPLIED) return guard
        if (!server.isNewerThan(confirmed)) return ApplyResult.STALE
        confirmed = server
        return ApplyResult.APPLIED
    }

    /** The revoke's own answer: those kinds stop blocking; the answer is taken only when newer. */
    fun revokeSettled(types: Set<ActionType>, answer: Participation) {
        requireSame(answer)
        pendingRevoke = pendingRevoke - types
        if (answer.isNewerThan(confirmed)) confirmed = answer
    }

    /** The server refused the revoke for good (the alarm or membership is gone): it stops blocking, the server value decides. */
    fun revokeDropped(types: Set<ActionType>) {
        pendingRevoke = pendingRevoke - types
    }

    /**
     * Turns [types] on offline (not received until the server answers). The first grant fixes R0 and the kinds on from the
     * confirmed value now and the revokes since from those pending now; R0 does not move after that.
     */
    fun grantLocally(types: Set<ActionType>) {
        require(types.isNotEmpty()) { "an empty grant" }
        val g = pendingGrant ?: PendingGrant(emptySet(), confirmed.revision, ActionType.entries.filter { confirmed.allows(it) }.toSet(), pendingRevoke)
        pendingGrant = g.copy(types = g.types + types)
        source = ConsentSource.EXPLICIT
        unmet = unmet - types
    }

    /** The grant's base (SPEC.md 5.5 base rule) with [response] (default: the confirmed value); an error while a revoke is unanswered. */
    fun base(response: Participation? = null): Reconsent.Base {
        val g = pendingGrant ?: throw IllegalStateException("no pending grant")
        check(pendingRevoke.isEmpty()) { "a revoke is not answered yet" }
        val answer = response ?: confirmed
        requireSame(answer)
        return Reconsent.decide(g.baseRevision, g.baseAllowed, g.revokedSince, answer)
    }

    /** The grant was accepted (200) with [response]. */
    fun accept(response: Participation) = settleGrant(response, ConsentSource.EXPLICIT, replaceUnmet = true)

    /** The grant was refused before sending or with 409, and [server] is the server's value. */
    fun reject(server: Participation) = settleGrant(server, ConsentSource.SNAPSHOT, replaceUnmet = false)

    fun clearUnmet() { unmet = emptySet() }

    private fun settleGrant(value: Participation, sourceIfNewer: ConsentSource, replaceUnmet: Boolean) {
        requireSame(value)
        val grant = pendingGrant?.types.orEmpty()
        pendingGrant = null
        if (!value.isNewerThan(confirmed)) {
            source = ConsentSource.SNAPSHOT
            unmet = unmet + grant.filterNot { confirmed.allows(it) }
            return
        }
        confirmed = value
        source = sourceIfNewer
        val notAllowed = grant.filterNot { value.allows(it) }.toSet()
        unmet = if (replaceUnmet) notAllowed else unmet + notAllowed
    }
}
