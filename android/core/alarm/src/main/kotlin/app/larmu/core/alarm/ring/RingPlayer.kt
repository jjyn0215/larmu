package app.larmu.core.alarm.ring

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import app.larmu.core.alarm.EngineLog
import app.larmu.core.data.RingMode
import java.time.Duration
import java.time.Instant

/**
 * The sound and vibration of the rings under way (PRD 6.3.4, ADR 0016, docs/sound-plan.md 6·9), driven by the ringing service
 * on the main thread with what [ActiveRings] holds.
 *
 * - Vibration first ([Haptics]), then audio focus, asked again for 3 s ([Focus]); without it the sound plays all the same (an
 *   alarm is never left silent). During a call the sound waits for its end. Android 15+ refuses focus to a background
 *   service: it is asked again once the ringing screen is in front.
 * - One player: the sound of the first ring that has sound, kept until every ring with sound ended ([SoundChain]: the bundled
 *   sound, else the system alarm sound). A bundled sound rises by its ramp; a snoozed or late ring rises from the start too.
 *   `USAGE_ALARM`, the alarm volume as it is (never changed), no silent loop.
 * - A partial wake lock for as long as the latest ring may last; the screen turned off with the power button restarts the
 *   vibration (Android 10–12L cancel it then).
 */
class RingPlayer(private val context: Context, private val sounds: BundledSounds, private val log: EngineLog) {
    private val handler = Handler(Looper.getMainLooper())
    private val audio: AudioManager = context.getSystemService(AudioManager::class.java)
    private val vibrator: Vibrator =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) context.getSystemService(VibratorManager::class.java).defaultVibrator
        else @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)

    private var rings: List<Ring> = emptyList()
    private var player: MediaPlayer? = null
    private var sound = Haptics.Sound.SILENT
    private var focus: AudioFocusRequest? = null
    private var holdsFocus = false
    private var attempts = 0
    private var waitingForCall = false
    private var haptics = Haptics.Kind.NONE
    private var ramp = VolumeRamp.NONE
    private var rampStart = 0L
    private var wake: PowerManager.WakeLock? = null
    private var screenOff: BroadcastReceiver? = null

    /** What rings now (those the service sounds, oldest first); empty stops everything. */
    fun update(now: List<Ring>) {
        rings = now
        if (now.isEmpty()) {
            stop()
            return
        }
        holdWakeLock(now.maxOf { it.until })
        watchScreenOff()
        val withSound = now.firstOrNull { it.mode != RingMode.VIBRATE_ONLY }
        val starting = withSound != null && player == null && sound != Haptics.Sound.STARTING
        when {
            withSound == null -> stopAudio()
            starting -> {
                // The sound is on its way: a sound-only ring does not vibrate meanwhile.
                sound = Haptics.Sound.STARTING
                attempts = 0
            }
        }
        // Vibration first (ADR 0016), then audio focus and the player: neither holds it back.
        applyHaptics()
        if (starting) askFocus(checkNotNull(withSound))
    }

    /** The ringing screen came to the front: sound that went on without focus asks for it again (not during a call). */
    fun screenShown() {
        val request = focus ?: return
        if (player == null || holdsFocus || inCall()) return
        holdsFocus = audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        log.event(if (holdsFocus) "AUDIO_FOCUS_REGAINED" else "AUDIO_FOCUS_DENIED_VISIBLE")
    }

    fun stop() {
        handler.removeCallbacksAndMessages(null)
        stopAudio()
        if (haptics != Haptics.Kind.NONE) vibrator.cancel()
        haptics = Haptics.Kind.NONE
        screenOff?.let { runCatching { context.unregisterReceiver(it) } }
        screenOff = null
        wake?.takeIf { it.isHeld }?.release()
        rings = emptyList()
    }

    private fun askFocus(ring: Ring) {
        if (sound != Haptics.Sound.STARTING || rings.none { it.mode != RingMode.VIBRATE_ONLY }) return
        if (inCall()) {
            // No alarm into a call: it waits, vibrating, and starts once the call ended.
            if (!waitingForCall) log.event("AUDIO_WAITS_FOR_CALL", "occurrenceId" to ring.occurrenceId)
            waitingForCall = true
            applyHaptics()
            handler.postDelayed({ askFocus(ring) }, Focus.CALL_CHECK_MS)
            return
        }
        waitingForCall = false
        val request = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(ALARM_AUDIO)
            .setOnAudioFocusChangeListener { log.event("AUDIO_FOCUS_CHANGE", "value" to it) }
            .build()
            .also { focus = it }
        holdsFocus = audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        attempts++
        if (!holdsFocus && attempts < Focus.ATTEMPTS) {
            handler.postDelayed({ askFocus(ring) }, Focus.RETRY_MS)
            return
        }
        log.event(if (holdsFocus) "AUDIO_FOCUS_GRANTED" else "AUDIO_FOCUS_DENIED", "attempts" to attempts)
        play(ring)
    }

    private fun play(ring: Ring) {
        val system = RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_ALARM)
        for (source in SoundChain.of(ring.soundId, hasSystemAlarmSound = system != null)) {
            val uri = when (source) {
                is SoundSource.Bundled -> sounds.uri(source.id)
                SoundSource.System -> system
            } ?: continue
            val prepared = MediaPlayer()
            try {
                prepared.setAudioAttributes(ALARM_AUDIO)
                prepared.setDataSource(context, uri)
                prepared.isLooping = true
                prepared.prepare()
                ramp = if (source is SoundSource.Bundled) sounds.ramp(source.id) else VolumeRamp.NONE
                ramp.gainAt(0.0).let { prepared.setVolume(it, it) }
                prepared.start()
            } catch (error: Exception) {
                log.event("AUDIO_SOURCE_FAILED", "source" to source.label, "error" to error.javaClass.simpleName)
                prepared.release()
                continue
            }
            player = prepared
            sound = Haptics.Sound.PLAYING
            rampStart = SystemClock.elapsedRealtime()
            if (ramp.seconds > 0) handler.postDelayed(rampStep, RAMP_STEP_MS)
            log.event(
                "AUDIO_STARTED", "occurrenceId" to ring.occurrenceId, "source" to source.label, "sound" to ring.soundId,
                "ramp" to ramp.seconds, "focus" to holdsFocus, "lateMs" to Duration.between(ring.plannedAt, Instant.now()).toMillis(),
            )
            applyHaptics()
            return
        }
        sound = Haptics.Sound.SILENT
        log.event("AUDIO_FAILED", "occurrenceId" to ring.occurrenceId, "sound" to ring.soundId)
        applyHaptics()
    }

    private val rampStep = object : Runnable {
        override fun run() {
            val playing = player ?: return
            val elapsed = (SystemClock.elapsedRealtime() - rampStart) / 1000.0
            ramp.gainAt(elapsed).let { playing.setVolume(it, it) }
            if (elapsed < ramp.seconds) handler.postDelayed(this, RAMP_STEP_MS)
        }
    }

    private fun stopAudio() {
        handler.removeCallbacks(rampStep)
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        focus?.let { audio.abandonAudioFocusRequest(it) }
        holdsFocus = false
        waitingForCall = false
        sound = Haptics.Sound.SILENT
    }

    private fun applyHaptics() {
        val next = Haptics.of(rings.map { it.mode }, inCall(), audio.getStreamVolume(AudioManager.STREAM_ALARM), sound)
        if (next == haptics) return
        vibrator.cancel()
        haptics = next
        if (next != Haptics.Kind.NONE) vibrate()
        log.event("VIBRATION", "kind" to next.name, "rings" to rings.size)
    }

    private fun vibrate() {
        val effect = VibrationEffect.createWaveform(if (haptics == Haptics.Kind.CALL) Haptics.CALL_PATTERN else Haptics.ALARM_PATTERN, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(effect, ALARM_AUDIO)
        }
    }

    private fun watchScreenOff() {
        if (screenOff != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != Intent.ACTION_SCREEN_OFF || haptics == Haptics.Kind.NONE) return
                // Past the system's own cancel at screen off, a short gap in the waveform.
                handler.postDelayed({
                    if (haptics != Haptics.Kind.NONE) {
                        vibrate()
                        log.event("VIBRATION_RESTARTED", "reason" to "SCREEN_OFF", "sdk" to Build.VERSION.SDK_INT)
                    }
                }, SCREEN_OFF_RESTART_MS)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, IntentFilter(Intent.ACTION_SCREEN_OFF), Context.RECEIVER_NOT_EXPORTED)
        } else {
            context.registerReceiver(receiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
        }
        screenOff = receiver
    }

    private fun holdWakeLock(until: Instant) {
        val lock = wake ?: context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "larmu:ringing")
            .apply { setReferenceCounted(false) }
            .also { wake = it }
        lock.acquire(Duration.between(Instant.now(), until).toMillis().coerceAtLeast(0) + WAKE_MARGIN_MS)
    }

    private fun inCall(): Boolean = audio.mode == AudioManager.MODE_IN_CALL || audio.mode == AudioManager.MODE_IN_COMMUNICATION

    private val SoundSource.label: String get() = if (this is SoundSource.Bundled) "bundled" else "system"

    private companion object {
        const val RAMP_STEP_MS = 250L
        const val SCREEN_OFF_RESTART_MS = 400L
        const val WAKE_MARGIN_MS = 5_000L

        val ALARM_AUDIO: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
    }
}
