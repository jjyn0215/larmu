package app.larmu.desktop.linux

import app.larmu.desktop.TrayMenu
import app.larmu.desktop.auth.Two
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.Struct
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.Position
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import javax.swing.SwingUtilities

/** An icon as StatusNotifierItem carries it: `(iiay)`, ARGB32 pixels in network byte order. */
class Pixmap(@field:Position(0) @JvmField val width: Int, @field:Position(1) @JvmField val height: Int, @field:Position(2) @JvmField val argb: ByteArray) : Struct()

/** `(sa(iiay)ss)`: the tooltip's icon name, icons, title and text. */
class ToolTip(
    @field:Position(0) @JvmField val iconName: String,
    @field:Position(1) @JvmField val icons: List<Pixmap>,
    @field:Position(2) @JvmField val title: String,
    @field:Position(3) @JvmField val text: String,
) : Struct()

/** A dbusmenu item with its children (each a variant of the same): `(ia{sv}av)`. */
class MenuLayout(
    @field:Position(0) @JvmField val id: Int,
    @field:Position(1) @JvmField val properties: Map<String, Variant<*>>,
    @field:Position(2) @JvmField val children: List<Variant<*>>,
) : Struct()

/** `(ia{sv})`: an item's properties. */
class MenuItemProperties(@field:Position(0) @JvmField val id: Int, @field:Position(1) @JvmField val properties: Map<String, Variant<*>>) : Struct()

/** `(isvu)`: one event of an EventGroup. */
class MenuEvent(
    @field:Position(0) @JvmField val id: Int,
    @field:Position(1) @JvmField val eventId: String,
    @field:Position(2) @JvmField val data: Variant<*>,
    @field:Position(3) @JvmField val timestamp: UInt32,
) : Struct()

/**
 * The StatusNotifierItem interface (freedesktop's draft, KDE's name): its methods. Its properties are answered by the item's own
 * `org.freedesktop.DBus.Properties` ([StatusNotifierTray]): dbus-java 5.2.2's bound properties answer `Get` with the bare value
 * instead of a variant, which GDBus (GNOME's extension re-reads a property that way) and busctl refuse.
 */
@Suppress("FunctionName")
@JvmSuppressWildcards
@DBusInterfaceName("org.kde.StatusNotifierItem")
interface StatusNotifierItemApi : DBusInterface {
    fun Activate(x: Int, y: Int)
    fun SecondaryActivate(x: Int, y: Int)
    fun ContextMenu(x: Int, y: Int)
    fun Scroll(delta: Int, orientation: String)
}

/** com.canonical.dbusmenu, the menu a StatusNotifierItem host draws itself (version 3): its methods and signal; properties as above. */
@Suppress("FunctionName")
@JvmSuppressWildcards
@DBusInterfaceName("com.canonical.dbusmenu")
interface DBusMenuApi : DBusInterface {
    fun GetLayout(parentId: Int, recursionDepth: Int, propertyNames: List<String>): Two<UInt32, MenuLayout>
    fun GetGroupProperties(ids: List<Int>, propertyNames: List<String>): List<MenuItemProperties>
    fun GetProperty(id: Int, name: String): Variant<*>
    fun Event(id: Int, eventId: String, data: Variant<*>, timestamp: UInt32)
    fun EventGroup(events: List<MenuEvent>): List<Int>
    fun AboutToShow(id: Int): Boolean
    fun AboutToShowGroup(ids: List<Int>): Two<List<Int>, List<Int>>

    class LayoutUpdated(path: String, val revision: UInt32, val parent: Int) : DBusSignal(path, revision, parent)
}

/** The watcher an item registers with, and its signals for hosts coming and going ([StatusNotifierTray.hosts]). */
@Suppress("FunctionName")
@DBusInterfaceName("org.kde.StatusNotifierWatcher")
interface StatusNotifierWatcherApi : DBusInterface {
    fun RegisterStatusNotifierItem(service: String)

    class StatusNotifierHostRegistered(path: String) : DBusSignal(path)
    class StatusNotifierHostUnregistered(path: String) : DBusSignal(path)
}

/**
 * The tray icon as a StatusNotifierItem with a dbusmenu menu (ubuntu-vm 0.1.1: AWT's XEmbed tray icon came out cut and
 * enlarged and its menu opened near the middle of the screen). AWT's tray is an XEmbed window of a fixed 24×24 that the
 * GNOME AppIndicator extension (and other SNI hosts) can only capture and scale, and its popup opens at the pointer position
 * AWT is told, which for an embedded icon a host keeps off-screen is not the panel's. Here the host draws the icon — the
 * installed `app.larmu` theme icon, else the [icons] pixmaps — and the menu itself, where its panel is. A left click is 열기.
 *
 * [open] (null: no host — no watcher on the bus, the AppIndicator extension off, or a watcher that says no host is registered
 * with it) registers with the session bus's `org.kde.StatusNotifierWatcher`, again when the watcher restarts (GNOME Shell on
 * X11, the extension switched off and on). [hosts] follows whether there is a host, for the tray to switch over
 * ([app.larmu.desktop.keepTray]). [onOpen] and [onQuit] run on the EDT. [address] replaces the session bus (tests: a private bus).
 */
