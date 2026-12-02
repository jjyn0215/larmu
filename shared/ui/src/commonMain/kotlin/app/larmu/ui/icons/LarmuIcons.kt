package app.larmu.ui.icons

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.larmu.ui.theme.LocalLiveColors

/** A line icon of the design (24×24 view box, 1.7 stroke, round caps and joins). [mirrored]: flips in RTL (arrows). */
@Immutable
class LarmuIcon internal constructor(val name: String, internal val paths: List<String>, val mirrored: Boolean = false)

/**
 * The design's own icon set: design/final js/core.js ICONS, drawn for this app (CREDITS: no external icons), with the
 * same path data so Android, desktop and web draw the same shapes. Copied from the design file by a one-off script.
 */
object LarmuIcons {
    val plus = LarmuIcon("plus", listOf("M12 5v14M5 12h14"))
    val close = LarmuIcon("close", listOf("M6 6l12 12M18 6L6 18"))
    val back = LarmuIcon("back", listOf("M20 12H5", "M11 6l-6 6 6 6"), mirrored = true)
    val chev = LarmuIcon("chev", listOf("M9 5l7 7-7 7"), mirrored = true)
    val chevDown = LarmuIcon("chevDown", listOf("M6 9l6 6 6-6"))
    val check = LarmuIcon("check", listOf("M5 12.5l4.5 4.5L19 7"))
    val minus = LarmuIcon("minus", listOf("M5 12h14"))
    val sun = LarmuIcon("sun", listOf("M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8z", "M12 2.5v2M12 19.5v2M4.6 4.6L6 6M18 18l1.4 1.4M2.5 12h2M19.5 12h2M4.6 19.4L6 18M18 6l1.4-1.4"))
    val moon = LarmuIcon("moon", listOf("M19.5 14.5A8 8 0 0 1 9.5 4.5a8 8 0 1 0 10 10z"))
    val sunrise = LarmuIcon("sunrise", listOf("M3 19h18", "M6 19a6 6 0 0 1 12 0", "M12 4.5v4M4.9 10.9l1.4 1.4M19.1 10.9l-1.4 1.4"))
    val users = LarmuIcon("users", listOf("M9 11a3.5 3.5 0 1 0 0-7a3.5 3.5 0 0 0 0 7z", "M2.5 20a6.5 6.5 0 0 1 13 0", "M16 4.3a3.5 3.5 0 0 1 0 6.4", "M18 14.3a6.5 6.5 0 0 1 3.5 5.7"))
    val history = LarmuIcon("history", listOf("M12 7.5V12l3 2", "M3.6 12a8.4 8.4 0 1 0 2.5-6", "M3 4v4.2h4.2"))
    val shield = LarmuIcon("shield", listOf("M12 3l7 3v5.5c0 4.3-3 7.8-7 9.5-4-1.7-7-5.2-7-9.5V6z", "M9 12l2 2 4-4"))
    val bell = LarmuIcon("bell", listOf("M6 16v-5a6 6 0 0 1 12 0v5l1.5 2h-15z", "M10 20.5a2 2 0 0 0 4 0"))
    val bellOff = LarmuIcon("bellOff", listOf("M3 3l18 18", "M8.2 5.6A6 6 0 0 1 18 11v4.2", "M6 11v5l-1.5 2H16", "M10 20.5a2 2 0 0 0 4 0"))
    val snooze = LarmuIcon("snooze", listOf("M4.5 5h5l-5 6h5", "M12.5 11h7l-7 8h7"))
    val phone = LarmuIcon("phone", listOf("M8 2.5h8a1.5 1.5 0 0 1 1.5 1.5v16a1.5 1.5 0 0 1-1.5 1.5H8A1.5 1.5 0 0 1 6.5 20V4A1.5 1.5 0 0 1 8 2.5z", "M11 18.5h2"))
    val tablet = LarmuIcon("tablet", listOf("M5.5 3h13A1.5 1.5 0 0 1 20 4.5v15a1.5 1.5 0 0 1-1.5 1.5h-13A1.5 1.5 0 0 1 4 19.5v-15A1.5 1.5 0 0 1 5.5 3z", "M11 18h2"))
    /** M10, not in the design snapshot: a PC (monitor on a stand) for DESKTOP devices and PC sign-in, drawn in the same style. */
    val desktop = LarmuIcon("desktop", listOf("M4 4h16a1.5 1.5 0 0 1 1.5 1.5v9A1.5 1.5 0 0 1 20 16H4a1.5 1.5 0 0 1-1.5-1.5v-9A1.5 1.5 0 0 1 4 4z", "M12 16v4M8.5 20h7"))
    val globe = LarmuIcon("globe", listOf("M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18z", "M3 12h18", "M12 3c2.5 2.6 3.8 5.6 3.8 9s-1.3 6.4-3.8 9c-2.5-2.6-3.8-5.6-3.8-9S9.5 5.6 12 3z"))
    val lock = LarmuIcon("lock", listOf("M6 11h12v9.5H6z", "M8.5 11V8a3.5 3.5 0 0 1 7 0v3"))
    val info = LarmuIcon("info", listOf("M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18z", "M12 11v5.5M12 7.8v.2"))
    val alert = LarmuIcon("alert", listOf("M12 3.8L21.2 20H2.8z", "M12 10v4.5M12 17.2v.2"))
    val trash = LarmuIcon("trash", listOf("M4 7h16M10 11v6M14 11v6", "M6 7l1 13h10l1-13", "M9 7V4h6v3"))
    val link = LarmuIcon("link", listOf("M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1", "M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1"))
    val wifiOff = LarmuIcon("wifiOff", listOf("M3 3l18 18", "M8.5 16.5a5 5 0 0 1 7 0", "M5 12.6a10 10 0 0 1 4.2-2.4M19 12.6a10 10 0 0 0-3-2", "M12 20h.01"))
    val sync = LarmuIcon("sync", listOf("M4 12a8 8 0 0 1 13.7-5.6L20 9", "M20 4v5h-5", "M20 12a8 8 0 0 1-13.7 5.6L4 15", "M4 20v-5h5"))
    val volume = LarmuIcon("volume", listOf("M4 9.5h3.5L12 5.5v13l-4.5-4H4z", "M16 9a4 4 0 0 1 0 6", "M18.5 6.5a7.5 7.5 0 0 1 0 11"))
    val battery = LarmuIcon("battery", listOf("M3 8h15v8H3z", "M21 11v2", "M6 11v2"))
    val full = LarmuIcon("full", listOf("M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5"))
    val edit = LarmuIcon("edit", listOf("M4 20h4L19 9l-4-4L4 16z", "M13.5 6.5l4 4"))
    val user = LarmuIcon("user", listOf("M12 12a4 4 0 1 0 0-8a4 4 0 0 0 0 8z", "M4 21a8 8 0 0 1 16 0"))
    val logout = LarmuIcon("logout", listOf("M15 4h4v16h-4", "M10 8l-4 4 4 4", "M6 12h10"), mirrored = true)
    val clock = LarmuIcon("clock", listOf("M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18z", "M12 7v5l3 2"))
    val alarm = LarmuIcon("alarm", listOf("M12 21a8 8 0 1 0 0-16a8 8 0 0 0 0 16z", "M12 9v4l2.5 1.5", "M4 5l2.5-2M20 5l-2.5-2"))
    val send = LarmuIcon("send", listOf("M4 12l16-8-6 16-2.5-6.5z", "M11.5 13.5L20 4"), mirrored = true)
    val signal = LarmuIcon("signal", listOf("M4 20h2v-3H4zM9 20h2v-7H9zM14 20h2V9h-2zM19 20h2V4h-2z"))
    val wifi = LarmuIcon("wifi", listOf("M2 9a15 15 0 0 1 20 0", "M5 12.6a10 10 0 0 1 14 0", "M8.5 16.2a5 5 0 0 1 7 0", "M12 20h.01"))
    val keyboard = LarmuIcon("keyboard", listOf("M3 6.5h18v11H3z", "M6.5 10h.01M10 10h.01M14 10h.01M17.5 10h.01M8 14h8"))
    val dialMode = LarmuIcon("dialMode", listOf("M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18z", "M12 12l4-4", "M12 5.5v1M18.5 12h-1M12 18.5v-1M5.5 12h1"))
    val download = LarmuIcon("download", listOf("M12 4v11", "M7 10.5l5 5 5-5", "M5 20h14"))
    val eye = LarmuIcon("eye", listOf("M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12z", "M12 9.2a2.8 2.8 0 1 0 0 5.6a2.8 2.8 0 0 0 0-5.6z"))
    val crown = LarmuIcon("crown", listOf("M4 18h16", "M4 15l1.5-8 4.5 4 2-6 2 6 4.5-4L20 15z"))
    val archive = LarmuIcon("archive", listOf("M3.5 5h17v4h-17z", "M5 9v10h14V9", "M10 13h4"))
    val swap = LarmuIcon("swap", listOf("M7 7h12l-3-3", "M17 17H5l3 3"))
    val calendar = LarmuIcon("calendar", listOf("M4 6h16v14H4z", "M4 10h16", "M8 3.5v4M16 3.5v4"))
    val table = LarmuIcon("table", listOf("M4 5h16v14H4z", "M4 10h16M4 14.5h16M10 5v14"))
    val peek = LarmuIcon("peek", listOf("M4 5h16v14H4z", "M13 5v14"))
    val undo = LarmuIcon("undo", listOf("M9 7L5 11l4 4", "M5 11h9a5 5 0 0 1 0 10h-2"), mirrored = true)
    val merge = LarmuIcon("merge", listOf("M6 4v5a5 5 0 0 0 5 5h7", "M15 11l3 3-3 3", "M6 20v-4"))
    val tz = LarmuIcon("tz", listOf("M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18z", "M3.5 9h17M3.5 15h17", "M12 3c-2.5 3-2.5 15 0 18"))
    val sparkle = LarmuIcon("sparkle", listOf("M12 3v4M12 17v4M3 12h4M17 12h4", "M12 8.5l1.2 2.3 2.3 1.2-2.3 1.2L12 15.5l-1.2-2.3L8.5 12l2.3-1.2z"))
    val navBack = LarmuIcon("navBack", listOf("M15.5 5.5L7 12l8.5 6.5z"))
    val navHome = LarmuIcon("navHome", listOf("M12 6.5a5.5 5.5 0 1 0 0 11a5.5 5.5 0 0 0 0-11z"))
    val navRecent = LarmuIcon("navRecent", listOf("M7 7h10v10H7z"))
}

/**
 * Draws [icon] in [tint] (read while drawing, so it follows the sky). With [contentDescription] it is an image TalkBack
 * reads; without, it is decoration inside a named control.
 */
@Composable
fun Icon(icon: LarmuIcon, contentDescription: String?, modifier: Modifier = Modifier, size: Dp = 24.dp, tint: ColorProducer = LocalLiveColors.current.ink) {
    val paths = remember(icon) { icon.paths.map { PathParser().parsePathString(it).toPath() } }
    val flip = icon.mirrored && LocalLayoutDirection.current == LayoutDirection.Rtl
    val semantics = if (contentDescription == null) Modifier else Modifier.semantics { this.contentDescription = contentDescription; role = Role.Image }
    Canvas(modifier.size(size).then(semantics)) {
        val k = this.size.minDimension / 24f
        val stroke = Stroke(width = 1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val color = tint()
        translate((this.size.width - 24f * k) / 2f, (this.size.height - 24f * k) / 2f) {
            scale(if (flip) -k else k, k, pivot = Offset.Zero) {
                translate(if (flip) -24f else 0f, 0f) { for (p in paths) drawPath(p, color, style = stroke) }
            }
        }
    }
}
