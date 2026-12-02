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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.larmu.shared.domain.ZoneCoordinates
import app.larmu.shared.domain.Zones
import app.larmu.ui.components.HelpButton
import app.larmu.ui.components.LarmuBottomSheet
import app.larmu.ui.components.LarmuTextField
import app.larmu.ui.components.MetaRow
import app.larmu.ui.components.MetaText
import app.larmu.ui.components.SheetTitle
import app.larmu.ui.platform.LocaleFormat
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_tz_all
import app.larmu.ui.resources.app_tz_here
import app.larmu.ui.resources.app_tz_none
import app.larmu.ui.resources.app_tz_recent
import app.larmu.ui.resources.app_tz_search
import app.larmu.ui.resources.tz_alarmHelp
import app.larmu.ui.resources.tz_hasDst
import app.larmu.ui.resources.tz_rule
import app.larmu.ui.resources.tz_title
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.text.LocalAppLanguage
import kotlinx.datetime.Instant
import kotlinx.datetime.offsetAt
import org.jetbrains.compose.resources.stringResource

/**
 * 시간대 sheet (design `SH.tz`, A3 IANA; the whole list since 2026-12-02 — five samples did not show what else there is): the
 * zone this alarm follows (it rings at the same moment while travelling, only the display changes). A tall sheet: the search
 * field, then 이 기기 (this device's zone), 최근 사용 (the alarm's own and the zones my other alarms follow) and 전체 — every
 * zone of tzdb zone.tab, the ones with a place for the sun and the moon on the face, west to east by today's UTC offset,
 * then by name. A search matches the place's name (localized and the ID's), the country (name or ISO code) and the offset
 * (`UTC+9`, `GMT-3`, `+5:30`, `UTC` or `GMT` alone for +0). Picking one closes the sheet.
 */
@Composable
fun TimeZoneSheet(visible: Boolean, selected: String, deviceZone: String, now: Instant, onPick: (String) -> Unit, onClose: () -> Unit) {
    val title = stringResource(Res.string.tz_title)
    val ports = LocalPlatformPorts.current
    val alarms = ports.alarms.alarms.collectAsStateWithLifecycle().value
    LarmuBottomSheet(visible, onClose, title, tall = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SheetTitle(title, Modifier.weight(1f))
            HelpButton(title, listOf(stringResource(Res.string.tz_alarmHelp), stringResource(Res.string.tz_rule)))
        }
        var query by rememberSaveable(visible) { mutableStateOf("") }
        LarmuTextField(query, { query = it }, stringResource(Res.string.app_tz_search), maxLength = 40,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search))
        val format = ports.localeFormat
        val hour = now.epochSeconds / 3600
        val all = remember(format, hour, LocalAppLanguage.current) { zoneEntries(format, now) } // names in the language shown
        val recent = remember(alarms, selected, deviceZone) {
            (listOf(selected) + alarms.orEmpty().map { it.zoneId }).distinct().filter { it != deviceZone }
        }
        val sections: List<Pair<String?, List<ZoneEntry>>> = run {
            val q = query.trim()
            if (q.isNotEmpty()) listOf(null to all.filter { it.matches(q) })
            else {
                val byId = all.associateBy { it.id }
                fun entry(id: String): ZoneEntry? = byId[id] ?: zoneEntry(id, format, now)
                listOfNotNull(
                    entry(deviceZone)?.let { stringResource(Res.string.app_tz_here) to listOf(it) },
                    recent.mapNotNull { entry(it) }.takeIf { it.isNotEmpty() }?.let { stringResource(Res.string.app_tz_recent) to it },
                    stringResource(Res.string.app_tz_all) to all,
                )
            }
        }
        val list = rememberLazyListState()
        LaunchedEffect(query) { list.scrollToItem(0) }
        if (sections.all { it.second.isEmpty() }) {
            AppText(stringResource(Res.string.app_tz_none), Modifier.padding(top = 16.dp), color = LocalLiveColors.current.ink2)
        } else {
            LazyColumn(Modifier.weight(1f).padding(top = 8.dp).selectableGroup(), state = list) {
                sections.forEach { (heading, rows) ->
                    if (heading != null) item(key = "h:$heading") { SectionTitle(heading) }
                    items(rows, key = { (heading ?: "") + it.id }) { e -> ZoneRow(e, e.id == selected) { onPick(e.id) } }
                }
                item { Box(Modifier.padding(bottom = 18.dp)) }
            }
        }
    }
}

