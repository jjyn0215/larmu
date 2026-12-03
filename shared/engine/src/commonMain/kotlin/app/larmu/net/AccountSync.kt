package app.larmu.net

import app.larmu.client.ApiResult
import app.larmu.client.LarmuApi
import app.larmu.engine.EngineAccess
import app.larmu.shared.protocol.AckRequest
import app.larmu.shared.protocol.AckStatus
import app.larmu.shared.protocol.Envelope
import app.larmu.shared.protocol.GroupDto
import app.larmu.shared.protocol.MessagePayload
import app.larmu.shared.protocol.ParticipationChanged
import app.larmu.shared.protocol.ProtocolCodec
import app.larmu.shared.protocol.ReceiverContext
import app.larmu.shared.protocol.SessionRevoked
import app.larmu.shared.protocol.SyncFetchHint
import app.larmu.shared.protocol.SyncFetchReason
import app.larmu.sync.AccountSnapshot
import app.larmu.sync.PushMessageAdapter
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile

// M10 L9: how an account's messages and its sync are applied, the same on Android (FCM, WorkManager) and on the desktop (SSE,
// its own loop) — moved from Android's PushReceiver and SyncFetcher; each platform's graph is the [AccountGraph].

/** The account's group membership epochs and names as the server last said them (Android: preferences; desktop: its file). */
interface Memberships {
    fun epochs(userId: String): Map<String, Long>
    fun names(userId: String): Map<String, String>
    /** All of the account's groups (a full list): their epochs and names; the ones not in it are left. */
    fun replaceGroups(userId: String, groups: List<GroupDto>)
    /** One group read again (joined, left, its epoch moved). */
    fun put(userId: String, groupId: String, epoch: Long)
    fun clear(userId: String)
}

/** What the shared message handling and sync need from a platform's account side. */
interface AccountGraph {
    val store: SessionStore
    val ledger: AccountLedger
    val api: LarmuApi
    val engine: EngineAccess
    val memberships: Memberships

    /** This device's session with [token] was ended elsewhere: the account ends here and the reason is kept to tell. */
    suspend fun revokedHere(token: String, reason: String?): Boolean

    /** Sends the signed-in account's queued rows now, without waiting ([resume]: those waiting out a backoff too). */
    fun send(resume: Boolean = false)

    /** The account's groups read again for their membership epochs (I2 review M2: a message of a group joined elsewhere). */
    suspend fun refreshMemberships(userId: String): Boolean {
        val list = (api.groups() as? ApiResult.Ok)?.value ?: return false
        if (store.session.value?.userId != userId) return false
        memberships.replaceGroups(userId, list.groups)
        return true
    }
}

/**
 * One message for this installation (I2, PRD 6.4/7.3), from FCM, SSE or a `GET /sync` page: the shared decoder and envelope
 * validator (target install, session and membership epochs, TTL) then the shared reducer through the engine. Signed out, nothing
 * is applied; a group message newer than the epoch known (or of a group not known) is checked after the groups are read again.
 * A validated SESSION_REVOKED of this session ends the account here. The caller queues the ACK of [Handled.Done].
 */
class MessageHandler(private val graph: AccountGraph) {
    sealed interface Handled {
        /** Applied (or judged) here; [ack] is to be sent ([fetch]: the REST fetch is asked for; [resync]: only a snapshot says what it meant). */
        class Done(val ack: AckRequest, val fetch: Boolean, val resync: Boolean = false) : Handled
        /** Nothing may be said yet: signed out, or a group whose epoch could not be read — the message waits. */
        data object Held : Handled
        /** Not this install's (another install, or the session that just ended): no ACK. */
        data object NotOurs : Handled
    }

    /** Applies one decoded message; the caller queues the ACK of [Handled.Done]. */
    suspend fun handle(decoded: ProtocolCodec.ClientDecode): Handled {
        val s = graph.store.session.value ?: return Handled.Held
        val epochs = epochsFor(decoded, s.userId) ?: return Handled.Held
        val ctx = ReceiverContext(s.userId, s.deviceId, s.epoch, epochs)
        val ack = graph.engine.call { core -> PushMessageAdapter(core, { ctx }).handle(decoded) } ?: return Handled.Held
        if (ack.reason == TARGET_MISMATCH) return Handled.NotOurs
        val ok = decoded as? ProtocolCodec.ClientDecode.Ok
        val payload = ok?.payload
        if (payload is SessionRevoked && ack.status == AckStatus.RECEIVED && payload.revokedSessionEpoch == s.epoch) {
            // Ended elsewhere (S1-d5: signed out elsewhere, this device removed, the account deleted): the server already ended this
            // session — the account ends here with the reason told, as by a 401 SESSION_REVOKED. Its ACK is never sent (the session is
            // gone when the caller would queue it). Ended already, or another session here since (I3-3 review L1): not ours any more.
            return if (graph.revokedHere(s.token, payload.reason)) Handled.Done(ack, fetch = false) else Handled.NotOurs
        }
        val resync = periodOver(s.userId, ok?.envelope, payload, ack.status)
        return Handled.Done(ack, fetch = payload is SyncFetchHint || resync, resync = resync)
    }

