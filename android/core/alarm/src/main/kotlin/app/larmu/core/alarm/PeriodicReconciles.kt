package app.larmu.core.alarm

import android.content.Context
import android.os.Build
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import app.larmu.core.alarm.ring.RingController
import app.larmu.engine.ReconcileWorker
import dagger.Lazy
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
 * The reconcile a recovery broadcast calls for (PRD 6.3.6·6.3.9), run to its end without holding the broadcast: a broadcast
 * held for a pass (seconds with hundreds of alarms) holds back the triggers behind it, AlarmManager handing a process one at a
 * time, and a late ring that pass asks near the end of its window would reach the process only once the window closed.
 */
fun interface RecoveryReconciles {
    /** Has a reconcile for [cause] run; returns once that is sure to happen, before the reconcile is done. */
    suspend fun request(cause: String)
}

/**
 * [PeriodicReconciles] by WorkManager: one unique periodic work ([UNIQUE_NAME], kept as it is when it exists). WorkManager keeps
 * its database in credential-encrypted storage, so nothing is asked of it before the first unlock (the app starts it on
 * demand, not at process start: `LarmuApp`). The unique name and the worker's class are the old app's
 * (android/README.md 「옛 앱 위 업데이트」): the work the old app left scheduled runs this worker.
 *
 * [RecoveryReconciles] by WorkManager too: one work per request ([recoveryRequest]), written to WorkManager's database before
 * [request] returns. Without constraints WorkManager starts it at once in this process, and its job (expedited from API 31)
 * keeps the process alive until the reconcile is done, or runs it in a new process should this one end first. Should
 * WorkManager fail, the reconcile runs in the process ([Reconciles]). Before the first unlock neither WorkManager's database nor
 * the ledger can be opened: a recovery reconcile is then a JobScheduler job of its own ([LockedReconciles]) that reads the
 * Direct Boot copy (ADR 0041), and the periodic reconcile is not scheduled (the recovery broadcast after the unlock does).
 */
@Singleton
class WorkManagerReconciles @Inject constructor(
    @ApplicationContext private val context: Context,
    private val log: EngineLog,
    private val reconciles: Lazy<Reconciles>,
    private val unlock: UserUnlock,
    private val locked: LockedReconciles,
) : PeriodicReconciles, RecoveryReconciles {
    override suspend fun request(cause: String) {
        // Before the first unlock WorkManager's database cannot be opened: the job of its own, which reads the copy.
        if (!unlock.unlocked()) {
            locked.request(cause)
            return
        }
        try {
            WorkManager.getInstance(context).enqueue(recoveryRequest(cause, Build.VERSION.SDK_INT)).await()
            log.event("RECOVERY_SCHEDULED", "cause" to cause)
        } catch (error: Exception) {
            RingController.failedUnlessCancelled(error)
            log.event("RECOVERY_IN_PROCESS", "cause" to cause, "error" to error.javaClass.simpleName)
            reconciles.get().request(cause)
        }
    }

    override fun ensure() {
        if (!unlock.unlocked()) return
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

        /** The tag of the recovery reconciles' works. */
        const val RECOVERY_TAG = "larmu.recover"

        /**
         * The work of a recovery reconcile for [cause]: run at once, no constraints, expedited from API 31 (Doze and battery
         * saver hold it back less; out of quota it runs as an ordinary job). Below that WorkManager would run expedited work as
         * a foreground service with a notification, so it is an ordinary job, started at once in the process all the same.
         */
        fun recoveryRequest(cause: String, sdk: Int): OneTimeWorkRequest =
            OneTimeWorkRequestBuilder<ReconcileWorker>()
                .setInputData(workDataOf(ReconcileWorker.KEY_CAUSE to cause))
                .addTag(RECOVERY_TAG)
                .apply { if (sdk >= Build.VERSION_CODES.S) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST) }
                .build()
    }
}
