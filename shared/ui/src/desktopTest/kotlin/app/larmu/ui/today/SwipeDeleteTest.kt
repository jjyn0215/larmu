package app.larmu.ui.today

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import app.larmu.shared.domain.WeekdaySet
import app.larmu.shared.protocol.GroupRole
import app.larmu.ui.platform.AlarmGroupRef
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.GroupSummary
import kotlinx.datetime.LocalTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 2026-12-02: what a swipe on a card is (across, not the list's scroll, not the back edge's) and what deleting is allowed to take. */
class SwipeDeleteTest {
    private val slop = 18f

    @Test fun aDragIsDecidedOnlyPastTheSlopAndAcrossOnlyWithin30Degrees() {
        assertNull(dragAxis(10f, 10f, slop), "within the slop: not decided yet")
        assertEquals(DragAxis.ACROSS, dragAxis(30f, 0f, slop))
        assertEquals(DragAxis.ACROSS, dragAxis(-30f, 17f, slop), "29.5°: across, either way")
        assertEquals(DragAxis.ALONG, dragAxis(30f, 18f, slop), "31°: the list's scroll")
        assertEquals(DragAxis.ALONG, dragAxis(2f, 40f, slop))
        assertEquals(DragAxis.ALONG, dragAxis(0f, -19f, slop))
    }

    /** Review Low 7: the card starts from where the slop ended — never on the other side when the drag across was shorter than it. */
    @Test fun theSlopIsTakenOffWithoutCrossingZero() {
        assertEquals(12f, slopped(30f, slop))
        assertEquals(-12f, slopped(-30f, slop))
        assertEquals(0f, slopped(16.5f, slop), "decided across at 16.5 px (a diagonal past the slop): no jump to −1.5")
        assertEquals(0f, slopped(-10f, slop))
    }

    /**
     * Review High 2: only a lift is a release. Compose hands a cancel (ACTION_CANCEL: the shade, a ring coming up, a system
     * gesture) to a pointer input as an up already consumed (`onCancelPointerInput`); the desktop test host drops cancels
     * altogether (`SkikoInputDispatcher.enqueueCancel` does nothing), so the rule is checked on the change itself.
     */
    @Test fun onlyALiftIsAReleaseACancelIsNot() {
        fun up(consumed: Boolean) = PointerInputChange(PointerId(1), 120, Offset(10f, 0f), false, 100, Offset(40f, 0f), true, consumed)
        assertTrue(releasedBy(up(consumed = false)), "let go")
        assertFalse(releasedBy(up(consumed = true)), "a cancel: back in place, nothing deleted")
        assertFalse(releasedBy(null), "the pointer gone")
        assertFalse(releasedBy(PointerInputChange(PointerId(1), 120, Offset(10f, 0f), true, 100, Offset(40f, 0f), true, false)), "still down")
    }

    /** A frame every 16 ms of the test's virtual time. */
    private class StepClock(private val scheduler: TestCoroutineScheduler) : MonotonicFrameClock {
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R { delay(16); return onFrame(scheduler.currentTime * 1_000_000) }
    }

    /**
     * Review High 2: let go past the line, the card is deleted even when its slide out is stopped halfway — a new drag taking the
     * card (its `snapTo` cancels the running animation) or the card leaving the screen. Before, the deletion came after the slide
     * and was lost with it. (The desktop host flushes an injected gesture in one go, so this race is checked here, not on screen.)
     */
    @Test fun aSwipeLetGoPastTheLineIsDeletedEvenWhenItsSlideIsStopped() = runTest {
        withContext(StepClock(testScheduler)) {
            val offset = Animatable(0f)
            var deleted = 0
            launch { slideOut(offset, -260f, -640f, animate = true) { deleted++ } }
            advanceTimeBy(40)
            assertEquals(0, deleted, "still sliding")
            offset.snapTo(-100f) // a new drag takes the card
            advanceUntilIdle()
            assertEquals(1, deleted)
            val gone = launch { slideOut(offset, -260f, -640f, animate = true) { deleted++ } }
            advanceTimeBy(40)
            gone.cancel() // the card left the screen
            advanceUntilIdle()
            assertEquals(2, deleted)
            launch { slideOut(offset, -260f, -640f, animate = false) { deleted++ } }
            advanceUntilIdle()
            assertEquals(3, deleted, "reduced motion: at once")
        }
    }

