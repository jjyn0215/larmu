package app.larmu.engine

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Periodic self-healing check (PRD 6.3.6): one unique work, ≥15 min, OS delays accepted. It only reconciles; it is
 * never the thing that rings on time (NFR-010: no persistent FGS or connection).
 */
class ReconcileWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        EngineHost.get(applicationContext).call { it.reconcileAll("PERIODIC") }
        return Result.success()
    }
}

object ReconcileScheduler {
    const val UNIQUE_WORK = "larmu.reconcile"
    const val INTERVAL_MINUTES = 15L

    /** WorkManager keeps its database in CE storage, so it is only touched after unlock. */
    fun ensure(context: Context) {
        if (!AndroidEnv(context).isUserUnlocked()) return
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(UNIQUE_WORK, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<ReconcileWorker>(INTERVAL_MINUTES, TimeUnit.MINUTES).build())
    }
}
