package app.larmu.core.logic.consent

import app.larmu.core.logic.ActionType

/** The offline re-consent compare-and-set (SPEC.md 5.5; m4-api-gap 2.3-2, design/final 오프라인 재동의). */
object Reconsent {
    enum class Decision { USE, REJECTED }

    /** [turnedOff]: revoked kinds that were on at R0; [revision]: the value decided on (the response's). */
    data class Base(val turnedOff: Set<ActionType>, val expectedRevision: Long, val decision: Decision, val revision: Long)

    /**
     * From the last confirmed value R0 ([confirmed]), the kinds revoked since ([revoked]) and the last revoke's answer
     * ([response]): the answer becomes the grant's base (USE) when its revision is R0 + the kinds turned off and every revoked
     * kind is off in it; else another write came in between and the grant is not sent (REJECTED, the conservative D6). No
     * answer is only possible with no revoke (then the confirmed value is the base); an answer of another participation is an
     * error.
     */
    fun base(confirmed: Participation, revoked: Set<ActionType>, response: Participation?): Base {
        if (response == null) {
            require(revoked.isEmpty()) { "revokes without their answer" }
            return decide(confirmed.revision, ActionType.entries.filter { confirmed.allows(it) }.toSet(), revoked, confirmed)
        }
        require(response.sameAs(confirmed)) { "an answer of another participation" }
        return decide(confirmed.revision, ActionType.entries.filter { confirmed.allows(it) }.toSet(), revoked, response)
    }

    internal fun decide(r0: Long, allowedAtR0: Set<ActionType>, revoked: Set<ActionType>, response: Participation): Base {
        val turnedOff = revoked intersect allowedAtR0
        val expected = r0 + turnedOff.size
        val use = response.revision == expected && revoked.none { response.allows(it) }
        return Base(turnedOff, expected, if (use) Decision.USE else Decision.REJECTED, response.revision)
    }

    /** How a grant's outcome is adopted: the server value as it is, and the granted kinds it does not allow. */
    data class Adopted(val source: ConsentSource, val unmet: Set<ActionType>, val participation: Participation)

    /** [accepted]: the grant got 200 (EXPLICIT); else refused before sending or 409 (SNAPSHOT). */
    fun adopt(accepted: Boolean, pendingGrant: Set<ActionType>, server: Participation) =
        Adopted(if (accepted) ConsentSource.EXPLICIT else ConsentSource.SNAPSHOT, pendingGrant.filterNot { server.allows(it) }.toSet(), server)
}
