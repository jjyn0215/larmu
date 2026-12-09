package app.larmu.ui.settings

import app.larmu.ui.resources.st_legend
import androidx.compose.ui.unit.sp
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.larmu.ui.app.LocalOnlineGuard
import app.larmu.ui.app.LocalSnackbar
import app.larmu.ui.app.LocalWallClock
import app.larmu.ui.components.ApplyStatus
import app.larmu.ui.components.ApplyStatusLine
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.ButtonSize
import app.larmu.ui.components.DialogAction
import app.larmu.ui.components.DialogText
import app.larmu.ui.components.GlassIconButton
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.LarmuDialog
import app.larmu.ui.components.LarmuSwitch
import app.larmu.ui.components.SubBar
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.components.HelpButton
import app.larmu.ui.format.agoText
import app.larmu.ui.format.dayUiText
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.platform.DeviceKind
import app.larmu.ui.platform.DeviceRow
import app.larmu.ui.platform.DeviceWrite
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_pc_entry
import app.larmu.ui.platform.PairingPort
import app.larmu.ui.resources.app_st_d_failed
import app.larmu.ui.resources.app_st_d_queued
import app.larmu.ui.resources.a11y_back
import app.larmu.ui.resources.app_editor_saveFailed
import app.larmu.ui.resources.common_cancel
import app.larmu.ui.resources.common_ok
import app.larmu.ui.resources.dev_countLabel
import app.larmu.ui.resources.dev_inactive90
import app.larmu.ui.resources.dev_localOnly
import app.larmu.ui.resources.dev_remove
import app.larmu.ui.resources.dev_removeTitle
import app.larmu.ui.resources.dev_offPending
import app.larmu.ui.resources.dev_offQueuedThis
import app.larmu.ui.resources.dev_readyThis
import app.larmu.ui.resources.dev_ringerOff
import app.larmu.ui.resources.dev_ringerOn
import app.larmu.ui.resources.dev_useThis
import app.larmu.ui.resources.dev_webNever
import app.larmu.ui.resources.lim_devRemoveBody
import app.larmu.ui.resources.offline_write
import app.larmu.ui.resources.set_devices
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
import kotlinx.coroutines.launch
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.rememberResourceEnvironment
import org.jetbrains.compose.resources.stringResource

/**
 * 기기 (design/final `devices`, A8, FR-004). Signed out: this installation only. Signed in: how many alarm devices of the
 * plan's limit receive (server `alarmDeviceLimit`, free 3); this device not receiving gets 이 기기에서 알람 받기 — or, at the
 * limit, why not and what to do (remove a device not used, or turn one off; an account already over it is told so,
 * `dev.overBody`, and keeps its devices: nothing is removed for the user); each device's receive switch (on online within the
 * limit — 422 says the same; off at once, queued offline); another device can be removed here (signed out there, confirmed
 * first; this device signs out from 설정 instead). Rows say only what is wrong (2026-12-02 devices cleanup): alarms not
 * scheduled or still on their way, an off not sent yet — nothing when all is well. Same-named phones (one phone with an
 * earlier installation, or two apps) also say since when each is on the account; browsers are assistants, not alarm devices —
 * their ringer can be turned off.
 * M10: 웹이나 PC에서 로그인 ([onPcSignIn]) where this device approves a PC's or a web browser's QR sign-in (web-qr).
 */
