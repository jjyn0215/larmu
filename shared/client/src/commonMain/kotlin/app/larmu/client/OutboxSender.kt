package app.larmu.client

import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.DraftPolicy
import app.larmu.shared.protocol.AlarmCreate
import app.larmu.shared.protocol.AlarmUpdate
import app.larmu.shared.protocol.AlarmWrite
import app.larmu.shared.protocol.ApiStatus
import app.larmu.shared.protocol.BindingUpdate
import app.larmu.shared.protocol.ImportRequest
import app.larmu.shared.protocol.ImportResult
import app.larmu.shared.protocol.ParticipationUpdate
import app.larmu.shared.protocol.DeviceDto
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.SharingDto
import io.ktor.http.HttpMethod
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    /** The account these rows belong to: they go out only with that account's session, and answers must be about it. */
    val ownerUserId: String

    /** Due rows, revocations first and the session revoke last (`LocalLedger.due`). */
    fun due(now: Instant, limit: Int): List<OutboxEntry>

    /** 2xx for an ordinary row; [answer] is the response body. */
    fun complete(entry: OutboxEntry, answer: String)

    /** The 2xx answer of a consent revoke, handed over with the row's end (M4 착수 조건 3, `LocalLedger.completeConsentRevoke`). */
    fun completeConsentRevoke(entry: OutboxEntry, answer: ParticipationDto)
    fun completeReceiveOff(entry: OutboxEntry, answer: DeviceDto)
    fun completeShareOff(entry: OutboxEntry, answer: SharingDto)

    /**
     * A leave's (OPT_OUT, `PUT participation`) 2xx: [answer] is the participation after it — taken with the row's end, never a
     * bare one (I3 review 3: the alarm must not ring here again before its participation is known).
     */
    fun completeOptOut(entry: OutboxEntry, answer: ParticipationDto)

    /**
     * I3-5: an ALARM_WRITE's answer — its 2xx, or a refusal the shared draft rules end it with ([DraftPolicy.outcome]: a 409
     * REVISION_CONFLICT, a terminal 4xx). [body] as it came: the alarm or participation after it, or a 409's latest. True when the
     * row was settled; false (a 2xx that cannot be read, or is about another alarm) leaves it, and the same key fetches the same answer.
     */
    fun answerAlarmWrite(entry: OutboxEntry, status: Int, body: String): Boolean = false

    /**
     * I3-5: `POST /imports` answered — [answer] maps each local alarm to the account's (the same ID when the server kept it);
     * the store moves them with the row's end.
     */
    fun completeImport(entry: OutboxEntry, answer: ImportResult) = complete(entry, "")

    /**
     * Any other outcome, status as it came ([status] null: no usable answer). The store ends the row only when
     * [ApiStatus.endsRow] says so — the sender never ends a row itself. Returns true if the row ended.
     */
    fun fail(entry: OutboxEntry, status: Int?, error: String, nextAttemptAt: Instant): Boolean

    /** Re-login or reconnect: open revocations become due now (M4 착수 조건 5, `LocalLedger.expediteRevocations`). */
    fun expediteRevocations(now: Instant)

    /**
     * A row of a kind this version neither routes nor knows as a revocation: ended for good with [reason]. Never asked for a
     * row marked [OutboxEntry.revocation].
     */
    fun drop(entry: OutboxEntry, reason: String)
}

/** Outbox kinds (the stored `kind` strings of shared/storage) mapped onto the server routes. */
object OutboxRoutes {
    /** A request: [body] null sends none, [query] goes on the URL. */
    data class Route(val method: HttpMethod, val path: String, val query: List<Pair<String, String?>> = emptyList(), val body: String? = null)

    /** Known kinds this version does not send yet (kept). None since I3-5 sends ALARM_WRITE. */
    val NOT_YET: Set<String> = emptySet()

    /**
     * What [entry] sends: its kind's route with its payload as the body — an ALARM_WRITE's request is built from its payload
     * ([AlarmWrite]: create, change, delete on `baseRevision`, participation). Null when this version does not send it (an
     * unknown kind, an unreadable ALARM_WRITE).
     */
    fun request(entry: OutboxEntry): Route? =
        if (entry.kind == "ALARM_WRITE") alarmWrite(entry.payload) else of(entry.kind, entry.aggregateId)?.copy(body = entry.payload)

