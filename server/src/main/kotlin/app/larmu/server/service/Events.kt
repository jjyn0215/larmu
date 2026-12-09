package app.larmu.server.service

import app.larmu.server.db.Devices
import app.larmu.server.db.Effects
import app.larmu.server.db.MemberStates
import app.larmu.server.db.Occurrences
import app.larmu.server.db.Outbox
import app.larmu.server.db.SyncEvents
import app.larmu.server.db.sqlQuery
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.MemberActionGate
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.domain.RingingContract
import app.larmu.shared.protocol.AlarmDelete
import app.larmu.shared.protocol.AlarmUpsert
import app.larmu.shared.protocol.Channel
import app.larmu.shared.protocol.EffectDto
import app.larmu.shared.protocol.EffectSource
import app.larmu.shared.protocol.Envelope
import app.larmu.shared.protocol.MessagePayload
import app.larmu.shared.protocol.MessageType
import app.larmu.shared.protocol.OwnStateDto
import app.larmu.shared.protocol.ParticipationChanged
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.Priority
import app.larmu.shared.protocol.ProtocolCodec
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.SessionRevoked
import app.larmu.shared.protocol.SyncFetchHint
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.datetime.Instant
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.greater
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll

/** Which of the recipient's devices get an FCM row (SSE/REST always see the durable log). */
enum class PushRoute {
    NONE,
    /** Every alarm-enabled Android device with a token. */
    ALARM_DEVICES,
    /** Only devices with a fresh RINGING report for [EventSpec.occurrenceId] (current-ringing control, HIGH). */
    RINGING_ONLY,
    /** Alarm devices without a fresh RINGING report (state recovery, NORMAL). */
    NOT_RINGING,
    /** Only [EventSpec.onlyDevice] (device-scoped state such as an alarm binding, review M-4). */
    ONLY_DEVICE,
}

/** A recipient-specific event. The payload is already the recipient's own projection (PRD 6.4 수신자 본인 payload). */
class EventSpec(
    val type: MessageType,
    val aggregateId: UUID,
    val aggregateRevision: Long,
    val payload: MessagePayload,
    val groupId: UUID? = null,
    val membershipEpoch: Long? = null,
    val closesMembership: Boolean = false,
    val occurrenceId: UUID? = null,
    val effectId: UUID? = null,
    val originActionId: UUID? = null,
    val source: EffectSource? = null,
    val targetConsentEpoch: Long? = null,
    val effectiveAt: Instant? = null,
    val expiresAt: Instant? = null,
    val push: PushRoute = PushRoute.ALARM_DEVICES,
    /** The device that caused the change already has the result synchronously. */
    val excludeDevice: UUID? = null,
    val onlyDevice: UUID? = null,
)

/**
 * Appends to [userId]'s durable log (per-user eventSeq serialized by the users row lock) and enqueues FCM rows in the
 * same transaction, so the NOTIFY triggers fire only at commit (PRD 6.2 outbox INSERT+NOTIFY 같은 transaction).
 */
fun Transaction.emit(app: App, userId: UUID, spec: EventSpec): Long? {
    val now = app.clock.now()
    val seq = sqlQuery("UPDATE users SET event_seq = event_seq + 1 WHERE id = ? AND deletion_status = 'ACTIVE' RETURNING event_seq", userId) { it.getLong(1) }
        .singleOrNull() ?: return null
    val eventId = UUID.randomUUID()
    SyncEvents.insert {
        it[SyncEvents.userId] = userId; it[eventSeq] = seq; it[SyncEvents.eventId] = eventId
        it[type] = spec.type.name; it[channel] = spec.type.channel.name
        it[aggregateId] = spec.aggregateId; it[aggregateRevision] = spec.aggregateRevision
        it[groupId] = spec.groupId; it[membershipEpoch] = spec.membershipEpoch; it[closesMembership] = spec.closesMembership
        it[occurrenceId] = spec.occurrenceId; it[effectId] = spec.effectId; it[originActionId] = spec.originActionId
        it[effectSource] = spec.source?.name; it[targetConsentEpoch] = spec.targetConsentEpoch
        it[issuedAt] = now; it[effectiveAt] = spec.effectiveAt; it[expiresAt] = spec.expiresAt
        it[payload] = ProtocolCodec.encodePayload(spec.payload); it[createdAt] = now
    }
    if (spec.push == PushRoute.NONE) return seq
    val devices = sqlQuery(
        """SELECT d.id, d.session_epoch,
                  EXISTS (SELECT 1 FROM device_executions e WHERE e.device_id = d.id AND e.occurrence_id = ?
                          AND e.status = 'RINGING' AND e.reported_at >= ?) AS ringing
           FROM devices d
           WHERE d.user_id = ? AND d.platform = 'ANDROID' AND d.alarm_enabled AND d.revoked_at IS NULL
             AND d.push_token_hash IS NOT NULL AND d.session_epoch > 0""",
        spec.occurrenceId, now - MemberActionGate.RINGING_EVIDENCE_MAX_AGE, userId,
    ) { Triple(it.getObject("id", UUID::class.java), it.getLong("session_epoch"), it.getBoolean("ringing")) }
    for ((deviceId, epoch, ringing) in devices) {
        if (deviceId == spec.excludeDevice) continue
        if (spec.push == PushRoute.RINGING_ONLY && !ringing) continue
        if (spec.push == PushRoute.NOT_RINGING && ringing) continue
        if (spec.push == PushRoute.ONLY_DEVICE && deviceId != spec.onlyDevice) continue
        enqueue(now, eventId, userId, seq, deviceId, epoch, spec, ProtocolCodec.priority(spec.type, ringing))
    }
    return seq
}

