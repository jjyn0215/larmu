package app.larmu.ui.platform

import app.larmu.shared.domain.DraftContent

/**
 * A group alarm's schedule as its Owners and Admins change it (A6, design `saveDraft`): a new alarm in a group or a change
 * to a confirmed one. Online the server takes it (CAS on the confirmed revision; a 409 compares — I3); offline it is kept
 * on this device as a pending draft ([app.larmu.shared.domain.DraftPolicy]) and the confirmed schedule keeps ringing,
 * members get nothing until it is sent. Before sign-in and the sync (I1, I3) every call answers [ScheduleSave.SignedOut].
 */
interface GroupSchedulePort {
    /** The draft kept for [alarmId] (an offline change, or one the server refused), null when there is none. */
    suspend fun draft(alarmId: String): ScheduleDraft?

    /**
     * [alarmId] null: a new alarm in [groupId] (its creator does not join it, design `edit.groupHint`). [base]: the schedule at
     * [baseRevision] the edit started from (the confirmed one the editor opened; null when it edits a kept draft, which keeps
     * its own) — a 409's comparison starts from it, not from what this device has confirmed since.
     */
    suspend fun save(alarmId: String?, groupId: String, content: DraftContent, baseRevision: Long, base: DraftContent? = null): ScheduleSave

    /** Throws the kept draft away; the confirmed schedule stays as it is. */
    suspend fun dropDraft(alarmId: String): Boolean

    /**
     * Deletes the confirmed group alarm [alarmId] for every member (`DELETE /alarms/{id}`, Owners and Admins). Online only —
     * no draft is kept (design `offline.groupDelete`) — and never undone: the server keeps the tombstone (NFR-004). A change
     * made elsewhere meanwhile does not stop it (a deletion wins, as for a personal alarm). Once taken it is applied here at
     * once: its future rings go; one ringing or snoozed now is ended by each person.
     */
    suspend fun delete(alarmId: String): GroupDelete = GroupDelete.Failed
}

sealed interface GroupDelete {
    data object Deleted : GroupDelete
    /** No connection: nothing was deleted. */
    data object NeedsConnection : GroupDelete
    /** Not an Owner or Admin of the group (any more), or the group was archived. */
    data object Forbidden : GroupDelete
    data object SignedOut : GroupDelete
    data object Failed : GroupDelete
}

/** A kept draft: what it would change [baseRevision] to; [rejected] the server refused it (no admin role any more). */
data class ScheduleDraft(val content: DraftContent, val baseRevision: Long, val rejected: Boolean)

sealed interface ScheduleSave {
    /** The server took it: [revision] is the confirmed one now. */
    data class Saved(val alarmId: String, val revision: Long) : ScheduleSave
    /** Kept as a pending draft (offline): sent when online. [isNew]: the alarm is not in the group yet. */
    data class Drafted(val alarmId: String, val isNew: Boolean) : ScheduleSave
    /** The schedule changed on the server first (409, I3-5): kept as a comparison ([ConflictPort]); the latest rings meanwhile. */
    data class Conflict(val alarmId: String) : ScheduleSave
    /** Not an Owner or Admin of the group (any more). */
    data object Forbidden : ScheduleSave
    data object SignedOut : ScheduleSave
    data object Failed : ScheduleSave
}