@Composable
fun DevicesScreen(onBack: () -> Unit, onPcSignIn: () -> Unit = {}) {
    val ports = LocalPlatformPorts.current
    val overview = ports.devices.devices.collectAsStateWithLifecycle().value
    LifecycleResumeEffect(ports.devices) {
        ports.devices.refresh()
        onPauseOrDispose { }
    }
    val guard = LocalOnlineGuard.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val resources = rememberResourceEnvironment()
    val type = LocalAppTypography.current
    val live = LocalLiveColors.current
    var limit by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    val bottom = WindowInsets.navigationBars.asPaddingValues(LocalDensity.current).calculateBottomPadding()
    val say: (UiText) -> Unit = { text -> scope.launch { snackbar.show(text.load(resources)) } }
    fun receive(d: DeviceRow, on: Boolean) {
        if (on && !guard.requireOnline()) return
        scope.launch {
            when (ports.devices.setReceiving(d.id, on)) {
                DeviceWrite.Done -> say(if (on) LarmuText.app_dev_onToast(name = d.name) else LarmuText.dev_offToast(name = d.name))
                DeviceWrite.Queued -> say(if (d.current) UiText.of(Res.string.dev_offQueuedThis) else LarmuText.dev_offQueuedOther(name = d.name))
                DeviceWrite.LimitReached -> limit = true
                DeviceWrite.NeedsConnection -> say(UiText.of(Res.string.offline_write))
                DeviceWrite.Failed -> say(UiText.of(Res.string.app_editor_saveFailed))
            }
        }
    }
    fun remove(d: DeviceRow) {
        removing = null
        if (!guard.requireOnline()) return
        scope.launch {
            when (ports.devices.remove(d.id)) {
                DeviceWrite.Done -> say(LarmuText.dev_removedToast(name = d.name))
                DeviceWrite.NeedsConnection -> say(UiText.of(Res.string.offline_write))
                else -> say(UiText.of(Res.string.app_editor_saveFailed))
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        SubBar(stringResource(Res.string.set_devices), onBack = onBack, navIcon = LarmuIcons.back, navLabel = stringResource(Res.string.a11y_back)) {
            // copy-diet 4: what a row's line means (only problems are shown) and the 90-day rule, on demand.
            if (overview?.signedIn == true) HelpButton(stringResource(Res.string.st_legend), listOf(stringResource(Res.string.dev_inactive90))) {
                listOf(ApplyStatus.QUEUED to Res.string.app_st_d_queued, ApplyStatus.FAILED to Res.string.app_st_d_failed).forEach { (status, line) ->
                    ApplyStatusLine(status, Modifier.padding(bottom = 8.dp), detail = stringResource(line))
                }
            }
        }
        val o = overview ?: return@Column
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = Dimens.gutter, end = Dimens.gutter, bottom = bottom + 32.dp)) {
            if (!o.signedIn) {
                GlassList(Modifier.padding(top = 8.dp)) { o.devices.forEach { d -> ListRow(LarmuText.app_dev_this(name = d.name).resolve(), d.os, leading = { KindIcon(d.kind) }) } }
                Hint(stringResource(Res.string.dev_localOnly))
                return@Column
            }
            Row(Modifier.padding(top = 8.dp, start = 4.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // css `.dev-count .big-n`: min(3.5rem, 72px), the thin numerals.
                val big = with(LocalDensity.current) { if (56.sp.toDp() > 72.dp) 72.dp.toSp() else 56.sp }
                AppText(o.active.toString(), style = type.titleM.copy(fontSize = big, lineHeight = big, fontWeight = FontWeight(200)))
                AppText("/ ${o.limit}", style = type.body, color = live.ink2)
                AppText(stringResource(Res.string.dev_countLabel), style = type.label, color = live.ink2)
            }
            val me = o.devices.firstOrNull { it.current }
            if (me != null && !me.receiving) {
                Card(Modifier.padding(top = Dimens.section)) {
                    if (o.active >= o.limit) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(LarmuIcons.alert, contentDescription = null, size = 22.dp)
                            CardTitle(LarmuText.lim_devTitle(n = o.limit).resolve())
                        }
                        // Already over the limit (a lower plan later): kept as it is, only new activations wait (FR-004).
                        AppText(if (o.active > o.limit) LarmuText.dev_overBody(n = o.active, max = o.limit).resolve() else stringResource(Res.string.lim_devRemoveBody),
                            style = type.label, color = live.ink2)
                        LarmuButton(stringResource(Res.string.dev_useThis), {}, Modifier.padding(top = 12.dp).fillMaxWidth(), enabled = false)
                    } else {
                        AppText(stringResource(Res.string.dev_readyThis), style = type.bodyS, color = live.ink2)
                        LarmuButton(stringResource(Res.string.dev_useThis), { receive(me, true) }, Modifier.padding(top = 12.dp).fillMaxWidth())
                    }
                }
            }
            // The same name more than once (this phone's earlier installation, a second build of the app): each says since when.
            val shared = remember(o.devices) { o.devices.groupingBy { it.name }.eachCount().filterValues { it > 1 }.keys }
            GlassList(Modifier.padding(top = Dimens.section)) {
                o.devices.forEachIndexed { i, d ->
                    if (i > 0) Divider()
                    DeviceLine(d, o.limit, sameName = d.name in shared, onReceive = { on -> receive(d, on) }, onRemove = { removing = d.id }, onRingerOff = {
                        if (guard.requireOnline()) scope.launch {
                            when (ports.devices.ringerOff(d.id)) {
                                DeviceWrite.Done -> say(LarmuText.dev_ringerOffToast(name = d.name))
                                DeviceWrite.NeedsConnection -> say(UiText.of(Res.string.offline_write))
                                else -> say(UiText.of(Res.string.app_editor_saveFailed))
                            }
                        }
                    })
                }
            }
            // M10: a PC signs in with this phone's QR approval (PC에서 로그인); only a phone that can approve shows it (U16).
            if (ports.pairing !== PairingPort.None) {
                GlassList(Modifier.padding(top = Dimens.section)) {
                    ListRow(stringResource(Res.string.app_pc_entry), onClick = onPcSignIn, leading = { Icon(LarmuIcons.desktop, contentDescription = null, size = 22.dp) })
                }
            }
        }
    }
    LarmuDialog(
        visible = limit,
        onDismissRequest = { limit = false },
        title = LarmuText.lim_devTitle(n = overview?.limit ?: 3).resolve(),
        icon = { Icon(LarmuIcons.alert, contentDescription = null) },
        text = { DialogText(stringResource(Res.string.lim_devRemoveBody)) },
        confirm = DialogAction(stringResource(Res.string.common_ok), { limit = false }),
    )
    val target = overview?.devices?.firstOrNull { it.id == removing && !it.current }
    LarmuDialog(
        visible = target != null,
        onDismissRequest = { removing = null },
        title = stringResource(Res.string.dev_removeTitle),
        icon = { Icon(LarmuIcons.trash, contentDescription = null) },
        text = { target?.let { DialogText(LarmuText.dev_removeBody(name = it.name).resolve()) } },
        dismiss = DialogAction(stringResource(Res.string.common_cancel), { removing = null }),
        confirm = DialogAction(stringResource(Res.string.dev_remove), { target?.let(::remove) }, destructive = true),
    )
}

