package app.larmu.server.service

import app.larmu.server.Crypto
import app.larmu.server.db.Alarms as AlarmsTable
import app.larmu.server.db.DeletionJobs
import app.larmu.server.db.Devices
import app.larmu.server.db.Effects
import app.larmu.server.db.ExportJobs
import app.larmu.server.db.Memberships
import app.larmu.server.db.Participations
import app.larmu.server.db.RevocationJournalTable
import app.larmu.server.db.Users
import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.server.http.badRequest
import app.larmu.server.http.conflict
import app.larmu.server.http.gone
import app.larmu.server.http.notFound
import app.larmu.server.http.policy
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmEditor
import app.larmu.shared.domain.ConsentPolicy
import app.larmu.shared.domain.EditResult
import app.larmu.shared.domain.Participation
import app.larmu.shared.protocol.AccountData
import app.larmu.shared.protocol.AccountExport
import app.larmu.shared.protocol.GroupRole
import app.larmu.shared.protocol.JobAccepted
import app.larmu.shared.protocol.JobStatus
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.Platform
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.SessionRevokeReason
import app.larmu.shared.protocol.SuccessorChoice
import app.larmu.shared.domain.Uuids
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.time.Duration.Companion.minutes
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.less
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import org.slf4j.LoggerFactory

/** Appends to the revocation journal in the same transaction as the revocation itself (PRD 6.7 외부 철회 원장). */
fun Transaction.journal(app: App, kind: String, userId: UUID, subjectId: String?, detail: String?, epoch: Long?) {
    RevocationJournalTable.insert {
        it[RevocationJournalTable.kind] = kind; it[RevocationJournalTable.userId] = userId; it[RevocationJournalTable.subjectId] = subjectId
        it[RevocationJournalTable.detail] = detail; it[RevocationJournalTable.epoch] = epoch; it[at] = app.clock.now()
    }
}

/** One exported journal line (JSONL). */
@Serializable
data class JournalEntry(val seq: Long, val kind: String, val userId: String, val subjectId: String? = null, val detail: String? = null,
                        val epoch: Long? = null, val at: String)

/** An exported journal file: one UTC day (exportJournal). */
private val JOURNAL_FILE = Regex("""revocations-(\d{4}-\d{2}-\d{2})\.jsonl""")

/** Upper bound for keeping a deleted account's queued SESSION_REVOKED pushes before the purge (review M-6). */
val DELETION_PUSH_GRACE = kotlin.time.Duration.parse("10m")

/** G6: a ready export can be downloaded for 15 minutes (design/final 계정 내보내기); a download still needs the 10-minute re-auth (D8). */
val EXPORT_DOWNLOAD_WINDOW = 15.minutes

class Rights(private val app: App, private val groups: Groups) {
    private val clock get() = app.clock
    private val log = LoggerFactory.getLogger(Rights::class.java)

    // ------------------------------------------------------------------ 열람 / 이전 (FR-019, PRD 5.3)

    fun Transaction.data(p: Principal): AccountData {
        val export = buildExport(p.userId)
        return AccountData(export.profile, export.devices, export.groups, export.personalAlarms, export.participations, export.history.size, export.generatedAt)
    }

    /**
     * The user's own records only: no other members' data, push tokens, invite codes or server secrets. Other people's names
     * that the live views show (previous Owner G9b, group command sender G13) stay out.
     */
    fun Transaction.buildExport(userId: UUID): AccountExport {
        val principal = Principal(userId, UUID(0, 0), UUID(0, 0), SessionKind.NATIVE, Platform.ANDROID, 0, 0, false, null)
        val user = Users.selectAll().where { Users.id eq userId }.single()
        val devices = liveDevices(app, userId).map { it.toDeviceDto(null) }
        val memberships = Memberships.selectAll().where { (Memberships.userId eq userId) and Memberships.removedAt.isNull() }.map { MembershipRow(it) }
        val groupDtos = memberships.map { m -> with(groups) { groupDto(m.groupId, m) } }
            .map { it.copy(ownerChange = it.ownerChange?.copy(fromDisplayName = null)) }
        val personal = loadAlarms { AlarmsTable.ownerUserId eq userId }.map { it.definitionDto }
        val parts = Participations.selectAll().where { Participations.userId eq userId }.map { ParticipationDto.from(it.toParticipation()) }
        val history = with(Alarms(app)) { history(principal, 0, 10_000).items }
            .map { h -> h.copy(effects = h.effects?.map { it.copy(actorDisplayName = null) }) }
        val effects = Effects.selectAll().where { Effects.targetUserId eq userId }.map { it.toEffectDto() }
        return AccountExport(1, clock.now(), user.toProfile(), devices, groupDtos, personal, parts, history, effects)
    }

