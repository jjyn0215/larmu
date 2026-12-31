package app.larmu.core.alarm

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.alarm.ring.ActiveRings
import app.larmu.core.alarm.ring.RingAction
import app.larmu.core.data.AlarmDraft
import app.larmu.core.data.AlarmSettings
import app.larmu.core.data.MemberEvent
import app.larmu.core.data.Owner
import app.larmu.core.data.RoomAlarmRepository
import app.larmu.core.data.RoomLedgerStore
import app.larmu.core.data.TriggerKind
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.logic.plan.OccurrenceIds
import app.larmu.core.logic.ring.OwnKind
import app.larmu.core.logic.ring.OwnState
import dagger.Lazy
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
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

/**
 * Account alarms in the alarm core (R3-2b, ADR 0045): reserved and rung like local ones with the person's settings, made only
 * from their bound, their occurrences written with the person; the account's deliveries taken under the core's lock before a
 * pass, their ACKs let go after it.
 */
@RunWith(RobolectricTestRunner::class)
class AccountRingTest {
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
    private val book = FakeAccountBook(accountRing())
    private val rings = ActiveRings()
    private val engine = AlarmEngine(repository, ledger, os, clock, log, ReservationBudget.DEFAULT, rings, accounts = book)
    private val tue0700 = Instant.parse("2026-12-21T22:00:00Z")
    private val wed0700 = Instant.parse("2026-12-22T22:00:00Z")
    private val tue = OccurrenceIds.occurrenceId(ACCOUNT_ALARM, 1, tue0700)
    private val wed = OccurrenceIds.occurrenceId(ACCOUNT_ALARM, 1, wed0700)

    @After
    fun close() = db.close()

    private suspend fun trigger(occurrenceId: String, at: Instant?): TriggerOutcome =
        engine.onTrigger(DeliveredTrigger(occurrenceId, at)).also { if (it is TriggerOutcome.Start) rings.put(it.ring) }

    @Test
    fun anAccountAlarmIsReservedAndRungWithThePersonsSettings() = runTest {
        engine.reconcileAll("TEST")

        assertEquals(TriggerKind.PLANNED to tue0700, os.alarmClocks[tue])
        assertEquals(TriggerKind.PLANNED to wed0700, os.alarmClocks[wed])
        assertEquals("written with the person and their membership epoch", Owner(PERSON, 3), ledger.entry(tue)!!.owner)

        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        val ring = (trigger(tue, tue0700) as TriggerOutcome.Start).ring
        assertEquals(ACCOUNT_ALARM, ring.alarmId)
        assertEquals("Family", ring.title)
        assertEquals(10, ring.snoozeMinutes)
        assertEquals("the participation's snooze length", ActOutcome.Applied(clock.now.plus(Duration.ofMinutes(10))), engine.act(tue, ring.cycleId, RingAction.SNOOZE))
    }

    @Test
    fun aDueOccurrenceBeforeTheBoundIsNotMade() = runTest {
        // Due a minute ago, and the person opted in after it: not theirs to ring (S1-d9).
        clock.now = tue0700.plusSeconds(60)
        book.list[0] = accountRing(ringableFrom = tue0700.plusSeconds(30))
        engine.reconcileAll("TEST")
        assertNull(ledger.entry(tue))
        assertNull(os.armed[tue])
        assertEquals(TriggerKind.PLANNED to wed0700, os.alarmClocks[wed])

        // Opted in before it: rung late.
        book.list[0] = accountRing(ringableFrom = tue0700.minusSeconds(3600))
        engine.reconcileAll("TEST")
        assertEquals(TriggerKind.LATE to clock.now, os.alarmClocks[tue])
    }

    @Test
    fun takingTheAccountDrainsUnderTheLockThenRunsAPassThenLetsTheAcksGo() = runTest {
        engine.reconcileAll("TEST")
        book.calls.clear()
        // The handoff writes the person's confirmed dismissal of Tuesday into its occurrence (what the account ledger took).
        book.onDrain = { now ->
            ledger.append(tue, MemberEvent.ServerState("e1", 3, OwnState(OwnKind.DISMISSED, revision = 1), now))
            1
        }

        assertTrue(engine.takeAccount("ACCOUNT_SYNC"))

        assertEquals("drain", book.calls.first())
        assertEquals("release", book.calls.last())
        assertTrue("the pass between them read the account's alarms", "rings" in book.calls)
        assertNull("the pass saw the dismissal: Tuesday's reservation went", os.armed[tue])
        assertNotNull(os.alarmClocks[wed])
        assertEquals(1, events.single { it.first == "ACCOUNT_TAKEN" }.second["deliveries"])
    }

    @Test
    fun aDrainThatFailsKeepsTheAcksHeld() = runTest {
        book.onDrain = { error("the ledger is gone") }

        assertFalse(engine.takeAccount("ACCOUNT_SYNC"))

        assertFalse("release" in book.calls)
        assertEquals("IllegalStateException", events.single { it.first == "ACCOUNT_NOT_TAKEN" }.second["error"])
        // The core still works for the next call.
        book.onDrain = { 0 }
        assertTrue(engine.takeAccount("ACCOUNT_SYNC"))
        assertEquals("release", book.calls.last())
    }

    @Test
    fun anAccountAlarmWithALocalAlarmsIdIsLeftOut() = runTest {
        val local = LocalAlarms(repository, engine, clock)
            .create(AlarmDraft("Wake", LocalTime.of(7, 0), DayOfWeek.entries.toSet(), AlarmSettings()), ZoneId.of("Asia/Seoul")).alarmId
        book.list[0] = accountRing(id = local, settings = AlarmSettings(snoozeMinutes = 15), title = "Not mine", time = LocalTime.of(8, 0))
        engine.reconcileAll("TEST")

        val id = OccurrenceIds.occurrenceId(local, 1, tue0700)
        assertEquals("the local alarm's", Owner.LOCAL, ledger.entry(id)!!.owner)
        assertFalse("not out of the account's plan", ledger.entry(id)!!.cancelled)
        assertEquals("nothing of the account's plan", setOf(tue0700, wed0700), ledger.entries(local).map { it.plannedAt }.toSet())
        clock.now = tue0700.plusSeconds(1)
        os.deliver(id)
        val ring = (trigger(id, tue0700) as TriggerOutcome.Start).ring
        assertEquals("Wake", ring.title)
        assertEquals(AlarmSettings().snoozeMinutes, ring.snoozeMinutes)
    }

    @Test
    fun aDeletedAccountAlarmRingsOnWhatItStartedAndNothingNew() = runTest {
        engine.reconcileAll("TEST")
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        val ring = (trigger(tue, tue0700) as TriggerOutcome.Start).ring

        book.list[0] = accountRing().copy(plan = null, title = null)
        engine.reconcileAll("TEST")

        assertFalse("the ring under way goes on", ledger.entry(tue)!!.cancelled)
        assertEquals(ring, rings[tue])
        assertTrue("Wednesday is cancelled", ledger.entry(wed)!!.cancelled)
        assertNull(os.armed[wed])
    }
}
