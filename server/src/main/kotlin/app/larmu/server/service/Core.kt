package app.larmu.server.service

import app.larmu.server.Crypto
import app.larmu.server.ServerConfig
import app.larmu.server.auth.AuthAdmin
import app.larmu.server.auth.IdTokenVerifier
import app.larmu.server.db.AlarmVersions
import app.larmu.server.db.Alarms
import app.larmu.server.db.AuditEvents
import app.larmu.server.db.Cooldowns
import app.larmu.server.db.Db
import app.larmu.server.db.Gates
import app.larmu.server.db.MemberStates
import app.larmu.server.db.Memberships
import app.larmu.server.db.Participations
import app.larmu.server.db.Receipts
import app.larmu.server.db.jdbc
import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.server.db.uuid
import app.larmu.server.http.ApiException
import app.larmu.server.http.badRequest
import app.larmu.server.http.conflict
import app.larmu.server.http.gone
import app.larmu.server.push.PushSender
import app.larmu.shared.domain.ActionGate
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.OwnKind
import app.larmu.shared.domain.OwnState
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleTimeline
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.WeekdaySet
import app.larmu.shared.protocol.AlarmDefinitionDto
import app.larmu.shared.protocol.GroupRole
import app.larmu.shared.protocol.ScheduleRuleDto
import io.ktor.http.HttpStatusCode
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import org.jetbrains.exposed.sql.Op
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.insertIgnore
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import org.slf4j.LoggerFactory
import java.security.GeneralSecurityException
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration

/**
 * Request and response bounds that do not depend on the plan. Usage limits (devices, web sessions and ringers, groups, members,
 * alarms) are per plan: [Entitlements]/[PlanTable] (S1-d).
 */
object Limits {
    const val PAGE_DEFAULT = 50
    const val PAGE_MAX = 100
    const val PLAN_MAX_DAYS = 31
    /**
     * G11 `/plan` item cap (S1-c). The S1-b worst case (600 daily alarms × 31 days) was 18,600 items / 5.6 MiB; 2,000 keeps a
     * response near 1 MiB even with 80-character titles, still covers 31 days for up to 64 daily alarms and 3 days at the worst
     * density (docs/s1-verification.md 12절).
     */
    const val PLAN_MAX_ITEMS = 2_000
    /** S1-c `/ring-plan`: default window now-60분 … now+48시간, at most 7 days, 200 nearest items (web-ringing-plan C1). */
    const val RING_PLAN_MAX_DAYS = 7
    const val RING_PLAN_MAX_ITEMS = 200
}

/** Server wall clock truncated to milliseconds so values round-trip through TIMESTAMPTZ and the wire unchanged. */
class ServerClock(private val clock: Clock) {
    fun now(): Instant = Instant.fromEpochMilliseconds(clock.now().toEpochMilliseconds())
}

/** Process-wide services shared by routes, the delivery worker and housekeeping (one JVM, PRD 6.2). */
class App(
    val config: ServerConfig,
    val db: Db,
    clock: Clock,
    val verifier: IdTokenVerifier,
    val authAdmin: AuthAdmin,
    val push: PushSender,
    /** S1-d usage limits per plan; tests pass their own table. */
    val plans: PlanTable = PlanTable(),
) {
    val clock = ServerClock(clock)
    val keys = config.keys
    val limiter = RateLimiter(this.clock)
    val hub = SyncHub()
    val pairingWaits = PairingWaits(config.maxPairingWaits)
}

/** Response captured for an Idempotency-Key receipt. */
class Stored(val status: HttpStatusCode, val body: String, val replayed: Boolean = false)

private val KEY_PATTERN = Regex("[A-Za-z0-9._:-]{8,128}")
private val receiptLog = LoggerFactory.getLogger("app.larmu.server.receipts")

/**
 * Receipt bodies that carry a bearer secret are kept sealed, never in clear: PRD 8 stores invite tokens only as an HMAC, yet a
 * retry under the same key must get the same token back (else it mints a second link). So such a body is AES-GCM encrypted
 * under [app.larmu.server.Keys.receipt] with the format version, the receipt's user and its key as associated data; a database or
 * backup copy alone does not yield a usable token. A secret is any JSON string member named `token` or `…Token`: today the invite
 * token (POST /groups/{id}/invites) and the deletion status token (POST /account/deletion). Session and CSRF tokens are not
 * receipted, and an export is fetched with the re-authenticated session, not a link (docs/s1-verification.md 13).
 */
