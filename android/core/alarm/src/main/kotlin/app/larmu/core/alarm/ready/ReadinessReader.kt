package app.larmu.core.alarm.ready

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import app.larmu.core.alarm.OsAlarms
import app.larmu.core.alarm.ring.RingingNotifications
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Reads [ReadyFacts] from the system, now (a screen reads again as it comes back from the system settings). */
interface ReadinessReader {
    fun read(): ReadyFacts
}

/** What the readiness screens remember on this device: whether Android's notification prompt was shown, and the first save's offer. */
interface ReadinessStore {
    var notificationsAsked: Boolean
    var firstSaveOffered: Boolean
}

@Singleton
class SharedPreferencesReadinessStore @Inject constructor(@ApplicationContext context: Context) : ReadinessStore {
    private val prefs by lazy { context.getSharedPreferences(FILE, Context.MODE_PRIVATE) }

    override var notificationsAsked: Boolean
        get() = prefs.getBoolean(NOTIFICATIONS_ASKED, false)
        set(value) = prefs.edit().putBoolean(NOTIFICATIONS_ASKED, value).apply()

    override var firstSaveOffered: Boolean
        get() = prefs.getBoolean(FIRST_SAVE_OFFERED, false)
        set(value) = prefs.edit().putBoolean(FIRST_SAVE_OFFERED, value).apply()

    private companion object {
        const val FILE = "larmu_readiness"
        const val NOTIFICATIONS_ASKED = "notifications_asked"
        const val FIRST_SAVE_OFFERED = "first_save_offered"
    }
}

/**
 * The system's answers: exact alarms as the alarm core sees them ([OsAlarms.exactAllowed]); notifications and the ringing
 * channel's importance ([RingingNotifications.CHANNEL_RINGING], the channel of the notification with the full-screen intent; not
 * made yet: high, what it is made with); the full-screen intent (API 34+); the alarm stream's volume; battery optimization and
 * the person's battery restriction.
 */
@Singleton
class AndroidReadinessReader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val os: OsAlarms,
    private val store: ReadinessStore,
) : ReadinessReader {
    override fun read(): ReadyFacts {
        val notifications = context.getSystemService(NotificationManager::class.java)
        val channel = notifications.getNotificationChannel(RingingNotifications.CHANNEL_RINGING)
        val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return ReadyFacts(
            exactAllowed = os.exactAllowed(),
            notificationsEnabled = notifications.areNotificationsEnabled(),
            ringingChannelImportance = channel?.importance ?: NotificationManager.IMPORTANCE_HIGH,
            notificationsAskable = !granted && !store.notificationsAsked,
            fullScreenAllowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || notifications.canUseFullScreenIntent(),
            alarmVolume = context.getSystemService(AudioManager::class.java).getStreamVolume(AudioManager.STREAM_ALARM),
            ignoringBatteryOptimizations = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName),
            backgroundRestricted = context.getSystemService(ActivityManager::class.java).isBackgroundRestricted,
        )
    }
}

/**
 * The readiness 오늘 and the 울림 준비 screen show, one for the process: null until a screen reads it ([refresh], as it comes to
 * the front; there is no callback from the system settings).
 */
@Singleton
class ReadinessMonitor @Inject constructor(private val reader: ReadinessReader, private val store: ReadinessStore) {
    private val state = MutableStateFlow<Readiness?>(null)
    val readiness: StateFlow<Readiness?> = state.asStateFlow()

    fun refresh(): Readiness = Readiness.of(reader.read()).also { state.value = it }

    /** Android's notification prompt is about to show: once denied it is 꺼짐 and the fix is the settings screen. */
    fun askingNotifications() {
        store.notificationsAsked = true
    }

    /**
     * Whether a save should offer 울림 준비 확인 now: the first save on this device that finds something to check, once
     * (design: the result of the first save); a save registered without the exact permission always does (`res.risk`).
     */
    fun offerOnSave(limited: Boolean): Boolean {
        if (limited) return true
        if (store.firstSaveOffered || refresh().issues.isEmpty()) return false
        store.firstSaveOffered = true
        return true
    }
}
