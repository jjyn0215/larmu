package app.larmu.server.service

import app.larmu.server.db.Bindings
import app.larmu.server.db.Devices
import app.larmu.server.db.Memberships
import app.larmu.server.db.Participations
import app.larmu.server.db.instant
import app.larmu.server.db.jdbc
import app.larmu.server.db.longOrNull
import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.server.db.uuid
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.protocol.AlarmDeviceStatusDto
import app.larmu.shared.protocol.ApplyState
import app.larmu.shared.protocol.BindingDto
import app.larmu.shared.protocol.Platform
import kotlinx.datetime.Instant
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.inList
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll
import java.util.UUID

private class LatestDefinitionEvent(val eventId: UUID, val revision: Long)
private class Evidence(val status: String, val at: Instant?)
private class SessionAck(val sessionEpoch: Long, val status: String, val revision: Long, val appliedRevision: Long?, val at: Instant)

private fun Transaction.uuidArray(ids: Collection<UUID>): java.sql.Array = jdbc().createArrayOf("uuid", ids.toTypedArray())

/**
 * G1 evidence: a definition ACK or apply report of [deviceId]'s current session [sessionEpoch] (device_alarm_acks, V3). A newer
 * session replaces older rows; within a session the highest event revision decides the status and the highest applied
 * revision is kept. Independent of the 30-day sync log.
 */
fun Transaction.recordAlarmAck(deviceId: UUID, sessionEpoch: Long, alarmId: UUID, status: String, revision: Long, appliedRevision: Long?, now: Instant) {
    sqlUpdate(
        """INSERT INTO device_alarm_acks(device_id, alarm_id, session_epoch, status, revision, applied_revision, at) VALUES (?, ?, ?, ?, ?, ?, ?)
           ON CONFLICT (device_id, alarm_id) DO UPDATE SET
               status = CASE WHEN device_alarm_acks.session_epoch < EXCLUDED.session_epoch OR EXCLUDED.revision >= device_alarm_acks.revision
                             THEN EXCLUDED.status ELSE device_alarm_acks.status END,
               revision = CASE WHEN device_alarm_acks.session_epoch < EXCLUDED.session_epoch THEN EXCLUDED.revision
                               ELSE GREATEST(device_alarm_acks.revision, EXCLUDED.revision) END,
               applied_revision = CASE WHEN device_alarm_acks.session_epoch < EXCLUDED.session_epoch THEN EXCLUDED.applied_revision
                                       ELSE GREATEST(device_alarm_acks.applied_revision, EXCLUDED.applied_revision) END,
               session_epoch = EXCLUDED.session_epoch,
               at = EXCLUDED.at
           WHERE device_alarm_acks.session_epoch <= EXCLUDED.session_epoch""",
        deviceId, alarmId, sessionEpoch, status, revision, appliedRevision, now,
    )
}

/**
 * G1: apply state of each alarm definition on each of the user's alarm-capable devices (design/final 기기 적용 상태), from the
 * server's own records of the device's **current session** only (devices.session_epoch): a re-login or logout makes earlier
 * evidence meaningless, and nothing is inferred from a successful push (PRD 7.3). Current revision = C:
 *
 * - OFF: receiving off, binding off, or not participating.
 * - APPLIED: the session ACKed APPLIED (or reported, AckBatch.alarms) revision ≥ C.
 * - FAILED: the session ACKed FAILED/UNSUPPORTED for C, or C's push to this session died.
 * - SENT: the session ACKed RECEIVED/STALE for C, or C's push to this session was handed to FCM.
 * - PENDING: C's push to this session is queued.
 * - UNKNOWN: none of these — the device made the change itself and has not ACKed, has no push address, logged in after the
 *   change and has not reported, or C's event is older than the retained log.
 */
