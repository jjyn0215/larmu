package app.larmu.ui.platform

import java.awt.Desktop
import java.net.URI

/** The system's browser and mail app through AWT; false where the desktop has neither (headless, no handler). */
class DesktopLinkPort : LinkPort {
    override fun open(url: String): Boolean = runCatching {
        if (!Desktop.isDesktopSupported()) return false
        val desktop = Desktop.getDesktop()
        val uri = URI(url)
        when {
            uri.scheme == "mailto" && desktop.isSupported(Desktop.Action.MAIL) -> desktop.mail(uri)
            uri.scheme == "https" && desktop.isSupported(Desktop.Action.BROWSE) -> desktop.browse(uri)
            else -> return false
        }
        true
    }.getOrDefault(false)
}
