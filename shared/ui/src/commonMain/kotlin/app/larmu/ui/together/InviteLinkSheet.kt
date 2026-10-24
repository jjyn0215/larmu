package app.larmu.ui.together

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.larmu.ui.app.LocalOnlineGuard
import app.larmu.ui.app.LocalSnackbar
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.ButtonSize
import app.larmu.ui.components.GlassIconButton
import app.larmu.ui.components.LarmuBottomSheet
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.SheetActions
import app.larmu.ui.components.SheetText
import app.larmu.ui.components.SheetTitle
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.glass.glass
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.platform.GroupResult
import app.larmu.ui.platform.GroupSummary
import app.larmu.ui.platform.InviteLink
import app.larmu.ui.platform.InviteRules
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_editor_saveFailed
import app.larmu.ui.resources.il_body
import app.larmu.ui.resources.il_copied
import app.larmu.ui.resources.il_copy
import app.larmu.ui.resources.il_create
import app.larmu.ui.resources.il_fresh
import app.larmu.ui.resources.il_noSeats
import app.larmu.ui.resources.il_r1
import app.larmu.ui.resources.il_r2
import app.larmu.ui.resources.il_r3
import app.larmu.ui.resources.il_revoke
import app.larmu.ui.resources.il_revoked
import app.larmu.ui.resources.il_share
import app.larmu.ui.resources.il_title
import app.larmu.ui.resources.il_uses
import app.larmu.ui.resources.offline_write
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
 * 초대 링크 (design `SH.inviteLink`, the web's rules — orchestrator decision 2026-10-23): a link lasts 7 days and is good for
 * one use unless the inviter picks more, up to the seats left (20 members). Making one is a server write; the link
 * (`https://larmu.app/invite#<token>`) is shown once — share or copy it now — and can be revoked. [fresh]: right after
 * making the group (il.freshTitle). The link stays in memory only: not in the saved state, gone when the sheet closes.
 */
@Composable
fun InviteLinkSheet(visible: Boolean, group: GroupSummary, fresh: Boolean, onClose: () -> Unit) {
    val ports = LocalPlatformPorts.current
    val guard = LocalOnlineGuard.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val resources = rememberResourceEnvironment()
    val clipboard = LocalClipboardManager.current
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    val title = if (fresh) LarmuText.il_freshTitle(name = group.name).resolve() else stringResource(Res.string.il_title)
    var link by remember(group.id, visible) { mutableStateOf<InviteLink?>(null) }
    var busy by remember { mutableStateOf(false) }
    val say: (UiText) -> Unit = { text -> scope.launch { snackbar.show(text.load(resources)) } }
    LarmuBottomSheet(visible, onClose, title) {
        SheetTitle(title)
        SheetText(stringResource(Res.string.il_body))
        val seats = InviteRules.seats(group.memberCount)
        var uses by rememberSaveable(group.id) { mutableStateOf(InviteRules.DEFAULT_USES) }
        val made = link
        when {
            made != null -> {
                Row(Modifier.fillMaxWidth().glass(Dimens.backdrop.glass, RoundedCornerShape(18.dp)).padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(LarmuIcons.link, contentDescription = null, size = 20.dp)
                    AppText(made.url, Modifier.weight(1f), style = type.bodyS)
                }
                AppText(stringResource(Res.string.il_fresh), Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = type.label, color = live.ink2)
            }
            seats == 0 -> AppText(stringResource(Res.string.il_noSeats), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = type.bodyS, color = live.ink2)
            else -> UsesPicker(uses.coerceAtMost(seats), seats) { uses = it }
        }
        Column(Modifier.padding(top = 14.dp)) {
            Rules(listOf(Res.string.il_r1, Res.string.il_r2, Res.string.il_r3).map { stringResource(it) })
        }
        SheetActions {
            if (made != null) {
                LarmuButton(stringResource(Res.string.il_share), { ports.share.shareText(made.url) }, Modifier.fillMaxWidth(), size = ButtonSize.LARGE, icon = LarmuIcons.send)
                LarmuButton(stringResource(Res.string.il_copy), { clipboard.setText(AnnotatedString(made.url)); say(UiText.of(Res.string.il_copied)) },
                    Modifier.fillMaxWidth(), kind = ButtonKind.GLASS, size = ButtonSize.LARGE)
                LarmuButton(stringResource(Res.string.il_revoke), {
                    if (guard.requireOnline()) scope.launch {
                        when (ports.groups.revokeInvite(made.inviteId)) {
                            is GroupResult.Ok -> { link = null; onClose(); snackbar.show(UiText.of(Res.string.il_revoked).load(resources)) }
                            GroupResult.NeedsConnection -> say(UiText.of(Res.string.offline_write))
                            else -> say(UiText.of(Res.string.app_editor_saveFailed))
                        }
                    }
                }, Modifier.fillMaxWidth(), kind = ButtonKind.TEXT)
            } else if (seats > 0) {
                LarmuButton(stringResource(Res.string.il_create), {
                    if (!busy && guard.requireOnline()) {
                        busy = true
                        scope.launch {
                            when (val r = ports.groups.createInvite(group.id, uses.coerceIn(1, seats))) {
                                is GroupResult.Ok -> link = r.value
                                GroupResult.NeedsConnection -> say(UiText.of(Res.string.offline_write))
                                else -> say(UiText.of(Res.string.app_editor_saveFailed))
                            }
                            busy = false
                        }
                    }
                }, Modifier.fillMaxWidth(), size = ButtonSize.LARGE, icon = LarmuIcons.link, enabled = !busy)
            }
        }
    }
}

/** 사용 횟수: − n회 + from 1 to the seats left (one by default). */
@Composable
private fun UsesPicker(uses: Int, seats: Int, onUses: (Int) -> Unit) {
    val type = LocalAppTypography.current
    val label = stringResource(Res.string.il_uses)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AppText(label, Modifier.weight(1f), style = type.bodyS)
        GlassIconButton(LarmuIcons.minus, "$label −", { onUses((uses - 1).coerceAtLeast(1)) }, enabled = uses > 1)
        AppText(LarmuText.il_usesN(n = uses).resolve(), Modifier.widthIn(min = 56.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = type.body, textAlign = TextAlign.Center)
        GlassIconButton(LarmuIcons.plus, "$label +", { onUses((uses + 1).coerceAtMost(seats)) }, enabled = uses < seats)
    }
}
