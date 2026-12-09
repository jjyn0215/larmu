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
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.storage.RevocationKind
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The account's groups (I1; M10 L9: shared by Android and the desktop) over [app.larmu.client.LarmuApi] — every read and write is the server's (D1–D3).
 * Signed out every call answers [GroupResult.SignedOut]; no answer is [GroupResult.NeedsConnection]. The display name a
 * group or an invite shows is the account's one name (D3): changed with `PATCH /account/profile` first when it differs.
 * Turning response sharing off is a revocation (FR-025, design/final 철회 outbox): off here at once, queued in the account's
 * ledger (`SHARE_OFF`), sent first and ended only with its answer; the sharing a group shows is that queued off, else the
 * server's value as last read (kept in the ledger, only a newer share revision replaces it). Turning it on is online.
 */
class AccountGroupsPort(private val network: AppGraph) : GroupsPort {
    private val api get() = network.api
    private val state = MutableStateFlow<List<GroupSummary>?>(if (network.store.session.value == null) emptyList() else null)
    override val groups: StateFlow<List<GroupSummary>?> = state.asStateFlow()

    init {
        // Another account (or none) has other groups: nothing of the last one is kept (I1 review 5), then read again.
        network.scope.launch {
            network.store.session.distinctUntilChangedBy { it?.userId }.collect { s ->
                state.value = if (s == null) emptyList() else null
                if (s != null) refresh()
            }
        }
    }

    override fun refresh() {
        if (network.store.session.value == null) { state.value = emptyList(); return }
        val userId = network.store.session.value?.userId
        network.scope.launch {
            (api.groups() as? ApiResult.Ok)?.let { ok ->
                val list = ok.value.groups.map { it.summary() }
                if (network.store.session.value?.userId == userId && userId != null) {
                    network.memberships.replaceGroups(userId, ok.value.groups) // messages are checked against these
                    state.value = list // an answer for the account that asked
                }
            }
        }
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
            is ApiResult.Ok -> GroupResult.Ok(r.value.let { InvitePreview(it.groupName, it.inviterDisplayName, it.memberCount, it.expiresAt, it.alreadyMember, it.alarmCount, it.orb) })
            is ApiResult.Failure -> r.result()
        }
    }

    override suspend fun acceptInvite(token: String, displayName: String): GroupResult<GroupSummary> = signedIn {
        rename(displayName)?.let { return it }
        when (val r = api.acceptInvite(token, newIdempotencyKey())) {
            // The group's alarms come with the sync: started now, so 참여할 알람 고르기 lists them without waiting for a push.
            is ApiResult.Ok -> GroupResult.Ok(r.value.summary()).also { refresh(); network.sync() }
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
            // Its alarms go at once, as the sheet says: a snapshot read after this is what forgets them (no cursor: the next sync takes it if this one fails).
            is ApiResult.Ok -> GroupResult.Ok(Unit).also {
                network.store.session.value?.let { network.fetcher.needSnapshot(it.userId) }
                refresh()
                network.sync()
            }
            is ApiResult.Failure -> r.result()
        }
    }

    override suspend fun delete(groupId: String): GroupResult<Unit> = signedIn {
        when (val r = api.deleteGroup(groupId, newIdempotencyKey())) {
            // As after leaving: its alarms go with a snapshot read after this, the list without it.
            is ApiResult.Ok -> GroupResult.Ok(Unit).also {
                network.store.session.value?.let { network.fetcher.needSnapshot(it.userId) }
                refresh()
                network.sync()
            }
            is ApiResult.Failure -> r.result()
        }
    }

    override suspend fun setSharing(groupId: String, on: Boolean): GroupResult<GroupSummary> = withContext(Dispatchers.IO) { sharing(groupId, on) }

    private suspend fun sharing(groupId: String, on: Boolean): GroupResult<GroupSummary> = signedIn {
        val userId = network.store.session.value!!.userId
        if (!on) {
            // Off: at once here, whatever the connection; the server is told first thing (fail-safe there: no revision check).
            val body = ProtocolJson.strict.encodeToString(SharingUpdate.serializer(), SharingUpdate(false, network.ledger.shareRevision(userId, groupId) ?: 0))
            if (!network.ledger.queueOff(userId, RevocationKind.SHARE_OFF, groupId, body, newIdempotencyKey())) return GroupResult.Failed("LOCKED")
            val off = state.value?.firstOrNull { it.id == groupId }?.copy(shareResponse = false)
            state.value = state.value?.map { if (it.id == groupId) it.copy(shareResponse = false) else it }
            network.flush()
            refresh()
            return off?.let { GroupResult.Ok(it) } ?: group(groupId).let { g -> if (g is GroupResult.Ok) GroupResult.Ok(g.value.group) else GroupResult.Failed("NOT_FOUND") }
        }
        // On: a queued off of this group goes first; while it cannot, turning on waits for the connection too.
        network.flush()
        if (network.ledger.offPending(userId, RevocationKind.SHARE_OFF, groupId)) return GroupResult.NeedsConnection
        // The CAS base is the ledger's share revision — one source, moved by every answer, the queued off's sent in the background
        // too (I1 re-review Low 1); never known yet: read the group (which stores it).
        val base = network.ledger.shareRevision(userId, groupId) ?: (api.group(groupId) as? ApiResult.Ok)?.value?.group?.let { it.summary(); network.ledger.shareRevision(userId, groupId) }
            ?: return GroupResult.NeedsConnection
        when (val r = api.setSharing(groupId, SharingUpdate(on, base), newIdempotencyKey())) {
            is ApiResult.Ok -> {
                network.ledger.serverSharing(userId, groupId, r.value.shareResponse, r.value.shareRevision)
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

    /** What a group shows; its sharing is a queued off, else the server's (stored in the ledger, newer revisions only). */
    private suspend fun GroupDto.summary(): GroupSummary {
        val userId = network.store.session.value?.userId
        userId?.let { network.memberships.put(it, groupId, membershipEpoch) }
        val share = withContext(Dispatchers.IO) {
            userId?.let { network.ledger.serverSharing(it, groupId, shareResponse, shareRevision); network.ledger.sharing(it, groupId) }
        } ?: shareResponse
        return GroupSummary(groupId, name, color, role, memberCount, archived, share,
            ownerChange?.let { OwnerChange(it.at, it.reason, it.fromDisplayName) })
    }

    private fun app.larmu.shared.protocol.GroupMemberDto.member() =
        GroupMember(userId, displayName, role, joinedAt, me = userId == network.store.session.value?.userId)
}

/** The server's refusals as the screens tell them (codes in server `Groups.kt`). */
internal fun ApiResult.Failure.result(): GroupResult<Nothing> = when {
    revokedSession -> GroupResult.SignedOut // S1-d5: the session was ended elsewhere (the account ends here, the reason is told)
    status == null -> GroupResult.NeedsConnection
    code == "GROUP_LIMIT_EXCEEDED" -> GroupResult.GroupLimit
    code == "SUCCESSOR_NOT_AVAILABLE" -> GroupResult.SuccessorGone
    code == "INVITE_NOT_FOUND" -> GroupResult.InviteRefused(InviteRefusal.NOT_FOUND)
    code == "INVITE_EXPIRED" || code == "INVITE_EXHAUSTED" -> GroupResult.InviteRefused(InviteRefusal.GONE)
    code == "GROUP_FULL" -> GroupResult.InviteRefused(InviteRefusal.FULL)
    else -> GroupResult.Failed(code)
}
