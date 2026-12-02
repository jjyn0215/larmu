package app.larmu.ui.platform

import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmSound
import app.larmu.shared.domain.ScheduleRule

/**
 * My part in a group alarm (A4): joining, how far my own dismiss/snooze reaches, and whether others may stop mine. The
 * device copy follows the shared consent model (s1-verification 10: one source per fact) — a revoke is applied here at once
 * and queued fail-safe, a new consent waits as provisional until the server takes it (CAS). Joining, scopes and the snooze
 * length are server writes (`PUT participation`): they go through the outbox and apply with its answer; without an account there
 * is none to write to, and a save changing them answers [ParticipationResult.NeedsConnection] with nothing applied.
 */
interface ParticipationPort {
    /** The group alarm as the editor shows it; null if it is gone or not a group alarm. */
    suspend fun groupAlarm(alarmId: String): GroupAlarmEdit?

    /** Others may no longer [types] my alarm (FR-025): blocked on this device at once, the server write queued. */
    suspend fun revokeConsent(alarmId: String, types: Set<ActionType>): GroupAlarmEdit?

    /** Join or leave (FR-008). Leaving stops it on this device at once and revokes both consents; joining is a server write. */
    suspend fun setParticipating(alarmId: String, on: Boolean): ParticipationResult

    /** The editor's save of my settings: new consents become provisional; how this device rings applies here; the rest goes to the server. */
    suspend fun saveMySettings(alarmId: String, settings: MySettings): ParticipationResult
}

/** A group alarm's confirmed schedule (Owners and Admins change it through [GroupSchedulePort], A6) and my settings. */
data class GroupAlarmEdit(
    val alarmId: String,
    val groupName: String,
    val title: String,
    val rule: ScheduleRule,
    val revision: Long,
    val mine: MySettings,
    val consent: Map<ActionType, ConsentState>,
    /** The group it belongs to (my role there is the server's, [GroupsPort.groups]). */
    val groupId: String = "",
)

/** What only I change in a group alarm. Consents here are what I want; [GroupAlarmEdit.consent] is where they stand. */
data class MySettings(
    val optedIn: Boolean,
    val dismissScope: ActionScope = ActionScope.SELF_DEVICES,
    val snoozeScope: ActionScope = ActionScope.SELF_DEVICES,
    val allowDismiss: Boolean = false,
    val allowSnooze: Boolean = false,
    val snoozeMinutes: Int = 5,
    val style: RingStyle = RingStyle.SOUND_AND_VIBRATION,
    /** The sound I ring it with (an AlarmSound id; a server write like the snooze length). */
    val sound: String = AlarmSound.DEFAULT,
    /** This phone's own sound for it (Android picker, applies here only); null: none. */
    val deviceSound: DeviceSoundChoice? = null,
) {
    fun allows(type: ActionType) = if (type == ActionType.DISMISS) allowDismiss else allowSnooze
    fun scope(type: ActionType) = if (type == ActionType.DISMISS) dismissScope else snoozeScope

    /** Off also narrows that scope to my devices (ConsentPolicy: GROUP needs the sender's own consent). */
    fun allow(type: ActionType, on: Boolean): MySettings = when (type) {
        ActionType.DISMISS -> copy(allowDismiss = on, dismissScope = if (on) dismissScope else ActionScope.SELF_DEVICES)
        ActionType.SNOOZE -> copy(allowSnooze = on, snoozeScope = if (on) snoozeScope else ActionScope.SELF_DEVICES)
    }

    /** The whole group only with that consent on. */
    fun withScope(type: ActionType, scope: ActionScope): MySettings {
        val to = if (allows(type)) scope else ActionScope.SELF_DEVICES
        return if (type == ActionType.DISMISS) copy(dismissScope = to) else copy(snoozeScope = to)
    }
}

/**
 * Where one consent stands on this device: [ON] confirmed; [PROVISIONAL] turned on here, awaiting the server's CAS (never
 * lets a command in); [REVOKING] turned off here and blocked, the server not told yet; [NOT_APPLIED] the server refused a
 * re-consent (재동의 미반영) — it is off; [OFF].
 */
enum class ConsentState { OFF, ON, PROVISIONAL, REVOKING, NOT_APPLIED }

sealed interface ParticipationResult {
    /**
     * [revoked]: consents were revoked with it (leaving). [onlyLeft]: the save left the alarm and dropped the scope or
     * snooze-length changes made with it (those are the server's; leaving is never held up by them).
     */
    data class Done(val alarm: GroupAlarmEdit, val revoked: Boolean = false, val onlyLeft: Boolean = false) : ParticipationResult
    /** A server write is needed (joining, scopes, snooze length) and there is none yet: offline, or before sign-in. */
    data object NeedsConnection : ParticipationResult
    data object Failed : ParticipationResult
}
