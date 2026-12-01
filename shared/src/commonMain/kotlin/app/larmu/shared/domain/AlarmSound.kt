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

    /**
     * How a bundled sound gets louder when it starts to ring (applied by the player, never baked into the file): from [Ramp.fromDb]
     * to full over [Ramp.seconds], linear in dB. [Ramp.NONE] for the phone's sounds and the ones that start at full (clock, beeps).
     * The same values as `ui-contract/sound/manifest.json` (SoundManifestTest).
     */
    fun ramp(id: String): Ramp = RAMPS[id] ?: Ramp.NONE

    private val RAMPS: Map<String, Ramp> = mapOf(
        WIND_CHIMES to Ramp(20, -30.0), "larmu_pendulum_clock" to Ramp(20, -30.0), "larmu_wind_up_clock" to Ramp.NONE,
        "larmu_electronic_alarm" to Ramp.NONE, "larmu_dawn_birds" to Ramp(10, -20.0), "larmu_blackbird" to Ramp(10, -20.0),
        "larmu_steel_drum" to Ramp(20, -30.0),
    )

    data class Ramp(val seconds: Int, val fromDb: Double) {
        /** The gain (0..1] [atSeconds] after the start. */
        fun gainAt(atSeconds: Double): Double =
            if (seconds <= 0 || atSeconds >= seconds) 1.0 else kotlin.math.exp(fromDb * (1.0 - maxOf(atSeconds, 0.0) / seconds) / 20.0 * kotlin.math.ln(10.0))

        companion object {
            val NONE = Ramp(0, 0.0)
        }
    }

    /**
     * Who made a bundled sound and under which license, for the open source licenses screen (docs/sound-plan.md 1.3). All CC0: no
     * credit is required, it is given anyway. The same values as `ui-contract/sound/manifest.json` `credit` (SoundManifestTest).
     */
    fun credit(id: String): Credit? = CREDITS[id]

    data class Credit(val author: String, val site: String, val siteUrl: String, val url: String, val license: String)

    private val CREDITS: Map<String, Credit> = mapOf(
        "larmu_wind_chimes" to Credit("Pierre SIBANARCO", "BigSoundBank", "https://bigsoundbank.com", "https://bigsoundbank.com/cluster-chimes-1-s2687.html", "CC0-1.0"),
        "larmu_pendulum_clock" to Credit("Joseph SARDIN & Axeline T.", "BigSoundBank", "https://bigsoundbank.com", "https://bigsoundbank.com/12-pendulum-chimes-s3362.html", "CC0-1.0"),
        "larmu_wind_up_clock" to Credit("Joseph SARDIN", "BigSoundBank", "https://bigsoundbank.com", "https://bigsoundbank.com/mechanical-alarm-clock-ringtone-11-s2814.html", "CC0-1.0"),
        "larmu_electronic_alarm" to Credit("Joseph SARDIN", "BigSoundBank", "https://bigsoundbank.com", "https://bigsoundbank.com/electronic-alarm-buzzer-1-s0035.html", "CC0-1.0"),
        "larmu_dawn_birds" to Credit("Joseph SARDIN", "BigSoundBank", "https://bigsoundbank.com", "https://bigsoundbank.com/birds-waking-4-s1906.html", "CC0-1.0"),
        "larmu_blackbird" to Credit("Le tiroir du fond", "BigSoundBank", "https://bigsoundbank.com", "https://bigsoundbank.com/common-blackbird-30-s3503.html", "CC0-1.0"),
        "larmu_steel_drum" to Credit("Kenney Vleugels (Kenney.nl)", "Kenney", "https://kenney.nl", "https://kenney.nl/assets/music-jingles", "CC0-1.0"),
    )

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
