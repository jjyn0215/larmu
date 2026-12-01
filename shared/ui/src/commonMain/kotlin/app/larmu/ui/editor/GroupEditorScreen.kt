package app.larmu.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.ui.app.LocalAppClock
import app.larmu.ui.app.LocalSnackbar
import app.larmu.ui.app.LocalWallClock
import app.larmu.ui.components.ApplyStatus
import app.larmu.ui.components.ApplyStatusIcon
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.ButtonSize
import app.larmu.ui.components.DialogAction
import app.larmu.ui.components.DialogText
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.LarmuDialog
import app.larmu.ui.components.LarmuSegmented
import app.larmu.ui.components.MetaText
import app.larmu.ui.components.HelpButton
import app.larmu.ui.components.LarmuSwitch
import app.larmu.ui.components.SubBar
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.format.daysText
import app.larmu.ui.format.rememberTimeFormat
import app.larmu.ui.glass.glass
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.ConsentState
import app.larmu.ui.platform.GroupAlarmEdit
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.platform.MySettings
import app.larmu.ui.platform.ScheduleDraft
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.cs_finalNote
import app.larmu.ui.resources.a11y_close
import app.larmu.ui.resources.alarm_default
import app.larmu.ui.resources.common_save
import app.larmu.ui.resources.consent_casRejected
import app.larmu.ui.resources.consent_desc
import app.larmu.ui.resources.consent_dismiss
import app.larmu.ui.resources.consent_dismissA11y
import app.larmu.ui.resources.consent_dismissSub
import app.larmu.ui.resources.consent_provisional
import app.larmu.ui.resources.consent_retry
import app.larmu.ui.resources.consent_revokeRule
import app.larmu.ui.resources.consent_revokeSync_queued
import app.larmu.ui.resources.consent_snooze
import app.larmu.ui.resources.consent_snoozeA11y
import app.larmu.ui.resources.consent_snoozeSub
import app.larmu.ui.resources.consent_title
import app.larmu.ui.resources.dc_body
import app.larmu.ui.resources.dc_discard
import app.larmu.ui.resources.dc_keep
import app.larmu.ui.resources.dc_title
import app.larmu.ui.resources.draft_drop
import app.larmu.ui.resources.draft_offline
import app.larmu.ui.resources.draft_rejected
import app.larmu.ui.resources.edit_groupMine
import app.larmu.ui.resources.edit_join
import app.larmu.ui.resources.edit_joinSub
import app.larmu.ui.resources.edit_kind
import app.larmu.ui.resources.edit_optOutRevokes
import app.larmu.ui.resources.edit_title
import app.larmu.ui.resources.edit_who
import app.larmu.ui.resources.filter_group
import app.larmu.ui.resources.filter_personal
import app.larmu.ui.resources.scope_desc
import app.larmu.ui.resources.scope_dismiss
import app.larmu.ui.resources.scope_groupMeans
import app.larmu.ui.resources.scope_groupShort
import app.larmu.ui.resources.scope_selfMeans
import app.larmu.ui.resources.scope_selfShort
import app.larmu.ui.resources.scope_snooze
import app.larmu.ui.resources.scope_title
import app.larmu.ui.text.load
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.rememberResourceEnvironment
import org.jetbrains.compose.resources.stringResource

/**
 * A group alarm's editor (design/final `edit`; A4 for a member, A6 for its Owners and Admins): the schedule — shown with who
 * may change it, or changed here by them (offline the change is kept as a draft, design `draft.offline`) — how it rings
 * here and the snooze, then 그룹에서 나의 설정 — joining, how far my own presses reach, and whether others may stop mine. A
 * kept draft is said at the top (편집 중 / 거절됨) with 초안 버리기. A consent is turned on through the two-step sheet and
 * applied by 저장; turning it off revokes it at once. ✕ and back ask before an edit is thrown away (a revoke already done
 * stays). The outcome goes to the shell.
 */
