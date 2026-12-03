package app.larmu.ui.platform

import java.awt.Desktop
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Opening a page or a mail on the desktop: `xdg-open` on Linux, else AWT (`Desktop.browse`/`mail`, which needs GNOME's
 * libraries and so often fails elsewhere). `xdg-open` is left to run on its own (some keep running while the browser starts,
 * review 2-10); an answer within [SETTLE_SECONDS] that it failed tries AWT. Shared by [DesktopLinkPort] and the desktop's
 * sign-in browser.
 */
object DesktopOpen {
    const val SETTLE_SECONDS = 5L

    /** `xdg-open [url]` started, or null where there is none (not Linux, not installed). */
    fun startXdgOpen(url: String): Process? {
        if (!System.getProperty("os.name").orEmpty().startsWith("Linux")) return null
        return runCatching {
            ProcessBuilder("xdg-open", url).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        }.getOrNull()
    }

    /** False only when [p] answered within [seconds] that it failed. */
    fun settled(p: Process, seconds: Long = SETTLE_SECONDS): Boolean =
        runCatching { !p.waitFor(seconds, TimeUnit.SECONDS) || p.exitValue() == 0 }.getOrDefault(false)

    /** AWT's mail app for `mailto:`, its browser otherwise; false where the desktop has neither (headless, no handler). */
    fun awt(uri: URI): Boolean = runCatching {
        if (!Desktop.isDesktopSupported()) return false
        val desktop = Desktop.getDesktop()
        when {
            uri.scheme == "mailto" && desktop.isSupported(Desktop.Action.MAIL) -> desktop.mail(uri)
            uri.scheme != "mailto" && desktop.isSupported(Desktop.Action.BROWSE) -> desktop.browse(uri)
            else -> return false
        }
        true
    }.getOrDefault(false)

    /** Waits for `xdg-open` (up to [SETTLE_SECONDS]), so off the UI thread: the sign-in's browser. */
    fun openBlocking(url: String): Boolean =
        startXdgOpen(url)?.let(::settled) == true || runCatching { awt(URI(url)) }.getOrDefault(false)
}

/**
 * The policies and the contact mail (`https:` and `mailto:` only, as [AndroidLinkPort]). Called on the UI thread, so it does
 * not wait for `xdg-open`: started, it counts as opened and [watch] tries AWT if it fails within [DesktopOpen.SETTLE_SECONDS];
 * not started (no `xdg-open`), AWT answers at once.
 */
class DesktopLinkPort(
    private val launch: (String) -> Process? = DesktopOpen::startXdgOpen,
    private val awt: (URI) -> Boolean = DesktopOpen::awt,
    private val watch: (Runnable) -> Unit = { Thread(it, "larmu-xdg-open").apply { isDaemon = true }.start() },
) : LinkPort {
    override fun open(url: String): Boolean {
        val uri = allowed(url) ?: return false
        val process = launch(uri.toString()) ?: return awt(uri)
        watch { if (!DesktopOpen.settled(process)) awt(uri) }
        return true
    }

    companion object {
        /** [LarmuLinks.openable] as a [URI]; null for anything else. */
        fun allowed(url: String): URI? = if (LarmuLinks.openable(url)) runCatching { URI(url) }.getOrNull() else null
    }
}
