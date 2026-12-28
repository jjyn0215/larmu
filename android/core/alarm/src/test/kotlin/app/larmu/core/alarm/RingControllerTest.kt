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
    private val reconciles = Reconciles(Lazy { engine }, scope, log)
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