    private fun alarmWrite(payload: String): Route? {
        val w = runCatching { ProtocolJson.tolerant.decodeFromString(AlarmWrite.serializer(), payload) }.getOrNull() ?: return null
        val id = LarmuApi.seg(w.alarmId)
        val json = ProtocolJson.strict
        val content = w.content
        return when (w.op) {
            AlarmWrite.Op.CREATE -> Route(HttpMethod.Post, "/alarms",
                body = json.encodeToString(AlarmCreate.serializer(), AlarmCreate(AlarmScope.GROUP, w.groupId, content!!.title, content.schedule)))
            AlarmWrite.Op.UPDATE -> Route(HttpMethod.Patch, "/alarms/$id",
                body = json.encodeToString(AlarmUpdate.serializer(), AlarmUpdate(content!!.title, content.schedule, w.baseRevision)))
            AlarmWrite.Op.DELETE -> Route(HttpMethod.Delete, "/alarms/$id", query = listOf("baseRevision" to w.baseRevision.toString()))
            AlarmWrite.Op.PARTICIPATION -> Route(HttpMethod.Put, "/alarms/$id/participation",
                body = json.encodeToString(ParticipationUpdate.serializer(), w.participation!!))
            AlarmWrite.Op.BINDING -> Route(HttpMethod.Put, "/devices/${LarmuApi.seg(w.deviceId!!)}/alarm-bindings/$id",
                body = json.encodeToString(BindingUpdate.serializer(), BindingUpdate(w.enabled!!, w.baseRevision)))
        }
    }

