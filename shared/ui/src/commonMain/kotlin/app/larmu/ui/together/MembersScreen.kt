package app.larmu.ui.together

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.larmu.shared.protocol.GroupRole
import app.larmu.ui.app.LocalOnlineGuard
import app.larmu.ui.app.LocalSnackbar
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.ButtonSize
import app.larmu.ui.components.GlassIconButton
import app.larmu.ui.components.LarmuBottomSheet
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.PillShape
import app.larmu.ui.components.SheetActions
import app.larmu.ui.components.SheetTitle
import app.larmu.ui.components.SubBar
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.components.HelpButton
import app.larmu.ui.groups.GroupOrb
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.platform.GroupMember
import app.larmu.ui.platform.GroupView
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_role_desc_admin
import app.larmu.ui.resources.app_role_desc_owner
import app.larmu.ui.resources.app_mem_callout
import app.larmu.ui.resources.a11y_back
import app.larmu.ui.resources.common_apply
import app.larmu.ui.resources.common_cancel
import app.larmu.ui.resources.common_meTag
import app.larmu.ui.resources.grp_archived
import app.larmu.ui.resources.grp_inviteLink
import app.larmu.ui.resources.mem_memberNote
import app.larmu.ui.resources.mem_ownerNote
import app.larmu.ui.resources.mem_title
import app.larmu.ui.resources.own_give
import app.larmu.ui.resources.role_desc_member
import app.larmu.ui.text.load
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.rememberResourceEnvironment
import org.jetbrains.compose.resources.stringResource

/**
 * 멤버와 역할 (design/final `members`, A6): roles are schedule rights, not remote-control consent (the callout). Me first, then
 * Owner → Admins → Members. The Owner changes another member's role from a sheet; choosing Owner hands the group over at once
 * (D1). Owners and admins open the invite link sheet from the bar.
 */
@Composable
fun MembersScreen(groupId: String, onBack: () -> Unit) {
    val ports = LocalPlatformPorts.current
    val model = viewModel(key = "members/$groupId") { GroupViewModel(ports.groups, groupId) }
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val resources = rememberResourceEnvironment()
    LifecycleResumeEffect(model) {
        model.resumed()
        onPauseOrDispose { }
    }
    LaunchedEffect(model, resources) {
        model.messages.collect { e -> if (e is GroupViewModel.Event.Say) scope.launch { snackbar.show(e.text.load(resources)) } }
    }
    val view = (model.load.collectAsStateWithLifecycle().value as? GroupViewModel.Load.Ready)?.view
    val guard = LocalOnlineGuard.current
    var inviting by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val bottom = WindowInsets.navigationBars.asPaddingValues(LocalDensity.current).calculateBottomPadding()
    Column(Modifier.fillMaxSize()) {
        SubBar(stringResource(Res.string.mem_title), onBack = onBack, navIcon = LarmuIcons.back, navLabel = stringResource(Res.string.a11y_back)) {
            if (view?.group?.canEditSchedule == true) GlassIconButton(LarmuIcons.link, stringResource(Res.string.grp_inviteLink), { if (guard.requireOnline()) inviting = true })
            // copy-diet 4: what roles are (and are not) and how ownership moves, on demand instead of a note on top.
            HelpButton(stringResource(Res.string.mem_title), listOf(stringResource(Res.string.app_mem_callout), stringResource(Res.string.mem_ownerNote)))
        }
        if (view == null) return@Column
        // An archived group is read-only: roles are shown, not changed (A6 review L5).
        val owner = view.group.role == GroupRole.OWNER && !view.group.archived
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = Dimens.gutter, end = Dimens.gutter, bottom = bottom + 32.dp)) {
            GlassList(Modifier.padding(top = 8.dp)) {
                ordered(view.members).forEachIndexed { i, m ->
                    if (i > 0) Divider()
                    MemberRow(view, m, owner) { editing = m.userId }
                }
            }
            if (!owner) {
                AppText(stringResource(if (view.group.archived) Res.string.grp_archived else Res.string.mem_memberNote), Modifier.padding(top = 12.dp, start = 4.dp, end = 4.dp),
                    style = LocalAppTypography.current.label, color = LocalLiveColors.current.ink2)
            }
        }
    }
    if (view != null) {
        InviteLinkSheet(inviting, view.group, fresh = false, onClose = { inviting = false })
        RoleSheet(view, editing?.let { id -> view.members.firstOrNull { it.userId == id } },
            onApply = { m, role -> if (role == m.role) editing = null else if (guard.requireOnline()) model.setRole(m.userId, role) { editing = null } },
            onClose = { editing = null })
    }
}

private fun ordered(members: List<GroupMember>) = members.sortedWith(compareBy<GroupMember> { !it.me }.thenBy { it.role.ordinal })

@Composable
private fun MemberRow(view: GroupView, m: GroupMember, owner: Boolean, onEdit: () -> Unit) {
    val meTag = stringResource(Res.string.common_meTag)
    val role = stringResource(m.role.label)
    ListRow(
        m.displayName + if (m.me) " $meTag" else "", stringResource(m.role.description),
        leading = { GroupOrb(view.group.color, view.group.id, 40.dp, text = m.initial) },
        trailing = {
            if (owner && !m.me) {
                LarmuButton(role, onEdit, kind = ButtonKind.GLASS, size = ButtonSize.SMALL, icon = LarmuIcons.chevDown,
                    label = LarmuText.mem_changeRole(name = m.displayName, role = role).resolve())
            } else {
                AppText(role, style = LocalAppTypography.current.caption, color = LocalLiveColors.current.ink2) // copy-diet 2: plain, no pill
            }
        },
    )
}

/** design `SH.role`: Owner · Admin · Member with what each may do; giving Owner says what follows (D1: at once). */
@Composable
private fun RoleSheet(view: GroupView, member: GroupMember?, onApply: (GroupMember, GroupRole) -> Unit, onClose: () -> Unit) {
    val shown = member ?: return LarmuBottomSheet(false, onClose, "") {}
    val title = LarmuText.role_title(name = shown.displayName).resolve()
    LarmuBottomSheet(true, onClose, title) {
        var pick by rememberSaveable(shown.userId) { mutableStateOf(shown.role) }
        val giving = pick == GroupRole.OWNER && shown.role != GroupRole.OWNER
        SheetTitle(title)
        RadioList(GroupRole.entries.map { r -> RadioOption(r.name, stringResource(r.label), stringResource(r.description)) }, pick.name, { pick = GroupRole.valueOf(it) })
        if (giving) Note(LarmuIcons.crown, LarmuText.own_giveNow(name = shown.displayName).resolve(), "", Modifier.padding(top = 12.dp))
        SheetActions {
            LarmuButton(stringResource(if (giving) Res.string.own_give else Res.string.common_apply), { onApply(shown, pick) }, Modifier.fillMaxWidth(), size = ButtonSize.LARGE)
            LarmuButton(stringResource(Res.string.common_cancel), onClose, Modifier.fillMaxWidth(), kind = ButtonKind.TEXT)
        }
    }
}

/** role.desc.owner · admin · member. */
val GroupRole.description: StringResource get() = when (this) {
    GroupRole.OWNER -> Res.string.app_role_desc_owner
    GroupRole.ADMIN -> Res.string.app_role_desc_admin
    GroupRole.MEMBER -> Res.string.role_desc_member
}

