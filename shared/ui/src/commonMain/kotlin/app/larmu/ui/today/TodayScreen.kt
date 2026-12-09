package app.larmu.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.larmu.ui.text.listSeparator
import app.larmu.ui.app.LocalAppClock
import app.larmu.ui.app.LocalSnackbar
import app.larmu.ui.app.LocalWallClock
import app.larmu.ui.app.WallClock
import app.larmu.ui.components.ApplyStatus
import app.larmu.ui.components.BigTime
import app.larmu.ui.components.MetaRow
import app.larmu.ui.components.MetaText
import app.larmu.ui.components.StateText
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
import app.larmu.ui.resources.app_desk_sleepNote
import app.larmu.ui.resources.app_desk_update
import app.larmu.ui.resources.app_hero_noScreen
import app.larmu.ui.resources.hero_next
import app.larmu.ui.resources.hero_noneSub
import app.larmu.ui.resources.hero_snoozed
import app.larmu.ui.resources.ready_battery
import app.larmu.ui.resources.ready_autostart
import app.larmu.ui.resources.ready_background
import app.larmu.ui.resources.ready_dnd
import app.larmu.ui.resources.ready_sleep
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
import app.larmu.ui.text.joinedList
import app.larmu.ui.text.load
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.Numeral
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.LocalTime
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.rememberResourceEnvironment
import org.jetbrains.compose.resources.stringResource
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.key
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.lifecycle.createSavedStateHandle
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.ButtonSize
import app.larmu.ui.components.DialogAction
import app.larmu.ui.components.DialogText
import app.larmu.ui.components.LarmuDialog
import app.larmu.ui.components.SubBar
import app.larmu.ui.nav.LocalNavEntryOnTop
import app.larmu.ui.resources.app_card_select
import app.larmu.ui.resources.app_sel_all
import app.larmu.ui.resources.app_sel_end
import app.larmu.ui.resources.app_sel_none
import app.larmu.ui.resources.common_cancel
import app.larmu.ui.resources.da_bodyGroup
import app.larmu.ui.resources.da_confirm

/** The 오늘 screen's model, one per entry: the selection bar over the screen reads the same one. */
@Composable
fun rememberTodayModel(): TodayViewModel {
    val ports = LocalPlatformPorts.current
    val clock = LocalAppClock.current
    // The shell re-reads the list on resume.
    return viewModel { TodayViewModel(ports.alarms, ports.participation, clock, ports.groups, ports.schedules, ports.connectivity, createSavedStateHandle()) }
}

/**
 * 오늘 (design/final `today`): the next ring on this device in big numerals with the time left, the readiness strip (only with something to check),
 * the type filter and the alarm cards (on/off switch, tap to edit), or the empty state with 알람 만들기. Lives in the tab
 * root's column under the header. [onReadiness] opens the readiness sheet; [onAdd]·[onEdit] the editor (A3). A card is
 * deleted by swiping it away, or several by selecting them with a long press (2026-12-02, [TodayViewModel]); back ends selecting.
 */
