package app.larmu.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.larmu.shared.protocol.PairingLink
import app.larmu.ui.together.SignInPolicyLinks
import app.larmu.ui.app.LocalAppClock
import app.larmu.ui.app.LocalOnlineGuard
import app.larmu.ui.app.LocalSnackbar
import app.larmu.ui.app.LocalWallClock
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.ButtonSize
import app.larmu.ui.components.DialogAction
import app.larmu.ui.components.DialogText
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.LarmuDialog
import app.larmu.ui.components.LarmuSwitch
import app.larmu.ui.components.SubBar
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.format.rememberTimeFormat
import app.larmu.ui.glass.glass
import app.larmu.ui.glass.rememberColor
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.nav.PairingTokens
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.platform.PcApproval
import app.larmu.ui.platform.PcLookup
import app.larmu.ui.platform.PcRequest
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.a11y_close
import app.larmu.ui.resources.app_pc_alarms
import app.larmu.ui.resources.app_pc_approve
import app.larmu.ui.resources.app_pc_camera
import app.larmu.ui.resources.app_pc_decline
import app.larmu.ui.resources.app_pc_declined
import app.larmu.ui.resources.app_pc_done
import app.larmu.ui.resources.app_pc_entry
import app.larmu.ui.resources.app_pc_expired
import app.larmu.ui.resources.app_pc_failed
import app.larmu.ui.resources.app_pc_inUse
import app.larmu.ui.resources.app_pc_limitBody
import app.larmu.ui.resources.app_pc_mismatch
import app.larmu.ui.resources.app_pc_noAlarms
import app.larmu.ui.resources.app_pc_notFound
import app.larmu.ui.resources.app_pc_otherNetwork
import app.larmu.ui.resources.app_pc_pick
import app.larmu.ui.resources.app_pc_scanAgain
import app.larmu.ui.resources.app_pc_scanHint
import app.larmu.ui.resources.app_pc_signIn
import app.larmu.ui.resources.app_pc_signedOut
import app.larmu.ui.resources.app_pc_title
import app.larmu.ui.resources.app_pc_unnamed
import app.larmu.ui.resources.app_pc_webDone
import app.larmu.ui.resources.app_pc_webTitle
import app.larmu.ui.resources.app_pc_webUnnamed
import app.larmu.ui.resources.common_cancel
import app.larmu.ui.resources.common_ok
import app.larmu.ui.resources.offline_write
import app.larmu.ui.text.UiText
import app.larmu.ui.text.load
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.Dimens
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.rememberResourceEnvironment
import org.jetbrains.compose.resources.stringResource

/**
 * 웹이나 PC에서 로그인 (M10 QR sign-in, docs/m10-linux-plan.md 5.1, U12/U13; web-qr 2026-12-09): [ref] null is the camera — a QR
 * that is a pairing link goes on as [onScanned] with its token held in [PairingTokens]; [ref] set (scanned, or a
 * `https://larmu.app/pair#…` link) is the approval: who asks (PC name, OS, when), “다른 네트워크에서 요청했어요” when it asked
 * from another network, the number on the screen to pick among three (U12, no approval without it), “이 PC에서도 알람 받기”,
 * then 로그인 허용 or 거절. At the plan's alarm devices it offers to sign in without alarms. A web browser asks the same way
 * (“이 브라우저에 로그인할까요?”, its name, no OS line) and never receives alarms: no switch, approved without them. [onDone]
 * closes with what happened; [onScanAgain] back to the camera.
 */
