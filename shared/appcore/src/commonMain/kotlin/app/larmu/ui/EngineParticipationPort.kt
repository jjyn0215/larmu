package app.larmu.ui

import app.larmu.storage.JoinWish
import app.larmu.engine.EngineCore
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.ui.platform.ConsentState
import app.larmu.ui.platform.GroupAlarmEdit
import app.larmu.ui.platform.MySettings
import app.larmu.ui.platform.ParticipationPort
import app.larmu.ui.platform.ParticipationResult

/**
 * My part in a group alarm on the engine thread (A4). What the device decides alone applies at once: a revoke, leaving
 * (FR-008), cancelling an opt-out not sent yet, how it rings here, a provisional consent. Joining, scopes, the snooze length
 * and a new consent are the server's (`PUT participation`): queued (저장 대기, online or not) and applied with its answer; without
 * an account there is none to write to: [ParticipationResult.NeedsConnection], nothing of that save applied. Refused for good,
 * the server's value just stands: no reason in its refusals is the person's to act on (docs/worklog.md). Every change republishes the alarms.
 * M10 L9: shared by Android and the desktop.
 */
class EngineParticipationPort(
    private val engine: EngineRunner,
    private val alarms: AlarmsPublisher,
    /** The account's group names as the last full group list had them (empty signed out). */
    private val groupNames: () -> Map<String, String>,
) : ParticipationPort {

    override suspend fun groupAlarm(alarmId: String): GroupAlarmEdit? = onEngine { core -> core.groupAlarm(alarmId)?.toEdit()?.named() }

    override suspend fun revokeConsent(alarmId: String, types: Set<ActionType>): GroupAlarmEdit? = onEngine { core ->
        core.revokeConsent(alarmId, types) ?: return@onEngine null
        alarms.publish(core)
        core.groupAlarm(alarmId)?.toEdit()?.named().also { alarms.sendWrites() }
    }

    override suspend fun setParticipating(alarmId: String, on: Boolean): ParticipationResult = onEngine { core ->
        val group = core.groupAlarm(alarmId) ?: return@onEngine ParticipationResult.Failed
        var revoked = false
        when {
            group.optedIn == on -> Unit
            !on && group.joining -> if (!core.withdrawJoin(alarmId)) return@onEngine ParticipationResult.Failed
            !on -> revoked = core.optOut(alarmId)?.isNotEmpty() ?: return@onEngine ParticipationResult.Failed
            // Back while the leave is certainly unsent: nothing to send. Otherwise the server's write, after that leave's answer; no account: none to write to.
            !core.cancelOptOut(alarmId) && !core.joinGroupAlarm(alarmId) -> return@onEngine ParticipationResult.NeedsConnection
        }
        done(core, alarmId, revoked).also { alarms.sendWrites() }
    } ?: ParticipationResult.Failed

    override suspend fun saveMySettings(alarmId: String, settings: MySettings): ParticipationResult = onEngine { core ->
        val group = core.groupAlarm(alarmId) ?: return@onEngine ParticipationResult.Failed
        val mine = group.toEdit().mine
        val leaving = mine.optedIn && !settings.optedIn
        val joining = !mine.optedIn && settings.optedIn
        // Leaving makes scopes and the snooze length moot here (it stops ringing, the scopes shrink with the revokes); a join carries them.
        val serverFields = settings.snoozeMinutes != mine.snoozeMinutes || settings.dismissScope != mine.dismissScope || settings.snoozeScope != mine.snoozeScope ||
            settings.sound != mine.sound
        val wanted = ActionType.entries.filter { settings.allows(it) && !mine.allows(it) }.toSet()
        val onServer = core.writesToServer(alarmId)
        // Decided before anything is written, so a save either applies here as a whole or not at all.
        if (!leaving && !joining && serverFields && !onServer) return@onEngine ParticipationResult.NeedsConnection
        if (!leaving && !joining && group.joining && (serverFields || wanted.isNotEmpty())) return@onEngine ParticipationResult.NeedsConnection // the join's answer first
        var revoked = false
        when {
            leaving && group.joining -> if (!core.withdrawJoin(alarmId)) return@onEngine ParticipationResult.Failed
            leaving -> revoked = core.optOut(alarmId)?.isNotEmpty() ?: return@onEngine ParticipationResult.Failed
            // Back while the leave is certainly unsent, nothing else changed: nothing to send. Otherwise the join carries what was chosen
            // (a consent only after the two-step sheet: the server takes it with the join); no account: none to write to.
            joining -> if (!(wanted.isEmpty() && !serverFields && core.cancelOptOut(alarmId)) && !core.joinGroupAlarm(alarmId, JoinWish(settings.snoozeMinutes,
                settings.dismissScope, settings.snoozeScope, settings.allows(ActionType.DISMISS), settings.allows(ActionType.SNOOZE),
                settings.sound.takeIf { it != mine.sound }))) return@onEngine ParticipationResult.NeedsConnection
        }
        if (!leaving) {
            // Turned off in the editor: already revoked at the switch (FR-025); again here only if that did not happen.
            ActionType.entries.filter { mine.allows(it) && !settings.allows(it) }.toSet().takeIf { it.isNotEmpty() }?.let { core.revokeConsent(alarmId, it) }
        }
        val grant = if (leaving || joining) emptySet() else wanted
        if (!core.saveGroupSettings(alarmId, settings.style.mode(), grant)) return@onEngine ParticipationResult.Failed
        if (!leaving && !joining && !group.joining && onServer) {
            core.writeMySettings(alarmId, settings.snoozeMinutes, settings.dismissScope, settings.snoozeScope, settings.sound.takeIf { it != mine.sound })
        }
        // This phone's own sound applies here only (sound-plan 6), whatever the server writes do.
        if (!leaving) core.setDeviceSound(alarmId, settings.deviceSound?.uri, settings.deviceSound?.title)
        done(core, alarmId, revoked, onlyLeft = leaving && serverFields).also { alarms.sendWrites() }
    } ?: ParticipationResult.Failed

    private fun done(core: EngineCore, alarmId: String, revoked: Boolean, onlyLeft: Boolean = false): ParticipationResult {
        alarms.publish(core)
        return core.groupAlarm(alarmId)?.let { ParticipationResult.Done(it.toEdit().named(), revoked, onlyLeft) } ?: ParticipationResult.Failed
    }

    /** Its group's name as the last full group list had it (I3-5, as the alarm list's cards); empty before one was read. */
    private fun GroupAlarmEdit.named(): GroupAlarmEdit = copy(groupName = groupNames()[groupId].orEmpty())

    private suspend fun <T> onEngine(block: (EngineCore) -> T): T? = engine.onEngine(block)
}
