package app.larmu.ui.editor

import app.larmu.ui.nav.sharedNavMorph
import app.larmu.ui.nav.sharedNavBounds
import app.larmu.ui.nav.LocalNavEntryOnTop
import app.larmu.ui.nav.SharedKeys
import app.larmu.ui.nav.ShareWay
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.WeekdaySet
import app.larmu.ui.app.LocalAppClock
import app.larmu.ui.app.LocalSkyPreview
import app.larmu.ui.app.LocalWallClock
import app.larmu.ui.components.ApplyStatus
import app.larmu.ui.components.ApplyStatusIcon
import app.larmu.ui.components.BigTime
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.ButtonSize
import app.larmu.ui.components.Dial24
import app.larmu.ui.components.DialogAction
import app.larmu.ui.components.DialogText
import app.larmu.ui.components.GlassIconButton
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.LarmuDialog
import app.larmu.ui.components.LarmuSegmented
import app.larmu.ui.components.LarmuTextField
import app.larmu.ui.components.PillShape
import app.larmu.ui.components.SubBar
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
import app.larmu.ui.groups.GroupOrb
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.AlarmSync
import app.larmu.ui.platform.GroupSummary
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.platform.ReadinessIssue
import app.larmu.ui.platform.ReadinessState
import app.larmu.ui.platform.RingStyle
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.a11y_close
import app.larmu.ui.resources.alarm_default
import app.larmu.ui.resources.badge_thisDevice
import app.larmu.ui.resources.common_cancel
import app.larmu.ui.resources.common_save
import app.larmu.ui.resources.common_startAccount
import app.larmu.ui.resources.da_body
import app.larmu.ui.resources.da_confirm
import app.larmu.ui.resources.days_every
import app.larmu.ui.resources.days_once
import app.larmu.ui.resources.days_weekdays
import app.larmu.ui.resources.days_weekend
import app.larmu.ui.resources.dc_body
import app.larmu.ui.resources.dc_discard
import app.larmu.ui.resources.dc_keep
import app.larmu.ui.resources.dc_title
import app.larmu.ui.resources.dst_gapRow
import app.larmu.ui.resources.dst_overlapRow
import app.larmu.ui.resources.edit_delete
import app.larmu.ui.resources.edit_devOnSave
import app.larmu.ui.resources.edit_devices
import app.larmu.ui.resources.edit_dialA11y
import app.larmu.ui.resources.edit_groupHint
import app.larmu.ui.resources.edit_groupNeedLogin
import app.larmu.ui.resources.edit_groupNoAdmin
import app.larmu.ui.resources.edit_how
import app.larmu.ui.resources.edit_kind
import app.larmu.ui.resources.edit_locked
import app.larmu.ui.resources.edit_lockedB
import app.larmu.ui.resources.edit_mine
import app.larmu.ui.resources.edit_name
import app.larmu.ui.resources.edit_namePh
import app.larmu.ui.resources.edit_next
import app.larmu.ui.resources.edit_personalScope
import app.larmu.ui.resources.edit_personalScopeB
import app.larmu.ui.resources.edit_pickGroup
import app.larmu.ui.resources.edit_repeat
import app.larmu.ui.resources.edit_repeatDays
import app.larmu.ui.resources.edit_ringAt
import app.larmu.ui.resources.edit_snoozeGap
import app.larmu.ui.resources.edit_snoozeRule
import app.larmu.ui.resources.edit_sound
import app.larmu.ui.resources.edit_soundOnlyMuted
import app.larmu.ui.resources.edit_soundOnlyMutedB
import app.larmu.ui.resources.edit_title
import app.larmu.ui.resources.edit_titleNew
import app.larmu.ui.resources.edit_toDial
import app.larmu.ui.resources.edit_toKeyboard
import app.larmu.ui.resources.edit_tz
import app.larmu.ui.resources.edit_who
import app.larmu.ui.resources.filter_group
import app.larmu.ui.resources.filter_personal
import app.larmu.ui.resources.phase_desc_dawn
import app.larmu.ui.resources.phase_desc_day
import app.larmu.ui.resources.phase_desc_dusk
import app.larmu.ui.resources.phase_desc_night
import app.larmu.ui.resources.sound_both
import app.larmu.ui.resources.sound_sound
import app.larmu.ui.resources.sound_vibrate
import app.larmu.ui.resources.st_applied
import app.larmu.ui.resources.st_d_off
import app.larmu.ui.resources.st_failedWhy
import app.larmu.ui.resources.st_notRing
import app.larmu.ui.resources.st_off
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.Numeral
import app.larmu.ui.theme.SkyStage
import app.larmu.ui.today.dstChange
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource

