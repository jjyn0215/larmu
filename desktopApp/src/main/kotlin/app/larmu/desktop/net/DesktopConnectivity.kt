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
 * network interface that is up with an address, other than loopback and container or VM bridges. Read on a daemon thread —
 * the first time at once, then every [everyMillis] (nothing on the caller's thread: the bus may take seconds to answer) — and by
 * [check]. Online until the first read. [close] stops it and lets go of the bus ([release]).
 */
class DesktopConnectivity(
    private val networkManager: () -> Int?,
    private val interfaces: () -> Boolean = ::anInterfaceUp,
    private val everyMillis: Long = 10_000,
    start: Boolean = true,
    private val release: () -> Unit = {},
) : ConnectivityPort, AutoCloseable {
    private val state = MutableStateFlow(true)
    override val online: StateFlow<Boolean> = state.asStateFlow()
    @Volatile private var running = start

    init {
        if (start) Thread({
            while (running) {
                check()
                Thread.sleep(everyMillis)
            }
        }, "larmu-connectivity").apply { isDaemon = true }.start()
    }

    /** Reads it now. */
    fun check(): Boolean {
        val nm = runCatching { networkManager() }.getOrNull()
        val now = if (nm != null) nm >= NM_CONNECTED_LOCAL else runCatching { interfaces() }.getOrDefault(true)
        state.value = now
        return now
    }

    override fun close() {
        running = false
        runCatching { release() }
    }

    /** NetworkManager's State over one system bus connection (null: no NetworkManager, or no system bus). */
    class NetworkManagerState(private val address: String? = null) {
        private var connection: DBusConnection? = null

        @Synchronized fun read(): Int? = runCatching {
            val c = connection ?: (if (address != null) DBusConnectionBuilder.forAddress(address) else DBusConnectionBuilder.forSystemBus()).withShared(false).build()
                .also { connection = it }
            c.getRemoteObject(NM, NM_PATH, Properties::class.java).Get<UInt32>(NM, "State").toInt()
        }.getOrElse { close(); null }

        @Synchronized fun close() {
            runCatching { connection?.close() }
            connection = null
        }
    }

    companion object {
        /** The app's: NetworkManager on the system bus, else the interfaces. */
        fun system(): DesktopConnectivity {
            val nm = NetworkManagerState()
            return DesktopConnectivity(nm::read, release = nm::close)
        }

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