class StatusNotifierTray private constructor(
    private val connection: DBusConnection,
    private val iconName: String,
    private val icons: List<Pixmap>,
    @Volatile private var labels: Pair<String, String>,
    private val onOpen: () -> Unit,
    private val onQuit: () -> Unit,
) : TrayMenu {
    private val name = "org.kde.StatusNotifierItem-${ProcessHandle.current().pid()}-1"
    @Volatile private var revision = 1L
    private val registrar = Executors.newSingleThreadExecutor { Thread(it, "larmu-tray").apply { isDaemon = true } }
    // A watcher that comes while [close] shuts the registrar down: RejectedExecutionException, nothing to register then.
    private val watcherChanged = DBusSigHandler<DBus.NameOwnerChanged> { s ->
        if (s.name == WATCHER && s.newOwner.isNotEmpty()) runCatching { registrar.execute { runCatching { register() } } }
    }

    private val itemProperties: Map<String, Variant<*>> = mapOf(
        "Category" to Variant("ApplicationStatus"),
        "Id" to Variant(ID),
        "Title" to Variant(TITLE),
        "Status" to Variant("Active"),
        "WindowId" to Variant(0),
        "IconThemePath" to Variant(""),
        "IconName" to Variant(iconName),
        "IconPixmap" to Variant(icons, PIXMAPS),
        "OverlayIconName" to Variant(""),
        "OverlayIconPixmap" to Variant(emptyList<Pixmap>(), PIXMAPS),
        "AttentionIconName" to Variant(""),
        "AttentionIconPixmap" to Variant(emptyList<Pixmap>(), PIXMAPS),
        "AttentionMovieName" to Variant(""),
        "ToolTip" to Variant(ToolTip("", emptyList(), TITLE, ""), "(sa(iiay)ss)"),
        "ItemIsMenu" to Variant(false),
        "Menu" to Variant(DBusPath(MENU_PATH)),
    )

    private val menuProperties: Map<String, Variant<*>> = mapOf(
        "Version" to Variant(UInt32(3)),
        "TextDirection" to Variant("ltr"),
        "Status" to Variant("normal"),
        "IconThemePath" to Variant(emptyList<String>(), "as"),
    )

    private val item = object : StatusNotifierItemApi, Properties by ReadOnlyProperties(ITEM_INTERFACE, itemProperties) {
        override fun Activate(x: Int, y: Int) = onEdt(onOpen)
        override fun SecondaryActivate(x: Int, y: Int) = onEdt(onOpen)
        override fun ContextMenu(x: Int, y: Int) = Unit // the host draws the menu from dbusmenu
        override fun Scroll(delta: Int, orientation: String) = Unit
        override fun getObjectPath() = ITEM_PATH
        override fun isRemote() = false
    }

    private val menu = object : DBusMenuApi, Properties by ReadOnlyProperties(MENU_INTERFACE, menuProperties) {
        override fun GetLayout(parentId: Int, recursionDepth: Int, propertyNames: List<String>): Two<UInt32, MenuLayout> =
            Two(UInt32(revision), layout(parentId, recursionDepth, propertyNames))

        override fun GetGroupProperties(ids: List<Int>, propertyNames: List<String>): List<MenuItemProperties> =
            ids.filter { it in ITEMS }.map { MenuItemProperties(it, properties(it, propertyNames)) }

        override fun GetProperty(id: Int, name: String): Variant<*> =
            properties(id, listOf(name))[name] ?: throw org.freedesktop.dbus.exceptions.DBusExecutionException("no property $name on $id")

        override fun Event(id: Int, eventId: String, data: Variant<*>, timestamp: UInt32) {
            if (eventId != "clicked") return
            when (id) {
                OPEN -> onEdt(onOpen)
                QUIT -> onEdt(onQuit)
            }
        }

        override fun EventGroup(events: List<MenuEvent>): List<Int> {
            events.forEach { Event(it.id, it.eventId, it.data, it.timestamp) }
            return events.map { it.id }.filter { it !in ITEMS }
        }

        override fun AboutToShow(id: Int) = false
        override fun AboutToShowGroup(ids: List<Int>) = Two(emptyList<Int>(), ids.filter { it !in ITEMS })
        override fun getObjectPath() = MENU_PATH
        override fun isRemote() = false
    }

    private fun properties(id: Int, names: List<String>): Map<String, Variant<*>> {
        val all: Map<String, Variant<*>> = when (id) {
            ROOT -> mapOf("children-display" to Variant("submenu"))
            OPEN -> mapOf("label" to Variant(mnemonicSafe(labels.first)), "enabled" to Variant(true), "visible" to Variant(true))
            QUIT -> mapOf("label" to Variant(mnemonicSafe(labels.second)), "enabled" to Variant(true), "visible" to Variant(true))
            else -> emptyMap()
        }
        return if (names.isEmpty()) all else all.filterKeys { it in names }
    }

    private fun layout(id: Int, depth: Int, names: List<String>): MenuLayout {
        val children = if (id == ROOT && depth != 0) listOf(OPEN, QUIT).map { Variant(layout(it, depth - 1, names), "(ia{sv}av)") } else emptyList()
        return MenuLayout(id, properties(id, names), children)
    }

    private fun start(): Boolean {
        connection.exportObject(ITEM_PATH, item)
        connection.exportObject(MENU_PATH, menu)
        connection.requestBusName(name)
        // Listening first: a watcher that restarts between the two still hears of the item (registering twice is harmless).
        connection.addSigHandler(DBus.NameOwnerChanged::class.java, watcherChanged)
        register()
        return true
    }

    private fun register() = connection.getRemoteObject(WATCHER, WATCHER_PATH, StatusNotifierWatcherApi::class.java).RegisterStatusNotifierItem(name)

    /** The app's language changed: the menu's labels, which the host reads again. */
    override fun relabel(open: String, quit: String) {
        if (labels == open to quit) return
        labels = open to quit
        revision++
        runCatching { connection.sendMessage(DBusMenuApi.LayoutUpdated(MENU_PATH, UInt32(revision), ROOT)) }
    }

    override fun close() {
        runCatching { connection.removeSigHandler(DBus.NameOwnerChanged::class.java, watcherChanged) }
        registrar.shutdownNow()
        runCatching { connection.releaseBusName(name) }
        runCatching { connection.close() }
    }

    companion object {
        const val ID = "app.larmu"
        const val TITLE = "Larmu"
        const val ITEM_PATH = "/StatusNotifierItem"
        const val MENU_PATH = "/MenuBar"
        const val WATCHER = "org.kde.StatusNotifierWatcher"
        const val WATCHER_PATH = "/StatusNotifierWatcher"
        const val WATCHER_INTERFACE = "org.kde.StatusNotifierWatcher"
        const val ITEM_INTERFACE = "org.kde.StatusNotifierItem"
        const val MENU_INTERFACE = "com.canonical.dbusmenu"
        private const val PIXMAPS = "a(iiay)"
        const val ROOT = 0
        const val OPEN = 1
        const val QUIT = 2
        private val ITEMS = setOf(ROOT, OPEN, QUIT)

        /**
         * The item registered with the bus's watcher, or null when there is none (or no bus): the caller falls back to AWT's tray.
         * [icons]: the mark as pixmaps for hosts without the theme icon; [iconName]: the installed theme icon, when it is there.
         */
        fun open(open: String, quit: String, onOpen: () -> Unit, onQuit: () -> Unit, icons: () -> List<Pixmap>,
                 iconName: String = installedIcon(), address: String? = null): StatusNotifierTray? {
            val c = runCatching { connect(address) }.getOrNull() ?: return null
            if (!hostOn(c)) { runCatching { c.close() }; return null }
            val tray = StatusNotifierTray(c, iconName, runCatching(icons).getOrDefault(emptyList()), open to quit, onOpen, onQuit)
            return if (runCatching { tray.start() }.getOrDefault(false)) tray else { tray.close(); null }
        }

        /**
         * Whether the bus has a StatusNotifierItem host now, and again whenever that may have changed — the watcher coming or
         * going (the AppIndicator extension coming up after an autostarted app, GNOME Shell restarting), hosts registering or
         * leaving. False without a bus. It does not end by itself; its connection is closed when the collection ends.
         */
        fun hosts(address: String? = null): Flow<Boolean> = callbackFlow {
            val c = runCatching { connect(address) }.getOrNull()
            if (c == null) {
                send(false)
                awaitClose()
                return@callbackFlow
            }
            val changes = Channel<Unit>(Channel.CONFLATED)
            val owner = DBusSigHandler<DBus.NameOwnerChanged> { if (it.name == WATCHER) changes.trySend(Unit) }
            val registered = DBusSigHandler<StatusNotifierWatcherApi.StatusNotifierHostRegistered> { changes.trySend(Unit) }
            val unregistered = DBusSigHandler<StatusNotifierWatcherApi.StatusNotifierHostUnregistered> { changes.trySend(Unit) }
            runCatching { c.addSigHandler(DBus.NameOwnerChanged::class.java, owner) }
            runCatching { c.addSigHandler(StatusNotifierWatcherApi.StatusNotifierHostRegistered::class.java, registered) }
            runCatching { c.addSigHandler(StatusNotifierWatcherApi.StatusNotifierHostUnregistered::class.java, unregistered) }
            changes.trySend(Unit) // after listening: nothing between the first answer and the first signal is missed
            // The bus asked off the signal threads (dbus-java's own), one answer at a time.
            val asking = launch { changes.consumeEach { send(hostOn(c)) } }
            awaitClose {
                asking.cancel()
                runCatching { c.close() }
            }
        }.flowOn(Dispatchers.IO).distinctUntilChanged()

        private fun connect(address: String?): DBusConnection =
            (if (address != null) DBusConnectionBuilder.forAddress(address) else DBusConnectionBuilder.forSessionBus()).withShared(false).build()

        /**
         * A watcher on the bus with a host registered with it (Gemini review M2: a watcher alone, its host gone, draws nothing —
         * AWT's tray instead). A watcher that does not answer `IsStatusNotifierHostRegistered` is taken at its word of being there.
         */
        private fun hostOn(c: DBusConnection): Boolean = runCatching {
            if (!c.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus::class.java).NameHasOwner(WATCHER)) return@runCatching false
            val hosted = runCatching {
                c.getRemoteObject(WATCHER, WATCHER_PATH, Properties::class.java).Get<Any?>(WATCHER_INTERFACE, "IsStatusNotifierHostRegistered")
            }.getOrNull()
            ((hosted as? Variant<*>)?.value ?: hosted) != false
        }.getOrDefault(false)

        /** `app.larmu` when the package's theme icon is installed (hicolor under the XDG data directories), else "" (pixmaps only). */
        fun installedIcon(env: (String) -> String? = System::getenv, home: Path = Path.of(System.getProperty("user.home"))): String {
            val dirs = listOfNotNull(env("XDG_DATA_HOME")?.takeIf { it.startsWith("/") }?.let(Path::of) ?: home.resolve(".local/share")) +
                (env("XDG_DATA_DIRS")?.takeIf { it.isNotBlank() } ?: "/usr/local/share:/usr/share").split(':').filter { it.startsWith("/") }.map(Path::of)
            val found = dirs.any { d -> listOf("scalable/apps/$ID.svg", "48x48/apps/$ID.png").any { Files.isRegularFile(d.resolve("icons/hicolor").resolve(it)) } }
            return if (found) ID else ""
        }

        /** dbusmenu reads `_` as a mnemonic mark: a label's own is doubled. */
        internal fun mnemonicSafe(label: String) = label.replace("_", "__")

        /** ARGB32 in network byte order from an image's pixels. */
        fun pixmap(image: java.awt.image.BufferedImage): Pixmap {
            val out = java.nio.ByteBuffer.allocate(image.width * image.height * 4) // big-endian: A, R, G, B
            for (y in 0 until image.height) for (x in 0 until image.width) out.putInt(image.getRGB(x, y))
            return Pixmap(image.width, image.height, out.array())
        }

        private fun onEdt(block: () -> Unit) = SwingUtilities.invokeLater(block)
    }
}

/**
 * `org.freedesktop.DBus.Properties` for one interface's fixed [values], each a variant with its signature spelled out: `Get`
 * answers a variant, `GetAll` an `a{sv}`, `Set` refuses (all read-only), and another interface has none.
 */
private class ReadOnlyProperties(private val iface: String, private val values: Map<String, Variant<*>>) : Properties {
    @Suppress("UNCHECKED_CAST")
    override fun <A : Any?> Get(interfaceName: String, propertyName: String): A =
        values[propertyName]?.takeIf { interfaceName == iface || interfaceName.isEmpty() } as A?
            ?: throw org.freedesktop.dbus.exceptions.DBusExecutionException("No property $interfaceName.$propertyName")

    override fun <A : Any?> Set(interfaceName: String, propertyName: String, value: A): Unit =
        throw org.freedesktop.dbus.exceptions.DBusExecutionException("$interfaceName.$propertyName is read-only")

    override fun GetAll(interfaceName: String): Map<String, Variant<*>> = if (interfaceName == iface || interfaceName.isEmpty()) values else emptyMap()

    override fun getObjectPath(): String = ""
}
