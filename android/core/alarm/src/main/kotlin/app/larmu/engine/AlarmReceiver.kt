package app.larmu.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import app.larmu.core.alarm.AndroidOsAlarms
import app.larmu.core.alarm.DeliveredTrigger
import app.larmu.core.alarm.EngineLog
import app.larmu.core.alarm.di.AlarmScope
import app.larmu.core.alarm.ring.RingController
import dagger.Lazy
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

/**
 * The trigger of a reservation (`app.larmu.engine.AlarmReceiver`, the old app's name and PendingIntent identity; PRD 6.3.3·6.3.4).
 *
 * It hands the trigger to [RingController] and is done: the alarm core records the delivery on the reservation of the moment
 * the trigger tells, decides from the occurrence's state whether it rings (never from the kind or moment the trigger tells),
 * and records a ring it starts before anything else; the ringing service starts from here. The full reconcile runs after,
 * together for every trigger of a burst ([app.larmu.core.alarm.Reconciles]): AlarmManager hands a process its triggers one at a
 * time, each held until the receiver is done, so a reconcile per trigger held 100 triggers at 07:00 back by a second each.
 *
 * When it came is read first ([DeliveredTrigger.receivedAt]): the trigger is judged as of then, also when a pass under way
 * holds the alarm core for seconds. Should it have to wait for that pass, the broadcast ends before it does (the trigger is
 * handled in the process all the same), so the triggers behind it reach the process and are judged as of when they came too.
 * Otherwise the broadcast ends once the trigger is handled and its ring started.
 *
 * Before the first unlock the ledger (credential-encrypted storage) cannot be read: such a trigger is only logged (the Direct
 * Boot copy comes with R2 part 2 step 3).
 */
@AndroidEntryPoint
class AlarmReceiver : BroadcastReceiver() {
    @Inject lateinit var controller: Lazy<RingController>
    @Inject lateinit var log: EngineLog
    @Inject @AlarmScope lateinit var scope: CoroutineScope
    @Inject lateinit var clock: Clock

    override fun onReceive(context: Context, intent: Intent) {
        val receivedAt = clock.instant()
        if (intent.action != AndroidOsAlarms.ACTION_TRIGGER) return
        val occurrenceId = intent.data?.lastPathSegment ?: return
        val at = intent.getLongExtra(AndroidOsAlarms.EXTRA_AT, NO_MOMENT).takeIf { it != NO_MOMENT }?.let(Instant::ofEpochMilli)
        val unlocked = context.getSystemService(UserManager::class.java).isUserUnlocked
        log.event(
            "TRIGGER", "occurrenceId" to occurrenceId, "kind" to intent.getStringExtra(AndroidOsAlarms.EXTRA_KIND), "at" to at?.toString(),
            "unlocked" to unlocked,
        )
        if (!unlocked) {
            log.event("TRIGGER_LOCKED", "occurrenceId" to occurrenceId)
            return
        }
        val alarmId = intent.getStringExtra(AndroidOsAlarms.EXTRA_ALARM)
        val pending = goAsync()
        val finished = AtomicBoolean(false)
        val finish = { if (finished.compareAndSet(false, true)) pending.finish() }
        scope.launch {
            try {
                controller.get().onTrigger(DeliveredTrigger(occurrenceId, at, receivedAt), alarmId) {
                    log.event("TRIGGER_WAITING", "occurrenceId" to occurrenceId)
                    finish()
                }
            } finally {
                finish()
            }
        }
    }

    private companion object {
        const val NO_MOMENT = Long.MIN_VALUE
    }
}
