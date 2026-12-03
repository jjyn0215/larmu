package app.larmu.desktop

import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** M10 L10 (U1): closing the window keeps the app unless switched off; without a tray it says so once. */
class WindowCloseTest {
    private val dir = Files.createTempDirectory("larmu-close")
    private val paths = DesktopPaths(env = { name -> if (name.startsWith("XDG_")) dir.resolve(name.lowercase()).toString() else null }, home = dir)

    @AfterTest fun clean() { dir.toFile().deleteRecursively() }

    @Test fun noTrayNoticeOnceThenQuietAndOffQuits() = DesktopGraph(paths, ledger = null, systemWatchers = false).use { graph ->
        var notices = 0
        assertTrue(graph.windowClosed(trayAvailable = false) { notices++; true }, "stays running (U1 default)")
        assertTrue(graph.windowClosed(trayAvailable = false) { notices++; true })
        assertEquals(1, notices, "said once")
        assertTrue(DesktopGraph(paths, ledger = null, systemWatchers = false).use { it.closedNoticeShown }, "remembered across starts")
        graph.setKeepRunning(false)
        assertFalse(graph.windowClosed(trayAvailable = false) { notices++; true }, "ring with the window closed off: quit")
        assertEquals(1, notices)
    }

    @Test fun withATrayNoNotice() = DesktopGraph(paths, ledger = null, systemWatchers = false).use { graph ->
        var notices = 0
        assertTrue(graph.windowClosed(trayAvailable = true) { notices++; true })
        assertEquals(0, notices)
        assertFalse(graph.closedNoticeShown)
    }
}
