package app.larmu.net

import app.larmu.engine.EngineLog
import app.larmu.engine.ExecutionTarget
import app.larmu.engine.RingRequest
import app.larmu.engine.StopReason
import app.larmu.engine.event
import app.larmu.shared.domain.ExecutionReporting
import app.larmu.shared.domain.GroupReach
import app.larmu.shared.protocol.AckBatchResult
import app.larmu.shared.protocol.ExecutionReport
import app.larmu.shared.protocol.ExecutionStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.Clock
import kotlin.time.Duration

/**
 * PRD 7.3 실행 보고 from this device: while it rings an occurrence of the signed-in account, the server hears RINGING at once and
 * every [ExecutionReporting.HEARTBEAT], and how the ring ended. With that, a dismiss or snooze made on another of my devices or by
 * the group reaches this device as a HIGH STOP/SNOOZE (the server's fresh-RINGING route), and a group snooze has its "rings now"
 * evidence. Before this (action-sync, 2026-12-02) nothing reported, so both went NORMAL or were skipped. Shared by Android (the
 * ringing service, `RingReports`) and the desktop app (its in-process rings, M10).
 *
 * - RINGING goes straight to `POST /sync/acks` and is never kept: a report that arrives late would say the device rings when it
 *   does not. One that fails is simply the next beat's to make; the server's evidence then ages out by itself (30 s).
 * - How it ended (STOPPED, SNOOZED, TIMED_OUT) is queued in the account's outbox ([queue]) and sent at once, later if offline
 *   (Android: an ordinary network-constrained work; the desktop: its sender's next pass): it may go late, its higher executionSeq
 *   keeps an earlier beat that arrives after it from counting.
 * - Only while the device really rings it ([stillRinging]) — no beat outlives the ring.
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

    /** The device began ringing [request] (a new cycle, or one resumed in a new process): RINGING now and every beat. */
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

    /** The device stopped ringing [request] for [reason]: no more beats, and the end is queued if RINGING was reported. */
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
