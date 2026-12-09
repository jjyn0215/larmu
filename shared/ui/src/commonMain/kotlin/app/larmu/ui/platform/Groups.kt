package app.larmu.ui.platform

import app.larmu.shared.domain.MemberStatus
import app.larmu.shared.domain.ResponseVisibility
import app.larmu.shared.protocol.GroupRole
import app.larmu.shared.protocol.OwnerChangeReason
import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.Instant

/**
 * The account's groups (A6, server `/groups`·`/invites`, D1–D3). Everything here is the server's: reads and writes need the
 * signed-in account and a connection (sign-in is I1), so before that the list is empty and every call answers
 * [GroupResult.SignedOut] or [GroupResult.NeedsConnection]. Display names are the account's one name (D3), passed with the
 * write that shows it (making a group, accepting an invite).
 */
interface GroupsPort {
    /** The groups this account is a member of, null while the first read runs; empty when signed out. */
    val groups: StateFlow<List<GroupSummary>?>
    fun refresh()
    suspend fun group(groupId: String): GroupResult<GroupView>
    /** The maker becomes Owner; sharing, participation and remote consent all start off (design `gn.rule*`). */
    suspend fun create(name: String, color: Int, displayName: String): GroupResult<GroupSummary>
    /** [InviteRules.TTL_HOURS] and [maxUses] (1 by default, at most the seats left). The link is shown once. */
    suspend fun createInvite(groupId: String, maxUses: Int): GroupResult<InviteLink>
    suspend fun invites(groupId: String): GroupResult<List<InviteSummary>>
    suspend fun revokeInvite(inviteId: String): GroupResult<Unit>
    /** What a link shows before joining; the token goes in a request body only, never in a URL or a log. */
    suspend fun previewInvite(token: String): GroupResult<InvitePreview>
    suspend fun acceptInvite(token: String, displayName: String): GroupResult<GroupSummary>
    /** Owner only. [GroupRole.OWNER] hands the group over at once (D1: no request, no acceptance); the Owner becomes Admin. */
    suspend fun setRole(groupId: String, userId: String, role: GroupRole): GroupResult<GroupView>
    /** Owner only, for the leave screens: who would get the group if the Owner left now (null: no one can, it would close). */
    suspend fun successor(groupId: String): GroupResult<String?>
    /**
     * Leave. An Owner names [successorUserId] (the one shown, D1), or [archive]s — closes it, only while no one can take over
     * (PRD rev 13: else [GroupResult.Failed] `ARCHIVE_NOT_ALLOWED`) — or leaves it to the automatic succession.
     * [GroupResult.SuccessorGone]: that member left meanwhile — pick again.
     */
    suspend fun leave(groupId: String, successorUserId: String?, archive: Boolean): GroupResult<Unit>
    /**
     * The Owner alone deletes the group with its alarms and records (PRD rev 13). [GroupResult.Failed] `GROUP_NOT_EMPTY`: someone
     * joined meanwhile.
     */
    suspend fun delete(groupId: String): GroupResult<Unit>
    /** Showing my responses to the group: on only online (after the explanation); off at once, queued when offline. */
    suspend fun setSharing(groupId: String, on: Boolean): GroupResult<GroupSummary>

    /**
     * Today's occurrences of the group's alarms (display zone) with the responses I may see — mine and those of members who
     * share (D4: the server never sends the others, only how many — [GroupOccurrence.hiddenCount]).
     */
    suspend fun occurrences(groupId: String): GroupResult<List<GroupOccurrence>>
}

/** `GET /groups/{id}/occurrences`: [publicUpdatedAt] moves only with responses that are shown (FR-012, G5). */
data class GroupOccurrence(
    val occurrenceId: String,
    val alarmId: String,
    val title: String,
    val plannedAt: Instant,
    val responses: List<MemberResponse>,
    val hiddenCount: Int,
    val publicUpdatedAt: Instant?,
)

/** One member's status as I may see it; [visible] false only for my own row while I do not share (나만 보여요). */
data class MemberResponse(
    val userId: String,
    val displayName: String,
    val visible: Boolean,
    val status: MemberStatus?,
    val source: ResponseVisibility.Source?,
    val respondedAt: Instant?,
)

