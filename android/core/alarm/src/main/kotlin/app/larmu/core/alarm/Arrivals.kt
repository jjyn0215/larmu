package app.larmu.core.alarm

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import java.time.Clock
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The triggers that reached this process and are not handled yet: in hand (ADR 0040 decision 7). The receiver takes one in
 * before it reads when it came ([arrive]); it is let go once the alarm core handled it, or once its handling ended without
 * that (a failure; a process that ends lets every one go). While a trigger is in hand:
 * - no pass touches its occurrence ([AlarmEngine.reconcileAll]): a pass judges by a clock of its own, and could close the
 *   occurrence (missed: its window closed by then) ahead of a trigger that came in time, leaving it nothing to ring. The pass
 *   under way leaves the occurrence as it is, and the pass the trigger asks for takes it up;
 * - no pass begins: a trigger waits behind the pass under way only.
 *
 * Process memory, nothing stored: the same before the first unlock (the Direct Boot copy, ADR 0040 decision 8).
 */
@Singleton
class Arrivals @Inject constructor(private val clock: Clock) {
    /** The triggers in hand by ticket, each with its occurrence. */
    private val inHand = MutableStateFlow<Map<Long, String>>(emptyMap())
    private val tickets = AtomicLong()

    /**
     * The trigger of [occurrenceId] (telling [at]) reached this process: taken in, then when it came read, in that order. So a
     * pass whose clock was read after it came finds it in hand ([inHand]) once it comes to its occurrence.
     */
    fun arrive(occurrenceId: String, at: Instant?): DeliveredTrigger {
        val ticket = tickets.incrementAndGet()
        inHand.update { it + (ticket to occurrenceId) }
        return DeliveredTrigger(occurrenceId, at, clock.instant(), ticket)
    }

    /** [trigger] is handled, or will not be: no longer in hand. Again, or one never taken in: nothing changes. */
    fun leave(trigger: DeliveredTrigger) {
        val ticket = trigger.ticket ?: return
        inHand.update { it - ticket }
    }

    /** Whether a trigger of [occurrenceId] is in hand. */
    fun inHand(occurrenceId: String): Boolean = occurrenceId in inHand.value.values

    /** Whether no trigger is in hand. */
    fun none(): Boolean = inHand.value.isEmpty()

    /** Returns once no trigger is in hand. */
    suspend fun awaitNone() {
        inHand.first { it.isEmpty() }
    }
}
