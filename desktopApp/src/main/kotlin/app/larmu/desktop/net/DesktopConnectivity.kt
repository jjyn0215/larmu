package app.larmu.desktop.net

import app.larmu.ui.platform.ConnectivityPort
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.types.UInt32
import java.net.NetworkInterface

/**
 * Whether this PC is online, for the screens (review 2-10: it was always online): NetworkManager's `State` on the system bus
 * where it runs — connected locally or better (a server on the LAN or a tailnet may answer), else not — and without it a
 * network interface that is up with an address, other than loopback and container or VM bridges. Read every [everyMillis] on
 * a daemon thread, and at once by [check].
 */
class DesktopConnectivity(
    private val networkManager: () -> Int? = NetworkManagerState()::read,
    private val interfaces: () -> Boolean = ::anInterfaceUp,
    private val everyMillis: Long = 10_000,
    start: Boolean = true,
) : ConnectivityPort, AutoCloseable {
    private val state = MutableStateFlow(true)
    override val online: StateFlow<Boolean> = state.asStateFlow()
    @Volatile private var running = start

    init {
        check()
        if (start) Thread({ while (running) { Thread.sleep(everyMillis); if (running) check() } }, "larmu-connectivity").apply { isDaemon = true }.start()
    }

    /** Reads it now. */
    fun check(): Boolean {
        val nm = runCatching { networkManager() }.getOrNull()
        val now = if (nm != null) nm >= NM_CONNECTED_LOCAL else runCatching { interfaces() }.getOrDefault(true)
        state.value = now
        return now
    }

    override fun close() { running = false }

    /** NetworkManager's State over one system bus connection (null: no NetworkManager, or no system bus). */
    class NetworkManagerState(private val address: String? = null) {
        private var connection: DBusConnection? = null

        @Synchronized fun read(): Int? = runCatching {
            val c = connection ?: (if (address != null) DBusConnectionBuilder.forAddress(address) else DBusConnectionBuilder.forSystemBus()).withShared(false).build()
                .also { connection = it }
            c.getRemoteObject(NM, NM_PATH, Properties::class.java).Get<UInt32>(NM, "State").toInt()
        }.getOrElse { runCatching { connection?.close() }; connection = null; null }
    }

    companion object {
        const val NM = "org.freedesktop.NetworkManager"
        const val NM_PATH = "/org/freedesktop/NetworkManager"
        /** NM_STATE_CONNECTED_LOCAL (50); SITE is 60, GLOBAL 70; 40 and below are connecting, disconnected, asleep. */
        const val NM_CONNECTED_LOCAL = 50

        private val virtual = Regex("^(lo|docker|br-|veth|virbr|vnet|cni|flannel|podman|lxc|lxd).*")

        /** An interface up, not loopback or a container/VM bridge, with an address. */
        fun anInterfaceUp(): Boolean = NetworkInterface.networkInterfaces().anyMatch { i ->
            runCatching { i.isUp && !i.isLoopback && !virtual.matches(i.name) && i.inetAddresses().anyMatch { !it.isLoopbackAddress && !it.isLinkLocalAddress } }.getOrDefault(false)
        }
    }
}