@Composable
fun PcSignInScreen(ref: String?, onClose: () -> Unit, onStartAccount: () -> Unit, onScanned: (String) -> Unit, onScanAgain: () -> Unit, onDone: (UiText) -> Unit) {
    val ports = LocalPlatformPorts.current
    val account = ports.account.account.collectAsStateWithLifecycle().value
    val bottom = WindowInsets.navigationBars.asPaddingValues(LocalDensity.current).calculateBottomPadding()
    Column(Modifier.fillMaxSize()) {
        SubBar(stringResource(Res.string.app_pc_entry), onBack = onClose, navIcon = LarmuIcons.close, navLabel = stringResource(Res.string.a11y_close))
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = Dimens.gutter, end = Dimens.gutter, bottom = bottom + 32.dp)) {
            when {
                account == null -> {
                    Message(Res.string.app_pc_signedOut)
                    LarmuButton(stringResource(Res.string.app_pc_signIn), onStartAccount, Modifier.padding(top = 20.dp).fillMaxWidth(), size = ButtonSize.LARGE)
                    SignInPolicyLinks(Modifier.padding(top = 12.dp))
                }
                ref == null -> Camera(onScanned)
                else -> {
                    val token = remember(ref) { PairingTokens.token(ref) }
                    // A reference restored after the process ended finds no token: the QR is gone with it (2 minutes anyway).
                    if (token == null) Ended(Res.string.app_pc_expired, onScanAgain, onClose)
                    else Approval(ref, token, onScanAgain, onClose, onDone)
                }
            }
        }
    }
}

@Composable
private fun Camera(onScanned: (String) -> Unit) {
    val ports = LocalPlatformPorts.current
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    var foreign by remember { mutableStateOf(false) }
    var taken by remember { mutableStateOf(false) }
    if (!ports.qrScan.available) {
        Message(Res.string.app_pc_camera)
        return
    }
    val shape = RoundedCornerShape(Dimens.radiusCard)
    Box(Modifier.padding(top = 8.dp).fillMaxWidth().aspectRatio(1f).clip(shape).glass(Dimens.backdrop.glass, shape), contentAlignment = Alignment.Center) {
        ports.qrScan.Scanner(Modifier.fillMaxSize(), onText = { text ->
            val token = PairingLink.tokenOf(text)
            when {
                taken -> Unit
                token == null -> foreign = true
                else -> { taken = true; onScanned(PairingTokens.hold(token)) }
            }
        }) {
            AppText(stringResource(Res.string.app_pc_camera), Modifier.padding(24.dp), style = type.bodyS, color = live.ink2, textAlign = TextAlign.Center)
        }
    }
    AppText(stringResource(if (foreign) Res.string.app_pc_notFound else Res.string.app_pc_scanHint), Modifier.padding(top = 14.dp).fillMaxWidth(),
        style = type.bodyS, color = live.ink2, textAlign = TextAlign.Center)
    if (foreign) AppText(stringResource(Res.string.app_pc_scanHint), Modifier.fillMaxWidth(), style = type.bodyS, color = live.ink2, textAlign = TextAlign.Center)
}

private sealed interface Stage {
    data object Loading : Stage
    data class Ready(val request: PcRequest) : Stage
    data class Over(val text: StringResource, val again: Boolean) : Stage
}

