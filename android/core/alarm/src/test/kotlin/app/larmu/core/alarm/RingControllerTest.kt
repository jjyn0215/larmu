package app.larmu.core.alarm

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.alarm.ring.ActiveRings
import app.larmu.core.alarm.ring.Ring
import app.larmu.core.alarm.ring.RingAction
import app.larmu.core.alarm.ring.RingController
import app.larmu.core.alarm.ring.RingPath
import app.larmu.core.alarm.ring.Ringer
import app.larmu.core.data.AlarmDraft
import app.larmu.core.data.AlarmSettings
import app.larmu.core.data.LedgerStore
import app.larmu.core.data.MemberEvent
import app.larmu.core.data.RoomAlarmRepository
import app.larmu.core.data.RoomLedgerStore
import app.larmu.core.data.TriggerKind
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.logic.plan.OccurrenceIds
import dagger.Lazy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.util.concurrent.CopyOnWriteArrayList

/** ADR 0016 in the process: a ring's life from its trigger to its answer or timeout, fail-open, and the reconciles that follow. */
@RunWith(RobolectricTestRunner::class)
class RingControllerTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LarmuDatabase::class.java).build()
    private val repository = RoomAlarmRepository(Lazy { db })
    private val ledger = RoomLedgerStore(Lazy { db })
    private val os = FakeOsAlarms()
    private val clock = MutableClock(Instant.parse("2026-12-21T09:00:00Z")) // Mon 18:00 in Seoul
    private val events = CopyOnWriteArrayList<Pair<String, Map<String, Any?>>>()
    private val log = object : EngineLog {
        override fun event(name: String, vararg fields: Pair<String, Any?>) {
            events += name to fields.toMap()
        }
    }
    private val rings = ActiveRings()
    private val ringer = FakeRinger()
    private val engine = AlarmEngine(repository, ledger, os, clock, log, ReservationBudget.DEFAULT, rings)
    private val local = LocalAlarms(repository, engine, clock)
    private val seoul = ZoneId.of("Asia/Seoul")
    private val tue0700 = Instant.parse("2026-12-21T22:00:00Z")

    /**
     * The alarm scope runs on a scheduler of its own, moved only by [advance] and [settle]: the test's own waits on Room must not
     * move its time (a ring's timer would fire).
     */
    private val scheduler = TestCoroutineScheduler()
    private val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(scheduler))
    private val reconciles = Reconciles(Lazy { engine }, scope, log, clock)
    private val controller = RingController(Lazy { engine }, rings, ringer, reconciles, clock, log, scope)

    @After
    fun close() {
        scope.cancel()
        db.close()
    }

    private class FakeRinger : Ringer {
        var path = RingPath.FOREGROUND_SERVICE
        val started = CopyOnWriteArrayList<Ring>()
        val stopped = CopyOnWriteArrayList<Ring>()

        override fun start(ring: Ring): RingPath {
            started += ring
            return if (ring.limited) RingPath.LIMITED else path
        }

        override fun stop(ring: Ring) {
            stopped += ring
        }
    }

    /** A test body, failed rather than left hanging should the alarm scope hold the alarm core while the test waits for it. */
    private fun test(body: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(20_000) { body() } }

    /** Moves the alarm scope's time by [millis] and runs what is due. */
    private fun advance(millis: Long) {
        scheduler.advanceTimeBy(millis)
        scheduler.runCurrent()
    }

    /** Lets the coroutines of the alarm scope run until [done]: the ledger answers on Room's threads. */
    private fun settle(done: () -> Boolean) {
        repeat(1_000) {
            scheduler.runCurrent()
            if (done()) return
            Thread.sleep(5)
        }
        error("did not settle")
    }

    /** Gives what the alarm scope may still have to run a moment (to see that nothing more comes). */
    private fun settleBriefly() {
        scheduler.runCurrent()
        Thread.sleep(10)
    }

    private suspend fun create(): String =
        local.create(AlarmDraft("Wake", LocalTime.of(7, 0), DayOfWeek.entries.toSet(), AlarmSettings()), seoul).alarmId

    private fun id(alarmId: String, at: Instant) = OccurrenceIds.occurrenceId(alarmId, 1, at)

    private fun reconciled() = events.filter { it.first == "RECONCILED" }.map { it.second["cause"] }

    @Test
    fun triggersStartRingsAndOneReconcileFollowsTheBurst() = test {
        val ids = (1..3).map { id(create(), tue0700) }
        events.clear()
        clock.now = tue0700.plusMillis(100)
        ids.forEach { os.deliver(it) }
        controller.onTrigger(DeliveredTrigger(ids[0], tue0700), null)
        // The reconcile it asks for waits for the rest of the burst.
        advance(Reconciles.QUIET_MS / 2)
        controller.onTrigger(DeliveredTrigger(ids[1], tue0700), null)
        controller.onTrigger(DeliveredTrigger(ids[2], tue0700), null)
        assertEquals(ids, ringer.started.map { it.occurrenceId })
        assertEquals(ids, rings.rings.value.map { it.occurrenceId })
        advance(Reconciles.QUIET_MS / 2 + 1)
        settle { reconciled().isNotEmpty() }
        repeat(20) { settleBriefly() }
        assertEquals("one for the three", listOf("TRIGGER"), reconciled())
        // Requests made while it runs, or after it, make one more.
        controller.onTrigger(DeliveredTrigger(ids.first(), tue0700), null)
        controller.onTrigger(DeliveredTrigger(ids.last(), tue0700), null)
        advance(Reconciles.QUIET_MS + 1)
        settle { reconciled().size == 2 }
        assertEquals(listOf("TRIGGER", "TRIGGER"), reconciled())
        assertEquals("the ring under way is not started again", 3, ringer.started.size)
    }

    @Test
    fun anAnswerStopsTheRingAndASnoozeIsRegisteredAtOnce() = test {
        val tue = id(create(), tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        controller.onTrigger(DeliveredTrigger(tue, tue0700), null)
        val ring = rings[tue]!!
        assertEquals(ActOutcome.Applied(clock.now.plus(Duration.ofMinutes(5))), controller.act(tue, ring.cycleId, RingAction.SNOOZE))
        assertNull(rings[tue])
        assertEquals(listOf(tue), ringer.stopped.map { it.occurrenceId })
        assertEquals(TriggerKind.SNOOZE to clock.now.plus(Duration.ofMinutes(5)), os.alarmClocks[tue])
        assertTrue(reconciled().contains("RING_SNOOZE"))
    }

    @Test
    fun aSnoozeRefusedForItsLimitLeavesTheRingGoing() = test {
        val tue = id(create(), tue0700)
        var at = tue0700
        repeat(3) {
            clock.now = at.plusSeconds(1)
            os.deliver(tue)
            controller.onTrigger(DeliveredTrigger(tue, at), null)
            at = (controller.act(tue, null, RingAction.SNOOZE) as ActOutcome.Applied).snoozeUntil!!
        }
        clock.now = at.plusSeconds(1)
        os.deliver(tue)
        controller.onTrigger(DeliveredTrigger(tue, at), null)
        val fourth = rings[tue]!!
        assertFalse(fourth.canSnooze)
        assertEquals(ActOutcome.Refused("SNOOZE_LIMIT"), controller.act(tue, fourth.cycleId, RingAction.SNOOZE))
        assertEquals("it rings on, without the snooze", fourth.copy(canSnooze = false), rings[tue])
        assertEquals(3, ringer.stopped.size)
        assertTrue(controller.act(tue, fourth.cycleId, RingAction.DISMISS) is ActOutcome.Applied)
        assertNull(rings[tue])
    }

    @Test
    fun anAnswerToAnEarlierCycleLeavesTheRingOfTheSnoozeThatFollowed() = test {
        val tue = id(create(), tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        controller.onTrigger(DeliveredTrigger(tue, tue0700), null)
        val first = rings[tue]!!
        val end = (controller.act(tue, first.cycleId, RingAction.SNOOZE) as ActOutcome.Applied).snoozeUntil!!
        // The snooze ends: it rings again, a cycle of its own.
        clock.now = end.plusSeconds(1)
        os.deliver(tue)
        controller.onTrigger(DeliveredTrigger(tue, end), null)
        val second = rings[tue]!!
        assertTrue(second.cycleId != first.cycleId)
        val stopped = ringer.stopped.size
        // Buttons drawn for the first ring answer late: refused, and the ring of the snooze goes on as it was, its timer too.
        assertEquals(ActOutcome.Refused("STALE_CYCLE"), controller.act(tue, first.cycleId, RingAction.DISMISS))
        assertEquals(ActOutcome.Refused("STALE_CYCLE"), controller.act(tue, first.cycleId, RingAction.SNOOZE))
        assertEquals(second, rings[tue])
        assertEquals(stopped, ringer.stopped.size)
        clock.now = second.until
        advance(Duration.ofMinutes(10).toMillis() + 1)
        settle { rings[tue] == null }
        assertTrue(checkNotNull(ledger.entry(tue)).events.any { it is MemberEvent.RingTimedOut && it.cycleId == second.cycleId })
        // Nothing was recorded for them, and no reconcile was asked for them either.
        // (The reconcile of the trigger may still hold the alarm core: time moves on a reconcile's wait at a time.)
        settle { advance(Reconciles.QUIET_MS); reconciled().any { "RING_TIMED_OUT" in it.toString() } }
        assertTrue(reconciled().none { "RING_ACTION" in it.toString() })
    }

    @Test
    fun anAnswerToAnEarlierCycleTheAlarmCoreFailsOnLeavesTheRingGoing() = test {
        val tue = id(create(), tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        controller.onTrigger(DeliveredTrigger(tue, tue0700), null)
        val first = rings[tue]!!
        val end = (controller.act(tue, first.cycleId, RingAction.SNOOZE) as ActOutcome.Applied).snoozeUntil!!
        clock.now = end.plusSeconds(1)
        os.deliver(tue)
        controller.onTrigger(DeliveredTrigger(tue, end), null)
        val second = rings[tue]!!
        // The ledger cannot be read as the first ring's Stop arrives: that ring is not here, and the snooze's goes on.
        db.close()
        assertEquals(ActOutcome.Refused("ENGINE_FAILED"), controller.act(tue, first.cycleId, RingAction.DISMISS))
        assertEquals(second, rings[tue])
        // Its own Stop is not left without effect: the ring ends here.
        assertEquals(ActOutcome.Refused("ENGINE_FAILED"), controller.act(tue, second.cycleId, RingAction.DISMISS))
        assertNull(rings[tue])
    }

    @Test
    fun aRingTheLedgerClosedStopsWhenItIsAnswered() = test {
        val tue = id(create(), tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        controller.onTrigger(DeliveredTrigger(tue, tue0700), null)
        val ring = rings[tue]!!
        // The clock is put forward past the occurrence's close while it rings (its timer counts on): the ledger refuses the
        // answer as closed, and the ring stops all the same.
        clock.now = tue0700.plus(Duration.ofMinutes(61))
        assertEquals(ActOutcome.Refused("TERMINAL"), controller.act(tue, ring.cycleId, RingAction.DISMISS))
        assertNull(rings[tue])
        assertEquals(listOf(ring.cycleId), ringer.stopped.map { it.cycleId })
    }

    @Test
    fun anUnansweredRingEndsAtItsTimeAndIsMissed() = test {
        val tue = id(create(), tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        controller.onTrigger(DeliveredTrigger(tue, tue0700), null)
        val ring = rings[tue]!!
        advance(Duration.ofMinutes(9).toMillis())
        assertEquals("still ringing at 9 minutes", ring, rings[tue])
        clock.now = ring.until
        advance(Duration.ofMinutes(1).toMillis() + 1)
        settle { rings[tue] == null }
        assertEquals(listOf(tue), ringer.stopped.map { it.occurrenceId })
        assertTrue(checkNotNull(ledger.entry(tue)).events.any { it is MemberEvent.RingTimedOut && it.cycleId == ring.cycleId })
        assertEquals(true, events.single { it.first == "RING_TIMED_OUT" && "recorded" in it.second }.second["recorded"])
    }

    /**
     * A reconcile that left a doubt asks to be run again when it ends ([ReconcileReport.recheckAt]): the earliest moment asked
     * for waits, a later one is left to the reconcile it runs, and that reconcile settles the doubt (ADR 0038 decision 10).
     */
    @Test
    fun aReconcileThatLeftADoubtRunsAgainWhenItEnds() = test {
        lateinit var again: Reconciles
        val engine = AlarmEngine(repository, ledger, os, clock, log, ReservationBudget.DEFAULT, rings, Rechecks { again.at(it) })
        again = Reconciles(Lazy { engine }, scope, log, clock)
        val tue = id(create(), tue0700)
        // The alarm clock of 07:00 came, and the process that took it ended before recording it: its PendingIntent outlives it.
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        clock.now = tue0700.plusSeconds(3)
        val recheck = tue0700.plus(AlarmEngine.SLACK).plusMillis(1)
        assertEquals(recheck, engine.reconcileAll("APP_START").recheckAt)
        assertNull("nothing asked while AlarmManager may still hold it", os.armed[tue])
        again.at(recheck.plusSeconds(30))
        events.clear()
        advance(Duration.between(tue0700.plusSeconds(3), recheck).toMillis() - 1)
        settleBriefly()
        assertEquals("not before its moment", emptyList<Any?>(), reconciled())
        clock.now = recheck.plusMillis(Reconciles.QUIET_MS)
        advance(1 + Reconciles.QUIET_MS)
        settle { reconciled().isNotEmpty() }
        repeat(20) { settleBriefly() }
        assertEquals(listOf("RECHECK"), reconciled())
        assertEquals(TriggerKind.LATE to clock.now, os.armed[tue])
    }

    /**
     * The second 2-2b-1 review, second case, in the ring controller: a ring cut short (its process ended) is resumed by a trigger
     * that comes half a second before its deadline, and writing that takes a second. The alarm core found it due and started
     * it; by the time the controller has it, it is over: neither the ringing service nor a notification is asked for (they
     * were, and a timer of no length then ended it), and it is recorded as run out.
     */
    @Test
    fun aRingWhoseEndCameWhileItWasRecordedNeverSounds() = test {
        val tue = id(create(), tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        controller.onTrigger(DeliveredTrigger(tue, tue0700), null)
        val cut = rings[tue]!!
        // The process ends; the next one's ledger writes slowly: the resumed ring's deadline comes as its trigger is recorded.
        val slow = object : LedgerStore by ledger {
            override suspend fun markDue(occurrenceId: String, at: Instant): Boolean =
                ledger.markDue(occurrenceId, at).also { clock.now = clock.now.plusSeconds(1) }
        }
        val nextRings = ActiveRings()
        val nextRinger = FakeRinger()
        val nextEngine = AlarmEngine(repository, slow, os, clock, log, ReservationBudget.DEFAULT, nextRings)
        val nextReconciles = Reconciles(Lazy { nextEngine }, scope, log, clock)
        val next = RingController(Lazy { nextEngine }, nextRings, nextRinger, nextReconciles, clock, log, scope)
        clock.now = cut.until.minusMillis(500)
        os.deliver(tue)
        next.onTrigger(DeliveredTrigger(tue, clock.now), null)
        // The alarm core saw its end come and put nothing in the rings: nothing sounded, not even for a moment.
        assertEquals(emptyList<Ring>(), nextRinger.started)
        assertNull(nextRings[tue])
        assertEquals("RING_OVER", events.single { it.first == "TRIGGER_NO_RING" && it.second["occurrenceId"] == tue }.second["why"])
        assertTrue(events.none { it.first == "RING_OVER" })
        // The pass after records it run out.
        nextEngine.reconcileAll("TEST")
        assertTrue(checkNotNull(ledger.entry(tue)).events.any { it is MemberEvent.RingTimedOut && it.cycleId == cut.cycleId })
    }

    @Test
    fun aRingWhoseEndComesAsTheControllerGetsItIsOutOfTheRingsBeforeItsEndIsRecorded() = test {
        val tue = id(create(), tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        val nextRings = ActiveRings()
        val nextRinger = FakeRinger()
        var ringsAsRecorded: Ring? = null
        var recorded = false
        val watched = object : LedgerStore by ledger {
            override suspend fun append(occurrenceId: String, event: MemberEvent) {
                if (event is MemberEvent.RingTimedOut) {
                    ringsAsRecorded = nextRings[occurrenceId]
                    recorded = true
                }
                ledger.append(occurrenceId, event)
            }
        }
        var until: Instant? = null
        // Its end comes right after the alarm core put it in the rings, before the ring controller has it.
        val late = object : EngineLog {
            override fun event(name: String, vararg fields: Pair<String, Any?>) {
                log.event(name, *fields)
                if (name == "DELIVERED") nextRings[tue]?.let { clock.now = it.until.also { end -> until = end } }
            }
        }
        val nextEngine = AlarmEngine(repository, watched, os, clock, late, ReservationBudget.DEFAULT, nextRings)
        val nextReconciles = Reconciles(Lazy { nextEngine }, scope, late, clock)
        val next = RingController(Lazy { nextEngine }, nextRings, nextRinger, nextReconciles, clock, late, scope)
        next.onTrigger(DeliveredTrigger(tue, tue0700), null)
        assertTrue(until != null)
        assertEquals(emptyList<Ring>(), nextRinger.started)
        assertNull(nextRings[tue])
        assertTrue(events.any { it.first == "RING_OVER" && it.second["occurrenceId"] == tue })
        // Out of the rings before the alarm core recorded it run out (that may wait behind a pass).
        assertTrue(recorded)
        assertNull(ringsAsRecorded)
    }

    @Test
    fun withoutTheServiceTheRingIsLimited() = test {
        val a = id(create(), tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(a)
        ringer.path = RingPath.LIMITED
        controller.onTrigger(DeliveredTrigger(a, tue0700), null)
        assertTrue(rings[a]!!.limited)
        assertEquals("LIMITED", events.single { it.first == "RING_STARTED" }.second["path"])
    }

    @Test
    fun aServiceThatCannotComeToTheForegroundLeavesLimitedRings() = test {
        val a = id(create(), tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(a)
        controller.onTrigger(DeliveredTrigger(a, tue0700), null)
        assertFalse(rings[a]!!.limited)
        controller.demote("FGS_NOT_ALLOWED")
        assertTrue(rings[a]!!.limited)
        assertTrue(ringer.started.last().limited)
        assertEquals("FGS_NOT_ALLOWED", events.single { it.first == "RING_LIMITED" }.second["why"])
    }

    @Test
    fun whenTheAlarmCoreFailsTheTriggerRingsOnceAllTheSame() = test {
        val tue = id(create(), tue0700)
        val alarmId = checkNotNull(ledger.entry(tue)).alarmId
        clock.now = tue0700.plusSeconds(1)
        db.close() // the ledger cannot be read
        controller.onTrigger(DeliveredTrigger(tue, tue0700), alarmId)
        val ring = rings[tue]!!
        assertTrue(ring.failOpen)
        assertNull(ring.title)
        assertFalse(ring.canSnooze)
        assertEquals(alarmId, ring.alarmId)
        assertEquals(clock.now.plus(Duration.ofMinutes(10)), ring.until)
        assertTrue(events.any { it.first == "TRIGGER_FAILED" })
        // Once per occurrence in a process: its other alarm does not start it again.
        controller.act(tue, ring.cycleId, RingAction.DISMISS)
        controller.onTrigger(DeliveredTrigger(tue, tue0700), alarmId)
        assertEquals(1, ringer.started.size)
        assertEquals("FAIL_OPEN_RUNG", events.last { it.first == "TRIGGER_NO_RING" }.second["why"])
    }

    @Test
    fun aFailOpenRingIsDismissedHereOnly() = test {
        val tue = id(create(), tue0700)
        clock.now = tue0700.plusSeconds(1)
        db.close()
        controller.onTrigger(DeliveredTrigger(tue, tue0700), null)
        val ring = rings[tue]!!
        assertEquals(ActOutcome.Refused("FAIL_OPEN"), controller.act(tue, ring.cycleId, RingAction.DISMISS))
        assertNull(rings[tue])
        assertEquals(listOf(ring), ringer.stopped)
    }
}
