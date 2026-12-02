package app.larmu.engine

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import app.larmu.net.RingReports
import app.larmu.shared.domain.AlarmSound

/**
 * The one ringing FGS for every ringing mode (PRD 5.2 울림 FGS, 6.3.4). Type per [RingingPolicy] (API34+
 * systemExempted, real audio adds mediaPlayback; API29~33 never pass unknown types). Vibration starts immediately and
 * repeats; audio waits for focus with short retries (M0: API35 grants focus ~0.3s after a background start). Each ring
 * stops at its own deadline (10 min or occurrence expiry); dismiss/snooze/timeout release sound, vibration, focus and
 * the wake lock together. Vibrate-only mode plays no audio at all (no silent loop). Sound-only mode vibrates only while
 * its sound cannot be heard ([AudioPolicy.haptics]: in a call, at alarm volume 0, nothing playing). With several rings at
 * once the outputs are their union: audio while one wants sound, vibration while one wants it.
 *
 * The screen going off (power button) does not stop a ring (D1), but the system ends an app's vibration then (DI-09, S24+
 * Android 17: `cancelled_by_screen_off` while the sound went on): it is started again right after ([restartVibration]).
 * While the ringing screen is in front its notification stays quiet ([RingScreenPresence], DI-01).
 */
class AlarmRingingService : Service() {
    private class Active(val request: RingRequest, val timeout: Runnable)

