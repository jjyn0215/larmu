package app.larmu.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.larmu.ui.app.LocalAppClock
import app.larmu.ui.app.LocalSnackbar
import app.larmu.ui.app.LocalWallClock
import app.larmu.ui.app.WallClock
import app.larmu.ui.components.ApplyStatus
import app.larmu.ui.components.BigTime
import app.larmu.ui.components.MetaRow
import app.larmu.ui.components.MetaText
import app.larmu.ui.components.StateText
import app.larmu.ui.components.Dial24
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.LarmuSegmented
import app.larmu.ui.components.LarmuSwitch
import app.larmu.ui.components.SnackbarResult
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.format.TimeFormat
import app.larmu.ui.format.dayText
import app.larmu.ui.format.daysText
import app.larmu.ui.format.remainText
import app.larmu.ui.format.rememberTimeFormat
import app.larmu.ui.format.spokenTime
import app.larmu.ui.format.zoneText
import app.larmu.ui.glass.glass
import app.larmu.ui.glass.rememberColor
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.AlarmSync
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.platform.ReadinessIssue
import app.larmu.ui.resources.app_badge_conflict
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_hero_mayNotRing
import app.larmu.ui.resources.badge_applyFail
import app.larmu.ui.resources.badge_consentRejected
import app.larmu.ui.resources.badge_notJoined
import app.larmu.ui.resources.badge_off
import app.larmu.ui.resources.badge_remoteUnconfirmed
import app.larmu.ui.resources.badge_syncWait
import app.larmu.ui.resources.card_a11yOff
import app.larmu.ui.resources.empty_cta
import app.larmu.ui.resources.filter_all
import app.larmu.ui.resources.filter_group
import app.larmu.ui.resources.filter_personal
import app.larmu.ui.resources.app_hero_noScreen
import app.larmu.ui.resources.hero_next
import app.larmu.ui.resources.hero_noneSub
import app.larmu.ui.resources.hero_snoozed
import app.larmu.ui.resources.ready_battery
import app.larmu.ui.resources.ready_dnd
import app.larmu.ui.resources.ready_exact
import app.larmu.ui.resources.ready_fullscreen
import app.larmu.ui.resources.ready_notif
import app.larmu.ui.resources.ready_volume
import app.larmu.ui.resources.snack_undo
import app.larmu.ui.resources.sw_join
import app.larmu.ui.resources.sw_on
import app.larmu.ui.resources.today_filter
import app.larmu.ui.resources.today_noneOfKind
import app.larmu.ui.resources.today_now
import app.larmu.ui.text.load
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.Numeral
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalTime
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.rememberResourceEnvironment
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.days

/**
 * 오늘 (design/final `today`): the next ring on this device in the 24-hour dial with the time left, the readiness strip (only with something to check),
 * the type filter and the alarm cards (on/off switch, tap to edit), or the empty state with 알람 만들기. Lives in the tab
 * root's column under the header. [onReadiness] opens the readiness sheet; [onAdd]·[onEdit] the editor (A3).
 */
@Composable
fun ColumnScope.TodayScreen(issues: Set<ReadinessIssue>, onAdd: () -> Unit, onEdit: (String) -> Unit, onReadiness: () -> Unit) {
    val ports = LocalPlatformPorts.current
    val clock = LocalAppClock.current
    val model = viewModel { TodayViewModel(ports.alarms, ports.participation, clock) } // the shell re-reads the list on resume
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val resources = rememberResourceEnvironment()
    LaunchedEffect(model, snackbar, resources) {
        model.messages.collect { toast ->
            val undo = toast.undo
            val action = if (undo != null) getString(resources, Res.string.snack_undo) else null
            val text = toast.text.load(resources)
            scope.launch {
                if (snackbar.show(text, action) == SnackbarResult.ACTION && undo != null) {
                    if (undo.group) model.setParticipating(undo.alarmId, undo.enabled) else model.setEnabled(undo.alarmId, undo.enabled)
                }
            }
        }
    }
    val items = model.items.collectAsStateWithLifecycle().value
    TodayContent(items, issues, onAdd, onEdit, model::setEnabled, onReadiness, model::setParticipating)
}

