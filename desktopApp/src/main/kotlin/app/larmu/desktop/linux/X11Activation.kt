package app.larmu.desktop.linux

import java.awt.Component
import java.awt.Toolkit
import java.awt.Window
import java.lang.reflect.Method
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Bringing the window to the front when the app is started again (ubuntu-vm 0.1.1: GNOME only flagged it "needs attention").
 *
 * AWT's `toFront` raises the window and asks for focus directly, which a window manager that prevents focus stealing (GNOME's
 * Mutter, also for XWayland windows) answers by flagging the window instead. The app's windows are X11 ones even on a Wayland
 * session (JDK 17 AWT has no Wayland toolkit), so a Wayland `xdg_activation_v1` token cannot be used as such; what Mutter honours
 * for an X11 window is the X11 side of the same launch:
 * - the window's `_NET_STARTUP_ID` set to the launch's startup ID: Mutter activates it with the launch's time and workspace;
 * - `_NET_ACTIVE_WINDOW` from the application with a time no older than the person's last action: the launch's time (`_TIME` in
 *   its startup ID), or the X server's now when there is no launch to name (a start from a terminal, the tray's 열기);
 * - the startup notification's `remove` message, which ends the launch's busy feedback (the second process exits without a window).
 * GNOME sets the same ID in `DESKTOP_STARTUP_ID` and `XDG_ACTIVATION_TOKEN`; the second start passes it on ([fromEnvironment],
 * [app.larmu.desktop.SingleInstance]).
 *
 * AWT keeps the X11 calls in internal classes (`sun.awt`, `sun.awt.X11`, opened for this by the launcher's `--add-opens`), so
 * each step is reflective; anywhere else, or when a step fails, the plain `toFront` stays.
 */
object X11Activation {
    /** The launch's startup ID in this process's environment (the second start), checked by [sanitize]. */
    fun fromEnvironment(env: (String) -> String? = System::getenv): String? =
        sanitize(env("DESKTOP_STARTUP_ID")) ?: sanitize(env("XDG_ACTIVATION_TOKEN"))

    /** A startup ID as passed between the starts: printable ASCII without spaces, at most [MAX_ID] characters; else null. */
    fun sanitize(id: String?): String? = id?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_ID && it.all { c -> c in '!'..'~' } }

    /** The X server time a startup ID carries (`…_TIME<n>`, the startup-notification spec), when it carries one. */
    fun launchTime(startupId: String?): Long? =
        startupId?.substringAfterLast("_TIME", "")?.takeWhile { it.isDigit() }?.toLongOrNull()?.takeIf { it in 1..0xFFFF_FFFFL }

    /** `remove: ID="…"` as the startup-notification spec quotes it, NUL-terminated (the message [activate] ends the launch with). */
    fun removeMessage(startupId: String): ByteArray {
        val quoted = buildString {
            append("remove: ID=\"")
            startupId.forEach { c -> if (c == '"' || c == '\\') append('\\'); append(c) }
            append('"')
        }
        return quoted.toByteArray(Charsets.UTF_8) + 0.toByte()
    }

    /**
     * Asks the window manager to activate [window] (on the EDT, after `toFront`), with [startupId] the later start's launch, if
     * any. True when the requests were sent (not that the window manager granted them); false off X11 or when AWT's internals
     * are not reachable.
     */
    fun activate(window: Window, startupId: String?): Boolean {
        if (Toolkit.getDefaultToolkit().javaClass.name != XTOOLKIT || !window.isShowing) return false
        return runCatching { X11(window).activate(sanitize(startupId)) }.getOrDefault(false)
    }

    private class X11(window: Window) {
        private val toolkit = Class.forName(XTOOLKIT)
        private val wrapper = Class.forName("sun.awt.X11.XlibWrapper")
        private val atoms = Class.forName("sun.awt.X11.XAtom")
        private val messages = Class.forName("sun.awt.X11.XClientMessageEvent")
        private val display = toolkit.static("getDisplay") as Long
        private val root = toolkit.static("getDefaultRootWindow") as Long
        private val xid: Long = run {
            val accessor = Class.forName("sun.awt.AWTAccessor").static("getComponentAccessor")
            val peer = Class.forName("sun.awt.AWTAccessor\$ComponentAccessor").method("getPeer", Component::class.java).invoke(accessor, window)
            Class.forName("sun.awt.X11.XBaseWindow").method("getWindow").invoke(peer) as Long
        }

        fun activate(startupId: String?): Boolean {
            if (xid == 0L) return false
            val time = launchTime(startupId) ?: toolkit.static("getCurrentServerTime") as Long
            locked {
                if (startupId != null) {
                    val atom = atoms.method("get", String::class.java).invoke(null, "_NET_STARTUP_ID")
                    atoms.method("setPropertyUTF8", Long::class.javaPrimitiveType!!, String::class.java).invoke(atom, xid, startupId)
                }
                // Source 1: an application's own request (EWMH), with the time of the action that asked for it.
                send(atom("_NET_ACTIVE_WINDOW"), format = 32, longArrayOf(1, time, 0), SUBSTRUCTURE_MASKS)
                startupId?.let { id ->
                    removeMessage(id).toList().chunked(20).forEachIndexed { i, chunk ->
                        send(atom(if (i == 0) "_NET_STARTUP_INFO_BEGIN" else "_NET_STARTUP_INFO"), format = 8, pack(chunk), PROPERTY_CHANGE_MASK)
                    }
                }
                wrapper.method("XFlush", Long::class.javaPrimitiveType!!).invoke(null, display)
            }
            return true
        }

        private fun atom(name: String): Long {
            val atom = atoms.method("get", String::class.java).invoke(null, name)
            return atoms.method("getAtom").invoke(atom) as Long
        }

        /** A ClientMessage about this window, to the root window (where the window manager and launch monitors listen). */
        private fun send(type: Long, format: Int, data: LongArray, mask: Long) {
            val event = messages.getConstructor().newInstance()
            try {
                messages.method("zero").invoke(event)
                messages.method("set_type", Int::class.javaPrimitiveType!!).invoke(event, CLIENT_MESSAGE)
                messages.method("set_display", Long::class.javaPrimitiveType!!).invoke(event, display)
                messages.method("set_window", Long::class.javaPrimitiveType!!).invoke(event, xid)
                messages.method("set_message_type", Long::class.javaPrimitiveType!!).invoke(event, type)
                messages.method("set_format", Int::class.javaPrimitiveType!!).invoke(event, format)
                data.forEachIndexed { i, v -> messages.method("set_data", Int::class.javaPrimitiveType!!, Long::class.javaPrimitiveType!!).invoke(event, i, v) }
                val pData = messages.method("getPData").invoke(event) as Long
                wrapper.method("XSendEvent", Long::class.javaPrimitiveType!!, Long::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!,
                    Long::class.javaPrimitiveType!!, Long::class.javaPrimitiveType!!).invoke(null, display, root, false, mask, pData)
            } finally {
                messages.method("dispose").invoke(event)
            }
        }

        private inline fun locked(block: () -> Unit) {
            toolkit.static("awtLock")
            try { block() } finally { toolkit.static("awtUnlock") }
        }
    }

    /** Up to 20 bytes of a format-8 message as the longs of its data (its `b[20]` overlays `l[]`, in the machine's byte order). */
    internal fun pack(bytes: List<Byte>): LongArray {
        val buffer = ByteBuffer.allocate(24).order(ByteOrder.nativeOrder())
        bytes.take(20).forEach { buffer.put(it) }
        buffer.rewind()
        return LongArray(3) { buffer.long }
    }

    private fun Class<*>.method(name: String, vararg types: Class<*>): Method {
        var c: Class<*>? = this
        while (c != null) {
            val declaring: Class<*> = c
            runCatching { return declaring.getDeclaredMethod(name, *types).also { it.isAccessible = true } }
            c = declaring.superclass
        }
        return getMethod(name, *types).also { it.isAccessible = true }
    }

    private fun Class<*>.static(name: String): Any? = method(name).invoke(null)

    private const val XTOOLKIT = "sun.awt.X11.XToolkit"
    private const val MAX_ID = 256
    private const val CLIENT_MESSAGE = 33
    private const val SUBSTRUCTURE_MASKS = (1L shl 19) or (1L shl 20) // SubstructureNotify | SubstructureRedirect
    private const val PROPERTY_CHANGE_MASK = 1L shl 22
}
