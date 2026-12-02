package app.larmu.ui.editor

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.larmu.ui.components.Wheel
import app.larmu.ui.components.wheelRowHeight
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.format.TimeFormat
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_edit_half
import app.larmu.ui.resources.edit_unit_h
import app.larmu.ui.resources.edit_unit_m
import app.larmu.ui.resources.time_am
import app.larmu.ui.resources.time_pm
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.Numeral
import org.jetbrains.compose.resources.stringResource

/**
 * The time on wheels (2026-12-02 user decision: nothing typed, no − / +): 오전/오후 · hour · minute, or hour (00–23) · minute on
 * a 24-hour clock. 오전/오후 stands where the language writes it (first in ko, last in en). Turning the hour past 11 crosses
 * into the other half, as a clock does; the minute goes round on its own (59 → 00 keeps the hour). Every minute can be
 * picked. A band behind the middle rows marks the picked time; hour:minute stays in that order in RTL. [update] takes a
 * change of the draft (several rows may pass between two frames, each applies to the newest draft).
 */
@Composable
fun TimeWheels(draft: Draft, format: TimeFormat, update: ((Draft) -> Draft) -> Unit, modifier: Modifier = Modifier) {
    val type = LocalAppTypography.current
    val c = LocalAppColors.current
    val digits = type.numeral(Numeral.ROW).copy(fontSize = type.numeral(Numeral.ROW).fontSize * 1.1f)
    // 오전/오후 are words: the language's font (CJK: the system's), not the numerals' Pretendard.
    val words = digits.copy(fontSize = digits.fontSize * 0.68f, fontFeatureSettings = null, fontFamily = type.fontFamily)
    val row = wheelRowHeight(digits) // one height for all three, so 오전/오후 lines up with the digits at any font size
    val h24 = format.h24
    val am = stringResource(Res.string.time_am)
    val pm = stringResource(Res.string.time_pm)
    val apFirst = format.parts(draft.time).apFirst
    val half: @Composable () -> Unit = {
        if (!h24) {
            Wheel(
                count = 2, index = if (draft.hour >= 12) 1 else 0,
                onStep = { n -> update { d -> d.copy(hour = d.hour % 12 + if (((if (d.hour >= 12) 1 else 0) + n).coerceIn(0, 1) == 1) 12 else 0) } },
                text = { if (it == 1) pm else am }, spoken = if (draft.hour >= 12) pm else am,
                label = stringResource(Res.string.app_edit_half), style = words, cyclic = false, width = 84.dp, rowHeight = row,
            )
        }
    }
    val hourUnit = stringResource(Res.string.edit_unit_h)
    val minuteUnit = stringResource(Res.string.edit_unit_m)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier.drawBehind {
                val h = row.toPx()
                drawRoundRect(c.chip, Offset(0f, (size.height - h) / 2f), Size(size.width, h), CornerRadius(16.dp.toPx()))
            }.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (apFirst) half()
            Wheel(
                count = if (h24) 24 else 12, index = if (h24) draft.hour else draft.hour % 12,
                // 12-hour: 11 → 12 is a step of an hour on the day, so 오전 11시 turns into 오후 12시.
                onStep = { n -> update { d -> d.copy(hour = ((d.hour + n) % 24 + 24) % 24) } },
                text = { i -> if (h24) i.toString().padStart(2, '0') else (if (i == 0) 12 else i).toString() },
                spoken = LarmuText.app_edit_hourValue(n = if (h24) draft.hour else (draft.hour % 12).let { if (it == 0) 12 else it }).resolve(),
                label = hourUnit, style = digits, rowHeight = row,
            )
            AppText(":", Modifier.clearAndSetSemantics { }, style = digits.copy(fontWeight = FontWeight(650)))
            Wheel(
                count = 60, index = draft.minute,
                onStep = { n -> update { d -> d.copy(minute = ((d.minute + n) % 60 + 60) % 60) } },
                text = { it.toString().padStart(2, '0') },
                spoken = LarmuText.common_min(n = draft.minute).resolve(),
                label = minuteUnit, style = digits, rowHeight = row,
            )
            if (!apFirst) half()
        }
    }
}
