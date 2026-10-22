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
) {
    init {
        Uuids.requireCanonical(alarmId, "alarmId")
        Uuids.requireCanonical(userId, "userId")
        require(snoozeMinutes in SNOOZE_MINUTES) { "snoozeMinutes must be 5, 10 or 15" }
        require(dismissScope == ActionScope.SELF_DEVICES || allowRemoteDismiss) { "GROUP dismiss needs own consent" }
        require(snoozeScope == ActionScope.SELF_DEVICES || allowRemoteSnooze) { "GROUP snooze needs own consent" }
    }

    fun allows(type: ActionType) = if (type == ActionType.DISMISS) allowRemoteDismiss else allowRemoteSnooze
    fun consentEpoch(type: ActionType) = if (type == ActionType.DISMISS) dismissConsentEpoch else snoozeConsentEpoch
    fun scope(type: ActionType) = if (type == ActionType.DISMISS) dismissScope else snoozeScope

    companion object {
        const val DEFAULT_SNOOZE_MINUTES = 5
        val SNOOZE_MINUTES = setOf(5, 10, 15)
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
 * Device copy of the user's own participation: the confirmed server state plus local revocations not yet
 * acknowledged. A pending revoke beats an older `true` state (PRD 6.4: 로컬 pending revoke 우선).
 */
data class LocalConsent(val confirmed: Participation, val pendingRevoke: Set<ActionType> = emptySet()) {
    fun allows(type: ActionType) = confirmed.allows(type) && type !in pendingRevoke
    fun receiver(type: ActionType) = ReceiverConsent(confirmed.allows(type), confirmed.consentEpoch(type), type in pendingRevoke, confirmed.membershipEpoch)

    /** Local revoke: blocks immediately, server write is retried with an idempotency key. */
    fun revokeLocally(types: Set<ActionType>) = copy(pendingRevoke = pendingRevoke + types)

    fun applyServer(server: Participation): Pair<LocalConsent, Outcome> {
        val decision = RevisionGuard.decide(confirmed.revision, server.revision)
        if (decision != Outcome.APPLIED) return this to decision
        // A pending revoke clears only once the server shows that type revoked.
        val stillPending = pendingRevoke.filter { server.allows(it) }.toSet()
        return LocalConsent(server, stillPending) to Outcome.APPLIED
    }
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
