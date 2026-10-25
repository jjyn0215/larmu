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
import app.larmu.sync.PushMessageAdapter
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A message for this installation (I2, PRD 6.4/7.3), from FCM or a `GET /sync` page: the shared decoder and envelope validator
 * (target install, session and membership epochs, TTL) then the shared reducer through the engine — a HIGH STOP/SNOOZE of the
 * current ring is applied here at once, without waiting for any network. Its ACK (RECEIVED/APPLIED/UNSUPPORTED/STALE/FAILED,
 * delivery ≠ applied) is queued in the account's outbox and sent with its other rows. Signed out, or before the first unlock,
 * nothing is applied and nothing is acknowledged: no device identity is guessed (PRD 6.4 세션).
 *
 * What the engine cannot apply from a message alone — a fetch hint, or state the sync owns (definitions, participation, sharing:
 * I3) — asks for the REST fetch ([SyncFetcher]). A validated SESSION_REVOKED of this session ends the account here.
 */
class PushReceiver(private val context: Context, private val network: AndroidNetwork.Graph) {
    /** From FCM's worker thread. */
    fun onMessage(data: Map<String, String>) = handle(ProtocolCodec.decodeFcmForClient(data))

    /** Applies one decoded message; its ACK is returned (and queued), null when nothing may be said. */
    fun handle(decoded: ProtocolCodec.ClientDecode): AckRequest? {
        val s = network.store.session.value ?: return null
        val ctx = ReceiverContext(s.userId, s.deviceId, s.epoch, network.memberships.epochs(s.userId))
        val ack = EngineHost.get(context).call { core -> PushMessageAdapter(core, { ctx }).handle(decoded) } ?: return null
        val payload = (decoded as? ProtocolCodec.ClientDecode.Ok)?.payload
        if (payload is SessionRevoked && ack.status == AckStatus.RECEIVED && payload.revokedSessionEpoch == s.epoch) {
            // Signed out elsewhere (another device, the web): the server already ended this session — nothing to send.
            network.endAccount(s.userId)
            return ack
        }
        network.ledger.queueAcks(s.userId, listOf(ack))
        network.send()
        if (payload is SyncFetchHint || ack.reason == SYNC_PENDING) network.scope.launch { network.fetcher.fetch() }
        return ack
    }

    companion object {
        /** The adapter's ACK reason for a state message the sync applies (I3). */
        const val SYNC_PENDING = "SYNC_PENDING"
    }
}

/**
 * The REST incremental sync (I2: `GET /sync?cursor=…`, PRD 6.4 복구) for a fetch hint or a state message FCM could not carry
 * whole: page by page from the account's cursor, every event through [PushReceiver] (the same validation and reducer as FCM),
 * their ACKs queued once per page, the cursor moved past what was applied. The first sync of an account and a cursor older than
 * the retained log (410 FULL_SYNC_REQUIRED, the cursor dropped) need a snapshot — I3's. State only the sync can apply (I3) stops
 * the page there, the cursor stays before it: nothing is skipped. One fetch at a time.
 */
class SyncFetcher(private val network: AndroidNetwork.Graph) {
    private val running = Mutex()

    sealed interface Result {
        /** Read up to the server's latest (or as far as this version applies). */
        data class Done(val applied: Int, val cursor: Long) : Result
        /** No cursor (never synced, or the log moved past it): a snapshot is needed (I3). */
        data object NeedsSnapshot : Result
        data object SignedOut : Result
        /** Offline or a server error: tried again with the next hint, reconnect or return to the app. */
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
            val acks = mutableListOf<AckRequest>()
            var reached = cursor
            var stopped = false
            for (event in page.events) {
                val decoded = ProtocolCodec.decodeForClient(event.toString())
                val ok = decoded as? ProtocolCodec.ClientDecode.Ok
                val ack = handleQuietly(decoded)
                val payload = ok?.payload
                if (payload is SessionRevoked && ack?.status == AckStatus.RECEIVED && payload.revokedSessionEpoch == s.epoch) {
                    network.endAccount(s.userId)
                    return Result.SignedOut
                }
                // State only the sync applies (I3) stops here, the cursor before it; a fetch hint is this fetch itself.
                if (ack?.reason == PushReceiver.SYNC_PENDING && payload !is SyncFetchHint) { stopped = true; break }
                ack?.let { acks += it; if (it.status == AckStatus.APPLIED) applied++ }
                ok?.envelope?.eventSeq?.let { reached = maxOf(reached, it) }
            }
            network.ledger.queueAcks(s.userId, acks)
            if (!stopped) reached = maxOf(reached, page.nextCursor)
            if (reached > cursor) network.ledger.advanceCursor(s.userId, reached)
            cursor = reached
            if (stopped || !page.hasMore) break
        }
        network.send()
        Result.Done(applied, cursor)
    }

    /** One event through the engine without queuing its ACK on its own (the page's ACKs go in one row). */
    private fun handleQuietly(decoded: ProtocolCodec.ClientDecode): AckRequest? {
        val s = network.store.session.value ?: return null
        val ctx = ReceiverContext(s.userId, s.deviceId, s.epoch, network.memberships.epochs(s.userId))
        return EngineHost.get(network.context).call { core -> PushMessageAdapter(core, { ctx }).handle(decoded) }
    }

    private companion object {
        const val PAGE = 100
    }
}
