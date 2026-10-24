package app.larmu.net

import app.larmu.client.ApiResult
import app.larmu.client.newIdempotencyKey
import app.larmu.shared.protocol.GroupCreate
import app.larmu.shared.protocol.GroupDto
import app.larmu.shared.protocol.GroupRole
import app.larmu.shared.protocol.InviteCreate
import app.larmu.shared.protocol.MemberRoleUpdate
import app.larmu.shared.protocol.ProfileUpdate
import app.larmu.shared.protocol.SharingUpdate
import app.larmu.shared.protocol.SuccessionOutcome
import app.larmu.ui.platform.GroupMember
import app.larmu.ui.platform.GroupOccurrence
import app.larmu.ui.platform.GroupResult
import app.larmu.ui.platform.GroupSummary
import app.larmu.ui.platform.GroupView
import app.larmu.ui.platform.GroupsPort
import app.larmu.ui.platform.InviteLink
import app.larmu.ui.platform.InvitePreview
import app.larmu.ui.platform.InviteRefusal
import app.larmu.ui.platform.InviteRules
import app.larmu.ui.platform.InviteSummary
import app.larmu.ui.platform.MemberResponse
import app.larmu.ui.platform.OwnerChange
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The account's groups on Android (I1) over [app.larmu.client.LarmuApi] — every read and write is the server's (D1–D3).
 * Signed out every call answers [GroupResult.SignedOut]; no answer is [GroupResult.NeedsConnection]. The display name a
 * group or an invite shows is the account's one name (D3): changed with `PATCH /account/profile` first when it differs.
 * Turning sharing off while offline waits for I3's outbox (a revoke queued here); for now it says so.
 */
class AndroidGroupsPort(private val network: AndroidNetwork.Graph) : GroupsPort {
    private val api get() = network.api
    private val state = MutableStateFlow<List<GroupSummary>?>(if (network.store.session.value == null) emptyList() else null)
    override val groups: StateFlow<List<GroupSummary>?> = state.asStateFlow()
    /** The viewer's share revision per group: the CAS base of the next sharing write. */
    private val shareRevisions = mutableMapOf<String, Long>()

    init {
        // Sign-in and sign-out change whose groups these are: read again, or nothing at all.
        network.scope.launch { network.store.session.collect { s -> if (s == null) state.value = emptyList() else refresh() } }
    }

    override fun refresh() {
        if (network.store.session.value == null) { state.value = emptyList(); return }
        network.scope.launch { (api.groups() as? ApiResult.Ok)?.let { ok -> state.value = ok.value.groups.map { it.summary() } } }
    }

    private inline fun <R> signedIn(block: () -> GroupResult<R>): GroupResult<R> =
        if (network.store.session.value == null) GroupResult.SignedOut else block()

    override suspend fun group(groupId: String): GroupResult<GroupView> = signedIn {
        when (val r = api.group(groupId)) {
            is ApiResult.Ok -> GroupResult.Ok(r.value.let { d -> GroupView(d.group.summary(), d.members.map { it.member() }) })
            is ApiResult.Failure -> r.result()
        }
    }

    override suspend fun create(name: String, color: Int, displayName: String): GroupResult<GroupSummary> = signedIn {
        rename(displayName)?.let { return it }
        when (val r = api.createGroup(GroupCreate(name, color), newIdempotencyKey())) {
            is ApiResult.Ok -> GroupResult.Ok(r.value.summary()).also { refresh() }
            is ApiResult.Failure -> r.result()
        }
    }

    override suspend fun createInvite(groupId: String, maxUses: Int): GroupResult<InviteLink> = signedIn {
        when (val r = api.createInvite(groupId, InviteCreate(InviteRules.TTL_HOURS, maxUses), newIdempotencyKey())) {
            is ApiResult.Ok -> GroupResult.Ok(InviteLink(r.value.inviteId, InviteRules.url(r.value.token), r.value.expiresAt, r.value.maxUses))
            is ApiResult.Failure -> r.result()
        }
    }

    override suspend fun invites(groupId: String): GroupResult<List<InviteSummary>> = signedIn {
        when (val r = api.invites(groupId)) {
            is ApiResult.Ok -> GroupResult.Ok(r.value.invites.map { InviteSummary(it.inviteId, it.createdAt, it.expiresAt, it.maxUses, it.usedCount, it.revoked) })
            is ApiResult.Failure -> r.result()
        }
    }

    override suspend fun revokeInvite(inviteId: String): GroupResult<Unit> = signedIn {
        when (val r = api.revokeInvite(inviteId, newIdempotencyKey())) {
            is ApiResult.Ok -> GroupResult.Ok(Unit)
            is ApiResult.Failure -> r.result()
        }
    }

    override suspend fun previewInvite(token: String): GroupResult<InvitePreview> = signedIn {
        when (val r = api.previewInvite(token)) {
            is ApiResult.Ok -> GroupResult.Ok(r.value.let { InvitePreview(it.groupName, it.inviterDisplayName, it.memberCount, it.expiresAt, it.alreadyMember) })
            is ApiResult.Failure -> r.result()
        }
    }

