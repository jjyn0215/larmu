package app.larmu.net

import android.content.Context
import app.larmu.client.ApiResult
import app.larmu.engine.EngineHost
import app.larmu.shared.protocol.AckRequest
import app.larmu.shared.protocol.AckStatus
import app.larmu.shared.protocol.ProtocolCodec
import app.larmu.shared.protocol.ReceiverContext
import app.larmu.shared.protocol.SessionRevoked
import app.larmu.shared.protocol.SyncFetchHint
import app.larmu.net.PushReceiver.Handled
import app.larmu.sync.PushMessageAdapter
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * A message for this installation (I2, PRD 6.4/7.3), from FCM or a `GET /sync` page: the shared decoder and envelope validator
 * (target install, session and membership epochs, TTL) then the shared reducer through the engine — a HIGH STOP/SNOOZE of the
 * current ring is applied here at once, without waiting for any network. Its ACK (RECEIVED/APPLIED/UNSUPPORTED/STALE/FAILED,
 * delivery ≠ applied) is queued in the account's outbox. Signed out, or before the first unlock, nothing is applied and nothing
 * is acknowledged: no device identity is guessed (PRD 6.4 세션); a message for another install is not acknowledged either.
 *
 * A group message newer than the membership epoch this device knows (or of a group it does not know: joined elsewhere) is
 * checked after the groups are read again; while they cannot be, it waits — no STALE ACK for a group just joined (I2 review M2).
 * What the engine cannot apply from a message alone — a fetch hint, or state the sync owns (I3) — asks for the REST fetch. A
 * validated SESSION_REVOKED of this session ends the account here.
 *
 * FCM gives a callback seconds of protected time: the ACK and the fetch are done before it returns, within [BUDGET]; what is
 * left goes to WorkManager ([AccountSyncWorker], network-constrained), never to a scope the process may lose (I2 review M1).
 */
class PushReceiver(private val context: Context, private val network: AndroidNetwork.Graph) {
    /** From FCM's worker thread. Returns the ACK queued, null when nothing may be said. */
    fun onMessage(data: Map<String, String>): AckRequest? = runBlocking {
        val started = TimeSource.Monotonic.markNow()
        // The groups read again for a message (M2) count against the same budget; past it the message waits (I2 review Low a).
        val handled = withTimeoutOrNull(BUDGET) { handle(ProtocolCodec.decodeFcmForClient(data)) } ?: Handled.Held
        val done = handled as? Handled.Done
        done?.let { network.store.session.value?.let { s -> network.ledger.queueAcks(s.userId, listOf(it.ack)) } }
        // A message that waits is read again over REST (I2 review Low b): the fetch is asked for.
        finish(fetch = done?.fetch == true || handled == Handled.Held, budget = BUDGET - started.elapsedNow())
        done?.ack
    }

    /** FCM dropped messages for this install (too many waiting, or too long): what they said is read over REST. */
    fun onDeleted() = runBlocking { finish(fetch = true, budget = BUDGET) }

    sealed interface Handled {
        /** Applied (or judged) here; [ack] is to be sent ([fetch]: the REST fetch is asked for). */
        class Done(val ack: AckRequest, val fetch: Boolean) : Handled
        /** Nothing may be said yet: signed out, or a group whose epoch could not be read — the message waits. */
        data object Held : Handled
        /** Not this install's (another install, or the session that just ended): no ACK. */
        data object NotOurs : Handled
    }

    /** Applies one decoded message; the caller queues the ACK of [Handled.Done]. */
    suspend fun handle(decoded: ProtocolCodec.ClientDecode): Handled {
        val s = network.store.session.value ?: return Handled.Held
        val epochs = epochsFor(decoded, s.userId) ?: return Handled.Held
        val ctx = ReceiverContext(s.userId, s.deviceId, s.epoch, epochs)
        val ack = EngineHost.get(context).call { core -> PushMessageAdapter(core, { ctx }).handle(decoded) } ?: return Handled.Held
        if (ack.reason == TARGET_MISMATCH) return Handled.NotOurs
        val payload = (decoded as? ProtocolCodec.ClientDecode.Ok)?.payload
        if (payload is SessionRevoked && ack.status == AckStatus.RECEIVED && payload.revokedSessionEpoch == s.epoch) {
            // Ended elsewhere (S1-d5: signed out elsewhere, this device removed, the account deleted): the server already ended this
            // session — the account ends here with the reason told, as by a 401 SESSION_REVOKED. Its ACK is never sent (the session is
            // gone when the caller would queue it). Ended already, or another session here since (I3-3 review L1): not ours any more.
            return if (network.revokedHere(s.token, payload.reason)) Handled.Done(ack, fetch = false) else Handled.NotOurs
        }
        return Handled.Done(ack, fetch = payload is SyncFetchHint || ack.reason == SYNC_PENDING)
    }

