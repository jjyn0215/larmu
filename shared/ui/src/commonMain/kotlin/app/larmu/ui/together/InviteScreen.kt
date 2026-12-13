package app.larmu.ui.together

import app.larmu.ui.components.BigTime
import app.larmu.ui.theme.Numeral
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.larmu.ui.app.LocalAppClock
import app.larmu.ui.app.LocalOnlineGuard
import app.larmu.ui.app.LocalSnackbar
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.ButtonSize
import app.larmu.ui.components.DialogAction
import app.larmu.ui.components.DialogText
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.LarmuDialog
import app.larmu.ui.components.LarmuSwitch
import app.larmu.ui.components.LarmuTextField
import app.larmu.ui.components.SubBar
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.components.MetaText
import app.larmu.ui.components.MetaRow
import app.larmu.ui.format.daysText
import app.larmu.ui.format.rememberTimeFormat
import app.larmu.ui.groups.GroupOrb
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.nav.InviteTokens
import app.larmu.ui.platform.GroupResult
import app.larmu.ui.platform.GroupSummary
import app.larmu.ui.platform.InvitePreview
import app.larmu.ui.platform.InviteRefusal
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.platform.ParticipationResult
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_inv_shared4
import app.larmu.ui.resources.app_inv_shared3
import app.larmu.ui.resources.app_inv_shared1
import app.larmu.ui.resources.a11y_close
import app.larmu.ui.resources.app_editor_saveFailed
import app.larmu.ui.resources.app_inv_reopen
import app.larmu.ui.resources.common_done
import app.larmu.ui.resources.common_ok
import app.larmu.ui.resources.gn_displayHint
import app.larmu.ui.resources.inv_already
import app.larmu.ui.resources.inv_chooseTitle
import app.larmu.ui.resources.inv_decline
import app.larmu.ui.resources.inv_display
import app.larmu.ui.resources.inv_displayPh
import app.larmu.ui.resources.inv_full
import app.larmu.ui.resources.inv_gone
import app.larmu.ui.resources.inv_join
import app.larmu.ui.resources.inv_noRingYet
import app.larmu.ui.resources.inv_loginJoin
import app.larmu.ui.resources.inv_needName
import app.larmu.ui.resources.inv_notFound
import app.larmu.ui.resources.inv_shared
import app.larmu.ui.resources.inv_shared2
import app.larmu.ui.resources.inv_signedOut
import app.larmu.ui.resources.inv_title
import app.larmu.ui.resources.inv_willRing
import app.larmu.ui.resources.inv_wontRing
import app.larmu.ui.resources.lim_grpBody
import app.larmu.ui.resources.lim_grpTitle
import app.larmu.ui.resources.offline_write
import app.larmu.ui.resources.sw_join
import app.larmu.ui.text.UiText
import app.larmu.ui.text.load
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.rememberResourceEnvironment
import org.jetbrains.compose.resources.stringResource

/**
 * 초대 (design/final `invite`, A6, O9 link `https://larmu.app/invite#<token>`): the link alone never joins anyone. Signed out:
 * what joining needs and 로그인하고 가입하기 ([onStartAccount]). Signed in: the group, who invited, members, how long the link
 * lasts, what members share, my display name (the account's, D3), then 가입하기 or 거절. After joining, every alarm of the
 * group starts off and I turn on the ones I want (참여할 알람 고르기). The token is held in memory only ([InviteTokens]).
 * [onDeclined]: 거절 — the shell closes the screen and says so (this screen's scope goes with it).
 */
@Composable
fun InviteScreen(ref: String, onClose: () -> Unit, onDeclined: () -> Unit, onStartAccount: () -> Unit, onJoined: (String) -> Unit) {
    val ports = LocalPlatformPorts.current
    val token = remember(ref) { InviteTokens.token(ref) }
    val account = ports.account.account.collectAsStateWithLifecycle().value
    var joined by rememberSaveable { mutableStateOf<String?>(null) }
    var joinedName by rememberSaveable { mutableStateOf("") }
    var joinedColor by rememberSaveable { mutableStateOf<Int?>(null) }
    val title = stringResource(Res.string.inv_title)
    val bottom = WindowInsets.ime.union(WindowInsets.navigationBars).asPaddingValues(LocalDensity.current).calculateBottomPadding()
    Column(Modifier.fillMaxSize()) {
        val joinedId = joined
        SubBar(if (joinedId != null) stringResource(Res.string.inv_chooseTitle) else title, onBack = { if (joinedId != null) onJoined(joinedId) else onClose() },
            navIcon = LarmuIcons.close, navLabel = stringResource(Res.string.a11y_close))
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = Dimens.gutter, end = Dimens.gutter, bottom = bottom + 32.dp)) {
            when {
                joinedId != null -> Choose(joinedId, joinedName, joinedColor) { onJoined(joinedId) }
                token == null -> Message(stringResource(Res.string.app_inv_reopen), onClose)
                account == null -> SignedOut(onStartAccount)
                else -> Preview(ref, token, account.displayName, onClose, onDeclined) { g -> InviteTokens.forget(ref); joinedName = g.name; joinedColor = g.color; joined = g.id }
            }
        }
    }
}

