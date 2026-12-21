package app.larmu.core.logic.ring

import app.larmu.core.logic.AlarmRules
import java.time.Duration
import java.time.Instant

/** What to do with an occurrence found when the app comes back (PRD 3.1, 6.3.9; SPEC.md 4.1). */
enum class RecoveryAction { ALREADY_HANDLED, SCHEDULE, LATE_RING, MISSED, EXPIRED }

object Recovery {
    /**
     * With `late = now − plannedAt`: handled first; ahead → schedule it; up to 10 min late (its moment included) → ring late;
     * later but before the close (60 min) → missed; from the close on → expired.
     */
    fun decide(plannedAt: Instant, now: Instant, handled: Boolean): RecoveryAction {
        if (handled) return RecoveryAction.ALREADY_HANDLED
        if (now < plannedAt) return RecoveryAction.SCHEDULE
        val late = Duration.between(plannedAt, now)
        return when {
            late <= AlarmRules.LATE_RING_WINDOW -> RecoveryAction.LATE_RING
            late < AlarmRules.OCCURRENCE_LIFETIME -> RecoveryAction.MISSED
            else -> RecoveryAction.EXPIRED
        }
    }
}
