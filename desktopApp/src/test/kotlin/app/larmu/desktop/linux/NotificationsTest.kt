package app.larmu.desktop.linux

import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** M10 L7b: ring notifications against a fake notification server on a private bus (plan §8 D-Bus). */
class NotificationsTest {
    private class FakeServer : FdoNotifications {
        val posted = mutableListOf<Triple<String, List<String>, Map<String, Variant<*>>>>()
        val closed = mutableListOf<UInt32>()
        private var next = 0L
        override fun Notify(appName: String, replacesId: UInt32, appIcon: String, summary: String, body: String, actions: List<String>,
                            hints: Map<String, Variant<*>>, expireTimeout: Int): UInt32 {
            synchronized(posted) { posted += Triple(summary, actions, hints) }
            return if (replacesId.toLong() != 0L) replacesId else UInt32(++next)
        }
        override fun CloseNotification(id: UInt32) { synchronized(closed) { closed += id } }
        override fun GetCapabilities(): List<String> = listOf("actions", "body")
        override fun getObjectPath() = RingNotifications.PATH
    }

    @Test fun criticalResidentWithActionsAndPressesComeBack() {
        if (!PrivateBus.available) return
        PrivateBus().use { bus ->
            val fake = FakeServer()
            DBusConnectionBuilder.forAddress(bus.address).withShared(false).build().use { server ->
                server.requestBusName(RingNotifications.BUS)
                server.exportObject(RingNotifications.PATH, fake)
                val pressed = CountDownLatch(1)
                var got: Pair<String, String>? = null
                RingNotifications(onAction = { key, action -> got = key to action; pressed.countDown() }, address = bus.address).use { n ->
                    assertTrue(n.available())
                    assertTrue(n.post("occ-1", "Wake", "07:00", listOf("default" to "Wake", "dismiss" to "해제", "snooze" to "스누즈 5분")))
                    val (summary, actions, hints) = fake.posted.single()
                    assertEquals("Wake", summary)
                    assertEquals(listOf("default", "Wake", "dismiss", "해제", "snooze", "스누즈 5분"), actions)
                    assertEquals(2.toByte(), hints["urgency"]!!.value)
                    assertEquals(true, hints["resident"]!!.value)
                    server.sendMessage(FdoNotifications.ActionInvoked(RingNotifications.PATH, UInt32(1), "dismiss"))
                    assertTrue(pressed.await(10, TimeUnit.SECONDS))
                    assertEquals("occ-1" to "dismiss", got)
                    n.close("occ-1")
                    assertEquals(listOf(UInt32(1)), fake.closed)
                }
            }
        }
    }

    @Test fun theClosedWindowNoticeIsAPlainNotification() {
        if (!PrivateBus.available) return
        PrivateBus().use { bus ->
            val fake = FakeServer()
            DBusConnectionBuilder.forAddress(bus.address).withShared(false).build().use { server ->
                server.requestBusName(RingNotifications.BUS)
                server.exportObject(RingNotifications.PATH, fake)
                RingNotifications(onAction = { _, _ -> }, address = bus.address).use { n ->
                    assertTrue(n.notice("창을 닫아도 알람은 울려요."))
                    val (summary, actions, hints) = fake.posted.single()
                    assertEquals("창을 닫아도 알람은 울려요.", summary)
                    assertTrue(actions.isEmpty(), "nothing to press")
                    assertEquals(1.toByte(), hints["urgency"]!!.value, "normal, not critical")
                    assertTrue("resident" !in hints)
                }
            }
        }
    }

    @Test fun withoutAServerItSaysSo() {
        if (!PrivateBus.available) return
        PrivateBus().use { bus ->
            RingNotifications(onAction = { _, _ -> }, address = bus.address).use { n ->
                assertFalse(n.available())
                assertFalse(n.post("occ-1", "Wake", "07:00", emptyList()))
            }
        }
    }
}
