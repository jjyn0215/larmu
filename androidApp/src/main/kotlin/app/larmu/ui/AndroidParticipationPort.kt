package app.larmu.ui

import android.content.Context
import app.larmu.engine.EngineCore
import app.larmu.engine.EngineHost
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.ui.platform.ConsentState
import app.larmu.ui.platform.GroupAlarmEdit
import app.larmu.ui.platform.MySettings
import app.larmu.ui.platform.ParticipationPort
import app.larmu.ui.platform.ParticipationResult
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * My part in a group alarm on the engine thread (A4). What the device decides alone applies at once: a revoke, leaving
 * (FR-008), cancelling an opt-out not sent yet, how it rings here, a provisional consent. Joining, scopes and the snooze
 * length are the server's (`PUT participation`): there is no API connection before sign-in and the sync (I1, I3), so they
 * answer [ParticipationResult.NeedsConnection] and nothing of that save is applied. Every change republishes the alarms.
 */
class AndroidParticipationPort(context: Context, private val alarms: AndroidAlarmsPort) : ParticipationPort {
    private val context = context.applicationContext

    override suspend fun groupAlarm(alarmId: String): GroupAlarmEdit? = onEngine { core -> core.groupAlarm(alarmId)?.toEdit()?.named() }

    override suspend fun revokeConsent(alarmId: String, types: Set<ActionType>): GroupAlarmEdit? = onEngine { core ->
        core.revokeConsent(alarmId, types) ?: return@onEngine null
        alarms.publish(core)
        core.groupAlarm(alarmId)?.toEdit()?.named()
    }

    override suspend fun setParticipating(alarmId: String, on: Boolean): ParticipationResult = onEngine { core ->
        val group = core.groupAlarm(alarmId) ?: return@onEngine ParticipationResult.Failed
        var revoked = false
        when {
            group.optedIn == on -> Unit
            !on -> revoked = core.optOut(alarmId)?.isNotEmpty() ?: return@onEngine ParticipationResult.Failed
            !core.cancelOptOut(alarmId) -> return@onEngine ParticipationResult.NeedsConnection
        }
        done(core, alarmId, revoked)
    } ?: ParticipationResult.Failed

    override suspend fun saveMySettings(alarmId: String, settings: MySettings): ParticipationResult = onEngine { core ->
        val group = core.groupAlarm(alarmId) ?: return@onEngine ParticipationResult.Failed
        val mine = group.toEdit().mine
        val leaving = mine.optedIn && !settings.optedIn
        val joining = !mine.optedIn && settings.optedIn
        // Decided before anything is written, so a save either applies here as a whole or not at all.
        if (joining && !(group.optedOutHere && group.consent.confirmed.optedIn)) return@onEngine ParticipationResult.NeedsConnection
        // Leaving makes scopes and the snooze length moot here (it stops ringing, the scopes shrink with the revokes).
        val serverFields = settings.snoozeMinutes != mine.snoozeMinutes || settings.dismissScope != mine.dismissScope || settings.snoozeScope != mine.snoozeScope
        if (!leaving && serverFields) return@onEngine ParticipationResult.NeedsConnection
        var revoked = false
        when {
            leaving -> revoked = core.optOut(alarmId)?.isNotEmpty() ?: return@onEngine ParticipationResult.Failed
            joining -> if (!core.cancelOptOut(alarmId)) return@onEngine ParticipationResult.Failed
        }
        if (!leaving) {
            // Turned off in the editor: already revoked at the switch (FR-025); again here only if that did not happen.
            ActionType.entries.filter { mine.allows(it) && !settings.allows(it) }.toSet().takeIf { it.isNotEmpty() }?.let { core.revokeConsent(alarmId, it) }
        }
        val grant = if (leaving) emptySet() else ActionType.entries.filter { settings.allows(it) && !mine.allows(it) }.toSet()
        if (!core.saveGroupSettings(alarmId, settings.style.mode(), grant)) return@onEngine ParticipationResult.Failed
        done(core, alarmId, revoked, onlyLeft = leaving && serverFields)
    } ?: ParticipationResult.Failed

    private fun done(core: EngineCore, alarmId: String, revoked: Boolean, onlyLeft: Boolean = false): ParticipationResult {
        alarms.publish(core)
        return core.groupAlarm(alarmId)?.let { ParticipationResult.Done(it.toEdit().named(), revoked, onlyLeft) } ?: ParticipationResult.Failed
    }

    /** Its group's name as the last full group list had it (I3-5, as the alarm list's cards); empty before one was read. */
    private fun GroupAlarmEdit.named(): GroupAlarmEdit {
        val userId = app.larmu.net.SessionStore.get(context).session.value?.userId ?: return this
        return copy(groupName = app.larmu.net.MembershipEpochs(context).names(userId)[groupId].orEmpty())
    }

    /** Runs [block] on the engine thread; null when it failed (logged by the host). */
    private suspend fun <T> onEngine(block: (EngineCore) -> T): T? = suspendCancellableCoroutine { cont ->
        EngineHost.get(context).submit(onError = { cont.resume(null) }) { core -> cont.resume(block(core)) }
    }
}

/**
 * Where each consent stands (s1-verification 10): a provisional grant first (it goes after any unsent revoke), then an unsent
 * revoke, a refused re-consent, the confirmed value. A scope reaches the group only while its consent is on here.
 */
fun EngineCore.GroupAlarm.toEdit(): GroupAlarmEdit {
    val c = consent
    val states = ActionType.entries.associateWith { t ->
        when {
            t in c.pendingGrant?.types.orEmpty() -> ConsentState.PROVISIONAL
            t in c.pendingRevoke -> ConsentState.REVOKING
            t in c.unmet -> ConsentState.NOT_APPLIED
            c.confirmed.allows(t) -> ConsentState.ON
            else -> ConsentState.OFF
        }
    }
    fun on(t: ActionType) = states[t] == ConsentState.ON || states[t] == ConsentState.PROVISIONAL
    fun scope(t: ActionType) = if (c.allows(t)) c.confirmed.scope(t) else ActionScope.SELF_DEVICES
    val rule = definition.schedule.rule
    return GroupAlarmEdit(
        alarmId = definition.id,
        groupName = "", // the server's group list (I1–I3)
        title = definition.title,
        rule = rule,
        revision = definition.revision,
        mine = MySettings(optedIn, scope(ActionType.DISMISS), scope(ActionType.SNOOZE), on(ActionType.DISMISS), on(ActionType.SNOOZE),
            c.confirmed.snoozeMinutes, mode.style()),
        consent = states,
        groupId = definition.groupId.orEmpty(),
    )
}