    fun Transaction.requestExport(p: Principal, requestId: String): JobAccepted {
        val now = clock.now()
        val pending = ExportJobs.selectAll().where { (ExportJobs.userId eq p.userId) and (ExportJobs.status eq "PENDING") }.count()
        if (pending > 0) policy("EXPORT_IN_PROGRESS")
        val id = UUID.randomUUID()
        ExportJobs.insert { it[ExportJobs.id] = id; it[userId] = p.userId; it[status] = "PENDING"; it[requestedAt] = now }
        audit(app, requestId, "EXPORT_REQUEST", p.userId, null, null, "OK")
        return JobAccepted(id.toString(), "PENDING", null, now)
    }

    /** Own job or 404; the status is EXPIRED once the download window has passed even before housekeeping marks it. */
    private fun Transaction.exportJob(p: Principal, jobId: UUID): JobStatus {
        val row = ExportJobs.selectAll().where { (ExportJobs.id eq jobId) and (ExportJobs.userId eq p.userId) }.singleOrNull() ?: notFound()
        val expires = row[ExportJobs.expiresAt]
        val status = if (row[ExportJobs.status] == "READY" && expires != null && clock.now() >= expires) "EXPIRED" else row[ExportJobs.status]
        return JobStatus(jobId.toString(), status, row[ExportJobs.requestedAt], row[ExportJobs.readyAt], expiresAt = expires)
    }

    /** GET /account/export/{jobId}/status (G6): always a JobStatus (no re-auth, no file), for the "다시 받기" timer. */
    fun Transaction.exportJobStatus(p: Principal, jobId: UUID): JobStatus = exportJob(p, jobId)

    /**
     * GET /account/export/{jobId}: 200 with the export JSON while ready (download window [EXPORT_DOWNLOAD_WINDOW]), 202 while
     * pending, 410 EXPORT_EXPIRED after the window, 422 EXPORT_FAILED for a failed job (G6: never "still processing").
     */
    fun Transaction.exportStatus(p: Principal, jobId: UUID): Pair<JobStatus, String?> {
        val status = exportJob(p, jobId)
        when (status.status) {
            "EXPIRED" -> gone("EXPORT_EXPIRED")
            "FAILED" -> policy("EXPORT_FAILED")
        }
        val result = if (status.status == "READY") ExportJobs.selectAll().where { ExportJobs.id eq jobId }.single()[ExportJobs.result] else null
        return status to result
    }

    fun Transaction.completeExports(limit: Int = 5): Int {
        val now = clock.now()
        val jobs = ExportJobs.selectAll().where { ExportJobs.status eq "PENDING" }.orderBy(ExportJobs.requestedAt to SortOrder.ASC).limit(limit).forUpdate().toList()
        for (job in jobs) {
            val userId = job[ExportJobs.userId]
            val active = Users.selectAll().where { Users.id eq userId }.single()[Users.deletionStatus] == "ACTIVE"
            if (!active) { ExportJobs.update({ ExportJobs.id eq job[ExportJobs.id] }) { it[status] = "FAILED" }; continue }
            val json = ProtocolJson.strict.encodeToString(AccountExport.serializer(), buildExport(userId))
            ExportJobs.update({ ExportJobs.id eq job[ExportJobs.id] }) { it[status] = "READY"; it[readyAt] = now; it[expiresAt] = now + EXPORT_DOWNLOAD_WINDOW; it[result] = json }
        }
        // Expired downloads are dropped, not kept (짧은 다운로드 수명).
        ExportJobs.update({ (ExportJobs.status eq "READY") and (ExportJobs.expiresAt less now) }) { it[status] = "EXPIRED"; it[result] = null }
        return jobs.size
    }

