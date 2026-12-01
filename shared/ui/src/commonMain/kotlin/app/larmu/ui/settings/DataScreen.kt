package app.larmu.ui.settings

import app.larmu.ui.resources.app_data_reauthCounts
import app.larmu.ui.resources.app_data_serverReauth
import app.larmu.ui.resources.app_data_serverReauthBtn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.larmu.ui.app.LocalAppClock
import app.larmu.ui.app.LocalOnlineGuard
import app.larmu.ui.app.LocalSnackbar
import app.larmu.ui.components.ApplyStatus
import app.larmu.ui.components.ApplyStatusIcon
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.ButtonSize
import app.larmu.ui.components.DialogAction
import app.larmu.ui.components.DialogText
import app.larmu.ui.components.LarmuBottomSheet
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.LarmuDialog
import app.larmu.ui.components.SheetActions
import app.larmu.ui.components.SheetText
import app.larmu.ui.components.SheetTitle
import app.larmu.ui.components.SubBar
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.groups.GroupOrb
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.platform.AccountDataSummary
import app.larmu.ui.platform.ExportResult
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.platform.LocalSummary
import app.larmu.ui.platform.RightsResult
import app.larmu.ui.resources.app_exp_notSaved
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_exp_failed
import app.larmu.ui.resources.app_exp_ready
import app.larmu.ui.resources.app_exp_preparing
import app.larmu.ui.resources.app_data_exc1
import app.larmu.ui.resources.app_data_inc1
import app.larmu.ui.resources.a11y_back
import app.larmu.ui.resources.app_editor_saveFailed
import app.larmu.ui.resources.common_cancel
import app.larmu.ui.resources.data_delete
import app.larmu.ui.resources.data_deleteAccount
import app.larmu.ui.resources.data_deleteAccountSub
import app.larmu.ui.resources.data_deleteLocal
import app.larmu.ui.resources.data_deleteLocalSub
import app.larmu.ui.resources.data_export
import app.larmu.ui.resources.data_exportBtn
import app.larmu.ui.resources.data_exportLocalBtn
import app.larmu.ui.resources.data_exported
import app.larmu.ui.resources.data_exportedLocal
import app.larmu.ui.resources.data_inc2
import app.larmu.ui.resources.data_local
import app.larmu.ui.resources.data_retention
import app.larmu.ui.resources.data_server
import app.larmu.ui.resources.data_title
import app.larmu.ui.resources.dl_body
import app.larmu.ui.resources.dl_confirm
import app.larmu.ui.resources.dl_title
import app.larmu.ui.resources.dl_toast
import app.larmu.ui.resources.exp_again
import app.larmu.ui.resources.exp_expired
import app.larmu.ui.resources.exp_readyLocal
import app.larmu.ui.resources.exp_reauth
import app.larmu.ui.resources.exp_retry
import app.larmu.ui.resources.offline_login
import app.larmu.ui.resources.reauth_acct
import app.larmu.ui.resources.reauth_body
import app.larmu.ui.resources.reauth_bodyExport
import app.larmu.ui.resources.reauth_busy
import app.larmu.ui.resources.reauth_title
import app.larmu.ui.text.UiText
import app.larmu.ui.text.load
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.together.Card
import app.larmu.ui.together.CardTitle
import app.larmu.ui.together.Divider
import app.larmu.ui.together.GlassList
import app.larmu.ui.together.ListRow
import app.larmu.ui.together.Rules
import app.larmu.ui.together.SectionTitle
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.rememberResourceEnvironment
import org.jetbrains.compose.resources.stringResource

/** Where an export stands (design `exportStatus`). */
enum class ExportPhase { PREPARING, READY, NOT_SAVED, READY_LOCAL, FAILED, EXPIRED }

/**
 * 내 데이터 (design/final `data`, A8, PRD 7.2): what is on this device (never sent) and, signed in, what the account holds;
 * 내 정보 내보내기 — signed out this device's data saved as a file without the server, signed in after a recent Google sign-in
 * (D8) the server's file, its link good for 15 minutes (다시 받기 while it lasts, then 다시 인증); 이 기기 데이터 삭제 and, signed in,
 * 계정 삭제 ([onDeleteAccount]).
 */
