package app.larmu.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import app.larmu.shared.domain.ActionType
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.ButtonSize
import app.larmu.ui.components.LarmuBottomSheet
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.SheetActions
import app.larmu.ui.components.SheetText
import app.larmu.ui.components.SheetTitle
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.glass.rememberColor
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.cs_allow
import app.larmu.ui.resources.cs_checkAll
import app.larmu.ui.resources.cs_f_alarm
import app.larmu.ui.resources.cs_f_allow
import app.larmu.ui.resources.cs_f_allowV_dismiss
import app.larmu.ui.resources.cs_f_allowV_snooze
import app.larmu.ui.resources.cs_f_off
import app.larmu.ui.resources.cs_f_offV
import app.larmu.ui.resources.cs_f_when
import app.larmu.ui.resources.cs_f_whenV
import app.larmu.ui.resources.cs_finalNote
import app.larmu.ui.resources.cs_mineOnly
import app.larmu.ui.resources.cs_next
import app.larmu.ui.resources.cs_no
import app.larmu.ui.resources.cs_prev
import app.larmu.ui.resources.cs_req
import app.larmu.ui.resources.cs_riskGroup
import app.larmu.ui.resources.cs_risk_dismiss_1
import app.larmu.ui.resources.cs_risk_dismiss_2
import app.larmu.ui.resources.cs_risk_dismiss_3
import app.larmu.ui.resources.cs_risk_snooze_1
import app.larmu.ui.resources.cs_risk_snooze_2
import app.larmu.ui.resources.cs_risk_snooze_3
import app.larmu.ui.resources.cs_step1
import app.larmu.ui.resources.cs_step2
import app.larmu.ui.resources.cs_warnB
import app.larmu.ui.resources.cs_warn_dismiss
import app.larmu.ui.resources.cs_warn_snooze
import app.larmu.ui.resources.privacy_smallGroup
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import org.jetbrains.compose.resources.stringResource

/**
 * 원격 수신 동의 2단계 (design/final `SH.consent`, FR-025) for [type] in one alarm: ① the three risks, each ticked (or all at
 * once with 모두 확인했어요), ② the summary — the alarm, what is allowed, how to turn it off, from when. 허용하기 turns it on
 * in the editor's draft only ([onAllow]); 저장 applies it. 동의하지 않을래요, the handle and back close it with no change.
 */
@Composable
fun ConsentSheet(type: ActionType?, alarmName: String, alarmWhen: String, onAllow: (ActionType) -> Unit, onClose: () -> Unit) {
    // Kept while the sheet animates out.
    var shown by remember { mutableStateOf(type ?: ActionType.DISMISS) }
    if (type != null) shown = type
    val what = actText(shown).resolve()
    LarmuBottomSheet(type != null, onClose, LarmuText.cs_riskTitle(what = what).resolve()) {
        // Inside the sheet: kept while it closes, gone once it is closed, so it opens at step 1 every time.
        var final by rememberSaveable { mutableStateOf(false) }
        var checked by rememberSaveable { mutableStateOf(emptyList<Int>()) }
        val title = if (final) LarmuText.cs_finalTitle(name = alarmName, what = what).resolve() else LarmuText.cs_riskTitle(what = what).resolve()
        Step(stringResource(if (final) Res.string.cs_step2 else Res.string.cs_step1))
        SheetTitle(title)
        if (final) {
            Summary(
                listOf(
                    stringResource(Res.string.cs_f_alarm) to alarmWhen,
                    stringResource(Res.string.cs_f_allow) to stringResource(if (shown == ActionType.DISMISS) Res.string.cs_f_allowV_dismiss else Res.string.cs_f_allowV_snooze),
                    stringResource(Res.string.cs_f_off) to stringResource(Res.string.cs_f_offV),
                    stringResource(Res.string.cs_f_when) to stringResource(Res.string.cs_f_whenV),
                ),
            )
            Small(stringResource(Res.string.cs_finalNote))
            Small(stringResource(Res.string.privacy_smallGroup))
            SheetActions {
                LarmuButton(stringResource(Res.string.cs_allow), { onAllow(shown) }, Modifier.fillMaxWidth(), size = ButtonSize.LARGE)
                LarmuButton(stringResource(Res.string.cs_prev), { final = false }, Modifier.fillMaxWidth(), kind = ButtonKind.TEXT)
            }
        } else {
            SheetText(LarmuText.cs_only(name = alarmName).resolve())
            Note(LarmuIcons.alert, stringResource(Res.string.cs_warnB), stringResource(if (shown == ActionType.DISMISS) Res.string.cs_warn_dismiss else Res.string.cs_warn_snooze))
            val risks = if (shown == ActionType.DISMISS) DISMISS_RISKS else SNOOZE_RISKS
            val group = stringResource(Res.string.cs_riskGroup)
            Column(Modifier.padding(top = 14.dp).semantics { contentDescription = group }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                risks.forEachIndexed { i, risk ->
                    RiskRow(stringResource(risk), i in checked) { on -> checked = if (on) checked + i else checked - i }
                }
            }
            Small(stringResource(Res.string.cs_mineOnly), muted = true)
            val all = checked.size == risks.size
            SheetActions {
                LarmuButton(stringResource(if (all) Res.string.cs_next else Res.string.cs_checkAll), { if (all) final = true else checked = risks.indices.toList() },
                    Modifier.fillMaxWidth(), size = ButtonSize.LARGE)
                LarmuButton(stringResource(Res.string.cs_no), onClose, Modifier.fillMaxWidth(), kind = ButtonKind.TEXT)
            }
        }
    }
}