/** SESSION_REVOKED to one device, carrying the epoch being revoked so the device accepts it (PRD 6.4 세션). */
fun Transaction.emitSessionRevoked(app: App, userId: UUID, deviceId: UUID, revokedEpoch: Long, reason: String? = null) {
    val now = app.clock.now()
    val spec = EventSpec(MessageType.SESSION_REVOKED, deviceId, revokedEpoch,
        SessionRevoked(revokedEpoch, reason), push = PushRoute.NONE)
    val seq = emit(app, userId, spec) ?: return
    val eventId = SyncEvents.selectAll().where { (SyncEvents.userId eq userId) and (SyncEvents.eventSeq eq seq) }.single()[SyncEvents.eventId]
    val hasToken = Devices.selectAll().where { Devices.id eq deviceId }.singleOrNull()?.get(Devices.pushTokenHash) != null
    if (hasToken) enqueue(now, eventId, userId, seq, deviceId, revokedEpoch, spec, Priority.NORMAL)
}

private fun Transaction.enqueue(now: Instant, eventId: UUID, userId: UUID, seq: Long, deviceId: UUID, epoch: Long, spec: EventSpec,
                                priority: Priority) {
    Outbox.insert {
        it[Outbox.eventId] = eventId; it[Outbox.userId] = userId; it[eventSeq] = seq; it[Outbox.deviceId] = deviceId
        it[effectId] = spec.effectId; it[Outbox.priority] = priority.name; it[sessionEpoch] = epoch
        it[status] = "pending"; it[attempt] = 0; it[nextAttemptAt] = now
        // Control commands live ≤120s; state messages are worth delivering for 24h, after that REST sync recovers (PRD 7.3).
        it[expiresAt] = spec.expiresAt ?: (now + 24.hours)
        it[downgraded] = false; it[createdAt] = now
    }
}

/** One row of the durable log. */
class SyncEventRow(val row: ResultRow) {
    val userId: UUID get() = row[SyncEvents.userId]
    val seq: Long get() = row[SyncEvents.eventSeq]
    val type: MessageType get() = MessageType.valueOf(row[SyncEvents.type])
    val groupId: UUID? get() = row[SyncEvents.groupId]
    val membershipEpoch: Long? get() = row[SyncEvents.membershipEpoch]
    val closesMembership: Boolean get() = row[SyncEvents.closesMembership]
    val effectId: UUID? get() = row[SyncEvents.effectId]
    val expiresAt: Instant? get() = row[SyncEvents.expiresAt]

    /**
     * A binding is device state: each device sees only its own binding inside PARTICIPATION_CHANGED (review M-4); the rest of
     * the recipient's projection is identical for all of the user's devices.
     */
    private fun payloadFor(deviceId: UUID): String {
        val raw = row[SyncEvents.payload]
        if (type != MessageType.PARTICIPATION_CHANGED) return raw
        val change = ProtocolJson.tolerant.decodeFromString(MessagePayload.serializer(), raw) as? ParticipationChanged ?: return raw
        val binding = change.binding ?: return raw
        return if (binding.deviceId == deviceId.toString()) raw else ProtocolCodec.encodePayload(change.copy(binding = null))
    }