/**
 * css `.dev-row`: kind, name (이 기기), what it is, since when (same names only) and when it was last seen (another device);
 * its switch or ringer, and for another device its remove button. Under it only what is wrong: an off not sent yet, alarms it
 * could not schedule, alarms still on their way.
 */
@Composable
private fun DeviceLine(d: DeviceRow, max: Int, sameName: Boolean, onReceive: (Boolean) -> Unit, onRemove: () -> Unit, onRingerOff: () -> Unit) {
    val wall = LocalWallClock.current.value
    val format = LocalPlatformPorts.current.localeFormat
    val seen = d.lastSeen?.takeIf { !d.current }?.let { LarmuText.app_dev_seen(ago = agoText((wall.now - it).inWholeMinutes)).resolve() }
    val added = d.addedAt?.takeIf { sameName }?.let { LarmuText.dev_added(date = dayUiText(it.toLocalDateTime(wall.zone).date, wall.date, format)).resolve() }
    val what = listOfNotNull(d.os, d.tag?.let { "($it)" }).joinToString(" ").ifEmpty { null }
    val name = if (d.current) LarmuText.app_dev_this(name = d.name).resolve() else d.name // copy-diet 3 B: brackets, not a dot
    val removeButton: @Composable () -> Unit = {
        if (!d.current) GlassIconButton(LarmuIcons.trash, LarmuText.dev_removeA11y(name = d.name).resolve(), onRemove, glass = false)
    }
    if (d.kind == DeviceKind.WEB) {
        val sub = listOfNotNull(stringResource(Res.string.dev_webNever), added, seen, if (d.ringer) stringResource(Res.string.dev_ringerOn) else null).joinToString("\n")
        ListRow(name, sub, leading = { KindIcon(d.kind) }, trailing = {
            if (d.ringer) LarmuButton(stringResource(Res.string.dev_ringerOff), onRingerOff, kind = ButtonKind.GLASS, size = ButtonSize.SMALL,
                label = LarmuText.dev_ringerOffA11y(name = d.name).resolve())
            else AppText(LarmuText.dev_notAlarm(n = max).resolve(), style = LocalAppTypography.current.caption, color = LocalLiveColors.current.ink2)
            removeButton()
        })
        return
    }
    Column {
        ListRow(name, listOfNotNull(what, added, seen).joinToString("\n").ifEmpty { null }, leading = { KindIcon(d.kind) }, trailing = {
            removeButton()
            LarmuSwitch(d.receiving, onReceive, contentDescription = LarmuText.dev_receiveA11y(name = d.name).resolve())
        })
        val problem = when {
            d.offPending -> ApplyStatus.QUEUED to stringResource(Res.string.dev_offPending)
            !d.receiving -> null
            d.failedAlarms > 0 -> ApplyStatus.FAILED to LarmuText.app_dev_failedN(n = d.failedAlarms).resolve()
            d.pendingAlarms > 0 -> ApplyStatus.QUEUED to LarmuText.app_dev_pendingN(n = d.pendingAlarms).resolve()
            else -> null
        }
        problem?.let { (status, cause) -> Row(Modifier.padding(start = 54.dp, end = 16.dp, bottom = 10.dp)) { ApplyStatusLine(status, cause = cause) } }
    }
}

@Composable
private fun KindIcon(kind: DeviceKind) = Icon(when (kind) {
    DeviceKind.PHONE -> LarmuIcons.phone
    DeviceKind.TABLET -> LarmuIcons.tablet
    DeviceKind.DESKTOP -> LarmuIcons.desktop
    DeviceKind.WEB -> LarmuIcons.globe
}, contentDescription = null, size = 22.dp)

@Composable
private fun Hint(text: String) {
    AppText(text, Modifier.padding(start = 4.dp, end = 4.dp, top = 10.dp), style = LocalAppTypography.current.label.copy(fontWeight = FontWeight(400)),
        color = LocalLiveColors.current.ink2)
}