/** A group as one member sees it (`GroupDto`): [role], [shareResponse] are the viewer's own. */
data class GroupSummary(
    val id: String,
    val name: String,
    /** Orb colour index 0..5 (D2); null for groups made before colours were stored ([app.larmu.ui.groups.orbIndex]). */
    val color: Int?,
    val role: GroupRole,
    val memberCount: Int,
    val archived: Boolean = false,
    val shareResponse: Boolean = false,
    /** Why the current Owner got the group, for the “you are the Owner now” banner (G9b). */
    val ownerChange: OwnerChange? = null,
) {
    /** Owner or Admin of a group that is not archived (closed: read-only, no schedules, invites or roles). */
    val canEditSchedule: Boolean get() = (role == GroupRole.OWNER || role == GroupRole.ADMIN) && !archived
}

/** [fromName] is null when the previous Owner deleted the account. */
data class OwnerChange(val at: Instant, val reason: OwnerChangeReason, val fromName: String?)

data class GroupMember(val userId: String, val displayName: String, val role: GroupRole, val joinedAt: Instant, val me: Boolean = false) {
    val initial: String get() = displayName.trim().take(1).ifEmpty { "?" }
}

data class GroupView(val group: GroupSummary, val members: List<GroupMember>)

/** A new link: [url] is shown and shared once, only its hash stays on the server. */
data class InviteLink(val inviteId: String, val url: String, val expiresAt: Instant, val maxUses: Int)

data class InviteSummary(val inviteId: String, val createdAt: Instant, val expiresAt: Instant, val maxUses: Int, val usedCount: Int, val revoked: Boolean)

/** [alarmCount], [orb] (S1-d8): how many alarms, never which (PRD 5.3), and the orb's colour 0..5 worked out by the server; null from an older server. */
data class InvitePreview(
    val groupName: String, val inviterName: String?, val memberCount: Int, val expiresAt: Instant, val alreadyMember: Boolean,
    val alarmCount: Int? = null, val orb: Int? = null,
) {
    /** The count the preview says: none at zero, from an older server, or to a member (as the web). */
    val alarmsShown: Int? get() = alarmCount?.takeIf { it > 0 && !alreadyMember }
}

/** Why an invite cannot be used (server 404/410/409/422). */
enum class InviteRefusal { NOT_FOUND, GONE, FULL, ALREADY_MEMBER }

sealed interface GroupResult<out T> {
    data class Ok<T>(val value: T) : GroupResult<T>
    /** No account yet (sign-in is I1): the screens offer to start one. */
    data object SignedOut : GroupResult<Nothing>
    /** A server write with no connection: nothing changed (`offline.write`). */
    data object NeedsConnection : GroupResult<Nothing>
    /** 422 GROUP_LIMIT_EXCEEDED: at most [InviteRules.GROUPS_PER_ACCOUNT] groups. */
    data object GroupLimit : GroupResult<Nothing>
    /** 422 SUCCESSOR_NOT_AVAILABLE: the member chosen to take over left or is being deleted. */
    data object SuccessorGone : GroupResult<Nothing>
    data class InviteRefused(val reason: InviteRefusal) : GroupResult<Nothing>
    data class Failed(val code: String) : GroupResult<Nothing>
}

/**
 * Invite and size rules the web uses too (web `groups/GroupMembers.tsx`, orchestrator decision 2026-10-23): a link lasts 7 days
 * (the server's longest) and is good for **one** use by default — a leaked many-use link is the bigger risk — and the inviter
 * may pick more, up to the seats left.
 */
object InviteRules {
    const val TTL_HOURS = 168
    const val DEFAULT_USES = 1
    const val MEMBERS_PER_GROUP = 20
    const val GROUPS_PER_ACCOUNT = 10
    const val ORIGIN = "https://larmu.app"

    fun seats(memberCount: Int): Int = (MEMBERS_PER_GROUP - memberCount).coerceAtLeast(0)

    /** The token stays in the fragment: browsers and servers never send or log it (m4-api-gap 2.3). */
    fun url(token: String): String = "$ORIGIN/invite#$token"

    /** The token of `https://larmu.app/invite#<token>`, null for anything else. */
    fun token(url: String): String? {
        val prefix = "$ORIGIN/invite#"
        if (!url.startsWith(prefix)) return null
        return url.removePrefix(prefix).takeIf { it.isNotEmpty() && it.all { c -> c.isLetterOrDigit() || c == '-' || c == '_' } }
    }
}
