package app.larmu.net

import android.content.Context
import app.larmu.client.ApiResult
import app.larmu.engine.AndroidEngineLog
import app.larmu.engine.AndroidEnv
import app.larmu.engine.EngineHost
import app.larmu.engine.EngineLog
import app.larmu.engine.ExecutionTarget
import app.larmu.engine.GroupReaches
import app.larmu.engine.RingRequest
import app.larmu.engine.RingingRegistry
import app.larmu.engine.StopReason
import app.larmu.engine.event
import app.larmu.shared.domain.ExecutionReporting
import app.larmu.shared.domain.GroupReach
import app.larmu.shared.protocol.AckBatch
import app.larmu.shared.protocol.AckBatchResult
import app.larmu.shared.protocol.ExecutionReport
import app.larmu.shared.protocol.ExecutionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.Clock
import kotlin.time.Duration

/**
 * PRD 7.3 실행 보고 from this phone: while the ringing service rings an occurrence of the signed-in account, the server hears
 * RINGING at once and every [ExecutionReporting.HEARTBEAT], and how the ring ended. With that, a dismiss or snooze made on another
 * of my devices or by the group reaches this phone as a HIGH STOP/SNOOZE (the server's fresh-RINGING route), and a group snooze has
 * its "rings now" evidence. Before this (action-sync, 2026-12-02) nothing reported, so both went NORMAL or were skipped.
 *
 * - RINGING goes straight to `POST /sync/acks` and is never kept: a report that arrives late would say the phone rings when it
 *   does not. One that fails is simply the next beat's to make; the server's evidence then ages out by itself (30 s).
 * - How it ended (STOPPED, SNOOZED, TIMED_OUT) is queued in the account's outbox and sent at once, and by an ordinary
 *   network-constrained work if offline ([ActionSendWorker.enqueueReport]): it may go late, its higher executionSeq keeps an
 *   earlier beat that arrives after it from counting.
 * - Only while the ringing service really rings it ([stillRinging]) — no beat outlives the ring — with no WorkManager and no wake
 *   lock of its own for the beats: the service's wake lock covers the ≤10 minutes of a ring.
 * - Nothing for a local alarm (the 1-minute test included) or before the first unlock (no session to send with; a ring that is
 *   still on after the unlock starts reporting with its next beat).
 * - The answer to a group occurrence's RINGING report says whether a group action of mine would reach anyone else ([GroupReach]),
 *   kept for the ringing screen; a beat without an answer drops it (the screen holds a group action again).
 */
