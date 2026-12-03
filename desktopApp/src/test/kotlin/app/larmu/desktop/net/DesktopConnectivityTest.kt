package app.larmu.desktop.net

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Review 2-10: online as NetworkManager says, else as the interfaces say (it was always online). */
class DesktopConnectivityTest {
    @Test fun networkManagerFirstThenTheInterfaces() {
        var nm: Int? = 70
        var up = false
        val c = DesktopConnectivity(networkManager = { nm }, interfaces = { up }, start = false)
        assertTrue(c.online.value, "CONNECTED_GLOBAL")
        nm = 50
        assertTrue(c.check(), "connected locally: a LAN or tailnet server may answer")
        nm = 20
        assertFalse(c.check(), "disconnected")
        assertFalse(c.online.value)
        nm = null
        assertFalse(c.check(), "no NetworkManager: no interface up")
        up = true
        assertTrue(c.check(), "an interface up")
    }

    /** Re-review note: nothing is read on the constructing thread; the first read is the background thread's, close lets go of the bus. */
    @Test fun readOffTheCallersThreadAndClosedWithTheBus() {
        val caller = Thread.currentThread()
        val readOn = java.util.concurrent.CopyOnWriteArrayList<Thread>()
        var released = 0
        val c = DesktopConnectivity(networkManager = { readOn += Thread.currentThread(); 20 }, interfaces = { true }, everyMillis = 50, release = { released++ })
        val until = System.currentTimeMillis() + 3_000
        while (c.online.value && System.currentTimeMillis() < until) Thread.sleep(10)
        assertFalse(c.online.value, "the background read came")
        assertTrue(readOn.isNotEmpty() && readOn.none { it === caller })
        c.close()
        kotlin.test.assertEquals(1, released)
    }

    @Test fun theInterfacesOfThisMachineAreRead() {
        DesktopConnectivity.anInterfaceUp() // reads without throwing, whatever the answer here
    }
}
