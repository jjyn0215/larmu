package app.larmu.ui

import android.content.ContentProvider
import android.content.ComponentName
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import app.larmu.MainActivity
import app.larmu.engine.RingingCapabilities
import app.larmu.ui.nav.topNavEntryLifecycleState
import app.larmu.ui.platform.ReadinessIssue
import app.larmu.ui.platform.ReadinessState
import app.larmu.engine.EngineHost
import org.junit.After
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

/**
 * A1 on Android: MainActivity hosts the shared shell (ports wired, Compose MP strings and the asset font loaded,
 * lifecycle effects running) and survives a configuration change; readiness maps every non-fine check.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainActivityShellTest {
    // Robolectric makes a new Application per test: drop the process-wide engine and alarm list of the previous one.
    @After fun reset() { EngineHost.resetForTest(); AndroidAlarmsPort.resetForTest(); AndroidAppSettings.resetForTest() }

    private fun View.composeViews(): List<ComposeView> = when (this) {
        is ComposeView -> listOf(this)
        is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).composeViews() }
        else -> emptyList()
    }

    /** Robolectric does not start manifest ContentProviders; a device starts this one before Application.onCreate. */
    private fun startComposeResourcesProvider() {
        @Suppress("UNCHECKED_CAST")
        val provider = Class.forName("org.jetbrains.compose.resources.AndroidContextProvider") as Class<ContentProvider>
        Robolectric.setupContentProvider(provider, "${ApplicationProvider.getApplicationContext<Context>().packageName}.resources.AndroidContextProvider")
    }

    @Test fun theShellRunsAndSurvivesRecreation() {
        startComposeResourcesProvider()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val activity = controller.get()
        assertFalse(activity.isFinishing)
        assertEquals(1, activity.window.decorView.composeViews().size, "the shared shell is the content")
        controller.recreate()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(controller.get().isFinishing)
        controller.pause().stop().destroy()
    }

    /** A1 re-check R1: rotation destroys the activity, not the entries it keeps — the top screen is resumed again. */
    @Test fun theTopScreenIsResumedAgainAfterRecreation() {
        startComposeResourcesProvider()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(Lifecycle.State.RESUMED, controller.get().topNavEntryLifecycleState())
        controller.recreate()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(Lifecycle.State.RESUMED, controller.get().topNavEntryLifecycleState(), "after recreate()")
        controller.pause()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(Lifecycle.State.STARTED, controller.get().topNavEntryLifecycleState(), "it follows the new activity")
        controller.stop().destroy()
    }

    @Test fun readinessCountsEveryCheckThatIsNotFine() {
        val fine = RingingCapabilities(sdkInt = 35, exactAlarm = true, fullScreenIntent = true, notifications = true, alarmVolume = 5,
            ringingChannelEnabled = true, dndBlocksAlarms = false, ignoringBatteryOptimizations = true)
        assertTrue(fine.states(notificationsNeverAsked = false).values.all { it == ReadinessState.OK })
        val bad = fine.copy(exactAlarm = false, ringingChannelEnabled = false, fullScreenIntent = false, alarmVolume = 0, dndBlocksAlarms = true, ignoringBatteryOptimizations = false)
        assertEquals(
            mapOf(
                ReadinessIssue.EXACT_ALARM to ReadinessState.OFF, ReadinessIssue.NOTIFICATIONS to ReadinessState.OFF,
                ReadinessIssue.FULL_SCREEN_INTENT to ReadinessState.OFF, ReadinessIssue.ALARM_VOLUME to ReadinessState.OFF,
                ReadinessIssue.BATTERY_OPTIMIZATION to ReadinessState.CHECK, ReadinessIssue.DO_NOT_DISTURB to ReadinessState.LIMITED,
            ),
            bad.states(notificationsNeverAsked = false),
        )
        val notAsked = fine.copy(notifications = false).states(notificationsNeverAsked = true)
        assertEquals(ReadinessState.ASK, notAsked[ReadinessIssue.NOTIFICATIONS], "Android 13+ before the prompt: 허용 필요")
    }

    /**
     * The app's own theme (the S24+ first run showed the device default's action bar and a black status bar): no action bar, the
     * bars transparent from the first frame and the window the design's first sky (dawn s1), so no white or grey flash before
     * Compose draws; the ringing screen's theme is the same one, full screen.
     */
    @Test fun theWindowIsTheSkysFromTheFirstFrame() {
        startComposeResourcesProvider()
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(activity.actionBar, "no action bar")
        assertEquals(DAWN_S1, (activity.window.decorView.background as? ColorDrawable)?.color, "the first sky behind the first frame")
        val pm = activity.packageManager
        assertEquals(app.larmu.R.style.Theme_Larmu, pm.getApplicationInfo(activity.packageName, 0).theme, "the application's theme")
        val ringing = pm.getActivityInfo(ComponentName(activity, app.larmu.engine.AlarmActivity::class.java), 0).themeResource
        assertEquals(app.larmu.R.style.Theme_Larmu_Ringing, ringing)
        for (theme in listOf(app.larmu.R.style.Theme_Larmu, ringing)) {
            val a = activity.obtainStyledAttributes(theme, intArrayOf(android.R.attr.windowBackground, android.R.attr.windowActionBar,
                android.R.attr.statusBarColor, android.R.attr.navigationBarColor))
            try {
                assertEquals(DAWN_S1, a.getColor(0, 0))
                assertFalse(a.getBoolean(1, true), "no action bar")
                assertEquals(Color.TRANSPARENT to Color.TRANSPARENT, a.getColor(2, -1) to a.getColor(3, -1), "transparent bars before the first frame")
            } finally {
                a.recycle()
            }
        }
    }

    private companion object {
        /** tokens.json sky.dawn.s1 (design/final's first screen). */
        val DAWN_S1 = 0xFF0A1130.toInt()
    }
}