    fun envelope(deviceId: UUID, sessionEpoch: Long) = Envelope(
        schemaVersion = ProtocolCodec.SCHEMA_VERSION,
        eventId = row[SyncEvents.eventId].toString(),
        channel = Channel.valueOf(row[SyncEvents.channel]),
        type = type,
        planAlgorithmVersion = OccurrenceId.PLAN_ALGORITHM_VERSION,
        targetUserId = userId.toString(),
        targetDeviceId = deviceId.toString(),
        sessionEpoch = sessionEpoch,
        groupId = groupId?.toString(),
        membershipEpoch = membershipEpoch,
        aggregateId = row[SyncEvents.aggregateId].toString(),
        aggregateRevision = row[SyncEvents.aggregateRevision],
        eventSeq = seq,
        effectId = effectId?.toString(),
        originActionId = row[SyncEvents.originActionId]?.toString(),
        source = row[SyncEvents.effectSource]?.let { EffectSource.valueOf(it) },
        targetConsentEpoch = row[SyncEvents.targetConsentEpoch],
        issuedAt = row[SyncEvents.issuedAt],
        effectiveAt = row[SyncEvents.effectiveAt],
        expiresAt = expiresAt,
        payload = payloadFor(deviceId),
    )
}

/**
 * Current-authorization filter for replaying the log (GET /sync, SSE): events of an earlier membership period are hidden
 * except the closing event of that period; expired or revoked control commands are not replayed (PRD 6.4/7.3).
 */
fun Transaction.deliverable(event: SyncEventRow, now: Instant, memberships: Map<UUID, MembershipRow?>, effectStatus: (UUID) -> String?): Boolean {
    val group = event.groupId
    if (group != null) {
        val m = memberships[group]
        val sameActivePeriod = m != null && m.active && m.epoch == event.membershipEpoch
        if (!sameActivePeriod && !event.closesMembership) return false
    }
    if (event.type.channel == Channel.COMMAND) {
        val expires = event.expiresAt
        if (expires != null && now >= expires) return false
        val effect = event.effectId
        if (effect != null && effectStatus(effect) !in setOf("PENDING", "APPLIED")) return false
    }
    return true
}

// ------------------------------------------------------------------ recipient payloads

fun ResultRow.toEffectDto() = EffectDto(
    effectId = this[Effects.id].toString(), originActionId = this[Effects.originActionId].toString(),
    occurrenceId = this[Effects.occurrenceId].toString(), type = ActionType.valueOf(this[Effects.type]),
    targetConsentEpoch = this[Effects.targetConsentEpoch], expiresAt = this[Effects.expiresAt], snoozeUntil = this[Effects.snoozeUntil],
    snoozeCount = this[Effects.snoozeCount], remoteSnoozeCount = this[Effects.remoteSnoozeCount], ringingCycleId = this[Effects.ringingCycleId],
    actorUserId = this[Effects.visibleActorId]?.toString(),
)

/** Own states of still-open occurrences of [alarmId] (plannedAt within the 60-minute domain window). */
fun Transaction.openOwnStates(alarmId: UUID, userId: UUID, now: Instant): List<OwnStateDto> =
    MemberStates.join(Occurrences, org.jetbrains.exposed.sql.JoinType.INNER, MemberStates.occurrenceId, Occurrences.id).selectAll().where {
        (MemberStates.occurrenceId eq Occurrences.id) and (Occurrences.alarmId eq alarmId) and (MemberStates.userId eq userId) and
            (Occurrences.expiresAt greater now)
    }.map { row ->
        OwnStateDto.from(row[Occurrences.id].toString(), row.toOwnState(loadGate(row[Occurrences.id], userId).remoteSnoozeCount))
    }

/** Effects targeting [userId] that are still valid: not revoked/expired and inside their TTL (PRD 6.4 snapshot). */
fun Transaction.validEffects(alarmId: UUID, userId: UUID, now: Instant): List<EffectDto> =
    Effects.selectAll().where {
        (Effects.alarmId eq alarmId) and (Effects.targetUserId eq userId) and (Effects.status inList listOf("PENDING", "APPLIED")) and
            (Effects.expiresAt greater now)
    }.map { it.toEffectDto() }

fun Transaction.alarmUpsertFor(alarm: AlarmRecord, userId: UUID, now: Instant): AlarmUpsert = AlarmUpsert(
    definition = alarm.definitionDto,
    participation = loadParticipation(alarm.id, userId)?.let { ParticipationDto.from(it) },
    ownStates = openOwnStates(alarm.id, userId, now),
    effects = validEffects(alarm.id, userId, now),
)

/**
 * ALARM_UPSERT (or ALARM_DELETE) to every user who can read the alarm, each with their own projection. [closesMembership]: sent
 * as the last message of the recipient's membership period (a deleted group, PRD rev 13), delivered after that period ended.
 */
