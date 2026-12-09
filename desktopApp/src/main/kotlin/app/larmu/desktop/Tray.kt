package app.larmu.desktop

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.larmu.desktop.linux.Pixmap
import app.larmu.desktop.linux.StatusNotifierTray
import app.larmu.desktop.ring.LarmuMark
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest
import java.awt.image.BufferedImage
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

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

/** Which tray [keepTray] shows, by the engine log's name for it. */
internal enum class TrayKind(val event: String) { SNI("TRAY_SNI"), XEMBED("TRAY_XEMBED"), NONE("TRAY_UNAVAILABLE") }

/**
 * The tray kept to what the session has (Gemini review M3: decided once at start, an autostarted app whose session's
 * AppIndicator extension came up a little later kept AWT's cut icon all session): a StatusNotifierItem from [sni] while [hosts]
 * says a host is there, else AWT's tray from [awt], else none. A host that comes takes over from AWT's icon (the item first, so
 * one refused leaves AWT's as it is); a host gone for [grace] (the item closed) gives way to AWT's tray. A host away for less —
 * GNOME Shell restarting on X11, the item registers with the new watcher by itself — changes nothing; the first answer counts
 * at once. [shown] hears each tray put up; the one shown is closed when this is cancelled. On the EDT ([awt] is AWT's).
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun keepTray(hosts: Flow<Boolean>, sni: suspend () -> TrayMenu?, awt: suspend () -> TrayMenu?,
                              shown: (TrayMenu?, TrayKind) -> Unit, grace: Duration = 5.seconds) {
    var current: TrayMenu? = null
    var kind: TrayKind? = null
    suspend fun fallBack() {
        current?.close()
        current = null
        val tray = awt()
        val now = if (tray != null) TrayKind.XEMBED else TrayKind.NONE
        current = tray
        kind = now
        shown(tray, now)
    }
    var first = true
    try {
        hosts.transformLatest { host ->
            val settle = !host && !first
            first = false
            if (settle) delay(grace)
            emit(host)
        }.distinctUntilChanged().collect { host ->
            when {
                host && kind != TrayKind.SNI -> {
                    val item = sni()
                    if (item != null) {
                        current?.close()
                        current = item
                        kind = TrayKind.SNI
                        shown(item, TrayKind.SNI)
                    } else if (kind == null) {
                        fallBack()
                    }
                }
                !host && (kind == null || kind == TrayKind.SNI) -> fallBack()
            }
        }
    } finally {
        current?.close()
    }
}
