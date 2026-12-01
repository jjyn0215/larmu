package app.larmu.ui.history

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.ui.app.LocalWallClock
import app.larmu.ui.components.BigTime
import app.larmu.ui.components.PillShape
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.components.MetaText
import app.larmu.ui.components.MetaRow
import app.larmu.ui.components.HelpButton
import app.larmu.ui.format.dayText
import app.larmu.ui.format.rememberTimeFormat
import app.larmu.ui.glass.glass
import app.larmu.ui.glass.rememberColor
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcon
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.platform.HistoryDelivery
import app.larmu.ui.platform.HistoryEntry
import app.larmu.ui.platform.HistoryKind
import app.larmu.ui.platform.HistorySource
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.deliv_accepted
import app.larmu.ui.resources.deliv_pending
import app.larmu.ui.resources.hist_appliedDismissAnon
import app.larmu.ui.resources.hist_appliedNote
import app.larmu.ui.resources.hist_appliedSnoozeAnon
import app.larmu.ui.resources.hist_empty
import app.larmu.ui.resources.hist_f_all
import app.larmu.ui.resources.hist_f_applied
import app.larmu.ui.resources.hist_f_dismiss
import app.larmu.ui.resources.hist_f_snooze
import app.larmu.ui.resources.hist_f_test
import app.larmu.ui.resources.hist_f_timeout
import app.larmu.ui.resources.hist_filter
import app.larmu.ui.resources.hist_k_applied
import app.larmu.ui.resources.hist_k_dismiss
import app.larmu.ui.resources.hist_k_snooze
import app.larmu.ui.resources.hist_k_test
import app.larmu.ui.resources.hist_k_timeout
import app.larmu.ui.resources.hist_k_unknown
import app.larmu.ui.resources.hist_otherDevice
import app.larmu.ui.resources.hist_srcAccount
import app.larmu.ui.resources.hist_srcDevice
import app.larmu.ui.resources.hist_testNo
import app.larmu.ui.resources.hist_testOk
import app.larmu.ui.resources.hist_timeoutLine
import app.larmu.ui.resources.scope_device
import app.larmu.ui.resources.scope_groupShort
import app.larmu.ui.resources.scope_selfShort
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.Numeral
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** design `hist.f.*`: 자동 종료 includes 결과 미확인 (design `histFilter === 'timeout'`). */
enum class HistoryFilter(internal val label: StringResource) {
    ALL(Res.string.hist_f_all), DISMISS(Res.string.hist_f_dismiss), SNOOZE(Res.string.hist_f_snooze), TIMEOUT(Res.string.hist_f_timeout),
    APPLIED(Res.string.hist_f_applied), TEST(Res.string.hist_f_test);

    fun shows(kind: HistoryKind): Boolean = when (this) {
        ALL -> true
        DISMISS -> kind == HistoryKind.DISMISS
        SNOOZE -> kind == HistoryKind.SNOOZE
        TIMEOUT -> kind == HistoryKind.TIMEOUT || kind == HistoryKind.UNKNOWN
        APPLIED -> kind == HistoryKind.APPLIED
        TEST -> kind == HistoryKind.TEST
    }
}

/**
 * 기록 (design/final `history`, A7) under the tab head: the filter, then a day heading and a list per day, newest first —
 * what I pressed (해제 · 스누즈 n회째, how far it reached, a group send's delivery, 이 기기만), what rang out, a group command
 * applied to me (never counted as my response), the 1-minute test's answer — each with where it was read from. The
 * applied-command note stays at the foot: a dismiss is not proof of waking.
 */
