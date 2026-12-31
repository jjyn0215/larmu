package app.larmu.core.data.sync

import app.larmu.core.data.account.AccountRepository
import app.larmu.core.data.account.Session
import app.larmu.core.data.net.AckBatchDto
import app.larmu.core.data.net.AckRequestDto
import app.larmu.core.data.net.ApiJson
import app.larmu.core.data.net.ApiResult
import app.larmu.core.data.net.LarmuApi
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import retrofit2.Response

/** How a sync run ended. */
sealed interface SyncResult {
    /**
     * Read up to the server's last event: [snapshots] taken, [events] read, ACKs [acked] taken by the server and [acksLeft]
     * still pending (a send failed: they go with the next run). [ignored]: ACKs the server did not take (an event it does not
     * have for this account: removed all the same, as sending one again would only be ignored again).
     */
    data class Done(val snapshots: Int, val events: Int, val acked: Int, val acksLeft: Int, val ignored: Int = 0) : SyncResult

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
 * - After every snapshot and page the alarm core takes what the ledger took for it ([AccountCore], R3-2b, ADR 0045) and runs
 *   a pass with the account's alarms as they are now; the ACKs it held for that go then. One it could not take stays for the
 *   next run's first.
 * - The pending ACKs go after every page (`POST /sync/acks`, at most [ACK_BATCH] each) and are removed once the server took
 *   them. A failed send keeps them for the next run and the run reads on without sending more: an ACK only reports.
 * - Every answer is the session's that asked (the account, this device's row, the session epoch): it is taken only while that
 *   session is still this device's, else dropped and the run ends ([CODE_SESSION_CHANGED]; a renewal meanwhile runs it once
 *   more, [sync]). Events are checked against that session. The ACKs are the ledger's account's: sent only with its session,
 *   and removed only while it is still this device's.
 *
 * Every call goes through [AccountRepository.authorized] (401: renewal or the end of the session). [errors] and [strict] are
 * the contract tests' (ADR 0043): error bodies, and each event's envelope and body, read strictly — an event this app does not
 * model whole ends the run ([CODE_UNREADABLE_EVENT]) instead of being refused.
 */
