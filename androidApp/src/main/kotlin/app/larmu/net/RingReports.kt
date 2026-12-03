package app.larmu.net

import android.content.Context
import app.larmu.client.ApiResult
import app.larmu.engine.AndroidEngineLog
import app.larmu.engine.AndroidEnv
import app.larmu.engine.EngineHost
import app.larmu.engine.ExecutionTarget
import app.larmu.engine.GroupReaches
import app.larmu.engine.RingingRegistry
import app.larmu.shared.protocol.AckBatch
import app.larmu.shared.protocol.AckBatchResult
import app.larmu.shared.protocol.ExecutionReport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock

/** The process's [RingReporter] over the engine, the session and the account's client (bound to its application like [EngineHost]). */
object RingReports {
    @Volatile private var bound: Pair<Context, RingReporter>? = null

    fun get(context: Context): RingReporter {
        val app = context.applicationContext
        bound?.takeIf { it.first === app }?.let { return it.second }
        return synchronized(this) { bound?.takeIf { it.first === app }?.second ?: create(app).also { bound = app to it } }
    }

    private fun create(app: Context): RingReporter = RingReporter(
        CoroutineScope(SupervisorJob() + Dispatchers.IO), Clock.System,
        target = { occurrenceId ->
            if (!AndroidEnv(app).isUserUnlocked()) null
            else withContext(Dispatchers.IO) { EngineHost.get(app).call { it.executionTarget(occurrenceId) } } // waits for the engine thread
        },
        stillRinging = { r -> RingingRegistry.get(r.occurrenceId)?.let { !it.limited && it.request.cycleId == r.cycleId } == true },
        send = { t, report -> sendNow(app, t, report) },
        queue = { t, report ->
            if (!AndroidEnv(app).isUserUnlocked() || AndroidSessionStore.get(app).session.value?.userId != t.userId) false
            else AndroidNetwork.get(app).let { net ->
                // Sent now, and once the network is back should it be down (a timeout or a stop from elsewhere has no action's work).
                net.ledger.queueExecution(t.userId, report).also { if (it) { net.send(); ActionSendWorker.enqueueReport(app) } }
            }
        },
        reach = { occurrenceId, reach -> if (reach == null) GroupReaches.remove(occurrenceId) else GroupReaches.put(occurrenceId, reach) },
        log = AndroidEngineLog,
    )

    /** RINGING straight to the server with the session of the report's account; null when not sent or not answered with a 2xx. */
    private suspend fun sendNow(app: Context, t: ExecutionTarget, report: ExecutionReport): AckBatchResult? {
        if (!AndroidEnv(app).isUserUnlocked()) return null
        if (AndroidSessionStore.get(app).session.value?.userId != t.userId) return null
        return (AndroidNetwork.get(app).api.acks(AckBatch(executions = listOf(report))) as? ApiResult.Ok)?.value
    }

    @androidx.annotation.VisibleForTesting
    fun resetForTest() = synchronized(this) { bound?.second?.dropAll(); bound = null }
}
