package app.larmu.feature.ringing

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.delay

/**
 * Whether the ringing screen is to hide the alarm's name (PRD 4: over the lock screen only the generic name): the lock screen
 * is up, or the screen is off (it may lock any moment, and the first frame once it is on again must not show the name). Kept
 * current while the ringing screen shows, not only when something else redraws it: read as it starts, as the screen goes off
 * (locked at once) and on, as the person unlocks, and every second besides (a lock that comes some other way).
 */
@Composable
internal fun rememberHiddenByLock(): State<Boolean> {
    val context = LocalContext.current
    val keyguard = remember(context) { context.getSystemService(KeyguardManager::class.java) }
    val power = remember(context) { context.getSystemService(PowerManager::class.java) }
    fun read() = !power.isInteractive || keyguard.isKeyguardLocked
    val hidden = remember(context) { mutableStateOf(read()) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                hidden.value = intent.action == Intent.ACTION_SCREEN_OFF || read()
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        // The system's broadcasts only: they reach a receiver not exported.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED) else context.registerReceiver(receiver, filter)
        onDispose { context.unregisterReceiver(receiver) }
    }
    LifecycleStartEffect(context) {
        hidden.value = read()
        onStopOrDispose {}
    }
    LaunchedEffect(context) {
        while (true) {
            delay(1_000L)
            hidden.value = read()
        }
    }
    return hidden
}
