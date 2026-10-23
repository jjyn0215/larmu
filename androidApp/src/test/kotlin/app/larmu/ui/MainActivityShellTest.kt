package app.larmu.ui

import android.content.ContentProvider
import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import androidx.test.core.app.ApplicationProvider
import app.larmu.MainActivity
import app.larmu.engine.RingingCapabilities
import app.larmu.ui.platform.ReadinessIssue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A1 on Android: MainActivity hosts the shared shell (ports wired, Compose MP strings and the asset font loaded,
 * lifecycle effects running) and survives a configuration change; readiness maps every non-fine check.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainActivityShellTest {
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

    @Test fun readinessCountsEveryCheckThatIsNotFine() {
        val fine = RingingCapabilities(sdkInt = 35, exactAlarm = true, fullScreenIntent = true, notifications = true, alarmVolume = 5,
            ringingChannelEnabled = true, dndActive = false, ignoringBatteryOptimizations = true)
        assertTrue(fine.issues().isEmpty())
        val bad = fine.copy(exactAlarm = false, ringingChannelEnabled = false, fullScreenIntent = false, alarmVolume = 0, dndActive = true, ignoringBatteryOptimizations = false)
        assertEquals(ReadinessIssue.entries.toSet(), bad.issues())
    }
}
