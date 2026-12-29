package app.larmu.core.alarm.ring

import app.larmu.core.data.RingMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A ring under way on this device: one cycle of one occurrence (PRD 6.3.4). [cycleId] is the cycle the ledger recorded when it
 * started (`RING_STARTED`), [until] when it ends unanswered (10 minutes, never past the occurrence's close). [title] is null when
 * it is not known (fail-open). [snoozesLeft] and [canSnooze] are as they were when it started; the alarm core judges a snooze
 * again when it is asked for.
 */
data class Ring(
    val occurrenceId: String,
    val alarmId: String,
    val cycleId: String,
    val title: String?,
    val plannedAt: Instant,
    val startedAt: Instant,
    val until: Instant,
    val mode: RingMode,
    val soundId: String,
    val snoozeMinutes: Int,
    val snoozesLeft: Int,
    val canSnooze: Boolean,
    /** A ring the ledger records as started before (its process ended while it rang): the same cycle, ringing again. */
    val resumed: Boolean = false,
    /** Rung because the alarm core failed on the trigger (ADR 0016 fail-open): nothing of it is in the ledger. */
    val failOpen: Boolean = false,
    /** Without the ringing service (no exact permission, or the service could not start): a limited notification (ADR 0016). */
    val limited: Boolean = false,
)

/** What the person does to a ring. */
enum class RingAction { SNOOZE, DISMISS }

/**
 * The rings under way in this process, in the order they started ([Ring.startedAt], the ledger's: a resumed ring keeps its
 * place, whatever order its trigger came in): what the ringing service plays and the ringing screen shows, oldest first.
 * The ledger stays the record; this is gone with the process, and a ring cut short is rung again from the ledger by the
 * reconcile (a resumed ring).
 */
@Singleton
class ActiveRings @Inject constructor() {
    private val state = MutableStateFlow<List<Ring>>(emptyList())
    val rings: StateFlow<List<Ring>> = state.asStateFlow()

    private val shown = MutableStateFlow(false)

    /** Whether the ringing screen is in front (ADR 0016: the ringing notification then makes no heads-up over it). */
    val screenShown: StateFlow<Boolean> = shown.asStateFlow()

    /** Adds [ring], or puts it in the place of the ring of its occurrence. */
    fun put(ring: Ring) = state.update { list ->
        val at = list.indexOfFirst { it.occurrenceId == ring.occurrenceId }
        val next = if (at < 0) list + ring else list.toMutableList().also { it[at] = ring }
        // Stable: rings that started at the same moment stay in the order they came.
        next.sortedBy { it.startedAt }
    }

    /** Removes the ring of [occurrenceId] when it is of [cycleId]: a ring of another cycle (started since) stays. */
    fun remove(occurrenceId: String, cycleId: String): Ring? {
        var removed: Ring? = null
        state.update { list ->
            list.filterNot { (it.occurrenceId == occurrenceId && it.cycleId == cycleId).also { same -> if (same) removed = it } }
        }
        return removed
    }

    /** Gives the ring of [occurrenceId] of [cycleId] its [title] (known once the device is unlocked); any other stays as it is. */
    fun retitle(occurrenceId: String, cycleId: String, title: String) = state.update { list ->
        list.map { if (it.occurrenceId == occurrenceId && it.cycleId == cycleId) it.copy(title = title) else it }
    }

    operator fun get(occurrenceId: String): Ring? = state.value.firstOrNull { it.occurrenceId == occurrenceId }

    fun isActive(occurrenceId: String, cycleId: String?): Boolean = state.value.any { it.occurrenceId == occurrenceId && it.cycleId == cycleId }

    fun setScreenShown(value: Boolean) {
        shown.value = value
    }
}
