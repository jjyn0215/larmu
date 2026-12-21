package app.larmu.core.logic.sound

/**
 * Alarm sound ids (shared/fixtures SPEC.md 6.1, docs/sound-plan.md). A write may set only a [isKnown] id; a device keeps any
 * [isWellFormed] one (a newer app's sound) and plays the [FALLBACK] for it.
 */
object AlarmSounds {
    const val DEFAULT = "larmu_wind_chimes"
    const val FALLBACK = "larmu_wind_chimes"
    const val SYSTEM_DEFAULT = "system_default"

    /** The bundled sounds, in the order the picker lists them. */
    val BUNDLED: List<String> = listOf(
        "larmu_wind_chimes", "larmu_pendulum_clock", "larmu_wind_up_clock", "larmu_electronic_alarm",
        "larmu_dawn_birds", "larmu_blackbird", "larmu_steel_drum",
    )

    private val WELL_FORMED = Regex("[a-z0-9_]{1,64}")

    fun isKnown(id: String): Boolean = id == SYSTEM_DEFAULT || id in BUNDLED

    fun isWellFormed(id: String): Boolean = WELL_FORMED.matches(id)

    /** What plays for [id]: the system alarm sound only when asked for and the device has one, a bundled id itself, else the fallback. */
    fun resolve(id: String, hasSystemAlarmSound: Boolean): Plays = when {
        id == SYSTEM_DEFAULT && hasSystemAlarmSound -> Plays.System
        id in BUNDLED -> Plays.Bundled(id)
        else -> Plays.Bundled(FALLBACK)
    }
}

sealed interface Plays {
    data object System : Plays
    data class Bundled(val id: String) : Plays
}
