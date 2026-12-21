package app.larmu.core.alarm

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.data.AlarmDraft
import app.larmu.core.data.AlarmSettings
import app.larmu.core.data.MemberEvent
import app.larmu.core.data.Reservation
import app.larmu.core.data.ReservationApi
import app.larmu.core.data.RoomAlarmRepository
import app.larmu.core.data.RoomLedgerStore
import app.larmu.core.data.TriggerKind
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.logic.plan.OccurrenceIds
import dagger.Lazy
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Clock
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/** PRD 6.3.2·6.3.6·6.3.9·6.3.10 and ADR 0016 on the device side: what the reconcile asks of AlarmManager and writes to the ledger. */
@RunWith(RobolectricTestRunner::class)
class AlarmEngineTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LarmuDatabase::class.java).build()
    private val repository = RoomAlarmRepository(Lazy { db })
    private val ledger = RoomLedgerStore(Lazy { db })
    private val os = FakeOsAlarms()
    private val clock = MutableClock(Instant.parse("2026-12-21T09:00:00Z")) // Mon 18:00 in Seoul
    private val engine = AlarmEngine(repository, ledger, os, clock, NoLog)
    private val local = LocalAlarms(repository, engine, clock)
    private val seoul = ZoneId.of("Asia/Seoul")
    private val every = DayOfWeek.entries.toSet()
    private val tue0700 = Instant.parse("2026-12-21T22:00:00Z")
    private val wed0700 = Instant.parse("2026-12-22T22:00:00Z")
    private val thu0700 = Instant.parse("2026-12-23T22:00:00Z")

    private fun draft(time: LocalTime = LocalTime.of(7, 0), days: Set<DayOfWeek> = every) = AlarmDraft("Wake", time, days, AlarmSettings())

    private suspend fun create(time: LocalTime = LocalTime.of(7, 0), days: Set<DayOfWeek> = every): String = local.create(draft(time, days), seoul).alarmId

    private fun id(alarmId: String, version: Long, at: Instant) = OccurrenceIds.occurrenceId(alarmId, version, at)

    /** The engine of a new process. The OS keeps what it held: a process that merely ends changes nothing there. */
    private fun nextProcess() = AlarmEngine(repository, ledger, os, clock, NoLog)

    @After
    fun close() = db.close()

    @Test
    fun theNextTwoOccurrencesAreRegisteredAsAlarmClocks() = runTest {
        // When AlarmManager is asked, the occurrence is already in the ledger (a later rule change finds and cancels it).
        val inLedgerWhenAsked = mutableMapOf<String, Boolean>()
        os.onArm = { id -> inLedgerWhenAsked[id] = runBlocking { ledger.entry(id) != null } }
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        assertEquals(mapOf(tue to (TriggerKind.PLANNED to tue0700), wed to (TriggerKind.PLANNED to wed0700)), os.armed)
        assertEquals(listOf(ReservationApi.ALARM_CLOCK, ReservationApi.ALARM_CLOCK), ledger.reservations().map { it.api })
        assertEquals(mapOf(tue to true, wed to true), inLedgerWhenAsked)
        // The first pass found no sentinel (none was ever scheduled): everything was asked for, then the sentinel.
        assertEquals(listOf("arm $tue", "arm $wed", "sentinel"), os.calls)
    }

    @Test
    fun aProcessThatMerelyEndedReplacesNothing() = runTest {
        val alarm = create()
        // Reclaimed, swiped from Recents or stopped from the Task Manager: AlarmManager and JobScheduler keep everything. The
        // next process starts two seconds before 07:00 (on Android 10 too): asking again would put that trigger 5 seconds out.
        clock.now = tue0700.minusSeconds(2)
        val calls = os.calls.size
        assertEquals(ReconcileReport(), nextProcess().reconcileAll("APP_START"))
        assertEquals(calls, os.calls.size)
        assertEquals(TriggerKind.PLANNED to tue0700, os.armed[id(alarm, 1, tue0700)])
    }

    @Test
    fun aForceStopBeforeAndroid15IsToldByTheSentinelAndEverythingIsAskedAgain() = runTest {
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        // Another alarm app rings at 07:00 too, so the next alarm clock tells nothing here.
        os.otherAlarmClock = tue0700
        // Before Android 15 a force-stop drops the alarms but not the PendingIntents (FLAG_NO_CREATE still finds them); it
        // cancels the sentinel job with the alarms.
        os.forceStop(cancelsPendingIntents = false)
        clock.now = tue0700.minusSeconds(30)
        val calls = os.calls.size
        val engine = nextProcess()
        // The one 30 seconds away too: nothing is there to replace.
        assertEquals(setOf(tue, wed), engine.reconcileAll("APP_START").armed.toSet())
        assertEquals(setOf(tue, wed), os.armed.keys)
        assertEquals("everything first, then the sentinel", listOf("arm $tue", "arm $wed", "sentinel"), os.calls.drop(calls))
        assertEquals("not the next pass", ReconcileReport(), engine.reconcileAll("TEST"))
        assertEquals("nor the next process", ReconcileReport(), nextProcess().reconcileAll("APP_START"))
    }

    @Test
    fun aForceStopOnAndroid15IsAskedAgainToo() = runTest {
        val alarm = create()
        // Android 15+ cancels the PendingIntents as well.
        os.forceStop(cancelsPendingIntents = true)
        clock.now = tue0700.minusSeconds(30)
        assertEquals(setOf(id(alarm, 1, tue0700), id(alarm, 1, wed0700)), nextProcess().reconcileAll("APP_START").armed.toSet())
    }

    @Test
    fun aClockSetBackDoesNotHideAForceStop() = runTest {
        val alarm = create()
        os.otherAlarmClock = tue0700
        // A force-stop, handled at 18:30 …
        os.forceStop(cancelsPendingIntents = false)
        clock.now = Instant.parse("2026-12-21T09:30:00Z")
        assertEquals(2, nextProcess().reconcileAll("APP_START").armed.size)
        // … then the clock is set back an hour and the app force-stopped again: this exit is "earlier" than the one handled.
        clock.now = Instant.parse("2026-12-21T08:30:00Z")
        os.forceStop(cancelsPendingIntents = false)
        assertEquals(setOf(id(alarm, 1, tue0700), id(alarm, 1, wed0700)), nextProcess().reconcileAll("APP_START").armed.toSet())
    }

    @Test
    fun theSentinelIsScheduledOnlyAfterEverythingWasAskedFor() = runTest {
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        os.otherAlarmClock = tue0700
        os.forceStop(cancelsPendingIntents = false)
        // The pass does not finish (the process dies, the database fails) after asking for 07:00 Tuesday only.
        os.failOn = wed
        val engine = nextProcess()
        assertTrue(runCatching { engine.reconcileAll("APP_START") }.exceptionOrNull() is IllegalStateException)
        assertFalse("not while an alarm may still be missing", os.sentinel)
        os.failOn = null
        assertEquals("the next pass still asks for everything", setOf(tue, wed), engine.reconcileAll("APP_START").armed.toSet())
        assertTrue(os.sentinel)
        assertEquals(ReconcileReport(), nextProcess().reconcileAll("APP_START"))
    }

    @Test
    fun withinAProcessTheSentinelIsReadOnce() = runTest {
        // A force-stop would have ended this process: its later passes trust what it asked for.
        create()
        engine.reconcileAll("TEST")
        engine.reconcileAll("TEST")
        assertEquals(1, os.sentinelReads)
        nextProcess().reconcileAll("APP_START")
        assertEquals(2, os.sentinelReads)
    }

    @Test
    fun aRefusedSentinelProvesNothingAtTheNextStart() = runTest {
        // JobScheduler refuses the sentinel: that is written down.
        os.refuseSentinel = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        // A process that merely ended, two seconds before 07:00: the sentinel is missing, but it never stood, so that is no
        // force-stop. Nothing is asked again; only the sentinel is tried (refused again).
        clock.now = tue0700.minusSeconds(2)
        val calls = os.calls.size
        assertEquals(ReconcileReport(), nextProcess().reconcileAll("APP_START"))
        assertEquals(listOf("sentinel"), os.calls.drop(calls))
        // Once JobScheduler takes it, a force-stop is told again.
        os.refuseSentinel = false
        nextProcess().reconcileAll("APP_START")
        assertTrue(os.sentinel)
        os.forceStop(cancelsPendingIntents = false)
        assertEquals(setOf(tue, wed), nextProcess().reconcileAll("APP_START").armed.toSet())
    }

    @Test
    fun aSentinelRefusedAfterAForceStopProvesNothingAfterwards() = runTest {
        create()
        // A force-stop, told by the sentinel; scheduling it again is refused, and that clears the record.
        os.forceStop(cancelsPendingIntents = false)
        os.refuseSentinel = true
        assertEquals(2, nextProcess().reconcileAll("APP_START").armed.size)
        // The next process, two seconds before 07:00, asks nothing again.
        clock.now = tue0700.minusSeconds(2)
        val calls = os.calls.size
        assertEquals(ReconcileReport(), nextProcess().reconcileAll("APP_START"))
        assertEquals(listOf("sentinel"), os.calls.drop(calls))
    }

    @Test
    fun aSentinelStandingWithoutItsRecordIsWrittenDown() = runTest {
        create()
        // The process ended between scheduling the sentinel and writing that down. Another app's alarm clock rings first, so
        // the next alarm clock tells nothing here.
        ledger.setSentinelBoot(null)
        os.otherAlarmClock = tue0700.minusSeconds(3600)
        assertEquals(ReconcileReport(), nextProcess().reconcileAll("APP_START"))
        assertEquals(7, ledger.sentinelBoot())
        // So a force-stop after it is still told.
        os.forceStop(cancelsPendingIntents = false)
        assertEquals(2, nextProcess().reconcileAll("APP_START").armed.size)
    }

    @Test
    fun withoutAnAnswerFromJobSchedulerOnlyDirectProofCounts() = runTest {
        val alarm = create()
        os.otherAlarmClock = tue0700
        os.jobSchedulerAnswers = false
        clock.now = tue0700.minusSeconds(30)
        // Whether a force-stop came is not known: nothing is asked again without proof, and the sentinel is not scheduled.
        val calls = os.calls.size
        assertEquals(ReconcileReport(), nextProcess().reconcileAll("APP_START"))
        assertEquals(calls, os.calls.size)
        // A PendingIntent gone is proof (Android 15 cancels them at a force-stop), the trigger 30 seconds away too.
        os.forceStop(cancelsPendingIntents = true)
        assertEquals(setOf(id(alarm, 1, tue0700), id(alarm, 1, wed0700)), nextProcess().reconcileAll("APP_START").armed.toSet())
    }

    @Test
    fun aSentinelJobSchedulerDidNotTellOfIsReadAgainAtTheNextPass() = runTest {
        // JobScheduler does not answer at the first pass: the sentinel is neither trusted nor scheduled.
        os.jobSchedulerAnswers = false
        create()
        assertFalse(os.sentinel)
        // It answers at the next pass of the same process: the sentinel is read then (never scheduled: no proof), and scheduled.
        os.jobSchedulerAnswers = true
        assertEquals(ReconcileReport(), engine.reconcileAll("TEST"))
        assertTrue(os.sentinel)
        assertEquals(7, ledger.sentinelBoot())
    }

    @Test
    fun aPendingIntentGoneIsAskedAgainThoughTheSentinelStands() = runTest {
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        os.otherAlarmClock = tue0700
        // A stopped user, or anything that cancels the PendingIntent: AlarmManager lets its alarm go with it.
        os.cancelPendingIntent(tue)
        clock.now = tue0700.minusSeconds(30)
        assertEquals(listOf(tue), nextProcess().reconcileAll("APP_START").armed)
    }

    @Test
    fun theNextAlarmClockProvesAlarmsGoneThoughNothingElseTells() = runTest {
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        // AlarmManager drops the app's alarms while the sentinel and the PendingIntents stay (a vendor's cleaner; the exact
        // permission revoked and given back before any pass).
        os.dropAlarmsSilently()
        clock.now = tue0700.minusSeconds(30)
        // Another app's alarm clock ringing before both hides them.
        os.otherAlarmClock = tue0700.minusSeconds(10)
        val calls = os.calls.size
        assertEquals(ReconcileReport(), nextProcess().reconcileAll("APP_START"))
        assertEquals(calls, os.calls.size)
        // The next alarm clock is later than both: neither is held, and each is asked again, the one 30 seconds away too (it is
        // still to come, so not on its way, and there is nothing to replace).
        os.otherAlarmClock = thu0700
        assertEquals(setOf(tue, wed), nextProcess().reconcileAll("APP_START").armed.toSet())
        // There is none at all: the same.
        os.dropAlarmsSilently()
        os.otherAlarmClock = null
        assertEquals(setOf(tue, wed), nextProcess().reconcileAll("APP_START").armed.toSet())
    }

    @Test
    fun theNextAlarmClockTellsOnlyOfTheAlarmClocksBeforeIt() = runTest {
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        // AlarmManager lets Tuesday's alarm clock go and keeps Wednesday's (the PendingIntents and the sentinel stay).
        os.dropAlarm(tue)
        // Wednesday 07:00 shows as the next alarm clock: Tuesday's is gone; Wednesday's may be that one, and stands.
        assertEquals(listOf(tue), nextProcess().reconcileAll("APP_START").armed)
    }

    @Test
    fun anAlarmClockAtTheReadingIsNotJudgedByTheNextAlarmClock() = runTest {
        val alarm = create()
        // Two seconds before 07:00 by this clock AlarmManager may already be letting Tuesday's go to the receiver: it is not
        // the next alarm clock any more, and asking for it again would deliver it twice.
        clock.now = tue0700.minusSeconds(2)
        os.deliver(id(alarm, 1, tue0700))
        val calls = os.calls.size
        assertEquals(ReconcileReport(), nextProcess().reconcileAll("APP_START"))
        assertEquals(calls, os.calls.size)
    }

    @Test
    fun aMissingAlarmClockTellsNothingOfAnInexactReservation() = runTest {
        // The OS took both inexactly (the exact permission went between the check and the call) …
        os.answerInexact = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        // … and, with the permission back 40 seconds before 07:00, Wednesday's is asked again as an alarm clock while Tuesday's,
        // about to come, stands inexact.
        os.answerInexact = false
        clock.now = tue0700.minusSeconds(40)
        assertEquals(listOf(wed), engine.reconcileAll("PERMISSION").armed)
        // Android 12: the exact permission is revoked. AlarmManager lets the exact alarms go and the process ends; the inexact
        // 07:00, its PendingIntent and the sentinel stay.
        os.revokeExact()
        clock.now = tue0700.minusSeconds(10)
        val calls = os.calls.size
        // Wednesday's alarm clock went with the permission (and is not the next one: there is none): it is asked again. Nothing
        // tells of Tuesday's inexact reservation, and asking for it again could only push it back.
        assertEquals(listOf(wed), nextProcess().reconcileAll("APP_START").armed)
        assertFalse("arm $tue" in os.calls.drop(calls))
        assertEquals(TriggerKind.PLANNED to tue0700, os.armed[tue])
    }

    @Test
    fun aRevokedExactPermissionTellsOfEveryAlarmClockThoughAnotherHidesThem() = runTest {
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        // Android 12, 40 seconds before 07:00: the exact permission is revoked, and AlarmManager lets every exact alarm of the
        // app go. Another app's alarm clock at 06:59:50 comes before both, so the next alarm clock tells nothing of them.
        os.otherAlarmClock = tue0700.minusSeconds(10)
        clock.now = tue0700.minusSeconds(40)
        os.revokeExact()
        // Both are asked again, inexactly, the one 40 seconds away too: nothing is there to replace.
        assertEquals(setOf(tue, wed), nextProcess().reconcileAll("APP_START").armed.toSet())
        assertEquals(listOf(ReservationApi.INEXACT, ReservationApi.INEXACT), ledger.reservations().map { it.api })
    }

    @Test
    fun aDeliveredTriggerIsNeverAskedAgain() = runTest {
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        // 07:00 comes: AlarmManager lets the alarm go and the receiver tells the reconcile.
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        val calls = os.calls.size
        engine.reconcileAll("TRIGGER", delivered = tue)
        assertEquals("only the next occurrence is added", listOf("arm ${id(alarm, 1, thu0700)}"), os.calls.drop(calls))
        assertEquals(tue0700.plusSeconds(1), ledger.reservations().single { it.occurrenceId == tue }.deliveredAt)
        // The plan calls it due (a late ring, until it rings: part 2) in every later pass. A new process with its PendingIntent
        // collected, a reboot, a force-stop: none asks for it again.
        clock.now = tue0700.plusSeconds(90)
        os.collect(tue)
        assertFalse(tue in nextProcess().reconcileAll("APP_START").armed)
        os.reboot()
        assertFalse(tue in nextProcess().reconcileAll("BOOT").armed)
        os.forceStop(cancelsPendingIntents = false)
        assertFalse(tue in nextProcess().reconcileAll("APP_START").armed)
        assertFalse("arm $tue" in os.calls.drop(calls))
    }

    @Test
    fun aDeliveredTriggerIsNotAskedAgainWhenTheClockGoesBack() = runTest {
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        engine.reconcileAll("TRIGGER", delivered = tue)
        // Set back to 06:50: the plan makes 07:00 again, the occurrence whose trigger came (PRD 6.3.9).
        clock.now = tue0700.minusSeconds(600)
        val calls = os.calls.size
        assertFalse(tue in nextProcess().reconcileAll("APP_START").armed)
        assertFalse("arm $tue" in os.calls.drop(calls))
    }

    @Test
    fun aLateTriggerDeliveredIsNotAskedAgain() = runTest {
        val alarm = create()
        val late = id(alarm, 1, tue0700)
        // The phone was off at 07:00: five minutes late it is asked to ring now.
        os.reboot()
        clock.now = tue0700.plusSeconds(300)
        nextProcess().reconcileAll("BOOT")
        assertEquals(TriggerKind.LATE to clock.now, os.armed[late])
        // Its trigger starts a new process; later its PendingIntent is collected.
        clock.now = clock.now.plusSeconds(5)
        os.deliver(late)
        val calls = os.calls.size
        nextProcess().reconcileAll("TRIGGER", delivered = late)
        clock.now = clock.now.plusSeconds(120)
        os.collect(late)
        nextProcess().reconcileAll("APP_START")
        assertFalse("arm $late" in os.calls.drop(calls))
    }

    @Test
    fun twoTriggersAtTheSameMomentDoNotAskForEachOther() = runTest {
        val first = create()
        val second = create()
        val a = id(first, 1, tue0700)
        val b = id(second, 1, tue0700)
        // Both come at 07:00. While the receiver handles the first, the second trigger is on its way: the plan already calls
        // it due, and asking for its late ring now would deliver it twice.
        clock.now = tue0700.plusMillis(300)
        os.deliver(a)
        os.deliver(b)
        val calls = os.calls.size
        engine.reconcileAll("TRIGGER", delivered = a)
        engine.reconcileAll("TRIGGER", delivered = b)
        assertEquals("only the next occurrences", setOf("arm ${id(first, 1, thu0700)}", "arm ${id(second, 1, thu0700)}"), os.calls.drop(calls).toSet())
        assertEquals(2, os.calls.size - calls)
    }

    @Test
    fun anAlarmClockWellPastWithoutItsTriggerIsAskedAgain() = runTest {
        val alarm = create()
        val late = id(alarm, 1, tue0700)
        os.reboot()
        clock.now = tue0700.plusSeconds(300)
        nextProcess().reconcileAll("BOOT")
        // The late ring's trigger came but never reached the receiver (the process died first). An alarm clock comes on time
        // (5 seconds after it was asked): a minute on, AlarmManager holds nothing for it, and it is asked again.
        os.deliver(late)
        clock.now = clock.now.plusSeconds(61)
        assertEquals(listOf(late), nextProcess().reconcileAll("APP_START").armed)
        assertEquals(TriggerKind.LATE to clock.now, os.armed[late])
    }

    @Test
    fun anInexactLateRingIsNotPushedBackWhileItMayStillCome() = runTest {
        val alarm = create()
        val late = id(alarm, 1, tue0700)
        os.exact = false
        os.reboot()
        clock.now = tue0700.plusSeconds(300)
        nextProcess().reconcileAll("BOOT")
        assertEquals(TriggerKind.LATE to clock.now, os.armed[late])
        // Inexact alarms may come late (Doze lets an app's allow-while-idle alarm through once in minutes).
        clock.now = clock.now.plusSeconds(120)
        val calls = os.calls.size
        assertEquals(ReconcileReport(inexact = true), nextProcess().reconcileAll("APP_START"))
        assertEquals(calls, os.calls.size)
    }

    @Test
    fun anInexactAnswerIsToldAsLimitedThoughTheCheckSaidExact() = runTest {
        os.answerInexact = true
        val alarm = create()
        assertEquals(SaveNotice.Saved(alarm, tue0700, limited = true), local.notice.value)
        assertEquals(listOf(ReservationApi.INEXACT, ReservationApi.INEXACT), ledger.reservations().map { it.api })
        // Asked again once the permission is back (the record says inexact, the check exact).
        os.answerInexact = false
        val report = engine.reconcileAll("PERMISSION")
        assertEquals(2, report.armed.size)
        assertFalse(report.inexact)
    }

    @Test
    fun runningAgainAsksNothingAndARebootAsksAgain() = runTest {
        create()
        val calls = os.calls.size
        assertEquals(ReconcileReport(), engine.reconcileAll("TEST"))
        assertEquals(calls, os.calls.size)

        os.reboot()
        assertEquals(2, nextProcess().reconcileAll("BOOT").armed.size)
        assertEquals(listOf(8, 8), ledger.reservations().map { it.bootCount })
    }

    @Test
    fun withoutTheExactPermissionItIsAskedInexactlyAndToldAsLimited() = runTest {
        create()
        os.exact = false
        val report = engine.reconcileAll("PERMISSION")
        assertEquals(2, report.armed.size)
        assertTrue(report.inexact)
        assertEquals(listOf(ReservationApi.INEXACT, ReservationApi.INEXACT), ledger.reservations().map { it.api })
    }

    @Test
    fun aNewTimeCancelsTheOldOccurrencesForGood() = runTest {
        val alarm = create()
        clock.now = clock.now.plusSeconds(60)
        local.update(alarm, 1, draft(LocalTime.of(8, 0)))
        val tue0800 = tue0700.plus(Duration.ofHours(1))
        val wed0800 = wed0700.plus(Duration.ofHours(1))
        assertEquals(setOf(id(alarm, 2, tue0800), id(alarm, 2, wed0800)), os.armed.keys)
        val old = ledger.entries(alarm).filter { it.scheduleVersion == 1L }
        assertEquals(listOf(true, true), old.map { it.cancelled })
        assertEquals(listOf("SUPERSEDED", "SUPERSEDED"), old.map { it.cancelReason })

        // Back to 07:00: a third version, with new IDs; the cancelled ones never come back.
        clock.now = clock.now.plusSeconds(60)
        local.update(alarm, 2, draft(LocalTime.of(7, 0)))
        assertEquals(setOf(id(alarm, 3, tue0700), id(alarm, 3, wed0700)), os.armed.keys)
    }

    @Test
    fun offAndDeletedCancelEverything() = runTest {
        val alarm = create()
        local.setEnabled(alarm, false)
        assertEquals(emptyMap<String, Any>(), os.armed)
        assertEquals(emptyList<Reservation>(), ledger.reservations())

        local.setEnabled(alarm, true)
        assertEquals(2, os.armed.size)
        local.delete(alarm, 3)
        assertEquals(emptyMap<String, Any>(), os.armed)
        assertTrue(ledger.entries(alarm).filter { it.scheduleVersion == 3L }.all { it.cancelled && it.cancelReason == "DELETED" })
    }

    @Test
    fun aDueOccurrenceRingsLateWithinTenMinutesThenIsMissed() = runTest {
        val alarm = create()
        // The trigger never came (the phone was off): 5 minutes late, it is asked to ring now, until 10 minutes from now.
        os.reboot()
        clock.now = tue0700.plusSeconds(300)
        val engine = nextProcess()
        engine.reconcileAll("BOOT")
        assertEquals(TriggerKind.LATE to clock.now, os.armed[id(alarm, 1, tue0700)])
        assertEquals(clock.now.plusSeconds(600), ledger.reservations().single { it.kind == TriggerKind.LATE }.until)
        assertEquals(setOf(id(alarm, 1, tue0700), id(alarm, 1, wed0700), id(alarm, 1, thu0700)), os.armed.keys)
        val calls = os.calls.size
        clock.now = clock.now.plusSeconds(60)
        engine.reconcileAll("TEST")
        assertEquals("a late ring is asked once, not pushed back", calls, os.calls.size)

        // Twenty minutes late it is missed: recorded, finished, and no longer asked for.
        clock.now = tue0700.plusSeconds(1200)
        engine.reconcileAll("TEST")
        val missed = ledger.entry(id(alarm, 1, tue0700))!!
        assertEquals(listOf(MemberEvent.RecoveryMissed(clock.now)), missed.events)
        assertTrue(missed.finalized)
        assertFalse(id(alarm, 1, tue0700) in os.armed)
    }

    @Test
    fun anOccurrenceLongPastIsNotRungOrMissed() = runTest {
        val alarm = create()
        os.reboot()
        clock.now = tue0700.plus(Duration.ofHours(2))
        nextProcess().reconcileAll("BOOT")
        val old = ledger.entry(id(alarm, 1, tue0700))!!
        assertEquals(emptyList<MemberEvent>(), old.events)
        assertTrue(old.finalized)
        assertEquals(setOf(id(alarm, 1, wed0700), id(alarm, 1, thu0700)), os.armed.keys)
    }

    @Test
    fun aRefusedReservationIsReportedAndTriedAgain() = runTest {
        os.refuse = true
        val alarm = create()
        assertTrue(local.notice.value is SaveNotice.Failed)
        assertEquals(emptyList<Reservation>(), ledger.reservations())
        os.refuse = false
        assertEquals(2, engine.reconcileAll("TEST").armed.size)
        assertEquals(setOf(id(alarm, 1, tue0700), id(alarm, 1, wed0700)), os.armed.keys)
    }

    @Test
    fun aReservationNothingWantsIsDropped() = runTest {
        val stray = "11111111-2222-5333-8444-555555555555"
        ledger.putReservation(Reservation(stray, "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee", TriggerKind.PLANNED, tue0700, null, ReservationApi.ALARM_CLOCK, 7, clock.now))
        val report = engine.reconcileAll("TEST")
        assertEquals(listOf(stray), report.disarmed)
        assertEquals(listOf("disarm $stray", "sentinel"), os.calls)
    }

    @Test
    fun theNoticeTellsWhenItRingsOrThatItIsOff() = runTest {
        val alarm = create()
        assertEquals(SaveNotice.Saved(alarm, tue0700, limited = false), local.notice.value)
        local.setEnabled(alarm, false)
        assertEquals(SaveNotice.Saved(alarm, null, limited = false, switched = true), local.notice.value)
        val once = create(LocalTime.of(19, 0), emptySet())
        assertEquals(SaveNotice.Saved(once, Instant.parse("2026-12-21T10:00:00Z"), limited = false), local.notice.value)
    }
}

