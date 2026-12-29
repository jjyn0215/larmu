package app.larmu.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.larmu.core.alarm.EngineLog
import app.larmu.core.alarm.di.AlarmScope
import app.larmu.core.alarm.ring.RingAction
import app.larmu.core.alarm.ring.RingController
import app.larmu.core.alarm.ring.RingingNotifications
import dagger.Lazy
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The ringing notification's buttons (`app.larmu.engine.AlarmActionReceiver`, the old app's name and action
 * `app.larmu.action.ALARM_ACTION`): `larmu://action/<SNOOZE|DISMISS>/<occurrenceId>/<cycleId>`, answered through
 * [RingController] for that cycle. The old app's buttons had no cycle segment and told it in an extra.
 */
@AndroidEntryPoint
class AlarmActionReceiver : BroadcastReceiver() {
    @Inject lateinit var controller: Lazy<RingController>
    @Inject lateinit var log: EngineLog
    @Inject @AlarmScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != RingingNotifications.ACTION_ALARM) return
        val segments = intent.data?.takeIf { it.scheme == "larmu" && it.host == "action" }?.pathSegments
        val action = segments?.getOrNull(0)?.let { name -> RingAction.entries.firstOrNull { it.name == name } }
        val occurrenceId = segments?.getOrNull(1)
        if (action == null || occurrenceId == null) {
            log.event("RING_ACTION_UNKNOWN", "data" to intent.data?.toString())
            return
        }
        val cycleId = segments.getOrNull(2) ?: intent.getStringExtra(RingingNotifications.EXTRA_CYCLE)
        val pending = goAsync()
        scope.launch {
            try {
                controller.get().act(occurrenceId, cycleId, action)
            } finally {
                pending.finish()
            }
        }
    }
}
