package app.larmu.engine

import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.WeekdaySet
import app.larmu.sync.AccountChange
import app.larmu.sync.AccountSnapshot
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
import kotlin.time.Duration

/**
 * S1-d9 here: the bounds the server sends — when an alarm came to the account (`ringableFrom`, an upsert's too) and when I took
 * part in a group alarm (`optedInAt`, kept from every participation the server answers and gone when I leave) — keep a past
 * occurrence before the later of them from ringing late; an alarm without them (made on the server, or this install's own)
 * rings late as before. A leave still waiting keeps winning across signing out and in, and stays with its own account.
 */
class S1d9EngineTest {
    private val seoul = TimeZone.of("Asia/Seoul")
    private fun kst(text: String): Instant = LocalDateTime.parse(text).toInstant(seoul)
    private val rig = EngineRig(kst("2026-10-20T06:00"))
    private val user = "00000000-0000-4000-8000-0000000000aa"
    private val other = "00000000-0000-4000-8000-0000000000bb"
    private val device = "00000000-0000-4000-8000-0000000000d1"
    private val ns = EngineCore.accountNs(user)
    private val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
    private val group = "99999999-9999-4999-8999-999999999999"
    private val atEight = ScheduleRule(LocalTime(8, 0), WeekdaySet.EVERY_DAY, "Asia/Seoul", LocalDate(2026, 10, 1))
    private val since = ScheduleVersion(1, kst("2026-10-01T00:00"), atEight)
    private var events = 0

    @AfterTest fun close() = rig.close()

    private fun at(local: String) = rig.advance(kst(local) - rig.clock.now)
    private fun occ(local: String, id: String = alarm) = OccurrenceId.of(id, 1, kst(local))
    private fun personal(ringableFrom: Instant?) = AlarmDefinition(alarm, AlarmScope.PERSONAL, user, null, "Run", 1, since, ringableFrom = ringableFrom)
    private fun groupDef(ringableFrom: Instant? = null) = AlarmDefinition(alarm, AlarmScope.GROUP, null, group, "Study", 2, since, ringableFrom = ringableFrom)
    private fun joined(revision: Long, optedIn: Boolean = true, optedInAt: Instant? = null, userId: String = user) =
        Participation(alarm, userId, optedIn, revision, 2, 5, ActionScope.SELF_DEVICES, ActionScope.SELF_DEVICES, optedInAt = optedInAt)
    private fun apply(change: AccountChange, userId: String = user) = rig.core.applyAccountChange(userId, "11111111-1111-4111-8111-%012d".format(++events), change)
    private fun upsert(definition: AlarmDefinition, participation: Participation? = null) =
        apply(AccountChange.AlarmUpserted(ServerAlarm(definition, participation = participation, membershipEpoch = 2)))
    private fun due(namespace: String = ns) = rig.ledger.due(namespace, rig.clock.now + Duration.parse("1h"))
    private fun lateRing(occurrenceId: String) = rig.os.armed[occurrenceId]?.first?.kind == TriggerKind.LATE
    private fun optedInAt() = rig.ledger.loadConsent(ns, alarm, user)?.confirmed?.optedInAt
    private fun signedIn(account: String = user, epoch: Long = 1) = assertTrue(rig.core.signIn(account, "android-1", epoch, device))
    private fun snapshot(account: String, epoch: Long, vararg alarms: ServerAlarm) =
        rig.core.applySnapshot(account, AccountSnapshot(60, epoch, device, true, emptyList(), alarms.toList(), emptyList()))

    /** An ALARM_UPSERT says when the alarm came to the account: kept with it, and 08:00 before it does not ring late at 08:05. */
    @Test fun anUpsertsArrivalBoundsItsPastOccurrences() {
        signedIn()
        at("2026-10-20T08:05")
        upsert(personal(ringableFrom = kst("2026-10-20T08:02")))
        assertEquals(kst("2026-10-20T08:02"), rig.ledger.loadRecord(ns, alarm)!!.definition!!.ringableFrom)
        assertFalse(occ("2026-10-20T08:00") in rig.os.armed.keys, "08:00 came before the alarm reached the account")
        assertTrue(occ("2026-10-21T08:00") in rig.os.armed.keys)
    }

    /** No bound (made on the server: it was the account's from the start): 08:00 rings late at 08:05 as before S1-d9. */
    @Test fun anAlarmMadeOnTheServerStillRingsLate() {
        signedIn()
        at("2026-10-20T08:05")
        upsert(personal(ringableFrom = null))
        assertTrue(lateRing(occ("2026-10-20T08:00")))
    }