@Composable
fun GroupEditorScreen(alarmId: String, item: AlarmItem?, onClose: () -> Unit, onOutcome: (GroupEditorViewModel.Outcome) -> Unit) {
    val ports = LocalPlatformPorts.current
    val clock = LocalAppClock.current
    val model = viewModel { GroupEditorViewModel(ports.participation, alarmId, createSavedStateHandle(), ports.schedules, clock) }
    LaunchedEffect(model) { model.events.collect(onOutcome) }
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val resources = rememberResourceEnvironment()
    LaunchedEffect(model, resources) {
        model.messages.collect { text -> scope.launch { snackbar.show(text.load(resources)) } }
    }
    val alarm = model.alarm.collectAsStateWithLifecycle().value
    val mine = model.mine.collectAsStateWithLifecycle().value
    val plan = model.schedule.collectAsStateWithLifecycle().value
    val planStart = model.scheduleStart.collectAsStateWithLifecycle().value
    val kept = model.kept.collectAsStateWithLifecycle().value
    val groups = ports.groups.groups.collectAsStateWithLifecycle().value
    val online = ports.connectivity.online.collectAsStateWithLifecycle().value
    // Owners and Admins of a group that is not archived change the schedule (role from the server's group list); known from the
    // list's alarm before this one is read, so the dial is the same kind from the first frame.
    val groupId = alarm?.groupId?.ifEmpty { null } ?: item?.group?.id
    val admin = groupId != null && groups.orEmpty().any { it.id == groupId && it.canEditSchedule && !it.archived }
    var discard by rememberSaveable { mutableStateOf(false) }
    var consentFor by rememberSaveable { mutableStateOf<ActionType?>(null) }
    var zones by rememberSaveable { mutableStateOf(false) }
    val dirty = mine != null && model.dirty
    val close = { if (dirty) discard = true else onClose() }
    ports.back.Handler(enabled = dirty && !discard && consentFor == null && !zones) { discard = true }
    val format = rememberTimeFormat()
    val wall = LocalWallClock.current.value
    val defaultTitle = stringResource(Res.string.alarm_default)
    Column(Modifier.fillMaxSize()) {
        SubBar(stringResource(Res.string.edit_title), onBack = close, navIcon = LarmuIcons.close, navLabel = stringResource(Res.string.a11y_close)) {
            LarmuButton(stringResource(Res.string.common_save), { model.save(defaultTitle) }, size = ButtonSize.SMALL, enabled = mine != null)
        }
        // Until the alarm and my settings are read: the alarm as its card or group row has it, in the same sections, so that time
        // has this one to become from the first frame and goes on becoming it when the alarm comes (see EditorScreen).
        val read = alarm != null && mine != null
        val editing = read && admin && plan != null
        val listed = remember(item) { item?.asListed() }
        val draft = if (alarm != null && mine != null) remember(alarm, mine, plan, editing) { if (editing) plan!!.copy(style = mine.style, snoozeMinutes = mine.snoozeMinutes, sound = mine.sound, deviceSound = mine.deviceSound) else alarm.asDraft(mine) } else listed
        if (draft != null) {
            val rule = remember(draft, planStart, wall.now, editing, alarm) { if (editing) draft.rule(wall.now, planStart) else alarm?.rule ?: draft.rule(wall.now) }
            SkyFollows(draft.minuteOfDay)
            val bottom = WindowInsets.ime.union(WindowInsets.navigationBars).asPaddingValues(LocalDensity.current).calculateBottomPadding()
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = Dimens.gutter, end = Dimens.gutter, bottom = bottom + 32.dp)) {
                if (alarm != null && mine != null) DraftNotes(alarm, kept, offlineAdmin = admin && !online, onDrop = model::dropDraft)
                // The dial's kind by the role alone (an Admin's turns, a member's only shows): it must not change as the alarm comes
                // in, or the time would be swapped for another node mid-change. Changes wait for the schedule (updateSchedule needs it).
                TimeSection(draft, rule, model::updateSchedule, locked = !admin)
                if (alarm != null && mine != null) {
                    DaysSection(draft, model::updateSchedule, locked = !editing)
                    NameAndZone(draft, model::updateSchedule, locked = !editing) { zones = true }
                    GroupKindSection(alarm)
                    NextSection(draft, rule)
                    SoundSection(draft) { change ->
                        val d = change(draft)
                        model.update { it.copy(style = d.style, snoozeMinutes = d.snoozeMinutes, sound = d.sound, deviceSound = d.deviceSound) }
                    }
                    MySettingsSection(alarm, mine, model::update) { type, on -> if (on) consentFor = type else model.turnOff(type) }
                    DevicesSection(isNew = false, item = item)
                }
            }
            if (editing) TimeZoneSheet(zones, draft.zoneId, wall.zone.id, wall.now, { id -> model.updateSchedule { it.copy(zoneId = id) }; zones = false }, { zones = false })
        }
    }
    ConsentSheet(
        type = consentFor,
        alarmName = alarm?.title.orEmpty(),
        alarmWhen = alarm?.let { daysText(it.rule.weekdays) + " " + format.text(it.rule.localTime) }.orEmpty(),
        onAllow = { type -> consentFor = null; model.allow(type) },
        onClose = { consentFor = null },
    )
    LarmuDialog(
        visible = discard,
        onDismissRequest = { discard = false },
        title = stringResource(Res.string.dc_title),
        text = { DialogText(stringResource(Res.string.dc_body)) },
        confirm = DialogAction(stringResource(Res.string.dc_discard), { discard = false; onClose() }, destructive = true),
        dismiss = DialogAction(stringResource(Res.string.dc_keep), { discard = false }),
    )
}

