package app.larmu.core.data.sync

import app.larmu.core.data.account.AccountRepository
import app.larmu.core.data.net.AckBatchDto
import app.larmu.core.data.net.AckRequestDto
import app.larmu.core.data.net.ApiJson
import app.larmu.core.data.net.ApiResult
import app.larmu.core.data.net.SyncPageDto
import app.larmu.core.data.net.apiCall
import app.larmu.core.logic.protocol.AckReason
import app.larmu.core.logic.protocol.AckStatus
import app.larmu.core.logic.protocol.Decoded
import app.larmu.core.logic.protocol.Envelope
import app.larmu.core.logic.protocol.MessageType
import app.larmu.core.logic.protocol.Receiver
import app.larmu.core.logic.protocol.ReceiverContext
import app.larmu.core.logic.protocol.Wire
import app.larmu.core.logic.sync.EpochMatch
import app.larmu.core.logic.sync.Epochs
import java.time.Clock
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** How a sync run ended. */
sealed interface SyncResult {
    /**
     * Read up to the server's last event: [snapshots] taken, [events] read, ACKs [acked] taken by the server and [acksLeft]
     * still pending (a send failed: they go with the next run).
     */
    data class Done(val snapshots: Int, val events: Int, val acked: Int, val acksLeft: Int) : SyncResult

    /** No session (or no server in this build): nothing asked. */
    data object NotSignedIn : SyncResult

    /** Stopped with what the ledger had taken so far: the server's answer, or [CODE_*][AccountSync] for one of the run's own. */
    data class Failed(val failure: ApiResult.Failure) : SyncResult
}

/**
 * Reads the account's state into the [AccountLedger] (R3-2, PRD 6.4, ADR 0044), one run at a time:
 *
 * - Without a cursor a snapshot comes first, replacing the ledger whole and giving the cursor to read on from.
 * - Then `GET /sync` pages from the cursor. Each event is read by core:logic's codec and checked by its [Receiver] (schema,
 *   channel, target, session and membership epochs, expiry) against this session and the ledger's groups; one that passes is
 *   applied, every one with an event ID gets its ACK. A page's events, ACKs and next cursor are one transaction.
 * - A snapshot is taken again — the cursor dropped first, so a run that stops still starts there — on 410 FULL_SYNC_REQUIRED,
 *   on a SYNC_FETCH_HINT, and on a group message for a membership the ledger does not know yet (a group joined, or a newer
 *   epoch: the snapshot has the group). At most [MAX_SNAPSHOTS] in a run.
 * - The pending ACKs go after every page (`POST /sync/acks`, at most [ACK_BATCH] each) and are removed once the server took
 *   them. A failed send keeps them for the next run and the run reads on without sending more: an ACK only reports.
 *
 * Every call goes through [AccountRepository.authorized] (401: renewal or the end of the session). [errors] and [strict] are
 * the contract tests' (ADR 0043): error bodies, and each event's envelope and body, read strictly — an event this app does not
 * model whole ends the run ([CODE_UNREADABLE_EVENT]) instead of being refused.
 */