/** One zone as listed: its place and country in the user's language, today's offset. */
private class ZoneEntry(val id: String, val name: String, val country: String?, val countryCode: String?, val offsetSeconds: Int, val offset: String) {
    private val haystack = listOfNotNull(name, id.replace('_', ' '), country, countryCode).joinToString("\n").lowercase()

    fun matches(query: String): Boolean {
        val q = query.lowercase().replace('−', '-').trim()
        offsetQuery(q)?.let { return it == offsetSeconds }
        return haystack.contains(q)
    }
}

/** `utc+9`, `gmt -3`, `+5:30`, `-03:00`, `utc`, `gmt` → seconds east of UTC; null for anything else. */
internal fun offsetQuery(q: String): Int? {
    val m = Regex("""^(?:utc|gmt)?\s*(?:([+-])\s*(\d{1,2})(?::?(\d{2}))?)?$""").matchEntire(q) ?: return null
    if (m.groupValues[1].isEmpty()) return if (q.startsWith("utc") || q.startsWith("gmt")) 0 else null
    val sign = if (m.groupValues[1] == "-") -1 else 1
    return sign * (m.groupValues[2].toInt() * 3600 + (m.groupValues[3].toIntOrNull() ?: 0) * 60)
}

/** Every zone.tab zone this platform's tzdb knows and the shared rules accept, west to east, then by name. */
private fun zoneEntries(format: LocaleFormat, now: Instant): List<ZoneEntry> =
    ZoneCoordinates.zones.mapNotNull { id -> zoneEntry(id, format, now) }.sortedWith(compareBy({ it.offsetSeconds }, { it.name }))

private fun zoneEntry(id: String, format: LocaleFormat, now: Instant): ZoneEntry? {
    // Only what an alarm may follow (PRD 6.3.8): a device on an offset zone (GMT+09:00) or anything else the shared rules
    // refuse is not offered, or saving would fail.
    val zone = runCatching { Zones.requireIana(id) }.getOrNull() ?: return null
    val code = ZoneCoordinates.country(id)
    return ZoneEntry(id, format.zoneName(id), code?.let(format::countryName), code, zone.offsetAt(now).totalSeconds, utcOffsetText(id, now))
}

@Composable
private fun SectionTitle(text: String) {
    AppText(text, Modifier.padding(start = 4.dp, top = 16.dp, bottom = 6.dp).semantics { heading() },
        style = LocalAppTypography.current.label.copy(fontWeight = FontWeight(650)), color = LocalLiveColors.current.ink2)
}

/** css `.radio-row`: dot, place name, then the country, UTC+9 and 서머타임 있음 as separate pieces (copy-diet 3 B). */
@Composable
private fun ZoneRow(e: ZoneEntry, selected: Boolean, onClick: () -> Unit) {
    val c = LocalAppColors.current
    val type = LocalAppTypography.current
    val dst = stringResource(Res.string.tz_hasDst)
    val now = app.larmu.ui.app.LocalWallClock.current.value.now
    val observes = remember(e.id, now.epochSeconds / 86_400) { observesDst(e.id, now) }
    val line = LocalLiveColors.current.line
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).drawBehind { drawLine(line(), androidx.compose.ui.geometry.Offset(0f, size.height), androidx.compose.ui.geometry.Offset(size.width, size.height), 1.dp.toPx()) }
            .selectable(selected, role = Role.RadioButton, onClick = onClick).padding(start = 6.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(20.dp).border(2.dp, if (selected) c.accent else c.lineStrong, CircleShape), contentAlignment = Alignment.Center) {
            if (selected) Box(Modifier.size(10.dp).drawBehind { drawCircle(c.accent) })
        }
        Column(Modifier.weight(1f)) {
            AppText(e.name, style = type.body.copy(fontWeight = FontWeight(550)))
            MetaRow { listOfNotNull(e.country, e.offset, dst.takeIf { observes }).forEach { MetaText(it) } }
        }
    }
}