class RingReporter(
    private val scope: CoroutineScope,
    private val clock: Clock,
    private val target: suspend (occurrenceId: String) -> ExecutionTarget?,
    private val stillRinging: (RingRequest) -> Boolean,
    private val send: suspend (ExecutionTarget, ExecutionReport) -> AckBatchResult?,
    private val queue: suspend (ExecutionTarget, ExecutionReport) -> Boolean,
    private val reach: (occurrenceId: String, GroupReach?) -> Unit,
    private val log: EngineLog,
    private val sendTimeout: Duration = ExecutionReporting.ANSWER_TIMEOUT,
) {
    private class Ring(val request: RingRequest) {
        lateinit var job: Job
        @Volatile var target: ExecutionTarget? = null
        /** A RINGING report went (or was tried): its end is reported too. Under [rings]. */
        var reported = false
    }

    /** The rings on now; its lock also orders every report's seq with the ring's state (a beat and the end never interleave). */
    private val rings = HashMap<String, Ring>()
    /** Under [rings]. */
    private var lastSeq = 0L

    private fun nextSeqLocked(): Long = ExecutionReporting.nextSeq(lastSeq, clock.now()).also { lastSeq = it }

    private fun current(ring: Ring) = synchronized(rings) { rings[ring.request.occurrenceId] === ring }

    /** The ringing service began [request] (a new cycle, or one resumed in a new process): RINGING now and every beat. */
    fun started(request: RingRequest) {
        val ring = Ring(request)
        ring.job = scope.launch(start = CoroutineStart.LAZY) {
            while (isActive && stillRinging(request)) {
                val t = ring.target ?: target(request.occurrenceId)?.also { ring.target = it }
                if (t != null) launch { ringing(ring, t) }
                delay(ExecutionReporting.HEARTBEAT)
            }
        }
        synchronized(rings) { rings.put(request.occurrenceId, ring)?.job?.cancel() }
        ring.job.start()
    }

    private suspend fun ringing(ring: Ring, t: ExecutionTarget) {
        val r = ring.request
        // Still on, its seq and "reported" in one step: an end taken after it gets a higher seq and sees it; one taken before
        // leaves nothing to send.
        val report = synchronized(rings) {
            if (rings[r.occurrenceId] !== ring) return
            ring.reported = true
            ExecutionReport(r.occurrenceId, t.alarmId, t.scheduleVersion, t.plannedAt, ExecutionStatus.RINGING, nextSeqLocked(), r.cycleId, startedAt = r.startedAt)
        }
        val answer = withTimeoutOrNull(sendTimeout) { send(t, report) }
        if (!current(ring)) return
        // Answered with this occurrence's reach: kept. Unanswered, or an answer without it (an older server): the hold again.
        val said = answer?.reach?.firstOrNull { it.occurrenceId == r.occurrenceId }
        reach(r.occurrenceId, said?.let { GroupReach(it.dismiss, it.snooze, clock.now()) })
        if (answer == null) log.event("RING_REPORT_UNSENT", "occurrenceId" to r.occurrenceId)
    }

    /** The ringing service stopped [request] for [reason]: no more beats, and the end is queued if RINGING was reported. */
    fun stopped(request: RingRequest, reason: StopReason) {
        // Removed, "reported" read and the end's seq taken in one step (see [ringing]).
        var ended: Pair<ExecutionTarget, ExecutionReport>? = null
        val ring = synchronized(rings) {
            val ring = rings[request.occurrenceId]?.takeIf { it.request.cycleId == request.cycleId } ?: return
            rings.remove(request.occurrenceId)
            val t = ring.target
            if (ring.reported && t != null) ended = t to ExecutionReport(request.occurrenceId, t.alarmId, t.scheduleVersion, t.plannedAt, status(reason),
                nextSeqLocked(), request.cycleId, startedAt = request.startedAt, stoppedAt = clock.now(), reason = reason.name)
            ring
        }
        ring.job.cancel()
        reach(request.occurrenceId, null)
        val (t, report) = ended ?: return
        scope.launch {
            val queued = runCatching { queue(t, report) }.getOrDefault(false)
            log.event("RING_REPORT_END", "occurrenceId" to request.occurrenceId, "status" to report.status.name, "queued" to queued)
        }
    }

    /** The service is gone with rings still on (the process lives on): beats stop; the ledger resumes them or the evidence ages out. */
    fun dropAll() {
        val all = synchronized(rings) { rings.values.toList().also { rings.clear() } }
        all.forEach { it.job.cancel(); reach(it.request.occurrenceId, null) }
    }

    companion object {
        fun status(reason: StopReason): ExecutionStatus = when (reason) {
            StopReason.SNOOZE -> ExecutionStatus.SNOOZED
            StopReason.TIMEOUT -> ExecutionStatus.TIMED_OUT
            StopReason.DISMISS, StopReason.CLOSED -> ExecutionStatus.STOPPED
        }
    }
}

/** The process's [RingReporter] over the engine, the session and the account's client (bound to its application like [EngineHost]). */
object RingReports {
    @Volatile private var bound: Pair<Context, RingReporter>? = null

    fun get(context: Context): RingReporter {
        val app = context.applicationContext
        bound?.takeIf { it.first === app }?.let { return it.second }
        return synchronized(this) { bound?.takeIf { it.first === app }?.second ?: create(app).also { bound = app to it } }
    }

    private fun create(app: Context): RingReporter = RingReporter(
        CoroutineScope(SupervisorJob() + Dispatchers.IO), Clock.System,
        target = { occurrenceId ->
            if (!AndroidEnv(app).isUserUnlocked()) null
            else withContext(Dispatchers.IO) { EngineHost.get(app).call { it.executionTarget(occurrenceId) } } // waits for the engine thread
        },
        stillRinging = { r -> RingingRegistry.get(r.occurrenceId)?.let { !it.limited && it.request.cycleId == r.cycleId } == true },
        send = { t, report -> sendNow(app, t, report) },
        queue = { t, report ->
            if (!AndroidEnv(app).isUserUnlocked() || SessionStore.get(app).session.value?.userId != t.userId) false
            else AndroidNetwork.get(app).let { net ->
                // Sent now, and once the network is back should it be down (a timeout or a stop from elsewhere has no action's work).
                net.ledger.queueExecution(t.userId, report).also { if (it) { net.send(); ActionSendWorker.enqueueReport(app) } }
            }
        },
        reach = { occurrenceId, reach -> if (reach == null) GroupReaches.remove(occurrenceId) else GroupReaches.put(occurrenceId, reach) },
        log = AndroidEngineLog,
    )

    /** RINGING straight to the server with the session of the report's account; null when not sent or not answered with a 2xx. */
    private suspend fun sendNow(app: Context, t: ExecutionTarget, report: ExecutionReport): AckBatchResult? {
        if (!AndroidEnv(app).isUserUnlocked()) return null
        if (SessionStore.get(app).session.value?.userId != t.userId) return null
        return (AndroidNetwork.get(app).api.acks(AckBatch(executions = listOf(report))) as? ApiResult.Ok)?.value
    }

    @androidx.annotation.VisibleForTesting
    fun resetForTest() = synchronized(this) { bound?.second?.dropAll(); bound = null }
}
