package app.larmu.core.alarm

import android.content.pm.ServiceInfo
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.alarm.ring.BundledSounds
import app.larmu.core.alarm.ring.FgsTypes
import app.larmu.core.alarm.ring.Haptics
import app.larmu.core.alarm.ring.SoundChain
import app.larmu.core.alarm.ring.SoundSource
import app.larmu.core.alarm.ring.VolumeRamp
import app.larmu.core.data.RingMode
import app.larmu.core.logic.sound.AlarmSounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.abs

/** ADR 0016 and docs/sound-plan.md as the ringing service applies them. */
@RunWith(RobolectricTestRunner::class)
class RingPolicyTest {
    @Test
    fun theForegroundServiceTypeFollowsTheApiLevelAndTheSound() {
        val exempted = ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED
        val media = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        assertEquals(exempted or media, FgsTypes.of(34, sound = true))
        assertEquals(exempted, FgsTypes.of(36, sound = false))
        assertEquals(media, FgsTypes.of(33, sound = true))
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE, FgsTypes.of(29, sound = false))
    }

    @Test
    fun aSoundFallsBackToTheSystemAlarmSoundAndTheOtherWay() {
        assertEquals(listOf(SoundSource.Bundled("larmu_dawn_birds"), SoundSource.System), SoundChain.of("larmu_dawn_birds", hasSystemAlarmSound = true))
        assertEquals(listOf(SoundSource.Bundled("larmu_dawn_birds")), SoundChain.of("larmu_dawn_birds", hasSystemAlarmSound = false))
        assertEquals(listOf(SoundSource.System, SoundSource.Bundled(AlarmSounds.DEFAULT)), SoundChain.of(AlarmSounds.SYSTEM_DEFAULT, hasSystemAlarmSound = true))
        // No system alarm sound (some AOSP builds): the default bundled one.
        assertEquals(SoundSource.Bundled(AlarmSounds.DEFAULT), SoundChain.of(AlarmSounds.SYSTEM_DEFAULT, hasSystemAlarmSound = false).first())
        // A newer app's id this one does not know: a bundled sound all the same.
        assertEquals(SoundSource.Bundled::class, SoundChain.of("larmu_from_the_future", hasSystemAlarmSound = true).first()::class)
    }

    @Test
    fun aRampRisesLinearlyInDecibels() {
        val ramp = VolumeRamp(seconds = 20.0, fromDb = -30.0)
        assertClose(0.0316f, ramp.gainAt(0.0)) // -30 dB
        assertClose(0.0750f, ramp.gainAt(5.0)) // a quarter of the way: -22.5 dB
        assertClose(0.1778f, ramp.gainAt(10.0)) // half way: -15 dB
        assertEquals(1f, ramp.gainAt(20.0))
        assertEquals(1f, ramp.gainAt(60.0))
        assertEquals(1f, VolumeRamp.NONE.gainAt(0.0))
    }

    @Test
    fun soundOnlyVibratesOnlyWhileItsSoundCannotBeHeard() {
        assertEquals(Haptics.Kind.ALARM, Haptics.of(listOf(RingMode.SOUND), inCall = false, alarmVolume = 5, sound = Haptics.Sound.PLAYING))
        assertEquals(Haptics.Kind.ALARM, Haptics.of(listOf(RingMode.VIBRATE_ONLY), inCall = true, alarmVolume = 0, sound = Haptics.Sound.SILENT))
        val soundOnly = listOf(RingMode.SOUND_ONLY)
        assertEquals(Haptics.Kind.NONE, Haptics.of(soundOnly, inCall = false, alarmVolume = 5, sound = Haptics.Sound.PLAYING))
        assertEquals("while focus is asked for", Haptics.Kind.NONE, Haptics.of(soundOnly, inCall = false, alarmVolume = 5, sound = Haptics.Sound.STARTING))
        assertEquals(Haptics.Kind.CALL, Haptics.of(soundOnly, inCall = true, alarmVolume = 5, sound = Haptics.Sound.STARTING))
        assertEquals(Haptics.Kind.ALARM, Haptics.of(soundOnly, inCall = false, alarmVolume = 0, sound = Haptics.Sound.PLAYING))
        assertEquals(Haptics.Kind.ALARM, Haptics.of(soundOnly, inCall = false, alarmVolume = 5, sound = Haptics.Sound.SILENT))
        assertEquals("one ring with vibration vibrates for all", Haptics.Kind.ALARM, Haptics.of(soundOnly + RingMode.SOUND, inCall = true, alarmVolume = 5, sound = Haptics.Sound.PLAYING))
        assertEquals(Haptics.Kind.NONE, Haptics.of(emptyList(), inCall = false, alarmVolume = 0, sound = Haptics.Sound.SILENT))
    }

    @Test
    fun theBundledSoundsAreThoseOfTheContractWithTheirRamps() {
        val sounds = BundledSounds(ApplicationProvider.getApplicationContext())
        assertEquals(AlarmSounds.BUNDLED.toSet(), sounds.resources.keys)
        AlarmSounds.BUNDLED.forEach { assertNotNull(it, sounds.uri(it)) }
        assertEquals(VolumeRamp(20.0, -30.0), sounds.ramp("larmu_wind_chimes"))
        assertEquals(VolumeRamp(10.0, -20.0), sounds.ramp("larmu_dawn_birds"))
        assertEquals(VolumeRamp(0.0, 0.0), sounds.ramp("larmu_wind_up_clock"))
        assertEquals(VolumeRamp.NONE, sounds.ramp("larmu_unknown"))
    }

    private fun assertClose(expected: Float, actual: Float) {
        assert(abs(expected - actual) < 0.001f) { "expected $expected, was $actual" }
    }
}
