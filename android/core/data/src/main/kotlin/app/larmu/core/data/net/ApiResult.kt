package app.larmu.core.data.net

import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import retrofit2.Response

/**
 * One answer of the server, judged in one place: [Ok], an HTTP [Failure] with the error body's code (and, with 401
 * SESSION_REVOKED, its reason), or [Failure] without a status — no connection, a timeout, an answer this app cannot read.
 */
sealed interface ApiResult<out T> {
    data class Ok<T>(val value: T) : ApiResult<T>

    data class Failure(val status: Int?, val code: String, val reason: String? = null) : ApiResult<Nothing> {
        /** 401 SESSION_REVOKED: the session was ended on purpose (signed out elsewhere, device removed, account deleted). */
        val revoked: Boolean get() = status == 401 && code == SESSION_REVOKED

        /**
         * Any other 401 the server explained: the token is unknown or expired — a renewal may help. Not a 401 whose body did
         * not read ([UNREADABLE], only with strict error bodies, the contract tests): that answer is the finding, never renewed
         * past.
         */
        val unauthenticated: Boolean get() = status == 401 && !revoked && code != UNREADABLE

        /** Worth asking again later: no answer, 429 or 5xx. */
        val transient: Boolean get() = status == null || status == 429 || status >= 500
    }

    companion object {
        const val SESSION_REVOKED = "SESSION_REVOKED"
        const val NO_CONNECTION = "NO_CONNECTION"
        const val UNREADABLE = "UNREADABLE_RESPONSE"
    }
}

/**
 * Runs one Retrofit call and judges its answer; a coroutine's cancellation passes through. [errors] reads an error body: the
 * app's lenient [ApiJson.app] (a member the server adds later is ignored; a body that is not the server's shape, a proxy's
 * page say, is `HTTP_<status>`), or [ApiJson.strict] in the contract tests (anything but exactly the shape this app models is
 * [ApiResult.UNREADABLE]).
 */
suspend fun <T : Any> apiCall(errors: Json = ApiJson.app, block: suspend () -> Response<T>): ApiResult<T> = try {
    val response = block()
    if (response.isSuccessful) {
        response.body()?.let { ApiResult.Ok(it) } ?: ApiResult.Failure(response.code(), ApiResult.UNREADABLE)
    } else {
        failureOf(response, errors)
    }
} catch (e: CancellationException) {
    throw e
} catch (e: SerializationException) {
    ApiResult.Failure(null, ApiResult.UNREADABLE)
} catch (e: IllegalArgumentException) {
    ApiResult.Failure(null, ApiResult.UNREADABLE) // kotlinx's MissingFieldException and friends
} catch (e: IOException) {
    ApiResult.Failure(null, ApiResult.NO_CONNECTION)
}

/** [apiCall] for an answer without a body (204): Ok(Unit). */
suspend fun apiCallNoBody(errors: Json = ApiJson.app, block: suspend () -> Response<Unit>): ApiResult<Unit> = try {
    val response = block()
    if (response.isSuccessful) ApiResult.Ok(Unit) else failureOf(response, errors)
} catch (e: CancellationException) {
    throw e
} catch (e: IOException) {
    ApiResult.Failure(null, ApiResult.NO_CONNECTION)
}

private fun failureOf(response: Response<*>, errors: Json): ApiResult.Failure {
    val text = runCatching { response.errorBody()?.string() }.getOrNull()
    val body = text?.let { runCatching { errors.decodeFromString(ApiErrorBody.serializer(), it) }.getOrNull() }
    val unread = if (errors.configuration.ignoreUnknownKeys) "HTTP_${response.code()}" else ApiResult.UNREADABLE
    return ApiResult.Failure(response.code(), body?.code ?: unread, body?.reason)
}
