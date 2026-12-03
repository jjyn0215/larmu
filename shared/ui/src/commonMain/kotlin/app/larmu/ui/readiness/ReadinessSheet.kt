package app.larmu.ui.readiness

import app.larmu.ui.components.AdaptiveTrailing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.larmu.ui.components.ButtonKind
import app.larmu.ui.components.ButtonSize
import app.larmu.ui.components.LarmuBottomSheet
import app.larmu.ui.components.LarmuButton
import app.larmu.ui.components.SheetActions
import app.larmu.ui.components.SheetText
import app.larmu.ui.components.SheetTitle
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.glass.rememberColor
import app.larmu.ui.icons.Icon
import app.larmu.ui.icons.LarmuIcon
import app.larmu.ui.icons.LarmuIcons
import app.larmu.ui.platform.ReadinessIssue
import app.larmu.ui.platform.ReadinessState
import app.larmu.ui.resources.Res
import androidx.compose.foundation.layout.FlowRow
import app.larmu.ui.components.HelpButton
import app.larmu.ui.resources.app_ready_required
import app.larmu.ui.resources.app_ready_whyNotifRequired
import app.larmu.ui.resources.common_close
import app.larmu.ui.resources.heard_body
import app.larmu.ui.resources.heard_no
import app.larmu.ui.resources.heard_title
import app.larmu.ui.resources.heard_yes
import app.larmu.ui.resources.ready_body
import app.larmu.ui.resources.ready_firstTitle
import app.larmu.ui.resources.ready_fix
import app.larmu.ui.resources.ready_testNote
import app.larmu.ui.resources.ready_title
import app.larmu.ui.resources.ready_why_battery
import app.larmu.ui.resources.ready_why_autostart
import app.larmu.ui.resources.ready_why_background
import app.larmu.ui.resources.ready_why_dnd
import app.larmu.ui.resources.ready_why_sleep
import app.larmu.ui.resources.ready_why_exact
import app.larmu.ui.resources.ready_why_fullscreen
import app.larmu.ui.resources.ready_why_volume
import app.larmu.ui.resources.rstate_ask
import app.larmu.ui.resources.rstate_check
import app.larmu.ui.resources.rstate_limited
import app.larmu.ui.resources.rstate_off
import app.larmu.ui.resources.rstate_ok
import app.larmu.ui.resources.test_name
import app.larmu.ui.text.resolve
import app.larmu.ui.theme.AppText
import app.larmu.ui.theme.LocalAppColors
import app.larmu.ui.theme.LocalAppTypography
import app.larmu.ui.theme.LocalLiveColors
import app.larmu.ui.today.label
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * 준비 상태 sheet (design/final `SH.readiness`): the six checks with their state, why each matters and a 해결 button
 * where one is not fine (system prompt or screen, read again on return), then the 1-minute test ring. Denying never
 * blocks editing (ready.body, FR-002). [first] after the first save (ready.firstTitle). The signed-in per-device apply
 * list joins with sign-in (I1).
 */
@Composable
fun ReadinessSheet(
    visible: Boolean,
    first: Boolean,
    states: Map<ReadinessIssue, ReadinessState>,
    onFix: (ReadinessIssue) -> Unit,
    onTest: () -> Unit,
    onClose: () -> Unit,
) {
    val title = stringResource(if (first) Res.string.ready_firstTitle else Res.string.ready_title)
    LarmuBottomSheet(visible, onClose, title) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SheetTitle(title, Modifier.weight(1f))
            HelpButton(title, listOf(stringResource(Res.string.ready_testNote))) // copy-diet 4: scheduled is not heard, on demand
        }
        SheetText(stringResource(Res.string.ready_body))
        val line = LocalLiveColors.current.line
        Column(Modifier.fillMaxWidth()) {
            // Android's six (a missing one shows as fine), or the desktop's own when it reports any of them (M10 L7a); notifications
            // first (P0 2026-12-02).
            val checks = if (states.keys.any { it !in ReadinessIssue.PHONE }) ReadinessIssue.entries.filter { it in states } else ReadinessIssue.PHONE
            checks.sortedBy { it != ReadinessIssue.NOTIFICATIONS }.forEachIndexed { i, check ->
                val divider = if (i == 0) Modifier else Modifier.drawBehind { drawLine(line(), Offset.Zero, Offset(size.width, 0f), 1.dp.toPx()) }
                ReadyItem(check, states[check] ?: ReadinessState.OK, divider) { onFix(check) }
            }
        }
        SheetActions {
            LarmuButton(stringResource(Res.string.test_name), onTest, Modifier.fillMaxWidth(), size = ButtonSize.LARGE, icon = LarmuIcons.bell)
            LarmuButton(stringResource(Res.string.common_close), onClose, Modifier.align(Alignment.CenterHorizontally), kind = ButtonKind.TEXT)
        }
    }
}

