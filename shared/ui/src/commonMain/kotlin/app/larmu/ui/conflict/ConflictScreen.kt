package app.larmu.ui.conflict

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import app.larmu.shared.domain.DefinitionMerge.Side
import app.larmu.shared.domain.DraftContent
import app.larmu.ui.app.LocalWallClock
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.ButtonSize
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.SubBar
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.components.HelpButton
import app.larmu.ui.format.agoText
import app.larmu.ui.format.dayText
import app.larmu.ui.format.daysText
import app.larmu.ui.format.rememberTimeFormat
import app.larmu.ui.format.zoneText
import app.larmu.ui.glass.glass
import app.larmu.ui.glass.rememberColor
import app.larmu.ui.groups.GroupOrb
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.resources.app_cf_elsewhere
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.cf_mineDraft
import app.larmu.ui.resources.app_cf_onlyMine
import app.larmu.ui.resources.app_cf_mineBase
import app.larmu.ui.resources.app_cf_keepLatest
import app.larmu.ui.resources.app_cf_apply
import app.larmu.ui.resources.app_cf_rule
import app.larmu.ui.resources.app_cf_invalid
import app.larmu.ui.resources.cf_f_days
import app.larmu.ui.resources.cf_f_name
import app.larmu.ui.resources.cf_f_time
import app.larmu.ui.resources.cf_f_tz
import app.larmu.ui.resources.cf_reedit
import app.larmu.ui.resources.cf_on
import app.larmu.ui.resources.badge_off
import app.larmu.ui.resources.cf_f_start
import app.larmu.ui.resources.cf_f_enabled
import app.larmu.ui.resources.cf_same
import app.larmu.ui.resources.cf_someone
import app.larmu.ui.resources.cf_title
import app.larmu.ui.resources.cf_useMine
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.Numeral
import org.jetbrains.compose.resources.stringResource

/**
 * 일정이 먼저 바뀌었어요 (design/final `conflict`, 409): who saved which revision, then each field changed on either side —
 * where both changed it differently, “최신 유지 · {name}” or “내 변경” (latest by default), otherwise the one change and who
 * made it. Nothing is merged automatically: 고른 대로 저장 puts the picks on top of the latest (rev +1), 최신 그대로 두기
 * drops my change, 다시 편집 goes back to the editor. A combination that is not a valid rule asks for other picks.
 */
@Composable
fun ConflictScreen(case: ConflictCase, onApply: (DraftContent) -> Unit, onKeepLatest: () -> Unit, onReedit: () -> Unit) {
    var saved by rememberSaveable(case.alarmId, case.latestRevision) { mutableStateOf("") }
    val picks = decodePicks(saved)
    val rows = conflictRows(case, picks)
    val merged = resolveConflict(case, picks)
    val by = case.latestBy ?: stringResource(if (case.personal) Res.string.app_cf_elsewhere else Res.string.cf_someone)
    val type = LocalAppTypography.current
    val bottom = WindowInsets.navigationBars.asPaddingValues(LocalDensity.current).calculateBottomPadding()
    Column(Modifier.fillMaxSize()) {
        SubBar(stringResource(Res.string.cf_title), onBack = onReedit, navLabel = stringResource(Res.string.cf_reedit))
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = Dimens.gutter, end = Dimens.gutter, bottom = bottom + 32.dp)) {
            Head(case, by)
            // How the picks are saved is behind the info button (copy-diet 4; revisions and the 409 are not the user's words).
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = Dimens.section, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                AppText(LarmuText.cf_nConflicts(n = rows.count { it.conflict }).resolve(), Modifier.weight(1f).semantics { heading() }, style = type.body.copy(fontWeight = FontWeight(650)))
                HelpButton(stringResource(Res.string.cf_title), listOf(stringResource(Res.string.app_cf_rule)))
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                rows.forEach { row ->
                    RowCard(case, row, merged, by) { side -> saved = encodePicks(picks + (row.field to side)) }
                }
            }
            if (merged == null) {
                AppText(stringResource(Res.string.app_cf_invalid), Modifier.padding(top = 12.dp, start = 4.dp, end = 4.dp),
                    style = type.label.copy(fontWeight = FontWeight(400)), color = rememberColor(LocalAppColors.current.warn))
            }
            Column(Modifier.fillMaxWidth().padding(top = Dimens.section), verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                LarmuButton(stringResource(Res.string.app_cf_apply), { merged?.let(onApply) }, Modifier.fillMaxWidth(), size = ButtonSize.LARGE, enabled = merged != null)
                LarmuButton(stringResource(Res.string.app_cf_keepLatest), onKeepLatest, Modifier.fillMaxWidth(), kind = ButtonKind.GLASS, size = ButtonSize.LARGE)
                LarmuButton(stringResource(Res.string.cf_reedit), onReedit, kind = ButtonKind.TEXT)
            }
        }
    }
}

