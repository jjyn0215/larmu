package app.larmu.core.logic

import java.time.Duration

/** The behaviour constants (PRD 3.1, shared/fixtures SPEC.md 2.6). */
object AlarmRules {
    /** A ring may still start this long after its time (`late ≤ 10 min`). */
    val LATE_RING_WINDOW: Duration = Duration.ofMinutes(10)

    /** An occurrence closes at `plannedAt + 60 min` (closed from that moment). */
    val OCCURRENCE_LIFETIME: Duration = Duration.ofMinutes(60)

    /** One ring lasts at most this long (and never past the occurrence's close). */
    val RING_CYCLE_MAX: Duration = Duration.ofMinutes(10)

    /** The snooze lengths one may choose, in minutes. */
    val SNOOZE_STEPS: List<Int> = listOf(1, 2, 3, 4, 5, 10, 15, 20, 25, 30)

    /** An alarm's snooze setting (minutes) and its default. */
    val ALARM_SNOOZE_MINUTES: List<Int> = listOf(5, 10, 15)
    const val DEFAULT_SNOOZE_MINUTES = 5

    /** Snoozes of one occurrence for one person, their own and remote together. */
    const val TOTAL_SNOOZE_LIMIT = 3

    /** Remote snoozes of one occurrence for one person. */
    const val REMOTE_SNOOZE_LIMIT = 2

    /** Occurrences registered ahead with the OS. */
    const val SCHEDULED_AHEAD = 2

    /** The occurrence plan's algorithm (planAlgorithmVersion): its rule and IDs (ADR 0005). */
    const val PLAN_ALGORITHM_VERSION = 1

    fun expiresAt(plannedAt: java.time.Instant): java.time.Instant = plannedAt + OCCURRENCE_LIFETIME
}

/** What a person does to an occurrence. */
enum class ActionType { DISMISS, SNOOZE }
