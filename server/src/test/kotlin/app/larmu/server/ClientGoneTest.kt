package app.larmu.server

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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * web-check 2026-12-03: a client that leaves while its answer is written (a tab closed on `GET /events`) is not a server fault —
 * StatusPages logs it at debug, never the ERROR “unhandled” every SSE disconnect used to leave; a real failure still is ERROR.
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

    @Test fun aClientThatLeftIsDebugNotError() {
        val events = captured {
            testApplication {
                application {
                    installErrors()
                    routing {
                        get("/gone") { throw ChannelWriteException("Cannot write to channel", ClosedWriteChannelException(null)) }
                        get("/closed") { throw ClosedWriteChannelException(null) }
                        get("/broken") { error("a real fault") }
                    }
                }
                client.get("/gone"); client.get("/closed"); client.get("/broken")
            }
        }
        val errors = events.filter { it.level == Level.ERROR }
        assertEquals(1, errors.size, events.joinToString { "${it.level} ${it.formattedMessage}" })
        assertTrue(errors.single().formattedMessage.contains("IllegalStateException"))
        assertEquals(2, events.count { it.level == Level.DEBUG && it.formattedMessage.startsWith("client gone") })
    }
}
