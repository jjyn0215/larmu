package app.larmu.spike

import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.media.*
import android.net.Uri
import android.os.*
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import app.larmu.AlarmSpikeActivity
import app.larmu.R
import app.larmu.engine.FgsPlan
import app.larmu.engine.RingingCapabilities
import app.larmu.engine.RingingMode
import app.larmu.engine.RingingPolicy
import app.larmu.shared.domain.WallTime
import app.larmu.shared.domain.RecoveryAction
import app.larmu.shared.domain.RecoveryPolicy
import app.larmu.shared.domain.RingingContract
import kotlinx.datetime.*
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.UUID

/**
 * Debug laboratory only: one pending probe in device-protected storage, no production
 * reducer/sync. Every result is a logcat JSON row (tag AlarmSpike) read by redroid_probe.py.
 */
object Spike {
    const val TAG = "AlarmSpike"
    private const val NOTIFICATION_ID = 77
    private const val CHANNEL = "spike-ringing"
    @Volatile var foreground: WeakReference<Activity>? = null
    @Volatile var alarmUi: WeakReference<Activity>? = null
    @Volatile var stopReason: String? = null

    fun event(name: String, vararg fields: Pair<String, Any?>) {
        val row = JSONObject().put("event", name).put("wallMs", System.currentTimeMillis()).put("elapsedMs", SystemClock.elapsedRealtime())
        fields.forEach { (key, value) -> row.put(key, value ?: JSONObject.NULL) }
        Log.i(TAG, row.toString())
    }

    private fun prefs(context: Context) =
        context.createDeviceProtectedStorageContext().getSharedPreferences("debug-spike", Context.MODE_PRIVATE)

    data class Probe(val id: String, val case: String, val mode: RingingMode, val local: String, val zone: String, val durationMs: Long) {
        /** Recomputed from the fixed IANA wall time on every reconcile, never from the system zone. */
        fun plannedAt(): Instant = WallTime.toInstant(LocalDateTime.parse(local), TimeZone.of(zone))
    }

    fun pending(context: Context): Probe? {
        val p = prefs(context)
        if (!p.getBoolean("pending", false)) return null
        return Probe(p.getString("id", "")!!, p.getString("case", "")!!, RingingMode.valueOf(p.getString("mode", "VIBRATE_ONLY")!!),
            p.getString("local", "")!!, p.getString("zone", "")!!, p.getLong("durationMs", RingingContract.MAX_RINGING.inWholeMilliseconds))
    }

    private fun handled(context: Context, id: String) = prefs(context).getStringSet("handled", emptySet())!!.contains(id)

    /** Ledger first: the occurrence is marked handled before any ringing side effect. */
    fun markHandled(context: Context, id: String, keepPending: Boolean = false) {
        val p = prefs(context)
        p.edit().putStringSet("handled", p.getStringSet("handled", emptySet())!! + id).putBoolean("pending", keepPending).commit()
    }

    fun status(context: Context, reason: String) {
        val caps = RingingCapabilities.read(context)
        event("STATUS", "reason" to reason, "package" to context.packageName, "sdk" to caps.sdkInt, "exact" to caps.exactAlarm,
            "useExact" to granted(context, "android.permission.USE_EXACT_ALARM"),
            "scheduleExact" to granted(context, "android.permission.SCHEDULE_EXACT_ALARM"),
            "fsi" to caps.fullScreenIntent, "fsiAppOpMode" to fsiAppOpMode(context), "notifications" to caps.notifications, "alarmVolume" to caps.alarmVolume,
            "systemZone" to TimeZone.currentSystemDefault().id, "pending" to (pending(context)?.case))
    }

    /** Raw appop mode (0 allowed, 1 ignored, 2 errored, 3 default), compared with canUseFullScreenIntent. */
    private fun fsiAppOpMode(context: Context): Int? = runCatching {
        context.getSystemService(AppOpsManager::class.java).unsafeCheckOpNoThrow("android:use_full_screen_intent", android.os.Process.myUid(), context.packageName)
    }.getOrNull()

