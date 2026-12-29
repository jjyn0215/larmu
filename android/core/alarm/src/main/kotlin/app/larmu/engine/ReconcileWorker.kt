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
 * this), and a recovery broadcast's ([app.larmu.core.alarm.RecoveryReconciles], its cause in [KEY_CAUSE]): one reconcile
 * ([AlarmEngine.reconcileAll], judged as every other). A failure is retried with WorkManager's backoff.
 */
@HiltWorker
class ReconcileWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val engine: AlarmEngine,
    private val log: EngineLog,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val cause = inputData.getString(KEY_CAUSE) ?: CAUSE
        return try {
            engine.reconcileAll(cause)
            Result.success()
        } catch (error: Exception) {
            RingController.failedUnlessCancelled(error)
            log.event("RECONCILE_FAILED", "cause" to cause, "error" to error.javaClass.simpleName)
            Result.retry()
        }
    }

    companion object {
        /** The periodic reconcile's cause: the work tells none. */
        const val CAUSE = "PERIODIC"

        /** The input that tells a recovery reconcile's cause. */
        const val KEY_CAUSE = "cause"
    }
}
