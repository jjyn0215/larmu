package app.larmu.shared.domain

/** Where the device's current consent value came from (design/final 상태 모델 '동의' consentSource). */
enum class ConsentSource { SNAPSHOT, LOCAL_REVOKE, EXPLICIT }

/**
 * Re-consent CAS after an offline OFF→ON (P8, docs/m4-api-gap.md 2.3-2, design/final '오프라인 재동의 → 재연결').
 *
 * On reconnect the pending revokes are sent first (fail-safe, no base), then the temporary grant is sent as a CAS
 * `PUT /alarms/{id}/participation`. The revoke response may serve as the new base only when its revision is exactly
 * R0 + the number of types the revoke really turned off (each real revoke is one server write). Any other revision
 * means another write happened in between — another device's revoke/grant, a binding change, a membership change — and
 * the grant counts as rejected (D6: conservative, binding changes reject too). A rejected grant is never retried with
 * a newer base: the server value is adopted and consent is asked again from the first step.
 */
object ReconsentCas {
    sealed interface Base {
        /** Send the grant with `baseRevision = participation.revision`. */
        data class Use(val participation: Participation) : Base
        /** Do not send the grant: adopt [server] with [adopt] and ask again. */
        data class Rejected(val server: Participation) : Base
    }

    /** Result of a re-consent attempt as the device stores it. [unmet] = pending grants the server value does not allow. */
    data class Adoption(val participation: Participation, val source: ConsentSource, val unmet: Set<ActionType>)

    /** Types the revoke really turns off on the server, judged from the confirmed state at R0. */
    fun turnedOff(confirmed: Participation, revoked: Set<ActionType>): Set<ActionType> = revoked.filter { confirmed.allows(it) }.toSet()

    fun expectedRevision(confirmed: Participation, revoked: Set<ActionType>): Long = confirmed.revision + turnedOff(confirmed, revoked).size

    /**
     * [confirmed] is the last server-confirmed participation (revision R0), [revoked] the union of types whose revokes were
     * pending, [response] the participation returned by the last of those revokes (null when nothing was pending).
     */
    fun base(confirmed: Participation, revoked: Set<ActionType>, response: Participation?): Base {
        if (response == null) {
            require(revoked.isEmpty()) { "pending revokes must be accepted before the grant is sent" }
            return Base.Use(confirmed)
        }
        require(response.alarmId == confirmed.alarmId && response.userId == confirmed.userId) { "response for another participation" }
        return base(confirmed.revision, ActionType.entries.filter { confirmed.allows(it) }.toSet(), revoked, response)
    }

    /**
     * The same rule from stored primitives (R0, the types ON at R0, the types revoked since): [server] is the last revoke
     * answer, or the current confirmed value when nothing was revoked since R0.
     */
    fun base(baseRevision: Long, baseAllowed: Set<ActionType>, revoked: Set<ActionType>, server: Participation): Base {
        val untouched = server.revision == baseRevision + revoked.count { it in baseAllowed } && revoked.none { server.allows(it) }
        return if (untouched) Base.Use(server) else Base.Rejected(server)
    }

    /** The grant PUT answered 200: the response is the new confirmed value (epoch confirmed). */
    fun accepted(response: Participation, pendingGrant: Set<ActionType>) =
        Adoption(response, ConsentSource.EXPLICIT, pendingGrant.filterNot { response.allows(it) }.toSet())

    /**
     * Rejected before sending ([Base.Rejected]) or by the server (409 with [app.larmu.shared.protocol.ApiError.participation]):
     * the server value and epochs are taken as they are (a revoked type is OFF·SELF there), source SNAPSHOT; the temporary
     * grant is dropped and reported as [Adoption.unmet] unless the server already allows that type.
     */
    fun adopt(server: Participation, pendingGrant: Set<ActionType>) =
        Adoption(server, ConsentSource.SNAPSHOT, pendingGrant.filterNot { server.allows(it) }.toSet())
}
