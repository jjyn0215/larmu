package app.larmu.core.alarm

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.alarm.ring.ActiveRings
import app.larmu.core.alarm.ring.Ring
import app.larmu.core.alarm.ring.RingAction
import app.larmu.core.alarm.ring.RingController
import app.larmu.core.data.LedgerStore
import app.larmu.core.data.Reservation
import app.larmu.core.data.RingMode
import app.larmu.core.data.RoomAlarmRepository
import app.larmu.core.data.RoomLedgerStore
import app.larmu.core.data.TriggerKind
import app.larmu.core.data.db.AlarmEntity
import app.larmu.core.data.db.LarmuDatabase
import app.larmu.core.data.db.ScheduleVersionEntity
import app.larmu.core.logic.AlarmRules
import app.larmu.core.logic.sound.AlarmSounds
import dagger.Lazy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.PriorityQueue
import java.util.Random
import java.util.UUID

/**
 * The alarm core against a model of AlarmManager, the app's process and the person, at random moments (ADR 0038 decision
 * 10): what it promises of its reservations holds whenever a pass, a request, a trigger, an answer or a fault comes.
 *
 * AlarmManager ([World.ModelOs]) puts an alarm asked closer than 5 seconds that far after it took the request (AOSP
 * `min_futurity`, from the moment it took it, which comes after the call began), gives an inexact alarm asked ahead its
 * window (three quarters of the time ahead, at most an hour), lets an alarm come a moment after that, now and then seconds,
 * now and then longer than [AlarmEngine.SLACK], refuses any request beyond its limit (a replacement too, before it removes
 * anything), lets an alarm go when it comes and the PendingIntent later or never, tells the next alarm clock of any app, and
 * drops the alarms at a force-stop (the PendingIntents too from Android 15) and a reboot. A request takes time, now and then
 * seconds, and so do reading and writing the ledger: a pass asks AlarmManager only once it wrote the occurrence, now and then
 * seconds after it judged it. For a while before some windows end, or as the app starts again after a trigger went with its
 * process near the end, the device is busy: every write takes seconds, and alarms come seconds late (the reviewer's case of
 * the fifth review). The process handles one broadcast at a time, now and then held back seconds behind other apps' (older
 * releases send the background broadcasts of every app down one queue), reconciles a second after a trigger or an answer
 * ([Reconciles.QUIET_MS]) and when a pass asks for a recheck, and ends at any time: idle, while a pass asks (before or after
 * AlarmManager took the request), as it takes a trigger (before its transaction commits, or after it and before the ring
 * rings). Someone opens the app now and then, within seconds or a few minutes of a process ending, and now and then a few
 * seconds before a late ring window ends. Some runs close the app from before a moment until seconds before its window ends,
 * or end the process seconds before a ring's deadline, and the trigger asked then likely goes with a process that ends before
 * recording it, opened again within seconds (the reviewer's case of the fourth review). A ring is snoozed, dismissed or left
 * to run out.
 *
 * What is checked, for every run:
 * - No double ring: a due moment (an occurrence's, a snooze's end) starts one ring at most, inside its late ring window, and
 *   nothing starts a ring of an occurrence that rings in the process already; a ring resumed is one cut short.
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
 *   as it asks, once it wrote the ledger), or
 *   AlarmManager and the process took longer than [AlarmEngine.SLACK] with an alarm clock that was to ring it, or the last
 *   such pass left it for a recheck in time ([AlarmEngine.RECHECK_LAG] before the guard) whose pass took longer than that, or
 *   the broadcast queue held ours back over that end.
 * - Within the budget: AlarmManager refuses nothing while it has room for the budget.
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
                runBlocking { world.run() }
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
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LarmuDatabase::class.java).build()
    private val repository = RoomAlarmRepository(Lazy { db })
    private val records = RoomLedgerStore(Lazy { db })
    private val ledger = SlowLedger(records)
    /** The reservations as the pass running found them. */
    private var recordsAtPass: Map<String, Reservation> = emptyMap()
    /** Whether the pass running is the first of its process with the sentinel gone: it asks everything anew. */
    private var anewAtPass = false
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

    /** How often a path the checks lean on was gone through: the engine's decisions and the model's faults. */
    val paths = sortedMapOf<String, Int>()

    private fun went(path: String) {
        paths.merge(path, 1, Int::plus)
    }

    private val log = object : EngineLog {
        override fun event(name: String, vararg fields: Pair<String, Any?>) {
            if (name in COUNTED) went(listOfNotNull(name, fields.firstOrNull { it.first == "why" }?.second).joinToString(" "))
            if (name != "RECONCILED" && name != "DELIVERED") note("  $name " + fields.filter { it.second != null }.joinToString(" ") { "${it.first}=${it.second}" })
            else if (name == "RECONCILED") note("  $name " + fields.filter { it.first in RECONCILED_FIELDS }.joinToString(" ") { "${it.first}=${it.second}" })
        }
    }

    private class Event(val at: Long, val seq: Long, val process: Int?, val what: String, val run: suspend () -> Unit)

    /** Passes so far: what a pass asked and could not record before its process ended is told by none. */
    private var passNo = 0

    private val events = PriorityQueue(compareBy<Event>({ it.at }, { it.seq }))
    private var seq = 0L

    private fun at(at: Long, what: String, process: Int? = null, run: suspend () -> Unit) {
        events += Event(at, seq++, process, what, run)
    }

    // ---- The occurrences, as the model expects them to ring.

    private class Due(val at: Instant) {
        var rang = false
    }

    private class Cut(val at: Long, val deadline: Instant)

    private class Occ(val id: String, val dues: MutableList<Due>) {
        /** A ring of it cut short (its process ended while it rang, or before it rang): to be rung again. */
        var cut: Cut? = null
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
        var recheckAt: Long? = null
        /** When it first asked an alarm clock of an occurrence. */
        val asked = mutableMapOf<String, Long>()
        /** When it began to write an occurrence to the ledger, which it does before it asks for it: when it judged it. */
        val writing = mutableMapOf<String, Long>()
        /** When it last looked at whether AlarmManager holds an alarm of an occurrence. */
        val looked = mutableMapOf<String, Long>()

        /**
         * When it judged [o] by the deadline guard: as it asked its alarm clock, or as it last looked at its alarms (the guard
         * reads the clock as it finds a PendingIntent there, right before asking, once the ledger is written; nothing goes by
         * between that and asking in this model), or at its end.
         */
        fun at(o: String): Long = asked[o] ?: looked[o] ?: end
    }

    private val runs = mutableListOf<PassRun>()
    /** The pass running; null: none. */
    private var running: PassRun? = null
    private var revokedAt: Long? = null

    // ---- The process.

    private inner class Process(val id: Int) {
        val rings = ActiveRings()
        val engine = AlarmEngine(repository, ledger, os, clock, log, config.budget, rings, Rechecks { recheck(this, it) })
        var passWaiting = false
        var recheckAt: Instant? = null
        var passes = 0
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

    // ---- AlarmManager and JobScheduler.

    private class Broadcast(val id: String, val alarm: OsAlarm, val at: Instant, val sent: ModelOs.Pending)

    private val broadcasts = ArrayDeque<Broadcast>()
    private var delivering = false

    private inner class ModelOs : OsAlarms {
        /**
         * [due]: when AlarmManager lets it go by its own reckoning (its moment, [MIN_FUTURITY] after it took the request, an
         * inexact alarm's window); [fireAt]: when it comes, a moment later, now and then seconds, now and then longer than
         * [SLACK]. [askedFrom]: when the call that asked it began; it was taken as it returned.
         */
        inner class Pending(val id: String, val alarm: OsAlarm, val kind: TriggerKind, val at: Instant, val due: Long, val askedFrom: Long) {
            val took = elapsed
            val fireAt = due + delay(due)
            val askedIn = passNo
            /** Asked by a process that ended before it recorded the request: nothing tells of it. */
            var orphan = false
            /** When it was replaced, cancelled or dropped before it came; null: it came, or is still to come. */
            var displacedAt: Long? = null
            /** When its broadcast was over: handled, gone with a process that ended taking it, or dropped. */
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

        override fun exactAllowed() = exact

        override fun exactRevocable() = config.revocable

        override fun bootCount() = boot

        override fun arm(alarm: OsAlarm, occurrenceId: String, alarmId: String, kind: TriggerKind, at: Instant): Asked {
            val from = elapsed
            if (alarm == OsAlarm.ALARM_CLOCK) running?.asked?.putIfAbsent(occurrenceId, from)
            if (random.nextDouble() < dieAsking / 2) ends(occurrenceId, "before AlarmManager took ${alarm.name} ${short(occurrenceId)}")
            spend(if (random.nextDouble() < 0.08) 1_000L + random.nextInt(2_500) else 1L + random.nextInt(60))
            if (alarm == OsAlarm.ALARM_CLOCK && !exact) return Asked.NOT_ALLOWED
            val key = occurrenceId to alarm
            if (pending.size >= config.cap) {
                refusals++
                note("  (AlarmManager refuses ${alarm.name} $occurrenceId)")
                return Asked.REFUSED
            }
            val next = Pending(occurrenceId, alarm, kind, at, due(alarm, at), from)
            all += next
            pending.put(key, next)?.let { displaced(it, next) }
            if (broadcasts.any { it.id == occurrenceId }) went("model: asked while a trigger of it waits")
            note("  (AlarmManager takes ${alarm.name} ${short(occurrenceId)} $kind ${wall(at)}: comes ${time(next.fireAt)})")
            // A PendingIntent made for the request tells of it; one held is updated once the request is taken.
            intents.putIfAbsent(key, at)
            if (random.nextDouble() < dieAsking / 2) ends(occurrenceId, "after AlarmManager took ${alarm.name} ${short(occurrenceId)}")
            intents[key] = at
            return Asked.SET
        }

        /** The process ends while it asks for [occurrenceId]: what this pass asked for it is recorded nowhere. */
        private fun ends(occurrenceId: String, why: String): Nothing {
            pending.values.filter { it.id == occurrenceId && it.askedIn == passNo }.forEach { it.orphan = true }
            throw ModelProcessEnded(why)
        }

        /**
         * How late AlarmManager lets an alarm due at [due] come, its own timing: mostly a moment, now and then seconds, now and
         * then longer than [SLACK] (the alarm core then takes it for come and asks it again, a few seconds later); seconds
         * while the device is busy ([busy]: what holds the ledger back holds the system back too).
         */
        private fun delay(due: Long): Long {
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
            running?.looked?.put(occurrenceId, elapsed)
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
                broadcasts += Broadcast(next.id, next.alarm, told, next)
                // The PendingIntent outlives the alarm, a moment or a long while.
                val linger = if (random.nextBoolean()) random.nextInt(2_000).toLong() else 2_000L + random.nextInt(20 * 60_000)
                at(elapsed + linger, "the system lets the PendingIntent of ${next.alarm.name} ${short(next.id)} go") {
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

    /**
     * Reading and writing the ledger take time: a pass reaches AlarmManager a while after it began, and asks for an occurrence
     * a while after it judged it (it writes the occurrence first). The writes a pass makes; a trigger's and an answer's take
     * their time with the handling ([deliver]).
     */
    private inner class SlowLedger(private val ledger: LedgerStore) : LedgerStore by ledger {
        override suspend fun reservations(): List<Reservation> = ledger.reservations().also {
            spend(if (random.nextDouble() < 0.1) 1_000L + random.nextInt(3_000) else random.nextInt(300).toLong())
        }

        override suspend fun ensure(occurrenceId: String, alarmId: String, scheduleVersion: Long, plannedAt: Instant, at: Instant) {
            running?.writing?.putIfAbsent(occurrenceId, elapsed)
            ledger.ensure(occurrenceId, alarmId, scheduleVersion, plannedAt, at)
            wrote()
        }

        override suspend fun cancel(occurrenceId: String, reason: String, at: Instant) = ledger.cancel(occurrenceId, reason, at).also { wrote() }

        override suspend fun finalize(occurrenceId: String, at: Instant) = ledger.finalize(occurrenceId, at).also { wrote() }

        override suspend fun putReservation(reservation: Reservation) = ledger.putReservation(reservation).also { wrote() }

        override suspend fun dropReservation(occurrenceId: String) = ledger.dropReservation(occurrenceId).also { wrote() }

        override suspend fun setSentinelBoot(boot: Int?) = ledger.setSentinelBoot(boot).also { wrote() }

        /** Mostly a moment, now and then seconds, longer than [SLACK] too; seconds every time while the device is busy ([busy]). */
        private fun wrote() {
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
    }

    // ---- The run.

    suspend fun run() {
        setUp()
        while (true) {
            val next = events.peek()
            val fire = os.nextFire()
            if (fire != null && fire <= END && (next == null || fire <= next.at)) {
                advance(fire)
                continue
            }
            if (next == null || next.at > END) break
            events.poll()
            advance(next.at)
            if (next.process != null && process?.id != next.process) continue
            if (elapsed < downUntil) continue
            note(next.what)
            next.run()
        }
        finish()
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
        note("alarms at ${times.joinToString()}; dying handling ${pct(dieHandling)}, after the commit ${pct(dieAfterCommit)}, asking ${pct(dieAsking)}; android 15 $android15")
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
        if (random.nextDouble() < 0.25) at(minutes(random.nextInt(90)), "force-stop") { forceStop() }
        if (random.nextDouble() < 0.2) at(minutes(random.nextInt(90)), "reboot") { reboot() }
        if (config.revocable && random.nextDouble() < 0.3) at(minutes(random.nextInt(90)), "the exact permission is taken back") { revoke() }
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

    private suspend fun open(cause: String) {
        if (elapsed < closedUntil) return note("  (the app stays closed)")
        stopped = false
        pass(live(), cause)
        deliverSoon()
    }

    private suspend fun pass(p: Process, cause: String) {
        val run = PassRun(elapsed)
        runs += run
        running = run
        passNo++
        recordsAtPass = records.reservations().associateBy { it.occurrenceId }
        anewAtPass = p.passes++ == 0 && !os.sentinel
        try {
            run.recheckAt = p.engine.reconcileAll(cause).recheckAt?.let(::elapsedOf)
        } catch (ended: ModelProcessEnded) {
            note("  the process ends in a pass: ${ended.message}")
            running = null
            kill("in a pass")
        } finally {
            run.end = elapsed
            running = null
        }
    }

    private fun request(p: Process, cause: String) {
        if (p.passWaiting) return
        p.passWaiting = true
        at(elapsed + Reconciles.QUIET_MS, "reconcile ($cause)", p.id) {
            p.passWaiting = false
            pass(p, cause)
        }
    }

    /** What [Reconciles] does with a recheck a pass asks for: the earliest waits, and asks for a reconcile when it comes. */
    private fun recheck(p: Process, moment: Instant) {
        val waiting = p.recheckAt
        if (waiting != null && !moment.isBefore(waiting)) return
        p.recheckAt = moment
        at(elapsed + Duration.between(clock.instant(), moment).toMillis().coerceAtLeast(0), "recheck ${wall(moment)}", p.id) {
            if (p.recheckAt == moment) {
                p.recheckAt = null
                went("model: recheck")
                request(p, "RECHECK")
            }
        }
    }

    private fun deliverSoon() {
        if (delivering || broadcasts.isEmpty() || stopped) return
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
        at(elapsed + wait, "deliver") { deliver() }
    }

    private suspend fun deliver() {
        delivering = false
        if (stopped) return
        val b = broadcasts.removeFirstOrNull() ?: return
        val p = live()
        note("  receiver: ${b.alarm.name} ${short(b.id)} telling ${wall(b.at)}")
        b.sent.over = elapsed
        val episode = dying.remove(b.id) && random.nextDouble() < EPISODE_DIES
        if (episode || random.nextDouble() < dieHandling) {
            // Before its transaction commits: nothing of it is recorded, and the broadcast is over.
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
            deliverSoon()
            return
        }
        val outcome = p.engine.onTrigger(DeliveredTrigger(b.id, b.at))
        spend(if (random.nextDouble() < 0.05) 1_000L + random.nextInt(2_000) else 5L + random.nextInt(200))
        note("  → $outcome".take(160))
        if (outcome is TriggerOutcome.Start) {
            if (random.nextDouble() < dieAfterCommit) {
                // The ring is recorded and never rang.
                occurrences[outcome.ring.occurrenceId]?.let { occ -> if (!outcome.ring.resumed) admit(occ, outcome.ring) }
                occurrences[outcome.ring.occurrenceId]?.cut = Cut(elapsed, outcome.ring.until)
                went("model: ring cut before it rang")
                kill("after the ring was recorded")
                deliverSoon()
                return
            }
            started(p, outcome.ring)
        }
        request(p, "TRIGGER")
        deliverSoon()
    }

    private fun started(p: Process, ring: Ring) {
        val o = ring.occurrenceId
        val occ = occurrences[o] ?: return problem("a ring of an occurrence the model does not know: $o")
        if (p.rings[o] != null) problem("${short(o)} started a ring while it rings in this process")
        if (ring.resumed) {
            went("model: ring resumed")
            if (occ.cut == null) problem("${short(o)} resumed a ring nothing cut short")
            occ.cut = null
        } else {
            admit(occ, ring)
        }
        ringsStarted++
        p.rings.put(ring)
        val answerIn = 3_000L + random.nextInt(11 * 60_000)
        val roll = random.nextDouble()
        val action = when {
            roll < 0.45 -> RingAction.DISMISS
            roll < 0.8 -> RingAction.SNOOZE
            else -> null
        }
        val answerAt = elapsed + answerIn
        if (action != null && answerAt < elapsedOf(ring.until)) {
            at(answerAt, "the person answers ${short(o)}: $action", p.id) { answer(p, ring, action) }
        }
        at(elapsedOf(ring.until), "the ring of ${short(o)} runs out", p.id) { timeout(p, ring) }
        if (random.nextDouble() < NEAR_CUT_ODDS) {
            // The process ends seconds before the ring's deadline: the ring resumed then likely goes with the next one too.
            val cutAt = elapsedOf(ring.until) - (12_000L + random.nextInt(28_000))
            if (cutAt > elapsed) at(cutAt, "the process ends near the deadline of the ring of ${short(o)}", p.id) {
                if (p.rings.isActive(o, ring.cycleId)) {
                    went("model: ring cut near its deadline")
                    dying += o
                    quickNext = 3_000L
                    kill("near the deadline of a ring")
                }
            }
        }
    }

    /** A new ring (not resumed) of [occ]: inside the window of a due moment that has not rung. */
    private fun admit(occ: Occ, ring: Ring) {
        val now = ring.startedAt
        val due = occ.dues.lastOrNull { !it.at.isAfter(now) && !now.isAfter(it.at.plus(AlarmRules.LATE_RING_WINDOW)) }
        when {
            due == null -> problem("${short(occ.id)} rang at ${wall(now)}, outside every due window")
            due.rang -> problem("${short(occ.id)} rang twice for ${wall(due.at)}")
            else -> due.rang = true
        }
    }

    private suspend fun answer(p: Process, ring: Ring, action: RingAction) {
        if (!p.rings.isActive(ring.occurrenceId, ring.cycleId)) return
        val outcome = p.engine.act(ring.occurrenceId, ring.cycleId, action)
        note("  → $outcome")
        when (outcome) {
            is ActOutcome.Applied -> {
                p.rings.remove(ring.occurrenceId, ring.cycleId)
                outcome.snoozeUntil?.let { until ->
                    occurrences[ring.occurrenceId]?.dues?.add(Due(until))
                    nearTheEnd(until)
                }
                pass(p, "RING_${action.name}")
            }
            is ActOutcome.Refused -> if (outcome.reason in RingController.ENDS_RING) {
                p.rings.remove(ring.occurrenceId, ring.cycleId)
                request(p, "RING_ACTION")
            } else if (action == RingAction.SNOOZE) {
                at(elapsed + 2_000L + random.nextInt(30_000), "the person dismisses ${short(ring.occurrenceId)}", p.id) { answer(p, ring, RingAction.DISMISS) }
            }
        }
    }

    private suspend fun timeout(p: Process, ring: Ring) {
        if (!p.rings.isActive(ring.occurrenceId, ring.cycleId)) return
        p.engine.timedOut(ring.occurrenceId, ring.cycleId)
        p.rings.remove(ring.occurrenceId, ring.cycleId)
        request(p, "RING_TIMED_OUT")
    }

    private fun kill(why: String) {
        val p = process ?: return
        process = null
        faults += elapsed
        note("  process ${p.id} ends ($why)")
        // A ring past its deadline is over, its timer only not run yet (the process was busy): nothing resumes it.
        p.rings.rings.value.filter { elapsedOf(it.until) > elapsed }.forEach { ring ->
            went("model: ring cut while it rang")
            occurrences[ring.occurrenceId]?.cut = Cut(elapsed, ring.until)
        }
        // Someone or something opens the app again within seconds or a few minutes, and the system starts it for what is queued.
        val quick = quickNext
        quickNext = null
        val reopen = when {
            quick != null -> 300L + random.nextInt((quick - 300).toInt())
            random.nextDouble() < 0.3 -> 300L + random.nextInt(11_700)
            else -> 3_000L + random.nextInt(150_000)
        }
        at(elapsed + reopen, "open the app (after the process ended)") { open("APP_START") }
        deliverSoon()
    }

    private fun forceStop() {
        kill("force-stop")
        os.forceStop()
        dropBroadcasts()
        stopped = true
    }

    /** The broadcasts not yet delivered go with the process. */
    private fun dropBroadcasts() {
        broadcasts.forEach { it.sent.over = elapsed }
        broadcasts.clear()
        delivering = false
    }

    private fun reboot() {
        kill("reboot")
        os.reboot()
        dropBroadcasts()
        stopped = false
        downUntil = elapsed + 20_000L + random.nextInt(70_000)
        at(downUntil + 3_000L + random.nextInt(60_000), "boot") { open("BOOT") }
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
        // The pass may take it for come SLACK past the latest it comes by the record (from the pass's start), or past that
        // latest once a recheck could no longer ask in time (as it judged: when it began to write the occurrence it asked).
        val firesBy = record?.let { elapsedOf(it.firesBy()) }
        val start = running?.start
        val judged = running?.asked?.get(old.id)?.let { running?.writing?.get(old.id) ?: it }
        // A late or resumed ring asked once the deadline guard closed: it might come after the end, the one held in time.
        val pastTheGuard = next != null && (next.kind == TriggerKind.LATE || next.kind == TriggerKind.RESUME) && next.askedFrom + GUARD > need.last
        val takenForCome = firesBy != null && start != null &&
            (start >= firesBy + SLACK || (start >= firesBy && judged != null && judged + RECHECK_LAG + GUARD > need.last))
        val now = newDue?.let(::time) ?: "none"
        when {
            newDue != null && newDue > need.last -> problem("pushed the alarm clock of ${short(old.id)} past the end of its ring ${time(need.last)}: from ${time(old.due)} to $now")
            pastTheGuard -> problem("asked over the alarm clock of ${short(old.id)} due ${time(old.due)} once the deadline guard closed: its ring ends ${time(need.last)}")
            told && near && !takenForCome -> problem("pushed back the alarm clock of ${short(old.id)} its record tells of, due ${time(old.due)}: now $now")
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

    private fun finish() {
        if (config.missesChecked) {
            for (occ in occurrences.values) {
                for (due in occ.dues) {
                    val end = due.at.plus(AlarmRules.LATE_RING_WINDOW)
                    if (due.rang || elapsedOf(end) > END - 60_000) continue
                    if (revokedAt?.let { elapsedOf(due.at) >= it - AlarmEngine.NEAR.toMillis() } == true) continue
                    if (!excused(occ.id, elapsedOf(due.at), elapsedOf(end))) problem("${short(occ.id)} missed ${wall(due.at)} (its window ends ${wall(end)})")
                }
                occ.cut?.let { cut ->
                    if (elapsedOf(cut.deadline) <= END - 60_000 && revokedAt == null && !excused(occ.id, cut.at, elapsedOf(cut.deadline) - 1)) {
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
     * app closed until it is opened again.
     */
    private fun excused(o: String, from: Long, last: Long): Boolean {
        if (held.any { it.first < last && it.last > last - HELD_REACH }) return true
        val fault = (faults.filter { it < last } + closedSpans.filter { it.first < last }.map { minOf(it.last, last - 1) }).maxOrNull() ?: return false
        if (fault < from - 3 * 60_000) return false
        val chance = runs.lastOrNull { it.start > fault && it.at(o) + GUARD <= last } ?: return true
        val slow = os.all.any {
            it.id == o && it.alarm == OsAlarm.ALARM_CLOCK && (it.displacedAt ?: Long.MAX_VALUE) > last && (it.over ?: Long.MAX_VALUE) > fault &&
                (it.over ?: it.fireAt) > last && it.spent() > SLACK
        }
        if (slow) return true
        return chance.recheckAt?.let { it + RECHECK_LAG + GUARD <= last + 2 } == true
    }

    // ---- Time and the trace.

    private fun advance(to: Long) {
        elapsed = maxOf(elapsed, to)
        clock.now = wall(elapsed)
        os.fireDue()
    }

    /** Time the process spends: AlarmManager's own timing goes on meanwhile. */
    private fun spend(millis: Long) {
        elapsed += millis
        clock.now = wall(elapsed)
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

        /** The engine's events counted in [paths], by their `why`. */
        val COUNTED = setOf("REARM", "KEPT_DUE", "KEPT_REFUSED", "KEPT_DELIVERED", "ARM_FAILED", "OCCURRENCE_MISSED", "RING_TIMED_OUT", "DEFERRED")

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

private class ModelProcessEnded(message: String) : RuntimeException(message)
