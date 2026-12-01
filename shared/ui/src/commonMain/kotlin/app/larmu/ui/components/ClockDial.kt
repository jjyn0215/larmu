package app.larmu.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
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
import app.larmu.shared.domain.SunDay
import app.larmu.shared.domain.SunTimes
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Where the sun rises and sets on a face: minutes of the face's day (0‥1439). None for a day the sun does not rise or set
 * (polar day or night) or a zone without a place (2026-12-02 dial decision).
 */
@Immutable
data class SunMarks(val sunrise: Int, val sunset: Int) {
    companion object {
        /**
         * For [date] at [placeZoneId]'s representative place (tzdb zone.tab, no location permission), placed by the wall time
         * of [faceZone] — the zone the face's numbers are in.
         */
        fun of(date: LocalDate, placeZoneId: String, faceZone: TimeZone): SunMarks? {
            val day = SunTimes.ofZone(date, placeZoneId) as? SunDay.Rises ?: return null
            return SunMarks(minuteOf(day.sunrise, faceZone), minuteOf(day.sunset, faceZone))
        }

        private fun minuteOf(at: Instant, zone: TimeZone) = at.toLocalDateTime(zone).let { it.hour * 60 + it.minute }
    }
}

/**
 * The 12-hour clock face (2026-12-02 decision; it replaces the 24-hour ring): 12 at the top, 3 right, 6 down, 9 left, one turn
 * is 12 hours. Which half — 오전 or 오후 — is the target's; a turn past 12 crosses into the other. Minutes here are minutes of
 * the day (0‥1439); a face position is a minute of its half (0‥720), 0 at 12 o'clock, clockwise.
 */
object ClockFace {
    const val HALF = 720
    const val DAY = 1440

    fun wrapDay(minute: Float): Float = ((minute % DAY) + DAY) % DAY

    fun isPm(minute: Float): Boolean = wrapDay(minute) >= HALF

    /** Face position (minute of the half) of a minute of the day. */
    fun halfMinute(minute: Float): Float = wrapDay(minute) % HALF

    /** Degrees clockwise from 12 o'clock. */
    fun angle(minute: Float): Float = halfMinute(minute) / HALF * 360f

    /** The face position under a point ([x], [y]) from the centre, y down. */
    fun halfMinuteAt(x: Float, y: Float): Float {
        var a = atan2(y, x) + PI.toFloat() / 2f
        if (a < 0f) a += 2f * PI.toFloat()
        return (a / (2f * PI.toFloat()) * HALF) % HALF
    }

    /**
     * Turning the hand from [from] (minutes, not wrapped: a drag keeps counting) to face position [to] the short way round:
     * past 12 it goes on into the other half, as a clock's hand does (11:55 → 12:05 is 오전 → 오후).
     */
    fun turn(from: Float, to: Float): Float {
        val at = ((from % HALF) + HALF) % HALF
        val delta = ((to - at) % HALF + HALF + HALF / 2) % HALF - HALF / 2
        return from + delta
    }

    /** A touch on the face at position [to] keeps [current]'s half: 오전 stays 오전 (the toggle or a turn past 12 changes it). */
    fun place(current: Int, to: Float): Float = floor(wrapDay(current.toFloat()) / HALF) * HALF + to

    /** The 12·3·6·9 numbers: 12-hour `12 3 6 9`; 24-hour `0 3 6 9` before noon and `12 15 18 21` after. */
    fun labels(h24: Boolean, pm: Boolean): List<String> = when {
        !h24 -> listOf("12", "3", "6", "9")
        pm -> listOf("12", "15", "18", "21")
        else -> listOf("0", "3", "6", "9")
    }

    /** Minutes between two times of the day, the short way round (0‥720). */
    fun apart(a: Float, b: Float): Float = wrapDay(a - b).let { if (it > HALF) DAY - it else it }

    /** Minutes from [now] on to [target] when one face can show them (under 12 hours, at least a minute), else null. */
    fun ahead(now: Int, target: Float): Float? = wrapDay(target - now).takeIf { it >= 1f && it < HALF }
}

/** A display face at a fixed [targetMinute] (no handle). */
@Composable
fun ClockDial(
    nowMinute: Int,
    targetMinute: Int,
    h24: Boolean,
    size: Dp,
    modifier: Modifier = Modifier,
    showArc: Boolean = true,
    sun: SunMarks? = null,
    content: @Composable ColumnScope.() -> Unit = {},
) = ClockDial(nowMinute, { targetMinute.toFloat() }, h24, size, modifier, handle = false, showArc = showArc, sun = sun, content = content)

/**
 * The clock face (design/final css `.dial`, now 12 hours): the track, 48 ticks (hours longer, 12·3·6·9 longest) and those
 * four numbers, the sun outside the ring at sunrise and the moon at sunset ([sun]; the one in the target's half drawn
 * full, the other faint), now as a dot, and the target — a glowing dot, or the editor's grab [handle]. With [showArc] the
 * gradient arc runs from now on to the target while that is under 12 hours ahead. [target] is read while drawing
 * (fractional minutes while the editing face turns). Drawn in a 300-unit view box scaled to [size]; never mirrored in RTL
 * (a clock face). Decorative: [content] in the middle carries the meaning.
 */