/**
 * 알람 편집 (design/final `edit`, `edit-new`, `edit-kb`; A3) for a personal alarm on this device: the time on the 24-hour
 * dial or typed, repeat days, name, time zone, the next rings (DST and zone conversion shown), how this device rings it,
 * and where. ✕ and back ask before an edit is thrown away; 저장 hands the outcome to the shell (result screen or
 * snackbar with undo). The sky follows the edited hour while the editor is open. A new alarm may be a group's instead (A6:
 * signed in, an Owner or Admin there): the group is picked, nobody — its maker neither — joins it yet (`edit.groupHint`),
 * so how it rings here and on which devices are left to joining it.
 */
@Composable
fun EditorScreen(
    alarmId: String?,
    item: AlarmItem?,
    signedIn: Boolean,
    onClose: () -> Unit,
    onOutcome: (EditorViewModel.Outcome) -> Unit,
    onStartAccount: () -> Unit,
    reedit: Boolean = false,
) {
    val ports = LocalPlatformPorts.current
    val clock = LocalAppClock.current
    val wall = LocalWallClock.current.value
    // A new alarm starts in 계정·설정's default zone (A8), else this device's.
    val zone = ports.settings.prefs.collectAsStateWithLifecycle().value.defaultZone ?: wall.zone.id
    val model = viewModel { EditorViewModel(ports.alarms, clock, alarmId, zone, createSavedStateHandle(), ports.schedules, ports.conflicts.takeIf { reedit }) }
    LaunchedEffect(model) { model.events.collect(onOutcome) }
    val draft = model.draft.collectAsStateWithLifecycle().value
    val original = model.original.collectAsStateWithLifecycle().value
    val group = model.group.collectAsStateWithLifecycle().value
    val adminGroups = ports.groups.groups.collectAsStateWithLifecycle().value.orEmpty().filter { it.canEditSchedule && !it.archived }
    var discard by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var zones by rememberSaveable { mutableStateOf(false) }
    val dirty = draft != null && model.dirty
    val close = { if (dirty) discard = true else onClose() }
    ports.back.Handler(enabled = dirty && !discard && !deleting && !zones) { discard = true }
    val defaultTitle = stringResource(Res.string.alarm_default)
    Column(Modifier.fillMaxSize()) {
        SubBar(
            stringResource(if (model.isNew) Res.string.edit_titleNew else Res.string.edit_title),
            onBack = close,
            navIcon = LarmuIcons.close,
            navLabel = stringResource(Res.string.a11y_close),
        ) {
            LarmuButton(stringResource(Res.string.common_save), { model.save(defaultTitle) }, size = ButtonSize.SMALL, enabled = draft != null)
        }
        // Until the draft is read: the alarm as its card has it (a new one: the defaults), in the same sections — so the card's
        // time, or the FAB, has the editor's to become from the first frame and goes on becoming it when the draft comes: one
        // node, only its content changes (design `data-vt-time` · `data-vt-dial`; review round 2). Edits wait for the draft.
        val listed = remember(item, zone) { item?.asListed() ?: if (alarmId == null) Draft.new(zone) else null }
        val shown = draft ?: listed
        if (shown != null) {
            SkyFollows(shown.minuteOfDay)
            val rule = remember(shown, original, wall.now) { shown.rule(wall.now, original) }
            val bottom = WindowInsets.ime.union(WindowInsets.navigationBars).asPaddingValues(LocalDensity.current).calculateBottomPadding()
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = Dimens.gutter, end = Dimens.gutter, bottom = bottom + 32.dp)) {
                TimeSection(shown, rule, model::update) // a no-op until the draft is there
                if (draft != null) {
                    DaysSection(draft, model::update)
                    NameAndZone(draft, model::update) { zones = true }
                    KindSection(signedIn, model.isNew, group, adminGroups, model::setGroup, onStartAccount)
                    NextSection(draft, rule)
                    if (group == null) {
                        SoundSection(draft, model::update)
                        Note(LarmuIcons.phone, stringResource(Res.string.edit_personalScopeB), stringResource(Res.string.edit_personalScope), Modifier.padding(top = Dimens.section))
                        DevicesSection(model.isNew, item)
                    }
                    if (!model.isNew) {
                        LarmuButton(stringResource(Res.string.edit_delete), { deleting = true }, Modifier.padding(top = Dimens.section).align(Alignment.CenterHorizontally),
                            kind = ButtonKind.DANGER, icon = LarmuIcons.trash)
                    }
                }
            }
            if (draft != null) TimeZoneSheet(zones, draft.zoneId, wall.zone.id, wall.now, { id -> model.update { it.copy(zoneId = id) }; zones = false }, { zones = false })
        }
    }
    LarmuDialog(
        visible = discard,
        onDismissRequest = { discard = false },
        title = stringResource(Res.string.dc_title),
        text = { DialogText(stringResource(Res.string.dc_body)) },
        confirm = DialogAction(stringResource(Res.string.dc_discard), { discard = false; onClose() }, destructive = true),
        dismiss = DialogAction(stringResource(Res.string.dc_keep), { discard = false }),
    )
    LarmuDialog(
        visible = deleting,
        onDismissRequest = { deleting = false },
        title = LarmuText.da_title(name = draft?.title?.trim()?.ifEmpty { null } ?: defaultTitle).resolve(),
        icon = { Icon(LarmuIcons.trash, contentDescription = null) },
        text = { DialogText(stringResource(Res.string.da_body)) },
        confirm = DialogAction(stringResource(Res.string.da_confirm), { deleting = false; model.delete() }, destructive = true),
        dismiss = DialogAction(stringResource(Res.string.common_cancel), { deleting = false }),
    )
}

