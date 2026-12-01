package app.larmu.engine

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.larmu.shared.domain.ActionType

/** Alarm trigger: the engine re-checks the ledger, replenishes the next occurrences and only then rings (PRD 6.3.3/6.3.4). */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val occurrenceId = intent.data?.lastPathSegment ?: return
        val kind = intent.getStringExtra(AndroidAlarmPort.EXTRA_KIND)?.let { runCatching { TriggerKind.valueOf(it) }.getOrNull() } ?: TriggerKind.PLANNED
        val pending = goAsync()
        EngineHost.get(context).submit(onError = { EngineHost.get(context).failOpen(occurrenceId, it) }, done = pending::finish) {
            it.onTrigger(occurrenceId, kind)
        }
    }
}

/**
 * Recovery events only reconcile and schedule (PRD 6.3.6/6.3.7): never starts the ringing FGS, never guesses session
 * expiry. Before first unlock the engine falls back to the DE copy; USER_UNLOCKED/BOOT_COMPLETED merge the DE journal.
 * Idempotent, because Android 15 also re-sends the boot broadcasts after a force-stop (M0 spike).
 */
class RecoveryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in RECONCILE_ACTIONS) return
        val pending = goAsync()
        val host = EngineHost.get(context)
        host.submit(done = pending::finish) { core ->
            core.reconcileAll(action.substringAfterLast('.'))
            ReconcileScheduler.ensure(context)
            // Own actions taken before the first unlock were merged into the outbox just now: sent (scheduled) like any other.
            if (action == Intent.ACTION_USER_UNLOCKED) app.larmu.net.ActionSend.unlocked(context, core)
        }
    }

    companion object {
        /** Must equal the manifest intent-filter; RecoveryReceiverManifestTest keeps them in sync. */
        val RECONCILE_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_USER_UNLOCKED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
        )
    }
}

/** Dismiss/snooze buttons of the ringing or limited notification; recorded, then sent at once (app.larmu.net.ActionSend). */
class AlarmActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val segments = intent.data?.pathSegments ?: return
        val type = segments.getOrNull(0)?.let { runCatching { ActionType.valueOf(it) }.getOrNull() } ?: return
        val occurrenceId = segments.getOrNull(1) ?: return
        val pending = goAsync()
        EngineHost.get(context).submit(done = pending::finish) { app.larmu.net.ActionSend.act(context, it, occurrenceId, type) }
    }

    companion object { const val ACTION = "app.larmu.action.ALARM_ACTION" }
}
