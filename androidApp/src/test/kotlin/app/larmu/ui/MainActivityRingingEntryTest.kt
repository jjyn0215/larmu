package app.larmu.ui

import android.content.ContentProvider
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.larmu.MainActivity
import android.content.Intent
import android.net.Uri
import app.larmu.engine.AlarmActivity
import app.larmu.engine.AndroidRingingPort
import app.larmu.engine.EngineHost
import app.larmu.engine.RingRequest
import app.larmu.engine.RingingEntry
import app.larmu.engine.RingingMode
import app.larmu.engine.RingingRegistry
import app.larmu.engine.RingScreenPresence
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import app.larmu.ui.nav.InviteTokens
import app.larmu.ui.nav.navRouteKeys
import kotlin.time.Duration.Companion.minutes

/**
 * P0 2026-12-02 (S24+, notifications not allowed): the ring had sound and no screen, and opening the app did not lead to it —
 * the service only switched to the ringing screen when the app was in front as the ring began. Now the app's screen hands
 * over to the ringing screen whenever it comes to the front while something rings, and when a ring starts while it is there.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainActivityRingingEntryTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun resources() {
        @Suppress("UNCHECKED_CAST")
        val provider = Class.forName("org.jetbrains.compose.resources.AndroidContextProvider") as Class<ContentProvider>
        Robolectric.setupContentProvider(provider, "${context.packageName}.resources.AndroidContextProvider")
    }

    /**
     * Every activity built here is destroyed after its test: a resumed MainActivity keeps collecting the process-wide
     * [RingingRegistry], so a later test class's ring would open the ringing screen through it ([RingScreenPresence] included).
     */
    private val built = mutableListOf<ActivityController<*>>()

    private fun main(intent: Intent? = null): ActivityController<MainActivity> =
        (if (intent == null) Robolectric.buildActivity(MainActivity::class.java) else Robolectric.buildActivity(MainActivity::class.java, intent))
            .setup().also { built += it }

    private fun ActivityController<*>.end() {
        val state = (get() as androidx.lifecycle.LifecycleOwner).lifecycle.currentState
        if (state == androidx.lifecycle.Lifecycle.State.DESTROYED) return
        if (state.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) pause()
        if (state.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) stop()
        destroy()
    }

    @After fun reset() {
        built.forEach { it.end() }
        idle()
        RingScreenPresence.resetForTest()
        RingingRegistry.rings.value.forEach { RingingRegistry.remove(it.request.occurrenceId) }
        EngineHost.resetForTest(); AndroidAlarmsPort.resetForTest(); AndroidAppSettings.resetForTest()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun ring(id: String, until: Instant = Clock.System.now() + 10.minutes, limited: Boolean = false) {
        val now = Clock.System.now()
        val request = RingRequest(occurrenceId = id, alarmId = "alarm-$id", cycleId = "cycle-$id", plannedAt = now, startedAt = now, ringUntil = until,
            mode = RingingMode.SOUND, snoozeMinutes = 5, snoozeAllowed = true, dismissScopeGroup = false, snoozeScopeGroup = false, title = null, resumed = false)
        RingingRegistry.put(RingingRegistry.ActiveRing(request, limited))
    }

    @Test fun openingTheAppWhileSomethingRingsShowsTheRingingScreen() {
        ring("o1") // rang in the background: no screen came up (no notification), the app is opened afterwards
        val controller = main()
        idle()
        assertEquals(AlarmActivity::class.java.name, shadowOf(controller.get()).nextStartedActivity?.component?.className)
        // Back in front (the ringing screen went to the background, the ring goes on): the ringing screen again.
        controller.pause().stop().restart().start().resume()
        idle()
        assertEquals(AlarmActivity::class.java.name, shadowOf(controller.get()).nextStartedActivity?.component?.className)
    }

    @Test fun aRingThatStartsWhileTheAppIsInFrontShowsTheRingingScreen() {
        val controller = main()
        idle()
        assertNull(shadowOf(controller.get()).nextStartedActivity, "nothing rings: the app stays")
        ring("o2", limited = true) // also a limited ring (no FGS), which the service never switched to
        idle()
        assertEquals(AlarmActivity::class.java.name, shadowOf(controller.get()).nextStartedActivity?.component?.className)
    }

    /**
     * DI-01 (S24+ 2026-12-02): the app in front opening the ringing screen counts as shown already, so a ring that starts in
     * the app is posted quiet from the first post (no heads-up over the screen). The screen's own start/stop: AlarmActivityTest.
     */
    @Test fun theAppOpeningTheRingingScreenCountsAsShown() {
        ring("o7")
        main()
        idle()
        assertTrue(RingScreenPresence.shown(), "the app in front is opening it")
        assertTrue(RingScreenPresence.awaitingMs() > 0, "until it comes, or the wait is over")
    }

    /**
     * DI-03 (S24+ 2026-12-02): the app opened and left for home (stopped) when the ring starts — the app does not open the
     * ringing screen (the system's heads-up or full-screen does), so ending it goes back to home, not to the app.
     */
    @Test fun aRingThatStartsWhileTheAppIsInTheBackgroundIsNotOpenedByIt() {
        val controller = main()
        idle()
        controller.pause().stop()
        ring("o8")
        idle()
        // This activity's own starts only: other test classes leave resumed activities that see the same process-wide ring.
        assertNull(shadowOf(controller.get()).nextStartedActivity, "not in front: it does not open the ringing screen")
        controller.restart().start().resume()
        idle()
        assertEquals(AlarmActivity::class.java.name, shadowOf(controller.get()).nextStartedActivity?.component?.className,
            "opened again by the user: now it does (notif-perm-fix rule)")
    }

    /** Review 2026-12-02 6: once the ring ended, coming back to the app stays in the app. */
    @Test fun afterTheRingEndedTheAppIsNotSentBackToTheRingingScreen() {
        ring("o4")
        val controller = main()
        idle()
        assertEquals(AlarmActivity::class.java.name, shadowOf(controller.get()).nextStartedActivity?.component?.className)
        controller.pause().stop()
        RingingRegistry.remove("o4") // dismissed on the ringing screen, which closes and gives the app back
        controller.restart().start().resume()
        idle()
        assertNull(shadowOf(controller.get()).nextStartedActivity)
        assertEquals(listOf("today"), controller.get().navRouteKeys())
    }

    /** Review 2026-12-02 6: an invite link opened while something rings — the ringing screen first, the invite kept under it. */
    @Test fun anInviteLinkWhileRingingKeepsTheInviteUnderTheRingingScreen() {
        ring("o5")
        val link = Intent(Intent.ACTION_VIEW, Uri.parse("https://larmu.app/invite#tok_ring")).addCategory(Intent.CATEGORY_BROWSABLE)
            .setClassName(context.packageName, MainActivity::class.java.name)
        val controller = main(link)
        idle()
        assertEquals(AlarmActivity::class.java.name, shadowOf(controller.get()).nextStartedActivity?.component?.className)
        val routes = controller.get().navRouteKeys()
        assertTrue(routes.last().startsWith("invite/"), "$routes")
        InviteTokens.clear()
    }

    /** RING_SCREEN at each ring (P0 2026-12-02): notifications off is a limited ring with no screen. */
    @Test fun aRingWithoutNotificationsIsLoggedAsLimited() {
        val events = mutableListOf<Pair<String, Map<String, Any?>>>()
        shadowOf(context.getSystemService(android.app.NotificationManager::class.java)).setNotificationsEnabled(false)
        val now = Clock.System.now()
        val request = RingRequest(occurrenceId = "o6", alarmId = "alarm-o6", cycleId = "cycle-o6", plannedAt = now, startedAt = now, ringUntil = now + 10.minutes,
            mode = RingingMode.SOUND, snoozeMinutes = 5, snoozeAllowed = true, dismissScopeGroup = false, snoozeScopeGroup = false, title = null, resumed = false)
        AndroidRingingPort(context) { name, fields -> events += name to fields }.start(request)
        val screen = events.single { it.first == "RING_SCREEN" }.second
        assertEquals("NONE", screen["screen"])
        assertEquals(true, screen["limited"])
        assertEquals(false, screen["notifications"])
    }

    @Test fun aRingPastItsDeadlineDoesNotOpenIt() {
        ring("o3", until = Clock.System.now() - 1.minutes, limited = true) // waits for the reconcile to close it
        val controller = main()
        idle()
        assertNull(shadowOf(controller.get()).nextStartedActivity)
        assertEquals(emptyList(), RingingEntry.ringing(RingingRegistry.rings.value, Clock.System.now()))
    }
}
