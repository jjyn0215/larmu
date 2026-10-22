package app.larmu.server.service

import app.larmu.server.Crypto
import app.larmu.server.db.Alarms
import app.larmu.server.db.Groups as GroupsTable
import app.larmu.server.db.Invites
import app.larmu.server.db.Memberships
import app.larmu.server.db.Users
import app.larmu.server.db.sqlUpdate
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
import app.larmu.shared.protocol.GroupCreate
import app.larmu.shared.protocol.GroupDetail
import app.larmu.shared.protocol.GroupDto
import app.larmu.shared.protocol.GroupList
import app.larmu.shared.protocol.GroupMemberDto
import app.larmu.shared.protocol.GroupRole
import app.larmu.shared.protocol.GroupUpdate
import app.larmu.shared.protocol.InviteCreate
import app.larmu.shared.protocol.InviteCreated
import app.larmu.shared.protocol.InvitePreview
import app.larmu.shared.protocol.MemberRoleUpdate
import app.larmu.shared.protocol.MessageType
import app.larmu.shared.protocol.ParticipationChanged
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.SharingChanged
import app.larmu.shared.protocol.SharingDto
import app.larmu.shared.protocol.SharingUpdate
import kotlinx.datetime.Instant
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import java.util.UUID
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

class Groups(private val app: App) {
    private val clock get() = app.clock

    fun Transaction.groupRow(groupId: UUID, forUpdate: Boolean = false): ResultRow? {
        val q = GroupsTable.selectAll().where { GroupsTable.id eq groupId }
        return (if (forUpdate) q.forUpdate() else q).singleOrNull()
    }

    /** Current member or 404: non-members never learn whether a group exists (PRD 8 IDOR). */
    fun Transaction.requireMember(p: Principal, groupId: UUID, forUpdate: Boolean = false): MembershipRow =
        activeMembership(groupId, p.userId, forUpdate) ?: notFound()

    /** Owner/Admin of a non-archived group; a plain Member is 403. */
    fun Transaction.requireManager(p: Principal, groupId: UUID): Pair<MembershipRow, ResultRow> {
        val m = requireMember(p, groupId)
        if (m.role == GroupRole.MEMBER) forbidden("ROLE_REQUIRED")
        val group = groupRow(groupId, forUpdate = true)!!
        if (group[GroupsTable.archivedAt] != null) policy("GROUP_ARCHIVED")
        return m to group
    }

    fun Transaction.groupDto(groupId: UUID, m: MembershipRow): GroupDto {
        val g = groupRow(groupId)!!
        return GroupDto(groupId.toString(), g[GroupsTable.name], g[GroupsTable.revision], m.role, activeMembers(groupId).size,
            g[GroupsTable.archivedAt] != null, m.epoch, m.shareResponse, m.shareRevision, m.successorConsent)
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
        Users.selectAll().where { Users.id eq p.userId }.forUpdate().single()
        if (activeGroupCount(p.userId) >= Limits.GROUPS_PER_USER) policy("GROUP_LIMIT_EXCEEDED")
        val now = clock.now()
        val id = UUID.randomUUID()
        GroupsTable.insert { it[GroupsTable.id] = id; it[GroupsTable.name] = name; it[revision] = 1; it[createdAt] = now; it[updatedAt] = now }
        Memberships.insert {
            it[groupId] = id; it[userId] = p.userId; it[role] = GroupRole.OWNER.name; it[membershipEpoch] = 1; it[shareResponse] = false
            it[shareRevision] = 0; it[successorConsent] = false; it[joinedAt] = now
        }
        audit(app, requestId, "GROUP_CREATE", p.userId, "group", id.toString(), "OK")
        return groupDto(id, activeMembership(id, p.userId)!!)
    }

    fun Transaction.list(p: Principal): GroupList {
        val ms = Memberships.selectAll().where { (Memberships.userId eq p.userId) and Memberships.removedAt.isNull() }.map { MembershipRow(it) }
        return GroupList(ms.map { groupDto(it.groupId, it) }.sortedBy { it.name }, Limits.GROUPS_PER_USER)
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
        if (group[GroupsTable.revision] != req.baseRevision) conflict("REVISION_CONFLICT", group[GroupsTable.revision])
        GroupsTable.update({ GroupsTable.id eq groupId }) {
            it[name] = validGroupName(req.name); it[revision] = group[GroupsTable.revision] + 1; it[updatedAt] = clock.now()
        }
        audit(app, requestId, "GROUP_UPDATE", p.userId, "group", groupId.toString(), "OK")
        return groupDto(groupId, m)
    }