    override suspend fun acceptInvite(token: String, displayName: String): GroupResult<GroupSummary> = signedIn {
        rename(displayName)?.let { return it }
        when (val r = api.acceptInvite(token, newIdempotencyKey())) {
            is ApiResult.Ok -> GroupResult.Ok(r.value.summary()).also { refresh() }
            is ApiResult.Failure -> r.result()
        }
    }

    override suspend fun setRole(groupId: String, userId: String, role: GroupRole): GroupResult<GroupView> = signedIn {
        when (val r = api.updateMemberRole(groupId, userId, MemberRoleUpdate(role), newIdempotencyKey())) {
            is ApiResult.Ok -> GroupResult.Ok(GroupView(r.value.group.summary(), r.value.members.map { it.member() })).also { refresh() }
            is ApiResult.Failure -> r.result()
        }
    }

    override suspend fun successor(groupId: String): GroupResult<String?> = signedIn {
        when (val r = api.successionPreview(groupId)) {
            is ApiResult.Ok -> GroupResult.Ok(r.value.takeIf { it.outcome == SuccessionOutcome.TRANSFER }?.successorUserId)
            is ApiResult.Failure -> r.result()
        }
    }

    override suspend fun leave(groupId: String, successorUserId: String?, archive: Boolean): GroupResult<Unit> = signedIn {
        when (val r = api.leaveGroup(groupId, newIdempotencyKey(), successorUserId, archive)) {
            is ApiResult.Ok -> GroupResult.Ok(Unit).also { refresh() }
            is ApiResult.Failure -> r.result()
        }
    }

    override suspend fun setSharing(groupId: String, on: Boolean): GroupResult<GroupSummary> = signedIn {
        val base = shareRevisions[groupId] ?: (api.group(groupId) as? ApiResult.Ok)?.value?.group?.also { it.summary() }?.shareRevision
            ?: return GroupResult.NeedsConnection
        when (val r = api.setSharing(groupId, SharingUpdate(on, base), newIdempotencyKey())) {
            is ApiResult.Ok -> {
                shareRevisions[groupId] = r.value.shareRevision
                val now = state.value?.firstOrNull { it.id == groupId }?.copy(shareResponse = r.value.shareResponse)
                refresh()
                now?.let { GroupResult.Ok(it) } ?: group(groupId).let { g -> if (g is GroupResult.Ok) GroupResult.Ok(g.value.group) else GroupResult.Failed("NOT_FOUND") }
            }
            is ApiResult.Failure -> r.result()
        }
    }

    override suspend fun occurrences(groupId: String): GroupResult<List<GroupOccurrence>> = signedIn {
        when (val r = api.groupOccurrences(groupId)) {
            is ApiResult.Ok -> GroupResult.Ok(r.value.items.map { o ->
                GroupOccurrence(o.occurrenceId, o.alarmId, o.title, o.plannedAt,
                    o.members.map { MemberResponse(it.userId, it.displayName, it.visible, it.status, it.source, it.respondedAt) }, o.hiddenCount, o.publicUpdatedAt)
            })
            is ApiResult.Failure -> r.result()
        }
    }

    /** D3: the account's one name, changed first when the one given differs (null: nothing to do or it worked). */
    private suspend fun rename(displayName: String): GroupResult<Nothing>? {
        val name = displayName.trim()
        if (name.isEmpty() || name == network.store.session.value?.displayName) return null
        val profile = when (val p = api.profile()) {
            is ApiResult.Ok -> p.value
            is ApiResult.Failure -> return p.result()
        }
        if (profile.displayName == name) { network.store.rename(name); return null }
        return when (val r = api.updateProfile(ProfileUpdate(name, profile.profileRevision), newIdempotencyKey())) {
            is ApiResult.Ok -> { network.store.rename(r.value.displayName); null }
            is ApiResult.Failure -> r.result()
        }
    }

    private fun GroupDto.summary(): GroupSummary {
        shareRevisions[groupId] = shareRevision
        return GroupSummary(groupId, name, color, role, memberCount, archived, shareResponse,
            ownerChange?.let { OwnerChange(it.at, it.reason, it.fromDisplayName) })
    }

    private fun app.larmu.shared.protocol.GroupMemberDto.member() =
        GroupMember(userId, displayName, role, joinedAt, me = userId == network.store.session.value?.userId)
}

/** The server's refusals as the screens tell them (codes in server `Groups.kt`). */
internal fun ApiResult.Failure.result(): GroupResult<Nothing> = when {
    status == null -> GroupResult.NeedsConnection
    code == "GROUP_LIMIT_EXCEEDED" -> GroupResult.GroupLimit
    code == "SUCCESSOR_NOT_AVAILABLE" -> GroupResult.SuccessorGone
    code == "INVITE_NOT_FOUND" -> GroupResult.InviteRefused(InviteRefusal.NOT_FOUND)
    code == "INVITE_EXPIRED" || code == "INVITE_EXHAUSTED" -> GroupResult.InviteRefused(InviteRefusal.GONE)
    code == "GROUP_FULL" -> GroupResult.InviteRefused(InviteRefusal.FULL)
    else -> GroupResult.Failed(code)
}
