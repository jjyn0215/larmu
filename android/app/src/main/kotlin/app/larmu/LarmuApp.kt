package app.larmu

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import app.larmu.core.alarm.AndroidOsAlarms
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

/**
 * The Hilt root. The application and its graph are also created before the first unlock (Direct Boot, from R2): no singleton
 * may open credential-encrypted storage (Room, the regular DataStore) in its constructor (native-migration-plan 2.3).
 *
 * WorkManager (the periodic reconcile) keeps its database in credential-encrypted storage too, so it is not started with the
 * process (the manifest removes its startup initializer): it starts on demand, after the first unlock, with this
 * configuration — Hilt builds its workers, and its JobScheduler IDs stay in a range of their own, below the sentinel's
 * ([AndroidOsAlarms.SENTINEL_JOB_ID]; from API 34 WorkManager has a JobScheduler namespace of its own as well).
 */
@HiltAndroidApp
class LarmuApp : Application(), Configuration.Provider {
    @Inject lateinit var workerFactory: HiltWorkerFactory

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .setJobSchedulerJobIdRange(WORK_JOB_IDS.first, WORK_JOB_IDS.last)
            .build()

    companion object {
        /** WorkManager's JobScheduler IDs. */
        val WORK_JOB_IDS = 1_000..99_999
    }
}