    /** This install's own alarm has no server bound: a ring missed across a reboot rings late. */
    @Test fun aLocalAlarmStillRingsLate() {
        val local = rig.core.createLocalAlarm(EngineCore.NewAlarm("Wake", atEight))!!
        rig.os.reboot()
        at("2026-10-20T08:04")
        rig.core.reconcileAll("BOOT_COMPLETED")
        assertTrue(lateRing(occ("2026-10-20T08:00", local)))
    }

    /** Came to the account at 08:02, I joined at 07:50: the later bound (08:02) holds — 08:00 does not ring late. */
    @Test fun theLaterBoundHoldsWhenTheAlarmCameAfterIJoined() {
        signedIn()
        at("2026-10-20T08:05")
        upsert(groupDef(ringableFrom = kst("2026-10-20T08:02")), joined(3, optedInAt = kst("2026-10-20T07:50")))
        assertEquals(kst("2026-10-20T08:02"), rig.ledger.timeline(ns, alarm, user)!!.ringableFrom)
        assertFalse(occ("2026-10-20T08:00") in rig.os.armed.keys)
        assertTrue(occ("2026-10-21T08:00") in rig.os.armed.keys)
    }

    /** When I took part comes with every participation: a join's answer, a PARTICIPATION_CHANGED; leaving clears it either way. */
    @Test fun whenIJoinedFollowsEveryAnswerAndGoesWhenILeave() {
        signedIn()
        upsert(groupDef())
        assertTrue(rig.core.joinGroupAlarm(alarm))
        val join = due().single { it.kind == "ALARM_WRITE" }
        rig.core.withAccountAlarm(alarm) { it.completeParticipationWrite(ns, join.id, joined(1, optedInAt = kst("2026-10-20T06:00"))) }
        assertEquals(kst("2026-10-20T06:00"), optedInAt(), "the join's answer")

        apply(AccountChange.ParticipationChanged(joined(2, optedIn = false), ringsHere = null))
        assertNull(optedInAt(), "left elsewhere")
        apply(AccountChange.ParticipationChanged(joined(3, optedInAt = kst("2026-10-20T06:30")), ringsHere = null))
        assertEquals(kst("2026-10-20T06:30"), optedInAt(), "joined again elsewhere: since then")

        rig.core.optOut(alarm)
        val leave = due().single { it.kind == "OPT_OUT" }
        rig.core.withAccountAlarm(alarm) { it.completeOptOut(ns, leave.id, joined(4, optedIn = false)) }
        assertNull(optedInAt(), "the leave's answer")
    }

    /**
     * A leave still waiting (not sent yet) when I sign out stays queued with its account: signed in again it still wins over the
     * server's joined participation; another account signed in meanwhile neither sends it nor loses its own alarm to it.
     */
    @Test fun aWaitingLeaveOutlivesSigningOutAndStaysWithItsAccount() {
        val joinedEarlier = joined(3, optedInAt = kst("2026-10-19T00:00"))
        signedIn()
        upsert(groupDef(), joinedEarlier)
        assertTrue(occ("2026-10-20T08:00") in rig.os.armed.keys)
        rig.core.optOut(alarm)
        assertTrue(rig.os.armed.values.none { it.first.alarmId == alarm }, "left: nothing of it armed")
        assertEquals(1, due().count { it.kind == "OPT_OUT" })

        rig.core.endAccount(ns) // signed out with the leave unsent
        signedIn(epoch = 2)
        snapshot(user, 2, ServerAlarm(groupDef(), participation = joinedEarlier, membershipEpoch = 2))
        assertFalse(occ("2026-10-20T08:00") in rig.os.armed.keys, "the waiting leave still wins")
        assertEquals(1, due().count { it.kind == "OPT_OUT" }, "and still waits to be sent")

        signedIn(other, epoch = 3) // another account on this device
        val theirs = ServerAlarm(groupDef(), participation = joined(7, optedInAt = kst("2026-10-19T00:00"), userId = other), membershipEpoch = 2)
        snapshot(other, 3, theirs)
        assertTrue(occ("2026-10-20T08:00") in rig.os.armed.keys, "their participation rings for them")
        assertTrue(due(EngineCore.accountNs(other)).none { it.kind == "OPT_OUT" }, "my leave is not theirs to send")
        assertEquals(1, due().count { it.kind == "OPT_OUT" }, "it stays with my account")
    }
}
