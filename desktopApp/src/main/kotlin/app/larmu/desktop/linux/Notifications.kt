package app.larmu.desktop.linux

import org.freedesktop.dbus.DBusPath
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

@DBusInterfaceName("org.freedesktop.ScreenSaver")
interface FdoScreenSaver : DBusInterface { @Suppress("FunctionName") fun GetActive(): Boolean }

@DBusInterfaceName("org.gnome.ScreenSaver")
interface GnomeScreenSaver : DBusInterface { @Suppress("FunctionName") fun GetActive(): Boolean }

/**
 * Whether the screen is locked (plan §3: a locked screen shows the generic name only): logind's `LockedHint` of this user's
 * graphical session on the system bus. The session is found by `XDG_SESSION_ID`, else the user's display session (`loginctl
 * show-user <uid> -p Display` — the app started by a launcher or by autostart as a systemd user service belongs to no session
 * of its own, where `session/auto` answers NoSessionForPID; review 2-4), else `session/auto`. Without logind, the session
 * bus's screen saver (`org.freedesktop.ScreenSaver`, `org.gnome.ScreenSaver` `GetActive`) says it. Neither known: null, which
 * the notification treats as locked (the generic name: the safe side, kept after review — it is rare once the display
 * session is found).
 */
class SessionLock(
    private val address: String? = null,
    private val sessionId: () -> String? = { System.getenv("XDG_SESSION_ID")?.takeIf { it.isNotBlank() } },
    private val displaySession: () -> String? = { displaySessionOfUser() },
    private val screenSaver: () -> Boolean? = { screenSaverActive() },
) : AutoCloseable {
    private var connection: DBusConnection? = null
    @Volatile private var path: String? = null

    @Synchronized fun locked(): Boolean? = runCatching { lockedHint() }.getOrNull() ?: runCatching { screenSaver() }.getOrNull()

    private fun lockedHint(): Boolean? {
        val c = connection ?: (if (address != null) DBusConnectionBuilder.forAddress(address) else DBusConnectionBuilder.forSystemBus()).withShared(false).build()
            .also { connection = it }
        val p = path ?: sessionPath(c).also { path = it }
        return runCatching { c.getRemoteObject(LOGIN1, p, Properties::class.java).Get<Boolean>(SESSION_IFACE, "LockedHint") }
            .getOrElse { path = null; null } // looked up again next time (the session may have ended and another begun)
    }

    private fun sessionPath(c: DBusConnection): String {
        val manager = c.getRemoteObject(LOGIN1, "/org/freedesktop/login1", Login1Manager::class.java)
        for (id in listOfNotNull(runCatching { sessionId() }.getOrNull(), runCatching { displaySession() }.getOrNull())) {
            runCatching { manager.GetSession(id).path }.getOrNull()?.let { return it }
        }
        return "/org/freedesktop/login1/session/auto"
    }

    override fun close() { runCatching { connection?.close() }; connection = null }

    companion object {
        const val LOGIN1 = "org.freedesktop.login1"
        const val SESSION_IFACE = "org.freedesktop.login1.Session"

        /** The user's display (graphical) session ID, from logind through `loginctl`. */
        fun displaySessionOfUser(commands: Commands = Commands.SYSTEM): String? {
            val uid = runCatching { java.nio.file.Files.getAttribute(java.nio.file.Path.of("/proc/self"), "unix:uid").toString() }.getOrNull() ?: return null
            return commands.run("loginctl", "show-user", uid, "-p", "Display", "--value")?.trim()?.takeIf { it.isNotEmpty() }
        }

        /** The session bus's screen saver: active (locked or blanking) or not; null when none answers. */
        fun screenSaverActive(): Boolean? = runCatching {
            DBusConnectionBuilder.forSessionBus().withShared(false).build().use { c ->
                runCatching { c.getRemoteObject("org.freedesktop.ScreenSaver", "/org/freedesktop/ScreenSaver", FdoScreenSaver::class.java).GetActive() }.getOrNull()
                    ?: runCatching { c.getRemoteObject("org.gnome.ScreenSaver", "/org/gnome/ScreenSaver", GnomeScreenSaver::class.java).GetActive() }.getOrNull()
            }
        }.getOrNull()
    }
}
