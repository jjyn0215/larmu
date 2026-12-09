package app.larmu.desktop.engine

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.larmu.engine.EngineAccess
import app.larmu.engine.EngineCore
import app.larmu.engine.EngineEnv
import app.larmu.engine.EngineLog
import app.larmu.engine.LocalOptOuts
import app.larmu.engine.RingingPort
import app.larmu.engine.event
import app.larmu.storage.AlarmDatabase
import app.larmu.storage.LocalLedger
import kotlinx.datetime.Clock
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.time.Duration

/**
 * The desktop's engine (plan §2), as Android's EngineHost: one thread owns the ledger and every side effect, so nothing
 * interleaves. The ledger is SQLite through the JVM driver at [ledgerFile] (null: in memory, for tests and `--self-check`).
 * Reservations are [InProcessAlarms] on the [timer]; a clock jump (sleep, a changed clock) reconciles.
 */
class DesktopEngineHost(
    private val ledgerFile: Path?,
    ringing: (DesktopEngineHost) -> RingingPort,
    val env: EngineEnv = DesktopEnv(),
    val clock: Clock = Clock.System,
    val log: EngineLog,
    /** Whether a ledger namespace is the signed-in account's (from the session store), whose rows count as signed in. */
    private val signedIn: (ns: String) -> Boolean = { false },
    monotonicNanos: () -> Long = System::nanoTime,
) : EngineAccess, AutoCloseable {
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "larmu-engine").apply { isDaemon = true } }
    private var driver: JdbcSqliteDriver? = null
    private var opened: LocalLedger? = null

    val timer = WallTimer(clock, monotonicNanos, onJump = { drift -> clockJumped(drift) })
    val alarms = InProcessAlarms(timer) { trigger -> submit { it.onTrigger(trigger.occurrenceId, trigger.kind) } }

    private fun ledger(): LocalLedger = opened ?: run {
        ledgerFile?.let { file ->
            // The user's alone (600, the directory 700): SQLite makes its journal and WAL with the database file's mode, and
            // those left from before are narrowed too.
            app.larmu.desktop.DesktopPaths.privateFile(file)
            for (suffix in listOf("-journal", "-wal", "-shm")) {
                file.resolveSibling("${file.fileName}$suffix").takeIf { Files.exists(it) }?.let { app.larmu.desktop.DesktopPaths.privateFile(it) }
            }
        }
        val url = ledgerFile?.let { "jdbc:sqlite:${it.toAbsolutePath()}" } ?: JdbcSqliteDriver.IN_MEMORY
        val d = JdbcSqliteDriver(url, Properties(), AlarmDatabase.Schema)
        driver = d
        LocalLedger(AlarmDatabase(d)) { ns -> signedIn(ns) }.also { opened = it }
    }

    val core = EngineCore(::ledger, MemoryDirectBoot(), alarms, ringing(this), env, clock, { UUID.randomUUID().toString() }, log, NoLegacyOptOuts)

    /** Runs [block] on the engine thread; an error is logged (and given to [onError]), never thrown at the caller. */
    fun submit(onError: ((Throwable) -> Unit)? = null, done: (() -> Unit)? = null, block: (EngineCore) -> Unit) {
        executor.execute {
            try {
                block(core)
            } catch (error: Throwable) {
                log.event("ENGINE_ERROR", "error" to error.javaClass.simpleName, "detail" to error.message)
                onError?.invoke(error)
            } finally {
                done?.invoke()
            }
        }
    }

    override fun <T> call(block: (EngineCore) -> T): T = executor.submit(Callable { block(core) }).get()

    /** The ledger on the engine thread, for what is not the engine's (account rows, tests). Never from the engine thread. */
    fun <T> withLedger(block: (LocalLedger) -> T): T = executor.submit(Callable { block(ledger()) }).get()

    /** The app started (or woke, or the clock changed): reconcile from the ledger and arm what is next. */
    fun reconcile(reason: String) = submit { it.reconcileAll(reason) }

    private fun clockJumped(drift: Duration) {
        log.event("CLOCK_JUMP", "driftMs" to drift.inWholeMilliseconds)
        reconcile("CLOCK_JUMP")
    }

    fun start() {
        timer.start()
        reconcile("START")
    }

    override fun close() {
        timer.stop()
        executor.shutdown()
        runCatching { executor.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS) }
        runCatching { driver?.close() }
    }

    /** No opt-outs from before ledger v9 on a desktop: there was no desktop app then. */
    private object NoLegacyOptOuts : LocalOptOuts {
        override fun contains(ns: String, alarmId: String) = false
        override fun add(ns: String, alarmId: String) = Unit
        override fun remove(ns: String, alarmId: String) = Unit
    }
}