/** css `.ready-item`: icon in ok or warning colour, the name and (only when it needs something) its state and why, then ✓ or 설정 열기. */
@Composable
private fun ReadyItem(check: ReadinessIssue, state: ReadinessState, modifier: Modifier, onFix: () -> Unit) {
    val c = LocalAppColors.current
    val type = LocalAppTypography.current
    val ok = state == ReadinessState.OK
    val name = stringResource(check.label)
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(check.icon, contentDescription = null, size = 22.dp, tint = rememberColor(if (ok) c.ok else c.warn))
        // A long 설정 열기 (or a large font) moves the button under the texts rather than squeezing them (i18n S2).
        AdaptiveTrailing(Modifier.weight(1f), gap = 12.dp, content = {
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                // The name and the state are two texts (copy-diet 3 C); a check that is fine says nothing more than its ✓.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    AppText(name, style = type.bodyS.copy(fontWeight = FontWeight(600)))
                    // Required (P0 2026-12-02): without it a ring shows no screen to stop it.
                    if (!ok && check == ReadinessIssue.NOTIFICATIONS) AppText(stringResource(Res.string.app_ready_required), style = type.caption.copy(fontWeight = FontWeight(700)), color = rememberColor(c.warn))
                    if (!ok) AppText(stringResource(state.label), style = type.caption.copy(fontWeight = FontWeight(600)), color = rememberColor(c.warn))
                }
                if (!ok) AppText(stringResource(check.why), style = type.caption.copy(fontWeight = FontWeight(400)), color = LocalLiveColors.current.ink2)
            }
        }) {
            if (ok) {
                val okLabel = stringResource(Res.string.rstate_ok)
                Icon(LarmuIcons.check, contentDescription = null, size = 22.dp, tint = rememberColor(c.ok),
                    modifier = Modifier.semantics { contentDescription = okLabel; role = Role.Image })
            } else if (!check.notice) { // a notice (the PC asleep or off) has nothing to open
                LarmuButton(stringResource(Res.string.ready_fix), onFix, kind = ButtonKind.GLASS, size = ButtonSize.SMALL, label = LarmuText.ready_fixA11y(name = name).resolve())
            }
        }
    }
}

/** 들렸나요 (design `SH.heard`): only a 'yes' is recorded as a successful test. */
@Composable
fun HeardSheet(visible: Boolean, onAnswer: (Boolean) -> Unit, onDismiss: () -> Unit) {
    val title = stringResource(Res.string.heard_title)
    LarmuBottomSheet(visible, onDismiss, title) {
        SheetTitle(title)
        SheetText(stringResource(Res.string.heard_body))
        SheetActions {
            LarmuButton(stringResource(Res.string.heard_yes), { onAnswer(true) }, Modifier.fillMaxWidth(), size = ButtonSize.LARGE)
            LarmuButton(stringResource(Res.string.heard_no), { onAnswer(false) }, Modifier.fillMaxWidth(), kind = ButtonKind.GLASS, size = ButtonSize.LARGE)
        }
    }
}

private val ReadinessIssue.icon: LarmuIcon get() = when (this) {
    ReadinessIssue.EXACT_ALARM -> LarmuIcons.clock
    ReadinessIssue.NOTIFICATIONS -> LarmuIcons.bell
    ReadinessIssue.FULL_SCREEN_INTENT -> LarmuIcons.full
    ReadinessIssue.ALARM_VOLUME -> LarmuIcons.volume
    ReadinessIssue.BATTERY_OPTIMIZATION -> LarmuIcons.battery
    ReadinessIssue.DO_NOT_DISTURB -> LarmuIcons.moon
    ReadinessIssue.AUTOSTART -> LarmuIcons.sunrise
    ReadinessIssue.BACKGROUND -> LarmuIcons.alarm
    ReadinessIssue.SLEEP -> LarmuIcons.info
}

private val ReadinessIssue.why: StringResource get() = when (this) {
    ReadinessIssue.EXACT_ALARM -> Res.string.ready_why_exact
    ReadinessIssue.NOTIFICATIONS -> Res.string.app_ready_whyNotifRequired // what is at stake, not the design's ready.why.notif (P0 2026-12-02)
    ReadinessIssue.FULL_SCREEN_INTENT -> Res.string.ready_why_fullscreen
    ReadinessIssue.ALARM_VOLUME -> Res.string.ready_why_volume
    ReadinessIssue.BATTERY_OPTIMIZATION -> Res.string.ready_why_battery
    ReadinessIssue.DO_NOT_DISTURB -> Res.string.ready_why_dnd
    ReadinessIssue.AUTOSTART -> Res.string.ready_why_autostart
    ReadinessIssue.BACKGROUND -> Res.string.ready_why_background
    ReadinessIssue.SLEEP -> Res.string.ready_why_sleep
}

private val ReadinessState.label: StringResource get() = when (this) {
    ReadinessState.OK -> Res.string.rstate_ok
    ReadinessState.ASK -> Res.string.rstate_ask
    ReadinessState.OFF -> Res.string.rstate_off
    ReadinessState.CHECK -> Res.string.rstate_check
    ReadinessState.LIMITED -> Res.string.rstate_limited
}
