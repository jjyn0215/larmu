package app.larmu.feature.readiness

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import app.larmu.core.alarm.ready.ReadyItem
import app.larmu.core.alarm.ring.RingingNotifications

/**
 * The system screens that fix [item], best first: the next is tried when a device has not the one before (an OEM's settings
 * may lack a page). Notifications not asked yet are not here: Android's prompt fixes them ([ReadinessScreen]).
 * - Exact alarms: the app's 알람 및 리마인더 page (API 31+).
 * - Notifications: the app's notification settings (the ringing channel is there too).
 * - Full-screen alerts: the app's full-screen intent page (API 34+), else its notification settings.
 * - Alarm volume: the sound settings.
 * - Battery: the app's details (its battery use: 제한 없음, 최적화, 제한), else the battery optimization list.
 * - [byChannel] (notifications or full-screen alerts off because of the ringing channel, [app.larmu.core.alarm.ready.Readiness.byChannel]):
 *   that channel's settings first (its importance, blocked or not), then the app's notification settings.
 */
@SuppressLint("InlinedApi") // each API 31 and 34 action is asked for on those versions only
internal fun fixIntents(packageName: String, item: ReadyItem, sdk: Int = Build.VERSION.SDK_INT, byChannel: Boolean = false): List<Intent> {
    val app = Uri.fromParts("package", packageName, null)
    val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)
    val notifications = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
    val settings = Intent(Settings.ACTION_SETTINGS)
    if (byChannel && (item == ReadyItem.NOTIFICATIONS || item == ReadyItem.FULL_SCREEN)) {
        val channel = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, RingingNotifications.CHANNEL_RINGING)
        return listOf(channel, notifications, details)
    }
    return when (item) {
        ReadyItem.EXACT -> listOfNotNull(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, app).takeIf { sdk >= Build.VERSION_CODES.S }, details)
        ReadyItem.NOTIFICATIONS -> listOf(notifications, details)
        ReadyItem.FULL_SCREEN -> listOfNotNull(
            Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, app).takeIf { sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE },
            notifications,
            details,
        )
        ReadyItem.VOLUME -> listOf(Intent(Settings.ACTION_SOUND_SETTINGS), settings)
        ReadyItem.BATTERY -> listOf(details, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), settings)
    }
}

/** Opens the first of [intents] this device has; false when none is (the screen then says to look in the settings app). */
internal fun Context.openFirst(intents: List<Intent>): Boolean = intents.any { intent ->
    try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
