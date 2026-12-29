package app.larmu.feature.readiness

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import app.larmu.core.alarm.ready.Readiness
import app.larmu.core.alarm.ready.ReadinessMonitor
import app.larmu.core.alarm.ready.ReadinessReader
import app.larmu.core.alarm.ready.ReadinessStore
import app.larmu.core.alarm.ready.ReadyFacts
import app.larmu.core.alarm.ready.ReadyItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * 울림 준비: every check with its state; one not 정상 says why and opens its system screen (설정 열기, named for a screen reader),
 * notifications marked 필수; notifications never asked show Android's prompt instead, and are then 꺼짐; a device without the
 * screen is told to look in its settings app.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp") // a phone's screen: every check in view
class ReadinessScreenTest {
    @get:Rule
    val compose = createComposeRule()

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

    private val fixed = mutableListOf<ReadyItem>()

    private fun show(facts: ReadyFacts, first: Boolean = false) = compose.setContent {
        ReadinessScreen(first, Readiness.of(facts), SnackbarHostState(), onBack = {}, onFix = { fixed += it })
    }

    @Test
    fun allChecksShowAndOnlyThoseNotOkHaveAFix() {
        show(ready.copy(exactAllowed = false, ignoringBatteryOptimizations = false))
        compose.onNodeWithText("Ring readiness").assertIsDisplayed()
        compose.onNodeWithText("Check permissions and volume so alarms ring on time.").assertIsDisplayed()
        for (name in listOf("Exact alarms", "Notifications", "Full-screen alerts", "Alarm volume", "Battery optimization")) {
            compose.onNodeWithText(name).assertIsDisplayed()
        }
        compose.onAllNodesWithText("OK").assertCountEquals(3)
        compose.onNodeWithText("Off").assertIsDisplayed()
        compose.onNodeWithText("Check").assertIsDisplayed()
        compose.onNodeWithText("Allow exact alarms to ring on time.").assertIsDisplayed()
        compose.onNodeWithText("Some makers pause apps, which can delay alarms").assertIsDisplayed()
        compose.onAllNodesWithText("Allow full-screen alarms on the lock screen.").assertCountEquals(0)
        compose.onAllNodesWithText("Required").assertCountEquals(0)

        compose.onAllNodesWithText("Open settings").assertCountEquals(2)
        compose.onNodeWithContentDescription("Open Battery optimization settings").performClick()
        compose.onNodeWithContentDescription("Open Exact alarms settings").performClick()
        compose.onAllNodesWithContentDescription("Open Notifications settings").assertCountEquals(0)
        assertEquals(listOf(ReadyItem.BATTERY, ReadyItem.EXACT), fixed)
    }

    @Test
    fun notificationsOffAreRequiredAndSayWhatIsAtStake() {
        show(ready.copy(notificationsEnabled = false, notificationsAskable = true))
        compose.onNodeWithText("Needs permission").assertIsDisplayed()
        compose.onNodeWithText("Required").assertIsDisplayed()
        compose.onNodeWithText("If off, no screen shows when an alarm rings.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Open Notifications settings").performClick()
        assertEquals(listOf(ReadyItem.NOTIFICATIONS), fixed)
    }

    @Test
    fun aRestrictedBatteryIsLimited() {
        show(ready.copy(backgroundRestricted = true))
        compose.onNodeWithText("Limited").assertIsDisplayed()
        compose.onNodeWithContentDescription("Open Battery optimization settings").assertIsDisplayed()
    }

    @Test
    fun fromASaveItIsTheCheck() {
        show(ready, first = true)
        compose.onNodeWithText("Check ring readiness").assertIsDisplayed()
        compose.onAllNodesWithText("Open settings").assertCountEquals(0)
    }

