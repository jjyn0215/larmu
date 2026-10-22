package app.larmu.engine

import android.content.pm.ServiceInfo

enum class RingingMode { VIBRATE_ONLY, SOUND }

/** Foreground service type for startForeground; [limitation] only labels forced (non-policy) experiments. */
data class FgsPlan(val type: Int, val playsAudio: Boolean, val limitation: String? = null)

/**
 * PRD 5.2/6.3.4 FGS contract as a pure function so it is unit-tested per API level.
 * API34+: vibration-only uses systemExempted; real audio adds mediaPlayback.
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
        val sound = mode == RingingMode.SOUND
        val media = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        val exempted = ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED
        return when {
            !exactAlarmAllowed -> null
            sdkInt < API_34 -> FgsPlan(if (sound) media else TYPE_NONE, sound)
            else -> FgsPlan(if (sound) exempted or media else exempted, sound)
        }
    }
}
