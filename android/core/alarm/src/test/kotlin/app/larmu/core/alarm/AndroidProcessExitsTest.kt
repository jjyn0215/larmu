package app.larmu.core.alarm

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowActivityManager.ApplicationExitInfoBuilder

/** The app's previous exit from `getHistoricalProcessExitReasons`: only an unhandled force-stop of the main process counts. */
@RunWith(RobolectricTestRunner::class)
class AndroidProcessExitsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val activityManager = shadowOf(context.getSystemService(ActivityManager::class.java))
    private val exits = AndroidProcessExits(context)

    /** Android lists the most recent exit first; the shadow puts the latest added first. */
    private fun exited(reason: Int, at: Long, process: String = context.packageName) = activityManager.addApplicationExitInfo(
        ApplicationExitInfoBuilder.newBuilder().setProcessName(process).setPid(at.toInt()).setReason(reason).setTimestamp(at).build(),
    )

    @Test
    fun noExitYet() = assertEquals(PreviousExit.Kept, exits.previous())

    @Test
    fun aForceStopCountsUntilHandled() {
        exited(ApplicationExitInfo.REASON_USER_REQUESTED, 1_000)
        val forceStop = PreviousExit.ForceStopped(1_000)
        assertEquals(forceStop, exits.previous())
        exits.handled(forceStop)
        assertEquals(PreviousExit.Kept, exits.previous())
        assertEquals("kept across processes", PreviousExit.Kept, AndroidProcessExits(context).previous())

        exited(ApplicationExitInfo.REASON_USER_REQUESTED, 2_000)
        assertEquals("a later force-stop counts again", PreviousExit.ForceStopped(2_000), exits.previous())
    }

    @Test
    fun onlyTheLatestExitCounts() {
        exited(ApplicationExitInfo.REASON_USER_REQUESTED, 1_000)
        exited(ApplicationExitInfo.REASON_LOW_MEMORY, 2_000)
        assertEquals(PreviousExit.Kept, exits.previous())
    }

    @Test
    fun anotherProcessOfThePackageIsNotTheApp() {
        exited(ApplicationExitInfo.REASON_LOW_MEMORY, 1_000)
        exited(ApplicationExitInfo.REASON_USER_REQUESTED, 2_000, process = "${context.packageName}:other")
        assertEquals(PreviousExit.Kept, exits.previous())
    }
}
