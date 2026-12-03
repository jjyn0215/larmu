package app.larmu.server.worker

import app.larmu.server.Crypto
import app.larmu.server.db.Devices
import app.larmu.server.db.Effects
import app.larmu.server.db.SyncEvents
import app.larmu.server.db.Users
import app.larmu.server.db.instant
import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.server.db.uuid
import app.larmu.server.http.redacted
import app.larmu.server.push.PushMessage
import app.larmu.server.push.PushResult
import app.larmu.server.service.App
import app.larmu.server.service.SyncEventRow
import app.larmu.server.service.SyncHub
import app.larmu.server.service.activeMembership
import app.larmu.server.service.loadParticipation
import app.larmu.shared.domain.ActionType
import app.larmu.shared.protocol.Channel as MessageChannel
import app.larmu.shared.protocol.MessagePayload
import app.larmu.shared.protocol.MessageType
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.SyncFetchHint
import app.larmu.shared.protocol.SyncFetchReason
import app.larmu.shared.protocol.PayloadBudget
import app.larmu.shared.protocol.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.Instant
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll
import org.postgresql.PGConnection
import org.slf4j.LoggerFactory
import java.sql.DriverManager
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** A leased outbox row. */
class Claimed(
    val id: Long, val eventId: UUID, val userId: UUID, val eventSeq: Long, val deviceId: UUID, val effectId: UUID?,
    val priority: Priority, val sessionEpoch: Long, val attempt: Int, val expiresAt: Instant?,
)

sealed interface Prepared {
    /**
     * [tokenHash]/[deviceEpoch]: the device row's address and session epoch read with it. A clean-up after the send clears that
     * address only while the row still holds it under the same epoch (S1-d5 review M2): a re-login or a new upload in between
     * keeps its new address.
     */
    class Send(val message: PushMessage, val bytes: Int, val downgraded: Boolean, val clearTokenAfter: Boolean, val tokenHash: String,
               val deviceEpoch: Long) : Prepared
    class Drop(val code: String) : Prepared
}

class WorkerMetrics {
    val claimed = AtomicLong(); val sent = AtomicLong(); val retried = AtomicLong(); val dead = AtomicLong(); val downgraded = AtomicLong()
    val lastClaimToSendMs = AtomicLong()
    override fun toString() = "claimed=${claimed.get()} sent=${sent.get()} retried=${retried.get()} dead=${dead.get()} hint=${downgraded.get()} lastLatencyMs=${lastClaimToSendMs.get()}"
}

/**
 * Delivery worker inside the API JVM (PRD 6.2): NOTIFY wakes it, a 10~30s backup poll recovers lost notifications, rows are
 * claimed with FOR UPDATE SKIP LOCKED and a lease that commits BEFORE any network I/O, completion is conditional on the lease
 * owner, and every send is re-authorized against the current session/membership/consent first.
 */