/** An alarm as the list has it, for the editors to draw until theirs is read (only the schedule fields: they show nothing else). */
internal fun AlarmItem.asListed(): Draft = Draft(id, title, time.hour, time.minute, weekdays, zoneId, enabled)

/**
 * The sky takes the phase of the edited hour, moving the way the dial turned (design `setSky(phase, {dir})`) — while this screen
 * is the stack's top: saved, closed or backed out of, the sky turns back with that change, not once the editor has gone
 * (redroid 2026-11-30: 결과·기록 came up under the edited hour's sky). It gives back only what it took.
 */
@Composable
internal fun SkyFollows(minute: Int) {
    val preview = LocalSkyPreview.current
    val onTop = LocalNavEntryOnTop.current
    val last = remember { intArrayOf(-1) } // the minute it set; -1: it holds no sky
    SideEffect {
        if (!onTop) {
            if (last[0] >= 0) { preview.stage = null; preview.direction = 0 }
            last[0] = -1
            return@SideEffect
        }
        val delta = if (last[0] < 0) 0 else ((minute - last[0]) % 1440 + 1440 + 720) % 1440 - 720
        last[0] = minute
        if (delta != 0) preview.direction = if (delta > 0) 1 else -1
        preview.stage = SkyStage.ofMinute(minute)
    }
    DisposableEffect(preview) { onDispose { if (last[0] >= 0) { preview.stage = null; preview.direction = 0 } } }
}

/**
 * css `.edit-time`: the dial (or the big fields), the sky phase of that hour, the mode switch and the number fields. [locked]
 * (a group alarm I cannot reschedule, A4): the dial only shows the time and a note says who may change it (design `edit.locked`).
 */