@Composable
private fun Approval(ref: String, token: String, onScanAgain: () -> Unit, onClose: () -> Unit, onDone: (UiText) -> Unit) {
    val ports = LocalPlatformPorts.current
    val guard = LocalOnlineGuard.current
    val clock = LocalAppClock.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val resources = rememberResourceEnvironment()
    var stage by remember(token) { mutableStateOf<Stage>(Stage.Loading) }
    var code by rememberSaveable(ref) { mutableStateOf<String?>(null) }
    var alarms by rememberSaveable(ref) { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var limit by remember { mutableStateOf(false) }
    val deviceLimit = ports.devices.devices.collectAsStateWithLifecycle().value?.limit ?: 3
    LaunchedEffect(token) {
        stage = when (val r = ports.pairing.preview(token)) {
            is PcLookup.Found -> Stage.Ready(r.request)
            PcLookup.NotFound -> Stage.Over(Res.string.app_pc_notFound, again = true)
            PcLookup.Expired -> Stage.Over(Res.string.app_pc_expired, again = true)
            PcLookup.InUse -> Stage.Over(Res.string.app_pc_inUse, again = true)
            PcLookup.SignedOut -> Stage.Over(Res.string.app_pc_signedOut, again = false)
            PcLookup.NeedsConnection -> Stage.Over(Res.string.offline_write, again = true)
            PcLookup.Failed -> Stage.Over(Res.string.app_pc_failed, again = true)
        }
    }
    fun finish(text: UiText) { PairingTokens.forget(ref); onDone(text) }
    fun approve(withAlarms: Boolean) {
        val chosen = code ?: return
        if (busy || !guard.requireOnline()) return
        busy = true
        scope.launch {
            val browser = (stage as? Stage.Ready)?.request?.browser == true
            when (ports.pairing.approve(token, chosen, withAlarms && !browser)) {
                PcApproval.Done -> finish(UiText.of(if (browser) Res.string.app_pc_webDone else Res.string.app_pc_done))
                PcApproval.LimitReached -> limit = true
                PcApproval.CodeMismatch -> stage = Stage.Over(Res.string.app_pc_mismatch, again = true)
                PcApproval.Expired -> stage = Stage.Over(Res.string.app_pc_expired, again = true)
                PcApproval.InUse -> stage = Stage.Over(Res.string.app_pc_inUse, again = true)
                PcApproval.NeedsConnection -> snackbar.show(UiText.of(Res.string.offline_write).load(resources))
                PcApproval.Failed -> snackbar.show(UiText.of(Res.string.app_pc_failed).load(resources))
            }
            busy = false
        }
    }
    when (val s = stage) {
        Stage.Loading -> Unit
        is Stage.Over -> Ended(s.text, if (s.again) { { PairingTokens.forget(ref); onScanAgain() } } else null, onClose)
        is Stage.Ready -> {
            val request = s.request
            // The request's two minutes, as the server set them: past them the screen says so instead of an approval that would fail.
            LaunchedEffect(request.expiresAt) {
                delay((request.expiresAt - clock.now()).inWholeMilliseconds.coerceAtLeast(0))
                limit = false // its offer (sign in without alarms) is gone with it (Q2 review 4)
                stage = Stage.Over(Res.string.app_pc_expired, again = true)
            }
            Request(request, code, { code = it }, alarms, { alarms = it }, busy, onApprove = { approve(alarms) }, onDecline = {
                ports.pairing.decline(request.pairingId)
                finish(UiText.of(Res.string.app_pc_declined))
            })
        }
    }
    LarmuDialog(
        visible = limit,
        onDismissRequest = { limit = false },
        title = LarmuText.lim_devTitle(n = deviceLimit).resolve(),
        icon = { Icon(LarmuIcons.alert, contentDescription = null) },
        text = { DialogText(stringResource(Res.string.app_pc_limitBody)) },
        confirm = DialogAction(stringResource(Res.string.app_pc_noAlarms), { limit = false; alarms = false; approve(false) }),
        dismiss = DialogAction(stringResource(Res.string.common_cancel), { limit = false }),
    )
}

@Composable
private fun Request(
    request: PcRequest, code: String?, onCode: (String) -> Unit, alarms: Boolean, onAlarms: (Boolean) -> Unit, busy: Boolean,
    onApprove: () -> Unit, onDecline: () -> Unit,
) {
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    val c = LocalAppColors.current
    val format = rememberTimeFormat()
    val zone = LocalWallClock.current.value.zone
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(if (request.browser) LarmuIcons.globe else LarmuIcons.desktop, contentDescription = null, size = 44.dp)
        AppText(stringResource(if (request.browser) Res.string.app_pc_webTitle else Res.string.app_pc_title), Modifier.padding(top = 14.dp).semantics { heading() },
            style = type.titleM, textAlign = TextAlign.Center)
        // The PC's (browser's) own name and OS are what it sent (user input of that PC): shown as text, never formatted.
        AppText(request.name ?: stringResource(if (request.browser) Res.string.app_pc_webUnnamed else Res.string.app_pc_unnamed), Modifier.padding(top = 10.dp),
            style = type.body.copy(fontWeight = FontWeight(600)), textAlign = TextAlign.Center)
        request.os?.let { AppText(it, style = type.bodyS, color = live.ink2, textAlign = TextAlign.Center) }
        AppText(LarmuText.app_pc_requested(time = format.text(request.requestedAt.toLocalDateTime(zone).time)).resolve(), style = type.bodyS, color = live.ink2,
            textAlign = TextAlign.Center)
    }
    if (request.otherNetwork) {
        Row(Modifier.padding(top = 16.dp).fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(LarmuIcons.alert, contentDescription = null, size = 18.dp, tint = rememberColor(c.warn))
            AppText(stringResource(Res.string.app_pc_otherNetwork), Modifier.padding(start = 8.dp), style = type.bodyS.copy(fontWeight = FontWeight(600)))
        }
    }
    AppText(stringResource(Res.string.app_pc_pick), Modifier.padding(top = Dimens.section, start = 4.dp, bottom = 10.dp), style = type.body.copy(fontWeight = FontWeight(600)))
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        request.codes.forEach { n -> CodeTile(n, n == code, Modifier.weight(1f)) { onCode(n) } }
    }
    // A browser never receives alarms (FR-029): no switch for it.
    if (!request.browser) {
        val shape = RoundedCornerShape(Dimens.radiusCard)
        Row(Modifier.padding(top = Dimens.section).fillMaxWidth().clip(shape).glass(Dimens.backdrop.glass, shape)
            .toggleable(alarms, role = Role.Switch, onValueChange = onAlarms).padding(start = 18.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            AppText(stringResource(Res.string.app_pc_alarms), Modifier.weight(1f), style = type.body)
            LarmuSwitch(alarms, null)
        }
    }
    LarmuButton(stringResource(Res.string.app_pc_approve), onApprove, Modifier.padding(top = Dimens.section).fillMaxWidth(), size = ButtonSize.LARGE,
        enabled = code != null && !busy)
    LarmuButton(stringResource(Res.string.app_pc_decline), onDecline, Modifier.padding(top = 6.dp).fillMaxWidth(), kind = ButtonKind.TEXT, enabled = !busy)
}