@Composable
fun DataScreen(onBack: () -> Unit, onDeleteAccount: () -> Unit) {
    val ports = LocalPlatformPorts.current
    val clock = LocalAppClock.current
    val guard = LocalOnlineGuard.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val resources = rememberResourceEnvironment()
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    val signedIn = ports.account.account.collectAsStateWithLifecycle().value != null
    var local by remember { mutableStateOf<LocalSummary?>(null) }
    var server by remember { mutableStateOf<AccountDataSummary?>(null) }
    var phase by rememberSaveable { mutableStateOf<ExportPhase?>(null) }
    var expiresAt by rememberSaveable { mutableStateOf<Long?>(null) }
    var reauthFor by rememberSaveable { mutableStateOf(false) }
    var reauthCounts by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var reads by remember { mutableStateOf(0) }
    LaunchedEffect(signedIn, reads) {
        local = ports.rights.localSummary()
        server = if (signedIn) ports.rights.accountSummary() else null
    }
    val say: (UiText) -> Unit = { text -> scope.launch { snackbar.show(text.load(resources)) } }
    suspend fun took(r: ExportResult) {
        when (r) {
            is ExportResult.Ready -> { phase = ExportPhase.READY; expiresAt = r.expiresAt.toEpochMilliseconds(); say(UiText.of(Res.string.data_exported)) }
            is ExportResult.Unsaved -> { phase = ExportPhase.NOT_SAVED; expiresAt = r.expiresAt.toEpochMilliseconds() }
            is ExportResult.Not -> when (r.why) {
                RightsResult.NeedsReauth -> { phase = null; reauthFor = true }
                RightsResult.Expired -> phase = ExportPhase.EXPIRED
                else -> phase = ExportPhase.FAILED
            }
        }
    }
    val exportNow: () -> Unit = {
        phase = ExportPhase.PREPARING
        scope.launch { took(ports.rights.export()) }
    }
    val bottom = WindowInsets.navigationBars.asPaddingValues(LocalDensity.current).calculateBottomPadding()
    Column(Modifier.fillMaxSize()) {
        SubBar(stringResource(Res.string.data_title), onBack = onBack, navIcon = LarmuIcons.back, navLabel = stringResource(Res.string.a11y_back))
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = Dimens.gutter, end = Dimens.gutter, bottom = bottom + 32.dp)) {
            Card(Modifier.padding(top = 8.dp)) {
                TitleRow(LarmuIcons.phone, stringResource(Res.string.data_local))
                local?.let { AppText(LarmuText.data_localBody(a = it.alarms, h = it.history).resolve(), style = type.label, color = live.ink2) }
            }
            // 시안의 계정(서버) 카드: the counts need a recent sign-in (D8, `GET /account/data`), so before it the card says so and offers it.
            if (signedIn) Card(Modifier.padding(top = 12.dp)) {
                TitleRow(LarmuIcons.globe, stringResource(Res.string.data_server))
                val s = server
                if (s != null) AppText(LarmuText.data_serverBody(a = s.alarms, g = s.groups, d = s.devices, h = s.history).resolve(), style = type.label, color = live.ink2)
                else {
                    AppText(stringResource(Res.string.app_data_serverReauth), style = type.label, color = live.ink2)
                    LarmuButton(stringResource(Res.string.app_data_serverReauthBtn), { if (guard.requireOnline()) reauthCounts = true }, Modifier.padding(top = 10.dp),
                        kind = ButtonKind.GLASS, size = ButtonSize.SMALL)
                }
            }
            // copy-diet 4: what the file holds and how long data is kept, behind the section's info button.
            SectionTitle(stringResource(Res.string.data_export), modifier = Modifier.padding(top = Dimens.section),
                help = listOf(Res.string.app_data_inc1, Res.string.data_inc2, Res.string.app_data_exc1, Res.string.data_retention).map { stringResource(it) })
            Card {
                val expired = (phase == ExportPhase.READY || phase == ExportPhase.NOT_SAVED) && (expiresAt ?: 0) <= clock.now().toEpochMilliseconds()
                ExportLine(if (expired) ExportPhase.EXPIRED else phase,
                    onAgain = {
                        if (expiresAt?.let { it <= clock.now().toEpochMilliseconds() } != false) { phase = ExportPhase.EXPIRED; reauthFor = true }
                        else if (guard.requireOnline()) scope.launch { took(ports.rights.exportAgain()) }
                    },
                    onRetry = { reauthFor = true })
                LarmuButton(stringResource(if (signedIn) Res.string.data_exportBtn else Res.string.data_exportLocalBtn), {
                    if (signedIn) { if (guard.requireOnline()) reauthFor = true }
                    else scope.launch {
                        val ok = ports.rights.exportLocal()
                        phase = if (ok) ExportPhase.READY_LOCAL else ExportPhase.FAILED
                        if (ok) say(UiText.of(Res.string.data_exportedLocal))
                    }
                }, Modifier.padding(top = if (phase != null) 14.dp else 0.dp).fillMaxWidth(), icon = LarmuIcons.download, enabled = phase != ExportPhase.PREPARING)
            }
            SectionTitle(stringResource(Res.string.data_delete), modifier = Modifier.padding(top = Dimens.section))
            GlassList {
                ListRow(stringResource(Res.string.data_deleteLocal), stringResource(Res.string.data_deleteLocalSub), onClick = { deleting = true },
                    leading = { Icon(LarmuIcons.trash, contentDescription = null, size = 22.dp) })
                if (signedIn) {
                    Divider()
                    ListRow(stringResource(Res.string.data_deleteAccount), stringResource(Res.string.data_deleteAccountSub), onClick = onDeleteAccount,
                        leading = { Icon(LarmuIcons.alert, contentDescription = null, size = 22.dp) })
                }
            }
        }
    }
    // The account's counts need the same recent sign-in (D8, `GET /account/data`): read again once it is there (I1 review 6).
    ReauthSheet(reauthFor, export = true, onClose = { reauthFor = false }) { reauthFor = false; reads++; exportNow() }
    ReauthSheet(reauthCounts, export = false, onClose = { reauthCounts = false }, body = stringResource(Res.string.app_data_reauthCounts)) { reauthCounts = false; reads++ }
    LarmuDialog(
        visible = deleting,
        onDismissRequest = { deleting = false },
        title = stringResource(Res.string.dl_title),
        icon = { Icon(LarmuIcons.trash, contentDescription = null) },
        text = { DialogText(stringResource(Res.string.dl_body)) },
        confirm = DialogAction(stringResource(Res.string.dl_confirm), {
            deleting = false
            scope.launch {
                val ok = ports.rights.deleteLocal()
                reads++
                say(UiText.of(if (ok) Res.string.dl_toast else Res.string.app_editor_saveFailed))
            }
        }, destructive = true),
        dismiss = DialogAction(stringResource(Res.string.common_cancel), { deleting = false }),
    )
}