private val DISMISS_RISKS = listOf(Res.string.cs_risk_dismiss_1, Res.string.cs_risk_dismiss_2, Res.string.cs_risk_dismiss_3)
private val SNOOZE_RISKS = listOf(Res.string.cs_risk_snooze_1, Res.string.cs_risk_snooze_2, Res.string.cs_risk_snooze_3)

/** css `.sheet-step`. */
@Composable
private fun Step(text: String) {
    AppText(text, Modifier.padding(top = 4.dp), style = LocalAppTypography.current.caption.copy(fontWeight = FontWeight(650), letterSpacing = 0.03.em),
        color = rememberColor(LocalAppColors.current.accentInk))
}

/** css `.risk-row`: a required check (box, [필수], the risk). */
@Composable
private fun RiskRow(text: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val c = LocalAppColors.current
    val shape = RoundedCornerShape(18.dp)
    val box = RoundedCornerShape(8.dp)
    val required = stringResource(Res.string.cs_req)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(shape).background(c.chip).border(1.dp, c.line, shape)
            .toggleable(on, role = Role.Checkbox, onValueChange = onChange).padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.padding(top = 1.dp).size(24.dp).then(if (on) Modifier.background(c.accent, box) else Modifier).border(2.dp, if (on) c.accent else c.lineStrong, box),
            contentAlignment = Alignment.Center,
        ) {
            if (on) Icon(LarmuIcons.check, contentDescription = null, size = 18.dp, tint = rememberColor(c.onAccent))
        }
        BasicText(
            buildAnnotatedString {
                withStyle(SpanStyle(color = c.accentInk, fontWeight = FontWeight(650))) { append(required) }
                append(text)
            },
            Modifier.weight(1f),
            style = LocalAppTypography.current.bodyS.copy(lineHeight = 1.45.em),
            color = LocalLiveColors.current.ink,
        )
    }
}

/** css `dl.sum`: label and value per row on the chip, the value bold at the end. */
@Composable
private fun Summary(rows: List<Pair<String, String>>) {
    val c = LocalAppColors.current
    val type = LocalAppTypography.current
    Column(Modifier.padding(top = 6.dp, bottom = 12.dp).fillMaxWidth().background(c.chip, RoundedCornerShape(20.dp)).padding(horizontal = 14.dp, vertical = 6.dp)) {
        rows.forEachIndexed { i, (label, value) ->
            if (i > 0) Spacer(Modifier.fillMaxWidth().height(1.dp).background(c.line))
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                AppText(label, style = type.bodyS, color = LocalLiveColors.current.ink2)
                AppText(value, Modifier.weight(1f), style = type.bodyS.copy(fontWeight = FontWeight(600)), textAlign = TextAlign.End)
            }
        }
    }
}

@Composable
private fun Small(text: String, muted: Boolean = false) {
    AppText(text, Modifier.padding(top = 10.dp), style = LocalAppTypography.current.label.copy(fontWeight = FontWeight(400)),
        color = if (muted) LocalLiveColors.current.ink2 else LocalLiveColors.current.ink)
}
