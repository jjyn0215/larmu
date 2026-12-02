package app.larmu.sync

import app.larmu.client.OutboxEntry
import app.larmu.client.OutboxStore
import app.larmu.shared.domain.DraftPolicy
import app.larmu.shared.protocol.AlarmDto
import app.larmu.shared.protocol.AlarmWrite
import app.larmu.shared.protocol.ApiError
import app.larmu.shared.protocol.DeviceDto
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.SharingDto
import app.larmu.storage.LocalLedger
import app.larmu.storage.OutboxRouting
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant

/**
 * The local ledger of one signed-in namespace [ns], the account [ownerUserId], as the P9 outbox sender sees it
 * (`app.larmu.client.OutboxSender`, which sends these rows only with that account's session).
 * Revocation answers end their row inside the ledger (`completeConsentRevoke`/`completeReceiveOff`/`completeShareOff`, M4 착수
 * 조건 3); every failure goes to [LocalLedger.fail] with its status, where the shared rule decides (`OutboxRouting.ends` =
 * `ApiStatus.endsRow`). An ordinary row only ends on its 2xx; its body (e.g. the ActionResponse state) is reconciled by the sync
 * loop, not here.
 */
class LedgerOutboxStore(private val ledger: LocalLedger, private val ns: String, override val ownerUserId: String) : OutboxStore {
    override fun due(now: Instant, limit: Int): List<OutboxEntry> = ledger.due(ns, now, limit.toLong()).map {
        OutboxEntry(it.id, it.idempotency_key, it.kind, it.aggregate_id, it.payload, it.attempt, OutboxRouting.isRevocation(it.kind))
    }

    override fun complete(entry: OutboxEntry, answer: String) = ledger.complete(entry.id)

    /** A leave's answer (v9), read and checked by the sender: the participation after it, taken with the row's end. */
    override fun completeOptOut(entry: OutboxEntry, answer: ParticipationDto) = ledger.completeOptOut(ns, entry.id, answer.toDomain())

    /**
     * I3-5: an account alarm write's answer, read here: a 2xx's alarm (or participation, or binding) confirms it — only when it
     * is about this write's alarm and this account, and the row is still the request it answers (its key); a 409
     * REVISION_CONFLICT or a terminal refusal settles it with the 409's latest and current revision
     * ([LocalLedger.refuseAlarmWrite]). False for an answer that cannot be read.
     */
    override fun answerAlarmWrite(entry: OutboxEntry, status: Int, body: String): Boolean {
        val read = ProtocolJson.tolerant
        val write = runCatching { read.decodeFromString(AlarmWrite.serializer(), entry.payload) }.getOrNull() ?: return false
        if (status in 200..299) return when (write.op) {
            AlarmWrite.Op.PARTICIPATION -> runCatching { read.decodeFromString(ParticipationDto.serializer(), body) }.getOrNull()
                ?.takeIf { it.alarmId == write.alarmId && it.userId == ownerUserId }?.let { ledger.completeParticipationWrite(ns, entry.id, it.toDomain(), entry.idempotencyKey) } ?: false
            AlarmWrite.Op.BINDING -> runCatching { read.decodeFromString(app.larmu.shared.protocol.BindingDto.serializer(), body) }.getOrNull()
                ?.takeIf { it.alarmId == write.alarmId && it.deviceId == write.deviceId }?.let { ledger.completeBindingWrite(ns, entry.id, it.revision, Clock.System.now(), entry.idempotencyKey) } ?: false
            else -> runCatching { read.decodeFromString(AlarmDto.serializer(), body) }.getOrNull()
                ?.takeIf { write.op == AlarmWrite.Op.CREATE || it.definition.alarmId == write.alarmId }?.let { ledger.completeAlarmWrite(ns, entry.id, it.definition.toDomain(), Clock.System.now(), entry.idempotencyKey) } ?: false
        }
        val error = runCatching { read.decodeFromString(ApiError.serializer(), body) }.getOrNull()
        val latest = error?.latestAlarm?.definition?.takeIf { it.alarmId == write.alarmId }?.toDomain()
        val participation = error?.participation?.takeIf { it.alarmId == write.alarmId && it.userId == ownerUserId }?.toDomain()
        return ledger.refuseAlarmWrite(ns, entry.id, DraftPolicy.outcome(status, error?.code), latest, participation, Clock.System.now(),
            currentRevision = error?.currentRevision, sentKey = entry.idempotencyKey, status = status, userId = ownerUserId)
    }

    override fun completeConsentRevoke(entry: OutboxEntry, answer: ParticipationDto) {
        ledger.completeConsentRevoke(ns, entry.id, answer.toDomain())
    }

    override fun completeReceiveOff(entry: OutboxEntry, answer: DeviceDto) = ledger.completeReceiveOff(ns, entry.id, answer.alarmEnabled)

    override fun completeShareOff(entry: OutboxEntry, answer: SharingDto) = ledger.completeShareOff(ns, entry.id, answer.shareResponse, answer.shareRevision)

    override fun fail(entry: OutboxEntry, status: Int?, error: String, nextAttemptAt: Instant): Boolean = ledger.fail(entry.id, status, error, nextAttemptAt, entry.idempotencyKey)

    override fun expediteRevocations(now: Instant) {
        ledger.expediteRevocations(ns, now)
    }

    override fun drop(entry: OutboxEntry, reason: String) {
        ledger.drop(entry.id, reason)
    }
}
