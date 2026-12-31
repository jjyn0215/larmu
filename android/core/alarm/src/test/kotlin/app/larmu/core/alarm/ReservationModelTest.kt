@file:OptIn(ExperimentalCoroutinesApi::class, InternalCoroutinesApi::class)

package app.larmu.core.alarm

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.alarm.ring.ActiveRings
import app.larmu.core.alarm.ring.Ring
import app.larmu.core.alarm.ring.RingAction
import app.larmu.core.alarm.ring.RingController
import app.larmu.core.alarm.ring.RingPath
import app.larmu.core.alarm.ring.Ringer
import app.larmu.core.data.AlarmRepository
import app.larmu.core.data.LedgerEntry
import app.larmu.core.data.LedgerStore
import app.larmu.core.data.Owner
import app.larmu.core.data.MemberEvent
import app.larmu.core.data.Reservation
import app.larmu.core.data.ReservationApi
import app.larmu.core.data.RingMode
import app.larmu.core.data.RoomAlarmRepository
import app.larmu.core.data.RoomLedgerStore
import app.larmu.core.data.TriggerKind
import app.larmu.core.data.db.AlarmEntity
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.data.db.ScheduleVersionEntity
import app.larmu.core.logic.AlarmRules
import app.larmu.core.logic.plan.OccurrenceIds
import app.larmu.core.logic.sound.AlarmSounds
import dagger.Lazy
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Delay
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ThreadContextElement
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.time.format.DateTimeFormatter
import java.util.PriorityQueue
import java.util.Random
import java.util.UUID
import java.util.concurrent.Executor
import kotlin.coroutines.CoroutineContext

/**
 * The alarm core against a model of AlarmManager, the app's process and the person, at random moments (ADR 0038 decision
 * 10, ADR 0040 decision 7): what it promises of its reservations and rings holds whenever a pass, a request, a trigger, an
 * answer or a fault comes, and whatever runs beside what.
 *
 * The process runs as on the device, its coroutines one task at a time in the model's time ([World.Sim]): a pass reads and
 * writes the ledger while triggers reach the process; a delay is that much of the model's time, and while a call blocks
 * (AlarmManager's, a write in a transaction) broadcasts still reach the process. The receiver takes a trigger in as it comes;
 * a trigger that has to wait for the alarm core lets the receiver end its broadcast, so the next one reaches the process and
 * the two alarms of a pair may wait side by side; one handed the alarm core by the trigger before may run at once, before
 * that one goes on, as on another thread. The app's own ring controller, reconciles and rechecks run them ([RingController],
 * [Reconciles]); the model sounds the rings ([World.ModelRinger]).
 *
 * AlarmManager ([World.ModelOs]) puts an alarm asked closer than 5 seconds that far after it took the request (AOSP
 * `min_futurity`, from the moment it took it, which comes after the call began), gives an inexact alarm asked ahead its
 * window (three quarters of the time ahead, at most an hour), lets an alarm come a moment after that, now and then seconds,
 * now and then longer than [AlarmEngine.SLACK], refuses any request beyond its limit (a replacement too, before it removes
 * anything), lets an alarm go when it comes and the PendingIntent later or never, tells the next alarm clock of any app, and
 * drops the alarms at a force-stop (the PendingIntents too from Android 15) and a reboot, not at an update. A request takes
 * time, now and then seconds, and so do reading and writing the ledger: a pass asks AlarmManager only once it wrote the
 * occurrence, now and then seconds after it judged it, and a process's first read opens the database, now and then slowly.
 * For a while before some windows end, as the app starts again after a trigger went with its process near the end, or after
 * its process ended near a ring's deadline, the device is busy: every write takes seconds, and alarms come seconds late.
 *
 * The process starts for a broadcast, an app open, the recovery broadcast after a reboot or an update (its reconcile a
 * WorkManager work, run again in the next process should this one end first) and the periodic reconcile (every 15 minutes,
 * now and then late). Its broadcasts come one at a time, now and then held back seconds behind other apps'; it ends at any
 * time: idle, while a pass asks (before or after AlarmManager took the request), as it takes a trigger, as a ring it recorded
 * starts. Someone opens the app now and then, within seconds or a few minutes of a process ending, and now and then a few
 * seconds before a late ring window ends. Some runs close the app from before a moment until seconds before its window ends
 * (the reviewer's case of the fourth review), end the process seconds before a ring's deadline, or end it a moment before an
 * alarm asked near the end of what it rings comes, the app started again before that alarm comes and its first pass opening
 * the database past that end (the first case of the second review of step 2-1). A ring is snoozed, dismissed or left to run
 * out.
 *
 * Some reboots stay locked a while (Direct Boot, ADR 0041): until the person unlocks, the app cannot be opened, nothing
 * force-stops it, updates it or takes its permission back, and WorkManager does not run; `LOCKED_BOOT_COMPLETED`'s reconcile
 * is a JobScheduler job (run again in the next process should this one end first), the triggers come and rings are answered
 * as before, and the alarm core reads the Direct Boot copy ([World.ModelDirectBootStore], written whole or not at all, kept
 * across processes and the reboot). Once unlocked, the first call merges what the copy took into the ledger, and
 * `BOOT_COMPLETED` follows. Reading the ledger or the alarms before the unlock is a problem. The copy's store fails now and
 * then, on its own or for a while ([World.CopyFault], before and after the unlock): a write not replaced (a rename
 * `AtomicFile` only logged: the read back gets the old copy), a write whose read back fails (it is in place), a read that
 * fails (an I/O error); now and then, once unlocked, the reads of a copy not merged yet fail for a while, the process that
 * held it in memory ended as the device unlocked, so the merge cannot read it and a read soon after can (the same call, or
 * the next). A reboot now and then finds the copy a pass wrote broken: an event or a version it cannot read, an
 * occurrence that is no occurrence or not of its own ID (set aside, an empty copy), or an occurrence of an alarm the ledger
 * does not hold, not merged yet (it passes the copy's own checks, and the merge drops it).
 *
 * What is checked, for every run:
 * - No double ring: a due moment (an occurrence's, a snooze's end) starts one ring at most, inside its late ring window (but
 *   before the unlock after a reboot that found the copy behind the ledger: what rang after it may ring again); a ring
 *   resumed is one cut short; nothing sounds a ring of an occurrence that sounds in the process already, nor a ring once
 *   its end came.
 * - A trigger that reached the process in time rings: one received within the window of a due moment not rung, or before the
 *   deadline of a ring cut short, rings it, unless that ring was over by the time it was handled (it waited past the end).
 * - No live alarm clock pushed back: the alarm core never replaces or cancels an alarm clock AlarmManager still holds, about
 *   to come within [AlarmEngine.NEAR], whose trigger would ring a ring that is due, for one that comes later or not at all
 *   (one it asked for and could not record before the process ended aside: nothing tells of it), until the pass may take it
 *   for come: [AlarmEngine.SLACK] past the latest it comes (AlarmManager held it longer), or that near the end of the ring
 *   it is for (from the last moment a wait may last, ADR 0038 decision 10). Then the one asked comes before that end, and a
 *   late or resumed ring is asked over it only while it could still ring in time once AlarmManager takes the request, until
 *   [AlarmEngine.FUTURITY] and [AlarmEngine.SLACK] before the end (the deadline guard, read as AlarmManager is asked).
 * - No ring missed (alarm clocks): every due moment rings inside its window, and a ring cut short rings again before its
 *   deadline, unless no pass after the last fault before that end took the occurrence up while a late or resumed ring asked
 *   then could still ring in time ([AlarmEngine.FUTURITY] and [AlarmEngine.SLACK] before the end: the deadline guard, read
 *   as it asks, once it wrote the ledger), or AlarmManager and the process took longer than [AlarmEngine.SLACK] with an alarm
 *   clock that was to ring it, or the last such pass left it for a recheck in time ([AlarmEngine.RECHECK_LAG] before the
 *   guard) whose pass took longer than that, or the broadcast queue held ours back over that end, or its trigger came in time
 *   and was handled once the ring was over, or went with its process before it was handled, the process ending at or after
 *   that end (it waited behind a pass: ADR 0040, accepted).
 * - Within the budget: AlarmManager refuses nothing while it has room for the budget.
 * - The Direct Boot copy at a reboot holds every occurrence the model waits to ring, as of the last pass, when that pass ran
 *   to its end unlocked and wrote it; before the unlock, a ring the copy did not hold may be missed (nothing else is known
 *   then), the other promises hold as unlocked.
 * - The copy's store failing (ADR 0041): a write it did not confirm never fails the alarm core, nor is it undone (no ring an
 *   answer ended resumes); a write it did not take is written again within [RETRY_BOUND] of the failing's end while the
 *   process lives; a copy no read got is never written over by that process; a call fails only for a copy not read, before
 *   the unlock (a trigger then rings fail-open, the job runs again); an occurrence of an alarm the ledger does not hold never
 *   gets into it. What only a write the store did not take held, read by a process before the unlock (the one that wrote it
 *   ended, a reboot), or held by a copy not read once unlocked, is lost (accepted): its occurrence is not checked after.
 *   Once unlocked, a copy not merged yet is written over by nothing until a merge took it: every write keeps each of its
 *   occurrences and their events (the merge's own end, the copy as it is marked merged, does), until the merge is logged or
 *   the copy is set aside (2-2b-2 third review).
 *
 * Run more seeds with `LARMU_MODEL_SEEDS=<count>`, one with `LARMU_MODEL_SEED=<seed>` (its trace is printed when it fails);
 * with `LARMU_MODEL_ALL` set every seed runs and the failure tells how many failed (a mutation's reach).
 */
@RunWith(RobolectricTestRunner::class)
class ReservationModelTest {
    @Test
    fun alarmClocks() = check(World.Config.EXACT)

    @Test
    fun pairsWhereTheExactPermissionCanBeTakenBack() = check(World.Config.PAIRS)

    @Test
    fun aBudgetSmallerThanThePlan() = check(World.Config.SMALL)

    @Test
    fun inexactAlarmsOnly() = check(World.Config.LIMITED)

    @Test
    fun anAlarmManagerThatRefusesBeforeTheBudget() = check(World.Config.CAP)

    private fun check(config: World.Config) {
        val only = System.getenv("LARMU_MODEL_SEED")?.toLongOrNull()
        val count = System.getenv("LARMU_MODEL_SEEDS")?.toLongOrNull() ?: config.seeds
        val seeds = if (only != null) listOf(only) else (1..count).map { config.ordinal * 1_000_000L + it }
        var rings = 0
        val paths = sortedMapOf<String, Int>()
        val all = System.getenv("LARMU_MODEL_ALL") != null
        val failed = mutableListOf<String>()
        for (seed in seeds) {
            val world = World(seed, config)
            try {
                world.run()
            } finally {
                world.close()
            }
            if (world.problems.isNotEmpty()) {
                val what = "${config.name} seed $seed (LARMU_MODEL_SEED=$seed):\n" + world.problems.joinToString("\n")
                if (!all) fail(what + "\n--- trace (last lines)\n" + world.trace())
                failed += what
            }
            rings += world.ringsStarted
            world.paths.forEach { (path, n) -> paths.merge(path, n, Int::plus) }
            if (System.getenv("LARMU_MODEL_TRACE") != null) println("${config.name} seed $seed: ${world.summary()}\n${world.trace()}")
        }
        if (failed.isNotEmpty()) fail("${failed.size} of ${seeds.size} runs failed:\n" + failed.joinToString("\n"))
        // What the runs went through (in the test report): the paths the checks held on.
        println("${config.name}: ${seeds.size} runs, $rings rings; " + paths.entries.joinToString { "${it.key} ${it.value}" })
        assertTrue("the runs rang something", rings > 0)
    }
}

/** One run of the model ([ReservationModelTest]): Monday 06:30 in Seoul to 08:40, every event at a moment of its seed. */
private class World(val seed: Long, private val config: Config) {
    enum class Config(
        val seeds: Long,
        val exact: Boolean,
        val revocable: Boolean,
        val budget: ReservationBudget,
        val cap: Int,
        val missesChecked: Boolean,
        val refusalsChecked: Boolean,
    ) {
        /** API 33+: the alarm clock alone. */
        EXACT(100, exact = true, revocable = false, budget = ReservationBudget.DEFAULT, cap = 500, missesChecked = true, refusalsChecked = true),

        /** API 31–32: the pair, and the permission may be taken back (from then on nothing is promised of misses). */
        PAIRS(60, exact = true, revocable = true, budget = ReservationBudget.DEFAULT, cap = 500, missesChecked = true, refusalsChecked = true),

        /** Fewer alarms than the occurrences planned: deferred ones asked by later passes. */
        SMALL(60, exact = true, revocable = false, budget = ReservationBudget(total = 6, planned = 4), cap = 10, missesChecked = true, refusalsChecked = true),

        /** No exact permission: inexact alarms, Doze holding them back (late rings are not promised). */
        LIMITED(30, exact = false, revocable = false, budget = ReservationBudget.DEFAULT, cap = 500, missesChecked = false, refusalsChecked = true),

        /** AlarmManager full before the budget is (alarms of others the budget does not count): refusals, nothing promised of misses. */
        CAP(30, exact = true, revocable = false, budget = ReservationBudget.DEFAULT, cap = 5, missesChecked = false, refusalsChecked = false),
    }

