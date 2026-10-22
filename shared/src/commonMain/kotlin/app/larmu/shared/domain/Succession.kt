package app.larmu.shared.domain

import kotlinx.datetime.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days

/**
 * D1 (user decision 2026-10-22) automatic ownership succession, used when the Owner leaves or deletes the account
 * without choosing a successor: Admins first, then Members, each by join time (current membership period). Members whose
 * account deletion is in progress or who were not seen for [INACTIVE_AFTER] are skipped; with nobody left the group is
 * archived. A direct transfer by the Owner bypasses this rule.
 */
object OwnershipSuccession {
    /** "장기 미접속" default (D1 proposal; the server may configure another value): no authenticated request from any of the
     *  member's devices or browsers for this long or longer. */
    val INACTIVE_AFTER: Duration = 30.days

    data class Candidate(
        val userId: String,
        val admin: Boolean,
        val joinedAt: Instant,
        /** Latest activity of any of the member's devices/browsers; null = never seen. */
        val lastActiveAt: Instant?,
        /** Account deletion in progress (or the member is leaving in the same change). */
        val leaving: Boolean,
    )

    fun eligible(c: Candidate, now: Instant, inactiveAfter: Duration = INACTIVE_AFTER): Boolean =
        !c.leaving && c.lastActiveAt != null && now - c.lastActiveAt < inactiveAfter

    /** The new Owner's userId, or null when the group must be archived. Ties on join time go to the smaller userId. */
    fun pick(candidates: List<Candidate>, now: Instant, inactiveAfter: Duration = INACTIVE_AFTER): String? =
        candidates.filter { eligible(it, now, inactiveAfter) }.sortedWith(compareBy({ !it.admin }, { it.joinedAt }, { it.userId })).firstOrNull()?.userId
}