object ReceiptSeal {
    /** In the stored prefix and in the associated data, so a later format can never open or be read as this one. */
    private const val VERSION = "v1"
    private const val SEALED = "sealed:"
    private const val PREFIX = "$SEALED$VERSION:"
    private const val SECRET_MEMBER = "\"[A-Za-z0-9_]*[tT]oken\":\""
    /** The same rule for the legacy pass in SQL (PostgreSQL `~`). A sealed body is base64 and never matches. */
    const val SECRET_MEMBER_SQL = SECRET_MEMBER
    /** Every sealed body, of any version (SQL `LIKE`). A clear body is JSON or empty, so it never starts like this. */
    const val SEALED_SQL_LIKE = "$SEALED%"
    private val secretMember = Regex(SECRET_MEMBER)

    fun needsSeal(body: String): Boolean = secretMember.containsMatchIn(body)

    fun seal(key: ByteArray, userId: UUID, idemKey: String, body: String): String =
        PREFIX + Base64.getEncoder().encodeToString(Crypto.encrypt(key, body, aad(userId, idemKey)))

    /** The stored body in clear; null when a sealed body cannot be opened (master key rotated, moved to another row, other version). */
    fun open(key: ByteArray, userId: UUID, idemKey: String, stored: String): String? {
        if (!stored.startsWith(SEALED)) return stored
        if (!stored.startsWith(PREFIX)) return null
        return try {
            Crypto.decrypt(key, Base64.getDecoder().decode(stored.substring(PREFIX.length)), aad(userId, idemKey))
        } catch (_: GeneralSecurityException) { null } catch (_: IllegalArgumentException) { null }
    }

    private fun aad(userId: UUID, idemKey: String) = "action_receipt:$VERSION\n$userId\n$idemKey".encodeToByteArray()
}

/**
 * Seals receipts written in clear before [ReceiptSeal] existed; returns how many it sealed (at most [limit]). Housekeeping runs
 * it once per process start until a pass comes back short, so no Flyway data migration is needed and replays keep working.
 */
fun Transaction.sealLegacyReceipts(key: ByteArray, limit: Int = 500): Int {
    val rows = sqlQuery(
        "SELECT user_id, idem_key, response_body FROM action_receipts WHERE response_body ~ ? LIMIT ? FOR UPDATE SKIP LOCKED",
        ReceiptSeal.SECRET_MEMBER_SQL, limit,
    ) { Triple(it.getObject(1, UUID::class.java), it.getString(2), it.getString(3)) }
    for ((userId, idemKey, body) in rows) {
        sqlUpdate("UPDATE action_receipts SET response_body = ? WHERE user_id = ? AND idem_key = ?",
            ReceiptSeal.seal(key, userId, idemKey, body), userId, idemKey)
    }
    return rows.size
}

/**
 * Rollback aid (`server unseal-receipts`, run with this image while the service is stopped): opens every sealed receipt back
 * into clear so an image without [ReceiptSeal] replays it. Returns (opened, left sealed because unreadable). Sealed receipts are
 * only the secret-bearing ones of the last 30 days, so one transaction is enough.
 */
fun Transaction.unsealReceipts(key: ByteArray): Pair<Int, Int> {
    val rows = sqlQuery("SELECT user_id, idem_key, response_body FROM action_receipts WHERE response_body LIKE ? FOR UPDATE", ReceiptSeal.SEALED_SQL_LIKE) {
        Triple(it.getObject(1, UUID::class.java), it.getString(2), it.getString(3))
    }
    var opened = 0
    for ((userId, idemKey, body) in rows) {
        val clear = ReceiptSeal.open(key, userId, idemKey, body) ?: continue
        sqlUpdate("UPDATE action_receipts SET response_body = ? WHERE user_id = ? AND idem_key = ?", clear, userId, idemKey)
        opened++
    }
    return opened to rows.size - opened
}

