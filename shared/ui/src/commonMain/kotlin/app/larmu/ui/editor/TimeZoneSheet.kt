package app.larmu.ui.editor

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.larmu.ui.components.LarmuBottomSheet
import app.larmu.ui.components.LarmuTextField
import app.larmu.ui.components.MetaText
import app.larmu.ui.components.MetaRow
import app.larmu.ui.components.HelpButton
import app.larmu.ui.components.SheetText
import app.larmu.ui.components.SheetTitle
import app.larmu.ui.glass.glass
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_tz_none
import app.larmu.ui.resources.app_tz_search
import app.larmu.ui.resources.tz_alarmHelp
import app.larmu.ui.resources.tz_hasDst
import app.larmu.ui.resources.tz_rule
import app.larmu.ui.resources.tz_title
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import kotlinx.datetime.Instant
import org.jetbrains.compose.resources.stringResource

/**
 * 시간대 sheet (design `SH.tz`, A3 IANA 검색): the zone this alarm follows — it rings at the same moment while travelling,
 * only the display changes. Without a search it offers the alarm's zone, this device's and a few common ones; a search
 * matches IANA IDs and the localized city names, at most [MAX_RESULTS] rows. Picking one closes the sheet.
 */
@Composable
fun TimeZoneSheet(visible: Boolean, selected: String, deviceZone: String, now: Instant, onPick: (String) -> Unit, onClose: () -> Unit) {
    val title = stringResource(Res.string.tz_title)
    LarmuBottomSheet(visible, onClose, title) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SheetTitle(title, Modifier.weight(1f))
            HelpButton(title, listOf(stringResource(Res.string.tz_alarmHelp), stringResource(Res.string.tz_rule)))
        }
        var query by rememberSaveable(visible) { mutableStateOf("") }
        LarmuTextField(query, { query = it }, stringResource(Res.string.app_tz_search), maxLength = 40,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search))
        val format = LocalPlatformPorts.current.localeFormat
        val names = remember(format) { lazy { alarmZoneIds.associateWith { format.zoneName(it) } } }
        val rows = remember(query, selected, deviceZone) {
            val q = query.trim().lowercase()
            if (q.isEmpty()) (listOf(selected, deviceZone) + COMMON).distinct().filter { it in alarmZoneIds || it == selected }
            else alarmZoneIds.filter { id -> id.replace('_', ' ').lowercase().contains(q) || names.value[id].orEmpty().lowercase().contains(q) }.take(MAX_RESULTS)
        }
        val shape = RoundedCornerShape(Dimens.radiusCard)
        if (rows.isEmpty()) {
            AppText(stringResource(Res.string.app_tz_none), Modifier.padding(top = 16.dp), color = LocalLiveColors.current.ink2)
        } else {
            val line = LocalLiveColors.current.line
            Column(Modifier.padding(top = 14.dp).fillMaxWidth().glass(Dimens.backdrop.glass, shape).clip(shape).selectableGroup()) {
                rows.forEachIndexed { i, id ->
                    val divider = if (i == 0) Modifier else Modifier.drawBehind { drawLine(line(), Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }
                    ZoneRow(id, names.value[id] ?: format.zoneName(id), id == selected, now, divider) { onPick(id) }
                }
            }
        }
    }
}

/** css `.radio-row`: dot, place name, then the ID, UTC+9 and 서머타임 있음 as separate pieces (copy-diet 3 B). */
@Composable
private fun ZoneRow(id: String, name: String, selected: Boolean, now: Instant, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalAppColors.current
    val type = LocalAppTypography.current
    val dst = stringResource(Res.string.tz_hasDst)
    val detail = remember(id, now.epochSeconds / 3600) { listOfNotNull(id, utcOffsetText(id, now), dst.takeIf { observesDst(id, now) }) }
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp).selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(start = 18.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(20.dp).border(2.dp, if (selected) c.accent else c.lineStrong, CircleShape), contentAlignment = Alignment.Center) {
            if (selected) Box(Modifier.size(10.dp).drawBehind { drawCircle(c.accent) })
        }
        Column(Modifier.weight(1f)) {
            AppText(name, style = type.body.copy(fontWeight = FontWeight(550)))
            MetaRow { detail.forEach { MetaText(it) } }
        }
    }
}

/** The design's sample zones (서울 · LA · 런던 · 콜카타 · 애들레이드): one each for +9, DST west/east, +5:30 and +9:30. */
private val COMMON = listOf("Asia/Seoul", "America/Los_Angeles", "Europe/London", "Asia/Kolkata", "Australia/Adelaide")
private const val MAX_RESULTS = 40
