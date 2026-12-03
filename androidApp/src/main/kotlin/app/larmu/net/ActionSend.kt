package app.larmu.net

import android.content.Context
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.larmu.engine.ActionResult
import app.larmu.engine.AndroidEngineLog
import app.larmu.engine.AndroidEnv
import app.larmu.engine.EngineCore
import app.larmu.engine.EngineHost
import app.larmu.shared.domain.ActionType
import app.larmu.shared.protocol.ApiStatus
import app.larmu.storage.LocalLedger
import app.larmu.storage.OutboxKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The user's own dismiss or snooze goes to the server as soon as it is recorded (PRD 6.4 오프라인 행동, 7.3): the ringing
 * screen, its volume keys and the notification buttons record it (journal + outbox, [EngineCore.localAction]) and then hand it
 * here. Found on a phone (2026-12-02, two installs of one account): a dismiss on the lock screen waited in the outbox for 46 s,
 * until the app came to the front — nothing else sent it — so the account's other phone kept ringing.
 *
 * Two ways at once: this process sends now (the ring has just stopped; usually done in well under a second), and an expedited
 * WorkManager work ([ActionSendWorker], Android 12+; plain before, so no foreground service is ever started for it) sends
 * whatever is still open once there is a network and keeps trying while an action waits — the process may be frozen or gone
 * right after the ringing screen closes. Both go through the account's one outbox sender (one pass at a time, the action's ID
 * as its key), so nothing is sent twice. Offline the rules stay as they are: the row waits with its backoff, and a group action
 * that reaches the server after its 2 minutes is the server's to judge (GROUP_FANOUT_WINDOW).
 */
object ActionSend {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * [EngineCore.localAction] on the engine thread, then sent ([queued]) when it went to the signed-in account's outbox. A local
     * alarm's action (the 1-minute test's too) stays on this device: no work, no expedited quota spent, and an account action
     * waiting out its backoff in [ActionSendWorker] is not replaced by it.
     */
    fun act(context: Context, core: EngineCore, occurrenceId: String, type: ActionType, snoozeMinutes: Int? = null, holdGroup: Boolean = false,
            selfOnly: Boolean = false): ActionResult =
        // A held group action (the ringing screen's 나만, PRD 4 개정 10) is due later: the work waits for it (ActionSendPolicy).
        core.localAction(occurrenceId, type, snoozeMinutes, holdGroup, selfOnly).also { if (it is ActionResult.Applied && forTheServer(context, core, occurrenceId)) queued(context) }

    /**
     * Sent now and left to [ActionSendWorker] (a new account action replaces the work: it sends the earlier ones too, at once).
     * Signed out nothing went to an outbox; before the first unlock the action is kept in DE storage (no session to send it with)
     * and goes after the unlock ([unlocked]).
     */
    fun queued(context: Context) {
        val app = context.applicationContext
        if (!AndroidEnv(app).isUserUnlocked()) return
        if (AndroidSessionStore.get(app).session.value == null) return
        ActionSendWorker.enqueue(app)
        scope.launch { runCatching { AndroidNetwork.get(app).send() } }
        AndroidEngineLog.event("ACTION_SEND", mapOf("via" to "queued"))
    }

    /**
     * 나만 on a held group action (PRD 4·6.4 개정 10): narrowed to this user's devices between two passes of the account's sender
     * (never while a pass may be sending that row, whatever the wall clock did) and then sent at once — my other devices stop
     * without waiting out the hold. False when it was already due or sent (then it went as set), or no pass ended in time.
     */
    suspend fun narrow(context: Context, occurrenceId: String): Boolean {
        val app = context.applicationContext
        val host = EngineHost.get(app)
        val narrow = { host.call { core -> core.narrowHeld(occurrenceId) } } // waits for the engine thread
        val narrowed = withContext(Dispatchers.IO) {
            if (AndroidSessionStore.get(app).session.value == null) narrow() else AndroidNetwork.get(app).betweenPasses(NARROW_WAIT, narrow) ?: false
        }
        AndroidEngineLog.event("ACTION_SEND", mapOf("via" to "justMe", "narrowed" to narrowed))
        if (narrowed) queued(app)
        return narrowed
    }

    /** How long 나만 waits for a pass of the sender that is already running (it may be sending this very action). */
    private val NARROW_WAIT: Duration = 3.seconds

    /** On the engine thread after the first unlock: actions taken before it were merged into the outbox just now — sent if any wait. */
    fun unlocked(context: Context, core: EngineCore) {
        if (!AndroidEnv(context).isUserUnlocked()) return
        val userId = AndroidSessionStore.get(context).session.value?.userId ?: return
        if (nextDue(core, userId) != null) queued(context)
    }

    /** Whether an own action of [occurrenceId] waits in the signed-in account's outbox. On the engine thread. */
    private fun forTheServer(context: Context, core: EngineCore, occurrenceId: String): Boolean {
        if (!AndroidEnv(context).isUserUnlocked()) return false
        val userId = AndroidSessionStore.get(context).session.value?.userId ?: return false
        return core.withAccountLedger { ledger -> openActions(ledger, userId).any { it.aggregate_id == occurrenceId } } == true
    }

    /** When the earliest open ACTION row of [userId]'s outbox is due; null when none waits. On the engine thread. */
    internal fun nextDue(core: EngineCore, userId: String): Instant? =
        core.withAccountLedger { ledger -> openActions(ledger, userId).minOfOrNull { it.next_attempt_at_ms } }?.let(Instant::fromEpochMilliseconds)

    private fun openActions(ledger: LocalLedger, userId: String) =
        ledger.due(AccountLedger.ns(userId), Instant.DISTANT_FUTURE, SCAN).filter { it.kind == OutboxKind.ACTION.name }

    /** Every open row is read to find the actions among them; more than this many open rows is not expected. */
    private const val SCAN = 500L
}

