package app.larmu.ui.platform

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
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

    override fun weekdayLong(day: DayOfWeek): String = java.time.DayOfWeek.of(day.isoDayNumber).getDisplayName(TextStyle.FULL, Locale.getDefault())

    override fun zoneName(zoneId: String): String =
        runCatching { TimeZoneNames.getInstance(ULocale.getDefault()).getExemplarLocationName(zoneId) }.getOrNull() ?: zoneId.substringAfterLast('/').replace('_', ' ')

    override fun countryName(code: String): String =
        runCatching { java.util.Locale.Builder().setRegion(code).build().getDisplayCountry(java.util.Locale.getDefault()) }.getOrNull()?.ifBlank { null } ?: code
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
 * Fixing a readiness check (A2, A1 review L3): Android's notification prompt while it still asks, otherwise the system
 * screen for that check, Larmu's own where Android has one (exact alarms, notification or channel settings, full-screen
 * intent, battery: the app's details — Samsung 배터리 > 제한 없음, AOSP 앱 배터리 사용량 > 제한 없음 — before the
 * optimization list; no direct exemption request, PRD 5.2), sound and Do Not Disturb otherwise. Lists and pages get the
 * Settings highlight extra (ignored where unsupported). A missing screen (some makers) falls back to the app's details,
 * then to Settings. Nothing waits for a result: the shell reads the state again on resume.
 */
class AndroidPermissions(
    private val activity: Activity,
    private val askNotifications: (() -> Unit)? = null,
    private val ringingChannel: String? = null,
) : PermissionPort {
    override fun openFix(check: ReadinessIssue): Boolean {
        val screens: List<Intent> = when (check) {
            ReadinessIssue.NOTIFICATIONS -> {
                if (askNotifications != null && canPrompt()) {
                    markNotificationsAsked(activity)
                    askNotifications.invoke()
                    return true
                }
                val manager = activity.getSystemService(NotificationManager::class.java)
                val channel = ringingChannel?.let { manager.getNotificationChannel(it) }
                val offChannel = channel?.takeIf { manager.areNotificationsEnabled() && it.importance == NotificationManager.IMPORTANCE_NONE }
                fixScreens(check, activity.packageName, Build.VERSION.SDK_INT, offChannel?.id)
            }
            else -> fixScreens(check, activity.packageName, Build.VERSION.SDK_INT)
        }
        return screens.any { start(it) }
    }

    /** The runtime prompt still shows: API 33+, not granted, and never asked or Android wants a second ask (rationale). */
    private fun canPrompt(): Boolean = Build.VERSION.SDK_INT >= 33 &&
        activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
        (!notificationsAsked(activity) || activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))

    private fun start(intent: Intent?): Boolean {
        if (intent == null) return false
        return try {
            activity.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    companion object {
        /** Settings' search-highlight extras (AOSP `SettingsActivity`; makers that ignore them still open the screen). */
        private const val HIGHLIGHT = ":settings:fragment_args_key"
        private const val HIGHLIGHT_ARGS = ":settings:show_fragment_args"

        private fun Intent.highlight(key: String): Intent =
            putExtra(HIGHLIGHT, key).putExtra(HIGHLIGHT_ARGS, android.os.Bundle().apply { putString(HIGHLIGHT, key) })

        /**
         * The screens to try for [check], in order, ending with the app's details and Settings: the closest to Larmu's own
         * setting first. [offChannel]: the ringing channel when only it is turned off.
         */
        fun fixScreens(check: ReadinessIssue, packageName: String, sdk: Int, offChannel: String? = null): List<Intent> {
            val pkg = Uri.parse("package:$packageName")
            val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
            val own: List<Intent> = when (check) {
                // The ringing channel's own page when only it is off; the app's notification settings hold it too (a maker without the channel page).
                ReadinessIssue.NOTIFICATIONS -> listOfNotNull(
                    offChannel?.let { Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName).putExtra(Settings.EXTRA_CHANNEL_ID, it) },
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
                )
                ReadinessIssue.EXACT_ALARM -> if (sdk >= 31) listOf(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg)) else emptyList()
                ReadinessIssue.FULL_SCREEN_INTENT -> if (sdk >= 34) listOf(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg)) else emptyList()
                // Larmu's details hold its battery choice on Samsung and AOSP 12+; the list (highlighted on Larmu) where they do not open.
                ReadinessIssue.BATTERY_OPTIMIZATION -> listOf(details, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).highlight(packageName))
                ReadinessIssue.ALARM_VOLUME -> listOf(Intent(Settings.ACTION_SOUND_SETTINGS).highlight("alarm_volume"))
                ReadinessIssue.DO_NOT_DISTURB -> listOf(Intent(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS))
                ReadinessIssue.AUTOSTART, ReadinessIssue.BACKGROUND, ReadinessIssue.SLEEP -> emptyList() // the desktop's checks (M10), never Android's
            }
            return (own + details + Intent(Settings.ACTION_SETTINGS)).distinctBy { listOf(it.action, it.dataString) }
        }

        private const val PREFS = "larmu.permissions"
        private const val NOTIFICATIONS_ASKED = "notifications_asked"

        fun notificationsAsked(context: Context): Boolean =
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(NOTIFICATIONS_ASKED, false)

        private fun markNotificationsAsked(context: Context) {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(NOTIFICATIONS_ASKED, true).apply()
        }

        /**
         * 허용 필요 rather than 꺼짐: API 33+, not granted and this app never showed the prompt (readiness labels; app
         * context, no activity needed).
         */
        fun notificationsNeverAsked(context: Context): Boolean = Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && !notificationsAsked(context)
    }
}
