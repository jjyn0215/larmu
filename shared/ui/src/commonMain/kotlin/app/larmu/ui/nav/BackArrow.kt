package app.larmu.ui.nav

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import app.larmu.ui.glass.glass
import app.larmu.ui.glass.rememberColor
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors

/**
 * The edge arrow of the back gesture (css `.back-arrow`): a 40×64 glass tab on the edge the finger started from,
 * fading in by 3× progress, sliding 18dp in and growing from .7; [released] (cancelled or committed) it fades out over 120 ms
 * where it is (motion.js `backEnd`). Decoration only (the gesture is the action). Where the platform draws its own arrow
 * (Android's system affordance, [app.larmu.ui.platform.BackPort.drawsBackArrow]) the host draws none of this.
 */
@Composable
internal fun BackArrow(progress: Float, fromLeftEdge: Boolean, released: Boolean, modifier: Modifier = Modifier) {
    val p = progress.coerceIn(0f, 1f)
    val shown by animateFloatAsState(if (released) 0f else 1f, tween(if (released) 120 else 0, easing = LinearEasing), label = "back arrow")
    val shape = if (fromLeftEdge) RoundedCornerShape(topEnd = 32.dp, bottomEnd = 32.dp) else RoundedCornerShape(topStart = 32.dp, bottomStart = 32.dp)
    val c = LocalAppColors.current
    Box(
        modifier
            .clearAndSetSemantics { }
            .graphicsLayer {
                alpha = (p * 3f).coerceAtMost(1f) * shown
                val shift = (p * 18f - 18f) * density
                translationX = if (fromLeftEdge) shift else -shift
                val s = 0.7f + 0.3f * p
                scaleX = s; scaleY = s
            }
            .size(40.dp, 64.dp)
            .glass(Dimens.backdrop.button, shape, fill = rememberColor(c.glassStrong), highlight = null),
        contentAlignment = Alignment.Center,
    ) {
        Icon(LarmuIcons.chev, contentDescription = null, size = 20.dp,
            modifier = Modifier.graphicsLayer { rotationZ = if (fromLeftEdge) 180f else 0f })
    }
}
