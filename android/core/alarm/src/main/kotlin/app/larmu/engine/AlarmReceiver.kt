package app.larmu.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import app.larmu.core.alarm.AndroidOsAlarms
import app.larmu.core.alarm.Arrivals
import app.larmu.core.alarm.EngineLog
import app.larmu.core.alarm.di.AlarmScope
import app.larmu.core.alarm.ring.RingController
import dagger.Lazy
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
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
 * It takes the trigger in first ([Arrivals.arrive]: in hand, then when it came read): whether it is due is judged as of then,
 * also when a pass under way holds the alarm core for seconds, and that pass leaves its occurrence to it. Should it have to
 * wait for that pass, the broadcast ends before it does (the trigger is handled in the process all the same), so the triggers
 * behind it reach the process and are judged as of when they came too. Otherwise the broadcast ends once the trigger is
 * handled and its ring started. It is let go however its handling ends.
 *
 * Before the first unlock the ledger (credential-encrypted storage) cannot be read: such a trigger is only logged (the Direct
 * Boot copy comes with R2 part 2 step 3).
 */
@AndroidEntryPoint
class AlarmReceiver : BroadcastReceiver() {
    @Inject lateinit var controller: Lazy<RingController>
    @Inject lateinit var log: EngineLog
    @Inject @AlarmScope lateinit var scope: CoroutineScope
    @Inject lateinit var arrivals: Arrivals

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AndroidOsAlarms.ACTION_TRIGGER) return
        val occurrenceId = intent.data?.lastPathSegment ?: return
        val at = intent.getLongExtra(AndroidOsAlarms.EXTRA_AT, NO_MOMENT).takeIf { it != NO_MOMENT }?.let(Instant::ofEpochMilli)
        // In hand before when it came is read: a pass that judges by a later clock leaves its occurrence to it.
        val trigger = arrivals.arrive(occurrenceId, at)
        val unlocked = context.getSystemService(UserManager::class.java).isUserUnlocked
        log.event(
            "TRIGGER", "occurrenceId" to occurrenceId, "kind" to intent.getStringExtra(AndroidOsAlarms.EXTRA_KIND), "at" to at?.toString(),
            "unlocked" to unlocked,
        )
        if (!unlocked) {
            arrivals.leave(trigger)
            log.event("TRIGGER_LOCKED", "occurrenceId" to occurrenceId)
            return
        }
        val alarmId = intent.getStringExtra(AndroidOsAlarms.EXTRA_ALARM)
        val pending = goAsync()
        val finished = AtomicBoolean(false)
        val finish = { if (finished.compareAndSet(false, true)) pending.finish() }
        scope.launch {
            try {
                controller.get().onTrigger(trigger, alarmId) {
                    log.event("TRIGGER_WAITING", "occurrenceId" to occurrenceId)
                    finish()
                }
            } finally {
                arrivals.leave(trigger)
                finish()
            }
        }
    }

    private companion object {
        const val NO_MOMENT = Long.MIN_VALUE
    }
}
