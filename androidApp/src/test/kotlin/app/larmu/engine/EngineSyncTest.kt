package app.larmu.engine

import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.MemberStatus
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.domain.Outcome
import app.larmu.shared.domain.OwnKind
import app.larmu.shared.domain.OwnState
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.WeekdaySet
import app.larmu.storage.RevocationKind
import app.larmu.storage.RevocationOutboxApi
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
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * I3-4: the account's state from the sync rings here — an alarm upserted or deleted, this user's participation and consent,
 * this device's binding — each through its own guard (newer only, a tombstone wins), in the account's namespace only. And this
 * device's receiving (FR-025): off, none of the account's alarms ring here (a current ring ends, not a dismissal); the local
 * alarms are not the switch's.
 */
@OptIn(RevocationOutboxApi::class)
class EngineSyncTest {
    private val seoul = TimeZone.of("Asia/Seoul")
    private fun kst(text: String): Instant = LocalDateTime.parse(text).toInstant(seoul)
    private val rig = EngineRig(kst("2026-10-20T06:00"))
    private val user = "00000000-0000-4000-8000-0000000000aa"
    private val other = "00000000-0000-4000-8000-0000000000bb"
    private val device = "00000000-0000-4000-8000-0000000000d1"
    private val ns = EngineCore.accountNs(user)
    private val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
    private val group = "99999999-9999-4999-8999-999999999999"
    private val atEight = ScheduleRule(LocalTime(8, 0), WeekdaySet.EVERY_DAY, "Asia/Seoul", LocalDate(2026, 10, 20))
    private val local = ScheduleRule(LocalTime(7, 0), WeekdaySet.EVERY_DAY, "Asia/Seoul", LocalDate(2026, 10, 20))
    private var events = 0

    @AfterTest fun close() = rig.close()

    private fun def(revision: Long, schedule: ScheduleVersion = ScheduleVersion(1, kst("2026-10-01T00:00"), atEight)) =
        AlarmDefinition(alarm, AlarmScope.GROUP, null, group, "Study", revision, schedule)
    private fun joined(revision: Long = 3, optedIn: Boolean = true, userId: String = user) =
        Participation(alarm, userId, optedIn, revision, 2, 5, ActionScope.SELF_DEVICES, ActionScope.SELF_DEVICES)
    private fun occ(local: String, version: Long = 1) = OccurrenceId.of(alarm, version, kst(local))
    private fun eventId() = "11111111-1111-4111-8111-%012d".format(++events)
    private fun apply(change: AccountChange, userId: String = user) = rig.core.applyAccountChange(userId, eventId(), change)
    private fun upsert(revision: Long, participation: Participation? = joined(), ringsHere: Boolean? = null, ownStates: List<Pair<String, OwnState>> = emptyList()) =
        apply(AccountChange.AlarmUpserted(ServerAlarm(def(revision), participation = participation, ringsHere = ringsHere, ownStates = ownStates, membershipEpoch = 2)))
    private fun groupArmed() = rig.os.armed.values.filter { it.first.alarmId == alarm }.map { it.first.occurrenceId }.toSet()
    private fun fire(occurrenceId: String) { rig.os.armed.remove(occurrenceId); rig.core.onTrigger(occurrenceId, TriggerKind.PLANNED) }

    private fun signedIn() = assertTrue(rig.core.signIn(user, "android-1", 1, device))

    @Test fun anUpsertedGroupAlarmRingsHereWithItsParticipation() {
        signedIn()
        assertEquals(Outcome.APPLIED, upsert(2))
        assertEquals(setOf(occ("2026-10-20T08:00"), occ("2026-10-21T08:00")), groupArmed())
        assertEquals("Study", rig.core.alarmSummaries()!!.single().definition.title)
        assertEquals(true, rig.ledger.loadConsent(ns, alarm, user)!!.confirmed.optedIn)
        // The same message again, an older one: nothing changes; a newer one moves the alarm.
        assertEquals(Outcome.DUPLICATE, upsert(2))
        assertEquals(Outcome.STALE, upsert(1))
        val nine = ScheduleVersion(2, kst("2026-10-20T06:00"), atEight.copy(localTime = LocalTime(9, 0)))
        assertEquals(Outcome.APPLIED, apply(AccountChange.AlarmUpserted(ServerAlarm(def(3, nine)))))
        assertEquals(setOf(occ("2026-10-20T09:00", 2), occ("2026-10-21T09:00", 2)), groupArmed(), "the new schedule, the old one's rings gone")
    }

    @Test fun aDeletionWinsAndAnOlderUpsertDoesNotBringItBack() {
        signedIn()
        upsert(2)
        assertEquals(Outcome.APPLIED, apply(AccountChange.AlarmDeleted(alarm, 3, kst("2026-10-20T06:00"))))
        assertTrue(groupArmed().isEmpty(), "no more rings of a deleted alarm")
        assertTrue(upsert(2) in setOf(Outcome.STALE, Outcome.REJECTED))
        assertTrue(groupArmed().isEmpty())
    }