/**
 * What [ActionSendWorker] does after a pass, from when the earliest open action is due again (its backoff: 1–2 s, then
 * doubling). Soon enough it is waited for inside the same run (the first two minutes are when a group action still counts);
 * later, or when the session must be renewed first, WorkManager runs the work again after its own backoff.
 */
internal object ActionSendPolicy {
    /** An action due this soon is waited for inside the run. */
    val WAIT_LIMIT: Duration = 20.seconds
    /** How long one run keeps trying (an expedited job is not meant to run for minutes). */
    val BUDGET: Duration = 90.seconds
    /** Never two passes closer than this (rows left due after a pass that stopped early). */
    val MIN_GAP: Duration = 1.seconds

    sealed interface Step {
        /** No action waits. */
        data object Done : Step
        /** Send again after [delay], in this run. */
        data class Wait(val delay: Duration) : Step
        /** WorkManager runs it again later. */
        data object Later : Step
    }

    fun after(nextDue: Instant?, now: Instant, elapsed: Duration, stopped: ApiStatus.Kind?): Step {
        if (nextDue == null) return Step.Done
        if (stopped == ApiStatus.Kind.REAUTH) return Step.Later
        val wait = maxOf(nextDue - now, MIN_GAP)
        return if (wait <= WAIT_LIMIT && elapsed + wait <= BUDGET) Step.Wait(wait) else Step.Later
    }
}

/**
 * Sends the account's open own actions ([ActionSend]) once there is a network: a pass of the outbox sender, then — while an
 * action is still open — again when it is due ([ActionSendPolicy]). One unique work, replaced by each new action (the new one
 * sends the earlier ones too).
 */
class ActionSendWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // Long past: the app's other ways still send it (back in the app, back online, a message's callback).
        if (runAttemptCount >= MAX_RUNS) return Result.success()
        val net = AndroidNetwork.get(applicationContext)
        val host = EngineHost.get(applicationContext)
        val started = TimeSource.Monotonic.markNow()
        while (true) {
            val userId = net.store.session.value?.userId ?: return Result.success()
            val report = net.flush() ?: return if (net.store.session.value == null) Result.success() else Result.retry()
            if (report.sent > 0 || report.ended > 0) net.shown()
            val next = withContext(Dispatchers.IO) { host.call { core -> ActionSend.nextDue(core, userId) } } // waits for the engine thread
            when (val step = ActionSendPolicy.after(next, Clock.System.now(), started.elapsedNow(), report.stopped)) {
                ActionSendPolicy.Step.Done -> return Result.success()
                ActionSendPolicy.Step.Later -> return Result.retry()
                is ActionSendPolicy.Step.Wait -> delay(step.delay)
            }
        }
    }

    companion object {
        const val UNIQUE = "larmu.action-send"
        /** WorkManager's backoff from 30 s doubles: ten runs reach about four hours. */
        const val MAX_RUNS = 10

        /**
         * WorkManager keeps its database in CE storage: called only after the first unlock. Expedited from Android 12 (a job that
         * starts at once and has the network in Doze; out of quota, an ordinary one); before 12 WorkManager would need a
         * foreground service for it, so an ordinary one — right after the user's own action the app is active anyway.
         */
        @Synchronized fun enqueue(context: Context) {
            runCatching { WorkManager.getInstance(context).enqueueUniqueWork(UNIQUE, ExistingWorkPolicy.REPLACE, request()) }
        }

        internal fun request(expedited: Boolean = true): OneTimeWorkRequest = OneTimeWorkRequestBuilder<ActionSendWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .apply { if (expedited && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST) }
            .build()

        /** The unique work that sends a ring's end report ([RingReporter]) once there is a network. */
        const val REPORT_UNIQUE = "larmu.report-send"

        /**
         * A ring's end report was queued (PRD 7.3: a timeout, or a stop from elsewhere, has no own action whose work would send it):
         * one pass of the account's sender once there is a network — an ordinary job, no expedited quota (nothing waits on it:
         * the server's RINGING evidence ages out by itself), at most one waiting ([ExistingWorkPolicy.KEEP]). After the first unlock.
         */
        @Synchronized fun enqueueReport(context: Context) {
            runCatching { WorkManager.getInstance(context).enqueueUniqueWork(REPORT_UNIQUE, ExistingWorkPolicy.KEEP, request(expedited = false)) }
        }
    }
}
