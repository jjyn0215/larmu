package app.larmu.ui.platform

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
}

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
    /** The next ring on this device, snooze included; null = it will not ring here. */
    val next: NextRing? = null,
    val sync: AlarmSync = AlarmSync.NONE,
    /** A remote dismiss/snooze from the group was received but not confirmed on this device yet (I3). */
    val remoteUnconfirmed: Boolean = false,
    /** How many of my alarm devices it rings on (1 = this device only, always before sign-in). */
    val devices: Int = 1,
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
}
