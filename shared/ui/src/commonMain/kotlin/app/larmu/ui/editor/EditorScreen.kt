package app.larmu.ui.editor

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.WeekdaySet
import app.larmu.ui.app.LocalAppClock
import app.larmu.ui.app.LocalWallClock
import app.larmu.ui.components.BigTime
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.ButtonSize
import app.larmu.ui.components.ClockDial
import app.larmu.ui.components.ClockFace
import app.larmu.ui.components.SunMarks
import app.larmu.ui.components.DialogAction
import app.larmu.ui.components.DialogText
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.LarmuDialog
import app.larmu.ui.components.LarmuSegmented
import app.larmu.ui.components.MetaText
import app.larmu.ui.components.MetaRow
import app.larmu.ui.components.HelpButton
import app.larmu.ui.components.LarmuTextField
import app.larmu.ui.components.PillShape
import app.larmu.ui.components.SubBar
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.format.dayText
import app.larmu.ui.format.remainText
import app.larmu.ui.format.rememberTimeFormat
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
import app.larmu.ui.resources.app_edit_devFailed
import app.larmu.ui.resources.app_edit_devOff
import app.larmu.ui.resources.app_edit_repeatQuick
import app.larmu.ui.resources.a11y_close
import app.larmu.ui.resources.alarm_default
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
import app.larmu.ui.resources.edit_groupHint
import app.larmu.ui.resources.edit_groupNeedLogin
import app.larmu.ui.resources.edit_groupNoAdmin
import app.larmu.ui.resources.edit_how
import app.larmu.ui.resources.edit_kind
import app.larmu.ui.resources.edit_lockedB
import app.larmu.ui.resources.edit_name
import app.larmu.ui.resources.edit_namePh
import app.larmu.ui.resources.edit_next
import app.larmu.ui.resources.edit_personalScopeB
import app.larmu.ui.resources.edit_pickGroup
import app.larmu.ui.resources.edit_repeat
import app.larmu.ui.resources.edit_repeatDays
import app.larmu.ui.resources.edit_ringAt
import app.larmu.ui.resources.edit_snoozeGap
import app.larmu.ui.resources.edit_snoozeRule
import app.larmu.ui.resources.edit_sound
import app.larmu.ui.resources.edit_soundOnlyMuted
import app.larmu.ui.resources.edit_title
import app.larmu.ui.resources.edit_titleNew
import app.larmu.ui.resources.edit_tz
import app.larmu.ui.resources.edit_who
import app.larmu.ui.resources.filter_group
import app.larmu.ui.resources.filter_personal
import app.larmu.ui.resources.sound_both
import app.larmu.ui.resources.sound_sound
import app.larmu.ui.resources.sound_vibrate
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.LocalReduceMotion
import app.larmu.ui.theme.Motion
import app.larmu.ui.theme.Numeral
import app.larmu.ui.today.dstChange
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.hours
import org.jetbrains.compose.resources.stringResource

