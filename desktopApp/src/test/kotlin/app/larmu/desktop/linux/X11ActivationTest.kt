package app.larmu.desktop.linux

import java.lang.management.ManagementFactory
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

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

    /**
     * Gemini review H1: the binding as the launcher runs it (this JVM has its `--add-opens`, build.gradle.kts): every class,
     * constructor and method found by its signature and accessible, and a ClientMessage made, filled in, read back and freed —
     * a step that only failed inside [X11Activation.activate]'s catch would have stayed unseen.
     */
    @Test fun theBindingHoldsUnderTheLaunchersFlags() {
        val args = ManagementFactory.getRuntimeMXBean().inputArguments
        assertContains(args, "--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED")
        assertContains(args, "--add-opens=java.desktop/sun.awt=ALL-UNNAMED")
        val binding = X11Activation.Binding()
        val read = binding.clientMessage(display = 7, xid = 0x4a00003, type = 301, format = 32, data = longArrayOf(1, 0xFFFF_FFFFL, 0)) { event, pData ->
            assertNotEquals(0L, pData, "native memory behind the event")
            fun get(name: String, vararg args: Any): Any = event.javaClass.getMethod(name, *args.map { if (it is Int) Int::class.javaPrimitiveType!! else it.javaClass }.toTypedArray()).invoke(event, *args)
            listOf(get("get_type"), get("get_display"), get("get_window"), get("get_message_type"), get("get_format"), get("get_data", 0), get("get_data", 1), get("get_data", 2))
        }
        assertEquals(listOf<Any>(X11Activation.CLIENT_MESSAGE, 7L, 0x4a00003L, 301L, 32, 1L, 0xFFFF_FFFFL, 0L), read)
        // Freed when the use fails too.
        assertFailsWith<IllegalStateException> { binding.clientMessage(0, 0, 0, 8, X11Activation.pack(List(20) { 1.toByte() })) { _, _ -> error("send failed") } }
    }

    @Test fun aFailureIsSaidOnceWithItsCause() {
        val said = mutableListOf<String>()
        val warning = X11Activation.OnceWarning("activation") { said += it }
        warning.failed(java.lang.reflect.InvocationTargetException(IllegalAccessException("closed")))
        warning.failed(IllegalStateException("again"))
        assertEquals(1, said.size, said.toString())
        assertTrue(said.single().startsWith("activation ("), said.single())
        assertContains(said.single(), "java.lang.IllegalAccessException: closed")
    }
}
