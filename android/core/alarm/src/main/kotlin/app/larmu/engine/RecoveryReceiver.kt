package app.larmu.engine

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import app.larmu.core.alarm.AlarmEngine
import app.larmu.core.alarm.EngineLog
import app.larmu.core.alarm.PeriodicReconciles
import app.larmu.core.alarm.di.AlarmScope
import app.larmu.core.alarm.ring.RingController
import dagger.Lazy
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Recovery (`app.larmu.engine.RecoveryReceiver`, the old app's name; PRD 6.3.6·6.3.7·6.3.9): a reconcile after what may have
 * taken the app's alarms or moved their moments — a reboot (`BOOT_COMPLETED`, sent once the user unlocked), an update
 * (`MY_PACKAGE_REPLACED`), the clock or the time zone set (`TIME_SET`, `TIMEZONE_CHANGED`), the exact permission given
 * (`SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED`, API 31+; taking it back ends the process and tells nothing). It only
 * schedules: the reconcile is the one every other start runs ([AlarmEngine.reconcileAll], judged the same), it asks what
 * should ring now as a late ring whose trigger starts the ringing service, and the receiver ends once it is done (`goAsync`).
 * It also makes sure the periodic reconcile is scheduled.
 *
 * Before the first unlock the ledger (credential-encrypted storage) cannot be read: `LOCKED_BOOT_COMPLETED` and anything else
 * then is only logged (the Direct Boot copy comes with the next part of R2 part 2 step 2), and `BOOT_COMPLETED` follows the
 * unlock. `USER_UNLOCKED` reaches only receivers registered at run time, so it is not listed here.
 */
@AndroidEntryPoint
class RecoveryReceiver : BroadcastReceiver() {
    @Inject lateinit var engine: Lazy<AlarmEngine>
    @Inject lateinit var periodic: PeriodicReconciles
    @Inject lateinit var log: EngineLog
    @Inject @AlarmScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        val cause = CAUSES[intent.action] ?: return
        val unlocked = context.getSystemService(UserManager::class.java).isUserUnlocked
        log.event("RECOVERY", "cause" to cause, "unlocked" to unlocked)
        if (!unlocked) {
            log.event("RECOVERY_LOCKED", "cause" to cause)
            return
        }
        val pending = goAsync()
        scope.launch {
            try {
                engine.get().reconcileAll(cause)
            } catch (error: Exception) {
                RingController.failedUnlessCancelled(error)
                log.event("RECONCILE_FAILED", "cause" to cause, "error" to error.javaClass.simpleName)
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