/** css `.cf-head`: the latest author's initial on the group's orb, who changed it and when, and that it changed under my edit. */
@Composable
private fun Head(case: ConflictCase, by: String) {
    val type = LocalAppTypography.current
    val c = LocalAppColors.current
    val wall = LocalWallClock.current.value
    val shape = RoundedCornerShape(Dimens.radiusCard)
    Row(Modifier.fillMaxWidth().glass(Dimens.backdrop.glass, shape).padding(18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        val initial = case.latestBy?.trim()?.take(1).orEmpty()
        if (case.groupId != null) {
            GroupOrb(case.groupColor, case.groupId, 44.dp, text = initial)
        } else {
            Box(Modifier.size(44.dp).background(c.chip, CircleShape), contentAlignment = Alignment.Center) {
                AppText(initial, style = type.bodyStrong)
            }
        }
        Column(Modifier.weight(1f)) {
            // Who changed it (and how long ago, when known); the line under it says it changed under my edit.
            val who = case.latestAt?.let { LarmuText.app_cf_who(name = by, ago = agoText((wall.now - it).inWholeMinutes)).resolve() } ?: by
            AppText(who, style = type.bodyS.copy(fontWeight = FontWeight(650)))
            AppText(stringResource(if (case.fromDraft) Res.string.cf_mineDraft else Res.string.app_cf_mineBase),
                Modifier.padding(top = 2.dp), style = type.caption.copy(fontWeight = FontWeight(400)), color = LocalLiveColors.current.ink2)
        }
    }
}

/** css `.cf-row`: the field, its original value, then the choice (both changed) or the one change. */
@Composable
private fun RowCard(case: ConflictCase, row: ConflictRow, merged: DraftContent?, by: String, onPick: (Side) -> Unit) {
    val c = LocalAppColors.current
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    val shape = RoundedCornerShape(Dimens.radiusCard)
    val label = stringResource(row.field.label)
    Column(
        Modifier.fillMaxWidth().glass(Dimens.backdrop.glass, shape, border = if (row.conflict) rememberColor(c.warn.copy(alpha = 0.6f)) else live.line).padding(14.dp),
    ) {
        FlowRow(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, bottom = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            AppText(label, style = type.bodyS.copy(fontWeight = FontWeight(650)))
            AppText(LarmuText.cf_base(v = valueText(row.field, case.base)).resolve(), style = type.caption.copy(fontWeight = FontWeight(400)), color = live.ink2)
        }
        if (row.conflict || row.mustChoose) {
            FlowRow(Modifier.fillMaxWidth().selectableGroup().semantics { contentDescription = label }, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Option(LarmuText.app_cf_keepTheirs(name = by).resolve(), valueText(row.field, case.latest), row.field == ConflictRowField.TIME, row.side == Side.LATEST, Modifier.weight(1f)) { onPick(Side.LATEST) }
                Option(stringResource(Res.string.cf_useMine), valueText(row.field, case.mine), row.field == ConflictRowField.TIME, row.side == Side.MINE, Modifier.weight(1f)) { onPick(Side.MINE) }
            }
        } else {
            val shown = merged ?: if (row.latestChanged) case.latest else case.mine
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 2.dp).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.SpaceBetween) {
                AppText(valueText(row.field, shown), style = type.body.copy(fontWeight = FontWeight(600)))
                val note = when {
                    row.same -> stringResource(Res.string.cf_same)
                    row.latestChanged && !row.mineChanged -> LarmuText.app_cf_onlyTheirs(name = by).resolve()
                    else -> stringResource(Res.string.app_cf_onlyMine)
                }
                AppText(note, style = type.caption.copy(fontWeight = FontWeight(400)), color = live.ink2)
            }
        }
    }
}

/** css `.cf-opt`: a radio card with who it is and the value (the time in thin numerals). */
@Composable
private fun Option(label: String, value: String, time: Boolean, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalAppColors.current
    val type = LocalAppTypography.current
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier.widthIn(min = 140.dp).heightIn(min = 64.dp).clip(shape)
            .background(if (selected) c.accent.copy(alpha = 0.16f) else c.chip, shape)
            .border(1.5.dp, if (selected) c.accent else c.line, shape)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        AppText(label, style = type.caption.copy(fontWeight = FontWeight(400)), color = LocalLiveColors.current.ink2)
        AppText(value, style = if (time) type.numeral(Numeral.ROW) else type.body.copy(fontWeight = FontWeight(600)))
    }
}

@Composable
private fun valueText(field: ConflictRowField, content: DraftContent): String {
    val rule = content.rule
    val wall = LocalWallClock.current.value
    return when (field) {
        ConflictRowField.TIME -> rememberTimeFormat().text(rule.localTime)
        ConflictRowField.REPEAT -> daysText(rule.weekdays) + (rule.endDate?.let { "\n~" + dayText(it, wall.date) } ?: "") // the end on its own line
        ConflictRowField.START_DATE -> dayText(rule.startDate, wall.date)
        ConflictRowField.TITLE -> content.title.ifBlank { "—" }
        ConflictRowField.ZONE -> zoneText(rule.zoneId)
        ConflictRowField.ENABLED -> stringResource(if (rule.enabled) Res.string.cf_on else Res.string.badge_off)
    }
}

private val ConflictRowField.label get() = when (this) {
    ConflictRowField.TIME -> Res.string.cf_f_time
    ConflictRowField.REPEAT -> Res.string.cf_f_days
    ConflictRowField.START_DATE -> Res.string.cf_f_start
    ConflictRowField.TITLE -> Res.string.cf_f_name
    ConflictRowField.ZONE -> Res.string.cf_f_tz
    ConflictRowField.ENABLED -> Res.string.cf_f_enabled
}

private fun encodePicks(picks: Map<ConflictRowField, Side>): String = picks.entries.joinToString(",") { "${it.key.name}=${it.value.name}" }

private fun decodePicks(text: String): Map<ConflictRowField, Side> = text.split(',').filter { '=' in it }.mapNotNull { pair ->
    val (k, v) = pair.split('=', limit = 2)
    runCatching { ConflictRowField.valueOf(k) to Side.valueOf(v) }.getOrNull()
}.toMap()
