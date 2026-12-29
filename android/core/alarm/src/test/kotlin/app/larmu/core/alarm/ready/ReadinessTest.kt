package app.larmu.core.alarm.ready

import android.Manifest
import android.app.ActivityManager
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.media.AudioManager
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import app.larmu.core.alarm.FakeOsAlarms
import app.larmu.core.alarm.ring.RingingNotifications
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * 울림 준비's rules (the design's `rstate` for each check) and what the system is asked: exact alarms as the alarm core sees
 * them, notifications and the ringing channel, never asked (허용 필요) or denied (꺼짐), the alarm volume, battery optimization
 * (확인 필요) and the person's battery restriction (제한됨).
 */
@RunWith(RobolectricTestRunner::class)
class ReadinessTest {
    private val ready = ReadyFacts(
        exactAllowed = true,
        notificationsEnabled = true,
        ringingChannelImportance = NotificationManager.IMPORTANCE_HIGH,
        notificationsAskable = false,
        fullScreenAllowed = true,
        alarmVolume = 5,
        ignoringBatteryOptimizations = true,
        backgroundRestricted = false,
    )

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val os = FakeOsAlarms()
    private val store = MemoryReadinessStore()
    private val reader = AndroidReadinessReader(app, os, store)

    @Test
    fun allAllowedIsReady() {
        val readiness = Readiness.of(ready)
        assertEquals(ReadyItem.entries.associateWith { ReadyState.OK }, readiness.states)
        assertEquals(emptyList<ReadyItem>(), readiness.issues)
    }

    @Test
    fun eachCheckTakesItsState() {
        fun state(item: ReadyItem, facts: ReadyFacts) = Readiness.of(facts).state(item)
        assertEquals(ReadyState.OFF, state(ReadyItem.EXACT, ready.copy(exactAllowed = false)))
        assertEquals(ReadyState.ASK, state(ReadyItem.NOTIFICATIONS, ready.copy(notificationsEnabled = false, notificationsAskable = true)))
        assertEquals(ReadyState.OFF, state(ReadyItem.NOTIFICATIONS, ready.copy(notificationsEnabled = false)))
        // A blocked ringing channel is off even though notifications are on: the prompt cannot fix it.
        assertEquals(ReadyState.OFF, state(ReadyItem.NOTIFICATIONS, ready.copy(ringingChannelImportance = NotificationManager.IMPORTANCE_NONE, notificationsAskable = true)))
        assertEquals(ReadyState.OFF, state(ReadyItem.FULL_SCREEN, ready.copy(fullScreenAllowed = false)))
        assertEquals(ReadyState.OFF, state(ReadyItem.VOLUME, ready.copy(alarmVolume = 0)))
        assertEquals(ReadyState.CHECK, state(ReadyItem.BATTERY, ready.copy(ignoringBatteryOptimizations = false)))
        assertEquals(ReadyState.LIMITED, state(ReadyItem.BATTERY, ready.copy(backgroundRestricted = true)))
        assertEquals(ReadyState.LIMITED, state(ReadyItem.BATTERY, ready.copy(ignoringBatteryOptimizations = false, backgroundRestricted = true)))
    }

    @Test
    fun theIssuesComeInTheDesignsOrder() {
        val readiness = Readiness.of(ready.copy(ignoringBatteryOptimizations = false, exactAllowed = false, notificationsEnabled = false))
        assertEquals(listOf(ReadyItem.EXACT, ReadyItem.NOTIFICATIONS, ReadyItem.FULL_SCREEN, ReadyItem.BATTERY), readiness.issues)
    }

