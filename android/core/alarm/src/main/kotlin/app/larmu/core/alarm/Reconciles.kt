package app.larmu.core.alarm

import app.larmu.core.alarm.di.AlarmScope
import app.larmu.core.alarm.ring.RingController
import dagger.Lazy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Reconciles asked for by triggers, run together: one reconcile [QUIET_MS] after the first request, for every request made
 * meanwhile (the causes joined). A burst of triggers (100 alarms at 07:00) is then handled trigger by trigger in milliseconds
 * ([AlarmEngine.onTrigger]) and reconciled a few times in all, not once per trigger: each reconcile holds the alarm core for
 * as long as it reads every alarm (about a second with hundreds), and the triggers behind it waited that long each (R2 part 2
 * step 1, redroid). Requests made while one runs make the next, [QUIET_MS] after it, so a trigger waits behind one at most.
 *
 * It runs in the process; should the process end before it, the next trigger, start or periodic reconcile does it.
 */
@Singleton
class Reconciles @Inject constructor(
    private val engine: Lazy<AlarmEngine>,
    @AlarmScope private val scope: CoroutineScope,
    private val log: EngineLog,
) {
    private val requests = Channel<String>(Channel.UNLIMITED)
    private val started = AtomicBoolean(false)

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
