package app.larmu.engine

import android.content.Context
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.RingingContract
import app.larmu.storage.AlarmDatabase
import app.larmu.net.AndroidSessionStore
import app.larmu.storage.LocalLedger
import kotlinx.datetime.Clock
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Process-wide engine: one thread owns the ledger, the DE file and every OS side effect, so nothing interleaves. */
class EngineHost private constructor(private val context: Context) : EngineAccess {
    val env = AndroidEnv(context)
    private val log: EngineLog = AndroidEngineLog
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "larmu-engine") }
    private var opened: LocalLedger? = null
    private val ringing = AndroidRingingPort(context, log)

    /**
     * CE ledger, opened lazily and only after the user unlocked (credential-encrypted storage). Whether an account namespace is
     * signed in is the session store's to say (I3-3 review L4), not the ledger's session row.
     */
    private fun ledger(): LocalLedger? {
        if (!env.isUserUnlocked()) return null
        return opened ?: LocalLedger(AlarmDatabase(AndroidSqliteDriver(AlarmDatabase.Schema, context, DB_NAME))) { ns ->
            AndroidSessionStore.get(context).session.value?.let { EngineCore.accountNs(it.userId) } == ns
        }.also { opened = it }
    }

    private val de = AtomicFileDirectBootStore(context, log)

    val core = EngineCore(::ledger, de, AndroidAlarmPort(context, env), ringing, env, Clock.System,
        { UUID.randomUUID().toString() }, log, PrefsOptOuts(context))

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

    /**
     * The CE ledger on the engine thread, for the account's server state that is not the engine's (I1: queued offs, this
     * device's receiving as the server said it); null while CE is locked. Never call it from the engine thread itself.
     */
    fun <T> withLedger(block: (LocalLedger?) -> T): T = executor.submit(Callable { block(ledger()) }).get()

    /**
     * Last resort when the engine itself failed during an alarm trigger: an armed alarm must not go silent because of a
     * storage error (PRD 9.1 장애). Rings once — the way this device rings it as the Direct Boot copy knows it (진동만 stays
     * vibration only, 2026-12-02), with sound when that copy cannot tell; the next reconcile records the real outcome.
     */
    fun failOpen(occurrenceId: String, error: Throwable) {
        val now = Clock.System.now()
        val known = runCatching { de.load().entry(occurrenceId) }.getOrNull()
        log.event("RING_FAIL_OPEN", "occurrenceId" to occurrenceId, "error" to error.javaClass.simpleName, "mode" to known?.mode?.name)
        if (RingingRegistry.get(occurrenceId) != null) return
        ringing.start(RingRequest(occurrenceId, "unknown", UUID.randomUUID().toString(), now, now, now + RingingContract.MAX_RINGING,
            known?.mode ?: RingingMode.SOUND, known?.snoozeMinutes ?: Participation.DEFAULT_SNOOZE_MINUTES, false, false, false, null, false))
    }

    companion object {
        const val DB_NAME = "ledger.db"
        @Volatile private var instance: EngineHost? = null

        /**
         * The process's host. Bound to the application it was made for: an app process has one, so this is always the same host;
         * Robolectric makes a new application per test, and work left from an earlier test must not bind this test's host to the
         * earlier application's files.
         */
        fun get(context: Context): EngineHost {
            val app = context.applicationContext
            instance?.takeIf { it.context === app }?.let { return it }
            return synchronized(this) { instance?.takeIf { it.context === app } ?: EngineHost(app).also { instance = it } }
        }

        /**
         * The engine for the shared account ledger (M10 L2): each call finds the process's host as [get] does, as the ledger
         * did when it held the context.
         */
        fun access(context: Context): EngineAccess = object : EngineAccess {
            override fun <T> call(block: (EngineCore) -> T): T = get(context).call(block)
        }

        /** Tests only: Robolectric creates a new Application per test, so the process-wide host must be dropped. */
        @androidx.annotation.VisibleForTesting
        fun resetForTest() = synchronized(this) {
            instance?.executor?.shutdownNow()
            instance = null
        }
    }
}
