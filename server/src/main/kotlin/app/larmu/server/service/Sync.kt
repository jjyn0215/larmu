package app.larmu.server.service

import app.larmu.server.db.Alarms as AlarmsTable
import app.larmu.server.db.Bindings
import app.larmu.server.db.Devices
import app.larmu.server.db.Effects
import app.larmu.server.db.Memberships
import app.larmu.server.db.SyncEvents
import app.larmu.server.db.Users
import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.server.http.ApiException
import app.larmu.shared.domain.AlarmAggregateReducer
import app.larmu.shared.domain.AlarmRecord as SharedAlarmRecord
import app.larmu.shared.protocol.AlarmDelete
import app.larmu.shared.protocol.BindingDto
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.ProtocolCodec
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.ScheduleDto
import app.larmu.shared.protocol.SnapshotAlarm
import app.larmu.shared.protocol.SyncCursor
import app.larmu.shared.protocol.SyncPage
import app.larmu.shared.protocol.SyncSnapshot
import io.ktor.http.HttpStatusCode
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlin.time.Duration.Companion.days
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.greater
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.or
import org.jetbrains.exposed.sql.selectAll

/**
 * A [cursor] below the user's log [floor] cannot be replayed: 410 FULL_SYNC_REQUIRED, and the client takes a snapshot. When the
 * cursor is from an earlier sync generation the server was restored since (S1-d6, [SyncCursor]) and the answer says so.
 */
fun requireReplayable(cursor: Long, floor: Long) {
    if (cursor >= floor) return
    val restored = SyncCursor.generation(cursor) < SyncCursor.generation(floor)
    throw ApiException(HttpStatusCode.Gone, "FULL_SYNC_REQUIRED", reason = if (restored) SyncCursor.SERVER_RESTORED else null)
}

/**
 * S1-d6 restore step (`reapply-revocations`, PRD 6.7 복구 런북, with the service stopped): starts a new sync generation so every
 * cursor handed out before the restore is below every user's log floor ([requireReplayable] → 410 SERVER_RESTORED) — otherwise a
 * device whose cursor had passed the restored position would get empty pages and miss what is written after the restore.
 * The new generation is above the restored database's and above [atLeast], the highest one ever started (kept outside the
 * database in [SyncGenerationFile], so restoring to a point before an earlier restore cannot reuse a generation). [record] runs
 * before the transaction commits, with the new generation. Returns it.
 */
fun Transaction.startSyncGeneration(atLeast: Long, record: (Long) -> Unit): Long {
    val current = sqlQuery("SELECT COALESCE(max(GREATEST(event_seq, event_floor) >> ${SyncCursor.GENERATION_SHIFT}), 0) FROM users") { it.getLong(1) }.single()
    val generation = maxOf(current, atLeast) + 1
    val base = SyncCursor.base(generation)
    sqlUpdate("UPDATE users SET event_seq = GREATEST(event_seq, ?), event_floor = GREATEST(event_floor, ?)", base, base)
    record(generation)
    return generation
}

/** The highest sync generation ever started, next to the revocation journal (outside the database, survives a restore). */
object SyncGenerationFile {
    const val NAME = "sync-generation"

    fun read(dir: File): Long = File(dir, NAME).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() ?: 0

    /** Written whole (temporary file, fsync, atomic rename) before the database change commits. */
    fun write(dir: File, generation: Long) {
        dir.mkdirs()
        val tmp = File(dir, "$NAME.tmp")
        java.io.FileOutputStream(tmp).use { out -> out.write("$generation\n".encodeToByteArray()); out.fd.sync() }
        Files.move(tmp.toPath(), File(dir, NAME).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }
}

class Sync(private val app: App) {
    private val clock get() = app.clock

    /** Events after [cursor] the caller may still see, plus the cursor to continue from (PRD 6.4 복구). */
    fun Transaction.page(p: Principal, cursor: Long, limit: Int): SyncPage {
        val floor = Users.selectAll().where { Users.id eq p.userId }.single()[Users.eventFloor]
        // Events older than the retained log, or from before a restore, cannot be replayed: the client takes a snapshot instead.
        requireReplayable(cursor, floor)
        val rows = SyncEvents.selectAll().where { (SyncEvents.userId eq p.userId) and (SyncEvents.eventSeq greater cursor) }
            .orderBy(SyncEvents.eventSeq to SortOrder.ASC).limit(limit + 1).map { SyncEventRow(it) }
        val scanned = rows.take(limit)
        val events = filterAndRender(p, scanned)
        return SyncPage(events, scanned.lastOrNull()?.seq ?: cursor, rows.size > limit)
    }