/**
 * AlarmManager, the app's PendingIntents and the sentinel job, kept apart as Android keeps them: a force-stop drops the alarms
 * and the job, from Android 15 the PendingIntents too ([forceStop]); a reboot drops all three ([reboot]); a revoked exact
 * permission drops the exact alarms only ([revokeExact]); a delivered alarm goes, its PendingIntent only when collected
 * ([deliver], [collect]); a process that merely ends changes none of them.
 */
class FakeOsAlarms : OsAlarms {
    var exact = true
    var boot: Int? = 7
    var refuse = false
    /** The exact permission goes between the check and the call: asked exactly, answered inexactly. */
    var answerInexact = false
    var onArm: (String) -> Unit = {}
    /** Asking for this occurrence throws: the pass does not finish. */
    var failOn: String? = null
    /** Another app's next alarm clock. */
    var otherAlarmClock: Instant? = null
    var sentinel = false
    var refuseSentinel = false
    var jobSchedulerAnswers = true
    var sentinelReads = 0
    /** AlarmManager's alarms. */
    val armed = linkedMapOf<String, Pair<TriggerKind, Instant>>()
    private val alarmClocks = mutableSetOf<String>()
    private val pendingIntents = mutableSetOf<String>()
    val calls = mutableListOf<String>()

    override fun exactAllowed() = exact

