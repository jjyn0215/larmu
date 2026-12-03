package app.larmu.ui

import android.app.Activity
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import app.larmu.ui.platform.AndroidLinkPort
import app.larmu.ui.platform.LarmuLinks
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The policies and the contact on Android (review of legal-followup, L): `MAILTO:` and `HTTPS:` reach the system in lower case,
 * as mail apps and browsers declare them in their intent filters (Android compares the scheme as it is). ACTION_SENDTO for a
 * mail, a browsable ACTION_VIEW for a page; nothing to open them is false (the screen's snackbar).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidLinkPortTest {
    private val activity: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val port = AndroidLinkPort(activity)

    /** What a mail app declares, and what a browser declares. */
    private val mailApp = IntentFilter(Intent.ACTION_SENDTO).apply { addCategory(Intent.CATEGORY_DEFAULT); addDataScheme("mailto") }
    private val browser = IntentFilter(Intent.ACTION_VIEW).apply {
        addCategory(Intent.CATEGORY_DEFAULT); addCategory(Intent.CATEGORY_BROWSABLE); addDataScheme("https")
    }

    private fun Intent.reaches(filter: IntentFilter) = filter.match(activity.contentResolver, this, false, "AndroidLinkPortTest") >= 0

    @Test fun anUpperCaseMailtoReachesTheMailApps() = runBlocking {
        assertTrue(port.open(LarmuLinks.check("MAILTO:${LarmuLinks.CONTACT_EMAIL}")!!).await())
        val sent = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_SENDTO, sent.action)
        assertEquals(LarmuLinks.CONTACT, sent.dataString)
        assertTrue(sent.reaches(mailApp))
        assertFalse(Intent(Intent.ACTION_SENDTO, Uri.parse("MAILTO:${LarmuLinks.CONTACT_EMAIL}")).reaches(mailApp), "as typed it reaches none")
    }

    @Test fun anUpperCaseHttpsReachesTheBrowsers() = runBlocking {
        assertTrue(port.open(LarmuLinks.check("HTTPS://larmu.app/en/privacy/")!!).await())
        val viewed = shadowOf(activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, viewed.action)
        assertEquals("https://larmu.app/en/privacy/", viewed.dataString)
        assertTrue(viewed.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertTrue(viewed.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertTrue(viewed.reaches(browser))
    }

    @Test fun nothingToOpenItIsFalse() = runBlocking {
        shadowOf(activity.application).checkActivities(true) // nothing resolves unless registered: startActivity throws
        assertFalse(port.open(LarmuLinks.check(LarmuLinks.CONTACT)!!).await())
        assertFalse(port.open(LarmuLinks.check(LarmuLinks.privacy("ko"))!!).await())
    }
}
