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
 * Uploading outbox rows. M3 maps rows to server routes (`sync.ApiOutboxUploader`); the HTTP transport arrives in M4, so
 * rows stay PENDING until then (PRD 6.4 큐). [aggregateId] is the occurrence/alarm the route is keyed by.
 */
fun interface OutboxUploader {
    fun upload(idempotencyKey: String, kind: String, aggregateId: String, payload: String): UploadResult

    enum class UploadResult { SENT, RETRY, TERMINAL, NOT_CONFIGURED }

    companion object {
        val NONE = OutboxUploader { _, _, _, _ -> UploadResult.NOT_CONFIGURED }
    }
}
