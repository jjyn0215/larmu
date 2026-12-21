package app.larmu.core.logic.sync

import app.larmu.core.logic.ApplyResult

/** Revisions and epochs (PRD 6.4; SPEC.md 5.1). */
object Revisions {
    /**
     * A copy at [current] (null: none) and an incoming [incoming]: newer applies, the same is a duplicate, older is stale. Each
     * kind (alarm, participation, member state) is compared on its own.
     */
    fun guard(current: Long?, incoming: Long): ApplyResult = when {
        current == null || incoming > current -> ApplyResult.APPLIED
        incoming == current -> ApplyResult.DUPLICATE
        else -> ApplyResult.STALE
    }
}

/** How an incoming membership epoch stands to the current one. */
enum class EpochMatch { MATCH, STALE, AHEAD }

object Epochs {
    /** Equal (null with null too) matches; one side null or an older one is stale; a newer one is ahead. Only a match is taken. */
    fun compare(current: Long?, incoming: Long?): EpochMatch = when {
        current == incoming -> EpochMatch.MATCH
        current == null || incoming == null -> EpochMatch.STALE
        incoming < current -> EpochMatch.STALE
        else -> EpochMatch.AHEAD
    }
}