    // ------------------------------------------------------------------ invites (PRD 7.1 Invite, 8 초대 열거·재사용)

    fun Transaction.createInvite(p: Principal, groupId: UUID, req: InviteCreate, requestId: String): InviteCreated {
        requireManager(p, groupId)
        if (req.ttlHours !in 1..168 || req.maxUses !in 1..Limits.MEMBERS_PER_GROUP) badRequest("INVALID_INVITE")
        val now = clock.now()
        val token = Crypto.token(16)
        val id = UUID.randomUUID()
        val expires = now + req.ttlHours.hours
        Invites.insert {
            it[Invites.id] = id; it[Invites.groupId] = groupId; it[codeHmac] = Crypto.hmacHex(app.keys.invite, token); it[creatorId] = p.userId
            it[createdAt] = now; it[expiresAt] = expires; it[maxUses] = req.maxUses; it[usedCount] = 0
        }
        audit(app, requestId, "INVITE_CREATE", p.userId, "invite", id.toString(), "OK")
        return InviteCreated(id.toString(), token, expires, req.maxUses)
    }

    fun Transaction.revokeInvite(p: Principal, inviteId: UUID, requestId: String) {
        val invite = Invites.selectAll().where { Invites.id eq inviteId }.forUpdate().singleOrNull() ?: notFound()
        val m = activeMembership(invite[Invites.groupId], p.userId) ?: notFound()
        if (m.role == GroupRole.MEMBER) forbidden("ROLE_REQUIRED")
        if (invite[Invites.revokedAt] == null) Invites.update({ Invites.id eq inviteId }) { it[revokedAt] = clock.now() }
        audit(app, requestId, "INVITE_REVOKE", p.userId, "invite", inviteId.toString(), "OK")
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
        val group = groupRow(groupId)!!
        if (group[GroupsTable.archivedAt] != null) gone("INVITE_EXPIRED")
        val inviter = invite[Invites.creatorId]?.let { c -> Users.selectAll().where { Users.id eq c }.singleOrNull()?.get(Users.displayName) }
        return InvitePreview(group[GroupsTable.name], inviter, activeMembers(groupId).size, invite[Invites.expiresAt],
            activeMembership(groupId, p.userId) != null)
    }

    /** Only the server creates memberships; a link alone never joins or arms alarms (participation stays OFF, FR-005). */
    fun Transaction.accept(p: Principal, token: String, ip: String, requestId: String): GroupDto {
        val now = clock.now()
        val probe = validInvite(p, token, ip, now, forUpdate = false)
        val groupId = probe[Invites.groupId]
        Users.selectAll().where { Users.id eq p.userId }.forUpdate().single()
        val group = groupRow(groupId, forUpdate = true)!!
        if (group[GroupsTable.archivedAt] != null) gone("INVITE_EXPIRED")
        activeMembership(groupId, p.userId)?.let { return groupDto(groupId, it) }
        if (activeMembers(groupId).size >= Limits.MEMBERS_PER_GROUP) policy("GROUP_FULL")
        if (activeGroupCount(p.userId) >= Limits.GROUPS_PER_USER) policy("GROUP_LIMIT_EXCEEDED")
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
        return groupDto(groupId, m)
    }

    // ------------------------------------------------------------------ members

