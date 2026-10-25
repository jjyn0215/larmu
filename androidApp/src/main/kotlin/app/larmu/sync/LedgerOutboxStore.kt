package app.larmu.sync

import app.larmu.client.OutboxEntry
import app.larmu.client.OutboxStore
import app.larmu.shared.protocol.DeviceDto
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.SharingDto
import app.larmu.storage.LocalLedger
import app.larmu.storage.OutboxRouting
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

    override fun completeConsentRevoke(entry: OutboxEntry, answer: ParticipationDto) {
        ledger.completeConsentRevoke(ns, entry.id, answer.toDomain())
    }

    override fun completeReceiveOff(entry: OutboxEntry, answer: DeviceDto) = ledger.completeReceiveOff(ns, entry.id, answer.alarmEnabled)

    override fun completeShareOff(entry: OutboxEntry, answer: SharingDto) = ledger.completeShareOff(ns, entry.id, answer.shareResponse, answer.shareRevision)

    override fun fail(entry: OutboxEntry, status: Int?, error: String, nextAttemptAt: Instant): Boolean = ledger.fail(entry.id, status, error, nextAttemptAt)

    override fun expediteRevocations(now: Instant) {
        ledger.expediteRevocations(ns, now)
    }

    override fun drop(entry: OutboxEntry, reason: String) {
        ledger.drop(entry.id, reason)
    }
}