    @Test fun leavingAndJoiningElsewhereFollowsHere() {
        signedIn()
        upsert(2)
        assertEquals(Outcome.APPLIED, apply(AccountChange.ParticipationChanged(joined(4, optedIn = false), null)))
        assertTrue(groupArmed().isEmpty(), "left (on the web, or the group): it does not ring here")
        assertEquals(Outcome.STALE, apply(AccountChange.ParticipationChanged(joined(3), null)), "an older participation does not join again")
        assertTrue(groupArmed().isEmpty())
        assertEquals(Outcome.APPLIED, apply(AccountChange.ConsentChanged(joined(5))))
        assertEquals(2, groupArmed().size)
    }

    @Test fun anotherMembersParticipationIsNeverStoredHere() {
        signedIn()
        upsert(2, participation = null)
        assertEquals(Outcome.REJECTED, apply(AccountChange.ParticipationChanged(joined(4, userId = other), null)))
        assertNull(rig.ledger.loadConsent(ns, alarm, other))
        assertTrue(groupArmed().isEmpty(), "this user never joined")
    }

    @Test fun anotherAccountsOrALockedLedgersChangeWaits() {
        assertNull(upsert(2), "not signed in here: the message waits")
        signedIn()
        assertNull(apply(AccountChange.AlarmUpserted(ServerAlarm(def(2))), userId = other), "never another account's namespace")
        rig.env.unlocked = false
        assertNull(upsert(2))
        rig.env.unlocked = true
        assertEquals(Outcome.APPLIED, upsert(2))
    }

    /** The binding chosen elsewhere (the web's "울릴 기기"): off ends the current ring here (not a dismissal) and disarms; on arms again. */
    @Test fun thisDevicesBindingFollowsTheServer() {
        signedIn()
        upsert(2)
        rig.advance(kst("2026-10-20T08:00") - rig.clock.now)
        val today = occ("2026-10-20T08:00")
        fire(today)
        assertTrue(rig.ringing.active.containsKey(today))
        assertEquals(Outcome.APPLIED, apply(AccountChange.ParticipationChanged(joined(4), ringsHere = false)))
        assertTrue(rig.ringing.active.isEmpty(), "its ring here ends")
        assertTrue(rig.ledger.loadMember(ns, today, user)!!.status(rig.clock.now) != MemberStatus.DISMISSED, "not recorded as dismissed")
        assertTrue(groupArmed().isEmpty())
        assertEquals(Outcome.APPLIED, apply(AccountChange.ParticipationChanged(joined(5), ringsHere = true)))
        assertTrue(occ("2026-10-21T08:00") in groupArmed(), "the next one rings again")
        assertFalse(today in groupArmed(), "the closed one does not come back")
    }

    /** This user's open member state travels with the alarm: dismissed on another device, today's does not ring here. */
    @Test fun anOwnStateWithTheAlarmIsApplied() {
        signedIn()
        upsert(2)
        val today = occ("2026-10-20T08:00")
        val dismissed = OwnState(OwnKind.DISMISSED, null, 0, 0, 1, kst("2026-10-20T05:59"), "action-1")
        assertEquals(Outcome.DUPLICATE, upsert(2, ownStates = listOf(today to dismissed)), "the definition was had already")
        assertEquals(MemberStatus.DISMISSED, rig.ledger.loadMember(ns, today, user)!!.status(rig.clock.now))
        assertFalse(today in groupArmed())
    }

    /**
     * FR-025: this device's receiving off (the server's answer, or an off queued here) — the account's current ring ends here and
     * its reservations go, the local alarm keeps ringing; on again, armed again.
     */
    @Test fun receivingOffSilencesTheAccountHereNotTheLocalAlarms() {
        val mine = rig.core.createLocalAlarm(EngineCore.NewAlarm("Wake", local))!!
        signedIn()
        rig.core.withAccountLedger { it.applyServerReceive(ns, device, true) }
        upsert(2)
        rig.advance(kst("2026-10-20T08:00") - rig.clock.now)
        val today = occ("2026-10-20T08:00")
        fire(today)
        assertTrue(rig.ringing.active.containsKey(today))
        rig.core.withAccountLedger { it.applyServerReceive(ns, device, false) }
        assertTrue(rig.ringing.active.isEmpty(), "off: the account's ring here ends")
        assertTrue(groupArmed().isEmpty())
        assertTrue(rig.os.armed.values.any { it.first.alarmId == mine }, "the local alarm is not the switch's")
        rig.core.reconcileAll("FOREGROUND")
        assertTrue(groupArmed().isEmpty(), "and nothing comes back while off")
        rig.core.withAccountLedger { it.applyServerReceive(ns, device, true) }
        assertTrue(occ("2026-10-21T08:00") in groupArmed() && today !in groupArmed(), "on again: armed again, the closed one stays closed")
        // An off queued here (offline) counts at once, before the server has it.
        rig.core.withAccountLedger { it.enqueueRevocation(ns, RevocationKind.DEVICE_RECEIVE_OFF, device, """{"alarmEnabled":false}""", "off-key-1", rig.clock.now) }
        assertTrue(groupArmed().isEmpty())
        // Another device's receiving is not this one's.
        rig.core.withAccountLedger { it.applyServerReceive(ns, "00000000-0000-4000-8000-0000000000d2", false) }
        assertEquals(2, rig.events("ACCOUNT_RECEIVING").count { it["on"] == false }, "the server's off and the queued one, not the other device's")
    }
}
