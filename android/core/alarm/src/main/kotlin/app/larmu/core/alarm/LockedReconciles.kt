package app.larmu.core.alarm

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import app.larmu.core.alarm.di.AlarmScope
import app.larmu.core.alarm.ring.RingController
import dagger.Lazy
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The reconcile a recovery broadcast calls for before the first unlock (`LOCKED_BOOT_COMPLETED`, or anything else then; ADR
 * 0041): WorkManager keeps its database in credential-encrypted storage, so a JobScheduler job of its own runs it instead
 * ([LockedReconcileService], Direct Boot aware), as WorkManager would ([RecoveryReconciles], ADR 0040 decision 5): the
 * broadcast is not held for the pass, and the job keeps the process alive until the pass is done, or runs it in a new process
 * should this one end first. Expedited from API 31 (an ordinary job when out of quota), at once below that. Should
 * JobScheduler refuse, the reconcile runs in the process ([Reconciles]). The pass reads the Direct Boot copy then
 * ([AlarmEngine.reconcileAll]); one that runs once the device is unlocked reads the ledger, as every other.
 */
@Singleton
class LockedReconciles @Inject constructor(
    @ApplicationContext private val context: Context,
    private val log: EngineLog,
    private val reconciles: Lazy<Reconciles>,
) {
    fun request(cause: String) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        val asked = runCatching {
            val expedited = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            scheduler.schedule(job(cause, expedited)) == JobScheduler.RESULT_SUCCESS ||
                (expedited && scheduler.schedule(job(cause, expedited = false)) == JobScheduler.RESULT_SUCCESS)
        }
        if (asked.getOrNull() == true) {
            log.event("RECOVERY_SCHEDULED", "cause" to cause, "locked" to true)
            return
        }
        log.event("RECOVERY_IN_PROCESS", "cause" to cause, "locked" to true, "error" to asked.exceptionOrNull()?.javaClass?.simpleName)
        reconciles.get().request(cause)
    }

    private fun job(cause: String, expedited: Boolean): JobInfo =
        JobInfo.Builder(JOB_ID, ComponentName(context, LockedReconcileService::class.java))
            .setExtras(PersistableBundle().apply { putString(KEY_CAUSE, cause) })
            .apply { if (expedited) setExpedited(true) else setOverrideDeadline(0) }
            .build()

    companion object {
        /** The job's ID: next to the sentinel's ([AndroidOsAlarms.SENTINEL_JOB_ID]), outside WorkManager's range. */
        const val JOB_ID = AndroidOsAlarms.SENTINEL_JOB_ID + 1

        const val KEY_CAUSE = "cause"
    }
}

/**
 * The job of a reconcile before the first unlock ([LockedReconciles]): one pass ([AlarmEngine.reconcileAll]), then the job is
 * done. Should it fail, or the system stop the job before it is done, JobScheduler runs it again. A request while one runs
 * replaces it: the pass under way still ends, and the new one runs after it.
 */
@AndroidEntryPoint
class LockedReconcileService : JobService() {
    @Inject lateinit var engine: Lazy<AlarmEngine>
    @Inject lateinit var log: EngineLog
    @Inject @AlarmScope lateinit var scope: CoroutineScope

    override fun onStartJob(params: JobParameters): Boolean {
        start(params.extras.getString(LockedReconciles.KEY_CAUSE) ?: "LOCKED") { again -> jobFinished(params, again) }
        return true
    }

    /** Runs the pass of [cause], then [done] (true: run the job again, the pass failed). */
    fun start(cause: String, done: (again: Boolean) -> Unit) {
        scope.launch {
            val again = try {
                engine.get().reconcileAll(cause)
                false
            } catch (error: Exception) {
                RingController.failedUnlessCancelled(error)
                log.event("RECONCILE_FAILED", "cause" to cause, "error" to error.javaClass.simpleName)
                true
            }
            done(again)
        }
    }

    /** Stopped before the pass is done: run again. */
    override fun onStopJob(params: JobParameters): Boolean = true
}
