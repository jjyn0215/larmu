package app.larmu.ui.platform

import java.awt.Desktop
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
 * The policies and the contact mail (`https:` and `mailto:` only, as [AndroidLinkPort]). Waits off the UI thread ([io]): `xdg-open`
 * that fails within [settleSeconds] (or is not there) is followed by AWT, and the answer is the last one's, so a link that nothing
 * opens reports false to the caller (its snackbar). `xdg-open` still running after [settleSeconds] counts as opened (some keep
 * running while the browser starts), so a late success does not open AWT's browser too.
 */
class DesktopLinkPort(
    private val launch: (String) -> Process? = DesktopOpen::startXdgOpen,
    private val awt: (URI) -> Boolean = DesktopOpen::awt,
    private val settleSeconds: Long = DesktopOpen.SETTLE_SECONDS,
    private val io: CoroutineContext = Dispatchers.IO,
) : LinkPort {
    override suspend fun open(url: String): Boolean {
        val uri = allowed(url) ?: return false
        return withContext(io) {
            launch(uri.toString())?.let { DesktopOpen.settled(it, settleSeconds) } == true || runCatching { awt(uri) }.getOrDefault(false)
        }
    }

    companion object {
        /** [LarmuLinks.openable] as a [URI]; null for anything else. */
        fun allowed(url: String): URI? = if (LarmuLinks.openable(url)) runCatching { URI(url) }.getOrNull() else null
    }
}
