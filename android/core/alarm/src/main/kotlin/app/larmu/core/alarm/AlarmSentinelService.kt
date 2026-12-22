package app.larmu.core.alarm

import android.app.job.JobParameters
import android.app.job.JobService

/**
 * The service of the sentinel job ([AndroidOsAlarms.armSentinel]). The job waits ten years: it is there only to be missing
 * after a force-stop or a reboot (`AlarmEngine`); disabling or uninstalling the app cancels it too. Should it ever run it ends
 * at once; the next process then finds it gone and asks for every alarm again, which is safe.
 */
class AlarmSentinelService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean = false

    override fun onStopJob(params: JobParameters): Boolean = false
}
