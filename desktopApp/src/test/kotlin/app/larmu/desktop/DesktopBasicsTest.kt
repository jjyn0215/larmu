package app.larmu.desktop

import androidx.compose.ui.unit.dp
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** M10 L5: XDG paths, the single instance and the settings file. */
class DesktopBasicsTest {
    private val dir: Path = Files.createTempDirectory("larmu-basics")

    @AfterTest fun clean() { dir.toFile().deleteRecursively() }

    @Test fun xdgDirectoriesWithDefaults() {
        val home = Path.of("/home/u")
        val bare = DesktopPaths(env = { null }, home = home)
        assertEquals(Path.of("/home/u/.local/share/larmu/larmu.db"), bare.ledger)
        assertEquals(Path.of("/home/u/.config/larmu"), bare.config)
        assertEquals(Path.of("/home/u/.config/autostart"), bare.autostart)
        val set = DesktopPaths(env = mapOf("XDG_DATA_HOME" to "/d", "XDG_CONFIG_HOME" to "/c", "XDG_RUNTIME_DIR" to "/run/user/1000")::get, home = home)
        assertEquals(Path.of("/d/larmu"), set.data)
        assertEquals(Path.of("/c/larmu"), set.config)
        assertEquals(Path.of("/run/user/1000/larmu"), set.runtime, "its own directory in the session's (review 2-6)")
        // The spec ignores relative values.
        assertEquals(Path.of("/home/u/.local/share/larmu"), DesktopPaths(env = mapOf("XDG_DATA_HOME" to "rel")::get, home = home).data)
    }

    /** Review 2-3 and its follow-up: the main and ring windows fit the usable area (1366×768 at 150 %: about 911×480 under a panel). */
    @Test fun windowsFitTheUsableArea() {
        val wide = java.awt.Rectangle(0, 0, 1920, 1050)
        val (mainWide, _) = fitWindow(wide, 480, 800)
        assertEquals(androidx.compose.ui.unit.DpSize(480.dp, 800.dp), mainWide, "room enough: as designed")
        val small = java.awt.Rectangle(0, 32, 911, 480)
        val (main, at) = fitWindow(small, 480, 800)
        assertEquals(androidx.compose.ui.unit.DpSize(480.dp, 448.dp), main)
        assertEquals(androidx.compose.ui.window.WindowPosition(215.dp, 48.dp), at, "centred under the panel")
        assertEquals(androidx.compose.ui.unit.DpSize(440.dp, 448.dp), fitWindow(small, 440, 760).first, "the ring window too")
        assertEquals(java.awt.Dimension(360, 448), mainMinimum(small), "the smallest size fits as well")
        assertEquals(java.awt.Dimension(360, 480), mainMinimum(wide))
    }

    /** Review 2-6: the runtime directory is this user's own real directory, owner-only — a link or a file there stops the start. */
    @Test fun theRuntimeDirectoryIsCheckedBeforeUse() {
        val made = DesktopPaths.secureDir(dir.resolve("run-1"))
        assertEquals("rwx------", java.nio.file.attribute.PosixFilePermissions.toString(java.nio.file.Files.getPosixFilePermissions(made)))
        java.nio.file.Files.setPosixFilePermissions(made, java.nio.file.attribute.PosixFilePermissions.fromString("rwxrwxrwx"))
        DesktopPaths.secureDir(made)
        assertEquals("rwx------", java.nio.file.attribute.PosixFilePermissions.toString(java.nio.file.Files.getPosixFilePermissions(made)), "tightened again")
        val elsewhere = java.nio.file.Files.createDirectory(dir.resolve("elsewhere"))
        val link = java.nio.file.Files.createSymbolicLink(dir.resolve("run-link"), elsewhere)
        kotlin.test.assertFailsWith<IllegalStateException> { DesktopPaths.secureDir(link) }
        val file = java.nio.file.Files.createFile(dir.resolve("run-file"))
        kotlin.test.assertFailsWith<IllegalStateException> { DesktopPaths.secureDir(file) }
        kotlin.test.assertFailsWith<IllegalStateException> { DesktopPaths.secureDir(dir.resolve("run-2"), user = "someone-else") }
    }

