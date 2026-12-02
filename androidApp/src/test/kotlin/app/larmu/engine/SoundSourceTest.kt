package app.larmu.engine

import app.larmu.shared.domain.AlarmSound
import kotlin.test.Test
import kotlin.test.assertEquals

/** What the Android ringing service tries to play, in order (docs/sound-plan.md 6; split from SoundEngineTest at the M10 merge). */
class SoundSourceTest {
    @Test fun theSourceOrder() {
        val fallback = SoundSource.Source.Bundled(AlarmSound.FALLBACK)
        assertEquals(listOf(SoundSource.Source.Bundled("larmu_blackbird"), SoundSource.Source.System, fallback),
            SoundSource.chain("larmu_blackbird", null, hasSystemAlarmSound = true))
        assertEquals(listOf(SoundSource.Source.System, fallback), SoundSource.chain(AlarmSound.SYSTEM_DEFAULT, null, true))
        assertEquals(listOf(fallback), SoundSource.chain(AlarmSound.SYSTEM_DEFAULT, null, false))
        assertEquals(listOf(fallback, SoundSource.Source.System), SoundSource.chain("larmu_rain", null, true), "an unknown id: the fallback first")
        assertEquals(listOf(SoundSource.Source.Device("content://x"), fallback, SoundSource.Source.System),
            SoundSource.chain("larmu_blackbird", "content://x", true), "its own sound, then the fallback, never the participation's")
        assertEquals(listOf(fallback, SoundSource.Source.System), SoundSource.chain(AlarmSound.FALLBACK, null, true), "no repeat")
        assertEquals(AlarmSound.ramp("larmu_steel_drum"), SoundSource.ramp(SoundSource.Source.Bundled("larmu_steel_drum")))
        assertEquals(AlarmSound.Ramp.NONE, SoundSource.ramp(SoundSource.Source.System), "the phone's sounds start as they are")
        assertEquals(AlarmSound.BUNDLED.size, AlarmSound.BUNDLED.map(SoundSource::rawRes).toSet().size, "a raw resource per sound")
    }
}
