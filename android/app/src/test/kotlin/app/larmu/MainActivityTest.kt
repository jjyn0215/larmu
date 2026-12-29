package app.larmu

import android.app.AlarmManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import app.larmu.core.alarm.ring.ActiveRings
import app.larmu.core.alarm.ring.Ring
import app.larmu.core.alarm.ring.RingScreen
import app.larmu.core.data.RingMode
import app.larmu.core.designsystem.format.AlarmFormats
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.Locale
import javax.inject.Inject

/**
 * R0: the app starts through Hilt (Activity and ViewModel injection) and Navigation Compose on the today destination, whose
 * title is a contract string from the generated resources (ui-contract/scripts/android-res.mjs) in each shipped language.
 * R2: an alarm made from the empty screen starts at the current minute, is stored, listed, registered with AlarmManager
 * (registered, not rung), and its snackbar stays up: scheduled, or 울림 준비 without the exact permission. While something
 * rings, the app in front hands over to the ringing screen (PRD 6.3.5). 울림 준비 opens from 오늘's head and from the snackbar
 * of a save registered without the exact permission, and closes back to 오늘.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class MainActivityTest {
    @get:Rule(order = 0)
    val hilt = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun startsOnToday() {
        compose.onNodeWithText("Today").assertIsDisplayed()
    }

    /** Makes an alarm from the empty screen as the editor opens it, and returns the minutes it may have started at. */
    private fun saveANewAlarm(): List<LocalTime> {
        // Room answers on its own thread, which the Compose test does not wait for.
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Make your first alarm").fetchSemanticsNodes().isNotEmpty() }
        val before = LocalTime.now().truncatedTo(ChronoUnit.MINUTES)
        compose.onNodeWithText("Create alarm").performClick()
        compose.onNodeWithText("New alarm").assertIsDisplayed()
        compose.onNodeWithText("Save").performClick()
        val after = LocalTime.now().truncatedTo(ChronoUnit.MINUTES)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Alarm").fetchSemanticsNodes().isNotEmpty() }
        return listOf(before, after).distinct()
    }

    private fun waitForText(text: String) =
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun anAlarmMadeFromTheEmptyScreenIsListedAndRegistered() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val minutes = saveANewAlarm()
        compose.onNodeWithText("Once").assertIsDisplayed()
        // A new alarm starts at the device's current minute (2026-12-02 decision), so saved as it is it rings tomorrow.
        val shown = minutes.map { AlarmFormats.time(compose.activity, Locale.US, it) }
        assertTrue("one of $shown", shown.any { compose.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() })
        // The save's snackbar stays up (it was cancelled as it started).
        waitForText("Scheduled for Tomorrow ")
        compose.onNodeWithText("Scheduled for Tomorrow ", substring = true).assertIsDisplayed()
        val alarms = shadowOf(compose.activity.getSystemService(AlarmManager::class.java))
        compose.waitUntil(5_000) { alarms.scheduledAlarms.isNotEmpty() }
        assertEquals("a one-time alarm has one occurrence to register", 1, alarms.scheduledAlarms.size)
        assertNotNull(alarms.scheduledAlarms.single().alarmClockInfo)
    }

    @Test
    fun withoutTheExactPermissionTheSaveSendsToRingReadiness() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        saveANewAlarm()
        waitForText("Check Ring readiness so it rings on time.")
        compose.onNodeWithText("Check Ring readiness so it rings on time.").assertIsDisplayed()
        val alarms = shadowOf(compose.activity.getSystemService(AlarmManager::class.java))
        assertNull(alarms.scheduledAlarms.single().alarmClockInfo)

        compose.onNodeWithText("Check ring readiness").performClick()
        waitForText("Check permissions and volume so alarms ring on time.")
        compose.onNodeWithText("Check ring readiness").assertIsDisplayed()
        compose.onNodeWithContentDescription("Open Exact alarms settings").assertIsDisplayed()
    }

    @Test
    fun theHeadsEntryOpensRingReadinessAndCloseGoesBack() {
        compose.onNodeWithContentDescription("Ring readiness:", substring = true).performClick()
        waitForText("Check permissions and volume so alarms ring on time.")
        compose.onNodeWithText("Ring readiness").assertIsDisplayed()
        compose.onNodeWithText("Close").performClick()
        waitForText("Today")
        compose.onNodeWithText("Today").assertIsDisplayed()
    }

    @Inject lateinit var rings: ActiveRings

    @Test
    fun aRingWhileTheAppIsInFrontOpensTheRingingScreen() {
        hilt.inject()
        compose.waitForIdle()
        assertNull(shadowOf(compose.activity).nextStartedActivity)
        val at = Instant.parse("2026-12-21T22:00:00Z")
        compose.runOnIdle {
            rings.put(
                Ring(
                    occurrenceId = "o", alarmId = "a", cycleId = "c", title = "Wake", plannedAt = at, startedAt = at, until = at.plusSeconds(600),
                    mode = RingMode.SOUND, soundId = "larmu_wind_chimes", snoozeMinutes = 5, snoozesLeft = 3, canSnooze = true,
                ),
            )
        }
        compose.waitForIdle()
        assertEquals(RingScreen.ACTIVITY, shadowOf(compose.activity).nextStartedActivity?.component?.className)
    }

    @Test
    @Config(qualifiers = "ko")
    fun koreanFromValuesKo() {
        compose.onNodeWithText("오늘").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "ja")
    fun japaneseFromValuesJa() {
        compose.onNodeWithText("今日").assertIsDisplayed()
    }
}