    private val handler = Handler(Looper.getMainLooper())
    private val active = linkedMapOf<String, Active>()
    private var vibrator: Vibrator? = null
    private var player: MediaPlayer? = null
    /** The ramp of a bundled sound (sound-plan 6): its start (elapsedRealtime) and shape; stepped by [stepRamp]. */
    private var rampStartMs = 0L
    private var ramp = AlarmSound.Ramp.NONE
    private var focus: AudioFocusRequest? = null
    private var audioPending = false
    /** No sound source played (AUDIO_FAILED); reset when the audio is released. */
    private var audioFailed = false
    private var haptics = AudioPolicy.Haptics.NONE
    /** The waveform vibrating now (null: none); what [restartVibration] starts again. */
    private var vibration: LongArray? = null
    /** Which channel the ringing notification was last posted on ([RingScreenPresence]); null before the first post. */
    private var postedShown: Boolean? = null
    private var wake: PowerManager.WakeLock? = null
    private var foregroundType = -1
    private val log: EngineLog get() = AndroidEngineLog

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        current = this
        // A system broadcast: delivered with RECEIVER_NOT_EXPORTED too (only other apps are kept out).
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) registerReceiver(screenOff, filter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(screenOff, filter)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val request = intent?.let(RingExtras::get)
        if (request == null) {
            // Sticky restart after the process died while ringing. Nothing to restore in this new process: the ledger decides
            // and an alarm trigger (RESUME) restarts the ring, so this start must not be sticky again (review item 4).
            log.event("RINGING_SERVICE_RESTART", "active" to active.size)
            if (active.isEmpty()) {
                EngineHost.get(this).submit { it.reconcileAll("SERVICE_RESTART") }
                stopSelf(startId)
                return START_NOT_STICKY
            }
            return START_STICKY
        }
        if (!enterForeground(request)) return if (active.isEmpty()) START_NOT_STICKY else START_STICKY
        if (RingingRegistry.get(request.occurrenceId)?.request?.cycleId != request.cycleId) {
            // Stopped (dismissed/closed) before the service got here.
            log.event("RING_SKIPPED_STOPPED", "occurrenceId" to request.occurrenceId)
            if (active.isEmpty()) {
                finishService()
                return START_NOT_STICKY
            }
            refreshForeground()
            return START_STICKY
        }
        begin(request)
        // Sticky only while a ring is active: its state lives in the ledger, a restart reconciles and resumes it.
        return START_STICKY
    }

    /**
     * startForeground must follow startForegroundService, even for a skipped request and even when the policy finds no
     * eligible type any more (exact permission revoked between trigger and start): stopping a service that never called
     * startForeground crashes the app (AOSP ActiveServices.bringDownServiceLocked → ForegroundServiceDidNotStartInTimeException,
     * API29~35, reproduced on redroid API35). startForeground clears that obligation before its policy checks, so a rejection
     * thrown by it (ForegroundServiceStartNotAllowedException, SecurityException) is safe to answer with stopSelf.
     * Without a policy type the type the alarm would normally use is attempted; the OS decides, the result is recorded.
     */
    private fun enterForeground(request: RingRequest): Boolean {
        // The type depends on audio only: any ring with sound needs mediaPlayback (API34+ with systemExempted).
        val modes = active.values.map { it.request.mode } + request.mode
        val mode = modes.firstOrNull { it.sound } ?: RingingMode.VIBRATE_ONLY
        val caps = RingingCapabilities.read(this)
        val plan = RingingPolicy.fgsPlan(caps.sdkInt, mode, caps.exactAlarm)
        val type = plan?.type ?: RingingPolicy.fgsPlan(caps.sdkInt, mode, exactAlarmAllowed = true)!!.type
        return try {
            val notice = notice(request, active.size + 1)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) startForeground(RingingNotifications.FGS_NOTIFICATION_ID, notice.notification, type)
            else startForeground(RingingNotifications.FGS_NOTIFICATION_ID, notice.notification)
            posted(notice)
            if (type != foregroundType) log.event("FGS_STARTED", "occurrenceId" to request.occurrenceId, "requestedType" to type,
                "actualType" to (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) foregroundServiceType else null), "sdk" to caps.sdkInt,
                "policyType" to plan?.type)
            foregroundType = type
            true
        } catch (error: Exception) {
            log.event("FGS_START_REJECTED", "occurrenceId" to request.occurrenceId, "type" to type, "policyType" to plan?.type,
                "error" to error.javaClass.simpleName, "detail" to error.message)
            RingingRegistry.remove(request.occurrenceId)
            RingingRegistry.put(RingingRegistry.ActiveRing(request, limited = true))
            RingingNotifications.showLimited(this, request)
            if (active.isEmpty()) finishService()
            false
        }
    }

    private fun begin(request: RingRequest) {
        active.remove(request.occurrenceId)?.let { handler.removeCallbacks(it.timeout) }
        val timeout = Runnable {
            log.event("RING_DEADLINE", "occurrenceId" to request.occurrenceId, "cycleId" to request.cycleId)
            EngineHost.get(this).submit { it.onRingDeadline(request.occurrenceId, request.cycleId) }
        }
        active[request.occurrenceId] = Active(request, timeout)
        val remaining = (request.ringUntil.toEpochMilliseconds() - System.currentTimeMillis()).coerceAtLeast(0)
        handler.postDelayed(timeout, remaining)
        acquireWakeLock(remaining)
        updateHaptics()
        if (request.mode.sound) startAudio()
        log.event("RING_OUTPUTS", "occurrenceId" to request.occurrenceId, "mode" to request.mode.name, "remainingMs" to remaining,
            "hasVibrator" to vibrator?.hasVibrator(), "haptics" to haptics.name, "screenShown" to postedShown, "active" to active.size)
        // PRD 7.3 실행 보고: RINGING now and every 20 s while this ring lasts (the account's occurrences only).
        RingReports.get(this).started(request)
        // MainActivity takes every ring itself (RingingEntry): only the app's other screens (debug ones) are switched from here.
        ForegroundTracker.resumedActivity()?.takeUnless { it is AlarmActivity || it is app.larmu.MainActivity }?.let { activity ->
            log.event("FOREGROUND_UI_DISPATCH", "occurrenceId" to request.occurrenceId)
            activity.startActivity(Intent(activity, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** Called on the main thread by [AndroidRingingPort.stop] after the ledger recorded the reason. */
    fun stopRing(occurrenceId: String, reason: StopReason) {
        val removed = active.remove(occurrenceId) ?: return
        handler.removeCallbacks(removed.timeout)
        RingReports.get(this).stopped(removed.request, reason)
        log.event("RING_STOPPED", "occurrenceId" to occurrenceId, "reason" to reason.name,
            "ringingMs" to (System.currentTimeMillis() - removed.request.startedAt.toEpochMilliseconds()), "remaining" to active.size)
        if (active.isEmpty()) finishService() else refreshForeground()
    }

    private fun refreshForeground() {
        val latest = active.values.last().request
        if (active.values.none { it.request.mode.sound }) releaseAudio()
        updateHaptics()
        val notice = notice(latest, active.size)
        getSystemService(android.app.NotificationManager::class.java).notify(RingingNotifications.FGS_NOTIFICATION_ID, notice.notification)
        posted(notice)
    }

    /**
     * The ringing screen came to the front or left it ([RingScreenPresence], DI-01): the same notification again on the channel
     * that fits — quiet under the screen (a heads-up showing goes down), loud again once it is gone (heads-up where the system
     * allows; the full-screen intent only ever fires on the first post). Main thread.
     */
    fun ringScreenChanged(reason: String) {
        if (active.isEmpty()) return
        val presence = RingScreenPresence.at()
        if (presence.shown == postedShown) return
        val latest = active.values.last().request
        val notice = notice(latest, active.size, presence)
        getSystemService(android.app.NotificationManager::class.java).notify(RingingNotifications.FGS_NOTIFICATION_ID, notice.notification)
        posted(notice)
        log.event("RING_NOTICE", "shown" to notice.shown, "reason" to reason, "occurrenceId" to latest.occurrenceId)
    }

    /** A ringing notification, the channel it goes on and how long the screen is still awaited ([RingScreenPresence.State]). */
    private class Notice(val notification: android.app.Notification, val shown: Boolean, val awaitingMs: Long)

    /** The notification for [presence] (one judgment); the minimal one, on the loud channel, when the full one cannot be built. */
    private fun notice(request: RingRequest, count: Int, presence: RingScreenPresence.State = RingScreenPresence.at()): Notice =
        runCatching { Notice(RingingNotifications.ringing(this, request, count, presence.shown), presence.shown, presence.awaitingMs) }
            .getOrElse { Notice(RingingNotifications.minimal(this), shown = false, awaitingMs = 0) }

    /**
     * Records the channel [notice] went out on — only once it is posted (review 2026-12-02). Quiet only because the screen is
     * on its way: judged again when that wait is over.
     */
    private fun posted(notice: Notice) {
        postedShown = notice.shown
        handler.removeCallbacks(openingOver)
        if (notice.shown && notice.awaitingMs > 0) handler.postDelayed(openingOver, notice.awaitingMs + 1)
    }

    private val openingOver = Runnable { ringScreenChanged("SCREEN_NOT_OPENED") }

    /** Releases every output together and records what was actually held, so cleanup evidence is not hard-coded. */
    private fun finishService() {
        val held = listOf("vibration" to (vibrator != null), "audio" to (player != null), "focus" to (focus != null), "wakeLock" to (wake?.isHeld == true))
        releaseOutputs()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        log.event("FGS_CLEANUP", *held.map { (k, v) -> "released_$k" to v }.toTypedArray(), "wakeLockHeldAfter" to (wake?.isHeld == true))
    }

    private fun acquireWakeLock(remainingMs: Long) {
        val lock = wake ?: getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "larmu:ringing").also { wake = it }
        lock.setReferenceCounted(false)
        lock.acquire(remainingMs + WAKE_MARGIN_MS)
    }

    /** Starts, switches or stops the vibration to what the active rings need now ([AudioPolicy.haptics]). */
    private fun updateHaptics() {
        val audio = getSystemService(AudioManager::class.java)
        val modes = active.values.map { it.request.mode }
        val volume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        val sound = soundState()
        val next = AudioPolicy.haptics(modes.any { it.vibration }, RingingMode.SOUND_ONLY in modes, audio.mode, volume, sound)
        if (next == haptics) return
        val standIn = modes.none { it.vibration }
        releaseVibration()
        if (next != AudioPolicy.Haptics.NONE) startVibration(if (next == AudioPolicy.Haptics.CALL) CALL_VIBRATION_PATTERN else VIBRATION_PATTERN)
        if (standIn) log.event("SOUND_ONLY_VIBRATION", "haptics" to next.name,
            "inCall" to AudioPolicy.inCall(audio.mode), "alarmVolume" to volume, "sound" to sound.name)
        haptics = next
    }

    private fun soundState(): AudioPolicy.Sound {
        val p = player ?: return if (audioFailed) AudioPolicy.Sound.SILENT else AudioPolicy.Sound.STARTING
        return if (runCatching { p.isPlaying }.getOrDefault(false)) AudioPolicy.Sound.PLAYING else AudioPolicy.Sound.SILENT
    }

    private fun startVibration(pattern: LongArray) {
        val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) getSystemService(VibratorManager::class.java).defaultVibrator
            else @Suppress("DEPRECATION") getSystemService(Vibrator::class.java)
        vibrator = device
        vibration = pattern
        val effect = VibrationEffect.createWaveform(pattern, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) device.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        else @Suppress("DEPRECATION") device.vibrate(effect, ALARM_ATTRIBUTES)
    }

    private fun releaseVibration() {
        handler.removeCallbacks(restartVibration)
        vibrator?.cancel()
        vibrator = null
        vibration = null
        haptics = AudioPolicy.Haptics.NONE
    }

    /**
     * DI-09: when the screen goes off by the user (power button) the vibrator service cancels every vibration of an app
     * (`cancelled_by_screen_off`), USAGE_ALARM included; only system vibrations of touch-like usages are spared, and no public
     * attribute or flag changes that (AOSP VibrationSettings.shouldCancelVibrationOnScreenOff; FLAG_BYPASS_INTERRUPTION_POLICY
     * is about Do Not Disturb). Android 13+ spares a vibration that began after the screen went off (and screen-offs by timeout);
     * Android 10–12L cancel whatever runs when their own SCREEN_OFF receiver runs. So the same waveform starts again a moment
     * after the broadcast: after the system's cancel on every version, and later than the screen-off on Android 13+.
     */
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_SCREEN_OFF || vibration == null) return
            handler.removeCallbacks(restartVibration)
            handler.postDelayed(restartVibration, SCREEN_OFF_RESTART_MS)
        }
    }

    private val restartVibration = Runnable {
        val pattern = vibration ?: return@Runnable
        startVibration(pattern)
        log.event("VIBRATION_RESTARTED", "reason" to "SCREEN_OFF", "haptics" to haptics.name, "active" to active.size, "sdk" to Build.VERSION.SDK_INT)
    }

    private val soundActive get() = active.values.any { it.request.mode.sound }

    private var focusAttempts = 0
    private var waitingForCall = false

    private fun startAudio(first: Boolean = true) {
        if (player != null || (audioPending && first)) return
        audioPending = true
        val audio = getSystemService(AudioManager::class.java)
        if (AudioPolicy.inCall(audio.mode)) {
            // In a call: no focus request and no playback into the call (a vibrating mode keeps vibrating, sound only gets
            // the short stand-in); re-check until the call ended.
            if (!waitingForCall) log.event("AUDIO_DEFERRED_IN_CALL", "mode" to audio.mode)
            waitingForCall = true
            updateHaptics()
            focusAttempts = 0
            handler.postDelayed({ if (audioPending && soundActive) startAudio(first = false) }, AudioPolicy.CALL_CHECK_MS)
            return
        }
        waitingForCall = false
        val request = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(ALARM_ATTRIBUTES)
            .setOnAudioFocusChangeListener { log.event("AUDIO_FOCUS_CHANGE", "value" to it) }.build()
        val granted = audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        focusAttempts++
        when (AudioPolicy.next(audio.mode, granted, focusAttempts)) {
            AudioPolicy.Step.RETRY_FOCUS -> {
                handler.postDelayed({ if (audioPending && soundActive) startAudio(first = false) }, AudioPolicy.FOCUS_RETRY_MS)
                return
            }
            AudioPolicy.Step.WAIT_FOR_CALL_END -> {
                if (granted) audio.abandonAudioFocusRequest(request)
                updateHaptics()
                handler.postDelayed({ if (audioPending && soundActive) startAudio(first = false) }, AudioPolicy.CALL_CHECK_MS)
                return
            }
            AudioPolicy.Step.PLAY, AudioPolicy.Step.PLAY_WITHOUT_FOCUS -> Unit
        }
        if (granted) focus = request
        // Focus is cooperative: after the retry window the alarm still plays (recorded), it never goes silent for it.
        log.event(if (granted) "AUDIO_FOCUS_GRANTED" else "AUDIO_FOCUS_DENIED", "attempts" to focusAttempts)
        player = createPlayer()
        audioPending = false
        audioFailed = player == null
        updateHaptics()
        watchCalls()
    }

    /**
     * The ringing screen is in front (A5, user decision 2026-10-23): Android 15+ refused focus while the service was in the
     * background, so sound that plays without it asks again now. Playback goes on either way.
     */
    fun screenVisible() {
        val audio = getSystemService(AudioManager::class.java)
        if (!AudioPolicy.askAgainWhenVisible(player != null && soundActive, focus != null, audio.mode)) return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(ALARM_ATTRIBUTES)
            .setOnAudioFocusChangeListener { log.event("AUDIO_FOCUS_CHANGE", "value" to it) }.build()
        val granted = audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (granted) focus = request
        log.event(if (granted) "AUDIO_FOCUS_REGAINED" else "AUDIO_FOCUS_DENIED_VISIBLE")
    }

    /**
     * While sound plays, a call that starts later pauses it; it continues once the call ended. Each check also re-decides the
     * sound-only stand-in vibration (call, alarm volume).
     */
    private fun watchCalls() {
        handler.postDelayed({
            val p = player ?: return@postDelayed
            if (!soundActive) return@postDelayed
            val inCall = AudioPolicy.inCall(getSystemService(AudioManager::class.java).mode)
            runCatching {
                if (inCall && p.isPlaying) { p.pause(); log.event("AUDIO_PAUSED_IN_CALL") }
                else if (!inCall && !p.isPlaying) { p.start(); log.event("AUDIO_RESUMED_AFTER_CALL") }
            }
            updateHaptics()
            watchCalls()
        }, AudioPolicy.CALL_CHECK_MS)
    }

    /**
     * Plays the sound of the first ring that wants sound (several at once share one player; it is not swapped while they ring):
     * [SoundSource.chain] in order, a bundled sound with its ramp ([stepRamp]: player volume inside the alarm volume, which is never changed).
     */
    private fun createPlayer(): MediaPlayer? {
        val request = active.values.firstOrNull { it.request.mode.sound }?.request ?: return null
        val system = systemAlarmSound(this)
        for (source in SoundSource.chain(request.sound, request.deviceSoundUri, system != null)) {
            val created = runCatching { preparedPlayer(this, source, system) }
            created.onFailure {
                log.event(if (source is SoundSource.Source.Device) "DEVICE_SOUND_FAILED" else "AUDIO_SOURCE_FAILED", "source" to source.label,
                    "error" to it.javaClass.simpleName)
            }
            val prepared = created.getOrNull() ?: continue
            ramp = SoundSource.ramp(source)
            rampStartMs = SystemClock.elapsedRealtime()
            val started = runCatching {
                ramp.gainAt(0.0).toFloat().let { prepared.setVolume(it, it) }
                prepared.start()
            }
            if (started.isFailure) {
                log.event("AUDIO_SOURCE_FAILED", "source" to source.label, "error" to started.exceptionOrNull()!!.javaClass.simpleName)
                ramp = AlarmSound.Ramp.NONE
                prepared.runCatching { release() }
                continue
            }
            if (ramp.seconds > 0) handler.postDelayed(stepRamp, RAMP_STEP_MS)
            val sound = (source as? SoundSource.Source.Bundled)?.id ?: request.sound
            log.event("AUDIO_STARTED", "source" to source.label, "sound" to sound, "ramp" to SoundSource.ramp(source).seconds, "playing" to prepared.isPlaying)
            return prepared
        }
        log.event("AUDIO_FAILED")
        return null
    }

    /** One step of the ramp: player volume from the dB-linear rise ([AlarmSound.Ramp.gainAt]) on clock time since the sound started. */
    private val stepRamp = object : Runnable {
        override fun run() {
            val p = player ?: return
            if (ramp.seconds <= 0) return
            val gain = ramp.gainAt((SystemClock.elapsedRealtime() - rampStartMs) / 1000.0).toFloat()
            p.runCatching { setVolume(gain, gain) }
            if (gain < 1f) handler.postDelayed(this, RAMP_STEP_MS)
        }
    }

    private fun releaseAudio() {
        audioPending = false
        audioFailed = false
        waitingForCall = false
        focusAttempts = 0
        handler.removeCallbacks(stepRamp)
        ramp = AlarmSound.Ramp.NONE
        player?.runCatching { stop(); release() }
        player = null
        focus?.let { getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) }
        focus = null
    }

    private fun releaseOutputs() {
        handler.removeCallbacksAndMessages(null)
        active.clear()
        postedShown = null
        releaseVibration()
        releaseAudio()
        wake?.let { if (it.isHeld) it.release() }
        wake = null
    }

    override fun onDestroy() {
        if (active.isNotEmpty()) {
            log.event("RINGING_SERVICE_DESTROYED", "active" to active.size)
            RingReports.get(this).dropAll() // nothing rings here any more: no beat may say otherwise
        }
        releaseOutputs()
        runCatching { unregisterReceiver(screenOff) }
        if (current === this) current = null
        super.onDestroy()
    }

    companion object {
        @Volatile var current: AlarmRingingService? = null
            private set
        private const val WAKE_MARGIN_MS = 5_000L
        /** After SCREEN_OFF: past the system's own cancel (its receiver, in system_server), a short gap in the 0.8 s / 0.6 s waveform. */
        const val SCREEN_OFF_RESTART_MS = 400L
        /** Ramp step: about 0.4 dB at a time on a 20 s rise from -30 dB, not heard as steps. */
        private const val RAMP_STEP_MS = 250L
        /** Repeating alarm waveform: 0.8s on / 0.6s off, repeated from index 0. */
        val VIBRATION_PATTERN = longArrayOf(0, 800, 600)
        /** Stand-in for a sound-only ring during a call (review M1): a short tap every 2 s, felt at the ear, not a buzz over the call. */
        val CALL_VIBRATION_PATTERN = longArrayOf(0, 200, 1800)
        /**
         * USAGE_ALARM for both the player and the focus request is load-bearing on Android 17 (targetSdk 37): a background
         * FGS without while-in-use capability may only play/request focus for USAGE_ALARM streams while the app holds the
         * exact-alarm permission; anything else fails silently (focus: AUDIOFOCUS_REQUEST_FAILED).
         */
        val ALARM_ATTRIBUTES: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()

        fun startIntent(context: Context, request: RingRequest): Intent = RingExtras.put(Intent(context, AlarmRingingService::class.java), request)

        /** The phone's alarm sound; null with none, or when the settings cannot be read (some builds throw instead). */
        fun systemAlarmSound(context: Context): Uri? = runCatching { RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_ALARM) }.getOrNull()

        /**
         * A looping alarm player of [source] ([system]: the phone's alarm sound), prepared. One that cannot be (a URI gone, a
         * resource that will not open) is released before the failure is passed on — it would hold its native player meanwhile.
         */
        fun preparedPlayer(context: Context, source: SoundSource.Source, system: Uri?, create: () -> MediaPlayer = ::MediaPlayer): MediaPlayer {
            val player = create()
            return runCatching {
                player.setAudioAttributes(ALARM_ATTRIBUTES)
                when (source) {
                    is SoundSource.Source.Device -> player.setDataSource(context, Uri.parse(source.uri))
                    SoundSource.Source.System -> player.setDataSource(context, checkNotNull(system) { "no alarm sound on this phone" })
                    is SoundSource.Source.Bundled -> context.resources.openRawResourceFd(SoundSource.rawRes(source.id))
                        .use { player.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
                }
                player.isLooping = true
                player.prepare()
                player
            }.onFailure { player.runCatching { release() } }.getOrThrow()
        }

    }
}
