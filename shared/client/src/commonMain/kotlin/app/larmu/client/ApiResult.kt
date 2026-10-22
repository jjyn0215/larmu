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
    ) : ApiResult<Nothing>

    companion object {
        /** A 2xx whose body this client could not read: treated as no answer (the same key repeats it, PRD 6.4 큐). */
        const val UNREADABLE_ANSWER = "UNREADABLE_ANSWER"
        /** A read that started before the last receive write of this client finished, discarded (M4 착수 조건 1). */
        const val STALE_READ = "STALE_READ"
        /** The answer is about another account than the signed-in one (S1-c: drop it; the session changed). */
        const val USER_MISMATCH = "USER_MISMATCH"
        /** A truncated plan page did not move forward. */
        const val PAGING_STALLED = "PAGING_STALLED"
        const val NO_ANSWER = "NO_ANSWER"
    }
}

fun <T> ApiResult<T>.valueOrNull(): T? = (this as? ApiResult.Ok)?.value

/** One HTTP exchange as the transport saw it; [status] null when there was no answer ([failure] says why). */
class Exchange(val status: Int?, val body: String, val headers: Headers?, val failure: String? = null) {
    val kind: ApiStatus.Kind get() = ApiStatus.of(status)
    val replayed: Boolean get() = headers?.get(IDEMPOTENCY_REPLAYED) == "true"
    val retryAfter: Duration? get() = headers?.get(HttpHeaders.RetryAfter)?.trim()?.toLongOrNull()?.takeIf { it >= 0 }?.seconds
    val error: ApiError? by lazy { if (status == null || status in 200..299) null else runCatching { ProtocolJson.tolerant.decodeFromString(ApiError.serializer(), body) }.getOrNull() }
    /** Short text for logs and the outbox row: the server code, the HTTP status or the transport failure. Never the body. */
    val message: String get() = failure ?: error?.code ?: "HTTP $status"

    fun failure(): ApiResult.Failure =
        ApiResult.Failure(status, kind, if (status == null) ApiResult.NO_ANSWER else error?.code ?: "HTTP_$status", error, retryAfter)

    companion object {
        const val IDEMPOTENCY_KEY = "Idempotency-Key"
        const val IDEMPOTENCY_REPLAYED = "Idempotency-Replayed"
    }
}

/**
 * The native session as the client needs it (Android, Desktop). The app owns sign-in (I1: Credential Manager → Firebase ID token
 * → `POST /devices`); the client only asks for the bearer token and, after a 401, for a fresh one.
 */
interface SessionAuth {
    /** `Authorization: Bearer` value of the current session, null while signed out (the request then goes without it). */
    fun sessionToken(): String?

    /** The signed-in account; answers about another account are dropped (ring-plan `userId`). Null: not checked. */
    fun userId(): String?

    /**
     * A request sent with [rejectedToken] got 401. Sign in again unless the session already changed since (concurrent 401s —
     * implementations coalesce them) and return true when [sessionToken] may be tried once more with the same Idempotency-Key.
     */
    suspend fun reauthenticate(rejectedToken: String): Boolean

    companion object {
        val NONE: SessionAuth = object : SessionAuth {
            override fun sessionToken(): String? = null
            override fun userId(): String? = null
            override suspend fun reauthenticate(rejectedToken: String) = false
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
