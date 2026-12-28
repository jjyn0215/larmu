package app.larmu.core.alarm

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.alarm.ring.ActiveRings
import app.larmu.core.alarm.ring.RingAction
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
import java.util.IdentityHashMap

/** PRD 6.3.2·6.3.6·6.3.9·6.3.10 and ADR 0016 on the device side: what the reconcile asks of AlarmManager and writes to the ledger. */
@RunWith(RobolectricTestRunner::class)
class AlarmEngineTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LarmuDatabase::class.java).build()
    private val repository = RoomAlarmRepository(Lazy { db })
    private val ledger = RoomLedgerStore(Lazy { db })
    private val os = FakeOsAlarms()
    private val clock = MutableClock(Instant.parse("2026-12-21T09:00:00Z")) // Mon 18:00 in Seoul
    private val ringsOf = IdentityHashMap<AlarmEngine, ActiveRings>()
    private val engine = process()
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
    private fun nextProcess() = process()

    /** An engine, and the rings under way in its process (none yet). */
    private fun process() = ActiveRings().let { rings ->
        AlarmEngine(repository, ledger, os, clock, NoLog, ReservationBudget.DEFAULT, rings).also { ringsOf[it] = rings }
    }

    /**
     * What the receiver and the ring controller do with a trigger in this engine's process: it reaches the alarm core, a ring
     * it starts rings there, and the reconcile follows.
     */
    private suspend fun AlarmEngine.trigger(occurrenceId: String, at: Instant?): ReconcileReport {
        val outcome = onTrigger(DeliveredTrigger(occurrenceId, at))
        if (outcome is TriggerOutcome.Start) ringsOf.getValue(this).put(outcome.ring)
        return reconcileAll("TRIGGER")
    }

    /**
     * The person answers the ring under way of [occurrenceId] in this engine's process, as the ring controller has it: recorded,
     * and the ring ends there.
     */
    private suspend fun AlarmEngine.answer(occurrenceId: String, action: RingAction): ActOutcome {
        val rings = ringsOf.getValue(this)
        val ring = checkNotNull(rings[occurrenceId])
        return act(occurrenceId, ring.cycleId, action).also { rings.remove(occurrenceId, ring.cycleId) }
    }

    private suspend fun started(occurrenceId: String) = checkNotNull(ledger.entry(occurrenceId)).events.filterIsInstance<MemberEvent.RingStarted>()

    /** What [FakeOsAlarms.calls] shows when the alarm clock or the inexact alarm of an occurrence is asked for. */
    private fun alarmClock(occurrenceId: String) = "alarm clock $occurrenceId"

    private fun inexact(occurrenceId: String) = "inexact $occurrenceId"

    private suspend fun apis() = ledger.reservations().associate { it.occurrenceId to it.api }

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
        assertEquals(listOf(alarmClock(tue), alarmClock(wed), "sentinel"), os.calls)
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
        assertEquals("everything first, then the sentinel", listOf(alarmClock(tue), alarmClock(wed), "sentinel"), os.calls.drop(calls))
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
        // AlarmManager drops the app's alarms while the sentinel and the PendingIntents stay (a vendor's cleaner).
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
    fun anAlarmClockThatWasNeverSetIsAddedBesideTheInexactAlarmAboutToCome() = runTest {
        // The OS took both inexactly (the exact permission went between the check and the call): no alarm clock was set.
        os.answerInexact = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        assertEquals(mapOf(tue to ReservationApi.INEXACT, wed to ReservationApi.INEXACT), apis())
        // The permission is back 40 seconds before 07:00. No PendingIntent of an alarm clock exists, so AlarmManager holds none:
        // asking for it replaces nothing, and Tuesday's is added too. The inexact alarms, one about to come, are not touched.
        os.answerInexact = false
        clock.now = tue0700.minusSeconds(40)
        val calls = os.calls.size
        val report = engine.reconcileAll("PERMISSION")
        assertEquals(listOf(alarmClock(tue), alarmClock(wed)), os.calls.drop(calls))
        assertEquals(ReconcileReport(armed = listOf(tue, wed)), report)
        assertEquals(mapOf(tue to (TriggerKind.PLANNED to tue0700), wed to (TriggerKind.PLANNED to wed0700)), os.alarmClocks)
        assertEquals(mapOf(tue to (TriggerKind.PLANNED to tue0700), wed to (TriggerKind.PLANNED to wed0700)), os.inexacts)
        assertEquals(emptyList<String>(), os.replaced)
        assertEquals(mapOf(tue to ReservationApi.BOTH, wed to ReservationApi.BOTH), apis())
    }

    @Test
    fun anAlarmClockTheRecordDoesNotTellOfIsJudgedByTheNextAlarmClock() = runTest {
        os.revocable = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        // The exact permission is revoked, and a pass sees it: the records tell of the inexact alarms only.
        os.revokeExact()
        assertEquals(ReconcileReport(armed = listOf(wed), inexact = true), nextProcess().reconcileAll("APP_START"))
        // It is true again 40 seconds before 07:00, the PendingIntents of the alarm clocks still there. Another app's alarm
        // clock comes before ours: Tuesday's may be held and about to come, and is not asked; Wednesday's is.
        os.exact = true
        os.otherAlarmClock = tue0700.minusSeconds(20)
        clock.now = tue0700.minusSeconds(40)
        assertEquals(ReconcileReport(armed = listOf(wed), inexact = true), nextProcess().reconcileAll("APP_START"))
        assertEquals(setOf(wed), os.alarmClocks.keys)
        // The other app's has rung: the next alarm clock is Wednesday's, later than Tuesday's, which is still to come. That
        // tells AlarmManager holds none for Tuesday, and it is asked 30 seconds before its trigger.
        os.otherAlarmClock = null
        clock.now = tue0700.minusSeconds(30)
        val calls = os.calls.size
        assertEquals(ReconcileReport(armed = listOf(tue)), nextProcess().reconcileAll("APP_START"))
        assertEquals(listOf(alarmClock(tue)), os.calls.drop(calls))
        assertEquals(TriggerKind.PLANNED to tue0700, os.inexacts[tue])
        assertEquals(emptyList<String>(), os.replaced)
    }

    @Test
    fun theExactCheckTurningFalseReplacesNothing() = runTest {
        // Android 12, where the exact permission can be taken back: the earliest occurrence has the inexact alarm with its
        // alarm clock; Wednesday's, a day later, has the alarm clock alone.
        os.revocable = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        val planned = mapOf(tue to (TriggerKind.PLANNED to tue0700), wed to (TriggerKind.PLANNED to wed0700))
        assertEquals(planned, os.alarmClocks)
        assertEquals(mapOf(tue to (TriggerKind.PLANNED to tue0700)), os.inexacts)
        assertEquals(mapOf(tue to ReservationApi.BOTH, wed to ReservationApi.ALARM_CLOCK), apis())
        assertEquals(SaveNotice.Saved(alarm, tue0700, limited = false), local.notice.value)
        // The app could set exact alarms only by its battery exemption. Three seconds before 07:00 the exemption is taken
        // away: canScheduleExactAlarms turns false, and AlarmManager cancels nothing. Another app's alarm clock at 06:59:58
        // comes first, so the next alarm clock tells nothing of ours.
        os.otherAlarmClock = tue0700.minusSeconds(2)
        clock.now = tue0700.minusSeconds(3)
        os.exact = false
        val calls = os.calls.size
        val report = nextProcess().reconcileAll("APP_START")
        // Nothing is asked for 07:00, and only the inexact alarm Wednesday's did not have is added.
        assertEquals(listOf(inexact(wed)), os.calls.drop(calls))
        assertEquals("07:00 rings on time", planned, os.alarmClocks)
        assertEquals(planned, os.inexacts)
        assertEquals(emptyList<String>(), os.replaced)
        // The records tell of the inexact alarms, which stand whatever became of the alarm clocks: shown as limited.
        assertEquals(ReconcileReport(armed = listOf(wed), inexact = true), report)
        assertEquals(mapOf(tue to ReservationApi.INEXACT, wed to ReservationApi.INEXACT), apis())
        // The next alarm clock is ours once the other rang, and nothing is asked then.
        os.otherAlarmClock = null
        assertEquals(ReconcileReport(inexact = true), nextProcess().reconcileAll("APP_START"))
        assertEquals(calls + 1, os.calls.size)
        assertEquals(emptyList<String>(), os.replaced)
    }

    @Test
    fun aRevokedExactPermissionLeavesTheInexactAlarmOfThePair() = runTest {
        os.revocable = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        // Android 12, 40 seconds before 07:00: the exact permission is revoked. AlarmManager lets every exact alarm of the app
        // go and ends its process; the inexact alarms, the PendingIntents and the sentinel stay. No alarm clock is left at all.
        clock.now = tue0700.minusSeconds(40)
        os.revokeExact()
        val calls = os.calls.size
        val report = nextProcess().reconcileAll("APP_START")
        // Nothing has to be asked for the occurrence 40 seconds away: it still has its inexact alarm (limited). Wednesday's
        // gets the one it did not have.
        assertEquals(listOf(inexact(wed)), os.calls.drop(calls))
        assertEquals(ReconcileReport(armed = listOf(wed), inexact = true), report)
        assertEquals(mapOf(tue to (TriggerKind.PLANNED to tue0700), wed to (TriggerKind.PLANNED to wed0700)), os.armed)
        assertEquals(mapOf(tue to ReservationApi.INEXACT, wed to ReservationApi.INEXACT), apis())
        assertEquals(emptyList<String>(), os.replaced)
    }

    @Test
    fun theInexactAlarmOfARevokedPairIsItsTriggerAndItsPassGivesTheRestTheirs() = runTest {
        os.revocable = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        val thu = id(alarm, 1, thu0700)
        // Revoked in the evening, and the app is not opened: no pass runs before 07:00, and Wednesday's occurrence, which had
        // its alarm clock alone, has no alarm at all. The inexact alarm of 07:00 comes ten seconds late and starts the process.
        os.revokeExact()
        assertEquals(setOf(tue), os.armed.keys)
        clock.now = tue0700.plusSeconds(10)
        os.deliverInexact(tue)
        val calls = os.calls.size
        val report = nextProcess().trigger(tue, tue0700)
        assertEquals(clock.now, ledger.reservations().single { it.occurrenceId == tue }.deliveredAt)
        // Its pass asks the inexact alarm for every other occurrence: Wednesday's, and the next one the plan adds.
        assertEquals(listOf(inexact(wed), inexact(thu)), os.calls.drop(calls))
        assertEquals(ReconcileReport(armed = listOf(wed, thu), inexact = true), report)
        assertEquals(setOf(wed, thu), os.inexacts.keys)
        assertEquals(emptyList<String>(), os.replaced)
    }

    @Test
    fun theInexactAlarmOfARevokedPairAnHourLateStillGivesALaterOccurrenceItsAlarm() = runTest {
        os.revocable = true
        // 07:00 and 09:30 every day. 09:30 is more than two hours after the earliest occurrence: it has its alarm clock alone.
        val first = create(LocalTime.of(7, 0))
        val second = create(LocalTime.of(9, 30))
        val tue0930 = tue0700.plusSeconds(9000)
        assertEquals(setOf(id(first, 1, tue0700)), os.inexacts.keys)
        // Revoked in the evening and the app not opened: only 07:00 has an alarm left. It comes at 08:00, as late as
        // AlarmManager's window lets it, and its pass gives 09:30 an inexact alarm an hour and a half ahead.
        os.revokeExact()
        clock.now = tue0700.plusSeconds(3600)
        os.deliverInexact(id(first, 1, tue0700))
        val report = nextProcess().trigger(id(first, 1, tue0700), tue0700)
        assertEquals(TriggerKind.PLANNED to tue0930, os.inexacts[id(second, 1, tue0930)])
        assertTrue(id(second, 1, tue0930) in report.armed)
    }

    @Test
    fun heldBackBeyondThatHourItComesTooLateForAnOccurrenceDueByThen() = runTest {
        os.revocable = true
        val first = create(LocalTime.of(7, 0))
        val second = create(LocalTime.of(9, 30))
        val tue0930 = tue0700.plusSeconds(9000)
        val due = id(second, 1, tue0930)
        os.revokeExact()
        // A battery restriction holds the inexact alarm of 07:00 back until 09:45 (AlarmManager's window ends at 08:00): no
        // pass ran before 09:30, which had no alarm of its own.
        clock.now = tue0930.plusSeconds(900)
        os.deliverInexact(id(first, 1, tue0700))
        val report = nextProcess().trigger(id(first, 1, tue0700), tue0700)
        // 09:30 is 15 minutes past, beyond the 10 a late ring has: it is recorded as missed and not asked for (ADR 0016).
        val missed = ledger.entry(due)!!
        assertEquals(listOf(MemberEvent.RecoveryMissed(clock.now)), missed.events)
        assertTrue(missed.finalized)
        assertFalse(due in os.armed)
        assertFalse(due in report.armed)
        // The occurrences still ahead get their inexact alarms.
        val day = Duration.ofDays(1)
        assertEquals(
            setOf(id(first, 1, wed0700), id(first, 1, thu0700), id(second, 1, tue0930.plus(day)), id(second, 1, tue0930.plus(day).plus(day))),
            os.inexacts.keys,
        )
        assertTrue(report.inexact)
    }

    @Test
    fun anAlarmClockAskedAloneGetsTheInexactAlarmBesideIt() = runTest {
        // The inexact alarm was not asked with these alarm clocks (it was refused then).
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        val planned = mapOf(tue to (TriggerKind.PLANNED to tue0700), wed to (TriggerKind.PLANNED to wed0700))
        assertEquals(listOf(ReservationApi.ALARM_CLOCK, ReservationApi.ALARM_CLOCK), ledger.reservations().map { it.api })
        // Three seconds before 07:00 canScheduleExactAlarms is false, and another app's alarm clock comes before ours: whether
        // AlarmManager cancelled ours (revoked) or not (the battery exemption went) cannot be told.
        os.otherAlarmClock = tue0700.minusSeconds(2)
        clock.now = tue0700.minusSeconds(3)
        os.exact = false
        val report = nextProcess().reconcileAll("APP_START")
        // The inexact alarms are added, the one three seconds away too, and the alarm clocks are left as they are: one still
        // held rings at 07:00, one that went has its inexact alarm.
        assertEquals(setOf(tue, wed), report.armed.toSet())
        assertTrue(report.inexact)
        assertEquals(planned, os.inexacts)
        assertEquals(planned, os.alarmClocks)
        assertEquals(emptyList<String>(), os.replaced)
        assertEquals(listOf(ReservationApi.INEXACT, ReservationApi.INEXACT), ledger.reservations().map { it.api })
        // Asked once: the next pass asks nothing.
        val calls = os.calls.size
        assertEquals(ReconcileReport(inexact = true), nextProcess().reconcileAll("APP_START"))
        assertEquals(calls, os.calls.size)
    }

    @Test
    fun withThePermissionBackTheAlarmClockOfAPairIsAskedAgain() = runTest {
        os.revocable = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        // Another app's alarm clock at 06:00 comes before ours all along. The permission is revoked, and a pass sees that.
        os.otherAlarmClock = tue0700.minusSeconds(3600)
        os.revokeExact()
        assertEquals(ReconcileReport(armed = listOf(wed), inexact = true), nextProcess().reconcileAll("APP_START"))
        // Given back 40 seconds before 07:00. The records do not tell of the alarm clocks any more: Wednesday's is asked
        // again, while Tuesday's, which may be held and about to come, is not; that occurrence stands by its inexact alarm.
        os.exact = true
        clock.now = tue0700.minusSeconds(40)
        val calls = os.calls.size
        val report = nextProcess().reconcileAll("APP_START")
        assertEquals(listOf(alarmClock(wed)), os.calls.drop(calls))
        assertEquals(ReconcileReport(armed = listOf(wed), inexact = true), report)
        assertEquals(mapOf(wed to (TriggerKind.PLANNED to wed0700)), os.alarmClocks)
        assertEquals(mapOf(tue to ReservationApi.INEXACT, wed to ReservationApi.BOTH), apis())
        assertEquals(TriggerKind.PLANNED to tue0700, os.inexacts[tue])
        assertEquals(emptyList<String>(), os.replaced)
    }

    @Test
    fun aPairRevokedAndGivenBackBeforeAnyPassStillHasItsInexactAlarm() = runTest {
        os.revocable = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        // Revoked and given back with no pass in between: the check says exact again and the alarm clocks are gone. Another
        // app's alarm clock at 06:00 comes before ours, and the PendingIntents are still there, so nothing tells.
        os.otherAlarmClock = tue0700.minusSeconds(3600)
        os.dropExactAlarms()
        val calls = os.calls.size
        assertEquals(ReconcileReport(), nextProcess().reconcileAll("APP_START"))
        assertEquals(calls, os.calls.size)
        // The earliest occurrence still has a trigger, the inexact alarm of its pair (part 2 asks the alarm clocks again when
        // the permission is granted); the later one waits for a pass that can tell.
        assertEquals(setOf(tue), os.inexacts.keys)
        // Once the other app's has rung, the next alarm clock tells, and the alarm clocks are asked again, they alone.
        os.otherAlarmClock = null
        assertEquals(ReconcileReport(armed = listOf(tue, wed)), nextProcess().reconcileAll("APP_START"))
        assertEquals(listOf(alarmClock(tue), alarmClock(wed)), os.calls.drop(calls))
        assertEquals(setOf(tue, wed), os.alarmClocks.keys)
        assertEquals(emptyList<String>(), os.replaced)
    }

    @Test
    fun theInexactAlarmOfThePairRunsThePassThatFindsTheAlarmClocksGone() = runTest {
        os.revocable = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        val thu = id(alarm, 1, thu0700)
        // Revoked and given back in the evening with no pass, another app's alarm clock before ours all along. The revocation
        // ended the process, so by the morning nothing holds the alarm clocks' PendingIntents. 07:00 has no alarm clock: its
        // inexact alarm comes 30 seconds late.
        os.otherAlarmClock = tue0700.minusSeconds(3600)
        os.dropExactAlarms()
        os.collectAlarmClockIntents()
        clock.now = tue0700.plusSeconds(30)
        os.deliverInexact(tue)
        val calls = os.calls.size
        val report = nextProcess().trigger(tue, tue0700)
        // Its pass finds Wednesday's alarm clock gone and asks for it again, with the inexact alarm: it is the earliest now.
        assertEquals(listOf(alarmClock(wed), inexact(wed), alarmClock(thu)), os.calls.drop(calls))
        assertEquals(ReconcileReport(armed = listOf(wed, thu)), report)
        assertEquals(mapOf(wed to ReservationApi.BOTH, thu to ReservationApi.ALARM_CLOCK), apis() - tue)
    }

    @Test
    fun aRevokedAlarmClockWhosePendingIntentWasCollectedIsAskedAgainThoughAnotherHidesIt() = runTest {
        os.revocable = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        // Revoked and given back with no pass in between, another app's alarm clock before ours. The revocation ended the
        // process, so nothing held the alarm clocks' PendingIntents any more and the system let them go (redroid, Android 15:
        // within seconds). That tells, whatever the next alarm clock is; the inexact alarms still hold theirs.
        os.otherAlarmClock = tue0700.minusSeconds(3600)
        os.dropExactAlarms()
        os.collectAlarmClockIntents()
        val calls = os.calls.size
        val report = nextProcess().reconcileAll("APP_START")
        assertEquals("the alarm clocks alone", listOf(alarmClock(tue), alarmClock(wed)), os.calls.drop(calls))
        assertEquals(ReconcileReport(armed = listOf(tue, wed)), report)
        assertEquals(setOf(tue, wed), os.alarmClocks.keys)
        assertEquals(emptyList<String>(), os.replaced)
        assertEquals(mapOf(tue to ReservationApi.BOTH, wed to ReservationApi.ALARM_CLOCK), apis())
    }

    @Test
    fun aPairWhoseInexactAlarmWentWithTheAlarmClockIsAskedAgainInexactly() = runTest {
        os.revocable = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        // An inexact alarm asked less than 10 seconds before its trigger has no window, and a revocation takes it with the
        // alarm clock. Nothing holds its PendingIntent then: that tells, and it is asked again (Wednesday's, which had the
        // alarm clock alone, gets its inexact alarm as after any revocation).
        os.revokeExact()
        os.dropAlarm(tue)
        os.collect(tue)
        val calls = os.calls.size
        val report = nextProcess().reconcileAll("APP_START")
        assertEquals(listOf(inexact(tue), inexact(wed)), os.calls.drop(calls))
        assertEquals(ReconcileReport(armed = listOf(tue, wed), inexact = true), report)
        assertEquals(mapOf(tue to (TriggerKind.PLANNED to tue0700), wed to (TriggerKind.PLANNED to wed0700)), os.inexacts)
        assertEquals(emptyList<String>(), os.replaced)
        assertEquals(mapOf(tue to ReservationApi.INEXACT, wed to ReservationApi.INEXACT), apis())
    }

    @Test
    fun onlyTheAlarmOfAPairThatWentIsAskedAgain() = runTest {
        os.revocable = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        val pair = TriggerKind.PLANNED to tue0700
        assertEquals(pair, os.inexacts[tue])
        // Android 12. AlarmManager no longer holds the alarm clock of 07:00 and the system let its PendingIntent go; the
        // inexact alarm of the pair is held. Another app's alarm clock comes first, so the next alarm clock tells nothing.
        os.otherAlarmClock = tue0700.minusSeconds(1)
        os.alarmClocks.remove(tue)
        os.collect(OsAlarm.ALARM_CLOCK, tue)
        // The app is opened two seconds before 07:00.
        clock.now = tue0700.minusSeconds(2)
        val calls = os.calls.size
        val report = nextProcess().reconcileAll("APP_START")
        // The alarm clock is asked again, it alone: asking for the inexact alarm too would replace the one about to come and
        // put it at least 5 seconds out. (Wednesday's occurrence is the earliest still more than a minute away, and gets the
        // inexact alarm it did not have.)
        assertEquals(listOf(alarmClock(tue), inexact(wed)), os.calls.drop(calls))
        assertEquals(emptyList<String>(), os.replaced)
        assertEquals(pair, os.inexacts[tue])
        assertEquals(pair, os.alarmClocks[tue])
        assertEquals(ReconcileReport(armed = listOf(tue, wed)), report)
        assertEquals(mapOf(tue to ReservationApi.BOTH, wed to ReservationApi.BOTH), apis())
    }

    @Test
    fun theInexactAlarmOfAPairThatWentIsAskedAgainAlone() = runTest {
        os.revocable = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        // The other way round: the inexact alarm is gone with its PendingIntent, and the alarm clock is held.
        os.inexacts.remove(tue)
        os.collect(OsAlarm.INEXACT, tue)
        clock.now = tue0700.minusSeconds(90)
        val calls = os.calls.size
        val report = nextProcess().reconcileAll("APP_START")
        assertEquals(listOf(inexact(tue)), os.calls.drop(calls))
        assertEquals(emptyList<String>(), os.replaced)
        assertEquals(ReconcileReport(armed = listOf(tue)), report)
        assertEquals(TriggerKind.PLANNED to tue0700, os.alarmClocks[tue])
    }

    @Test
    fun anInexactAlarmThatWentIsNotAskedAgainWhereNothingWantsIt() = runTest {
        // The OS took both inexactly, and with the permission back the alarm clocks were added beside. No pair is kept here:
        // the permission cannot be revoked.
        os.answerInexact = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        os.answerInexact = false
        engine.reconcileAll("PERMISSION")
        assertEquals(mapOf(tue to ReservationApi.BOTH, wed to ReservationApi.BOTH), apis())
        // Tuesday's inexact alarm is gone with its PendingIntent. Its alarm clock stands, so nothing wants the inexact alarm:
        // it is not asked again, and the record tells of the alarm clock alone.
        os.inexacts.remove(tue)
        os.collect(OsAlarm.INEXACT, tue)
        val calls = os.calls.size
        assertEquals(ReconcileReport(), nextProcess().reconcileAll("APP_START"))
        assertEquals(calls, os.calls.size)
        assertEquals(mapOf(tue to ReservationApi.ALARM_CLOCK, wed to ReservationApi.BOTH), apis())
    }

    @Test
    fun aDueTriggerIsNotAskedAnewWhileOneOfItsAlarmsMayStillCome() = runTest {
        os.revocable = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val pair = TriggerKind.PLANNED to tue0700
        // 20 seconds past 07:00 and no trigger was recorded: the plan calls for a late ring now. The alarm clock's PendingIntent
        // is gone, but the inexact alarm of 07:00 is held and may be on its way: asking anew would replace it.
        os.alarmClocks.remove(tue)
        os.collect(OsAlarm.ALARM_CLOCK, tue)
        clock.now = tue0700.plusSeconds(20)
        val calls = os.calls.size
        nextProcess().reconcileAll("APP_START")
        assertEquals(emptyList<String>(), os.calls.drop(calls).filter { it.endsWith(tue) })
        assertEquals(pair, os.inexacts[tue])
        assertEquals(emptyList<String>(), os.replaced)
        // With both gone there is nothing to wait for: the late ring is asked at once.
        os.inexacts.remove(tue)
        os.collect(OsAlarm.INEXACT, tue)
        clock.now = tue0700.plusSeconds(25)
        assertTrue(tue in nextProcess().reconcileAll("APP_START").armed)
        assertEquals(TriggerKind.LATE to clock.now, os.alarmClocks[tue])
        assertEquals(TriggerKind.LATE to clock.now, os.inexacts[tue])
    }

    @Test
    fun thePairIsKeptForTheEarliestOccurrenceAndTwoHoursOn() = runTest {
        os.revocable = true
        // 07:00, 08:30 and 09:30 every day: after a revocation with no pass the inexact alarm of 07:00 may come as late as
        // 08:00, and its pass gives the rest theirs; 08:30 might be due before that pass ran, 09:30 not.
        val first = create(LocalTime.of(7, 0))
        val second = create(LocalTime.of(8, 30))
        val third = create(LocalTime.of(9, 30))
        val tue0830 = tue0700.plusSeconds(5400)
        val tue0930 = tue0700.plusSeconds(9000)
        assertEquals(setOf(id(first, 1, tue0700), id(second, 1, tue0830)), os.inexacts.keys)
        assertEquals(
            setOf(
                id(first, 1, tue0700), id(second, 1, tue0830), id(third, 1, tue0930),
                id(first, 1, wed0700), id(second, 1, tue0830.plus(Duration.ofDays(1))), id(third, 1, tue0930.plus(Duration.ofDays(1))),
            ),
            os.alarmClocks.keys,
        )
        assertEquals(8, os.alarmClocks.size + os.inexacts.size)
        // A pass that changes nothing asks nothing.
        val calls = os.calls.size
        assertEquals(ReconcileReport(), nextProcess().reconcileAll("APP_START"))
        assertEquals(calls, os.calls.size)
    }

    @Test
    fun thePairGoesByTheEarliestOccurrenceMoreThanAMinuteAway() = runTest {
        os.revocable = true
        // Saved 30 seconds before 07:00: an inexact alarm asked this close may have no window, and a revocation takes an alarm
        // without one. So the occurrence after it has the pair as well.
        clock.now = tue0700.minusSeconds(30)
        val alarm = create()
        assertEquals(mapOf(id(alarm, 1, tue0700) to ReservationApi.BOTH, id(alarm, 1, wed0700) to ReservationApi.BOTH), apis())
    }

    @Test
    fun whereThePermissionCannotBeRevokedNoPairIsAsked() = runTest {
        // API 33+ (USE_EXACT_ALARM) and below 31: one alarm an occurrence.
        create()
        assertEquals(emptyMap<String, Any>(), os.inexacts)
        assertEquals(2, os.alarmClocks.size)
    }

    @Test
    fun atAlarmManagersLimitTheFarthestOccurrenceIsLeftWithoutAndTold() = runTest {
        // AlarmManager lets an app hold 500 alarms; here three.
        os.cap = 3
        val first = create(LocalTime.of(7, 0))
        // The fourth alarm is refused (IllegalStateException on a device): the pass goes on, the save is told as failed and
        // the occurrence written down as failed.
        val second = create(LocalTime.of(8, 0))
        val tue0800 = tue0700.plusSeconds(3600)
        val wed0800 = wed0700.plusSeconds(3600)
        val last = id(second, 1, wed0800)
        assertEquals(SaveNotice.Failed(second), local.notice.value)
        assertEquals(setOf(id(first, 1, tue0700), id(first, 1, wed0700), id(second, 1, tue0800)), os.alarmClocks.keys)
        assertEquals(ReservationApi.FAILED, apis()[last])
        // Every pass asks for it again and tells of it, with nothing thrown and nothing else touched.
        val calls = os.calls.size
        assertEquals(ReconcileReport(failed = listOf(last)), nextProcess().reconcileAll("APP_START"))
        assertEquals(listOf(alarmClock(last), inexact(last)), os.calls.drop(calls))
        assertEquals(emptyList<String>(), os.replaced)
        // 07:00 rings: its alarm is gone from AlarmManager. The room goes to the nearest occurrence without an alarm,
        // Wednesday 08:00, not to Thursday 07:00, which the plan adds now.
        clock.now = tue0700.plusSeconds(1)
        os.deliver(id(first, 1, tue0700))
        val report = nextProcess().trigger(id(first, 1, tue0700), tue0700)
        assertEquals(ReconcileReport(armed = listOf(last), failed = listOf(id(first, 1, thu0700))), report)
        assertEquals(setOf(id(first, 1, wed0700), id(second, 1, tue0800), last), os.alarmClocks.keys)
    }

    @Test
    fun whatNothingWantsMakesRoomFirst() = runTest {
        // AlarmManager has room for one alarm, and a reservation nothing wants holds it.
        val stray = "11111111-2222-5333-8444-555555555555"
        os.arm(OsAlarm.ALARM_CLOCK, stray, "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee", TriggerKind.PLANNED, thu0700)
        ledger.putReservation(Reservation(stray, "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee", TriggerKind.PLANNED, thu0700, null, ReservationApi.ALARM_CLOCK, 7, clock.now))
        os.cap = 1
        val at = Instant.parse("2026-12-21T10:00:00Z")
        val alarm = create(LocalTime.of(19, 0), emptySet())
        assertEquals(SaveNotice.Saved(alarm, at, limited = false), local.notice.value)
        assertEquals(mapOf(id(alarm, 1, at) to (TriggerKind.PLANNED to at)), os.alarmClocks)
    }

    @Test
    fun whenEverythingIsAskedAgainTheNearestOccurrencesComeFirst() = runTest {
        val first = create(LocalTime.of(7, 0))
        val second = create(LocalTime.of(8, 0))
        val tue0800 = tue0700.plusSeconds(3600)
        // A force-stop took everything, and AlarmManager has room for two alarms only.
        os.forceStop(cancelsPendingIntents = false)
        os.cap = 2
        val report = nextProcess().reconcileAll("APP_START")
        // Tuesday's two, not the two of the first alarm.
        assertEquals(setOf(id(first, 1, tue0700), id(second, 1, tue0800)), os.alarmClocks.keys)
        assertEquals(listOf(id(first, 1, tue0700), id(second, 1, tue0800)), report.armed)
        assertEquals(listOf(id(first, 1, wed0700), id(second, 1, wed0700.plusSeconds(3600))), report.failed)
    }

    @Test
    fun aRefusedInexactAlarmOfAPairLeavesTheAlarmClockAndIsAskedAgain() = runTest {
        os.revocable = true
        // Room for one alarm, and a one-time alarm an hour from now: its alarm clock is taken and the inexact alarm of the
        // pair refused. That is no failure, and the occurrence is not limited: the alarm clock stands.
        os.cap = 1
        val at = Instant.parse("2026-12-21T10:00:00Z")
        val alarm = create(LocalTime.of(19, 0), emptySet())
        val once = id(alarm, 1, at)
        assertEquals(SaveNotice.Saved(alarm, at, limited = false), local.notice.value)
        assertEquals(mapOf(once to ReservationApi.ALARM_CLOCK), apis())
        // It is asked again at every pass, the alarm clock untouched …
        val calls = os.calls.size
        assertEquals(ReconcileReport(), nextProcess().reconcileAll("APP_START"))
        assertEquals(listOf(inexact(once)), os.calls.drop(calls))
        assertEquals(emptyList<String>(), os.replaced)
        // … and added once there is room.
        os.cap = Int.MAX_VALUE
        assertEquals(ReconcileReport(armed = listOf(once)), nextProcess().reconcileAll("APP_START"))
        assertEquals(mapOf(once to ReservationApi.BOTH), apis())
        assertEquals(mapOf(once to (TriggerKind.PLANNED to at)), os.alarmClocks)
        assertEquals(emptyList<String>(), os.replaced)
    }

    @Test
    fun withoutThePermissionARefusedInexactAlarmLeavesTheAlarmClockAsItIs() = runTest {
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        val planned = mapOf(tue to (TriggerKind.PLANNED to tue0700), wed to (TriggerKind.PLANNED to wed0700))
        // The exact check is false, and AlarmManager refuses the inexact alarms. Whether it still holds the alarm clocks cannot
        // be told: nothing can be vouched for (failed), and the alarm clocks are not cancelled.
        os.exact = false
        os.refuse = true
        assertEquals(ReconcileReport(failed = listOf(tue, wed)), nextProcess().reconcileAll("APP_START"))
        assertEquals(planned, os.alarmClocks)
        assertEquals(emptyList<String>(), os.replaced)
        assertEquals(mapOf(tue to ReservationApi.FAILED, wed to ReservationApi.FAILED), apis())
        // Taken at the next pass, beside the alarm clocks.
        os.refuse = false
        assertEquals(ReconcileReport(armed = listOf(tue, wed), inexact = true), nextProcess().reconcileAll("APP_START"))
        assertEquals(planned, os.alarmClocks)
        assertEquals(planned, os.inexacts)
        assertEquals(emptyList<String>(), os.replaced)
    }

    @Test
    fun anAlarmClockRefusedForAPairLeavesTheInexactAlarmAndIsToldAsLimited() = runTest {
        os.revocable = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        // The alarm clock of 07:00 is gone (its PendingIntent too), and AlarmManager refuses to take it again.
        os.alarmClocks.remove(tue)
        os.collect(OsAlarm.ALARM_CLOCK, tue)
        os.refuse = true
        val report = nextProcess().reconcileAll("APP_START")
        // The occurrence stands by its inexact alarm, which is not touched: limited, not failed.
        assertEquals(ReconcileReport(inexact = true), report)
        assertEquals(mapOf(tue to ReservationApi.INEXACT, wed to ReservationApi.ALARM_CLOCK), apis())
        assertEquals(TriggerKind.PLANNED to tue0700, os.inexacts[tue])
        assertEquals(emptyList<String>(), os.replaced)
        os.refuse = false
        assertEquals(ReconcileReport(armed = listOf(tue)), nextProcess().reconcileAll("APP_START"))
        assertEquals(ReservationApi.BOTH, apis()[tue])
    }

    @Test
    fun aChangeOfTriggerAlarmManagerRefusesLeavesTheReservationAsItWas() = runTest {
        // Asked without the exact permission: inexact alarms.
        os.exact = false
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val thu = id(alarm, 1, thu0700)
        val asked = TriggerKind.PLANNED to tue0700
        val record = ledger.reservations().single { it.occurrenceId == tue }
        // 07:02, and the inexact alarm of 07:00 has not come: the plan calls for a late ring now. The app holds as many alarms
        // as AlarmManager lets it (500 on a device; here two), so the alarm that would replace it is refused.
        os.cap = 2
        clock.now = tue0700.plusSeconds(120)
        val calls = os.calls.size
        val report = nextProcess().reconcileAll("APP_START")
        assertEquals(listOf(inexact(tue), inexact(thu)), os.calls.drop(calls))
        // AlarmManager refuses before it removes anything: the alarm of 07:00 is still held. It is not cancelled, and the
        // record tells of it as before: limited, not failed. (Thursday's occurrence, which never had an alarm, failed.)
        assertEquals(asked, os.inexacts[tue])
        assertEquals(emptyList<String>(), os.replaced)
        assertEquals(record, ledger.reservations().single { it.occurrenceId == tue })
        assertEquals(ReconcileReport(failed = listOf(thu), inexact = true), report)
        // Every pass asks again, and nothing changes while AlarmManager refuses.
        clock.now = tue0700.plusSeconds(180)
        assertEquals(ReconcileReport(failed = listOf(thu), inexact = true), nextProcess().reconcileAll("APP_START"))
        assertEquals(asked, os.inexacts[tue])
        assertEquals(emptyList<String>(), os.replaced)
        assertEquals(record, ledger.reservations().single { it.occurrenceId == tue })
        // At 07:04 it comes, telling the moment it was asked for. That is the record's: the trigger is recorded with the ring it
        // starts, and no new late ring is asked, with room or without: a later process asks for that ring again, resumed.
        clock.now = tue0700.plusSeconds(240)
        val trigger = DeliveredTrigger(tue, os.inexacts.getValue(tue).second)
        os.deliverInexact(tue)
        val before = os.calls.size
        nextProcess().trigger(trigger.occurrenceId, trigger.at)
        assertEquals(clock.now, ledger.reservations().single { it.occurrenceId == tue }.deliveredAt)
        assertEquals(1, started(tue).size)
        os.cap = Int.MAX_VALUE
        clock.now = tue0700.plusSeconds(300)
        nextProcess().reconcileAll("APP_START")
        assertEquals(listOf(inexact(tue)), os.calls.drop(before).filter { it.endsWith(tue) })
        assertEquals(TriggerKind.RESUME to clock.now, os.inexacts[tue])
    }

    @Test
    fun aRefusedChangeOfTriggerIsMadeOnceThereIsRoom() = runTest {
        os.exact = false
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        os.cap = 2
        clock.now = tue0700.plusSeconds(120)
        nextProcess().reconcileAll("APP_START")
        assertEquals(TriggerKind.PLANNED to tue0700, os.inexacts[tue])
        // Room again a minute later, the alarm of 07:00 still not come: the late ring replaces it.
        os.cap = Int.MAX_VALUE
        clock.now = tue0700.plusSeconds(180)
        assertTrue(tue in nextProcess().reconcileAll("APP_START").armed)
        assertEquals(TriggerKind.LATE to clock.now, os.inexacts[tue])
        val record = ledger.reservations().single { it.occurrenceId == tue }
        assertEquals(TriggerKind.LATE to clock.now, record.kind to record.triggerAt)
        assertEquals(ReservationApi.INEXACT, record.api)
    }

    @Test
    fun aRefusedChangeOfTriggerLeavesBothAlarmsOfAPair() = runTest {
        os.revocable = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        // Tuesday's pair stands for another moment than the plan now gives (part 2: a snooze whose end moved with the clock).
        val old = TriggerKind.PLANNED to tue0700.minusSeconds(600)
        os.alarmClocks[tue] = old
        os.inexacts[tue] = old
        val record = ledger.reservations().single { it.occurrenceId == tue }.copy(triggerAt = old.second)
        ledger.putReservation(record)
        // AlarmManager has no room: neither alarm can be replaced, and both are held as they were.
        os.cap = os.alarmClocks.size + os.inexacts.size
        val calls = os.calls.size
        assertEquals(ReconcileReport(), nextProcess().reconcileAll("APP_START"))
        assertEquals(listOf(alarmClock(tue), inexact(tue)), os.calls.drop(calls))
        assertEquals(old, os.alarmClocks[tue])
        assertEquals(old, os.inexacts[tue])
        assertEquals(emptyList<String>(), os.replaced)
        assertEquals(record, ledger.reservations().single { it.occurrenceId == tue })
        // With room both are asked for the moment the plan gives.
        os.cap = Int.MAX_VALUE
        assertEquals(ReconcileReport(armed = listOf(tue)), nextProcess().reconcileAll("APP_START"))
        assertEquals(TriggerKind.PLANNED to tue0700, os.alarmClocks[tue])
        assertEquals(TriggerKind.PLANNED to tue0700, os.inexacts[tue])
        assertEquals(tue0700, ledger.reservations().single { it.occurrenceId == tue }.triggerAt)
    }

    @Test
    fun withoutThePermissionARefusedChangeOfTriggerTellsOfTheInexactAlarmAlone() = runTest {
        os.revocable = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        val old = TriggerKind.PLANNED to tue0700.minusSeconds(600)
        os.alarmClocks[tue] = old
        os.inexacts[tue] = old
        ledger.putReservation(ledger.reservations().single { it.occurrenceId == tue }.copy(triggerAt = old.second))
        // The exact check is false, and AlarmManager refuses the inexact alarm for the moment the plan gives. Nothing is
        // cancelled: the inexact alarm of the old moment is still held, and the alarm clock is left as it is. Whether that
        // one went with the permission cannot be told, so the record tells of the inexact alarm alone: limited.
        os.exact = false
        os.cap = os.alarmClocks.size + os.inexacts.size
        assertEquals(ReconcileReport(failed = listOf(wed), inexact = true), nextProcess().reconcileAll("APP_START"))
        assertEquals(old, os.inexacts[tue])
        assertEquals(old, os.alarmClocks[tue])
        assertEquals(emptyList<String>(), os.replaced)
        val record = ledger.reservations().single { it.occurrenceId == tue }
        assertEquals(old, record.kind to record.triggerAt)
        assertEquals(ReservationApi.INEXACT, record.api)
    }

    @Test
    fun aRefusedChangeOfTriggerWithNothingLeftOfTheOldOneIsToldAsFailed() = runTest {
        os.revocable = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        ledger.putReservation(ledger.reservations().single { it.occurrenceId == tue }.copy(triggerAt = tue0700.minusSeconds(600)))
        // Both alarms of the old moment are gone, and their PendingIntents with them: that is proof. AlarmManager refuses the
        // new ones, and there is nothing left to stand by.
        os.dropAlarm(tue)
        os.collect(tue)
        os.refuse = true
        assertEquals(ReconcileReport(failed = listOf(tue)), nextProcess().reconcileAll("APP_START"))
        assertEquals(ReservationApi.FAILED, apis()[tue])
        // Asked for the moment the plan gives once AlarmManager takes it.
        os.refuse = false
        assertEquals(ReconcileReport(armed = listOf(tue)), nextProcess().reconcileAll("APP_START"))
        assertEquals(TriggerKind.PLANNED to tue0700, os.alarmClocks[tue])
        assertEquals(TriggerKind.PLANNED to tue0700, os.inexacts[tue])
    }

    @Test
    fun aRefusedLateRingLeavesTheInexactAlarmOfAnAlarmClockThatDidNotCome() = runTest {
        os.revocable = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val thu = id(alarm, 1, thu0700)
        val asked = TriggerKind.PLANNED to tue0700
        // 07:02 and no trigger was recorded. An alarm clock comes on time, so AlarmManager no longer holds the one of 07:00;
        // the inexact alarm of the pair may still come. AlarmManager is full and refuses the late ring.
        os.alarmClocks.remove(tue)
        os.cap = os.alarmClocks.size + os.inexacts.size
        clock.now = tue0700.plusSeconds(120)
        val report = nextProcess().reconcileAll("APP_START")
        // The inexact alarm of 07:00 is neither replaced nor cancelled, and the record tells of it alone: limited.
        assertEquals(asked, os.inexacts[tue])
        assertEquals(emptyList<String>(), os.replaced)
        val record = ledger.reservations().single { it.occurrenceId == tue }
        assertEquals(asked, record.kind to record.triggerAt)
        assertEquals(ReservationApi.INEXACT, record.api)
        assertEquals(ReconcileReport(failed = listOf(thu), inexact = true), report)
        // The next pass asks again and is refused again: nothing changes.
        clock.now = tue0700.plusSeconds(150)
        assertEquals(ReconcileReport(failed = listOf(thu), inexact = true), nextProcess().reconcileAll("APP_START"))
        assertEquals(asked, os.inexacts[tue])
        assertEquals(emptyList<String>(), os.replaced)
        assertEquals(record, ledger.reservations().single { it.occurrenceId == tue })
        // It comes a minute later for 07:00, the moment the record still tells: recorded, and the late ring is not asked again.
        clock.now = tue0700.plusSeconds(180)
        val trigger = DeliveredTrigger(tue, os.inexacts.getValue(tue).second)
        os.deliverInexact(tue)
        os.cap = Int.MAX_VALUE
        val calls = os.calls.size
        nextProcess().trigger(trigger.occurrenceId, trigger.at)
        assertEquals(clock.now, ledger.reservations().single { it.occurrenceId == tue }.deliveredAt)
        assertEquals(emptyList<String>(), os.calls.drop(calls).filter { it.endsWith(tue) })
    }

    @Test
    fun aRefusedLateRingWithNoAlarmLeftIsToldAsFailed() = runTest {
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val thu = id(alarm, 1, thu0700)
        // The trigger of 07:00 left AlarmManager and never reached the receiver (the process died first). At 07:02 the late
        // ring is refused, and nothing is left that could still come: an alarm clock comes on time.
        os.deliver(tue)
        os.cap = os.alarmClocks.size
        clock.now = tue0700.plusSeconds(120)
        assertEquals(ReconcileReport(failed = listOf(tue, thu)), nextProcess().reconcileAll("APP_START"))
        assertEquals(ReservationApi.FAILED, apis()[tue])
        // With room it is asked.
        os.cap = Int.MAX_VALUE
        clock.now = tue0700.plusSeconds(150)
        assertTrue(tue in nextProcess().reconcileAll("APP_START").armed)
        assertEquals(TriggerKind.LATE to clock.now, os.alarmClocks[tue])
    }

    @Test
    fun onceAnAlarmIsTakenForTheNewTriggerTheOtherOfTheOldOneDoesNotStay() = runTest {
        os.revocable = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        val thu = id(alarm, 1, thu0700)
        // 07:02 and no trigger was recorded. The alarm clock of 07:00 left AlarmManager, which has room for one alarm: the
        // late ring's alarm clock is taken, and the inexact alarm that would replace the one of 07:00 is refused.
        os.deliverAlarmClock(tue)
        os.cap = os.alarmClocks.size + os.inexacts.size + 1
        clock.now = tue0700.plusSeconds(120)
        val report = nextProcess().reconcileAll("APP_START")
        // The occurrence is of the late ring now, by its alarm clock. The inexact alarm of 07:00 would come for a moment
        // nothing waits for: it is cancelled, and its room goes to the next occurrence in line.
        assertEquals(TriggerKind.LATE to clock.now, os.alarmClocks[tue])
        assertFalse(tue in os.inexacts)
        assertEquals(listOf(inexact(tue)), os.replaced)
        val record = ledger.reservations().single { it.occurrenceId == tue }
        assertEquals(TriggerKind.LATE to clock.now, record.kind to record.triggerAt)
        assertEquals(ReservationApi.ALARM_CLOCK, record.api)
        // The late ring is looked at again once it would have come.
        val recheck = clock.now.plus(AlarmEngine.FUTURITY).plus(AlarmEngine.SLACK).plusMillis(1)
        assertEquals(ReconcileReport(armed = listOf(tue, wed), failed = listOf(thu), recheckAt = recheck), report)
        assertEquals(TriggerKind.PLANNED to wed0700, os.inexacts[wed])
    }

    @Test
    fun afterAForceStopARefusedReservationIsNotTakenToStand() = runTest {
        os.exact = false
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        // A force-stop took every alarm (before Android 15 their PendingIntents stay), and AlarmManager refuses them all at
        // the pass that finds out.
        os.forceStop(cancelsPendingIntents = false)
        os.refuse = true
        assertEquals(ReconcileReport(failed = listOf(tue, wed)), nextProcess().reconcileAll("APP_START"))
        assertEquals(mapOf(tue to ReservationApi.FAILED, wed to ReservationApi.FAILED), apis())
        // The sentinel stands again and the PendingIntents are there: only the records tell that nothing is held. So the
        // next pass asks again.
        os.refuse = false
        assertEquals(ReconcileReport(armed = listOf(tue, wed), inexact = true), nextProcess().reconcileAll("APP_START"))
        assertEquals(setOf(tue, wed), os.inexacts.keys)
    }

    @Test
    fun aRefusalAfterTheSentinelWentCancelsNoAlarmStillHeld() = runTest {
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        val planned = mapOf(tue to (TriggerKind.PLANNED to tue0700), wed to (TriggerKind.PLANNED to wed0700))
        // The app was disabled and enabled again: the sentinel job is gone, and AlarmManager kept the alarms. Everything is
        // asked again, and refused. Nothing can be vouched for (failed), and nothing is cancelled: what is held still rings.
        os.sentinel = false
        os.refuse = true
        assertEquals(ReconcileReport(failed = listOf(tue, wed)), nextProcess().reconcileAll("APP_START"))
        assertEquals(planned, os.alarmClocks)
        assertEquals(emptyList<String>(), os.replaced)
        assertEquals(mapOf(tue to ReservationApi.FAILED, wed to ReservationApi.FAILED), apis())
    }

    @Test
    fun aRefusedSnoozeLeavesTheAlarmOfThePairStillToComeAndItsPassAsksAgain() = runTest {
        os.revocable = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        // 07:00: the alarm clock comes and rings, and the ring is snoozed for five minutes at 07:00:30. By then
        // AlarmManager is full again (the room the alarm clock left went to the next occurrences), and refuses the snooze.
        clock.now = tue0700
        os.deliverAlarmClock(tue)
        engine.trigger(tue, tue0700)
        clock.now = tue0700.plusSeconds(30)
        assertTrue(engine.answer(tue, RingAction.SNOOZE) is ActOutcome.Applied)
        os.cap = os.alarmClocks.size + os.inexacts.size
        assertEquals(ReconcileReport(failed = listOf(tue)), engine.reconcileAll("SNOOZE"))
        // Nothing was taken, so nothing is cancelled: the inexact alarm of 07:00, still to come, will run a pass.
        assertEquals(TriggerKind.PLANNED to tue0700, os.inexacts[tue])
        assertEquals(emptyList<String>(), os.replaced)
        // It comes ten seconds later and leaves room for one alarm: its pass asks for the snooze.
        clock.now = tue0700.plusSeconds(40)
        os.deliverInexact(tue)
        val report = engine.trigger(tue, tue0700)
        assertEquals(listOf(tue), report.armed)
        assertEquals(TriggerKind.SNOOZE to tue0700.plusSeconds(330), os.alarmClocks[tue])
        assertEquals(ReservationApi.ALARM_CLOCK, apis()[tue])
    }

    @Test
    fun aForceStopWithoutTheExactPermissionIsAskedAgainInexactly() = runTest {
        os.revocable = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        os.exact = false
        assertEquals(ReconcileReport(armed = listOf(wed), inexact = true), nextProcess().reconcileAll("APP_START"))
        // A force-stop takes every alarm, the inexact ones too: the sentinel tells.
        os.forceStop(cancelsPendingIntents = false)
        clock.now = tue0700.minusSeconds(30)
        val report = nextProcess().reconcileAll("APP_START")
        assertEquals(setOf(tue, wed), report.armed.toSet())
        assertEquals(mapOf(tue to (TriggerKind.PLANNED to tue0700), wed to (TriggerKind.PLANNED to wed0700)), os.inexacts)
        assertEquals(emptyMap<String, Any>(), os.alarmClocks)
    }

    @Test
    fun anAlarmClockOfAnotherMomentDoesNotStayBesideTheInexactAlarm() = runTest {
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        // The reservation was asked for another moment than the plan now gives (part 2: a snooze whose end moved with the
        // clock), and the exact check is false: the inexact alarm is asked for the new moment, and the alarm clock of the old
        // one, which may still be held, is cancelled; it would come for a moment nothing waits for.
        val reservation = ledger.reservations().single { it.occurrenceId == tue }
        ledger.putReservation(reservation.copy(triggerAt = tue0700.minusSeconds(600)))
        os.exact = false
        val report = nextProcess().reconcileAll("APP_START")
        assertTrue(tue in report.armed)
        assertEquals(TriggerKind.PLANNED to tue0700, os.inexacts[tue])
        assertFalse(tue in os.alarmClocks)
    }

    @Test
    fun anInexactAlarmOfAnotherMomentDoesNotStayBesideTheAlarmClock() = runTest {
        // Asked without the exact permission: inexact alarms.
        os.exact = false
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        // The reservation was asked for another moment than the plan now gives, and the permission is there: the alarm clock
        // is asked for the new moment, and the inexact alarm of the old one is cancelled.
        val reservation = ledger.reservations().single { it.occurrenceId == tue }
        ledger.putReservation(reservation.copy(triggerAt = tue0700.minusSeconds(600)))
        os.exact = true
        val report = nextProcess().reconcileAll("APP_START")
        assertTrue(tue in report.armed)
        assertEquals(TriggerKind.PLANNED to tue0700, os.alarmClocks[tue])
        assertFalse(tue in os.inexacts)
        assertEquals(ReservationApi.ALARM_CLOCK, apis()[tue])
    }

    @Test
    fun anAlarmAskedAgainKeepsTheMomentItsRecordTellsOf() = runTest {
        val alarm = create()
        val late = id(alarm, 1, tue0700)
        // The phone was off at 07:00: five minutes late the ring is asked for now.
        os.reboot()
        clock.now = tue0700.plusSeconds(300)
        nextProcess().reconcileAll("BOOT")
        val askedFor = clock.now
        // Twenty seconds on its PendingIntent is gone, and the alarm with it. It is asked again for the moment the record
        // tells of: that is the moment its trigger carries, and the one the delivery is recorded on.
        os.cancelPendingIntent(late)
        clock.now = askedFor.plusSeconds(20)
        assertEquals(listOf(late), nextProcess().reconcileAll("APP_START").armed)
        assertEquals(TriggerKind.LATE to askedFor, os.alarmClocks[late])
        assertEquals(askedFor, ledger.reservations().single { it.occurrenceId == late }.triggerAt)
    }

    @Test
    fun theSecondTriggerOfAPairChangesNothing() = runTest {
        os.revocable = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        // 07:00: the alarm clock comes and rings.
        clock.now = tue0700.plusSeconds(1)
        os.deliverAlarmClock(tue)
        engine.trigger(tue, tue0700)
        // The inexact alarm of the pair comes 20 seconds later, for the same moment, while the ring goes on: it is recorded
        // already, and its pass asks nothing.
        clock.now = tue0700.plusSeconds(20)
        os.deliverInexact(tue)
        val calls = os.calls.size
        assertEquals(TriggerOutcome.AlreadyRinging(tue), engine.onTrigger(DeliveredTrigger(tue, tue0700)))
        assertEquals(ReconcileReport(), engine.reconcileAll("TRIGGER"))
        assertEquals(calls, os.calls.size)
        assertEquals(tue0700.plusSeconds(1), ledger.reservations().single { it.occurrenceId == tue }.deliveredAt)
    }

    @Test
    fun aTriggerOfAnEarlierMomentIsNotTheSnoozesTrigger() = runTest {
        os.revocable = true
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        // 07:00: the alarm clock comes and rings, and the ring is snoozed for five minutes at 07:00:30.
        clock.now = tue0700
        os.deliverAlarmClock(tue)
        engine.trigger(tue, tue0700)
        clock.now = tue0700.plusSeconds(30)
        assertTrue(engine.answer(tue, RingAction.SNOOZE) is ActOutcome.Applied)
        // The inexact alarm of 07:00 leaves AlarmManager just before the snooze is asked: its trigger is on the way.
        os.deliverInexact(tue)
        engine.reconcileAll("SNOOZE")
        val snoozeEnd = tue0700.plusSeconds(330)
        assertEquals(TriggerKind.SNOOZE to snoozeEnd, os.alarmClocks[tue])
        assertEquals(TriggerKind.SNOOZE to snoozeEnd, os.inexacts[tue])
        // It arrives after the snooze was asked. It was asked for 07:00, not for the snooze's end: that reservation is left as
        // it is, and nothing is asked.
        val calls = os.calls.size
        assertEquals(ReconcileReport(), engine.trigger(tue, tue0700))
        assertEquals(calls, os.calls.size)
        assertEquals(null, ledger.reservations().single { it.occurrenceId == tue }.deliveredAt)
        // So a force-stop before the snooze ends is still recovered.
        os.forceStop(cancelsPendingIntents = false)
        assertTrue(tue in nextProcess().reconcileAll("APP_START").armed)
        assertEquals(TriggerKind.SNOOZE to snoozeEnd, os.alarmClocks[tue])
    }

    @Test
    fun aTriggerThatDoesNotTellItsMomentRingsByTheStateAndItsRingRecordsTheDelivery() = runTest {
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        // A trigger without its moment (asked by an earlier version): the state calls the ring due, and the ring it starts
        // records the reservation whose trigger is not after now as delivered.
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        val calls = os.calls.size
        engine.trigger(tue, null)
        assertEquals(listOf(alarmClock(id(alarm, 1, thu0700))), os.calls.drop(calls))
        assertEquals(1, started(tue).size)
        assertEquals(clock.now, ledger.reservations().single { it.occurrenceId == tue }.deliveredAt)
    }

    @Test
    fun aTriggerThatRangIsNeverAskedAgainAsANewRing() = runTest {
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        // 07:00 comes: AlarmManager lets the alarm go, and the trigger rings it here.
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        val calls = os.calls.size
        engine.trigger(tue, tue0700)
        assertEquals("only the next occurrence is added", listOf(alarmClock(id(alarm, 1, thu0700))), os.calls.drop(calls))
        assertEquals(tue0700.plusSeconds(1), ledger.reservations().single { it.occurrenceId == tue }.deliveredAt)
        val cycle = started(tue).single().cycleId
        // Unanswered, the ledger says it rings. A new process with its PendingIntent collected, a reboot, a force-stop: each
        // asks for that ring again, resumed from now, and none for a new late ring.
        clock.now = tue0700.plusSeconds(90)
        os.collect(tue)
        nextProcess().reconcileAll("APP_START")
        assertEquals(TriggerKind.RESUME to clock.now, os.armed[tue])
        os.reboot()
        clock.now = tue0700.plusSeconds(120)
        nextProcess().reconcileAll("BOOT")
        assertEquals(TriggerKind.RESUME to clock.now, os.armed[tue])
        os.forceStop(cancelsPendingIntents = false)
        clock.now = tue0700.plusSeconds(150)
        val last = nextProcess()
        last.reconcileAll("APP_START")
        assertEquals(TriggerKind.RESUME to clock.now, os.armed[tue])
        os.deliver(tue)
        val resumed = (last.onTrigger(DeliveredTrigger(tue, clock.now)) as TriggerOutcome.Start).ring
        assertTrue(resumed.resumed)
        assertEquals(listOf(cycle), started(tue).map { it.cycleId })
    }

    @Test
    fun aDeliveredTriggerIsNotAskedAgainWhenTheClockGoesBack() = runTest {
        val alarm = create()
        val tue = id(alarm, 1, tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        // The clock is set back to 06:50 before the receiver runs: the state says not yet, and nothing rings. The plan makes
        // 07:00 again, the occurrence whose trigger came (PRD 6.3.9): it is not asked again.
        clock.now = tue0700.minusSeconds(600)
        assertEquals(TriggerOutcome.NoRing("REGISTER"), engine.onTrigger(DeliveredTrigger(tue, tue0700)))
        val calls = os.calls.size
        assertFalse(tue in nextProcess().reconcileAll("APP_START").armed)
        assertEquals(emptyList<String>(), os.calls.drop(calls).filter { it.endsWith(tue) })
        // Once 07:00 is past again the plan calls it due, and that trigger rang nothing: the next pass asks the late ring.
        clock.now = tue0700.plusSeconds(60)
        nextProcess().reconcileAll("APP_START")
        assertEquals(TriggerKind.LATE to clock.now, os.armed[tue])
    }

    @Test
    fun aLateTriggerThatRangIsNotAskedAgain() = runTest {
        val alarm = create()
        val late = id(alarm, 1, tue0700)
        // The phone was off at 07:00: five minutes late it is asked to ring now.
        os.reboot()
        clock.now = tue0700.plusSeconds(300)
        nextProcess().reconcileAll("BOOT")
        val askedFor = clock.now
        assertEquals(TriggerKind.LATE to askedFor, os.armed[late])
        // Its trigger starts a new process and rings; later that process ends, and the PendingIntent is collected.
        clock.now = clock.now.plusSeconds(5)
        os.deliver(late)
        nextProcess().trigger(late, askedFor)
        assertEquals(clock.now, ledger.reservations().single { it.occurrenceId == late }.deliveredAt)
        val cycle = started(late).single().cycleId
        clock.now = clock.now.plusSeconds(120)
        os.collect(late)
        // The next process asks for that ring again, resumed from now: no new late ring.
        val next = nextProcess()
        next.reconcileAll("APP_START")
        assertEquals(TriggerKind.RESUME to clock.now, os.armed[late])
        os.deliver(late)
        assertEquals(cycle, (next.onTrigger(DeliveredTrigger(late, clock.now)) as TriggerOutcome.Start).ring.cycleId)
        assertEquals(listOf(cycle), started(late).map { it.cycleId })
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
        engine.trigger(a, tue0700)
        engine.trigger(b, tue0700)
        assertEquals("only the next occurrences", setOf(alarmClock(id(first, 1, thu0700)), alarmClock(id(second, 1, thu0700))), os.calls.drop(calls).toSet())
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

    /**
     * An inexact late ring is asked with no window (its moment is now), so AlarmManager lets it go FUTURITY after it took it
     * unless it holds it back: Doze and the standby buckets by the app's allow-while-idle deliveries of late, which a request
     * asked again meets the same way, so asking again does not push it back. Within a minute of that it is left as it is (one
     * on its way is not delivered twice); after it, its PendingIntent proves nothing (the process that took it may have ended
     * before recording it), and it is asked again (ADR 0038 decision 10).
     */
    @Test
    fun anInexactLateRingIsLeftAMinuteAndThenAskedAgain() = runTest {
        val alarm = create()
        val late = id(alarm, 1, tue0700)
        os.exact = false
        os.reboot()
        clock.now = tue0700.plusSeconds(300)
        val asked = clock.now
        nextProcess().reconcileAll("BOOT")
        assertEquals(TriggerKind.LATE to asked, os.armed[late])
        clock.now = asked.plusSeconds(50)
        val calls = os.calls.size
        val doubt = asked.plus(AlarmEngine.FUTURITY).plus(AlarmEngine.NEAR).plusMillis(1)
        assertEquals(ReconcileReport(inexact = true, recheckAt = doubt), nextProcess().reconcileAll("APP_START"))
        assertEquals(calls, os.calls.size)
        // The process that took it ended before recording it; the PendingIntent outlives the alarm.
        os.deliver(late)
        clock.now = doubt
        assertEquals(listOf(late), nextProcess().reconcileAll("RECHECK").armed)
        assertEquals(listOf(inexact(late)), os.calls.drop(calls))
        // Asked again as the same late ring, from when it was first asked.
        assertEquals(TriggerKind.LATE to asked, os.armed[late])
    }

    /**
     * Near the end of the late ring window an inexact late ring is not left that minute: only while a recheck could still ask it
     * again in time ([AlarmEngine.RECHECK_LAG] before it may no longer be asked over a PendingIntent that is there, fourth review).
     */
    @Test
    fun anInexactLateRingNearTheEndOfItsWindowIsLeftOnlyWhileARecheckCanStillAskItAgain() = runTest {
        val alarm = create()
        val late = id(alarm, 1, tue0700)
        os.exact = false
        os.reboot()
        clock.now = tue0700.plusSeconds(575)
        val asked = clock.now
        nextProcess().reconcileAll("BOOT")
        assertEquals(TriggerKind.LATE to asked, os.armed[late])
        // It came 07:09:40 and the process that took it ended before recording it; the PendingIntent outlives the alarm.
        os.deliver(late)
        clock.now = asked.plusSeconds(6)
        val calls = os.calls.size
        // The window ends 07:10:00.
        val recheck = tue0700.plusSeconds(600).minus(AlarmEngine.RECHECK_LAG).minus(AlarmEngine.FUTURITY).minus(AlarmEngine.SLACK).plusMillis(1)
        assertEquals(recheck, nextProcess().reconcileAll("APP_START").recheckAt)
        assertEquals(calls, os.calls.size)
        clock.now = recheck
        assertEquals(listOf(late), nextProcess().reconcileAll("RECHECK").armed)
        assertEquals(listOf(inexact(late)), os.calls.drop(calls))
        assertEquals(TriggerKind.LATE to asked, os.armed[late])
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
        os.exact = false
        val alarm = create()
        assertEquals(SaveNotice.Saved(alarm, tue0700, limited = true), local.notice.value)
        assertEquals(setOf(id(alarm, 1, tue0700), id(alarm, 1, wed0700)), os.inexacts.keys)
        assertEquals(emptyMap<String, Any>(), os.alarmClocks)
        assertEquals(listOf(ReservationApi.INEXACT, ReservationApi.INEXACT), ledger.reservations().map { it.api })
        val calls = os.calls.size
        assertEquals(ReconcileReport(inexact = true), engine.reconcileAll("TEST"))
        assertEquals(calls, os.calls.size)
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
        // A pass while AlarmManager has not let it come yet (it puts a trigger asked for now 5 seconds out) leaves it as it is:
        // the plan's moment of a late ring is now, every pass.
        val calls = os.calls.size
        clock.now = clock.now.plusSeconds(3)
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
        val tue = id(alarm, 1, tue0700)
        val wed = id(alarm, 1, wed0700)
        assertEquals(SaveNotice.Failed(alarm), local.notice.value)
        // Written down as failed (PRD 6.3.6: what was wanted and what the OS took), the inexact alarm having been tried too.
        assertEquals(mapOf(tue to ReservationApi.FAILED, wed to ReservationApi.FAILED), apis())
        assertEquals(listOf(alarmClock(tue), inexact(tue), alarmClock(wed), inexact(wed), "sentinel"), os.calls)
        assertEquals("every pass tells of it", ReconcileReport(failed = listOf(tue, wed)), engine.reconcileAll("TEST"))
        os.refuse = false
        assertEquals(ReconcileReport(armed = listOf(tue, wed)), engine.reconcileAll("TEST"))
        assertEquals(setOf(tue, wed), os.alarmClocks.keys)
        assertEquals(emptyMap<String, Any>(), os.inexacts)
        assertEquals(mapOf(tue to ReservationApi.ALARM_CLOCK, wed to ReservationApi.ALARM_CLOCK), apis())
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
 * AlarmManager, the app's PendingIntents and the sentinel job, kept apart as Android keeps them, and apart from what the
 * exact-permission check answers ([exact]): a force-stop drops the alarms and the job, from Android 15 the PendingIntents too
 * ([forceStop]); a reboot drops all three ([reboot]); a revoked exact permission drops the exact alarms ([dropExactAlarms])
 * and turns the check ([revokeExact] is both), while a battery exemption taken away turns the check alone; a delivered alarm
 * goes, its PendingIntent only when collected ([deliver], [collect]); a process that merely ends changes none of them. The
 * alarm clock and the inexact alarm of an occurrence are alarms of their own, as their PendingIntents are, and AlarmManager
 * holds no more than [cap] of them.
 */
class FakeOsAlarms : OsAlarms {
    /** What `canScheduleExactAlarms` answers. */
    var exact = true
    /** API 31–32: the exact permission can be taken back. */
    var revocable = false
    var boot: Int? = 7
    /** AlarmManager refuses every alarm. */
    var refuse = false
    /** How many alarms AlarmManager lets the app hold (500 on a device). */
    var cap = Int.MAX_VALUE
    /** How many requests [cap] refused. */
    var refusals = 0
    /** The exact permission goes between the check and the call: the alarm clock is not allowed. */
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
    /** AlarmManager's alarm clocks. */
    val alarmClocks = linkedMapOf<String, Pair<TriggerKind, Instant>>()
    /** AlarmManager's inexact alarms. */
    val inexacts = linkedMapOf<String, Pair<TriggerKind, Instant>>()
    /** AlarmManager's alarms of either kind (an occurrence with both shows its alarm clock). */
    val armed: Map<String, Pair<TriggerKind, Instant>> get() = inexacts + alarmClocks
    private val alarmClockIntents = mutableSetOf<String>()
    private val inexactIntents = mutableSetOf<String>()
    /** What AlarmManager and JobScheduler were asked, in order: "alarm clock <id>", "inexact <id>", "disarm <id>", "sentinel". */
    val calls = mutableListOf<String>()
    /** Alarms AlarmManager still held when they were set again or cancelled alone: what the engine must not do to a live trigger. */
    val replaced = mutableListOf<String>()

    private fun alarms(alarm: OsAlarm) = if (alarm == OsAlarm.ALARM_CLOCK) alarmClocks else inexacts

    private fun intents(alarm: OsAlarm) = if (alarm == OsAlarm.ALARM_CLOCK) alarmClockIntents else inexactIntents

    private fun name(alarm: OsAlarm) = if (alarm == OsAlarm.ALARM_CLOCK) "alarm clock" else "inexact"

    override fun exactAllowed() = exact

    override fun exactRevocable() = revocable

    override fun bootCount() = boot

    override fun arm(alarm: OsAlarm, occurrenceId: String, alarmId: String, kind: TriggerKind, at: Instant): Asked {
        check(occurrenceId != failOn) { "the pass stops here" }
        onArm(occurrenceId)
        calls += "${name(alarm)} $occurrenceId"
        if (alarm == OsAlarm.ALARM_CLOCK && (!exact || answerInexact)) return Asked.NOT_ALLOWED
        // AlarmManager checks its limit before it takes out the alarm the PendingIntent had: a replacement is refused too.
        if (refuse) return Asked.REFUSED
        if (alarmClocks.size + inexacts.size >= cap) {
            refusals++
            return Asked.REFUSED
        }
        if (alarms(alarm).put(occurrenceId, kind to at) != null) replaced += "${name(alarm)} $occurrenceId"
        intents(alarm) += occurrenceId
        return Asked.SET
    }

    override fun cancel(alarm: OsAlarm, occurrenceId: String) {
        if (alarms(alarm).remove(occurrenceId) != null) replaced += "${name(alarm)} $occurrenceId"
        intents(alarm) -= occurrenceId
    }

    override fun disarm(occurrenceId: String) {
        calls += "disarm $occurrenceId"
        cancelPendingIntent(occurrenceId)
    }

    override fun isArmed(alarm: OsAlarm, occurrenceId: String) = occurrenceId in intents(alarm)

    override fun nextAlarmClock(): Instant? = (alarmClocks.values.map { it.second } + listOfNotNull(otherAlarmClock)).minOrNull()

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
        if (cancelsPendingIntents) {
            alarmClockIntents.clear()
            inexactIntents.clear()
        }
    }

    fun reboot() {
        dropAlarmsSilently()
        alarmClockIntents.clear()
        inexactIntents.clear()
        sentinel = false
        boot = boot?.plus(1)
    }

    /** AlarmManager forgets the alarms and nothing else changes. */
    fun dropAlarmsSilently() {
        alarmClocks.clear()
        inexacts.clear()
    }

    /** AlarmManager forgets the alarms of one occurrence and nothing else changes. */
    fun dropAlarm(occurrenceId: String) {
        alarmClocks.remove(occurrenceId)
        inexacts.remove(occurrenceId)
    }

    /** What revoking the exact permission does to AlarmManager (API 31–32): the exact alarms go; the rest stays. */
    fun dropExactAlarms() = alarmClocks.clear()

    /** The exact permission is revoked: the check turns false and AlarmManager lets the exact alarms go. */
    fun revokeExact() {
        exact = false
        dropExactAlarms()
    }

    /** The PendingIntents are cancelled: AlarmManager lets their alarms go with them. */
    fun cancelPendingIntent(occurrenceId: String) {
        dropAlarm(occurrenceId)
        alarmClockIntents.remove(occurrenceId)
        inexactIntents.remove(occurrenceId)
    }

    /** Every alarm of the occurrence is due and goes to the receiver. */
    fun deliver(occurrenceId: String) = dropAlarm(occurrenceId)

    fun deliverAlarmClock(occurrenceId: String) {
        alarmClocks.remove(occurrenceId)
    }

    /** The system lets the alarm clock's PendingIntent go, and AlarmManager its alarm with it; the inexact alarm stays. */
    fun loseAlarmClock(occurrenceId: String) {
        alarmClocks.remove(occurrenceId)
        alarmClockIntents.remove(occurrenceId)
    }

    fun deliverInexact(occurrenceId: String) {
        inexacts.remove(occurrenceId)
    }

    fun collect(occurrenceId: String) {
        alarmClockIntents.remove(occurrenceId)
        inexactIntents.remove(occurrenceId)
    }

    /** The system lets one PendingIntent go: nothing holds it once its alarm is gone. */
    fun collect(alarm: OsAlarm, occurrenceId: String) {
        check(occurrenceId !in alarms(alarm)) { "AlarmManager holds the PendingIntent of an alarm it keeps" }
        intents(alarm) -= occurrenceId
    }

    /** The system lets the alarm clocks' PendingIntents go: nothing holds one once its alarm and the app's process are gone. */
    fun collectAlarmClockIntents() = alarmClockIntents.clear()
}

class MutableClock(var now: Instant) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId?): Clock = this
    override fun instant(): Instant = now
}

object NoLog : EngineLog {
    override fun event(name: String, vararg fields: Pair<String, Any?>) = Unit
}
