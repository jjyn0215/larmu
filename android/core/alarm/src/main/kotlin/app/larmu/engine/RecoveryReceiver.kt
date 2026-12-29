package app.larmu.engine

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.larmu.core.alarm.AlarmEngine
import app.larmu.core.alarm.EngineLog
import app.larmu.core.alarm.PeriodicReconciles
import app.larmu.core.alarm.RecoveryReconciles
import app.larmu.core.alarm.UserUnlock
import app.larmu.core.alarm.di.AlarmScope
import app.larmu.core.alarm.ring.RingController
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Recovery (`app.larmu.engine.RecoveryReceiver`, the old app's name; PRD 6.3.6·6.3.7·6.3.9): a reconcile after what may have
 * taken the app's alarms or moved their moments — a reboot (`BOOT_COMPLETED`, sent once the user unlocked), an update
 * (`MY_PACKAGE_REPLACED`), the clock or the time zone set (`TIME_SET`, `TIMEZONE_CHANGED`), the exact permission given
 * (`SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED`, API 31+; taking it back ends the process and tells nothing). It only
 * schedules: the reconcile is the one every other start runs ([AlarmEngine.reconcileAll], judged the same), and it asks what
 * should ring now as a late ring whose trigger starts the ringing service. It also makes sure the periodic reconcile is
 * scheduled.
 *
 * The broadcast is not held for the reconcile: it ends once the reconcile is sure to run ([RecoveryReconciles], a WorkManager
 * work, which keeps the process alive for it). AlarmManager hands a process its triggers one at a time, each once the
 * receiver before is done, so a broadcast held for a pass (seconds with hundreds of alarms) held back a late ring that pass
 * asked near the end of its window until the window closed. The trigger is judged as of when it came
 * ([app.larmu.core.alarm.DeliveredTrigger.receivedAt]), also while that pass still runs.
 *
 * Before the first unlock the ledger (credential-encrypted storage) cannot be read: the reconcile of `LOCKED_BOOT_COMPLETED`
 * (and of anything else then) reads the Direct Boot copy and asks what it holds (ADR 0041), run by a JobScheduler job of its
 * own as WorkManager cannot start then ([app.larmu.core.alarm.LockedReconciles]). `BOOT_COMPLETED` follows the unlock: its
 * reconcile merges what the copy took meanwhile into the ledger first. `USER_UNLOCKED` reaches only receivers registered at
 * run time, so it is not listed here.
 */
@AndroidEntryPoint
class RecoveryReceiver : BroadcastReceiver() {
    @Inject lateinit var recovery: RecoveryReconciles
    @Inject lateinit var periodic: PeriodicReconciles
    @Inject lateinit var log: EngineLog
    @Inject lateinit var unlock: UserUnlock
    @Inject @AlarmScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        val cause = CAUSES[intent.action] ?: return
        log.event("RECOVERY", "cause" to cause, "unlocked" to unlock.unlocked())
        val pending = goAsync()
        scope.launch {
            try {
                recovery.request(cause)
            } catch (error: Exception) {
                RingController.failedUnlessCancelled(error)
                log.event("RECOVERY_FAILED", "cause" to cause, "error" to error.javaClass.simpleName)
            } finally {
                try {
                    periodic.ensure()
                } finally {
                    pending.finish()
                }
            }
        }
    }

    companion object {
        /** The broadcasts it takes and the reconcile cause each is logged as. */
        val CAUSES: Map<String, String> = mapOf(
            Intent.ACTION_BOOT_COMPLETED to "BOOT",
            Intent.ACTION_LOCKED_BOOT_COMPLETED to "LOCKED_BOOT",
            Intent.ACTION_MY_PACKAGE_REPLACED to "PACKAGE_REPLACED",
            Intent.ACTION_TIME_CHANGED to "TIME_SET",
            Intent.ACTION_TIMEZONE_CHANGED to "TIMEZONE_CHANGED",
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED to "EXACT_ALARM_PERMISSION",
        )
    }
}