/**
 * Idempotency receipts (PRD 7.1 ActionReceipt, 7.2): the receipt row is inserted first in the same transaction as the
 * write. A concurrent duplicate blocks on the unique key and then replays; a different body under the same key is 409.
 * Failed requests roll back (nothing to replay), so only committed successes are stored, kept 30 days. A body with a secret is
 * stored sealed ([ReceiptSeal]); one that can no longer be opened answers 410 IDEMPOTENCY_RECEIPT_UNREADABLE, never a re-run.
 */
fun Transaction.idempotent(
    userId: UUID, idempotencyKey: String?, requestHash: String, now: Instant, receiptKey: ByteArray, requestId: String?, op: Transaction.() -> Stored,
): Stored {
    val key = requireIdempotencyKey(idempotencyKey)
    val inserted = Receipts.insertIgnore {
        it[Receipts.userId] = userId; it[idemKey] = key; it[Receipts.requestHash] = requestHash; it[createdAt] = now
    }.insertedCount
    if (inserted == 0) {
        val row = Receipts.selectAll().where { (Receipts.userId eq userId) and (Receipts.idemKey eq key) }.single()
        if (row[Receipts.requestHash] != requestHash) conflict("IDEMPOTENCY_CONFLICT")
        val status = row[Receipts.responseStatus] ?: conflict("IDEMPOTENCY_IN_PROGRESS")
        val body = ReceiptSeal.open(receiptKey, userId, key, row[Receipts.responseBody] ?: "") ?: run {
            receiptLog.warn("idempotency receipt unreadable requestId={} code={}", requestId, "IDEMPOTENCY_RECEIPT_UNREADABLE")
            gone("IDEMPOTENCY_RECEIPT_UNREADABLE")
        }
        return Stored(HttpStatusCode.fromValue(status), body, replayed = true)
    }
    val result = op()
    val stored = if (ReceiptSeal.needsSeal(result.body)) ReceiptSeal.seal(receiptKey, userId, key, result.body) else result.body
    Receipts.update({ (Receipts.userId eq userId) and (Receipts.idemKey eq key) }) {
        it[responseStatus] = result.status.value; it[responseBody] = stored
    }
    return result
}

/** A usable Idempotency-Key (PRD 7.2), else 400 IDEMPOTENCY_KEY_REQUIRED. */
fun requireIdempotencyKey(key: String?): String {
    if (key == null || !KEY_PATTERN.matches(key)) badRequest("IDEMPOTENCY_KEY_REQUIRED")
    return key
}

fun requestHash(method: String, path: String, body: String) = Crypto.sha256Hex("$method $path\n$body")

/**
 * In-memory sliding-window limiter (single JVM). Used for invite enumeration, logins, pairings and action floods (PRD 8). Each
 * key remembers the longest window it was hit with, so [prune] (Housekeeping) can drop keys whose hits all lie behind it —
 * per-pairing and per-address keys would otherwise pile up for the life of the process (Q1 review 5).
 */
class RateLimiter(private val clock: ServerClock) {
    private class Bucket(var window: Long) { val hits = ArrayDeque<Long>() }
    private val buckets = ConcurrentHashMap<String, Bucket>()

    /** Records a hit and returns false if [limit] is already reached within [window]. Atomic per key ([ConcurrentHashMap.compute]). */
    fun tryHit(key: String, limit: Int, window: Duration): Boolean {
        val now = clock.now().toEpochMilliseconds()
        val span = window.inWholeMilliseconds
        var allowed = false
        buckets.compute(key) { _, existing ->
            val b = existing ?: Bucket(span)
            b.window = maxOf(b.window, span)
            while (b.hits.isNotEmpty() && b.hits.first() <= now - span) b.hits.removeFirst()
            allowed = b.hits.size < limit
            if (allowed) b.hits.addLast(now)
            b
        }
        return allowed
    }

    fun count(key: String, window: Duration): Int {
        val now = clock.now().toEpochMilliseconds()
        var n = 0
        buckets.computeIfPresent(key) { _, b -> n = b.hits.count { it > now - window.inWholeMilliseconds }; b }
        return n
    }

