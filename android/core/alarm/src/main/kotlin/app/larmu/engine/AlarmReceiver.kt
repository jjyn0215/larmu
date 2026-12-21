package app.larmu.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import app.larmu.core.alarm.AlarmEngine
import app.larmu.core.alarm.AndroidOsAlarms
import app.larmu.core.alarm.DeliveredTrigger
import app.larmu.core.alarm.EngineLog
import app.larmu.core.alarm.di.AlarmScope
import dagger.Lazy
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.Instant
import javax.inject.Inject

/**
 * The trigger of a reservation (`app.larmu.engine.AlarmReceiver`, the old app's name and PendingIntent identity).
 *
 * R2 part 1: it logs the trigger and reconciles (the next occurrences are registered from the plan), telling the reconcile
 * which occurrence was delivered and the moment the trigger was asked for: the reconcile records that on the reservation of
 * that moment, so the ring it was for is never asked for again. It does not ring yet: the ringing service, the Direct Boot
 * copy and fail-open come in part 2, so a trigger now is logged as `TRIGGER_NO_RING`.
 */
@AndroidEntryPoint
class AlarmReceiver : BroadcastReceiver() {
    @Inject lateinit var engine: Lazy<AlarmEngine>
    @Inject lateinit var log: EngineLog
    @Inject @AlarmScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AndroidOsAlarms.ACTION_TRIGGER) return
        val occurrenceId = intent.data?.lastPathSegment ?: return
        val at = intent.getLongExtra(AndroidOsAlarms.EXTRA_AT, NO_MOMENT).takeIf { it != NO_MOMENT }?.let(Instant::ofEpochMilli)
        val unlocked = context.getSystemService(UserManager::class.java).isUserUnlocked
        log.event(
            "TRIGGER_NO_RING", "occurrenceId" to occurrenceId, "kind" to intent.getStringExtra(AndroidOsAlarms.EXTRA_KIND), "at" to at?.toString(),
            "unlocked" to unlocked,
        )
        // The ledger is in credential-encrypted storage: before the first unlock there is nothing to read yet (part 2: DE copy).
        if (!unlocked) return
        val pending = goAsync()
        scope.launch {
            try {
                engine.get().reconcileAll("TRIGGER", delivered = DeliveredTrigger(occurrenceId, at))
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val NO_MOMENT = Long.MIN_VALUE
    }
}
