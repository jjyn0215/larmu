package app.larmu.client

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** M10 L9: the event-stream parser and `GET /events` as the desktop reads it. */
class EventStreamTest {
    @Test fun parserFollowsTheEventStreamFormat() {
        val p = SseParser()
        val got = mutableListOf<SseParser.Message>()
        """
            retry: 15000

            : heartbeat

            id: 41
            event: envelope
            data: {"a":1}

            event: session-revoked
            data: {"reason":
            data: "DEVICE_REMOVED"}

            data: plain

        """.trimIndent().lines().forEach { line -> p.line(line)?.let { got += it } }
        assertEquals(15000L, p.retryMs)
        assertEquals(SseParser.Message("envelope", """{"a":1}""", "41"), got[0])
        assertEquals(SseParser.Message("session-revoked", "{\"reason\":\n\"DEVICE_REMOVED\"}", "41"), got[1], "data lines join; the last ID stays")
        assertEquals("message", got[2].event)
        assertEquals(3, got.size)
    }

    private fun stream(status: Int, body: String, seen: MutableList<Map<String, String?>> = mutableListOf()) = EventStream(HttpClient(MockEngine { req ->
        seen += mapOf("auth" to req.headers[HttpHeaders.Authorization], "last" to req.headers["Last-Event-ID"], "cursor" to req.url.parameters["cursor"], "path" to req.url.encodedPath)
        respond(ByteReadChannel(body), HttpStatusCode.fromValue(status), headersOf(HttpHeaders.ContentType, if (status == 200) "text/event-stream" else "application/json"))
    }), BASE, StaticAuth())

    @Test fun eventsAreReportedAndTheCursorSent() = runTest {
        val seen = mutableListOf<Map<String, String?>>()
        val events = mutableListOf<EventStream.Event>()
        val end = stream(200, "retry: 15000\n\nid: 42\nevent: envelope\ndata: {}\n\n: heartbeat\n\nevent: user\ndata: {\"kind\":\"DEVICES\"}\n\nevent: session-revoked\ndata: {\"reason\":\"SIGNED_OUT\"}\n\n", seen)
            .stream(41) { events += it }
        assertEquals(EventStream.End.Closed, end)
        assertEquals(listOf(EventStream.Event.Envelope(42), EventStream.Event.Hint("user", "DEVICES"), EventStream.Event.Revoked("SIGNED_OUT")), events)
        assertEquals(mapOf("auth" to "Bearer s1", "last" to "41", "cursor" to "41", "path" to "/api/v1/events"), seen.single())
    }

    @Test fun aRefusedStreamSaysWhy() = runTest {
        assertEquals(EventStream.End.Refused(429, "SSE_LIMIT"),
            stream(429, """{"code":"SSE_LIMIT","messageKey":"x","requestId":"r"}""").stream(1) {})
        assertEquals(EventStream.End.Refused(410, "FULL_SYNC_REQUIRED"),
            stream(410, """{"code":"FULL_SYNC_REQUIRED","messageKey":"x","requestId":"r"}""").stream(1) {})
        assertEquals(EventStream.End.NoSession, EventStream(HttpClient(MockEngine { respond("") }), BASE, StaticAuth(token = null)).stream(1) {})
        assertNull(SseParser().line(": only a comment"))
    }
}