/** The screen's content for a given list (null: not read yet, nothing below the header). */
@Composable
fun ColumnScope.TodayContent(
    items: List<AlarmItem>?,
    issues: Set<ReadinessIssue>,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onToggle: (String, Boolean) -> Unit,
    onReadiness: () -> Unit,
    onJoin: (String, Boolean) -> Unit = { _, _ -> },
) {
    when {
        items == null -> Unit
        items.isEmpty() -> EmptyToday(onAdd)
        else -> {
            Hero(heroOf(items), noScreen = ReadinessIssue.NOTIFICATIONS in issues)
            // Only while something needs checking (2026-11-29 decision): all ready, the header shield is the way in, its test included.
            if (READY_ORDER.any { it in issues }) ReadyStrip(issues, onReadiness)
            var filter by rememberSaveable { mutableStateOf(AlarmFilter.ALL) }
            val filterLabel = stringResource(Res.string.today_filter)
            LarmuSegmented(
                listOf(stringResource(Res.string.filter_all), stringResource(Res.string.filter_personal), stringResource(Res.string.filter_group)),
                filter.ordinal,
                { filter = AlarmFilter.entries[it] },
                Modifier.padding(top = Dimens.section).fillMaxWidth().semantics { contentDescription = filterLabel },
            )
            val shown = listed(items, filter)
            Column(Modifier.padding(top = Dimens.sectionSmall).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                shown.forEach { item ->
                    // A group alarm's switch is my participation; an alarm the group switched off cannot be joined (design `alarmCard`).
                    val toggle: ((Boolean) -> Unit)? = when {
                        item.group == null -> { on -> onToggle(item.id, on) }
                        item.enabled -> { on -> onJoin(item.id, on) }
                        else -> null
                    }
                    AlarmCard(item, { onEdit(item.id) }, toggle)
                }
                if (shown.isEmpty()) {
                    AppText(stringResource(Res.string.today_noneOfKind), Modifier.fillMaxWidth().padding(16.dp), color = LocalLiveColors.current.ink2, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun Caption(text: String, modifier: Modifier = Modifier) {
    AppText(text, modifier, style = LocalAppTypography.current.caption.copy(letterSpacing = 0.04.em), color = LocalLiveColors.current.ink2, textAlign = TextAlign.Center)
}

/**
 * css `.hero`: at 150% font and more only the time stays in the dial, the day and time left move outside it. [noScreen]:
 * notifications are off here, so the next ring will sound with no screen (limited, P0 2026-12-02) — said under its name.
 */
@Composable
private fun Hero(item: AlarmItem?, noScreen: Boolean = false) {
    val wall = LocalWallClock.current.value
    val big = LocalDensity.current.fontScale >= 1.5f
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    val format = rememberTimeFormat()
    Column(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val next = item?.next
        if (item == null || next == null) {
            Caption(stringResource(Res.string.hero_next), Modifier.padding(top = 6.dp, bottom = 10.dp))
            Dial24(wall.minuteOfDay, wall.minuteOfDay, showArc = false, h24 = format.h24, size = 232.dp) {
                AppText(stringResource(Res.string.hero_noneSub), Modifier.padding(horizontal = 24.dp), style = type.body, color = live.ink2, textAlign = TextAlign.Center)
            }
            return@Column
        }
        val local = next.at.toLocalDateTime(wall.zone)
        // A2 re-check L-c: a refused one stays in the hero, but not as the “next ring” (no kicker over it).
        val kicker = when {
            next.failed -> null
            next.snoozed -> stringResource(Res.string.hero_snoozed)
            else -> LarmuText.hero_nextOn(day = dayText(local.date, wall.date)).resolve()
        }
        // A2 review M1: the OS refused this reservation, so it is not counted down as a ring (design applySummary 'failed'
        // keeps it in view; hiding it would hide the problem): the failure sign and one short line instead of the time left.
        // The readiness strip below leads to the fix.
        val remain: @Composable () -> Unit = {
            if (next.failed) StateText(stringResource(Res.string.app_hero_mayNotRing), ApplyStatus.FAILED)
            else AppText(remainText(next.at, wall.now).resolve(), style = type.bodyS, color = live.ink2, textAlign = TextAlign.Center)
        }
        if (big) kicker?.let { Caption(it, Modifier.padding(top = 6.dp, bottom = 10.dp)) }
        Dial24(wall.minuteOfDay, local.hour * 60 + local.minute, showArc = !next.failed && next.at - wall.now < 1.days, h24 = format.h24, size = if (big) 212.dp else 244.dp) {
            if (!big) kicker?.let { Caption(it) }
            BigTime(local.time, Numeral.DIAL, Modifier.padding(top = 2.dp, bottom = 4.dp), format)
            if (!big) remain()
        }
        if (big) Box(Modifier.padding(top = 10.dp)) { remain() }
        AppText(item.title, Modifier.padding(top = 14.dp, bottom = 6.dp), style = type.titleS, textAlign = TextAlign.Center)
        MetaRow(Modifier.fillMaxWidth(), center = true) { HeroMeta(item, wall, format) }
        if (noScreen && !next.failed) StateText(stringResource(Res.string.app_hero_noScreen), null, Modifier.padding(top = 6.dp))
    }
}

/**
 * Under the hero's name (copy-diet 2, 보조 줄): the days, the group by name only, then an exception if there is one. Personal,
 * this device and the device count are not repeated here (the editor and the device list say them).
 */
@Composable
private fun HeroMeta(item: AlarmItem, wall: WallClock, format: TimeFormat) {
    MetaText(daysText(item.weekdays))
    item.group?.let { MetaText(it.name, icon = LarmuIcons.users) }
    StateMeta(item, wall, format)
}

/**
 * Under a card's name: the days and the group, then what the switch cannot say — a group alarm the group switched off,
 * not joined, snoozed until when — and an exception. A personal alarm that is off says nothing more: the switch does.
 */
@Composable
private fun CardMeta(item: AlarmItem, days: String, wall: WallClock, format: TimeFormat) {
    MetaText(days)
    item.group?.let { MetaText(it.name, icon = LarmuIcons.users) }
    if (item.group != null && !item.enabled) MetaText(stringResource(Res.string.badge_off))
    else if (item.group != null && !item.participating) MetaText(stringResource(Res.string.badge_notJoined))
    val next = item.next
    if (next != null && next.snoozed) {
        MetaText(LarmuText.badge_snoozing(time = format.text(next.at.toLocalDateTime(wall.zone).time)).resolve(), icon = LarmuIcons.snooze)
    }
    StateMeta(item, wall, format)
}

/**
 * The one most urgent exception (copy-diet 2: the rest are in the editor) — not applied, a conflict, consent not applied,
 * remote not confirmed, then waiting to send, never merged into one another — and for an alarm in another zone its zone
 * and its time here, and a DST change within 14 days.
 */
@Composable
private fun StateMeta(item: AlarmItem, wall: WallClock, format: TimeFormat) {
    exceptionOf(item)?.let { (text, status) -> StateText(stringResource(text), status) }
    val zone = zoneWords(item, wall, format) ?: return
    MetaText(zone.zone, icon = LarmuIcons.globe)
    MetaText(zone.here)
    zone.dst?.let { MetaText(it, icon = LarmuIcons.clock, iconTint = rememberColor(LocalAppColors.current.warn)) }
}

/** The one exception a card or the hero shows, most urgent first, never merged into another (with its status icon, or the warning sign). */
private fun exceptionOf(item: AlarmItem): Pair<StringResource, ApplyStatus?>? = when {
    item.sync == AlarmSync.FAILED -> Res.string.badge_applyFail to ApplyStatus.FAILED
    item.sync == AlarmSync.CONFLICT -> Res.string.app_badge_conflict to null
    item.consentRejected -> Res.string.badge_consentRejected to null
    item.remoteUnconfirmed -> Res.string.badge_remoteUnconfirmed to ApplyStatus.UNKNOWN
    item.sync == AlarmSync.WAITING -> Res.string.badge_syncWait to ApplyStatus.QUEUED
    else -> null
}

private class ZoneWords(val zone: String, val here: String, val dst: String?)

/** For an alarm in another zone: its zone, its time here, and a DST change within 14 days; null in this device's zone. */
@Composable
private fun zoneWords(item: AlarmItem, wall: WallClock, format: TimeFormat): ZoneWords? {
    if (item.zoneId == wall.zone.id) return null
    val here = item.next?.let { format.text(it.at.toLocalDateTime(wall.zone).time) } ?: "—"
    val change = remember(item.zoneId, wall.now) { dstChange(item.zoneId, wall.now) }
    val dst = change?.let {
        val date = dayText(it.at.toLocalDateTime(wall.zone).date, wall.date)
        (if (it.deltaMinutes < 0) LarmuText.badge_dstEnd(date = date) else LarmuText.badge_dstStart(date = date)).resolve()
    }
    return ZoneWords(LarmuText.app_today_tzZone(zone = zoneText(item.zoneId)).resolve(), LarmuText.app_today_tzHere(here = zoneText(wall.zone.id), time = here).resolve(), dst)
}

/** css `.ready-strip`: how many things to check with their names (alert); not drawn when all is ready (the shield stays). */
@Composable
private fun ReadyStrip(issues: Set<ReadinessIssue>, onClick: () -> Unit) {
    val c = LocalAppColors.current
    val type = LocalAppTypography.current
    val shape = RoundedCornerShape(28.dp)
    val ordered = READY_ORDER.filter { it in issues }
    val title = LarmuText.ready_stripIssue(n = ordered.size).resolve()
    val sub = ordered.map { stringResource(it.label) }.joinToString(", ")
    Row(
        Modifier.padding(top = 22.dp).fillMaxWidth().heightIn(min = 56.dp).glass(Dimens.backdrop.glass, shape).clip(shape)
            .clickable(role = Role.Button, onClick = onClick).padding(start = 16.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(36.dp).background(c.chip, CircleShape), contentAlignment = Alignment.Center) {
            Icon(LarmuIcons.alert, contentDescription = null, size = 20.dp, tint = rememberColor(c.warn))
        }
        Column(Modifier.weight(1f)) {
            AppText(title, style = type.bodyS.copy(fontWeight = FontWeight(550)))
            AppText(sub, style = type.caption.copy(fontWeight = FontWeight(400)), color = LocalLiveColors.current.ink2)
        }
        Icon(LarmuIcons.chev, contentDescription = null, size = 20.dp)
    }
}

/** css `.acard`: the whole time-and-name area edits (named like the design's card label), the switch turns it on or off. */
@Composable
private fun AlarmCard(item: AlarmItem, onEdit: () -> Unit, onToggle: ((Boolean) -> Unit)?) {
    val wall = LocalWallClock.current.value
    val format = rememberTimeFormat()
    val type = LocalAppTypography.current
    val c = LocalAppColors.current
    val armed = item.enabled && (item.group == null || item.participating)
    val days = daysText(item.weekdays)
    // The card's area is one TalkBack node (clearAndSetSemantics), so what its quiet line says is read here too: the group,
    // when a snooze rings again, the exception and another zone — after 울리지 않음 when it will not ring.
    val snoozing = item.next?.takeIf { it.snoozed }?.let { LarmuText.badge_snoozing(time = format.text(it.at.toLocalDateTime(wall.zone).time)).resolve() }
    val zone = zoneWords(item, wall, format)
    val words = listOfNotNull(item.group?.name, snoozing, exceptionOf(item)?.let { stringResource(it.first) }, zone?.zone, zone?.here, zone?.dst)
    val label = LarmuText.card_a11y(
        time = spokenTime(item.time), name = item.title, days = days,
        state = (if (armed) "" else stringResource(Res.string.card_a11yOff)) + words.joinToString("") { ", $it" },
    ).resolve()
    val shape = RoundedCornerShape(Dimens.radiusCard)
    Row(
        Modifier.fillMaxWidth().glass(Dimens.backdrop.glass, shape).padding(start = 4.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(
            Modifier.weight(1f).heightIn(min = 88.dp).clip(RoundedCornerShape(22.dp))
                .clearAndSetSemantics { contentDescription = label; role = Role.Button; onClick { onEdit(); true } }
                .clickable(onClick = onEdit)
                .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        ) {
            val dim = Modifier.alpha(if (armed) 1f else 0.66f)
            BigTime(item.time, Numeral.CARD, dim, format)
            AppText(item.title, dim.padding(top = 6.dp), style = type.bodyS.copy(fontWeight = FontWeight(550)))
            MetaRow(Modifier.padding(top = 4.dp)) { CardMeta(item, days, wall, format) }
        }
        val group = item.group != null
        LarmuSwitch(
            checked = if (group) item.participating && item.enabled else item.enabled,
            onCheckedChange = onToggle ?: {},
            enabled = onToggle != null,
            contentDescription = item.title + " " + stringResource(if (group) Res.string.sw_join else Res.string.sw_on),
        )
    }
}

/** css `.empty`: the dial at now and 알람 만들기 (copy-diet: no title or body over the one action). */
@Composable
private fun EmptyToday(onAdd: () -> Unit) {
    val wall = LocalWallClock.current.value
    val big = LocalDensity.current.fontScale >= 1.5f
    val type = LocalAppTypography.current
    val format = rememberTimeFormat()
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 28.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Dial24(wall.minuteOfDay, wall.minuteOfDay, showArc = false, h24 = format.h24, size = 220.dp) {
            if (!big) Caption(stringResource(Res.string.today_now))
            BigTime(LocalTime(wall.minuteOfDay / 60, wall.minuteOfDay % 60), Numeral.DIAL_MD, format = format)
        }
        LarmuButton(stringResource(Res.string.empty_cta), onAdd, Modifier.padding(top = 24.dp))
    }
}

/**
 * Order of the readiness checks: the design's READY_KEYS with notifications first (P0 2026-12-02: without them a ring shows
 * no screen at all — RingReadinessAsk.REQUIRED).
 */
internal val READY_ORDER = listOf(
    ReadinessIssue.NOTIFICATIONS, ReadinessIssue.EXACT_ALARM, ReadinessIssue.FULL_SCREEN_INTENT,
    ReadinessIssue.ALARM_VOLUME, ReadinessIssue.BATTERY_OPTIMIZATION, ReadinessIssue.DO_NOT_DISTURB,
)

internal val ReadinessIssue.label: StringResource get() = when (this) {
    ReadinessIssue.EXACT_ALARM -> Res.string.ready_exact
    ReadinessIssue.NOTIFICATIONS -> Res.string.ready_notif
    ReadinessIssue.FULL_SCREEN_INTENT -> Res.string.ready_fullscreen
    ReadinessIssue.ALARM_VOLUME -> Res.string.ready_volume
    ReadinessIssue.BATTERY_OPTIMIZATION -> Res.string.ready_battery
    ReadinessIssue.DO_NOT_DISTURB -> Res.string.ready_dnd
}
