package app.larmu.core.alarm

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.alarm.ring.AndroidRinger
import app.larmu.core.alarm.ring.Ring
import app.larmu.core.alarm.ring.RingAction
import app.larmu.core.alarm.ring.RingingNotifications
import app.larmu.core.alarm.ring.RingingTexts
import app.larmu.core.data.RingMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Instant

/**
 * The ringing notification's buttons (ADR 0038): each ring's own PendingIntents, its cycle in their identity, so the button of an
 * earlier cycle tells that cycle (and is refused, `STALE_CYCLE`), and a ring's buttons are cancelled once it ends. Its lock
 * screen version names no alarm.
 */
@RunWith(RobolectricTestRunner::class)
class RingingNotificationsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val texts = object : RingingTexts {
        override fun title(ring: Ring) = ring.title ?: generic()
        override fun generic() = "Alarm"
        override fun ringing() = "Ringing"
        override fun alsoRinging(others: Int) = "$others more"
        override fun snooze(minutes: Int) = "Again in $minutes min"
        override fun dismiss() = "Stop"
        override fun channelName(channelId: String) = channelId
    }
    private val notifications = RingingNotifications(context, texts)
    private val at = Instant.parse("2026-12-21T22:00:00Z")
    private val occurrence = "0b6c0f6e-6c3e-5a59-9a39-6a0d2d6f8f11"

    /** The ring of [cycle]: the same occurrence rings again after a snooze with a new cycle. */
    private fun ring(cycle: String) = Ring(
        occurrenceId = occurrence,
        alarmId = "alarm",
        cycleId = cycle,
        title = "Wake",
        plannedAt = at,
        startedAt = at,
        until = at.plusSeconds(600),
        mode = RingMode.SOUND,
        soundId = "dawn",
        snoozeMinutes = 5,
        snoozesLeft = 3,
        canSnooze = true,
    )

    private fun Notification.buttons(): Map<String, PendingIntent> = actions.associate { it.title.toString() to it.actionIntent }

    private fun buttonIntent(cycle: String, action: RingAction): PendingIntent? = PendingIntent.getBroadcast(
        context,
        0,
        android.content.Intent(context, app.larmu.engine.AlarmActionReceiver::class.java)
            .setAction(RingingNotifications.ACTION_ALARM)
            .setData(RingingNotifications.actionUri(action, occurrence, cycle)),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE,
    )

    @Test
    fun eachCycleHasButtonsOfItsOwn() {
        val first = notifications.ringing(ring("cycle-1"), 1, shown = false).buttons()
        // Snoozed, and the occurrence rings again: the notification of the new cycle.
        val second = notifications.ringing(ring("cycle-2"), 1, shown = false).buttons()
        assertEquals(listOf("Again in 5 min", "Stop"), first.keys.toList())
        for ((label, action) in listOf("Again in 5 min" to RingAction.SNOOZE, "Stop" to RingAction.DISMISS)) {
            val earlier = first.getValue(label)
            val later = second.getValue(label)
            assertNotEquals("$label: a PendingIntent of each cycle", earlier, later)
            assertFalse(shadowOf(earlier).savedIntent.filterEquals(shadowOf(later).savedIntent))
            // What the earlier button sends is still its own cycle's: the later notification did not update it.
            assertEquals(RingingNotifications.actionUri(action, occurrence, "cycle-1"), shadowOf(earlier).savedIntent.data)
            assertEquals(RingingNotifications.actionUri(action, occurrence, "cycle-2"), shadowOf(later).savedIntent.data)
            assertTrue(shadowOf(earlier).isBroadcast)
        }
        // The same ring's notification again (another ring joined, the screen came to the front) keeps its buttons.
        val again = notifications.ringing(ring("cycle-2"), 2, shown = true).buttons()
        assertEquals(second.getValue("Stop"), again.getValue("Stop"))
    }

    @Test
    fun theButtonsOfARingThatEndedAreCancelled() {
        val first = notifications.ringing(ring("cycle-1"), 1, shown = false).buttons()
        val second = notifications.ringing(ring("cycle-2"), 1, shown = false).buttons()
        // The ring of cycle 1 ends (here: snoozed) through the ringer, as the ring controller ends every ring.
        AndroidRinger(context, FakeOsAlarms(), notifications, NoLog).stop(ring("cycle-1"))
        first.values.forEach { assertTrue(shadowOf(it).isCanceled) }
        assertNull(buttonIntent("cycle-1", RingAction.DISMISS))
        assertNull(buttonIntent("cycle-1", RingAction.SNOOZE))
        second.values.forEach { assertFalse(shadowOf(it).isCanceled) }
        assertNotNull(buttonIntent("cycle-2", RingAction.DISMISS))
    }

    /**
     * PRD 4 (over the lock screen only the generic name), as the old app: private, with a public version that names no alarm.
     * Android shows the public version where the person hides sensitive content on the lock screen; where they show it (the
     * default) the private one shows, name and all, and an app cannot force the redaction (a channel's lock screen visibility
     * the app sets is reset by the system).
     */
    @Test
    fun theLockScreenVersionNamesNoAlarm() {
        val service = notifications.ringing(ring("cycle-1"), 1, shown = false)
        notifications.showLimited(ring("cycle-1"))
        val limited = shadowOf(context.getSystemService(android.app.NotificationManager::class.java))
            .getNotification(RingingNotifications.limitedId(occurrence))
        for (notification in listOf(service, limited)) {
            assertEquals("Wake", notification.extras.getString(Notification.EXTRA_TITLE))
            assertEquals(Notification.VISIBILITY_PRIVATE, notification.visibility)
            val public = checkNotNull(notification.publicVersion)
            assertEquals("Alarm", public.extras.getString(Notification.EXTRA_TITLE))
            assertFalse(public.extras.keySet().any { public.extras.get(it)?.toString()?.contains("Wake") == true })
        }
    }
}
