package app.larmu.client

import app.larmu.shared.protocol.ApiError
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.SseEvents
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Server-sent events, line by line (the WHATWG event-stream format): `event:`, `data:` (joined with newlines), `id:` and
 * `retry:` build an event that a blank line dispatches; `:` lines are comments (the server's heartbeat).
 */
class SseParser {
    data class Message(val event: String, val data: String, val id: String?)

    private var event = ""
    private val data = StringBuilder()
    private var id: String? = null
    private var hasData = false

    /** The reconnection time the server asked for, ms. */
    var retryMs: Long? = null
        private set

    /** The last event ID the stream set (kept across events, as the spec says). */
    var lastId: String? = null
        private set

    /** Feeds one line (without its line ending); returns the event a blank line completes. */
    fun line(line: String): Message? {
        if (line.isEmpty()) {
            val done = if (hasData || event.isNotEmpty()) Message(event.ifEmpty { "message" }, data.toString(), id ?: lastId) else null
            event = ""; data.clear(); hasData = false; id = null
            return done
        }
        if (line.startsWith(":")) return null
        val field = line.substringBefore(':')
        val value = if (':' in line) line.substringAfter(':').removePrefix(" ") else ""
        when (field) {
            "event" -> event = value
            "data" -> { if (hasData) data.append('\n'); data.append(value); hasData = true }
            "id" -> if ('\u0000' !in value) { id = value; lastId = value }
            "retry" -> value.toLongOrNull()?.let { retryMs = it }
        }
        return null
    }
}

/**
 * `GET /events` (M10 L9): the signed-in account's live stream for the desktop app, which has no FCM. Bearer-authenticated like the
 * REST client; a refused stream ends with its status and error code, and the caller lets the REST client deal with a 401 (renewal or
 * the session's end, [SessionAuth]) and a 410 (a snapshot) before connecting again. Nothing heard for [silenceMs] (the server's
 * heartbeat is every 15 s) ends the stream so the caller reconnects.
 */
class EventStream(private val http: HttpClient, baseUrl: String, private val auth: SessionAuth, private val silenceMs: Long = 45_000) {
    private val url = baseUrl.trimEnd('/') + "/events"

    sealed interface Event {
        /** An event of the account's log ([id]: its sequence). The caller reads the log from its cursor (it applies and ACKs). */
        data class Envelope(val id: Long?) : Event
        /** A hint without a log event: a group's status or the device list changed. */
        data class Hint(val name: String, val kind: String?) : Event
        /** The server ended this session (S1-d5) and closes the stream. */
        data class Revoked(val reason: String?) : Event
    }

    sealed interface End {
        /** The server or the network closed it, or it fell silent: connect again. */
        data object Closed : End
        data object NoSession : End
        /** Not opened: [status] (401, 410 FULL_SYNC_REQUIRED, 429 SSE_LIMIT…) with the error code. */
        data class Refused(val status: Int, val code: String?) : End
        /** Could not connect at all (offline). */
        data object Failed : End
    }

    /** Streams from [cursor] (the events after it) until it ends; [onOpen] once it is open. */
    suspend fun stream(cursor: Long?, onOpen: suspend () -> Unit = {}, onEvent: suspend (Event) -> Unit): End {
        val session = auth.current() ?: return End.NoSession
        return try {
            http.prepareGet(url) {
                header(HttpHeaders.Authorization, "Bearer ${session.token}")
                header(HttpHeaders.Accept, "text/event-stream")
                header(HttpHeaders.CacheControl, "no-store")
                cursor?.let { header("Last-Event-ID", it.toString()); parameter("cursor", it.toString()) }
                timeout { requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS; socketTimeoutMillis = silenceMs }
            }.execute { response ->
                if (response.status.value != 200) {
                    val code = runCatching { ProtocolJson.tolerant.decodeFromString(ApiError.serializer(), response.bodyAsText()).code }.getOrNull()
                    return@execute End.Refused(response.status.value, code)
                }
                onOpen()
                val channel = response.bodyAsChannel()
                val parser = SseParser()
                while (true) {
                    val line = channel.readUTF8Line() ?: break
                    val message = parser.line(line) ?: continue
                    when (message.event) {
                        SseEvents.ENVELOPE -> onEvent(Event.Envelope(message.id?.toLongOrNull()))
                        SseEvents.SESSION_REVOKED -> {
                            val reason = runCatching { ProtocolJson.tolerant.parseToJsonElement(message.data).jsonObject["reason"]?.jsonPrimitive?.content }.getOrNull()
                            onEvent(Event.Revoked(reason))
                        }
                        SseEvents.GROUP, SseEvents.USER -> {
                            val kind = runCatching { ProtocolJson.tolerant.parseToJsonElement(message.data).jsonObject["kind"]?.jsonPrimitive?.content }.getOrNull()
                            onEvent(Event.Hint(message.event, kind))
                        }
                    }
                }
                End.Closed
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            End.Failed
        }
    }
}
