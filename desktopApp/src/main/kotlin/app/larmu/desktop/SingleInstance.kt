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
 * has one writer.
 */
class SingleInstance private constructor(private val channel: FileChannel, private val lock: FileLock, private val server: ServerSocketChannel?) : AutoCloseable {
    @Volatile private var closed = false

    /** Calls [onShow] for each later start's request, on a daemon thread. */
    fun listen(onShow: () -> Unit) {
        val server = server ?: return
        Thread({
            while (!closed) {
                val client = try { server.accept() } catch (e: IOException) { if (closed) return@Thread else continue }
                client.use { c ->
                    val buffer = ByteBuffer.allocate(16)
                    runCatching { c.read(buffer) }
                    if (String(buffer.array(), 0, buffer.position()).trim() == SHOW) onShow()
                }
            }
        }, "larmu-instance").apply { isDaemon = true }.start()
    }

    override fun close() {
        closed = true
        runCatching { server?.close() }
        runCatching { lock.release() }
        runCatching { channel.close() }
    }

    companion object {
        const val SHOW = "show"

        /** The first instance (holding the lock), or null after asking the running one to show itself. */
        fun acquire(dir: Path): SingleInstance? {
            DesktopPaths.privateDir(dir)
            val lockFile = dir.resolve("larmu.lock")
            val socket = dir.resolve("larmu.sock")
            val channel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE)
            // Another process holding it: null; this JVM holding it (a second acquire in tests): OverlappingFileLockException.
            val lock = try { channel.tryLock() } catch (e: IOException) { null } catch (e: java.nio.channels.OverlappingFileLockException) { null }
            if (lock == null) {
                channel.close()
                signal(socket)
                return null
            }
            Files.deleteIfExists(socket) // left by a crash: the lock is ours, so the socket is too
            val server = runCatching {
                ServerSocketChannel.open(StandardProtocolFamily.UNIX).apply { bind(UnixDomainSocketAddress.of(socket)) }
            }.getOrNull()
            return SingleInstance(channel, lock, server)
        }

        private fun signal(socket: Path) {
            repeat(3) { attempt ->
                val sent = runCatching {
                    SocketChannel.open(UnixDomainSocketAddress.of(socket)).use { it.write(ByteBuffer.wrap(SHOW.toByteArray())) }
                }.isSuccess
                if (sent) return
                Thread.sleep(200L * (attempt + 1)) // the first one may be starting
            }
        }
    }
}
