package app.larmu.shared.domain

import kotlinx.datetime.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * PRD 7.3 실행 보고 (`POST /sync/acks` executions): a device that rings an account's occurrence says so when the ring starts and
 * every [HEARTBEAT] while it rings, and how it ended. The server takes a RINGING report fresher than
 * [MemberActionGate.RINGING_EVIDENCE_MAX_AGE] as "rings now": HIGH STOP/SNOOZE to that device, a group snooze's evidence.
 */
object ExecutionReporting {
    /** The RINGING report again this often while the ring lasts, under the server's 30 s evidence age. */
    val HEARTBEAT: Duration = 20.seconds

    /** A beat not answered by then counts as unanswered: its group reach is dropped (held again), and the next beat still comes on time. */
    val ANSWER_TIMEOUT: Duration = 15.seconds

    /**
     * The report's `executionSeq` (the server keeps the highest per device and occurrence): its wall-clock milliseconds, never at or
     * below the [last] one this process used. A process that starts again (a resumed ring) continues above the earlier one's.
     */
    fun nextSeq(last: Long, now: Instant): Long = maxOf(last + 1, now.toEpochMilliseconds())
}

/**
 * Whether a group dismiss / snooze of one occurrence by this member would reach anyone else (개정 10 보류): the server's
 * [FanOutPlanner.reaches] for each type, answered to a RINGING report ([app.larmu.shared.protocol.OccurrenceReach]) and taken
 * here at [at] (this device's clock). Only booleans: no member, count or consent of anyone is told.
 */
data class GroupReach(val dismiss: Boolean, val snooze: Boolean, val at: Instant) {
    fun reaches(type: ActionType): Boolean = if (type == ActionType.DISMISS) dismiss else snooze

    companion object {
        /**
         * An answer older than this is not used. The client keeps only the latest answer and drops it at once when a beat goes
         * unanswered ([ExecutionReporting.ANSWER_TIMEOUT]); while beats are answered the next answer comes within a heartbeat and
         * its timeout. This bounds an answer that nothing replaced or dropped (the beats stopped without a failure).
         */
        val MAX_AGE: Duration = 45.seconds

        /**
         * The scope the ringing screen's action goes with: [requested] as set, except a group action that a fresh answer says
         * reaches no one — this user's devices only, sent at once with nothing held. No answer (offline, before the first unlock,
         * an older server) or an old one: as set, held as before.
         */
        fun scope(requested: ActionScope, type: ActionType, reach: GroupReach?, now: Instant): ActionScope {
            if (requested != ActionScope.CONSENTED_GROUP || reach == null) return requested
            val age = now - reach.at
            return if (age >= Duration.ZERO && age <= MAX_AGE && !reach.reaches(type)) ActionScope.SELF_DEVICES else requested
        }
    }
}
