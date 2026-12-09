package app.larmu.ui.together

import app.larmu.ui.platform.GroupSummary
import app.larmu.shared.domain.ActionScope
import app.larmu.ui.components.BigTime
import app.larmu.ui.theme.Numeral
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.larmu.shared.protocol.GroupRole
import app.larmu.shared.protocol.OwnerChangeReason
import app.larmu.ui.app.LocalOnlineGuard
import app.larmu.ui.app.LocalSnackbar
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.ButtonSize
import app.larmu.ui.components.DialogAction
import app.larmu.ui.components.DialogText
import app.larmu.ui.components.GlassIconButton
import app.larmu.ui.components.LarmuBottomSheet
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.LarmuDialog
import app.larmu.ui.components.LarmuSwitch
import app.larmu.ui.components.SheetActions
import app.larmu.ui.components.SheetText
import app.larmu.ui.components.SheetTitle
import app.larmu.ui.components.SubBar
import app.larmu.ui.contract.LarmuText
import androidx.compose.foundation.layout.Box
import app.larmu.ui.components.MetaText
import app.larmu.ui.components.MetaRow
import app.larmu.ui.components.HelpButton
import app.larmu.ui.format.daysText
import app.larmu.ui.format.rememberTimeFormat
import app.larmu.ui.format.spokenTime
import app.larmu.ui.groups.GroupOrb
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.GroupView
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.platform.ParticipationResult
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.scope_selfShort
import app.larmu.ui.resources.scope_groupShort
import app.larmu.ui.resources.app_share_body2
import app.larmu.ui.resources.app_share_body1
import app.larmu.ui.resources.app_share_toggleSub
import app.larmu.ui.resources.tg_sharing
import app.larmu.ui.resources.a11y_back
import app.larmu.ui.resources.app_toggleFailed
import app.larmu.ui.resources.ar_body
import app.larmu.ui.resources.ar_confirm
import app.larmu.ui.resources.common_cancel
import app.larmu.ui.resources.common_ok
import app.larmu.ui.resources.grp_alarms
import app.larmu.ui.resources.gd_body
import app.larmu.ui.resources.gd_confirm
import app.larmu.ui.resources.grp_archived
import app.larmu.ui.resources.grp_delete
import app.larmu.ui.resources.grp_inviteLink
import app.larmu.ui.resources.grp_leave
import app.larmu.ui.resources.grp_noAlarms
import app.larmu.ui.resources.lg_body
import app.larmu.ui.resources.lg_confirm
import app.larmu.ui.resources.mem_title
import app.larmu.ui.resources.offline_write
import app.larmu.ui.resources.own_archiveLeave
import app.larmu.ui.resources.own_archiveLeaveSub
import app.larmu.ui.resources.own_autoRule
import app.larmu.ui.resources.own_autoTag
import app.larmu.ui.resources.own_give
import app.larmu.ui.resources.own_handOn
import app.larmu.ui.resources.own_leaveNoAuto
import app.larmu.ui.resources.own_leaveTitle
import app.larmu.ui.resources.own_leftAnon
import app.larmu.ui.resources.own_newB
import app.larmu.ui.resources.own_newBodyAnon
import app.larmu.ui.resources.own_next
import app.larmu.ui.resources.own_noOne
import app.larmu.ui.resources.own_transferAnon
import app.larmu.ui.resources.own_transferBody
import app.larmu.ui.resources.own_transferBodyLeave
import app.larmu.ui.resources.own_transferLeave
import app.larmu.ui.resources.own_transferTitle
import app.larmu.ui.resources.privacy_smallGroup
import app.larmu.ui.resources.rules_1
import app.larmu.ui.resources.rules_2
import app.larmu.ui.resources.rules_3
import app.larmu.ui.resources.rules_4
import app.larmu.ui.resources.share_no
import app.larmu.ui.resources.share_yes
import app.larmu.ui.resources.sw_join
import app.larmu.ui.resources.toast_joined
import app.larmu.ui.resources.toast_unjoined
import app.larmu.ui.resources.toast_unjoinedRevoked
import app.larmu.ui.text.UiText
import app.larmu.ui.text.load
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.rememberResourceEnvironment
import org.jetbrains.compose.resources.stringResource

