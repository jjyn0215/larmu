package app.larmu.core.alarm

import android.content.Context
import android.os.UserManager
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import app.larmu.engine.ReconcileWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The periodic reconcile (PRD 6.3.6 자가치유): a reconcile at least every [PERIOD] while nothing else runs one, so what waits
 * for a pass is done without a trigger too: a deferred occurrence asked once nearer (ADR 0037), a recheck lost with its
 * process (ADR 0038 decision 10), a ring cut short resumed until its deadline. The OS may run it late (Doze, standby buckets);
 * triggers, answers, app start and the recovery broadcasts run their own.
 */
fun interface PeriodicReconciles {
    /** Makes sure the periodic reconcile is scheduled; asking again changes nothing. */
    fun ensure()
}

/**
 * [PeriodicReconciles] by WorkManager: one unique periodic work ([UNIQUE_NAME], kept as it is when it exists). WorkManager keeps
 * its database in credential-encrypted storage, so nothing is asked of it before the first unlock (the app starts it on
 * demand, not at process start: `LarmuApp`). The unique name and the worker's class are the old app's
 * (android/README.md 「옛 앱 위 업데이트」): the work the old app left scheduled runs this worker.
 */
@Singleton
class WorkManagerReconciles @Inject constructor(@ApplicationContext private val context: Context, private val log: EngineLog) : PeriodicReconciles {
    override fun ensure() {
        if (!context.getSystemService(UserManager::class.java).isUserUnlocked) return
        try {
            // Its first run a period away too: whatever schedules it has just run a reconcile.
            val request = PeriodicWorkRequestBuilder<ReconcileWorker>(PERIOD).setInitialDelay(PERIOD).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(UNIQUE_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        } catch (error: IllegalStateException) {
            // WorkManager could not start (its database, or no configuration): the other reconciles still run.
            log.event("PERIODIC_NOT_SCHEDULED", "error" to error.javaClass.simpleName)
        }
    }

    companion object {
        /** The old app's unique name of its periodic reconcile. */
        const val UNIQUE_NAME = "larmu.reconcile"

        /** WorkManager's shortest period (PRD 6.3.6: 15 minutes or more). */
        val PERIOD: Duration = Duration.ofMinutes(15)
    }
}
