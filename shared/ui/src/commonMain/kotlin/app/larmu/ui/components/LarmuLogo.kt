package app.larmu.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp

// Dawn bell from design/icon/v3-gemini/dawn-bell, in the launcher's 108-unit coordinates.
private val bells = PathParser().parsePathString(
    "M30.7 46C24.9 39 38.6 26.3 45.1 32.5Q38.3 39.7 30.7 46Z" +
        "M62.9 32.5C69.4 26.3 83.1 39 77.3 46Q69.7 39.7 62.9 32.5Z",
).toPath()
private val sun = PathParser().parsePathString("M40.3 68.5A15.6 15.6 0 0 1 67.7 68.5A18.2 18.2 0 0 1 40.3 68.5Z").toPath()
private val hands = PathParser().parsePathString("M54 44.5V54L62.2 49.4").toPath()
private val bellInk = Color(0xFFF6F4FF)
private val dawn = Brush.verticalGradient(
    0f to Color(0xFF0A1130),
    0.36f to Color(0xFF1F275A),
    0.72f to Color(0xFF463C70),
    1f to Color(0xFF583A5E),
    endY = 76f,
)

/** Fixed brand colours in every theme. Decorative beside the app name. */
@Composable
fun LarmuLogo(size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val unit = this.size.minDimension / 76f
        scale(unit, unit, pivot = Offset.Zero) {
            drawRoundRect(dawn, size = Size(76f, 76f), cornerRadius = CornerRadius(20f))
            translate(left = -16f, top = -16f) {
                drawPath(bells, bellInk)
                drawLine(bellInk, Offset(41.4f, 72.7f), Offset(38.5f, 76.4f), strokeWidth = 4.8f, cap = StrokeCap.Round)
                drawLine(bellInk, Offset(66.6f, 72.7f), Offset(69.5f, 76.4f), strokeWidth = 4.8f, cap = StrokeCap.Round)
                drawPath(sun, Color(0xFFFFD3B0))
                drawCircle(bellInk, radius = 19.2f, center = Offset(54f, 56.5f), style = Stroke(5f))
                drawPath(hands, bellInk, style = Stroke(width = 4.4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}