/**
 * 그룹 (design/final `group`, A6): the orb and name with my role, the “you are the Owner now” notice after a succession (D1,
 * with 다른 멤버에게 넘기기), today's responses as I may see them (D4, [GroupNow]), the group's alarms with my participation switch, members and roles, sharing my responses (on
 * after an explanation, online; off at once), the remote rules, and 그룹 나가기 — an Owner hands it on (to the automatic
 * successor or one picked), closing it only when no one can take over; an Owner alone deletes it instead (그룹 삭제, PRD rev 13).
 * Owners and admins open the invite link sheet from the bar. [onLeft]: back with what happened.
 * [freshInvite]: right after making the group — its invite link sheet opens (il.freshTitle), once.
 */
@Composable
fun GroupScreen(groupId: String, onBack: () -> Unit, onMembers: () -> Unit, onAlarm: (String) -> Unit, onLeft: (UiText) -> Unit, freshInvite: Boolean = false) {
    val ports = LocalPlatformPorts.current
    val model = viewModel(key = "group/$groupId") { GroupViewModel(ports.groups, groupId) }
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val resources = rememberResourceEnvironment()
    var transfer by rememberSaveable { mutableStateOf<TransferPurpose?>(null) }
    LifecycleResumeEffect(model) {
        model.resumed()
        onPauseOrDispose { }
    }
    LaunchedEffect(model, resources) {
        model.messages.collect { e ->
            when (e) {
                is GroupViewModel.Event.Say -> scope.launch { snackbar.show(e.text.load(resources)) }
                is GroupViewModel.Event.Left -> onLeft(e.text)
                GroupViewModel.Event.PickAgain -> transfer = TransferPurpose.LEAVE
            }
        }
    }
    when (val load = model.load.collectAsStateWithLifecycle().value) {
        GroupViewModel.Load.Gone -> LaunchedEffect(Unit) { onBack() }
        // Loading, failed or read: one screen, so the orb is one node from the first frame and only its content changes when the
        // group comes (review round 2: two branches swapped it mid-change).
        else -> {
            val known = ports.groups.groups.collectAsStateWithLifecycle().value?.firstOrNull { it.id == groupId }
            GroupContent((load as? GroupViewModel.Load.Ready)?.view, known, model, onBack, onMembers, onAlarm, freshInvite, transfer) { transfer = it }
        }
    }
}

enum class TransferPurpose { GIVE, LEAVE }

/** [view] null while the group is read (or that failed): the bar and the hero as [known] — 함께's list — has them, nothing else. */
@Composable
private fun GroupContent(
    view: GroupView?,
    known: GroupSummary?,
    model: GroupViewModel,
    onBack: () -> Unit,
    onMembers: () -> Unit,
    onAlarm: (String) -> Unit,
    freshInvite: Boolean,
    transfer: TransferPurpose?,
    onTransfer: (TransferPurpose?) -> Unit,
) {
    val shown = view?.group ?: known
    val bottom = WindowInsets.navigationBars.asPaddingValues(LocalDensity.current).calculateBottomPadding()
    val guard = LocalOnlineGuard.current
    var inviting by rememberSaveable { mutableStateOf(freshInvite) }
    var fresh by rememberSaveable { mutableStateOf(freshInvite) }
    Column(Modifier.fillMaxSize()) {
        SubBar(shown?.name.orEmpty(), onBack = onBack, navIcon = LarmuIcons.back, navLabel = stringResource(Res.string.a11y_back)) {
            if (view != null && view.group.canEditSchedule) GlassIconButton(LarmuIcons.link, stringResource(Res.string.grp_inviteLink), { if (guard.requireOnline()) inviting = true })
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = Dimens.gutter, end = Dimens.gutter, bottom = bottom + 32.dp)) {
            if (shown != null) GroupHero(shown)
            if (view != null) GroupDetails(view, model, onMembers, onAlarm, transfer, onTransfer)
        }
    }
    if (view != null) InviteLinkSheet(inviting, view.group, fresh = fresh, onClose = { inviting = false; fresh = false })
}