class AccountSync(
    private val accounts: AccountRepository,
    private val ledger: AccountLedger,
    private val clock: Clock,
    private val errors: Json = ApiJson.app,
    private val strict: Boolean = false,
    private val pageLimit: Int? = null,
) {
    private val running = Mutex()

    suspend fun sync(): SyncResult = running.withLock { run() }

    private suspend fun run(): SyncResult {
        val api = accounts.api ?: return SyncResult.NotSignedIn
        val session = accounts.session.value ?: return SyncResult.NotSignedIn
        val key = LedgerKey(session.userId, session.deviceId)
        var cursor = ledger.open(key)
        var snapshots = 0
        var events = 0
        var acked = 0
        var acking = true
        suspend fun acks() {
            if (!acking) return
            val taken = sendAcks()
            if (taken == null) acking = false else acked += taken
        }
        while (true) {
            if (cursor == null) {
                if (snapshots >= MAX_SNAPSHOTS) return fail(CODE_SNAPSHOT_LIMIT)
                val snapshot = when (val r = accounts.authorized { b -> apiCall(errors) { api.snapshot(b) } }) {
                    is ApiResult.Failure -> return SyncResult.Failed(r)
                    is ApiResult.Ok -> r.value
                }
                if (LedgerKey(snapshot.profile.userId, snapshot.device.deviceId) != key) return fail(CODE_SESSION_CHANGED)
                if (!ledger.replace(key, snapshot)) return fail(CODE_SESSION_CHANGED)
                snapshots++
                cursor = snapshot.cursor
                acks()
            }
            val from: Long = cursor
            val page = when (val r = accounts.authorized { b -> apiCall(errors) { api.syncPage(b, from.toString(), pageLimit) } }) {
                is ApiResult.Failure -> {
                    if (r.status == 410 && r.code == FULL_SYNC_REQUIRED) {
                        if (!ledger.dropCursor(key)) return fail(CODE_SESSION_CHANGED)
                        cursor = null
                        continue
                    }
                    return SyncResult.Failed(r)
                }
                is ApiResult.Ok -> r.value
            }
            val now = accounts.session.value ?: return SyncResult.NotSignedIn
            if (LedgerKey(now.userId, now.deviceId) != key) return fail(CODE_SESSION_CHANGED)
            val ctx = ReceiverContext(now.userId, now.deviceId, now.epoch.toLong(), ledger.membershipEpochs())
            val read = read(page, ctx, from) ?: return fail(CODE_UNREADABLE_EVENT)
            events += read.items.size
            val next = if (read.snapshot) null else page.nextCursor
            if (!ledger.take(key, read.items, next, clock.instant())) return fail(CODE_SESSION_CHANGED)
            acks()
            cursor = next
            if (next == null) continue
            if (!page.hasMore) break
            if (next <= from) return fail(CODE_CURSOR_STUCK)
        }
        return SyncResult.Done(snapshots, events, acked, ledger.pendingAcks(ACK_BATCH).size)
    }

    private class Read(val items: List<PageItem>, val snapshot: Boolean)

    /**
     * A page's events as the ledger takes them, up to the first that asks for a snapshot (a group membership not known yet:
     * left for the snapshot, not acknowledged; a hint: acknowledged). Null in [strict] mode when an event does not read whole.
     */
    private fun read(page: SyncPageDto, ctx: ReceiverContext, from: Long): Read? {
        val items = mutableListOf<PageItem>()
        for (element in page.events) {
            if (strict && !readsWhole(element)) return null
            val decoded = Wire.decode(element)
            val envelope = (decoded as? Decoded.Ok)?.envelope
            when (val d = Receiver.receive(decoded, ctx, clock.instant())) {
                is Decoded.Rejected -> {
                    if (d.reason == AckReason.MEMBERSHIP_EPOCH && envelope != null && unknownMembership(envelope, ctx)) {
                        return Read(items, snapshot = true)
                    }
                    d.eventId?.let { items += PageItem.Ack(it, d.status, d.reason, envelope?.eventSeq ?: from) }
                }
                is Decoded.Ok -> {
                    items += PageItem.Apply(d.envelope, d.body)
                    if (d.envelope.type == MessageType.SYNC_FETCH_HINT) return Read(items, snapshot = true)
                }
            }
        }
        return Read(items, snapshot = false)
    }

    /** A group message for a membership newer than the ledger's (or a group it does not have): the snapshot has it. */
    private fun unknownMembership(envelope: Envelope, ctx: ReceiverContext): Boolean {
        val group = envelope.groupId ?: return false
        val known = ctx.membershipEpochs[group] ?: return envelope.membershipEpoch != null
        return Epochs.compare(known, envelope.membershipEpoch) == EpochMatch.AHEAD
    }

    /** The contract tests' reading: the envelope and its body with nothing this app does not model. */
    private fun readsWhole(element: JsonElement): Boolean = try {
        val envelope = ApiJson.strict.decodeFromJsonElement(Envelope.serializer(), element)
        Wire.decodeBody(envelope, strict = true)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: RuntimeException) {
        false
    }

    /**
     * Sends the pending ACKs; the number the server took, or null when a send failed (kept for the next run). A batch the
     * server refuses for good (a 4xx but 401, 408, 429) is dropped: sending it again would only be refused again.
     */
    private suspend fun sendAcks(): Int? {
        val api = accounts.api ?: return null
        var taken = 0
        while (true) {
            val batch = ledger.pendingAcks(ACK_BATCH)
            if (batch.isEmpty()) return taken
            val body = AckBatchDto(batch.map { AckRequestDto(it.eventId, AckStatus.valueOf(it.status), it.appliedRevision, it.reason) })
            when (val r = accounts.authorized { b -> apiCall(errors) { api.acks(b, body) } }) {
                is ApiResult.Ok -> taken += r.value.acks
                is ApiResult.Failure -> if (r.transient || r.status == 401 || r.status == 408) return null
            }
            ledger.dropAcks(batch.map { it.eventId })
        }
    }

    private fun fail(code: String) = SyncResult.Failed(ApiResult.Failure(null, code))

    companion object {
        const val FULL_SYNC_REQUIRED = "FULL_SYNC_REQUIRED"

        /** Snapshots in one run: the first, then one for each reason to start over; past it the run stops (cursor dropped). */
        const val MAX_SNAPSHOTS = 3

        /** The server's limit of a list in `POST /sync/acks` (400 BATCH_TOO_LARGE above). */
        const val ACK_BATCH = 100

        const val CODE_SNAPSHOT_LIMIT = "SYNC_SNAPSHOT_LIMIT"
        const val CODE_SESSION_CHANGED = "SYNC_SESSION_CHANGED"
        const val CODE_UNREADABLE_EVENT = "SYNC_UNREADABLE_EVENT"
        const val CODE_CURSOR_STUCK = "SYNC_CURSOR_STUCK"
    }
}
