package app.larmu.desktop.linux

import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant

/** The Desktop Notifications Specification (`org.freedesktop.Notifications`), as much as the app uses. */
@JvmSuppressWildcards
@DBusInterfaceName("org.freedesktop.Notifications")
interface FdoNotifications : DBusInterface {
    @Suppress("FunctionName") fun Notify(appName: String, replacesId: UInt32, appIcon: String, summary: String, body: String,
                                         actions: List<String>, hints: Map<String, Variant<*>>, expireTimeout: Int): UInt32
    @Suppress("FunctionName") fun CloseNotification(id: UInt32)
    @Suppress("FunctionName") fun GetCapabilities(): List<String>

    class ActionInvoked(path: String, val id: UInt32, val actionKey: String) : DBusSignal(path, id, actionKey)
    class NotificationClosed(path: String, val id: UInt32, val reason: UInt32) : DBusSignal(path, id, reason)
}

/**
 * Ring notifications on the session bus (plan §3): critical urgency, resident, never expiring, with 해제 and 스누즈 buttons whose
 * presses come back through [onAction] (action key and the ring's key). The body is the alarm's name only (no group or member).
 * No notification server, or one that fails: [post] returns false and the ring window and the sound go on. [address] replaces
 * the session bus (tests: a private bus).
 */
class RingNotifications(private val onAction: (key: String, action: String) -> Unit, private val address: String? = null) : AutoCloseable {
    private var connection: DBusConnection? = null
    private var server: FdoNotifications? = null
    private val ids = java.util.concurrent.ConcurrentHashMap<String, UInt32>()
    private val actionHandler = DBusSigHandler<FdoNotifications.ActionInvoked> { s ->
        ids.entries.firstOrNull { it.value == s.id }?.key?.let { key -> onAction(key, s.actionKey) }
    }

    @Synchronized private fun connect(): FdoNotifications? = server ?: runCatching {
        val c = (if (address != null) DBusConnectionBuilder.forAddress(address) else DBusConnectionBuilder.forSessionBus()).withShared(false).build()
        c.addSigHandler(FdoNotifications.ActionInvoked::class.java, actionHandler)
        connection = c
        c.getRemoteObject(BUS, PATH, FdoNotifications::class.java).also { server = it }
    }.getOrNull()

    /** A notification server answers (readiness: NOTIFICATIONS). */
    fun available(): Boolean = runCatching { connect()?.GetCapabilities() != null }.getOrDefault(false)

    /** The server says notifications are held back (Do Not Disturb), where it says it at all (the `Inhibited` property). */
    fun inhibited(): Boolean? = runCatching {
        connection?.getRemoteObject(BUS, PATH, Properties::class.java)?.Get<Boolean>(BUS, "Inhibited")
    }.getOrNull()

    /** Shows or replaces the notification for [key]; [actions] pairs of action key and label. */
    fun post(key: String, summary: String, body: String, actions: List<Pair<String, String>>): Boolean = runCatching {
        val s = connect() ?: return false
        val hints = mapOf<String, Variant<*>>(
            "urgency" to Variant(2.toByte()),
            "resident" to Variant(true),
            "category" to Variant("x-larmu.alarm"),
            "desktop-entry" to Variant("app.larmu"),
        )
        val id = s.Notify("Larmu", ids[key] ?: UInt32(0), "app.larmu", summary, body, actions.flatMap { listOf(it.first, it.second) }, hints, 0)
        ids[key] = id
        true
    }.getOrDefault(false)

    /** A plain notice (normal urgency, expires as the server likes): the window was closed and the app keeps running. */
    fun notice(summary: String): Boolean = runCatching {
        val s = connect() ?: return false
        s.Notify("Larmu", UInt32(0), "app.larmu", summary, "", emptyList(), mapOf<String, Variant<*>>("urgency" to Variant(1.toByte()), "desktop-entry" to Variant("app.larmu")), -1)
        true
    }.getOrDefault(false)

    fun close(key: String) {
        val id = ids.remove(key) ?: return
        runCatching { server?.CloseNotification(id) }
    }

    override fun close() {
        ids.keys.toList().forEach(::close)
        connection?.let { c -> runCatching { c.removeSigHandler(FdoNotifications.ActionInvoked::class.java, actionHandler) }; runCatching { c.close() } }
        connection = null
        server = null
    }

    companion object {
        const val BUS = "org.freedesktop.Notifications"
        const val PATH = "/org/freedesktop/Notifications"
    }
}

/**
 * Whether the screen is locked (plan §3: a locked screen shows the generic name only): logind's `LockedHint` of this session on
 * the system bus. Unknown (no logind) counts as locked for the notification text, which is the safe side.
 */
class SessionLock(private val address: String? = null) : AutoCloseable {
    private var connection: DBusConnection? = null

    fun locked(): Boolean? = runCatching {
        val c = connection ?: (if (address != null) DBusConnectionBuilder.forAddress(address) else DBusConnectionBuilder.forSystemBus()).withShared(false).build().also { connection = it }
        c.getRemoteObject("org.freedesktop.login1", "/org/freedesktop/login1/session/auto", Properties::class.java)
            .Get<Boolean>("org.freedesktop.login1.Session", "LockedHint")
    }.getOrNull()

    override fun close() { runCatching { connection?.close() }; connection = null }
}
