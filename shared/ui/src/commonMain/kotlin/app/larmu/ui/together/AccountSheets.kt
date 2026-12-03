package app.larmu.ui.together

import app.larmu.ui.components.BigTime
import app.larmu.ui.theme.Numeral
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.text.style.TextAlign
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
import app.larmu.ui.platform.LarmuLinks
import app.larmu.ui.platform.LocalPlatformPorts
import app.larmu.ui.platform.SignInResult
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_entry_unknown
import app.larmu.ui.resources.app_legal_agree
import app.larmu.ui.resources.app_legal_terms
import app.larmu.ui.resources.app_login_failed
import app.larmu.ui.resources.app_placeholder
import app.larmu.ui.resources.mig_body
import app.larmu.ui.resources.mig_none
import app.larmu.ui.resources.mig_note
import app.larmu.ui.resources.mig_skip
import app.larmu.ui.resources.mig_title
import app.larmu.ui.resources.offline_login
import app.larmu.ui.resources.set_policy
import app.larmu.ui.text.LocalAppLanguage
import app.larmu.ui.text.UiText
import app.larmu.ui.text.load
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.nav.LocalNavEntryShown
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.rememberResourceEnvironment
import org.jetbrains.compose.resources.stringResource

/** Which account sheet shows (design `SH.migrate` after Google); the shell keeps it saved. */
enum class AccountStep { NONE, MIGRATE }

/**
 * 계정으로 시작, wherever it is: one sign-in at a time. A tap while one (or the move after it) is on its way is ignored — it
 * neither starts a second one nor cancels the first (Gemini review of 56ad86d #1: the picker leaves the buttons live). The shell
 * remembers it, never saves it: a process restored later does not start a sign-in nobody asked for again.
 */
@Stable
class AccountSignIn {
    /** A sign-in, or the move of alarms after it, is on its way. */
    var busy by mutableStateOf(false)
        internal set
    internal var begin: ((accepted: () -> Unit) -> Unit)? = null

    /** Signs in unless one is on its way (or [AccountSheets] is not composed); [accepted] runs only for a sign-in that starts. */
    fun start(accepted: () -> Unit = {}) {
        if (!busy) begin?.invoke(accepted)
    }
}

/**
 * The account path (A6, design `SH.google` → `SH.migrate`): no age question since PRD rev 9 (user decision 2026-11-29: who may
 * use Larmu is in the terms). [signIn] (계정으로 시작, wherever it is) signs in at once — online only — and, when alarms were
 * made before, asks which of them move to the account (all picked; the others stay on this device and are never sent). The
 * design's mock Google picker is the system's Credential Manager here. [onSignedIn]: how many alarms moved, and whether this
 * device receives (not at the plan's limit).
 */