class AccountSync(
    private val accounts: AccountRepository,
    private val ledger: AccountLedger,
    private val core: AccountCore,
    private val clock: Clock,
    private val errors: Json = ApiJson.app,
    private val strict: Boolean = false,
    private val pageLimit: Int? = null,
) {
    private val running = Mutex()

    /**
     * One sync. A run that dropped an answer ([CODE_SESSION_CHANGED]) while this sign-in's session was renewed — by another
     * call's 401: the run's own renewals never drop its answers, it asks again with the renewed token — runs once more with
     * the renewed session. A new sign-in is the next sync's ([starts]); nothing here starts another sync.
     */
    suspend fun sync(): SyncResult = running.withLock {
        val before = accounts.session.value
        val result = run()
        val after = accounts.session.value
        val renewedMeanwhile = result is SyncResult.Failed && result.failure.code == CODE_SESSION_CHANGED && before != null &&
            after != null && after.generation == before.generation && after.token != before.token
        if (renewedMeanwhile) run() else result
    }

    private suspend fun run(): SyncResult {
        accounts.api ?: return SyncResult.NotSignedIn
        val key = current()?.key ?: return SyncResult.NotSignedIn
        var cursor = ledger.open(key)
        // What an earlier run left the alarm core (it could not take it then) goes first.
        if (ledger.awaitsCore()) core.take(CAUSE)
        var snapshots = 0
        var events = 0
        var acked = 0
        var ignored = 0
        var acking = true
        suspend fun acks() {
            if (!acking) return
            val sent = sendAcks(key)
            if (sent == null) {
                acking = false
            } else {
                acked += sent.taken
                ignored += sent.ignored
            }
        }
        while (true) {
            if (cursor == null) {
                if (snapshots >= MAX_SNAPSHOTS) return fail(CODE_SNAPSHOT_LIMIT)
                val asked = ask(key) { api, b -> api.snapshot(b) }
                val snapshot = when (val r = asked.result) {
                    is ApiResult.Failure -> return SyncResult.Failed(r)
                    is ApiResult.Ok -> r.value
                }
                if (!asked.stillCurrent()) return fail(CODE_SESSION_CHANGED)
                if (LedgerKey(snapshot.profile.userId, snapshot.device.deviceId) != key) return fail(CODE_SESSION_CHANGED)
                if (!ledger.replace(key, snapshot)) return fail(CODE_SESSION_CHANGED)
                snapshots++
                cursor = snapshot.cursor
                core.take(CAUSE)
                acks()
            }
            val from: Long = cursor
            val asked = ask(key) { api, b -> api.syncPage(b, from.toString(), pageLimit) }
            val page = when (val r = asked.result) {
                is ApiResult.Failure -> {
                    if (r.status == 410 && r.code == FULL_SYNC_REQUIRED) {
                        if (!asked.stillCurrent() || !ledger.dropCursor(key)) return fail(CODE_SESSION_CHANGED)
                        cursor = null
                        continue
                    }
                    return SyncResult.Failed(r)
                }
                is ApiResult.Ok -> r.value
            }
            val by = asked.mark?.takeIf { asked.stillCurrent() } ?: return fail(CODE_SESSION_CHANGED)
            val ctx = ReceiverContext(by.userId, by.deviceId, by.epoch, ledger.membershipEpochs())
            val read = read(page, ctx, from) ?: return fail(CODE_UNREADABLE_EVENT)
            events += read.items.size
            val next = if (read.snapshot) null else page.nextCursor
            if (!ledger.take(key, read.items, next, clock.instant())) return fail(CODE_SESSION_CHANGED)
            if (read.items.isNotEmpty()) core.take(CAUSE)
            acks()
            cursor = next
            if (next == null) continue
            if (!page.hasMore) break
            if (next <= from) return fail(CODE_CURSOR_STUCK)
        }
        return SyncResult.Done(snapshots, events, acked, ledger.pendingAcks(key, ACK_BATCH).size, ignored)
    }

    /** The session a request went with: the account, this device's row, the session epoch. */
    private data class Mark(val userId: String, val deviceId: String, val epoch: Long) {
        val key get() = LedgerKey(userId, deviceId)
    }

    private fun markOf(session: Session?) = session?.let { Mark(it.userId, it.deviceId, it.epoch.toLong()) }

    private fun current() = markOf(accounts.session.value)

    /** An answer and the session it is from (null: nothing was asked, [key] had no session). */
    private inner class Asked<T>(val result: ApiResult<T>, val mark: Mark?) {
        /** The session that asked is still this device's: its answer may be taken. */
        fun stillCurrent() = mark != null && current() == mark
    }

    /**
     * [call] through [AccountRepository.authorized], with the session whose token it goes with remembered — after a renewal,
     * the renewed one. Only with a session of [key]: with another account's (or another device row's) nothing is asked.
     */
    private suspend fun <T : Any> ask(key: LedgerKey, call: suspend (api: LarmuApi, bearer: String) -> Response<T>): Asked<T> {
        val api = accounts.api ?: return Asked(ApiResult.Failure(401, AccountRepository.NOT_SIGNED_IN), null)
        var sent: Mark? = null
        val result = accounts.authorized { bearer ->
            sent = markOf(accounts.session.value?.takeIf { LarmuApi.bearer(it.token) == bearer })?.takeIf { it.key == key }
            if (sent == null) ApiResult.Failure(null, CODE_SESSION_CHANGED) else apiCall(errors) { call(api, bearer) }
        }
        return Asked(result, sent)
    }

    private class Read(val items: List<PageItem>, val snapshot: Boolean)

    /**
     * A page's events as the ledger takes them, up to the first that asks for a snapshot (a group membership not known yet:
     * left for the snapshot, not acknowledged; a hint: acknowledged). Null in [strict] mode when any event of the page does not
     * read whole.
     */
    private fun read(page: SyncPageDto, ctx: ReceiverContext, from: Long): Read? {
        // The whole page first: an event after a snapshot's reason is checked too (R3-2a review).
        if (strict && !page.events.all(::readsWhole)) return null
        val items = mutableListOf<PageItem>()
        for (element in page.events) {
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

    private class Sent(val taken: Int, val ignored: Int)

    /**
     * Sends [key]'s pending ACKs; how many the server took and ignored, or null when a send failed (kept for the next run). A
     * batch the server refuses for good (a 4xx but 401, 408, 429) is dropped: sending it again would only be refused again. Only
     * with [key]'s session, and nothing is removed once this device's session is another account's: the ACKs wait for theirs.
     */
    private suspend fun sendAcks(key: LedgerKey): Sent? {
        var taken = 0
        var ignored = 0
        while (true) {
            val batch = ledger.pendingAcks(key, ACK_BATCH)
            if (batch.isEmpty()) return Sent(taken, ignored)
            val body = AckBatchDto(batch.map { AckRequestDto(it.eventId, AckStatus.valueOf(it.status), it.appliedRevision, it.reason) })
            val asked = ask(key) { api, b -> api.acks(b, body) }
            if (asked.mark == null || current()?.key != key) return null
            when (val r = asked.result) {
                is ApiResult.Ok -> {
                    taken += r.value.acks
                    ignored += r.value.ignored
                }
                is ApiResult.Failure -> if (r.transient || r.status == 401 || r.status == 408) return null
            }
            if (!ledger.dropAcks(key, batch.map { it.eventId })) return null
        }
    }

    private fun fail(code: String) = SyncResult.Failed(ApiResult.Failure(null, code))

    companion object {
        /**
         * When a sync starts as the session goes (MainActivity, ADR 0044 decision 8): at once for the session there is when
         * collected (each time the app comes to the front), then at every new sign-in (a new [Session.generation]). A renewal —
         * the same sign-in with a new token and epoch — starts none (R3-2 step 1 second review): it comes from a call's 401, a
         * sync's own first, so a sync started by it would start another after every renewal; a run its answer was dropped by
         * is asked again within [sync].
         */
        fun starts(sessions: Flow<Session?>): Flow<String> = sessions.map { it?.generation }.distinctUntilChanged().filterNotNull()

        const val FULL_SYNC_REQUIRED = "FULL_SYNC_REQUIRED"

        /** The cause the alarm core logs for the passes a sync asks for. */
        const val CAUSE = "ACCOUNT_SYNC"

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
