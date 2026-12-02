package app.larmu.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * The device's zone or clock changed while the app is open (DI-06): `LarmuApp(timeChanges)` reads now and the zone again at
 * once instead of at the next minute. The engine re-plans on the same broadcasts through the manifest (RecoveryReceiver);
 * this one only refreshes what the screens show, for as long as it is collected.
 */
object TimeChanges {
    internal val ACTIONS = listOf(Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED)

    fun flow(context: Context): Flow<Unit> = callbackFlow {
        val app = context.applicationContext
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                // The system drops the process's default zone for this broadcast too; dropping it here as well keeps the
                // order safe, so the zone read next is the new one.
                if (intent.action == Intent.ACTION_TIMEZONE_CHANGED) java.util.TimeZone.setDefault(null)
                trySend(Unit)
            }
        }
        ContextCompat.registerReceiver(app, receiver, IntentFilter().apply { ACTIONS.forEach(::addAction) }, ContextCompat.RECEIVER_NOT_EXPORTED)
        awaitClose { app.unregisterReceiver(receiver) }
    }
}
