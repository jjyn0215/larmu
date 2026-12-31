package app.larmu.core.alarm

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.alarm.ring.ActiveRings
import app.larmu.core.alarm.ring.RingAction
import app.larmu.core.data.AlarmDraft
import app.larmu.core.data.AlarmSettings
import app.larmu.core.data.LedgerStore
import app.larmu.core.data.Owner
import app.larmu.core.data.MemberEvent
import app.larmu.core.data.Reservation
import app.larmu.core.data.ReservationApi
import app.larmu.core.data.RoomAlarmRepository
import app.larmu.core.data.RoomLedgerStore
import app.larmu.core.data.TriggerKind
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.logic.plan.OccurrenceIds
import dagger.Lazy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * PRD 6.3.4 on the device side: a trigger rings by the occurrence's state now, never by the kind or moment it carries; a ring it
 * starts is recorded before anything else, with the reservation it was for; the ring then goes on or ends by the ledger.
 */
@RunWith(RobolectricTestRunner::class)
class RingTriggerTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LarmuDatabase::class.java).build()
    private val repository = RoomAlarmRepository(Lazy { db })
    private val ledger = RoomLedgerStore(Lazy { db })
    private val os = FakeOsAlarms()
    private val clock = MutableClock(Instant.parse("2026-12-21T09:00:00Z")) // Mon 18:00 in Seoul
    private var rings = ActiveRings()
    private var engine = AlarmEngine(repository, ledger, os, clock, NoLog, ReservationBudget.DEFAULT, rings)
    private val local = LocalAlarms(repository, engine, clock)
    private val seoul = ZoneId.of("Asia/Seoul")
    private val every = DayOfWeek.entries.toSet()
    private val tue0700 = Instant.parse("2026-12-21T22:00:00Z")
    private val thu0700 = Instant.parse("2026-12-23T22:00:00Z")

    @After
    fun close() = db.close()

    private suspend fun create(): String = local.create(AlarmDraft("Wake", LocalTime.of(7, 0), every, AlarmSettings()), seoul).alarmId

    private fun id(alarmId: String, at: Instant) = OccurrenceIds.occurrenceId(alarmId, 1, at)

    /** A new process: the OS keeps what it held, and nothing rings in it yet. */
    private fun nextProcess() {
        rings = ActiveRings()
        engine = AlarmEngine(repository, ledger, os, clock, NoLog, ReservationBudget.DEFAULT, rings)
    }

    /** The trigger reaches the alarm core, and a ring it starts rings here (what the ring controller does). */
    private suspend fun trigger(occurrenceId: String, at: Instant?): TriggerOutcome =
        engine.onTrigger(DeliveredTrigger(occurrenceId, at)).also { if (it is TriggerOutcome.Start) rings.put(it.ring) }

    private suspend fun started(occurrenceId: String) = checkNotNull(ledger.entry(occurrenceId)).events.filterIsInstance<MemberEvent.RingStarted>()

    private suspend fun reservation(occurrenceId: String) = ledger.reservations().singleOrNull { it.occurrenceId == occurrenceId }

    @Test
    fun aDueTriggerRingsAndTheRingIsRecordedWithItsDelivery() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        val start = trigger(tue, tue0700) as TriggerOutcome.Start
        val ring = start.ring
        assertEquals(tue, ring.occurrenceId)
        assertEquals("Wake", ring.title)
        assertEquals(tue0700, ring.plannedAt)
        assertEquals(clock.now, ring.startedAt)
        assertEquals("unanswered, it ends 10 minutes on", clock.now.plus(Duration.ofMinutes(10)), ring.until)
        assertTrue(ring.canSnooze)
        assertEquals(3, ring.snoozesLeft)
        assertFalse(ring.resumed)
        assertEquals(listOf(ring.cycleId), started(tue).map { it.cycleId })
        assertNotNull(reservation(tue)?.deliveredAt)
    }

    @Test
    fun aTriggerBeforeItsMomentRingsNothing() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        // A trigger of another moment (left by a reservation the occurrence no longer wants): the state says not yet.
        clock.now = tue0700.minusSeconds(300)
        assertEquals(TriggerOutcome.NoRing("REGISTER"), trigger(tue, tue0700.minusSeconds(300)))
        assertTrue(started(tue).isEmpty())
        assertNull(reservation(tue)?.deliveredAt)
    }

    @Test
    fun aSnoozedOccurrenceDoesNotRingForTheTriggerOfItsPlannedMoment() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        val ring = (trigger(tue, tue0700) as TriggerOutcome.Start).ring
        assertEquals(ActOutcome.Applied(clock.now.plus(Duration.ofMinutes(5))), engine.act(tue, null, RingAction.SNOOZE))
        rings.remove(tue, ring.cycleId)
        engine.reconcileAll("RING_SNOOZE")
        val snoozeEnd = tue0700.plusSeconds(1).plus(Duration.ofMinutes(5))
        assertEquals(TriggerKind.SNOOZE to snoozeEnd, os.alarmClocks[tue])
        // The alarm the snooze replaced comes all the same (AlarmManager refused the replacement, or it was on its way), telling
        // the planned 07:00: the occurrence is snoozed, and nothing rings.
        clock.now = tue0700.plusSeconds(60)
        assertEquals(TriggerOutcome.NoRing("REGISTER_SNOOZE"), trigger(tue, tue0700))
        // The snooze's end comes: a new cycle.
        clock.now = snoozeEnd.plusMillis(200)
        os.deliver(tue)
        val again = trigger(tue, snoozeEnd) as TriggerOutcome.Start
        assertEquals(2, started(tue).size)
        assertEquals(started(tue).last().cycleId, again.ring.cycleId)
        assertEquals(2, again.ring.snoozesLeft)
    }

    @Test
    fun anOccurrenceTheAlarmNoLongerMakesRingsNothing() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        val saved = checkNotNull(repository.alarm(alarm))
        // Turned off at 06:59; its alarm clock was on its way and comes telling a planned 07:00.
        clock.now = tue0700.minusSeconds(60)
        local.setEnabled(saved.id, false)
        clock.now = tue0700.plusSeconds(1)
        assertTrue(trigger(tue, tue0700) is TriggerOutcome.NoRing)
        assertTrue(rings.rings.value.isEmpty())
    }

    @Test
    fun anUnknownOccurrenceRingsNothing() = runTest {
        assertEquals(TriggerOutcome.NoRing("UNKNOWN_OCCURRENCE"), trigger("11111111-2222-5333-8444-555555555555", tue0700))
    }

    @Test
    fun aTriggerWithTheExtrasOfTheAlarmItReplacedIsRecordedAsDelivered() = runTest {
        val alarm = create()
        val late = id(alarm, tue0700)
        // The phone was off at 07:00: at 07:05 the boot reconcile asks for a late ring now.
        os.reboot()
        clock.now = tue0700.plusSeconds(300)
        engine.reconcileAll("BOOT")
        val askedFor = clock.now
        assertEquals(TriggerKind.LATE to askedFor, os.armed[late])
        // Its trigger leaves with the extras of the alarm it replaced (the PendingIntent's extras not yet rewritten): they tell
        // the planned 07:00, which is not the moment the reservation records.
        clock.now = askedFor.plusSeconds(1)
        os.deliver(late)
        val start = trigger(late, tue0700) as TriggerOutcome.Start
        // The ring is recorded, and with it the reservation it was for.
        assertEquals(clock.now, reservation(late)?.deliveredAt)
        // The pass that follows asks nothing for it: it rings here.
        val calls = os.calls.size
        engine.reconcileAll("TRIGGER")
        assertEquals(emptyList<String>(), os.calls.drop(calls).filter { it.endsWith(late) && !it.startsWith("disarm") })
        // Rebooted while it rings: the same ring goes on (resumed), never a new late ring.
        os.reboot()
        nextProcess()
        clock.now = clock.now.plusSeconds(30)
        engine.reconcileAll("BOOT")
        val (kind, resumeAt) = os.armed.getValue(late)
        assertEquals(TriggerKind.RESUME, kind)
        os.deliver(late)
        val resumed = trigger(late, resumeAt) as TriggerOutcome.Start
        assertTrue(resumed.ring.resumed)
        assertEquals(start.ring.cycleId, resumed.ring.cycleId)
        assertEquals("rung once", 1, started(late).size)
    }

    @Test
    fun aProcessThatEndsBeforeItsRingIsWrittenLeavesNoDeliveryAndTheLateRingIsAsked() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        // The process ends while the ring is being written: the delivery goes with it, written in the same transaction.
        val ending = AlarmEngine(repository, EndsAtTheRing(ledger), os, clock, NoLog, ReservationBudget.DEFAULT, ActiveRings())
        assertTrue(runCatching { ending.onTrigger(DeliveredTrigger(tue, tue0700)) }.exceptionOrNull() is ProcessEnded)
        assertNull(reservation(tue)?.deliveredAt)
        assertTrue(started(tue).isEmpty())
        // The next process: the alarm clock of 07:00 is more than a minute past and its trigger is not recorded, so the late
        // ring is asked, and its trigger rings.
        nextProcess()
        clock.now = tue0700.plusSeconds(75)
        engine.reconcileAll("APP_START")
        assertEquals(TriggerKind.LATE to clock.now, os.armed[tue])
        os.deliver(tue)
        assertTrue(trigger(tue, clock.now) is TriggerOutcome.Start)
        assertEquals(1, started(tue).size)
    }

    /**
     * The reviewer's case (2-2a second review): the alarm clock of 07:00 came and its transaction rolled back, the PendingIntent
     * outliving the alarm. Opened at once, within the seconds AlarmManager may still hold it ([AlarmEngine.SLACK]): left as it
     * is, and looked at again once that is over ([ReconcileReport.recheckAt]). Then the PendingIntent proves nothing, nothing
     * of 07:00 came to the new process, and the late ring is asked.
     */
    @Test
    fun aRingRolledBackIsAskedAsALateRingByTheRecheckRightAfterItsMoment() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        assertTrue("the PendingIntent outlives the alarm", os.isArmed(OsAlarm.ALARM_CLOCK, tue))
        val ending = AlarmEngine(repository, EndsAtTheRing(ledger), os, clock, NoLog, ReservationBudget.DEFAULT, ActiveRings())
        assertTrue(runCatching { ending.onTrigger(DeliveredTrigger(tue, tue0700)) }.exceptionOrNull() is ProcessEnded)
        nextProcess()
        clock.now = tue0700.plusSeconds(3)
        val calls = os.calls.size
        val recheck = tue0700.plus(AlarmEngine.SLACK).plusMillis(1)
        assertEquals(recheck, engine.reconcileAll("APP_START").recheckAt)
        assertFalse(os.calls.drop(calls).contains("alarm clock $tue"))
        clock.now = recheck
        engine.reconcileAll("RECHECK")
        assertEquals(TriggerKind.LATE to clock.now, os.armed[tue])
        os.deliver(tue)
        assertTrue(trigger(tue, clock.now) is TriggerOutcome.Start)
        assertEquals(1, started(tue).size)
    }

    /**
     * The reviewer's case (2-2a third review): AlarmManager counts [AlarmEngine.FUTURITY] from when it takes a request, not
     * from when the pass that asks began. The late ring of 07:00 asked by a pass that began 07:09:50 and reached AlarmManager
     * 07:09:53 comes 07:09:58. A pass at 07:09:56 leaves it as it is (asked again it would come after 07:10:01, past the late
     * ring window), and it rings. It looks again as it comes, not [AlarmEngine.SLACK] on: that late in the window a wait for
     * AlarmManager ends at the alarm's moment (fourth review).
     */
    @Test
    fun aLateRingIsGivenItsTimeFromWhenAlarmManagerTookIt() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        // The alarm clock of 07:00 came, and the process ended before recording it.
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        nextProcess()
        val began = tue0700.plusSeconds(590)
        clock.now = began
        // The pass reaches AlarmManager three seconds after it began (hundreds of alarms read before it, a slow disk).
        os.onArm = { clock.now = clock.now.plusSeconds(3) }
        engine.reconcileAll("APP_START")
        os.onArm = {}
        val took = began.plusSeconds(3)
        assertEquals(TriggerKind.LATE to began, os.armed[tue])
        assertEquals(took, reservation(tue)?.registeredAt)
        // 07:09:56: before it comes, by a new process too, nothing of it is asked or cancelled.
        nextProcess()
        clock.now = began.plusSeconds(6)
        val calls = os.calls.size
        val report = engine.reconcileAll("APP_START")
        assertEquals(emptyList<String>(), os.calls.drop(calls).filter { it.endsWith(tue) })
        assertEquals(TriggerKind.LATE to began, os.armed[tue])
        assertEquals(took.plus(AlarmEngine.FUTURITY).plusMillis(1), report.recheckAt)
        // 07:09:58: it comes, and rings.
        clock.now = took.plus(AlarmEngine.FUTURITY)
        os.deliver(tue)
        assertTrue(trigger(tue, began) is TriggerOutcome.Start)
        assertEquals(1, started(tue).size)
    }

    /**
     * Near the end of the late ring window a late ring is not asked over a PendingIntent that is there once a trigger asked
     * now could no longer ring it ([AlarmEngine.FUTURITY] and [AlarmEngine.SLACK] on): it could only take the place of an
     * alarm that may still come in time.
     */
    @Test
    fun aLateRingIsNotAskedOverOneThereOnceAnotherCouldNotRingInTime() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        nextProcess()
        clock.now = tue0700.plusSeconds(575)
        engine.reconcileAll("APP_START")
        val asked = clock.now
        assertEquals(TriggerKind.LATE to asked, os.armed[tue])
        // 07:09:52: its moment came and nothing recorded it, its PendingIntent still there. Asked again now it would come
        // 07:09:57 at the soonest and AlarmManager may hold it 5 seconds more: past 07:10. Left as it is.
        os.deliver(tue)
        nextProcess()
        clock.now = tue0700.plusSeconds(592)
        val calls = os.calls.size
        engine.reconcileAll("APP_START")
        assertEquals(emptyList<String>(), os.calls.drop(calls).filter { it.endsWith(tue) })
        // With its PendingIntent gone, nothing can stand for it: it is asked again (due from when it was first asked), a last
        // try that comes 07:09:57.
        os.cancelPendingIntent(tue)
        engine.reconcileAll("APP_START")
        assertEquals(TriggerKind.LATE to asked, os.armed[tue])
        assertEquals(clock.now, reservation(tue)?.registeredAt)
    }

    /**
     * The reviewer's case (2-2a fourth review): the late ring of 07:00 asked 07:09:42 came 07:09:47 and went with a process
     * that ended before recording it, its PendingIntent outliving it. Opened 07:09:48, within the seconds AlarmManager may still
     * hold it ([AlarmEngine.SLACK]): that late in the window it is not waited for, as a wait would end only once a late ring
     * asked anew could no longer ring in time (`TOO_LATE`). It is asked again at once, comes 07:09:53 and rings.
     */
    @Test
    fun aLateRingLostNearTheEndOfItsWindowIsAskedAgainAtOnce() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        // The alarm clock of 07:00 came, and the process ended before recording it.
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        nextProcess()
        clock.now = tue0700.plusSeconds(582)
        engine.reconcileAll("APP_START")
        val asked = clock.now
        assertEquals(TriggerKind.LATE to asked, os.armed[tue])
        // 07:09:47: it comes, and the process ends while the ring is being written.
        clock.now = asked.plus(AlarmEngine.FUTURITY)
        os.deliver(tue)
        val ending = AlarmEngine(repository, EndsAtTheRing(ledger), os, clock, NoLog, ReservationBudget.DEFAULT, ActiveRings())
        assertTrue(runCatching { ending.onTrigger(DeliveredTrigger(tue, asked)) }.exceptionOrNull() is ProcessEnded)
        assertTrue("the PendingIntent outlives the alarm", os.isArmed(OsAlarm.ALARM_CLOCK, tue))
        // 07:09:48: opened again.
        nextProcess()
        clock.now = tue0700.plusSeconds(588)
        engine.reconcileAll("APP_START")
        val again = clock.now
        assertEquals(TriggerKind.LATE to again, os.armed[tue])
        assertEquals(again, reservation(tue)?.registeredAt)
        clock.now = again.plus(AlarmEngine.FUTURITY)
        os.deliver(tue)
        assertTrue(trigger(tue, again) is TriggerOutcome.Start)
        assertEquals(1, started(tue).size)
    }

    /**
     * Near the end of the late ring window an alarm clock is taken for come from the latest it comes on, though AlarmManager
     * may still hold it, and asked again (ADR 0038 decision 10). AlarmManager refuses the new one (the app holds as many alarms
     * as it lets it have) and takes the inexact alarm instead (an alarm that came made room): the alarm clock it held is as it
     * was and still rings the late ring in time, so it is not cancelled (the model test found this after a force-stop, with a
     * pass that asked everything again).
     */
    @Test
    fun anAlarmClockAlarmManagerWouldNotReplaceStaysBesideTheInexactAlarmTakenInstead() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        // The alarm clock of 07:00 came, and the process ended before recording it. 07:09:40: the late ring is asked.
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        nextProcess()
        clock.now = tue0700.plusSeconds(580)
        engine.reconcileAll("APP_START")
        val asked = clock.now
        assertEquals(TriggerKind.LATE to asked, os.alarmClocks[tue])
        // 07:09:46, a second past the latest it comes, and AlarmManager still holds it. Another process takes it for come.
        nextProcess()
        clock.now = tue0700.plusSeconds(586)
        val full = os.alarmClocks.size + os.inexacts.size
        os.cap = full
        var asks = 0
        os.onArm = { if (it == tue && ++asks == 2) os.cap = full + 1 }
        engine.reconcileAll("APP_START")
        val again = clock.now
        assertEquals(2, asks)
        assertEquals(TriggerKind.LATE to asked, os.alarmClocks[tue])
        assertEquals(TriggerKind.LATE to again, os.inexacts[tue])
        assertEquals(emptyList<String>(), os.replaced)
        assertEquals(ReservationApi.INEXACT to again, reservation(tue)?.let { it.api to it.triggerAt })
        // It comes, telling the moment it was asked for: the late ring rings, once.
        clock.now = again.plusMillis(500)
        os.deliverAlarmClock(tue)
        assertTrue(trigger(tue, asked) is TriggerOutcome.Start)
        clock.now = again.plus(AlarmEngine.FUTURITY)
        os.deliverInexact(tue)
        assertTrue(trigger(tue, again) !is TriggerOutcome.Start)
        assertEquals(1, started(tue).size)
    }

    /**
     * A wait for AlarmManager near the end of the late ring window ends early enough for the recheck it leaves to still ask in
     * time: [AlarmEngine.RECHECK_LAG] before a late ring may no longer be asked over a PendingIntent that is there. The late
     * ring of 07:00 asked 07:09:37 came 07:09:42 and went with a process that ended before recording it. A pass at 07:09:43
     * leaves it as it is and looks again 07:09:45, not 07:09:47 ([AlarmEngine.SLACK] past it): then it is asked again.
     */
    @Test
    fun aWaitNearTheEndOfTheWindowEndsWhileARecheckCanStillAskInTime() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        nextProcess()
        clock.now = tue0700.plusSeconds(577)
        engine.reconcileAll("APP_START")
        val asked = clock.now
        clock.now = asked.plus(AlarmEngine.FUTURITY)
        os.deliver(tue)
        val ending = AlarmEngine(repository, EndsAtTheRing(ledger), os, clock, NoLog, ReservationBudget.DEFAULT, ActiveRings())
        assertTrue(runCatching { ending.onTrigger(DeliveredTrigger(tue, asked)) }.exceptionOrNull() is ProcessEnded)
        nextProcess()
        clock.now = tue0700.plusSeconds(583)
        val calls = os.calls.size
        // The window ends 07:10:00.
        val recheck = tue0700.plusSeconds(600).minus(AlarmEngine.RECHECK_LAG).minus(AlarmEngine.FUTURITY).minus(AlarmEngine.SLACK).plusMillis(1)
        assertEquals(tue0700.plusSeconds(585).plusMillis(1), recheck)
        assertEquals(recheck, engine.reconcileAll("APP_START").recheckAt)
        assertFalse(os.calls.drop(calls).contains("alarm clock $tue"))
        // The recheck's pass reaches the occurrence 4 seconds on, a moment before the last one it may ask then.
        clock.now = recheck.plusSeconds(4)
        engine.reconcileAll("RECHECK")
        val again = clock.now
        assertEquals(TriggerKind.LATE to again, os.armed[tue])
        clock.now = again.plus(AlarmEngine.FUTURITY)
        os.deliver(tue)
        assertTrue(trigger(tue, again) is TriggerOutcome.Start)
        assertEquals(1, started(tue).size)
    }

    /**
     * Whether a wait may still go on is judged as the pass reaches the occurrence, not as it began: the late ring of 07:00
     * asked 07:09:38 came 07:09:43 and went with a process that ended before recording it. A pass that begins 07:09:44 and reads
     * the reservations until 07:09:47 asks it again at once: a wait then would leave its recheck too little time.
     */
    @Test
    fun aSlowPassJudgesWhetherItMayWaitAsItReachesTheOccurrence() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        nextProcess()
        clock.now = tue0700.plusSeconds(578)
        engine.reconcileAll("APP_START")
        val asked = clock.now
        clock.now = asked.plus(AlarmEngine.FUTURITY)
        os.deliver(tue)
        val ending = AlarmEngine(repository, EndsAtTheRing(ledger), os, clock, NoLog, ReservationBudget.DEFAULT, ActiveRings())
        assertTrue(runCatching { ending.onTrigger(DeliveredTrigger(tue, asked)) }.exceptionOrNull() is ProcessEnded)
        var read = false
        val slow = object : LedgerStore by ledger {
            override suspend fun reservations() = ledger.reservations().also {
                if (!read) clock.now = clock.now.plusSeconds(3)
                read = true
            }
        }
        rings = ActiveRings()
        engine = AlarmEngine(repository, slow, os, clock, NoLog, ReservationBudget.DEFAULT, rings)
        val began = tue0700.plusSeconds(584)
        clock.now = began
        engine.reconcileAll("APP_START")
        assertEquals(TriggerKind.LATE to began, os.armed[tue])
        val took = began.plusSeconds(3)
        assertEquals(took, reservation(tue)?.registeredAt)
        nextProcess()
        clock.now = took.plus(AlarmEngine.FUTURITY)
        os.deliver(tue)
        assertTrue(trigger(tue, began) is TriggerOutcome.Start)
        assertEquals(1, started(tue).size)
    }

    /**
     * The deadline guard is read again right before AlarmManager is asked (the fifth review): the late ring of 07:00 asked
     * 07:09:44 comes by 07:09:49, and AlarmManager still holds it then. A pass at 07:09:49 takes it for come (that near the end)
     * and may still ask it again, a trigger asked then ringing by 07:09:59. But writing the ledger before the request takes
     * three seconds: asked 07:09:52 it would come 07:09:57 at the earliest, and a few seconds of AlarmManager's own past the
     * window's end. So nothing is asked, and the one it holds comes 07:09:53 and rings.
     */
    @Test
    fun theDeadlineGuardIsReadAgainAsAlarmManagerIsAsked() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        // The alarm clock of 07:00 came, and the process ended before recording it. 07:09:44: the late ring is asked.
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        nextProcess()
        clock.now = tue0700.plusSeconds(584)
        engine.reconcileAll("APP_START")
        val asked = clock.now
        assertEquals(TriggerKind.LATE to asked, os.alarmClocks[tue])
        val record = reservation(tue)
        // 07:09:49: another process, whose ledger takes three seconds to write the occurrence before the request.
        var wrote = false
        val slow = object : LedgerStore by ledger {
            override suspend fun ensure(occurrenceId: String, alarmId: String, scheduleVersion: Long, plannedAt: Instant, at: Instant, owner: Owner) {
                ledger.ensure(occurrenceId, alarmId, scheduleVersion, plannedAt, at, owner)
                if (occurrenceId == tue && !wrote) clock.now = clock.now.plusSeconds(3)
                wrote = true
            }
        }
        rings = ActiveRings()
        engine = AlarmEngine(repository, slow, os, clock, NoLog, ReservationBudget.DEFAULT, rings)
        clock.now = asked.plus(AlarmEngine.FUTURITY)
        val calls = os.calls.size
        engine.reconcileAll("APP_START")
        assertTrue("the ledger was written", wrote)
        assertEquals(emptyList<String>(), os.calls.drop(calls).filter { it.endsWith(tue) })
        assertEquals(TriggerKind.LATE to asked, os.alarmClocks[tue])
        assertEquals(emptyList<String>(), os.replaced)
        assertEquals(record, reservation(tue))
        // 07:09:53: it comes, and rings.
        nextProcess()
        clock.now = asked.plusSeconds(9)
        os.deliver(tue)
        assertTrue(trigger(tue, asked) is TriggerOutcome.Start)
        assertEquals(1, started(tue).size)
    }

    /**
     * A wait for the rest of a moment ends early enough near the end of the window too: both late rings of 07:00 asked 07:09:30
     * came 07:09:35, a's went with a process that ended before recording it and b's, held back behind other apps', reached the
     * next one 07:09:42. A pass at 07:09:43 leaves a as it is while that moment keeps coming, and looks again 07:09:45, not
     * 07:09:47 ([AlarmEngine.SLACK] past b): then a is asked again, and rings.
     */
    @Test
    fun aWaitForTheRestOfAMomentNearTheEndOfTheWindowEndsWhileARecheckCanStillAskInTime() = runTest {
        val a = id(create(), tue0700)
        val b = id(create(), tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(a)
        os.deliver(b)
        nextProcess()
        clock.now = tue0700.plusSeconds(570)
        engine.reconcileAll("APP_START")
        val asked = clock.now
        clock.now = asked.plus(AlarmEngine.FUTURITY)
        os.deliver(a)
        os.deliver(b)
        val ending = AlarmEngine(repository, EndsAtTheRing(ledger), os, clock, NoLog, ReservationBudget.DEFAULT, ActiveRings())
        assertTrue(runCatching { ending.onTrigger(DeliveredTrigger(a, asked)) }.exceptionOrNull() is ProcessEnded)
        nextProcess()
        clock.now = tue0700.plusSeconds(582)
        assertTrue(trigger(b, asked) is TriggerOutcome.Start)
        clock.now = tue0700.plusSeconds(583)
        val calls = os.calls.size
        val recheck = tue0700.plusSeconds(585).plusMillis(1)
        assertEquals(recheck, engine.reconcileAll("TRIGGER").recheckAt)
        assertFalse(os.calls.drop(calls).contains("alarm clock $a"))
        clock.now = recheck.plusSeconds(4)
        engine.reconcileAll("RECHECK")
        val again = clock.now
        assertEquals(TriggerKind.LATE to again, os.armed[a])
        clock.now = again.plus(AlarmEngine.FUTURITY)
        os.deliver(a)
        assertTrue(trigger(a, again) is TriggerOutcome.Start)
        assertEquals(1, started(a).size)
    }

    /**
     * A trigger of the same moment here does not hold a late ring back near the end of its window either: both late rings of
     * 07:00 asked 07:09:40 came 07:09:45, a's went with a process that ended before recording it and b's reached the next one
     * 07:09:46. At 07:09:47 waiting for a's while 07:09:40 keeps coming could end only once a late ring asked anew no longer
     * rings in time: a is asked again, and rings (had its trigger been on its way, it would ring and the one asked anew find it).
     */
    @Test
    fun aTriggerOfTheSameMomentHereDoesNotHoldALateRingBackNearTheEndOfItsWindow() = runTest {
        val a = id(create(), tue0700)
        val b = id(create(), tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(a)
        os.deliver(b)
        nextProcess()
        clock.now = tue0700.plusSeconds(580)
        engine.reconcileAll("APP_START")
        val asked = clock.now
        assertEquals(TriggerKind.LATE to asked, os.armed[a])
        assertEquals(TriggerKind.LATE to asked, os.armed[b])
        clock.now = asked.plus(AlarmEngine.FUTURITY)
        os.deliver(a)
        os.deliver(b)
        val ending = AlarmEngine(repository, EndsAtTheRing(ledger), os, clock, NoLog, ReservationBudget.DEFAULT, ActiveRings())
        assertTrue(runCatching { ending.onTrigger(DeliveredTrigger(a, asked)) }.exceptionOrNull() is ProcessEnded)
        nextProcess()
        clock.now = tue0700.plusSeconds(586)
        assertTrue(trigger(b, asked) is TriggerOutcome.Start)
        clock.now = tue0700.plusSeconds(587)
        engine.reconcileAll("TRIGGER")
        val again = clock.now
        assertEquals(TriggerKind.LATE to again, os.armed[a])
        clock.now = again.plus(AlarmEngine.FUTURITY)
        os.deliver(a)
        assertTrue(trigger(a, again) is TriggerOutcome.Start)
        assertEquals(1, started(a).size)
        assertEquals(1, started(b).size)
    }

    /**
     * Triggers of the same moment coming to this process tell that the rest of that moment are on their way here (AlarmManager
     * hands them over at once, and they come one at a time): a pass of it asks nothing for them while they keep coming, until
     * [AlarmEngine.SLACK] after the last came or was handled, and looks again then. A new process knows of none.
     */
    @Test
    fun aTriggerOfTheSameMomentHereTellsTheRestOfItIsOnItsWay() = runTest {
        val a = id(create(), tue0700)
        val b = id(create(), tue0700)
        clock.now = tue0700.plusMillis(100)
        os.deliver(a)
        os.deliver(b)
        // The broadcasts are held back (the receivers of other apps before them): a's reaches the alarm core 07:00:08.
        clock.now = tue0700.plusSeconds(8)
        assertTrue(trigger(a, tue0700) is TriggerOutcome.Start)
        // Past the seconds AlarmManager may hold b's alarm clock, but b's trigger comes after a's: a pass of this process
        // leaves it as it is, and looks again once nothing of 07:00 has come for SLACK.
        clock.now = tue0700.plusSeconds(12)
        val calls = os.calls.size
        assertEquals(tue0700.plusSeconds(8).plus(AlarmEngine.SLACK).plusMillis(1), engine.reconcileAll("TRIGGER").recheckAt)
        assertFalse(os.calls.drop(calls).contains("alarm clock $b"))
        // The process ends before b's trigger reaches the alarm core: the next one knows of no trigger of 07:00 and asks the late ring.
        nextProcess()
        clock.now = tue0700.plusSeconds(13)
        engine.reconcileAll("APP_START")
        assertEquals(TriggerKind.LATE to clock.now, os.armed[b])
    }

    /**
     * The rest of a moment came here and one did not: its trigger went with the process before, which ended before recording
     * it. Once nothing of that moment has come or been handled here for [AlarmEngine.SLACK], the recheck asks its late ring,
     * not a minute on (a late or resumed ring may have seconds left: the model test found one missed so).
     */
    @Test
    fun aTriggerThatWentWithTheProcessBeforeIsAskedOnceTheRestOfItsMomentCame() = runTest {
        val a = id(create(), tue0700)
        val b = id(create(), tue0700)
        clock.now = tue0700.plusMillis(100)
        os.deliver(a)
        os.deliver(b)
        val ending = AlarmEngine(repository, EndsAtTheRing(ledger), os, clock, NoLog, ReservationBudget.DEFAULT, ActiveRings())
        assertTrue(runCatching { ending.onTrigger(DeliveredTrigger(a, tue0700)) }.exceptionOrNull() is ProcessEnded)
        // The process started for the rest of 07:00 gets b's trigger.
        nextProcess()
        clock.now = tue0700.plusSeconds(2)
        assertTrue(trigger(b, tue0700) is TriggerOutcome.Start)
        clock.now = tue0700.plusSeconds(6)
        val calls = os.calls.size
        val recheck = tue0700.plusSeconds(2).plus(AlarmEngine.SLACK).plusMillis(1)
        assertEquals(recheck, engine.reconcileAll("TRIGGER").recheckAt)
        assertFalse(os.calls.drop(calls).contains("alarm clock $a"))
        clock.now = recheck
        engine.reconcileAll("RECHECK")
        assertEquals(TriggerKind.LATE to clock.now, os.armed[a])
        os.deliver(a)
        assertTrue(trigger(a, clock.now) is TriggerOutcome.Start)
        assertEquals(1, started(a).size)
    }

    /**
     * A trigger held back longer than [AlarmEngine.SLACK] behind the one before it is asked anew as a late ring: its own
     * trigger comes all the same (sent with the extras it had) and rings, and the one asked anew finds that ring under way.
     */
    @Test
    fun aTriggerHeldBackLongerIsAskedAnewAndRingsOnce() = runTest {
        val a = id(create(), tue0700)
        val b = id(create(), tue0700)
        clock.now = tue0700.plusMillis(100)
        os.deliver(a)
        os.deliver(b)
        assertTrue(trigger(a, tue0700) is TriggerOutcome.Start)
        clock.now = tue0700.plusSeconds(6)
        engine.reconcileAll("TRIGGER")
        val asked = clock.now
        assertEquals(TriggerKind.LATE to asked, os.armed[b])
        clock.now = tue0700.plusSeconds(7)
        assertTrue(trigger(b, tue0700) is TriggerOutcome.Start)
        clock.now = asked.plus(AlarmEngine.FUTURITY)
        os.deliver(b)
        assertTrue(trigger(b, asked) is TriggerOutcome.AlreadyRinging)
        assertEquals(1, started(b).size)
    }

    /**
     * A trigger that comes while a pass runs is known to that pass before it waits for the alarm core: the rest of its moment
     * are on their way too, and so is the trigger itself, handled once the pass is done.
     */
    @Test
    fun aTriggerWaitingForAPassIsKnownToIt() = runTest {
        val a = id(create(), tue0700)
        val b = id(create(), tue0700)
        clock.now = tue0700.plusSeconds(10)
        os.deliver(a)
        os.deliver(b)
        nextProcess()
        var waiting: Job? = null
        val arriving = object : LedgerStore by ledger {
            override suspend fun reservations() = ledger.reservations().also {
                // a's trigger reaches the alarm core as the pass reads the reservations, and waits for it.
                if (waiting == null) waiting = backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { trigger(a, tue0700) }
            }
        }
        engine = AlarmEngine(repository, arriving, os, clock, NoLog, ReservationBudget.DEFAULT, rings)
        val calls = os.calls.size
        engine.reconcileAll("ALARM_EDITED")
        assertEquals(emptyList<String>(), os.calls.drop(calls).filter { it == "alarm clock $a" || it == "alarm clock $b" })
        checkNotNull(waiting).join()
        assertEquals(1, started(a).size)
    }

    /**
     * An alarm clock asked closer than [AlarmEngine.FUTURITY] comes that long after AlarmManager took it, and may be held
     * [AlarmEngine.SLACK] more: not asked again before then, and looked at again then.
     */
    @Test
    fun aLateRingJustAskedIsNotAskedAgainBeforeItCanCome() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        assertTrue(ledger.markDelivered(tue, tue0700, clock.now))
        clock.now = tue0700.plusSeconds(5)
        engine.reconcileAll("APP_START")
        val asked = clock.now
        assertEquals(TriggerKind.LATE to asked, os.armed[tue])
        // Three seconds on its moment is past, but AlarmManager puts it 5 seconds out: left as it is, by a new process too.
        nextProcess()
        clock.now = asked.plusSeconds(3)
        val calls = os.calls.size
        val bound = asked.plus(AlarmEngine.FUTURITY).plus(AlarmEngine.SLACK)
        assertEquals(bound.plusMillis(1), engine.reconcileAll("APP_START").recheckAt)
        assertFalse(os.calls.drop(calls).contains("alarm clock $tue"))
        assertEquals(TriggerKind.LATE to asked, os.armed[tue])
        // It came then, and the process that took it ended before recording it. While AlarmManager may still hold it, left.
        os.deliver(tue)
        nextProcess()
        clock.now = bound.minusMillis(1)
        engine.reconcileAll("APP_START")
        assertFalse(os.calls.drop(calls).contains("alarm clock $tue"))
        // The recheck: asked again.
        clock.now = bound.plusMillis(1)
        engine.reconcileAll("RECHECK")
        assertEquals(TriggerKind.LATE to clock.now, os.armed[tue])
    }

    /** An alarm clock asked again two seconds before its moment comes 5 seconds after that: a pass just after 07:00 leaves it. */
    @Test
    fun anAlarmClockAskedAgainCloseToItsMomentIsGivenTheTimeAlarmManagerTakes() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        clock.now = tue0700.minusSeconds(2)
        os.loseAlarmClock(tue)
        engine.reconcileAll("APP_START")
        assertEquals(TriggerKind.PLANNED to tue0700, os.armed[tue])
        assertEquals(clock.now, reservation(tue)?.registeredAt)
        clock.now = tue0700.plusSeconds(1)
        val calls = os.calls.size
        engine.reconcileAll("APP_START")
        assertFalse(os.calls.drop(calls).contains("alarm clock $tue"))
        assertEquals(TriggerKind.PLANNED to tue0700, os.armed[tue])
    }

    @Test
    fun aDeliveryWithoutItsRingIsAskedAsALateRing() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        // The trigger of 07:00 is recorded and no ring is (it rang nothing then): the plan calls a late ring due, and the
        // delivery does not keep it from being asked.
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        assertTrue(ledger.markDelivered(tue, tue0700, clock.now))
        clock.now = tue0700.plusSeconds(5)
        engine.reconcileAll("APP_START")
        assertEquals(TriggerKind.LATE to clock.now, os.armed[tue])
        os.deliver(tue)
        val ring = (trigger(tue, clock.now) as TriggerOutcome.Start).ring
        assertFalse(ring.resumed)
        assertEquals(listOf(ring.cycleId), started(tue).map { it.cycleId })
    }

    @Test
    fun aRingCutShortIsResumedThoughTheClockWasSetBack() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        val first = (trigger(tue, tue0700) as TriggerOutcome.Start).ring
        engine.reconcileAll("TRIGGER")
        // The process ends, and the clock is set back to 06:55, before the trigger the record tells of: the ledger still says
        // it rings, so the next process asks for it, resumed now.
        nextProcess()
        clock.now = tue0700.minusSeconds(300)
        engine.reconcileAll("TIME_SET")
        assertEquals(TriggerKind.RESUME to clock.now, os.armed[tue])
        os.deliver(tue)
        assertEquals(first.cycleId, (trigger(tue, clock.now) as TriggerOutcome.Start).ring.cycleId)
    }

    @Test
    fun theOtherAlarmOfAPairFindsTheRingUnderWay() = runTest {
        os.revocable = true // API 31–32: the earliest occurrence has the inexact alarm beside its alarm clock.
        val alarm = create()
        val tue = id(alarm, tue0700)
        assertTrue(tue in os.alarmClocks && tue in os.inexacts)
        clock.now = tue0700.plusSeconds(1)
        os.deliverAlarmClock(tue)
        assertTrue(trigger(tue, tue0700) is TriggerOutcome.Start)
        clock.now = clock.now.plusSeconds(40)
        os.deliverInexact(tue)
        assertEquals(TriggerOutcome.AlreadyRinging(tue), trigger(tue, tue0700))
        assertEquals(1, started(tue).size)
    }

    @Test
    fun aRingCutShortIsResumedUntilItsDeadlineAndNotWhereItRings() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        val first = (trigger(tue, tue0700) as TriggerOutcome.Start).ring
        // It rings here: a pass asks nothing for it and leaves the reservation whose trigger came as it is.
        clock.now = clock.now.plusSeconds(30)
        var calls = os.calls.size
        engine.reconcileAll("TRIGGER")
        assertEquals(emptyList<String>(), os.calls.drop(calls).filter { it.endsWith(tue) })
        assertNotNull(reservation(tue)?.deliveredAt)
        // The process ends (the system took it): the next one asks for the ring again, now.
        nextProcess()
        clock.now = clock.now.plusSeconds(30)
        engine.reconcileAll("APP_START")
        assertEquals(TriggerKind.RESUME to clock.now, os.armed[tue])
        os.deliver(tue)
        val resumed = (trigger(tue, clock.now) as TriggerOutcome.Start).ring
        assertEquals(first.cycleId, resumed.cycleId)
        assertEquals(first.startedAt, resumed.startedAt)
        assertEquals(first.until, resumed.until)
        // And again: a resumed ring whose trigger came is still asked by a process where it does not ring.
        nextProcess()
        clock.now = clock.now.plusSeconds(30)
        calls = os.calls.size
        engine.reconcileAll("APP_START")
        assertEquals(TriggerKind.RESUME to clock.now, os.armed[tue])
        assertEquals(listOf("alarm clock $tue"), os.calls.drop(calls).filter { it.endsWith(tue) })
        // Past its deadline the ring is over: missed, nothing asked.
        nextProcess()
        clock.now = first.until.plusSeconds(1)
        os.dropAlarmsSilently()
        calls = os.calls.size
        engine.reconcileAll("APP_START")
        assertFalse(os.calls.drop(calls).any { it.startsWith("alarm clock $tue") || it.startsWith("inexact $tue") })
        assertTrue(checkNotNull(ledger.entry(tue)).events.any { it is MemberEvent.RingTimedOut })
    }

    @Test
    fun resumedRingsKeepTheOrderTheyStartedIn() = runTest {
        val ids = (1..3).map { id(create(), tue0700) }
        // 07:00: they start one after the other.
        ids.forEachIndexed { n, id ->
            clock.now = tue0700.plusSeconds(1L + n)
            os.deliver(id)
            trigger(id, tue0700)
        }
        assertEquals(ids, rings.rings.value.map { it.occurrenceId })
        // The process ends; the next one asks them again, and their triggers come in another order.
        nextProcess()
        clock.now = tue0700.plusSeconds(60)
        engine.reconcileAll("APP_START")
        ids.reversed().forEach { id ->
            os.deliver(id)
            trigger(id, clock.now)
        }
        assertEquals("oldest first, as they started", ids, rings.rings.value.map { it.occurrenceId })
    }

    @Test
    fun aRingIsRemovedByItsOwnCycleOnly() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        val ring = (trigger(tue, tue0700) as TriggerOutcome.Start).ring
        assertNull(rings.remove(tue, "an-earlier-cycle"))
        assertEquals(ring, rings[tue])
        assertEquals(ring, rings.remove(tue, ring.cycleId))
        assertNull(rings[tue])
    }

    @Test
    fun answersAreRecordedForTheCycleThatRings() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        val ring = (trigger(tue, tue0700) as TriggerOutcome.Start).ring
        assertEquals(ActOutcome.Refused("STALE_CYCLE"), engine.act(tue, "another-cycle", RingAction.DISMISS))
        assertEquals(ActOutcome.Applied(null), engine.act(tue, ring.cycleId, RingAction.DISMISS))
        assertTrue(engine.act(tue, ring.cycleId, RingAction.DISMISS) is ActOutcome.Refused)
        assertEquals(ActOutcome.Refused("UNKNOWN_OCCURRENCE"), engine.act("11111111-2222-5333-8444-555555555555", null, RingAction.SNOOZE))
        // Dismissed: the pass after it asks nothing more for 07:00, and the next occurrence stands.
        rings.remove(tue, ring.cycleId)
        engine.reconcileAll("RING_DISMISS")
        assertFalse(tue in os.armed)
        assertTrue(id(alarm, thu0700) in os.armed)
    }

    @Test
    fun aRingThatRunsOutIsMissed() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        val ring = (trigger(tue, tue0700) as TriggerOutcome.Start).ring
        clock.now = ring.until
        assertTrue(engine.timedOut(tue, ring.cycleId))
        assertFalse("once", engine.timedOut(tue, ring.cycleId))
        rings.remove(tue, ring.cycleId)
        engine.reconcileAll("RING_TIMED_OUT")
        assertFalse(tue in os.armed)
        assertTrue(checkNotNull(ledger.entry(tue)).finalized)
    }

    @Test
    fun aSnoozeBeyondTheLimitIsRefused() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        var at = tue0700
        repeat(3) {
            clock.now = at.plusSeconds(1)
            os.deliver(tue)
            val ring = (trigger(tue, at) as TriggerOutcome.Start).ring
            assertTrue(ring.canSnooze)
            at = (engine.act(tue, ring.cycleId, RingAction.SNOOZE) as ActOutcome.Applied).snoozeUntil!!
            rings.remove(tue, ring.cycleId)
            engine.reconcileAll("RING_SNOOZE")
        }
        clock.now = at.plusSeconds(1)
        os.deliver(tue)
        val fourth = (trigger(tue, at) as TriggerOutcome.Start).ring
        assertFalse(fourth.canSnooze)
        assertEquals(0, fourth.snoozesLeft)
        assertEquals(ActOutcome.Refused("SNOOZE_LIMIT"), engine.act(tue, fourth.cycleId, RingAction.SNOOZE))
    }

    /**
     * PRD 6.3.2 with rings (R2 part 2 step 1 found it on redroid): 100 alarms at 07:00. Each trigger is handled by itself in
     * milliseconds, and a reconcile in between asks no late ring for those still on their way: each occurrence rings once.
     * One held back past a minute is asked as a late ring, and still rings once: its own trigger finds the ring under way.
     */
    @Test
    fun aHundredTriggersAtOnceRingEachOccurrenceOnce() = runTest {
        val alarmIds = (1..100).map { create() }
        val ids = alarmIds.map { id(it, tue0700) }
        clock.now = tue0700.plusMillis(200)
        ids.forEach { os.deliver(it) }
        val calls = os.calls.size
        val outcomes = mutableMapOf<String, MutableList<TriggerOutcome>>()
        suspend fun handle(id: String, at: Instant) {
            outcomes.getOrPut(id) { mutableListOf() } += trigger(id, at)
        }
        handle(ids.first(), tue0700)
        // The coalesced reconcile runs a second later, while the rest are still queued.
        clock.now = tue0700.plusMillis(1_300)
        engine.reconcileAll("TRIGGER")
        ids.drop(1).dropLast(1).forEach { id ->
            clock.now = clock.now.plusMillis(5)
            handle(id, tue0700)
        }
        // The last one is held back past a minute, and a reconcile asks for it as a late ring meanwhile.
        clock.now = tue0700.plusSeconds(75)
        engine.reconcileAll("TRIGGER")
        val last = ids.last()
        assertEquals(TriggerKind.LATE, os.armed[last]?.first)
        clock.now = clock.now.plusSeconds(1)
        handle(last, tue0700)
        // The late ring's own trigger comes too: the ring is under way.
        val lateAt = os.armed.getValue(last).second
        clock.now = clock.now.plusSeconds(1)
        os.deliver(last)
        handle(last, lateAt)
        engine.reconcileAll("TRIGGER")

        ids.forEach { assertEquals("$it rings once", 1, started(it).size) }
        assertEquals(100, outcomes.values.flatten().count { it is TriggerOutcome.Start })
        assertEquals(listOf(TriggerOutcome.AlreadyRinging(last)), outcomes.getValue(last).drop(1))
        assertEquals(100, rings.rings.value.size)
        val asked = os.calls.drop(calls).filter { it.startsWith("alarm clock") || it.startsWith("inexact") }
        assertEquals("only the late ring of the one held back, and the next occurrences", listOf("alarm clock $last"), asked.filter { c -> ids.any { c.endsWith(it) } })
    }

    /**
     * After a reboot at 07:05 a new process's pass begins 07:09:53 and asks the late ring of 07:00 (its window ends 07:10:00);
     * the ledger then holds it, with the alarm core, until [release]. Returns the occurrence, the moment it was asked, and the
     * pass under way.
     */
    private suspend fun kotlinx.coroutines.CoroutineScope.aBootPassHeldAfterItAskedTheLateRing(
        release: CompletableDeferred<Unit>,
    ): Triple<String, Instant, Deferred<ReconcileReport>> {
        val tue = id(create(), tue0700)
        clock.now = tue0700.plusSeconds(300)
        os.reboot()
        val held = CompletableDeferred<Unit>()
        val holding = object : LedgerStore by ledger {
            override suspend fun putReservation(reservation: Reservation) {
                ledger.putReservation(reservation)
                if (reservation.occurrenceId == tue && held.complete(Unit)) release.await()
            }
        }
        rings = ActiveRings()
        engine = AlarmEngine(repository, holding, os, clock, NoLog, ReservationBudget.DEFAULT, rings)
        val asked = tue0700.plusSeconds(593)
        clock.now = asked
        val pass = async { engine.reconcileAll("BOOT") }
        held.await()
        assertEquals(TriggerKind.LATE to asked, os.alarmClocks[tue])
        return Triple(tue, asked, pass)
    }

    /**
     * The 2-2b-1 review: the late ring asked 07:09:53 comes 07:09:58 while the pass that asked it still holds the alarm core,
     * until 07:10:05, past the window. The trigger is judged as of when it came, and rings; the receiver is told it waits
     * (it ends its broadcast then, so the triggers behind it reach the process).
     */
    @Test
    fun aTriggerIsJudgedAsOfWhenItCameNotOnceThePassAheadOfItLetsItIn() = runTest {
        val release = CompletableDeferred<Unit>()
        val (tue, asked, pass) = aBootPassHeldAfterItAskedTheLateRing(release)
        val came = asked.plus(AlarmEngine.FUTURITY)
        clock.now = came
        os.deliver(tue)
        var waited = 0
        val handled = async(start = CoroutineStart.UNDISPATCHED) { engine.onTrigger(DeliveredTrigger(tue, asked)) { waited++ } }
        assertFalse(handled.isCompleted)
        assertEquals(1, waited)
        clock.now = tue0700.plusSeconds(605)
        release.complete(Unit)
        pass.await()
        val start = handled.await() as TriggerOutcome.Start
        assertEquals(came, start.ring.startedAt)
        assertEquals(listOf(came), started(tue).map { it.at })
        assertEquals(1, waited)
    }

    /**
     * A pass asked for while the one under way holds the alarm core (a recheck at 07:09:55) waits for the trigger that came
     * after it: begun first at 07:10:05, it would find the occurrence's window closed and record it missed, and the trigger
     * that came in time would ring nothing.
     */
    @Test
    fun aTriggerThatCameGoesBeforeAPassNotBegunYet() = runTest {
        val release = CompletableDeferred<Unit>()
        val (tue, asked, pass) = aBootPassHeldAfterItAskedTheLateRing(release)
        clock.now = asked.plusSeconds(2)
        val recheck = async(start = CoroutineStart.UNDISPATCHED) { engine.reconcileAll("RECHECK") }
        clock.now = asked.plus(AlarmEngine.FUTURITY)
        os.deliver(tue)
        val handled = async(start = CoroutineStart.UNDISPATCHED) { engine.onTrigger(DeliveredTrigger(tue, asked)) }
        clock.now = tue0700.plusSeconds(605)
        release.complete(Unit)
        pass.await()
        assertTrue(handled.await() is TriggerOutcome.Start)
        recheck.await()
        assertEquals(1, started(tue).size)
        assertTrue(checkNotNull(ledger.entry(tue)).events.none { it is MemberEvent.RecoveryMissed })
    }

    /** The moment the receiver tells it came is the one judged by, not when the alarm core gets the trigger. */
    @Test
    fun aTriggerIsJudgedAsOfTheMomentTheReceiverReadWhenItCame() = runTest {
        val release = CompletableDeferred<Unit>().apply { complete(Unit) }
        val (tue, asked, pass) = aBootPassHeldAfterItAskedTheLateRing(release)
        pass.await()
        val came = asked.plus(AlarmEngine.FUTURITY)
        os.deliver(tue)
        clock.now = tue0700.plusSeconds(605)
        val start = engine.onTrigger(DeliveredTrigger(tue, asked, receivedAt = came)) as TriggerOutcome.Start
        assertEquals(came, start.ring.startedAt)
        assertEquals(listOf(came), started(tue).map { it.at })
    }

    /** A trigger the alarm core takes at once does not say it waits: its broadcast ends once its ring started. */
    @Test
    fun aTriggerThatNeedNotWaitSaysNothingOfWaiting() = runTest {
        val tue = id(create(), tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        var waited = false
        assertTrue(engine.onTrigger(DeliveredTrigger(tue, tue0700)) { waited = true } is TriggerOutcome.Start)
        assertFalse(waited)
    }

    /**
     * After a reboot at 07:05 one process asks the late ring of 07:00 at 07:09:53 and ends. A new process's first pass takes
     * the alarm core 07:09:57; its sentinel read holds it until 07:10:01, and only then does it read its clock. Returns the
     * occurrence, the moment the late ring was asked, and the pass, held until [release] (the clock moved to 07:10:01 first).
     */
    private suspend fun kotlinx.coroutines.CoroutineScope.aFirstPassThatReadsItsClockOnlyAfterTheWindow(
        release: CompletableDeferred<Unit>,
    ): Triple<String, Instant, Deferred<ReconcileReport>> {
        val tue = id(create(), tue0700)
        clock.now = tue0700.plusSeconds(300)
        os.reboot()
        val asked = tue0700.plusSeconds(593)
        clock.now = asked
        nextProcess()
        engine.reconcileAll("BOOT")
        assertEquals(TriggerKind.LATE to asked, os.alarmClocks[tue])
        val held = CompletableDeferred<Unit>()
        val slowSentinel = object : LedgerStore by ledger {
            override suspend fun sentinelBoot(): Int? {
                held.complete(Unit)
                release.await()
                clock.now = tue0700.plusSeconds(601)
                return ledger.sentinelBoot()
            }
        }
        rings = ActiveRings()
        engine = AlarmEngine(repository, slowSentinel, os, clock, NoLog, ReservationBudget.DEFAULT, rings)
        clock.now = tue0700.plusSeconds(597)
        val pass = async(start = CoroutineStart.UNDISPATCHED) { engine.reconcileAll("APP_START") }
        held.await()
        return Triple(tue, asked, pass)
    }

    /**
     * The second 2-2b-1 review, first case: the late ring of 07:00 comes 07:09:58 while that pass holds the alarm core. By its
     * own clock (07:10:01) the pass found the window closed and recorded the occurrence missed before the trigger was handled,
     * which then rang nothing. The trigger is in hand from when it came: the pass leaves the occurrence to it, and it rings.
     */
    @Test
    fun aPassLeavesAnOccurrenceWhoseTriggerCameToThatTrigger() = runTest {
        val release = CompletableDeferred<Unit>()
        val (tue, asked, pass) = aFirstPassThatReadsItsClockOnlyAfterTheWindow(release)
        val came = asked.plus(AlarmEngine.FUTURITY)
        clock.now = came
        os.deliver(tue)
        val handled = async(start = CoroutineStart.UNDISPATCHED) { engine.onTrigger(DeliveredTrigger(tue, asked)) }
        assertFalse(handled.isCompleted)
        release.complete(Unit)
        pass.await()
        val start = handled.await() as TriggerOutcome.Start
        assertEquals(came, start.ring.startedAt)
        assertEquals(listOf(came), started(tue).map { it.at })
        val entry = checkNotNull(ledger.entry(tue))
        assertTrue(entry.events.none { it is MemberEvent.RecoveryMissed })
        assertFalse(entry.finalized)
    }

    /**
     * The second 2-2b-1 review, second case: a ring cut short (its deadline 07:10:01) is asked again at 07:09:50; its trigger
     * comes 07:09:58 and is handled 07:10:05, behind a pass. Due when it came, but the ring it would resume is over: nothing
     * starts (no ringing service, no notification), and the pass after records it run out.
     */
    @Test
    fun aResumedRingOverByTheTimeItsTriggerIsHandledStartsNothing() = runTest {
        val tue = id(create(), tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        val cycle = (trigger(tue, tue0700) as TriggerOutcome.Start).ring.cycleId
        clock.now = tue0700.plusSeconds(590)
        nextProcess()
        engine.reconcileAll("APP_START")
        assertEquals(TriggerKind.RESUME to clock.now, os.armed[tue])
        val asked = clock.now
        os.deliver(tue)
        clock.now = tue0700.plusSeconds(605)
        assertEquals(TriggerOutcome.NoRing("RING_OVER"), engine.onTrigger(DeliveredTrigger(tue, asked, receivedAt = tue0700.plusSeconds(598))))
        assertNull(rings[tue])
        engine.reconcileAll("TRIGGER")
        assertTrue(checkNotNull(ledger.entry(tue)).events.any { it is MemberEvent.RingTimedOut && it.cycleId == cycle })
    }

    /**
     * The second 2-2b-1 review, third case: both alarms of a pair come while a pass holds the alarm core, and both wait. The
     * first starts the ring; the second, handled right after, must find it ringing, also before the ring controller has put it
     * anywhere (two threads: it may not have yet). The alarm core puts it in [ActiveRings] as it records it.
     */
    @Test
    fun theOtherAlarmOfAPairHandledRightAfterFindsTheRingRinging() = runTest {
        os.revocable = true
        val release = CompletableDeferred<Unit>()
        val (tue, asked, pass) = aBootPassHeldAfterItAskedTheLateRing(release)
        clock.now = asked.plus(AlarmEngine.FUTURITY)
        os.deliverAlarmClock(tue)
        os.deliverInexact(tue)
        // Called as the receivers call it, the rings not put anywhere by the test.
        val first = async(start = CoroutineStart.UNDISPATCHED) { engine.onTrigger(DeliveredTrigger(tue, asked)) }
        val second = async(start = CoroutineStart.UNDISPATCHED) { engine.onTrigger(DeliveredTrigger(tue, asked)) }
        release.complete(Unit)
        pass.await()
        val outcomes = listOf(first.await(), second.await())
        val ring = (outcomes.single { it is TriggerOutcome.Start } as TriggerOutcome.Start).ring
        assertEquals(TriggerOutcome.AlreadyRinging(tue), outcomes.single { it !is TriggerOutcome.Start })
        assertEquals(ring, rings[tue])
        assertEquals(listOf(ring.cycleId), started(tue).map { it.cycleId })
    }
}

/** The process ends (here: throws) as the ring of a trigger is written. */
private class ProcessEnded : RuntimeException()

private class EndsAtTheRing(private val ledger: LedgerStore) : LedgerStore by ledger {
    override suspend fun append(occurrenceId: String, event: MemberEvent) {
        if (event is MemberEvent.RingStarted) throw ProcessEnded()
        ledger.append(occurrenceId, event)
    }
}
