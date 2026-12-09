package app.larmu.desktop.linux

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A later start's launch, as the first instance hands it to the window manager (ubuntu-vm 0.1.1: GNOME only flagged the window). */
class X11ActivationTest {
    @Test fun theLaunchTimeComesFromTheStartupId() {
        assertEquals(123456L, X11Activation.launchTime("gnome-shell/Larmu/2345-0-vm_TIME123456"))
        assertNull(X11Activation.launchTime("0b5d8b6e-6c2a-4d6f-9e0a-1b2c3d4e5f60"), "a Wayland token without a time")
        assertNull(X11Activation.launchTime("x_TIME"))
        assertNull(X11Activation.launchTime(null))
    }

    @Test fun onlyPlainIdsArePassedOn() {
        assertEquals("abc_TIME1", X11Activation.sanitize(" abc_TIME1\n"))
        assertNull(X11Activation.sanitize("a b"))
        assertNull(X11Activation.sanitize("é"))
        assertNull(X11Activation.sanitize("x".repeat(257)))
        assertNull(X11Activation.sanitize(""))
        assertEquals("x11", X11Activation.fromEnvironment(mapOf("DESKTOP_STARTUP_ID" to "x11", "XDG_ACTIVATION_TOKEN" to "wl")::get))
        assertEquals("wl", X11Activation.fromEnvironment(mapOf("XDG_ACTIVATION_TOKEN" to "wl")::get), "GNOME sets both to the same ID")
        assertNull(X11Activation.fromEnvironment { null })
    }

    @Test fun theLaunchEndsWithItsRemoveMessage() {
        val bytes = X11Activation.removeMessage("a\"b\\c")
        assertEquals("remove: ID=\"a\\\"b\\\\c\"", String(bytes, 0, bytes.size - 1, Charsets.UTF_8))
        assertEquals(0, bytes.last().toInt(), "NUL-terminated")
        // 20 bytes per ClientMessage, as the longs of its data in the machine's order.
        val packed = X11Activation.pack("remove: ID=\"abcdefgh".toByteArray().toList())
        val back = ByteBuffer.allocate(24).order(ByteOrder.nativeOrder()).apply { packed.forEach { putLong(it) } }.array().copyOf(20)
        assertEquals("remove: ID=\"abcdefgh", String(back))
    }
}
