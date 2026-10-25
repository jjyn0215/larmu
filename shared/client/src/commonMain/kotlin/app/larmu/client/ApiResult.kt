package app.larmu.client

import app.larmu.shared.protocol.ApiError
import app.larmu.shared.protocol.ApiStatus
import app.larmu.shared.protocol.HourCycle
import app.larmu.shared.protocol.ProtocolJson
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** What one API call came to. Every failure carries the shared reading of its answer ([ApiStatus.Kind]). */
sealed interface ApiResult<out T> {
    /** 2xx. [replayed]: the server answered from the Idempotency-Key receipt of an earlier identical request. */
    data class Ok<T>(val value: T, val status: Int, val replayed: Boolean = false) : ApiResult<T>

    /**
     * [status] null: no usable answer (offline, timeout, or a client-side check below). [code] is the server's
     * [ApiError.code] or one of the client codes ([UNREADABLE_ANSWER], [STALE_READ], [USER_MISMATCH], [PAGING_STALLED]).
     * [retryAfter]: the server's `Retry-After` (429/503), if any.
     */
    data class Failure(
        val status: Int?, val kind: ApiStatus.Kind, val code: String, val error: ApiError? = null, val retryAfter: Duration? = null,
    ) : ApiResult<Nothing> {
        /** S1-d5: 401 SESSION_REVOKED — the account ended this session on purpose; it was not renewed ([ApiStatus.revokedSession]). */
        val revokedSession: Boolean get() = ApiStatus.revokedSession(status, code)
        /** The server's [app.larmu.shared.protocol.SessionRevokeReason] of a [revokedSession], if it gave one. */
        val revokeReason: String? get() = if (revokedSession) error?.reason else null
    }

    companion object {
        /** A 2xx whose body this client could not read: treated as no answer (the same key repeats it, PRD 6.4 큐). */
        const val UNREADABLE_ANSWER = "UNREADABLE_ANSWER"
        /**
         * A device read kept losing to receive writes of this client and was discarded (M4 착수 조건 1). It comes as kind BACKOFF
         * with status null like no answer, but the device is online: show nothing as offline, just read again later.
         */
        const val STALE_READ = "STALE_READ"
        /** The answer is about another account than the signed-in one (S1-c: drop it; the session changed). */
        const val USER_MISMATCH = "USER_MISMATCH"
        /** A truncated plan page did not move forward. */
        const val PAGING_STALLED = "PAGING_STALLED"
        /**
         * The session is not (or after a 401 re-auth no longer) the account the request belongs to: nothing is sent with another
         * account's session (the server keys receipts by (user, Idempotency-Key), so it would be a new write for that account).
         */
        const val SESSION_OWNER_CHANGED = "SESSION_OWNER_CHANGED"
        const val NO_ANSWER = "NO_ANSWER"
    }
}

fun <T> ApiResult<T>.valueOrNull(): T? = (this as? ApiResult.Ok)?.value

/**
 * One HTTP exchange as the transport saw it; [status] null when there was no answer ([failure] says why). [ownerChanged]: the
 * session belonged to another account than expected — with status null nothing was sent, with 401 the re-auth signed in to
 * another account and the request was not repeated. Either way it reads as REAUTH.
 */
class Exchange(val status: Int?, val body: String, val headers: Headers?, val failure: String? = null, val ownerChanged: Boolean = false) {
    val kind: ApiStatus.Kind get() = if (ownerChanged) ApiStatus.Kind.REAUTH else ApiStatus.of(status)
    val replayed: Boolean get() = headers?.get(IDEMPOTENCY_REPLAYED) == "true"
    val retryAfter: Duration? get() = headers?.get(HttpHeaders.RetryAfter)?.trim()?.toLongOrNull()?.takeIf { it >= 0 }?.seconds
    val error: ApiError? by lazy { if (status == null || status in 200..299) null else runCatching { ProtocolJson.tolerant.decodeFromString(ApiError.serializer(), body) }.getOrNull() }
    /** S1-d5: 401 SESSION_REVOKED ([ApiStatus.revokedSession]): not renewed by the client, [revokeReason] says why. */
    val revokedSession: Boolean get() = !ownerChanged && ApiStatus.revokedSession(status, error?.code)
    val revokeReason: String? get() = if (revokedSession) error?.reason else null
    /** Short text for logs and the outbox row: the server code, the HTTP status or the transport failure. Never the body. */
    val message: String get() = if (ownerChanged) ApiResult.SESSION_OWNER_CHANGED else failure ?: error?.code ?: "HTTP $status"

