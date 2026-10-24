package app.larmu.engine

import app.larmu.shared.domain.ActionType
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
)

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
    data class Applied(val type: ActionType, val snoozeUntil: Instant?) : ActionResult
    data class Rejected(val reason: String) : ActionResult
}


/**
 * Opt-outs of group alarms made on this device that the server has not taken yet (FR-008: an offline opt-out takes effect
 * here at once). The confirmed participation stays the server's; an alarm in this set does not ring here whatever it says,
 * as an unsent consent revoke blocks whatever the confirmed consent says (s1-verification 10). Only the opt-out's own answer,
 * or cancelling it before it was sent, takes an alarm out (I3). Outside the ledger while shared/storage is frozen (A4).
 */
interface LocalOptOuts {
    fun contains(ns: String, alarmId: String): Boolean
    /** Synchronous: the mark is on disk before the alarm is cancelled here. */
    fun add(ns: String, alarmId: String)
    fun remove(ns: String, alarmId: String)
    /** The unsent opt-outs of [ns] (the logout warning, A4 review L4). */
    fun count(ns: String): Int
}

/** In memory (JVM tests). */
class MemoryOptOuts : LocalOptOuts {
    private val marks = mutableSetOf<Pair<String, String>>()
    override fun contains(ns: String, alarmId: String) = (ns to alarmId) in marks
    override fun add(ns: String, alarmId: String) { marks += ns to alarmId }
    override fun remove(ns: String, alarmId: String) { marks -= ns to alarmId }
    override fun count(ns: String) = marks.count { it.first == ns }
}