    /** Drops every key whose last hit is older than its window; returns how many keys remain. */
    fun prune(): Int {
        val now = clock.now().toEpochMilliseconds()
        for (key in buckets.keys) buckets.computeIfPresent(key) { _, b -> b.takeUnless { b.hits.isEmpty() || b.hits.last() <= now - b.window } }
        return buckets.size
    }

    val keys: Int get() = buckets.size

    fun reset() = buckets.clear()
}

/** Security audit with keyed truncated references only (PRD 5.3 식별자를 축소한 보안 감사 90일). */
fun Transaction.audit(app: App, requestId: String?, action: String, actor: UUID?, targetType: String?, target: String?, result: String) {
    AuditEvents.insert {
        it[at] = app.clock.now(); it[AuditEvents.requestId] = requestId; it[AuditEvents.action] = action
        it[actorRef] = actor?.let { a -> Crypto.ref(app.keys.audit, a.toString()) }
        it[AuditEvents.targetType] = targetType
        it[targetRef] = target?.let { t -> Crypto.ref(app.keys.audit, t) }
        it[AuditEvents.result] = result
    }
}

// ------------------------------------------------------------------ row ↔ shared domain mapping

fun ScheduleRuleDto.toRule() = ScheduleRule(localTime, WeekdaySet(weekdays), zoneId, startDate, endDate, enabled)

fun hhmm(t: LocalTime) = "${t.hour.toString().padStart(2, '0')}:${t.minute.toString().padStart(2, '0')}"

fun ResultRow.toVersion() = ScheduleVersion(
    this[AlarmVersions.version], this[AlarmVersions.effectiveAt],
    ScheduleRule(LocalTime.parse(this[AlarmVersions.localTime]), WeekdaySet(this[AlarmVersions.weekdays]), this[AlarmVersions.zoneId],
        this[AlarmVersions.startDate], this[AlarmVersions.endDate], this[AlarmVersions.enabled]),
)

/** One alarm row with all its kept schedule versions. */
class AlarmRecord(val row: ResultRow, val versions: List<ScheduleVersion>) {
    val id: UUID get() = row[Alarms.id]
    val scope: AlarmScope get() = AlarmScope.valueOf(row[Alarms.scope])
    val groupId: UUID? get() = row[Alarms.groupId]
    val ownerUserId: UUID? get() = row[Alarms.ownerUserId]
    val revision: Long get() = row[Alarms.revision]
    val deletedAt: Instant? get() = row[Alarms.deletedAt]
    val current: ScheduleVersion get() = versions.first { it.version == row[Alarms.scheduleVersion] }
    /**
     * S1-d9: when the alarm came to the server, if a kept schedule version reaches back before that — `POST /imports` keeps the
     * device's effectiveAt so occurrence IDs stay. An alarm made here starts its version at creation: null, nothing to bound.
     */
    val ringableFrom: Instant? get() = row[Alarms.createdAt].takeIf { created -> versions.any { it.effectiveAt < created } }
    val definition: AlarmDefinition get() = AlarmDefinition(id.toString(), scope, ownerUserId?.toString(), groupId?.toString(),
        row[Alarms.title], revision, current, deletedAt, ringableFrom)
    /**
     * Wire form with the server time of the latest accepted write (G2 "언제"). Without the writer's name: this form also goes
     * into the durable log (ALARM_UPSERT); live responses add the name with [liveDefinitionDto] (D5).
     */
    val definitionDto: AlarmDefinitionDto get() = AlarmDefinitionDto.from(definition).copy(updatedAt = row[Alarms.updatedAt])
    /** D5: [definitionDto] plus the latest writer's name from [editorNames]. */
    fun liveDefinitionDto(names: Map<UUID, String>): AlarmDefinitionDto = definitionDto.copy(updatedByDisplayName = names[id])
    val timeline: ScheduleTimeline get() = ScheduleTimeline(id.toString(), versions, deletedAt, ringableFrom)
}

fun Transaction.uuidArray(ids: Collection<UUID>): java.sql.Array = jdbc().createArrayOf("uuid", ids.toTypedArray())