/**
 * 알람 편집 (design/final `edit`, `edit-new`; A3, changed by the 2026-12-02 decisions) for a personal alarm on this device:
 * the 12-hour face showing the time and the wheels that pick it, repeat (quick picks, days), name, time zone, the next rings
 * only when DST or a clock change makes them unexpected, how this device rings it, and a line only when something is wrong
 * here. A new alarm starts at now. The screen keeps now's sky. ✕ and back ask before an edit is thrown away; 저장 hands the
 * outcome to the shell (result screen or snackbar with undo). A new alarm may be a group's instead (A6: signed in, an Owner
 * or Admin there): the group is picked, nobody — its maker neither — joins it yet (`edit.groupHint`), so how it rings here
 * and on which devices are left to joining it.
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
        // Until the draft is read: the alarm as its card has it (a new one: the defaults), in the same sections — the screen comes
        // in whole from the first frame and only its content changes when the draft comes (review round 2). Edits wait for it.
        val listed = remember(item, zone) { item?.asListed() ?: if (alarmId == null) Draft.newAt(zone, wall.now) else null }
        val shown = draft ?: listed
        if (shown != null) {
            val rule = remember(shown, original, wall.now) { shown.rule(wall.now, original) }
            val bottom = WindowInsets.ime.union(WindowInsets.navigationBars).asPaddingValues(LocalDensity.current).calculateBottomPadding()
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = Dimens.gutter, end = Dimens.gutter, bottom = bottom + 32.dp)) {
                TimeSection(shown, rule, model::update) // a no-op until the draft is there
                if (draft != null) {
                    DaysSection(draft, model::update)
                    NameAndZone(draft, rule, model::update) { zones = true }
                    // A saved alarm keeps its kind: no disabled switch saying so (2026-12-02, nothing said for its own sake).
                    if (model.isNew) KindSection(signedIn, true, group, adminGroups, model::setGroup, onStartAccount)
                    NextSection(draft, rule)
                    if (group == null) {
                        SoundSection(draft, model::update)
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
 * css `.edit-time` as decided on 2026-12-02: the 12-hour clock face shows the picked time (display only) with the sun at
 * sunrise and the moon at sunset of the next ring's day in the alarm's zone, how long until it rings under it, and the
 * wheels under that pick the time (no typing, no − / +). The screen keeps now's sky. [locked] (a group alarm I cannot reschedule, A4): the face
 * with the time in it, no wheels, and a note says who may change it (design `edit.locked`). The face and now are in the
 * alarm's zone, like the time it rings at.
 */
@Composable
internal fun TimeSection(draft: Draft, rule: ScheduleRule, update: ((Draft) -> Draft) -> Unit, locked: Boolean = false) {
    val wall = LocalWallClock.current.value
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    val format = rememberTimeFormat()
    val big = LocalDensity.current.fontScale >= 1.5f
    val next = remember(rule, wall.now) { previewRings(rule, wall.now, 1).firstOrNull() }
    val ringsIn = next?.let { LarmuText.edit_ringsIn(`when` = remainText(it.at, wall.now)).resolve() }
    val zone = remember(draft.zoneId) { TimeZone.of(draft.zoneId) }
    val now = remember(wall.now, zone) { wall.now.toLocalDateTime(zone) }
    val day = next?.at?.toLocalDateTime(zone)?.date ?: now.date
    val sun = remember(day, draft.zoneId) { SunMarks.of(day, draft.zoneId, zone) }
    val nowMinute = now.hour * 60 + now.minute
    // The arc from now only for a ring that will come within the face's 12 hours (not for one days away or switched off).
    val arc = next != null && rule.enabled && next.at - wall.now < 12.hours
    Column(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (locked) {
            ClockDial(nowMinute, draft.minuteOfDay, h24 = format.h24, size = if (big) 236.dp else 280.dp, showArc = arc, sun = sun, modifier = Modifier.semantics(mergeDescendants = true) {}) {
                if (!big) Caption(stringResource(Res.string.edit_ringAt))
                BigTime(draft.time, Numeral.DIAL, Modifier.padding(top = 2.dp, bottom = 4.dp), format)
                if (!big && ringsIn != null) AppText(ringsIn, style = type.bodyS, color = live.ink2, textAlign = TextAlign.Center)
            }
            if (big && ringsIn != null) AppText(ringsIn, Modifier.padding(top = 8.dp), style = type.bodyS, color = live.ink2, textAlign = TextAlign.Center)
            Note(LarmuIcons.lock, stringResource(Res.string.edit_lockedB), "", Modifier.padding(top = 16.dp))
            return@Column
        }
        // The face moves to a new time the short way in 250 ms (at once with reduced motion) as the wheels turn.
        val reduce = LocalReduceMotion.current
        val shown = remember { Animatable(draft.minuteOfDay.toFloat()) }
        LaunchedEffect(draft.minuteOfDay) {
            val from = shown.value
            val delta = ((draft.minuteOfDay - from) % 1440 + 1440 + 720) % 1440 - 720
            if (reduce) shown.snapTo(draft.minuteOfDay.toFloat()) else shown.animateTo(from + delta, tween(250, easing = Motion.ease))
            shown.snapTo(ClockFace.wrapDay(shown.value))
        }
        // The middle stays empty (a clock face): the time left under it, not between the 9 and the 3.
        ClockDial(nowMinute, { ClockFace.wrapDay(shown.value) }, h24 = format.h24, size = if (big) 200.dp else 224.dp, showArc = arc, sun = sun)
        if (ringsIn != null) AppText(ringsIn, Modifier.padding(top = 6.dp), style = type.bodyS, color = live.ink2, textAlign = TextAlign.Center)
        TimeWheels(draft, format, update, Modifier.padding(top = 18.dp))
    }
}