/** Everything under the hero once the group is read, with the sheets and dialogs it opens. */
@Composable
private fun ColumnScope.GroupDetails(
    view: GroupView,
    model: GroupViewModel,
    onMembers: () -> Unit,
    onAlarm: (String) -> Unit,
    transfer: TransferPurpose?,
    onTransfer: (TransferPurpose?) -> Unit,
) {
    val g = view.group
    val ports = LocalPlatformPorts.current
    val guard = LocalOnlineGuard.current
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    var sharing by rememberSaveable { mutableStateOf(false) }
    var leaveOwner by rememberSaveable { mutableStateOf(false) }
    var leaving by rememberSaveable { mutableStateOf<String?>(null) } // "" = no successor named
    var archiving by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val alarms = ports.alarms.alarms.collectAsStateWithLifecycle().value.orEmpty().filter { it.group?.id == g.id }
    val change = g.ownerChange
    // 확인 hides that change on this device for good (web `ownerSeen.*`); a newer change shows again (A6 review M4).
    val account = ports.account.account.collectAsStateWithLifecycle().value
    val seenKey = "${account?.accountId.orEmpty()}.${g.id}"
    var seenAt by remember(seenKey) { mutableStateOf(ports.settings.ownerNoticeSeen(seenKey)) }
    if (g.role == GroupRole.OWNER && change != null && seenAt != change.at) {
        Card(Modifier.padding(top = Dimens.section)) {
            val from = change.fromName
            val body = when (change.reason) {
                OwnerChangeReason.AUTO_LEFT -> if (from != null) LarmuText.app_own_newLeft(name = from).resolve() else stringResource(Res.string.own_leftAnon)
                OwnerChangeReason.AUTO_DELETED -> stringResource(Res.string.own_newBodyAnon)
                OwnerChangeReason.TRANSFER -> if (from != null) LarmuText.own_transferBy(name = from).resolve() else stringResource(Res.string.own_transferAnon)
            }
            // copy-diet 4: how the ownership came is behind the info button; the card is the news and what to do.
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(LarmuIcons.crown, contentDescription = null, size = 22.dp)
                Box(Modifier.weight(1f)) { CardTitle(stringResource(Res.string.own_newB)) }
                HelpButton(stringResource(Res.string.own_newB), listOf(body))
            }
            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LarmuButton(stringResource(Res.string.own_handOn), { onTransfer(TransferPurpose.GIVE) }, Modifier.fillMaxWidth(), kind = ButtonKind.GLASS)
                LarmuButton(stringResource(Res.string.common_ok), { ports.settings.setOwnerNoticeSeen(seenKey, change.at); seenAt = change.at },
                    Modifier.fillMaxWidth(), kind = ButtonKind.TEXT)
            }
        }
    }
    GroupNow(view, model.occurrences.collectAsStateWithLifecycle().value, Modifier.padding(top = Dimens.section))
    SectionTitle(stringResource(Res.string.grp_alarms), modifier = Modifier.padding(top = Dimens.section),
        help = listOf(Res.string.rules_1, Res.string.rules_2, Res.string.rules_3, Res.string.rules_4).map { stringResource(it) })
    GroupAlarms(alarms, g.archived, onAlarm)
    GlassList(Modifier.padding(top = Dimens.section)) {
        val counts = view.members.groupingBy { it.role }.eachCount()
        ListRow(stringResource(Res.string.mem_title), LarmuText.mem_counts(o = counts[GroupRole.OWNER] ?: 0, a = counts[GroupRole.ADMIN] ?: 0, m = counts[GroupRole.MEMBER] ?: 0).resolve(),
            onClick = onMembers, leading = { Icon(LarmuIcons.users, contentDescription = null, size = 22.dp) })
    }
    Card(Modifier.padding(top = Dimens.section)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                AppText(stringResource(Res.string.tg_sharing), style = type.bodyS)
                AppText(stringResource(Res.string.app_share_toggleSub), style = type.caption, color = live.ink2)
            }
            LarmuSwitch(g.shareResponse, { on -> if (on) { if (guard.requireOnline()) sharing = true } else model.setSharing(false) },
                contentDescription = stringResource(Res.string.tg_sharing))
        }
    }
    // PRD rev 13: an Owner with no one else in the group deletes it; leaving would leave nobody. A closed group has no Owner.
    val owning = g.role == GroupRole.OWNER && !g.archived
    if (owning && view.members.none { !it.me }) LarmuButton(stringResource(Res.string.grp_delete), { deleting = true },
        Modifier.padding(top = Dimens.section).align(Alignment.CenterHorizontally), kind = ButtonKind.DANGER, icon = LarmuIcons.trash)
    else LarmuButton(stringResource(Res.string.grp_leave), {
        if (owning) { model.loadSuccessor(); leaveOwner = true } else leaving = ""
    }, Modifier.padding(top = Dimens.section).align(Alignment.CenterHorizontally), kind = ButtonKind.DANGER, icon = LarmuIcons.logout)
    ShareSheet(sharing, g.name, onYes = { if (guard.requireOnline()) { sharing = false; model.setSharing(true) } }, onClose = { sharing = false })
    val successor = model.autoSuccessor.collectAsStateWithLifecycle().value
    val auto = (successor as? GroupViewModel.Successor.To)?.let { s -> view.members.firstOrNull { it.userId == s.userId && !it.me } }
    LeaveOwnerSheet(leaveOwner, view, auto, closes = successor == GroupViewModel.Successor.NoOne,
        onAuto = { leaveOwner = false; leaving = auto?.userId ?: "" },
        onTransfer = { leaveOwner = false; onTransfer(TransferPurpose.LEAVE) },
        onArchive = { leaveOwner = false; archiving = true },
        onClose = { leaveOwner = false })
    TransferSheet(transfer, view, auto?.userId,
        onPick = { purpose, id -> onTransfer(null); if (purpose == TransferPurpose.LEAVE) leaving = id else if (guard.requireOnline()) model.setRole(id, GroupRole.OWNER) },
        onClose = { onTransfer(null) })
    val to = leaving?.takeIf { it.isNotEmpty() }?.let { id -> view.members.firstOrNull { it.userId == id } }
    LarmuDialog(
        visible = leaving != null,
        onDismissRequest = { leaving = null },
        title = LarmuText.lg_title(name = g.name).resolve(),
        icon = { Icon(LarmuIcons.logout, contentDescription = null) },
        text = {
            DialogText(stringResource(Res.string.lg_body))
            if (to != null) DialogText(LarmuText.lg_toOwner(name = to.displayName).resolve())
        },
        confirm = DialogAction(stringResource(Res.string.lg_confirm), { val id = to?.userId; leaving = null; if (guard.requireOnline()) model.leave(id, archive = false) }, destructive = true),
        dismiss = DialogAction(stringResource(Res.string.common_cancel), { leaving = null }),
    )
    LarmuDialog(
        visible = archiving,
        onDismissRequest = { archiving = false },
        title = LarmuText.ar_title(name = g.name).resolve(),
        icon = { Icon(LarmuIcons.archive, contentDescription = null) },
        text = { DialogText(stringResource(Res.string.ar_body)) },
        confirm = DialogAction(stringResource(Res.string.ar_confirm), { archiving = false; if (guard.requireOnline()) model.leave(null, archive = true) }, destructive = true),
        dismiss = DialogAction(stringResource(Res.string.common_cancel), { archiving = false }),
    )
    LarmuDialog(
        visible = deleting,
        onDismissRequest = { deleting = false },
        title = LarmuText.gd_title(name = g.name).resolve(),
        icon = { Icon(LarmuIcons.trash, contentDescription = null) },
        text = { DialogText(stringResource(Res.string.gd_body)) },
        confirm = DialogAction(stringResource(Res.string.gd_confirm), { deleting = false; if (guard.requireOnline()) model.delete() }, destructive = true),
        dismiss = DialogAction(stringResource(Res.string.common_cancel), { deleting = false }),
    )
}

