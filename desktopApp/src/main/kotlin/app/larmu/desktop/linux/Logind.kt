package app.larmu.desktop.linux

import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.messages.DBusSignal

/** `org.freedesktop.login1.Manager` as far as the desktop app uses it: the sleep signal, and a session's object (the lock check). */
@DBusInterfaceName("org.freedesktop.login1.Manager")
interface Login1Manager : DBusInterface {
    /** [start] true before the system sleeps, false once it has woken. */
    class PrepareForSleep(path: String, val start: Boolean) : DBusSignal(path, start)

    @Suppress("FunctionName") fun GetSession(sessionId: String): org.freedesktop.dbus.DBusPath
}

/**
 * Waking from sleep (plan §2 ①): systemd-logind's `PrepareForSleep(false)` on the system bus reconciles at once. Listening needs
 * no permission; no inhibitor lock is taken, so the app never delays sleep. Without logind (or a system bus) this does nothing
 * and the timer's clock-jump check catches the wake instead (②). [address] replaces the system bus (tests: a private bus).
 */
class LogindSleepWatcher(private val onWake: () -> Unit, private val address: String? = null) : AutoCloseable {
    private var connection: DBusConnection? = null
    private val handler = DBusSigHandler<Login1Manager.PrepareForSleep> { signal -> if (!signal.start) onWake() }

    /** True when listening. */
    fun start(): Boolean = runCatching {
        val c = (if (address != null) DBusConnectionBuilder.forAddress(address) else DBusConnectionBuilder.forSystemBus()).withShared(false).build()
        c.addSigHandler(Login1Manager.PrepareForSleep::class.java, handler)
        connection = c
    }.isSuccess

    override fun close() {
        connection?.let { c -> runCatching { c.removeSigHandler(Login1Manager.PrepareForSleep::class.java, handler) }; runCatching { c.close() } }
        connection = null
    }
}
