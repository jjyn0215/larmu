package app.larmu.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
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
 * SegmentedButton — `selectableGroup` + one `Role.RadioButton` per option. Equal widths; long labels wrap between words (200% font).
 * When a single word of a label is wider than its share (English "Vibrate" at 200% on a 360dp phone), the options stack one per
 * row at full width instead, so no word is ever broken in the middle (dial review 2026-12-02). A Korean word (어절) counts as one
 * word too ([keepWords], DI-08: "소리+진동" broke as "소리+진 / 동"). One row keeps the pill: the outline is a 28dp rounding, the
 * half of a one-row control's height.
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
                    val shown = keepWords(label)
                    AppText(
                        shown,
                        if (shown == label) Modifier else Modifier.semantics { text = AnnotatedString(label) }, // read and found as written
                        style = type.bodyS.copy(fontWeight = FontWeight(if (on) 650 else 500), lineHeight = type.button.lineHeight),
                        color = if (on) live.ink else live.ink2,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        },
        modifier = modifier.glass(Dimens.backdrop.button, OUTLINE).selectableGroup().padding(gap),
    ) { measurables, constraints ->
        val n = options.size.coerceAtLeast(1)
        val g = gap.roundToPx()
        val width = constraints.maxWidth.takeIf { it != Constraints.Infinity } ?: constraints.minWidth.coerceAtLeast(n * 96.dp.roundToPx())
        val item = ((width - (n - 1) * g) / n).coerceAtLeast(0)
        val minH = Dimens.touch.roundToPx()
        val labels = measurables.drop(1)
        // A label's min intrinsic width is its widest unbreakable word (plus padding): wider than its share, the words would break.
        if (n > 1 && labels.any { it.minIntrinsicWidth(Constraints.Infinity) > item }) {
            val row = maxOf(minH, labels.maxOf { it.maxIntrinsicHeight(width) })
            val stacked = labels.map { it.measure(Constraints.fixed(width, row)) }
            val thumb = measurables.first().measure(Constraints.fixed(width, row))
            return@Layout layout(width, n * row + (n - 1) * g) {
                thumb.placeRelative(0, ((row + g) * thumbAt).roundToInt())
                stacked.forEachIndexed { i, p -> p.placeRelative(0, i * (row + g)) }
            }
        }
        // Every option as tall as the tallest label, so a wrapped one keeps the row even and each target stays ≥ 48dp.
        val height = maxOf(minH, labels.maxOfOrNull { it.maxIntrinsicHeight(item) } ?: minH)
        val items = labels.map { it.measure(Constraints.fixed(item, height)) }
        val thumb = measurables.first().measure(Constraints.fixed(item, height))
        layout(width, height) {
            thumb.placeRelative(((item + g) * thumbAt).roundToInt(), 0)
            items.forEachIndexed { i, p -> p.placeRelative(i * (item + g), 0) }
        }
    }
}

/**
 * [label] with breaks left only between its words (DI-08). Hangul, kana and CJK ideographs may otherwise break between any two
 * characters, so a label's narrowest width (its min intrinsic width, what decides stacking) was one syllable and "소리+진동"
 * broke inside the word. A word joiner (U+2060, invisible) goes between two characters of a word when either is one of those;
 * Latin words already break only at spaces and stay as they are. Marks stay on their letter. Chinese and Japanese labels have no
 * spaces: each is one word, stacked when it does not fit its share.
 */
internal fun keepWords(label: String): String {
    if (label.none { it.breaksAnywhere() }) return label
    val out = StringBuilder(label.length * 2)
    label.forEachIndexed { i, ch ->
        val before = label.getOrNull(i - 1)
        if (before != null && !before.isWhitespace() && !ch.isWhitespace() && !ch.isMark() && !ch.isJamo() &&
            (before.breaksAnywhere() || ch.breaksAnywhere())) out.append(WORD_JOINER)
        out.append(ch)
    }
    return out.toString()
}

private const val WORD_JOINER = '\u2060'

/**
 * Hangul syllables and compatibility jamo, kana, CJK ideographs and punctuation, fullwidth forms: a line may break around each.
 * Conjoining jamo (U+1100–11FF) are left out: they compose one syllable, and a joiner between them would take it apart.
 */
private fun Char.breaksAnywhere(): Boolean = this in '\uAC00'..'\uD7AF' || this in '\u3130'..'\u318F' ||
    this in '\u3040'..'\u30FF' || this in '\u3400'..'\u4DBF' || this in '\u4E00'..'\u9FFF' || this in '\uF900'..'\uFAFF' ||
    this in '\u3001'..'\u303F' || this in '\uFF01'..'\uFFEF'

/** Conjoining jamo (and their extensions): one attaches to what comes before it in a syllable, so nothing goes before it. */
private fun Char.isJamo(): Boolean = this in '\u1100'..'\u11FF' || this in '\uA960'..'\uA97F' || this in '\uD7B0'..'\uD7FF'

private fun Char.isMark(): Boolean =
    category == CharCategory.NON_SPACING_MARK || category == CharCategory.COMBINING_SPACING_MARK || category == CharCategory.ENCLOSING_MARK

/** A one-row control is 56dp tall (48dp option + 4dp inset each side): 28dp makes it a pill, and a taller one a rounded box. */
private val OUTLINE = RoundedCornerShape(28.dp)
