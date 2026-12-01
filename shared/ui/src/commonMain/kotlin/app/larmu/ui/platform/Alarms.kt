package app.larmu.ui.platform

import app.larmu.shared.domain.AlarmSound
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.WeekdaySet
import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime

/**
 * This device's alarms as its ledger has them (A2 오늘). The engine fills every field, the next ring included (shared
 * planner and reducer on the engine thread); screens only order and show them, they never judge whether one rings.
 */
interface AlarmsPort {
    /** Null until the first read. Test rings (1분 시험 울림) are not alarms and never appear. */
    val alarms: StateFlow<List<AlarmItem>?>

    /** Reads the ledger again (the app came to the front, a ring ended, another screen saved). */
    fun refresh()

    /**
     * Personal alarm on/off (a new schedule version, PRD 7.1). A one-time alarm whose time has passed is moved to its
     * next time today or tomorrow. Returns the alarm after the change, null if it is gone or the change was refused.
     */
    suspend fun setEnabled(alarmId: String, enabled: Boolean): AlarmItem?

    /** The editable fields of a saved personal alarm (A3 editor); null if it is gone or not personal. */
    suspend fun editable(alarmId: String): AlarmEdit?

    /**
     * Saves a personal alarm on this device, new when [AlarmEdit.alarmId] is null. Local first (FR-015): it never waits
     * for the network or asks to be online; the engine schedules it. Returns the saved alarm, null if refused.
     */
    suspend fun savePersonal(edit: AlarmEdit): AlarmItem?

    /** Deletes an alarm: its future rings go, a ring or snooze in progress is finished by the user, history stays. */
    suspend fun delete(alarmId: String): Boolean
}

/** How this device rings an alarm (design `sound`, in the design's order: both · sound · vibrate — 2026-10-24 소리만). */
enum class RingStyle { SOUND_AND_VIBRATION, SOUND_ONLY, VIBRATION }

/** What the editor saves for a personal alarm; [rule] is complete (a one-time alarm's date is already chosen). */
data class AlarmEdit(
    val alarmId: String?,
    val title: String,
    val rule: ScheduleRule,
    val style: RingStyle = RingStyle.SOUND_AND_VIBRATION,
    val snoozeMinutes: Int = 5,
    /** The sound it rings with (an AlarmSound id; on all my devices). */
    val sound: String = AlarmSound.DEFAULT,
    /** This phone's own sound for it (Android picker, never synced); null: none. */
    val deviceSound: DeviceSoundChoice? = null,
)

data class AlarmItem(
    val id: String,
    val title: String,
    /** Wall time in [zoneId]. */
    val time: LocalTime,
    /** Empty = one-time. */
    val weekdays: WeekdaySet,
    val zoneId: String,
    /** The alarm itself is on (personal switch; for a group alarm the admins' setting). */
    val enabled: Boolean,
    /** Null = personal. */
    val group: AlarmGroupRef? = null,
    /** Group alarms: this member opted in. Always true for personal ones. */
    val participating: Boolean = true,
    /** Group alarms: how far my own dismiss and snooze reach (the 그룹 screen's row). */
    val dismissScope: app.larmu.shared.domain.ActionScope = app.larmu.shared.domain.ActionScope.SELF_DEVICES,
    val snoozeScope: app.larmu.shared.domain.ActionScope = app.larmu.shared.domain.ActionScope.SELF_DEVICES,
    /** The next ring on this device, snooze included; null = it will not ring here. */
    val next: NextRing? = null,
    val sync: AlarmSync = AlarmSync.NONE,
    /** A remote dismiss/snooze from the group was received but not confirmed on this device yet (I3). */
    val remoteUnconfirmed: Boolean = false,
    /** How many of my alarm devices it rings on (1 = this device only, always before sign-in). */
    val devices: Int = 1,
    /** This device's receive switch (A2 review L4): off = the alarm may be on, but it does not ring here (A8 switches it). */
    val receiving: Boolean = true,
    /** A re-consent the server refused (재동의 미반영, A4): a badge until the next explicit save. */
    val consentRejected: Boolean = false,
    /** A consent turned on here that the server has not taken yet (A4: 확인 대기). */
    val consentProvisional: Boolean = false,
    /** Group alarms: what other members may do to mine (on or waiting for the server) — 계정·설정's list (A8). */
    val remoteAllowed: Set<app.larmu.shared.domain.ActionType> = emptySet(),
)

data class AlarmGroupRef(val id: String, val name: String)

/**
 * The next occurrence on this device: [at] when it is due; [snoozed] when that is the end of a snooze, after
 * [snoozeCount] snoozes; [failed] when the OS refused the reservation (적용 실패) — then it may not ring at all, and no
 * screen may say it will (A2 review M1).
 */
data class NextRing(val at: Instant, val snoozed: Boolean = false, val snoozeCount: Int = 0, val failed: Boolean = false)

enum class AlarmSync {
    NONE,

    /** Saved here, not yet on the server (offline edit of an account alarm): 저장 대기. */
    WAITING,

    /** This device could not register its next ring with the OS: 적용 실패. */
    FAILED,

    /** A change of the account's alarm met a newer one on the server (409, I3-5): the latest rings, the comparison waits. */
    CONFLICT,
}