    @Test fun aDragThatWentDownOnABackEdgeIsTheBackGesturesEitherSide() {
        val width = 720f
        assertTrue(inBackEdge(10f, width, 48f, 48f))
        assertTrue(inBackEdge(47.9f, width, 48f, 48f))
        assertFalse(inBackEdge(48f, width, 48f, 48f))
        assertFalse(inBackEdge(360f, width, 48f, 48f))
        assertTrue(inBackEdge(700f, width, 48f, 48f), "the right edge too (back from either side)")
        assertTrue(inBackEdge(640f, width, 48f, 96f), "the system's own zone when it is wider")
    }

    @Test fun releasedPastFortyPercentOrFlungPastTwentyItDeletes() {
        val w = 600f
        val fling = 2000f
        assertFalse(swipeCommits(0f, 5000f, w, fling), "not moved")
        assertFalse(swipeCommits(200f, 0f, w, fling), "a third, slowly: back")
        assertTrue(swipeCommits(240f, 0f, w, fling))
        assertTrue(swipeCommits(-240f, 0f, w, fling), "the other way too")
        assertTrue(swipeCommits(130f, 2500f, w, fling), "flung on")
        assertFalse(swipeCommits(130f, -2500f, w, fling), "flung back the other way: not")
        assertFalse(swipeCommits(100f, 5000f, w, fling), "a flick under a fifth: not")
    }

    private val family = GroupSummary("g-fam", "가족", 1, GroupRole.ADMIN, 3)
    private val club = GroupSummary("g-club", "동아리", 2, GroupRole.MEMBER, 5)
    private val old = GroupSummary("g-old", "옛 모임", 3, GroupRole.OWNER, 2, archived = true)
    private fun alarm(id: String, group: GroupSummary? = null) =
        AlarmItem(id, id, LocalTime(7, 0), WeekdaySet.EVERY_DAY, "UTC", enabled = true, group = group?.let { AlarmGroupRef(it.id, it.name) })

    @Test fun personalAlwaysGroupOnlyForOwnersAndAdminsOfALiveGroup() {
        val groups = listOf(family, club, old)
        assertEquals(DeleteKind.PERSONAL, deleteKind(alarm("p"), groups))
        assertEquals(DeleteKind.GROUP, deleteKind(alarm("f", family), groups))
        assertEquals(DeleteKind.NONE, deleteKind(alarm("c", club), groups), "a member leaves with the switch instead")
        assertEquals(DeleteKind.NONE, deleteKind(alarm("o", old), groups), "archived: nobody edits it")
        assertEquals(DeleteKind.NONE, deleteKind(alarm("f", family), null), "roles not read yet: not deletable")
    }

    @Test fun aMixedSelectionAsksOnceAndLeavesOutWhatCannotBeDeleted() {
        val items = listOf(alarm("p1"), alarm("p2"), alarm("f", family), alarm("c", club))
        val groups = listOf(family, club)
        val personal = deletePlan(listOf("p1", "p2", "gone"), items, groups)
        assertEquals(listOf("p1", "p2"), personal.personal)
        assertFalse(personal.asks, "personal only: at once, with undo")
        val mixed = deletePlan(listOf("p1", "f", "c"), items, groups)
        assertEquals(listOf("p1"), mixed.personal)
        assertEquals(listOf("f"), mixed.group)
        assertTrue(mixed.asks, "a group alarm in it: one dialog for all, no undo")
        assertEquals(2, mixed.size)
        assertTrue(deletePlan(listOf("c"), items, groups).isEmpty, "a member's group alarm: nothing to delete")
    }
}