@Composable
fun ColumnScope.TodayScreen(
    issues: Set<ReadinessIssue>,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onReadiness: () -> Unit,
    model: TodayViewModel = rememberTodayModel(),
    notices: Set<ReadinessIssue> = emptySet(),
    /** The desktop's 새 버전이 있어요 line (M10 plan §6.1): opens settings, which says how to update. */
    onNewVersion: () -> Unit = {},
) {
    val ports = LocalPlatformPorts.current
    val newVersion = (ports.settings.desktop?.newVersion ?: NoVersion).collectAsStateWithLifecycle().value != null
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val resources = rememberResourceEnvironment()
    // A deletion while the last one's 실행 취소 still shows (two swipes in a row): one snackbar for both, undoing both — a queued
    // second one would leave the first one's undo on screen for its whole time. Any other toast here (switches in a row) takes the
    // place of the one on screen instead of waiting out its 10 s (DI-07 review).
    val open = remember { arrayOfNulls<Pair<Job, TodayViewModel.Undo.Restore>>(1) }
    LaunchedEffect(model, snackbar, resources) {
        model.messages.collect { toast ->
            var undo = toast.undo
            var message = toast.text
            if (undo is TodayViewModel.Undo.Restore) {
                open[0]?.takeIf { it.first.isActive }?.let { (job, before) ->
                    job.cancel()
                    undo = TodayViewModel.Undo.Restore(before.alarms + (undo as TodayViewModel.Undo.Restore).alarms)
                    message = LarmuText.app_deleted(n = (undo as TodayViewModel.Undo.Restore).alarms.size)
                }
            }
            val shown = undo
            val action = if (shown != null) getString(resources, Res.string.snack_undo) else null
            val text = message.load(resources)
            val job = scope.launch {
                if (snackbar.show(text, action, replace = true) == SnackbarResult.ACTION && shown != null) model.undo(shown)
            }
            open[0] = (shown as? TodayViewModel.Undo.Restore)?.let { job to it }
        }
    }
    val items = model.items.collectAsStateWithLifecycle().value
    val selection = model.selection.collectAsStateWithLifecycle().value
    val filter = model.filter.collectAsStateWithLifecycle().value
    // What a card may do follows my roles: they may come after the list (the groups are read from the server).
    val roles = model.roles.collectAsStateWithLifecycle().value
    // Selecting is this screen's while it is the top one: back ends it (registered after the host's, so it comes first). Another
    // screen on top ends it, and a deletion asked meanwhile with it.
    val onTop = LocalNavEntryOnTop.current
    ports.back.Handler(enabled = selection != null && onTop) { model.endSelection() }
    LaunchedEffect(onTop) { if (!onTop) { model.endSelection(); model.cancelDelete() } }
    val actions = remember(model, roles) { CardActions({ deleteKind(it, roles) }, model::startSelection, model::toggle) { id -> model.delete(listOf(id)) } }
    TodayContent(
        items, issues, onAdd, onEdit, model::setEnabled, onReadiness, model::setParticipating,
        filter = filter, onFilter = model::setFilter, selection = selection, actions = actions, notices = notices,
        newVersion = newVersion, onNewVersion = onNewVersion,
    )
    DeleteDialog(model)
}

/** What a card may do besides editing and its switch: how I may delete it, start selecting, toggle it, delete it. */
class CardActions(
    val kindOf: (AlarmItem) -> DeleteKind,
    val select: (String) -> Unit,
    val toggle: (String) -> Unit,
    val delete: (String) -> Unit,
) {
    companion object {
        /** Nothing deletable (previews of the list alone). */
        val None = CardActions({ DeleteKind.NONE }, {}, {}, {})
    }
}

