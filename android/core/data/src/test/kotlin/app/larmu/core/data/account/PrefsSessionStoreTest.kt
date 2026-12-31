package app.larmu.core.data.account

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PrefsSessionStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val session = Session(
        "tok", "u1", "d1", "3", "2027-03-30T00:00:00Z", IdTokenSource.GOOGLE, "uid-1", "Alice", "a***@example.com", false,
        generation = "g1", providerRefresh = "refresh-secret",
    )

    @Test
    fun theInstallationIdIsMadeOnceAndKeptWhereNoBackupGoes() {
        val id = PrefsSessionStore(context).installationId
        assertTrue(Regex("^android-[0-9a-f-]{36}$").matches(id))
        assertTrue(Regex("^[A-Za-z0-9._-]{8,128}$").matches(id)) // the server's shape
        assertEquals(id, PrefsSessionStore(context).installationId)
        assertEquals(id, File(context.noBackupFilesDir, "larmu-installation-id").readText())
        assertFalse("not in the preferences a backup rule could miss", id in prefsText())
    }

    @Test
    fun aSavedSessionIsReadBackByTheNextProcess() {
        PrefsSessionStore(context).save(session)
        assertEquals(session, PrefsSessionStore(context).session.value)
    }

    @Test
    fun aSessionThatArrivesOnAnotherInstallationIsWipedUnread() {
        PrefsSessionStore(context).save(session)
        PrefsSessionStore(context).clear("REMOTE_SIGN_OUT")
        PrefsSessionStore(context).save(session)
        // A restore or a device-to-device copy brings the preferences but never noBackupFilesDir: a new installation.
        val before = PrefsSessionStore(context).installationId
        assertTrue(File(context.noBackupFilesDir, "larmu-installation-id").delete())

        val restored = PrefsSessionStore(context)

        assertNotEquals(before, restored.installationId)
        assertNull(restored.session.value)
        assertNull(restored.ended.value)
        assertFalse("the token is gone from disk", "tok" in prefsText())
        assertFalse("refresh-secret" in prefsText())
        assertNull(PrefsSessionStore(context).session.value)
    }

    @Test
    fun anEndedSessionKeepsItsReasonUntilSeen() {
        val store = PrefsSessionStore(context)
        store.save(session)
        store.clear("REMOTE_SIGN_OUT")
        assertNull(store.session.value)
        val next = PrefsSessionStore(context)
        assertNull(next.session.value)
        assertEquals("REMOTE_SIGN_OUT", next.ended.value)
        next.acknowledgeEnded()
        assertNull(PrefsSessionStore(context).ended.value)
        // A new sign-in clears an unseen reason too.
        next.clear("SIGNED_OUT")
        next.save(session)
        assertNull(PrefsSessionStore(context).ended.value)
    }

    @Test
    fun theTokensAreNotInTheSessionsText() {
        assertTrue("tok" !in session.toString())
        assertTrue("refresh-secret" !in session.toString())
    }

    private fun prefsText(): String = context.getSharedPreferences("larmu-account", Context.MODE_PRIVATE).all.toString()
}
