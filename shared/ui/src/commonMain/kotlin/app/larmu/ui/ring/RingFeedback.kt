package app.larmu.ui.ring

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import app.larmu.shared.domain.ActionScope
import app.larmu.ui.contract.LarmuText
import app.larmu.ui.resources.Res
import app.larmu.ui.resources.app_ring_backBlocked
import app.larmu.ui.resources.app_ring_notSent
import app.larmu.ui.resources.ring_generic
import app.larmu.ui.resources.toast_groupOfflineStop
import app.larmu.ui.resources.toast_groupSending
import app.larmu.ui.text.resolve
import org.jetbrains.compose.resources.stringResource

/**
 * What the ringing screen says once a button is done (design `M.dismiss`·`M.snooze` toasts), for the ring on top: the
 * platform shows it as the screen closes. Only what bears on the next step is said (copy-diet 1): a plain dismiss says
 * nothing ([dismissed] null), a group action says where it went or that it waits for a connection. [snoozed] is a function of
 * the minutes chosen on the screen. [back]: back does not close the screen (`app.ring.backBlocked`). [nextStill]: when
 * another still rings, the line to show instead (`ring.nextStill`, A5 review L2); null when this is the last. [notSent]: the
 * closing line once 나만 took a held group send back (PRD 4 개정 10).
 */
@Immutable
data class RingFeedback(val dismissed: String?, val snoozed: (Int) -> String, val back: String, val nextStill: String? = null, val notSent: String? = null)

/** For [ring] on top, [online] for the group variants, [next] the one that takes its place. */
@Composable
fun ringFeedback(ring: RingItem, online: Boolean, next: RingItem? = null): RingFeedback {
    val groupDismiss = ring.kind == RingItem.Kind.GROUP && ring.dismissScope == ActionScope.CONSENTED_GROUP
    val groupSnooze = ring.kind == RingItem.Kind.GROUP && ring.snoozeScope == ActionScope.CONSENTED_GROUP
    val dismissed = when {
        groupDismiss && online -> stringResource(Res.string.toast_groupSending)
        groupDismiss -> stringResource(Res.string.toast_groupOfflineStop)
        else -> null
    }
    // Resolved now for the minutes the screen can show (1–30): the platform calls it outside composition.
    val snoozedByMinutes = (1..30).associateWith { min ->
        when {
            groupSnooze && online -> LarmuText.toast_snoozeGroupOnline(min = min).resolve()
            groupSnooze -> LarmuText.toast_snoozeGroupOffline(min = min).resolve()
            else -> LarmuText.toast_snoozed(min = min).resolve()
        }
    }
    val nextStill = next?.let { LarmuText.ring_nextStill(name = it.title ?: stringResource(Res.string.ring_generic)).resolve() }
    return RingFeedback(dismissed, { min -> snoozedByMinutes[min] ?: snoozedByMinutes.getValue(ring.snoozeMinutes.coerceIn(1, 30)) },
        stringResource(Res.string.app_ring_backBlocked), nextStill, stringResource(Res.string.app_ring_notSent))
}
