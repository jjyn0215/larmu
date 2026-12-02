package app.larmu.engine

import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.LocalConsent
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.WeekdaySet
import app.larmu.sync.AccountChange
import app.larmu.sync.ServerAlarm
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 2026-12-02 S24+ 보고 "울림 방식을 진동으로 해도 소리와 진동이 같이 남": what the editor shows as this device's 울림 방식 is what the
 * ring gets, on every way an alarm comes to ring here — this install's, a new one moved to the account (its answer first or the
 * sync first), the account's edited here and its binding again, a group's, and before the first unlock (the Direct Boot copy).
 */
class RingingModeFlowTest {
    private val seoul = TimeZone.of("Asia/Seoul")
    private fun kst(text: String): Instant = LocalDateTime.parse(text).toInstant(seoul)
    private val rig = EngineRig(kst("2026-10-20T06:00"))
    private val user = "00000000-0000-4000-8000-0000000000aa"
    private val device = "00000000-0000-4000-8000-0000000000d1"
    private val ns = EngineCore.accountNs(user)
    private val daily = ScheduleRule(LocalTime(7, 0), WeekdaySet.EVERY_DAY, "Asia/Seoul", LocalDate(2026, 10, 20))
    private val vibrate = RingingMode.VIBRATE_ONLY
    private var events = 0

    @AfterTest fun close() = rig.close()

    private fun signedIn() = assertTrue(rig.core.signIn(user, "android-1", 1, device))
    private fun importRow() = rig.ledger.due(ns, rig.clock.now + kotlin.time.Duration.parse("1h")).single { it.kind == "IMPORT" }
    private fun occ(alarm: String, local: String) = OccurrenceId.of(alarm, 1, kst(local))
    private fun eventId() = "11111111-1111-4111-8111-%012d".format(++events)
    private fun server(id: String, title: String, revision: Long = 1) =
        AlarmDefinition(id, AlarmScope.PERSONAL, user, null, title, revision, ScheduleVersion(1, kst("2026-10-20T06:00"), daily))
    private fun upserted(definition: AlarmDefinition, binding: Long) = AccountChange.AlarmUpserted(ServerAlarm(definition,
        participation = Participation(definition.id, user, true, 1, null), ringsHere = true, bindingRevision = binding))

    /** Today's 07:00 of [alarm] triggers; the request the ringing port got. */
    private fun ringAtSeven(alarm: String): RingRequest {
        rig.advance(kst("2026-10-20T07:00") - rig.clock.now)
        val today = occ(alarm, "2026-10-20T07:00")
        rig.os.armed.remove(today)
        rig.core.onTrigger(today, TriggerKind.PLANNED)
        return rig.ringing.active.getValue(today)
    }

    @Test fun thisInstallsAlarm() {
        val id = rig.core.saveLocalAlarm(null, EngineCore.NewAlarm("Run", daily, vibrate))!!
        assertEquals(vibrate, rig.core.localAlarm(id)!!.mode)
        assertTrue(rig.de.snapshot.entries.all { it.mode == vibrate })
        assertEquals(vibrate, ringAtSeven(id).mode)
    }

    @Test fun aNewAlarmSignedInMovedByTheImportsAnswer() {
        signedIn()
        val id = rig.core.saveLocalAlarm(null, EngineCore.NewAlarm("Run", daily, vibrate))!!
        assertTrue(rig.core.importAnswered(user, importRow().id, listOf(id to (id to 1L))))
        assertEquals(vibrate, rig.core.localAlarm(id)!!.mode)
        assertEquals(vibrate, ringAtSeven(id).mode)
    }

    @Test fun aNewAlarmSignedInMovedByTheSyncWithItsBinding() {
        signedIn()
        val id = rig.core.saveLocalAlarm(null, EngineCore.NewAlarm("Run", daily, vibrate))!!
        rig.core.applyAccountChange(user, eventId(), upserted(server(id, "Run"), binding = 1))
        assertEquals(vibrate, rig.core.localAlarm(id)!!.mode)
        assertEquals(vibrate, ringAtSeven(id).mode)
    }

    @Test fun theAccountsAlarmEditedHereAndItsBindingAgain() {
        signedIn()
        val id = "8c9e6679-7425-40de-944b-e07fc1f90ae8"
        rig.core.applyAccountChange(user, eventId(), upserted(server(id, "Web"), binding = 1))
        assertEquals(RingingMode.SOUND, rig.core.localAlarm(id)!!.mode, "never chosen here: sound with vibration")
        assertNotNull(rig.core.saveLocalAlarm(id, EngineCore.NewAlarm("Web", daily, vibrate)))
        assertEquals(vibrate, rig.core.localAlarm(id)!!.mode)
        // Another device or the web changed it, and where it rings came again: how it rings here stays.
        rig.core.applyAccountChange(user, eventId(), upserted(server(id, "Web 2", revision = 2), binding = 2))
        assertEquals(vibrate, rig.core.localAlarm(id)!!.mode)
        assertEquals(vibrate, ringAtSeven(id).mode)
    }

    @Test fun aGroupAlarm() {
        val s = rig.session()
        val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
        val group = AlarmDefinition(alarm, AlarmScope.GROUP, null, "99999999-9999-4999-8999-999999999999", "Study", 1, ScheduleVersion(1, kst("2026-10-01T00:00"), daily))
        rig.ledger.applyAlarmUpsert(s.ns, "e1", group)
        rig.ledger.saveConsent(s.ns, LocalConsent(Participation(alarm, s.userId, true, 2, 3)))
        rig.core.reconcileAll("SYNC")
        assertTrue(rig.core.saveGroupSettings(alarm, vibrate, emptySet()))
        assertEquals(vibrate, rig.core.groupAlarm(alarm)!!.mode)
        assertTrue(rig.de.snapshot.entries.all { it.mode == vibrate }, "the Direct Boot copy follows")
        assertEquals(vibrate, ringAtSeven(alarm).mode)
    }

    @Test fun beforeTheFirstUnlock() {
        val id = rig.core.saveLocalAlarm(null, EngineCore.NewAlarm("Run", daily, RingingMode.SOUND))!!
        assertNotNull(rig.core.saveLocalAlarm(id, EngineCore.NewAlarm("Run", daily, vibrate)), "only how it rings changes")
        assertTrue(rig.de.snapshot.entries.isNotEmpty() && rig.de.snapshot.entries.all { it.mode == vibrate }, "the Direct Boot copy follows")
        rig.reboot()
        rig.env.unlocked = false
        rig.core.directBootReconcile("LOCKED_BOOT_COMPLETED", null)
        rig.advance(kst("2026-10-20T07:00") - rig.clock.now)
        val today = occ(id, "2026-10-20T07:00")
        rig.core.directBootReconcile("TRIGGER", triggered = today)
        assertEquals(vibrate, rig.ringing.active.getValue(today).mode)
    }
}