    fun Transaction.filterAndRender(p: Principal, rows: List<SyncEventRow>): List<JsonObject> {
        if (rows.isEmpty()) return emptyList()
        val now = clock.now()
        val groups = rows.mapNotNull { it.groupId }.distinct()
        val memberships = groups.associateWith { loadMembership(it, p.userId) }
        val effectIds = rows.mapNotNull { it.effectId }.distinct()
        val statuses = if (effectIds.isEmpty()) emptyMap() else
            Effects.selectAll().where { Effects.id inList effectIds }.associate { it[Effects.id] to it[Effects.status] }
        return rows.filter { deliverable(it, now, memberships) { id -> statuses[id] } }.map { row ->
            ProtocolJson.strict.parseToJsonElement(ProtocolCodec.encodeEnvelope(row.envelope(p.deviceId, p.sessionEpoch))).jsonObject
        }
    }

    /**
     * GET /sync/snapshot: one REPEATABLE READ view of everything the caller may hold now plus the matching cursor. Only
     * currently valid effects travel; revoked/expired ones never come back through a snapshot (PRD 6.4).
     */
    fun Transaction.snapshot(p: Principal, accounts: Accounts): SyncSnapshot {
        val now = clock.now()
        val user = Users.selectAll().where { Users.id eq p.userId }.single()
        val memberships = Memberships.selectAll().where { (Memberships.userId eq p.userId) and Memberships.removedAt.isNull() }.map { MembershipRow(it) }
        val groupIds = memberships.map { it.groupId }
        val groupsService = Groups(app)
        val groups = memberships.map { m -> with(groupsService) { groupDto(m.groupId, m) } }
        val alarms = loadAlarms { ((AlarmsTable.ownerUserId eq p.userId) or (AlarmsTable.groupId inList groupIds)) and AlarmsTable.deletedAt.isNull() }
        val bindings = Bindings.selectAll().where { Bindings.deviceId eq p.deviceId }.associate { it[Bindings.alarmId] to it }
        val editors = editorNames(alarms)
        val snapshotAlarms = alarms.map { a ->
            val shared = SharedAlarmRecord(a.id.toString(), a.definition, a.versions, a.revision, a.deletedAt)
            val kept = AlarmAggregateReducer.prune(shared, now - OCCURRENCE_WINDOW).versions
            SnapshotAlarm(
                definition = a.liveDefinitionDto(editors),
                versions = kept.map { ScheduleDto.from(it) },
                participation = loadParticipation(a.id, p.userId)?.let { ParticipationDto.from(it) },
                binding = bindings[a.id]?.let { BindingDto(p.deviceId.toString(), a.id.toString(), it[Bindings.enabled], it[Bindings.revision]) },
                ownStates = openOwnStates(a.id, p.userId, now),
                effects = validEffects(a.id, p.userId, now),
                membershipEpoch = a.groupId?.let { g -> memberships.firstOrNull { it.groupId == g }?.epoch },
            )
        }
        val tombstones = loadAlarms {
            ((AlarmsTable.ownerUserId eq p.userId) or (AlarmsTable.groupId inList groupIds)) and (AlarmsTable.deletedAt greater (now - 30.days))
        }.map { AlarmDelete(it.id.toString(), it.revision, it.deletedAt!!, it.deletedAt!!) }
        val device = Devices.selectAll().where { Devices.id eq p.deviceId }.single().toDeviceDto(p.deviceId)
        return SyncSnapshot(user[Users.eventSeq], now, user.toProfile(), device, p.sessionEpoch, groups, snapshotAlarms, tombstones)
    }

    /** SSE shard of a user, identical to the NOTIFY trigger's `hashtext(user_id::text) & 63`. */
    fun Transaction.userShard(userId: UUID): Int = sqlQuery("SELECT hashtext(?::text) & 63", userId.toString()) { it.getInt(1) }.single()

    fun Transaction.groupsOf(userId: UUID): List<UUID> =
        Memberships.selectAll().where { (Memberships.userId eq userId) and Memberships.removedAt.isNull() }.map { it[Memberships.groupId] }

    /** Still a valid session for the stream (epochs, revocation, deletion) — re-checked on every wake (PRD 6.4 세션). */
    /** S1-d: the reason kept on this revoked session ([app.larmu.shared.protocol.SessionRevokeReason]), if any. */
    fun Transaction.revokedReason(p: Principal): String? =
        sqlQuery("SELECT revoked_reason FROM sessions WHERE id = ? AND revoked_reason IS NOT NULL", p.sessionId) { it.getString(1) }.singleOrNull()

    /** U14: this session's token was traded for a new one (`/sessions/refresh`), not ended. */
    fun Transaction.rotated(p: Principal): Boolean =
        sqlQuery("SELECT 1 FROM sessions WHERE id = ? AND rotated_to IS NOT NULL", p.sessionId) { true }.isNotEmpty()

    fun Transaction.sessionStillValid(p: Principal): Boolean = sqlQuery(
        """SELECT 1 FROM sessions s JOIN devices d ON d.id = s.device_id JOIN users u ON u.id = s.user_id
           WHERE s.id = ? AND s.revoked_at IS NULL AND s.expires_at > ? AND d.revoked_at IS NULL AND d.session_epoch = s.session_epoch
             AND u.account_epoch = s.account_epoch AND u.deletion_status = 'ACTIVE'""",
        p.sessionId, clock.now(),
    ) { true }.isNotEmpty()
}
