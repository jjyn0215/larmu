package app.larmu.core.data.sync

import app.larmu.core.data.db.AccountOwnStateEntity
import app.larmu.core.logic.ring.OwnKind

/**
 * ADR 0044 decision 9: whether a ledger built from the events agrees with the ledger a snapshot gives. Every table is the same
 * but for the own states' remote snooze counts, which the events do not always carry (decision 5: a remote snooze's only
 * carrier is a command the server leaves out once expired, the cursor moving on): there the events' ledger may hold fewer,
 * never more, and may lack a snapshot's row whose only content is that count (NONE at revision 0, nothing else). Null when
 * they agree, else what differs. The contract and ledger tests use it; equal views agree.
 */
internal fun disagreement(events: AccountView, snapshot: AccountView): String? {
    if (events.copy(ownStates = emptyList()) != snapshot.copy(ownStates = emptyList())) {
        return "the tables but the own states differ:\n  events:   ${events.copy(ownStates = emptyList())}\n  snapshot: ${snapshot.copy(ownStates = emptyList())}"
    }
    val mine = events.ownStates.associateBy { it.occurrenceId }
    val theirs = snapshot.ownStates.associateBy { it.occurrenceId }
    for (id in mine.keys + theirs.keys) {
        val e = mine[id]
        val s = theirs[id]
        when {
            s == null -> return "own state $id only in the events' ledger: $e"
            e == null -> if (!countOnly(s)) return "own state $id missing from the events' ledger: $s"
            e.copy(remoteSnoozeCount = 0) != s.copy(remoteSnoozeCount = 0) -> return "own state $id differs:\n  events:   $e\n  snapshot: $s"
            e.remoteSnoozeCount > s.remoteSnoozeCount -> return "own state $id has more remote snoozes than the server's: $e, $s"
        }
    }
    return null
}

/** A row the server made when an action locked the member, with nothing but the gate's remote count on it. */
private fun countOnly(s: AccountOwnStateEntity) = s.kind == OwnKind.NONE.name && s.revision == 0L && s.ownSnoozeCount == 0 &&
    s.snoozeUntil == null && s.actionAt == null && s.lastActionId == null
