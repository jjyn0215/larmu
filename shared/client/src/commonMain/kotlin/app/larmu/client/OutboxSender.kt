package app.larmu.client

import app.larmu.shared.protocol.ApiStatus
import app.larmu.shared.protocol.DeviceDto
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.SharingDto
import io.ktor.http.HttpMethod
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** One queued row as the outbox hands it out. [revocation]: a consent revoke, receive off or sharing off (the store decides). */
data class OutboxEntry(
    val id: Long, val idempotencyKey: String, val kind: String, val aggregateId: String, val payload: String, val attempt: Long, val revocation: Boolean,
)

/**
 * The local outbox as the sender sees it (PRD 6.4 큐, design/final 철회 outbox). Android/Desktop back it with the shared/storage
 * ledger of the signed-in namespace (androidApp `LedgerOutboxStore`); the client never depends on storage.
 */
interface OutboxStore {
    /** Due rows, revocations first and the session revoke last (`LocalLedger.due`). */
    fun due(now: Instant, limit: Int): List<OutboxEntry>

    /** 2xx for an ordinary row; [answer] is the response body. */
    fun complete(entry: OutboxEntry, answer: String)

    /** The 2xx answer of a consent revoke, handed over with the row's end (M4 착수 조건 3, `LocalLedger.completeConsentRevoke`). */
    fun completeConsentRevoke(entry: OutboxEntry, answer: ParticipationDto)
    fun completeReceiveOff(entry: OutboxEntry, answer: DeviceDto)
    fun completeShareOff(entry: OutboxEntry, answer: SharingDto)

    /**
     * Any other outcome, status as it came ([status] null: no usable answer). The store ends the row only when
     * [ApiStatus.endsRow] says so — the sender never ends a row itself. Returns true if the row ended.
     */
    fun fail(entry: OutboxEntry, status: Int?, error: String, nextAttemptAt: Instant): Boolean

    /** Re-login or reconnect: open revocations become due now (M4 착수 조건 5, `LocalLedger.expediteRevocations`). */
    fun expediteRevocations(now: Instant)
}

/** Outbox kinds (the stored `kind` strings of shared/storage) mapped onto the server routes. */
object OutboxRoutes {
    data class Route(val method: HttpMethod, val path: String)

    /**
     * null: not sent by this version — ALARM_WRITE (the edit flow picks PATCH/DELETE and baseRevision, M4 A2) and kinds of a
     * newer app. Such rows are left untouched, so a revocation is never dropped (`OutboxRouting.keepWhenUnmapped`).
     */
    fun of(kind: String, aggregateId: String): Route? {
        val id = LarmuApi.seg(aggregateId)
        return when (kind) {
            "ACTION" -> Route(HttpMethod.Post, "/occurrences/$id/actions")
            "CONSENT_REVOKE" -> Route(HttpMethod.Post, "/alarms/$id/consents/revoke")
            "DEVICE_RECEIVE_OFF" -> Route(HttpMethod.Patch, "/devices/$id")
            "SHARE_OFF" -> Route(HttpMethod.Put, "/groups/$id/members/me/sharing")
            "IMPORT" -> Route(HttpMethod.Post, "/imports")
            "ACK" -> Route(HttpMethod.Post, "/sync/acks")
            "SESSION_REVOKE" -> Route(HttpMethod.Post, "/sessions/revoke")
            else -> null
        }
    }
}

/**
 * When a failed row is tried again (s1-verification 10.6 재시도 정책): exponential from 2 s, capped at 10 minutes for no answer,
 * 401, 408, 429 and 5xx (as the server's delivery worker) and at 6 hours for a refused revocation (400/409/422 — the same request
 * gets the same refusal until the app or the server changes). The delay is drawn from the upper half of the step, like the
 * server worker. A `Retry-After` is honoured up to the cap.
 */
object Backoff {
    val TRANSIENT_CAP: Duration = 10.minutes
    val REFUSED_CAP: Duration = 6.hours
    private val BASE = 2.seconds

    /** Delay before attempt number [attempt] (1 = the first retry). */
    fun delay(attempt: Long, cap: Duration, random: Random = Random.Default): Duration {
        val step = BASE.inWholeMilliseconds shl (attempt - 1).coerceIn(0, 24).toInt()
        val capped = minOf(step, cap.inWholeMilliseconds)
        return (capped / 2 + random.nextLong(capped / 2 + 1)).milliseconds
    }