/** css `.section-h`: a heading, a muted note at the end, and the section's [help] behind an info button (copy-diet 4). */
@Composable
internal fun SectionHeader(title: String, note: String? = null, help: List<String> = emptyList()) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, bottom = if (help.isEmpty()) 12.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
        FlowRow(Modifier.weight(1f).padding(end = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically) {
            AppText(title, Modifier.semantics { heading() }, style = LocalAppTypography.current.body.copy(fontWeight = FontWeight(650), fontSize = LocalAppTypography.current.body.fontSize * 1.0625f))
            if (note != null) AppText(note, style = LocalAppTypography.current.caption.copy(fontWeight = FontWeight(400)), color = LocalLiveColors.current.ink2)
        }
        if (help.isNotEmpty()) HelpButton(title, help)
    }
}

/**
 * 반복, two rows kept apart (2026-12-02 user decision, the same chips for both read as one set): the quick picks 한 번 · 매일 ·
 * 평일 · 주말 as underlined words, then — 20dp below — the seven days as round toggles in the region's week order. A pick
 * sets the days; days that make a pick's set underline it (Monday to Friday is 평일), any other set none. No line repeats
 * the choice in words. TalkBack reads the two rows as two named groups. [locked]: the days only, not changed.
 */
@Composable
internal fun DaysSection(draft: Draft, update: ((Draft) -> Draft) -> Unit, locked: Boolean = false) {
    val format = LocalPlatformPorts.current.localeFormat
    Column(Modifier.padding(top = Dimens.section)) {
        SectionHeader(stringResource(Res.string.edit_repeat))
        if (!locked) {
            QuickRepeat(draft.days) { set -> update { it.copy(days = set) } }
            Spacer(Modifier.height(20.dp))
        }
        val first = format.firstDayOfWeek()
        val order = (0 until 7).map { DayOfWeek.entries[(first.ordinal + it) % 7] }
        val groupLabel = stringResource(Res.string.edit_repeatDays)
        val toggle: @Composable (DayOfWeek, Modifier) -> Unit = { day, m ->
            DayToggle(format.weekdayShort(day).take(1), day in draft.days, format.weekdayLong(day), m, enabled = !locked) {
                update { d -> d.copy(days = d.days.toggle(day)) }
            }
        }
        // Seven 48dp targets need 336dp: the row reaches 8dp into each gutter. Narrower (a 320dp screen), four and three,
        // each still a whole 48dp target — never smaller or overlapping.
        BoxWithConstraints(Modifier.fillMaxWidth().widen(8.dp).semantics { contentDescription = groupLabel; isTraversalGroup = true }) {
            if (maxWidth / 7 >= Dimens.touch) {
                Row(Modifier.fillMaxWidth()) { order.forEach { toggle(it, Modifier.weight(1f)) } }
            } else {
                val cell = maxWidth / 4
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth()) { order.take(4).forEach { toggle(it, Modifier.width(cell)) } }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { order.drop(4).forEach { toggle(it, Modifier.width(cell)) } }
                }
            }
        }
    }
}

private fun WeekdaySet.toggle(day: DayOfWeek): WeekdaySet = WeekdaySet(bits xor (1 shl (day.ordinal)))

