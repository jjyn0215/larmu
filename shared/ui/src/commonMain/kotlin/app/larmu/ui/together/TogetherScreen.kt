package app.larmu.ui.together

import app.larmu.ui.nav.sharedNavMorph
import app.larmu.ui.nav.SharedKeys
import androidx.compose.foundation.layout.widthIn
import app.larmu.ui.resources.tg_inviteLink
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.larmu.shared.protocol.GroupRole
import app.larmu.ui.app.LocalWallClock
import app.larmu.ui.components.BadgeTone
import app.larmu.ui.components.BigTime
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.ButtonSize
import app.larmu.ui.components.LarmuBadge
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.contract.LarmuTokens
import app.larmu.ui.format.dayText
import app.larmu.ui.format.rememberTimeFormat
import app.larmu.ui.glass.glass
import app.larmu.ui.groups.GroupOrb
import app.larmu.ui.groups.Orb
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.GroupSummary
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.common_startAccount
import app.larmu.ui.resources.grp_archived
import app.larmu.ui.resources.role_admin
import app.larmu.ui.resources.role_member
import app.larmu.ui.resources.role_owner
import app.larmu.ui.resources.tg_myGroups
import app.larmu.ui.resources.tg_newGroup
import app.larmu.ui.resources.tg_none
import app.larmu.ui.resources.tg_notSharing
import app.larmu.ui.resources.tg_outBody
import app.larmu.ui.resources.tg_outTitle
import app.larmu.ui.resources.tg_sharing
import app.larmu.ui.resources.wl_invite
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.theme.Numeral
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * 함께 (design/final `together`, A6), in the tab root under the header. Signed out: two orbs, what a group is, 계정 시작하기
 * ([onStartAccount] — the 16+ check and Google, I1). Signed in: a card per group — orb, name, members and my role, the
 * group's next ring here, how many of its alarms I joined, whether my responses are shared, archived — then 그룹 만들기
 * and 초대 링크로 열기 ([onOpenLink], a pasted link). A tapped invite link comes in from outside (O9) to its own screen.
 */
@Composable
fun ColumnScope.TogetherScreen(onStartAccount: () -> Unit, onGroup: (String) -> Unit, onNewGroup: () -> Unit, onOpenLink: () -> Unit) {
    val ports = LocalPlatformPorts.current
    val account = ports.account.account.collectAsStateWithLifecycle().value
    if (account == null) {
        SignedOut(onStartAccount)
        return
    }
    val groups = ports.groups.groups.collectAsStateWithLifecycle().value ?: return
    val alarms = ports.alarms.alarms.collectAsStateWithLifecycle().value.orEmpty()
    val label = stringResource(Res.string.tg_myGroups)
    Column(Modifier.padding(top = Dimens.section).fillMaxWidth().semantics { contentDescription = label }, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        groups.forEach { g -> GroupCard(g, alarms.filter { it.group?.id == g.id }) { onGroup(g.id) } }
        if (groups.isEmpty()) AppText(stringResource(Res.string.tg_none), Modifier.fillMaxWidth().padding(16.dp), color = LocalLiveColors.current.ink2, textAlign = TextAlign.Center)
    }
    // css `.two-btn`: half a row each (flex: 1 1 140px), one above the other when large text needs it.
    FlowRow(Modifier.padding(top = Dimens.section).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LarmuButton(stringResource(Res.string.tg_newGroup), onNewGroup, Modifier.weight(1f).widthIn(min = 140.dp), kind = ButtonKind.GLASS, icon = LarmuIcons.plus)
        LarmuButton(stringResource(Res.string.tg_inviteLink), onOpenLink, Modifier.weight(1f).widthIn(min = 140.dp), kind = ButtonKind.GLASS, icon = LarmuIcons.link)
    }
}

/** css `.empty` for 함께 signed out. */
@Composable
private fun ColumnScope.SignedOut(onStartAccount: () -> Unit) {
    val type = LocalAppTypography.current
    Column(Modifier.padding(top = 40.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row {
            Orb(LarmuTokens.Orb.palette[0], 72.dp)
            Orb(LarmuTokens.Orb.palette[1], 72.dp, Modifier.offset(x = (-16).dp))
        }
        AppText(stringResource(Res.string.tg_outTitle), Modifier.padding(top = 20.dp, bottom = 8.dp).semantics { heading() }, style = type.titleM, textAlign = TextAlign.Center)
        AppText(stringResource(Res.string.tg_outBody), style = type.bodyS, color = LocalLiveColors.current.ink2, textAlign = TextAlign.Center)
        LarmuButton(stringResource(Res.string.common_startAccount), onStartAccount, Modifier.padding(top = 24.dp).fillMaxWidth(), size = ButtonSize.LARGE)
    }
}

/** css `.gcard`: the whole card opens the group; TalkBack reads one sentence (tg.cardA11y + the next ring). */
@Composable
private fun GroupCard(g: GroupSummary, alarms: List<AlarmItem>, onClick: () -> Unit) {
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    val wall = LocalWallClock.current.value
    val format = rememberTimeFormat()
    val joined = alarms.count { it.participating }
    val next = alarms.filter { it.participating && it.enabled }.mapNotNull { a -> a.next?.takeUnless { it.failed }?.let { a to it } }.minByOrNull { it.second.at }
    val role = stringResource(g.role.label)
    val nextLocal = next?.second?.at?.toLocalDateTime(wall.zone)
    var label = LarmuText.tg_cardA11y(name = g.name, n = g.memberCount, on = joined, all = alarms.size).resolve()
    if (nextLocal != null) label += ", " + LarmuText.tg_cardNext(day = dayText(nextLocal.date, wall.date), time = format.text(nextLocal.time)).resolve()
    val shape = RoundedCornerShape(28.dp)
    Column(
        Modifier.fillMaxWidth().glass(Dimens.backdrop.glass, shape).clip(shape).clickable(role = Role.Button, onClick = onClick)
            .clearAndSetSemantics { contentDescription = label; this.role = Role.Button; onClick { onClick(); true } }
            .padding(18.dp),
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            GroupOrb(g.color, g.id, 56.dp, Modifier.sharedNavMorph(SharedKeys.orb(g.id))) // → the group's orb
            Column(Modifier.weight(1f)) {
                AppText(g.name, style = type.body.copy(fontWeight = FontWeight(650)))
                AppText(LarmuText.tg_membersRole(n = g.memberCount, role = role).resolve(), style = type.caption, color = live.ink2)
            }
            if (next != null && nextLocal != null) {
                Column(horizontalAlignment = Alignment.End) {
                    BigTime(nextLocal.time, Numeral.ROW, format = format)
                    AppText(dayText(nextLocal.date, wall.date) + " · " + next.first.title, style = type.caption, color = live.ink2)
                }
            }
        }
        FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LarmuBadge(LarmuText.tg_joinN(on = joined, all = alarms.size).resolve(), tone = if (joined > 0) BadgeTone.OK else BadgeTone.OFF)
            LarmuBadge(stringResource(if (g.shareResponse) Res.string.tg_sharing else Res.string.tg_notSharing), tone = if (g.shareResponse) BadgeTone.GROUP else BadgeTone.OFF)
            if (g.archived) LarmuBadge(stringResource(Res.string.grp_archived), tone = BadgeTone.WARN)
        }
    }
}

/** role.owner · role.admin · role.member. */
val GroupRole.label: StringResource get() = when (this) {
    GroupRole.OWNER -> Res.string.role_owner
    GroupRole.ADMIN -> Res.string.role_admin
    GroupRole.MEMBER -> Res.string.role_member
}
