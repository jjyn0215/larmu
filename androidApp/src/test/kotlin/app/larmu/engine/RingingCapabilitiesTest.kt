package app.larmu.engine

import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * A2 review L2: Do Not Disturb counts against readiness only when it lets no alarm through. The user's default policy
 * is what the public API gives; schedule modes with their own policy (bedtime, Samsung modes) are a device check.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RingingCapabilitiesTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val notifications = context.getSystemService(NotificationManager::class.java)

    private fun blocks(filter: Int, categories: Int = NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS): Boolean {
        shadowOf(notifications).setNotificationPolicyAccessGranted(true)
        notifications.setNotificationPolicy(NotificationManager.Policy(categories, 0, 0))
        notifications.setInterruptionFilter(filter)
        return RingingCapabilities.read(context).dndBlocksAlarms
    }

    @Test fun onlyAFilterThatSilencesAlarmsCounts() {
        assertEquals(false, blocks(NotificationManager.INTERRUPTION_FILTER_ALL), "DND off")
        assertEquals(false, blocks(NotificationManager.INTERRUPTION_FILTER_ALARMS), "alarms only")
        assertEquals(false, blocks(NotificationManager.INTERRUPTION_FILTER_PRIORITY), "priority with alarms allowed")
        assertEquals(true, blocks(NotificationManager.INTERRUPTION_FILTER_PRIORITY, categories = NotificationManager.Policy.PRIORITY_CATEGORY_CALLS), "priority without alarms")
        assertEquals(true, blocks(NotificationManager.INTERRUPTION_FILTER_NONE), "total silence")
    }

    /**
     * P0 2026-12-02 (S24+: notifications not allowed on a fresh install): the system suppresses the ringing notification and
     * its full-screen intent, so a ring has no screen (limited) — logged at the ring (RING_SCREEN) and said on 오늘.
     */
    @Test fun withoutNotificationsARingShowsNoScreen() {
        val all = RingingCapabilities(sdkInt = 37, exactAlarm = true, fullScreenIntent = true, notifications = true, alarmVolume = 5)
        assertEquals(RingScreen.FULL_SCREEN, all.ringScreen)
        assertEquals(RingScreen.HEADS_UP, all.copy(fullScreenIntent = false).ringScreen, "unlocked heads-up with its buttons only")
        assertEquals(RingScreen.NONE, all.copy(notifications = false).ringScreen)
        assertEquals(RingScreen.NONE, all.copy(ringingChannelEnabled = false).ringScreen, "the ringing channel blocked")
        assertEquals(RingScreen.NONE, all.copy(notifications = false, fullScreenIntent = false).ringScreen)
        shadowOf(notifications).setNotificationsEnabled(false)
        assertEquals(RingScreen.NONE, RingingCapabilities.read(context).ringScreen, "read from the system")
    }
}
