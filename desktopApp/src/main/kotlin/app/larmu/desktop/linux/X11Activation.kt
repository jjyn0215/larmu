package app.larmu.desktop.linux

import java.awt.Component
import java.awt.Toolkit
import java.awt.Window
import java.lang.reflect.Constructor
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
 * each step is reflective ([Binding], every handle made accessible: a public member of a class in a package that is only opened,
 * not exported, needs it as much as a private one); anywhere else, or when a step fails, the plain `toFront` stays and the
 * failure is said once on stderr (the session's journal), not swallowed.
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
     * are not reachable (said once: [warning]).
     */
    fun activate(window: Window, startupId: String?): Boolean {
        if (Toolkit.getDefaultToolkit().javaClass.name != XTOOLKIT || !window.isShowing) return false
        return runCatching { binding.getOrThrow().activate(window, sanitize(startupId)) }.getOrElse { warning.failed(it); false }
    }

    private val binding: Result<Binding> by lazy { runCatching { Binding() } }

    /** `--self-check`: the binding as this runtime and launcher reach it, a ClientMessage made and freed (no X server needed). */
    internal fun selfCheck(): Boolean = Binding().clientMessage(0, 0, 0, 32, LongArray(3)) { _, pData -> pData != 0L }

    internal val warning = OnceWarning("larmu: the window could not be activated through X11, toFront only")

    /** A failure said the first time only (stderr: the session's journal), with its cause; the later ones are counted, not said. */
    internal class OnceWarning(private val what: String, private val say: (String) -> Unit = System.err::println) {
        private val said = java.util.concurrent.atomic.AtomicBoolean(false)

        fun failed(error: Throwable) {
            if (!said.compareAndSet(false, true)) return
            val cause = generateSequence(error) { (it as? java.lang.reflect.InvocationTargetException)?.targetException ?: it.cause?.takeIf { c -> c !== it } }
                .take(4).joinToString(" <- ") { "${it.javaClass.name}: ${it.message}" }
            say("$what ($cause)")
        }
    }

    /**
     * AWT's X11 internals as [activate] uses them, each class, constructor and method looked up by its signature once and made
     * accessible; constructing it throws at the first one missing or closed (no `--add-opens`). Loaded without initializing
     * (tests check the binding without an X server).
     */
    internal class Binding {
        init { Class.forName("java.awt.Toolkit") } // AWT's native library, which the X11 wrappers' natives are found in
        private val toolkit = load(XTOOLKIT)
        private val wrapper = load("sun.awt.X11.XlibWrapper")
        private val atoms = load("sun.awt.X11.XAtom")
        private val messages = load("sun.awt.X11.XClientMessageEvent")
        private val getDisplay = toolkit.method("getDisplay")
        private val getRootWindow = toolkit.method("getDefaultRootWindow")
        private val getServerTime = toolkit.method("getCurrentServerTime")
        private val awtLock = toolkit.method("awtLock")
        private val awtUnlock = toolkit.method("awtUnlock")
        private val componentAccessor = load("sun.awt.AWTAccessor").method("getComponentAccessor")
        private val getPeer = load("sun.awt.AWTAccessor\$ComponentAccessor").method("getPeer", Component::class.java)
        private val peerWindow = load("sun.awt.X11.XBaseWindow").method("getWindow")
        private val atomNamed = atoms.method("get", String::class.java)
        private val atomId = atoms.method("getAtom")
        private val setPropertyUTF8 = atoms.method("setPropertyUTF8", LONG, String::class.java)
        private val newMessage: Constructor<*> = messages.getDeclaredConstructor().apply { isAccessible = true }
        private val zero = messages.method("zero")
        private val setType = messages.method("set_type", INT)
        private val setDisplay = messages.method("set_display", LONG)
        private val setWindow = messages.method("set_window", LONG)
        private val setMessageType = messages.method("set_message_type", LONG)
        private val setFormat = messages.method("set_format", INT)
        private val setData = messages.method("set_data", INT, LONG)
        private val getPData = messages.method("getPData")
        private val dispose = messages.method("dispose")
        private val sendEvent = wrapper.method("XSendEvent", LONG, LONG, Boolean::class.javaPrimitiveType!!, LONG, LONG)
        private val flush = wrapper.method("XFlush", LONG)

        fun activate(window: Window, startupId: String?): Boolean {
            val peer = getPeer.invoke(componentAccessor.invoke(null), window) ?: return false
            val xid = peerWindow.invoke(peer) as Long
            if (xid == 0L) return false
            val display = getDisplay.invoke(null) as Long
            val root = getRootWindow.invoke(null) as Long
            val time = launchTime(startupId) ?: getServerTime.invoke(null) as Long
            locked {
                if (startupId != null) setPropertyUTF8.invoke(atomNamed.invoke(null, "_NET_STARTUP_ID"), xid, startupId)
                // Source 1: an application's own request (EWMH), with the time of the action that asked for it.
                send(display, root, xid, atom("_NET_ACTIVE_WINDOW"), format = 32, longArrayOf(1, time, 0), SUBSTRUCTURE_MASKS)
                startupId?.let { id ->
                    removeMessage(id).toList().chunked(20).forEachIndexed { i, chunk ->
                        val type = atom(if (i == 0) "_NET_STARTUP_INFO_BEGIN" else "_NET_STARTUP_INFO")
                        send(display, root, xid, type, format = 8, pack(chunk), PROPERTY_CHANGE_MASK)
                    }
                }
                flush.invoke(null, display)
            }
            return true
        }

        private fun atom(name: String): Long = atomId.invoke(atomNamed.invoke(null, name)) as Long

        /** A ClientMessage about [xid], to the root window (where the window manager and launch monitors listen). */
        private fun send(display: Long, root: Long, xid: Long, type: Long, format: Int, data: LongArray, mask: Long) =
            clientMessage(display, xid, type, format, data) { _, pData -> sendEvent.invoke(null, display, root, false, mask, pData) }

        /** An `XClientMessageEvent` filled in, given to [use] with its native address, and freed afterwards whatever happens. */
        internal fun <T> clientMessage(display: Long, xid: Long, type: Long, format: Int, data: LongArray, use: (event: Any, pData: Long) -> T): T {
            require(data.size <= 5) { "a ClientMessage carries five longs" }
            val event = newMessage.newInstance()
            try {
                zero.invoke(event)
                setType.invoke(event, CLIENT_MESSAGE)
                setDisplay.invoke(event, display)
                setWindow.invoke(event, xid)
                setMessageType.invoke(event, type)
                setFormat.invoke(event, format)
                data.forEachIndexed { i, v -> setData.invoke(event, i, v) }
                return use(event, getPData.invoke(event) as Long)
            } finally {
                dispose.invoke(event)
            }
        }

        private inline fun locked(block: () -> Unit) {
            awtLock.invoke(null)
            try { block() } finally { awtUnlock.invoke(null) }
        }

        private fun load(name: String): Class<*> = Class.forName(name, false, X11Activation::class.java.classLoader)
    }

    /** Up to 20 bytes of a format-8 message as the longs of its data (its `b[20]` overlays `l[]`, in the machine's byte order). */
    internal fun pack(bytes: List<Byte>): LongArray {
        val buffer = ByteBuffer.allocate(24).order(ByteOrder.nativeOrder())
        bytes.take(20).forEach { buffer.put(it) }
        buffer.rewind()
        return LongArray(3) { buffer.long }
    }

    /** [name] with [types] declared by this class or a superclass (an interface's: as a public member), made accessible. */
    private fun Class<*>.method(name: String, vararg types: Class<*>): Method {
        val declared = generateSequence(this) { it.superclass }.firstNotNullOfOrNull { c ->
            try { c.getDeclaredMethod(name, *types) } catch (_: NoSuchMethodException) { null }
        }
        return (declared ?: getMethod(name, *types)).apply { isAccessible = true }
    }

    private val LONG = Long::class.javaPrimitiveType!!
    private val INT = Int::class.javaPrimitiveType!!
    private const val XTOOLKIT = "sun.awt.X11.XToolkit"
    private const val MAX_ID = 256
    internal const val CLIENT_MESSAGE = 33
    private const val SUBSTRUCTURE_MASKS = (1L shl 19) or (1L shl 20) // SubstructureNotify | SubstructureRedirect
    private const val PROPERTY_CHANGE_MASK = 1L shl 22
}
