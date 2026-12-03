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
import io.ktor.server.response.respondTextWriter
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
        // A write to the client's own connection failed (ClientWriter): the client left mid-answer — debug, nothing to answer on it.
        exception<ClientGoneException> { call, e -> log.debug("client gone requestId={} {}", call.requestId, e.redacted(frames = 0)) }
        exception<Throwable> { call, e ->
            log.error("unhandled requestId={} {}", call.requestId, e.redacted())
            // An answer already under way (the event stream) cannot turn into a 500: answering again would only throw once more.
            if (!call.response.isCommitted) call.respondText(errorBody(call, "INTERNAL"), ContentType.Application.Json, HttpStatusCode.InternalServerError)
        }
        status(HttpStatusCode.NotFound) { call, status -> call.respondText(errorBody(call, "NOT_FOUND"), ContentType.Application.Json, status) }
        status(HttpStatusCode.MethodNotAllowed) { call, status -> call.respondText(errorBody(call, "METHOD_NOT_ALLOWED"), ContentType.Application.Json, status) }
    }
}

/**
 * The client went away while its streamed answer was written (a tab closed on the event stream, the network gone, the proxy's
 * idle cut): the ordinary end of a connection, not a server fault — StatusPages logs it at debug (web-check 2026-12-03: every
 * SSE disconnect was an ERROR “unhandled”). Only [ClientWriter] makes one, from the I/O failure of a write to the client's own
 * connection (Codex M5): a failure anywhere else — the database, a file, a call to another service, also inside a stream — stays
 * ERROR whatever its type or message. An IOException itself: StatusPages answers nothing on a broken stream, so Ktor passes the
 * failure on to the engine, whose own log keeps I/O failures at debug (anything else there is an ERROR with the message).
 */
class ClientGoneException(cause: java.io.IOException) : java.io.IOException("client gone", cause)

/** The call's response writer: its own I/O failures, and only those, are [ClientGoneException]. */
class ClientWriter(private val out: java.io.Writer) : java.io.Writer() {
    override fun write(cbuf: CharArray, off: Int, len: Int) = toClient { out.write(cbuf, off, len) }
    override fun write(str: String, off: Int, len: Int) = toClient { out.write(str, off, len) }
    override fun flush() = toClient { out.flush() }
    override fun close() = toClient { out.close() }

    private inline fun toClient(io: () -> Unit) {
        try { io() } catch (e: java.io.IOException) { throw ClientGoneException(e) }
    }
}

/** An answer streamed to the client (`GET /events`): [body] writes through a [ClientWriter] (Codex M5). */
suspend fun ApplicationCall.respondClientStream(contentType: ContentType, body: suspend java.io.Writer.() -> Unit) =
    respondTextWriter(contentType) { ClientWriter(this).body() }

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
