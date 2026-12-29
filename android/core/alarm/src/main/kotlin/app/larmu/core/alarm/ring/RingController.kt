package app.larmu.core.alarm.ring

import app.larmu.core.alarm.ActOutcome
import app.larmu.core.alarm.AlarmEngine
import app.larmu.core.alarm.DeliveredTrigger
import app.larmu.core.alarm.EngineLog
import app.larmu.core.alarm.Reconciles
import app.larmu.core.alarm.TriggerOutcome
import app.larmu.core.alarm.di.AlarmScope
import app.larmu.core.data.RingMode
import app.larmu.core.logic.AlarmRules
import app.larmu.core.logic.sound.AlarmSounds
import dagger.Lazy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Duration
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** How a ring sounds: the ringing service (foreground service), or a limited notification without it (ADR 0016). */
enum class RingPath { FOREGROUND_SERVICE, LIMITED }

/** What starts and stops the sound of a ring on the device (a fake in tests). */
interface Ringer {
    /**
     * Starts [ring], already in [ActiveRings] and not over: the ringing service, or a limited notification when that cannot be.
     */
    fun start(ring: Ring): RingPath

    /** [ring] ended and is out of [ActiveRings]; the ringing service follows [ActiveRings] by itself. */
    fun stop(ring: Ring)
}

/**
 * The life of a ring in this process (PRD 6.3.4, ADR 0016): a trigger starts it, an answer or its timeout ends it, and the
 * reconcile follows each. [ActiveRings] holds what rings; the ringing service and screen follow it.
 *
 * - A trigger ([onTrigger]) is decided by the alarm core from the occurrence's state ([AlarmEngine.onTrigger]). Should that
 *   fail (an exception), the trigger rings once all the same (fail-open, ADR 0016): once per occurrence in a process, with no
 *   snooze (nothing of it is in the ledger), dismissed here only.
 * - An answer ([act]) is for the cycle the person saw, and is recorded by the alarm core; then that ring stops, and a recorded
 *   snooze is registered by a reconcile at once. A refused answer leaves every ring as it is (an answer to an earlier cycle
 *   leaves the ring of the snooze that followed it), but for a refusal that tells the ring is over ([ENDS_RING]); a snooze
 *   refused for its limit leaves the ring without the snooze.
 * - Unanswered, a ring ends at its [Ring.until] (10 minutes, never past the occurrence's close): missed, recorded.
 */
