package app.larmu.ui.groups

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.larmu.ui.contract.LarmuTokens
import app.larmu.ui.glass.rememberColor
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.LocalAppTypography
import kotlin.math.sqrt

/**
 * The orb a group shows (ui-contract tokens.json `orb`, shared with the web): the stored colour index when it is one of the
 * palette's, else one from the group ID — its hex digits, the last 4 as a number, mod the palette size (groups made before
 * colours were stored, D2). Every client shows the same orb.
 */
fun orbIndex(color: Int?, groupId: String): Int {
    val size = LarmuTokens.Orb.palette.size
    if (color != null && color in 0 until size) return color
    val hex = groupId.filter { it.isDigit() || it.lowercaseChar() in 'a'..'f' }.takeLast(4).ifEmpty { "0" }
    return hex.toInt(16) % size
}

/** [GroupOrb] for a stored colour and group ID. */
@Composable
fun GroupOrb(color: Int?, groupId: String, size: Dp, modifier: Modifier = Modifier, text: String? = null) =
    Orb(LarmuTokens.Orb.palette[orbIndex(color, groupId)], size, modifier, text)

/**
 * css `.orb`: a sphere lit from the upper left — radial gradient at 30% 26% (light 0%, mid 58%, deep 100% at the farthest
 * corner), a shaded lower right and a soft drop shadow — with an optional initial ([text], 36% of the size). Decorative:
 * the group's name is always written next to it, so it has no semantics.
 */
@Composable
fun Orb(colors: List<Color>, size: Dp, modifier: Modifier = Modifier, text: String? = null) {
    val (light, mid, deep) = colors
    val shade = Color.Black.copy(alpha = 0.18f)
    Box(
        modifier.size(size).clearAndSetSemantics { }
            .dropShadow(CircleShape, Shadow(radius = 10.dp, color = shade, offset = DpOffset(0.dp, 6.dp)))
            .drawBehind {
                val center = Offset(this.size.width * 0.3f, this.size.height * 0.26f)
                val far = sqrt((this.size.width - center.x).let { it * it } + (this.size.height - center.y).let { it * it })
                drawCircle(Brush.radialGradient(0f to light, 0.58f to mid, 1f to deep, center = center, radius = far))
                // css `inset -6px -8px 18px rgba(0,0,0,.18)`: the shade gathers at the lower right rim.
                drawCircle(Brush.radialGradient(0.62f to Color.Transparent, 1f to shade, center = Offset(this.size.width * 0.42f, this.size.height * 0.4f),
                    radius = this.size.minDimension * 0.62f))
            },
        contentAlignment = Alignment.Center,
    ) {
        if (text != null) {
            val fontSize = with(LocalDensity.current) { (size * 0.36f).toSp() }
            AppText(text, style = LocalAppTypography.current.body.copy(fontSize = fontSize, fontWeight = FontWeight(700)), color = rememberColor(Color(0xFF1A1C3B)))
        }
    }
}
