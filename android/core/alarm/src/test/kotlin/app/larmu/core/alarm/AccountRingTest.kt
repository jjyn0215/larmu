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
import app.larmu.core.data.db.AlarmEntity
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.data.db.ScheduleVersionEntity
import app.larmu.core.logic.ActionType
import app.larmu.core.logic.ApplyResult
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

    /**
     * R3-2b review: a process that ended between a page and the pass sync asked for leaves the account's deliveries waiting,
     * and the next process's first call may be a trigger. It takes them first (every call does), so the dismissal the account
     * ledger committed holds; the ACKs they make wait for a pass of the account's.
     */
    @Test
    fun aTriggerAfterARestartTakesTheDeliveriesWaitingFirst() = runTest {
        engine.reconcileAll("TEST")
        val restarted = AlarmEngine(repository, ledger, os, clock, log, ReservationBudget.DEFAULT, ActiveRings(), accounts = book)
        book.calls.clear()
        var waiting = true
        book.onDrain = { now ->
            if (waiting) {
                waiting = false
                ledger.append(tue, MemberEvent.ServerState("e1", 3, OwnState(OwnKind.DISMISSED, revision = 1), now))
                1
            } else {
                0
            }
        }
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)

        val outcome = restarted.onTrigger(DeliveredTrigger(tue, tue0700))

        assertTrue("no ring: $outcome", outcome is TriggerOutcome.NoRing)
        assertEquals("drain", book.calls.first())
        assertEquals("TRIGGER", events.single { it.first == "ACCOUNT_TAKEN" }.second["cause"])
        assertFalse("its ACKs wait for a pass of the account's", "release" in book.calls)

        // An answer and a pass of its own take what waits first too.
        restarted.act(wed, null, RingAction.SNOOZE)
        assertEquals(2, book.calls.count { it == "drain" })
        restarted.reconcileAll("TEST")
        assertEquals(3, book.calls.count { it == "drain" })
        assertFalse("release" in book.calls)
    }

    /**
     * R3-2b second review (ADR 0045 decision 4): when the account's deliveries cannot be taken, a trigger reads what waits for
     * its occurrence without writing. A dismissal the account ledger committed ends it: no ring and nothing recorded — a
     * dismissal is final, so no ring is owed after it.
     */
    @Test
    fun aTriggerDoesNotRingWhatADismissalWaitingEnds() = runTest {
        engine.reconcileAll("TEST")
        book.onDrain = { error("the ledger is gone") }
        book.onDismisses = { entry, _ -> entry.occurrenceId == tue }
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)

        assertEquals(TriggerOutcome.NoRing(AlarmEngine.DISMISSAL_WAITING), trigger(tue, tue0700))

        assertTrue("nothing recorded", ledger.entry(tue)!!.memberEvents.isEmpty())
        assertNull(rings[tue])
        assertEquals("TRIGGER", events.single { it.first == "ACCOUNT_NOT_TAKEN" }.second["cause"])
        assertEquals(tue, events.single { it.first == "DISMISSAL_WAITING" }.second["occurrenceId"])
    }

    /** The same for a ring under way that a new process resumes (its trigger after the process ended). */
    @Test
    fun aRingUnderWayIsNotResumedOverADismissalWaiting() = runTest {
        engine.reconcileAll("TEST")
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        assertTrue(trigger(tue, tue0700) is TriggerOutcome.Start)
        val restarted = AlarmEngine(repository, ledger, os, clock, log, ReservationBudget.DEFAULT, ActiveRings(), accounts = book)
        book.onDrain = { error("the ledger is gone") }
        book.onDismisses = { _, _ -> true }
        clock.now = tue0700.plusSeconds(30)

        assertEquals(TriggerOutcome.NoRing(AlarmEngine.DISMISSAL_WAITING), restarted.onTrigger(DeliveredTrigger(tue, null)))
    }

    /**
     * Anything else waiting (here: nothing that ends it) leaves the trigger as the ledger has it, and so does an inbox that
     * cannot be read: it rings (fail-open, ADR 0016).
     */
    @Test
    fun aTriggerRingsWhenWhatWaitsEndsNothing() = runTest {
        engine.reconcileAll("TEST")
        book.onDrain = { error("the ledger is gone") }
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)

        assertTrue(trigger(tue, tue0700) is TriggerOutcome.Start)
        assertTrue("dismisses" in book.calls)
    }

    @Test
    fun aTriggerRingsWhenWhatWaitsCannotBeRead() = runTest {
        engine.reconcileAll("TEST")
        book.onDrain = { error("the ledger is gone") }
        book.onDismisses = { _, _ -> throw IllegalStateException("unreadable") }
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)

        assertTrue(trigger(tue, tue0700) is TriggerOutcome.Start)
        assertEquals("IllegalStateException", events.single { it.first == "ACCOUNT_NOT_READ" }.second["error"])
    }

    /** Taken, what waited is in the ledger: nothing is read beside it. */
    @Test
    fun whatWaitsIsNotReadOnceTaken() = runTest {
        engine.reconcileAll("TEST")
        book.onDismisses = { _, _ -> error("not to be read") }
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)

        assertTrue(trigger(tue, tue0700) is TriggerOutcome.Start)
        assertFalse("dismisses" in book.calls)
    }

    /**
     * R3-2b review: the ledger keys an occurrence by its ID alone. One another person holds (another account signed in here
     * before) becomes this person's before it is judged, their state afresh: the other's dismissal does not end it — in a pass,
     * and in a trigger.
     */
    @Test
    fun anOccurrenceAnotherPersonHeldIsJudgedByThisPersonsState() = runTest {
        val carol = "44444444-4444-4444-8444-444444444444"
        ledger.ensure(tue, ACCOUNT_ALARM, 1, tue0700, clock.now, Owner(carol, 3))
        ledger.append(tue, MemberEvent.LocalAction("a1", ActionType.DISMISS, null, clock.now))

        engine.reconcileAll("TEST")

        assertEquals(Owner(PERSON, 3), ledger.entry(tue)!!.owner)
        assertEquals("Carol's dismissal is not theirs: reserved", TriggerKind.PLANNED to tue0700, os.alarmClocks[tue])

        // Carol's again before the trigger: the trigger judges by this person's state as well.
        ledger.append(tue, MemberEvent.OwnerChanged(carol, 3, clock.now))
        ledger.append(tue, MemberEvent.LocalAction("a2", ActionType.DISMISS, null, clock.now))
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        assertTrue(trigger(tue, tue0700) is TriggerOutcome.Start)
        assertEquals(Owner(PERSON, 3), ledger.entry(tue)!!.owner)
    }

    /**
     * R3-2b second review: an end another person's state made here — Carol dismissed Tuesday (finalized), and Wednesday's
     * tombstone — was hers, and goes with the owner change: this person's occurrences are reserved and rung. In a trigger as
     * well, when Carol's end came after the pass.
     */
    @Test
    fun anEndAnotherPersonsStateMadeGoesWithTheOccurrence() = runTest {
        val carol = "44444444-4444-4444-8444-444444444444"
        ledger.ensure(tue, ACCOUNT_ALARM, 1, tue0700, clock.now, Owner(carol, 3))
        ledger.append(tue, MemberEvent.LocalAction("a1", ActionType.DISMISS, null, clock.now))
        ledger.finalize(tue, clock.now)
        ledger.ensure(wed, ACCOUNT_ALARM, 1, wed0700, clock.now, Owner(carol, 3))
        ledger.cancel(wed, "OUT_OF_PLAN", clock.now)

        engine.reconcileAll("TEST")

        for (id in listOf(tue, wed)) {
            val entry = ledger.entry(id)!!
            assertEquals(Owner(PERSON, 3), entry.owner)
            assertEquals("not ended: $id", listOf(false, false, null), listOf(entry.finalized, entry.cancelled, entry.cancelReason))
        }
        assertEquals(TriggerKind.PLANNED to tue0700, os.alarmClocks[tue])
        assertEquals(TriggerKind.PLANNED to wed0700, os.alarmClocks[wed])

        // Carol's and ended again before the trigger: the trigger claims it as well.
        ledger.append(tue, MemberEvent.OwnerChanged(carol, 3, clock.now))
        ledger.append(tue, MemberEvent.LocalAction("a2", ActionType.DISMISS, null, clock.now))
        ledger.finalize(tue, clock.now)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        assertTrue(trigger(tue, tue0700) is TriggerOutcome.Start)
        assertEquals(Owner(PERSON, 3), ledger.entry(tue)!!.owner)
    }

    /**
     * R3-2b second review: an occurrence another person held that is due before this person's bound (they opted in after its
     * moment) is not theirs to ring, ended or not: left as it is — still hers, not rung late — and its trigger rings nothing.
     */
    @Test
    fun anotherPersonsOccurrenceBeforeTheBoundIsLeftAsItIs() = runTest {
        val carol = "44444444-4444-4444-8444-444444444444"
        clock.now = tue0700.plusSeconds(60)
        book.list[0] = accountRing(ringableFrom = tue0700.plusSeconds(30))
        ledger.ensure(tue, ACCOUNT_ALARM, 1, tue0700, tue0700.minusSeconds(3600), Owner(carol, 3))

        engine.reconcileAll("TEST")

        assertEquals("still Carol's", Owner(carol, 3), ledger.entry(tue)!!.owner)
        assertNull("not rung late", os.armed[tue])
        assertEquals(TriggerKind.PLANNED to wed0700, os.alarmClocks[wed])
        assertEquals(TriggerOutcome.NoRing(AlarmEngine.OTHER_OWNER), trigger(tue, tue0700))
        assertTrue(ledger.entry(tue)!!.memberEvents.isEmpty())

        // Ended by her: the same, her end kept.
        ledger.append(tue, MemberEvent.LocalAction("a1", ActionType.DISMISS, null, clock.now))
        ledger.finalize(tue, clock.now)
        engine.reconcileAll("TEST")
        assertEquals(Owner(carol, 3), ledger.entry(tue)!!.owner)
        assertTrue(ledger.entry(tue)!!.finalized)
        assertNull(os.armed[tue])
    }

    /** R3-2b second review: back at a newer epoch, the end their own state made is made again from it: still not rung. */
    @Test
    fun aComebackEndsAgainWhatTheirStateEnded() = runTest {
        ledger.ensure(tue, ACCOUNT_ALARM, 1, tue0700, clock.now, Owner(PERSON, 2))
        ledger.append(tue, MemberEvent.ServerState("e1", 2, OwnState(OwnKind.DISMISSED, revision = 1), clock.now))
        ledger.finalize(tue, clock.now)

        engine.reconcileAll("TEST")

        val entry = ledger.entry(tue)!!
        assertEquals(Owner(PERSON, 3), entry.owner)
        assertTrue("ended again by their state", entry.finalized)
        assertNull(os.armed[tue])
    }

    /**
     * R3-2b review: back in the group at a newer epoch (3 after 2), an occurrence goes on at it, as the server's state of it
     * does: still dismissed, and what comes at the new epoch is taken.
     */
    @Test
    fun aComebackMovesTheOccurrenceToTheNewEpochWithItsState() = runTest {
        ledger.ensure(tue, ACCOUNT_ALARM, 1, tue0700, clock.now, Owner(PERSON, 2))
        ledger.append(tue, MemberEvent.ServerState("e1", 2, OwnState(OwnKind.DISMISSED, revision = 1), clock.now))

        engine.reconcileAll("TEST")

        val entry = ledger.entry(tue)!!
        assertEquals(Owner(PERSON, 3), entry.owner)
        assertNull("still dismissed", os.armed[tue])
        assertEquals(ApplyResult.APPLIED, entry.memberOrNew().serverState("e2", 3, OwnState(OwnKind.DISMISSED, revision = 2), clock.now).result)
    }

    /** A local alarm's occurrence the account wrote into (an older build) is the local alarm's again, its state afresh. */
    @Test
    fun aLocalAlarmsOccurrenceTheAccountWroteIntoIsItsOwnAgain() = runTest {
        // Written straight into the database: saving through LocalAlarms would run a pass first.
        val local = "10ca1000-0000-4000-8000-000000000001"
        db.alarms().insert(AlarmEntity(local, "Wake", 1, 0, 0, null, 5, "classic", "SOUND"))
        db.alarms().insertVersion(ScheduleVersionEntity(local, 1, Instant.parse("2026-12-20T00:00:00Z").toEpochMilli(), 420, 0x7F, "Asia/Seoul", "2026-12-21", null, true))
        val id = OccurrenceIds.occurrenceId(local, 1, wed0700)
        ledger.ensure(id, local, 1, wed0700, clock.now, Owner(PERSON, null))
        ledger.append(id, MemberEvent.ServerState("e1", null, OwnState(OwnKind.DISMISSED, revision = 1), clock.now))

        engine.reconcileAll("TEST")

        assertEquals(Owner.LOCAL, ledger.entry(id)!!.owner)
        assertEquals(TriggerKind.PLANNED to wed0700, os.alarmClocks[id])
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
