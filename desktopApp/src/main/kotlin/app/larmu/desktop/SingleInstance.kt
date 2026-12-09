package app.larmu.desktop

import java.io.IOException
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/**
 * One app per user (plan §2): the first holds `larmu.lock` and listens on `larmu.sock` in the runtime directory; a second start
 * (autostart and a manual start together) asks it to show its window and exits, so an alarm never rings twice and the ledger
 * has one writer. The request carries the second start's launch (its startup ID, [app.larmu.desktop.linux.X11Activation]), which
 * the window manager wants before it lets the first one's window come to the front.
 *
 * Wire format: `show` padded with newlines to [HEADER] bytes, then the startup ID if there is one. A 0.1.1 instance reads only
 * the first 16 bytes and trims them, so it still sees `show` from a newer start (an upgrade while the old one runs).
 */
class SingleInstance private constructor(private val channel: FileChannel, private val lock: FileLock, private val server: ServerSocketChannel?) : AutoCloseable {
    @Volatile private var closed = false

    /** Calls [onShow] with the later start's startup ID (null: none) for each request, on a daemon thread. */
    fun listen(onShow: (startupId: String?) -> Unit) {
        val server = server ?: return
        Thread({
            while (!closed) {
                val client = try { server.accept() } catch (e: IOException) { if (closed) return@Thread else continue }
                client.use { c -> read(c)?.let { request -> if (request.first == SHOW) onShow(request.second) } }
            }
        }, "larmu-instance").apply { isDaemon = true }.start()
    }

    /** The request (`show` and its startup ID), up to [MAX_REQUEST] bytes: the sender writes it at once and closes. */
    private fun read(c: SocketChannel): Pair<String, String?>? = runCatching {
        val buffer = ByteBuffer.allocate(MAX_REQUEST)
        while (buffer.hasRemaining() && c.read(buffer) >= 0) continue
        parse(String(buffer.array(), 0, buffer.position(), Charsets.US_ASCII))
    }.getOrNull()

    override fun close() {
        closed = true
        runCatching { server?.close() }
        runCatching { lock.release() }
        runCatching { channel.close() }
    }

    companion object {
        const val SHOW = "show"
        /** What a 0.1.1 instance reads of a request. */
        private const val HEADER = 16
        private const val MAX_REQUEST = 512

        /** A request: `show`, then [startupId] after the header. */
        internal fun request(startupId: String?): ByteArray = (SHOW.padEnd(HEADER, '\n') + (startupId ?: "")).toByteArray(Charsets.US_ASCII)

        internal fun parse(text: String): Pair<String, String?> =
            text.take(HEADER).trim() to app.larmu.desktop.linux.X11Activation.sanitize(text.drop(HEADER))

        /**
         * The first instance (holding the lock), or null after asking the running one to show itself, passing on [startupId]
         * (this start's launch).
         */
        fun acquire(dir: Path, startupId: String? = app.larmu.desktop.linux.X11Activation.fromEnvironment()): SingleInstance? {
            DesktopPaths.secureDir(dir)
            val lockFile = dir.resolve("larmu.lock")
            val socket = dir.resolve("larmu.sock")
            val channel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE)
            // Another process holding it: null; this JVM holding it (a second acquire in tests): OverlappingFileLockException.
            val lock = try { channel.tryLock() } catch (e: IOException) { null } catch (e: java.nio.channels.OverlappingFileLockException) { null }
            if (lock == null) {
                channel.close()
                signal(socket, startupId)
                return null
            }
            Files.deleteIfExists(socket) // left by a crash: the lock is ours, so the socket is too
            val server = runCatching {
                ServerSocketChannel.open(StandardProtocolFamily.UNIX).apply { bind(UnixDomainSocketAddress.of(socket)) }
            }.getOrNull()
            return SingleInstance(channel, lock, server)
        }

        private fun signal(socket: Path, startupId: String?) {
            val request = request(app.larmu.desktop.linux.X11Activation.sanitize(startupId))
            repeat(3) { attempt ->
                val sent = runCatching {
                    SocketChannel.open(UnixDomainSocketAddress.of(socket)).use { it.write(ByteBuffer.wrap(request)) }
                }.isSuccess
                if (sent) return
                Thread.sleep(200L * (attempt + 1)) // the first one may be starting
            }
        }
    }
}