    // ------------------------------------------------------------------ 삭제 (FR-016/019, PRD 5.3 탈퇴)

    /**
     * Immediate part (same transaction): sessions/devices/routing revoked, memberships ended (an owned group goes to the chosen
     * successor while still valid, else by the D1 automatic rule, else it is archived and its future occurrences cancelled),
     * personal alarms tombstoned, journal entry. The rest (hard delete + Firebase account) runs as a tracked job; the status
     * token works after the session is gone.
     */
    fun Transaction.requestDeletion(p: Principal, accounts: Accounts, successors: List<SuccessorChoice>, requestId: String): JobAccepted {
        fun id(text: String) = runCatching { UUID.fromString(Uuids.requireCanonical(text)) }.getOrNull() ?: badRequest("INVALID_SUCCESSOR")
        val chosen = successors.associate { id(it.groupId) to id(it.userId) }
        if (chosen.size != successors.size) badRequest("INVALID_SUCCESSOR")
        val now = clock.now()
        fun memberOf() = Memberships.selectAll().where { (Memberships.userId eq p.userId) and Memberships.removedAt.isNull() }.map { it[Memberships.groupId] }
        // Lock order group → membership → users (as leave/transfer/accept, S1-a review): the group rows first, in one fixed order.
        memberOf().sortedBy { it.toString() }.forEach { g -> with(groups) { groupRow(g, forUpdate = true) } }
        val user = Users.selectAll().where { Users.id eq p.userId }.forUpdate().single()
        if (user[Users.deletionStatus] != "ACTIVE") conflict("DELETION_IN_PROGRESS")
        for (device in Devices.selectAll().where { (Devices.userId eq p.userId) and Devices.revokedAt.isNull() }.map { it[Devices.id] }) {
            with(accounts) {
                revokeDevice(p.userId, device, now, removeDevice = true, notifyDevice = device != p.deviceId, reason = SessionRevokeReason.ACCOUNT_DELETED)
            }
        }
        for (groupId in memberOf()) {
            with(groups) { departAccount(groupId, p.userId, chosen[groupId]) }
        }
        for (alarm in loadAlarms { (AlarmsTable.ownerUserId eq p.userId) and AlarmsTable.deletedAt.isNull() }) {
            val deleted = (AlarmEditor.delete(alarm.definition, alarm.revision, now) as EditResult.Accepted).definition
            AlarmsTable.update({ AlarmsTable.id eq alarm.id }) { it[revision] = deleted.revision; it[deletedAt] = now; it[updatedAt] = now; it[updatedBy] = p.userId }
        }
        Users.update({ Users.id eq p.userId }) {
            it[deletionStatus] = "PENDING"; it[deletionRequestedAt] = now; it[accountEpoch] = user[Users.accountEpoch] + 1; it[updatedAt] = now
        }
        journal(app, "ACCOUNT_DELETED", p.userId, null, null, user[Users.accountEpoch] + 1)
        val token = Crypto.token(24)
        val id = UUID.randomUUID()
        DeletionJobs.insert {
            it[DeletionJobs.id] = id; it[userId] = p.userId; it[authSubject] = user[Users.authSubject]; it[status] = "PENDING"
            it[statusTokenHash] = Crypto.sha256Hex(token); it[requestedAt] = now; it[steps] = "REVOKED"; it[attempts] = 0
        }
        audit(app, requestId, "DELETION_REQUEST", p.userId, null, null, "OK")
        return JobAccepted(id.toString(), "PENDING", token, now)
    }

    fun Transaction.deletionStatus(jobId: UUID, token: String?): JobStatus {
        val row = DeletionJobs.selectAll().where { DeletionJobs.id eq jobId }.singleOrNull() ?: notFound()
        if (token == null || !Crypto.constantTimeEquals(Crypto.sha256Hex(token), row[DeletionJobs.statusTokenHash])) notFound()
        return JobStatus(jobId.toString(), row[DeletionJobs.status], row[DeletionJobs.requestedAt], row[DeletionJobs.completedAt],
            row[DeletionJobs.steps].split(',').filter { it.isNotBlank() })
    }

