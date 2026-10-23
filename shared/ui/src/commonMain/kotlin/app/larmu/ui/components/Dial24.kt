package app.larmu.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The 24-hour dial (design/final js/ui.js `dial24`, css `.dial`) for display: midnight at the top, noon at the bottom,
 * a moon above and a sun below, 48 ticks, `6`·`18` (12-hour `6a`·`6p`), the now dot and the target. With [showArc] the
 * gradient arc runs clockwise from now to the target (the design shows it when the ring is within a day). Drawn in a 300
 * unit view box scaled to [size]; it never mirrors in RTL (a clock face). Decorative: [content] in the middle carries the
 * meaning (time, remaining time). The editing dial with a handle is A3's.
 */
@Composable
fun Dial24(
    nowMinute: Int,
    targetMinute: Int,
    showArc: Boolean,
    h24: Boolean,
    size: Dp,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit = {},
) = Dial24(nowMinute, { targetMinute.toFloat() }, showArc, h24, size, modifier, handle = false, content = content)

/**
 * [target] is read while drawing (fractional minutes while the editing dial spins); [handle] draws the editor's grab
 * handle (css `.dial .handle`) instead of the glowing target dot.
 */
@Composable
fun Dial24(
    nowMinute: Int,
    target: () -> Float,
    showArc: Boolean,
    h24: Boolean,
    size: Dp,
    modifier: Modifier = Modifier,
    handle: Boolean,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    val c = LocalAppColors.current
    val live = LocalLiveColors.current
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontFamily = LocalAppTypography.current.fontFamily, fontSize = 11.sp, fontWeight = FontWeight(500))
    val labels = if (h24) LABELS_24 else LABELS_12
    val sun = remember { SUN.map { PathParser().parsePathString(it).toPath() } }
    val moon = remember { PathParser().parsePathString(MOON).toPath() }
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val unit = this.size.minDimension / VIEW
            scale(unit, unit, pivot = Offset.Zero) {
                drawCircle(c.dialTrack, R, Offset(C, C), style = Stroke(1f))
                for (i in 0 until 48) {
                    val major = i % 12 == 0
                    val inner = R - if (major) 18f else if (i % 2 == 0) 13f else 11f
                    drawLine(if (major) live.sky.ink2 else c.dialTick, point(i * 30f, R - 8f), point(i * 30f, inner), if (major) 1.4f else 1f, StrokeCap.Round)
                }
                // 11 view-box units like the SVG text: measured in unscaled px, so neither density nor font scale applies twice.
                labels.forEachIndexed { i, text ->
                    val layout = measurer.measure(text, labelStyle.copy(color = live.sky.ink2, fontSize = (11f / density / fontScale).sp))
                    val at = point(if (i == 0) 360f else 1080f, R - 32f)
                    drawText(layout, topLeft = Offset(at.x - layout.size.width / 2f, at.y + 4f - layout.size.height * 0.78f))
                }
                icon(sun, Offset(C - 9f, C + R - 41f), c.arcB)
                icon(listOf(moon), Offset(C - 9f, C - R + 23f), c.arcA)
                val minute = target()
                if (showArc) arc(nowMinute.toFloat(), minute, Brush.linearGradient(listOf(c.arcA, c.arcB), Offset.Zero, Offset(VIEW, VIEW)))
                drawCircle(live.sky.ink, 4f, point(nowMinute.toFloat(), R))
                val at = point(minute, R)
                if (handle) {
                    drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.25f), Color.Transparent), at + Offset(0f, 2f), 25f), 25f, at + Offset(0f, 2f))
                    drawCircle(c.dismiss, 15f, at)
                    drawCircle(c.arcB, 15f, at, style = Stroke(3f))
                } else {
                    drawCircle(Brush.radialGradient(listOf(c.arcB.copy(alpha = 0.55f), Color.Transparent), at, 15f), 15f, at)
                    drawCircle(c.arcB, 7f, at)
                }
            }
        }
        Column(Modifier.padding(horizontal = 30.dp), horizontalAlignment = Alignment.CenterHorizontally, content = content)
    }
}

private const val VIEW = 300f
private const val C = 150f
private const val R = 134f
private val LABELS_24 = listOf("6", "18")
private val LABELS_12 = listOf("6a", "6p")
private val SUN = listOf("M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8z", "M12 3v2M12 19v2M3 12h2M19 12h2M5.6 5.6l1.4 1.4M17 17l1.4 1.4M5.6 18.4L7 17M17 7l1.4-1.4")
private const val MOON = "M19.5 14.5A8 8 0 0 1 9.5 4.5a8 8 0 1 0 10 10z"

/** Minute of the day on the ring: 0 at the top, clockwise. */
private fun point(minute: Float, radius: Float): Offset {
    val a = minute / 1440.0 * 2 * PI - PI / 2
    return Offset((C + radius * cos(a)).toFloat(), (C + radius * sin(a)).toFloat())
}

private fun DrawScope.icon(paths: List<androidx.compose.ui.graphics.Path>, at: Offset, color: Color) {
    translate(at.x, at.y) {
        scale(0.75f, 0.75f, pivot = Offset.Zero) {
            paths.forEach { drawPath(it, color, style = Stroke(1.8f, cap = StrokeCap.Round)) }
        }
    }
}

/** Clockwise from [from] to [to] (design `arcPath`); nothing when they are within a minute. */
private fun DrawScope.arc(from: Float, to: Float, brush: Brush) {
    val sweep = ((to - from) % 1440 + 1440) % 1440
    if (sweep < 1) return
    drawArc(brush, startAngle = from / 1440f * 360f - 90f, sweepAngle = sweep / 1440f * 360f, useCenter = false,
        topLeft = Offset(C - R, C - R), size = Size(R * 2, R * 2), style = Stroke(3f, cap = StrokeCap.Round))
}
