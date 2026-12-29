package app.larmu.core.alarm

/**
 * How many alarms the alarm core lets itself hold in AlarmManager, which takes 500 from one app and refuses the next (ADR 0037).
 * [total]: every reservation; [planned]: the planned occurrences among them, nearest first. The rest of [total] is the room of
 * the rings under way (snoozes, late and resumed rings), which they widen when they need more by taking the place of the
 * farthest planned occurrences. What stands or came whatever the budget (an alarm about to come, an occurrence whose trigger
 * came) is counted before anything is chosen. An occurrence counts the alarms it may hold once the pass has handled it: one,
 * or two where both may stand (API 31–32).
 */
data class ReservationBudget(val total: Int, val planned: Int) {
    init {
        require(planned in 1..total) { "planned must be within 1..total" }
    }

    companion object {
        /**
         * 500 less 20 for alarms the budget does not count (WorkManager's force-stop alarm on API 29, the old app's until R5
         * clears them, an alarm a deferred occurrence about to come keeps, one a refusal left to an occurrence no longer planned),
         * and 400 of the 480 for planned occurrences, which leaves 80 to the rings under way. 400 alarms, not occurrences: with
         * one alarm each, the next two occurrences of up to 200 alarms (PRD 6.3.2), nearest first beyond that; on API 31–32 an
         * occurrence may hold two (the pair; every occurrence without the exact permission), and fewer fit.
         */
        val DEFAULT = ReservationBudget(total = 480, planned = 400)
    }
}
