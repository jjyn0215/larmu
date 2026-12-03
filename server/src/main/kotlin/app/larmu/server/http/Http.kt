package app.larmu.server.http

import app.larmu.shared.protocol.AlarmDto
import app.larmu.shared.protocol.ApiError
import app.larmu.shared.protocol.DeviceDto
import app.larmu.shared.protocol.OwnStateDto
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.ProtocolJson
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createApplicationPlugin
import io.ktor.server.application.install
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.util.AttributeKey
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.serializer
import org.slf4j.LoggerFactory
import java.util.UUID

/**
 * Typed API failure → `{code,messageKey,requestId,currentRevision?}` (PRD 7.2 오류). Never carries stack/secret text.
 * A 409 may carry the caller's own latest view ([latestAlarm]/[participation], G2) so the client compares without a refetch.
 * S1-d: [reason] of a 401 SESSION_REVOKED, [activeRingers] of a 422 RINGER_LIMIT_EXCEEDED.
 */
class ApiException(
    val status: HttpStatusCode,
    val code: String,
    val currentRevision: Long? = null,
    val memberState: OwnStateDto? = null,
    val latestAlarm: AlarmDto? = null,
    val participation: ParticipationDto? = null,
    val reason: String? = null,
    val activeRingers: List<DeviceDto>? = null,
) : RuntimeException(code, null, false, false)

fun badRequest(code: String = "BAD_REQUEST"): Nothing = throw ApiException(HttpStatusCode.BadRequest, code)
fun unauthorized(code: String = "UNAUTHENTICATED"): Nothing = throw ApiException(HttpStatusCode.Unauthorized, code)
fun forbidden(code: String = "FORBIDDEN"): Nothing = throw ApiException(HttpStatusCode.Forbidden, code)
fun notFound(code: String = "NOT_FOUND"): Nothing = throw ApiException(HttpStatusCode.NotFound, code)
fun conflict(code: String, currentRevision: Long? = null, state: OwnStateDto? = null, latestAlarm: AlarmDto? = null,
             participation: ParticipationDto? = null): Nothing =
    throw ApiException(HttpStatusCode.Conflict, code, currentRevision, state, latestAlarm, participation)
fun gone(code: String): Nothing = throw ApiException(HttpStatusCode.Gone, code)
fun policy(code: String): Nothing = throw ApiException(HttpStatusCode.UnprocessableEntity, code)
fun tooMany(code: String = "RATE_LIMITED"): Nothing = throw ApiException(HttpStatusCode.TooManyRequests, code)
fun unavailable(code: String): Nothing = throw ApiException(HttpStatusCode.ServiceUnavailable, code)

private val RequestIdKey = AttributeKey<String>("requestId")
val ApplicationCall.requestId: String get() = attributes.getOrNull(RequestIdKey) ?: "-"

private val log = LoggerFactory.getLogger("app.larmu.server.http")

/** Per-request ID (response header + error body); client-supplied IDs are not trusted. */
val RequestIdPlugin = createApplicationPlugin("RequestId") {
    onCall { call ->
        val id = UUID.randomUUID().toString()
        call.attributes.put(RequestIdKey, id)
        call.response.header("X-Request-Id", id)
        call.response.header("Cache-Control", "no-store")
        call.response.header("X-Content-Type-Options", "nosniff")
    }
}

fun errorBody(call: ApplicationCall, code: String, currentRevision: Long? = null, state: OwnStateDto? = null, latestAlarm: AlarmDto? = null,
              participation: ParticipationDto? = null, reason: String? = null, activeRingers: List<DeviceDto>? = null): String =
    ProtocolJson.strict.encodeToString(ApiError.serializer(),
        ApiError(code, "error.${code.lowercase()}", call.requestId, currentRevision, state, latestAlarm, participation, reason, activeRingers))

/** [onDenied] records security-relevant refusals (403/429) in their own transaction: the request's own one rolls back. */
fun Application.installErrors(onDenied: suspend (ApplicationCall, ApiException) -> Unit = { _, _ -> }) {
    install(RequestIdPlugin)
    install(StatusPages) {
        exception<ApiException> { call, e ->
            if (e.status == HttpStatusCode.Forbidden || e.status == HttpStatusCode.TooManyRequests) runCatching { onDenied(call, e) }
            call.respondText(errorBody(call, e.code, e.currentRevision, e.memberState, e.latestAlarm, e.participation, e.reason, e.activeRingers),
                ContentType.Application.Json, e.status)
        }
        // Strict decoding (unknown keys such as targetUserIds/ownerId/role), malformed JSON and domain `require` failures.
        exception<SerializationException> { call, _ -> call.respondText(errorBody(call, "INVALID_REQUEST"), ContentType.Application.Json, HttpStatusCode.BadRequest) }
        exception<BadRequestException> { call, _ -> call.respondText(errorBody(call, "INVALID_REQUEST"), ContentType.Application.Json, HttpStatusCode.BadRequest) }
        exception<IllegalArgumentException> { call, _ -> call.respondText(errorBody(call, "INVALID_REQUEST"), ContentType.Application.Json, HttpStatusCode.BadRequest) }
        exception<Throwable> { call, e ->
            // The client went away while its answer was being written (a tab closed on the event stream, the network gone, the
            // proxy's idle cut): the ordinary end of a connection, not a server fault — debug, and nothing can be answered on it
            // (web-check 2026-12-03: every SSE disconnect was an ERROR “unhandled” ChannelWriteException). Only when the
            // connection itself is the cause (Codex M5): the same channel exceptions with a cause on the server's side stay ERROR.
            if (clientGone(e)) {
                log.debug("client gone requestId={} type={} cause={}", call.requestId, e::class.qualifiedName, rootCause(e)::class.qualifiedName)
                return@exception
            }
            log.error("unhandled requestId={} {}", call.requestId, e.redacted())
            call.respondText(errorBody(call, "INTERNAL"), ContentType.Application.Json, HttpStatusCode.InternalServerError)
        }
        status(HttpStatusCode.NotFound) { call, status -> call.respondText(errorBody(call, "NOT_FOUND"), ContentType.Application.Json, status) }
        status(HttpStatusCode.MethodNotAllowed) { call, status -> call.respondText(errorBody(call, "METHOD_NOT_ALLOWED"), ContentType.Application.Json, status) }
    }
}