    fun failure(): ApiResult.Failure = ApiResult.Failure(status, kind, when {
        ownerChanged -> ApiResult.SESSION_OWNER_CHANGED
        status == null -> ApiResult.NO_ANSWER
        else -> error?.code ?: "HTTP_$status"
    }, error, retryAfter)

    internal fun withOwnerChanged() = Exchange(status, body, headers, failure, ownerChanged = true)

    companion object {
        const val IDEMPOTENCY_KEY = "Idempotency-Key"
        const val IDEMPOTENCY_REPLAYED = "Idempotency-Replayed"
    }
}

/** The current session as one snapshot: its bearer token and the account it belongs to, read together. */
data class SessionCredentials(val token: String, val userId: String)

/**
 * The native session as the client needs it (Android, Desktop). The app owns sign-in (I1: Credential Manager → Firebase ID token
 * → `POST /devices`); the client only asks for the current session and, after a 401, for a fresh one. Token and account come as
 * one [SessionCredentials] so a request is never checked against one account and sent with another's token.
 */
interface SessionAuth {
    /** The current session, null while signed out (the request then goes without `Authorization`). */
    fun current(): SessionCredentials?

    /**
     * A request sent with [rejected] got 401. Sign in again unless the session already changed since (concurrent 401s —
     * implementations coalesce them) and return true when [current] may be tried once more with the same Idempotency-Key. The
     * client repeats only if [current] is still the same account ([ApiResult.SESSION_OWNER_CHANGED] otherwise).
     */
    suspend fun reauthenticate(rejected: SessionCredentials): Boolean

    /**
     * S1-d5: a request sent with [rejected] got 401 SESSION_REVOKED — the account ended that session on purpose ([reason] is a
     * [app.larmu.shared.protocol.SessionRevokeReason] or null). The client does not renew it; the request's own result is that
     * failure ([ApiResult.Failure.revokedSession]). Called once per such answer (concurrent requests may each call it); ignore it
     * when [current] is already another session. Default: nothing — the app ends the account here and tells the person why.
     */
    suspend fun sessionRevoked(rejected: SessionCredentials, reason: String?) {}

    companion object {
        val NONE: SessionAuth = object : SessionAuth {
            override fun current(): SessionCredentials? = null
            override suspend fun reauthenticate(rejected: SessionCredentials) = false
        }
    }
}

/** Display parameters of the projection reads (PRD 4 글로벌 형식); absent values fall back to the account preferences. */
data class ViewQuery(val displayZoneId: String? = null, val formatLocale: String? = null, val hourCycle: HourCycle? = null) {
    internal fun params(): List<Pair<String, String?>> =
        listOf("displayZoneId" to displayZoneId, "formatLocale" to formatLocale, "hourCycle" to hourCycle?.name)
}

/**
 * One key per logical write, made when the user starts it and reused on every retry of that write (PRD 7.2 Idempotency-Key):
 * a new key for a retry would apply the write twice. Outbox rows keep theirs in the row.
 */
@OptIn(ExperimentalUuidApi::class)
fun newIdempotencyKey(): String = Uuid.random().toString()

/** The server's accepted key shape (`server/service/Core.kt`). */
internal val IDEMPOTENCY_KEY_SHAPE = Regex("[A-Za-z0-9._:-]{8,128}")
