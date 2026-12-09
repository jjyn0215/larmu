package app.larmu.desktop.linux

import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusSigHandler
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The tray as a StatusNotifierItem (ubuntu-vm 0.1.1: AWT's XEmbed icon cut and enlarged, its menu near the middle of the screen),
 * on a private bus with a fake watcher, read by busctl — a client that is not dbus-java, as GNOME's extension (GDBus) is not.
 */
class StatusNotifierTest {
    private class FakeWatcher : StatusNotifierWatcherApi {
        val registered = CopyOnWriteArrayList<String>()
        override fun RegisterStatusNotifierItem(service: String) { registered += service }
        override fun getObjectPath() = StatusNotifierTray.WATCHER_PATH
    }

    private val busctl: Boolean by lazy { runCatching { ProcessBuilder("busctl", "--version").start().waitFor() == 0 }.getOrDefault(false) }

    private fun busctl(address: String, vararg args: String): String {
        // "--": the arguments after it are the call's, so -1 is a number, not an option.
        val p = ProcessBuilder(listOf("busctl", "--address=$address", "--") + args).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor(10, TimeUnit.SECONDS)
        return out.trim()
    }

    @Test fun withoutAHostTheAppKeepsAwtsTray() {
        if (!PrivateBus.available) return
        PrivateBus().use { bus ->
            assertNull(StatusNotifierTray.open("Open", "Quit", {}, {}, icons = { emptyList() }, iconName = "", address = bus.address))
        }
    }

    @Test fun theItemAndItsMenuAsAHostReadsThem() {
        if (!PrivateBus.available || !busctl) return
        PrivateBus().use { bus ->
            DBusConnectionBuilder.forAddress(bus.address).withShared(false).build().use { host ->
                val watcher = FakeWatcher()
                host.requestBusName(StatusNotifierTray.WATCHER)
                host.exportObject(StatusNotifierTray.WATCHER_PATH, watcher)
                val opened = CountDownLatch(1)
                val quit = CountDownLatch(1)
                val relaid = CountDownLatch(1)
                host.addSigHandler(DBusMenuApi.LayoutUpdated::class.java, DBusSigHandler { relaid.countDown() })
                val tray = assertNotNull(StatusNotifierTray.open("Open", "Quit_now", { opened.countDown() }, { quit.countDown() },
                    icons = { listOf(Pixmap(1, 1, byteArrayOf(-1, 1, 2, 3))) }, iconName = "", address = bus.address))
                tray.use {
                    val name = watcher.registered.single()
                    assertTrue(name.startsWith("org.kde.StatusNotifierItem-"), name)

                    val all = busctl(bus.address, "call", name, StatusNotifierTray.ITEM_PATH, "org.freedesktop.DBus.Properties", "GetAll", "s", "org.kde.StatusNotifierItem")
                    assertTrue(all.startsWith("a{sv} "), all)
                    assertContains(all, "\"Id\" s \"app.larmu\"")
                    assertContains(all, "\"Category\" s \"ApplicationStatus\"")
                    assertContains(all, "\"Status\" s \"Active\"")
                    assertContains(all, "\"IconPixmap\" a(iiay) 1 1 1 4 255 1 2 3")
                    assertContains(all, "\"ToolTip\" (sa(iiay)ss) \"\" 0 \"Larmu\" \"\"")
                    assertContains(all, "\"ItemIsMenu\" b false")
                    assertContains(all, "\"Menu\" o \"/MenuBar\"")

                    val layout = busctl(bus.address, "call", name, StatusNotifierTray.MENU_PATH, "com.canonical.dbusmenu", "GetLayout", "iias", "0", "-1", "0")
                    assertTrue(layout.startsWith("u(ia{sv}av) 1 0 1 \"children-display\" s \"submenu\" 2 (ia{sv}av) 1 3 \"label\" s \"Open\""), layout)
                    assertContains(layout, "(ia{sv}av) 2 3 \"label\" s \"Quit__now\"", message = "an underscore is not a mnemonic")
                    // One property at a time, as GNOME's extension re-reads one after a signal: a variant, as Get answers.
                    assertEquals("u 3", busctl(bus.address, "get-property", name, StatusNotifierTray.MENU_PATH, "com.canonical.dbusmenu", "Version"))
                    assertEquals("a(iiay) 1 1 1 4 255 1 2 3", busctl(bus.address, "get-property", name, StatusNotifierTray.ITEM_PATH, "org.kde.StatusNotifierItem", "IconPixmap"))
                    assertEquals("o \"/MenuBar\"", busctl(bus.address, "get-property", name, StatusNotifierTray.ITEM_PATH, "org.kde.StatusNotifierItem", "Menu"))

                    busctl(bus.address, "call", name, StatusNotifierTray.ITEM_PATH, "org.kde.StatusNotifierItem", "Activate", "ii", "0", "0")
                    assertTrue(opened.await(5, TimeUnit.SECONDS), "a left click opens the window")
                    busctl(bus.address, "call", name, StatusNotifierTray.MENU_PATH, "com.canonical.dbusmenu", "Event", "isvu", "2", "clicked", "s", "", "0")
                    assertTrue(quit.await(5, TimeUnit.SECONDS), "Larmu 종료 from the menu")

                    tray.relabel("Öffnen", "Beenden")
                    assertTrue(relaid.await(5, TimeUnit.SECONDS), "the host is told the menu changed")
                    val again = busctl(bus.address, "call", name, StatusNotifierTray.MENU_PATH, "com.canonical.dbusmenu", "GetLayout", "iias", "0", "-1", "0")
                    assertTrue(again.startsWith("u(ia{sv}av) 2 "), again)
                }
            }
        }
    }

    /** GNOME Shell restarted (X11) or the AppIndicator extension switched off and on: a new watcher is told about the item again. */
    @Test fun aNewWatcherIsToldAgain() {
        if (!PrivateBus.available) return
        PrivateBus().use { bus ->
            val first = FakeWatcher()
            val firstHost = DBusConnectionBuilder.forAddress(bus.address).withShared(false).build()
            firstHost.requestBusName(StatusNotifierTray.WATCHER)
            firstHost.exportObject(StatusNotifierTray.WATCHER_PATH, first)
            assertNotNull(StatusNotifierTray.open("Open", "Quit", {}, {}, icons = { emptyList() }, iconName = "", address = bus.address)).use {
                assertEquals(1, first.registered.size)
                firstHost.close()
                val second = FakeWatcher()
                DBusConnectionBuilder.forAddress(bus.address).withShared(false).build().use { secondHost ->
                    secondHost.exportObject(StatusNotifierTray.WATCHER_PATH, second)
                    secondHost.requestBusName(StatusNotifierTray.WATCHER)
                    val until = System.nanoTime() + 5_000_000_000L
                    while (second.registered.isEmpty() && System.nanoTime() < until) Thread.sleep(20)
                    assertEquals(first.registered, second.registered)
                }
            }
        }
    }

    @Test fun pixmapsAreArgbInNetworkOrder() {
        val image = java.awt.image.BufferedImage(2, 1, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        image.setRGB(0, 0, 0x80FF2010.toInt())
        image.setRGB(1, 0, 0x00000000)
        val p = StatusNotifierTray.pixmap(image)
        assertEquals(2 to 1, p.width to p.height)
        assertEquals(listOf(0x80, 0xFF, 0x20, 0x10, 0, 0, 0, 0), p.argb.map { it.toInt() and 0xFF })
    }

    @Test fun theMarkAsPixmaps() {
        val p = app.larmu.desktop.markPixmaps(listOf(22)).single()
        assertEquals(22 * 22 * 4, p.argb.size)
        assertTrue((0 until 22 * 22).any { p.argb[it * 4].toInt() and 0xFF == 0xFF }, "drawn, not blank")
    }

    @Test fun theThemeIconOnlyWhenInstalled() {
        val dir = java.nio.file.Files.createTempDirectory("larmu-icons")
        try {
            val env = mapOf("XDG_DATA_DIRS" to dir.toString())::get
            assertEquals("", StatusNotifierTray.installedIcon(env, home = dir.resolve("home")))
            java.nio.file.Files.createDirectories(dir.resolve("icons/hicolor/scalable/apps"))
            java.nio.file.Files.writeString(dir.resolve("icons/hicolor/scalable/apps/app.larmu.svg"), "<svg/>")
            assertEquals("app.larmu", StatusNotifierTray.installedIcon(env, home = dir.resolve("home")))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