@Composable
private fun Message(text: String, onClose: () -> Unit) {
    AppText(text, Modifier.padding(top = 24.dp), style = LocalAppTypography.current.bodyS, color = LocalLiveColors.current.ink2)
    LarmuButton(stringResource(Res.string.common_ok), onClose, Modifier.padding(top = 20.dp).fillMaxWidth(), kind = ButtonKind.GLASS, size = ButtonSize.LARGE)
}

@Composable
private fun SignedOut(onStartAccount: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        GroupOrb(0, "", 104.dp)
        AppText(stringResource(Res.string.inv_signedOut), Modifier.padding(top = 20.dp), style = LocalAppTypography.current.bodyS, color = LocalLiveColors.current.ink2, textAlign = TextAlign.Center)
        LarmuButton(stringResource(Res.string.inv_loginJoin), onStartAccount, Modifier.padding(top = 24.dp).fillMaxWidth(), size = ButtonSize.LARGE)
        SignInPolicyLinks(Modifier.padding(top = 12.dp))
    }
}

private sealed interface PreviewLoad {
    data object Loading : PreviewLoad
    data class Ready(val preview: InvitePreview) : PreviewLoad
    data class Refused(val text: StringResource) : PreviewLoad
}

@Composable
private fun Preview(ref: String, token: String, accountName: String, onClose: () -> Unit, onDeclined: () -> Unit, onJoined: (GroupSummary) -> Unit) {
    val ports = LocalPlatformPorts.current
    val guard = LocalOnlineGuard.current
    val clock = LocalAppClock.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val resources = rememberResourceEnvironment()
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    var load by remember(token) { mutableStateOf<PreviewLoad>(PreviewLoad.Loading) }
    var name by rememberSaveable(ref) { mutableStateOf(accountName) }
    var limit by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(token) {
        load = when (val r = ports.groups.previewInvite(token)) {
            is GroupResult.Ok -> if (r.value.alreadyMember) PreviewLoad.Refused(Res.string.inv_already) else PreviewLoad.Ready(r.value)
            is GroupResult.InviteRefused -> PreviewLoad.Refused(r.reason.text)
            GroupResult.NeedsConnection -> PreviewLoad.Refused(Res.string.offline_write)
            else -> PreviewLoad.Refused(Res.string.app_editor_saveFailed)
        }
    }
    when (val l = load) {
        PreviewLoad.Loading -> Unit
        is PreviewLoad.Refused -> Message(stringResource(l.text), onClose)
        is PreviewLoad.Ready -> {
            val p = l.preview
            val days = ((p.expiresAt - clock.now()).inWholeHours + 23) / 24
            Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                GroupOrb(p.orb, p.groupName, 104.dp) // the server's colour (S1-d8); an older server's preview has none, no group ID either (docs/worklog.md)
                AppText(p.groupName, Modifier.padding(top = 14.dp).semantics { heading() }, style = type.titleM, textAlign = TextAlign.Center)
                // Who invited, then the size and expiry: two lines, no dot (copy-diet 3 B).
                p.inviterName?.let { AppText(LarmuText.app_inv_by(name = it).resolve(), style = type.bodyS, color = live.ink2, textAlign = TextAlign.Center) }
                AppText(LarmuText.inv_metaAnon(n = p.memberCount, d = days).resolve(), style = type.bodyS, color = live.ink2, textAlign = TextAlign.Center)
            }
            Card(Modifier.padding(top = Dimens.section)) {
                CardTitle(stringResource(Res.string.inv_shared))
                Rules(listOf(Res.string.app_inv_shared1, Res.string.inv_shared2, Res.string.app_inv_shared3, Res.string.app_inv_shared4).map { stringResource(it) })
            }
            // How many, never which: titles, times and days stay with the group's members (PRD 5.3, S1-d8).
            p.alarmsShown?.let { n ->
                SectionTitle(LarmuText.inv_alarmsN(n = n).resolve(), stringResource(Res.string.inv_noRingYet), Modifier.padding(top = Dimens.section))
            }
            LarmuTextField(name, { name = it }, stringResource(Res.string.inv_display), Modifier.padding(top = Dimens.section), placeholder = stringResource(Res.string.inv_displayPh), maxLength = 20)
            AppText(stringResource(Res.string.gn_displayHint), Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp), style = type.label, color = live.ink2)
            LarmuButton(stringResource(Res.string.inv_join), {
                if (busy || !guard.requireOnline()) return@LarmuButton
                if (name.isBlank()) { scope.launch { snackbar.show(UiText.of(Res.string.inv_needName).load(resources)) }; return@LarmuButton }
                busy = true
                scope.launch {
                    when (val r = ports.groups.acceptInvite(token, name.trim())) {
                        is GroupResult.Ok -> onJoined(r.value)
                        GroupResult.GroupLimit -> limit = true
                        is GroupResult.InviteRefused -> load = PreviewLoad.Refused(r.reason.text)
                        GroupResult.NeedsConnection -> snackbar.show(UiText.of(Res.string.offline_write).load(resources))
                        else -> snackbar.show(UiText.of(Res.string.app_editor_saveFailed).load(resources))
                    }
                    busy = false
                }
            }, Modifier.padding(top = Dimens.section).fillMaxWidth(), size = ButtonSize.LARGE, enabled = !busy)
            LarmuButton(stringResource(Res.string.inv_decline), { InviteTokens.forget(ref); onDeclined() },
                Modifier.padding(top = 6.dp).fillMaxWidth(), kind = ButtonKind.TEXT)
        }
    }
    LarmuDialog(
        visible = limit,
        onDismissRequest = { limit = false },
        title = stringResource(Res.string.lim_grpTitle),
        icon = { Icon(LarmuIcons.alert, contentDescription = null) },
        text = { DialogText(stringResource(Res.string.lim_grpBody)) },
        confirm = DialogAction(stringResource(Res.string.common_ok), { limit = false }),
    )
}

