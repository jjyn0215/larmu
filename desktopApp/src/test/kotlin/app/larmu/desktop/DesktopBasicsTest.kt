package app.larmu.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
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
        assertEquals(Path.of("/run/user/1000"), set.runtime)
        // The spec ignores relative values.
        assertEquals(Path.of("/home/u/.local/share/larmu"), DesktopPaths(env = mapOf("XDG_DATA_HOME" to "rel")::get, home = home).data)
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
