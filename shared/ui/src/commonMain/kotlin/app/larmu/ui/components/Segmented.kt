package app.larmu.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.larmu.ui.glass.glass
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.LocalReduceMotion
import app.larmu.ui.theme.Motion
import kotlin.math.roundToInt

/**
 * Segmented control (ANDROID-CONVENTIONS 11, css `.seg`): pill with a sliding thumb, meaning M3 single-choice
 * SegmentedButton — `selectableGroup` + one `Role.RadioButton` per option. Equal widths; long labels wrap (200% font).
 */
@Composable
fun LarmuSegmented(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: (Int) -> Boolean = { true },
) {
    val c = LocalAppColors.current
    val live = LocalLiveColors.current
    val type = LocalAppTypography.current
    val reduce = LocalReduceMotion.current
    val thumbAt by animateFloatAsState(selected.toFloat(), if (reduce) snap() else Motion.spring(Motion.springs.seg), label = "seg thumb")
    val gap = 4.dp
    Layout(
        content = {
            Box(Modifier.dropShadow(PillShape, Shadow(radius = 2.dp, color = Color.Black.copy(alpha = 0.08f), offset = DpOffset(0.dp, 1.dp))).background(c.segOn, PillShape))
            options.forEachIndexed { i, label ->
                val on = i == selected
                val allowed = enabled(i)
                Box(
                    Modifier
                        .alpha(if (allowed || on) 1f else 0.5f)
                        .clip(PillShape)
                        .selectable(selected = on, enabled = allowed, role = Role.RadioButton) { onSelect(i) }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    AppText(
                        label,
                        style = type.bodyS.copy(fontWeight = FontWeight(if (on) 650 else 500), lineHeight = type.button.lineHeight),
                        color = if (on) live.ink else live.ink2,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        },
        modifier = modifier.glass(Dimens.backdrop.button, PillShape).selectableGroup().padding(gap),
    ) { measurables, constraints ->
        val n = options.size.coerceAtLeast(1)
        val g = gap.roundToPx()
        val width = constraints.maxWidth.takeIf { it != Constraints.Infinity } ?: constraints.minWidth.coerceAtLeast(n * 96.dp.roundToPx())
        val item = ((width - (n - 1) * g) / n).coerceAtLeast(0)
        val minH = Dimens.touch.roundToPx()
        // Every option as tall as the tallest label, so a wrapped one keeps the row even and each target stays ≥ 48dp.
        val height = maxOf(minH, measurables.drop(1).maxOfOrNull { it.maxIntrinsicHeight(item) } ?: minH)
        val items = measurables.drop(1).map { it.measure(Constraints.fixed(item, height)) }
        val thumb = measurables.first().measure(Constraints.fixed(item, height))
        layout(width, height) {
            thumb.placeRelative(((item + g) * thumbAt).roundToInt(), 0)
            items.forEachIndexed { i, p -> p.placeRelative(i * (item + g), 0) }
        }
    }
}