/** 참여할 알람 고르기: every alarm of the group starts off; the switches join here (A4). Alarms arrive with the sync (I3). */
@Composable
private fun Choose(groupId: String, groupName: String, color: Int?, onDone: () -> Unit) {
    val ports = LocalPlatformPorts.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val resources = rememberResourceEnvironment()
    val type = LocalAppTypography.current
    val format = rememberTimeFormat()
    val join = stringResource(Res.string.sw_join)
    val alarms = ports.alarms.alarms.collectAsStateWithLifecycle().value.orEmpty().filter { it.group?.id == groupId }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        GroupOrb(color, groupId, 72.dp)
        AppText(LarmuText.inv_joined(name = groupName).resolve(), Modifier.padding(top = 14.dp).semantics { heading() }, style = type.titleM, textAlign = TextAlign.Center)
    }
    if (alarms.isNotEmpty()) {
        GlassList(Modifier.padding(top = Dimens.section)) {
            alarms.forEachIndexed { i, a ->
                if (i > 0) Divider()
                Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 18.dp, end = 16.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        // css `.t1`: the row's thin numerals, then the name (as 그룹 and 초대's alarm rows).
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            BigTime(a.time, Numeral.ROW, format = format)
                            AppText(a.title, style = type.body.copy(fontWeight = FontWeight(550)))
                        }
                        MetaRow { MetaText(daysText(a.weekdays)); MetaText(stringResource(if (a.participating) Res.string.inv_willRing else Res.string.inv_wontRing)) }
                    }
                    LarmuSwitch(a.participating, { on ->
                        scope.launch {
                            if (ports.participation.setParticipating(a.id, on) == ParticipationResult.NeedsConnection) {
                                snackbar.show(UiText.of(Res.string.offline_write).load(resources))
                            }
                        }
                    }, contentDescription = a.title + " " + join)
                }
            }
        }
    }
    Row(Modifier.padding(top = Dimens.section)) {
        LarmuButton(stringResource(Res.string.common_done), onDone, Modifier.fillMaxWidth(), size = ButtonSize.LARGE)
    }
}

private val InviteRefusal.text: StringResource get() = when (this) {
    InviteRefusal.NOT_FOUND -> Res.string.inv_notFound
    InviteRefusal.GONE -> Res.string.inv_gone
    InviteRefusal.FULL -> Res.string.inv_full
    InviteRefusal.ALREADY_MEMBER -> Res.string.inv_already
}
