package app.larmu.core.logic.consent

import app.larmu.core.logic.ActionScope
import app.larmu.core.logic.ActionType
import app.larmu.core.logic.AlarmRules
import app.larmu.core.logic.AlarmScope

/**
 * One person's participation in a group alarm (PRD 3.1, 7.1): whether they let members end or snooze it for them (each kind
 * with its consent epoch, raised at every change), and where their own actions reach.
 */
data class Participation(
    val alarmId: String,
    val userId: String,
    val optedIn: Boolean = true,
    val revision: Long,
    val membershipEpoch: Long?,
    val snoozeMinutes: Int = AlarmRules.DEFAULT_SNOOZE_MINUTES,
    val dismissScope: ActionScope = ActionScope.SELF_DEVICES,
    val snoozeScope: ActionScope = ActionScope.SELF_DEVICES,
    val allowRemoteDismiss: Boolean = false,
    val allowRemoteSnooze: Boolean = false,
    val dismissConsentEpoch: Long = 0,
    val snoozeConsentEpoch: Long = 0,
) {
    fun allows(type: ActionType): Boolean = when (type) { ActionType.DISMISS -> allowRemoteDismiss; ActionType.SNOOZE -> allowRemoteSnooze }
    fun consentEpoch(type: ActionType): Long = when (type) { ActionType.DISMISS -> dismissConsentEpoch; ActionType.SNOOZE -> snoozeConsentEpoch }
    fun scope(type: ActionType): ActionScope = when (type) { ActionType.DISMISS -> dismissScope; ActionType.SNOOZE -> snoozeScope }

    /** Same participation (alarm and person), as the wire writes the IDs. */
    fun sameAs(other: Participation): Boolean = alarmId == other.alarmId && userId == other.userId

    /** Strictly newer by revision and lowering neither consent epoch: the only server value a device takes. */
    fun isNewerThan(current: Participation): Boolean =
        revision > current.revision && dismissConsentEpoch >= current.dismissConsentEpoch && snoozeConsentEpoch >= current.snoozeConsentEpoch

    internal fun with(type: ActionType, allow: Boolean, epoch: Long, scope: ActionScope): Participation = when (type) {
        ActionType.DISMISS -> copy(allowRemoteDismiss = allow, dismissConsentEpoch = epoch, dismissScope = scope)
        ActionType.SNOOZE -> copy(allowRemoteSnooze = allow, snoozeConsentEpoch = epoch, snoozeScope = scope)
    }
}

enum class ScopeChange { OK, PERSONAL_SELF_ONLY, CONSENT_REQUIRED }

/** The consent policy (SPEC.md 5.3 `policy`): how a change to a participation is written. */
object ConsentPolicy {
    /** No change keeps everything (revision too). A change: the new allow, that kind's epoch + 1, off → its scope SELF_DEVICES, revision + 1. */
    fun setAllow(p: Participation, type: ActionType, allow: Boolean): Participation {
        if (p.allows(type) == allow) return p
        val scope = if (allow) p.scope(type) else ActionScope.SELF_DEVICES
        return p.with(type, allow, p.consentEpoch(type) + 1, scope).copy(revision = p.revision + 1)
    }

    fun revoke(p: Participation, types: Collection<ActionType>): Participation = types.fold(p) { acc, t -> setAllow(acc, t, false) }

    /**
     * A GROUP scope on a personal alarm, or without one's own consent of that kind, is refused (nothing changes). The same
     * scope is OK unchanged; another is OK with revision + 1.
     */
    fun setScope(p: Participation, type: ActionType, scope: ActionScope, alarmScope: AlarmScope): Pair<ScopeChange, Participation> {
        if (scope == ActionScope.CONSENTED_GROUP && alarmScope == AlarmScope.PERSONAL) return ScopeChange.PERSONAL_SELF_ONLY to p
        if (scope == ActionScope.CONSENTED_GROUP && !p.allows(type)) return ScopeChange.CONSENT_REQUIRED to p
        if (p.scope(type) == scope) return ScopeChange.OK to p
        return ScopeChange.OK to p.with(type, p.allows(type), p.consentEpoch(type), scope).copy(revision = p.revision + 1)
    }
}
