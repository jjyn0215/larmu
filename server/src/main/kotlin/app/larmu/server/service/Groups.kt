package app.larmu.server.service

import app.larmu.server.Crypto
import app.larmu.server.db.Alarms
import app.larmu.server.db.Groups as GroupsTable
import app.larmu.server.db.Invites
import app.larmu.server.db.Memberships
import app.larmu.server.db.Users
import app.larmu.server.db.instant
import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.server.db.uuid
import app.larmu.server.http.badRequest
import app.larmu.server.http.conflict
import app.larmu.server.http.forbidden
import app.larmu.server.http.gone
import app.larmu.server.http.notFound
import app.larmu.server.http.policy
import app.larmu.server.http.tooMany
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmEditor
import app.larmu.shared.domain.ConsentPolicy
import app.larmu.shared.domain.EditResult
import app.larmu.shared.domain.OwnershipSuccession
import app.larmu.shared.protocol.GroupCreate
import app.larmu.shared.protocol.GroupDetail
import app.larmu.shared.protocol.GroupDto
import app.larmu.shared.protocol.GroupList
import app.larmu.shared.protocol.GroupMemberDto
import app.larmu.shared.protocol.GroupRole
import app.larmu.shared.protocol.GroupUpdate
import app.larmu.shared.protocol.InviteCreate
import app.larmu.shared.protocol.InviteCreated
import app.larmu.shared.protocol.InviteDto
import app.larmu.shared.protocol.InviteList
import app.larmu.shared.protocol.InvitePreview
import app.larmu.shared.protocol.MemberRoleUpdate
import app.larmu.shared.protocol.MessageType
import app.larmu.shared.protocol.OwnerChangeDto
import app.larmu.shared.protocol.OwnerChangeReason
import app.larmu.shared.protocol.ParticipationChanged
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.SharingChanged
import app.larmu.shared.protocol.SharingDto
import app.larmu.shared.protocol.SharingUpdate
import app.larmu.shared.protocol.SuccessionOutcome
import app.larmu.shared.protocol.SuccessionPreview
import app.larmu.shared.protocol.SyncFetchReason
import kotlinx.datetime.Instant
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.greater
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import java.util.UUID
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** How many succession previews one user may ask for per hour (S1-a review: no polling of others' activity). */
const val SUCCESSION_PREVIEW_PER_HOUR = 20

/** How many times one account may read one invite's preview per hour (S1-d8: no watching a group's alarm count change). */
const val INVITE_PREVIEW_PER_HOUR = 30

/**
 * The group's orb colour 0..5, as ui-contract/tokens.json `orb` has it (the web's and shared/ui's orbIndex, same examples): the
 * stored colour, else the group ID's last 4 hex digits mod 6. Here for the invite preview, which gives a stranger no group ID.
 */
internal fun orbIndex(color: Int?, groupId: String): Int {
    if (color != null && color in 0..5) return color
    return (groupId.filter { it in '0'..'9' || it.lowercaseChar() in 'a'..'f' }.takeLast(4).ifEmpty { "0" }).toInt(16) % 6
}

/** The MEMBERSHIP_ENDED reason of an Owner who deleted the group (PRD rev 13): re-applied after a restore by deleting it again. */
const val GROUP_DELETED = "GROUP_DELETED"

/** A succession preview answer is kept this long unless the group's membership changes (S1-a re-review). */
val SUCCESSION_PREVIEW_TTL = 24.hours

/** An Owner's explicit leave choice, journaled as `successor=<uuid>` or `archive` (PRD 6.7 re-application). */
data class OwnerChoice(val successor: UUID?, val archive: Boolean) {
    fun encode() = if (archive) "archive" else "successor=$successor"

    companion object {
        fun decode(detail: String?): OwnerChoice? {
            val tokens = detail?.split(' ').orEmpty()
            if ("archive" in tokens) return OwnerChoice(null, archive = true)
            val id = tokens.firstOrNull { it.startsWith("successor=") }?.removePrefix("successor=") ?: return null
            return runCatching { UUID.fromString(id) }.getOrNull()?.let { OwnerChoice(it, archive = false) }
        }
    }
}

class Groups(private val app: App) {
    private val clock get() = app.clock

    private class CachedPreview(val membership: String, val at: Instant, val preview: SuccessionPreview)

    /** (owner, group) → last preview; single JVM, a restart only means one fresh computation. */
    private val previews = java.util.concurrent.ConcurrentHashMap<Pair<UUID, UUID>, CachedPreview>()

    fun Transaction.groupRow(groupId: UUID, forUpdate: Boolean = false): ResultRow? {
        val q = GroupsTable.selectAll().where { GroupsTable.id eq groupId }
        return (if (forUpdate) q.forUpdate() else q).singleOrNull()
    }

    /** Current member or 404: non-members never learn whether a group exists (PRD 8 IDOR). */
    fun Transaction.requireMember(p: Principal, groupId: UUID, forUpdate: Boolean = false): MembershipRow =
        activeMembership(groupId, p.userId, forUpdate) ?: notFound()

    /**
     * Owner/Admin of a non-archived group; a plain Member is 403. A group deleted while this waited for its row is 404, as for
     * anyone who is no longer in it (PRD rev 13).
     */
    fun Transaction.requireManager(p: Principal, groupId: UUID): Pair<MembershipRow, ResultRow> {
        val m = requireMember(p, groupId)
        if (m.role == GroupRole.MEMBER) forbidden("ROLE_REQUIRED")
        val group = groupRow(groupId, forUpdate = true) ?: notFound()
        if (group[GroupsTable.archivedAt] != null) policy("GROUP_ARCHIVED")
        return m to group
    }

    /** [m]'s view of the group; one deleted meanwhile (PRD rev 13) is 404. */
    fun Transaction.groupDto(groupId: UUID, m: MembershipRow): GroupDto = dtoOf(groupRow(groupId) ?: notFound(), groupId, m)

    private fun Transaction.dtoOf(g: ResultRow, groupId: UUID, m: MembershipRow): GroupDto {
        return GroupDto(groupId.toString(), g[GroupsTable.name], g[GroupsTable.revision], m.role, activeMembers(groupId).size,
            g[GroupsTable.archivedAt] != null, m.epoch, m.shareResponse, m.shareRevision, m.successorConsent,
            color = g[GroupsTable.color], ownerChange = if (m.role == GroupRole.OWNER) ownerChange(g) else null)
    }

    /**
     * G9b: why the viewing Owner has the group (only the current Owner sees it, design/final owner-new). The previous Owner's
     * name is their current one and only while that account is active: a deleted account (AUTO_DELETED, or a successor
     * chosen in the deletion flow) never shows a name.
     */
    private fun Transaction.ownerChange(g: ResultRow): OwnerChangeDto? {
        val at = g[GroupsTable.ownerChangedAt] ?: return null
        val reason = g[GroupsTable.ownerChangeReason]?.let { runCatching { OwnerChangeReason.valueOf(it) }.getOrNull() } ?: return null
        val from = g[GroupsTable.previousOwnerId]?.let { id ->
            Users.selectAll().where { Users.id eq id }.singleOrNull()?.takeIf { it[Users.deletionStatus] == "ACTIVE" }?.get(Users.displayName)
        }
        return OwnerChangeDto(at, reason, from)
    }

    /** D2: orb color index 0..5 (null = the client's groupId-hashed fallback). */
    private fun validColor(color: Int?) {
        if (color != null && color !in 0..5) badRequest("INVALID_COLOR")
    }

    private fun Transaction.activeGroupCount(userId: UUID): Long =
        Memberships.selectAll().where { (Memberships.userId eq userId) and Memberships.removedAt.isNull() }.count()

    fun validGroupName(name: String): String {
        val t = name.trim()
        if (t.codePointCount(0, t.length) !in 1..60 || t.any { it.isISOControl() }) badRequest("INVALID_GROUP_NAME")
        return t
    }

    fun Transaction.create(p: Principal, req: GroupCreate, requestId: String): GroupDto {
        val name = validGroupName(req.name)
        validColor(req.color)
        Users.selectAll().where { Users.id eq p.userId }.forUpdate().single()
        if (activeGroupCount(p.userId) >= entitlements(app, p.userId).groupsPerUser) policy("GROUP_LIMIT_EXCEEDED")
        val now = clock.now()
        val id = UUID.randomUUID()
        GroupsTable.insert {
            it[GroupsTable.id] = id; it[GroupsTable.name] = name; it[GroupsTable.color] = req.color; it[revision] = 1; it[createdAt] = now; it[updatedAt] = now
        }
        Memberships.insert {
            it[groupId] = id; it[userId] = p.userId; it[role] = GroupRole.OWNER.name; it[membershipEpoch] = 1; it[shareResponse] = false
            it[shareRevision] = 0; it[successorConsent] = false; it[joinedAt] = now
        }
        audit(app, requestId, "GROUP_CREATE", p.userId, "group", id.toString(), "OK")
        return groupDto(id, activeMembership(id, p.userId)!!)
    }

    fun Transaction.list(p: Principal): GroupList {
        val ms = Memberships.selectAll().where { (Memberships.userId eq p.userId) and Memberships.removedAt.isNull() }.map { MembershipRow(it) }
        // A group deleted after its membership was read is not listed (PRD rev 13).
        return GroupList(ms.mapNotNull { m -> groupRow(m.groupId)?.let { dtoOf(it, m.groupId, m) } }.sortedBy { it.name },
            entitlements(app, p.userId).groupsPerUser)
    }

    fun Transaction.detail(p: Principal, groupId: UUID): GroupDetail {
        val m = requireMember(p, groupId)
        val names = activeMembers(groupId)
        val users = Users.selectAll().where { Users.id inList names.map { it.userId } }.associateBy { it[Users.id] }
        val members = names.map { n -> GroupMemberDto(n.userId.toString(), users[n.userId]?.get(Users.displayName) ?: "", n.role, n.row[Memberships.joinedAt]) }
            .sortedWith(compareBy({ it.role.ordinal }, { it.displayName }))
        return GroupDetail(groupDto(groupId, m), members)
    }

    fun Transaction.update(p: Principal, groupId: UUID, req: GroupUpdate, requestId: String): GroupDto {
        val (m, group) = requireManager(p, groupId)
        validColor(req.color)
        if (group[GroupsTable.revision] != req.baseRevision) conflict("REVISION_CONFLICT", group[GroupsTable.revision])
        GroupsTable.update({ GroupsTable.id eq groupId }) {
            it[name] = validGroupName(req.name); it[revision] = group[GroupsTable.revision] + 1; it[updatedAt] = clock.now()
            // An absent color keeps the stored one (older clients send only the name).
            req.color?.let { c -> it[color] = c }
        }
        notifyGroup(groupId)
        audit(app, requestId, "GROUP_UPDATE", p.userId, "group", groupId.toString(), "OK")
        return groupDto(groupId, m)
    }

    // ------------------------------------------------------------------ invites (PRD 7.1 Invite, 8 초대 열거·재사용)

    fun Transaction.createInvite(p: Principal, groupId: UUID, req: InviteCreate, requestId: String): InviteCreated {
        requireManager(p, groupId)
        if (req.ttlHours !in 1..168 || req.maxUses !in 1..groupEntitlements(app, groupId).membersPerGroup) badRequest("INVALID_INVITE")
        val now = clock.now()
        val token = Crypto.token(16)
        val id = UUID.randomUUID()
        val expires = now + req.ttlHours.hours
        Invites.insert {
            it[Invites.id] = id; it[Invites.groupId] = groupId; it[codeHmac] = Crypto.hmacHex(app.keys.invite, token); it[creatorId] = p.userId
            it[createdAt] = now; it[expiresAt] = expires; it[maxUses] = req.maxUses; it[usedCount] = 0
        }
        notifyGroup(groupId)
        audit(app, requestId, "INVITE_CREATE", p.userId, "invite", id.toString(), "OK")
        return InviteCreated(id.toString(), token, expires, req.maxUses)
    }

    fun Transaction.revokeInvite(p: Principal, inviteId: UUID, requestId: String) {
        val invite = Invites.selectAll().where { Invites.id eq inviteId }.forUpdate().singleOrNull() ?: notFound()
        val m = activeMembership(invite[Invites.groupId], p.userId) ?: notFound()
        if (m.role == GroupRole.MEMBER) forbidden("ROLE_REQUIRED")
        if (invite[Invites.revokedAt] == null) Invites.update({ Invites.id eq inviteId }) { it[revokedAt] = clock.now() }
        notifyGroup(invite[Invites.groupId])
        audit(app, requestId, "INVITE_REVOKE", p.userId, "invite", inviteId.toString(), "OK")
    }

    /**
     * G8: GET /groups/{id}/invites (Owner/Admin). Invites created within the longest TTL (7 days), newest first, as metadata
     * only — the token is shown once at creation and never stored in clear.
     */
    fun Transaction.listInvites(p: Principal, groupId: UUID): InviteList {
        val m = requireMember(p, groupId)
        if (m.role == GroupRole.MEMBER) forbidden("ROLE_REQUIRED")
        val rows = Invites.selectAll().where { (Invites.groupId eq groupId) and (Invites.createdAt greater (clock.now() - 7.days)) }
            .orderBy(Invites.createdAt to SortOrder.DESC).limit(100).toList()
        val creators = rows.mapNotNull { it[Invites.creatorId] }.distinct()
        val names = if (creators.isEmpty()) emptyMap() else Users.selectAll().where { Users.id inList creators }.associate { it[Users.id] to it[Users.displayName] }
        return InviteList(rows.map {
            InviteDto(it[Invites.id].toString(), it[Invites.createdAt], it[Invites.expiresAt], it[Invites.maxUses], it[Invites.usedCount],
                it[Invites.revokedAt] != null, it[Invites.creatorId]?.let { c -> names[c] })
        })
    }

    /** Failed lookups are limited per user and IP; the token never appears in logs or URLs. */
    private fun checkFailureBudget(p: Principal, ip: String) {
        if (app.limiter.count("invite-fail-user:${p.userId}", 15.minutes) >= 5 || app.limiter.count("invite-fail-ip:$ip", 15.minutes) >= 20) tooMany()
    }

    private fun recordFailure(p: Principal, ip: String) {
        app.limiter.tryHit("invite-fail-user:${p.userId}", 1_000, 15.minutes)
        app.limiter.tryHit("invite-fail-ip:$ip", 1_000, 15.minutes)
    }

    private fun Transaction.validInvite(p: Principal, token: String, ip: String, now: Instant, forUpdate: Boolean): ResultRow {
        checkFailureBudget(p, ip)
        if (token.length !in 16..64) { recordFailure(p, ip); notFound("INVITE_NOT_FOUND") }
        val q = Invites.selectAll().where { Invites.codeHmac eq Crypto.hmacHex(app.keys.invite, token) }
        val invite = (if (forUpdate) q.forUpdate() else q).singleOrNull()
        if (invite == null) { recordFailure(p, ip); notFound("INVITE_NOT_FOUND") }
        if (invite[Invites.revokedAt] != null || now >= invite[Invites.expiresAt]) gone("INVITE_EXPIRED")
        return invite
    }

    fun Transaction.preview(p: Principal, token: String, ip: String): InvitePreview {
        val now = clock.now()
        val invite = validInvite(p, token, ip, now, forUpdate = false)
        val groupId = invite[Invites.groupId]
        // Deleted after the invite was read (PRD rev 13): as its invite is gone with it.
        val group = groupRow(groupId) ?: notFound("INVITE_NOT_FOUND")
        if (group[GroupsTable.archivedAt] != null) gone("INVITE_EXPIRED")
        if (!app.limiter.tryHit("invite-preview:${p.userId}:${invite[Invites.id]}", INVITE_PREVIEW_PER_HOUR, 1.hours)) tooMany()
        val inviter = invite[Invites.creatorId]?.let { c -> Users.selectAll().where { Users.id eq c }.singleOrNull()?.get(Users.displayName) }
        // PRD 5.3: alarm definitions stay with members; before joining, how many there are and the orb's colour only.
        val alarmCount = Alarms.selectAll().where { (Alarms.groupId eq groupId) and Alarms.deletedAt.isNull() }.count().toInt()
        return InvitePreview(group[GroupsTable.name], inviter, activeMembers(groupId).size, invite[Invites.expiresAt],
            activeMembership(groupId, p.userId) != null, alarmCount, orbIndex(group[GroupsTable.color], groupId.toString()))
    }

    /** Only the server creates memberships; a link alone never joins or arms alarms (participation stays OFF, FR-005). */
    fun Transaction.accept(p: Principal, token: String, ip: String, requestId: String): GroupDto {
        val now = clock.now()
        val probe = validInvite(p, token, ip, now, forUpdate = false)
        val groupId = probe[Invites.groupId]
        // Lock order group → membership → users, as every membership/ownership change (S1-a review).
        // Deleted while this waited for its row (PRD rev 13): as its invite is gone with it.
        val group = groupRow(groupId, forUpdate = true) ?: notFound("INVITE_NOT_FOUND")
        Users.selectAll().where { Users.id eq p.userId }.forUpdate().single()
        if (group[GroupsTable.archivedAt] != null) gone("INVITE_EXPIRED")
        activeMembership(groupId, p.userId)?.let { return groupDto(groupId, it) }
        if (activeMembers(groupId).size >= groupEntitlements(app, groupId).membersPerGroup) policy("GROUP_FULL")
        if (activeGroupCount(p.userId) >= entitlements(app, p.userId).groupsPerUser) policy("GROUP_LIMIT_EXCEEDED")
        val consumed = sqlUpdate("UPDATE invites SET used_count = used_count + 1 WHERE id = ? AND used_count < max_uses AND revoked_at IS NULL AND expires_at > ?",
            probe[Invites.id], now)
        if (consumed == 0) gone("INVITE_EXHAUSTED")
        val previous = loadMembership(groupId, p.userId, forUpdate = true)
        if (previous == null) {
            Memberships.insert {
                it[Memberships.groupId] = groupId; it[userId] = p.userId; it[role] = GroupRole.MEMBER.name; it[membershipEpoch] = 1
                it[shareResponse] = false; it[shareRevision] = 0; it[successorConsent] = false; it[joinedAt] = now
            }
        } else {
            // Rejoin: new epoch, sharing back to OFF, no inherited role or succession consent (PRD 7.1 Membership).
            Memberships.update({ (Memberships.groupId eq groupId) and (Memberships.userId eq p.userId) }) {
                it[role] = GroupRole.MEMBER.name; it[membershipEpoch] = previous.epoch + 1; it[shareResponse] = false
                it[shareRevision] = previous.shareRevision + 1; it[successorConsent] = false; it[joinedAt] = now; it[removedAt] = null
            }
        }
        audit(app, requestId, "INVITE_ACCEPT", p.userId, "group", groupId.toString(), "OK")
        val m = activeMembership(groupId, p.userId)!!
        loadAlarms { (Alarms.groupId eq groupId) and Alarms.deletedAt.isNull() }.forEach { emitAlarmChanged(app, it, listOf(p.userId)) }
        notifyGroup(groupId)
        return groupDto(groupId, m)
    }

    // ------------------------------------------------------------------ members and ownership (FR-006, D1 2026-10-22)
    //
    // Lock order for every membership/ownership change: the group row, then membership rows, then users rows (emit). With the
    // group row taken first, concurrent leaves/transfers of one group run one after another and each re-reads roles under it.

    fun Transaction.updateRole(p: Principal, groupId: UUID, target: UUID, req: MemberRoleUpdate, requestId: String): GroupDetail {
        val group = groupRow(groupId, forUpdate = true) ?: notFound()
        val actor = requireMember(p, groupId, forUpdate = true)
        if (actor.role != GroupRole.OWNER) forbidden("OWNER_REQUIRED")
        if (group[GroupsTable.archivedAt] != null) policy("GROUP_ARCHIVED")
        val t = activeMembership(groupId, target, forUpdate = true) ?: notFound()
        if (t.userId == p.userId) policy("CANNOT_CHANGE_OWN_ROLE")
        when {
            req.role == GroupRole.OWNER -> {
                // D1: a direct transfer moves ownership to the chosen member at once (no prior consent); the old Owner stays as Admin.
                transferOwnership(groupId, p.userId, t, GroupRole.ADMIN, OwnerChangeReason.TRANSFER, tellFrom = true, excludeDevice = p.deviceId)
                audit(app, requestId, "OWNER_TRANSFER", p.userId, "group", groupId.toString(), "OK")
            }
            req.role != t.role -> {
                Memberships.update({ (Memberships.groupId eq groupId) and (Memberships.userId eq target) }) { it[role] = req.role.name }
                val revision = bumpRevision(groupId)
                emitFetchHint(app, target, SyncFetchReason.ROLE_CHANGED, groupId, revision, groupId, t.epoch)
                notifyGroup(groupId)
                audit(app, requestId, "ROLE_CHANGE", p.userId, "group", groupId.toString(), req.role.name)
            }
        }
        return detail(p, groupId)
    }

    /** Deprecated by D1: the flag is stored for old clients but never decides succession. */
    fun Transaction.updateSelf(p: Principal, groupId: UUID, successorConsent: Boolean): GroupDto {
        requireMember(p, groupId, forUpdate = true)
        Memberships.update({ (Memberships.groupId eq groupId) and (Memberships.userId eq p.userId) }) { it[Memberships.successorConsent] = successorConsent }
        return groupDto(groupId, activeMembership(groupId, p.userId)!!)
    }

    /**
     * DELETE /groups/{id}/members/me. An Owner may name [successor] (another current member whose account is not being deleted,
     * else 422 SUCCESSOR_NOT_AVAILABLE) or [archive] the group (G7); otherwise the automatic rule picks the next Owner (D1).
     * Only an Owner may pass either option. PRD rev 13: an Owner whose group someone can take over hands it on — [archive] is
     * then 422 ARCHIVE_NOT_ALLOWED, judged by the answer the Owner's succession preview gives (kept a day, recomputed when the
     * membership changes), so the refusal never tells more about others' activity than the preview does (S1-a review).
     */
    fun Transaction.leave(p: Principal, groupId: UUID, successor: UUID?, archive: Boolean, requestId: String) {
        val group = groupRow(groupId, forUpdate = true) ?: notFound()
        val m = requireMember(p, groupId, forUpdate = true)
        if (m.role != GroupRole.OWNER && (successor != null || archive)) forbidden("OWNER_REQUIRED")
        val owning = m.role == GroupRole.OWNER && group[GroupsTable.archivedAt] == null
        if (archive && owning && previewFor(p.userId, groupId).outcome == SuccessionOutcome.TRANSFER) policy("ARCHIVE_NOT_ALLOWED")
        val choice = if (owning) handOver(groupId, p.userId, successor, archive, strictChoice = true, deleting = false, requestId) else null
        endMembership(groupId, p.userId, "LEFT", choice = choice)
        audit(app, requestId, "MEMBER_LEAVE", p.userId, "group", groupId.toString(), "OK")
    }

    /**
     * DELETE /groups/{id} (PRD rev 13): the Owner alone in the group deletes it — anyone else still in it is 422 GROUP_NOT_EMPTY.
     * The group's alarms are tombstoned and the membership ended first, then the rows go ([purgeGroup]). The Owner's other devices
     * are told for sure, whatever they took part in: the ALARM_DELETEs close the membership period (so the sync log, SSE and FCM
     * still deliver them after it ended), and a user-wide SYNC_FETCH_HINT(RESYNC) — which apps already shipped act on — has them
     * take a snapshot, without the group. Its MEMBERSHIP_ENDED journal entry carries the reason GROUP_DELETED, so a restore
     * deletes it again (PRD 6.7; the journal's kinds are fixed by V2, no migration).
     */
    fun Transaction.delete(p: Principal, groupId: UUID, requestId: String) {
        val group = groupRow(groupId, forUpdate = true) ?: notFound()
        val m = requireMember(p, groupId, forUpdate = true)
        if (m.role != GroupRole.OWNER) forbidden("OWNER_REQUIRED")
        if (group[GroupsTable.archivedAt] != null) policy("GROUP_ARCHIVED")
        if (activeMembers(groupId).any { it.userId != p.userId }) policy("GROUP_NOT_EMPTY")
        archive(groupId, closing = true)
        endMembership(groupId, p.userId, GROUP_DELETED)
        emitFetchHint(app, p.userId, SyncFetchReason.RESYNC, groupId, group[GroupsTable.revision] + 1, excludeDevice = p.deviceId)
        purgeGroup(groupId)
        previews.remove(p.userId to groupId)
        audit(app, requestId, "GROUP_DELETE", p.userId, "group", groupId.toString(), "OK")
    }

    /**
     * Hard-deletes a group: its alarms with everything that cascades from them (versions, participations, bindings, occurrences
     * with their states, gates and remote effects, executions, apply acks) — past members' records of them too — its invites and
     * every membership period, then the row. Messages already in the members' sync logs stay for their 30 days.
     */
    fun Transaction.purgeGroup(groupId: UUID) {
        sqlUpdate("DELETE FROM alarms WHERE group_id = ?", groupId)
        sqlUpdate("DELETE FROM invites WHERE group_id = ?", groupId)
        sqlUpdate("DELETE FROM memberships WHERE group_id = ?", groupId)
        sqlUpdate("DELETE FROM groups WHERE id = ?", groupId)
    }

    /**
     * Account deletion (or its re-application after a restore) for one group: an owned group goes to [chosen] while that is
     * still a valid member, otherwise by the automatic rule, otherwise it is archived — the deletion itself never fails on it.
     */
    fun Transaction.departAccount(groupId: UUID, userId: UUID, chosen: UUID?, journaled: Boolean = true) {
        val group = groupRow(groupId, forUpdate = true) ?: return
        val m = activeMembership(groupId, userId, forUpdate = true) ?: return
        val choice = if (m.role == GroupRole.OWNER && group[GroupsTable.archivedAt] == null)
            handOver(groupId, userId, chosen, archive = false, strictChoice = false, deleting = true, requestId = null) else null
        endMembership(groupId, userId, "ACCOUNT_DELETED", journaled, choice)
    }

    /**
     * Restore re-application of a journaled MEMBERSHIP_ENDED (PRD 6.7) for a member who is Owner again in the restored state:
     * hand over first, with the journaled explicit choice if it is still valid, else by the automatic rule. [deleting] says
     * whether that period ended with the account deletion (G9b reason).
     */
    fun Transaction.handOverOnRestore(groupId: UUID, owner: UUID, choice: OwnerChoice?, deleting: Boolean) {
        val group = groupRow(groupId, forUpdate = true) ?: return
        val m = activeMembership(groupId, owner, forUpdate = true) ?: return
        if (m.role == GroupRole.OWNER && group[GroupsTable.archivedAt] == null)
            handOver(groupId, owner, choice?.successor, choice?.archive == true, strictChoice = false, deleting = deleting, requestId = null)
    }

    /**
     * D1 (G9) GET /groups/{id}/succession-preview: Owner only, for the leave/delete confirmation. The answer is kept for
     * [SUCCESSION_PREVIEW_TTL] and recomputed earlier only when the membership itself changes (who, role, membership period,
     * archived) — never because someone became active or inactive — and calls are rate limited, so the preview cannot be
     * polled to follow another member's activity (S1-a review and re-review). Never says who was skipped or why; the actual
     * leave/deletion always decides with the live rule.
     */
    fun Transaction.successionPreview(p: Principal, groupId: UUID): SuccessionPreview {
        val m = requireMember(p, groupId)
        if (m.role != GroupRole.OWNER) forbidden("OWNER_REQUIRED")
        if (!app.limiter.tryHit("succession-preview:${p.userId}", SUCCESSION_PREVIEW_PER_HOUR, 1.hours)) tooMany()
        return previewFor(p.userId, groupId)
    }

    /** The kept answer for ([owner], group) while the membership is the same and younger than a day, else a fresh one. */
    private fun Transaction.previewFor(owner: UUID, groupId: UUID): SuccessionPreview {
        val now = clock.now()
        val archived = (groupRow(groupId) ?: notFound())[GroupsTable.archivedAt] != null
        val membership = activeMembers(groupId).sortedBy { it.userId.toString() }.joinToString(";") { "${it.userId}:${it.role}:${it.epoch}" } + "|$archived"
        previews[owner to groupId]?.takeIf { it.membership == membership && now - it.at < SUCCESSION_PREVIEW_TTL }?.let { return it.preview }
        val successor = if (archived) null else successorFor(groupId, owner)
        val preview = SuccessionPreview(groupId.toString(), if (successor == null) SuccessionOutcome.ARCHIVE else SuccessionOutcome.TRANSFER, successor?.toString())
        if (previews.size > 10_000) previews.entries.removeIf { now - it.value.at >= SUCCESSION_PREVIEW_TTL }
        previews[owner to groupId] = CachedPreview(membership, now, preview)
        return preview
    }

    /**
     * D1 automatic succession when [owner] goes: shared [OwnershipSuccession] over the other current members (Admins first,
     * join order; deletion in progress or no activity for [ServerConfig.successionInactiveAfter] skipped). Activity is the
     * latest `last_seen_at` of any of the member's devices or browsers.
     */
    fun Transaction.successorFor(groupId: UUID, owner: UUID): UUID? {
        val candidates = sqlQuery(
            """SELECT m.user_id, m.role, m.joined_at, u.deletion_status <> 'ACTIVE' AS leaving,
                      (SELECT max(d.last_seen_at) FROM devices d WHERE d.user_id = m.user_id) AS last_seen
               FROM memberships m JOIN users u ON u.id = m.user_id
               WHERE m.group_id = ? AND m.removed_at IS NULL AND m.user_id <> ?""",
            groupId, owner,
        ) { OwnershipSuccession.Candidate(it.uuid("user_id")!!.toString(), it.getString("role") == GroupRole.ADMIN.name, it.instant("joined_at")!!,
            it.instant("last_seen"), it.getBoolean("leaving")) }
        return OwnershipSuccession.pick(candidates, clock.now(), app.config.successionInactiveAfter)?.let(UUID::fromString)
    }

    /**
     * The Owner is going (leaving, or deleting the account when [deleting]): archive on request, else the chosen member, else
     * the automatic successor, else archive. Group row held. Returns the explicit choice that was honoured (journaled, so a
     * restore re-applies it) or null for the automatic rule. G9b: a chosen member gets TRANSFER, the automatic rule AUTO_*.
     */
    private fun Transaction.handOver(groupId: UUID, owner: UUID, chosen: UUID?, archive: Boolean, strictChoice: Boolean, deleting: Boolean,
                                     requestId: String?): OwnerChoice? {
        if (archive) {
            archive(groupId)
            audit(app, requestId, "GROUP_ARCHIVE", owner, "group", groupId.toString(), "OWNER_LEFT")
            return OwnerChoice(null, archive = true)
        }
        val explicit = chosen?.let { c ->
            activeMembership(groupId, c, forUpdate = true)?.takeIf { it.userId != owner && accountActive(it.userId) }
        }
        if (chosen != null && explicit == null && strictChoice) policy("SUCCESSOR_NOT_AVAILABLE")
        val target = explicit ?: successorFor(groupId, owner)?.let { activeMembership(groupId, it, forUpdate = true) }
        if (target == null) {
            archive(groupId)
            audit(app, requestId, "OWNER_SUCCESSION", owner, "group", groupId.toString(), "ARCHIVED")
            return null
        }
        val reason = when {
            explicit != null -> OwnerChangeReason.TRANSFER
            deleting -> OwnerChangeReason.AUTO_DELETED
            else -> OwnerChangeReason.AUTO_LEFT
        }
        transferOwnership(groupId, owner, target, GroupRole.MEMBER, reason, tellFrom = false, excludeDevice = null)
        audit(app, requestId, "OWNER_SUCCESSION", owner, "group", groupId.toString(), if (explicit != null) "CHOSEN" else "AUTO")
        return explicit?.let { OwnerChoice(it.userId, archive = false) }
    }

    private fun Transaction.accountActive(userId: UUID): Boolean =
        Users.selectAll().where { Users.id eq userId }.singleOrNull()?.get(Users.deletionStatus) == "ACTIVE"

    /**
     * One active Owner at any time (unique index): [from] is demoted to [fromRole] before [to] becomes Owner. The group revision
     * moves and the members whose role changed get SYNC_FETCH_HINT(ROLE_CHANGED) (G10/D1); a leaving Owner is not told.
     * The change and its [reason] are kept on the group row for the new Owner's banner (G9b).
     */
    private fun Transaction.transferOwnership(groupId: UUID, from: UUID, to: MembershipRow, fromRole: GroupRole, reason: OwnerChangeReason,
                                              tellFrom: Boolean, excludeDevice: UUID?) {
        Memberships.update({ (Memberships.groupId eq groupId) and (Memberships.userId eq from) }) { it[role] = fromRole.name }
        Memberships.update({ (Memberships.groupId eq groupId) and (Memberships.userId eq to.userId) }) { it[role] = GroupRole.OWNER.name }
        val revision = bumpRevision(groupId)
        GroupsTable.update({ GroupsTable.id eq groupId }) {
            it[ownerChangedAt] = clock.now(); it[ownerChangeReason] = reason.name; it[previousOwnerId] = from
        }
        emitFetchHint(app, to.userId, SyncFetchReason.ROLE_CHANGED, groupId, revision, groupId, to.epoch)
        if (tellFrom) activeMembership(groupId, from)?.let {
            emitFetchHint(app, from, SyncFetchReason.ROLE_CHANGED, groupId, revision, groupId, it.epoch, excludeDevice = excludeDevice)
        }
        notifyGroup(groupId)
    }

    private fun Transaction.bumpRevision(groupId: UUID): Long {
        val next = (groupRow(groupId) ?: notFound())[GroupsTable.revision] + 1
        GroupsTable.update({ GroupsTable.id eq groupId }) { it[revision] = next; it[updatedAt] = clock.now() }
        return next
    }

    /**
     * Archives a group and tombstones its future occurrences; started ones stay closable by their members (PRD 5.3, 6.3).
     * [closing]: the group is being deleted — its ALARM_DELETEs close the membership period ([delete]).
     */
    fun Transaction.archive(groupId: UUID, closing: Boolean = false) {
        val now = clock.now()
        GroupsTable.update({ GroupsTable.id eq groupId }) { it[archivedAt] = now; it[updatedAt] = now }
        Invites.update({ (Invites.groupId eq groupId) and Invites.revokedAt.isNull() }) { it[revokedAt] = now }
        for (alarm in loadAlarms { (Alarms.groupId eq groupId) and Alarms.deletedAt.isNull() }) {
            val deleted = (AlarmEditor.delete(alarm.definition, alarm.revision, now) as EditResult.Accepted).definition
            // A system change has no writer (D5 updatedBy).
            Alarms.update({ Alarms.id eq alarm.id }) { it[revision] = deleted.revision; it[deletedAt] = now; it[updatedAt] = now; it[updatedBy] = null }
            emitAlarmChanged(app, loadAlarm(alarm.id)!!, closesMembership = closing)
        }
    }

    /**
     * Ends a membership period: new epoch, sharing OFF, every participation in the group's alarms opted out with both remote
     * consents revoked (new consent epochs), pending effects to this user revoked, and a closing PARTICIPATION_CHANGED that
     * still carries the old epoch so the member's devices accept it (PRD 3.1 철회, 6.4 세션/멤버십 격리).
     */
    fun Transaction.endMembership(groupId: UUID, userId: UUID, reason: String, journaled: Boolean = true, choice: OwnerChoice? = null) {
        val now = clock.now()
        val m = loadMembership(groupId, userId, forUpdate = true) ?: return
        if (!m.active) return
        Memberships.update({ (Memberships.groupId eq groupId) and (Memberships.userId eq userId) }) {
            it[removedAt] = now; it[membershipEpoch] = m.epoch + 1; it[shareResponse] = false; it[shareRevision] = m.shareRevision + 1
            it[successorConsent] = false
            if (m.role == GroupRole.OWNER) it[role] = GroupRole.MEMBER.name
        }
        val alarms = loadAlarms { Alarms.groupId eq groupId }
        for (alarm in alarms) {
            val current = loadParticipation(alarm.id, userId, forUpdate = true) ?: continue
            val revoked = ConsentPolicy.revoke(current, setOf(ActionType.DISMISS, ActionType.SNOOZE))
            val next = revoked.copy(optedIn = false, optedInAt = null, revision = current.revision + 1)
            saveParticipation(next, now, consentChanged = revoked != current)
            revokePendingEffects(app, alarm.id, userId, setOf(ActionType.DISMISS, ActionType.SNOOZE), groupId, m.epoch, closesMembership = true)
            emit(app, userId, EventSpec(MessageType.PARTICIPATION_CHANGED, alarm.id, next.revision, ParticipationChanged(ParticipationDto.from(next)),
                groupId = groupId, membershipEpoch = m.epoch, closesMembership = true))
        }
        // Re-applying the journal after a restore must not write new journal entries (PRD 6.7). An Owner's explicit choice
        // (successor or archive) travels in the detail so the restore re-applies it.
        if (journaled) journal(app, "MEMBERSHIP_ENDED", userId, groupId.toString(), listOfNotNull(reason, choice?.encode()).joinToString(" "), m.epoch + 1)
        notifyGroup(groupId)
    }

    // ------------------------------------------------------------------ sharing (PRD 3.1 응답 공유, FR-012)

    fun Transaction.setSharing(p: Principal, groupId: UUID, req: SharingUpdate, requestId: String): SharingDto {
        val m = requireMember(p, groupId, forUpdate = true)
        if (req.shareResponse == m.shareResponse) return SharingDto(groupId.toString(), m.shareResponse, m.shareRevision)
        // OFF is fail-safe (no stale-revision refusal); ON needs the latest revision.
        if (req.shareResponse && req.baseShareRevision != m.shareRevision) conflict("REVISION_CONFLICT", m.shareRevision)
        val revision = m.shareRevision + 1
        Memberships.update({ (Memberships.groupId eq groupId) and (Memberships.userId eq p.userId) }) {
            it[shareResponse] = req.shareResponse; it[shareRevision] = revision
        }
        emit(app, p.userId, EventSpec(MessageType.SHARING_CHANGED, groupId, revision, SharingChanged(groupId.toString(), req.shareResponse, revision),
            groupId = groupId, membershipEpoch = m.epoch))
        if (!req.shareResponse) journal(app, "SHARING_OFF", p.userId, groupId.toString(), null, revision)
        notifyGroup(groupId)
        audit(app, requestId, "SHARING_CHANGE", p.userId, "group", groupId.toString(), if (req.shareResponse) "ON" else "OFF")
        return SharingDto(groupId.toString(), req.shareResponse, revision)
    }
}
