package app.larmu.ui

import app.larmu.engine.EngineCore
import app.larmu.engine.RingingMode
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.ui.platform.AlarmGroupRef
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.AlarmSync
import app.larmu.ui.platform.ConsentState
import app.larmu.ui.platform.GroupAlarmEdit
import app.larmu.ui.platform.MySettings
import app.larmu.ui.platform.NextRing
import app.larmu.ui.platform.RingStyle

// The engine's state as the shared screens show it, the same on Android and the desktop (M10 L5: moved from androidApp's
// AndroidPlatformPorts and AndroidParticipationPort, package kept).

/** Ledger summary → what the card shows. Group names come from the server's group list (I1–I3); not known before. */
fun EngineCore.AlarmSummary.toItem(): AlarmItem {
    val rule = definition.schedule.rule
    return AlarmItem(
        id = definition.id,
        title = definition.title,
        time = rule.localTime,
        weekdays = rule.weekdays,
        zoneId = rule.zoneId,
        enabled = rule.enabled && !spent, // a one-time alarm whose one ring is behind it shows off (DI-05)
        group = definition.groupId?.let { AlarmGroupRef(it, "") },
        participating = optedIn,
        dismissScope = dismissScope,
        snoozeScope = snoozeScope,
        next = next?.let { NextRing(it.at, it.snoozed, it.snoozeCount, it.failed) },
        sync = when {
            next?.failed == true -> AlarmSync.FAILED
            conflict -> AlarmSync.CONFLICT // a change that met a newer one on the server: the comparison waits (I3-5)
            waiting -> AlarmSync.WAITING // a change of the account's alarm not on the server yet (I3-5)
            else -> AlarmSync.NONE
        },
        receiving = receiving,
        consentRejected = consentRejected,
        consentProvisional = consentProvisional,
        remoteAllowed = remoteAllowed,
    )
}

/** The editor's ringing choice (design `sound`: both · sound · vibrate) ↔ the engine's mode, one to one. */
fun RingingMode.style(): RingStyle = when (this) {
    RingingMode.SOUND -> RingStyle.SOUND_AND_VIBRATION
    RingingMode.SOUND_ONLY -> RingStyle.SOUND_ONLY
    RingingMode.VIBRATE_ONLY -> RingStyle.VIBRATION
}

fun RingStyle.mode(): RingingMode = when (this) {
    RingStyle.SOUND_AND_VIBRATION -> RingingMode.SOUND
    RingStyle.SOUND_ONLY -> RingingMode.SOUND_ONLY
    RingStyle.VIBRATION -> RingingMode.VIBRATE_ONLY
}

/** The rule the editor opens a personal alarm on: a one-time alarm whose ring is behind it opens off, as 오늘 shows it (FR-001, DI-05). */
fun EngineCore.LocalAlarm.editorRule(): app.larmu.shared.domain.ScheduleRule =
    definition.schedule.rule.let { if (spent) it.copy(enabled = false) else it }

/**
 * Where each consent stands (s1-verification 10): a provisional grant first (it goes after any unsent revoke), then an unsent
 * revoke, a refused re-consent, the confirmed value. A scope reaches the group only while its consent is on here.
 */
fun EngineCore.GroupAlarm.toEdit(): GroupAlarmEdit {
    val c = consent
    val wish = wanted // EngineCore lives in :shared:engine (M10 L1): a local copy for the smart cast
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
    // What was chosen last, while it waits for the server: the next save starts from it.
    fun scope(t: ActionType) = when {
        !on(t) -> ActionScope.SELF_DEVICES
        wish?.optedIn == true -> wish.scope(t)
        c.allows(t) -> c.confirmed.scope(t)
        else -> ActionScope.SELF_DEVICES
    }
    val rule = definition.schedule.rule
    return GroupAlarmEdit(
        alarmId = definition.id,
        groupName = "", // the server's group list (I1–I3)
        title = definition.title,
        rule = rule,
        revision = definition.revision,
        mine = MySettings(optedIn, scope(ActionType.DISMISS), scope(ActionType.SNOOZE), on(ActionType.DISMISS), on(ActionType.SNOOZE),
            wish?.snoozeMinutes ?: c.confirmed.snoozeMinutes, mode.style(), sound, deviceSound?.let { app.larmu.ui.platform.DeviceSoundChoice(it.uri, it.title, it.missing) }),
        consent = states,
        groupId = definition.groupId.orEmpty(),
    )
}