/**
 * design `draft-note`: a kept draft — being edited (the confirmed schedule rings until it is sent) or refused (it is kept, the
 * confirmed one keeps ringing) — with 초안 버리기; else, offline for an Owner or Admin, that a change would only be kept.
 */
@Composable
private fun DraftNotes(alarm: GroupAlarmEdit, kept: ScheduleDraft?, offlineAdmin: Boolean, onDrop: () -> Unit) {
    val format = rememberTimeFormat()
    val time = format.text(alarm.rule.localTime)
    when {
        kept != null -> Column(Modifier.padding(bottom = 12.dp)) {
            if (kept.rejected) {
                Note(LarmuIcons.sync, stringResource(Res.string.draft_rejected), LarmuText.draft_resKeepRejected(time = time).resolve())
            } else {
                Note(LarmuIcons.sync, LarmuText.draft_editing(time = time).resolve(), "")
            }
            LarmuButton(stringResource(Res.string.draft_drop), onDrop, Modifier.align(Alignment.End), kind = ButtonKind.TEXT)
        }
        offlineAdmin -> Note(LarmuIcons.wifiOff, stringResource(Res.string.draft_offline), "", Modifier.padding(bottom = 12.dp))
    }
}

/** The shared sections read a [Draft]: the confirmed schedule with my sound and snooze. */
private fun GroupAlarmEdit.asDraft(mine: MySettings) = Draft(alarmId, title, rule.localTime.hour, rule.localTime.minute, rule.weekdays, rule.zoneId, rule.enabled,
    rule.startDate, mine.style, mine.snoozeMinutes, mine.sound, mine.deviceSound)

/** 알람 범위: a saved alarm's kind does not change; the group by name (its revision is the conflict screen's, copy-diet 2). */
@Composable
private fun GroupKindSection(alarm: GroupAlarmEdit) {
    Column(Modifier.padding(top = Dimens.section)) {
        SectionHeader(stringResource(Res.string.edit_who))
        val kind = stringResource(Res.string.edit_kind)
        LarmuSegmented(listOf(stringResource(Res.string.filter_personal), stringResource(Res.string.filter_group)), 1, {},
            Modifier.fillMaxWidth().semantics { contentDescription = kind }, enabled = { false })
        alarm.groupName.takeIf { it.isNotBlank() }?.let { MetaText(it, Modifier.padding(start = 4.dp, top = 10.dp), icon = LarmuIcons.users) }
    }
}

/** design `groupScopeSection`: joining, the scope of my presses, and the two consents with where each stands. */
@Composable
private fun MySettingsSection(alarm: GroupAlarmEdit, mine: MySettings, update: ((MySettings) -> MySettings) -> Unit, onConsent: (ActionType, Boolean) -> Unit) {
    Column(Modifier.padding(top = Dimens.section)) {
        SectionHeader(stringResource(Res.string.edit_groupMine))
        Card {
            Opt(stringResource(Res.string.edit_join), stringResource(Res.string.edit_joinSub), mine.optedIn, stringResource(Res.string.edit_join)) { on -> update { it.copy(optedIn = on) } }
            if (!mine.optedIn && alarm.mine.optedIn && (alarm.mine.allowDismiss || alarm.mine.allowSnooze)) {
                AppText(stringResource(Res.string.edit_optOutRevokes), Modifier.padding(top = 8.dp), style = LocalAppTypography.current.label.copy(fontWeight = FontWeight(400)),
                    color = LocalLiveColors.current.ink2)
            }
        }
        Card(Modifier.padding(top = 12.dp)) {
            CardTitle(stringResource(Res.string.scope_title), listOf(stringResource(Res.string.scope_desc), stringResource(Res.string.scope_selfMeans),
                stringResource(Res.string.scope_groupMeans), stringResource(Res.string.cs_finalNote)))
            ActionType.entries.forEachIndexed { i, type ->
                if (i > 0) Divider()
                ScopeBlock(type, mine, update)
            }
        }
        Card(Modifier.padding(top = 12.dp)) {
            CardTitle(stringResource(Res.string.consent_title), listOf(stringResource(Res.string.consent_desc), stringResource(Res.string.consent_dismissSub),
                stringResource(Res.string.consent_snoozeSub)))
            Opt(stringResource(Res.string.consent_dismiss), null, mine.allowDismiss, stringResource(Res.string.consent_dismissA11y)) {
                onConsent(ActionType.DISMISS, it)
            }
            StateLine(alarm.consent[ActionType.DISMISS], mine.allowDismiss)
            Divider()
            Opt(stringResource(Res.string.consent_snooze), null, mine.allowSnooze, stringResource(Res.string.consent_snoozeA11y)) {
                onConsent(ActionType.SNOOZE, it)
            }
            StateLine(alarm.consent[ActionType.SNOOZE], mine.allowSnooze)
            Hint(stringResource(Res.string.consent_revokeRule))
        }
    }
}

