package app.larmu.engine

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import app.larmu.shared.domain.AlarmSound
import app.larmu.shared.domain.GroupReach
import java.lang.ref.WeakReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.datetime.Instant

/** In-process view of what rings now; the ledger stays the record (process death → reconcile resumes). */
object RingingRegistry {
    data class ActiveRing(val request: RingRequest, val limited: Boolean)

    private val state = MutableStateFlow<List<ActiveRing>>(emptyList())
    val rings: StateFlow<List<ActiveRing>> = state.asStateFlow()

    fun put(ring: ActiveRing) = state.update { list -> list.filterNot { it.request.occurrenceId == ring.request.occurrenceId } + ring }
    fun remove(occurrenceId: String) = state.update { list -> list.filterNot { it.request.occurrenceId == occurrenceId } }
    fun get(occurrenceId: String): ActiveRing? = state.value.firstOrNull { it.request.occurrenceId == occurrenceId }
    fun isActive(occurrenceId: String, cycleId: String) = state.value.any { it.request.occurrenceId == occurrenceId && it.request.cycleId == cycleId }
}

/**
 * What the server last answered to this device's RINGING reports about a group action's reach, per occurrence (개정 10 보류
 * 정확도, [GroupReach], app.larmu.net.RingReporter). In memory only: none after a restart, and dropped when a report goes
 * unanswered or the ring stops — a group action is then held as before.
 */
object GroupReaches {
    private val state = MutableStateFlow<Map<String, GroupReach>>(emptyMap())
    val all: StateFlow<Map<String, GroupReach>> = state.asStateFlow()

    fun put(occurrenceId: String, reach: GroupReach) = state.update { it + (occurrenceId to reach) }
    fun remove(occurrenceId: String) = state.update { it - occurrenceId }
    fun get(occurrenceId: String): GroupReach? = state.value[occurrenceId]
}

/**
 * Starts the single ringing FGS from an alarm trigger, or a limited notification without FGS when the exact-alarm
 * permission is missing (M0 decision: an inexact trigger does not lift the background FGS restriction and
 * systemExempted is ineligible). Never fakes audio with a silent loop.
 */
class AndroidRingingPort(private val context: Context, private val log: EngineLog) : RingingPort {
    private val main = Handler(Looper.getMainLooper())

    override fun start(request: RingRequest): RingStart {
        val caps = RingingCapabilities.read(context)
        // Limited (P0 2026-12-02): without notifications it rings with no screen; only opening the app leads to one (RingingEntry).
        log.event("RING_SCREEN", "occurrenceId" to request.occurrenceId, "screen" to caps.ringScreen.name, "limited" to (caps.ringScreen == RingScreen.NONE),
            "notifications" to caps.notifications, "channel" to caps.ringingChannelEnabled, "fullScreen" to caps.fullScreenIntent)
        val plan = RingingPolicy.fgsPlan(caps.sdkInt, request.mode, caps.exactAlarm)
        if (plan == null) return limited(request, "NO_EXACT_ALARM")
        RingingRegistry.put(RingingRegistry.ActiveRing(request, limited = false))
        return try {
            context.startForegroundService(AlarmRingingService.startIntent(context, request))
            RingStart.FOREGROUND_SERVICE
        } catch (error: RuntimeException) {
            log.event("FGS_START_FAILED", "occurrenceId" to request.occurrenceId, "error" to error.javaClass.simpleName)
            limited(request, "FGS_START_FAILED")
            RingStart.FAILED
        }
    }

    private fun limited(request: RingRequest, reason: String): RingStart {
        RingingRegistry.put(RingingRegistry.ActiveRing(request, limited = true))
        RingingNotifications.showLimited(context, request)
        log.event("RING_LIMITED", "occurrenceId" to request.occurrenceId, "reason" to reason)
        return RingStart.LIMITED_NOTIFICATION
    }

    override fun stop(occurrenceId: String, reason: StopReason) {
        val ring = RingingRegistry.get(occurrenceId)
        RingingRegistry.remove(occurrenceId)
        if (ring?.limited == true) RingingNotifications.cancelLimited(context, occurrenceId)
        main.post { AlarmRingingService.current?.stopRing(occurrenceId, reason) }
    }

    override fun isActive(occurrenceId: String, cycleId: String) = RingingRegistry.isActive(occurrenceId, cycleId)
}

/** Resumed activity of this app, for the in-app switch to the ringing UI (PRD 6.3.5: heads-up 강등에도 화면 유지). */
object ForegroundTracker : Application.ActivityLifecycleCallbacks {
    @Volatile private var resumed: WeakReference<Activity>? = null

    fun install(app: Application) = app.registerActivityLifecycleCallbacks(this)
    fun resumedActivity(): Activity? = resumed?.get()?.takeUnless { it.isFinishing }

    override fun onActivityResumed(activity: Activity) { resumed = WeakReference(activity) }
    override fun onActivityPaused(activity: Activity) { if (resumed?.get() === activity) resumed = null }
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}

/** RingRequest <-> Intent extras (service start, notification/activity targets). */
object RingExtras {
    fun put(intent: Intent, r: RingRequest): Intent = intent
        .putExtra("occurrenceId", r.occurrenceId).putExtra("alarmId", r.alarmId).putExtra("cycleId", r.cycleId)
        .putExtra("plannedAtMs", r.plannedAt.toEpochMilliseconds()).putExtra("startedAtMs", r.startedAt.toEpochMilliseconds())
        .putExtra("ringUntilMs", r.ringUntil.toEpochMilliseconds()).putExtra("mode", r.mode.name).putExtra("snoozeMinutes", r.snoozeMinutes)
        .putExtra("snoozeAllowed", r.snoozeAllowed).putExtra("dismissGroup", r.dismissScopeGroup).putExtra("snoozeGroup", r.snoozeScopeGroup)
        .putExtra("title", r.title).putExtra("resumed", r.resumed).putExtra("sound", r.sound).putExtra("deviceSoundUri", r.deviceSoundUri)

    fun get(intent: Intent): RingRequest? {
        val occurrenceId = intent.getStringExtra("occurrenceId") ?: return null
        fun ms(key: String) = Instant.fromEpochMilliseconds(intent.getLongExtra(key, 0))
        return RingRequest(occurrenceId, intent.getStringExtra("alarmId") ?: return null, intent.getStringExtra("cycleId") ?: return null,
            ms("plannedAtMs"), ms("startedAtMs"), ms("ringUntilMs"), RingingMode.valueOf(intent.getStringExtra("mode") ?: RingingMode.SOUND.name),
            intent.getIntExtra("snoozeMinutes", 5), intent.getBooleanExtra("snoozeAllowed", false), intent.getBooleanExtra("dismissGroup", false),
            intent.getBooleanExtra("snoozeGroup", false), intent.getStringExtra("title"), intent.getBooleanExtra("resumed", false),
            intent.getStringExtra("sound") ?: AlarmSound.DEFAULT, intent.getStringExtra("deviceSoundUri"))
    }
}