    fun Transaction.updateRole(p: Principal, groupId: UUID, target: UUID, req: MemberRoleUpdate, requestId: String): GroupDetail {
        val actor = requireMember(p, groupId, forUpdate = true)
        if (actor.role != GroupRole.OWNER) forbidden("OWNER_REQUIRED")
        val group = groupRow(groupId, forUpdate = true)!!
        if (group[GroupsTable.archivedAt] != null) policy("GROUP_ARCHIVED")
        val t = activeMembership(groupId, target, forUpdate = true) ?: notFound()
        if (t.userId == p.userId) policy("CANNOT_CHANGE_OWN_ROLE")
        when (req.role) {
            GroupRole.OWNER -> {
                // Ownership moves only to a member who consented to receive it (PRD 3.2 FR-006 동의받은 소유권 이전).
                if (!t.successorConsent) policy("SUCCESSOR_CONSENT_REQUIRED")
                Memberships.update({ (Memberships.groupId eq groupId) and (Memberships.userId eq p.userId) }) { it[role] = GroupRole.ADMIN.name }
                Memberships.update({ (Memberships.groupId eq groupId) and (Memberships.userId eq target) }) { it[role] = GroupRole.OWNER.name }
                audit(app, requestId, "OWNER_TRANSFER", p.userId, "group", groupId.toString(), "OK")
            }
            else -> {
                Memberships.update({ (Memberships.groupId eq groupId) and (Memberships.userId eq target) }) { it[role] = req.role.name }
                audit(app, requestId, "ROLE_CHANGE", p.userId, "group", groupId.toString(), req.role.name)
            }
        }
        GroupsTable.update({ GroupsTable.id eq groupId }) { it[revision] = group[GroupsTable.revision] + 1; it[updatedAt] = clock.now() }
        return detail(p, groupId)
    }

    fun Transaction.updateSelf(p: Principal, groupId: UUID, successorConsent: Boolean): GroupDto {
        requireMember(p, groupId, forUpdate = true)
        Memberships.update({ (Memberships.groupId eq groupId) and (Memberships.userId eq p.userId) }) { it[Memberships.successorConsent] = successorConsent }
        return groupDto(groupId, activeMembership(groupId, p.userId)!!)
    }

    fun Transaction.leave(p: Principal, groupId: UUID, requestId: String) {
        val m = requireMember(p, groupId, forUpdate = true)
        groupRow(groupId, forUpdate = true)
        if (m.role == GroupRole.OWNER) {
            val others = activeMembers(groupId).filter { it.userId != p.userId }
            if (others.isNotEmpty()) conflict("OWNER_TRANSFER_REQUIRED")
            archive(groupId)
        }
        endMembership(groupId, p.userId, "LEFT")
        audit(app, requestId, "MEMBER_LEAVE", p.userId, "group", groupId.toString(), "OK")
    }

    /** Archives a group and tombstones its future occurrences; started ones stay closable by their members (PRD 5.3, 6.3). */
    fun Transaction.archive(groupId: UUID) {
        val now = clock.now()
        GroupsTable.update({ GroupsTable.id eq groupId }) { it[archivedAt] = now; it[updatedAt] = now }
        Invites.update({ (Invites.groupId eq groupId) and Invites.revokedAt.isNull() }) { it[revokedAt] = now }
        for (alarm in loadAlarms { (Alarms.groupId eq groupId) and Alarms.deletedAt.isNull() }) {
            val deleted = (AlarmEditor.delete(alarm.definition, alarm.revision, now) as EditResult.Accepted).definition
            Alarms.update({ Alarms.id eq alarm.id }) { it[revision] = deleted.revision; it[deletedAt] = now; it[updatedAt] = now }
            emitAlarmChanged(app, loadAlarm(alarm.id)!!)
        }
    }

    /**
     * Ends a membership period: new epoch, sharing OFF, every participation in the group's alarms opted out with both remote
     * consents revoked (new consent epochs), pending effects to this user revoked, and a closing PARTICIPATION_CHANGED that
     * still carries the old epoch so the member's devices accept it (PRD 3.1 철회, 6.4 세션/멤버십 격리).
     */
    fun Transaction.endMembership(groupId: UUID, userId: UUID, reason: String, journaled: Boolean = true) {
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
            val next = revoked.copy(optedIn = false, revision = current.revision + 1)
            saveParticipation(next, now, consentChanged = revoked != current)
            revokePendingEffects(app, alarm.id, userId, setOf(ActionType.DISMISS, ActionType.SNOOZE), groupId, m.epoch, closesMembership = true)
            emit(app, userId, EventSpec(MessageType.PARTICIPATION_CHANGED, alarm.id, next.revision, ParticipationChanged(ParticipationDto.from(next)),
                groupId = groupId, membershipEpoch = m.epoch, closesMembership = true))
        }
        // Re-applying the journal after a restore must not write new journal entries (PRD 6.7).
        if (journaled) journal(app, "MEMBERSHIP_ENDED", userId, groupId.toString(), reason, m.epoch + 1)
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
