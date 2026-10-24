package app.larmu.ui.ring

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.MemberActionGate
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.ring_backBlocked
import app.larmu.ui.resources.ring_generic
import app.larmu.ui.resources.toast_deviceOnly
import app.larmu.ui.resources.toast_dismissed
import app.larmu.ui.resources.toast_groupOfflineStop
import app.larmu.ui.resources.toast_groupSending
import app.larmu.ui.text.resolve
import org.jetbrains.compose.resources.stringResource

/**
 * What the ringing screen says once a button is done (design `M.dismiss`·`M.snooze` toasts), for the ring on top: the
 * platform shows it as the screen closes. [back]: back does not close the screen (`ring.backBlocked`). [nextStill]: when
 * another still rings, the line to show instead (`ring.nextStill`, A5 review L2); null when this is the last.
 */
@Immutable
data class RingFeedback(val dismissed: String, val here: String, val snoozed: String, val all: String, val back: String, val nextStill: String? = null)

/** For [ring] on top, [count] ringing in all (모두 해제), [online] for the group variants, [next] the one that takes its place. */
@Composable
fun ringFeedback(ring: RingItem, count: Int, online: Boolean, next: RingItem? = null): RingFeedback {
    val groupDismiss = ring.kind == RingItem.Kind.GROUP && ring.dismissScope == ActionScope.CONSENTED_GROUP
    val groupSnooze = ring.kind == RingItem.Kind.GROUP && ring.snoozeScope == ActionScope.CONSENTED_GROUP
    val dismissed = when {
        groupDismiss && online -> stringResource(Res.string.toast_groupSending)
        groupDismiss -> stringResource(Res.string.toast_groupOfflineStop)
        else -> stringResource(Res.string.toast_dismissed)
    }
    val left = (MemberActionGate.MAX_TOTAL_SNOOZES - ring.snoozesUsed - 1).coerceAtLeast(0)
    val snoozed = when {
        groupSnooze && online -> LarmuText.toast_snoozeGroupOnline(min = ring.snoozeMinutes).resolve()
        groupSnooze -> LarmuText.toast_snoozeGroupOffline(min = ring.snoozeMinutes).resolve()
        else -> LarmuText.toast_snoozed(min = ring.snoozeMinutes, n = left).resolve()
    }
    val nextStill = next?.let { LarmuText.ring_nextStill(name = it.title ?: stringResource(Res.string.ring_generic)).resolve() }
    return RingFeedback(dismissed, stringResource(Res.string.toast_deviceOnly), snoozed, LarmuText.toast_allDismissed(n = count).resolve(),
        stringResource(Res.string.ring_backBlocked), nextStill)
}
