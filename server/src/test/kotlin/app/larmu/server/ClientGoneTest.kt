package app.larmu.server

import app.larmu.server.http.ClientGoneException
import app.larmu.server.http.ClientWriter
import app.larmu.server.http.installErrors
import app.larmu.server.http.respondClientStream
import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.ktor.http.ContentType
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.routing.Routing
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.util.cio.ChannelWriteException
import io.ktor.utils.io.ClosedWriteChannelException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import java.io.IOException
import java.io.Writer
import java.net.Socket
import java.net.SocketException
import java.nio.channels.ClosedChannelException
import java.sql.SQLException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * web-check 2026-12-03: a client that leaves while its streamed answer is written (a tab closed on `GET /events`) is not a server
 * fault — debug, never the ERROR every SSE disconnect used to leave. Codex M5: only a failed write to the client's own connection
 * says so ([ClientWriter] marks it where it happens); a failure on the server's side keeps ERROR whatever its type or words, also
 * inside a stream. On Ktor's Netty engine, as the server runs.
 */
class ClientGoneTest {
    private companion object {
        const val HTTP = "app.larmu.server.http"
        /** The engine's own log of a call that failed (Ktor's `logFailure`): ERROR, with the message, unless an I/O failure. */
        const val KTOR = "io.ktor.server.Application"
    }

    /** The logs of [names] at debug while a test runs; [events] is a snapshot safe to read from any thread. */
    private class Log(vararg names: String) : AutoCloseable {
        private val loggers = names.map { LoggerFactory.getLogger(it) as Logger }
        private val levels = loggers.map { it.level }
        private val appender = ListAppender<ILoggingEvent>().apply { start() }
        init { loggers.forEach { it.level = Level.DEBUG; it.addAppender(appender) } }
        // AppenderBase.doAppend holds the appender's lock while it adds.
        val events: List<ILoggingEvent> get() = synchronized(appender) { appender.list.toList() }
        fun of(logger: String) = events.filter { it.loggerName == logger }
        val errors get() = events.filter { it.level == Level.ERROR }
        val gone get() = of(HTTP).filter { it.level == Level.DEBUG && it.formattedMessage.startsWith("client gone") }
        val all get() = events.joinToString { "${it.loggerName} ${it.level} ${it.formattedMessage}" }
        override fun close() { loggers.forEachIndexed { i, logger -> logger.detachAppender(appender); logger.level = levels[i] } }
    }

    /** A Netty server on a free port with [routes] behind the app's StatusPages, stopped after [block]. */
    private fun netty(routes: Routing.() -> Unit, block: (port: Int) -> Unit) {
        val server = embeddedServer(Netty, port = 0, host = "127.0.0.1") { installErrors(); routing(routes) }.start(wait = false)
        try { block(runBlocking { server.engine.resolvedConnectors().first().port }) } finally { server.stop(0, 1_000) }
    }

    private fun waitFor(done: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000
        while (!done() && System.nanoTime() < deadline) Thread.sleep(20)
    }

    /**
     * A client leaving the stream as the proxy does when a tab closes (Caddy ends its connection to the server: FIN): Netty closes
     * the channel, the stream's next write fails there — debug in our log and in the engine's, no ERROR anywhere.
     */
    @Test fun aClientThatLeavesAStreamIsDebug() = Log(HTTP, KTOR).use { log ->
        netty({
            get("/stream") { call.respondClientStream(ContentType.Text.EventStream) { while (true) { write(": heartbeat\n\n"); flush(); delay(20) } } }
        }) { port ->
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 10_000
                socket.getOutputStream().apply { write("GET /stream HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray()); flush() }
                val seen = StringBuilder()
                val input = socket.getInputStream()
                while ("heartbeat" !in seen) seen.append(input.read().takeIf { it >= 0 }?.toChar() ?: error("the stream ended: $seen"))
                socket.shutdownOutput() // this end is done (FIN); the server closes its end, what it sent until then is read
                while (input.read() >= 0) Unit
            }
            // Ours first, then the engine's line for the same call (its start-up lines say nothing of it).
            waitFor { log.errors.isNotEmpty() || (log.gone.isNotEmpty() && log.of(KTOR).any { "/stream" in it.formattedMessage }) }
        }
        assertEquals(emptyList(), log.errors.map { "${it.loggerName} ${it.formattedMessage}" })
        assertEquals(1, log.gone.size, log.all)
        assertTrue("ClientGoneException" in log.gone.single().formattedMessage)
        assertTrue(log.of(KTOR).any { "/stream" in it.formattedMessage && it.level == Level.DEBUG }, "the engine keeps it at debug too: ${log.all}")
    }

    /**
     * Codex M5's control: failures on the server's side stay ERROR whatever they say — the database's or a file's I/O with the words
     * of a lost connection inside a stream, Ktor's channel exceptions thrown anywhere but a write to the client.
     */
    @Test fun aServerSideFailureStaysErrorWhateverItSays() = Log(HTTP).use { log ->
        netty({
            // The database's socket reset mid-stream (PostgreSQL's 08006): its own connection, not the client's.
            get("/db") {
                call.respondClientStream(ContentType.Text.EventStream) {
                    write("retry: 15000\n\n"); flush()
                    throw SQLException("An I/O error occurred while sending to the backend.", "08006", SocketException("Connection reset"))
                }
            }
            get("/file") { call.respondClientStream(ContentType.Text.EventStream) { throw IOException("Broken pipe") } }
            get("/channel") { throw ChannelWriteException("Cannot write to channel", ClosedWriteChannelException(IOException("Connection reset by peer"))) }
            get("/closed") { throw ClosedWriteChannelException(ClosedChannelException()) }
            get("/broken") { error("a real fault") }
        }) { port ->
            for (path in listOf("/db", "/file", "/channel", "/closed", "/broken")) {
                Socket("127.0.0.1", port).use { socket ->
                    socket.soTimeout = 5_000
                    socket.getOutputStream().apply { write("GET $path HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n".toByteArray()); flush() }
                    runCatching { socket.getInputStream().readBytes() } // to its end (a broken stream: wherever the server stops)
                }
            }
            waitFor { log.errors.size >= 5 }
        }
        assertEquals(5, log.errors.count { it.formattedMessage.startsWith("unhandled") }, log.all)
        assertEquals(emptyList(), log.gone.map { it.formattedMessage })
        assertTrue(log.errors.any { "sqlState=08006" in it.formattedMessage }, "the database's failure is kept as one, redacted")
    }

    /** Only the writer's own I/O failures are the client gone; anything else passes through as it was. */
    @Test fun clientWriterMarksOnlyItsOwnIoFailures() {
        val reset = IOException("Connection reset by peer")
        val failing = object : Writer() {
            override fun write(cbuf: CharArray, off: Int, len: Int) { throw reset }
            override fun flush() { throw ClosedWriteChannelException(reset) }
            override fun close() {}
        }
        assertSame(reset, assertFailsWith<ClientGoneException> { ClientWriter(failing).write("x") }.cause)
        assertTrue(assertFailsWith<ClientGoneException> { ClientWriter(failing).flush() }.cause is ClosedWriteChannelException)
        val faulty = object : Writer() {
            override fun write(cbuf: CharArray, off: Int, len: Int) { error("an encoder's fault") }
            override fun flush() {}
            override fun close() {}
        }
        assertFailsWith<IllegalStateException> { ClientWriter(faulty).write("x") }
    }
}