fun Transaction.emitAlarmChanged(app: App, alarm: AlarmRecord, recipients: List<UUID> = alarmAudience(alarm), excludeDevice: UUID? = null,
                                 closesMembership: Boolean = false) {
    val now = app.clock.now()
    for (user in recipients) {
        val epoch = alarm.groupId?.let { activeMembership(it, user)?.epoch }
        if (alarm.groupId != null && epoch == null) continue
        val spec = if (alarm.deletedAt != null) EventSpec(
            MessageType.ALARM_DELETE, alarm.id, alarm.revision,
            AlarmDelete(alarm.id.toString(), alarm.revision, alarm.deletedAt!!, alarm.deletedAt!!),
            groupId = alarm.groupId, membershipEpoch = epoch, closesMembership = closesMembership, effectiveAt = alarm.deletedAt,
            excludeDevice = excludeDevice,
        ) else EventSpec(
            MessageType.ALARM_UPSERT, alarm.id, alarm.revision, alarmUpsertFor(alarm, user, now),
            groupId = alarm.groupId, membershipEpoch = epoch, closesMembership = closesMembership, effectiveAt = alarm.current.effectiveAt,
            excludeDevice = excludeDevice,
        )
        emit(app, user, spec)
    }
}

/** The domain occurrence window used for "open" (PRD 3.1 종료 기준). */
val OCCURRENCE_WINDOW = RingingContract.OCCURRENCE_EXPIRY

// ------------------------------------------------------------------ SSE wake-ups

/**
 * Commit-time wake-ups from LISTEN (64 user shards, 64 group shards, 64 user-device hint shards); payloads never carry IDs
 * (PRD 6.2). A shard can be shared by other users/groups, so a hint may be spurious — it only ever asks for a refetch.
 */
class SyncHub {
    private fun shards() = Array(64) { MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST) }
    private val users = shards()
    private val groups = shards()
    private val userHints = shards()
    val connections = AtomicInteger()

    fun userShard(i: Int): SharedFlow<Unit> = users[i and 63]
    fun groupShard(i: Int): SharedFlow<Unit> = groups[i and 63]
    fun userHintShard(i: Int): SharedFlow<Unit> = userHints[i and 63]
    fun wakeUser(i: Int) { users[i and 63].tryEmit(Unit) }
    fun wakeGroup(i: Int) { groups[i and 63].tryEmit(Unit) }
    fun wakeUserHint(i: Int) { userHints[i and 63].tryEmit(Unit) }
    fun wakeAll() { users.forEach { it.tryEmit(Unit) }; groups.forEach { it.tryEmit(Unit) }; userHints.forEach { it.tryEmit(Unit) } }

    companion object {
        fun groupShardOf(groupId: UUID) = groupId.hashCode() and 63
    }
}

/** Non-durable hint that a shared member status of [groupId] changed; only for members who share responses. */
fun Transaction.notifyGroup(groupId: UUID) {
    sqlQuery("SELECT pg_notify('alarm_group', ?)", SyncHub.groupShardOf(groupId).toString()) { }
}

/** Wakes the user's SSE streams (e.g. right after a session revocation) without a durable event (review M-5). */
fun Transaction.notifyUser(userId: UUID) {
    sqlQuery("SELECT pg_notify('alarm_sync', (hashtext(?::text) & 63)::text)", userId.toString()) { }
}

/**
 * G10: the user's device list, receiving flags or apply states changed. Open SSE streams send the non-durable
 * `event: user {"kind":"DEVICES"}` so the devices screens refetch (there is no durable event for these).
 */
fun Transaction.notifyUserDevices(userId: UUID) {
    sqlQuery("SELECT pg_notify('alarm_user', (hashtext(?::text) & 63)::text)", userId.toString()) { }
}

/**
 * A durable SYNC_FETCH_HINT (G4/G10/D1): "re-read [aggregateId] over REST" for [reason]. [cursor] is the user's log position
 * before this event. Group-scoped hints carry the membership epoch, so they follow the usual membership filtering.
 */
fun Transaction.emitFetchHint(app: App, userId: UUID, reason: String, aggregateId: UUID, revision: Long, groupId: UUID? = null,
                              membershipEpoch: Long? = null, push: PushRoute = PushRoute.ALARM_DEVICES, onlyDevice: UUID? = null,
                              excludeDevice: UUID? = null): Long? {
    val cursor = sqlQuery("SELECT event_seq FROM users WHERE id = ?", userId) { it.getLong(1) }.singleOrNull() ?: return null
    return emit(app, userId, EventSpec(MessageType.SYNC_FETCH_HINT, aggregateId, revision, SyncFetchHint(aggregateId.toString(), revision, cursor, reason),
        groupId = groupId, membershipEpoch = membershipEpoch, push = push, onlyDevice = onlyDevice, excludeDevice = excludeDevice))
}