@Composable
fun ClockDial(
    nowMinute: Int,
    target: () -> Float,
    h24: Boolean,
    size: Dp,
    modifier: Modifier = Modifier,
    handle: Boolean,
    showArc: Boolean = true,
    sun: SunMarks? = null,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    val c = LocalAppColors.current
    val live = LocalLiveColors.current
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontFamily = LocalAppTypography.current.fontFamily, fontSize = 11.sp, fontWeight = FontWeight(500))
    val sunIcon = remember { SUN.map { PathParser().parsePathString(it).toPath() } }
    val moonIcon = remember { listOf(PathParser().parsePathString(MOON).toPath()) }
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val unit = this.size.minDimension / VIEW
            val minute = ClockFace.wrapDay(target())
            val pm = ClockFace.isPm(minute)
            scale(unit, unit, pivot = Offset.Zero) {
                drawCircle(c.dialTrack, R, Offset(C, C), style = Stroke(1f))
                for (i in 0 until 48) {
                    val quarter = i % 12 == 0
                    val hour = i % 4 == 0
                    val inner = R - if (quarter) 18f else if (hour) 13f else 10f
                    val at = i * 15f
                    drawLine(if (quarter) live.sky.ink2 else c.dialTick, point(at, R - 8f), point(at, inner), if (quarter) 1.4f else if (hour) 1.2f else 0.8f, StrokeCap.Round)
                }
                // 11 view-box units like the SVG text: measured in unscaled px, so neither density nor font scale applies twice.
                ClockFace.labels(h24, pm).forEachIndexed { i, text ->
                    val layout = measurer.measure(text, labelStyle.copy(color = live.sky.ink2, fontSize = (11f / density / fontScale).sp))
                    val at = point(i * 180f, R - 32f)
                    drawText(layout, topLeft = Offset(at.x - layout.size.width / 2f, at.y - layout.size.height / 2f))
                }
                if (sun != null) {
                    mark(sunIcon, sun.sunrise, c.arcB, ClockFace.isPm(sun.sunrise.toFloat()) == pm)
                    mark(moonIcon, sun.sunset, c.arcA, ClockFace.isPm(sun.sunset.toFloat()) == pm)
                }
                val ahead = if (showArc) ClockFace.ahead(nowMinute, minute) else null
                if (ahead != null) arc(nowMinute.toFloat(), ahead, Brush.linearGradient(listOf(c.arcA, c.arcB), Offset.Zero, Offset(VIEW, VIEW)))
                drawCircle(live.sky.ink, 4f, point(nowMinute.toFloat(), R))
                val at = point(minute, R)
                if (handle) {
                    drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.25f), Color.Transparent), at + Offset(0f, 2f), 25f), 25f, at + Offset(0f, 2f))
                    drawCircle(c.dismiss, 15f, at)
                    drawCircle(c.arcB, 15f, at, style = Stroke(3f))
                    // The handle on sunrise or sunset covers that mark: the handle carries it instead.
                    if (sun != null) {
                        when {
                            ClockFace.apart(sun.sunrise.toFloat(), minute) <= ON_MARK -> glyph(sunIcon, at, c.onDismiss)
                            ClockFace.apart(sun.sunset.toFloat(), minute) <= ON_MARK -> glyph(moonIcon, at, c.onDismiss)
                        }
                    }
                } else {
                    drawCircle(Brush.radialGradient(listOf(c.arcB.copy(alpha = 0.55f), Color.Transparent), at, 15f), 15f, at)
                    drawCircle(c.arcB, 7f, at)
                }
            }
        }
        // Clear of the 3 and the 9 (their inner edge is about 0.32 of the size from the centre), so a wide time at 200% font
        // shrinks to fit between them instead of running under a number (“3 PM” read as one).
        Column(Modifier.padding(horizontal = size * 0.2f), horizontalAlignment = Alignment.CenterHorizontally, content = content)
    }
}

private const val VIEW = 300f
private const val C = 150f
private const val R = 134f

/** Just outside the ring: the sun and the moon sit by the bezel, clear of the ticks and the numbers. */
private const val MARK_R = R + 8.5f
private const val MARK_SCALE = 0.62f
private val SUN = listOf("M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8z", "M12 3v2M12 19v2M3 12h2M19 12h2M5.6 5.6l1.4 1.4M17 17l1.4 1.4M5.6 18.4L7 17M17 7l1.4-1.4")
private const val MOON = "M19.5 14.5A8 8 0 0 1 9.5 4.5a8 8 0 1 0 10 10z"

/** A minute of the day on the face at [radius]: 12 o'clock at the top, clockwise, 12 hours a turn. */
private fun point(minute: Float, radius: Float): Offset {
    val a = ClockFace.angle(minute) / 180.0 * PI - PI / 2
    return Offset((C + radius * cos(a)).toFloat(), (C + radius * sin(a)).toFloat())
}

/** Within this many minutes the handle sits on a mark. */
private const val ON_MARK = 10f

/** The sun or the moon by the bezel at [minute], full in the face's half and faint in the other. */
private fun DrawScope.mark(paths: List<Path>, minute: Int, color: Color, current: Boolean) =
    glyph(paths, point(minute.toFloat(), MARK_R), if (current) color else color.copy(alpha = color.alpha * 0.32f))

/** A 24-unit icon drawn small, centred on [at]. */
private fun DrawScope.glyph(paths: List<Path>, at: Offset, color: Color) {
    translate(at.x - 12f * MARK_SCALE, at.y - 12f * MARK_SCALE) {
        scale(MARK_SCALE, MARK_SCALE, pivot = Offset.Zero) {
            paths.forEach { drawPath(it, color, style = Stroke(2.2f, cap = StrokeCap.Round)) }
        }
    }
}

/** Clockwise from [from] over [sweep] minutes (design `arcPath`), 12 hours a turn. */
private fun DrawScope.arc(from: Float, sweep: Float, brush: Brush) {
    drawArc(brush, startAngle = ClockFace.angle(from) - 90f, sweepAngle = sweep / ClockFace.HALF * 360f, useCenter = false,
        topLeft = Offset(C - R, C - R), size = Size(R * 2, R * 2), style = Stroke(3f, cap = StrokeCap.Round))
}
