package app.larmu.engine

import app.larmu.shared.domain.AlarmSound
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.WeekdaySet
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant

/**
 * docs/sound-plan.md 6: what the ringing service is asked to play. The sound chosen in the editor rings (a local alarm at once),
 * this phone's own sound goes first while CE is readable, and before the first unlock the Direct Boot copy rings the fallback for
 * an alarm with one (the copy never holds its URI). The source order itself is [SoundSource.chain].
 */
class SoundEngineTest {
    private val seoul = TimeZone.of("Asia/Seoul")
    private fun kst(text: String): Instant = LocalDateTime.parse(text).toInstant(seoul)
    private val rig = EngineRig(kst("2026-10-20T06:00"))
    private val daily = ScheduleRule(LocalTime(7, 0), WeekdaySet.EVERY_DAY, "Asia/Seoul", LocalDate(2026, 10, 20))

    @AfterTest fun close() = rig.close()

    private fun occ(alarmId: String, local: String) = OccurrenceId.of(alarmId, 1, kst(local))
    private fun ringAt(alarmId: String, local: String): RingRequest {
        val id = occ(alarmId, local)
        rig.advance(kst(local) + 2.seconds - rig.clock.now)
        rig.os.armed.remove(id)
        rig.core.onTrigger(id, TriggerKind.PLANNED)
        return rig.ringing.started.last()
    }

    @Test fun theChosenSoundRingsAndAnEditChangesIt() {
        val alarm = assertNotNull(rig.core.createLocalAlarm(EngineCore.NewAlarm("Wake", daily, sound = "larmu_dawn_birds")))
        assertEquals("larmu_dawn_birds", rig.core.localAlarm(alarm)!!.sound)
        val first = ringAt(alarm, "2026-10-20T07:00")
        assertEquals("larmu_dawn_birds", first.sound)
        assertNull(first.deviceSoundUri)

        assertEquals(alarm, rig.core.saveLocalAlarm(alarm, EngineCore.NewAlarm("Wake", daily, sound = "larmu_steel_drum")))
        assertEquals("larmu_steel_drum", rig.core.localAlarm(alarm)!!.sound)
        assertEquals(null, rig.core.saveLocalAlarm(alarm, EngineCore.NewAlarm("Wake", daily, sound = "larmu_rain")), "only known sounds")
        assertEquals("larmu_steel_drum", ringAt(alarm, "2026-10-21T07:00").sound)
    }

    @Test fun thisPhonesOwnSoundRingsFirstOnlyWhileUnlocked() {
        val alarm = assertNotNull(rig.core.createLocalAlarm(EngineCore.NewAlarm("Wake", daily, sound = "larmu_blackbird")))
        val s = rig.session()
        rig.ledger.setDeviceSound(s.ns, alarm, "content://media/internal/audio/media/42", "Cesium")
        rig.core.reconcileAll("TEST") // the Direct Boot copy learns there is one (never its URI)
        val entry = assertNotNull(rig.de.snapshot.entry(occ(alarm, "2026-10-20T07:00")))
        assertEquals(true, entry.deviceSound)
        assertEquals(AlarmSound.FALLBACK, entry.ringSound())
        assertEquals(false, DeSnapshot.CODEC.encodeToString(DeEntry.serializer(), entry).contains("content://"), "no URI in the DE copy")

        val ring = ringAt(alarm, "2026-10-20T07:00")
        assertEquals("content://media/internal/audio/media/42", ring.deviceSoundUri)
        assertEquals("larmu_blackbird", ring.sound)
    }

    /** Review 2026-12-02: an own sound marked missing rings the fallback, unlocked too (as the Direct Boot copy), its URI not tried. */
    @Test fun anOwnSoundMarkedMissingRingsTheFallback() {
        val alarm = assertNotNull(rig.core.createLocalAlarm(EngineCore.NewAlarm("Wake", daily, sound = "larmu_blackbird")))
        rig.ledger.setDeviceSound(rig.session().ns, alarm, "content://media/internal/audio/media/42", "Cesium")
        rig.core.checkDeviceSounds { null }
        val ring = ringAt(alarm, "2026-10-20T07:00")
        assertEquals(AlarmSound.FALLBACK, ring.sound)
        assertNull(ring.deviceSoundUri)
    }

    /** Review 2026-12-02: a sound from a newer version is kept on a save that does not change it; choosing an unknown one is refused. */
    @Test fun aSoundFromANewerVersionIsKeptOnASave() {
        val alarm = assertNotNull(rig.core.createLocalAlarm(EngineCore.NewAlarm("Wake", daily)))
        val s = rig.session()
        val consent = rig.ledger.loadConsent(s.ns, alarm, s.userId)!!
        rig.ledger.saveConsent(s.ns, consent.copy(confirmed = consent.confirmed.copy(sound = "larmu_rain")))
        assertEquals(alarm, rig.core.saveLocalAlarm(alarm, EngineCore.NewAlarm("Wake up", daily, sound = "larmu_rain")))
        assertEquals("Wake up" to "larmu_rain", rig.core.localAlarm(alarm)!!.let { it.definition.title to it.sound })
        assertNull(rig.core.saveLocalAlarm(alarm, EngineCore.NewAlarm("Wake up", daily, sound = "larmu_thunder")), "not this version's to choose")
        assertNull(rig.core.saveLocalAlarm(alarm, EngineCore.NewAlarm("Wake up", daily, sound = "Larmu Rain!")), "not an id")
    }

    @Test fun beforeTheFirstUnlockTheCopyRingsTheFallbackForAnAlarmWithItsOwnSound() {
        val plain = assertNotNull(rig.core.createLocalAlarm(EngineCore.NewAlarm("Plain", daily, sound = "larmu_blackbird")))
        val own = assertNotNull(rig.core.createLocalAlarm(EngineCore.NewAlarm("Own", daily.copy(localTime = LocalTime(7, 5)), sound = "larmu_blackbird")))
        rig.ledger.setDeviceSound(rig.session().ns, own, "content://media/external/audio/media/9", "My song")
        rig.core.reconcileAll("TEST")
        rig.os.reboot()
        rig.env.unlocked = false
        rig.core.reconcileAll("LOCKED_BOOT_COMPLETED")
        val first = ringAt(plain, "2026-10-20T07:00")
        assertEquals("larmu_blackbird", first.sound, "the participation's sound from the copy")
        assertNull(first.deviceSoundUri)
        val second = ringAt(own, "2026-10-20T07:05")
        assertEquals(AlarmSound.FALLBACK, second.sound, "its own sound cannot be opened before unlock: the fallback")
        assertNull(second.deviceSoundUri)
    }

    @Test fun aCopyWrittenBeforeSoundsReadsAsTheDefault() {
        val old = """{"occurrenceId":"o","alarmId":"a","scheduleVersion":1,"plannedAtMs":0,"localDate":"2026-10-20","phase":"SCHEDULED",""" +
            """"mode":"SOUND","snoozeMinutes":5}"""
        val entry = DeSnapshot.CODEC.decodeFromString(DeEntry.serializer(), old)
        assertEquals(AlarmSound.DEFAULT, entry.ringSound())
    }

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
