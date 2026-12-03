package app.larmu.desktop.ring

import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.loadSvgPainter
import androidx.compose.ui.unit.Density

/**
 * The app's mark for the window and the tray: the dawn-bell icon (design/icon/v3-gemini/dawn-bell/favicon.svg, copied into the
 * jar at build time — one source), drawn by Compose's SVG loader. The packaged PNG icons come from the same file (L11).
 */
object LarmuMark {
    const val SVG = "/app/larmu/desktop/larmu.svg"

    fun painter(): Painter = requireNotNull(LarmuMark::class.java.getResourceAsStream(SVG)) { "icon missing" }.use { loadSvgPainter(it, Density(1f)) }
}
