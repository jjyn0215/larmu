package app.larmu.server

import app.larmu.server.http.clientGone
import app.larmu.server.http.installErrors
import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.ktor.client.request.get
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.ktor.util.cio.ChannelWriteException
import io.ktor.utils.io.ClosedWriteChannelException
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.channels.ClosedChannelException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * web-check 2026-12-03: a client that leaves while its answer is written (a tab closed on `GET /events`) is not a server fault —
 * StatusPages logs it at debug, never the ERROR “unhandled” every SSE disconnect used to leave. Codex M5: only when the connection
 * itself is the cause (a closed socket channel, “Broken pipe”, “Connection reset”); the same channel exceptions closed by a fault
 * on the server's side stay ERROR.
 */
class ClientGoneTest {
    private fun captured(block: () -> Unit): List<ILoggingEvent> {
        val logger = LoggerFactory.getLogger("app.larmu.server.http") as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        val level = logger.level
        logger.level = Level.DEBUG
        logger.addAppender(appender)
        try { block() } finally { logger.detachAppender(appender); logger.level = level }
        return appender.list.toList()
    }

    /** As Ktor's Netty engine reports a write the socket refused: the response channel cancelled with the write's failure. */
    private fun writeFailed(socket: Throwable) =
        ChannelWriteException("Cannot write to channel", ClosedWriteChannelException(ChannelWriteException("Write operation future failed", socket)))

    @Test fun aClientThatLeftIsDebugAFaultOnTheServerSideIsError() {
        val events = captured {
            testApplication {
                application {
                    installErrors()
                    routing {
                        get("/reset") { throw writeFailed(IOException("writevAddresses(..) failed: Connection reset by peer")) }
                        get("/pipe") { throw writeFailed(IOException("Broken pipe")) }
                        get("/closed") { throw ClosedWriteChannelException(ClosedChannelException()) }
                        // The same channel exceptions, closed by the server's own failure: a fault, ERROR.
                        get("/server-closed") { throw ClosedWriteChannelException(IllegalStateException("encoder failed: broken pipe in template")) }
                        get("/server-write") { throw ChannelWriteException("Cannot write to channel", IllegalStateException("serializer")) }
                        get("/closed-here") { throw ClosedWriteChannelException(null) }
                        get("/broken") { error("a real fault") }
                    }
                }
                for (path in listOf("/reset", "/pipe", "/closed", "/server-closed", "/server-write", "/closed-here", "/broken")) client.get(path)
            }
        }
        val errors = events.filter { it.level == Level.ERROR }
        assertEquals(4, errors.size, events.joinToString { "${it.level} ${it.formattedMessage}" })
        assertTrue(errors.all { it.formattedMessage.startsWith("unhandled") })
        assertEquals(3, events.count { it.level == Level.DEBUG && it.formattedMessage.startsWith("client gone") })
    }

    @Test fun onlyTheConnectionAsTheCauseIsAClientGone() {
        assertTrue(clientGone(writeFailed(ClosedChannelException())))
        assertTrue(clientGone(writeFailed(IOException("An established connection was aborted by the software in your host machine"))))
        // Ktor's wrappers carry the cause's message: words in a server-side cause's message do not count.
        assertFalse(clientGone(ClosedWriteChannelException(IllegalStateException("Connection reset by peer"))))
        assertFalse(clientGone(writeFailed(IOException("disk full"))))
        assertFalse(clientGone(ClosedWriteChannelException(null)))
        // Not a channel exception at all: never a client gone, whatever its cause.
        assertFalse(clientGone(IllegalStateException("x", ClosedChannelException())))
        assertFalse(clientGone(IOException("Broken pipe")))
    }
}