@Composable
internal fun TimeSection(draft: Draft, rule: ScheduleRule, update: ((Draft) -> Draft) -> Unit, locked: Boolean = false) {
    val wall = LocalWallClock.current.value
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    val format = rememberTimeFormat()
    val big = LocalDensity.current.fontScale >= 1.5f
    var keyboard by rememberSaveable { mutableStateOf(false) }
    val next = remember(rule, wall.now) { previewRings(rule, wall.now, 1).firstOrNull() }
    val ringsIn = next?.let { LarmuText.edit_ringsIn(`when` = remainText(it.at, wall.now)).resolve() }
    // The card's time becomes this time; a new alarm's dial grows out of 오늘's FAB (design `shareOf`: time / dial).
    val sharedTime = draft.alarmId?.let { Modifier.sharedNavMorph(SharedKeys.time(it)) } ?: Modifier
    val sharedDial = if (draft.alarmId == null) Modifier.sharedNavBounds(SharedKeys.NEW_DIAL, way = ShareWay.IN, zIndex = 1f) else Modifier // over the FAB's surface, which it grows out of
    Column(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (locked) {
            Dial24(wall.minuteOfDay, draft.minuteOfDay, showArc = true, h24 = format.h24, size = if (big) 236.dp else 280.dp, modifier = Modifier.semantics(mergeDescendants = true) {}) {
                if (!big) Caption(stringResource(Res.string.edit_ringAt))
                BigTime(draft.time, Numeral.DIAL, sharedTime.padding(top = 2.dp, bottom = 4.dp), format)
                if (!big && ringsIn != null) AppText(ringsIn, style = type.bodyS, color = live.ink2, textAlign = TextAlign.Center)
            }
            if (big && ringsIn != null) AppText(ringsIn, Modifier.padding(top = 8.dp), style = type.bodyS, color = live.ink2, textAlign = TextAlign.Center)
            AppText(stringResource(phaseDescription(SkyStage.ofMinute(draft.minuteOfDay))), Modifier.padding(top = 6.dp), style = type.label.copy(fontWeight = FontWeight(400)), color = live.ink2, textAlign = TextAlign.Center)
            Note(LarmuIcons.lock, stringResource(Res.string.edit_lockedB), stringResource(Res.string.edit_locked), Modifier.padding(top = 16.dp))
            return@Column
        }
        if (!keyboard) {
            EditDial(
                minute = draft.minuteOfDay,
                onMinute = { m -> update { it.withMinuteOfDay(m) } },
                nowMinute = wall.minuteOfDay,
                h24 = format.h24,
                size = if (big) 236.dp else 280.dp,
                label = stringResource(Res.string.edit_dialA11y),
                valueText = spokenTime(draft.time),
                modifier = sharedDial,
            ) {
                if (!big) Caption(stringResource(Res.string.edit_ringAt))
                BigTime(draft.time, Numeral.DIAL, sharedTime.padding(top = 2.dp, bottom = 4.dp), format)
                if (!big && ringsIn != null) AppText(ringsIn, style = type.bodyS, color = live.ink2, textAlign = TextAlign.Center)
            }
            if (big && ringsIn != null) AppText(ringsIn, Modifier.padding(top = 8.dp), style = type.bodyS, color = live.ink2, textAlign = TextAlign.Center)
        }
        AppText(stringResource(phaseDescription(SkyStage.ofMinute(draft.minuteOfDay))), Modifier.padding(top = 6.dp), style = type.label.copy(fontWeight = FontWeight(400)), color = live.ink2, textAlign = TextAlign.Center)
        val toggle: @Composable () -> Unit = {
            GlassIconButton(if (keyboard) LarmuIcons.dialMode else LarmuIcons.keyboard, stringResource(if (keyboard) Res.string.edit_toDial else Res.string.edit_toKeyboard), { keyboard = !keyboard })
        }
        if (keyboard) {
            Column(Modifier.padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                TimeEntry(draft, format, keyboard = true) { d -> update { d } }
                toggle()
            }
        } else {
            // css `.time-entry`: the mode switch on its own line (order -1), the steppers under it.
            Column(Modifier.padding(top = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                toggle()
                TimeEntry(draft, format, keyboard = false) { d -> update { d } }
            }
        }
    }
}

/** css `.section-h`: a heading and a muted note at the end. */
@Composable
internal fun SectionHeader(title: String, note: String? = null) {
    FlowRow(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AppText(title, Modifier.semantics { heading() }, style = LocalAppTypography.current.body.copy(fontWeight = FontWeight(650), fontSize = LocalAppTypography.current.body.fontSize * 1.0625f))
        if (note != null) AppText(note, style = LocalAppTypography.current.caption.copy(fontWeight = FontWeight(400)), color = LocalLiveColors.current.ink2)
    }
}

/** Repeat days in the region's week order, and the four presets (design: 매일 · 평일 · 주말 · 한 번); [locked]: the days only. */
@Composable
internal fun DaysSection(draft: Draft, update: ((Draft) -> Draft) -> Unit, locked: Boolean = false) {
    val format = LocalPlatformPorts.current.localeFormat
    Column(Modifier.padding(top = Dimens.section)) {
        SectionHeader(stringResource(Res.string.edit_repeat), daysText(draft.days))
        val first = format.firstDayOfWeek()
        val order = (0 until 7).map { DayOfWeek.entries[(first.ordinal + it) % 7] }
        val groupLabel = stringResource(Res.string.edit_repeatDays)
        FlowRow(Modifier.fillMaxWidth().semantics { contentDescription = groupLabel }, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            order.forEach { day ->
                val on = day in draft.days
                Pill(format.weekdayShort(day), on, format.weekdayLong(day), Modifier.weight(1f), enabled = !locked) {
                    update { d -> d.copy(days = d.days.toggle(day)) }
                }
            }
        }
        if (!locked) FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Res.string.days_every to WeekdaySet.EVERY_DAY, Res.string.days_weekdays to WEEKDAYS, Res.string.days_weekend to WEEKEND, Res.string.days_once to WeekdaySet.NONE)
                .forEach { (label, set) -> Pill(stringResource(label), draft.days == set, null) { update { it.copy(days = set) } } }
        }
    }
}