/** Lays the content out [by] wider on each side than the space it is given (into the gutters), centred. */
private fun Modifier.widen(by: androidx.compose.ui.unit.Dp) = layout { measurable, constraints ->
    val extra = (by * 2).roundToPx()
    val wide = if (constraints.hasBoundedWidth) constraints.maxWidth + extra else constraints.maxWidth
    val placeable = measurable.measure(constraints.copy(minWidth = wide, maxWidth = wide))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra / 2, 0) }
}

/** The quick picks: words with an accent bar under the one that matches the days (none for another set). */
@Composable
private fun QuickRepeat(days: WeekdaySet, onPick: (WeekdaySet) -> Unit) {
    val c = LocalAppColors.current
    val live = LocalLiveColors.current
    val type = LocalAppTypography.current
    val label = stringResource(Res.string.app_edit_repeatQuick)
    // Spread evenly on one line; at large font the words go onto a second line whole, never broken inside.
    FlowRow(Modifier.fillMaxWidth().selectableGroup().semantics { contentDescription = label; isTraversalGroup = true },
        horizontalArrangement = Arrangement.SpaceEvenly) {
        listOf(Res.string.days_once to WeekdaySet.NONE, Res.string.days_every to WeekdaySet.EVERY_DAY, Res.string.days_weekdays to WEEKDAYS, Res.string.days_weekend to WEEKEND)
            .forEach { (text, set) ->
                val on = days == set
                Column(
                    Modifier.widthIn(min = 64.dp).heightIn(min = Dimens.touch).clip(RoundedCornerShape(12.dp))
                        .selectable(on, role = Role.RadioButton) { onPick(set) }.padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    AppText(stringResource(text), style = type.bodyS.copy(fontWeight = FontWeight(if (on) 650 else 500)), color = if (on) live.ink else live.ink2,
                        textAlign = TextAlign.Center, maxLines = 1)
                    Spacer(Modifier.padding(top = 5.dp).size(width = 22.dp, height = 2.dp).background(if (on) c.accent else Color.Transparent, RoundedCornerShape(1.dp)))
                }
            }
    }
}