    fun next(entry: OutboxEntry, status: Int?, retryAfter: Duration?, now: Instant, random: Random = Random.Default): Instant {
        val cap = if (ApiStatus.refused(entry.revocation, status)) REFUSED_CAP else TRANSIENT_CAP
        val delay = maxOf(delay(entry.attempt + 1, cap, random), retryAfter?.coerceAtMost(cap) ?: Duration.ZERO)
        return now + delay
    }
}

/**
 * Sends due outbox rows with their own Idempotency-Key (PRD 6.4 큐), revocations first. A 2xx ends the row together with what
 * the answer says: a revoke's participation, a receive-off's device, a sharing-off's sharing go to the ledger in the same
 * step (M4 착수 조건 3). Every other outcome goes to [OutboxStore.fail] with its status, which applies the shared rule
 * ([ApiStatus.endsRow]: a revocation ends only on 403/404/410). A pass stops at the first answer that will hit every
 * other row too (no answer, 401 after a failed re-auth, 408, 429, 5xx).
 */
class OutboxSender(
    private val api: LarmuApi,
    private val store: OutboxStore,
    private val clock: Clock = Clock.System,
    private val random: Random = Random.Default,
    private val batch: Int = 50,
) {
    /** [stopped]: why the pass ended before the queue did (rows not tried stay due); null when nothing due was left. */
    data class Report(val sent: Int, val failed: Int, val ended: Int, val skipped: Int, val stopped: ApiStatus.Kind?)

    /** Re-login or reconnect: open revocations first, now (design/final 로그아웃·재로그인), then everything due. */
    suspend fun resume(): Report {
        store.expediteRevocations(clock.now())
        return flush()
    }

    suspend fun flush(): Report {
        var sent = 0; var failed = 0; var ended = 0
        val skipped = mutableSetOf<Long>()
        while (true) {
            val rows = store.due(clock.now(), batch + skipped.size).filter { it.id !in skipped }
            if (rows.isEmpty()) return Report(sent, failed, ended, skipped.size, null)
            for (row in rows) {
                val route = OutboxRoutes.of(row.kind, row.aggregateId)
                if (route == null) { skipped += row.id; continue }
                val ex = api.exchange(route.method, route.path, row.payload, row.idempotencyKey)
                if (ex.kind == ApiStatus.Kind.OK && settle(row, ex.body)) { sent++; continue }
                // A 2xx whose body could not be read is no answer: the row stays and the same key fetches the same answer.
                val status = if (ex.kind == ApiStatus.Kind.OK) null else ex.status
                val reason = if (ex.kind == ApiStatus.Kind.OK) ApiResult.UNREADABLE_ANSWER else ex.message
                failed++
                if (store.fail(row, status, reason, Backoff.next(row, status, ex.retryAfter, clock.now(), random))) ended++
                val kind = ApiStatus.of(status)
                if (kind == ApiStatus.Kind.BACKOFF || kind == ApiStatus.Kind.REAUTH) return Report(sent, failed, ended, skipped.size, kind)
            }
        }
    }

    /** Hands a 2xx to the store; false if the answer of a revocation cannot be read or is about another target. */
    private fun settle(row: OutboxEntry, body: String): Boolean {
        val read = ProtocolJson.tolerant
        when (row.kind) {
            "CONSENT_REVOKE" -> {
                val answer = runCatching { read.decodeFromString(ParticipationDto.serializer(), body) }.getOrNull()?.takeIf { it.alarmId == row.aggregateId } ?: return false
                store.completeConsentRevoke(row, answer)
            }
            "DEVICE_RECEIVE_OFF" -> {
                val answer = runCatching { read.decodeFromString(DeviceDto.serializer(), body) }.getOrNull()?.takeIf { it.deviceId == row.aggregateId } ?: return false
                store.completeReceiveOff(row, answer)
            }
            "SHARE_OFF" -> {
                val answer = runCatching { read.decodeFromString(SharingDto.serializer(), body) }.getOrNull()?.takeIf { it.groupId == row.aggregateId } ?: return false
                store.completeShareOff(row, answer)
            }
            else -> store.complete(row, body)
        }
        return true
    }
}
