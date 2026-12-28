package app.larmu.core.alarm

import app.larmu.core.alarm.di.AlarmScope
import app.larmu.core.alarm.ring.RingController
import dagger.Lazy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where a reconcile asks to be run again ([ReconcileReport.recheckAt]): it left a reservation whose moment came, its trigger
 * not recorded, while an alarm of it may still come, and that doubt ends then.
 */
fun interface Rechecks {
    fun at(moment: Instant)

    companion object {
        /** Nothing runs again by itself (tests that drive every pass). */
        val NONE = Rechecks {}
    }
}

/**
 * Reconciles asked for by triggers, run together: one reconcile [QUIET_MS] after the first request, for every request made
 * meanwhile (the causes joined). A burst of triggers (100 alarms at 07:00) is then handled trigger by trigger in milliseconds
 * ([AlarmEngine.onTrigger]) and reconciled a few times in all, not once per trigger: each reconcile holds the alarm core for
 * as long as it reads every alarm (about a second with hundreds), and the triggers behind it waited that long each (R2 part 2
 * step 1, redroid). Requests made while one runs make the next, [QUIET_MS] after it, so a trigger waits behind one at most.
 *
 * It runs in the process; should the process end before it, the next trigger, start or periodic reconcile does it. So do the
 * rechecks a reconcile asks for ([Rechecks]): one request when the earliest asked for comes, whose reconcile asks for the next.
 */
@Singleton
class Reconciles @Inject constructor(
    private val engine: Lazy<AlarmEngine>,
    @AlarmScope private val scope: CoroutineScope,
    private val log: EngineLog,
    private val clock: Clock,
) : Rechecks {
    private val requests = Channel<String>(Channel.UNLIMITED)
    private val started = AtomicBoolean(false)

    /** The recheck waiting and its moment. One asked for later than that is left to the reconcile it runs, which asks again. */
    private var recheck: Job? = null
    private var recheckAt: Instant? = null

    @Synchronized
    override fun at(moment: Instant) {
        val waiting = recheckAt
        if (waiting != null && !moment.isBefore(waiting)) return
        recheck?.cancel()
        recheckAt = moment
        // From now: the wait runs on the elapsed time, and the reconcile it asks for reads the clock again.
        val wait = Duration.between(clock.instant(), moment).toMillis().coerceAtLeast(0)
        recheck = scope.launch {
            delay(wait)
            synchronized(this@Reconciles) { if (recheckAt == moment) recheckAt = null }
            request("RECHECK")
        }
    }

    fun request(cause: String) {
        if (started.compareAndSet(false, true)) scope.launch { loop() }
        requests.trySend(cause)
    }

    private suspend fun loop() {
        while (true) {
            val causes = linkedSetOf(requests.receive())
            delay(QUIET_MS)
            while (true) causes += requests.tryReceive().getOrNull() ?: break
            try {
                engine.get().reconcileAll(causes.joinToString("+"))
            } catch (error: Exception) {
                RingController.failedUnlessCancelled(error)
                // The next request tries again; one failing does not end the loop.
                log.event("RECONCILE_FAILED", "cause" to causes.joinToString("+"), "error" to error.javaClass.simpleName)
            }
        }
    }

    companion object {
        const val QUIET_MS = 1_000L
    }
}
