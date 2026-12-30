package app.larmu.core.data.account

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PrefsSessionStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val session = Session("tok", "u1", "d1", "3", "2027-03-30T00:00:00Z", IdTokenSource.GOOGLE, "uid-1", "Alice", "a***@example.com", false)

    @Test
    fun theInstallationIdIsMadeOnceAndKept() {
        val id = PrefsSessionStore(context).installationId
        assertTrue(Regex("^android-[0-9a-f-]{36}$").matches(id))
        assertTrue(Regex("^[A-Za-z0-9._-]{8,128}$").matches(id)) // the server's shape
        assertEquals(id, PrefsSessionStore(context).installationId)
    }

    @Test
    fun aSavedSessionIsReadBackByTheNextProcess() {
        PrefsSessionStore(context).save(session)
        assertEquals(session, PrefsSessionStore(context).session.value)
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
    fun theTokenIsNotInTheSessionsText() {
        assertTrue("tok" !in session.toString())
    }
}
