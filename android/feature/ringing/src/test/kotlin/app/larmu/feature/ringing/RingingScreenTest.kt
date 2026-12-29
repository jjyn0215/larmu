package app.larmu.feature.ringing

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.larmu.core.alarm.ring.Ring
import app.larmu.core.data.RingMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant

/**
 * PRD 4 울림 화면 원칙: the name, a big 끄기 and, apart from it, N분 뒤 다시 (with how many are left for a screen reader); rings
 * together one at a time with the next one named; over the lock screen the generic name only; no snooze once they are spent.
 */
@RunWith(RobolectricTestRunner::class)
class RingingScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val at = Instant.parse("2026-12-21T22:00:00Z")

    private fun ring(id: String, title: String?, canSnooze: Boolean = true, snoozesLeft: Int = 3, failOpen: Boolean = false) = Ring(
        occurrenceId = id, alarmId = "a-$id", cycleId = "c-$id", title = title, plannedAt = at, startedAt = at, until = at.plusSeconds(600),
        mode = RingMode.SOUND, soundId = "larmu_wind_chimes", snoozeMinutes = 5, snoozesLeft = snoozesLeft, canSnooze = canSnooze, failOpen = failOpen,
    )

    private val snoozed = mutableListOf<Ring>()
    private val dismissed = mutableListOf<Ring>()

    private fun show(rings: List<Ring>, locked: Boolean = false) = compose.setContent {
        RingingScreen(rings, locked, onSnooze = { snoozed += it }, onDismiss = { dismissed += it })
    }

    @Test
    fun theRingIsAnsweredFromItsTwoButtons() {
        val wake = ring("1", "Wake")
        show(listOf(wake))
        compose.onNodeWithText("Wake").assertIsDisplayed()
        compose.onNodeWithContentDescription("Again in 5 min, 3 left").assertIsDisplayed().performClick()
        compose.onNodeWithText("Stop").assertIsDisplayed().performClick()
        assertEquals(listOf(wake), snoozed)
        assertEquals(listOf(wake), dismissed)
    }

    @Test
    fun ringsTogetherShowOneAtATimeWithTheNextNamed() {
        val first = ring("1", "Wake")
        show(listOf(first, ring("2", "Pills")))
        compose.onNodeWithText("Wake").assertIsDisplayed()
        compose.onNodeWithText("Up next", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Pills", substring = true).assertIsDisplayed()
        compose.onAllNodesWithText("Stop").assertCountEquals(1)
        compose.onNodeWithText("Stop").performClick()
        assertEquals("the one in front", listOf(first), dismissed)
    }

    @Test
    fun overTheLockScreenOnlyTheGenericNameShows() {
        show(listOf(ring("1", "Doctor at 9"), ring("2", "Pills")), locked = true)
        compose.onAllNodesWithText("Doctor at 9", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("Pills", substring = true).assertCountEquals(0)
        compose.onNodeWithText("Alarm").assertIsDisplayed()
        compose.onNodeWithText("Unlock to see details").assertIsDisplayed()
    }

    @Test
    fun withTheSnoozesSpentOnlyStopIsLeft() {
        show(listOf(ring("1", "Wake", canSnooze = false, snoozesLeft = 0)))
        compose.onAllNodesWithText("Again", substring = true).assertCountEquals(0)
        compose.onNodeWithText("No snoozes left").assertIsDisplayed()
        compose.onNodeWithText("Stop").assertIsDisplayed()
    }

    @Test
    fun aFailOpenRingHasTheGenericNameAndStopOnly() {
        show(listOf(ring("1", null, canSnooze = false, snoozesLeft = 0, failOpen = true)))
        compose.onNodeWithText("Alarm").assertIsDisplayed()
        compose.onAllNodesWithText("Again", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("No snoozes left").assertCountEquals(0)
        compose.onNodeWithText("Stop").assertIsDisplayed()
    }
}
