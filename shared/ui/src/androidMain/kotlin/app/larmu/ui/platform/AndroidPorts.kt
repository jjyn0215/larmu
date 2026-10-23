package app.larmu.ui.platform

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.icu.text.TimeZoneNames
import android.icu.util.ULocale
import android.text.format.DateFormat
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.toJavaLocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Calendar
import java.util.Locale

/**
 * Online = the default network can reach the internet (validated). Only gates server-only writes (`requireOnline`);
 * the engine never waits for it. Callbacks run between [start] and [stop] ([rememberAndroidConnectivity]).
 */
class AndroidConnectivity(context: Context) : ConnectivityPort {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val state = MutableStateFlow(current())
    override val online: StateFlow<Boolean> = state.asStateFlow()
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { state.value = caps.reachesInternet() }
        override fun onLost(network: Network) { state.value = current() }
    }
    private var registered = false

    private fun current(): Boolean = manager?.getNetworkCapabilities(manager.activeNetwork)?.reachesInternet() ?: false
    private fun NetworkCapabilities.reachesInternet() =
        hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)

    fun start() {
        if (registered || manager == null) return
        manager.registerDefaultNetworkCallback(callback)
        registered = true
        state.value = current()
    }

    fun stop() {
        if (!registered) return
        manager?.unregisterNetworkCallback(callback)
        registered = false
    }
}

@Composable
fun rememberAndroidConnectivity(): AndroidConnectivity {
    val context = LocalContext.current.applicationContext
    val connectivity = remember(context) { AndroidConnectivity(context) }
    DisposableEffect(connectivity) {
        connectivity.start()
        onDispose { connectivity.stop() }
    }
    return connectivity
}

/**
 * System 12/24-hour setting and the locale's first weekday (the app's own setting arrives with A8); dates through CLDR
 * skeletons (`DateFormat.getBestDateTimePattern`), so 10월 25일 (일) and Sun, Oct 25 follow the region; zone names from
 * ICU's exemplar cities (로스앤젤레스 · Los Angeles). Locale = the JVM default, which Compose MP strings follow too.
 */
class AndroidLocaleFormat(private val context: Context) : LocaleFormat {
    override fun is24Hour(): Boolean = DateFormat.is24HourFormat(context)

    override fun firstDayOfWeek(): DayOfWeek = when (Calendar.getInstance().firstDayOfWeek) {
        Calendar.MONDAY -> DayOfWeek.MONDAY
        Calendar.SATURDAY -> DayOfWeek.SATURDAY
        else -> DayOfWeek.SUNDAY
    }

    override fun formatDate(date: LocalDate, style: DateStyle): String {
        val locale = Locale.getDefault()
        val skeleton = when (style) {
            DateStyle.WEEKDAY_LONG -> "MMMEEEEd"
            DateStyle.WEEKDAY_SHORT -> "MMMEd"
        }
        return DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(date.toJavaLocalDate())
    }

    override fun weekdayShort(day: DayOfWeek): String = java.time.DayOfWeek.of(day.isoDayNumber).getDisplayName(TextStyle.SHORT, Locale.getDefault())

    override fun zoneName(zoneId: String): String =
        runCatching { TimeZoneNames.getInstance(ULocale.getDefault()).getExemplarLocationName(zoneId) }.getOrNull() ?: zoneId.substringAfterLast('/').replace('_', ' ')
}

/** Haptics through the window's view (ANDROID-CONVENTIONS 하지 않은 것: confirm on ring buttons, tick on the dial). */
class AndroidHaptics(private val view: View) : Haptics {
    override fun perform(kind: HapticKind) {
        val constant = when (kind) {
            HapticKind.TICK -> HapticFeedbackConstants.CLOCK_TICK
            HapticKind.CONFIRM -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
            HapticKind.REJECT -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
        }
        view.performHapticFeedback(constant)
    }
}

/**
 * Permission and special-access state, and the way to ask: the notification runtime prompt where it exists, otherwise
 * the system screen for that access (exact alarms, full-screen intent, battery). [onResume] answers the waiting
 * requests with the state found when the user comes back. A2 adds the explanation screens around it.
 */
class AndroidPermissions(private val activity: Activity, private val askNotifications: (() -> Unit)? = null) : PermissionPort {
    private val waiting = mutableListOf<Pair<AppPermission, (Boolean) -> Unit>>()

    override fun isGranted(permission: AppPermission): Boolean = when (permission) {
        AppPermission.NOTIFICATIONS -> if (Build.VERSION.SDK_INT >= 33) activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            else activity.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        AppPermission.EXACT_ALARM -> Build.VERSION.SDK_INT < 31 || activity.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
        AppPermission.FULL_SCREEN_INTENT -> Build.VERSION.SDK_INT < 34 || activity.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
        AppPermission.IGNORE_BATTERY_OPTIMIZATIONS -> activity.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(activity.packageName)
    }

    override fun request(permission: AppPermission, onResult: (granted: Boolean) -> Unit) {
        if (isGranted(permission)) return onResult(true)
        waiting += permission to onResult
        val pkg = Uri.parse("package:${activity.packageName}")
        when (permission) {
            AppPermission.NOTIFICATIONS -> if (Build.VERSION.SDK_INT >= 33 && askNotifications != null) askNotifications.invoke()
                else activity.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName))
            AppPermission.EXACT_ALARM -> activity.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg))
            AppPermission.FULL_SCREEN_INTENT -> activity.startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg))
            // No direct exemption request (PRD 5.2): the battery optimization list, where the user picks the app.
            AppPermission.IGNORE_BATTERY_OPTIMIZATIONS -> activity.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    /** Call from the activity's onResume (and the notification prompt's result). */
    fun onResume() {
        val answered = waiting.toList()
        waiting.clear()
        answered.forEach { (permission, onResult) -> onResult(isGranted(permission)) }
    }
}