    /**
     * Whether a group message is the end of a membership period (`Groups.endMembership`: its alarms' last PARTICIPATION_CHANGED,
     * under the period's own epoch; the message itself does not say) — that takes a snapshot: the account's alarms of that group go,
     * or start off when joined again; the message alone would only stop them, or be refused and leave them ringing. Refused for an
     * epoch the groups no longer say: read after the list. Taken, it says "not taking part" like a leave of one alarm elsewhere:
     * the groups are read again to tell; when they cannot be, the snapshot decides (the next sync, no cursor).
     */
    private suspend fun periodOver(userId: String, envelope: Envelope?, payload: MessagePayload?, status: AckStatus): Boolean {
        val group = envelope?.groupId ?: return false
        val notTakingPart = status == AckStatus.APPLIED && (payload as? ParticipationChanged)?.participation?.optedIn == false
        if (status != AckStatus.STALE && !notTakingPart) return false
        if (notTakingPart && !graph.refreshMemberships(userId)) return true
        return graph.memberships.epochs(userId)[group] != envelope.membershipEpoch
    }

    /**
     * The membership epochs a message is checked against. A group message newer than the one known, or of a group not known,
     * reads the account's groups again first; null when that read fails (the message waits).
     */
    suspend fun epochsFor(decoded: ProtocolCodec.ClientDecode, userId: String): Map<String, Long>? {
        val known = graph.memberships.epochs(userId)
        val envelope = (decoded as? ProtocolCodec.ClientDecode.Ok)?.envelope ?: return known
        val group = envelope.groupId ?: return known
        val mine = known[group]
        val theirs = envelope.membershipEpoch
        if (mine != null && (theirs == null || theirs <= mine)) return known
        return if (graph.refreshMemberships(userId)) graph.memberships.epochs(userId) else null
    }

    companion object {
        /** The validator's: the message is for another install or account — not ours to acknowledge. */
        const val TARGET_MISMATCH = "TARGET_MISMATCH"
    }
}

/**
 * The account's sync (PRD 6.4 복구): its first snapshot (`GET /sync/snapshot`, I3-4) makes the cursor, then `GET /sync?cursor=…`
 * page by page for a fetch hint, a message FCM could not carry whole or messages FCM dropped — every event through
 * [PushReceiver.handle] (the same checks and reducer as FCM), their ACKs queued in one row per page, the cursor moved past what
 * was applied. A 410 FULL_SYNC_REQUIRED (the log moved past the cursor) or a RESYNC hint (asked for from the devices screen)
 * drops the cursor and a snapshot is taken again; a DEVICE_DISABLED hint reads this device's receiving again. One fetch at a
 * time, at most one snapshot in it; a session that changes meanwhile stops it.
 */
class SyncFetcher(private val network: AccountGraph, private val messages: MessageHandler) {
    private val running = Mutex()

    sealed interface Result {
        /** Read up to the server's latest (or as far as this version applies). */
        data class Done(val applied: Int, val cursor: Long) : Result
        data object SignedOut : Result
        /** Offline, a server error, a group that could not be read, CE locked: tried again (WorkManager, the next hint, the app). */
        data object Failed : Result
    }

    suspend fun fetch(): Result = running.withLock { pull() }

    /**
     * Asks counted on the engine thread, where a snapshot is applied: read before one of them, it is not applied after it. Written on
     * the engine thread only (one writer), read anywhere.
     */
    @Volatile private var snapshotAsks = 0L

    /**
     * What just happened (this account left a group, a period ended) only a snapshot read from now on shows: the cursor goes, so the
     * next sync takes it, and one on its way — read before this — is not applied: its groups and cursor would bring back what ended
     * and skip the snapshot asked for. A page on its way makes no cursor ([app.larmu.storage.LocalLedger.advanceCursor]).
     */
    fun needSnapshot(userId: String) {
        network.engine.call { core ->
            snapshotAsks++
            core.withAccountLedger { it.resetCursor(AccountLedger.ns(userId)) }
        }
    }

