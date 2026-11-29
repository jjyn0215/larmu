package app.larmu.ui.together

import app.larmu.ui.components.BigTime
import app.larmu.ui.theme.Numeral
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.larmu.ui.app.LocalOnlineGuard
import app.larmu.ui.app.LocalSnackbar
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.ButtonSize
import app.larmu.ui.components.LarmuBottomSheet
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.SheetActions
import app.larmu.ui.components.SheetText
import app.larmu.ui.components.SheetTitle
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.format.daysText
import app.larmu.ui.format.rememberTimeFormat
import app.larmu.ui.glass.rememberColor
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.platform.SignInResult
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_editor_saveFailed
import app.larmu.ui.resources.app_placeholder
import app.larmu.ui.resources.mig_body
import app.larmu.ui.resources.mig_none
import app.larmu.ui.resources.mig_note
import app.larmu.ui.resources.mig_skip
import app.larmu.ui.resources.mig_title
import app.larmu.ui.resources.offline_login
import app.larmu.ui.text.UiText
import app.larmu.ui.text.load
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.rememberResourceEnvironment
import org.jetbrains.compose.resources.stringResource

/** Which account sheet shows (design `SH.migrate` after Google); the shell keeps it saved. */
enum class AccountStep { NONE, MIGRATE }

/**
 * The account path (A6, design `SH.google` → `SH.migrate`): no age question since PRD rev 9 (user decision 2026-11-29: who may
 * use Larmu is in the terms). Each [signInAsks] (계정으로 시작, wherever it is) signs in at once — online only — and, when
 * alarms were made before, asks which of them move to the account (all picked; the others stay on this device and are never
 * sent). The design's mock Google picker is the system's Credential Manager here. [onSignedIn]: how many alarms moved.
 */
@Composable
fun AccountSheets(step: AccountStep, onStep: (AccountStep) -> Unit, signInAsks: Int, onSignedIn: (Int) -> Unit) {
    val ports = LocalPlatformPorts.current
    val guard = LocalOnlineGuard.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val resources = rememberResourceEnvironment()
    val offline = stringResource(Res.string.offline_login)
    var local by remember { mutableStateOf<List<AlarmItem>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    val say: (UiText) -> Unit = { text -> scope.launch { snackbar.show(text.load(resources)) } }
    // Not saved: a process restored later does not start a sign-in nobody asked for again.
    LaunchedEffect(signInAsks) {
        if (signInAsks == 0 || busy || !guard.requireOnline(offline)) return@LaunchedEffect
        busy = true
        when (val r = ports.account.signIn()) {
            is SignInResult.Done -> if (r.local.isEmpty()) onSignedIn(0) else { local = r.local; onStep(AccountStep.MIGRATE) }
            SignInResult.Cancelled -> Unit
            SignInResult.NeedsConnection -> say(UiText.Raw(offline))
            SignInResult.Failed -> say(UiText.of(Res.string.app_editor_saveFailed))
            SignInResult.Unavailable -> say(UiText.of(Res.string.app_placeholder))
        }
        busy = false
    }
    // After process death the list is gone with the sign-in that read it: nothing to ask, the alarms stay here.
    LaunchedEffect(step, local) { if (step == AccountStep.MIGRATE && local.isEmpty()) onStep(AccountStep.NONE) }
    MigrateSheet(step == AccountStep.MIGRATE && local.isNotEmpty(), local, busy) { ids ->
        busy = true
        scope.launch {
            val moved = if (ids.isEmpty()) 0 else ports.account.moveToAccount(ids)
            busy = false
            onStep(AccountStep.NONE)
            onSignedIn(moved)
        }
    }
}

/** design `SH.migrate`: the alarms made before sign-in, all picked; moving some, or keeping all on this device. */
@Composable
private fun MigrateSheet(visible: Boolean, local: List<AlarmItem>, busy: Boolean, onMove: (Set<String>) -> Unit) {
    val title = stringResource(Res.string.mig_title)
    var picked by remember(local) { mutableStateOf(local.map { it.id }.toSet()) }
    // Closing it is keeping them all here (design: the sheet's only ways out are its two buttons).
    LarmuBottomSheet(visible, { onMove(emptySet()) }, title) {
        SheetTitle(title)
        SheetText(LarmuText.mig_body(n = local.size).resolve())
        AppText(stringResource(Res.string.mig_note), Modifier.padding(bottom = 12.dp), style = LocalAppTypography.current.label, color = LocalLiveColors.current.ink2)
        GlassList {
            local.forEachIndexed { i, a ->
                if (i > 0) Divider()
                CheckRow(a, a.id in picked) { on -> picked = if (on) picked + a.id else picked - a.id }
            }
        }
        SheetActions {
            LarmuButton((if (picked.isEmpty()) UiText.of(Res.string.mig_none) else LarmuText.mig_do(n = picked.size)).resolve(), { onMove(picked) },
                Modifier.fillMaxWidth(), size = ButtonSize.LARGE, enabled = !busy)
            LarmuButton(stringResource(Res.string.mig_skip), { onMove(emptySet()) }, Modifier.fillMaxWidth(), kind = ButtonKind.TEXT, enabled = !busy)
        }
    }
}

/** css `.row.checkrow`: the alarm's time and name, its days, and a check. */
@Composable
private fun CheckRow(a: AlarmItem, on: Boolean, onChange: (Boolean) -> Unit) {
    val c = LocalAppColors.current
    val type = LocalAppTypography.current
    val format = rememberTimeFormat()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).toggleable(on, role = Role.Checkbox, onValueChange = onChange).padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.size(24.dp).then(if (on) Modifier.background(c.accent, RoundedCornerShape(7.dp)) else Modifier.border(2.dp, c.line, RoundedCornerShape(7.dp))),
            contentAlignment = Alignment.Center,
        ) { if (on) Icon(LarmuIcons.check, contentDescription = null, size = 16.dp, tint = rememberColor(c.onAccent)) }
        Column(Modifier.weight(1f)) {
            // css `.t1`: the time in the row's thin numerals (`UI.bigTime … tm thin tm-row`), then the name.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BigTime(a.time, Numeral.ROW, format = format)
                AppText(a.title, style = type.body.copy(fontWeight = FontWeight(550)))
            }
            AppText(daysText(a.weekdays), style = type.caption, color = LocalLiveColors.current.ink2)
        }
    }
}
