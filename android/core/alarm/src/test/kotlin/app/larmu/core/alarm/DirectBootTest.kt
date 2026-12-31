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
import app.larmu.core.data.Owner
import app.larmu.core.data.Reservation
import app.larmu.core.data.ReservationApi
import app.larmu.core.data.RoomAlarmRepository
import app.larmu.core.data.RoomLedgerStore
import app.larmu.core.data.TriggerKind
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.logic.ActionType
import app.larmu.core.logic.ring.GroupEffect
import app.larmu.core.logic.ring.OwnKind
import app.larmu.core.logic.ring.OwnState
import app.larmu.core.logic.ring.ReceiverConsent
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
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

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
    /** The account's part (R3-2b): none unless a test gives one. */
    private var accounts: AccountBook = AccountBook.None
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

    /**
     * An `AtomicFile` whose reads fail while [blind] (an I/O error): a write is renamed in place all the same, and the read that
     * is to confirm it fails.
     */
    private class BlindAtomicFile(base: File) : AtomicFile(base) {
        var blind = false

        override fun readFully(): ByteArray {
            if (blind) throw IOException("EIO")
            return super.readFully()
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
        rechecks: Rechecks = Rechecks.NONE,
    ): AlarmEngine {
        rings = ActiveRings()
        val copy = DirectBootLedger(store, log)
        return AlarmEngine(repository, ledger, os, clock, log, budget, rings, rechecks, directBoot = DirectBoot(UserUnlock { !locked }, copy), accounts = accounts)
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
     * A copy read but not a copy (broken) is set aside and is an empty one: nothing rings from it, and the ledger is untouched.
     * One not read this time (an I/O error) is no copy: the pass fails (its job runs again), nothing is set aside or written over
     * it, and the next call reads it again (ADR 0041).
     */
    @Test
    fun aBrokenCopyIsSetAsideAndOneNotReadIsLeftAsItIs() = runTest {
        create()
        for ((failure, setAside) in listOf(IllegalStateException("corrupt") to true, IOException("busy") to false)) {
            lockedReboot()
            var quarantined = false
            var written = 0
            engine = AlarmEngine(
                repository, ledger, os, clock, log, ReservationBudget.DEFAULT, rings,
                directBoot = DirectBoot(UserUnlock { !locked }, DirectBootLedger(object : DirectBootStore {
                    override fun read(): DirectBootCopy = throw failure
                    override fun write(copy: DirectBootCopy) {
                        written++
                    }
                    override fun quarantine() {
                        quarantined = true
                    }
                }, log)),
            )
            events.clear()
            val pass = runCatching { engine.reconcileAll("LOCKED_BOOT") }
            if (setAside) {
                assertEquals(ReconcileReport(), pass.getOrThrow().copy(recheckAt = null))
            } else {
                assertTrue("the pass fails: ${pass.exceptionOrNull()}", pass.exceptionOrNull() is IOException)
                assertEquals("nothing written over it", 0, written)
            }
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
    /**
     * A copy the store did not take (2-2b-2 second review): a pass writes it again within seconds, not the next periodic one,
     * and again further apart while it fails, at most a minute apart; once written, a reboot that stays locked rings nothing
     * of the alarm switched off.
     */
    @Test
    fun aCopyTheStoreDidNotTakeIsWrittenAgainSoon() = runTest {
        val file = LosingAtomicFile(File(folder.root, AtomicFileDirectBootStore.FILE_NAME))
        val fileStore = AtomicFileDirectBootStore { file }
        val asked = CopyOnWriteArrayList<Instant>()
        engine = process(store = fileStore, rechecks = Rechecks { asked += it })
        val alarm = create()
        assertEquals(2, fileStore.read()?.entries?.size)
        file.lose = true
        LocalAlarms(repository, engine, clock).setEnabled(alarm, false)
        assertEquals("the old copy stays", 2, fileStore.read()?.entries?.size)
        assertEquals(1, asked.size)
        assertTrue("asked ${asked.single()}", !asked.single().isAfter(clock.now.plusSeconds(5)))
        var before = Duration.ZERO
        repeat(6) {
            clock.now = asked.last()
            engine.reconcileAll("RECHECK")
            val wait = Duration.between(clock.now, asked.last())
            assertTrue("then in $wait", wait >= before && wait <= Duration.ofMinutes(1))
            before = wait
        }
        file.lose = false
        clock.now = asked.last()
        engine.reconcileAll("RECHECK")
        assertEquals(emptyList<CopyEntry>(), fileStore.read()?.entries)
        val after = asked.size
        engine.reconcileAll("PERIODIC")
        assertEquals("written: nothing more asked", after, asked.size)

        os.reboot()
        locked = true
        engine = process(store = fileStore)
        assertEquals(emptyList<String>(), engine.reconcileAll("LOCKED_BOOT").armed)
        assertEquals(emptyMap<String, Pair<TriggerKind, Instant>>(), os.armed)
    }

    /**
     * A pass that fails (the ledger failing too) while a copy the store did not take waits to be written again: it asks for the
     * next pass all the same, so the copy is written once both recover, not by whatever reconcile comes next.
     */
    @Test
    fun aPassThatFailsStillAsksForTheCopyNotTaken() = runTest {
        val file = LosingAtomicFile(File(folder.root, AtomicFileDirectBootStore.FILE_NAME))
        val fileStore = AtomicFileDirectBootStore { file }
        val asked = CopyOnWriteArrayList<Instant>()
        var failing = false
        val failingLedger = object : LedgerStore by ledger {
            override suspend fun reservations(): List<Reservation> = if (failing) throw IOException("disk") else ledger.reservations()
        }
        engine = process(ledger = failingLedger, store = fileStore, rechecks = Rechecks { asked += it })
        val alarm = create()
        file.lose = true
        LocalAlarms(repository, engine, clock).setEnabled(alarm, false)
        assertEquals(1, asked.size)
        failing = true
        repeat(2) {
            clock.now = asked.last()
            assertTrue(runCatching { engine.reconcileAll("RECHECK") }.isFailure)
            assertEquals("asked again", it + 2, asked.size)
        }
        failing = false
        file.lose = false
        clock.now = asked.last()
        engine.reconcileAll("RECHECK")
        assertEquals(emptyList<CopyEntry>(), fileStore.read()?.entries)
        val after = asked.size
        engine.reconcileAll("PERIODIC")
        assertEquals("written: nothing more asked", after, asked.size)
    }

    /**
     * A dismissal before the first unlock whose write is renamed in place and whose read back fails (2-2b-2 second review): not
     * known not to be in the store, it is not undone. The answer stands, the pass after it does not resume the ring, and the
     * copy is written again; a process after it reads the dismissal too.
     */
    @Test
    fun aDismissalTheStoreCouldNotConfirmIsNotUndone() = runTest {
        val file = BlindAtomicFile(File(folder.root, AtomicFileDirectBootStore.FILE_NAME))
        val fileStore = AtomicFileDirectBootStore { file }
        engine = process(store = fileStore)
        val alarm = create()
        val tue = id(alarm, tue0700)
        os.reboot()
        locked = true
        engine = process(store = fileStore)
        engine.reconcileAll("LOCKED_BOOT")
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        val ring = (trigger(tue, tue0700) as TriggerOutcome.Start).ring
        file.blind = true
        // As the ring controller does: the ring stops whatever the answer came to, and a pass follows.
        val outcome = runCatching { engine.act(tue, ring.cycleId, RingAction.DISMISS) }
        rings.remove(tue, ring.cycleId)
        runCatching { engine.reconcileAll("RING_ACTION") }
        assertTrue("the answer stands: $outcome", outcome.getOrNull() is ActOutcome.Applied)
        assertFalse("not resumed: ${os.armed[tue]}", os.armed[tue]?.first == TriggerKind.RESUME)
        assertTrue(events.any { it.first == "DIRECT_BOOT_NOT_CONFIRMED" })
        file.blind = false
        val written = checkNotNull(fileStore.read()).entries.single { it.occurrenceId == tue }
        assertEquals(listOf(CopyEvent.RING_STARTED, CopyEvent.LOCAL_ACTION), written.events.map { it.type })

        engine = process(store = fileStore)
        engine.reconcileAll("LOCKED")
        assertFalse(os.armed[tue]?.first == TriggerKind.RESUME)
        assertEquals(emptyList<String>(), ceReads)
    }

    /**
     * A write whose read back fails is written again at once and, still not confirmed, stands in the copy here: the next write
     * writes the whole copy, even the same one, until a read confirms it.
     */
    @Test
    fun aWriteThatCouldNotBeConfirmedStandsAndIsWrittenAgain() {
        val file = BlindAtomicFile(File(folder.root, AtomicFileDirectBootStore.FILE_NAME))
        val fileStore = AtomicFileDirectBootStore { file }
        val writes = AtomicInteger()
        val counting = object : DirectBootStore by fileStore {
            override fun write(copy: DirectBootCopy) {
                writes.incrementAndGet()
                fileStore.write(copy)
            }
        }
        val copy = DirectBootLedger(counting, log)
        val first = DirectBootCopy(alarms = listOf(CopyAlarm.of("a", AlarmSettings())))
        // Read first (none yet): a copy not read is not written.
        assertEquals(DirectBootCopy(), copy.snapshot())
        file.blind = true
        runCatching { copy.replace(first) }
        assertEquals("written again at once", 3, writes.get())
        assertEquals("not undone", first, copy.snapshot())
        file.blind = false
        copy.replace(first)
        assertEquals("the same copy, written again", 4, writes.get())
        assertEquals(first, fileStore.read())
        copy.replace(first)
        assertEquals("confirmed: nothing to write", 4, writes.get())
    }

    /**
     * An occurrence in the copy, not in the ledger yet, whose alarm is one the ledger does not hold (2-2b-2 second review): it
     * is dropped, with its reservation, and the rest of the copy is merged.
     */
    @Test
    fun aCopiedOccurrenceOfAnAlarmTheLedgerDoesNotHoldIsDroppedAndTheRestMerged() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        lockedReboot()
        engine.reconcileAll("LOCKED_BOOT")
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        val ring = (trigger(tue, tue0700) as TriggerOutcome.Start).ring
        val stranger = UUID.randomUUID().toString()
        val orphan = OccurrenceIds.occurrenceId(stranger, 1, wed0700)
        store.copy = copy().let { c ->
            c.copy(
                entries = c.entries + CopyEntry(orphan, stranger, 1, wed0700.toEpochMilli(), events = listOf(CopyEvent(CopyEvent.RECOVERY_MISSED, tue0700.toEpochMilli()))),
                reservations = c.reservations + CopyReservation(
                    orphan, stranger, TriggerKind.PLANNED, wed0700.toEpochMilli(), api = ReservationApi.ALARM_CLOCK, bootCount = os.boot,
                    registeredAtMs = clock.now.toEpochMilli(),
                ),
            )
        }
        nextProcess()
        locked = false
        val merged = runCatching { engine.reconcileAll("BOOT") }
        assertTrue("the merge and the pass after it: ${merged.exceptionOrNull()}", merged.isSuccess)
        assertNull("not merged", ledger.entry(orphan))
        assertNull(ledger.reservation(orphan))
        assertEquals(listOf(ring.cycleId), events(tue).filterIsInstance<MemberEvent.RingStarted>().map { it.cycleId })
        // That ring went with its process: resumed.
        assertEquals(TriggerKind.RESUME, os.armed[tue]?.first)
        assertEquals(2, events.last { it.first == "DIRECT_BOOT_MERGED" }.second["dropped"])
        assertFalse(copy().unmerged)
    }

    /**
     * A copy whose occurrence is no occurrence (version 0: the old check read only the alarms' settings, and once merged it
     * failed every pass): broken, set aside, so no pass fails before the unlock or after it, and the ledger recovers.
     */
    @Test
    fun aCopyWhoseOccurrenceIsNoOccurrenceIsSetAsideAndTheLedgerRecovers() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        val wed = id(alarm, wed0700)
        lockedReboot()
        engine.reconcileAll("LOCKED_BOOT")
        val broken = copy().let { c -> c.copy(entries = c.entries.map { if (it.occurrenceId == wed) it.copy(scheduleVersion = 0) else it }) }
        store.copy = broken
        nextProcess()
        val before = runCatching { engine.reconcileAll("LOCKED") }
        assertTrue("the pass before the unlock: ${before.exceptionOrNull()}", before.isSuccess)
        assertEquals(broken, store.quarantined)
        locked = false
        val unlocked = runCatching { engine.reconcileAll("BOOT") }
        assertTrue("the pass after the unlock: ${unlocked.exceptionOrNull()}", unlocked.isSuccess)
        assertEquals(setOf(tue, wed), os.armed.keys)
        nextProcess()
        assertTrue(runCatching { engine.reconcileAll("APP_START") }.isSuccess)
    }

    /**
     * A merge the ledger keeps failing (what the copy holds it does not take): the call fails once and the next merges again;
     * failing again, the copy is given up, set aside, and the ledger recovers without it. No call fails for it after that.
     */
    @Test
    fun aMergeThatKeepsFailingIsGivenUpAndTheLedgerRecovers() = runTest {
        var poison: String? = null
        val failing = object : LedgerStore by ledger {
            override suspend fun append(occurrenceId: String, event: MemberEvent) {
                if (event is MemberEvent.RingStarted && event.cycleId == poison) throw IllegalStateException("the ledger does not take it")
                ledger.append(occurrenceId, event)
            }
        }
        engine = process(ledger = failing)
        val alarm = create()
        val tue = id(alarm, tue0700)
        os.reboot()
        locked = true
        engine = process(ledger = failing)
        engine.reconcileAll("LOCKED_BOOT")
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        poison = (trigger(tue, tue0700) as TriggerOutcome.Start).ring.cycleId
        val unmerged = copy()
        locked = false
        assertTrue("the first fails", runCatching { engine.reconcileAll("BOOT") }.isFailure)
        val again = runCatching { engine.reconcileAll("APP_START") }
        assertTrue("the next recovers: ${again.exceptionOrNull()}", again.isSuccess)
        assertEquals(unmerged, store.quarantined)
        assertTrue(runCatching { engine.reconcileAll("PERIODIC") }.isSuccess)
        assertTrue(tue in os.armed.keys)
    }

    /**
     * A copy that could not be read is never written over (2-2b-2 second review): before the first unlock the pass fails (its
     * job runs again) and writes nothing; read again by the next call. After the unlock, the ledger goes on without it, and it
     * is neither merged nor written over until a call reads it; that call merges it.
     */
    @Test
    fun aCopyThatCouldNotBeReadIsNeverWrittenOver() = runTest {
        var blind = false
        val blinding = object : DirectBootStore {
            override fun read(): DirectBootCopy? = if (blind) throw IOException("EIO") else store.read()
            override fun write(copy: DirectBootCopy) = store.write(copy)
            override fun quarantine() = store.quarantine()
        }
        val alarm = create()
        val tue = id(alarm, tue0700)
        val wed = id(alarm, wed0700)
        val good = copy()
        os.reboot()
        locked = true
        engine = process(store = blinding)
        blind = true
        val failed = runCatching { engine.reconcileAll("LOCKED_BOOT") }
        assertTrue("the pass fails: ${failed.exceptionOrNull()}", failed.exceptionOrNull() is IOException)
        assertEquals("not written over", good, store.copy)
        assertEquals(emptyMap<String, Pair<TriggerKind, Instant>>(), os.armed)
        blind = false
        assertEquals(setOf(tue, wed), engine.reconcileAll("LOCKED_BOOT").armed.toSet())

        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        trigger(tue, tue0700)
        answer(tue, RingAction.DISMISS)
        val unmerged = copy()
        assertTrue(unmerged.unmerged)
        locked = false
        engine = process(store = blinding)
        blind = true
        assertTrue(runCatching { engine.reconcileAll("BOOT") }.isSuccess)
        assertEquals("not written over", unmerged, store.copy)
        assertTrue(events.any { it.first == "DIRECT_BOOT_NOT_MERGED" })
        blind = false
        engine.reconcileAll("APP_START")
        assertTrue(events(tue).any { it is MemberEvent.LocalAction })
        assertFalse(copy().unmerged)
    }

    /** [store] whose next [failReads] reads fail (an I/O error), and read again afterwards. */
    private class FailingReads(private val store: DirectBootStore) : DirectBootStore by store {
        var failReads = 0

        override fun read(): DirectBootCopy? {
            if (failReads > 0) {
                failReads--
                throw IOException("EIO")
            }
            return store.read()
        }
    }

    /**
     * A copy whose reads fail at the merge after the unlock, and not when the same pass reads it to write its copy (2-2b-2 third
     * review): it is held for the merge, not written over by what the ledger holds (without the dismissal before the unlock),
     * and the merge is asked for at once. That pass takes the dismissal into the ledger, and takes back the late ring the pass
     * without it asked.
     */
    @Test
    fun aCopyReadInThePassWhoseMergeCouldNotReadItIsMergedBeforeAnythingIsWrittenOverIt() = runTest {
        val alarm = create()
        val tue = id(alarm, tue0700)
        lockedReboot()
        engine.reconcileAll("LOCKED_BOOT")
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        trigger(tue, tue0700)
        answer(tue, RingAction.DISMISS)
        engine.reconcileAll("RING_ACTION")
        val unmerged = copy()
        assertTrue(unmerged.unmerged)

        locked = false
        val failing = FailingReads(store)
        val asked = CopyOnWriteArrayList<Instant>()
        engine = process(store = failing, rechecks = Rechecks { asked += it })
        failing.failReads = DirectBootLedger.ATTEMPTS
        engine.reconcileAll("BOOT")
        assertEquals("the merge's reads failed, the pass's read after it did not", 0, failing.failReads)
        assertTrue(events.any { it.first == "DIRECT_BOOT_NOT_MERGED" && it.second["why"] == "UNREADABLE" })
        assertEquals("not written over", unmerged, store.copy)
        // Judged without the dismissal until the merge (ADR 0041, accepted): its late ring is asked.
        assertEquals(TriggerKind.LATE, os.armed[tue]?.first)
        assertTrue("the merge asked at once: $asked", asked.any { !it.isAfter(clock.now) })

        engine.reconcileAll("RECHECK")
        assertTrue(events(tue).any { it is MemberEvent.LocalAction && it.type == ActionType.DISMISS })
        assertFalse(copy().unmerged)
        assertNull("the late ring taken back", os.armed[tue])
        // What the ledger holds now goes into the copy.
        assertEquals(1, events.count { it.first == "DIRECT_BOOT_MERGED" })
        assertEquals("DIRECT_BOOT_COPIED", events.last { it.first.startsWith("DIRECT_BOOT_") }.first)
    }

    /**
     * The same in a trigger after the unlock (2-2b-2 third review): its ring, judged by the ledger, is not refreshed over the
     * copy not merged yet, and the merge is asked for at once; the pass that merges it takes what the copy took before the
     * unlock, and writes the ring into the copy.
     */
    @Test
    fun aTriggerWhoseMergeCouldNotReadTheCopyWritesNothingOverIt() = runTest {
        val seven = create(LocalTime.of(7, 0))
        val sevenTwo = create(LocalTime.of(7, 2))
        val tue = id(seven, tue0700)
        val tue0702 = tue0700.plusSeconds(120)
        val later = id(sevenTwo, tue0702)
        lockedReboot()
        engine.reconcileAll("LOCKED_BOOT")
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        trigger(tue, tue0700)
        answer(tue, RingAction.DISMISS)
        engine.reconcileAll("RING_ACTION")
        val unmerged = copy()
        assertTrue(unmerged.unmerged)

        locked = false
        val failing = FailingReads(store)
        val asked = CopyOnWriteArrayList<Instant>()
        engine = process(store = failing, rechecks = Rechecks { asked += it })
        failing.failReads = DirectBootLedger.ATTEMPTS
        clock.now = tue0702
        os.deliver(later)
        assertTrue(trigger(later, tue0702) is TriggerOutcome.Start)
        assertEquals(0, failing.failReads)
        assertEquals("not written over", unmerged, store.copy)
        assertTrue("the merge asked at once: $asked", asked.any { !it.isAfter(clock.now) })

        engine.reconcileAll("RECHECK")
        assertTrue(events(tue).any { it is MemberEvent.LocalAction && it.type == ActionType.DISMISS })
        assertFalse(copy().unmerged)
        assertTrue(copied(later).events.any { it.type == CopyEvent.RING_STARTED })
    }

    /**
     * A copy file that is there and does not open (`FileNotFoundException` is also what a refused open throws; 2-2b-2 third
     * review): not read, not none, so nothing is judged by an empty copy nor written over it; once it opens, it is read as
     * it was. A write whose read back cannot open the file it renamed in place is not confirmed, not refused.
     */
    @Test
    fun aCopyFileThatDoesNotOpenIsNotReadAndNotNone() {
        var closed = false
        val base = File(folder.root, AtomicFileDirectBootStore.FILE_NAME)
        val file = object : AtomicFile(base) {
            override fun readFully(): ByteArray {
                if (closed) throw FileNotFoundException("$base: open failed: EACCES")
                return super.readFully()
            }
        }
        val fileStore = AtomicFileDirectBootStore { file }
        val held = DirectBootCopy(alarms = listOf(CopyAlarm.of("a", AlarmSettings())), unmerged = true)
        fileStore.write(held)
        closed = true
        assertTrue(runCatching { fileStore.read() }.exceptionOrNull() is IOException)
        val copy = DirectBootLedger(fileStore, log)
        assertTrue(runCatching { copy.unmerged() }.exceptionOrNull() is CopyUnreadable)
        assertTrue(runCatching { copy.replace(DirectBootCopy()) }.exceptionOrNull() is CopyUnreadable)
        assertTrue(runCatching { fileStore.write(DirectBootCopy()) }.exceptionOrNull() is CopyNotConfirmed)
        closed = false
        assertEquals("in place, as written", DirectBootCopy(), fileStore.read())
        base.delete()
        assertNull("no file: none", fileStore.read())
    }

    /**
     * R3-2b second review: end marks are their owner's (ADR 0045 decision 3). A copy written before the ledger's occurrence
     * became another person's (that pass's copy not taken, then a locked reboot) carries the old owner's end: the merge leaves
     * it, and the new owner's occurrence stays reserved.
     */
    @Test
    fun aCopyOfAnotherOwnersEndDoesNotEndTheNewOwnersOccurrence() = runTest {
        accounts = guarded<AccountBook>(FakeAccountBook(accountRing()))
        nextProcess()
        val carol = "44444444-4444-4444-8444-444444444444"
        val tue = id(ACCOUNT_ALARM, tue0700)
        val dismissal = MemberEvent.LocalAction("a1", ActionType.DISMISS, null, clock.instant())
        ledger.ensure(tue, ACCOUNT_ALARM, 1, tue0700, clock.instant(), Owner(carol, 3))
        ledger.append(tue, dismissal)
        ledger.append(tue, MemberEvent.OwnerChanged(PERSON, 3, clock.instant()))
        engine.reconcileAll("TEST")
        assertEquals(TriggerKind.PLANNED to tue0700, os.alarmClocks[tue])
        // The copy as a pass left it while the occurrence was Carol's and ended, and something taken while locked since.
        store.copy = copy().let { c ->
            c.copy(
                entries = c.entries.filter { it.occurrenceId != tue } + CopyEntry(
                    tue, ACCOUNT_ALARM, 1, tue0700.toEpochMilli(), finalized = true, events = listOf(CopyEvent.of(dismissal)), person = carol, membershipEpoch = 3,
                ),
                unmerged = true,
            )
        }
        nextProcess()

        engine.reconcileAll("BOOT")

        assertEquals(1, events.count { it.first == "DIRECT_BOOT_MERGED" })
        assertFalse("Carol's end is not this person's", ledger.entry(tue)!!.finalized)
        assertEquals(Owner(PERSON, 3), ledger.entry(tue)!!.owner)
        assertEquals(TriggerKind.PLANNED to tue0700, os.alarmClocks[tue])
    }

    /**
     * An account occurrence goes through the copy with its person, membership epoch and deliveries (R3-2b): rung before the
     * first unlock with the person's settings, the account not taken then (its ledger is credential-encrypted), and merged once
     * unlocked, its account alarm fitting as a local one does.
     */
    @Test
    fun anAccountOccurrenceGoesThroughTheCopyWithItsPersonAndDeliveries() = runTest {
        val book = FakeAccountBook(accountRing())
        accounts = guarded<AccountBook>(book)
        nextProcess()
        engine.reconcileAll("TEST")
        val tue = id(ACCOUNT_ALARM, tue0700)
        // What the handoff wrote of the account's deliveries: a confirmed state (a remote snooze's count) and a refused effect.
        val state = MemberEvent.ServerState("e1", 3, OwnState(OwnKind.NONE, remoteSnoozeCount = 1, revision = 0), clock.instant())
        val effect = MemberEvent.Effect(
            "e2", GroupEffect("f1", ActionType.DISMISS, tue, PERSON, 3, 0, tue0700.plusSeconds(120), "x1"), ReceiverConsent(false, 0, false, 3), clock.instant(),
        )
        ledger.append(tue, state)
        ledger.append(tue, effect)
        engine.reconcileAll("TEST")
        val copied = copied(tue)
        assertEquals(PERSON to 3L, copied.person to copied.membershipEpoch)
        assertEquals("each delivery as the ledger holds it", events(tue), copied.events.map { it.event() })
        assertEquals(CopyAlarm.of(ACCOUNT_ALARM, AlarmSettings(snoozeMinutes = 10)), copy().alarms.single { it.id == ACCOUNT_ALARM })

        lockedReboot()
        book.calls.clear()
        assertFalse("not taken before the first unlock", engine.takeAccount("ACCOUNT_SYNC"))
        engine.reconcileAll("LOCKED_BOOT")
        clock.now = tue0700.plusSeconds(1)
        os.deliver(tue)
        val ring = (trigger(tue, tue0700) as TriggerOutcome.Start).ring
        assertEquals(10, ring.snoozeMinutes)
        assertEquals(emptyList<String>(), ceReads)
        assertEquals(emptyList<String>(), book.calls)

        locked = false
        engine.reconcileAll("BOOT")
        assertEquals(0, events.last { it.first == "DIRECT_BOOT_MERGED" }.second["dropped"])
        assertEquals(listOf(state, effect), events(tue).take(2))
        assertEquals(listOf(ring.cycleId), events(tue).filterIsInstance<MemberEvent.RingStarted>().map { it.cycleId })
        assertEquals(Owner(PERSON, 3), ledger.entry(tue)!!.owner)
        assertEquals("Family", rings[tue]?.title)
    }
}
