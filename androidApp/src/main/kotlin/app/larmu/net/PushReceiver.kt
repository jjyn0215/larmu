package app.larmu.net

import android.content.Context
import app.larmu.shared.protocol.AckRequest
import app.larmu.shared.protocol.ProtocolCodec
import app.larmu.net.MessageHandler.Handled
import kotlinx.coroutines.runBlocking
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
 * The account's state (I3-4: an alarm, a participation, a consent, sharing) goes to the account's namespace; a fetch hint asks
 * for the REST fetch. A validated SESSION_REVOKED of this session ends the account here.
 *
 * FCM gives a callback seconds of protected time: the ACK and the fetch are done before it returns, within [BUDGET]; what is
 * left goes to WorkManager ([AccountSyncWorker], network-constrained), never to a scope the process may lose (I2 review M1).
 */
class PushReceiver(private val context: Context, private val network: AndroidNetwork.Graph) {
    /** From FCM's worker thread. Returns the ACK queued, null when nothing may be said. */
    fun onMessage(data: Map<String, String>): AckRequest? = runBlocking {
        val started = TimeSource.Monotonic.markNow()
        val session = network.store.session.value
        // The groups read again for a message (M2) count against the same budget; past it the message waits (I2 review Low a).
        val handled = withTimeoutOrNull(BUDGET) { handle(ProtocolCodec.decodeFcmForClient(data)) } ?: Handled.Held
        val done = handled as? Handled.Done
        if (done?.resync == true) session?.let { network.fetcher.needSnapshot(it.userId) }
        // Its ACK only for the session it was checked with (signed out and in again meanwhile: not the new one's).
        done?.let { d -> session?.let { s -> network.ledger.queueAcks(s.userId, s.epoch, listOf(d.ack)) } }
        // A message that waits is read again over REST (I2 review Low b): the fetch is asked for.
        finish(fetch = done?.fetch == true || handled == Handled.Held, budget = BUDGET - started.elapsedNow())
        if (done != null) network.shown()
        done?.ack
    }

    /** FCM dropped messages for this install (too many waiting, or too long): what they said is read over REST. */
    fun onDeleted() = runBlocking { finish(fetch = true, budget = BUDGET) }

    /** Applies one decoded message (M10 L9: the shared [MessageHandler]); the caller queues the ACK of a Done. */
    suspend fun handle(decoded: ProtocolCodec.ClientDecode): Handled = network.messages.handle(decoded)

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
        /** What an FCM callback spends on the network before handing the rest to WorkManager (FCM allows about 20 s). */
        val BUDGET = 8.seconds
    }
}
