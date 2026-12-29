package app.larmu.core.alarm

import android.util.AtomicFile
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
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

    @get:Rule
    val folder = TemporaryFolder()

    @After
    fun close() = db.close()

    /**
     * An `AtomicFile` that loses its renames while [lose]: `finishWrite` returns as AOSP's does when the rename fails (it only
     * logs), and the file keeps the old copy.
     */
    private class LosingAtomicFile(base: File) : AtomicFile(base) {
        var lose = false

        override fun finishWrite(str: FileOutputStream?) {
            if (!lose) return super.finishWrite(str)
            str?.close()
        }
    }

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
    private fun process(
        budget: ReservationBudget = ReservationBudget.DEFAULT,
        ledger: LedgerStore = this.ledger,
        store: DirectBootStore = this.store,
    ): AlarmEngine {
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

    /**
     * A copy that cannot be read is an empty one: nothing rings from it, and the ledger is untouched. Read but not a copy
     * (broken), it is set aside; not read this time (an I/O error), the file is left for the next process.
     */
    @Test
    fun anUnreadableCopyIsEmpty() = runTest {
        create()
        for ((failure, setAside) in listOf(IllegalStateException("corrupt") to true, IOException("busy") to false)) {
            lockedReboot()
            var quarantined = false
            engine = AlarmEngine(
                repository, ledger, os, clock, log, ReservationBudget.DEFAULT, rings,
                directBoot = DirectBoot(UserUnlock { !locked }, DirectBootLedger(object : DirectBootStore {
                    override fun read(): DirectBootCopy = throw failure
                    override fun write(copy: DirectBootCopy) = Unit
                    override fun quarantine() {
                        quarantined = true
                    }
                }, log)),
            )
            events.clear()
            assertEquals(ReconcileReport(), engine.reconcileAll("LOCKED_BOOT").copy(recheckAt = null))
            assertEquals(1, events.count { it.first == "DIRECT_BOOT_UNREADABLE" })
            assertEquals(failure.javaClass.simpleName, setAside, quarantined)
            assertEquals(emptyList<String>(), ceReads)
            locked = false
        }
    }

    /**
     * A copy whose JSON parses but whose event does not convert (a ring started with no cycle, 2-2b-2 review) is broken: set
     * aside whole, so the first call after the unlock merges nothing and the ledger recovers the alarms.
     */
    @Test
    fun aCopyWithAnEventThatDoesNotConvertIsSetAsideAndTheLedgerRecovers() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        val wed = id(alarm, wed0700)
        val broken = copy().let { c ->
            c.copy(
                unmerged = true,
                entries = c.entries.map { if (it.occurrenceId == tue) it.copy(events = listOf(CopyEvent(CopyEvent.RING_STARTED, tue0700.toEpochMilli()))) else it },
            )
        }
        store.copy = broken
        os.reboot()
        nextProcess()
        assertEquals(setOf(tue, wed), engine.reconcileAll("BOOT").armed.toSet())
        assertEquals(broken, store.quarantined)
        assertEquals(1, events.count { it.first == "DIRECT_BOOT_QUARANTINED" })
        assertEquals(0, events.count { it.first == "DIRECT_BOOT_MERGED" })
        assertEquals(emptyList<MemberEvent>(), events(tue))
        // The pass wrote a new copy from the ledger.
        assertEquals(setOf(tue, wed), copy().entries.map { it.occurrenceId }.toSet())
        assertFalse(copy().unmerged)
    }

    /**
     * A broken copy before the first unlock (an alarm's settings no alarm can have): judged as an empty copy, so nothing rings
     * until the unlock, and the first pass after it asks what the ledger holds (ADR 0041).
     */
    @Test
    fun aBrokenCopyBeforeTheFirstUnlockRingsNothingAndTheUnlockRecoversFromTheLedger() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        val wed = id(alarm, wed0700)
        val broken = copy().let { c -> c.copy(alarms = c.alarms.map { it.copy(snoozeMinutes = 7) }) }
        store.copy = broken
        lockedReboot()
        assertEquals(emptyList<String>(), engine.reconcileAll("LOCKED_BOOT").armed)
        assertEquals(emptyMap<String, Pair<TriggerKind, Instant>>(), os.armed)
        assertEquals(emptyList<String>(), ceReads)
        assertEquals(broken, store.quarantined)
        locked = false
        assertEquals(setOf(tue, wed), engine.reconcileAll("BOOT").armed.toSet())
        assertEquals(setOf(tue, wed), copy().entries.map { it.occurrenceId }.toSet())
        assertEquals(listOf(5), copy().alarms.map { it.snoozeMinutes })
    }

    /** The file store sets a broken copy aside (not JSON, or an event that does not convert), and the next write starts anew. */
    @Test
    fun theFileStoreSetsABrokenCopyAside() {
        val base = File(folder.root, AtomicFileDirectBootStore.FILE_NAME)
        val aside = File(folder.root, AtomicFileDirectBootStore.BROKEN_NAME)
        val texts = listOf(
            "{\"entries\":[{\"occurrenceId\":\"o\",\"alarmId\":\"a\",\"scheduleVersion\":1,\"plannedAtMs\":0,\"events\":[{\"type\":\"RING_STARTED\",\"atMs\":0}]}],\"unmerged\":true}",
            "{\"entries\":[",
        )
        for (text in texts) {
            base.writeText(text)
            val fileStore = AtomicFileDirectBootStore { AtomicFile(base) }
            val copy = DirectBootLedger(fileStore, log)
            assertFalse(copy.unmerged())
            assertFalse(base.exists())
            assertEquals(text, aside.readText())
            val next = DirectBootCopy(alarms = listOf(CopyAlarm.of("a", AlarmSettings())))
            copy.replace(next)
            assertEquals(next, fileStore.read())
        }
    }

    /** `AtomicFile` only logs a rename that failed: the store reads the file back, and a copy not replaced is a failed write. */
    @Test
    fun aWriteWhoseRenameFailedIsAFailedWrite() {
        val file = LosingAtomicFile(File(folder.root, AtomicFileDirectBootStore.FILE_NAME))
        val fileStore = AtomicFileDirectBootStore { file }
        val first = DirectBootCopy(alarms = listOf(CopyAlarm.of("a", AlarmSettings())))
        fileStore.write(first)
        assertEquals(first, fileStore.read())
        file.lose = true
        assertTrue(runCatching { fileStore.write(DirectBootCopy()) }.exceptionOrNull() is IOException)
        assertEquals("the old copy stays", first, fileStore.read())
        file.lose = false
        fileStore.write(DirectBootCopy())
        assertEquals(DirectBootCopy(), fileStore.read())
    }

    /**
     * An alarm switched off as the file fails to be replaced (2-2b-2 review): the copy in memory stays what the file holds, so
     * the next pass writes it again, and a locked reboot after it rings nothing of the alarm.
     */
    @Test
    fun anAlarmSwitchedOffAsTheCopyIsNotReplacedIsWrittenByTheNextPass() = runTest {
        val file = LosingAtomicFile(File(folder.root, AtomicFileDirectBootStore.FILE_NAME))
        val fileStore = AtomicFileDirectBootStore { file }
        engine = process(store = fileStore)
        val alarm = create()
        assertEquals(2, fileStore.read()?.entries?.size)
        file.lose = true
        LocalAlarms(repository, engine, clock).setEnabled(alarm, false)
        assertEquals(emptyMap<String, Pair<TriggerKind, Instant>>(), os.armed)
        assertTrue(events.any { it.first == "DIRECT_BOOT_NOT_WRITTEN" })
        assertEquals("the old copy stays", 2, fileStore.read()?.entries?.size)
        file.lose = false
        engine.reconcileAll("PERIODIC")
        assertEquals(emptyList<CopyEntry>(), fileStore.read()?.entries)

        os.reboot()
        locked = true
        engine = process(store = fileStore)
        assertEquals(emptyList<String>(), engine.reconcileAll("LOCKED_BOOT").armed)
        assertEquals(emptyMap<String, Pair<TriggerKind, Instant>>(), os.armed)
    }

    /** A copy that cannot be written changes nothing else: the ledger stays the record, and the next pass writes it. */
    @Test
    fun aCopyThatCannotBeWrittenIsLoggedAndChangesNothingElse() = runTest {
        var fail = true
        val failing = object : DirectBootStore {
            override fun read(): DirectBootCopy? = store.read()
            override fun write(copy: DirectBootCopy) {
                if (fail) throw IOException("disk full")
                store.write(copy)
            }

            override fun quarantine() = store.quarantine()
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
