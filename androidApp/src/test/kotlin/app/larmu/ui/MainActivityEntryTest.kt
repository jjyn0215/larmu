package app.larmu.ui

import android.content.ContentProvider
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import app.larmu.MainActivity
import app.larmu.engine.EngineHost
import app.larmu.ui.nav.Route
import app.larmu.ui.nav.navRouteKeys
import app.larmu.ui.nav.topNavEntryLifecycleState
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
import kotlin.test.assertSame

/**
 * m4-m5-plan O9 on Android: an intent into MainActivity is applied once over the restored stack — at a cold start, through
 * onNewIntent while running (no second activity), never again on recreation, and on top of a stack restored after
 * process death. A link that cannot be read opens 오늘.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MainActivityEntryTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun resources() {
        @Suppress("UNCHECKED_CAST")
        val provider = Class.forName("org.jetbrains.compose.resources.AndroidContextProvider") as Class<ContentProvider>
        Robolectric.setupContentProvider(provider, "${context.packageName}.resources.AndroidContextProvider")
    }

    @After fun reset() { EngineHost.resetForTest(); AndroidAlarmsPort.resetForTest(); AndroidAppSettings.resetForTest() }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun ActivityController<MainActivity>.routes() = get().navRouteKeys()
    private fun start(intent: Intent?): ActivityController<MainActivity> =
        (if (intent == null) Robolectric.buildActivity(MainActivity::class.java) else Robolectric.buildActivity(MainActivity::class.java, intent)).setup().also { idle() }

    @Test fun aColdStartOpensTheRouteAndAPlainLaunchIsNotAnEntry() {
        assertEquals(listOf("today"), start(null).routes())
        assertEquals(listOf("history"), start(AppEntries.intent(context, Route.History)).routes())
        assertNull(AppEntries.read(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)), "the launcher intent is not a route")
    }

    @Test fun whileRunningTheSameActivityTakesItOnce() {
        val controller = start(null)
        val activity = controller.get()
        controller.newIntent(AppEntries.intent(context, Route.Settings))
        idle()
        assertSame(activity, controller.get(), "no second activity")
        assertEquals(listOf("today", "settings"), controller.routes())
        controller.newIntent(AppEntries.intent(context, Route.Settings))
        idle()
        assertEquals(listOf("today", "settings"), controller.routes(), "already on top: not pushed again")
    }

    @Test fun aRecreatedActivityDoesNotApplyItsIntentAgain() {
        val controller = start(AppEntries.intent(context, Route.Settings))
        assertEquals(listOf("today", "settings"), controller.routes())
        controller.get().onBackPressedDispatcher.onBackPressed()
        idle()
        assertEquals(listOf("today"), controller.routes())
        controller.recreate()
        idle()
        assertEquals(listOf("today"), controller.routes(), "the rotation does not open settings again")
    }

    @Test fun afterProcessDeathTheEntryGoesOnTopOfTheRestoredStack() {
        val first = start(AppEntries.intent(context, Route.Settings))
        first.newIntent(AppEntries.intent(context, Route.History))
        idle()
        assertEquals(listOf("history", "settings"), first.routes(), "an entry never closes an open screen (A5 review M1)")
        first.get().onBackPressedDispatcher.onBackPressed()
        idle()
        assertEquals(listOf("history"), first.routes())
        val saved = Bundle().also { first.saveInstanceState(it) }
        first.pause().stop().destroy()
        idle()
        EngineHost.resetForTest(); AndroidAlarmsPort.resetForTest(); AndroidAppSettings.resetForTest()
        // The system restores the task with the activity's own intent and delivers the notification's through onNewIntent.
        val restored = Robolectric.buildActivity(MainActivity::class.java, AppEntries.intent(context, Route.Settings)).setup(saved)
        idle()
        assertEquals(listOf("history"), restored.routes(), "restored, its old intent (settings) not applied again")
        restored.newIntent(AppEntries.intent(context, Route.Settings))
        idle()
        assertEquals(listOf("history", "settings"), restored.routes())
    }

    @Test fun aLinkThatCannotBeReadOpensToday() {
        val controller = start(null)
        controller.newIntent(AppEntries.intent(context, Route.History))
        idle()
        controller.newIntent(Intent(context, MainActivity::class.java).setData(Uri.parse("larmu://app/no-such-screen")))
        idle()
        assertEquals(listOf("today"), controller.routes())
        controller.newIntent(Intent(context, MainActivity::class.java).setData(Uri.parse("larmu://app/result/c/00000000-0000-4000-8000-000000000001")))
        idle()
        assertEquals(listOf("today"), controller.routes(), "a result screen is not a way in from outside")
    }

    /**
     * A5 review M1: MainActivity is exported, so any app can send it an explicit intent with a route. One that arrives while
     * the editor is open never closes it (nor drops its draft): another tab goes under it, and a link that cannot be read
     * leaves everything as it is.
     */
    @Test fun anExplicitIntentFromAnotherAppDoesNotCloseTheEditor() {
        val controller = start(null)
        controller.newIntent(AppEntries.intent(context, Route.Edit()))
        idle()
        assertEquals(listOf("today", "edit"), controller.routes())
        val outside = Intent(Intent.ACTION_VIEW).setClassName(context.packageName, MainActivity::class.java.name)
        controller.newIntent(Intent(outside).setData(Uri.parse("larmu://app/history")))
        idle()
        assertEquals(listOf("history", "edit"), controller.routes(), "the editor stays on top, the tab goes under it")
        assertEquals(Lifecycle.State.RESUMED, controller.get().topNavEntryLifecycleState())
        controller.newIntent(Intent(outside).setData(Uri.parse("larmu://app/no-such-screen")))
        idle()
        assertEquals(listOf("history", "edit"), controller.routes())
        controller.get().onBackPressedDispatcher.onBackPressed()
        idle()
        assertEquals(listOf("history"), controller.routes(), "closing the editor shows where the entry led")
    }
}
