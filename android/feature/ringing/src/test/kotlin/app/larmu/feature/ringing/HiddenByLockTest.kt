package app.larmu.feature.ringing

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import app.larmu.core.alarm.ring.Ring
import app.larmu.core.data.RingMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Instant

/**
 * The ringing screen hides the alarm's name as the device locks again, not only once something else redraws it: at once as
 * the screen goes off (before the lock comes), still as it comes on locked, shown again as the person unlocks; a lock that
 * comes some other way within a second.
 */
@RunWith(RobolectricTestRunner::class)
class HiddenByLockTest {
    @get:Rule
    val compose = createComposeRule()

    private val at = Instant.parse("2026-12-21T22:00:00Z")
    private val ring = Ring(
        occurrenceId = "1", alarmId = "a-1", cycleId = "c-1", title = "Doctor at 9", plannedAt = at, startedAt = at, until = at.plusSeconds(600),
        mode = RingMode.SOUND, soundId = "larmu_wind_chimes", snoozeMinutes = 5, snoozesLeft = 3, canSnooze = true, failOpen = false,
    )
    private lateinit var context: Context

    private fun show() {
        // The every-second read runs only when the test moves the clock.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            context = LocalContext.current
            val hidden by rememberHiddenByLock()
            RingingScreen(listOf(ring), locked = hidden, onSnooze = {}, onDismiss = {})
        }
        compose.mainClock.advanceTimeByFrame()
    }

    private fun keyguard(locked: Boolean) = shadowOf(context.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(locked)

    private fun screen(on: Boolean) = shadowOf(context.getSystemService(PowerManager::class.java)).setIsInteractive(on)

    private fun broadcast(action: String) {
        context.sendBroadcast(Intent(action))
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeByFrame()
    }

    private fun named() {
        compose.onNodeWithText("Doctor at 9").assertIsDisplayed()
        compose.onAllNodesWithText("Unlock to see details").assertCountEquals(0)
    }

    private fun hidden() {
        compose.onAllNodesWithText("Doctor at 9").assertCountEquals(0)
        compose.onNodeWithText("Alarm").assertIsDisplayed()
        compose.onNodeWithText("Unlock to see details").assertIsDisplayed()
    }

    @Test
    fun lockedAgainTheNameIsHiddenAndUnlockedItShows() {
        show()
        named()

        // The lock is still to come (its timeout): hidden all the same.
        broadcast(Intent.ACTION_SCREEN_OFF)
        hidden()

        screen(on = false)
        keyguard(locked = true)
        screen(on = true)
        broadcast(Intent.ACTION_SCREEN_ON)
        hidden()

        keyguard(locked = false)
        broadcast(Intent.ACTION_USER_PRESENT)
        named()
    }

    @Test
    fun theScreenOnUnlockedShowsTheName() {
        show()
        broadcast(Intent.ACTION_SCREEN_OFF)
        hidden()
        // The screen came on again before the lock (no lock screen, or within its timeout).
        broadcast(Intent.ACTION_SCREEN_ON)
        named()
    }

    @Test
    fun aLockThatComesOtherwiseIsSeenWithinASecond() {
        show()
        keyguard(locked = true)
        compose.mainClock.advanceTimeBy(1_100)
        hidden()
        keyguard(locked = false)
        compose.mainClock.advanceTimeBy(1_100)
        named()
    }

    @Test
    fun startedLockedItIsHidden() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            context = LocalContext.current
            keyguard(locked = true)
            val hidden by rememberHiddenByLock()
            RingingScreen(listOf(ring), locked = hidden, onSnooze = {}, onDismiss = {})
        }
        compose.mainClock.advanceTimeByFrame()
        hidden()
    }
}