class DeliveryWorker(
    private val app: App,
    val workerId: String = "w-" + Crypto.token(6),
    private val pollInterval: Duration = app.config.pollInterval,
    private val leaseDuration: Duration = 30.seconds,
    private val batchSize: Int = 50,
    parallelism: Int = 4,
    private val maxAttempts: Int = 8,
    private val sendTimeout: Duration = 10.seconds,
) {
    private val log = LoggerFactory.getLogger(DeliveryWorker::class.java)
    private val signal = Channel<Unit>(Channel.CONFLATED)
    private val permits = Semaphore(parallelism)
    @OptIn(ExperimentalCoroutinesApi::class)
    private val network = Dispatchers.IO.limitedParallelism(parallelism)
    val metrics = WorkerMetrics()

    fun wake() { signal.trySend(Unit) }

    fun start(scope: CoroutineScope): Job = scope.launch {
        while (isActive) {
            withTimeoutOrNull(pollInterval) { signal.receive() }
            try { drain() } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                log.warn("delivery pass failed: {}", e.redacted())
                delay(1.seconds)
            }
        }
    }

    /** Claims and processes batches until the due set is empty (bounded per wake). */
    suspend fun drain(maxBatches: Int = 20): Int {
        var total = 0
        repeat(maxBatches) {
            val n = runOnce()
            total += n
            if (n < batchSize) return total
        }
        return total
    }

    suspend fun runOnce(): Int {
        val claimed = app.db.tx { claim(app.clock.now()) }
        if (claimed.isEmpty()) return 0
        metrics.claimed.addAndGet(claimed.size.toLong())
        coroutineScope { claimed.map { item -> async { permits.withPermit { process(item) } } }.awaitAll() }
        return claimed.size
    }

    /** Short claim transaction: SKIP LOCKED + lease commit, no network inside (PRD 6.2 네트워크 I/O 중 DB 잠금 금지). */
    fun Transaction.claim(now: Instant): List<Claimed> = sqlQuery(
        """WITH due AS (
               SELECT id FROM delivery_outbox
               WHERE (status IN ('pending', 'retry') AND next_attempt_at <= ?) OR (status = 'leased' AND lease_until < ?)
               ORDER BY CASE priority WHEN 'HIGH' THEN 0 ELSE 1 END, next_attempt_at, id
               LIMIT ? FOR UPDATE SKIP LOCKED)
           UPDATE delivery_outbox o SET status = 'leased', lease_owner = ?, lease_until = ?, attempt = o.attempt + 1
           FROM due WHERE o.id = due.id
           RETURNING o.id, o.event_id, o.user_id, o.event_seq, o.device_id, o.effect_id, o.priority, o.session_epoch, o.attempt, o.expires_at""",
        now, now, batchSize, workerId, now + leaseDuration,
    ) { rs ->
        Claimed(rs.getLong("id"), rs.uuid("event_id")!!, rs.uuid("user_id")!!, rs.getLong("event_seq"), rs.uuid("device_id")!!, rs.uuid("effect_id"),
            Priority.valueOf(rs.getString("priority")), rs.getLong("session_epoch"), rs.getInt("attempt"), rs.instant("expires_at"))
    }

    suspend fun process(item: Claimed) {
        val started = app.clock.now()
        val prepared = app.db.tx(readOnly = true) { prepare(item, started) }
        when (prepared) {
            is Prepared.Drop -> finish(item, "dead", prepared.code)
            is Prepared.Send -> {
                val result = withTimeoutOrNull(sendTimeout) { kotlinx.coroutines.withContext(network) { app.push.send(prepared.message) } }
                    ?: PushResult.Retry("TIMEOUT")
                metrics.lastClaimToSendMs.set((app.clock.now() - started).inWholeMilliseconds)
                when (result) {
                    PushResult.Sent -> {
                        if (prepared.downgraded) metrics.downgraded.incrementAndGet()
                        finish(item, "sent", if (prepared.downgraded) "HINT" else null, prepared.bytes, prepared.downgraded)
                        if (prepared.clearTokenAfter) app.db.tx { clearToken(item.deviceId, prepared.tokenHash, prepared.deviceEpoch) }
                    }
                    is PushResult.Retry -> {
                        val next = app.clock.now() + backoff(item.attempt)
                        val expired = item.expiresAt != null && next >= item.expiresAt
                        if (item.attempt >= maxAttempts || expired) {
                            finish(item, "dead", result.code)
                            // S1-d5: the address was kept only to deliver this SESSION_REVOKED; given up, it goes like a delivered one.
                            if (prepared.clearTokenAfter) app.db.tx { clearToken(item.deviceId, prepared.tokenHash, prepared.deviceEpoch) }
                        } else retry(item, next, result.code)
                    }
                    is PushResult.Terminal -> {
                        finish(item, "dead", result.code)
                        // A dead address goes whatever the session; a revocation clean-up only under the epoch it was read with.
                        if (result.tokenInvalid) app.db.tx { clearToken(item.deviceId, prepared.tokenHash) }
                        else if (prepared.clearTokenAfter) app.db.tx { clearToken(item.deviceId, prepared.tokenHash, prepared.deviceEpoch) }
                    }
                }
            }
        }
    }

    /** Exponential backoff with full jitter: 2s·2ⁿ capped at 10 minutes (PRD 6.4 큐). */
    fun backoff(attempt: Int): Duration {
        val base = 2_000L shl (attempt - 1).coerceIn(0, 12)
        val capped = minOf(base, 10.minutes.inWholeMilliseconds)
        return (capped / 2 + Random.nextLong(capped / 2 + 1)).milliseconds
    }

    /** Re-authorization right before sending: session/membership/consent epochs and TTL as they are NOW (PRD 6.2, 6.4). */
    fun Transaction.prepare(item: Claimed, now: Instant): Prepared {
        if (item.expiresAt != null && now >= item.expiresAt) return Prepared.Drop("EXPIRED")
        val eventRow = SyncEvents.selectAll().where { (SyncEvents.userId eq item.userId) and (SyncEvents.eventSeq eq item.eventSeq) }.singleOrNull()
            ?: return Prepared.Drop("EVENT_GONE")
        val event = SyncEventRow(eventRow)
        val user = Users.selectAll().where { Users.id eq item.userId }.singleOrNull() ?: return Prepared.Drop("ACCOUNT_INACTIVE")
        if (user[Users.deletionStatus] != "ACTIVE" && event.type != MessageType.SESSION_REVOKED) return Prepared.Drop("ACCOUNT_INACTIVE")
        val device = Devices.selectAll().where { Devices.id eq item.deviceId }.singleOrNull() ?: return Prepared.Drop("NOT_ROUTABLE")
        if (device[Devices.userId] != item.userId) return Prepared.Drop("NOT_ROUTABLE")
        val cipher = device[Devices.pushTokenCipher] ?: return Prepared.Drop("NO_TOKEN")
        val epoch: Long
        var clearAfter = false
        if (event.type == MessageType.SESSION_REVOKED) {
            epoch = item.sessionEpoch
            // The address was kept only to deliver this revocation: it goes afterwards unless the installation signed in again
            // since (a live session on the row — then it is that session's address, S1-d5 review M2).
            val signedInAgain = device[Devices.revokedAt] == null && sqlQuery(
                "SELECT 1 FROM sessions WHERE device_id = ? AND session_epoch = ? AND revoked_at IS NULL AND expires_at > ? LIMIT 1",
                item.deviceId, device[Devices.sessionEpoch], now,
            ) { true }.isNotEmpty()
            clearAfter = device[Devices.revokedAt] != null || (device[Devices.sessionEpoch] != item.sessionEpoch && !signedInAgain)
        } else {
            // G4: "your receiving was switched off" is the one message a now alarm-disabled device still gets (queued while enabled).
            val offNotice = !device[Devices.alarmEnabled] && event.type == MessageType.SYNC_FETCH_HINT && eventRow[SyncEvents.aggregateId] == item.deviceId &&
                runCatching { (ProtocolJson.tolerant.decodeFromString(MessagePayload.serializer(), eventRow[SyncEvents.payload]) as SyncFetchHint).reason }
                    .getOrNull() == SyncFetchReason.DEVICE_DISABLED
            if (device[Devices.revokedAt] != null || (!device[Devices.alarmEnabled] && !offNotice) || device[Devices.platform] != "ANDROID") return Prepared.Drop("NOT_ROUTABLE")
            if (device[Devices.sessionEpoch] != item.sessionEpoch) return Prepared.Drop("SESSION_STALE")
            val active = sqlQuery(
                "SELECT 1 FROM sessions WHERE device_id = ? AND session_epoch = ? AND account_epoch = ? AND revoked_at IS NULL AND expires_at > ? LIMIT 1",
                item.deviceId, item.sessionEpoch, user[Users.accountEpoch], now,
            ) { true }.isNotEmpty()
            if (!active) return Prepared.Drop("NO_ACTIVE_SESSION")
            epoch = item.sessionEpoch
            val group = event.groupId
            if (group != null) {
                val m = activeMembership(group, item.userId)
                if (!(m != null && m.epoch == event.membershipEpoch) && !event.closesMembership) return Prepared.Drop("MEMBERSHIP_STALE")
            }
            val effectId = item.effectId
            if (effectId != null) {
                val effect = Effects.selectAll().where { Effects.id eq effectId }.singleOrNull() ?: return Prepared.Drop("EFFECT_GONE")
                if (effect[Effects.status] !in setOf("PENDING", "APPLIED")) return Prepared.Drop("EFFECT_REVOKED")
                val type = ActionType.valueOf(effect[Effects.type])
                val part = loadParticipation(effect[Effects.alarmId], item.userId)
                if (part == null || !part.optedIn || !part.allows(type) || part.consentEpoch(type) != effect[Effects.targetConsentEpoch]) return Prepared.Drop("CONSENT_STALE")
            }
        }
        val envelope = event.envelope(item.deviceId, epoch)
        val delivery = PayloadBudget.forRecipient(envelope, event.seq)
        val downgraded = delivery is PayloadBudget.Delivery.Hint
        val priority = if (downgraded || envelope.channel != MessageChannel.COMMAND) Priority.NORMAL else item.priority
        val ttl = ((item.expiresAt ?: (now + 24.hours)) - now).coerceAtLeast(0.seconds)
        val token = runCatching { Crypto.decrypt(app.keys.pushToken, cipher) }.getOrNull() ?: return Prepared.Drop("TOKEN_UNREADABLE")
        return Prepared.Send(PushMessage(token, delivery.data, priority, ttl, event.type.name), delivery.bytes, downgraded, clearAfter,
            device[Devices.pushTokenHash]!!, device[Devices.sessionEpoch])
    }

    /** Completion only by the current lease owner; a lost lease means another worker took over (duplicates are idempotent on device). */
    private suspend fun finish(item: Claimed, status: String, code: String?, bytes: Int? = null, downgraded: Boolean = false) {
        val now = app.clock.now()
        val updated = app.db.tx {
            sqlUpdate(
                "UPDATE delivery_outbox SET status = ?, error_code = ?, sent_at = CASE WHEN ? = 'sent' THEN ? ELSE sent_at END, payload_bytes = COALESCE(?, payload_bytes), " +
                    "downgraded = ?, lease_owner = NULL, lease_until = NULL WHERE id = ? AND lease_owner = ? AND status = 'leased'",
                status, code, status, now, bytes, downgraded, item.id, workerId,
            )
        }
        if (updated == 1) when (status) { "sent" -> metrics.sent.incrementAndGet(); else -> metrics.dead.incrementAndGet() }
    }

    private suspend fun retry(item: Claimed, next: Instant, code: String) {
        app.db.tx {
            sqlUpdate("UPDATE delivery_outbox SET status = 'retry', next_attempt_at = ?, error_code = ?, lease_owner = NULL, lease_until = NULL WHERE id = ? AND lease_owner = ? AND status = 'leased'",
                next, code, item.id, workerId)
        }
        metrics.retried.incrementAndGet()
    }

    /** Clears [hash] from the row only if it still holds it (and, with [epoch], under that session epoch): never a newer address. */
    private fun Transaction.clearToken(deviceId: UUID, hash: String, epoch: Long? = null) {
        if (epoch == null) sqlUpdate("UPDATE devices SET push_token_cipher = NULL, push_token_hash = NULL WHERE id = ? AND push_token_hash = ?", deviceId, hash)
        else sqlUpdate("UPDATE devices SET push_token_cipher = NULL, push_token_hash = NULL WHERE id = ? AND push_token_hash = ? AND session_epoch = ?",
            deviceId, hash, epoch)
    }
}