    @Test
    fun theReaderAsksTheSystem() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, true)
        app.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, 4, 0)
        // SDK 35 asks the notification service for the full-screen intent; Robolectric's (no shadow for it) answers no.
        assertEquals(ready.copy(alarmVolume = 4, fullScreenAllowed = false), reader.read())

        os.exact = false
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        app.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, 0, 0)
        shadowOf(app.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, false)
        shadowOf(app.getSystemService(ActivityManager::class.java)).setBackgroundRestricted(true)
        val facts = reader.read()
        assertEquals(
            ready.copy(
                exactAllowed = false,
                notificationsEnabled = false,
                fullScreenAllowed = false,
                alarmVolume = 0,
                ignoringBatteryOptimizations = false,
                backgroundRestricted = true,
            ),
            facts,
        )
        assertEquals(ReadyItem.entries, Readiness.of(facts).issues)
    }

    @Test
    fun notificationsNeverAskedAreAskedForOnceDeniedTheyAreOff() {
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        val monitor = ReadinessMonitor(reader, store)
        assertEquals(ReadyState.ASK, monitor.refresh().state(ReadyItem.NOTIFICATIONS))

        monitor.askingNotifications()
        assertEquals(ReadyState.OFF, monitor.refresh().state(ReadyItem.NOTIFICATIONS))
        assertEquals(ReadyState.OFF, monitor.readiness.value?.state(ReadyItem.NOTIFICATIONS))
    }

    @Test
    fun theRingingChannelBlockedIsNotificationsAndFullScreenOffAndBelowHighIsFullScreenOff() {
        // Blocked: no notification, so no full-screen intent either (the permission granted or not); both fixes are the channel's.
        val blocked = Readiness.of(ready.copy(ringingChannelImportance = NotificationManager.IMPORTANCE_NONE))
        assertEquals(listOf(ReadyItem.NOTIFICATIONS, ReadyItem.FULL_SCREEN), blocked.issues)
        assertEquals(ReadyState.OFF, blocked.state(ReadyItem.FULL_SCREEN))
        assertEquals(setOf(ReadyItem.NOTIFICATIONS, ReadyItem.FULL_SCREEN), blocked.byChannel)
        val blockedNoPermission = Readiness.of(ready.copy(ringingChannelImportance = NotificationManager.IMPORTANCE_NONE, fullScreenAllowed = false))
        assertEquals(ReadyState.OFF, blockedNoPermission.state(ReadyItem.FULL_SCREEN))
        assertEquals("the permission's page first", setOf(ReadyItem.NOTIFICATIONS), blockedNoPermission.byChannel)

        // Shown, but Android opens no full-screen intent for a channel below high (and it does not pop on screen), on every version.
        for (importance in listOf(NotificationManager.IMPORTANCE_DEFAULT, NotificationManager.IMPORTANCE_LOW, NotificationManager.IMPORTANCE_MIN)) {
            val low = Readiness.of(ready.copy(ringingChannelImportance = importance))
            assertEquals("importance $importance", listOf(ReadyItem.FULL_SCREEN), low.issues)
            assertEquals(ReadyState.OFF, low.state(ReadyItem.FULL_SCREEN))
            assertEquals(setOf(ReadyItem.FULL_SCREEN), low.byChannel)
        }
        assertEquals(emptyList<ReadyItem>(), Readiness.of(ready.copy(ringingChannelImportance = NotificationManager.IMPORTANCE_MAX)).issues)

        // The full-screen permission off too: its own fix first; the channel's once it is back.
        val both = Readiness.of(ready.copy(ringingChannelImportance = NotificationManager.IMPORTANCE_LOW, fullScreenAllowed = false))
        assertEquals(ReadyState.OFF, both.state(ReadyItem.FULL_SCREEN))
        assertEquals(emptySet<ReadyItem>(), both.byChannel)
        // Notifications off for the app: that is their fix, not the channel's.
        val appOff = Readiness.of(ready.copy(ringingChannelImportance = NotificationManager.IMPORTANCE_NONE, notificationsEnabled = false))
        assertEquals(emptySet<ReadyItem>(), appOff.byChannel)
        assertEquals(setOf(ReadyItem.FULL_SCREEN), appOff.byNotifications)
    }

    @Test
    fun theAppsNotificationsOffAreFullScreenOffTooFixedByTheNotifications() {
        for (askable in listOf(true, false)) {
            val off = Readiness.of(ready.copy(notificationsEnabled = false, notificationsAskable = askable))
            assertEquals("askable $askable", listOf(ReadyItem.NOTIFICATIONS, ReadyItem.FULL_SCREEN), off.issues)
            assertEquals(ReadyState.OFF, off.state(ReadyItem.FULL_SCREEN))
            assertEquals(setOf(ReadyItem.FULL_SCREEN), off.byNotifications)
            assertEquals(emptySet<ReadyItem>(), off.byChannel)
        }
        // The full-screen permission off too: its own page first, the notifications' once it is back.
        val both = Readiness.of(ready.copy(notificationsEnabled = false, fullScreenAllowed = false))
        assertEquals(ReadyState.OFF, both.state(ReadyItem.FULL_SCREEN))
        assertEquals(emptySet<ReadyItem>(), both.byNotifications)
        assertEquals(emptySet<ReadyItem>(), Readiness.of(ready).byNotifications)
    }

    @Test
    fun theReaderReadsTheRingingChannelsImportance() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val notifications = app.getSystemService(NotificationManager::class.java)
        assertEquals("not made yet: what it is made with", NotificationManager.IMPORTANCE_HIGH, reader.read().ringingChannelImportance)
        for (importance in listOf(NotificationManager.IMPORTANCE_HIGH, NotificationManager.IMPORTANCE_LOW, NotificationManager.IMPORTANCE_NONE)) {
            notifications.createNotificationChannel(NotificationChannel(RingingNotifications.CHANNEL_RINGING, "Ringing", importance))
            assertEquals(importance, reader.read().ringingChannelImportance)
        }
        assertEquals(ReadyState.OFF, Readiness.of(reader.read()).state(ReadyItem.NOTIFICATIONS))
    }

    @Test
    fun aSaveOffersReadinessOnceWhenSomethingIsToCheckAndAlwaysWhenLimited() {
        val facts = object : ReadinessReader {
            var now = ready
            override fun read() = now
        }
        val monitor = ReadinessMonitor(facts, store)
        assertFalse("nothing to check", monitor.offerOnSave(limited = false))
        assertFalse(store.firstSaveOffered)

        facts.now = ready.copy(ignoringBatteryOptimizations = false)
        assertTrue(monitor.offerOnSave(limited = false))
        assertFalse("once", monitor.offerOnSave(limited = false))
        assertTrue("registered without the exact permission", monitor.offerOnSave(limited = true))
    }
}

class MemoryReadinessStore : ReadinessStore {
    override var notificationsAsked = false
    override var firstSaveOffered = false
}
