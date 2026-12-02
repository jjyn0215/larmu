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
import app.larmu.ui.nav.InviteTokens
import app.larmu.ui.nav.PairingTokens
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
import kotlin.test.assertTrue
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

    /**
     * A6 (O9 App Links): `https://larmu.app/invite#<token>` reaches MainActivity from a browser and opens 초대 over the
     * stack. The token stays in memory: not in the route key, not in the activity's intent. Anything else on that host
     * cannot be read (the open screen stays).
     */
    @Test fun anInviteLinkOpensTheInviteWithItsTokenInMemoryOnly() {
        val link = Intent(Intent.ACTION_VIEW, Uri.parse("https://larmu.app/invite#tok_123")).addCategory(Intent.CATEGORY_BROWSABLE)
        val handlers = context.packageManager.queryIntentActivities(Intent(link).setPackage(context.packageName), 0)
        assertEquals(listOf(MainActivity::class.java.name), handlers.map { it.activityInfo.name }, "the manifest's App Links filter")
        val controller = start(Intent(link).setClassName(context.packageName, MainActivity::class.java.name))
        val routes = controller.routes()
        assertEquals("today", routes.first())
        assertTrue(routes.last().startsWith("invite/") && routes.none { "tok_123" in it }, "$routes")
        assertEquals("tok_123", InviteTokens.token(routes.last().removePrefix("invite/")))
        assertNull(controller.get().intent.data, "the activity's intent no longer holds the token")
        controller.newIntent(Intent(Intent.ACTION_VIEW, Uri.parse("https://larmu.app/invite?t=tok_123")).setClassName(context.packageName, MainActivity::class.java.name))
        idle()
        assertEquals(routes, controller.routes(), "not an invite link: the open screen stays")
        InviteTokens.clear()
    }

    /**
     * M10 Q2: a PC's QR read by the system camera (`https://larmu.app/pair#<token>`, App Links) opens PC에서 로그인 with the
     * token in memory only, like an invite's; the same host's invite path stays the invite's.
     */
    @Test fun aPairingLinkOpensPcSignInWithItsTokenInMemoryOnly() {
        val token = "AbCd_-0123456789abcdefghijklmnopqrstuvwxyzA"
        val link = Intent(Intent.ACTION_VIEW, Uri.parse("https://larmu.app/pair#$token")).addCategory(Intent.CATEGORY_BROWSABLE)
        val handlers = context.packageManager.queryIntentActivities(Intent(link).setPackage(context.packageName), 0)
        assertEquals(listOf(MainActivity::class.java.name), handlers.map { it.activityInfo.name }, "the manifest's App Links filter")
        val controller = start(Intent(link).setClassName(context.packageName, MainActivity::class.java.name))
        val routes = controller.routes()
        assertTrue(routes.last().startsWith("pc-signin/") && routes.none { token in it }, "$routes")
        assertEquals(token, PairingTokens.token(routes.last().removePrefix("pc-signin/")))
        assertNull(controller.get().intent.data, "the activity's intent no longer holds the token")
        PairingTokens.clear()
    }

    /** A6 review M3: restored after process death, the activity is handed the link it was opened with — its token goes too. */
    @Test fun aRestoredActivityTakesTheTokenOutOfItsLaunchIntent() {
        val link = Intent(Intent.ACTION_VIEW, Uri.parse("https://larmu.app/invite#tok_456")).setClassName(context.packageName, MainActivity::class.java.name)
        val first = start(Intent(link))
        val routes = first.routes()
        val saved = Bundle().also { first.saveInstanceState(it) }
        first.pause().stop().destroy()
        idle()
        EngineHost.resetForTest(); AndroidAlarmsPort.resetForTest(); AndroidAppSettings.resetForTest()
        val restored = Robolectric.buildActivity(MainActivity::class.java, Intent(link)).setup(saved)
        idle()
        assertNull(restored.get().intent.data, "the launch intent handed in again no longer holds the token")
        assertEquals(routes.size, restored.routes().size, "and it is not applied again")
        InviteTokens.clear()
    }
}
