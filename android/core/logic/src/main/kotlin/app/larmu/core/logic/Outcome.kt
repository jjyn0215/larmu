package app.larmu.core.logic

/** What a reducer did with an input (SPEC.md 2.5): applied, already applied (idempotent), stale (dropped), or refused. */
enum class ApplyResult { APPLIED, DUPLICATE, STALE, REJECTED }

/** A reducer's answer: [reason] says why when [result] is [ApplyResult.REJECTED] (a code such as `TERMINAL`). */
data class Outcome(val result: ApplyResult, val reason: String? = null) {
    companion object {
        val APPLIED = Outcome(ApplyResult.APPLIED)
        val DUPLICATE = Outcome(ApplyResult.DUPLICATE)
        val STALE = Outcome(ApplyResult.STALE)
        fun rejected(reason: String) = Outcome(ApplyResult.REJECTED, reason)
    }
}

/** Where an action reaches: one's own devices, or also the members who consented (PRD 3.1). */
enum class ActionScope { SELF_DEVICES, CONSENTED_GROUP }

/** Whose alarm it is: a person's own, or a group's. */
enum class AlarmScope { PERSONAL, GROUP }