    private val random = Random(seed)
    private val clock = MutableClock(BASE)
    /** Milliseconds since [BASE]; the wall clock follows it (no clock change in this model). */
    private var elapsed = 0L
    // Every query and transaction runs in the calling thread: the model runs one task at a time, in its own time.
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LarmuDatabase::class.java)
        .setQueryExecutor(Executor { it.run() })
        .setTransactionExecutor(Executor { it.run() })
        .allowMainThreadQueries()
        .build()
    private val repository = RoomAlarmRepository(Lazy { db })
    private val records = RoomLedgerStore(Lazy { db })
    private val ledger = SlowLedger(records)

    /** Before the first unlock of a boot ([locked]) credential-encrypted storage cannot be read: the alarm core's reads of the alarms then are a problem. */
    private val alarms: AlarmRepository = Proxy.newProxyInstance(AlarmRepository::class.java.classLoader, arrayOf(AlarmRepository::class.java)) { _, method, args ->
        if (locked) problem("the alarms read before the first unlock: ${method.name}")
        try {
            method.invoke(repository, *(args ?: emptyArray()))
        } catch (error: InvocationTargetException) {
            throw error.targetException
        }
    } as AlarmRepository

    /** The Direct Boot copy's file (ADR 0041): device-protected storage, kept across processes and reboots. */
    private val deStore = ModelDirectBootStore()
    /** Between a reboot and the first unlock after it: the alarm core reads the copy ([Process.de]), nothing opens the app. */
    private var locked = false
    /** The copy's store failing this run (ADR 0041), drawn of its own seed so the rest of a run is as without them. */
    private val copyRandom = Random(seed * 31 + 17)
    /** How often a write or a read of the copy fails on its own (each kind). */
    private val copyFaultOdds = if (copyRandom.nextBoolean()) copyRandom.nextDouble() * COPY_FAULT_ODDS else 0.0
    /** When every write or read of a kind fails ([CopyFault]). */
    private val copyFaultSpans = mutableListOf<Pair<LongRange, CopyFault>>()
    /** How many passes wrote the copy whole after the unlock (`DIRECT_BOOT_COPIED`). */
    private var copiedCount = 0
    /** Whether a call merged the copy unlocked since the last reboot (`DIRECT_BOOT_MERGED`): what it took is in the ledger. */
    private var mergedSinceBoot = false
    /** The occurrences of the copy no merge may put in the ledger: their alarm is not there ([breakCopy]). */
    private val orphans = mutableSetOf<String>()
    /** The occurrences whose trigger the alarm core failed, the copy not read before the first unlock: they ring fail-open. */
    private val failOpenOk = mutableSetOf<String>()
    /** When the device last rebooted. */
    private var bootAt = Long.MIN_VALUE
    /** Whether this run's reboot, if any, stays locked a while (drawn in [setUp]: a seed's first draws are much alike for seeds next to each other). */
    private var lockedBoot = false
    /** The reservations as the pass running found them. */
    private var recordsAtPass: Map<String, Reservation> = emptyMap()
    /** Whether the pass running is the first of its process with the sentinel gone: it asks everything anew. */
    private var anewAtPass = false
    /** The reservations each pass wrote ([SlowLedger.putReservation]), by pass: what it asked and did not write is told by none. */
    private val recorded = mutableSetOf<Pair<String, Int>>()
    private val os = ModelOs()
    val problems = mutableListOf<String>()
    private val lines = ArrayDeque<String>()
    var ringsStarted = 0

    // The faults of this run, drawn once.
    private val dieHandling = random.nextDouble() * 0.25
    private val dieAfterCommit = random.nextDouble() * 0.1
    private val dieAsking = random.nextDouble() * 0.04
    private val killEvery = minutes(2 + random.nextInt(9))
    private val openEvery = minutes(3 + random.nextInt(13))
    private val android15 = random.nextBoolean()
    private val heldOdds = random.nextDouble() * 0.06
    /** How often a trigger handed the alarm core by the trigger running runs at once, before that one goes on ([handOff]). */
    private val handOffOdds = random.nextDouble() * 0.9

    /** How often a path the checks lean on was gone through: the engine's decisions and the model's faults. */
    val paths = sortedMapOf<String, Int>()

    private fun went(path: String) {
        paths.merge(path, 1, Int::plus)
    }

    private val log = object : EngineLog {
        override fun event(name: String, vararg fields: Pair<String, Any?>) {
            // A coroutine of a process that ended goes no further (one that handed the alarm core on, run on its stack, ended it).
            alive()
            val field = fields.toMap()
            if (name in COUNTED) went(listOfNotNull(name, field["why"]).joinToString(" "))
            when (name) {
                "RECONCILED" -> note("  $name " + fields.filter { it.first in RECONCILED_FIELDS }.joinToString(" ") { "${it.first}=${it.second}" })
                "DELIVERED" -> Unit
                else -> note("  $name " + fields.filter { it.second != null }.joinToString(" ") { "${it.first}=${it.second}" })
            }
            when (name) {
                "RECONCILED" -> passDone(field["recheckAt"] as String?, field["cause"] as String?)
                "DIRECT_BOOT_COPIED" -> {
                    lastDone?.copied = true
                    if (!locked) copiedCount++
                }
                "DIRECT_BOOT_MERGED" -> {
                    if (!locked) mergedSinceBoot = true
                    went("model: merged after the unlock")
                    if ((field["dropped"] as Int? ?: 0) > 0) went("model: what does not fit the ledger dropped at the merge")
                }
                "DIRECT_BOOT_NOT_MERGED" -> if (field["why"] == "UNREADABLE") unreadAfterTheUnlock()
                "DIRECT_BOOT_NOT_CONFIRMED" -> went("model: a write of the copy not confirmed, kept")
                "DIRECT_BOOT_RETRY" -> went(if (field["why"] == "UNMERGED") "model: the copy held for the merge, the merge asked at once" else "model: the copy written again soon")
                "DIRECT_BOOT_QUARANTINED" -> went("model: a broken copy set aside")
                "RING_ACTION" -> if (field["applied"] == true) (field["snoozeUntil"] as String?)?.let { snoozed(field["occurrenceId"] as String, Instant.parse(it)) }
                "RING_STARTED" -> receipt?.outcome = "START"
                "TRIGGER_ALREADY_RINGING" -> receipt?.outcome = "ALREADY"
                "TRIGGER_NO_RING" -> {
                    receipt?.outcome = "NO_RING ${field["why"]}"
                    if (field["why"] == RING_OVER) ringOver()
                }
                RING_OVER -> {
                    receipt?.outcome = "NO_RING $RING_OVER"
                    ringOver()
                }
                in FAILURES -> if (locked && field["error"] == UNREAD) {
                    // Before the first unlock nothing is judged without the copy: a trigger rings fail-open, a pass runs again.
                    went("model: the alarm core failed, the copy not read")
                    faults += elapsed
                    if (name == "TRIGGER_FAILED") failOpenOk += field["occurrenceId"] as String
                } else {
                    problem("the alarm core failed: $name ${field["error"]}")
                }
            }
        }
    }

    // ---- The model's time: tasks, the process's threads as one ([Sim]).

    /**
     * What happens at [at]: a coroutine resumed or a delay come ([what] null), or an event of the model. Of [process]: nothing
     * of it runs once that process ended. [whileDown]: it runs while the device reboots.
     */
    private inner class Task(val at: Long, val process: Process?, val what: String?, val whileDown: Boolean, val run: () -> Unit) {
        val seq = seqs++
        var cancelled = false
    }

    private var seqs = 0L
    private val order: Comparator<Task> = compareBy({ it.at }, { it.seq })
    private val tasks = PriorityQueue(order)
    /** The broadcasts' deliveries to the receiver: also while a call of the process blocks ([hold]). */
    private val deliveries = PriorityQueue(order)

    /**
     * The process's threads, as one: every coroutine of the model runs here, one task at a time, and a delay is that much of the
     * model's time. A trigger handed the alarm core by the trigger running may run at once, inside that one's call, before it
     * goes on ([handOff]): on another thread it would.
     */
    private inner class Sim : CoroutineDispatcher(), Delay {
        override fun isDispatchNeeded(context: CoroutineContext): Boolean = !handOff(context)

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            tasks += Task(elapsed, context[ProcessKey]?.process, null, whileDown = false) { block.run() }
        }

        override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) {
            val task = Task(elapsed + timeMillis.coerceAtLeast(0), continuation.context[ProcessKey]?.process, null, whileDown = false) {
                with(continuation) { this@Sim.resumeUndispatched(Unit) }
            }
            tasks += task
            continuation.invokeOnCancellation { task.cancelled = true }
        }

        override fun invokeOnTimeout(timeMillis: Long, block: Runnable, context: CoroutineContext): DisposableHandle {
            val task = Task(elapsed + timeMillis.coerceAtLeast(0), context[ProcessKey]?.process, null, whileDown = false) { block.run() }
            tasks += task
            return DisposableHandle { task.cancelled = true }
        }
    }

    private val sim = Sim()

    /** The process whose coroutine runs now ([ProcessTag]); null: the model itself. */
    private var current: Process? = null
    /** The trigger whose coroutine runs now ([Receipt]). */
    private var receipt: Receipt? = null
    /** How many trigger coroutines are under way in the call stack now. */
    private var triggersRunning = 0
    /** How many calls that block are under way ([hold]). */
    private var holding = 0

    /** Which process a coroutine is of ([current] while it runs): what it would do once that process ended is not done. */
    private inner class ProcessTag(val process: Process) : ThreadContextElement<Process?> {
        override val key: CoroutineContext.Key<*> get() = ProcessKey

        override fun updateThreadContext(context: CoroutineContext): Process? = current.also { current = process }

        override fun restoreThreadContext(context: CoroutineContext, oldState: Process?) {
            current = oldState
        }
    }

    private object ProcessKey : CoroutineContext.Key<ProcessTag>

    /**
     * A trigger the receiver took ([deliver]): [receivedAt], the ring it found cut short then ([cut]; null: none, or it rings
     * in that process), what its handling came to by the log ([outcome]: `START`, `ALREADY`, `NO_RING <why>`), and when it
     * went with its process before it was handled ([lost]). The context of the coroutine that handles it: while that runs,
     * [receipt] is it and [triggersRunning] counts it.
     */
    private inner class Receipt(val id: String, val receivedAt: Long, val process: Process, val cut: Cut?) : ThreadContextElement<Receipt?> {
        var outcome: String? = null
        var done = false
        var lost: Long? = null

        override val key: CoroutineContext.Key<*> get() = ReceiptKey

        override fun updateThreadContext(context: CoroutineContext): Receipt? {
            triggersRunning++
            return receipt.also { receipt = this }
        }

        override fun restoreThreadContext(context: CoroutineContext, oldState: Receipt?) {
            triggersRunning--
            receipt = oldState
        }
    }

    private object ReceiptKey : CoroutineContext.Key<Receipt>

    private val receipts = mutableListOf<Receipt>()

    /**
     * Whether a trigger handed the alarm core by the trigger running ([context]: the one resumed) runs at once, inside the
     * running one's call, before it goes on: on another thread it would, so what the running one does once it lets the alarm
     * core go (the ring controller starting its ring) may come after the next one is handled (the third case of the second
     * review of step 2-1). Not inside a transaction or a call that blocks.
     */
    private fun handOff(context: CoroutineContext): Boolean {
        val next = context[ReceiptKey] ?: return false
        if (triggersRunning != 1 || holding > 0 || ledger.inTransaction || next.process.deSlow.inTransaction || next.process.dead) return false
        if (random.nextDouble() >= handOffOdds) return false
        went("model: a trigger taken up at once by the next")
        return true
    }

    private fun at(at: Long, what: String, process: Process? = null, whileDown: Boolean = false, run: () -> Unit) {
        tasks += Task(at, process, what, whileDown, run)
    }

    // ---- The occurrences, as the model expects them to ring.

    /** A due moment; [knownAt]: since when the alarm core knows of it (a snooze's end: the answer), [Long.MIN_VALUE] from the start. */
    private class Due(val at: Instant, val knownAt: Long = Long.MIN_VALUE) {
        var rang = false
        /** Rung by a ring the alarm core does not know of (fail-open, the copy not read): the alarm core may ring it once more. */
        var failOpen = false
    }

    private class Cut(val at: Long, val deadline: Instant)

    private class Occ(val id: String, val dues: MutableList<Due>) {
        /** A ring of it cut short (its process ended while it rang, or before it rang): to be rung again. */
        var cut: Cut? = null

        /** When triggers of it were received that were handled once the ring they were for was over (`RING_OVER`). */
        val overReceipts = mutableListOf<Long>()

        /** What the alarm core held of it is lost ([markStale], ADR 0041, accepted): not checked from then on. */
        var stale = false
    }

    private val occurrences = linkedMapOf<String, Occ>()
    private val faults = mutableListOf<Long>()

    /** When the app was closed (force-stopped and not opened): nothing of it could run. */
    private val closedSpans = mutableListOf<LongRange>()
    /** Until then nothing opens the app ([closedSpans]). */
    private var closedUntil = -1L
    /** Occurrences whose next trigger handled likely goes with a process that ends before recording it (the episodes). */
    private val dying = mutableSetOf<String>()
    /** The next process ending is opened again within this many milliseconds (the episodes); null: as any other. */
    private var quickNext: Long? = null
    /** How long the next process takes to open the database ([passBeforeTrigger]); null: as any other. */
    private var opening: Long? = null

    /** When the broadcast queue held ours back: what it held could not ring sooner. */
    private val held = mutableListOf<LongRange>()

    /**
     * When the device is busy (a backup, an update): every write to the ledger takes seconds, so a pass asks that much after it
     * judged, and AlarmManager lets alarms come seconds late.
     */
    private val busy = mutableListOf<LongRange>()

    /** A pass: when it began and ended, when it took each occurrence up ([at]), and the recheck it asked for. */
    private class PassRun(val start: Long) {
        var end = Long.MAX_VALUE
        /** When it read its clock, which it judges by: once it took the alarm core and read the sentinel. */
        var now = start
        var recheckAt: Long? = null
        /** When it first asked an alarm clock of an occurrence. */
        val asked = mutableMapOf<String, Long>()
        /** When it began to write an occurrence to the ledger, which it does before it asks for it: when it judged it. */
        val writing = mutableMapOf<String, Long>()
        /** When it last looked at whether AlarmManager holds an alarm of an occurrence. */
        val looked = mutableMapOf<String, Long>()
        /** The same, once it began to write the occurrence: as it asks. */
        val lookedWriting = mutableMapOf<String, Long>()
        /** Whether it ran to its end (logged it), not cut short by its process ending. */
        var done = false
        /** Before the first unlock: it read the Direct Boot copy, which held [copyIds] as it began. */
        var locked = false
        var copyIds: Set<String> = emptySet()
        /** Whether it wrote the Direct Boot copy once done (`DIRECT_BOOT_COPIED`). */
        var copied = false

        /** Whether it could ring [o]: once unlocked any, before that only one the copy held. */
        fun knows(o: String) = !locked || o in copyIds

        /**
         * When it judged [o] by the deadline guard: as it asked its alarm clock; once it wrote it, as it last looked at its
         * alarms (the guard reads the clock as it finds a PendingIntent there, right before asking, once the ledger is written;
         * nothing goes by between that and asking in this model), or at its end should it not have come to that; not written,
         * as it last looked at its alarms when it ran to its end (it chose not to ask), at its end when its process ended
         * first (it may not have come to ask yet).
         */
        fun at(o: String): Long = asked[o] ?: when {
            o in writing -> lookedWriting[o] ?: end
            done -> looked[o] ?: end
            else -> end
        }
    }

    private val runs = mutableListOf<PassRun>()
    /** The pass running; null: none. */
    private var running: PassRun? = null
    /** The last pass that ran to its end. */
    private var lastDone: PassRun? = null
    private var revokedAt: Long? = null

    // ---- The process.

    private inner class Process(val id: Int) {
        var dead = false
        /** Whether it opened the database yet: its first read or write does ([SlowLedger]). */
        var opened = false
        var passes = 0
        /** The recovery reconciles WorkManager started here and not done: run in the next process should this one end. */
        val works = mutableListOf<String>()
        val scope = CoroutineScope(sim + SupervisorJob() + ProcessTag(this) + CoroutineExceptionHandler { _, error -> failed(this@Process, error) })
        val rings = ActiveRings()
        val ringer = ModelRinger(this)
        /** The Direct Boot copy as this process reads it (from [deStore]), and as the alarm core's ledger before the first unlock. */
        val de = DirectBootLedger(deStore, log)
        val deSlow = SlowLedger(de, copy = true)
        private var core: AlarmEngine? = null
        val engine: AlarmEngine get() = checkNotNull(core)
        val reconciles = Reconciles(Lazy { engine }, scope, log, clock)
        val controller = RingController(Lazy { engine }, rings, ringer, reconciles, clock, log, scope)

        init {
            core = AlarmEngine(
                alarms, ledger, os, clock, log, config.budget, rings, reconciles,
                directBoot = DirectBoot(UserUnlock { !locked }, de, deSlow),
            )
        }
    }

    private var process: Process? = null
    private var processes = 0
    /** Force-stopped: nothing is delivered and nothing runs until the person opens the app. */
    private var stopped = false
    /** Rebooting until then: nothing runs. */
    private var downUntil = -1L

    private fun live(): Process = process ?: Process(++processes).also {
        process = it
        note("process ${it.id} starts")
    }

    private fun failed(p: Process, error: Throwable) {
        if (error is ModelProcessEnded) return
        problem("process ${p.id}: $error\n" + error.stackTraceToString().lines().take(12).joinToString("\n"))
    }

    /** What a coroutine of a process that ended would do next is not done: it ends there. */
    private fun alive() {
        val p = current ?: return
        if (p.dead) throw ModelProcessEnded("process ${p.id} ended")
    }

    /**
     * The ringing service and notifications of a process: what sounds, and the checks of a ring as it starts sounding. Now and
     * then the process ends as a ring it recorded starts ([dieAfterCommit]).
     */
    private inner class ModelRinger(private val p: Process) : Ringer {
        private val sounding = mutableMapOf<String, Ring>()

        override fun start(ring: Ring): RingPath {
            alive()
            val o = ring.occurrenceId
            if (ring.failOpen && o !in failOpenOk) problem("${short(o)} rang fail-open: the alarm core failed on its trigger")
            if (!wall(elapsed).isBefore(ring.until)) problem("${short(o)} sounded ${time(elapsed)}, its ring over at ${wall(ring.until)}")
            sounding[o]?.let {
                // A ring the alarm core does not know of (fail-open) may sound as it rings the same moment, once it read the copy.
                if (it.failOpen) went("model: rang over a fail-open ring") else problem("${short(o)} sounded again while it sounds in this process (cycle ${it.cycleId.take(8)}, then ${ring.cycleId.take(8)})")
            }
            val occ = occurrences[o]
            if (occ != null && random.nextDouble() < dieAfterCommit) {
                // The ring is recorded and never rang.
                if (!ring.resumed) admit(occ, ring)
                occ.cut = Cut(elapsed, ring.until)
                went("model: ring cut before it rang")
                kill("as a ring it recorded starts")
                throw ModelProcessEnded("as a ring it recorded starts")
            }
            sounding[o] = ring
            started(p, ring)
            return RingPath.FOREGROUND_SERVICE
        }

        override fun stop(ring: Ring) {
            alive()
            if (sounding[ring.occurrenceId]?.cycleId == ring.cycleId) sounding.remove(ring.occurrenceId)
        }
    }

    // ---- AlarmManager and JobScheduler.

    private class Broadcast(val id: String, val alarmId: String, val alarm: OsAlarm, val at: Instant, val sent: ModelOs.Pending)

    private val broadcasts = ArrayDeque<Broadcast>()
    /** A delivery is on its way to the receiver. */
    private var delivering = false
    /** The broadcast the receiver holds: the next one waits until it ends it. */
    private var receiving: Broadcast? = null

    private inner class ModelOs : OsAlarms {
        /**
         * [due]: when AlarmManager lets it go by its own reckoning (its moment, [MIN_FUTURITY] after it took the request, an
         * inexact alarm's window); [fireAt]: when it comes, a moment later, now and then seconds, now and then longer than
         * [SLACK]. [askedFrom]: when the call that asked it began; it was taken as it returned.
         */
        inner class Pending(
            val id: String,
            val alarmId: String,
            val alarm: OsAlarm,
            val kind: TriggerKind,
            val at: Instant,
            val due: Long,
            val askedFrom: Long,
        ) {
            val took = elapsed
            val fireAt = due + lateness(due)
            val askedIn = passNo
            /** Asked by a process that ended before it recorded the request: nothing tells of it. */
            var orphan = false
            /** When it was replaced, cancelled or dropped before it came; null: it came, or is still to come. */
            var displacedAt: Long? = null
            /** When its broadcast was over: received, gone with a process that ended taking it, or dropped. */
            var over: Long? = null

            /**
             * What AlarmManager and the process took of the [SLACK] a late or resumed ring is asked within before
             * the end (the deadline guard): the call, then from its moment until its broadcast was over (or it came).
             */
            fun spent(): Long = (took - askedFrom) + ((over ?: fireAt) - due)
        }

        val pending = linkedMapOf<Pair<String, OsAlarm>, Pending>()
        /** Every alarm AlarmManager took in the run. */
        val all = mutableListOf<Pending>()
        /** The PendingIntents there are, each with the moment its extras tell. */
        val intents = linkedMapOf<Pair<String, OsAlarm>, Instant>()
        var exact = config.exact
        var boot = 1
        var refusals = 0
        var sentinel = false
        var otherAlarmClock: Instant? = null
        /** Doze holds allow-while-idle alarms back until then (LIMITED): by the app's history, not by when one was asked. */
        var heldUntil = -1L

        /** The pass reads its clock right before it asks this: when it judges by. */
        override fun exactAllowed(): Boolean {
            running?.now = elapsed
            return exact
        }

        override fun exactRevocable() = config.revocable

        /** The first thing a pass asks once it took the alarm core: it begins. */
        override fun bootCount(): Int {
            val p = checkNotNull(current) { "a pass outside a process" }
            val run = PassRun(elapsed)
            if (locked) {
                run.locked = true
                run.copyIds = p.de.snapshot().entries.mapTo(HashSet()) { it.occurrenceId }
                went("model: a pass before the first unlock")
            }
            runs += run
            running = run
            passNo++
            anewAtPass = p.passes++ == 0 && !sentinel
            return boot
        }

        override fun arm(alarm: OsAlarm, occurrenceId: String, alarmId: String, kind: TriggerKind, at: Instant): Asked {
            val from = elapsed
            if (alarm == OsAlarm.ALARM_CLOCK) running?.asked?.putIfAbsent(occurrenceId, from)
            if (random.nextDouble() < dieAsking / 2) ends("before AlarmManager took ${alarm.name} ${short(occurrenceId)}")
            hold(if (random.nextDouble() < 0.08) 1_000L + random.nextInt(2_500) else 1L + random.nextInt(60))
            if (alarm == OsAlarm.ALARM_CLOCK && !exact) return Asked.NOT_ALLOWED
            val key = occurrenceId to alarm
            if (pending.size >= config.cap) {
                refusals++
                note("  (AlarmManager refuses ${alarm.name} $occurrenceId)")
                return Asked.REFUSED
            }
            val next = Pending(occurrenceId, alarmId, alarm, kind, at, due(alarm, at), from)
            all += next
            pending.put(key, next)?.let { displaced(it, next) }
            if (receipts.any { it.id == occurrenceId && !it.done && !it.process.dead }) went("model: asked while a trigger of it is in hand")
            note("  (AlarmManager takes ${alarm.name} ${short(occurrenceId)} $kind ${wall(at)}: comes ${time(next.fireAt)})")
            // A PendingIntent made for the request tells of it; one held is updated once the request is taken.
            intents.putIfAbsent(key, at)
            if (random.nextDouble() < dieAsking / 2) ends("after AlarmManager took ${alarm.name} ${short(occurrenceId)}")
            intents[key] = at
            passBeforeTrigger(next)
            return Asked.SET
        }

        /** The process ends while it asks: what this pass asked and did not record is recorded nowhere ([kill]). */
        private fun ends(why: String): Nothing {
            kill("in a pass: $why")
            throw ModelProcessEnded(why)
        }

        /**
         * How late AlarmManager lets an alarm due at [due] come, its own timing: mostly a moment, now and then seconds, now and
         * then longer than [SLACK] (the alarm core then takes it for come and asks it again, a few seconds later); seconds
         * while the device is busy ([busy]: what holds the ledger back holds the system back too).
         */
        private fun lateness(due: Long): Long {
            val roll = random.nextDouble()
            return when {
                busy.any { due in it } -> 2_000L + random.nextInt(2_900)
                roll < 0.7 -> random.nextInt(100).toLong()
                roll < 0.94 -> 100L + random.nextInt(1_400)
                roll < 0.98 -> 1_500L + random.nextInt(3_000)
                else -> SLACK + random.nextInt(10_000)
            }
        }

        private fun due(alarm: OsAlarm, at: Instant): Long {
            val nominal = elapsedOf(at)
            val earliest = maxOf(nominal, elapsed + MIN_FUTURITY)
            if (alarm == OsAlarm.ALARM_CLOCK) return earliest
            val ahead = nominal - elapsed
            val window = if (ahead < 10_000) 0L else minOf(ahead * 3 / 4, HOUR)
            return maxOf(earliest + (if (window > 0) (random.nextDouble() * window).toLong() else 0L), heldUntil)
        }

        override fun cancel(alarm: OsAlarm, occurrenceId: String) {
            val key = occurrenceId to alarm
            if (key !in intents) return
            pending.remove(key)?.let { displaced(it, null) }
            intents.remove(key)
        }

        override fun disarm(occurrenceId: String) = OsAlarm.entries.forEach { cancel(it, occurrenceId) }

        override fun isArmed(alarm: OsAlarm, occurrenceId: String): Boolean {
            running?.let { run ->
                run.looked[occurrenceId] = elapsed
                // The deadline guard as it asks: a look once the pass wrote the occurrence (one as it judges it comes before).
                if (occurrenceId in run.writing) run.lookedWriting[occurrenceId] = elapsed
            }
            return (occurrenceId to alarm) in intents
        }

        override fun nextAlarmClock(): Instant? {
            // The earliest by AlarmManager's own reckoning, telling the moment it was asked for.
            val ours = pending.values.filter { it.alarm == OsAlarm.ALARM_CLOCK }.minByOrNull { it.due }
            val other = otherAlarmClock?.takeIf { elapsedOf(it) > elapsed }
            return when {
                ours == null -> other
                other == null || ours.due <= elapsedOf(other) -> ours.at
                else -> other
            }
        }

        override fun sentinelPresent(): Boolean = sentinel

        override fun armSentinel(): Boolean {
            sentinel = true
            return true
        }

        fun nextFire(): Long? = pending.values.minOfOrNull { it.fireAt }

        /** Lets every alarm due by now come: to the receiver, its PendingIntent's extras as they are. */
        fun fireDue() {
            while (true) {
                val next = pending.values.minWithOrNull(compareBy({ it.fireAt }, { it.id })) ?: return
                if (next.fireAt > elapsed) return
                val key = next.id to next.alarm
                pending.remove(key)
                val told = checkNotNull(intents[key]) { "an alarm without its PendingIntent" }
                note("  (${next.alarm.name} ${short(next.id)} comes, telling ${wall(told)})")
                broadcasts += Broadcast(next.id, next.alarmId, next.alarm, told, next)
                // The PendingIntent outlives the alarm, a moment or a long while.
                val linger = if (random.nextBoolean()) random.nextInt(2_000).toLong() else 2_000L + random.nextInt(20 * 60_000)
                at(elapsed + linger, "the system lets the PendingIntent of ${next.alarm.name} ${short(next.id)} go", whileDown = true) {
                    if (key !in pending) intents.remove(key)
                }
                deliverSoon()
            }
        }

        fun forceStop() {
            drop(pending.keys.toList())
            sentinel = false
            if (android15) intents.clear()
        }

        fun reboot() {
            drop(pending.keys.toList())
            intents.clear()
            sentinel = false
            boot++
        }

        /** API 31–32: the exact permission is taken back, and AlarmManager lets the app's exact alarms go. */
        fun revoke() {
            exact = false
            drop(pending.keys.filter { it.second == OsAlarm.ALARM_CLOCK })
        }

        /** AlarmManager lets these go without their coming. */
        private fun drop(keys: List<Pair<String, OsAlarm>>) = keys.forEach { pending.remove(it)?.displacedAt = elapsed }
    }

    /** Passes so far: what a pass asked and could not record before its process ended is told by none. */
    private var passNo = 0

    /**
     * Reading and writing the ledger take time: a pass reaches AlarmManager a while after it began, and asks for an occurrence
     * a while after it judged it (it writes the occurrence first). A process's first read or write opens the database: mostly a
     * moment, now and then a second or two. Time spent outside a transaction is a delay (the rest of the process goes on);
     * inside one it blocks ([hold]: only the broadcasts reach the process meanwhile).
     */
    private inner class SlowLedger(private val ledger: LedgerStore, private val copy: Boolean = false) : LedgerStore by ledger {
        private var depth = 0
        val inTransaction: Boolean get() = depth > 0

        override suspend fun <T> transaction(block: suspend () -> T): T {
            check(depth == 0) { "a transaction inside another" }
            opened()
            depth++
            try {
                return ledger.transaction(block)
            } finally {
                depth--
            }
        }

        override suspend fun sentinelBoot(): Int? {
            opened()
            return ledger.sentinelBoot()
        }

        override suspend fun reservations(): List<Reservation> {
            opened()
            return ledger.reservations().also {
                recordsAtPass = it.associateBy { record -> record.occurrenceId }
                spend(if (random.nextDouble() < 0.1) 1_000L + random.nextInt(3_000) else random.nextInt(300).toLong())
            }
        }

        override suspend fun entries(alarmId: String): List<LedgerEntry> {
            opened()
            return ledger.entries(alarmId)
        }

        override suspend fun entry(occurrenceId: String): LedgerEntry? {
            opened()
            return ledger.entry(occurrenceId)
        }

        override suspend fun ensure(occurrenceId: String, alarmId: String, scheduleVersion: Long, plannedAt: Instant, at: Instant, owner: Owner) {
            opened()
            running?.writing?.putIfAbsent(occurrenceId, elapsed)
            ledger.ensure(occurrenceId, alarmId, scheduleVersion, plannedAt, at, owner)
            wrote()
        }

        override suspend fun cancel(occurrenceId: String, reason: String, at: Instant) {
            opened()
            ledger.cancel(occurrenceId, reason, at)
            wrote()
        }

        override suspend fun finalize(occurrenceId: String, at: Instant) {
            opened()
            ledger.finalize(occurrenceId, at)
            wrote()
        }

        override suspend fun append(occurrenceId: String, event: MemberEvent) {
            opened()
            ledger.append(occurrenceId, event)
            wrote()
        }

        override suspend fun putReservation(reservation: Reservation) {
            opened()
            ledger.putReservation(reservation)
            recorded += reservation.occurrenceId to passNo
            wrote()
        }

        override suspend fun dropReservation(occurrenceId: String) {
            opened()
            ledger.dropReservation(occurrenceId)
            wrote()
        }

        override suspend fun markDelivered(occurrenceId: String, triggerAt: Instant, at: Instant): Boolean {
            opened()
            return ledger.markDelivered(occurrenceId, triggerAt, at).also { wrote() }
        }

        override suspend fun markDue(occurrenceId: String, at: Instant): Boolean {
            opened()
            return ledger.markDue(occurrenceId, at).also { wrote() }
        }

        override suspend fun setSentinelBoot(boot: Int?) {
            opened()
            ledger.setSentinelBoot(boot)
            wrote()
        }

        /**
         * The process's first read or write opens the database ([opening] for the episode's process). Not the Direct Boot copy
         * ([copy]: one file, read once); the database not before the first unlock (credential-encrypted storage).
         */
        private suspend fun opened() {
            if (copy) return
            if (locked) problem("the ledger read before the first unlock")
            val p = current ?: return
            if (p.opened) return
            p.opened = true
            val episode = opening
            opening = null
            spend(
                when {
                    episode != null -> episode
                    busy.any { elapsed in it } -> 1_000L + random.nextInt(2_000)
                    random.nextDouble() < 0.05 -> 300L + random.nextInt(1_700)
                    else -> 5L + random.nextInt(60)
                },
            )
        }

        /** Mostly a moment, now and then seconds, longer than [SLACK] too; seconds every time while the device is busy ([busy]). */
        private suspend fun wrote() {
            val roll = random.nextDouble()
            spend(
                when {
                    busy.any { elapsed in it } -> 1_000L + random.nextInt(2_000)
                    roll < 0.92 -> random.nextInt(20).toLong()
                    roll < 0.98 -> 20L + random.nextInt(1_000)
                    else -> 1_000L + random.nextInt(6_000)
                },
            )
        }

        private suspend fun spend(millis: Long) {
            if (millis <= 0) return
            if (inTransaction) {
                hold(millis)
            } else {
                delay(millis)
                alive()
            }
        }
    }

    /** How the copy's store fails (ADR 0041). */
    private enum class CopyFault {
        /** A write not replaced: the rename failed (`AtomicFile` only logs it), the read back gets the old copy. */
        NOT_REPLACED,

        /** A write in place whose read back fails: nothing tells it took. */
        NOT_CONFIRMED,

        /** A read that fails (an I/O error). */
        UNREAD,
    }

    /**
     * When the store stops failing writes, from [t] on: the end of the spans of writes not replaced or not confirmed that run on
     * from [t] (one after the other), or [t]. Until then no write of the copy is confirmed, so none is known to have taken.
     */
    private fun writesFailUntil(t: Long): Long {
        var end = t
        while (true) {
            val next = copyFaultSpans.filter { it.second != CopyFault.UNREAD && end in it.first }.maxOfOrNull { it.first.last } ?: return end
            if (next <= end) return end
            end = next
        }
    }

    /** Whether the store fails a call of [kind] now: in a span of it, or on its own. */
    private fun copyFails(kind: CopyFault): Boolean =
        copyFaultSpans.any { it.second == kind && elapsed in it.first } || (copyFaultOdds > 0 && copyRandom.nextDouble() < copyFaultOdds)

    /**
     * The Direct Boot copy's file: a write takes a moment, now and then longer (it is synced), and is whole or not at all
     * (`AtomicFile`): a process that ends while it writes leaves the copy as it was. It blocks ([hold]): only the broadcasts
     * reach the process meanwhile. It fails as [copyFails] tells, and checks that no process writes over what it never read.
     */
    private inner class ModelDirectBootStore : DirectBootStore {
        var copy: DirectBootCopy? = null
        /** The last copy the alarm core asked it to write ([markStale]); null: none since it was set aside. */
        var attempted: DirectBootCopy? = null
        /** How many writes took (the file in place), confirmed or not. */
        var landed = 0
        /** The processes that read it since they began (it, none, or a broken one): only they may write it. */
        val readBy = mutableSetOf<Int>()
        /** How many writes the store did not take; the check that the alarm core writes it again is the last one's ([notTaken]). */
        var notTakenNo = 0
        /** How many reads of the copy not merged yet fail from now on, once unlocked ([unlock]). */
        var failReads = 0

        override fun read(): DirectBootCopy? {
            if (failReads > 0 && !locked && copy?.unmerged == true) {
                failReads--
                went("model: a read of the copy not merged yet failed after the unlock")
                throw IOException("model: the copy could not be read")
            }
            if (copyFails(CopyFault.UNREAD)) {
                went("model: a read of the copy failed")
                throw IOException("model: the copy could not be read")
            }
            current?.let { readBy += it.id }
            return copy
        }

        override fun write(copy: DirectBootCopy) {
            val p = current
            if (p != null && p.id !in readBy) problem("process ${p.id} wrote the Direct Boot copy over without having read it: what it held is lost")
            keepsWhatIsToMerge(copy)
            attempted = copy
            hold(if (random.nextDouble() < 0.05) 50L + random.nextInt(400) else 1L + random.nextInt(15))
            when {
                copyFails(CopyFault.NOT_REPLACED) -> {
                    went("model: a write of the copy not replaced")
                    notTaken(p)
                    throw IOException("model: the copy was not replaced")
                }
                copyFails(CopyFault.NOT_CONFIRMED) -> {
                    this.copy = copy
                    landed++
                    went("model: a write of the copy whose read back failed")
                    throw IOException("model: the copy written could not be read back")
                }
                else -> {
                    this.copy = copy
                    landed++
                }
            }
        }

        override fun quarantine() {
            copy = null
            attempted = null
            current?.let { readBy += it.id }
        }

        /**
         * Once unlocked, a copy not merged yet is written over by nothing until a merge took it (ADR 0041, 2-2b-2 third review):
         * [next] keeps each occurrence it holds, with its events, as the merge's own end does (the copy as it is, marked merged).
         */
        private fun keepsWhatIsToMerge(next: DirectBootCopy) {
            val held = copy?.takeIf { it.unmerged && !locked && !mergedSinceBoot } ?: return
            val kept = next.entries.associateBy { it.occurrenceId }
            val lost = held.entries.filter { e -> kept[e.occurrenceId]?.events?.containsAll(e.events) != true }
            if (lost.isEmpty()) return went("model: the copy not merged yet kept by a write before the merge")
            problem("the Direct Boot copy not merged yet written over after the unlock: ${lost.joinToString { short(it.occurrenceId) }} lose what it took")
        }

        /**
         * A write [p] asked that the store did not take: the alarm core writes the copy again within [RETRY_BOUND] of the end of
         * the failing (ADR 0041) while [p] lives: before the unlock any write of it that takes (it is the alarm core's ledger, and
         * written whole), after it a pass's.
         */
        private fun notTaken(p: Process?) {
            p ?: return
            val no = ++notTakenNo
            val wasLocked = locked
            val landedThen = landed
            val copiedThen = copiedCount
            val from = elapsed
            val end = writesFailUntil(elapsed)
            at(end + RETRY_BOUND, "model: the copy the store did not take ${time(from)} written again by now?", whileDown = true) {
                if (no != notTakenNo || p.dead || process !== p) return@at
                val again = if (wasLocked && locked) landed > landedThen else copiedCount > copiedThen || (wasLocked && landed > landedThen)
                if (!again) problem("the Direct Boot copy the store did not take ${time(from)} was not written again within ${RETRY_BOUND / 1_000} s of ${time(end)}")
                else went("model: the copy the store did not take written again in time")
            }
        }
    }

    /**
     * The copy a pass wrote is found broken at a reboot: an event it cannot read, an occurrence that is no occurrence (version
     * 0) or not of its own ID, or (holding none) another version: set aside whole. Or an occurrence of an alarm the ledger does
     * not hold, with its ring and its reservation, not merged yet: it passes the copy's checks, and the merge drops it.
     */
    private fun breakCopy() {
        val c = deStore.copy ?: return
        val first = c.entries.firstOrNull()
        val how = if (first == null) 4 else copyRandom.nextInt(4)
        deStore.copy = when (how) {
            0 -> c.copy(entries = listOf(checkNotNull(first).copy(events = first.events + CopyEvent(CopyEvent.RING_STARTED, 0L))) + c.entries.drop(1))
            1 -> c.copy(entries = listOf(checkNotNull(first).copy(scheduleVersion = 0)) + c.entries.drop(1))
            2 -> c.copy(entries = listOf(checkNotNull(first).copy(occurrenceId = UUID.nameUUIDFromBytes("not-$seed".toByteArray()).toString())) + c.entries.drop(1))
            3 -> {
                val stranger = UUID.nameUUIDFromBytes("larmu-model-stranger-$seed".toByteArray()).toString()
                val at = Instant.ofEpochSecond(wall(elapsed).minusSeconds(60).epochSecond)
                val orphan = OccurrenceIds.occurrenceId(stranger, 1, at)
                orphans += orphan
                c.copy(
                    entries = c.entries + CopyEntry(orphan, stranger, 1, at.toEpochMilli(), events = listOf(CopyEvent(CopyEvent.RING_STARTED, at.toEpochMilli(), cycleId = "stranger"))),
                    reservations = c.reservations + CopyReservation(
                        orphan, stranger, TriggerKind.PLANNED, at.toEpochMilli(), api = ReservationApi.ALARM_CLOCK, bootCount = os.boot,
                        registeredAtMs = wall(elapsed).minusSeconds(600).toEpochMilli(),
                    ),
                    unmerged = true,
                )
            }
            else -> c.copy(version = DirectBootCopy.VERSION + 1)
        }
        went("model: a broken copy at a reboot ($how)")
    }

    /**
     * Before a process reads the copy before the first unlock (the one that wrote it ended, a reboot): what the alarm core wrote
     * last and the store did not take is lost (ADR 0041, accepted). Each occurrence it held otherwise than the store does is not
     * checked from then on: a moment of it may ring again or be missed, a ring of it cut short or answered may resume or not.
     */
    private fun markStale(why: String) {
        val wrote = deStore.attempted ?: return
        val held = deStore.copy ?: DirectBootCopy()
        val entries = held.entries.associateBy { it.occurrenceId }
        val reservations = held.reservations.associateBy { it.occurrenceId }
        val lost = wrote.entries.filter { entries[it.occurrenceId] != it }.map { it.occurrenceId } +
            wrote.reservations.filter { reservations[it.occurrenceId] != it }.map { it.occurrenceId } +
            held.entries.filter { e -> wrote.entries.none { it.occurrenceId == e.occurrenceId } }.map { it.occurrenceId }
        if (lost.isEmpty()) return
        went("model: a copy behind what was written, read again ($why)")
        lost.forEach { occurrences[it]?.stale = true }
        note("  (lost with the copy not taken: ${lost.distinct().joinToString { short(it) }})")
    }

    /**
     * After the unlock the copy could not be read: the ledger goes on without what the copy took before the unlock (ADR 0041,
     * accepted), until a call reads it and merges it. Each occurrence it took something of then is not checked from then on.
     */
    private fun unreadAfterTheUnlock() {
        val c = deStore.copy?.takeIf { it.unmerged && bootAt != Long.MIN_VALUE } ?: return
        val since = wall(bootAt).toEpochMilli()
        val took = c.entries.filter { e -> e.events.any { it.atMs >= since } }.map { it.occurrenceId } +
            c.reservations.filter { (it.deliveredAtMs ?: Long.MIN_VALUE) >= since }.map { it.occurrenceId }
        if (took.isEmpty()) return
        went("model: the copy not read after the unlock, what it took not merged yet")
        took.forEach { occurrences[it]?.stale = true }
    }

    // ---- The run.

    fun run() {
        runBlocking { setUp() }
        while (true) {
            val fire = os.nextFire()
            val task = listOfNotNull(tasks.peek(), deliveries.peek()).minWithOrNull(order)
            if (fire != null && fire <= END && (task == null || fire <= task.at)) {
                advance(fire)
                continue
            }
            if (task == null || task.at > END) break
            if (task === tasks.peek()) tasks.poll() else deliveries.poll()
            advance(task.at)
            runTask(task)
        }
        finish()
    }

    private fun runTask(task: Task) {
        if (task.cancelled || task.process?.dead == true) return
        if (task.what != null) {
            if (elapsed < downUntil && !task.whileDown) return
            note(task.what)
        }
        task.run()
    }

    /**
     * A call that blocks (AlarmManager's, a write in a transaction) for [millis]: the model's time goes on, alarms come, and the
     * broadcasts still reach the process (its main thread), nothing else of it runs. Should the process end meanwhile (as it
     * takes a trigger) the call ends there.
     */
    private fun hold(millis: Long) {
        val until = elapsed + millis
        holding++
        try {
            while (current?.dead != true) {
                val fire = os.nextFire()?.takeIf { it <= until }
                val delivery = deliveries.peek()?.takeIf { it.at <= until }
                if (fire == null && delivery == null) break
                if (fire != null && (delivery == null || fire <= delivery.at)) {
                    advance(fire)
                } else {
                    deliveries.poll()
                    advance(checkNotNull(delivery).at)
                    runTask(delivery)
                }
            }
            if (current?.dead != true) advance(until)
        } finally {
            holding--
        }
        alive()
    }

    private suspend fun setUp() {
        val times = mutableListOf<LocalTime>()
        repeat(1 + random.nextInt(6)) {
            times += if (times.isNotEmpty() && random.nextDouble() < 0.35) times[random.nextInt(times.size)] else LocalTime.of(6, 33).plusMinutes(random.nextInt(38).toLong())
        }
        // Every day, made ten seconds before the run with IDs of the seed: the same seed breaks ties between moments the same way.
        val made = BASE.minusSeconds(10).toEpochMilli()
        times.forEachIndexed { i, time ->
            val id = UUID.nameUUIDFromBytes("larmu-model-$seed-$i".toByteArray()).toString()
            db.alarms().insert(AlarmEntity(id, "Alarm $i", 1, made, made, null, AlarmRules.DEFAULT_SNOOZE_MINUTES, AlarmSounds.DEFAULT, RingMode.SOUND.name))
            db.alarms().insertVersion(ScheduleVersionEntity(id, 1, made, time.hour * 60 + time.minute, EVERY_DAY, SEOUL.id, "2026-12-21", null, true))
            checkNotNull(repository.alarm(id)).plan().next(BASE, AlarmRules.SCHEDULED_AHEAD).forEach { occurrences[it.id] = Occ(it.id, mutableListOf(Due(it.plannedAt))) }
        }
        note(
            "alarms at ${times.joinToString()}; dying handling ${pct(dieHandling)}, after the commit ${pct(dieAfterCommit)}, asking ${pct(dieAsking)}; " +
                "handed over at once ${pct(handOffOdds)}; android 15 $android15",
        )
        if (random.nextDouble() < 0.4) os.otherAlarmClock = BASE.plus(Duration.ofMinutes(1L + random.nextInt(60)))
        if (config == Config.LIMITED && random.nextBoolean()) os.heldUntil = minutes(10 + random.nextInt(40))
        occurrences.values.forEach { nearTheEnd(it.dues.first().at) }
        if (random.nextDouble() < CLOSED_ODDS) {
            val inRun = occurrences.values.filter { elapsedOf(it.dues.first().at) in minutes(3)..(END - minutes(13)) }
            if (inRun.isNotEmpty()) closed(inRun[random.nextInt(inRun.size)])
        }
        at(0, "open the app") { open("APP_START") }
        var t = 0L
        while (true) {
            t += exponential(openEvery)
            if (t > END) break
            at(t, "open the app") { open("APP_START") }
        }
        t = 0L
        while (true) {
            t += exponential(killEvery)
            if (t > END) break
            at(t, "the process ends") { kill("idle") }
        }
        // Before the first unlock nobody reaches the app's settings or the app store: no force-stop, update or permission then.
        if (random.nextDouble() < 0.25) at(minutes(random.nextInt(90)), "force-stop") { if (!locked) forceStop() }
        // A reboot that stays locked comes before most moments, so that some ring before the unlock.
        lockedBoot = random.nextDouble() < LOCKED_ODDS
        if (random.nextDouble() < REBOOT_ODDS) at(minutes(random.nextInt(if (lockedBoot) 40 else 90)), "reboot") { reboot() }
        if (random.nextDouble() < UPDATE_ODDS) at(minutes(random.nextInt(90)), "the app is updated") { if (!locked) update() }
        if (config.revocable && random.nextDouble() < 0.3) at(minutes(random.nextInt(90)), "the exact permission is taken back") { if (!locked) revoke() }
        // The copy's store failing a while: writes not taken or not confirmed, reads that fail (ADR 0041).
        if (copyRandom.nextDouble() < COPY_FAULT_RUN_ODDS) repeat(1 + copyRandom.nextInt(3)) {
            val from = (copyRandom.nextDouble() * END).toLong()
            val length = if (copyRandom.nextDouble() < 0.7) 1_000L + copyRandom.nextInt(20_000) else 20_000L + copyRandom.nextInt(4 * 60_000)
            val kind = CopyFault.entries[copyRandom.nextInt(CopyFault.entries.size)]
            copyFaultSpans += (from..from + length) to kind
            note("(the copy's store fails ${time(from)} to ${time(from + length)}: $kind)")
        }
    }

    /** Now and then someone opens the app a few seconds before the late ring window of [due] ends. */
    private fun nearTheEnd(due: Instant) {
        busyNear(due)
        if (random.nextDouble() >= NEAR_END_ODDS) return
        val at = elapsedOf(due.plus(AlarmRules.LATE_RING_WINDOW)) - (5_000L + random.nextInt(40_000))
        if (at > elapsed) at(at, "open the app near the end of the window of ${wall(due)}") { open("APP_START") }
    }

    /**
     * Now and then the device is busy over the last seconds of the late ring window of [due]: an alarm clock comes seconds
     * late, and a pass that takes it for come asks seconds after it judged it, maybe past the deadline guard while it is still
     * on its way (the reviewer's case of the fifth review).
     */
    private fun busyNear(due: Instant) {
        if (random.nextDouble() >= BUSY_NEAR_END_ODDS) return
        val end = elapsedOf(due.plus(AlarmRules.LATE_RING_WINDOW))
        busy += (end - (12_000L + random.nextInt(14_000)))..end
        went("model: busy near the end of a window")
    }

    /**
     * The app is force-stopped shortly before [occ]'s moment and nothing opens it until a few seconds before its late ring
     * window ends: the late ring is asked then, and its trigger likely goes with a process that ends before recording it,
     * opened again within seconds (the reviewer's case of the fourth review).
     */
    private fun closed(occ: Occ) {
        val due = elapsedOf(occ.dues.first().at)
        val back = due + AlarmRules.LATE_RING_WINDOW.toMillis() - (8_000L + random.nextInt(24_000))
        at(due - (5_000L + random.nextInt(115_000)), "force-stop, and the app stays closed until ${time(back)}") {
            if (locked) return@at
            forceStop()
            closedSpans += elapsed..back
            closedUntil = back
            went("model: closed until near the end of a window")
        }
        at(back, "the person opens the app near the end of the window of ${short(occ.id)}") {
            if (closedUntil != back) return@at
            closedUntil = -1
            dying += occ.id
            open("APP_START")
        }
    }

    /**
     * Now and then the process ends a moment before an alarm asked near the end of what it rings comes (a late ring near the end
     * of its window, a resumed ring near its deadline), the app is opened again before it comes, and the first pass of the new
     * process opens the database slowly, past that end: the trigger reaches the process while that pass holds the alarm core,
     * before the pass reads its clock (the first case of the second review of step 2-1).
     */
    private fun passBeforeTrigger(next: ModelOs.Pending) {
        if (next.kind != TriggerKind.LATE && next.kind != TriggerKind.RESUME) return
        val need = needOf(next.id, next.at) ?: return
        if (need.last - next.fireAt !in 0..12_000L || random.nextDouble() >= PASS_BEFORE_TRIGGER_ODDS) return
        val endsAt = next.fireAt - (400L + random.nextInt(2_600))
        if (endsAt <= elapsed) return
        at(endsAt, "the process ends a moment before the alarm of ${short(next.id)} near its end comes") {
            if (process == null) return@at
            went("model: a pass begins as an alarm near the end comes")
            opening = need.last - elapsed + 300L + random.nextInt(3_000)
            quickNext = (next.fireAt - elapsed).coerceAtLeast(400)
            kill("a moment before an alarm near the end comes")
        }
    }

    /** The person opens the app (MainActivity): a reconcile, and the periodic one made sure of. Not before the first unlock. */
    private fun open(cause: String) {
        if (elapsed < closedUntil) return note("  (the app stays closed)")
        if (locked) return note("  (locked: the app cannot be opened)")
        stopped = false
        val p = live()
        p.scope.launch { p.engine.reconcileAll(cause) }
        periodic()
        deliverSoon()
    }

    /**
     * A recovery broadcast (ADR 0040): the receiver writes a WorkManager work down and ends its broadcast; WorkManager starts it
     * in the process at once, and should the process end before it is done, in the next one.
     */
    private fun recover(cause: String) {
        if (elapsed < closedUntil) return note("  (the app stays closed)")
        stopped = false
        live()
        work(cause, 20L + random.nextInt(400))
        periodic()
        deliverSoon()
    }

    private fun work(cause: String, after: Long, retryIn: Long = JOB_BACKOFF) {
        at(elapsed + after, "the recovery reconcile ($cause) starts") {
            if (stopped) return@at
            val p = live()
            went(if (p.works.isEmpty() && after < 5_000L) "model: recovery reconcile" else "model: recovery reconcile run again")
            p.works += cause
            p.scope.launch {
                try {
                    p.engine.reconcileAll(cause)
                } catch (error: IOException) {
                    // Before the first unlock a pass that could not read the copy fails its job, and JobScheduler runs it again.
                    if (!locked || error.javaClass.simpleName != UNREAD) throw error
                    went("model: the locked reconcile run again, the copy not read")
                    p.works -= cause
                    work(cause, retryIn, retryIn * 2)
                    return@launch
                }
                p.works -= cause
            }
        }
    }

    /** When the periodic reconcile is next due; null: not scheduled (not made sure of yet, or a force-stop cancelled it). */
    private var periodicDue: Long? = null

    /** Makes sure the periodic reconcile is scheduled ([WorkManagerReconciles.ensure]): a period from now, kept as it is. */
    private fun periodic() {
        if (periodicDue == null) periodicAt(elapsed + PERIOD)
    }

    private fun periodicAt(due: Long) {
        periodicDue = due
        // Doze and standby buckets hold it back: mostly within a minute, now and then several.
        val late = if (random.nextDouble() < 0.8) random.nextInt(60_000).toLong() else 60_000L + random.nextInt(9 * 60_000)
        at(due + late, "the periodic reconcile", whileDown = true) { periodicRuns(due) }
    }

    private fun periodicRuns(due: Long) {
        if (periodicDue != due || stopped) return
        if (elapsed < downUntil) {
            at(downUntil + 1_000L + random.nextInt(30_000), "the periodic reconcile, after the reboot", whileDown = true) { periodicRuns(due) }
            return
        }
        if (locked) {
            // WorkManager keeps its database in credential-encrypted storage: nothing of it runs before the first unlock.
            at(unlockAt + 1_000L + random.nextInt(30_000), "the periodic reconcile, after the unlock", whileDown = true) { periodicRuns(due) }
            return
        }
        periodicAt(elapsed + PERIOD)
        went("model: periodic reconcile")
        val p = live()
        p.scope.launch { p.engine.reconcileAll(PERIODIC) }
        deliverSoon()
    }

    private fun deliverSoon() {
        if (delivering || receiving != null || broadcasts.isEmpty() || stopped) return
        delivering = true
        var wait = if (process != null) 2L + random.nextInt(150) else 150L + random.nextInt(1_000)
        if (random.nextDouble() < heldOdds) {
            // The receivers of other apps go first (older releases send the background broadcasts of every app down one queue).
            val more = 3_000L + random.nextInt(9_000)
            held += elapsed..(elapsed + wait + more)
            note("  (the broadcast queue holds ours back $more ms)")
            went("model: broadcast held back")
            wait += more
        }
        deliveries += Task(elapsed + wait, null, "deliver", whileDown = false) { deliver() }
    }

    /**
     * The receiver takes the next broadcast ([app.larmu.engine.AlarmReceiver]): it reads when it came and hands the trigger to
     * the ring controller, and ends the broadcast once the trigger is handled, or once it has to wait for the alarm core.
     */
    private fun deliver() {
        delivering = false
        if (stopped || receiving != null) return
        val b = broadcasts.removeFirstOrNull() ?: return
        val p = live()
        note("  receiver: ${b.alarm.name} ${short(b.id)} telling ${wall(b.at)}")
        b.sent.over = elapsed
        val episode = dying.remove(b.id) && random.nextDouble() < EPISODE_DIES
        if (episode || random.nextDouble() < dieHandling) {
            // Before anything of it is recorded: the broadcast is over.
            went(if (episode) "model: trigger rolled back near the end" else "model: trigger rolled back")
            if (episode) {
                quickNext = 6_000L
                // Now and then the device is busy as the app starts again, until the ring ends: the late or resumed ring asked
                // then comes seconds late, and the pass that takes it for come asks seconds after it judged it, maybe past
                // the deadline guard while it is still on its way (the reviewer's case of the fifth review).
                if (random.nextDouble() < BUSY_RESTART_ODDS) needOf(b.id, clock.instant())?.let {
                    busy += elapsed..it.last
                    went("model: busy as the app starts again near the end")
                }
            }
            kill("taking a trigger")
            return
        }
        receiving = b
        if (locked) went("model: a trigger before the first unlock")
        val receipt = Receipt(b.id, elapsed, p, occurrences[b.id]?.cut?.takeIf { p.rings[b.id] == null })
        receipts += receipt
        p.scope.launch(receipt, CoroutineStart.UNDISPATCHED) {
            try {
                p.controller.onTrigger(DeliveredTrigger(b.id, b.at, clock.instant()), b.alarmId) {
                    went("model: a trigger waits, its broadcast over")
                    finish(b)
                }
                inTime(receipt)
            } finally {
                receipt.done = true
                finish(b)
            }
        }
    }

    /** The receiver ends [b]: the next broadcast may come. */
    private fun finish(b: Broadcast) {
        if (receiving !== b) return
        receiving = null
        deliverSoon()
    }

    private fun started(p: Process, ring: Ring) {
        val o = ring.occurrenceId
        val occ = occurrences[o] ?: return problem("a ring of an occurrence the model does not know: $o")
        if (ring.resumed) {
            went("model: ring resumed")
            if (occ.cut == null && !occ.stale) problem("${short(o)} resumed a ring nothing cut short")
            occ.cut = null
        } else {
            admit(occ, ring)
        }
        ringsStarted++
        val answerIn = 3_000L + random.nextInt(11 * 60_000)
        val roll = random.nextDouble()
        val action = when {
            roll < 0.45 -> RingAction.DISMISS
            roll < 0.8 -> RingAction.SNOOZE
            else -> null
        }
        val answerAt = elapsed + answerIn
        if (action != null && answerAt < elapsedOf(ring.until)) {
            at(answerAt, "the person answers ${short(o)}: $action", p) { answer(p, ring, action) }
        }
        if (random.nextDouble() < NEAR_CUT_ODDS) {
            // The process ends seconds before the ring's deadline: the ring resumed then likely goes with the next one too, or
            // its trigger comes as the device is busy and is handled past that deadline.
            val cutAt = elapsedOf(ring.until) - (8_000L + random.nextInt(32_000))
            if (cutAt > elapsed) at(cutAt, "the process ends near the deadline of the ring of ${short(o)}", p) {
                if (p.rings.isActive(o, ring.cycleId)) {
                    went("model: ring cut near its deadline")
                    dying += o
                    quickNext = 3_000L
                    if (random.nextDouble() < BUSY_CUT_ODDS) {
                        busy += elapsed..(elapsedOf(ring.until) + 2_000L + random.nextInt(8_000))
                        went("model: busy as the app starts again near a ring's deadline")
                    }
                    kill("near the deadline of a ring")
                }
            }
        }
    }

    /** The cycles of the new rings [admit] took a due moment for. */
    private val admitted = mutableSetOf<String>()

    /** A new ring (not resumed) of [occ]: inside the window of a due moment that has not rung. */
    private fun admit(occ: Occ, ring: Ring) {
        admitted += ring.cycleId
        val now = ring.startedAt
        val due = occ.dues.lastOrNull { !it.at.isAfter(now) && !now.isAfter(it.at.plus(AlarmRules.LATE_RING_WINDOW)) }
        when {
            due == null -> if (!occ.stale) problem("${short(occ.id)} rang at ${wall(now)}, outside every due window")
            due.rang && occ.stale -> went("model: rang again, what the copy held lost")
            due.rang && due.failOpen -> {
                due.failOpen = false
                went("model: rang again, the first ring fail-open")
            }
            due.rang -> problem("${short(occ.id)} rang twice for ${wall(due.at)}")
            else -> {
                due.rang = true
                if (ring.failOpen) due.failOpen = true
            }
        }
    }

    /** The person answers the ring on screen ([RingController.act]); a snooze recorded is a moment due ([snoozed], by the log). */
    private fun answer(p: Process, ring: Ring, action: RingAction) {
        if (!p.rings.isActive(ring.occurrenceId, ring.cycleId)) return
        p.scope.launch {
            val outcome = p.controller.act(ring.occurrenceId, ring.cycleId, action)
            note("  → $outcome")
            if (outcome is ActOutcome.Refused && outcome.reason !in RingController.ENDS_RING && action == RingAction.SNOOZE) {
                at(elapsed + 2_000L + random.nextInt(30_000), "the person dismisses ${short(ring.occurrenceId)}", p) { answer(p, ring, RingAction.DISMISS) }
            }
        }
    }

    private fun snoozed(o: String, until: Instant) {
        occurrences[o]?.dues?.add(Due(until, elapsed))
        nearTheEnd(until)
    }

    /** The trigger running was handled once the ring it was for was over (`RING_OVER`). */
    private fun ringOver() {
        val r = receipt ?: return
        occurrences[r.id]?.overReceipts?.add(r.receivedAt)
        went("model: a ring over by the time its trigger was handled")
    }

    /**
     * The process ends. A pass under way ends with it: what it asked and did not record is told by none. The broadcast the
     * receiver held goes with it, so does a ring that rang (cut short: to be rung again), and WorkManager runs the recovery
     * reconciles not done in the next process ([retryWorks]).
     */
    private fun kill(why: String, retryWorks: Boolean = true) {
        val p = process ?: return
        process = null
        p.dead = true
        faults += elapsed
        note("  process ${p.id} ends ($why)")
        // Before the first unlock the next process reads the copy: what this one wrote and the store did not take is lost.
        if (locked) markStale("the process ends before the unlock")
        running?.let { run ->
            os.pending.values.filter { it.askedIn == passNo && (it.id to passNo) !in recorded }.forEach { it.orphan = true }
            run.end = elapsed
            running = null
        }
        receiving = null
        receipts.filter { it.process === p && !it.done }.forEach { it.lost = elapsed }
        // A ring past its deadline is over, its timer only not run yet (the process was busy): nothing resumes it.
        p.rings.rings.value.filter { elapsedOf(it.until) > elapsed }.forEach { ring ->
            // Fail-open: nothing recorded it, nothing resumes it (the alarm core may ring its moment once more).
            if (ring.failOpen) return@forEach went("model: a fail-open ring cut")
            went("model: ring cut while it rang")
            val occ = occurrences[ring.occurrenceId] ?: return@forEach
            // Recorded and in the rings, never sounded (the process ended before the ring controller had it): it took its due
            // moment all the same, and is to be resumed.
            if (!ring.resumed && ring.cycleId !in admitted) {
                went("model: ring cut before the controller had it")
                admit(occ, ring)
            }
            occ.cut = Cut(elapsed, ring.until)
        }
        if (retryWorks) p.works.forEach { work(it, 5_000L + random.nextInt(25_000)) }
        // Someone or something opens the app again within seconds or a few minutes, and the system starts it for what is queued.
        val quick = quickNext
        quickNext = null
        val reopen = when {
            quick != null -> 300L + random.nextInt((quick - 300).coerceAtLeast(1).toInt())
            random.nextDouble() < 0.3 -> 300L + random.nextInt(11_700)
            else -> 3_000L + random.nextInt(150_000)
        }
        at(elapsed + reopen, "open the app (after the process ended)") { open("APP_START") }
        deliverSoon()
    }

    private fun forceStop() {
        kill("force-stop", retryWorks = false)
        os.forceStop()
        dropBroadcasts()
        stopped = true
        periodicDue = null
    }

    /** The broadcasts not yet delivered go with the process. */
    private fun dropBroadcasts() {
        broadcasts.forEach { it.sent.over = elapsed }
        broadcasts.clear()
        delivering = false
    }

    /**
     * The device reboots. Unlocked at once (no lock screen, or unlocked right away): `LOCKED_BOOT_COMPLETED` and
     * `BOOT_COMPLETED` follow, each a WorkManager work. Or it stays locked for a while ([lockedBoot], ADR 0041):
     * `LOCKED_BOOT_COMPLETED`'s reconcile is a JobScheduler job of its own that reads the Direct Boot copy, the triggers ring
     * from it, and the first call after the unlock merges what the copy took into the ledger; `BOOT_COMPLETED` follows the
     * unlock.
     */
    private fun reboot() {
        kill("reboot", retryWorks = false)
        checkCopy()
        if (lockedBoot) markStale("a reboot that stays locked")
        if (deStore.copy?.unmerged == false && random.nextDouble() < BROKEN_ODDS) breakCopy()
        bootAt = elapsed
        mergedSinceBoot = false
        os.reboot()
        dropBroadcasts()
        stopped = false
        downUntil = elapsed + 20_000L + random.nextInt(70_000)
        if (!lockedBoot) {
            at(downUntil + 3_000L + random.nextInt(60_000), "boot: the recovery broadcasts") {
                recover("LOCKED_BOOT")
                recover("BOOT")
            }
            return
        }
        locked = true
        if (copyRandom.nextDouble() < UNREAD_AT_BOOT_ODDS) {
            // The store cannot be read for a while after the boot: the locked reconcile and the triggers fail until it can.
            val until = downUntil + 2_000L + copyRandom.nextInt(3 * 60_000)
            copyFaultSpans += (elapsed..until) to CopyFault.UNREAD
            note("(the copy cannot be read until ${time(until)})")
        }
        unlockAt = downUntil + 15_000L + random.nextInt(40 * 60_000)
        went("model: locked boot")
        at(downUntil + 1_000L + random.nextInt(9_000), "locked boot: the recovery broadcast") { recoverLocked("LOCKED_BOOT") }
        at(unlockAt, "the person unlocks the device", whileDown = true) { unlock() }
    }

    /** When the device that rebooted locked is unlocked ([locked]). */
    private var unlockAt = Long.MAX_VALUE

    /** Whether the device was locked at [t]: from the reboot that stayed locked until the person unlocked it. */
    private fun lockedAt(t: Long): Boolean = lockedBoot && bootAt != Long.MIN_VALUE && t >= bootAt && t < unlockAt

    /**
     * The first unlock since the reboot: `BOOT_COMPLETED` follows, and now and then the person opens the app at once. Now and
     * then, the copy not merged yet, the process that held it ends as the device unlocks, and the next reads fail a while
     * ([ModelDirectBootStore.failReads], [UNREAD_AT_UNLOCK_ODDS]): those of the first merge, and none to a few more, so a read
     * soon after it gets the copy (the same call, a trigger's or a pass's, or the next).
     */
    private fun unlock() {
        if (deStore.copy?.unmerged == true && copyRandom.nextDouble() < UNREAD_AT_UNLOCK_ODDS) {
            deStore.failReads = DirectBootLedger.ATTEMPTS + copyRandom.nextInt(4)
            went("model: the copy not merged yet not read at the unlock")
            note("(the next ${deStore.failReads} reads of the copy fail)")
            kill("it ends as the device unlocks")
        }
        locked = false
        at(elapsed + 1_000L + random.nextInt(20_000), "boot: the recovery broadcast after the unlock") { recover("BOOT") }
        if (random.nextBoolean()) at(elapsed + 500L + random.nextInt(60_000), "open the app after the unlock") { open("APP_START") }
    }

    /**
     * A recovery broadcast before the first unlock (`LockedReconciles`): a JobScheduler job of its own runs the reconcile in the
     * process at once, and should the process end before it is done, JobScheduler runs it again in the next one (as WorkManager
     * would, [work]). No periodic reconcile: WorkManager cannot start before the unlock.
     */
    private fun recoverLocked(cause: String) {
        live()
        work(cause, 20L + random.nextInt(400))
        deliverSoon()
    }

    /** The app is updated: the process ends, the alarms and the sentinel stay (ADR 0040), and the recovery broadcast follows. */
    private fun update() {
        kill("update", retryWorks = false)
        at(elapsed + 2_000L + random.nextInt(13_000), "the update is in: the recovery broadcast") { recover("PACKAGE_REPLACED") }
    }

    private fun revoke() {
        revokedAt = elapsed
        os.revoke()
        kill("exact permission taken back")
    }

    // ---- The checks.

    /**
     * An alarm clock AlarmManager held is taken out or put later ([next], the one asked over it; null: none), while its
     * trigger would start or resume a ring the model waits for. Never past the last moment a trigger rings it, never by a
     * late or resumed ring asked once the deadline guard closed (from [GUARD] before that moment: the one asked might come
     * after it and the one held in time), and not taken out within [AlarmEngine.NEAR]. Put later while the record the pass
     * found tells of it (of this boot, its trigger not come, that moment) and it was to come within [AlarmEngine.NEAR], only
     * once the pass may take it for come: [AlarmEngine.SLACK] past the latest it comes by the record (AlarmManager held it
     * longer), or once a wait for it may last no longer, that near the end of the ring ([AlarmEngine.RECHECK_LAG] before the
     * deadline guard). One the record does not tell of may be put later: one asked by a process that ended before recording
     * it, a second one asked while the first was on its way (the record took the first's delivery), any after a force-stop
     * until a pass has asked everything again (the sentinel tells only that one came).
     */
    private fun displaced(old: ModelOs.Pending, next: ModelOs.Pending?) {
        val newDue = next?.due
        old.displacedAt = elapsed
        if (old.alarm != OsAlarm.ALARM_CLOCK) return
        if (newDue != null && newDue <= old.due) return
        val need = needOf(old.id, wall(old.due)) ?: return
        // Past the last moment it rings: nothing that comes now rings it (AlarmManager held this one past it).
        if (elapsed > need.last) return
        val near = old.due - elapsed <= AlarmEngine.NEAR.toMillis()
        val record = recordsAtPass[old.id]
        val told = !old.orphan && !anewAtPass && record != null && record.deliveredAt == null && record.bootCount == os.boot &&
            record.api.alarmClock && record.triggerAt == old.at
        // The pass may take it for come SLACK past the latest it comes by the record (by the clock it judges by), or past that
        // latest once a recheck could no longer ask in time (as it judged: when it began to write the occurrence it asked).
        val firesBy = record?.let { elapsedOf(it.firesBy()) }
        val now = running?.now
        val judged = running?.asked?.get(old.id)?.let { running?.writing?.get(old.id) ?: it }
        // A late or resumed ring asked once the deadline guard closed: it might come after the end, the one held in time.
        val pastTheGuard = next != null && (next.kind == TriggerKind.LATE || next.kind == TriggerKind.RESUME) && next.askedFrom + GUARD > need.last
        val takenForCome = firesBy != null && now != null &&
            (now >= firesBy + SLACK || (now >= firesBy && judged != null && judged + RECHECK_LAG + GUARD > need.last))
        val then = newDue?.let(::time) ?: "none"
        when {
            newDue != null && newDue > need.last -> problem("pushed the alarm clock of ${short(old.id)} past the end of its ring ${time(need.last)}: from ${time(old.due)} to $then")
            pastTheGuard -> problem("asked over the alarm clock of ${short(old.id)} due ${time(old.due)} once the deadline guard closed: its ring ends ${time(need.last)}")
            told && near && !takenForCome -> problem("pushed back the alarm clock of ${short(old.id)} its record tells of, due ${time(old.due)}: now $then")
            newDue == null && near -> problem("took out the alarm clock of ${short(old.id)} due ${time(old.due)}")
        }
    }

    /** A ring the model waits for: the last moment a trigger handled rings it. */
    private class Need(val last: Long)

    /** The ring a trigger of [o] at [at] would start or resume, one the model waits for; null: none. */
    private fun needOf(o: String, at: Instant): Need? {
        val occ = occurrences[o] ?: return null
        // A ring resumes before its deadline; a late ring rings up to the end of its window, that moment too.
        occ.cut?.let { if (at.isBefore(it.deadline) && process?.rings?.get(o) == null) return Need(elapsedOf(it.deadline) - 1) }
        return occ.dues.firstOrNull { !it.rang && !at.isBefore(it.at) && !at.isAfter(it.at.plus(AlarmRules.LATE_RING_WINDOW)) }
            ?.let { Need(elapsedOf(it.at.plus(AlarmRules.LATE_RING_WINDOW))) }
    }

    /**
     * [r] was handled: a trigger that reached the process in time rang what it was in time for (a due moment not rung, within its
     * window; a ring cut short, before its deadline), but for a ring over by the time it was handled (`RING_OVER`).
     */
    private fun inTime(r: Receipt) {
        val outcome = r.outcome ?: return
        if (!outcome.startsWith("NO_RING") || outcome == "NO_RING $RING_OVER") return
        val occ = occurrences[r.id]?.takeIf { !it.stale } ?: return
        val at = wall(r.receivedAt)
        val due = occ.dues.firstOrNull { !it.rang && at.isAfter(it.at) && !at.isAfter(it.at.plus(AlarmRules.LATE_RING_WINDOW)) }
        val cut = r.cut?.takeIf { occ.cut === it && at.isBefore(it.deadline) }
        if (due == null && cut == null) return
        val what = due?.let { "its moment ${wall(it.at)}" } ?: "the ring cut short ${time(checkNotNull(cut).at)}"
        problem("${short(r.id)}: its trigger reached the process ${time(r.receivedAt)}, in time for $what, and rang nothing (${outcome.removePrefix("NO_RING ")})")
    }

    private fun finish() {
        for (o in orphans) {
            if (runBlocking { records.entry(o) } != null) problem("${short(o)}: an occurrence of an alarm the ledger does not hold was merged into it")
        }
        if (config.missesChecked) {
            for (occ in occurrences.values) {
                if (occ.stale) continue
                for (due in occ.dues) {
                    val end = due.at.plus(AlarmRules.LATE_RING_WINDOW)
                    if (due.rang || elapsedOf(end) > END - 60_000) continue
                    if (revokedAt?.let { elapsedOf(due.at) >= it - AlarmEngine.NEAR.toMillis() } == true) continue
                    if (occ.overReceipts.any { it in elapsedOf(due.at)..elapsedOf(end) }) continue
                    if (!excused(occ.id, elapsedOf(due.at), elapsedOf(end), due.knownAt)) problem("${short(occ.id)} missed ${wall(due.at)} (its window ends ${wall(end)})")
                }
                occ.cut?.let { cut ->
                    val over = occ.overReceipts.any { it >= cut.at && it < elapsedOf(cut.deadline) }
                    if (elapsedOf(cut.deadline) <= END - 60_000 && revokedAt == null && !over && !excused(occ.id, cut.at, elapsedOf(cut.deadline) - 1)) {
                        problem("${short(occ.id)}: the ring cut short ${time(cut.at)} did not ring again before ${wall(cut.deadline)}")
                    }
                }
            }
        }
        if (config.refusalsChecked && os.refusals > 0) problem("AlarmManager refused ${os.refusals} requests within the budget")
    }

    /**
     * Whether a ring of [o] due from [from] may be missed, [last] the last moment a trigger handled rings it: only for what the
     * alarm core cannot help (ADR 0038 decision 10). The broadcast queue held ours back over the end; no pass after the last
     * fault before the end took the occurrence up while a late or resumed ring asked then could still ring in time (the
     * deadline guard, [GUARD] before the end: the limit the ADR takes); an alarm clock that was to ring it (AlarmManager held
     * it until the end) took longer than [AlarmEngine.SLACK] (the call, AlarmManager's timing, the broadcast queue:
     * [ModelOs.Pending.spent]) and came after the end; or the last pass that could still ask left it for a recheck in time
     * ([AlarmEngine.RECHECK_LAG] before the guard) whose pass took it up later than that. A fault is a process ending, and the
     * app closed until it is opened again. A trigger that came in time and went with its process before it was handled, the
     * process ending at or after the end (it waited behind a pass: ADR 0040, the waiting trigger), is a fault nothing could
     * help after.
     */
    private fun excused(o: String, from: Long, last: Long, known: Long = Long.MIN_VALUE): Boolean {
        if (held.any { it.first < last && it.last > last - HELD_REACH }) return true
        if (receipts.any { it.id == o && it.receivedAt in from..last && (it.lost ?: Long.MIN_VALUE) >= last }) return true
        // Before the first unlock the alarm core knows only the Direct Boot copy (ADR 0041): after a pass whose copy did not
        // hold the occurrence (checked at the reboot: [checkCopy]), only a pass that knew it could still ring it.
        val unknown = runs.lastOrNull { it.locked && o !in it.copyIds && it.start < last }?.start
        if (unknown != null && runs.none { it.start > unknown && it.knows(o) && it.at(o) <= last - GUARD }) {
            went("model: a ring the copy did not hold, missed before the unlock")
            return true
        }
        val fault = (faults.filter { it < last } + closedSpans.filter { it.first < last }.map { minOf(it.last, last - 1) }).maxOrNull() ?: return false
        // Unlocked, the app is opened again within minutes of a process ending ([kill]): a fault long before the moment excuses
        // nothing (what the alarm core asked before it still comes). Before the first unlock nothing opens it, and no periodic
        // reconcile runs (ADR 0041, accepted): a moment no pass ran to its end for since it was known (a snooze whose pass the
        // process ended in) waits for a trigger or the job.
        val waits = lockedAt(fault) && runs.none { it.done && it.start > known && it.end <= fault && it.knows(o) }
        if (fault < from - 3 * 60_000 && !waits) return false
        val chance = runs.lastOrNull { it.start > fault && it.knows(o) && it.at(o) <= last - GUARD } ?: return true
        val slow = os.all.any {
            it.id == o && it.alarm == OsAlarm.ALARM_CLOCK && (it.displacedAt ?: Long.MAX_VALUE) >= last && (it.over ?: Long.MAX_VALUE) > fault &&
                (it.over ?: it.fireAt) > last && it.spent() > SLACK
        }
        if (slow) return true
        return chance.recheckAt?.let { it + RECHECK_LAG + GUARD <= last + 2 } == true
    }

    /**
     * At a reboot (ADR 0041): the Direct Boot copy holds every occurrence the model waits to ring (a moment not rung whose
     * window was still open, a ring cut short before its deadline) as of the last pass, when that pass ran to its end
     * unlocked and wrote the copy: what it left to ring, kept up to date by every trigger, answer and timeout since. Otherwise
     * (a process that ended before its pass wrote the copy) a ring the copy lacks may be missed before the unlock ([excused]).
     */
    private fun checkCopy() {
        val last = runs.lastOrNull() ?: return
        if (!last.done || last.locked || !last.copied) return
        val held = deStore.copy?.entries?.mapTo(HashSet()) { it.occurrenceId }.orEmpty()
        for (occ in occurrences.values) {
            val open = occ.dues.any { !it.rang && elapsedOf(it.at) <= END && elapsedOf(it.at.plus(AlarmRules.LATE_RING_WINDOW)) > last.now + 1_000 } ||
                occ.cut?.let { elapsedOf(it.deadline) > last.now + 1_000 } == true
            if (open && occ.id !in held) problem("${short(occ.id)}: not in the Direct Boot copy at the reboot, though the pass at ${time(last.start)} left it to ring")
        }
        went("model: the copy checked at a reboot")
    }

    /** The pass running logged its end. */
    private fun passDone(recheckAt: String?, cause: String?) {
        val run = running ?: return
        run.end = elapsed
        run.done = true
        run.recheckAt = recheckAt?.let { elapsedOf(Instant.parse(it)) }
        running = null
        lastDone = run
        if (cause?.contains("RECHECK") == true) went("model: recheck")
    }

    // ---- Time and the trace.

    private fun advance(to: Long) {
        if (to > elapsed) {
            elapsed = to
            clock.now = wall(elapsed)
        }
        os.fireDue()
    }

    private fun exponential(mean: Long): Long = (-Math.log(1 - random.nextDouble()) * mean).toLong().coerceAtLeast(1)

    private fun problem(what: String) {
        problems += "${time(elapsed)} $what"
        note("!! $what")
    }

    private fun note(line: String) {
        lines.addLast("${time(elapsed)} $line")
        if (lines.size > TRACE) lines.removeFirst()
    }

    fun trace(): String = lines.joinToString("\n")

    fun summary(): String = "passes ${runs.size}, rings $ringsStarted, faults ${faults.size}, refusals ${os.refusals}, processes $processes"

    fun close() = db.close()

    private fun short(id: String) = id.takeLast(10)

    private fun time(e: Long): String = FORMAT.format(wall(e))

    private fun wall(at: Instant): String = FORMAT.format(at)

    private fun pct(p: Double) = "${(p * 100).toInt()}%"

    companion object {
        /** Monday 2026-12-21 06:30 in Seoul. */
        val BASE: Instant = Instant.parse("2026-12-20T21:30:00Z")
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
        val END = minutes(130)
        const val HOUR = 3_600_000L

        // What ADR 0038 promises, written here and not read from the alarm core: a change there is a change of what it
        // promises, and the model holds it to these.
        /** AOSP `min_futurity`: how long after it took a request AlarmManager lets an alarm asked closer than that come. */
        const val MIN_FUTURITY = 5_000L
        /** How long past the latest it comes AlarmManager and the process may take with a trigger ([AlarmEngine.SLACK]). */
        const val SLACK = 5_000L
        /** How long after its moment a recheck's pass may take to reach an occurrence ([AlarmEngine.RECHECK_LAG]). */
        const val RECHECK_LAG = 5_000L
        /** The deadline guard: how long before the end a late or resumed ring may still be asked over one there. */
        const val GUARD = MIN_FUTURITY + SLACK
        /** WorkManager's period of the periodic reconcile (ADR 0040 decision 2). */
        const val PERIOD = 15 * 60_000L
        /** The periodic reconcile's cause (`ReconcileWorker.CAUSE`). */
        const val PERIODIC = "PERIODIC"
        /** Why a trigger rings nothing once the ring it was for is over as it is handled (`AlarmEngine.RING_OVER`). */
        const val RING_OVER = "RING_OVER"

        /** How often a moment's window gets someone opening the app seconds before it ends. */
        const val NEAR_END_ODDS = 0.2
        /** How often a run closes the app from before a moment until seconds before its window ends. */
        const val CLOSED_ODDS = 0.8
        /** How often a ring that starts gets its process ending seconds before its deadline. */
        const val NEAR_CUT_ODDS = 0.2
        /** How often the trigger asked in such an episode goes with a process that ends before recording it. */
        const val EPISODE_DIES = 0.7
        /** How often the device is busy over the last seconds of a moment's window. */
        const val BUSY_NEAR_END_ODDS = 0.5
        /** How often the device is busy as the app starts again after a trigger in an episode went with its process. */
        const val BUSY_RESTART_ODDS = 0.8
        /** How often the device is busy as the app starts again after its process ended near a ring's deadline. */
        const val BUSY_CUT_ODDS = 0.6
        /** How often an alarm asked near the end of what it rings gets its process ending, and a pass beginning, before it comes. */
        const val PASS_BEFORE_TRIGGER_ODDS = 0.5
        /** How often a run updates the app. */
        const val UPDATE_ODDS = 0.15
        /** How often a run reboots the device. */
        const val REBOOT_ODDS = 0.3
        /** How often a reboot stays locked a while (Direct Boot, ADR 0041). */
        const val LOCKED_ODDS = 0.6
        /** How often a reboot finds the copy a pass wrote broken (ADR 0041). */
        const val BROKEN_ODDS = 0.2
        /** How often, at most, a write or a read of the copy fails on its own in a run that has such faults (ADR 0041). */
        const val COPY_FAULT_ODDS = 0.08
        /** How often a run has the copy's store failing a while. */
        const val COPY_FAULT_RUN_ODDS = 0.6
        /** How often a reboot that stays locked cannot read the copy for a while. */
        const val UNREAD_AT_BOOT_ODDS = 0.3
        /** How often, at the unlock, the reads of the copy not merged yet fail a while (2-2b-2 third review). */
        const val UNREAD_AT_UNLOCK_ODDS = 0.4
        /**
         * How soon after its store stops failing a copy it did not take is written again (ADR 0041: a pass 5 seconds after, then
         * as long after as it failed, at most a minute apart, and the pass's own time).
         */
        const val RETRY_BOUND = 120_000L
        /** JobScheduler's first backoff for a job that asks to run again. */
        const val JOB_BACKOFF = 30_000L
        /** The alarm core's failure for a copy not read (`CopyUnreadable`). */
        const val UNREAD = "CopyUnreadable"

        /** The engine's events counted in [paths], by their `why`. */
        val COUNTED = setOf(
            "REARM", "KEPT_DUE", "KEPT_REFUSED", "KEPT_DELIVERED", "ARM_FAILED", "OCCURRENCE_MISSED", "RING_TIMED_OUT", "DEFERRED",
            "LEFT_TO_TRIGGER", "TRIGGER_NO_RING", "TRIGGER_ALREADY_RINGING", RING_OVER,
        )

        /** Events that tell the alarm core failed: none should come in this model. */
        val FAILURES = setOf("TRIGGER_FAILED", "RING_ACTION_FAILED", "RING_TIMEOUT_FAILED", "RECONCILE_FAILED")

        /** How near the end of a window a hold-up of the broadcast queue may end for a miss to be its (handling the trigger). */
        const val HELD_REACH = 2_000L
        val TRACE = System.getenv("LARMU_MODEL_TRACE")?.toIntOrNull() ?: 400
        /** Bit 0 Monday … bit 6 Sunday. */
        const val EVERY_DAY = 0b111_1111
        val RECONCILED_FIELDS = setOf("cause", "armed", "disarmed", "failed", "deferred", "recheckAt")
        val FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(SEOUL)

        fun minutes(m: Int) = m * 60_000L

        fun wall(elapsed: Long): Instant = BASE.plusMillis(elapsed)

        fun elapsedOf(at: Instant): Long = Duration.between(BASE, at).toMillis()
    }
}

/** The process ended: what its coroutine would do next is not done. An [Error], so nothing the app catches takes it for a failure. */
private class ModelProcessEnded(message: String) : Error(message)