/**
 * Dedicated LISTEN connection outside the pool (PRD 6.2: LISTEN 전용 연결 1개). On (re)connect it triggers a due-work
 * reconciliation and wakes every SSE stream; notifications are hints only.
 */
class Listener(
    private val jdbcUrl: String,
    private val user: String,
    private val password: String,
    private val onOutbox: () -> Unit,
    private val hub: SyncHub,
) {
    private val log = LoggerFactory.getLogger(Listener::class.java)
    @Volatile var connected = false
        private set
    /** Test seam: drop notifications to prove the backup poll recovers (PRD 9.1 NOTIFY 유실). */
    @Volatile var dropNotifications = false

    fun start(scope: CoroutineScope): Job = scope.launch(Dispatchers.IO) {
        var backoff = 1.seconds
        while (isActive) {
            try {
                DriverManager.getConnection(jdbcUrl, user, password).use { connection ->
                    connection.createStatement().use { it.execute("LISTEN alarm_outbox; LISTEN alarm_sync; LISTEN alarm_group; LISTEN alarm_user") }
                    connected = true
                    backoff = 1.seconds
                    onOutbox(); hub.wakeAll()
                    val pg = connection.unwrap(PGConnection::class.java)
                    while (isActive) {
                        val notifications = pg.getNotifications(1_000) ?: continue
                        if (dropNotifications) continue
                        for (n in notifications) when (n.name) {
                            "alarm_outbox" -> onOutbox()
                            "alarm_sync" -> n.parameter.toIntOrNull()?.let(hub::wakeUser)
                            "alarm_group" -> n.parameter.toIntOrNull()?.let(hub::wakeGroup)
                            "alarm_user" -> n.parameter.toIntOrNull()?.let(hub::wakeUserHint)
                        }
                    }
                }
            } catch (e: java.sql.SQLException) {
                connected = false
                log.warn("LISTEN connection lost ({}), reconnecting in {}", e.sqlState, backoff)
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(30.seconds)
            } finally {
                connected = false
            }
        }
    }
}