    /**
     * null: not sent by this version — [NOT_YET] kinds (kept) and kinds it does not know. A row the store marks as a revocation
     * ([OutboxEntry.revocation], i.e. a `RevocationKind` this version knows) is kept even without a route
     * (`OutboxRouting.keepWhenUnmapped`); any other unknown kind is ended ([OutboxStore.drop]) — a kind this version does not know
     * cannot be recognised as a revocation either. Unknown kinds are not reachable today: `outbox.kind` has a CHECK constraint
     * listing this schema's nine kinds, so one could only appear after a downgrade to an older app (not possible on Android
     * without uninstalling, and an older app does not open a newer schema).
     */
    fun of(kind: String, aggregateId: String): Route? {
        val id = LarmuApi.seg(aggregateId)
        return when (kind) {
            "ACTION" -> Route(HttpMethod.Post, "/occurrences/$id/actions")
            "CONSENT_REVOKE" -> Route(HttpMethod.Post, "/alarms/$id/consents/revoke")
            "DEVICE_RECEIVE_OFF" -> Route(HttpMethod.Patch, "/devices/$id")
            "SHARE_OFF" -> Route(HttpMethod.Put, "/groups/$id/members/me/sharing")
            "OPT_OUT" -> Route(HttpMethod.Put, "/alarms/$id/participation")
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
 * step (M4 착수 조건 3; a receive-off inside [ReceiveReadFence.finishWrite], 조건 1). Every other outcome goes to
 * [OutboxStore.fail] with its status, which applies the shared rule ([ApiStatus.endsRow]: a revocation ends only on 403/404/410).
 * Rows go out only with the session of [OutboxStore.ownerUserId]; a pass stops when the session is another account's (nothing
 * sent, nothing recorded) and at the first answer that will hit every other row too (no answer, 401 after a failed re-auth, 408,
 * 429, 5xx). One pass at a time: [flush] and [resume] wait for a running pass — so one sender per app process (per signed-in
 * account's store, over the process's one [LarmuApi]); two senders would overlap again.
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

    private val running = Mutex()

    /** Re-login or reconnect: open revocations first, now (design/final 로그아웃·재로그인), then everything due. */
    suspend fun resume(): Report = running.withLock {
        store.expediteRevocations(clock.now())
        pass()
    }

    suspend fun flush(): Report = running.withLock { pass() }

    /**
     * [block] while no pass runs (none can start until it returns): a row is never changed while a pass may be sending it,
     * whatever the wall clock did (나만 on a held group action, PRD 6.4 개정 10). Null when no pass ended within [wait].
     */
    suspend fun <T> betweenPasses(wait: kotlin.time.Duration, block: () -> T): T? {
        kotlinx.coroutines.withTimeoutOrNull(wait) { running.lock() } ?: return null
        try {
            return block()
        } finally {
            running.unlock()
        }
    }

    private class Step(val sent: Boolean = false, val ended: Boolean = false, val stop: ApiStatus.Kind? = null, val attempted: Boolean = true)

    private suspend fun pass(): Report {
        var sent = 0; var failed = 0; var ended = 0
        val skipped = mutableSetOf<Long>()
        while (true) {
            val rows = store.due(clock.now(), batch + skipped.size).filter { it.id !in skipped }
            if (rows.isEmpty()) return Report(sent, failed, ended, skipped.size, null)
            for (row in rows) {
                val route = OutboxRoutes.request(row)
                if (route == null) {
                    if (row.revocation || row.kind in OutboxRoutes.NOT_YET) skipped += row.id
                    else { store.drop(row, if (row.kind == "ALARM_WRITE") "UNREADABLE_ALARM_WRITE" else "UNKNOWN_KIND ${row.kind}"); ended++ }
                    continue
                }
                var step = Step(attempted = false, stop = ApiStatus.Kind.BACKOFF)
                api.exchange(route.method, route.path, route.body, row.idempotencyKey, route.query, expectedUserId = store.ownerUserId) { ex -> step = record(row, ex) }
                if (step.sent) sent++ else if (step.attempted) failed++
                if (step.ended) ended++
                step.stop?.let { return Report(sent, failed, ended, skipped.size, it) }
            }
        }
    }

    /** What one answer does to its row; runs where the API client stores answers (under the fence for a receive-off). */
    private fun record(row: OutboxEntry, ex: Exchange): Step {
        // Another account's session (or none): nothing was sent; the row waits for its own account.
        if (ex.ownerChanged && ex.status == null) return Step(attempted = false, stop = ApiStatus.Kind.REAUTH)
        if (ex.kind == ApiStatus.Kind.OK && settle(row, ex.body)) return Step(sent = true)
        // I3-5: an account alarm write refused for good (409 REVISION_CONFLICT, a terminal 4xx) is settled with what the answer
        // says — a draft to compare, or one with its reason; anything to try again goes the usual way.
        if (row.kind == "ALARM_WRITE" && !ex.ownerChanged && ex.status != null && ex.kind != ApiStatus.Kind.OK) {
            val outcome = DraftPolicy.outcome(ex.status, ex.error?.code)
            if ((outcome == DraftPolicy.Outcome.Conflict || outcome is DraftPolicy.Outcome.Rejected) && store.answerAlarmWrite(row, ex.status, ex.body)) {
                return Step(ended = true)
            }
        }
        // A 2xx whose body could not be read (or is about another target or account) is no answer: the row stays and the same
        // key fetches the same answer. So is this key's first request still running — only this row's business: the others go on.
        val running = ex.status == 409 && ex.error?.code == ApiStatus.IDEMPOTENCY_IN_PROGRESS
        val status = if (ex.kind == ApiStatus.Kind.OK || running) null else ex.status
        val reason = if (ex.kind == ApiStatus.Kind.OK) ApiResult.UNREADABLE_ANSWER else ex.message
        val ended = store.fail(row, status, reason, Backoff.next(row, status, ex.retryAfter, clock.now(), random))
        val kind = if (ex.ownerChanged) ApiStatus.Kind.REAUTH else ApiStatus.of(status)
        return Step(ended = ended, stop = kind.takeIf { !running && (it == ApiStatus.Kind.BACKOFF || it == ApiStatus.Kind.REAUTH) })
    }

    /** Hands a 2xx to the store; false if the answer of a revocation or a leave cannot be read or is about another target or account. */
    private fun settle(row: OutboxEntry, body: String): Boolean {
        val read = ProtocolJson.tolerant
        when (row.kind) {
            "CONSENT_REVOKE" -> {
                val answer = runCatching { read.decodeFromString(ParticipationDto.serializer(), body) }.getOrNull()
                    ?.takeIf { it.alarmId == row.aggregateId && it.userId == store.ownerUserId } ?: return false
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
            "OPT_OUT" -> {
                val answer = runCatching { read.decodeFromString(ParticipationDto.serializer(), body) }.getOrNull()
                    ?.takeIf { it.alarmId == row.aggregateId && it.userId == store.ownerUserId } ?: return false
                store.completeOptOut(row, answer)
            }
            "ALARM_WRITE" -> return store.answerAlarmWrite(row, 200, body)
            "IMPORT" -> {
                val sent = runCatching { read.decodeFromString(ImportRequest.serializer(), row.payload) }.getOrNull()
                val answer = runCatching { read.decodeFromString(ImportResult.serializer(), body) }.getOrNull()?.takeIf { it.importId == sent?.importId } ?: return false
                store.completeImport(row, answer)
            }
            else -> store.complete(row, body)
        }
        return true
    }
}
