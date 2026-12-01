package app.larmu.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.CompositionLocalProvider
import app.larmu.ui.components.GlassIconButton
import app.larmu.ui.components.LarmuSegmented
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.format.TimeFormat
import app.larmu.ui.glass.glass
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.edit_unit_h
import app.larmu.ui.resources.edit_unit_m
import app.larmu.ui.resources.time_am
import app.larmu.ui.resources.time_pm
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import org.jetbrains.compose.resources.stringResource

/**
 * Typing the time (design `timeFields`): with the dial, − / field / + for the hour and the minute (wrapping); in keyboard
 * mode (M3 TimeInput) two big fields with a colon. 12-hour clocks add 오전·오후 unless [half] is false (with the clock face
 * the toggle sits under the face, [HalfToggle]). Hour:minute stays in that order in RTL.
 */
@Composable
fun TimeEntry(draft: Draft, format: TimeFormat, keyboard: Boolean, half: Boolean = true, onChange: (Draft) -> Unit) {
    val pm = draft.hour >= 12
    val h12 = !format.h24
    val hourShown = if (h12) (draft.hour % 12).let { if (it == 0) 12 else it } else draft.hour
    val hourRange = if (h12) 1..12 else 0..23
    val setHour = { v: Int -> onChange(draft.copy(hour = if (h12) v % 12 + if (pm) 12 else 0 else v)) }
    val setMinute = { v: Int -> onChange(draft.copy(minute = v)) }
    val hourUnit = stringResource(Res.string.edit_unit_h)
    val minuteUnit = stringResource(Res.string.edit_unit_m)
    val ampm: @Composable () -> Unit = { if (h12 && half) HalfToggle(draft, onChange) }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        if (keyboard) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BigField(hourShown, hourRange, setHour, hourUnit)
                    AppText(":", Modifier.padding(bottom = 22.dp).clearAndSetSemantics { }, style = LocalAppTypography.current.numeral(app.larmu.ui.theme.Numeral.DIAL_MD))
                    BigField(draft.minute, 0..59, setMinute, minuteUnit)
                }
                ampm()
            }
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Stepper(hourShown, hourRange, setHour, hourUnit)
                Stepper(draft.minute, 0..59, setMinute, minuteUnit)
                ampm()
            }
        }
    }
}

/** 오전·오후: which half of the day — the clock face shows one at a time, so 24-hour clocks have it there too. */
@Composable
fun HalfToggle(draft: Draft, onChange: (Draft) -> Unit) {
    LarmuSegmented(listOf(stringResource(Res.string.time_am), stringResource(Res.string.time_pm)), if (draft.hour >= 12) 1 else 0,
        { onChange(draft.copy(hour = draft.hour % 12 + if (it == 1) 12 else 0)) }, Modifier.widthIn(max = 180.dp))
}

/** css `.stepper`: − field unit + on a glass pill; the field takes 0–2 digits and wraps at the ends with ▲▼. */
@Composable
private fun Stepper(value: Int, range: IntRange, onValue: (Int) -> Unit, unit: String) {
    val shape = RoundedCornerShape(percent = 50)
    Row(Modifier.glass(Dimens.backdrop.button, shape).padding(4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        GlassIconButton(LarmuIcons.minus, LarmuText.edit_dec(unit = unit).resolve(), { onValue(if (value - 1 < range.first) range.last else value - 1) }, glass = false)
        NumberField(value, range, onValue, "$unit (${range.first}–${range.last})", 52.dp, cappedSp(24.sp, 34.dp), FontWeight(300))
        AppText(unit, Modifier.padding(end = 4.dp).clearAndSetSemantics { }, style = LocalAppTypography.current.caption, color = LocalLiveColors.current.ink2)
        GlassIconButton(LarmuIcons.plus, LarmuText.edit_inc(unit = unit).resolve(), { onValue(if (value + 1 > range.last) range.first else value + 1) }, glass = false)
    }
}

/** css `.tf-big`: a large number field with its unit under it. */
@Composable
private fun BigField(value: Int, range: IntRange, onValue: (Int) -> Unit, unit: String) {
    Column(
        Modifier.glass(Dimens.backdrop.glass, RoundedCornerShape(24.dp)).padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val size = cappedSp(64.sp, 84.dp)
        // css `.tf-big input { width: 1.9em }`.
        NumberField(value, range, onValue, "$unit (${range.first}–${range.last})", with(LocalDensity.current) { (size * 1.9f).toDp() }, size, FontWeight(LocalAppTypography.current.numeral(app.larmu.ui.theme.Numeral.DIAL).fontWeight?.weight ?: 200))
        AppText(unit, Modifier.clearAndSetSemantics { }, style = LocalAppTypography.current.caption, color = LocalLiveColors.current.ink2)
    }
}

/** CSS `min(<rem>, <px>)`: grows with the font scale up to [max]. */
@Composable
private fun cappedSp(size: TextUnit, max: Dp): TextUnit = with(LocalDensity.current) { if (size.toDp() > max) max.toSp() else size }

/**
 * Two-digit number field: digits only, applied as soon as they make a value in [range]; leaving the field (or a value
 * coming from elsewhere) shows the value again, zero-padded. ▲▼ step and wrap.
 */
@Composable
private fun NumberField(value: Int, range: IntRange, onValue: (Int) -> Unit, label: String, width: Dp, fontSize: TextUnit, weight: FontWeight) {
    val c = LocalAppColors.current
    val live = LocalLiveColors.current
    var focused by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf(TextFieldValue(pad(value))) }
    // Out of focus it shows the value; while typing, a change from elsewhere (−/+) wins over a complete number, an emptied
    // field stays empty until the user types or leaves it.
    LaunchedEffect(value, focused) {
        val typed = text.text.toIntOrNull()
        if (!focused || (typed != null && typed != value)) text = TextFieldValue(pad(value), TextRange(2))
    }
    BasicTextField(
        value = text,
        onValueChange = { input ->
            val digits = input.text.filter(Char::isDigit).take(2)
            text = input.copy(text = digits, selection = TextRange(digits.length))
            digits.toIntOrNull()?.takeIf { it in range }?.let(onValue)
        },
        modifier = Modifier.width(width).heightIn(min = Dimens.touch)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.DirectionUp -> { onValue(if (value + 1 > range.last) range.first else value + 1); true }
                    Key.DirectionDown -> { onValue(if (value - 1 < range.first) range.last else value - 1); true }
                    else -> false
                }
            }
            .semantics { contentDescription = label },
        singleLine = true,
        textStyle = LocalAppTypography.current.numeral(app.larmu.ui.theme.Numeral.ROW).copy(fontSize = fontSize, fontWeight = weight, textAlign = TextAlign.Center, color = live.sky.ink),
        cursorBrush = SolidColor(c.accent),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        decorationBox = { inner -> Box(Modifier.heightIn(min = Dimens.touch), contentAlignment = Alignment.Center) { inner() } },
    )
}

private fun pad(n: Int) = n.toString().padStart(2, '0')
