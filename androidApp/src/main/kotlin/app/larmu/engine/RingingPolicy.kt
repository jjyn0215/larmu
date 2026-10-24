package app.larmu.engine

import android.content.pm.ServiceInfo

/**
 * How this device rings (PRD 3.1 기기별 소리/진동). The names are stored in the ledger, the Direct Boot copy and ring intents, so they
 * do not change: [SOUND] is sound with vibration, [SOUND_ONLY] sound without vibration (2026-10-24 사용자 결정 소리만).
 */
enum class RingingMode(val sound: Boolean, val vibration: Boolean) {
    VIBRATE_ONLY(sound = false, vibration = true),
    SOUND(sound = true, vibration = true),
    SOUND_ONLY(sound = true, vibration = false),
}

/** Foreground service type for startForeground; [limitation] only labels forced (non-policy) experiments. */
data class FgsPlan(val type: Int, val playsAudio: Boolean, val limitation: String? = null)

/**
 * PRD 5.2/6.3.4 FGS contract as a pure function so it is unit-tested per API level.
 * API34+: vibration-only uses systemExempted; real audio (sound with vibration, sound only) adds mediaPlayback.
 * API29~33: never pass a type the platform does not know.
 * Without the exact-alarm permission there is no FGS at all (M0 redroid spike, API35): an inexact
 * alarm does not lift the background FGS-start restriction (even mediaPlayback is rejected with
 * ForegroundServiceStartNotAllowedException) and systemExempted is ineligible. The caller shows a
 * limited alarm notification instead of faking audio. Below API31 exact is always allowed.
 */
object RingingPolicy {
    const val TYPE_NONE = 0
    private const val API_34 = 34

    fun fgsPlan(sdkInt: Int, mode: RingingMode, exactAlarmAllowed: Boolean): FgsPlan? {
        val sound = mode.sound
        val media = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        val exempted = ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED
        return when {
            !exactAlarmAllowed -> null
            sdkInt < API_34 -> FgsPlan(if (sound) media else TYPE_NONE, sound)
            else -> FgsPlan(if (sound) exempted or media else exempted, sound)
        }
    }
}