@Composable
fun AccountSheets(step: AccountStep, onStep: (AccountStep) -> Unit, signIn: AccountSignIn, onSignedIn: (moved: Int, receiving: Boolean) -> Unit) {
    val ports = LocalPlatformPorts.current
    val guard = LocalOnlineGuard.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val resources = rememberResourceEnvironment()
    val offline = stringResource(Res.string.offline_login)
    var local by remember { mutableStateOf<List<AlarmItem>>(emptyList()) }
    var receiving by remember { mutableStateOf(true) }
    val say: (UiText) -> Unit = { text -> scope.launch { snackbar.show(text.load(resources)) } }
    val signedIn by rememberUpdatedState(onSignedIn)
    val stepTo by rememberUpdatedState(onStep)
    val online by rememberUpdatedState(guard)
    val offlineText by rememberUpdatedState(offline)
    val tell by rememberUpdatedState(say)
    val account by rememberUpdatedState(ports.account)
    // Busy from the tap until the answer is handled, whatever ends it (finally, also when leaving cancels it): a sign-in that
    // ended never locks the path, and one on its way is never cut off by another tap.
    DisposableEffect(signIn, scope) {
        signIn.begin = begin@{ accepted ->
            if (!online.requireOnline(offlineText)) return@begin
            accepted()
            signIn.busy = true
            scope.launch {
                try {
                    when (val r = account.signIn()) {
                        is SignInResult.Done -> { receiving = r.receiving; if (r.local.isEmpty()) signedIn(0, r.receiving) else { local = r.local; stepTo(AccountStep.MIGRATE) } }
                        SignInResult.Cancelled -> Unit
                        SignInResult.NeedsConnection -> tell(UiText.Raw(offlineText))
                        SignInResult.Failed -> tell(UiText.of(Res.string.app_login_failed))
                        SignInResult.Unavailable -> tell(UiText.of(Res.string.app_placeholder))
                    }
                } finally {
                    signIn.busy = false
                }
            }
        }
        onDispose { signIn.begin = null }
    }
    // After process death the list is gone with the sign-in that read it: nothing to ask, the alarms stay here.
    LaunchedEffect(step, local) { if (step == AccountStep.MIGRATE && local.isEmpty()) onStep(AccountStep.NONE) }
    MigrateSheet(step == AccountStep.MIGRATE && local.isNotEmpty(), local, signIn.busy) { ids ->
        if (signIn.busy) return@MigrateSheet
        signIn.busy = true
        scope.launch {
            try {
                val moved = if (ids.isEmpty()) 0 else ports.account.moveToAccount(ids)
                stepTo(AccountStep.NONE)
                signedIn(moved, receiving)
            } finally {
                signIn.busy = false
            }
        }
    }
}

/**
 * Under each 계정으로 시작 (terms art. 3(1): the sign-in links the terms and the privacy policy): starting an account agrees to
 * both, each one tap away on the web in the language shown (Korean pages for ko, English otherwise).
 */
@Composable
fun SignInPolicyLinks(modifier: Modifier = Modifier) {
    val open = rememberLinkOpener()
    val language = shownLanguageTag()
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        AppText(stringResource(Res.string.app_legal_agree), style = LocalAppTypography.current.bodyS, color = LocalLiveColors.current.ink2,
            textAlign = TextAlign.Center)
        // Two text buttons that wrap (legal review L3): at 200 % text or in a long language they go on two lines, centred.
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            LarmuButton(stringResource(Res.string.app_legal_terms), { open(LarmuLinks.terms(language)) }, kind = ButtonKind.TEXT, size = ButtonSize.SMALL)
            LarmuButton(stringResource(Res.string.set_policy), { open(LarmuLinks.privacy(language)) }, kind = ButtonKind.TEXT, size = ButtonSize.SMALL)
        }
    }
}

/**
 * Opens an address through [app.larmu.ui.platform.LinkPort]; when nothing could open it, says so (also when that is known late).
 * The opening is the port's from the tap on and goes on if this screen is left; only the answer is this screen's, and only
 * while it is the screen navigated to ([LocalNavEntryShown]): one being left — still drawn during its transition — shows
 * nothing, and the message it shows goes when it is left, so the shared snackbar never speaks over the next screen.
 */
@Composable
fun rememberLinkOpener(): (String) -> Unit {
    val links = LocalPlatformPorts.current.links
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val shown by rememberUpdatedState(LocalNavEntryShown.current)
    val failed = stringResource(Res.string.app_entry_unknown)
    return remember(links, snackbar, scope, failed) {
        { url ->
            val answer = LarmuLinks.check(url)?.let(links::open)
            scope.launch {
                if (answer?.await() == true || !shown()) return@launch
                coroutineScope {
                    val message = launch { snackbar.show(failed) }
                    val leaving = launch { snapshotFlow { shown() }.first { !it }; message.cancel() }
                    message.join()
                    leaving.cancel()
                }
            }
        }
    }
}

/** The language shown ([LocalAppLanguage]; the system's outside it), for the policies' pages. */
@Composable
fun shownLanguageTag(): String = LocalAppLanguage.current.ifEmpty { Locale.current.toLanguageTag() }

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
