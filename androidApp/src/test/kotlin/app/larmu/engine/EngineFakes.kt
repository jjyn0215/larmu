package app.larmu.engine

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.larmu.storage.AlarmDatabase
import app.larmu.storage.LocalLedger
import app.larmu.storage.ReservationApi
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant

class FakeClock(var now: Instant) : Clock {
    override fun now(): Instant = now
}

class FakeEnv(var exact: Boolean = true, var unlocked: Boolean = true, var elapsedMs: Long = 1_000_000, var boot: Int = 7) : EngineEnv {
    override fun exactAlarmAllowed() = exact
    override fun isUserUnlocked() = unlocked
    override fun elapsedRealtimeMs() = elapsedMs
    override fun bootCount() = boot
}

/** AlarmManager stand-in: one reservation per occurrence ID (same PendingIntent identity), cleared by a reboot. */
class FakeOs(private val env: FakeEnv) : OsAlarmPort {
    val armed = linkedMapOf<String, Pair<OsTrigger, ReservationApi>>()
    val history = mutableListOf<String>()

    /** The OS refuses every registration (e.g. a full alarm table): the engine records FAILED. */
    var refuse = false

    override fun arm(trigger: OsTrigger): ReservationApi? {
        if (refuse) return null
        val api = if (env.exact) ReservationApi.ALARM_CLOCK else ReservationApi.ALLOW_WHILE_IDLE
        armed[trigger.occurrenceId] = trigger to api
        history += "arm ${trigger.kind} ${trigger.occurrenceId} ${trigger.at}"
        return api
    }

    override fun disarm(occurrenceId: String) {
        if (armed.remove(occurrenceId) != null) history += "disarm $occurrenceId"
    }

    fun reboot() = armed.clear()
    fun trigger(occurrenceId: String) = armed.getValue(occurrenceId).first
    fun at(occurrenceId: String) = armed[occurrenceId]?.first?.at
}

class FakeRinging(private val env: FakeEnv) : RingingPort {
    val active = linkedMapOf<String, RingRequest>()
    val started = mutableListOf<RingRequest>()
    val stopped = mutableListOf<Pair<String, StopReason>>()
    var beforeStop: ((String) -> Unit)? = null

    override fun start(request: RingRequest): RingStart {
        started += request
        active[request.occurrenceId] = request
        return if (env.exact) RingStart.FOREGROUND_SERVICE else RingStart.LIMITED_NOTIFICATION
    }

    override fun stop(occurrenceId: String, reason: StopReason) {
        if (active.containsKey(occurrenceId)) beforeStop?.invoke(occurrenceId)
        if (active.remove(occurrenceId) != null) stopped += occurrenceId to reason
    }

    override fun isActive(occurrenceId: String, cycleId: String) = active[occurrenceId]?.cycleId == cycleId
    fun processDeath() = active.clear()
}

/** DE file stand-in; [failSaveAt] simulates a crash on the n-th save (1-based) after the call. */
class MemoryDe : DirectBootStore {
    var snapshot = DeSnapshot()
    var saves = 0
    var failSaveAt: Int? = null

    override fun load() = snapshot
    override fun save(snapshot: DeSnapshot) {
        saves++
        if (failSaveAt == saves) throw IllegalStateException("simulated crash on DE save $saves")
        // Round-trip through the real codec so serialization is exercised.
        this.snapshot = DeSnapshot.CODEC.decodeFromString(DeSnapshot.serializer(), DeSnapshot.CODEC.encodeToString(DeSnapshot.serializer(), snapshot))
    }
}

class EngineRig(start: Instant) {
    val clock = FakeClock(start)
    val env = FakeEnv()
    val os = FakeOs(env)
    val ringing = FakeRinging(env)
    val de = MemoryDe()
    val events = mutableListOf<Pair<String, Map<String, Any?>>>()
    val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AlarmDatabase.Schema.create(it) }
    val db = AlarmDatabase(driver)
    val ledger = LocalLedger(db)
    private var ids = 0
    /** Opt-outs from this device (A4): kept across [restart] like app storage. */
    val optOuts = MemoryOptOuts()
    private fun newCore() = EngineCore({ if (env.unlocked) ledger else null }, de, os, ringing, env, clock,
        { "00000000-0000-4000-8000-%012d".format(++ids) }, { name, fields -> events += name to fields }, optOuts)
    var core = newCore()
        private set

    /** The process died and came back: a new engine over the same ledger, DE file, OS alarms and app storage. */
    fun restart() { ringing.processDeath(); core = newCore() }

    fun session() = core.session(ledger)

    /** Real time passes: wall and monotonic clocks advance together. */
    fun advance(d: kotlin.time.Duration) { clock.now += d; env.elapsedMs += d.inWholeMilliseconds }

    /** Someone sets the wall clock: monotonic time does not move. */
    fun setWall(at: Instant) { clock.now = at }

    fun reboot() { os.reboot(); ringing.processDeath(); env.boot += 1; env.elapsedMs = 30_000 }
    fun events(name: String) = events.filter { it.first == name }.map { it.second }
    fun close() = driver.close()
}
