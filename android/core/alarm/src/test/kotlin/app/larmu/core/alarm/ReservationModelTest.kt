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
 * window (three quarters of the time ahead, at most an hour), refuses any request beyond its limit (a replacement too, before
 * it removes anything), lets an alarm go when it comes and the PendingIntent later or never, tells the next alarm clock of
 * any app, and drops the alarms at a force-stop (the PendingIntents too from Android 15) and a reboot. A request takes time,
 * now and then seconds, and so does reading the ledger. The process handles one broadcast at a time, now and then held back
 * seconds behind other apps' (older releases send the background broadcasts of every app down one queue), reconciles a second
 * after a trigger or an answer ([Reconciles.QUIET_MS]) and when a pass asks for a recheck, and ends at any time: idle, while
 * a pass asks (before or after AlarmManager took the request), as it takes a trigger (before its transaction commits, or
 * after it and before the ring rings). Someone opens the app now and then, and within a few minutes of a process ending (the
 * fairness the checks of a ring missed lean on). A ring is snoozed, dismissed or left to run out.
 *
 * What is checked, for every run:
 * - No double ring: a due moment (an occurrence's, a snooze's end) starts one ring at most, inside its late ring window, and
 *   nothing starts a ring of an occurrence that rings in the process already; a ring resumed is one cut short.
 * - No live alarm clock pushed back: the alarm core never replaces or cancels an alarm clock AlarmManager still holds, about
 *   to come within [AlarmEngine.NEAR], whose trigger would ring a ring that is due, for one that comes later or not at all
 *   (one it asked for and could not record before the process ended aside: nothing tells of it).
 * - No ring missed (alarm clocks): every due moment rings inside its window, and a ring cut short rings again before its
 *   deadline, unless after the last fault before the window's end the first pass came within [MARGIN] of that end or later,
 *   or the broadcast queue held ours back over that end.
 * - Within the budget: AlarmManager refuses nothing while it has room for the budget.
 *
 * Run more seeds with `LARMU_MODEL_SEEDS=<count>`, one with `LARMU_MODEL_SEED=<seed>` (its trace is printed when it fails).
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
        for (seed in seeds) {
            val world = World(seed, config)
            try {
                runBlocking { world.run() }
            } finally {
                world.close()
            }
            if (world.problems.isNotEmpty()) {
                fail("${config.name} seed $seed (LARMU_MODEL_SEED=$seed):\n" + world.problems.joinToString("\n") + "\n--- trace (last lines)\n" + world.trace())
            }
            rings += world.ringsStarted
            world.paths.forEach { (path, n) -> paths.merge(path, n, Int::plus) }
            if (System.getenv("LARMU_MODEL_TRACE") != null) println("${config.name} seed $seed: ${world.summary()}\n${world.trace()}")
        }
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

    /** When the broadcast queue held ours back: what it held could not ring sooner. */
    private val held = mutableListOf<LongRange>()
    private val passStarts = mutableListOf<Long>()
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

    private class Broadcast(val id: String, val alarm: OsAlarm, val at: Instant)

    private val broadcasts = ArrayDeque<Broadcast>()
    private var delivering = false

    private inner class ModelOs : OsAlarms {
        /**
         * [due]: when AlarmManager lets it go by its own reckoning (its moment, [AlarmEngine.FUTURITY] after it took the
         * request, an inexact alarm's window); [fireAt]: when it comes, up to a few seconds later (within [AlarmEngine.SLACK]).
         */
        inner class Pending(val id: String, val alarm: OsAlarm, val kind: TriggerKind, val at: Instant, val due: Long) {
            val fireAt = due + delay()
            val askedIn = passNo
            /** Asked by a process that ended before it recorded the request: nothing tells of it. */
            var orphan = false
        }

        val pending = linkedMapOf<Pair<String, OsAlarm>, Pending>()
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
            if (random.nextDouble() < dieAsking / 2) ends(occurrenceId, "before AlarmManager took ${alarm.name} ${short(occurrenceId)}")
            spend(if (random.nextDouble() < 0.08) 1_000L + random.nextInt(2_500) else 1L + random.nextInt(60))
            if (alarm == OsAlarm.ALARM_CLOCK && !exact) return Asked.NOT_ALLOWED
            val key = occurrenceId to alarm
            if (pending.size >= config.cap) {
                refusals++
                note("  (AlarmManager refuses ${alarm.name} $occurrenceId)")
                return Asked.REFUSED
            }
            val next = Pending(occurrenceId, alarm, kind, at, due(alarm, at))
            pending.put(key, next)?.let { displaced(it, next.due) }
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

        /** How late AlarmManager lets an alarm come, its own timing: mostly a moment, now and then seconds. */
        private fun delay(): Long {
            val roll = random.nextDouble()
            return when {
                roll < 0.7 -> random.nextInt(100).toLong()
                roll < 0.95 -> 100L + random.nextInt(1_400)
                else -> 1_500L + random.nextInt(3_000)
            }
        }

        private fun due(alarm: OsAlarm, at: Instant): Long {
            val nominal = elapsedOf(at)
            val earliest = maxOf(nominal, elapsed + AlarmEngine.FUTURITY.toMillis())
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

        override fun isArmed(alarm: OsAlarm, occurrenceId: String) = (occurrenceId to alarm) in intents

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
                broadcasts += Broadcast(next.id, next.alarm, told)
                // The PendingIntent outlives the alarm, a moment or a long while.
                val linger = if (random.nextBoolean()) random.nextInt(2_000).toLong() else 2_000L + random.nextInt(20 * 60_000)
                at(elapsed + linger, "the system lets the PendingIntent of ${next.alarm.name} ${short(next.id)} go") {
                    if (key !in pending) intents.remove(key)
                }
                deliverSoon()
            }
        }

        fun forceStop() {
            pending.clear()
            sentinel = false
            if (android15) intents.clear()
        }

        fun reboot() {
            pending.clear()
            intents.clear()
            sentinel = false
            boot++
        }

        /** API 31–32: the exact permission is taken back, and AlarmManager lets the app's exact alarms go. */
        fun revoke() {
            exact = false
            pending.keys.filter { it.second == OsAlarm.ALARM_CLOCK }.forEach { pending.remove(it) }
        }
    }

    /** Reading the ledger takes time: a pass reaches AlarmManager a while after it began. */
    private inner class SlowLedger(private val ledger: LedgerStore) : LedgerStore by ledger {
        override suspend fun reservations(): List<Reservation> = ledger.reservations().also {
            spend(if (random.nextDouble() < 0.1) 1_000L + random.nextInt(3_000) else random.nextInt(300).toLong())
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

    private suspend fun open(cause: String) {
        stopped = false
        pass(live(), cause)
        deliverSoon()
    }

    private suspend fun pass(p: Process, cause: String) {
        passStarts += elapsed
        passNo++
        recordsAtPass = records.reservations().associateBy { it.occurrenceId }
        anewAtPass = p.passes++ == 0 && !os.sentinel
        try {
            p.engine.reconcileAll(cause)
        } catch (ended: ModelProcessEnded) {
            note("  the process ends in a pass: ${ended.message}")
            kill("in a pass")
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
        if (random.nextDouble() < dieHandling) {
            // Before its transaction commits: nothing of it is recorded, and the broadcast is over.
            went("model: trigger rolled back")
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
                outcome.snoozeUntil?.let { until -> occurrences[ring.occurrenceId]?.dues?.add(Due(until)) }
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
        p.rings.rings.value.forEach { ring ->
            went("model: ring cut while it rang")
            occurrences[ring.occurrenceId]?.cut = Cut(elapsed, ring.until)
        }
        // Someone or something opens the app again within a few minutes, and the system starts it for what is queued.
        at(elapsed + 3_000L + random.nextInt(150_000), "open the app (after the process ended)") { open("APP_START") }
        deliverSoon()
    }

    private fun forceStop() {
        kill("force-stop")
        os.forceStop()
        broadcasts.clear()
        delivering = false
        stopped = true
    }

    private fun reboot() {
        kill("reboot")
        os.reboot()
        broadcasts.clear()
        delivering = false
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
     * An alarm clock AlarmManager held is taken out or put later ([newFireAt]; null: none), while its trigger would start or
     * resume a ring the model waits for. Wrong when the record the pass found tells of it (of this boot, its trigger not come,
     * that moment) and it was to come within [AlarmEngine.NEAR]: nothing proved it gone. One the record does not tell of may be
     * put later, but never past the end of the ring it is for, and not taken out within [AlarmEngine.NEAR]: one asked by a
     * process that ended before recording it, a second one asked while the first was on its way (the record took the first's
     * delivery), any after a force-stop until a pass has asked everything again (the sentinel tells only that one came).
     */
    private fun displaced(old: ModelOs.Pending, newFireAt: Long?) {
        if (old.alarm != OsAlarm.ALARM_CLOCK) return
        if (newFireAt != null && newFireAt <= old.due) return
        val end = needEnd(old.id, wall(old.due)) ?: return
        val near = old.due - elapsed <= AlarmEngine.NEAR.toMillis()
        val record = recordsAtPass[old.id]
        val told = !old.orphan && !anewAtPass && record != null && record.deliveredAt == null && record.bootCount == os.boot &&
            record.api.alarmClock && record.triggerAt == old.at
        val now = newFireAt?.let(::time) ?: "none"
        when {
            told && near -> problem("pushed back the alarm clock of ${short(old.id)} its record tells of, due ${time(old.due)}: now $now")
            newFireAt != null && newFireAt > elapsedOf(end) -> problem("pushed the alarm clock of ${short(old.id)} past the end of its ring ${wall(end)}: from ${time(old.due)} to $now")
            newFireAt == null && near -> problem("took out the alarm clock of ${short(old.id)} due ${time(old.due)}")
        }
    }

    /** The end of the ring a trigger of [o] at [at] would start or resume, one the model waits for; null: none. */
    private fun needEnd(o: String, at: Instant): Instant? {
        val occ = occurrences[o] ?: return null
        occ.cut?.let { if (at.isBefore(it.deadline) && process?.rings?.get(o) == null) return it.deadline }
        return occ.dues.firstOrNull { !it.rang && !at.isBefore(it.at) && !at.isAfter(it.at.plus(AlarmRules.LATE_RING_WINDOW)) }?.at?.plus(AlarmRules.LATE_RING_WINDOW)
    }

    private fun finish() {
        if (config.missesChecked) {
            for (occ in occurrences.values) {
                for (due in occ.dues) {
                    val end = due.at.plus(AlarmRules.LATE_RING_WINDOW)
                    if (due.rang || elapsedOf(end) > END - 60_000) continue
                    if (revokedAt?.let { elapsedOf(due.at) >= it - AlarmEngine.NEAR.toMillis() } == true) continue
                    if (!excused(elapsedOf(due.at), elapsedOf(end))) problem("${short(occ.id)} missed ${wall(due.at)} (its window ends ${wall(end)})")
                }
                occ.cut?.let { cut ->
                    if (elapsedOf(cut.deadline) <= END - 60_000 && revokedAt == null && !excused(cut.at, elapsedOf(cut.deadline))) {
                        problem("${short(occ.id)}: the ring cut short ${time(cut.at)} did not ring again before ${wall(cut.deadline)}")
                    }
                }
            }
        }
        if (config.refusalsChecked && os.refusals > 0) problem("AlarmManager refused ${os.refusals} requests within the budget")
    }

    /** A ring due in [from]..[end] may be missed when after the last fault before [end] no pass came before [MARGIN] of it. */
    private fun excused(from: Long, end: Long): Boolean {
        // The broadcast queue held ours back over the end: what was to ring it came too late, whatever was asked.
        if (held.any { it.first < end && it.last > end - HELD_REACH }) return true
        val last = faults.lastOrNull { it < end } ?: return false
        if (last < from - 3 * 60_000) return false
        val first = passStarts.firstOrNull { it > last } ?: return true
        return first > end - MARGIN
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

    fun summary(): String = "passes ${passStarts.size}, rings $ringsStarted, faults ${faults.size}, refusals ${os.refusals}, processes $processes"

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
        /** How near the end of a window the first pass after a fault may come for a miss to be the fault's. */
        const val MARGIN = 60_000L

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
