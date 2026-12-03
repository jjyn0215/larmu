package app.larmu.engine

import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmSound
import app.larmu.storage.ReservationApi
import kotlinx.datetime.Instant

/**
 * Seams between [EngineCore] (plain Kotlin, JVM-tested) and the Android OS. Implementations only translate; every
 * planning/ring/terminal decision comes from the shared Reconciler/MemberReducer.
 */

enum class TriggerKind { PLANNED, SNOOZE, LATE, RESUME }

/** One OS alarm per occurrence (PRD 6.3.3: unique immutable PendingIntent per occurrence ID). */
data class OsTrigger(val occurrenceId: String, val alarmId: String, val at: Instant, val kind: TriggerKind)

interface OsAlarmPort {
    /** Registers or idempotently re-registers [trigger]; returns the API used, or null if the OS refused. */
    fun arm(trigger: OsTrigger): ReservationApi?
    fun disarm(occurrenceId: String)
}

/** Everything the ringing service needs; [title] is null while the device is locked (PRD 4: 잠금화면은 일반 이름만). */
data class RingRequest(
    val occurrenceId: String,
    val alarmId: String,
    val cycleId: String,
    val plannedAt: Instant,
    val startedAt: Instant,
    val ringUntil: Instant,
    val mode: RingingMode,
    val snoozeMinutes: Int,
    val snoozeAllowed: Boolean,
    val dismissScopeGroup: Boolean,
    val snoozeScopeGroup: Boolean,
    val title: String?,
    val resumed: Boolean,
    /** The participation's sound ([AlarmSound] id; the fallback when this phone's own sound cannot be used, e.g. before unlock). */
    val sound: String = AlarmSound.DEFAULT,
    /** This phone's own sound for the alarm (Android picker, sound-plan 6), only while the user is unlocked; it rings first. */
    val deviceSoundUri: String? = null,
)

/**
 * PRD 7.3 실행 보고: what the server needs to verify a report of an occurrence (its plan identity) and whose account it is
 * ([EngineCore.executionTarget]: the signed-in account's occurrences only).
 */
data class ExecutionTarget(val userId: String, val alarmId: String, val scheduleVersion: Long, val plannedAt: Instant)

enum class RingStart { FOREGROUND_SERVICE, LIMITED_NOTIFICATION, FAILED }

enum class StopReason { DISMISS, SNOOZE, TIMEOUT, CLOSED }

interface RingingPort {
    fun start(request: RingRequest): RingStart
    fun stop(occurrenceId: String, reason: StopReason)
    fun isActive(occurrenceId: String, cycleId: String): Boolean
}

interface EngineEnv {
    fun exactAlarmAllowed(): Boolean
    fun isUserUnlocked(): Boolean
    /** Monotonic clock (SystemClock.elapsedRealtime) for countdowns within one boot; null = unavailable. */
    fun elapsedRealtimeMs(): Long? = null
    /** Identifies the current boot (Settings.Global.BOOT_COUNT); null = unknown, countdowns fall back to UTC. */
    fun bootCount(): Int? = null
}

/** Structured, PII-free engine events (logcat JSON on Android, collected in tests). */
fun interface EngineLog {
    fun event(name: String, fields: Map<String, Any?>)
}

fun EngineLog.event(name: String, vararg fields: Pair<String, Any?>) = event(name, mapOf(*fields))

/** Result of a user's own dismiss/snooze (PRD 6.4: recorded before ringing stops). */
sealed interface ActionResult {
    /** [heldUntil]: a group action recorded and sounding no more here, its send held until then (PRD 4·6.4 개정 10). */
    data class Applied(val type: ActionType, val snoozeUntil: Instant?, val heldUntil: Instant? = null) : ActionResult
    data class Rejected(val reason: String) : ActionResult
}


/**
 * Opt-outs of group alarms as versions before ledger v9 kept them, beside the ledger (A4). Read only to move them into the
 * ledger (`EngineCore.adoptLegacyOptOut`, an OPT_OUT outbox row since v9) and then removed; nothing new is written here.
 * [add] stays for tests that leave such a mark behind.
 */
interface LocalOptOuts {
    fun contains(ns: String, alarmId: String): Boolean
    fun add(ns: String, alarmId: String)
    fun remove(ns: String, alarmId: String)
}

/** In memory (JVM tests). */
class MemoryOptOuts : LocalOptOuts {
    private val marks = mutableSetOf<Pair<String, String>>()
    override fun contains(ns: String, alarmId: String) = (ns to alarmId) in marks
    override fun add(ns: String, alarmId: String) { marks += ns to alarmId }
    override fun remove(ns: String, alarmId: String) { marks -= ns to alarmId }
}