    override fun bootCount() = boot

    override fun arm(occurrenceId: String, alarmId: String, kind: TriggerKind, at: Instant): ReservationApi? {
        check(occurrenceId != failOn) { "the pass stops here" }
        if (refuse) return null
        onArm(occurrenceId)
        calls += "arm $occurrenceId"
        armed[occurrenceId] = kind to at
        pendingIntents += occurrenceId
        val api = if (exact && !answerInexact) ReservationApi.ALARM_CLOCK else ReservationApi.INEXACT
        if (api == ReservationApi.ALARM_CLOCK) alarmClocks += occurrenceId else alarmClocks -= occurrenceId
        return api
    }

    override fun disarm(occurrenceId: String) {
        calls += "disarm $occurrenceId"
        cancelPendingIntent(occurrenceId)
    }

    override fun isArmed(occurrenceId: String) = occurrenceId in pendingIntents

    override fun nextAlarmClock(): Instant? = (armed.filterKeys { it in alarmClocks }.values.map { it.second } + listOfNotNull(otherAlarmClock)).minOrNull()

    override fun sentinelPresent(): Boolean? {
        sentinelReads++
        return if (jobSchedulerAnswers) sentinel else null
    }

    override fun armSentinel(): Boolean {
        calls += "sentinel"
        if (refuseSentinel || !jobSchedulerAnswers) return false
        sentinel = true
        return true
    }