    private suspend fun pull(): Result {
        val s = network.store.session.value ?: return Result.SignedOut
        var applied = 0
        var snapshotTaken = false
        while (true) {
            val cursor = network.ledger.cursor(s.userId) ?: run {
                if (snapshotTaken) return Result.Failed // the log moved past the snapshot just taken: later
                snapshotTaken = true
                snapshot(s)?.let { return it }
                network.ledger.cursor(s.userId) ?: return Result.Failed
            }
            val page = when (val r = network.api.syncPage(cursor, PAGE)) {
                is ApiResult.Ok -> r.value
                is ApiResult.Failure -> {
                    if (r.status == 410) { network.ledger.resetCursor(s.userId); continue }
                    return Result.Failed
                }
            }
            changed(s)?.let { return it }
            var reached = cursor
            var held = false
            var resync = false
            var readDevices = false
            val roleChanged = mutableSetOf<String>()
            val acks = mutableListOf<AckRequest>()
            for (event in page.events) {
                val decoded = ProtocolCodec.decodeForClient(event.toString())
                val ok = decoded as? ProtocolCodec.ClientDecode.Ok
                val handled = messages.handle(decoded)
                changed(s)?.let { return it } // signed out by it, or another session meanwhile
                when (handled) {
                    MessageHandler.Handled.Held -> { held = true; break } // a group not readable: the page stops here, tried again
                    MessageHandler.Handled.NotOurs -> Unit
                    is MessageHandler.Handled.Done -> {
                        acks += handled.ack
                        if (handled.ack.status == AckStatus.APPLIED) applied++
                        if (handled.resync) resync = true
                        val hint = ok?.payload as? SyncFetchHint
                        when (hint?.reason) {
                            SyncFetchReason.RESYNC -> resync = true
                            SyncFetchReason.DEVICE_DISABLED -> readDevices = true
                            SyncFetchReason.ROLE_CHANGED -> roleChanged += hint.aggregateId
                        }
                    }
                }
                ok?.envelope?.eventSeq?.let { reached = maxOf(reached, it) }
                if (resync) break
            }
            if (!held && !resync) reached = maxOf(reached, page.nextCursor)
            // The page's ACKs and position, in one step and only while this fetch's session is still the account's here.
            if (!network.ledger.pageRead(s.userId, s.epoch, acks, reached)) return changed(s) ?: Result.Failed
            if (readDevices) readDevices(s)
            roleChanged.forEach { roleChanged(s, it) }
            if (resync) { network.ledger.resetCursor(s.userId); continue } // a snapshot, as asked
            if (held) return Result.Failed
            if (!page.hasMore) return Result.Done(applied, reached)
        }
    }

    /**
     * The account's snapshot, applied under the client's receive fence (it carries this device's receiving): the membership
     * epochs, the account's one name, then everything else through the engine ([app.larmu.engine.EngineCore.applySnapshot]),
     * which makes the cursor; the revision held of each alarm is said after (G1). Null when it was taken.
     */
    private suspend fun snapshot(s: SessionStore.Session): Result? {
        var taken: app.larmu.engine.EngineCore.SnapshotApplied? = null
        val asks = snapshotAsks
        val r = network.api.snapshot { snap ->
            if (changed(s) != null) return@snapshot
            taken = network.engine.call { core ->
                if (snapshotAsks != asks) return@call null // read before what was asked: the fetch waiting behind this one takes the new one
                network.memberships.replaceGroups(s.userId, snap.groups)
                core.applySnapshot(s.userId, AccountSnapshot.of(snap, s.userId))
            }
        }
        changed(s)?.let { return it }
        val snap = (r as? ApiResult.Ok)?.value ?: return Result.Failed
        val applied = taken ?: return Result.Failed // CE locked, the engine does not ring this account, another session read it, or it was read too early
        snap.profile.displayName.takeIf { it != network.store.session.value?.displayName }?.let(network.store::rename)
        network.ledger.queueApplied(s.userId, s.epoch, snap.cursor, applied.held)
        return null
    }

    /**
     * Null while the session this fetch began with is still this device's; else what the fetch ends with. Compared by token, not
     * by account (I3-4 review M2): signed out and in again, or renewed, is another session — tried again with it.
     */
    private fun changed(s: SessionStore.Session): Result? {
        val now = network.store.session.value ?: return Result.SignedOut
        return if (now.token == s.token) null else Result.Failed
    }

    /**
     * ROLE_CHANGED (G10/D1): this user's role in [groupId] changed — the groups are read again (their epochs too), and when the
     * user may edit its schedule again, its drafts refused for the role go again (I3-5, DraftPolicy.retry). A demotion needs
     * nothing here: the server refuses what it no longer takes, and the draft keeps the reason.
     */
    private suspend fun roleChanged(s: SessionStore.Session, groupId: String) {
        val list = (network.api.groups() as? ApiResult.Ok)?.value ?: return
        if (changed(s) != null) return
        network.memberships.replaceGroups(s.userId, list.groups)
        val role = list.groups.firstOrNull { it.groupId == groupId }?.role
        if ((role == app.larmu.shared.protocol.GroupRole.OWNER || role == app.larmu.shared.protocol.GroupRole.ADMIN) &&
            network.ledger.retryRefusedDrafts(s.userId, groupId) > 0) network.send()
    }

    /** DEVICE_DISABLED (G4): this device's receiving was turned off elsewhere — read again, the account's alarms stop here. */
    private suspend fun readDevices(s: SessionStore.Session) {
        network.api.devices { list -> if (changed(s) == null) list.devices.forEach { network.ledger.serverReceive(s.userId, it.deviceId, it.alarmEnabled) } }
    }

    private companion object {
        const val PAGE = 100
    }
}
