package app.larmu.core.alarm

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** How the app's previous process ended, as far as it tells whether AlarmManager may have dropped the app's alarms. */
sealed interface PreviousExit {
    /** Not a force-stop, or one already handled: the PendingIntent check is enough. */
    data object Kept : PreviousExit

    /**
     * `REASON_USER_REQUESTED` not handled yet, ended at [timestamp]. A force-stop drops the app's alarms; the same reason also
     * covers a swipe from Recents, which keeps them, so the alarms are asked again but none about to ring is replaced.
     */
    data class ForceStopped(val timestamp: Long) : PreviousExit

    /** Android 10 keeps no exit reasons. */
    data object Unknown : PreviousExit
}

interface ProcessExits {
    fun previous(): PreviousExit

    /** [exit] is dealt with: later processes see [PreviousExit.Kept] until the next force-stop. */
    fun handled(exit: PreviousExit.ForceStopped)
}

/**
 * `ActivityManager.getHistoricalProcessExitReasons` (API 30+) for the app's main process. The handled exit's timestamp is kept
 * in device-protected storage, which a receiver can read before the first unlock too.
 */
@Singleton
class AndroidProcessExits @Inject constructor(@ApplicationContext private val context: Context) : ProcessExits {
    private val prefs by lazy { context.createDeviceProtectedStorageContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    override fun previous(): PreviousExit {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return PreviousExit.Unknown
        val exits = runCatching {
            context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(context.packageName, 0, MAX_EXITS)
        }.getOrElse { return PreviousExit.Unknown }
        // Most recent first.
        val last = exits.firstOrNull { it.processName == context.packageName } ?: return PreviousExit.Kept
        if (last.reason != ApplicationExitInfo.REASON_USER_REQUESTED) return PreviousExit.Kept
        if (last.timestamp <= prefs.getLong(KEY_HANDLED, Long.MIN_VALUE)) return PreviousExit.Kept
        return PreviousExit.ForceStopped(last.timestamp)
    }

    override fun handled(exit: PreviousExit.ForceStopped) {
        prefs.edit().putLong(KEY_HANDLED, exit.timestamp).apply()
    }

    private companion object {
        const val PREFS = "larmu_engine"
        const val KEY_HANDLED = "handled_force_stop_at"
        const val MAX_EXITS = 8
    }
}