    private fun granted(context: Context, permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun operation(context: Context, id: String, flags: Int) =
        PendingIntent.getBroadcast(context, 0, Intent(context, SpikeAlarmReceiver::class.java).setData(Uri.parse("spike://occurrence/$id")), flags or PendingIntent.FLAG_IMMUTABLE)

    fun cancel(context: Context, reason: String) {
        pending(context)?.let { probe ->
            operation(context, probe.id, PendingIntent.FLAG_NO_CREATE)?.let { context.getSystemService(AlarmManager::class.java).cancel(it); it.cancel() }
            markHandled(context, probe.id)
        }
        stopRinging(context, reason)
        event("CANCEL", "reason" to reason)
    }

    fun stopRinging(context: Context, reason: String) {
        stopReason = reason
        context.stopService(Intent(context, SpikeRingingService::class.java))
    }

    fun schedule(context: Context, delayMs: Long, durationMs: Long, mode: RingingMode, case: String, zone: String) {
        cancel(context, "RESCHEDULE")
        val fixedZone = TimeZone.of(zone)
        // Whole seconds keep the wall-time round trip exact.
        val at = (System.currentTimeMillis() + delayMs.coerceIn(1_000, 3_600_000)) / 1000 * 1000
        val local = Instant.fromEpochMilliseconds(at).toLocalDateTime(fixedZone)
        prefs(context).edit().putString("id", UUID.randomUUID().toString()).putString("case", case).putString("mode", mode.name)
            .putString("local", local.toString()).putString("zone", fixedZone.id)
            .putLong("durationMs", durationMs.coerceIn(1_000, RingingContract.MAX_RINGING.inWholeMilliseconds)).putBoolean("pending", true).commit()
        reconcile(context, "SCHEDULE")
    }

    /** Self-healing pass (PRD 6.3.6): re-register the same immutable PendingIntent, never duplicate. */
    fun reconcile(context: Context, reason: String) {
        val probe = pending(context) ?: run { event("RECONCILE_EMPTY", "reason" to reason); return }
        val planned = probe.plannedAt()
        val now = Clock.System.now()
        when (RecoveryPolicy.decide(planned, now, handled(context, probe.id))) {
            RecoveryAction.SCHEDULE -> register(context, probe, planned.toEpochMilliseconds(), reason, late = false)
            // Recovery receivers only schedule; the alarm trigger itself starts the FGS.
            RecoveryAction.LATE_RING -> register(context, probe, System.currentTimeMillis() + 1_000, reason, late = true)
            RecoveryAction.MISSED -> { markHandled(context, probe.id); event("MISSED", "case" to probe.case, "reason" to reason, "lateMs" to (now - planned).inWholeMilliseconds) }
            // Domain occurrence closed (planned+60min): record and never ring it again.
            RecoveryAction.EXPIRED -> { markHandled(context, probe.id); event("EXPIRED", "case" to probe.case, "reason" to reason, "lateMs" to (now - planned).inWholeMilliseconds) }
            RecoveryAction.ALREADY_HANDLED -> event("RECONCILE_HANDLED", "case" to probe.case, "reason" to reason)
        }
    }

    private fun register(context: Context, probe: Probe, triggerAtMs: Long, reason: String, late: Boolean) {
        val manager = context.getSystemService(AlarmManager::class.java)
        val caps = RingingCapabilities.read(context)
        val show = PendingIntent.getActivity(context, 1, Intent(context, AlarmSpikeActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val operation = operation(context, probe.id, PendingIntent.FLAG_UPDATE_CURRENT)!!
        val fields = arrayOf("case" to probe.case, "reason" to reason, "plannedMs" to probe.plannedAt().toEpochMilliseconds(),
            "triggerAtMs" to triggerAtMs, "late" to late, "fixedZone" to probe.zone, "systemZone" to TimeZone.currentSystemDefault().id)
        try {
            if (caps.exactAlarm) {
                manager.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAtMs, show), operation)
                event("SCHEDULED", "api" to "setAlarmClock", *fields)
            } else {
                // Explicit inexact fallback: outside the 5s KPI and shown as limited.
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, operation)
                event("INEXACT_FALLBACK", "api" to "setAndAllowWhileIdle", *fields)
            }
        } catch (error: SecurityException) {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, operation)
            event("SCHEDULE_SECURITY_FALLBACK", "error" to error.javaClass.name, *fields)
        }
    }

    /** Called from the alarm trigger. Never reports scheduling or FGS start as an audible ring. */
    fun ring(context: Context, probe: Probe, source: String) {
        val caps = RingingCapabilities.read(context)
        val plan = RingingPolicy.fgsPlan(caps.sdkInt, probe.mode, caps.exactAlarm)
        if (plan == null) {
            context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(context, probe.case, "limited").build())
            event("LIMITED_NO_FGS", "case" to probe.case, "mode" to probe.mode.name, "exact" to caps.exactAlarm, "notifications" to caps.notifications)
            return
        }
        // The service re-derives the same plan, so its limitation label is not reported as forced.
        start(context, probe.case, probe.mode, probe.durationMs, source, forcedType = null, background = true)
    }

    fun start(context: Context, case: String, mode: RingingMode, durationMs: Long, source: String, forcedType: Int?, background: Boolean) {
        val intent = Intent(context, SpikeRingingService::class.java).putExtra("case", case).putExtra("mode", mode.name)
            .putExtra("durationMs", durationMs).putExtra("source", source)
        forcedType?.let { intent.putExtra("type", it) }
        try {
            // A foreground-started experiment uses startService so a rejected type cannot leave a
            // pending startForegroundService obligation behind.
            if (background) context.startForegroundService(intent) else context.startService(intent)
        } catch (error: RuntimeException) {
            event("FGS_START_NOT_ALLOWED", "case" to case, "error" to error.javaClass.name, "detail" to error.message)
        }
    }

    fun notification(context: Context, case: String, text: String): Notification.Builder {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Debug alarm spike", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null); enableVibration(false)
        })
        val ui = PendingIntent.getActivity(context, 9, Intent(context, SpikeAlarmActivity::class.java).putExtra("case", case).putExtra("source", "notification"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(context, CHANNEL).setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle("Larmu Spike")
            .setContentText("$text · $case").setCategory(Notification.CATEGORY_ALARM).setOngoing(true).setContentIntent(ui).setFullScreenIntent(ui, true)
    }

    const val NOTIFICATION = NOTIFICATION_ID
}

class SpikeAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val now = System.currentTimeMillis()
        val probe = Spike.pending(context)
        val id = intent.data?.lastPathSegment
        if (probe == null || probe.id != id) { Spike.event("STALE_ALARM", "id" to id); return }
        Spike.markHandled(context, probe.id)
        val power = context.getSystemService(PowerManager::class.java)
        Spike.event("FIRED", "case" to probe.case, "plannedMs" to probe.plannedAt().toEpochMilliseconds(), "delayMs" to (now - probe.plannedAt().toEpochMilliseconds()),
            "idle" to power.isDeviceIdleMode, "interactive" to power.isInteractive, "systemZone" to TimeZone.currentSystemDefault().id)
        Spike.ring(context, probe, "ALARM")
    }
}

class SpikeRecoveryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Spike.event("RECOVERY_RECEIVED", "action" to intent.action)
        // Recovery is a reschedule path only; it never starts the ringing FGS directly.
        Spike.reconcile(context, intent.action ?: "unknown")
        Spike.status(context, intent.action ?: "unknown")
    }
}

class SpikeRingingService : Service() {
    private companion object { const val FOCUS_ATTEMPTS = 20; const val FOCUS_RETRY_MS = 100L }
    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var wake: PowerManager.WakeLock? = null
    private var focus: AudioFocusRequest? = null
    private var case = ""
    private var startedAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        releaseOutputs()
        Spike.stopReason = null
        case = intent?.getStringExtra("case") ?: "direct"
        val mode = RingingMode.valueOf(intent?.getStringExtra("mode") ?: RingingMode.VIBRATE_ONLY.name)
        val duration = (intent?.getLongExtra("durationMs", 0) ?: 0).takeIf { it > 0 } ?: RingingContract.MAX_RINGING.inWholeMilliseconds
        val caps = RingingCapabilities.read(this)
        val plan = if (intent?.hasExtra("type") == true) {
            val type = intent.getIntExtra("type", RingingPolicy.TYPE_NONE)
            FgsPlan(type, mode.sound, "FORCED_TYPE")
        } else RingingPolicy.fgsPlan(caps.sdkInt, mode, caps.exactAlarm)
        if (plan == null) { Spike.event("FGS_NO_ELIGIBLE_TYPE", "case" to case); stopSelf(); return START_NOT_STICKY }
        try {
            startForeground(Spike.NOTIFICATION, Spike.notification(this, case, mode.name).build(), plan.type)
        } catch (error: RuntimeException) {
            Spike.event("FGS_START_REJECTED", "case" to case, "type" to plan.type, "error" to error.javaClass.name, "detail" to error.message)
            stopSelf()
            return START_NOT_STICKY
        }
        startedAt = SystemClock.elapsedRealtime()
        Spike.event("FGS_STARTED", "case" to case, "mode" to mode.name, "source" to intent?.getStringExtra("source"), "requestedType" to plan.type,
            "actualType" to foregroundServiceType, "limitation" to plan.limitation, "durationMs" to duration,
            "fsi" to caps.fullScreenIntent, "notifications" to caps.notifications, "exact" to caps.exactAlarm)
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:spike").apply { acquire(duration + 5_000) }
        if (plan.playsAudio) startAudio()
        if (mode.vibration) startVibration()
        Spike.foreground?.get()?.takeUnless { it.isFinishing }?.let { activity ->
            Spike.event("FOREGROUND_UI_DISPATCH", "case" to case)
            activity.startActivity(Intent(activity, SpikeAlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("case", case).putExtra("source", "foreground"))
        }
        handler.postDelayed({ Spike.stopReason = "TIMEOUT"; Spike.event("TIMEOUT", "case" to case, "ringingMs" to (SystemClock.elapsedRealtime() - startedAt)); stopSelf() }, duration)
        return START_NOT_STICKY
    }