private fun WeekdaySet.toggle(day: DayOfWeek): WeekdaySet = WeekdaySet(bits xor (1 shl (day.ordinal)))

/** css `.day` / `.chip[aria-pressed]`: a pill that toggles, accent when on. */
@Composable
private fun Pill(text: String, on: Boolean, label: String?, modifier: Modifier = Modifier, enabled: Boolean = true, onToggle: () -> Unit) {
    val c = LocalAppColors.current
    val type = LocalAppTypography.current
    val bg = if (on) Modifier.background(c.accent, PillShape) else Modifier.glass(Dimens.backdrop.button, PillShape)
    Row(
        modifier.heightIn(min = Dimens.touch).widthIn(min = Dimens.touch).then(bg).border(1.dp, if (on) c.accent else c.line, PillShape).clip(PillShape)
            .toggleable(on, enabled = enabled, role = Role.Checkbox) { onToggle() }
            .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier)
            .padding(horizontal = 14.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppText(text, if (label != null) Modifier.clearAndSetSemantics { } else Modifier,
            style = type.bodyS.copy(fontWeight = FontWeight(if (on) 650 else 500)), color = if (on) rememberColor(c.onAccent) else LocalLiveColors.current.ink)
    }
}

/** Name (40 characters) and the time zone row (css `.tz-row`); [locked]: shown, not changed. */
@Composable
internal fun NameAndZone(draft: Draft, update: ((Draft) -> Draft) -> Unit, locked: Boolean = false, onZone: () -> Unit) {
    val now = LocalWallClock.current.value.now
    val type = LocalAppTypography.current
    Column(Modifier.padding(top = Dimens.section)) {
        LarmuTextField(draft.title, { t -> update { it.copy(title = t) } }, stringResource(Res.string.edit_name), placeholder = stringResource(Res.string.edit_namePh), enabled = !locked, maxLength = 40)
        val shape = RoundedCornerShape(22.dp)
        Row(
            Modifier.padding(top = 12.dp).fillMaxWidth().heightIn(min = 64.dp).glass(Dimens.backdrop.glass, shape).clip(shape)
                .clickable(enabled = !locked, role = Role.Button, onClick = onZone).padding(start = 18.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(LarmuIcons.tz, contentDescription = null, size = 22.dp)
            Column(Modifier.weight(1f)) {
                AppText(stringResource(Res.string.edit_tz), style = type.body.copy(fontWeight = FontWeight(550)))
                AppText(zoneText(draft.zoneId) + " (" + draft.zoneId + ") · " + utcOffsetText(draft.zoneId, now), style = type.caption.copy(fontWeight = FontWeight(400)), color = LocalLiveColors.current.ink2)
            }
            if (!locked) Icon(LarmuIcons.chev, contentDescription = null, size = 20.dp)
        }
    }
}

/**
 * 누구와 울릴까요 (design `kindSec`): personal, or — for a new alarm, signed in (16+), in a group where I am Owner or Admin —
 * a group's, picked from those groups. A saved alarm keeps its kind; why a group cannot be picked is said under it.
 */
@Composable
private fun KindSection(signedIn: Boolean, isNew: Boolean, group: String?, adminGroups: List<GroupSummary>, onGroup: (String?) -> Unit, onStartAccount: () -> Unit) {
    val hint = LocalAppTypography.current.label.copy(fontWeight = FontWeight(400))
    Column(Modifier.padding(top = Dimens.section)) {
        SectionHeader(stringResource(Res.string.edit_who))
        val kind = stringResource(Res.string.edit_kind)
        val canGroup = isNew && signedIn && adminGroups.isNotEmpty()
        LarmuSegmented(listOf(stringResource(Res.string.filter_personal), stringResource(Res.string.filter_group)), if (group != null) 1 else 0,
            { i -> onGroup(if (i == 1) adminGroups.firstOrNull()?.id else null) }, Modifier.fillMaxWidth().semantics { contentDescription = kind },
            enabled = { it == 0 || canGroup })
        val why = when {
            !isNew -> null
            !signedIn -> Res.string.edit_groupNeedLogin
            adminGroups.isEmpty() -> Res.string.edit_groupNoAdmin
            else -> null
        }
        if (why != null) AppText(stringResource(why), Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp), style = hint, color = LocalLiveColors.current.ink2)
        if (isNew && !signedIn) LarmuButton(stringResource(Res.string.common_startAccount), onStartAccount, kind = ButtonKind.TEXT)
        if (group != null) {
            val pick = stringResource(Res.string.edit_pickGroup)
            FlowRow(Modifier.padding(top = 10.dp).semantics { contentDescription = pick }.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                adminGroups.forEach { g -> GroupChip(g, g.id == group) { onGroup(g.id) } }
            }
            AppText(stringResource(Res.string.edit_groupHint), Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp), style = hint, color = LocalLiveColors.current.ink2)
        }
    }
}

