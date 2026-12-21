package app.larmu

import android.app.AlarmManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.annotation.Config

/**
 * R0: the app starts through Hilt (Activity and ViewModel injection) and Navigation Compose on the today destination, whose
 * title is a contract string from the generated resources (ui-contract/scripts/android-res.mjs) in each shipped language.
 * R2: an alarm made from the empty screen is stored, listed, and registered with AlarmManager (registered, not rung).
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

    @Test
    fun anAlarmMadeFromTheEmptyScreenIsListedAndRegistered() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        // Room answers on its own thread, which the Compose test does not wait for.
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Make your first alarm").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Create alarm").performClick()
        compose.onNodeWithText("New alarm").assertIsDisplayed()
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Alarm").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Once").assertIsDisplayed()
        val alarms = shadowOf(compose.activity.getSystemService(AlarmManager::class.java))
        compose.waitUntil(5_000) { alarms.scheduledAlarms.isNotEmpty() }
        assertEquals("a one-time alarm has one occurrence to register", 1, alarms.scheduledAlarms.size)
        assertNotNull(alarms.scheduledAlarms.single().alarmClockInfo)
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