/**
 * D5 "누가": the current name of each alarm's latest writer (alarms.updated_by), keyed by alarm ID. Only for live responses
 * (REST, 409 body, snapshot), never stored in the durable log, so no copy outlives a rename or an account deletion. A name is
 * given only while that account is active and, for a group alarm, while the writer is still a member of the group;
 * otherwise the client shows "언제" only.
 */
fun Transaction.editorNames(alarms: List<AlarmRecord>): Map<UUID, String> {
    val ids = alarms.filter { it.row[Alarms.updatedBy] != null }.map { it.id }
    if (ids.isEmpty()) return emptyMap()
    return sqlQuery(
        """SELECT a.id, u.display_name FROM alarms a JOIN users u ON u.id = a.updated_by
           WHERE a.id = ANY(?) AND u.deletion_status = 'ACTIVE' AND u.display_name IS NOT NULL
             AND (a.group_id IS NULL OR EXISTS (SELECT 1 FROM memberships m
                  WHERE m.group_id = a.group_id AND m.user_id = a.updated_by AND m.removed_at IS NULL))""",
        uuidArray(ids),
    ) { it.uuid("id")!! to it.getString("display_name") }.toMap()
}

fun Transaction.loadAlarm(id: UUID, forUpdate: Boolean = false): AlarmRecord? {
    val query = Alarms.selectAll().where { Alarms.id eq id }
    val row = (if (forUpdate) query.forUpdate() else query).singleOrNull() ?: return null
    val versions = AlarmVersions.selectAll().where { AlarmVersions.alarmId eq id }.map { it.toVersion() }.sortedBy { it.version }
    return AlarmRecord(row, versions)
}

fun Transaction.loadAlarms(where: org.jetbrains.exposed.sql.SqlExpressionBuilder.() -> Op<Boolean>): List<AlarmRecord> {
    val rows = Alarms.selectAll().where(where).toList()
    if (rows.isEmpty()) return emptyList()
    val ids = rows.map { it[Alarms.id] }
    val versions = AlarmVersions.selectAll().where { AlarmVersions.alarmId inList ids }.groupBy({ it[AlarmVersions.alarmId] }, { it.toVersion() })
    return rows.map { r -> AlarmRecord(r, versions[r[Alarms.id]].orEmpty().sortedBy { it.version }) }
}

fun ResultRow.toParticipation() = Participation(
    this[Participations.alarmId].toString(), this[Participations.userId].toString(), this[Participations.optedIn], this[Participations.revision],
    this[Participations.membershipEpoch], this[Participations.snoozeMinutes], ActionScope.valueOf(this[Participations.dismissScope]),
    ActionScope.valueOf(this[Participations.snoozeScope]), this[Participations.allowRemoteDismiss], this[Participations.allowRemoteSnooze],
    this[Participations.dismissConsentEpoch], this[Participations.snoozeConsentEpoch],
    optedInAt = if (this[Participations.optedIn]) this[Participations.optedInAt] else null,
    sound = this[Participations.sound],
)

fun Transaction.loadParticipation(alarmId: UUID, userId: UUID, forUpdate: Boolean = false): Participation? {
    val q = Participations.selectAll().where { (Participations.alarmId eq alarmId) and (Participations.userId eq userId) }
    return (if (forUpdate) q.forUpdate() else q).singleOrNull()?.toParticipation()
}

fun Transaction.saveParticipation(p: Participation, now: Instant, consentChanged: Boolean) {
    val alarm = UUID.fromString(p.alarmId)
    val user = UUID.fromString(p.userId)
    val exists = Participations.selectAll().where { (Participations.alarmId eq alarm) and (Participations.userId eq user) }.count() > 0
    fun fill(it: org.jetbrains.exposed.sql.statements.UpdateBuilder<*>) {
        it[Participations.optedIn] = p.optedIn; it[Participations.revision] = p.revision; it[Participations.membershipEpoch] = p.membershipEpoch
        it[Participations.snoozeMinutes] = p.snoozeMinutes; it[Participations.dismissScope] = p.dismissScope.name; it[Participations.snoozeScope] = p.snoozeScope.name
        it[Participations.allowRemoteDismiss] = p.allowRemoteDismiss; it[Participations.allowRemoteSnooze] = p.allowRemoteSnooze
        it[Participations.dismissConsentEpoch] = p.dismissConsentEpoch; it[Participations.snoozeConsentEpoch] = p.snoozeConsentEpoch
        it[Participations.optedInAt] = if (p.optedIn) p.optedInAt else null
        it[Participations.sound] = p.sound
        it[Participations.updatedAt] = now
        if (consentChanged) it[Participations.consentChangedAt] = now
    }
    if (exists) Participations.update({ (Participations.alarmId eq alarm) and (Participations.userId eq user) }) { fill(it) }
    else Participations.insert { it[Participations.alarmId] = alarm; it[Participations.userId] = user; fill(it) }
}

