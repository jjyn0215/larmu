package app.larmu.core.alarm

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.alarm.ring.ActiveRings
import app.larmu.core.alarm.ring.RingAction
import app.larmu.core.data.AlarmDraft
import app.larmu.core.data.AlarmRepository
import app.larmu.core.data.AlarmSettings
import app.larmu.core.data.LedgerStore
import app.larmu.core.data.MemberEvent
import app.larmu.core.data.RoomAlarmRepository
import app.larmu.core.data.RoomLedgerStore
import app.larmu.core.data.TriggerKind
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.logic.plan.OccurrenceIds
import dagger.Lazy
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
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The Direct Boot copy (PRD 6.3.7, ADR 0041): before the first unlock the alarm core reads the copy for the ledger (judged
 * pinned), never credential-encrypted storage; once unlocked, the first call merges what the copy took into the ledger.
 */
@RunWith(RobolectricTestRunner::class)
class DirectBootTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LarmuDatabase::class.java).build()

    /** Before the first unlock credential-encrypted storage cannot be read: every call of the ledger or the alarms fails then. */
    @Volatile private var locked = false
    private val ceReads = CopyOnWriteArrayList<String>()
    private val repository: AlarmRepository = guarded<AlarmRepository>(RoomAlarmRepository(Lazy { db }))
    private val ledger: LedgerStore = guarded<LedgerStore>(RoomLedgerStore(Lazy { db }))
    private val store = MemoryDirectBootStore()
    private val os = FakeOsAlarms()
    private val clock = MutableClock(Instant.parse("2026-12-21T09:00:00Z")) // Mon 18:00 in Seoul
    private val events = CopyOnWriteArrayList<Pair<String, Map<String, Any?>>>()
    private val log = object : EngineLog {
        override fun event(name: String, vararg fields: Pair<String, Any?>) {
            events += name to fields.toMap()
        }
    }
    private var rings = ActiveRings()
    private var engine = process()
    private val seoul = ZoneId.of("Asia/Seoul")
    private val every = DayOfWeek.entries.toSet()
    private val tue0700 = Instant.parse("2026-12-21T22:00:00Z")
    private val wed0700 = Instant.parse("2026-12-22T22:00:00Z")
    private val thu0700 = Instant.parse("2026-12-23T22:00:00Z")

    @After
    fun close() = db.close()

    /** [target] as the alarm core sees it: a call while [locked] is a read of credential-encrypted storage, and fails. */
    private inline fun <reified T : Any> guarded(target: T): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
            if (locked) {
                ceReads += method.name
                throw IllegalStateException("credential-encrypted storage read before the first unlock: ${method.name}")
            }
            try {
                method.invoke(target, *(args ?: emptyArray()))
            } catch (error: InvocationTargetException) {
                throw error.targetException
            }
        } as T

    /** A new process: the OS keeps what it held, nothing rings in it yet, and the copy is read again from its store. */
    private fun process(budget: ReservationBudget = ReservationBudget.DEFAULT, ledger: LedgerStore = this.ledger): AlarmEngine {
        rings = ActiveRings()
        val copy = DirectBootLedger(store, log)
        return AlarmEngine(repository, ledger, os, clock, log, budget, rings, directBoot = DirectBoot(UserUnlock { !locked }, copy))
    }

    private fun nextProcess(budget: ReservationBudget = ReservationBudget.DEFAULT) {
        engine = process(budget)
    }

    /** A reboot that stays locked (until the test sets [locked] false): AlarmManager and JobScheduler let everything go, and a new process starts. */
    private fun lockedReboot() {
        os.reboot()
        locked = true
        nextProcess()
    }

    private suspend fun create(time: LocalTime = LocalTime.of(7, 0)): String =
        LocalAlarms(repository, engine, clock).create(AlarmDraft("Wake", time, every, AlarmSettings()), seoul).alarmId

    private fun id(alarmId: String, at: Instant) = OccurrenceIds.occurrenceId(alarmId, 1, at)

    private suspend fun trigger(occurrenceId: String, at: Instant?): TriggerOutcome =
        engine.onTrigger(DeliveredTrigger(occurrenceId, at)).also { if (it is TriggerOutcome.Start) rings.put(it.ring) }

    private suspend fun answer(occurrenceId: String, action: RingAction): ActOutcome {
        val ring = checkNotNull(rings[occurrenceId])
        return engine.act(occurrenceId, ring.cycleId, action).also { rings.remove(occurrenceId, ring.cycleId) }
    }

    private fun copy(): DirectBootCopy = checkNotNull(store.copy)

    private fun copied(occurrenceId: String) = copy().entries.single { it.occurrenceId == occurrenceId }

    private suspend fun events(occurrenceId: String) = checkNotNull(ledger.entry(occurrenceId)).events

    @Test
    fun everyPassWritesWhatItLeavesToRingWithoutTitleOrRule() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        val wed = id(alarm, wed0700)
        val written = copy()
        assertEquals(setOf(tue, wed), written.entries.map { it.occurrenceId }.toSet())
        assertEquals(setOf(tue, wed), written.reservations.map { it.occurrenceId }.toSet())
        assertEquals(listOf(CopyAlarm.of(alarm, AlarmSettings())), written.alarms)
        assertFalse(written.unmerged)
        // No title or rule in device-protected storage (the copy's shape has none).
        val json = AtomicFileDirectBootStore.CODEC.encodeToString(DirectBootCopy.serializer(), written)
        assertFalse(json, "Wake" in json)
        // Switched off, its occurrences leave the copy: nothing of it rings before the first unlock.
        LocalAlarms(repository, engine, clock).setEnabled(alarm, false)
        assertEquals(emptyList<CopyEntry>(), copy().entries)
        assertEquals(emptyList<CopyReservation>(), copy().reservations)
    }

    @Test
    fun aLockedBootAsksWhatTheCopyHoldsWithoutReadingTheLedger() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        val wed = id(alarm, wed0700)
        lockedReboot()
        val report = engine.reconcileAll("LOCKED_BOOT")
        assertEquals(setOf(tue, wed), report.armed.toSet())
        assertEquals(mapOf(tue to (TriggerKind.PLANNED to tue0700), wed to (TriggerKind.PLANNED to wed0700)), os.armed)
        assertEquals(emptyList<String>(), ceReads)
        // Pinned: nothing generated beyond what the copy holds (Thursday is the ledger's to plan once unlocked).
        assertTrue(copy().entries.none { it.plannedAtMs == thu0700.toEpochMilli() })
        assertTrue(copy().unmerged)
        assertEquals(setOf(os.boot), copy().reservations.map { it.bootCount }.toSet())
    }

    @Test
    fun aTriggerWhileLockedRingsWithoutItsTitleAndTheUnlockMergesIt() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        val wed = id(alarm, wed0700)
        lockedReboot()
        engine.reconcileAll("LOCKED_BOOT")
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        val ring = (trigger(tue, tue0700) as TriggerOutcome.Start).ring
        assertNull("no title before the first unlock", ring.title)
        assertEquals(AlarmSettings().snoozeMinutes, ring.snoozeMinutes)
        engine.reconcileAll("TRIGGER")
        assertEquals(emptyList<String>(), ceReads)
        val cycle = copied(tue).events.single { it.type == CopyEvent.RING_STARTED }.cycleId
        assertEquals(ring.cycleId, cycle)

        // Unlocked in the same process: the first call merges, and the ring takes its title.
        locked = false
        val report = engine.reconcileAll("BOOT")
        assertEquals(listOf(ring.cycleId), events(tue).filterIsInstance<MemberEvent.RingStarted>().map { it.cycleId })
        assertNotNull(ledger.reservations().single { it.occurrenceId == tue }.deliveredAt)
        assertEquals("Wake", rings[tue]?.title)
        // What the locked pass asked stands (this boot's), and is not asked again; Thursday, the ledger's to plan, is.
        assertFalse(wed in report.armed)
        assertEquals(setOf(id(alarm, thu0700)), report.armed.toSet())
        assertFalse(copy().unmerged)
        assertEquals(1, events.count { it.first == "DIRECT_BOOT_MERGED" })
    }

    @Test
    fun aSnoozeWhileLockedArmsTheSnoozeAndIsMerged() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        lockedReboot()
        engine.reconcileAll("LOCKED_BOOT")
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        trigger(tue, tue0700)
        val until = (answer(tue, RingAction.SNOOZE) as ActOutcome.Applied).snoozeUntil
        assertEquals(clock.now.plus(Duration.ofMinutes(AlarmSettings().snoozeMinutes.toLong())), until)
        engine.reconcileAll("SNOOZE")
        assertEquals(TriggerKind.SNOOZE to until, os.armed[tue])
        assertEquals(emptyList<String>(), ceReads)

        locked = false
        nextProcess()
        val calls = os.calls.size
        val report = engine.reconcileAll("BOOT")
        assertTrue(events(tue).any { it is MemberEvent.LocalAction })
        assertFalse("the snooze stands: not asked again", tue in report.armed)
        assertTrue(os.calls.drop(calls).none { tue in it })
        assertEquals(TriggerKind.SNOOZE to until, os.armed[tue])
    }

    @Test
    fun aRingThatRunsOutWhileLockedIsMergedAsTimedOut() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        lockedReboot()
        engine.reconcileAll("LOCKED_BOOT")
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        val ring = (trigger(tue, tue0700) as TriggerOutcome.Start).ring
        clock.now = ring.until
        assertTrue(engine.timedOut(tue, ring.cycleId))
        rings.remove(tue, ring.cycleId)
        locked = false
        nextProcess()
        engine.reconcileAll("BOOT")
        assertEquals(listOf(ring.cycleId), events(tue).filterIsInstance<MemberEvent.RingTimedOut>().map { it.cycleId })
    }

    /**
     * The sentinel a pass before the unlock scheduled is merged with its boot: the process read it then and reads it no more, so
     * only the merge writes this boot into the ledger, and a force-stop after the unlock is still told by its absence.
     */
    @Test
    fun theSentinelScheduledWhileLockedStillTellsAForceStopAfterTheUnlock() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        val wed = id(alarm, wed0700)
        lockedReboot()
        engine.reconcileAll("LOCKED_BOOT")
        assertTrue(os.sentinel)
        assertEquals(os.boot, copy().sentinelBoot)
        locked = false
        assertEquals(emptyList<String>(), engine.reconcileAll("BOOT").armed)
        assertEquals(os.boot, ledger.sentinelBoot())
        // Another alarm app rings at 07:00 too, so the next alarm clock tells nothing; before Android 15 a force-stop leaves the
        // PendingIntents and takes the sentinel with the alarms.
        os.otherAlarmClock = tue0700
        os.forceStop(cancelsPendingIntents = false)
        nextProcess()
        assertEquals(setOf(tue, wed), engine.reconcileAll("APP_START").armed.toSet())
        assertEquals(setOf(tue, wed), os.armed.keys)
    }

    /** A merge whose end was not written (the process ended, the store failed) is merged again, and takes nothing twice. */
    @Test
    fun aMergeAgainTakesNothingTwice() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        lockedReboot()
        engine.reconcileAll("LOCKED_BOOT")
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        trigger(tue, tue0700)
        answer(tue, RingAction.DISMISS)
        val unmerged = copy()
        assertTrue(unmerged.unmerged)
        locked = false
        nextProcess()
        engine.reconcileAll("BOOT")
        val once = events(tue)
        val reservations = ledger.reservations()
        // The copy as it was before the merge, as if its end never reached the store.
        store.copy = unmerged
        nextProcess()
        engine.reconcileAll("APP_START")
        assertEquals(once, events(tue))
        assertEquals(reservations.map { it.occurrenceId to it.deliveredAt }, ledger.reservations().map { it.occurrenceId to it.deliveredAt })
        assertEquals(2, events.count { it.first == "DIRECT_BOOT_MERGED" })
        assertEquals(0, events.last { it.first == "DIRECT_BOOT_MERGED" }.second["events"])
    }

    /** What the ledger commits of a ring is in the copy by then: a ring, its delivery, an answer (ADR 0041). */
    @Test
    fun theCopyIsNeverBehindTheLedger() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        // No pass between: what the trigger's and the answer's own transactions wrote.
        val ring = (trigger(tue, tue0700) as TriggerOutcome.Start).ring
        assertEquals(ring.cycleId, copied(tue).events.single { it.type == CopyEvent.RING_STARTED }.cycleId)
        assertNotNull(copy().reservations.single { it.occurrenceId == tue }.deliveredAtMs)
        answer(tue, RingAction.DISMISS)
        assertEquals(listOf(CopyEvent.RING_STARTED, CopyEvent.LOCAL_ACTION), copied(tue).events.map { it.type })
        assertFalse(copy().unmerged)
    }

    /** A copy that cannot be read is an empty one: nothing rings from it, and the ledger is untouched. */
    @Test
    fun anUnreadableCopyIsEmpty() = runTest {
        create()
        lockedReboot()
        engine = AlarmEngine(
            repository, ledger, os, clock, log, ReservationBudget.DEFAULT, rings,
            directBoot = DirectBoot(UserUnlock { !locked }, DirectBootLedger(object : DirectBootStore {
                override fun read(): DirectBootCopy = error("corrupt")
                override fun write(copy: DirectBootCopy) = Unit
            }, log)),
        )
        assertEquals(ReconcileReport(), engine.reconcileAll("LOCKED_BOOT").copy(recheckAt = null))
        assertEquals(1, events.count { it.first == "DIRECT_BOOT_UNREADABLE" })
        assertEquals(emptyList<String>(), ceReads)
    }

    /** A copy that cannot be written changes nothing else: the ledger stays the record, and the next pass writes it. */
    @Test
    fun aCopyThatCannotBeWrittenIsLoggedAndChangesNothingElse() = runTest {
        var fail = true
        val failing = object : DirectBootStore {
            override fun read(): DirectBootCopy? = store.read()
            override fun write(copy: DirectBootCopy) {
                if (fail) throw java.io.IOException("disk full")
                store.write(copy)
            }
        }
        engine = AlarmEngine(repository, ledger, os, clock, log, ReservationBudget.DEFAULT, rings, directBoot = DirectBoot(UserUnlock { !locked }, DirectBootLedger(failing, log)))
        val alarm = create()
        assertEquals(2, os.armed.size)
        assertNull(store.copy)
        assertTrue(events.any { it.first == "DIRECT_BOOT_NOT_WRITTEN" })
        fail = false
        engine.reconcileAll("APP_START")
        assertEquals(setOf(id(alarm, tue0700), id(alarm, wed0700)), copy().entries.map { it.occurrenceId }.toSet())
    }

    /** What a pass defers is in the copy too (ADR 0037): a pass before the first unlock asks it once there is room. */
    @Test
    fun whatAPassDefersIsInTheCopy() = runTest {
        val small = ReservationBudget(total = 3, planned = 2)
        nextProcess(small)
        val seven = create(LocalTime.of(7, 0))
        val eight = create(LocalTime.of(8, 0))
        val tue0800 = tue0700.plus(Duration.ofHours(1))
        val wed0800 = wed0700.plus(Duration.ofHours(1))
        assertEquals(setOf(id(seven, tue0700), id(eight, tue0800)), os.armed.keys)
        val deferred = setOf(id(seven, wed0700), id(eight, wed0800))
        assertEquals(deferred + os.armed.keys, copy().entries.map { it.occurrenceId }.toSet())
        assertTrue(copy().entries.filter { it.occurrenceId in deferred }.all { it.events.isEmpty() })

        lockedReboot()
        engine = process(small)
        val report = engine.reconcileAll("LOCKED_BOOT")
        assertEquals(setOf(id(seven, tue0700), id(eight, tue0800)), report.armed.toSet())
        assertEquals(deferred, report.deferred.toSet())
        // The 07:00 trigger's pass asks the next one there is room for.
        clock.now = tue0700.plusSeconds(1)
        os.deliver(id(seven, tue0700))
        trigger(id(seven, tue0700), tue0700)
        answer(id(seven, tue0700), RingAction.DISMISS)
        assertEquals(listOf(id(seven, wed0700)), engine.reconcileAll("TRIGGER").armed)
        assertEquals(emptyList<String>(), ceReads)
    }

    /**
     * A copy ahead of the ledger (ADR 0041, accepted): the process ended after the copy took a ring and before the ledger
     * committed it. Before the first unlock that ring is resumed, once; the merge then gives the ledger that ring.
     */
    @Test
    fun aCopyAheadOfTheLedgerResumesItsRingOnceBeforeTheUnlock() = runTest {
        var endBeforeCommit = false
        val ending = object : LedgerStore by ledger {
            override suspend fun <T> transaction(block: suspend () -> T): T = ledger.transaction {
                block().also { if (endBeforeCommit) throw IllegalStateException("the process ends before the commit") }
            }
        }
        engine = process(ledger = ending)
        val alarm = create()
        val tue = id(alarm, tue0700)
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        endBeforeCommit = true
        assertTrue(runCatching { trigger(tue, tue0700) }.isFailure)
        endBeforeCommit = false
        assertEquals(emptyList<MemberEvent>(), events(tue).filterIsInstance<MemberEvent.RingStarted>())
        val cycle = checkNotNull(copied(tue).events.single { it.type == CopyEvent.RING_STARTED }.cycleId)

        clock.now = tue0700.plusSeconds(30)
        lockedReboot()
        engine.reconcileAll("LOCKED_BOOT")
        val (kind, at) = checkNotNull(os.armed[tue])
        assertEquals(TriggerKind.RESUME, kind)
        os.deliver(tue)
        val ring = (trigger(tue, at) as TriggerOutcome.Start).ring
        assertTrue(ring.resumed)
        assertEquals(cycle, ring.cycleId)

        locked = false
        engine.reconcileAll("BOOT")
        assertEquals(listOf(cycle), events(tue).filterIsInstance<MemberEvent.RingStarted>().map { it.cycleId })
        assertEquals("Wake", rings[tue]?.title)
    }
}
