package app.larmu.desktop.engine

import app.larmu.engine.OsAlarmPort
import app.larmu.engine.OsTrigger
import app.larmu.storage.ReservationApi

/**
 * The desktop's [OsAlarmPort] (plan §2): the ledger's reservations as [WallTimer] entries, reported as
 * [ReservationApi.IN_PROCESS]. Without the process there is no reservation; the start's reconcile arms them again from the
 * ledger. [fire] hands a due trigger to the engine thread.
 */
class InProcessAlarms(private val timer: WallTimer, private val fire: (OsTrigger) -> Unit) : OsAlarmPort {
    private val armed = java.util.concurrent.ConcurrentHashMap<String, OsTrigger>()

    override fun arm(trigger: OsTrigger): ReservationApi {
        armed[trigger.occurrenceId] = trigger
        timer.set(KEY + trigger.occurrenceId, trigger.at) {
            if (armed.remove(trigger.occurrenceId, trigger)) fire(trigger)
        }
        return ReservationApi.IN_PROCESS
    }

    override fun disarm(occurrenceId: String) {
        armed.remove(occurrenceId)
        timer.cancel(KEY + occurrenceId)
    }

    /** What is armed now (self-check, tests). */
    fun armed(): Map<String, OsTrigger> = armed.toMap()

    private companion object { const val KEY = "trigger:" }
}
