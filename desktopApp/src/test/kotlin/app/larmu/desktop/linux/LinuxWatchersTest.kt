package app.larmu.desktop.linux

import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import java.nio.file.Files
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** M10 L6: waking from sleep (logind's PrepareForSleep on a private bus) and a changed system time zone. */
class LinuxWatchersTest {
    @Test fun logindWakeSignalReconciles() {
        if (!PrivateBus.available) return
        PrivateBus().use { bus ->
            val woke = CountDownLatch(1)
            val slept = AtomicInteger()
            LogindSleepWatcher(onWake = { woke.countDown() }, address = bus.address).use { watcher ->
                assertTrue(watcher.start())
                DBusConnectionBuilder.forAddress(bus.address).withShared(false).build().use { logind ->
                    logind.sendMessage(Login1Manager.PrepareForSleep("/org/freedesktop/login1", true).also { slept.incrementAndGet() })
                    logind.sendMessage(Login1Manager.PrepareForSleep("/org/freedesktop/login1", false))
                    assertTrue(woke.await(10, TimeUnit.SECONDS), "PrepareForSleep(false) reached the app")
                }
            }
            assertEquals(1, slept.get())
        }
    }

    @Test fun withoutABusItDoesNothing() {
        LogindSleepWatcher(onWake = {}, address = "unix:path=/nonexistent/larmu-test-bus").use { assertFalse(it.start()) }
    }

    @Test fun aChangedLocaltimeLinkIsReadAgain() {
        val dir = Files.createTempDirectory("larmu-zone")
        val saved = TimeZone.getDefault()
        try {
            val link = dir.resolve("localtime")
            Files.createSymbolicLink(link, java.nio.file.Path.of("/usr/share/zoneinfo/Asia/Seoul"))
            val changes = mutableListOf<String>()
            val watcher = ZoneWatcher(link) { changes += it }
            assertFalse(watcher.check())
            Files.delete(link)
            Files.createSymbolicLink(link, java.nio.file.Path.of("/usr/share/zoneinfo/Europe/Berlin"))
            assertTrue(watcher.check())
            assertEquals(1, changes.size)
            assertFalse(watcher.check(), "once")
        } finally {
            TimeZone.setDefault(saved)
            dir.toFile().deleteRecursively()
        }
    }
}