/** The group's alarms with my participation switch (the same as 오늘's: leaving takes effect here at once, A4). */
@Composable
private fun GroupAlarms(alarms: List<AlarmItem>, archived: Boolean, onAlarm: (String) -> Unit) {
    val ports = LocalPlatformPorts.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val resources = rememberResourceEnvironment()
    val format = rememberTimeFormat()
    val type = LocalAppTypography.current
    val join = stringResource(Res.string.sw_join)
    GlassList {
        if (alarms.isEmpty()) ListRow(stringResource(Res.string.grp_noAlarms))
        alarms.forEachIndexed { i, a ->
            if (i > 0) Divider()
            val label = LarmuText.grp_alarmA11y(time = spokenTime(a.time), name = a.title).resolve()
            Row(Modifier.fillMaxWidth().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(
                    Modifier.weight(1f).heightIn(min = 64.dp).clickable(role = Role.Button) { onAlarm(a.id) }
                        .clearAndSetSemantics { contentDescription = label; role = Role.Button; onClick { onAlarm(a.id); true } }
                        .padding(start = 18.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                ) {
                    // css `.t1`: the row's thin numerals (`UI.bigTime … tm-row`), then the name.
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        BigTime(a.time, Numeral.ROW, format = format)
                        AppText(a.title, style = type.body.copy(fontWeight = FontWeight(550)))
                    }
                    // Design `group`: its days, then how far my dismiss and snooze reach — three pieces, no dot (copy-diet 3 B).
                    MetaRow {
                        MetaText(daysText(a.weekdays))
                        MetaText(LarmuText.app_grp_dismissScope(d = stringResource(scopeName(a.dismissScope))).resolve())
                        MetaText(LarmuText.app_grp_snoozeScope(s = stringResource(scopeName(a.snoozeScope))).resolve())
                    }
                }
                LarmuSwitch(a.participating, { on ->
                    scope.launch {
                        val text = when (val r = ports.participation.setParticipating(a.id, on)) {
                            is ParticipationResult.Done -> UiText.of(if (on) Res.string.toast_joined else if (r.revoked) Res.string.toast_unjoinedRevoked else Res.string.toast_unjoined)
                            ParticipationResult.NeedsConnection -> UiText.of(Res.string.offline_write)
                            ParticipationResult.Failed -> UiText.of(Res.string.app_toggleFailed)
                        }
                        snackbar.show(text.load(resources))
                    }
                }, enabled = !archived && a.enabled, contentDescription = a.title + " " + join)
            }
        }
    }
}