/** What the socket says when the other end has gone (Linux, macOS, Windows wording; Netty's native transport adds a prefix). */
private val GONE_WORDS = listOf("broken pipe", "connection reset", "connection abort", "connection was aborted", "forcibly closed")

/**
 * Whether [e] is the client gone while its call's channel was written or read: a Ktor channel exception
 * ([io.ktor.util.cio.ChannelIOException], [io.ktor.utils.io.ClosedByteChannelException]) whose causes reach the connection
 * itself — a closed socket channel ([java.nio.channels.ClosedChannelException], Netty's included) or the socket's own
 * “Broken pipe” / “Connection reset”. The same exception types closed by anything else (a failure on the server's side, a write
 * after the server closed the channel itself) are not (Codex M5). Ktor's wrappers carry their cause's message, so only the
 * socket's own exception is read for those words.
 */
fun clientGone(e: Throwable): Boolean {
    if (e !is io.ktor.util.cio.ChannelIOException && e !is io.ktor.utils.io.ClosedByteChannelException) return false
    return causes(e).any { c ->
        c is java.nio.channels.ClosedChannelException ||
            (c is java.io.IOException && c !is io.ktor.util.cio.ChannelIOException && c !is io.ktor.utils.io.ClosedByteChannelException &&
                c.message.orEmpty().lowercase().let { m -> GONE_WORDS.any { it in m } })
    }
}

private fun causes(e: Throwable): Sequence<Throwable> = generateSequence(e) { it.cause?.takeIf { c -> c !== it } }.take(16)

private fun rootCause(e: Throwable): Throwable = causes(e).last()

/**
 * What the logs keep of an unexpected failure: the types, SQL states and code locations of its cause chain, never a message. A
 * message can carry request content (a SQL statement's values, a title, a token), and the logs hold no personal data (privacy
 * policy 4, docs/legal). The library that ran the statement does not log it either (logback.xml, `Exposed` off).
 */
fun Throwable.redacted(frames: Int = 12): String {
    val chain = generateSequence(this) { t -> t.cause?.takeIf { it !== t } }.take(5).toList()
    return chain.joinToString(" <- ") { t ->
        val state = (t as? java.sql.SQLException)?.sqlState?.takeIf { Regex("[0-9A-Z]{5}").matches(it) }?.let { " sqlState=$it" } ?: ""
        t::class.qualifiedName + state + t.stackTrace.take(frames).joinToString("") { " at ${it.className}.${it.methodName}:${it.lineNumber}" }
    }
}

const val MAX_BODY_CHARS = 128 * 1024

/** Requests are decoded with the strict parser: unknown keys are a 400 (PRD 7.2, M1 호환 규칙). */
suspend fun ApplicationCall.receiveBody(): String {
    // Refuse oversized bodies before buffering them (declared length), then re-check what was actually read.
    val declared = request.headers[io.ktor.http.HttpHeaders.ContentLength]?.toLongOrNull()
    if (declared != null && declared > MAX_BODY_CHARS) throw ApiException(HttpStatusCode.PayloadTooLarge, "BODY_TOO_LARGE")
    val text = receiveText()
    if (text.length > MAX_BODY_CHARS) throw ApiException(HttpStatusCode.PayloadTooLarge, "BODY_TOO_LARGE")
    return text
}

fun <T> decodeStrict(serializer: KSerializer<T>, text: String): T = ProtocolJson.strict.decodeFromString(serializer, text)

inline fun <reified T> decodeStrict(text: String): T = decodeStrict(serializer<T>(), text)

fun <T> encode(serializer: KSerializer<T>, value: T): String = ProtocolJson.strict.encodeToString(serializer, value)

inline fun <reified T> encode(value: T): String = encode(serializer<T>(), value)

suspend inline fun <reified T> ApplicationCall.respondJson(value: T, status: HttpStatusCode = HttpStatusCode.OK) =
    respondText(encode(value), ContentType.Application.Json, status)

suspend fun ApplicationCall.respondRaw(body: String, status: HttpStatusCode) = respondText(body, ContentType.Application.Json, status)

fun parseUuid(text: String?): UUID {
    val value = text ?: notFound()
    if (value.length != 36) notFound()
    return runCatching { UUID.fromString(value) }.getOrNull()?.takeIf { it.toString() == value.lowercase() } ?: notFound()
}

fun parseDecimal(text: String?, code: String = "INVALID_CURSOR"): Long =
    text?.takeIf { Regex("0|[1-9][0-9]{0,18}").matches(it) }?.toLongOrNull() ?: badRequest(code)
