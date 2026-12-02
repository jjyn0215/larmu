package app.larmu.ui

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.provider.Settings
import app.larmu.engine.EngineCore
import app.larmu.engine.TestRings
import app.larmu.ui.platform.AndroidPermissions
import app.larmu.ui.platform.EndedTestRing
import app.larmu.ui.platform.ReadinessIssue
import kotlinx.datetime.Instant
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

/** A2 준비 상태 해결 (A1 review L3): the right system screen per check, the prompt only while Android shows it, fallbacks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidPermissionsTest {
    private val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()

    private fun opened(): Intent = shadowOf(activity).nextStartedActivity

    @Test fun eachCheckOpensItsSystemScreen() {
        val fixes = AndroidPermissions(activity, askNotifications = null, ringingChannel = null)
        val expected = mapOf(
            ReadinessIssue.EXACT_ALARM to Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
            ReadinessIssue.FULL_SCREEN_INTENT to Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
            ReadinessIssue.ALARM_VOLUME to Settings.ACTION_SOUND_SETTINGS,
            ReadinessIssue.BATTERY_OPTIMIZATION to Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            ReadinessIssue.DO_NOT_DISTURB to Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS,
            ReadinessIssue.NOTIFICATIONS to Settings.ACTION_APP_NOTIFICATION_SETTINGS,
        )
        for ((check, action) in expected) {
            assertTrue(fixes.openFix(check), "$check")
            val intent = opened()
            assertEquals(action, intent.action, "$check")
            if (check in setOf(ReadinessIssue.EXACT_ALARM, ReadinessIssue.FULL_SCREEN_INTENT, ReadinessIssue.BATTERY_OPTIMIZATION)) {
                assertEquals("package:${activity.packageName}", intent.dataString, "$check: Larmu's own screen")
            }
            if (check == ReadinessIssue.NOTIFICATIONS) assertEquals(activity.packageName, intent.getStringExtra(Settings.EXTRA_APP_PACKAGE))
        }
    }

    @Test fun eachCheckTriesLarmusOwnScreenFirstThenTheAppDetailsThenSettings() {
        val pkg = "app.larmu"
        fun plan(check: ReadinessIssue, sdk: Int = 35, channel: String? = null) =
            AndroidPermissions.fixScreens(check, pkg, sdk, channel).map { it.action to it.dataString }
        val details = Settings.ACTION_APPLICATION_DETAILS_SETTINGS to "package:$pkg"
        val settings = Settings.ACTION_SETTINGS to null
        assertEquals(listOf(details, Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS to null, settings), plan(ReadinessIssue.BATTERY_OPTIMIZATION))
        assertEquals(listOf(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM to "package:$pkg", details, settings), plan(ReadinessIssue.EXACT_ALARM))
        assertEquals(listOf(details, settings), plan(ReadinessIssue.EXACT_ALARM, sdk = 30), "no exact-alarm screen before Android 12")
        assertEquals(listOf(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT to "package:$pkg", details, settings), plan(ReadinessIssue.FULL_SCREEN_INTENT))
        assertEquals(listOf(details, settings), plan(ReadinessIssue.FULL_SCREEN_INTENT, sdk = 33))
        assertEquals(listOf(Settings.ACTION_APP_NOTIFICATION_SETTINGS to null, details, settings), plan(ReadinessIssue.NOTIFICATIONS))
        assertEquals(listOf(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS to null, Settings.ACTION_APP_NOTIFICATION_SETTINGS to null, details, settings),
            plan(ReadinessIssue.NOTIFICATIONS, channel = "ringing"), "the channel page, then the app's notification settings")
        val channel = AndroidPermissions.fixScreens(ReadinessIssue.NOTIFICATIONS, pkg, 35, "ringing").first()
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, channel.action, "only the ringing channel is off: that channel")
        assertEquals("ringing", channel.getStringExtra(Settings.EXTRA_CHANNEL_ID))
        assertEquals(pkg, channel.getStringExtra(Settings.EXTRA_APP_PACKAGE))
        assertEquals(listOf(Settings.ACTION_SOUND_SETTINGS to null, details, settings), plan(ReadinessIssue.ALARM_VOLUME))
        assertEquals(listOf(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS to null, details, settings), plan(ReadinessIssue.DO_NOT_DISTURB))
        // Settings' highlight: Larmu in the battery list, the alarm volume slider in sound.
        val list = AndroidPermissions.fixScreens(ReadinessIssue.BATTERY_OPTIMIZATION, pkg, 35)[1]
        assertEquals(pkg, list.getStringExtra(":settings:fragment_args_key"))
        assertEquals(pkg, list.getBundleExtra(":settings:show_fragment_args")?.getString(":settings:fragment_args_key"))
        assertEquals("alarm_volume", AndroidPermissions.fixScreens(ReadinessIssue.ALARM_VOLUME, pkg, 35)[0].getStringExtra(":settings:fragment_args_key"))
    }

    @Test fun onlyTheRingingChannelOffOpensThatChannelElseTheAppNotifications() {
        val manager = activity.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("ringing", "Ringing", NotificationManager.IMPORTANCE_NONE))
        val fixes = AndroidPermissions(activity, askNotifications = null, ringingChannel = "ringing")
        assertTrue(fixes.openFix(ReadinessIssue.NOTIFICATIONS))
        val channel = opened()
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, channel.action, "notifications on, the ringing channel off: that channel")
        assertEquals("ringing", channel.getStringExtra(Settings.EXTRA_CHANNEL_ID))
        assertEquals(activity.packageName, channel.getStringExtra(Settings.EXTRA_APP_PACKAGE))

        shadowOf(manager).setNotificationsEnabled(false)
        assertTrue(fixes.openFix(ReadinessIssue.NOTIFICATIONS))
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, opened().action, "the app's notifications off: the app's settings, not the channel")

        shadowOf(manager).setNotificationsEnabled(true)
        // (A deleted channel comes back with the user's settings, as on Android: another channel that is on.)
        manager.createNotificationChannel(NotificationChannel("loud", "Ringing", NotificationManager.IMPORTANCE_HIGH))
        assertTrue(AndroidPermissions(activity, askNotifications = null, ringingChannel = "loud").openFix(ReadinessIssue.NOTIFICATIONS))
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, opened().action, "the channel on: the app's settings")
    }

    @Test fun aMakerWithoutTheChannelPageGetsTheAppNotificationSettings() {
        shadowOf(activity.application).checkActivities(true)
        val manager = activity.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("ringing", "Ringing", NotificationManager.IMPORTANCE_NONE))
        val app = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        shadowOf(activity.packageManager).addResolveInfoForIntent(app, ResolveInfo().apply {
            activityInfo = ActivityInfo().apply { packageName = "com.android.settings"; name = "AppNotifications" }
        })
        assertTrue(AndroidPermissions(activity, ringingChannel = "ringing").openFix(ReadinessIssue.NOTIFICATIONS))
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, opened().action)
    }

    @Test fun batteryFallsBackToTheHighlightedListWhenTheAppDetailsDoNotOpen() {
        shadowOf(activity.application).checkActivities(true)
        val list = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        shadowOf(activity.packageManager).addResolveInfoForIntent(list, ResolveInfo().apply {
            activityInfo = ActivityInfo().apply { packageName = "com.android.settings"; name = "BatteryList" }
        })
        assertTrue(AndroidPermissions(activity).openFix(ReadinessIssue.BATTERY_OPTIMIZATION))
        val opened = opened()
        assertEquals(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, opened.action)
        assertEquals(activity.packageName, opened.getStringExtra(":settings:fragment_args_key"))
    }

    @Test fun notificationsPromptOnceThenTheSettings() {
        var prompts = 0
        val fixes = AndroidPermissions(activity, askNotifications = { prompts++ }, ringingChannel = null)
        assertTrue(AndroidPermissions.notificationsNeverAsked(activity), "허용 필요 before the first prompt")
        assertTrue(fixes.openFix(ReadinessIssue.NOTIFICATIONS))
        assertEquals(1, prompts)
        assertNull(shadowOf(activity).nextStartedActivity, "the runtime prompt, no settings screen")
        assertFalse(AndroidPermissions.notificationsNeverAsked(activity))
        // Denied without a second ask from Android (no rationale): the app's notification settings.
        assertTrue(fixes.openFix(ReadinessIssue.NOTIFICATIONS))
        assertEquals(1, prompts)
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, opened().action)
    }

    @Test fun aMissingScreenFallsBackToTheAppDetailsOrSaysSo() {
        shadowOf(activity.application).checkActivities(true) // nothing resolves unless registered: startActivity throws
        val fixes = AndroidPermissions(activity, askNotifications = null, ringingChannel = null)
        assertFalse(fixes.openFix(ReadinessIssue.DO_NOT_DISTURB), "nothing could be opened: the screen says so")
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply { data = android.net.Uri.parse("package:${activity.packageName}") }
        shadowOf(activity.packageManager).addResolveInfoForIntent(details, ResolveInfo().apply {
            activityInfo = ActivityInfo().apply { packageName = "com.android.settings"; name = "AppDetails" }
        })
        assertTrue(fixes.openFix(ReadinessIssue.EXACT_ALARM), "OEM without the exact-alarm screen")
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, opened().action)
    }

    @Test fun onlyTheLatestFinishedTestIsAskedAbout() {
        fun end(kind: EngineCore.RingEndKind, at: String) = EngineCore.RingEnd(kind, Instant.parse(at))
        val (ask, closed) = chooseEndedTest(mapOf(
            "old" to end(EngineCore.RingEndKind.DISMISSED, "2026-10-23T07:00:00Z"),
            "never" to end(EngineCore.RingEndKind.NOT_RUNG, "2026-10-23T07:30:00Z"),
            "latest" to end(EngineCore.RingEndKind.TIMED_OUT, "2026-10-23T08:00:00Z"),
        ))
        assertEquals(EndedTestRing("latest", timedOut = true), ask)
        assertEquals(mapOf("old" to TestRings.Result.SUPERSEDED, "never" to TestRings.Result.NOT_RUNG), closed)
        assertEquals(null to emptyMap(), chooseEndedTest(emptyMap()))
    }

    /** 2026-12-02: a test rung vibration only (the result's test of a 진동 alarm) had nothing to hear — 소리가 들렸나요 is not asked. */
    @Test fun aVibrationOnlyTestIsNotAskedWhetherItWasHeard() {
        fun end(kind: EngineCore.RingEndKind, at: String) = EngineCore.RingEnd(kind, Instant.parse(at))
        val ends = mapOf("old" to end(EngineCore.RingEndKind.DISMISSED, "2026-10-23T07:00:00Z"), "buzz" to end(EngineCore.RingEndKind.DISMISSED, "2026-10-23T08:00:00Z"))
        assertEquals(null to mapOf("old" to TestRings.Result.SUPERSEDED, "buzz" to TestRings.Result.NO_ANSWER), chooseEndedTest(ends, vibrateOnly = setOf("buzz")))
        assertEquals(EndedTestRing("buzz", timedOut = false) to mapOf("old" to TestRings.Result.SUPERSEDED), chooseEndedTest(ends, vibrateOnly = setOf("old")),
            "only the one asked about matters")
        val timedOut = mapOf("buzz" to end(EngineCore.RingEndKind.TIMED_OUT, "2026-10-23T08:00:00Z"))
        assertEquals(EndedTestRing("buzz", timedOut = true) to emptyMap(), chooseEndedTest(timedOut, vibrateOnly = setOf("buzz")), "its 10-minute notice still shows")
    }
}
