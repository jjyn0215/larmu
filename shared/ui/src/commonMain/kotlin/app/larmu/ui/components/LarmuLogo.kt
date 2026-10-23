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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Dp

/**
 * The Larmu mark (design/final js/core.js `LA.logo`): a night-to-dusk tile with the day ring, a dawn arc and the sun.
 * Brand colours, fixed in every theme. Decorative: the app name is written next to it.
 */
@Composable
fun LarmuLogo(size: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val unit = this.size.minDimension / 32f
        scale(unit, unit, pivot = Offset.Zero) {
            drawRoundRect(
                Brush.verticalGradient(0f to Color(0xFF0A1130), 0.62f to Color(0xFF463C70), 1f to Color(0xFF583A5E), startY = 0f, endY = 32f),
                size = Size(32f, 32f), cornerRadius = CornerRadius(9f),
            )
            drawCircle(Color(0xFFF6F4FF).copy(alpha = 0.62f), 9.5f, Offset(16f, 16f), style = Stroke(1.1f))
            drawArc(Color(0xFFFFC59A), startAngle = -90f, sweepAngle = 90f, useCenter = false, topLeft = Offset(6.5f, 6.5f), size = Size(19f, 19f),
                style = Stroke(1.8f, cap = StrokeCap.Round))
            drawCircle(Color(0xFFFFD3B0), 2.4f, Offset(23f, 9.5f))
        }
    }
}
