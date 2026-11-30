package app.larmu.ui.sky

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp
import app.larmu.ui.theme.LocalSky
import app.larmu.ui.theme.SkyColors
import kotlin.math.sqrt

/**
 * The sky behind every screen (design/final css/app.css `.sky`): edge-to-edge under the status and navigation bars, so it
 * takes no insets. Drawing only: colours come from [LocalSky], already moving along the stage path.
 */
@Composable
fun SkyBackground(modifier: Modifier = Modifier) {
    val colors = LocalSky.current.colors
    Spacer(modifier.fillMaxSize().drawBehind { drawSky(colors.value) }) // read while drawing: a transition only redraws
}

/**
 * `linear-gradient(180deg, s1 0%, s2 34%, s3 70%, s4 100%)` + bottom glow + [stars] (`.sky::before`; a screen drawn as a card
 * during a back gesture has the gradient and the glow only, css `.phone.backing .screen`).
 */
fun DrawScope.drawSky(c: SkyColors, stars: Boolean = true) {
    drawRect(Brush.verticalGradient(0f to c.s1, 0.34f to c.s2, 0.70f to c.s3, 1f to c.s4))
    drawGlow(c.glow)
    if (stars && c.stars > 0f) drawStars(c.stars)
}

/** `radial-gradient(130% 52% at 50% 108%, glow, transparent 72%)`: an ellipse, drawn as a circle stretched along x. */
private fun DrawScope.drawGlow(glow: Color) {
    if (glow.alpha <= 0f || size.height <= 0f) return
    val center = Offset(size.width * 0.5f, size.height * 1.08f)
    val ry = size.height * 0.52f
    val k = (size.width * 1.30f) / ry
    scale(scaleX = k, scaleY = 1f, pivot = center) {
        // Fade the glow's own colour to zero alpha (CSS mixes towards transparent in premultiplied space, no dark fringe).
        val brush = Brush.radialGradient(0f to glow, 0.72f to glow.copy(alpha = 0f), center = center, radius = ry)
        val left = center.x - center.x / k
        drawRect(brush, topLeft = Offset(left, 0f), size = Size(size.width / k, size.height))
    }
}

/**
 * The 14 stars of `.sky::before` (x%, y% of the upper 55%, diameter px) under its mask
 * `radial-gradient(48% 42% at 50% 52%, transparent 55%, #000 80%)`: none around the middle where the ring sits.
 */
private val STARS = listOf(
    Triple(0.08f, 0.14f, 1.3f), Triple(0.22f, 0.30f, 1f), Triple(0.36f, 0.09f, 1.6f), Triple(0.47f, 0.24f, 1f),
    Triple(0.63f, 0.13f, 1.2f), Triple(0.74f, 0.36f, 1f), Triple(0.88f, 0.19f, 1.5f), Triple(0.93f, 0.47f, 1f),
    Triple(0.14f, 0.52f, 1.1f), Triple(0.31f, 0.66f, 1f), Triple(0.56f, 0.58f, 1.2f), Triple(0.81f, 0.72f, 1f),
    Triple(0.05f, 0.84f, 1f), Triple(0.68f, 0.88f, 1.3f),
)

internal fun starMask(x: Float, y: Float): Float {
    val dx = (x - 0.5f) / 0.48f
    val dy = (y - 0.52f) / 0.42f
    return ((sqrt(dx * dx + dy * dy) - 0.55f) / 0.25f).coerceIn(0f, 1f)
}

private fun DrawScope.drawStars(opacity: Float) {
    val h = size.height * 0.55f
    for ((x, y, d) in STARS) {
        val alpha = opacity * starMask(x, y)
        if (alpha <= 0f) continue
        drawCircle(Color.White.copy(alpha = alpha.coerceAtMost(1f)), radius = (d / 2f).dp.toPx(), center = Offset(x * size.width, y * h))
    }
}
