package app.larmu.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalReduceMotion
import app.larmu.ui.theme.Motion
import app.larmu.ui.theme.switchKnobOff

/**
 * Switch (ANDROID-CONVENTIONS 12, css `.sw`): 52×32 track, knob 18dp that grows to 24dp and slides 20dp when on, 56×48
 * touch. With [onCheckedChange] null it only shows the state (a toggleable row around it owns the semantics); otherwise it
 * is `Role.Switch` named by [contentDescription].
 */
@Composable
fun LarmuSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentDescription: String? = null,
) {
    val c = LocalAppColors.current
    val reduce = LocalReduceMotion.current
    val position by animateFloatAsState(if (checked) 1f else 0f, if (reduce) snap() else Motion.spring(Motion.springs.knob), label = "knob")
    val colorSpec = tween<Color>(220, easing = Motion.ease)
    val track by animateColorAsState(if (checked) c.accent else c.chip, colorSpec, label = "track")
    val outline by animateColorAsState(if (checked) c.accent else c.lineStrong, colorSpec, label = "outline")
    val knob by animateColorAsState(if (checked) c.onAccent else c.switchKnobOff, colorSpec, label = "knob color")
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val toggle = if (onCheckedChange == null) Modifier else Modifier
        // No ripple: the design keeps the switch out of the ripple set (css .sw), and a bounded one would fill the 56×48 box.
        .toggleable(value = checked, interactionSource = null, indication = null, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
        .then(if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier)
    Canvas(
        modifier
            .size(Dimens.switchTouchWidth, Dimens.touch)
            .alpha(if (enabled) 1f else 0.45f)
            .then(toggle),
    ) {
        val trackW = Dimens.switchTrackWidth.toPx()
        val trackH = Dimens.switchTrackHeight.toPx()
        val left = 2.dp.toPx()
        val top = (size.height - trackH) / 2f
        val radius = CornerRadius(trackH / 2f)
        drawRoundRect(track, Offset(left, top), Size(trackW, trackH), radius)
        val stroke = 1.5.dp.toPx()
        drawRoundRect(outline, Offset(left + stroke / 2, top + stroke / 2), Size(trackW - stroke, trackH - stroke), CornerRadius(trackH / 2f - stroke / 2), style = Stroke(stroke))
        val r = (Dimens.switchKnob.toPx() + (Dimens.switchKnobOn.toPx() - Dimens.switchKnob.toPx()) * position) / 2f
        val start = left + 7.dp.toPx() + Dimens.switchKnob.toPx() / 2f
        val x = start + 20.dp.toPx() * position
        val cx = if (rtl) size.width - x else x
        drawCircle(Color.Black.copy(alpha = 0.18f), r, Offset(cx, size.height / 2f + 1.dp.toPx()))
        drawCircle(knob, r, Offset(cx, size.height / 2f))
    }
}
