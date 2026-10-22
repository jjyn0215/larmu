package app.larmu.server.service

import app.larmu.server.db.Bindings
import app.larmu.server.db.Devices
import app.larmu.server.db.Memberships
import app.larmu.server.db.Participations
import app.larmu.server.db.instant
import app.larmu.server.db.jdbc
import app.larmu.server.db.sqlQuery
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

private fun Transaction.uuidArray(ids: Collection<UUID>): java.sql.Array = jdbc().createArrayOf("uuid", ids.toTypedArray())

/**
 * G1: apply state of each alarm definition on each of the user's alarm-capable devices (design/final 기기 적용 상태), from the
 * server's own records only — the user's latest ALARM_UPSERT/ALARM_DELETE event per alarm, that event's delivery row and ACK
 * per device, and the highest revision any APPLIED ACK reported. A successful push is never an applied claim (PRD 7.3).
 *
 * Order of judgement: receiving off, binding off or not participating → OFF; an APPLIED ACK at or above the current
 * revision → APPLIED; otherwise the latest event of the current revision: FAILED/UNSUPPORTED ACK or dead delivery → FAILED,
 * any other ACK or a sent delivery → SENT, a queued delivery → PENDING, nothing for this device (the device that made the
 * change, no push address, or registered later and got it from its login snapshot) → UNKNOWN; no event of the current
 * revision in the retained log → UNKNOWN.
 */
fun Transaction.applyStates(userId: UUID, alarms: List<AlarmRecord>, devices: List<ResultRow>): Map<Pair<UUID, UUID>, AlarmDeviceStatusDto> {
    if (alarms.isEmpty() || devices.isEmpty()) return emptyMap()
    val alarmIds = alarms.map { it.id }
    val deviceIds = devices.map { it[Devices.id] }
    val latest = sqlQuery(
        """SELECT DISTINCT ON (aggregate_id) aggregate_id, event_id, aggregate_revision FROM sync_events
           WHERE user_id = ? AND type IN ('ALARM_UPSERT', 'ALARM_DELETE') AND aggregate_id = ANY(?)
           ORDER BY aggregate_id, event_seq DESC""",
        userId, uuidArray(alarmIds),
    ) { it.uuid("aggregate_id")!! to LatestDefinitionEvent(it.uuid("event_id")!!, it.getLong("aggregate_revision")) }.toMap()
    val applied = sqlQuery(
        """SELECT a.device_id, e.aggregate_id, max(COALESCE(a.applied_revision, e.aggregate_revision)) AS revision, max(a.received_at) AS at
           FROM delivery_acks a JOIN sync_events e ON e.event_id = a.event_id
           WHERE e.user_id = ? AND e.type IN ('ALARM_UPSERT', 'ALARM_DELETE') AND e.aggregate_id = ANY(?) AND a.device_id = ANY(?) AND a.status = 'APPLIED'
           GROUP BY a.device_id, e.aggregate_id""",
        userId, uuidArray(alarmIds), uuidArray(deviceIds),
    ) { (it.uuid("device_id")!! to it.uuid("aggregate_id")!!) to (it.getLong("revision") to it.instant("at")) }.toMap()
    val events = latest.values.map { it.eventId }
    val acks = if (events.isEmpty()) emptyMap() else sqlQuery(
        "SELECT event_id, device_id, status, received_at FROM delivery_acks WHERE event_id = ANY(?) AND device_id = ANY(?)",
        uuidArray(events), uuidArray(deviceIds),
    ) { (it.uuid("event_id")!! to it.uuid("device_id")!!) to Evidence(it.getString("status"), it.instant("received_at")) }.toMap()
    val deliveries = if (events.isEmpty()) emptyMap() else sqlQuery(
        "SELECT event_id, device_id, status, COALESCE(sent_at, created_at) AS at FROM delivery_outbox WHERE event_id = ANY(?) AND device_id = ANY(?)",
        uuidArray(events), uuidArray(deviceIds),
    ) { (it.uuid("event_id")!! to it.uuid("device_id")!!) to Evidence(it.getString("status"), it.instant("at")) }.toMap()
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
        for (alarm in alarms) {
            val binding = bindings[deviceId to alarm.id]
            val appliedRevision = applied[deviceId to alarm.id]
            val (state, at) = when {
                !device[Devices.alarmEnabled] || binding?.enabled == false || !participating(alarm) -> ApplyState.OFF to null
                appliedRevision != null && appliedRevision.first >= alarm.revision -> ApplyState.APPLIED to appliedRevision.second
                else -> {
                    val event = latest[alarm.id]?.takeIf { it.revision == alarm.revision }
                    val ack = event?.let { acks[it.eventId to deviceId] }
                    val delivery = event?.let { deliveries[it.eventId to deviceId] }
                    when {
                        event == null -> ApplyState.UNKNOWN to null
                        ack != null && ack.status in setOf("FAILED", "UNSUPPORTED") -> ApplyState.FAILED to ack.at
                        ack != null -> ApplyState.SENT to ack.at
                        delivery?.status == "dead" -> ApplyState.FAILED to delivery.at
                        delivery?.status == "sent" -> ApplyState.SENT to delivery.at
                        delivery != null -> ApplyState.PENDING to delivery.at
                        else -> ApplyState.UNKNOWN to null
                    }
                }
            }
            out[deviceId to alarm.id] = AlarmDeviceStatusDto(
                deviceId = deviceId.toString(), platform = Platform.valueOf(device[Devices.platform]), alarmEnabled = device[Devices.alarmEnabled],
                binding = binding, applyState = state, appliedRevision = appliedRevision?.first, updatedAt = at, lastSeenAt = device[Devices.lastSeenAt],
            )
        }
    }
    return out
}

/** Live devices that can hold alarms (every platform except the browser). */
fun Transaction.alarmCapableDevices(app: App, userId: UUID): List<ResultRow> =
    liveDevices(app, userId).filter { it[Devices.platform] != Platform.WEB.name }.sortedWith(compareBy({ it[Devices.createdAt] }, { it[Devices.id].toString() }))