/** design `SH.share`: what sharing my responses shows, then 공개하기 (online). */
@Composable
internal fun ShareSheet(visible: Boolean, name: String, onYes: () -> Unit, onClose: () -> Unit) {
    val title = LarmuText.share_title(name = name).resolve()
    LarmuBottomSheet(visible, onClose, title) {
        SheetTitle(title)
        SheetText(stringResource(Res.string.app_share_body1))
        SheetText(stringResource(Res.string.app_share_body2))
        AppText(stringResource(Res.string.privacy_smallGroup), style = LocalAppTypography.current.label, color = LocalLiveColors.current.ink2)
        SheetActions {
            LarmuButton(stringResource(Res.string.share_yes), onYes, Modifier.fillMaxWidth(), size = ButtonSize.LARGE)
            LarmuButton(stringResource(Res.string.share_no), onClose, Modifier.fillMaxWidth(), kind = ButtonKind.GLASS, size = ButtonSize.LARGE)
        }
    }
}

/**
 * design `SH.leaveOwner`: leave to the automatic successor (named) or hand it to someone and leave. Closing and leaving is
 * there only when [closes]: the server says no one can take over (PRD rev 13); still asking, or not known, it is not offered.
 */
@Composable
private fun LeaveOwnerSheet(
    visible: Boolean,
    view: GroupView,
    auto: app.larmu.ui.platform.GroupMember?,
    closes: Boolean,
    onAuto: () -> Unit,
    onTransfer: () -> Unit,
    onArchive: () -> Unit,
    onClose: () -> Unit,
) {
    val title = stringResource(Res.string.own_leaveTitle)
    val others = view.members.filter { !it.me }
    LarmuBottomSheet(visible, onClose, title) {
        TitleWithRule(title)
        when {
            auto != null -> SheetText(LarmuText.own_leaveAuto(name = auto.displayName).resolve())
            closes -> SheetText(stringResource(Res.string.own_leaveNoAuto))
        }
        GlassList {
            if (auto != null) {
                ListRow(LarmuText.own_leaveAutoRow(name = auto.displayName).resolve(), onClick = onAuto,
                    leading = { Icon(LarmuIcons.logout, contentDescription = null, size = 22.dp) })
                Divider()
            }
            if (others.isNotEmpty()) {
                ListRow(stringResource(Res.string.own_transferLeave), onClick = onTransfer,
                    leading = { Icon(LarmuIcons.crown, contentDescription = null, size = 22.dp) })
            }
            if (closes) {
                if (others.isNotEmpty()) Divider() // never a line alone above it (review M4)
                ListRow(stringResource(Res.string.own_archiveLeave), stringResource(Res.string.own_archiveLeaveSub), onClick = onArchive,
                    leading = { Icon(LarmuIcons.archive, contentDescription = null, size = 22.dp) })
            }
        }
        SheetActions { LarmuButton(stringResource(Res.string.common_cancel), onClose, Modifier.fillMaxWidth(), kind = ButtonKind.TEXT) }
    }
}