    /** Hard-deletes the user's server data; group data stays but loses this user's authorship/responses/alias (PRD 5.3). */
    fun Transaction.purgeUser(userId: UUID) {
        sqlUpdate("DELETE FROM device_executions WHERE user_id = ?", userId)
        sqlUpdate("DELETE FROM delivery_outbox WHERE user_id = ?", userId)
        sqlUpdate("DELETE FROM sync_events WHERE user_id = ?", userId)
        sqlUpdate("DELETE FROM action_receipts WHERE user_id = ?", userId)
        sqlUpdate("DELETE FROM imports WHERE user_id = ?", userId)
        sqlUpdate("DELETE FROM export_jobs WHERE user_id = ?", userId)
        sqlUpdate("DELETE FROM device_pairings WHERE approver_user_id = ?", userId)
        sqlUpdate("DELETE FROM sessions WHERE user_id = ?", userId)
        sqlUpdate("DELETE FROM devices WHERE user_id = ?", userId)
        sqlUpdate("DELETE FROM remote_snooze_cooldowns WHERE user_id = ? OR actor_id = ?", userId, userId)
        sqlUpdate("DELETE FROM member_action_gates WHERE user_id = ?", userId)
        sqlUpdate("DELETE FROM member_states WHERE user_id = ?", userId)
        sqlUpdate("DELETE FROM remote_effects WHERE target_user_id = ?", userId)
        sqlUpdate("UPDATE remote_effects SET actor_id = NULL, visible_actor_id = NULL WHERE actor_id = ? OR visible_actor_id = ?", userId, userId)
        sqlUpdate("DELETE FROM participations WHERE user_id = ?", userId)
        sqlUpdate("DELETE FROM alarms WHERE owner_user_id = ?", userId)
        sqlUpdate("UPDATE alarms SET created_by = NULL WHERE created_by = ?", userId)
        sqlUpdate("UPDATE alarms SET updated_by = NULL WHERE updated_by = ?", userId)
        sqlUpdate("UPDATE groups SET previous_owner_id = NULL WHERE previous_owner_id = ?", userId)
        sqlUpdate("UPDATE invites SET creator_id = NULL WHERE creator_id = ?", userId)
        sqlUpdate("DELETE FROM memberships WHERE user_id = ?", userId)
        sqlUpdate(
            // PRD 5.3: the age record (accounts made before rev 9) goes with the account.
            "UPDATE users SET auth_subject = NULL, email = NULL, display_name = NULL, age16_confirmed_at = NULL, age_policy_version = NULL, " +
                "deletion_status = 'DELETED', updated_at = ? WHERE id = ?",
            clock.now(), userId,
        )
    }

    /**
     * Purges only once the SESSION_REVOKED pushes to the user's other devices have finished (sent/dead) or [DELETION_PUSH_GRACE]
     * has passed, so the purge never deletes a revocation that is still queued (review M-6).
     */
    suspend fun processDeletions(limit: Int = 5): Int {
        val now = clock.now()
        val jobs = app.db.tx {
            DeletionJobs.selectAll().where { DeletionJobs.status eq "PENDING" }.orderBy(DeletionJobs.requestedAt to SortOrder.ASC).limit(limit)
                .map { Triple(it[DeletionJobs.id], it[DeletionJobs.userId], it[DeletionJobs.authSubject]) to it[DeletionJobs.requestedAt] }
                .filter { (job, requestedAt) ->
                    now - requestedAt >= DELETION_PUSH_GRACE || sqlQuery(
                        "SELECT 1 FROM delivery_outbox WHERE user_id = ? AND status IN ('pending', 'leased', 'retry') LIMIT 1", job.second) { true }.isEmpty()
                }.map { it.first }
        }
        for ((jobId, userId, subject) in jobs) {
            app.db.tx { purgeUser(userId); DeletionJobs.update({ DeletionJobs.id eq jobId }) { it[steps] = "REVOKED,SERVER_DATA_DELETED" } }
            val providerDone = runCatching { subject == null || app.authAdmin.deleteUser(subject) }.getOrElse { log.warn("auth provider deletion failed job={}", jobId); false }
            app.db.tx {
                if (providerDone) {
                    DeletionJobs.update({ DeletionJobs.id eq jobId }) {
                        it[status] = "COMPLETED"; it[completedAt] = clock.now(); it[authSubject] = null
                        it[steps] = "REVOKED,SERVER_DATA_DELETED,AUTH_ACCOUNT_DELETED"
                    }
                    audit(app, null, "DELETION_COMPLETE", userId, null, null, "OK")
                } else {
                    sqlUpdate("UPDATE deletion_jobs SET attempts = attempts + 1, last_error = 'AUTH_PROVIDER' WHERE id = ?", jobId)
                }
            }
        }
        return jobs.size
    }