fun ResultRow.toOwnState(remoteSnoozeCount: Int) = OwnState(
    OwnKind.valueOf(this[MemberStates.ownKind]), this[MemberStates.ownSnoozeUntil], this[MemberStates.ownSnoozeCount], remoteSnoozeCount,
    this[MemberStates.revision], this[MemberStates.actionAt], this[MemberStates.lastActionId]?.toString(),
)

fun Transaction.loadOwnState(occurrenceId: UUID, userId: UUID, forUpdate: Boolean = false): OwnState {
    val gate = loadGate(occurrenceId, userId)
    val q = MemberStates.selectAll().where { (MemberStates.occurrenceId eq occurrenceId) and (MemberStates.userId eq userId) }
    return (if (forUpdate) q.forUpdate() else q).singleOrNull()?.toOwnState(gate.remoteSnoozeCount) ?: OwnState(remoteSnoozeCount = gate.remoteSnoozeCount)
}

fun Transaction.loadGate(occurrenceId: UUID, userId: UUID, forUpdate: Boolean = false): ActionGate {
    val q = Gates.selectAll().where { (Gates.occurrenceId eq occurrenceId) and (Gates.userId eq userId) }
    val row = (if (forUpdate) q.forUpdate() else q).singleOrNull() ?: return ActionGate()
    val cooldowns = Cooldowns.selectAll().where { (Cooldowns.occurrenceId eq occurrenceId) and (Cooldowns.userId eq userId) }
        .associate { it[Cooldowns.actorId].toString() to it[Cooldowns.lastAt] }
    return ActionGate(row[Gates.actionRevision], row[Gates.snoozeCount], row[Gates.remoteSnoozeCount], cooldowns)
}

/** Current (not removed) membership of [userId] in [groupId]. */
class MembershipRow(val row: ResultRow) {
    val groupId: UUID get() = row[Memberships.groupId]
    val userId: UUID get() = row[Memberships.userId]
    val role: GroupRole get() = GroupRole.valueOf(row[Memberships.role])
    val epoch: Long get() = row[Memberships.membershipEpoch]
    val shareResponse: Boolean get() = row[Memberships.shareResponse]
    val shareRevision: Long get() = row[Memberships.shareRevision]
    val successorConsent: Boolean get() = row[Memberships.successorConsent]
    val active: Boolean get() = row[Memberships.removedAt] == null
}

fun Transaction.loadMembership(groupId: UUID, userId: UUID, forUpdate: Boolean = false): MembershipRow? {
    val q = Memberships.selectAll().where { (Memberships.groupId eq groupId) and (Memberships.userId eq userId) }
    return (if (forUpdate) q.forUpdate() else q).singleOrNull()?.let { MembershipRow(it) }
}

fun Transaction.activeMembership(groupId: UUID, userId: UUID, forUpdate: Boolean = false): MembershipRow? =
    loadMembership(groupId, userId, forUpdate)?.takeIf { it.active }

fun Transaction.activeMembers(groupId: UUID): List<MembershipRow> =
    Memberships.selectAll().where { (Memberships.groupId eq groupId) and Memberships.removedAt.isNull() }.map { MembershipRow(it) }

/** Users who may read an alarm right now: the personal owner or the group's current members. */
fun Transaction.alarmAudience(alarm: AlarmRecord): List<UUID> = when (alarm.scope) {
    AlarmScope.PERSONAL -> listOfNotNull(alarm.ownerUserId)
    AlarmScope.GROUP -> activeMembers(alarm.groupId!!).map { it.userId }
}

fun apiError(status: HttpStatusCode, code: String): Nothing = throw ApiException(status, code)
