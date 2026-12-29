package app.larmu.feature.ringing

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import android.view.View
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.larmu.core.alarm.ring.Ring
import app.larmu.core.data.RingMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Instant

/**
 * The ringing screen hides the alarm's name as the device locks again, not only once something else redraws it: at once as
 * the screen goes off (before the lock comes), still as it comes on locked, shown again as the person unlocks; at once as
 * something of the system takes the focus (the power menu and its Lockdown, which locks with the screen on); a lock that comes
 * some other way within a poll. The polling stops while the screen is off or the ringing screen is stopped.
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
    private lateinit var view: View

    /** The ringing screen's lifecycle as the hidden state sees it: the test stops and starts it. */
    private val owner = object : LifecycleOwner {
        val registry = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
        override val lifecycle: Lifecycle get() = registry
    }
    private lateinit var state: State<Boolean>

    private fun show() {
        // The polling runs only when the test moves the clock.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            context = LocalContext.current
            view = LocalView.current
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                state = rememberHiddenByLock()
                val hidden by state
                RingingScreen(listOf(ring), locked = hidden, onSnooze = {}, onDismiss = {})
            }
        }
        compose.mainClock.advanceTimeByFrame()
    }

    /** The window gains or loses the focus as the system tells it (`ViewRootImpl.windowFocusChanged`, what the window manager calls). */
    private fun focus(has: Boolean) {
        val root = view.rootView.parent
        root.javaClass.getMethod("windowFocusChanged", Boolean::class.javaPrimitiveType).invoke(root, has)
        settle()
    }

    /** A device's main thread runs on: what was written off the composition reaches its readers ([advanceTimeByFrame] alone does not). */
    private fun settle() {
        repeat(2) {
            shadowOf(Looper.getMainLooper()).idle()
            compose.mainClock.advanceTimeByFrame()
        }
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
    fun aLockThatComesOtherwiseIsSeenWithinAPoll() {
        show()
        keyguard(locked = true)
        compose.mainClock.advanceTimeBy(LOCK_POLL_MS + 20)
        hidden()
        keyguard(locked = false)
        compose.mainClock.advanceTimeBy(LOCK_POLL_MS + 20)
        named()
    }

    @Test
    fun thePowerMenuTakingTheFocusHidesAtOnceAndLockdownKeepsItHidden() {
        show()
        focus(true)
        named()

        // The power menu over the ringing screen: hidden before anything is chosen, the lock read or not.
        focus(false)
        hidden()
        compose.mainClock.advanceTimeBy(LOCK_POLL_MS * 4)
        hidden()

        // Dismissed without a choice: the focus is back, the device unlocked.
        focus(true)
        named()

        // Lockdown: the lock screen comes with the screen on, the focus back to the ringing screen over it.
        focus(false)
        keyguard(locked = true)
        focus(true)
        hidden()

        keyguard(locked = false)
        broadcast(Intent.ACTION_USER_PRESENT)
        named()
    }

    @Test
    fun thePollingStopsWhileTheScreenIsOff() {
        show()
        broadcast(Intent.ACTION_SCREEN_OFF)
        hidden()
        // The screen is off as far as the broadcast tells (the shadow still says on, unlocked): no poll reads it back.
        compose.mainClock.advanceTimeBy(LOCK_POLL_MS * 8)
        hidden()
        assertTrue(state.value)

        broadcast(Intent.ACTION_SCREEN_ON)
        named()
        keyguard(locked = true)
        compose.mainClock.advanceTimeBy(LOCK_POLL_MS + 20)
        hidden()
    }

    @Test
    fun thePollingStopsWhileTheRingingScreenIsStopped() {
        show()
        owner.registry.currentState = Lifecycle.State.CREATED
        settle()
        keyguard(locked = true)
        compose.mainClock.advanceTimeBy(LOCK_POLL_MS * 8)
        assertFalse("not read while stopped", state.value)

        // Started again: read at once.
        owner.registry.currentState = Lifecycle.State.STARTED
        settle()
        assertTrue(state.value)
        hidden()

        keyguard(locked = false)
        compose.mainClock.advanceTimeBy(LOCK_POLL_MS + 20)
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