@Composable
private fun TitleRow(icon: app.larmu.ui.icons.LarmuIcon, title: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, size = 22.dp)
        CardTitle(title)
    }
}

/** css `.export-state`: where the export stands, with 다시 받기 / 다시 시도 / 다시 인증. */
@Composable
private fun ExportLine(phase: ExportPhase?, onAgain: () -> Unit, onRetry: () -> Unit) {
    phase ?: return
    val (status, text) = when (phase) {
        ExportPhase.PREPARING -> ApplyStatus.SAVED to Res.string.app_exp_preparing
        ExportPhase.READY -> ApplyStatus.APPLIED to Res.string.app_exp_ready
        ExportPhase.NOT_SAVED -> ApplyStatus.QUEUED to Res.string.app_exp_notSaved
        ExportPhase.READY_LOCAL -> ApplyStatus.APPLIED to Res.string.exp_readyLocal
        ExportPhase.FAILED -> ApplyStatus.FAILED to Res.string.app_exp_failed
        ExportPhase.EXPIRED -> ApplyStatus.QUEUED to Res.string.exp_expired
    }
    Row(Modifier.padding(top = 12.dp).fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ApplyStatusIcon(status, label = null)
        AppText(stringResource(text), Modifier.weight(1f), style = LocalAppTypography.current.label)
        when (phase) {
            ExportPhase.READY, ExportPhase.NOT_SAVED -> LarmuButton(stringResource(Res.string.exp_again), onAgain, kind = ButtonKind.TEXT, size = ButtonSize.SMALL)
            ExportPhase.FAILED -> LarmuButton(stringResource(Res.string.exp_retry), onRetry, kind = ButtonKind.TEXT, size = ButtonSize.SMALL)
            ExportPhase.EXPIRED -> LarmuButton(stringResource(Res.string.exp_reauth), onRetry, kind = ButtonKind.TEXT, size = ButtonSize.SMALL)
            else -> Unit
        }
    }
}

/**
 * design `SH.reauth` (D8): a recent Google sign-in before the export or the deletion. The account button runs it (online);
 * the platform's Google picker is the real one (the design's account row stands for it). [onDone]: confirmed.
 */
@Composable
internal fun ReauthSheet(visible: Boolean, export: Boolean, onClose: () -> Unit, body: String? = null, onDone: () -> Unit) {
    val ports = LocalPlatformPorts.current
    val guard = LocalOnlineGuard.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val resources = rememberResourceEnvironment()
    val account = ports.account.account.collectAsStateWithLifecycle().value
    var busy by remember { mutableStateOf(false) }
    val title = stringResource(Res.string.reauth_title)
    val offline = stringResource(Res.string.offline_login)
    LarmuBottomSheet(visible, onClose, title) {
        SheetTitle(title)
        SheetText(body ?: stringResource(if (export) Res.string.reauth_bodyExport else Res.string.reauth_body))
        GlassList {
            ListRow(stringResource(if (busy) Res.string.reauth_busy else Res.string.reauth_acct), account?.displayName, onClick = {
                if (busy || !guard.requireOnline(offline)) return@ListRow
                busy = true
                scope.launch {
                    when (ports.rights.reauthenticate()) {
                        RightsResult.Done -> onDone()
                        RightsResult.Cancelled -> Unit
                        RightsResult.NeedsConnection -> snackbar.show(offline)
                        else -> snackbar.show(UiText.of(Res.string.app_editor_saveFailed).load(resources))
                    }
                    busy = false
                }
            }, leading = { GroupOrb(0, account?.accountId.orEmpty(), 36.dp, text = account?.initial) })
        }
        SheetActions { LarmuButton(stringResource(Res.string.common_cancel), onClose, Modifier.fillMaxWidth(), kind = ButtonKind.TEXT, enabled = !busy) }
    }
}

