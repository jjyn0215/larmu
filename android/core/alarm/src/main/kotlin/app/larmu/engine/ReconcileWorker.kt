package app.larmu.engine

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.larmu.core.alarm.AlarmEngine
import app.larmu.core.alarm.EngineLog
import app.larmu.core.alarm.ring.RingController
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * The periodic reconcile's work (`app.larmu.engine.ReconcileWorker`, the old app's class name, so work it left scheduled runs
 * this): one reconcile ([AlarmEngine.reconcileAll], judged as every other). A failure is retried with WorkManager's backoff.
 */
@HiltWorker
class ReconcileWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val engine: AlarmEngine,
    private val log: EngineLog,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        engine.reconcileAll(CAUSE)
        Result.success()
    } catch (error: Exception) {
        RingController.failedUnlessCancelled(error)
        log.event("RECONCILE_FAILED", "cause" to CAUSE, "error" to error.javaClass.simpleName)
        Result.retry()
    }

    companion object {
        const val CAUSE = "PERIODIC"
    }
}