/** css `.scope-blk`: 내 기기만 / 그룹 전체 (the latter only with that consent on); what each means is in the card's help. */
@Composable
private fun ScopeBlock(type: ActionType, mine: MySettings, update: ((MySettings) -> MySettings) -> Unit) {
    val type2 = LocalAppTypography.current
    val title = stringResource(if (type == ActionType.DISMISS) Res.string.scope_dismiss else Res.string.scope_snooze)
    val can = mine.allows(type)
    val group = mine.scope(type) == ActionScope.CONSENTED_GROUP
    Column(Modifier.padding(vertical = 12.dp)) {
        AppText(title, Modifier.padding(start = 2.dp, end = 2.dp, bottom = 8.dp), style = type2.bodyS.copy(fontWeight = FontWeight(600)))
        LarmuSegmented(listOf(stringResource(Res.string.scope_selfShort), stringResource(Res.string.scope_groupShort)), if (group) 1 else 0,
            { i -> update { it.withScope(type, if (i == 1) ActionScope.CONSENTED_GROUP else ActionScope.SELF_DEVICES) } },
            Modifier.fillMaxWidth().semantics { contentDescription = title }, enabled = { it == 0 || can })
        if (!can) {
            AppText(LarmuText.scope_needConsent(what = actText(type)).resolve(), Modifier.padding(start = 2.dp, end = 2.dp, top = 8.dp),
                style = type2.caption.copy(fontWeight = FontWeight(400), lineHeight = 1.45.em), color = LocalLiveColors.current.ink2)
        }
    }
}

/**
 * css `.consent-state` (design `stateLine`): a refused re-consent (with what 저장 does now), one waiting for the server, a
 * revoke the server has not heard of yet. The voided count of the design's line is the server's to know, so it is not shown.
 */
@Composable
private fun StateLine(state: ConsentState?, allowed: Boolean) {
    val text = when {
        state == ConsentState.NOT_APPLIED -> stringResource(if (allowed) Res.string.consent_retry else Res.string.consent_casRejected)
        state == ConsentState.PROVISIONAL && allowed -> stringResource(Res.string.consent_provisional)
        state == ConsentState.REVOKING && !allowed -> stringResource(Res.string.consent_revokeSync_queued)
        else -> return
    }
    Row(
        Modifier.padding(bottom = 10.dp).fillMaxWidth().background(LocalAppColors.current.chip, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state == ConsentState.REVOKING) ApplyStatusIcon(ApplyStatus.QUEUED, label = null)
        AppText(text, Modifier.weight(1f), style = LocalAppTypography.current.caption.copy(fontWeight = FontWeight(400), lineHeight = 1.5.em), color = LocalLiveColors.current.ink2)
    }
}

/** css `.card.glass`. */
@Composable
private fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(Dimens.radiusCard)
    Column(modifier.fillMaxWidth().glass(Dimens.backdrop.glass, shape).padding(18.dp), content = content)
}

/** css `.card h3`; what the card's settings mean is behind its info button (copy-diet 4). */
@Composable
private fun CardTitle(title: String, help: List<String>) {
    val type = LocalAppTypography.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        AppText(title, Modifier.weight(1f).semantics { heading() }, style = type.body.copy(fontWeight = FontWeight(650)))
        HelpButton(title, help)
    }
}

/** css `.opt`: what it is, what it means when that is not in the card's help, and its switch. */
@Composable
private fun Opt(title: String, sub: String?, checked: Boolean, label: String, onChange: (Boolean) -> Unit) {
    val type = LocalAppTypography.current
    FlowRow(Modifier.fillMaxWidth().heightIn(min = 64.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.Center,
        itemVerticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            AppText(title, style = type.bodyS.copy(fontWeight = FontWeight(600)))
            if (sub != null) AppText(sub, Modifier.padding(top = 2.dp), style = type.caption.copy(fontWeight = FontWeight(400), lineHeight = 1.45.em), color = LocalLiveColors.current.ink2)
        }
        LarmuSwitch(checked, onChange, contentDescription = label)
    }
}

@Composable
private fun Divider() {
    Spacer(Modifier.fillMaxWidth().height(1.dp).background(LocalAppColors.current.line))
}

@Composable
private fun Hint(text: String) {
    AppText(text, Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp), style = LocalAppTypography.current.label.copy(fontWeight = FontWeight(400), lineHeight = 1.5.em),
        color = LocalLiveColors.current.ink2)
}
