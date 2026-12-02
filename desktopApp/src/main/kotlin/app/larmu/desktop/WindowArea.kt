package app.larmu.desktop

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPosition
import java.awt.Rectangle

/** Space kept round a window inside the usable area. */
const val WINDOW_MARGIN = 16

/**
 * A window of up to [width]×[height] inside [area] (the usable part of a screen, in window units) with [WINDOW_MARGIN] round it,
 * centred there — never larger than the screen: 1366×768 at 150 % leaves about 911×480 (review 2-3, the main window too).
 */
fun fitWindow(area: Rectangle, width: Int, height: Int, minSide: Int = 320): Pair<DpSize, WindowPosition> {
    val w = minOf(width, area.width - 2 * WINDOW_MARGIN).coerceAtLeast(minSide)
    val h = minOf(height, area.height - 2 * WINDOW_MARGIN).coerceAtLeast(minSide)
    return DpSize(w.dp, h.dp) to WindowPosition((area.x + (area.width - w) / 2).dp, (area.y + (area.height - h) / 2).dp)
}

/** The main window's smallest size: 360×480, less where the usable area is smaller. */
fun mainMinimum(area: Rectangle): java.awt.Dimension =
    java.awt.Dimension(minOf(360, area.width - 2 * WINDOW_MARGIN).coerceAtLeast(320), minOf(480, area.height - 2 * WINDOW_MARGIN).coerceAtLeast(320))

/** The usable area of the screen the pointer is on (where the person is), else the default screen's; in window units (dp). */
fun workArea(): Rectangle = runCatching {
    val device = java.awt.MouseInfo.getPointerInfo()?.device ?: java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice
    val conf = device.defaultConfiguration
    val b = conf.bounds
    val i = java.awt.Toolkit.getDefaultToolkit().getScreenInsets(conf)
    Rectangle(b.x + i.left, b.y + i.top, b.width - i.left - i.right, b.height - i.top - i.bottom)
}.getOrDefault(Rectangle(0, 0, 1366, 768))