    /**
     * The membership epochs a message is checked against. A group message newer than the one known, or of a group not known,
     * reads the account's groups again first; null when that read fails (the message waits).
     */
    internal suspend fun epochsFor(decoded: ProtocolCodec.ClientDecode, userId: String): Map<String, Long>? {
        val known = network.memberships.epochs(userId)
        val envelope = (decoded as? ProtocolCodec.ClientDecode.Ok)?.envelope ?: return known
        val group = envelope.groupId ?: return known
        val mine = known[group]
        val theirs = envelope.membershipEpoch
        if (mine != null && (theirs == null || theirs <= mine)) return known
        return if (network.refreshMemberships(userId)) network.memberships.epochs(userId) else null
    }

    /** The account's queued rows and, when asked, the REST fetch — within [budget]; whatever is left goes to WorkManager. */
    private suspend fun finish(fetch: Boolean, budget: Duration) {
        if (network.store.session.value == null) return
        val done = if (!budget.isPositive()) false else withTimeoutOrNull(budget) {
            val sent = network.flush()
            val fetched = if (fetch) network.fetcher.fetch() else null
            sent != null && sent.stopped == null && fetched !is SyncFetcher.Result.Failed
        } ?: false
        if (!done && network.store.session.value != null) AccountSyncWorker.enqueue(context, fetch)
    }

    companion object {
        /** The adapter's ACK reason for a state message the sync applies (I3). */
        const val SYNC_PENDING = "SYNC_PENDING"
        /** The validator's: the message is for another install or account — not ours to acknowledge. */
        const val TARGET_MISMATCH = "TARGET_MISMATCH"
        /** What an FCM callback spends on the network before handing the rest to WorkManager (FCM allows about 20 s). */
        val BUDGET = 8.seconds
    }
}

/**
 * The REST incremental sync (I2: `GET /sync?cursor=…`, PRD 6.4 복구) for a fetch hint, a state message FCM could not carry whole
 * or messages FCM dropped: page by page from the account's cursor, every event through [PushReceiver.handle] (the same checks
 * and reducer as FCM), their ACKs queued in one row per page, the cursor moved past what was applied. State only the sync can apply
 * (I3) stops the page there, the cursor before it: nothing is skipped. The account's cursor is made by its first snapshot (I3):
 * until then — and after a 410 FULL_SYNC_REQUIRED, which drops it — a fetch answers [Result.NeedsSnapshot] and reads nothing.
 * One fetch at a time; a session that changes meanwhile stops it.
 */
class SyncFetcher(private val network: AndroidNetwork.Graph) {
    private val running = Mutex()

    sealed interface Result {
        /** Read up to the server's latest (or as far as this version applies). */
        data class Done(val applied: Int, val cursor: Long) : Result
        /** No cursor (never synced, or the log moved past it): a snapshot is needed (I3). */
        data object NeedsSnapshot : Result
        data object SignedOut : Result
        /** Offline, a server error, or a group that could not be read: tried again (WorkManager, the next hint, the app). */
        data object Failed : Result
    }

    suspend fun fetch(): Result = running.withLock {
        val s = network.store.session.value ?: return Result.SignedOut
        var cursor = network.ledger.cursor(s.userId) ?: return Result.NeedsSnapshot
        var applied = 0
        while (true) {
            val page = when (val r = network.api.syncPage(cursor, PAGE)) {
                is ApiResult.Ok -> r.value
                is ApiResult.Failure -> {
                    if (r.status == 410) { network.ledger.resetCursor(s.userId); return Result.NeedsSnapshot }
                    return Result.Failed
                }
            }
            if (network.store.session.value?.userId != s.userId) return Result.SignedOut
            var reached = cursor
            var stopped = false
            var held = false
            val acks = mutableListOf<AckRequest>()
            for (event in page.events) {
                val decoded = ProtocolCodec.decodeForClient(event.toString())
                val ok = decoded as? ProtocolCodec.ClientDecode.Ok
                val handled = network.receiver.handle(decoded)
                if (network.store.session.value?.userId != s.userId) return Result.SignedOut // signed out by it, or meanwhile
                when (handled) {
                    Handled.Held -> { held = true; break } // a group not readable: the page stops here, tried again
                    Handled.NotOurs -> Unit
                    is Handled.Done -> {
                        if (handled.ack.reason == PushReceiver.SYNC_PENDING && ok?.payload !is SyncFetchHint) { stopped = true; break } // the sync's (I3)
                        acks += handled.ack
                        if (handled.ack.status == AckStatus.APPLIED) applied++
                    }
                }
                ok?.envelope?.eventSeq?.let { reached = maxOf(reached, it) }
            }
            network.ledger.queueAcks(s.userId, acks)
            if (!stopped && !held) reached = maxOf(reached, page.nextCursor)
            if (reached > cursor) network.ledger.advanceCursor(s.userId, reached)
            cursor = reached
            if (held) return Result.Failed
            if (stopped || !page.hasMore) break
        }
        Result.Done(applied, cursor)
    }

    private companion object {
        const val PAGE = 100
    }
}