@Composable
fun ColumnScope.HistoryScreen() {
    val ports = LocalPlatformPorts.current
    LifecycleResumeEffect(ports.history) {
        ports.history.refresh() // a ring may have ended meanwhile
        onPauseOrDispose { }
    }
    val entries = ports.history.entries.collectAsStateWithLifecycle().value ?: return
    var filter by rememberSaveable { mutableStateOf(HistoryFilter.ALL) }
    val wall = LocalWallClock.current.value
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    val label = stringResource(Res.string.hist_filter)
    FlowRow(Modifier.padding(top = 14.dp).semantics { contentDescription = label }.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HistoryFilter.entries.forEach { f -> FilterChip(stringResource(f.label), f == filter) { filter = f } }
    }
    val shown = entries.filter { filter.shows(it.kind) }
    if (shown.isEmpty()) {
        Column(Modifier.fillMaxWidth().padding(top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            AppText(stringResource(Res.string.hist_empty), Modifier.semantics { heading() }, style = type.titleM, textAlign = TextAlign.Center)
        }
    }
    shown.groupBy { it.at.toLocalDateTime(wall.zone).date }.forEach { (date, day) ->
        AppText(dayText(date, wall.date), Modifier.padding(top = Dimens.section, start = 4.dp, bottom = 10.dp).semantics { heading() },
            style = type.body.copy(fontWeight = FontWeight(650)))
        val shape = RoundedCornerShape(Dimens.radiusCard)
        Column(Modifier.fillMaxWidth().glass(Dimens.backdrop.glass, shape)) {
            day.forEachIndexed { i, e ->
                if (i > 0) Spacer(Modifier.fillMaxWidth().height(1.dp).background(LocalAppColors.current.line))
                HistoryRow(e)
            }
        }
    }
    // copy-diet 4: what a group action in my history means, on demand (it used to close the screen as a paragraph).
    if (entries.any { it.kind == HistoryKind.APPLIED }) {
        Row(Modifier.fillMaxWidth().padding(top = Dimens.section), horizontalArrangement = Arrangement.End) {
            HelpButton(stringResource(Res.string.hist_k_applied), listOf(stringResource(Res.string.hist_appliedNote)))
        }
    }
}

/** css `.chip[role=radio]`. */
@Composable
private fun FilterChip(text: String, on: Boolean, onPick: () -> Unit) {
    val c = LocalAppColors.current
    val bg = if (on) Modifier.background(c.accent, PillShape) else Modifier.glass(Dimens.backdrop.button, PillShape)
    Row(
        Modifier.heightIn(min = Dimens.touch).widthIn(min = Dimens.touch).then(bg).border(1.dp, if (on) c.accent else c.line, PillShape).clip(PillShape)
            .selectable(on, role = Role.RadioButton, onClick = onPick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        AppText(text, style = LocalAppTypography.current.bodyS.copy(fontWeight = FontWeight(if (on) 650 else 500)),
            color = if (on) rememberColor(c.onAccent) else LocalLiveColors.current.ink)
    }
}

/** css `.hrow`: the time, what happened and which alarm, the details as separate pieces, and where it was read from (an icon with that as its name). */
@Composable
private fun HistoryRow(e: HistoryEntry) {
    val type = LocalAppTypography.current
    val wall = LocalWallClock.current.value
    val format = rememberTimeFormat()
    val (icon, kind) = when (e.kind) {
        HistoryKind.DISMISS -> LarmuIcons.check to Res.string.hist_k_dismiss
        HistoryKind.SNOOZE -> LarmuIcons.snooze to Res.string.hist_k_snooze
        HistoryKind.TIMEOUT -> LarmuIcons.clock to Res.string.hist_k_timeout
        HistoryKind.UNKNOWN -> LarmuIcons.alert to Res.string.hist_k_unknown
        HistoryKind.APPLIED -> LarmuIcons.users to Res.string.hist_k_applied
        HistoryKind.TEST -> LarmuIcons.bell to Res.string.hist_k_test
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 10.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        BigTime(e.at.toLocalDateTime(wall.zone).time, Numeral.ROW, format = format)
        Column(Modifier.weight(1f)) {
            // What, then which alarm, then the details — separate pieces in reading order, no dot (copy-diet 3 B).
            AppText(stringResource(kind), style = type.bodyS.copy(fontWeight = FontWeight(600)))
            AppText(e.title, style = type.bodyS)
            MetaRow(Modifier.padding(top = 2.dp)) { detail(e).forEach { MetaText(it) } }
        }
        SourceIcon(icon, e.kind, stringResource(if (e.source == HistorySource.DEVICE) Res.string.hist_srcDevice else Res.string.hist_srcAccount))
    }
}

/** css `.hrow .kind`: the kind's icon in a 36dp chip circle, in the kind's colour (`.k-dismiss` ok, `.k-snooze` accent ink, …). */
@Composable
private fun SourceIcon(icon: LarmuIcon, kind: HistoryKind, label: String) {
    val c = LocalAppColors.current
    val tint = when (kind) {
        HistoryKind.DISMISS -> c.ok
        HistoryKind.SNOOZE -> c.accentInk
        HistoryKind.TIMEOUT, HistoryKind.UNKNOWN -> c.warn
        HistoryKind.APPLIED -> c.group
        HistoryKind.TEST -> c.ink
    }
    Box(Modifier.size(36.dp).background(c.chip, CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = label, size = 20.dp, tint = rememberColor(tint))
    }
}

/** design `histRow` KIND lines, as pieces: the press, how far it reached, then a group send's delivery. */
@Composable
private fun detail(e: HistoryEntry): List<String> {
    val scope = when {
        e.here -> stringResource(Res.string.scope_device)
        e.scope == ActionScope.CONSENTED_GROUP -> stringResource(Res.string.scope_groupShort)
        else -> stringResource(Res.string.scope_selfShort)
    }
    val delivery = when (e.delivery) {
        HistoryDelivery.PENDING -> stringResource(Res.string.deliv_pending)
        HistoryDelivery.ACCEPTED -> stringResource(Res.string.deliv_accepted)
        null -> null
    }
    return when (e.kind) {
        HistoryKind.DISMISS -> listOfNotNull(scope, delivery)
        HistoryKind.SNOOZE -> listOfNotNull(LarmuText.hist_snoozeLine(n = e.snoozeCount ?: 1, min = e.snoozeMinutes ?: 5).resolve(), scope, delivery)
        HistoryKind.TIMEOUT -> listOf(stringResource(Res.string.hist_timeoutLine))
        HistoryKind.UNKNOWN -> listOf(LarmuText.hist_unknownLine(device = e.device ?: stringResource(Res.string.hist_otherDevice)).resolve())
        HistoryKind.APPLIED -> {
            val snooze = e.applied == ActionType.SNOOZE
            val by = e.by
            // Not my response: the kind says it (그룹 조작 적용) and the help explains it.
            listOf(if (by == null) stringResource(if (snooze) Res.string.hist_appliedSnoozeAnon else Res.string.hist_appliedDismissAnon)
                else (if (snooze) LarmuText.hist_appliedSnooze(by = by) else LarmuText.hist_appliedDismiss(by = by)).resolve())
        }
        HistoryKind.TEST -> listOf(stringResource(if (e.heard == true) Res.string.hist_testOk else Res.string.hist_testNo))
    }
}