/**
 * design `SH.transfer`: pick the new Owner — [TransferPurpose.GIVE] hands it over at once, [TransferPurpose.LEAVE] goes on to the
 * leave confirmation naming them. The automatic successor is marked (leave only) and picked first.
 */
@Composable
private fun TransferSheet(purpose: TransferPurpose?, view: GroupView, auto: String?, onPick: (TransferPurpose, String) -> Unit, onClose: () -> Unit) {
    val title = stringResource(Res.string.own_transferTitle)
    val shown = purpose ?: TransferPurpose.GIVE
    val candidates = view.members.filter { !it.me }
    LarmuBottomSheet(purpose != null, onClose, title) {
        var pick by rememberSaveable(purpose) { mutableStateOf((if (shown == TransferPurpose.LEAVE) auto else null) ?: candidates.firstOrNull()?.userId) }
        TitleWithRule(title)
        SheetText(stringResource(if (shown == TransferPurpose.LEAVE) Res.string.own_transferBodyLeave else Res.string.own_transferBody))
        MemberRadios(candidates, view, pick, if (shown == TransferPurpose.LEAVE) auto else null) { pick = it }
        if (candidates.isEmpty()) GlassList { ListRow(stringResource(Res.string.own_noOne)) }
        SheetActions {
            LarmuButton(stringResource(if (shown == TransferPurpose.LEAVE) Res.string.own_next else Res.string.own_give), { pick?.let { onPick(shown, it) } },
                Modifier.fillMaxWidth(), size = ButtonSize.LARGE, enabled = pick != null)
            LarmuButton(stringResource(Res.string.common_cancel), onClose, Modifier.fillMaxWidth(), kind = ButtonKind.TEXT)
        }
    }
}

@Composable
internal fun MemberRadios(members: List<app.larmu.ui.platform.GroupMember>, view: GroupView, pick: String?, auto: String?, onPick: (String) -> Unit) {
    val autoTag = stringResource(Res.string.own_autoTag)
    RadioList(members.map { m ->
        RadioOption(m.userId, m.displayName, stringResource(m.role.label) + if (m.userId == auto) " ($autoTag)" else "") { // copy-diet 3 B: brackets, not a dot
            GroupOrb(view.group.color, view.group.id, 32.dp, text = m.initial)
        }
    }, pick, onPick)
}

private fun scopeName(scope: ActionScope) = if (scope == ActionScope.CONSENTED_GROUP) Res.string.scope_groupShort else Res.string.scope_selfShort

/** A sheet's title with the automatic-handover rule behind an info button (copy-diet 4). */
@Composable
private fun TitleWithRule(title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SheetTitle(title, Modifier.weight(1f))
        HelpButton(title, listOf(stringResource(Res.string.own_autoRule)))
    }
}

/** css `.ghero`: the orb, the name, members and my role, archived. */
@Composable
private fun GroupHero(g: GroupSummary) {
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        GroupOrb(g.color, g.id, 92.dp)
        AppText(g.name, Modifier.padding(top = 14.dp).semantics { heading() }, style = type.titleM, textAlign = TextAlign.Center)
        MetaRow(Modifier.padding(top = 2.dp), center = true) {
            MetaText(LarmuText.app_tg_members(n = g.memberCount).resolve())
            MetaText(stringResource(g.role.label))
            if (g.archived) MetaText(stringResource(Res.string.grp_archived), icon = LarmuIcons.archive)
        }
    }
}
