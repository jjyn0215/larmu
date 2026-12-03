package app.larmu.engine

import android.app.KeyguardManager
import android.content.ContentProvider
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import androidx.test.core.app.ApplicationProvider
import kotlinx.datetime.Clock
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * A5 on Android: AlarmActivity hosts the shared ringing screen with the ringing-screen ports only (nothing of the app's
 * credential-encrypted ports is touched, locked or not), back does not close it, and it closes once nothing rings.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AlarmActivityTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun resources() {
        // Animations off (the halo breathes forever, and Robolectric's vsync moves its clock on every frame).
        android.provider.Settings.Global.putFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        @Suppress("UNCHECKED_CAST")
        val provider = Class.forName("org.jetbrains.compose.resources.AndroidContextProvider") as Class<ContentProvider>
        Robolectric.setupContentProvider(provider, "${context.packageName}.resources.AndroidContextProvider")
    }

    @After fun reset() {
        RingScreenPresence.resetForTest()
        RingingRegistry.remove("occ-1")
        EngineHost.resetForTest()
        android.provider.Settings.Global.putFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }

    private fun View.composeViews(): List<ComposeView> = when (this) {
        is ComposeView -> listOf(this)
        is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).composeViews() }
        else -> emptyList()
    }

    private fun ring() {
        val now = Clock.System.now()
        RingingRegistry.put(RingingRegistry.ActiveRing(RingRequest("occ-1", "alarm-1", "cycle-1", now, now, now + 10.minutes, RingingMode.SOUND, 5, true,
            false, false, null, false), limited = false))
    }

    /**
     * DI-01 (S24+ 2026-12-02): while this screen is in front the ringing notification is quiet (no heads-up over the name and
     * time); once it leaves the front while it still rings (home, screen off) the notification alerts again.
     */
    @Test fun theScreenCountsAsShownFromItsStartToItsStop() {
        ring()
        val controller = Robolectric.buildActivity(AlarmActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(RingScreenPresence.shown())
        controller.pause().stop()
        assertFalse(RingScreenPresence.shown(), "home or the screen off while it rings")
        controller.restart().start().resume()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(RingScreenPresence.shown(), "back in front")
        RingingRegistry.remove("occ-1")
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        assertTrue(controller.get().isFinishing, "nothing rings any more")
        // Destroyed while animations are still off: a live ringing screen would recompose (and animate) for a later test's ring.
        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** Over the lock screen on its own ports, then unlocked, back does not close it, and it closes once nothing rings. */
    @Test fun theSharedRingingScreenRunsLockedAndClosesOnlyWhenNothingRings() {
        val keyguard = shadowOf(context.getSystemService(KeyguardManager::class.java))
        keyguard.setKeyguardLocked(true)
        ring()
        val controller = Robolectric.buildActivity(AlarmActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val activity = controller.get()
        assertEquals(1, activity.window.decorView.composeViews().size)
        assertFalse(activity.isFinishing, "over the lock screen, without the app's ports")
        keyguard.setKeyguardLocked(false)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2)) // the lock state is read again every second
        activity.onBackPressedDispatcher.onBackPressed()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(activity.isFinishing, "only dismiss or snooze ends it")
        RingingRegistry.remove("occ-1")
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        val logs = org.robolectric.shadows.ShadowLog.getLogsForTag(AndroidEngineLog.TAG).map { it.msg }
        assertTrue(logs.any { "\"ALARM_UI_CLOSED\"" in it }, "nothing rings any more: $logs")
        assertTrue(activity.isFinishing)
        controller.pause().stop().destroy()
        // Flush what the disposal scheduled: a frame left pending when the test ends stalls Compose in the next test's activity.
        shadowOf(Looper.getMainLooper()).idle()
    }

    /**
     * A5 review L2: acting on one of several says which still rings and keeps nothing for closing — the test dismissed first
     * does not take the user to the app when the other ring later stops by itself; the action that ends the last ring does.
     */
    @Test fun oneOfSeveralSaysWhatStillRingsAndLeavesNothingForClosing() {
        val session = RingSession()
        assertEquals("‘운동’은 아직 울리고 있어요", session.acted("test-alarm", "해제했어요", last = false, nextStill = "‘운동’은 아직 울리고 있어요"))
        assertNull(session.actedOn)
        assertNull(session.farewell)
        assertFalse(AlarmActivity.opensAppAfter(session.actedOn, setOf("test-alarm"), unlocked = true, keyguardLocked = false), "the other one timed out")
        assertNull(session.acted("test-alarm", "해제했어요", last = true, nextStill = null))
        assertEquals("해제했어요", session.farewell)
        assertTrue(AlarmActivity.opensAppAfter(session.actedOn, setOf("test-alarm"), unlocked = true, keyguardLocked = false))
    }

    /** 2026-12-02: the save result's test of a 진동 alarm rings vibration only and is not asked 들렸나요 — ending it does not open the app. */
    @Test fun endingAVibrationOnlyTestGoesBackToWhatWasThere() {
        val session = RingSession()
        assertNull(session.acted("test-alarm", "해제했어요", last = true, nextStill = null, vibrateOnly = true))
        assertTrue(session.actedVibrateOnly)
        assertFalse(AlarmActivity.opensAppAfter(session.actedOn, setOf("test-alarm"), unlocked = true, keyguardLocked = false, session.actedVibrateOnly))
        assertEquals("해제했어요", session.farewell, "its toast instead")
    }
}
