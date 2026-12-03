package app.larmu.ui.ring

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.GroupReach
import kotlinx.coroutines.delay
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant

// 개정 10 보류 정확도 on the ringing screen, the same on Android and the desktop (ringing-report; M10 merge): what the server
// answered to this device's RINGING reports narrows a group action that would reach no one to this user's devices.

/** The scope a [type] action of this ring goes with as shown. */
fun RingItem.scope(type: ActionType): ActionScope = if (type == ActionType.DISMISS) dismissScope else snoozeScope

/** This ring with the scopes its actions would go with at [now] ([GroupReach.scope]: narrowed only, never widened). */
fun RingItem.reaching(reach: GroupReach?, now: Instant): RingItem =
    copy(dismissScope = GroupReach.scope(dismissScope, ActionType.DISMISS, reach, now), snoozeScope = GroupReach.scope(snoozeScope, ActionType.SNOOZE, reach, now))

/**
 * Whether a [type] tap on [shown] (as [reaching] made it) goes to this user's devices only although [set] (the ring as set) would
 * go to the group: the server said no one else would get it — sent at once, nothing held (the engine only ever narrows).
 */
fun selfOnly(set: RingItem, shown: RingItem, type: ActionType): Boolean =
    set.scope(type) == ActionScope.CONSENTED_GROUP && shown.scope(type) != ActionScope.CONSENTED_GROUP

/**
 * The instant the screen judges [reaches] at: now, and again when the oldest answer would age out ([GroupReach.MAX_AGE]), so
 * what the screen shows is what a tap does.
 */
@Composable
fun rememberReachJudgedAt(reaches: Map<String, GroupReach>): Instant {
    var judged by remember { mutableStateOf(Clock.System.now()) }
    LaunchedEffect(reaches, judged) {
        val next = reaches.values.map { it.at + GroupReach.MAX_AGE }.filter { it >= judged }.minOrNull() ?: return@LaunchedEffect
        delay((next - Clock.System.now()).inWholeMilliseconds.coerceAtLeast(0) + 1)
        judged = Clock.System.now()
    }
    return maxOf(Clock.System.now(), judged)
}
