package app.larmu.engine

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager

/**
 * Readiness inputs for diagnostics and the ringing policy (PRD 5.2). Every API31/34-only call is guarded. Read-only:
 * the app never changes DND, volume or battery settings itself; it explains and links to the system screens.
 */
data class RingingCapabilities(
    val sdkInt: Int,
    val exactAlarm: Boolean,
    val fullScreenIntent: Boolean,
    val notifications: Boolean,
    val alarmVolume: Int,
    val ringingChannelEnabled: Boolean = true,
    /** Do Not Disturb is on and lets no alarms through (total silence, or priority mode without alarms). */
    val dndBlocksAlarms: Boolean = false,
    val ignoringBatteryOptimizations: Boolean = false,
) {
    companion object {
        fun read(context: Context): RingingCapabilities {
            val sdk = Build.VERSION.SDK_INT
            val alarms = context.getSystemService(AlarmManager::class.java)
            val notifications = context.getSystemService(NotificationManager::class.java)
            val channel = notifications.getNotificationChannel(RingingNotifications.CHANNEL_RINGING)
            return RingingCapabilities(
                sdkInt = sdk,
                exactAlarm = if (sdk >= Build.VERSION_CODES.S) alarms.canScheduleExactAlarms() else true,
                fullScreenIntent = if (sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) notifications.canUseFullScreenIntent() else true,
                notifications = notifications.areNotificationsEnabled(),
                alarmVolume = context.getSystemService(AudioManager::class.java).getStreamVolume(AudioManager.STREAM_ALARM),
                ringingChannelEnabled = channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE,
                dndBlocksAlarms = when (notifications.currentInterruptionFilter) {
                    NotificationManager.INTERRUPTION_FILTER_NONE -> true
                    NotificationManager.INTERRUPTION_FILTER_PRIORITY -> runCatching {
                        notifications.notificationPolicy.priorityCategories and NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS == 0
                    }.getOrDefault(false)
                    else -> false // all, alarms only, unknown
                },
                ignoringBatteryOptimizations = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName),
            )
        }
    }
}
