package app.larmu.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * [content] and a [trailing] control side by side, centred on each other as a Row places them, while [content] keeps at least
 * [minContent] of the width. When a long label or a large font leaves it less — German or French, the en-XA pseudo-locale,
 * 200 % text — [trailing] moves under [content], at the end, instead of squeezing the text to a letter per line
 * (i18n S2 language sheets). [content] fills the width it gets, like a weighted Column in a Row; right to left mirrors it.
 */
@Composable
fun AdaptiveTrailing(
    modifier: Modifier = Modifier,
    gap: Dp = 12.dp,
    minContent: Float = 0.45f,
    content: @Composable () -> Unit,
    trailing: @Composable () -> Unit,
) {
    Layout(contents = listOf(content, trailing), modifier = modifier) { (contents, trailings), constraints ->
        val gapPx = gap.roundToPx()
        val width = constraints.maxWidth
        val t = trailings.map { it.measure(Constraints(maxWidth = width, maxHeight = constraints.maxHeight)) }
        val tw = t.maxOfOrNull { it.width } ?: 0
        val th = t.maxOfOrNull { it.height } ?: 0
        val beside = t.isEmpty() || width == Constraints.Infinity || width - tw - gapPx >= width * minContent
        if (beside) {
            val cw = if (t.isEmpty() || width == Constraints.Infinity) width else (width - tw - gapPx).coerceAtLeast(0)
            val c = contents.map { it.measure(Constraints(minWidth = if (cw == Constraints.Infinity) 0 else cw, maxWidth = cw, maxHeight = constraints.maxHeight)) }
            val ch = c.maxOfOrNull { it.height } ?: 0
            val h = maxOf(ch, th, constraints.minHeight)
            val w = if (width == Constraints.Infinity) (c.maxOfOrNull { it.width } ?: 0) + (if (t.isEmpty()) 0 else gapPx + tw) else width
            layout(w, h) {
                c.forEach { it.placeRelative(0, (h - it.height) / 2) }
                t.forEach { it.placeRelative(w - it.width, (h - it.height) / 2) }
            }
        } else {
            val c = contents.map { it.measure(Constraints(minWidth = width, maxWidth = width, maxHeight = constraints.maxHeight)) }
            val ch = c.maxOfOrNull { it.height } ?: 0
            val h = maxOf(ch + gapPx / 2 + th, constraints.minHeight)
            layout(width, h) {
                c.forEach { it.placeRelative(0, 0) }
                t.forEach { it.placeRelative(width - it.width, ch + gapPx / 2) }
            }
        }
    }
}
