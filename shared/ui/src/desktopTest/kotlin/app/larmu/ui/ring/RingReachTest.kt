package app.larmu.ui.ring

import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.GroupReach
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * 개정 10 보류 정확도 on the ringing screen, shared by Android's AlarmActivity and the desktop's ring window (m10 merge of
 * ringing-report): the server's reach narrows a group action to this user's devices and never widens one.
 */
class RingReachTest {
    private val at = Instant.parse("2026-12-03T07:00:10Z")
    private val group = RingItem("o1", LocalTime(7, 0), "스터디", RingItem.Kind.GROUP, snoozeMinutes = 5, snoozesUsed = 0, snoozeAllowed = true,
        dismissScope = ActionScope.CONSENTED_GROUP, snoozeScope = ActionScope.CONSENTED_GROUP, startedAt = at, ringUntil = at + 10.minutes)

    @Test fun aGroupActionThatReachesNoOneGoesToMyDevicesOnly() {
        val shown = group.reaching(GroupReach(dismiss = false, snooze = true, at = at), at + 5.seconds)
        assertEquals(ActionScope.SELF_DEVICES, shown.scope(ActionType.DISMISS))
        assertEquals(ActionScope.CONSENTED_GROUP, shown.scope(ActionType.SNOOZE), "the snooze may still reach someone")
        assertTrue(selfOnly(group, shown, ActionType.DISMISS))
        assertFalse(selfOnly(group, shown, ActionType.SNOOZE))
    }

    @Test fun noAnswerOrAnOldOneKeepsItAsSet() {
        assertEquals(group, group.reaching(null, at))
        val old = GroupReach(dismiss = false, snooze = false, at = at)
        assertEquals(group, group.reaching(old, at + GroupReach.MAX_AGE + 1.seconds), "too old: held as before")
        assertFalse(selfOnly(group, group, ActionType.DISMISS))
    }

    @Test fun neverWidensAnOwnDevicesAction() {
        val mine = group.copy(dismissScope = ActionScope.SELF_DEVICES, snoozeScope = ActionScope.SELF_DEVICES)
        val shown = mine.reaching(GroupReach(dismiss = true, snooze = true, at = at), at)
        assertEquals(mine, shown)
        assertFalse(selfOnly(mine, shown, ActionType.DISMISS))
    }
}