    // ------------------------------------------------------------------ revocation journal export / re-apply (PRD 6.7)

    /** Copies unexported journal rows to the external sink (JSONL per UTC day, fsync) and marks them exported. */
    fun Transaction.exportJournal(dir: File, limit: Int = 500): Int {
        val rows = RevocationJournalTable.selectAll().where { RevocationJournalTable.exportedAt.isNull() }
            .orderBy(RevocationJournalTable.seq to SortOrder.ASC).limit(limit).forUpdate().toList()
        if (rows.isEmpty()) return 0
        dir.mkdirs()
        for ((day, group) in rows.groupBy { it[RevocationJournalTable.at].toString().take(10) }) {
            FileOutputStream(File(dir, "revocations-$day.jsonl"), true).use { out ->
                for (r in group) {
                    val entry = JournalEntry(r[RevocationJournalTable.seq], r[RevocationJournalTable.kind], r[RevocationJournalTable.userId].toString(),
                        r[RevocationJournalTable.subjectId], r[RevocationJournalTable.detail], r[RevocationJournalTable.epoch], r[RevocationJournalTable.at].toString())
                    out.write((ProtocolJson.strict.encodeToString(JournalEntry.serializer(), entry) + "\n").encodeToByteArray())
                }
                out.fd.sync()
            }
        }
        val now = clock.now()
        rows.forEach { r -> RevocationJournalTable.update({ RevocationJournalTable.seq eq r[RevocationJournalTable.seq] }) { it[exportedAt] = now } }
        return rows.size
    }

