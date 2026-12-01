package app.larmu.desktop.linux

import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/** A private `dbus-daemon --session` for adapter tests (plan §8 D-Bus): its address, stopped by [close]. */
class PrivateBus : AutoCloseable {
    private val process: Process = ProcessBuilder("dbus-daemon", "--session", "--print-address", "--nofork", "--nopidfile")
        .redirectError(ProcessBuilder.Redirect.DISCARD).start()
    val address: String = BufferedReader(InputStreamReader(process.inputStream)).readLine()?.trim()
        ?: error("dbus-daemon printed no address")

    override fun close() {
        process.destroy()
        process.waitFor(5, TimeUnit.SECONDS)
    }

    companion object {
        val available: Boolean by lazy { runCatching { ProcessBuilder("dbus-daemon", "--version").start().waitFor() == 0 }.getOrDefault(false) }
    }
}
