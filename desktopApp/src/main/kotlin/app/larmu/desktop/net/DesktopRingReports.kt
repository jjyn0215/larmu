package app.larmu.desktop.net

import app.larmu.client.ApiResult
import app.larmu.desktop.engine.RingReports
import app.larmu.engine.EngineAccess
import app.larmu.engine.EngineLog
import app.larmu.engine.ExecutionTarget
import app.larmu.engine.RingRequest
import app.larmu.engine.StopReason
import app.larmu.net.AccountLedger
import app.larmu.net.RingReporter
import app.larmu.net.SessionStore
import app.larmu.shared.domain.GroupReach
import app.larmu.shared.protocol.AckBatch
import app.larmu.shared.protocol.AckBatchResult
import app.larmu.shared.protocol.ExecutionReport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.datetime.Clock

/**
 * PRD 7.3 실행 보고 from this PC (ringing-report, M10 merge): the shared [RingReporter] over the desktop's engine, session and API
 * client. A PC rings an account's occurrence on its own (IN_PROCESS), so like a phone it says so — RINGING at once and every
 * 20 s while its ring window rings it, then how it ended. Without it the server had no "rings now" evidence for this PC: a group
 * snooze skipped it (it kept ringing) and the other devices' screens heard that a group action of theirs would reach no one.
 *
 * - [started] / [stopped] come from the engine's ringing port (only a ring the PC shows: no display, nothing reported).
 * - RINGING goes straight to `POST /sync/acks`; the end is queued in the account's outbox and sent at once ([send]), later by
 *   the sender's next pass when offline (the desktop has no job scheduler; its sync runs while the app does).
 * - [reaches]: what the server answered about a group action's reach, per occurrence, for the ring window ([GroupReach],
 *   개정 10 보류 정확도). In memory only, dropped when a beat goes unanswered or the ring stops.
 */
class DesktopRingReports(
    scope: CoroutineScope,
    private val engine: EngineAccess,
    private val store: SessionStore,
    private val ledger: AccountLedger,
    private val acks: suspend (AckBatch) -> ApiResult<AckBatchResult>,
    /** Sends the account's queued rows now (an end report just queued). */
    private val send: () -> Unit,
    /** Whether the engine still rings this cycle here (the ringing port's own record). */
    stillRinging: (RingRequest) -> Boolean,
    log: EngineLog,
    clock: Clock = Clock.System,
) : RingReports {
    private val reachState = MutableStateFlow<Map<String, GroupReach>>(emptyMap())
    val reaches: StateFlow<Map<String, GroupReach>> = reachState.asStateFlow()

    private val reporter = RingReporter(
        scope, clock,
        target = { occurrenceId -> engine.call { it.executionTarget(occurrenceId) } }, // on the reporter's IO scope, never the engine thread
        stillRinging = stillRinging,
        send = { t, report -> sendNow(t, report) },
        queue = { t, report ->
            mine(t) && ledger.queueExecution(t.userId, report).also { if (it) send() }
        },
        reach = { occurrenceId, reach -> reachState.update { if (reach == null) it - occurrenceId else it + (occurrenceId to reach) } },
        log = log,
    )

    override fun started(request: RingRequest) = reporter.started(request)

    override fun stopped(request: RingRequest, reason: StopReason) = reporter.stopped(request, reason)

    /** The app quits with rings on: no beat may outlive it (the server's evidence ages out by itself). */
    fun dropAll() = reporter.dropAll()

    /** The report's account is the one signed in here (a ring of an account that ended meanwhile is not reported). */
    private fun mine(t: ExecutionTarget) = store.session.value?.userId == t.userId

    /** RINGING with the session of the report's account; null when not sent or not answered with a 2xx. */
    private suspend fun sendNow(t: ExecutionTarget, report: ExecutionReport): AckBatchResult? {
        if (!mine(t)) return null
        return (acks(AckBatch(executions = listOf(report))) as? ApiResult.Ok)?.value
    }
}
