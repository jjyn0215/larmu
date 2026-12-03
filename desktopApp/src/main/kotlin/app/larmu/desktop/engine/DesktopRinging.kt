package app.larmu.desktop.engine

import app.larmu.engine.ActionResult
import app.larmu.engine.RingRequest
import app.larmu.engine.RingStart
import app.larmu.engine.RingingPort
import app.larmu.engine.StopReason
import app.larmu.shared.domain.ActionType
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/** How a ring shows itself (plan §3: the ring window, the sound, the notification). Called off the engine thread's work. */
interface RingPresenter {
    /** Starts showing [request]; false when nothing could be shown or played (the ring is still recorded). */
    fun show(request: RingRequest): Boolean
    fun hide(occurrenceId: String, reason: StopReason)
}

/** What a ring shown here says to the server (PRD 7.3 실행 보고, the shared RingReporter): its start and its end. */
interface RingReports {
    fun started(request: RingRequest)
    fun stopped(request: RingRequest, reason: StopReason)
}

/**
 * The desktop's [RingingPort] (plan §3): the engine's rings, their 10-minute deadline on the [WallTimer] (unanswered, never a
 * dismissal) and the person's dismiss and snooze, recorded by the engine before the ring stops. [presenter] shows them; a ring
 * it shows is reported ([reports], ringing-report) — one it could not show (no display) rings nowhere and is not.
 */
class DesktopRinging(
    private val host: DesktopEngineHost,
    private val reports: () -> RingReports? = { null },
    private val presenter: () -> RingPresenter,
) : RingingPort {
    private val active = ConcurrentHashMap<String, RingRequest>()
    /** The rings shown (reported), by occurrence: the cycle that is. */
    private val shownCycles = ConcurrentHashMap<String, String>()

    override fun start(request: RingRequest): RingStart {
        active[request.occurrenceId] = request
        host.timer.set(DEADLINE + request.occurrenceId, request.ringUntil) {
            host.submit { it.onRingDeadline(request.occurrenceId, request.cycleId) }
        }
        val shown = runCatching { presenter().show(request) }.getOrDefault(false)
        if (shown) {
            shownCycles[request.occurrenceId] = request.cycleId
            runCatching { reports()?.started(request) }
        } else shownCycles.remove(request.occurrenceId)
        return if (shown) RingStart.FOREGROUND_SERVICE else RingStart.LIMITED_NOTIFICATION
    }

    override fun stop(occurrenceId: String, reason: StopReason) {
        val request = active.remove(occurrenceId) ?: return
        host.timer.cancel(DEADLINE + occurrenceId)
        runCatching { presenter().hide(occurrenceId, reason) }
        if (shownCycles.remove(occurrenceId) != null) runCatching { reports()?.stopped(request, reason) }
    }

    /** Whether this PC still shows [request]'s cycle (the reporter's beats stop with it). */
    fun showing(request: RingRequest): Boolean = shownCycles[request.occurrenceId] == request.cycleId && isActive(request.occurrenceId, request.cycleId)

    override fun isActive(occurrenceId: String, cycleId: String): Boolean = active[occurrenceId]?.cycleId == cycleId

    /** What rings now, oldest first (the ring window shows the first). */
    fun ringing(): List<RingRequest> = active.values.sortedBy { it.startedAt }

    /**
     * 끄기 or 다시 from the ring window or the notification: on the engine thread, recorded before the ring stops. [snoozeMinutes]:
     * this snooze's length as chosen on the screen (none: the alarm's, fitted by the engine); [holdGroup]: one that goes to the
     * group is held for 나만 ([EngineCore.localAction], ring-ux D); [selfOnly]: the server said a group action would reach no one
     * (GroupReach) — this user's devices only, at once.
     */
    suspend fun act(occurrenceId: String, type: ActionType, snoozeMinutes: Int? = null, holdGroup: Boolean = false, selfOnly: Boolean = false): ActionResult =
        suspendCancellableCoroutine { cont ->
            host.submit(onError = { cont.resume(ActionResult.Rejected("ENGINE_ERROR")) }) { core ->
                cont.resume(core.localAction(occurrenceId, type, snoozeMinutes, holdGroup, selfOnly))
            }
        }

    /** 이 기기만 해제 (A5). */
    suspend fun dismissHere(occurrenceId: String): ActionResult = suspendCancellableCoroutine { cont ->
        host.submit(onError = { cont.resume(ActionResult.Rejected("ENGINE_ERROR")) }) { core -> cont.resume(core.dismissHere(occurrenceId)) }
    }

    private companion object { const val DEADLINE = "deadline:" }
}
