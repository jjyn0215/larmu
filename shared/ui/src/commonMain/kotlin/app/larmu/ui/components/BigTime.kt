package app.larmu.ui.components

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.remember
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em
import app.larmu.ui.format.TimeFormat
import app.larmu.ui.format.rememberTimeFormat
import app.larmu.ui.format.spokenTime
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.Numeral
import kotlinx.datetime.LocalTime

/**
 * The big thin time (design `bigTime`, css `.tm.thin`): 24-hour `07:00`, or 12-hour `7:00` with a small raised 오전/AM
 * (before the number in ko, after it in en). One line, tabular figures; TalkBack reads the spoken time (오전 7시 30분).
 * It never wraps: where the line would not fit (12-hour time in the dial at 200% font) it is drawn smaller to fit.
 */
@Composable
fun BigTime(
    time: LocalTime,
    kind: Numeral,
    modifier: Modifier = Modifier,
    format: TimeFormat = rememberTimeFormat(),
    color: ColorProducer = LocalLiveColors.current.ink,
) {
    val parts = format.parts(time)
    val spoken = spokenTime(time)
    val ink2 = LocalAppColors.current.ink2
    val words = LocalAppTypography.current.fontFamily
    val text = buildAnnotatedString {
        // css `.tm .ap`: .34em, 500, raised .9em, .22em apart from the digits.
        // The day period is a word: the language's font (CJK: the system's), the digits stay Pretendard.
        val ap = SpanStyle(fontFamily = words, fontSize = 0.34.em, fontWeight = FontWeight(500), letterSpacing = 0.em, color = ink2, baselineShift = BaselineShift(AP_RAISE))
        if (parts.ap != null && parts.apFirst) { withStyle(ap) { append(parts.ap) }; append(HAIR_SPACE) }
        append(parts.main)
        if (parts.ap != null && !parts.apFirst) { append(HAIR_SPACE); withStyle(ap) { append(parts.ap) } }
    }
    val style = LocalAppTypography.current.numeral(kind)
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier.clearAndSetSemantics { contentDescription = spoken }) {
        val width = remember(text, style, constraints.maxWidth) { measurer.measure(text, style, softWrap = false, maxLines = 1).size.width }
        val fitted = if (constraints.hasBoundedWidth && width > constraints.maxWidth) style.copy(fontSize = style.fontSize * (constraints.maxWidth.toFloat() / width)) else style
        BasicText(text, style = fitted, softWrap = false, maxLines = 1, color = color)
    }
}

private const val HAIR_SPACE = " "

/**
 * css `.tm .ap { vertical-align: .9em }` — .9em of the marker's own size (.34em), i.e. .306em of the digits — as a
 * [BaselineShift] multiplier here: Android scales it by the surrounding digits' ascent, desktop by the span's own size
 * (emulator 2026-10-29: with .9 on Android 오전/AM floated above the digits).
 */
internal expect val AP_RAISE: Float