    /**
     * API35 refuses audio focus unless the app is top or already counted as running an FGS; right
     * after a background startForeground that state can lag, so retry briefly and record attempts.
     */
    private fun startAudio(attempt: Int = 1) {
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener { Spike.event("AUDIO_FOCUS_CHANGE", "case" to case, "value" to it) }.build()
        val result = getSystemService(AudioManager::class.java).requestAudioFocus(request)
        if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            if (attempt < FOCUS_ATTEMPTS) { handler.postDelayed({ startAudio(attempt + 1) }, FOCUS_RETRY_MS); return }
            Spike.event("AUDIO_FOCUS_DENIED", "case" to case, "result" to result, "attempts" to attempt)
            return
        }
        focus = request
        Spike.event("AUDIO_FOCUS_GRANTED", "case" to case, "attempts" to attempt, "afterStartMs" to (SystemClock.elapsedRealtime() - startedAt))
        try {
            player = MediaPlayer().apply {
                setAudioAttributes(attributes)
                resources.openRawResourceFd(R.raw.spike_alarm).use { setDataSource(it.fileDescriptor, it.startOffset, it.length) }
                isLooping = true; prepare(); start()
            }
            Spike.event("AUDIO_STARTED", "case" to case, "playing" to player?.isPlaying)
        } catch (error: Exception) {
            Spike.event("AUDIO_FAILED", "case" to case, "error" to error.javaClass.name)
        }
    }

    private fun startVibration() {
        val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) getSystemService(VibratorManager::class.java).defaultVibrator
            else @Suppress("DEPRECATION") getSystemService(Vibrator::class.java)
        vibrator = device
        val effect = VibrationEffect.createWaveform(longArrayOf(0, 800, 600), 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) device.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        else @Suppress("DEPRECATION") device.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
        Spike.event("VIBRATION_REQUESTED", "case" to case, "hasVibrator" to device.hasVibrator())
    }

    /** Returns which outputs were actually held, so cleanup evidence is not hard-coded. */
    private fun releaseOutputs(): Map<String, Boolean> {
        handler.removeCallbacksAndMessages(null)
        val held = mapOf("vibration" to (vibrator != null), "audio" to (player != null), "focus" to (focus != null), "wakeLock" to (wake?.isHeld == true))
        vibrator?.cancel(); vibrator = null
        player?.runCatching { stop(); release() }; player = null
        focus?.let { getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) }; focus = null
        wake?.let { if (it.isHeld) it.release() }; wake = null
        return held
    }

    override fun onDestroy() {
        val held = releaseOutputs()
        stopForeground(STOP_FOREGROUND_REMOVE)
        Spike.alarmUi?.get()?.finishAndRemoveTask(); Spike.alarmUi = null
        Spike.event("FGS_CLEANUP", "case" to case, "reason" to (Spike.stopReason ?: "SYSTEM"), "ringingMs" to (SystemClock.elapsedRealtime() - startedAt),
            "released" to JSONObject(held))
        Spike.stopReason = null
        super.onDestroy()
    }
}

class SpikeAlarmActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Spike.alarmUi = WeakReference(this)
        Spike.event("ALARM_UI", "source" to intent.getStringExtra("source"), "case" to intent.getStringExtra("case"),
            "interactive" to getSystemService(PowerManager::class.java).isInteractive)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { Spike.event("BACK_CONSUMED") }
        })
        setContent { MaterialTheme { Column {
            Text("Larmu Spike — ringing")
            Button(onClick = { Spike.stopRinging(this@SpikeAlarmActivity, "DISMISS"); finishAndRemoveTask() }) { Text("Dismiss debug alarm") }
        } } }
    }
}