    @Test
    fun eachFixOpensItsSystemScreenBestFirst() {
        val app = "app.larmu"
        val pkg = Uri.parse("package:$app")
        fun first(item: ReadyItem, sdk: Int) = fixIntents(app, item, sdk).first()

        first(ReadyItem.EXACT, 31).let {
            assertEquals(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, it.action)
            assertEquals(pkg, it.data)
        }
        assertEquals("below API 31 there is no exact alarm page", Settings.ACTION_APPLICATION_DETAILS_SETTINGS, first(ReadyItem.EXACT, 30).action)
        first(ReadyItem.NOTIFICATIONS, 35).let {
            assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, it.action)
            assertEquals(app, it.getStringExtra(Settings.EXTRA_APP_PACKAGE))
        }
        first(ReadyItem.FULL_SCREEN, 34).let {
            assertEquals(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, it.action)
            assertEquals(pkg, it.data)
        }
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, first(ReadyItem.FULL_SCREEN, 33).action)
        assertEquals(Settings.ACTION_SOUND_SETTINGS, first(ReadyItem.VOLUME, 35).action)
        assertEquals(
            listOf(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, Settings.ACTION_SETTINGS),
            fixIntents(app, ReadyItem.BATTERY, 35).map { it.action },
        )
    }

    @Test
    fun aMissingScreenFallsToTheNext() {
        val started = mutableListOf<String?>()
        val device = object : ContextWrapper(null) {
            override fun startActivity(intent: Intent) {
                if (intent.action != Settings.ACTION_SETTINGS) throw ActivityNotFoundException(intent.action)
                started += intent.action
            }
        }
        assertTrue(device.openFirst(fixIntents("app.larmu", ReadyItem.VOLUME, 35)))
        assertEquals(listOf<String?>(Settings.ACTION_SETTINGS), started)
        assertFalse(device.openFirst(listOf(Intent(Settings.ACTION_SOUND_SETTINGS))))
    }

    @Test
    fun theFixOpensTheScreenAndNotificationsNeverAskedShowAndroidsPrompt() {
        val reader = FakeReader(ready.copy(exactAllowed = false, notificationsEnabled = false, notificationsAskable = true))
        val store = Store()
        val model = ReadinessViewModel(ReadinessMonitor(reader, store))
        val asked = mutableListOf<Any?>()
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                asked += input
                // Denied: Android does not ask again.
                reader.facts = reader.facts.copy(notificationsAskable = !store.notificationsAsked)
                dispatchResult(requestCode, Activity.RESULT_OK, Intent().putExtra("androidx.activity.result.contract.extra.PERMISSION_GRANT_RESULTS", intArrayOf(-1)))
            }
        }
        var context: Context? = null
        compose.setContent {
            context = LocalContext.current
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides object : ActivityResultRegistryOwner {
                override val activityResultRegistry = registry
            }) {
                ReadinessScreen(first = false, onBack = {}, viewModel = model)
            }
        }
        compose.onNodeWithText("Needs permission").assertIsDisplayed()
        compose.onNodeWithContentDescription("Open Notifications settings").performClick()
        compose.waitForIdle()
        assertEquals(listOf<Any?>(Manifest.permission.POST_NOTIFICATIONS), asked)
        assertTrue(store.notificationsAsked)
        compose.onAllNodesWithText("Needs permission").assertCountEquals(0)
        // Exact alarms, notifications, and full-screen alerts (no notification, no full-screen intent).
        compose.onAllNodesWithText("Off").assertCountEquals(3)

        val activity = shadowOf(context as Activity)
        while (activity.nextStartedActivity != null) Unit
        compose.onNodeWithContentDescription("Open Exact alarms settings").performClick()
        assertEquals(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, activity.nextStartedActivity.action)
        compose.onNodeWithContentDescription("Open Notifications settings").performClick()
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, activity.nextStartedActivity.action)
        compose.onNodeWithContentDescription("Open Full-screen alerts settings").performClick()
        assertEquals("the notifications' fix", Settings.ACTION_APP_NOTIFICATION_SETTINGS, activity.nextStartedActivity.action)
        assertNull("asked once only", asked.getOrNull(1))
    }

    @Test
    fun fullScreenOffBecauseNotificationsAreTakesTheNotificationsFix() {
        val reader = FakeReader(ready.copy(notificationsEnabled = false, notificationsAskable = true))
        val store = Store()
        val model = ReadinessViewModel(ReadinessMonitor(reader, store))
        val asked = mutableListOf<Any?>()
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                asked += input
                reader.facts = reader.facts.copy(notificationsAskable = false)
                dispatchResult(requestCode, Activity.RESULT_OK, Intent().putExtra("androidx.activity.result.contract.extra.PERMISSION_GRANT_RESULTS", intArrayOf(-1)))
            }
        }
        var context: Context? = null
        compose.setContent {
            context = LocalContext.current
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides object : ActivityResultRegistryOwner {
                override val activityResultRegistry = registry
            }) {
                ReadinessScreen(first = false, onBack = {}, viewModel = model)
            }
        }
        compose.onNodeWithText("Allow full-screen alarms on the lock screen.").assertIsDisplayed()
        // Never asked: the full-screen row shows Android's notification prompt, as the notifications row does.
        compose.onNodeWithContentDescription("Open Full-screen alerts settings").performClick()
        compose.waitForIdle()
        assertEquals(listOf<Any?>(Manifest.permission.POST_NOTIFICATIONS), asked)

        val activity = shadowOf(context as Activity)
        while (activity.nextStartedActivity != null) Unit
        compose.onNodeWithContentDescription("Open Full-screen alerts settings").performClick()
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, activity.nextStartedActivity.action)

        // The full-screen permission off too: its page first.
        reader.facts = reader.facts.copy(fullScreenAllowed = false)
        model.refresh()
        compose.onNodeWithContentDescription("Open Full-screen alerts settings").performClick()
        assertEquals(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, activity.nextStartedActivity.action)
    }

    @Test
    fun theRingingChannelBelowHighTurnsFullScreenOffAndItsFixIsThatChannel() {
        for (item in listOf(ReadyItem.NOTIFICATIONS, ReadyItem.FULL_SCREEN)) {
            val intents = fixIntents("app.larmu", item, 35, byChannel = true)
            assertEquals(listOf(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, Settings.ACTION_APP_NOTIFICATION_SETTINGS, Settings.ACTION_APPLICATION_DETAILS_SETTINGS), intents.map { it.action })
            assertEquals("app.larmu", intents.first().getStringExtra(Settings.EXTRA_APP_PACKAGE))
            assertEquals("alarm_ringing_v1", intents.first().getStringExtra(Settings.EXTRA_CHANNEL_ID))
        }

        val reader = FakeReader(ready.copy(ringingChannelImportance = NotificationManager.IMPORTANCE_DEFAULT))
        val model = ReadinessViewModel(ReadinessMonitor(reader, Store()))
        var context: Context? = null
        compose.setContent {
            context = LocalContext.current
            ReadinessScreen(first = false, onBack = {}, viewModel = model)
        }
        compose.onNodeWithText("Allow full-screen alarms on the lock screen.").assertIsDisplayed()
        compose.onAllNodesWithText("OK").assertCountEquals(4)
        val activity = shadowOf(context as Activity)
        while (activity.nextStartedActivity != null) Unit
        compose.onNodeWithContentDescription("Open Full-screen alerts settings").performClick()
        activity.nextStartedActivity.let {
            assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, it.action)
            assertEquals("alarm_ringing_v1", it.getStringExtra(Settings.EXTRA_CHANNEL_ID))
        }

        // The full-screen permission off too: its page first.
        reader.facts = reader.facts.copy(fullScreenAllowed = false)
        model.refresh()
        compose.onNodeWithContentDescription("Open Full-screen alerts settings").performClick()
        assertEquals(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, activity.nextStartedActivity.action)

        // The channel blocked: notifications and full-screen alerts are off, and both fixes are the channel's screen.
        reader.facts = ready.copy(ringingChannelImportance = NotificationManager.IMPORTANCE_NONE)
        model.refresh()
        compose.onAllNodesWithText("Off").assertCountEquals(2)
        compose.onAllNodesWithText("OK").assertCountEquals(3)
        compose.onNodeWithContentDescription("Open Notifications settings").performClick()
        assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, activity.nextStartedActivity.action)
        compose.onNodeWithContentDescription("Open Full-screen alerts settings").performClick()
        activity.nextStartedActivity.let {
            assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, it.action)
            assertEquals("alarm_ringing_v1", it.getStringExtra(Settings.EXTRA_CHANNEL_ID))
        }
    }

    private class FakeReader(var facts: ReadyFacts) : ReadinessReader {
        override fun read() = facts
    }

    private class Store : ReadinessStore {
        override var notificationsAsked = false
        override var firstSaveOffered = false
    }
}
