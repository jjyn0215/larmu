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

    @Test fun theInterfacesOfThisMachineAreRead() {
        DesktopConnectivity.anInterfaceUp() // reads without throwing, whatever the answer here
    }
}