@Singleton
class RingController @Inject constructor(
    private val engine: Lazy<AlarmEngine>,
    private val rings: ActiveRings,
    private val ringer: Ringer,
    private val reconciles: Reconciles,
    private val clock: Clock,
    private val log: EngineLog,
    @AlarmScope private val scope: CoroutineScope,
) {
    private val failedOpen = ConcurrentHashMap.newKeySet<String>()

    /** The timer of the ring under way of each occurrence. */
    private val timers = ConcurrentHashMap<String, Job>()

    /**
     * A trigger of [trigger]'s occurrence came; [alarmId] is what it tells (only fail-open uses it). [waiting] is called if it
     * has to wait for a pass under way ([AlarmEngine.onTrigger]). A ring the alarm core starts is in [ActiveRings] already (a
     * trigger of the same cycle after this one finds it ringing); it sounds only while its end is to come ([start]).
     */
    suspend fun onTrigger(trigger: DeliveredTrigger, alarmId: String?, waiting: () -> Unit = {}) {
        val outcome = try {
            engine.get().onTrigger(trigger, waiting)
        } catch (error: Exception) {
            failedUnlessCancelled(error)
            log.event("TRIGGER_FAILED", "occurrenceId" to trigger.occurrenceId, "error" to error.javaClass.simpleName)
            failOpen(trigger, alarmId)
        }
        when (outcome) {
            is TriggerOutcome.Start -> start(outcome.ring)
            is TriggerOutcome.AlreadyRinging -> log.event("TRIGGER_ALREADY_RINGING", "occurrenceId" to outcome.occurrenceId)
            is TriggerOutcome.NoRing -> log.event("TRIGGER_NO_RING", "occurrenceId" to trigger.occurrenceId, "why" to outcome.why)
        }
        reconciles.request("TRIGGER")
    }

    private fun failOpen(trigger: DeliveredTrigger, alarmId: String?): TriggerOutcome {
        if (!failedOpen.add(trigger.occurrenceId)) return TriggerOutcome.NoRing("FAIL_OPEN_RUNG")
        val now = clock.instant()
        val ring = Ring(
            occurrenceId = trigger.occurrenceId,
            alarmId = alarmId.orEmpty(),
            cycleId = "fail-open-${UUID.randomUUID()}",
            title = null,
            plannedAt = trigger.at ?: now,
            startedAt = now,
            until = now.plus(AlarmRules.RING_CYCLE_MAX),
            mode = RingMode.SOUND,
            soundId = AlarmSounds.DEFAULT,
            snoozeMinutes = AlarmRules.DEFAULT_SNOOZE_MINUTES,
            snoozesLeft = 0,
            canSnooze = false,
            failOpen = true,
        )
        rings.put(ring)
        return TriggerOutcome.Start(ring)
    }

    /**
     * Sounds [ring], put in [ActiveRings] by the alarm core as it recorded it (by [failOpen] when that failed): the ringing
     * service or a limited notification, and its timer. Not when an answer ended it since, nor once it is over by the clock (its
     * end came since the alarm core looked): then it is out of [ActiveRings] at once, so the ringing service, up for another
     * ring, never sounds it, and recorded as run out after.
     */
    private suspend fun start(ring: Ring) {
        if (!rings.isActive(ring.occurrenceId, ring.cycleId)) return
        if (!clock.instant().isBefore(ring.until)) {
            log.event("RING_OVER", "occurrenceId" to ring.occurrenceId, "cycleId" to ring.cycleId, "until" to ring.until.toString())
            stop(ring)
            recordTimedOut(ring)
            return
        }
        val path = ringer.start(ring)
        if (path == RingPath.LIMITED) rings.put(ring.copy(limited = true))
        log.event(
            "RING_STARTED", "occurrenceId" to ring.occurrenceId, "cycleId" to ring.cycleId, "plannedAt" to ring.plannedAt.toString(),
            "lateMs" to Duration.between(ring.plannedAt, ring.startedAt).toMillis(), "path" to path.name, "mode" to ring.mode.name,
            "resumed" to ring.resumed, "failOpen" to ring.failOpen, "rings" to rings.rings.value.size,
        )
        timers.remove(ring.occurrenceId)?.cancel()
        timers[ring.occurrenceId] = scope.launch {
            delay(Duration.between(clock.instant(), ring.until).toMillis().coerceAtLeast(0))
            timedOut(ring)
        }
    }

    /** The ringing service could not come to the foreground: its rings go on as limited notifications. */
    fun demote(reason: String) {
        rings.rings.value.filterNot { it.limited }.forEach { ring ->
            rings.put(ring.copy(limited = true))
            ringer.start(ring.copy(limited = true))
            log.event("RING_LIMITED", "occurrenceId" to ring.occurrenceId, "why" to reason)
        }
    }

    /**
     * The person answers the ring of [occurrenceId] here ([cycleId]: the ring they saw; null: whatever rings). Only that ring is
     * touched: a ring of another cycle (the snooze's, started since the button was drawn) goes on, and so does the ring when
     * the alarm core refuses the answer, but for a refusal that tells the ring is over ([ENDS_RING]).
     */
    suspend fun act(occurrenceId: String, cycleId: String?, action: RingAction): ActOutcome {
        val ring = rings[occurrenceId]?.takeIf { cycleId == null || it.cycleId == cycleId }
        val outcome = if (ring?.failOpen == true) {
            ActOutcome.Refused("FAIL_OPEN")
        } else {
            try {
                engine.get().act(occurrenceId, cycleId ?: ring?.cycleId, action)
            } catch (error: Exception) {
                failedUnlessCancelled(error)
                log.event("RING_ACTION_FAILED", "occurrenceId" to occurrenceId, "error" to error.javaClass.simpleName)
                ActOutcome.Refused("ENGINE_FAILED")
            }
        }
        log.event(
            "RING_ACTION", "occurrenceId" to occurrenceId, "cycleId" to cycleId, "action" to action.name, "applied" to (outcome is ActOutcome.Applied),
            "reason" to (outcome as? ActOutcome.Refused)?.reason, "snoozeUntil" to (outcome as? ActOutcome.Applied)?.snoozeUntil?.toString(),
            "ringHere" to (ring != null),
        )
        if (outcome is ActOutcome.Refused && outcome.reason !in ENDS_RING) {
            // Nothing was recorded: the ring stands as it is, only a snooze refused for its limit is gone from it.
            if (ring != null && action == RingAction.SNOOZE && outcome.reason in KEEPS_RINGING) rings.put(ring.copy(canSnooze = false))
            return outcome
        }
        if (ring != null) stop(ring)
        if (outcome is ActOutcome.Applied) engine.get().reconcileAll("RING_${action.name}") else reconciles.request("RING_ACTION")
        return outcome
    }

    private suspend fun timedOut(ring: Ring) {
        if (!rings.isActive(ring.occurrenceId, ring.cycleId)) return
        recordTimedOut(ring)
        stop(ring)
    }

    /** Records that [ring] ran out (a fail-open ring has nothing to record), and asks for the pass after. */
    private suspend fun recordTimedOut(ring: Ring) {
        val recorded = !ring.failOpen && try {
            engine.get().timedOut(ring.occurrenceId, ring.cycleId)
        } catch (error: Exception) {
            failedUnlessCancelled(error)
            log.event("RING_TIMEOUT_FAILED", "occurrenceId" to ring.occurrenceId, "error" to error.javaClass.simpleName)
            false
        }
        log.event("RING_TIMED_OUT", "occurrenceId" to ring.occurrenceId, "cycleId" to ring.cycleId, "recorded" to recorded)
        reconciles.request("RING_TIMED_OUT")
    }

    /** Ends [ring] here, and its timer (the occurrence's: it rings no other cycle). A ring of another cycle and its timer stay. */
    private fun stop(ring: Ring) {
        val removed = rings.remove(ring.occurrenceId, ring.cycleId) ?: return
        ringer.stop(removed)
        timers.remove(ring.occurrenceId)?.cancel()
    }

    internal companion object {
        /**
         * Lets [error] end the coroutine only when the coroutine itself was cancelled. A [CancellationException] from below that
         * is not ours (Room throws one once the database is closed) is a failure like any other: the ring is not given up.
         */
        suspend fun failedUnlessCancelled(error: Exception) {
            if (error is CancellationException) currentCoroutineContext().ensureActive()
        }

        /** A snooze refused for these leaves the ring as it is, without its snooze. */
        val KEEPS_RINGING = setOf("SNOOZE_LIMIT", "PAST_EXPIRY", "INVALID_SNOOZE")

        /**
         * Refusals after which the ring the answer was for stops all the same; any other leaves every ring as it is. `TERMINAL`:
         * the ledger closed the occurrence (its ring ran out, it expired; a clock put forward does that before the ring's timer),
         * so nothing is left to ring for. `FAIL_OPEN`: that ring is dismissed here only. `ENGINE_FAILED`: the alarm core could
         * not take it, and the person is not left with a ring they cannot stop (the reconcile rings it again while the ledger
         * says it rings).
         */
        val ENDS_RING = setOf("TERMINAL", "FAIL_OPEN", "ENGINE_FAILED")
    }
}
