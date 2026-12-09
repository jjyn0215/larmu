package app.larmu.desktop

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.larmu.desktop.linux.Pixmap
import app.larmu.desktop.linux.StatusNotifierTray
import app.larmu.desktop.ring.LarmuMark
import java.awt.image.BufferedImage

/** The tray's menu (열기, Larmu 종료), whichever tray shows it. */
interface TrayMenu : AutoCloseable {
    /** The labels in the app's language (again when it changes). */
    fun relabel(open: String, quit: String)
}

/**
 * The tray where the session has no StatusNotifierItem host ([StatusNotifierTray] first): AWT's XEmbed tray icon. A tray that
 * refuses it — none running, a broken one — only means no icon (review 2-10): null. On the EDT.
 */
internal fun awtTray(open: String, quit: String, onOpen: () -> Unit, onQuit: () -> Unit): TrayMenu? = runCatching {
    check(java.awt.SystemTray.isSupported()) { "no tray" }
    val openItem = java.awt.MenuItem(open).apply { addActionListener { onOpen() } }
    val quitItem = java.awt.MenuItem(quit).apply { addActionListener { onQuit() } }
    val image = LarmuMark.painter().toAwtImage(Density(1f), LayoutDirection.Ltr, Size(64f, 64f))
    val popup = java.awt.PopupMenu().apply { add(openItem); add(quitItem) }
    val icon = java.awt.TrayIcon(image, "Larmu", popup).apply { isImageAutoSize = true; addActionListener { onOpen() } }
    java.awt.SystemTray.getSystemTray().add(icon)
    object : TrayMenu {
        override fun relabel(open: String, quit: String) { openItem.label = open; quitItem.label = quit }
        override fun close() { runCatching { java.awt.SystemTray.getSystemTray().remove(icon) } }
    }
}.getOrNull()

/** The mark as StatusNotifierItem pixmaps, for hosts without the installed theme icon (a host picks the size its panel needs). */
internal fun markPixmaps(sizes: List<Int> = listOf(16, 22, 24, 32, 48, 64)): List<Pixmap> {
    val mark = LarmuMark.painter()
    return sizes.map { s ->
        val drawn = mark.toAwtImage(Density(1f), LayoutDirection.Ltr, Size(s.toFloat(), s.toFloat()))
        val argb = BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB).apply { createGraphics().apply { drawImage(drawn, 0, 0, null); dispose() } }
        StatusNotifierTray.pixmap(argb)
    }
}