/** The screen's content for a given list (null: not read yet, nothing below the header). [selection] non-null: selecting. */
@Composable
fun ColumnScope.TodayContent(
    items: List<AlarmItem>?,
    issues: Set<ReadinessIssue>,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onToggle: (String, Boolean) -> Unit,
    onReadiness: () -> Unit,
    onJoin: (String, Boolean) -> Unit = { _, _ -> },
    filter: AlarmFilter = AlarmFilter.ALL,
    onFilter: (AlarmFilter) -> Unit = {},
    selection: Set<String>? = null,
    actions: CardActions = CardActions.None,
    /** Limits that are not to fix ([ReadinessIssue.notice]): the desktop's SLEEP is said under the next ring. */
    notices: Set<ReadinessIssue> = emptySet(),
    /** A newer desktop version is out (M10 plan §6.1): one line under the next ring (or 알람 만들기), [onNewVersion] on a tap. */
    newVersion: Boolean = false,
    onNewVersion: () -> Unit = {},
) {
    when {
        items == null -> Unit
        items.isEmpty() -> {
            EmptyToday(onAdd)
            if (newVersion) NewVersionLine(onNewVersion)
        }
        else -> {
            Hero(heroOf(items), noScreen = ReadinessIssue.NOTIFICATIONS in issues, sleeps = ReadinessIssue.SLEEP in notices)
            if (newVersion) NewVersionLine(onNewVersion)
            // Only while something needs checking (2026-11-29 decision): all ready, the header shield is the way in, its test included.
            if (READY_ORDER.any { it in issues }) ReadyStrip(issues, onReadiness)
            val filterLabel = stringResource(Res.string.today_filter)
            LarmuSegmented(
                listOf(stringResource(Res.string.filter_all), stringResource(Res.string.filter_personal), stringResource(Res.string.filter_group)),
                filter.ordinal,
                { onFilter(AlarmFilter.entries[it]) },
                Modifier.padding(top = Dimens.section).fillMaxWidth().semantics { contentDescription = filterLabel },
            )
            val shown = listed(items, filter)
            Column(Modifier.padding(top = Dimens.sectionSmall).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                shown.forEach { item ->
                    // Keyed: a card's swipe stays with its alarm when another one leaves the list.
                    key(item.id) {
                        // A group alarm's switch is my participation; an alarm the group switched off cannot be joined (design `alarmCard`).
                        val toggle: ((Boolean) -> Unit)? = when {
                            item.group == null -> { on -> onToggle(item.id, on) }
                            item.enabled -> { on -> onJoin(item.id, on) }
                            else -> null
                        }
                        AlarmCard(item, { onEdit(item.id) }, toggle, actions.kindOf(item), selection?.let { item.id in it }, actions)
                    }
                }
                if (shown.isEmpty()) {
                    AppText(stringResource(Res.string.today_noneOfKind), Modifier.fillMaxWidth().padding(16.dp), color = LocalLiveColors.current.ink2, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

/** 삭제 asked first (any group alarm in it, design `deleteAlarm`): one by its name, several by how many; never undone. */
@Composable
private fun DeleteDialog(model: TodayViewModel) {
    val ask = model.asking.collectAsStateWithLifecycle().value
    // The last one stays while the dialog fades out.
    val last = remember { arrayOfNulls<TodayViewModel.DeleteAsk>(1) }
    if (ask != null) last[0] = ask
    val shown = last[0] ?: return
    LarmuDialog(
        visible = ask != null,
        onDismissRequest = model::cancelDelete,
        title = shown.name?.let { LarmuText.da_title(name = it).resolve() } ?: LarmuText.app_da_titleN(n = shown.count).resolve(),
        icon = { Icon(LarmuIcons.trash, contentDescription = null) },
        text = { DialogText(stringResource(Res.string.da_bodyGroup)) },
        confirm = DialogAction(stringResource(Res.string.da_confirm), model::confirmDelete, destructive = true),
        dismiss = DialogAction(stringResource(Res.string.common_cancel), model::cancelDelete),
    )
}

/**
 * The bar over 오늘 while selecting (2026-12-02, the clock apps' way): ✕ ends it, how many are selected, 전체 선택 (전체 해제 once
 * all are) and 삭제. Pinned over the top of the screen ([app.larmu.ui.app] TabRoot), so it stays while the list scrolls.
 */
@Composable
fun TodaySelectionBar(model: TodayViewModel) {
    val selected = model.selection.collectAsStateWithLifecycle().value ?: return
    val all = model.selectable.collectAsStateWithLifecycle().value
    val everything = all.isNotEmpty() && selected.containsAll(all)
    Box(Modifier.fillMaxWidth()) {
        // Taps on the bar's empty parts stay on the bar (the list scrolls under it).
        Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { } })
        SubBar(
            LarmuText.app_sel_count(n = selected.size).resolve(),
            onBack = model::endSelection,
            navIcon = LarmuIcons.close,
            navLabel = stringResource(Res.string.app_sel_end),
        ) {
            LarmuButton(stringResource(if (everything) Res.string.app_sel_none else Res.string.app_sel_all), model::toggleAll,
                kind = ButtonKind.GLASS, size = ButtonSize.SMALL, enabled = all.isNotEmpty())
            LarmuButton(stringResource(Res.string.da_confirm), model::deleteSelected, kind = ButtonKind.DANGER, size = ButtonSize.SMALL,
                enabled = selected.isNotEmpty())
        }
    }
}

@Composable
private fun Caption(text: String, modifier: Modifier = Modifier) {
    AppText(text, modifier, style = LocalAppTypography.current.caption.copy(letterSpacing = 0.04.em), color = LocalLiveColors.current.ink2, textAlign = TextAlign.Center)
}

/**
 * css `.hero` without a dial (2026-12-02: the 24-hour ring did not read like a clock): what day over the next ring's time in
 * the big thin numerals, the time left under it, then its name and quiet line. Nothing to ring: the caption and 켜진 알람 없음.
 * [noScreen]: notifications are off here, so the next ring will sound with no screen (limited, P0 2026-12-02) — said under its name.
 */
@Composable
private fun Hero(item: AlarmItem?, noScreen: Boolean = false, sleeps: Boolean = false) {
    val wall = LocalWallClock.current.value
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    val format = rememberTimeFormat()
    Column(Modifier.fillMaxWidth().padding(top = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val next = item?.next
        if (item == null || next == null) {
            Caption(stringResource(Res.string.hero_next))
            AppText(stringResource(Res.string.hero_noneSub), Modifier.padding(top = 10.dp, bottom = 8.dp), style = type.body, color = live.ink2, textAlign = TextAlign.Center)
            return@Column
        }
        val local = next.at.toLocalDateTime(wall.zone)
        // A2 re-check L-c: a refused one stays in the hero, but not as the “next ring” (no kicker over it).
        val kicker = when {
            next.failed -> null
            next.snoozed -> stringResource(Res.string.hero_snoozed)
            else -> LarmuText.hero_nextOn(day = dayText(local.date, wall.date)).resolve()
        }
        kicker?.let { Caption(it) }
        BigTime(local.time, Numeral.RING, format = format)
        // A2 review M1: the OS refused this reservation, so it is not counted down as a ring (design applySummary 'failed'
        // keeps it in view; hiding it would hide the problem): the failure sign and one short line instead of the time left.
        // The readiness strip below leads to the fix.
        if (next.failed) StateText(stringResource(Res.string.app_hero_mayNotRing), ApplyStatus.FAILED)
        else AppText(remainText(next.at, wall.now).resolve(), style = type.body, color = live.ink2, textAlign = TextAlign.Center)
        AppText(item.title, Modifier.padding(top = 16.dp, bottom = 6.dp), style = type.titleS, textAlign = TextAlign.Center)
        MetaRow(Modifier.fillMaxWidth(), center = true) { HeroMeta(item, wall, format) }
        if (noScreen && !next.failed) StateText(stringResource(Res.string.app_hero_noScreen), null, Modifier.padding(top = 6.dp))
        // M10 review 2-9: a PC asleep or off never rings — said here, short, where the next ring is (the readiness sheet says more).
        if (sleeps && !next.failed) AppText(stringResource(Res.string.app_desk_sleepNote), Modifier.padding(top = 6.dp), style = type.caption, color = live.ink2,
            textAlign = TextAlign.Center)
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

/** No desktop settings (Android, previews): never a newer version. */
private val NoVersion: StateFlow<String?> = MutableStateFlow(null)

/** M10 plan §6.1: one short line, no version number or explanation (settings has how); a tap opens settings. */
@Composable
private fun NewVersionLine(onClick: () -> Unit) {
    val text = stringResource(Res.string.app_desk_update)
    Row(
        Modifier.padding(top = 14.dp).fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(LarmuIcons.download, contentDescription = null, size = 16.dp)
        AppText(text, Modifier.padding(start = 6.dp), style = LocalAppTypography.current.caption.copy(fontWeight = FontWeight(550)))
    }
}

/** css `.ready-strip`: how many things to check with their names (alert); not drawn when all is ready (the shield stays). */
@Composable
private fun ReadyStrip(issues: Set<ReadinessIssue>, onClick: () -> Unit) {
    val c = LocalAppColors.current
    val type = LocalAppTypography.current
    val shape = RoundedCornerShape(28.dp)
    val ordered = READY_ORDER.filter { it in issues }
    val title = LarmuText.ready_stripIssue(n = ordered.size).resolve()
    val sub = joinedList(ordered.map { stringResource(it.label) })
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

/**
 * css `.acard`: the whole time-and-name area edits (named like the design's card label), the switch turns it on or off. A long
 * press starts selecting with it and a swipe deletes it ([kind]: only one I may delete; TalkBack has both as actions). While
 * selecting ([selected] non-null) a tap selects it and a check takes the switch's place; one I may not delete is dimmed and inert.
 */
@Composable
private fun AlarmCard(item: AlarmItem, onEdit: () -> Unit, onToggle: ((Boolean) -> Unit)?, kind: DeleteKind, selected: Boolean?, actions: CardActions) {
    val wall = LocalWallClock.current.value
    val format = rememberTimeFormat()
    val type = LocalAppTypography.current
    val armed = item.enabled && (item.group == null || item.participating)
    val days = daysText(item.weekdays)
    // The card's area is one TalkBack node (clearAndSetSemantics), so what its quiet line says is read here too: the group,
    // when a snooze rings again, the exception and another zone — after 울리지 않음 when it will not ring.
    val snoozing = item.next?.takeIf { it.snoozed }?.let { LarmuText.badge_snoozing(time = format.text(it.at.toLocalDateTime(wall.zone).time)).resolve() }
    val zone = zoneWords(item, wall, format)
    val words = listOfNotNull(item.group?.name, snoozing, exceptionOf(item)?.let { stringResource(it.first) }, zone?.zone, zone?.here, zone?.dst)
    val separator = listSeparator() // the language's list form, as card.a11yOff starts with (ko/en “, ”, ja “、”)
    val state = (if (armed) "" else stringResource(Res.string.card_a11yOff)) + words.joinToString("") { separator + it }
    val spoken = spokenTime(item.time)
    val label = LarmuText.card_a11y(time = spoken, name = item.title, days = days, state = state).resolve()
    val selectLabel = LarmuText.app_card_a11ySel(time = spoken, name = item.title, days = days, state = state).resolve()
    val selectAction = stringResource(Res.string.app_card_select)
    val deleteAction = stringResource(Res.string.da_confirm)
    val shape = RoundedCornerShape(Dimens.radiusCard)
    val deletable = kind != DeleteKind.NONE
    val selecting = selected != null
    SwipeToDelete(enabled = !selecting && deletable, leaves = kind == DeleteKind.PERSONAL, onSwiped = { actions.delete(item.id) }) {
        Row(
            Modifier.fillMaxWidth()
                .alpha(if (selecting && !deletable) 0.5f else 1f)
                .glass(Dimens.backdrop.glass, shape)
                .then(
                    if (selected == null) Modifier else Modifier.clip(shape)
                        .clearAndSetSemantics {
                            contentDescription = selectLabel
                            role = Role.Checkbox
                            toggleableState = ToggleableState(selected)
                            if (deletable) onClick { actions.toggle(item.id); true } else disabled()
                        }
                        .toggleable(selected, enabled = deletable, role = Role.Checkbox) { actions.toggle(item.id) },
                )
                .padding(start = 4.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Column(
                Modifier.weight(1f).heightIn(min = 88.dp).clip(RoundedCornerShape(22.dp))
                    .then(
                        if (selecting) Modifier else Modifier
                            .clearAndSetSemantics {
                                contentDescription = label; role = Role.Button; onClick { onEdit(); true }
                                if (deletable) {
                                    onLongClick(selectAction) { actions.select(item.id); true }
                                    customActions = listOf(CustomAccessibilityAction(deleteAction) { actions.delete(item.id); true })
                                }
                            }
                            .combinedClickable(onLongClick = if (deletable) ({ actions.select(item.id) }) else null, onClick = onEdit),
                    )
                    .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
            ) {
                val dim = Modifier.alpha(if (armed) 1f else 0.66f)
                BigTime(item.time, Numeral.CARD, dim, format)
                AppText(item.title, dim.padding(top = 6.dp), style = type.bodyS.copy(fontWeight = FontWeight(550)))
                MetaRow(Modifier.padding(top = 4.dp)) { CardMeta(item, days, wall, format) }
            }
            if (selected != null) {
                CheckMark(selected)
            } else {
                val group = item.group != null
                LarmuSwitch(
                    checked = if (group) item.participating && item.enabled else item.enabled,
                    onCheckedChange = onToggle ?: {},
                    enabled = onToggle != null,
                    contentDescription = item.title + " " + stringResource(if (group) Res.string.sw_join else Res.string.sw_on),
                )
            }
        }
    }
}

/** Where the switch was while selecting (the same room, nothing moves): a ring, filled with a check when selected. */
@Composable
private fun CheckMark(checked: Boolean) {
    val c = LocalAppColors.current
    Box(Modifier.size(Dimens.switchTouchWidth, Dimens.touch).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(26.dp).clip(CircleShape)
                .then(if (checked) Modifier.background(c.accent) else Modifier.border(1.5.dp, c.lineStrong, CircleShape)),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) Icon(LarmuIcons.check, contentDescription = null, size = 18.dp, tint = rememberColor(c.onAccent))
        }
    }
}

/** css `.empty`: now in the big thin numerals and 알람 만들기 (copy-diet: no title or body over the one action; no dial since 2026-12-02). */
@Composable
private fun EmptyToday(onAdd: () -> Unit) {
    val wall = LocalWallClock.current.value
    val format = rememberTimeFormat()
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 40.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Caption(stringResource(Res.string.today_now))
        BigTime(LocalTime(wall.minuteOfDay / 60, wall.minuteOfDay % 60), Numeral.RING, format = format)
        LarmuButton(stringResource(Res.string.empty_cta), onAdd, Modifier.padding(top = 28.dp))
    }
}

/**
 * Order of the readiness checks: the design's READY_KEYS with notifications first (P0 2026-12-02: without them a ring shows
 * no screen at all — RingReadinessAsk.REQUIRED).
 */
internal val READY_ORDER = listOf(
    ReadinessIssue.NOTIFICATIONS, ReadinessIssue.EXACT_ALARM, ReadinessIssue.FULL_SCREEN_INTENT,
    ReadinessIssue.ALARM_VOLUME, ReadinessIssue.BATTERY_OPTIMIZATION, ReadinessIssue.DO_NOT_DISTURB,
    ReadinessIssue.AUTOSTART, ReadinessIssue.BACKGROUND, // desktop (M10); SLEEP is a notice, never in the strip
)

internal val ReadinessIssue.label: StringResource get() = when (this) {
    ReadinessIssue.EXACT_ALARM -> Res.string.ready_exact
    ReadinessIssue.NOTIFICATIONS -> Res.string.ready_notif
    ReadinessIssue.FULL_SCREEN_INTENT -> Res.string.ready_fullscreen
    ReadinessIssue.ALARM_VOLUME -> Res.string.ready_volume
    ReadinessIssue.BATTERY_OPTIMIZATION -> Res.string.ready_battery
    ReadinessIssue.DO_NOT_DISTURB -> Res.string.ready_dnd
    ReadinessIssue.AUTOSTART -> Res.string.ready_autostart
    ReadinessIssue.BACKGROUND -> Res.string.ready_background
    ReadinessIssue.SLEEP -> Res.string.ready_sleep
}