    /** Review 2-6: every later start asks again, also while the window is shown (it comes to the front each time), on the EDT. */
    @Test fun everyLaterStartRaisesTheWindowOnTheEdt() {
        val first = assertNotNull(SingleInstance.acquire(dir))
        val raise = WindowRaise()
        val onEdt = java.util.concurrent.CopyOnWriteArrayList<Boolean>()
        val seen = CountDownLatch(2)
        first.listen { raise.request() }
        // Every increment counts, not every change seen: when the EDT starts late (a cold JVM on CI) both requests can be
        // counted between two looks, 0 → 2 at once, and counting changes saw only one of them.
        val watcher = Thread {
            var last = 0
            while (seen.count > 0) {
                val v = raise.requests.value
                while (last < v) { last++; onEdt += raise.lastOnEdt; seen.countDown() }
                Thread.sleep(10)
            }
        }
        watcher.isDaemon = true
        watcher.start()
        assertNull(SingleInstance.acquire(dir))
        Thread.sleep(300)
        assertNull(SingleInstance.acquire(dir))
        assertTrue(seen.await(5, TimeUnit.SECONDS), "both starts raised the window")
        assertEquals(2, raise.requests.value)
        assertTrue(onEdt.all { it }, "counted on the EDT")
        first.close()
    }

    @Test fun aSecondStartAsksTheFirstToShowItself() {
        val first = assertNotNull(SingleInstance.acquire(dir))
        val shown = CountDownLatch(1)
        first.listen { shown.countDown() }
        assertNull(SingleInstance.acquire(dir), "the lock is held")
        assertTrue(shown.await(5, TimeUnit.SECONDS), "the first instance was asked to show its window")
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(dir)))
        first.close()
        val again = assertNotNull(SingleInstance.acquire(dir), "free again once the first ends (a stale socket is replaced)")
        again.close()
    }

    /** ubuntu-vm 0.1.1: a later start passes its launch (startup ID) on, which the first needs to come forward under GNOME. */
    @Test fun aLaterStartPassesItsLaunchOn() {
        val first = assertNotNull(SingleInstance.acquire(dir, startupId = null))
        val got = java.util.concurrent.LinkedBlockingQueue<String>()
        first.listen { id -> got += id ?: "none" }
        assertNull(SingleInstance.acquire(dir, startupId = "gnome-shell/Larmu/2345-0-vm_TIME123456"))
        assertEquals("gnome-shell/Larmu/2345-0-vm_TIME123456", got.poll(5, TimeUnit.SECONDS))
        assertNull(SingleInstance.acquire(dir, startupId = null))
        assertEquals("none", got.poll(5, TimeUnit.SECONDS))
        assertNull(SingleInstance.acquire(dir, startupId = "not one"))
        assertEquals("none", got.poll(5, TimeUnit.SECONDS), "what is not a startup ID is not passed on")
        first.close()
    }

    /** A 0.1.1 instance reads 16 bytes and trims them: a newer start's request still says show to it (an upgrade while it runs). */
    @Test fun aRequestStillReadsAsShowToTheOldInstance() {
        val request = SingleInstance.request("x_TIME1")
        assertEquals(SingleInstance.SHOW, String(request, 0, 16, Charsets.US_ASCII).trim())
        assertEquals(SingleInstance.SHOW to "x_TIME1", SingleInstance.parse(String(request, Charsets.US_ASCII)))
        assertEquals(SingleInstance.SHOW to null, SingleInstance.parse("show"), "an old start's request")
    }

    /** ubuntu-vm 0.1.1: larmu.db was 664 (the umask's); new and existing ledgers are the user's alone, SQLite's side files too. */
    @Test fun theLedgerIsOwnerOnly() {
        val fresh = dir.resolve("data/larmu.db")
        val old = dir.resolve("old/larmu.db")
        DesktopPaths.privateDir(fresh.parent)
        DesktopPaths.privateDir(old.parent)
        Files.createFile(old, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-rw-r--")))
        Files.createFile(old.resolveSibling("larmu.db-journal"), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-rw-r--")))
        for (file in listOf(fresh, old)) {
            val host = app.larmu.desktop.engine.DesktopEngineHost(file, { h -> app.larmu.desktop.engine.DesktopRinging(h) { error("no ring here") } }, log = { _, _ -> })
            try {
                host.call { it.status() } // opens and migrates the ledger
            } finally {
                host.close()
            }
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)), "$file")
        }
        Files.list(old.parent).use { s -> s.forEach { f -> assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(f)), "$f") } }
        // Gemini review L5: a side file that is not there is not made by narrowing it.
        DesktopPaths.narrowFile(old.resolveSibling("larmu.db-wal"))
        assertFalse(Files.exists(old.resolveSibling("larmu.db-wal")))
    }

    @Test fun settingsFileIsOwnerOnlyAndAtomic() {
        val file = dir.resolve("cfg/settings.properties")
        val prefs = PrefsFile(file)
        prefs.edit { it["a"] = "1"; it["b"] = "2" }
        prefs.edit { it["a"] = null }
        assertEquals(setOf("b"), PrefsFile(file).keys())
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.parent)))
        assertTrue(Files.list(file.parent).use { s -> s.noneMatch { it.fileName.toString().endsWith(".tmp") } })
    }
}
