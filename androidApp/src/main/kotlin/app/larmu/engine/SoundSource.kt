package app.larmu.engine

import app.larmu.R
import app.larmu.shared.domain.AlarmSound

/**
 * What the ringing service tries to play, in order (docs/sound-plan.md 6): pure, so the order is tested without a device.
 *
 * - This phone's own sound for the alarm ([RingRequest.deviceSoundUri], only while the user is unlocked): it, then the fallback
 *   (user decision: wind chimes, never the participation's sound), then the phone's alarm sound.
 * - `system_default`: the phone's alarm sound, then the fallback.
 * - A bundled sound: it, then the phone's alarm sound, then the fallback.
 * - An id this version does not know: the fallback first.
 * Only bundled sounds get louder over their ramp; the phone's sounds start as they are.
 */
object SoundSource {
    sealed interface Source {
        val label: String
        data class Device(val uri: String) : Source { override val label get() = "device" }
        data object System : Source { override val label get() = "system" }
        data class Bundled(val id: String) : Source { override val label get() = "bundled" }
    }

    fun chain(sound: String, deviceSoundUri: String?, hasSystemAlarmSound: Boolean): List<Source> {
        val fallback = Source.Bundled(AlarmSound.FALLBACK)
        val system = if (hasSystemAlarmSound) listOf(Source.System) else emptyList()
        val list = when {
            deviceSoundUri != null -> listOf(Source.Device(deviceSoundUri), fallback) + system
            else -> when (val p = AlarmSound.resolve(sound, hasSystemAlarmSound)) {
                AlarmSound.Playable.System -> system + fallback
                is AlarmSound.Playable.Bundled -> listOf(Source.Bundled(p.id)) + system + fallback
            }
        }
        return list.distinct()
    }

    fun ramp(source: Source): AlarmSound.Ramp = if (source is Source.Bundled) AlarmSound.ramp(source.id) else AlarmSound.Ramp.NONE

    /** The raw resource of a bundled sound (generated from ui-contract/sound by the build, androidApp/build.gradle.kts). */
    fun rawRes(id: String): Int = when (id) {
        "larmu_wind_chimes" -> R.raw.larmu_wind_chimes
        "larmu_pendulum_clock" -> R.raw.larmu_pendulum_clock
        "larmu_wind_up_clock" -> R.raw.larmu_wind_up_clock
        "larmu_electronic_alarm" -> R.raw.larmu_electronic_alarm
        "larmu_dawn_birds" -> R.raw.larmu_dawn_birds
        "larmu_blackbird" -> R.raw.larmu_blackbird
        "larmu_steel_drum" -> R.raw.larmu_steel_drum
        else -> R.raw.larmu_wind_chimes
    }
}