fun Transaction.applyStates(userId: UUID, alarms: List<AlarmRecord>, devices: List<ResultRow>): Map<Pair<UUID, UUID>, AlarmDeviceStatusDto> {
    if (alarms.isEmpty() || devices.isEmpty()) return emptyMap()
    val alarmIds = alarms.map { it.id }
    val deviceIds = devices.map { it[Devices.id] }
    val acks = sqlQuery(
        "SELECT device_id, alarm_id, session_epoch, status, revision, applied_revision, at FROM device_alarm_acks WHERE device_id = ANY(?) AND alarm_id = ANY(?)",
        uuidArray(deviceIds), uuidArray(alarmIds),
    ) { (it.uuid("device_id")!! to it.uuid("alarm_id")!!) to
        SessionAck(it.getLong("session_epoch"), it.getString("status"), it.getLong("revision"), it.longOrNull("applied_revision"), it.instant("at")!!) }.toMap()
    val latest = sqlQuery(
        """SELECT DISTINCT ON (aggregate_id) aggregate_id, event_id, aggregate_revision FROM sync_events
           WHERE user_id = ? AND type IN ('ALARM_UPSERT', 'ALARM_DELETE') AND aggregate_id = ANY(?)
           ORDER BY aggregate_id, event_seq DESC""",
        userId, uuidArray(alarmIds),
    ) { it.uuid("aggregate_id")!! to LatestDefinitionEvent(it.uuid("event_id")!!, it.getLong("aggregate_revision")) }.toMap()
    val events = latest.values.map { it.eventId }
    val deliveries = if (events.isEmpty()) emptyMap() else sqlQuery(
        "SELECT event_id, device_id, session_epoch, status, COALESCE(sent_at, created_at) AS at FROM delivery_outbox WHERE event_id = ANY(?) AND device_id = ANY(?)",
        uuidArray(events), uuidArray(deviceIds),
    ) { Triple(it.uuid("event_id")!!, it.uuid("device_id")!!, it.getLong("session_epoch")) to Evidence(it.getString("status"), it.instant("at")) }.toMap()
    val bindings = Bindings.selectAll().where { (Bindings.deviceId inList deviceIds) and (Bindings.alarmId inList alarmIds) }
        .associate { (it[Bindings.deviceId] to it[Bindings.alarmId]) to BindingDto(it[Bindings.deviceId].toString(), it[Bindings.alarmId].toString(), it[Bindings.enabled], it[Bindings.revision]) }
    val epochs = Memberships.selectAll().where { (Memberships.userId eq userId) and Memberships.removedAt.isNull() }
        .associate { it[Memberships.groupId] to it[Memberships.membershipEpoch] }
    val parts = Participations.selectAll().where { (Participations.userId eq userId) and (Participations.alarmId inList alarmIds) }
        .associate { it[Participations.alarmId] to it.toParticipation() }

    fun participating(a: AlarmRecord): Boolean = when (a.scope) {
        AlarmScope.PERSONAL -> a.ownerUserId == userId
        AlarmScope.GROUP -> parts[a.id]?.let { it.optedIn && it.membershipEpoch == epochs[a.groupId] } == true
    }

    val out = HashMap<Pair<UUID, UUID>, AlarmDeviceStatusDto>()
    for (device in devices) {
        val deviceId = device[Devices.id]
        val session = device[Devices.sessionEpoch]
        for (alarm in alarms) {
            val binding = bindings[deviceId to alarm.id]
            val ack = acks[deviceId to alarm.id]?.takeIf { it.sessionEpoch == session }
            val current = alarm.revision
            val (state, at) = when {
                !device[Devices.alarmEnabled] || binding?.enabled == false || !participating(alarm) -> ApplyState.OFF to null
                ack?.appliedRevision != null && ack.appliedRevision >= current -> ApplyState.APPLIED to ack.at
                ack != null && ack.revision == current && ack.status in setOf("FAILED", "UNSUPPORTED") -> ApplyState.FAILED to ack.at
                ack != null && ack.revision == current -> ApplyState.SENT to ack.at
                else -> {
                    val event = latest[alarm.id]?.takeIf { it.revision == current }
                    when (val delivery = event?.let { deliveries[Triple(it.eventId, deviceId, session)] }) {
                        null -> ApplyState.UNKNOWN to null
                        else -> when (delivery.status) {
                            "dead" -> ApplyState.FAILED
                            "sent" -> ApplyState.SENT
                            else -> ApplyState.PENDING
                        } to delivery.at
                    }
                }
            }
            out[deviceId to alarm.id] = AlarmDeviceStatusDto(
                deviceId = deviceId.toString(), platform = Platform.valueOf(device[Devices.platform]), alarmEnabled = device[Devices.alarmEnabled],
                binding = binding, applyState = state, appliedRevision = ack?.appliedRevision, updatedAt = at, lastSeenAt = device[Devices.lastSeenAt],
            )
        }
    }
    return out
}

/** Live devices that can hold alarms (every platform except the browser). */
fun Transaction.alarmCapableDevices(app: App, userId: UUID): List<ResultRow> =
    liveDevices(app, userId).filter { it[Devices.platform] != Platform.WEB.name }.sortedWith(compareBy({ it[Devices.createdAt] }, { it[Devices.id].toString() }))