/** css `.day`, round: a day's first letter in a 44dp circle (48dp target), filled with the accent when on; TalkBack reads [label]. */
@Composable
private fun DayToggle(text: String, on: Boolean, label: String, modifier: Modifier, enabled: Boolean, onToggle: () -> Unit) {
    val c = LocalAppColors.current
    val type = LocalAppTypography.current
    Box(
        modifier.heightIn(min = Dimens.touch).clip(CircleShape).toggleable(on, enabled = enabled, role = Role.Checkbox) { onToggle() }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        val circle = Modifier.size(44.dp).clip(CircleShape) // inside a cell of at least 48dp (see DaysSection)
        Box(
            if (on) circle.background(c.accent) else circle.glass(Dimens.backdrop.button, CircleShape).border(1.dp, c.line, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            AppText(text, Modifier.clearAndSetSemantics { }, style = type.bodyS.copy(fontWeight = FontWeight(if (on) 650 else 500)),
                color = if (on) rememberColor(c.onAccent) else LocalLiveColors.current.ink, textAlign = TextAlign.Center)
        }
    }
}

/** Name (40 characters) and the time zone row (css `.tz-row`) for [rule], the screen's; [locked]: shown, not changed. */
@Composable
internal fun NameAndZone(draft: Draft, rule: ScheduleRule, update: ((Draft) -> Draft) -> Unit, locked: Boolean = false, onZone: () -> Unit) {
    val wall = LocalWallClock.current.value
    val now = wall.now
    val type = LocalAppTypography.current
    val format = rememberTimeFormat()
    // The screen's own rule (a saved start date, an end date); an alarm that is off still shows where its time falls here.
    val here = if (draft.zoneId == wall.zone.id) null else remember(rule, now) { previewRings(rule.copy(enabled = true), now, 1).firstOrNull() }
        ?.let { LarmuText.app_today_tzHere(here = zoneText(wall.zone.id), time = format.text(it.at.toLocalDateTime(wall.zone).time)).resolve() }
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
                MetaRow {
                    MetaText(zoneText(draft.zoneId)); MetaText(utcOffsetText(draft.zoneId, now)) // city and UTC apart (copy-diet 3 B)
                    // Another zone than this device's: the next ring in this device's time (the 다음 울림 heading no longer says the zone).
                    here?.let { MetaText(it, icon = LarmuIcons.globe) }
                }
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
        SectionHeader(stringResource(Res.string.edit_who), help = listOf(stringResource(Res.string.edit_personalScopeB), stringResource(Res.string.edit_groupHint)))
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

/**
 * 다음 울림 (design: the next three, DST rows and notes) — since 2026-12-02 only when they are not what the picked time and
 * days already say: a ring a DST change moves (a time that does not exist rings later, one that exists twice rings the
 * first time) or a clock change within 14 days. Rows are in the alarm's zone like the picked time; no zone beside the
 * heading (the zone row says it, with the time here when it differs).
 */
@Composable
internal fun NextSection(draft: Draft, rule: ScheduleRule) {
    val wall = LocalWallClock.current.value
    val format = rememberTimeFormat()
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    val rings = remember(rule, wall.now) { previewRings(rule, wall.now, 3) }
    val change = remember(draft.zoneId, wall.now) { dstChange(draft.zoneId, wall.now) }
    if (change == null && rings.all { it.kind == PreviewRing.Kind.NORMAL }) return
    val zone = remember(draft.zoneId) { TimeZone.of(draft.zoneId) }
    val today = remember(wall.now, zone) { wall.now.toLocalDateTime(zone).date }
    Column(Modifier.padding(top = Dimens.section)) {
        SectionHeader(stringResource(Res.string.edit_next))
        val shape = RoundedCornerShape(Dimens.radiusCard)
        Column(Modifier.fillMaxWidth().glass(Dimens.backdrop.glass, shape).padding(18.dp)) {
            rings.forEachIndexed { i, ring ->
                val local = ring.at.toLocalDateTime(zone)
                val right = when (ring.kind) {
                    PreviewRing.Kind.GAP -> stringResource(Res.string.dst_gapRow)
                    PreviewRing.Kind.OVERLAP -> stringResource(Res.string.dst_overlapRow)
                    PreviewRing.Kind.NORMAL -> remainText(ring.at, wall.now).resolve()
                }
                if (i > 0) Spacer(Modifier.fillMaxWidth().height(1.dp).background(LocalAppColors.current.line))
                FlowRow(Modifier.fillMaxWidth().padding(vertical = 10.dp, horizontal = 2.dp).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.SpaceBetween) {
                    AppText(dayText(local.date, today) + " " + format.text(local.time), style = type.bodyS)
                    AppText(right, style = type.label.copy(fontWeight = FontWeight(400)), color = live.ink2)
                }
            }
            if (change != null) {
                val date = dayText(change.at.toLocalDateTime(zone).date, today)
                val zoneName = zoneText(draft.zoneId)
                val text = (if (change.deltaMinutes < 0) LarmuText.dst_endNote(zone = zoneName, date = date) else LarmuText.dst_startNote(zone = zoneName, date = date)).resolve()
                val after = remember(rule, change) { previewRings(rule, wall.now, 12).firstOrNull { it.at > change.at } }
                // The change and, for another zone, the new time here: two lines, not one sentence glued to the other.
                val then = after?.takeIf { draft.zoneId != wall.zone.id }?.at?.toLocalDateTime(wall.zone)
                    ?.let { at -> LarmuText.dst_after(date = dayText(at.date, wall.date), time = format.text(at.time), here = zoneText(wall.zone.id)).resolve() }
                Row(Modifier.padding(top = 10.dp).fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(LarmuIcons.clock, contentDescription = null, size = 18.dp, tint = rememberColor(LocalAppColors.current.warn))
                    Column {
                        AppText(text, style = type.caption.copy(fontWeight = FontWeight(500), lineHeight = 1.5.em))
                        then?.let { AppText(it, style = type.caption.copy(fontWeight = FontWeight(400), lineHeight = 1.5.em), color = live.ink2) }
                    }
                }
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
        SectionHeader(stringResource(Res.string.edit_how), help = listOf(stringResource(Res.string.edit_snoozeRule)))
        val sound = stringResource(Res.string.edit_sound)
        LarmuSegmented(listOf(stringResource(Res.string.sound_both), stringResource(Res.string.sound_sound), stringResource(Res.string.sound_vibrate)), draft.style.ordinal,
            { i -> update { it.copy(style = RingStyle.entries[i]) } }, Modifier.fillMaxWidth().semantics { contentDescription = sound })
        if (draft.style == RingStyle.SOUND_ONLY && alarmVolumeOff()) {
            Note(LarmuIcons.volume, stringResource(Res.string.edit_soundOnlyMuted), "", Modifier.padding(top = 10.dp))
        }
        // 알람음 (docs/sound-plan.md 6): on all my devices; this phone may hold its own for this alarm.
        var picking by rememberSaveable { mutableStateOf(false) }
        Spacer(Modifier.height(10.dp))
        SoundRow(draft) { picking = true }
        SoundSheet(picking, draft.sound, draft.deviceSound, { sound, device -> update { it.copy(sound = sound, deviceSound = device) } }, { picking = false })
        Spacer(Modifier.height(10.dp))
        val gap = stringResource(Res.string.edit_snoozeGap)
        val minutes = listOf(5, 10, 15)
        LarmuSegmented(minutes.map { LarmuText.common_min(n = it).resolve() }, minutes.indexOf(draft.snoozeMinutes).coerceAtLeast(0),
            { i -> update { it.copy(snoozeMinutes = minutes[i]) } }, Modifier.fillMaxWidth().semantics { contentDescription = gap })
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

/**
 * 울릴 기기, only when something is wrong here (2026-12-02 user decision: “이 기기 · 적용됨” with a green check said one thing
 * twice, and a new alarm is scheduled on save anyway): the OS refused the reservation, or this device's receiving is off.
 * Then one warning line — the sign and what happened and what to do, nothing said twice. Otherwise nothing.
 */
@Composable
internal fun DevicesSection(isNew: Boolean, item: AlarmItem?) {
    if (isNew || item == null) return
    val problem = when {
        !item.receiving -> Res.string.app_edit_devOff // A2 review L4: on, but it does not ring here
        item.sync == AlarmSync.FAILED || item.next?.failed == true -> Res.string.app_edit_devFailed
        else -> return
    }
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier.padding(top = Dimens.section).fillMaxWidth().glass(Dimens.backdrop.glass, shape).padding(horizontal = 16.dp, vertical = 14.dp)
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(LarmuIcons.alert, contentDescription = null, size = 20.dp, tint = rememberColor(LocalAppColors.current.warn))
        AppText(stringResource(problem), Modifier.weight(1f), style = LocalAppTypography.current.label.copy(fontWeight = FontWeight(500), lineHeight = 1.5.em))
    }
}

/** css `.note.glass`: an icon, a bold lead and, on its own line, the explanation (either may be empty). */
@Composable
internal fun Note(icon: app.larmu.ui.icons.LarmuIcon, bold: String, text: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(20.dp)
    val type = LocalAppTypography.current
    Row(modifier.fillMaxWidth().glass(Dimens.backdrop.glass, shape).padding(horizontal = 16.dp, vertical = 14.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, contentDescription = null, size = 20.dp)
        Column(Modifier.weight(1f)) {
            if (bold.isNotBlank()) AppText(bold.trim(), style = type.label.copy(fontWeight = FontWeight(650), lineHeight = 1.5.em))
            if (text.isNotBlank()) AppText(text.trim(), style = type.label.copy(fontWeight = FontWeight(400), lineHeight = 1.5.em), color = LocalLiveColors.current.ink2)
        }
    }
}

@Composable
private fun Caption(text: String) {
    AppText(text, style = LocalAppTypography.current.caption.copy(letterSpacing = 0.04.em), color = LocalLiveColors.current.ink2, textAlign = TextAlign.Center)
}
