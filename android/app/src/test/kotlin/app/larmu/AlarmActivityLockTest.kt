package app.larmu

import android.app.Application
import android.app.KeyguardManager
import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.alarm.ring.ActiveRings
import app.larmu.core.alarm.ring.Ring
import app.larmu.core.alarm.ring.RingScreen
import app.larmu.core.data.RingMode
import app.larmu.engine.AlarmActivity
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant
import javax.inject.Inject

/**
 * The ringing screen over the lock screen (PRD 4): opened unlocked it names the alarm; locked again (the screen goes off) the
 * name is hidden at once, with nothing else redrawing the screen; unlocked, it is named again.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class AlarmActivityLockTest {
    @get:Rule(order = 0)
    val hilt = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    @Inject lateinit var rings: ActiveRings

    private val app: Application = ApplicationProvider.getApplicationContext()

    private fun broadcast(action: String) {
        app.sendBroadcast(Intent(action))
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }

    @Test
    fun lockedAgainTheNameIsHidden() {
        hilt.inject()
        val at = Instant.parse("2026-12-21T22:00:00Z")
        rings.put(
            Ring(
                occurrenceId = "o", alarmId = "a", cycleId = "c", title = "Doctor at 9", plannedAt = at, startedAt = at, until = at.plusSeconds(600),
                mode = RingMode.SOUND, soundId = "larmu_wind_chimes", snoozeMinutes = 5, snoozesLeft = 3, canSnooze = true,
            ),
        )
        ActivityScenario.launch<AlarmActivity>(RingScreen.intent(app)).use {
            compose.onNodeWithText("Doctor at 9").assertIsDisplayed()

            broadcast(Intent.ACTION_SCREEN_OFF)
            compose.onAllNodesWithText("Doctor at 9").assertCountEquals(0)
            compose.onNodeWithText("Unlock to see details").assertIsDisplayed()

            shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
            broadcast(Intent.ACTION_SCREEN_ON)
            compose.onAllNodesWithText("Doctor at 9").assertCountEquals(0)

            shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
            broadcast(Intent.ACTION_USER_PRESENT)
            compose.onNodeWithText("Doctor at 9").assertIsDisplayed()
        }
    }
}
