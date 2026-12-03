package app.larmu.ui

import android.app.Application
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.TimeZone
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * DI-06: while collected, one receiver for both the zone and the clock change; a zone change drops the process's default zone
 * first (the next read is the new one); cancelled, the receiver goes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TimeChangesTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val before: TimeZone = TimeZone.getDefault()

    @After fun restore() = TimeZone.setDefault(before)

    /** This flow's receivers (the manifest's RecoveryReceiver hears the same broadcasts for the engine). */
    private fun ours() = shadowOf(context).registeredReceivers.filter { r ->
        r.broadcastReceiver.javaClass.name.startsWith(TimeChanges::class.java.name) && TimeChanges.ACTIONS.all { r.intentFilter.hasAction(it) }
    }

    @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
    @Test fun bothBroadcastsAreHeardTheZoneIsReadAgainAndCancellingUnregisters() {
        var heard = 0
        val job = GlobalScope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) { TimeChanges.flow(context).collect { heard++ } }
        assertEquals(1, ours().size, "one receiver for TIMEZONE_CHANGED and TIME_SET")

        val sentinel = TimeZone.getTimeZone("Pacific/Chatham")
        TimeZone.setDefault(sentinel)
        context.sendBroadcast(Intent(Intent.ACTION_TIME_CHANGED))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, heard)
        assertEquals(sentinel.id, TimeZone.getDefault().id, "a clock change leaves the zone as it is")

        context.sendBroadcast(Intent(Intent.ACTION_TIMEZONE_CHANGED))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, heard)
        assertNotEquals(sentinel.id, TimeZone.getDefault().id, "the default zone was dropped: it is read again from the system")

        job.cancel()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(ours().isEmpty(), "cancelled: unregistered")
    }
}
