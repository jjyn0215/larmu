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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** How often the lock is read while the ringing screen is in front and the screen is on ([rememberHiddenByLock]). */
internal const val LOCK_POLL_MS = 250L

/**
 * Whether the ringing screen is to hide the alarm's name (PRD 4: over the lock screen only the generic name): the lock screen
 * is up, the screen is off (it may lock any moment, and the first frame once it is on again must not show the name), or
 * something of the system took the window's focus after it had it (the power menu, whose Lockdown locks with the screen on; the
 * shade; the bouncer), until the focus is back and the lock is read again.
 *
 * Kept current while the ringing screen shows, not only when something else redraws it: read as it starts, as the screen goes
 * off (hidden at once) and on, as the person unlocks, as the window gets the focus back, and every [LOCK_POLL_MS] while it is
 * started with the screen on (a lock that comes some other way). The reading stops while the screen is off or the screen is
 * stopped: nothing can show then, and either coming back reads at once.
 *
 * Android tells a lock as it happens only to apps that hold `SUBSCRIBE_TO_KEYGUARD_LOCKED_STATE` (signature, role or module:
 * `KeyguardManager.addKeyguardLockedStateListener`, API 33, and `addDeviceLockedStateListener`, API 36.1), so on every version
 * a lock that comes with the screen on and the focus kept is seen within [LOCK_POLL_MS].
 */
@Composable
internal fun rememberHiddenByLock(): State<Boolean> {
    val context = LocalContext.current
    val keyguard = remember(context) { context.getSystemService(KeyguardManager::class.java) }
    val power = remember(context) { context.getSystemService(PowerManager::class.java) }
    fun read() = !power.isInteractive || keyguard.isKeyguardLocked
    val lockedOrOff = remember(context) { mutableStateOf(read()) }
    val screenOn = remember(context) { mutableStateOf(power.isInteractive) }
    val started = remember(context) { mutableStateOf(false) }
    val hadFocus = remember(context) { mutableStateOf(false) }
    // Cleared only once the lock is read again with the focus back: no frame shows the name in between.
    val focusLost = remember(context) { mutableStateOf(false) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val off = intent.action == Intent.ACTION_SCREEN_OFF
                screenOn.value = !off
                lockedOrOff.value = off || read()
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
        started.value = true
        screenOn.value = power.isInteractive
        lockedOrOff.value = read()
        onStopOrDispose { started.value = false }
    }
    val window = LocalWindowInfo.current
    LaunchedEffect(window) {
        snapshotFlow { window.isWindowFocused }.collect { focused ->
            if (focused) {
                hadFocus.value = true
                lockedOrOff.value = read()
                focusLost.value = false
            } else if (hadFocus.value) {
                focusLost.value = true
            }
        }
    }
    LaunchedEffect(context) {
        snapshotFlow { started.value && screenOn.value }.collectLatest { reading ->
            while (reading) {
                delay(LOCK_POLL_MS)
                lockedOrOff.value = read()
            }
        }
    }
    // The focus lost is read where the screen is drawn too, so the frame that follows it already hides the name.
    return remember(context, window) {
        derivedStateOf { lockedOrOff.value || focusLost.value || (hadFocus.value && !window.isWindowFocused) }
    }
}
