package app.larmu.shared.domain

/**
 * Which sound an alarm rings with (docs/sound-plan.md, user decision 2026-12-01). A person's choice per alarm, kept in their
 * [Participation] like the snooze length: the same on all their devices, each group member choosing their own.
 *
 * Values are plain ids: [SYSTEM_DEFAULT] (the phone's alarm sound, Android only; elsewhere the fallback plays) or one of
 * [BUNDLED], the CC0 recordings in `ui-contract/sound/` (one WAV per id, `manifest.json` lists the same ids). An id this
 * version does not know (added by a newer one) is kept as it is and rings as [FALLBACK]; only the server refuses unknown ids
 * on a write. A device may also hold a sound of its own for one alarm (Android's system picker); that never reaches here.
 */
object AlarmSound {
    const val SYSTEM_DEFAULT = "system_default"
    const val WIND_CHIMES = "larmu_wind_chimes"

    /** New alarms and new participations. */
    const val DEFAULT = WIND_CHIMES

    /** What rings when the chosen sound cannot (unknown id, the phone's sound unavailable or not on this platform). */
    const val FALLBACK = WIND_CHIMES

    /** The bundled sounds, in the order the sound sheet lists them. */
    val BUNDLED: List<String> = listOf(
        WIND_CHIMES, "larmu_pendulum_clock", "larmu_wind_up_clock", "larmu_electronic_alarm", "larmu_dawn_birds", "larmu_blackbird", "larmu_steel_drum",
    )

    /** What a write may set. */
    val KNOWN: Set<String> = setOf(SYSTEM_DEFAULT) + BUNDLED

    private const val MAX_LENGTH = 64

    fun isKnown(id: String): Boolean = id in KNOWN

    /** Any id this or a later version could send: lower-case letters, digits and `_`, 1 to 64 characters. */
    fun isWellFormed(id: String): Boolean = id.length in 1..MAX_LENGTH && id.all { it in 'a'..'z' || it in '0'..'9' || it == '_' }

    /** What to play for [id] on a platform that has ([hasSystemAlarmSound]) or lacks a system alarm sound. */
    fun resolve(id: String, hasSystemAlarmSound: Boolean): Playable = when {
        id == SYSTEM_DEFAULT && hasSystemAlarmSound -> Playable.System
        id in BUNDLED -> Playable.Bundled(id)
        else -> Playable.Bundled(FALLBACK)
    }

    /** Classpath resource of a bundled sound for JVM players (desktop): `sounds/<id>.wav`. */
    fun resourcePath(id: String): String {
        require(id in BUNDLED) { "not a bundled sound: $id" }
        return "sounds/$id.wav"
    }

    sealed interface Playable {
        /** The platform's own alarm sound (Android `RingtoneManager.TYPE_ALARM`). */
        data object System : Playable

        /** A bundled sound by id; always one of [BUNDLED]. */
        data class Bundled(val id: String) : Playable
    }
}