/** css `.chip[role=radio]`: the group's orb and name, accent when picked. */
@Composable
private fun GroupChip(g: GroupSummary, on: Boolean, onPick: () -> Unit) {
    val c = LocalAppColors.current
    val bg = if (on) Modifier.background(c.accent, PillShape) else Modifier.glass(Dimens.backdrop.button, PillShape)
    Row(
        Modifier.heightIn(min = Dimens.touch).then(bg).border(1.dp, if (on) c.accent else c.line, PillShape).clip(PillShape)
            .selectable(on, role = Role.RadioButton, onClick = onPick).padding(start = 6.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GroupOrb(g.color, g.id, 28.dp)
        AppText(g.name, style = LocalAppTypography.current.bodyS.copy(fontWeight = FontWeight(if (on) 650 else 500)),
            color = if (on) rememberColor(c.onAccent) else LocalLiveColors.current.ink)
    }
}

/** 다음 울림 (design: the next three in this device's time, DST rows and notes, the zone conversion). */
@Composable
internal fun NextSection(draft: Draft, rule: ScheduleRule) {
    val wall = LocalWallClock.current.value
    val format = rememberTimeFormat()
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    val rings = remember(rule, wall.now) { previewRings(rule, wall.now, 3) }
    Column(Modifier.padding(top = Dimens.section)) {
        SectionHeader(stringResource(Res.string.edit_next), zoneText(draft.zoneId))
        val shape = RoundedCornerShape(Dimens.radiusCard)
        Column(Modifier.fillMaxWidth().glass(Dimens.backdrop.glass, shape).padding(18.dp)) {
            rings.forEachIndexed { i, ring ->
                val local = ring.at.toLocalDateTime(wall.zone)
                val right = when (ring.kind) {
                    PreviewRing.Kind.GAP -> stringResource(Res.string.dst_gapRow)
                    PreviewRing.Kind.OVERLAP -> stringResource(Res.string.dst_overlapRow)
                    PreviewRing.Kind.NORMAL -> remainText(ring.at, wall.now).resolve()
                }
                if (i > 0) Spacer(Modifier.fillMaxWidth().height(1.dp).background(LocalAppColors.current.line))
                FlowRow(Modifier.fillMaxWidth().padding(vertical = 10.dp, horizontal = 2.dp).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.SpaceBetween) {
                    AppText(dayText(local.date, wall.date) + " " + format.text(local.time), style = type.bodyS)
                    AppText(right, style = type.label.copy(fontWeight = FontWeight(400)), color = live.ink2)
                }
            }
            val change = remember(draft.zoneId, wall.now) { dstChange(draft.zoneId, wall.now) }
            if (change != null) {
                val date = dayText(change.at.toLocalDateTime(wall.zone).date, wall.date)
                val zone = zoneText(draft.zoneId)
                var text = (if (change.deltaMinutes < 0) LarmuText.dst_endNote(zone = zone, date = date) else LarmuText.dst_startNote(zone = zone, date = date)).resolve()
                val after = remember(rule, change) { previewRings(rule, wall.now, 12).firstOrNull { it.at > change.at } }
                if (after != null && draft.zoneId != wall.zone.id) {
                    val at = after.at.toLocalDateTime(wall.zone)
                    text += " " + LarmuText.dst_after(date = dayText(at.date, wall.date), time = format.text(at.time), here = zoneText(wall.zone.id)).resolve()
                }
                Row(Modifier.padding(top = 10.dp).fillMaxWidth().background(LocalAppColors.current.chip, RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(LarmuIcons.clock, contentDescription = null, size = 18.dp, tint = rememberColor(LocalAppColors.current.warn))
                    AppText(text, style = type.caption.copy(fontWeight = FontWeight(400), lineHeight = 1.5.em))
                }
            }
            if (draft.zoneId != wall.zone.id) {
                AppText(LarmuText.edit_tzConv(zone = zoneText(draft.zoneId), time = format.text(draft.time), here = zoneText(wall.zone.id)).resolve(),
                    Modifier.padding(top = 8.dp), style = type.label.copy(fontWeight = FontWeight(400)), color = live.ink2)
            }
        }
    }
}

/**
 * 이 기기에서 울리는 방식: sound with vibration, sound only or vibration only, and the snooze length (5 · 10 · 15 min). Sound only
 * at alarm volume 0 says it vibrates instead (ringmode review M1: the engine stands in with vibration while it is not heard).
 */
@Composable
internal fun SoundSection(draft: Draft, update: ((Draft) -> Draft) -> Unit) {
    Column(Modifier.padding(top = Dimens.section)) {
        SectionHeader(stringResource(Res.string.edit_how), stringResource(Res.string.edit_mine))
        val sound = stringResource(Res.string.edit_sound)
        LarmuSegmented(listOf(stringResource(Res.string.sound_both), stringResource(Res.string.sound_sound), stringResource(Res.string.sound_vibrate)), draft.style.ordinal,
            { i -> update { it.copy(style = RingStyle.entries[i]) } }, Modifier.fillMaxWidth().semantics { contentDescription = sound })
        if (draft.style == RingStyle.SOUND_ONLY && alarmVolumeOff()) {
            Note(LarmuIcons.volume, stringResource(Res.string.edit_soundOnlyMutedB), stringResource(Res.string.edit_soundOnlyMuted), Modifier.padding(top = 10.dp))
        }
        Spacer(Modifier.height(10.dp))
        val gap = stringResource(Res.string.edit_snoozeGap)
        val minutes = listOf(5, 10, 15)
        LarmuSegmented(minutes.map { LarmuText.common_min(n = it).resolve() }, minutes.indexOf(draft.snoozeMinutes).coerceAtLeast(0),
            { i -> update { it.copy(snoozeMinutes = minutes[i]) } }, Modifier.fillMaxWidth().semantics { contentDescription = gap })
        AppText(stringResource(Res.string.edit_snoozeRule), Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp), style = LocalAppTypography.current.label.copy(fontWeight = FontWeight(400)), color = LocalLiveColors.current.ink2)
    }
}

/** Whether this device's alarm volume is 0 (readiness ALARM_VOLUME), read again whenever the editor comes back to the front. */
@Composable
private fun alarmVolumeOff(): Boolean {
    val engine = LocalPlatformPorts.current.engine
    var off by remember(engine) { mutableStateOf(false) }
    LifecycleResumeEffect(engine) {
        off = engine.readiness()[ReadinessIssue.ALARM_VOLUME] == ReadinessState.OFF
        onPauseOrDispose { }
    }
    return off
}

/** 울릴 기기: this device before sign-in, scheduled on save; a saved alarm shows how it stands here (적용됨 ≠ 울림). */
@Composable
internal fun DevicesSection(isNew: Boolean, item: AlarmItem?) {
    Column(Modifier.padding(top = Dimens.section)) {
        SectionHeader(stringResource(Res.string.edit_devices), stringResource(Res.string.st_notRing))
        val shape = RoundedCornerShape(Dimens.radiusCard)
        val status = when {
            isNew -> ApplyStatus.APPLIED
            item?.receiving == false -> ApplyStatus.OFF
            item?.sync == AlarmSync.FAILED || item?.next?.failed == true -> ApplyStatus.FAILED
            item?.next != null -> ApplyStatus.APPLIED
            else -> ApplyStatus.OFF
        }
        val detail = when {
            isNew -> stringResource(Res.string.edit_devOnSave)
            item?.receiving == false -> stringResource(Res.string.st_d_off) // A2 review L4: this device does not receive it
            status == ApplyStatus.FAILED -> stringResource(Res.string.st_failedWhy)
            status == ApplyStatus.APPLIED -> stringResource(Res.string.st_applied)
            else -> stringResource(Res.string.st_off)
        }
        Row(
            Modifier.fillMaxWidth().glass(Dimens.backdrop.glass, shape).heightIn(min = 64.dp).padding(start = 18.dp, end = 16.dp, top = 10.dp, bottom = 10.dp)
                .semantics(mergeDescendants = true) {},
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(LarmuIcons.phone, contentDescription = null, size = 22.dp)
            Column(Modifier.weight(1f)) {
                AppText(stringResource(Res.string.badge_thisDevice), style = LocalAppTypography.current.body.copy(fontWeight = FontWeight(550)))
                AppText(detail, style = LocalAppTypography.current.caption.copy(fontWeight = FontWeight(400)), color = LocalLiveColors.current.ink2)
            }
            ApplyStatusIcon(status, label = null)
        }
    }
}

/** css `.note.glass`: an icon, a bold lead and the explanation. */
@Composable
internal fun Note(icon: app.larmu.ui.icons.LarmuIcon, bold: String, text: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(20.dp)
    val type = LocalAppTypography.current
    Row(modifier.fillMaxWidth().glass(Dimens.backdrop.glass, shape).padding(horizontal = 16.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, contentDescription = null, size = 20.dp)
        BasicText(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight(650), color = LocalAppColors.current.ink)) { append(bold) }
                append(text)
            },
            Modifier.weight(1f),
            style = type.label.copy(fontWeight = FontWeight(400), lineHeight = 1.5.em),
            color = LocalLiveColors.current.ink2,
        )
    }
}

@Composable
private fun Caption(text: String) {
    AppText(text, style = LocalAppTypography.current.caption.copy(letterSpacing = 0.04.em), color = LocalLiveColors.current.ink2, textAlign = TextAlign.Center)
}

private fun phaseDescription(stage: SkyStage) = when (stage) {
    SkyStage.NIGHT -> Res.string.phase_desc_night
    SkyStage.DAWN -> Res.string.phase_desc_dawn
    SkyStage.DAY -> Res.string.phase_desc_day
    SkyStage.DUSK -> Res.string.phase_desc_dusk
}
