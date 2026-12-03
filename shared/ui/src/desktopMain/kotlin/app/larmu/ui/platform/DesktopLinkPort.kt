package app.larmu.ui.platform

import java.awt.Desktop
import java.io.File
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible

/**
 * Pages and mails on the desktop (the policies, the contact, the sign-in's browser): `xdg-open` on Linux, then AWT
 * (`Desktop.browse`/`mail`, which needs GNOME's libraries and so often fails elsewhere) when `xdg-open` is not there or answers
 * that it failed. The answer is the last one's, so a link nothing opens reaches the caller (its snackbar) as false.
 *
 * Each opening runs in [scope] to its end ([LinkPort]): a screen left while `xdg-open` is still answering only stops waiting,
 * and AWT still follows a failure, as a working `xdg-open` would have opened the page all the same (review of legal-followup,
 * M: intended, and held by DesktopLinkPortTest). [scope] is the app's, owned by whoever owns the app ([newScope]; the
 * desktop's graph, which cancels it when the app ends: then no opening goes on to AWT — review of legal-followup, M2). Never
 * fails: the answer is true or false.
 */
class DesktopLinkPort(
    private val scope: CoroutineScope,
    private val xdgOpen: suspend (String) -> Boolean? = { url -> DesktopOpen.xdgOpen(url) },
    private val awt: (CheckedLink) -> Boolean = DesktopOpen::awt,
) : LinkPort {
    override fun open(link: CheckedLink): Deferred<Boolean> = scope.async {
        if (xdgOpen(link.url) == true) return@async true
        ensureActive() // only the app's scope ending stops an opening: then AWT is not asked
        runCatching { awt(link) }.getOrDefault(false)
    }

    companion object {
        /** A scope for the openings, on Dispatchers.IO (`xdg-open`'s wait and AWT block); its owner cancels it when the app ends. */
        fun newScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + CoroutineName("links"))
    }
}

/** How the desktop opens a [CheckedLink] ([DesktopLinkPort]). */
internal object DesktopOpen {
    /** How long `xdg-open` has to say it failed. */
    val SETTLE: Duration = 5.seconds

    /**
     * `xdg-open [url]`: true when it opened it (exit 0, or still running after [settle]: some keep running while the browser
     * starts, review 2-10, so a late success does not open AWT's browser too), false when it failed within [settle], null where
     * there is none (not Linux, not installed). It reads /dev/null and writes nowhere, so it holds no pipe of the app's. The wait
     * is interrupted at once when cancelled; `xdg-open` itself is never stopped (it may be the browser's own launcher) and the
     * JDK reaps it when it ends. [command] is `xdg-open`'s place for tests.
     */
    suspend fun xdgOpen(url: String, settle: Duration = SETTLE, command: List<String> = listOf("xdg-open")): Boolean? {
        if (!System.getProperty("os.name").orEmpty().startsWith("Linux")) return null
        val process = try {
            ProcessBuilder(command + url).redirectInput(ProcessBuilder.Redirect.from(File("/dev/null")))
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectErrorStream(true).start()
        } catch (_: Exception) {
            return null
        }
        val exited = runInterruptible(Dispatchers.IO) { process.waitFor(settle.inWholeMilliseconds, TimeUnit.MILLISECONDS) }
        return !exited || process.exitValue() == 0
    }

    /** AWT's mail app for a mail, its browser for a page; false where the desktop has neither (headless, no handler). */
    fun awt(link: CheckedLink): Boolean = runCatching {
        if (!Desktop.isDesktopSupported()) return false
        val desktop = Desktop.getDesktop()
        if (!desktop.isSupported(if (link.isMail) Desktop.Action.MAIL else Desktop.Action.BROWSE)) return false
        if (link.isMail) desktop.mail(URI(link.url)) else desktop.browse(URI(link.url))
        true
    }.getOrDefault(false)
}
