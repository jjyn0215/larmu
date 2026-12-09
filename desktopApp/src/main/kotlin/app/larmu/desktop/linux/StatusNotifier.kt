package app.larmu.desktop.linux

import app.larmu.desktop.TrayMenu
import app.larmu.desktop.auth.Two
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.Struct
import org.freedesktop.dbus.annotations.DBusBoundProperty
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.DBusProperty.Access
import org.freedesktop.dbus.annotations.Position
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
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

/** `(ias)`: an item's removed properties. */
class MenuItemPropertyNames(@field:Position(0) @JvmField val id: Int, @field:Position(1) @JvmField val names: List<String>) : Struct()

/** `(isvu)`: one event of an EventGroup. */
class MenuEvent(
    @field:Position(0) @JvmField val id: Int,
    @field:Position(1) @JvmField val eventId: String,
    @field:Position(2) @JvmField val data: Variant<*>,
    @field:Position(3) @JvmField val timestamp: UInt32,
) : Struct()

/** The StatusNotifierItem interface (freedesktop's draft, KDE's name), all of it a host reads. */
@Suppress("FunctionName")
@JvmSuppressWildcards
@DBusInterfaceName("org.kde.StatusNotifierItem")
interface StatusNotifierItemApi : DBusInterface {
    fun Activate(x: Int, y: Int)
    fun SecondaryActivate(x: Int, y: Int)
    fun ContextMenu(x: Int, y: Int)
    fun Scroll(delta: Int, orientation: String)

    @DBusBoundProperty(name = "Category", access = Access.READ) fun getCategory(): String
    @DBusBoundProperty(name = "Id", access = Access.READ) fun getId(): String
    @DBusBoundProperty(name = "Title", access = Access.READ) fun getTitle(): String
    @DBusBoundProperty(name = "Status", access = Access.READ) fun getStatus(): String
    @DBusBoundProperty(name = "WindowId", access = Access.READ) fun getWindowId(): Int
    @DBusBoundProperty(name = "IconThemePath", access = Access.READ) fun getIconThemePath(): String
    @DBusBoundProperty(name = "IconName", access = Access.READ) fun getIconName(): String
    @DBusBoundProperty(name = "IconPixmap", access = Access.READ) fun getIconPixmap(): List<Pixmap>
    @DBusBoundProperty(name = "OverlayIconName", access = Access.READ) fun getOverlayIconName(): String
    @DBusBoundProperty(name = "OverlayIconPixmap", access = Access.READ) fun getOverlayIconPixmap(): List<Pixmap>
    @DBusBoundProperty(name = "AttentionIconName", access = Access.READ) fun getAttentionIconName(): String
    @DBusBoundProperty(name = "AttentionIconPixmap", access = Access.READ) fun getAttentionIconPixmap(): List<Pixmap>
    @DBusBoundProperty(name = "AttentionMovieName", access = Access.READ) fun getAttentionMovieName(): String
    @DBusBoundProperty(name = "ToolTip", access = Access.READ) fun getToolTip(): ToolTip
    @DBusBoundProperty(name = "ItemIsMenu", access = Access.READ) fun getItemIsMenu(): Boolean
    @DBusBoundProperty(name = "Menu", access = Access.READ) fun getMenu(): DBusPath
}

/** com.canonical.dbusmenu, the menu a StatusNotifierItem host draws itself (version 3). */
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

    @DBusBoundProperty(name = "Version", access = Access.READ) fun getVersion(): UInt32
    @DBusBoundProperty(name = "TextDirection", access = Access.READ) fun getTextDirection(): String
    @DBusBoundProperty(name = "Status", access = Access.READ) fun getStatus(): String
    @DBusBoundProperty(name = "IconThemePath", access = Access.READ) fun getIconThemePath(): List<String>

    class LayoutUpdated(path: String, val revision: UInt32, val parent: Int) : DBusSignal(path, revision, parent)
}

@Suppress("FunctionName")
@DBusInterfaceName("org.kde.StatusNotifierWatcher")
interface StatusNotifierWatcherApi : DBusInterface {
    fun RegisterStatusNotifierItem(service: String)
}

/**
 * The tray icon as a StatusNotifierItem with a dbusmenu menu (ubuntu-vm 0.1.1: AWT's XEmbed tray icon came out cut and
 * enlarged and its menu opened near the middle of the screen). AWT's tray is an XEmbed window of a fixed 24×24 that the
 * GNOME AppIndicator extension (and other SNI hosts) can only capture and scale, and its popup opens at the pointer position
 * AWT is told, which for an embedded icon a host keeps off-screen is not the panel's. Here the host draws the icon — the
 * installed `app.larmu` theme icon, else the [icons] pixmaps — and the menu itself, where its panel is. A left click is 열기.
 *
 * [open] (null: no host — none on the bus, the AppIndicator extension off) registers with the session bus's
 * `org.kde.StatusNotifierWatcher`, again when the watcher restarts (GNOME Shell on X11, the extension switched off and on).
 * [onOpen] and [onQuit] run on the EDT. [address] replaces the session bus (tests: a private bus).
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
    private val watcherChanged = DBusSigHandler<DBus.NameOwnerChanged> { s ->
        if (s.name == WATCHER && s.newOwner.isNotEmpty()) registrar.execute { runCatching { register() } }
    }

    private val item = object : StatusNotifierItemApi {
        override fun Activate(x: Int, y: Int) = onEdt(onOpen)
        override fun SecondaryActivate(x: Int, y: Int) = onEdt(onOpen)
        override fun ContextMenu(x: Int, y: Int) = Unit // the host draws the menu from dbusmenu
        override fun Scroll(delta: Int, orientation: String) = Unit
        override fun getCategory() = "ApplicationStatus"
        override fun getId() = ID
        override fun getTitle() = TITLE
        override fun getStatus() = "Active"
        override fun getWindowId() = 0
        override fun getIconThemePath() = ""
        override fun getIconName() = iconName
        override fun getIconPixmap() = icons
        override fun getOverlayIconName() = ""
        override fun getOverlayIconPixmap() = emptyList<Pixmap>()
        override fun getAttentionIconName() = ""
        override fun getAttentionIconPixmap() = emptyList<Pixmap>()
        override fun getAttentionMovieName() = ""
        override fun getToolTip() = ToolTip("", emptyList(), TITLE, "")
        override fun getItemIsMenu() = false
        override fun getMenu() = DBusPath(MENU_PATH)
        override fun getObjectPath() = ITEM_PATH
    }

    private val menu = object : DBusMenuApi {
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
        override fun getVersion() = UInt32(3)
        override fun getTextDirection() = "ltr"
        override fun getStatus() = "normal"
        override fun getIconThemePath() = emptyList<String>()
        override fun getObjectPath() = MENU_PATH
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
        register()
        connection.addSigHandler(DBus.NameOwnerChanged::class.java, watcherChanged)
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
            val c = runCatching {
                (if (address != null) DBusConnectionBuilder.forAddress(address) else DBusConnectionBuilder.forSessionBus()).withShared(false).build()
            }.getOrNull() ?: return null
            val hasWatcher = runCatching { c.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus::class.java).NameHasOwner(WATCHER) }.getOrDefault(false)
            if (!hasWatcher) { runCatching { c.close() }; return null }
            val tray = StatusNotifierTray(c, iconName, runCatching(icons).getOrDefault(emptyList()), open to quit, onOpen, onQuit)
            return if (runCatching { tray.start() }.getOrDefault(false)) tray else { tray.close(); null }
        }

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
