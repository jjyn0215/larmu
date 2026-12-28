package app.larmu.core.alarm.ring

import android.content.pm.ServiceInfo
import app.larmu.core.data.RingMode
import app.larmu.core.logic.sound.AlarmSounds
import app.larmu.core.logic.sound.Plays
import kotlin.math.min
import kotlin.math.pow

/** The ringing service's foreground service type (PRD 5.2, ADR 0016), by API level and whether a ring plays sound. */
object FgsTypes {
    private const val API_34 = 34

    /**
     * API 34+: `systemExempted` (an app with the exact permission keeping an alarm going), with `mediaPlayback` when it plays
     * sound. API 29–33 know neither need nor `systemExempted`: `mediaPlayback` for sound, none for vibration only.
     */
    fun of(sdkInt: Int, sound: Boolean): Int = when {
        sdkInt >= API_34 && sound -> ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        sdkInt >= API_34 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED
        sound -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        else -> ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE
    }
}

/** Where a ring's sound comes from: a bundled sound (`res/raw/<id>`) or the system alarm sound. */
sealed interface SoundSource {
    data class Bundled(val id: String) : SoundSource
    data object System : SoundSource
}

/** What is tried, in order, to play an alarm's sound (docs/sound-plan.md 6): the first that plays is used. */
object SoundChain {
    /**
     * A bundled id: it, then the system alarm sound. `system_default`: the system alarm sound, then the default bundled one. Any
     * other id (a newer app's): the fallback bundled sound, then the system's ([AlarmSounds.resolve], SPEC.md 6.1).
     */
    fun of(soundId: String, hasSystemAlarmSound: Boolean): List<SoundSource> {
        val first = when (val plays = AlarmSounds.resolve(soundId, hasSystemAlarmSound)) {
            Plays.System -> SoundSource.System
            is Plays.Bundled -> SoundSource.Bundled(plays.id)
        }
        val then = when (first) {
            SoundSource.System -> SoundSource.Bundled(AlarmSounds.DEFAULT)
            is SoundSource.Bundled -> SoundSource.System.takeIf { hasSystemAlarmSound }
        }
        return listOfNotNull(first, then)
    }
}

/**
 * A bundled sound's rise (ui-contract/sound/manifest.json `ramp`): linear in dB from [fromDb] to 0 dB over [seconds], as a gain
 * of the player's volume inside the alarm volume (which is never changed). 0 seconds: none.
 */
data class VolumeRamp(val seconds: Double, val fromDb: Double) {
    fun gainAt(elapsedSeconds: Double): Float {
        if (seconds <= 0.0) return 1f
        val db = fromDb * (1.0 - min(1.0, elapsedSeconds.coerceAtLeast(0.0) / seconds))
        return 10.0.pow(db / 20.0).toFloat()
    }

    companion object {
        val NONE = VolumeRamp(0.0, 0.0)
    }
}

/**
 * What the ringing service vibrates (ADR 0016, docs/sound-plan.md 9). A ring with vibration in its mode vibrates. Sound only
 * has none of its own, so while its sound cannot be heard vibration stands in: in a call (the alarm waits for its end, with a
 * short pattern), at alarm volume 0, or when nothing plays. While the first focus attempts run nothing stands in yet.
 */
object Haptics {
    enum class Kind { NONE, ALARM, CALL }

    enum class Sound { STARTING, PLAYING, SILENT }

    fun of(modes: Collection<RingMode>, inCall: Boolean, alarmVolume: Int, sound: Sound): Kind = when {
        modes.any { it != RingMode.SOUND_ONLY } -> Kind.ALARM
        modes.isEmpty() -> Kind.NONE
        inCall -> Kind.CALL
        alarmVolume <= 0 || sound == Sound.SILENT -> Kind.ALARM
        else -> Kind.NONE
    }

    /** 0.8 s on, 0.6 s off. */
    val ALARM_PATTERN = longArrayOf(0, 800, 600)

    /** A short pulse every two seconds while a call holds the sound back. */
    val CALL_PATTERN = longArrayOf(0, 200, 1800)
}

/** Audio focus (ADR 0016): asked again every [RETRY_MS] for [ATTEMPTS] attempts (3 s), then the sound plays without it. */
object Focus {
    const val ATTEMPTS = 30
    const val RETRY_MS = 100L

    /** While a call goes on the sound waits, checked this often. */
    const val CALL_CHECK_MS = 2_000L
}