    /**
     * After a PITR/restore: re-applies every journaled revocation idempotently (latest epochs win, nothing granted back) and
     * expires stale queue rows, before the service is opened again (PRD 6.7 복구 런북, NFR-005).
     */
    fun Transaction.reapply(entries: List<JournalEntry>, accounts: Accounts): Int {
        val now = clock.now()
        var applied = 0
        for (e in entries.sortedBy { it.seq }) {
            val user = runCatching { UUID.fromString(e.userId) }.getOrNull() ?: continue
            val userRow = Users.selectAll().where { Users.id eq user }.forUpdate().singleOrNull() ?: continue
            val epoch = e.epoch ?: 0
            when (e.kind) {
                "ACCOUNT_DELETED" -> if (userRow[Users.deletionStatus] == "ACTIVE") {
                    // Every session of the account says ACCOUNT_DELETED, also those this pass already ended through the deletion's
                    // earlier DEVICE_REVOKED entries (journaled first, closest reason DEVICE_REMOVED) — S1-d5 review L1.
                    sqlUpdate("UPDATE sessions SET revoked_at = COALESCE(revoked_at, ?), revoked_reason = ? WHERE user_id = ?",
                        now, SessionRevokeReason.ACCOUNT_DELETED, user)
                    sqlUpdate("UPDATE devices SET revoked_at = ?, alarm_enabled = false, ringer_enabled_at = NULL, push_token_cipher = NULL, push_token_hash = NULL, session_epoch = session_epoch + 1 WHERE user_id = ? AND revoked_at IS NULL", now, user)
                    for (groupId in Memberships.selectAll().where { (Memberships.userId eq user) and Memberships.removedAt.isNull() }.map { it[Memberships.groupId] }) {
                        with(groups) { departAccount(groupId, user, chosen = null, journaled = false) }
                    }
                    Users.update({ Users.id eq user }) {
                        it[deletionStatus] = "PENDING"; it[deletionRequestedAt] = now; it[accountEpoch] = maxOf(userRow[Users.accountEpoch], epoch)
                    }
                    if (DeletionJobs.selectAll().where { DeletionJobs.userId eq user }.count() == 0L) DeletionJobs.insert {
                        it[id] = UUID.randomUUID(); it[userId] = user; it[authSubject] = userRow[Users.authSubject]; it[status] = "PENDING"
                        it[statusTokenHash] = Crypto.sha256Hex(Crypto.token(24)); it[requestedAt] = now; it[steps] = "REAPPLIED"; it[attempts] = 0
                    }
                    applied++
                }
                "ACCOUNT_SESSIONS_REVOKED" -> {
                    val changed = sqlUpdate("UPDATE users SET account_epoch = ? WHERE id = ? AND account_epoch < ?", epoch, user, epoch) +
                        sqlUpdate("UPDATE sessions SET revoked_at = ?, revoked_reason = ? WHERE user_id = ? AND revoked_at IS NULL AND account_epoch < ?",
                            now, SessionRevokeReason.REMOTE_SIGN_OUT, user, epoch)
                    if (changed > 0) applied++
                }
                "SESSION_REVOKED", "DEVICE_REVOKED" -> {
                    // Journal epoch = the device epoch right after the revocation. A device already at or past it (re-login before T,
                    // or already re-applied) is a later state and stays untouched.
                    val device = e.subjectId?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: continue
                    val current = sqlQuery("SELECT session_epoch FROM devices WHERE id = ? AND user_id = ? FOR UPDATE", device, user) { it.getLong(1) }.singleOrNull() ?: continue
                    if (current >= epoch) continue
                    sqlUpdate("UPDATE devices SET session_epoch = ?, ringer_enabled_at = NULL WHERE id = ?", epoch, device)
                    // S1-d5: the journal keeps no reason; the closest one keeps a restored session from being renewed silently.
                    val reason = if (e.kind == "DEVICE_REVOKED") SessionRevokeReason.DEVICE_REMOVED else SessionRevokeReason.SIGNED_OUT
                    sqlUpdate("UPDATE sessions SET revoked_at = ?, revoked_reason = ? WHERE device_id = ? AND revoked_at IS NULL AND session_epoch < ?",
                        now, reason, device, epoch)
                    if (e.kind == "DEVICE_REVOKED") sqlUpdate(
                        "UPDATE devices SET revoked_at = COALESCE(revoked_at, ?), alarm_enabled = false, ringer_enabled_at = NULL, push_token_cipher = NULL, push_token_hash = NULL WHERE id = ?",
                        now, device)
                    applied++
                }
                "MEMBERSHIP_ENDED" -> {
                    // Whatever the restored row looks like (active or already removed), the epoch ends up at least at the journal's,
                    // so a rejoin after the restore never reuses an epoch whose messages may still be around (PRD 6.4/6.7).
                    val group = e.subjectId?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: continue
                    // An Owner again in the restored state hands over first: the journaled explicit choice if still valid, else the
                    // automatic rule (D1), so the restore never leaves the group without an Owner.
                    if (loadMembership(group, user)?.let { it.active && it.epoch < epoch && it.role == GroupRole.OWNER } == true)
                        with(groups) { handOverOnRestore(group, user, OwnerChoice.decode(e.detail), deleting = "ACCOUNT_DELETED" in e.detail?.split(' ').orEmpty()) }
                    val m = loadMembership(group, user, forUpdate = true)
                    if (m == null) {
                        // First join and leave both after T: recreate the ended period so a rejoin starts above the journal epoch.
                        if (sqlQuery("SELECT 1 FROM groups WHERE id = ?", group) { true }.isEmpty()) continue
                        sqlUpdate("INSERT INTO memberships(group_id, user_id, role, membership_epoch, share_response, share_revision, successor_consent, joined_at, removed_at) " +
                            "VALUES (?, ?, 'MEMBER', ?, false, 0, false, ?, ?)", group, user, epoch, now, now)
                        applied++
                        continue
                    }
                    if (m.epoch >= epoch) continue
                    if (m.active) with(groups) { endMembership(group, user, "REAPPLIED", journaled = false) }
                    sqlUpdate("UPDATE memberships SET membership_epoch = GREATEST(membership_epoch, ?), removed_at = COALESCE(removed_at, ?), share_response = false " +
                        "WHERE group_id = ? AND user_id = ?", epoch, now, group, user)
                    applied++
                }
                "GROUP_DELETED" -> {
                    // PRD rev 13: the Owner deleted the group (its own MEMBERSHIP_ENDED, and every earlier leave, came first). A
                    // restored group goes again, with whatever rows it had at the backup's time.
                    val group = e.subjectId?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: continue
                    if (sqlQuery("SELECT 1 FROM groups WHERE id = ? FOR UPDATE", group) { true }.isEmpty()) continue
                    with(groups) { purgeGroup(group) }
                    applied++
                }
                "CONSENT_REVOKED" -> {
                    // Journal epoch = that type's consent epoch right after the revocation. Older restored state is revoked up to it;
                    // a missing row (participation created after T) is recreated opted-out at that epoch; newer state is kept.
                    val alarmId = e.subjectId?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: continue
                    val type = e.detail?.let { runCatching { ActionType.valueOf(it) }.getOrNull() } ?: continue
                    val alarm = loadAlarm(alarmId) ?: continue
                    val current = loadParticipation(alarmId, user, forUpdate = true)
                    val next = if (current == null) {
                        val epochOf = alarm.groupId?.let { loadMembership(it, user)?.epoch }
                        Participation(alarmId.toString(), user.toString(), optedIn = false, revision = 1, membershipEpoch = epochOf,
                            dismissConsentEpoch = if (type == ActionType.DISMISS) epoch else 0, snoozeConsentEpoch = if (type == ActionType.SNOOZE) epoch else 0)
                    } else if (current.consentEpoch(type) < epoch) {
                        val revoked = ConsentPolicy.revoke(current, setOf(type))
                        (if (type == ActionType.DISMISS) revoked.copy(dismissConsentEpoch = epoch) else revoked.copy(snoozeConsentEpoch = epoch))
                            .copy(revision = current.revision + 1)
                    } else continue
                    saveParticipation(next, now, consentChanged = true)
                    revokePendingEffects(app, alarmId, user, setOf(type), null, null)
                    applied++
                }
                "SHARING_OFF" -> {
                    val group = e.subjectId?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: continue
                    applied += sqlUpdate("UPDATE memberships SET share_response = false, share_revision = GREATEST(share_revision, ?) WHERE group_id = ? AND user_id = ? AND share_revision < ?",
                        epoch, group, user, epoch)
                }
            }
        }
        // Queue hygiene after restore: expired rows are never delivered, expired effects never applied (만료 큐 폐기).
        sqlUpdate("UPDATE delivery_outbox SET status = 'dead', error_code = 'EXPIRED_AFTER_RESTORE' WHERE status IN ('pending','retry','leased') AND expires_at <= ?", now)
        sqlUpdate("UPDATE remote_effects SET status = 'EXPIRED', updated_at = ? WHERE status = 'PENDING' AND expires_at <= ?", now, now)
        return applied
    }

    /**
     * Deletes the exported journal's day files whose last possible entry is older than [before] (Housekeeping: as long as the
     * journal's rows, privacy policy 4). Other files in [dir] are left alone. Returns how many went.
     */
    fun pruneJournal(dir: File, before: Instant): Int {
        val files = dir.listFiles() ?: return 0
        return files.count { f ->
            val day = JOURNAL_FILE.matchEntire(f.name)?.let { runCatching { LocalDate.parse(it.groupValues[1]) }.getOrNull() } ?: return@count false
            // A day's file only: a link or a directory under that name is left alone (legal review L4).
            day.plus(1, DateTimeUnit.DAY).atStartOfDayIn(TimeZone.UTC) <= before &&
                java.nio.file.Files.isRegularFile(f.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS) && f.delete()
        }
    }

    fun readJournal(dir: File): List<JournalEntry> =
        (dir.listFiles { f -> f.name.startsWith("revocations-") && f.name.endsWith(".jsonl") } ?: emptyArray()).sortedBy { it.name }
            .flatMap { f -> f.readLines().filter { it.isNotBlank() }.map { ProtocolJson.tolerant.decodeFromString(JournalEntry.serializer(), it) } }
            .distinctBy { it.seq }
}
