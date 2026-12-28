package app.larmu.core.alarm.ring

import android.content.Context
import android.content.Intent
import app.larmu.core.alarm.EngineLog
import app.larmu.core.alarm.OsAlarms
import app.larmu.engine.AlarmRingingService
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * PRD 6.3.4, ADR 0016: a ring is the ringing service (one foreground service for every ring), started from the trigger. Without
 * the exact permission no foreground service starts in any mode (an inexact alarm lifts no background start restriction, and
 * `systemExempted` needs the permission): the ring is a limited notification, and so it is when the service may not start.
 * Never a silent audio loop.
 */
@Singleton
class AndroidRinger @Inject constructor(
    @ApplicationContext private val context: Context,
    private val os: OsAlarms,
    private val notifications: RingingNotifications,
    private val log: EngineLog,
) : Ringer {
    override fun start(ring: Ring): RingPath {
        if (ring.limited) return limited(ring, "DEMOTED")
        if (!os.exactAllowed()) return limited(ring, "NO_EXACT_ALARM")
        return try {
            context.startForegroundService(Intent(context, AlarmRingingService::class.java))
            RingPath.FOREGROUND_SERVICE
        } catch (error: RuntimeException) {
            // ForegroundServiceStartNotAllowedException (API 31+) and the like.
            log.event("FGS_START_FAILED", "occurrenceId" to ring.occurrenceId, "error" to error.javaClass.simpleName)
            limited(ring, "FGS_START_FAILED")
        }
    }

    private fun limited(ring: Ring, why: String): RingPath {
        notifications.showLimited(ring)
        log.event("RING_LIMITED", "occurrenceId" to ring.occurrenceId, "why" to why)
        return RingPath.LIMITED
    }

    override fun stop(ring: Ring) {
        if (ring.limited) notifications.cancelLimited(ring.occurrenceId)
        notifications.cancelActions(ring)
    }
}
