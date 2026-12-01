package app.larmu.ui

import android.app.Activity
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
            ReadinessIssue.BATTERY_OPTIMIZATION to Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
            ReadinessIssue.DO_NOT_DISTURB to Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS,
            ReadinessIssue.NOTIFICATIONS to Settings.ACTION_APP_NOTIFICATION_SETTINGS,
        )
        for ((check, action) in expected) {
            assertTrue(fixes.openFix(check), "$check")
            val intent = opened()
            assertEquals(action, intent.action, "$check")
            if (check == ReadinessIssue.EXACT_ALARM || check == ReadinessIssue.FULL_SCREEN_INTENT) assertEquals("package:${activity.packageName}", intent.dataString)
        }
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