    fun forceStop(cancelsPendingIntents: Boolean) {
        dropAlarmsSilently()
        sentinel = false
        if (cancelsPendingIntents) pendingIntents.clear()
    }

    fun reboot() {
        dropAlarmsSilently()
        pendingIntents.clear()
        sentinel = false
        boot = boot?.plus(1)
    }

    /** AlarmManager forgets the alarms and nothing else changes. */
    fun dropAlarmsSilently() {
        armed.clear()
        alarmClocks.clear()
    }

    /** AlarmManager forgets one alarm and nothing else changes. */
    fun dropAlarm(occurrenceId: String) {
        armed.remove(occurrenceId)
        alarmClocks.remove(occurrenceId)
    }

    /** The exact permission is revoked (API 31–32): AlarmManager lets the exact alarms go; the rest stays. */
    fun revokeExact() {
        exact = false
        armed.keys.removeAll(alarmClocks)
        alarmClocks.clear()
    }

    /** The PendingIntent is cancelled: AlarmManager lets its alarm go with it. */
    fun cancelPendingIntent(occurrenceId: String) {
        armed.remove(occurrenceId)
        alarmClocks.remove(occurrenceId)
        pendingIntents.remove(occurrenceId)
    }

    fun deliver(occurrenceId: String) {
        armed.remove(occurrenceId)
        alarmClocks.remove(occurrenceId)
    }

    fun collect(occurrenceId: String) {
        pendingIntents.remove(occurrenceId)
    }
}

class MutableClock(var now: Instant) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId?): Clock = this
    override fun instant(): Instant = now
}

object NoLog : EngineLog {
    override fun event(name: String, vararg fields: Pair<String, Any?>) = Unit
}