/** One of the three numbers: a large tile (not a badge), selected = accent. */
@Composable
private fun CodeTile(code: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalAppColors.current
    val shape = RoundedCornerShape(Dimens.radiusCard)
    val surface = if (selected) Modifier.glass(Dimens.backdrop.button, shape, fill = rememberColor(c.accent)) else Modifier.glass(Dimens.backdrop.button, shape)
    Box(modifier.height(76.dp).clip(shape).then(surface).selectable(selected, role = Role.RadioButton, onClick = onClick), contentAlignment = Alignment.Center) {
        AppText(code, style = LocalAppTypography.current.titleM.copy(fontWeight = FontWeight(300)),
            color = if (selected) rememberColor(c.onAccent) else LocalLiveColors.current.ink)
    }
}

@Composable
private fun Message(text: StringResource) {
    AppText(stringResource(text), Modifier.padding(top = 24.dp), style = LocalAppTypography.current.bodyS, color = LocalLiveColors.current.ink2)
}

@Composable
private fun Ended(text: StringResource, onScanAgain: (() -> Unit)?, onClose: () -> Unit) {
    Message(text)
    if (onScanAgain != null) LarmuButton(stringResource(Res.string.app_pc_scanAgain), onScanAgain, Modifier.padding(top = 20.dp).fillMaxWidth(), size = ButtonSize.LARGE)
    LarmuButton(stringResource(Res.string.common_ok), onClose, Modifier.padding(top = 8.dp).fillMaxWidth(), kind = ButtonKind.GLASS, size = ButtonSize.LARGE)
}
