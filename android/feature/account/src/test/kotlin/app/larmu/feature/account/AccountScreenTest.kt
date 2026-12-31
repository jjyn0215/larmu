package app.larmu.feature.account

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.larmu.core.data.account.IdTokenSource
import app.larmu.core.data.account.Session
import app.larmu.core.data.account.SignInResult
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 계정: signed out, Google sign-in with the terms it agrees to, or (no Google Play services) why not; a debug build's dev
 * sign-in; signed in, the account and whether this device receives; a session ended elsewhere says why until acknowledged; a
 * sign-in's outcome shows once, consumed after its snackbar.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-w411dp-h891dp")
class AccountScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val signedOut = AccountUi(session = null, ended = null, busy = false, google = true, dev = false, notice = null)
    private val session = Session("t", "u1", "d1", "1", "2027-03-30T00:00:00Z", IdTokenSource.GOOGLE, "uid", "Alice", "a***@gmail.com", receiving = true, generation = "g1")

    private fun show(
        ui: AccountUi,
        onGoogle: () -> Unit = {},
        onDev: (String) -> Unit = {},
        onLink: (String) -> Unit = {},
        onShown: (SignInResult) -> Unit = {},
        onSeen: () -> Unit = {},
    ) = compose.setContent { AccountScreen(ui, onBack = {}, onGoogle, onDev, onLink, language = "en", onNoticeShown = onShown, onEndedSeen = onSeen) }

    @Test
    fun signedOutOffersGoogleAndTheTerms() {
        var google = 0
        val links = mutableListOf<String>()
        show(signedOut, onGoogle = { google++ }, onLink = { links += it })
        compose.onNodeWithText("Sign in with Google").assertIsEnabled().performClick()
        compose.onNodeWithText("Starting with an account means you agree to these.").assertIsDisplayed()
        compose.onNodeWithText("Terms of Service").performClick()
        compose.onNodeWithText("Privacy policy").performClick()
        assertEquals(1, google)
        assertEquals(listOf("https://larmu.app/en/terms/", "https://larmu.app/en/privacy/"), links)
        compose.onNodeWithTag("noGoogle").assertDoesNotExist()
        compose.onNodeWithTag("devSubject").assertDoesNotExist()
    }

    @Test
    fun withoutGooglePlayServicesItSaysSoAndOffersNothing() {
        show(signedOut.copy(google = false))
        compose.onNodeWithText("Google sign-in isn’t available on this phone. Alarms on this device still ring.").assertIsDisplayed()
        compose.onNodeWithTag("google").assertDoesNotExist()
        compose.onNodeWithText("Starting with an account means you agree to these.").assertDoesNotExist()
    }

    @Test
    fun aSignInRunningDisablesTheButton() {
        show(signedOut.copy(busy = true))
        compose.onNodeWithTag("google").assertIsNotEnabled()
    }

    @Test
    fun aDebugBuildSignsInWithADevSubject() {
        val subjects = mutableListOf<String>()
        show(signedOut.copy(google = false, dev = true), onDev = { subjects += it })
        compose.onNodeWithTag("devSignIn").assertIsNotEnabled()
        compose.onNodeWithTag("devSubject").performTextInput("alice")
        compose.onNodeWithTag("devSignIn").performClick()
        assertEquals(listOf("alice"), subjects)
    }

    @Test
    fun signedInShowsTheAccountAndWhetherThisDeviceReceives() {
        show(signedOut.copy(session = session.copy(receiving = false)))
        compose.onNodeWithText("Signed in as Alice").assertIsDisplayed()
        compose.onNodeWithText("a***@gmail.com").assertIsDisplayed()
        compose.onNodeWithText("Signed in. Alarm devices are full, so this device doesn’t receive alarms yet.").assertIsDisplayed()
        compose.onNodeWithTag("google").assertDoesNotExist()
    }

    @Test
    fun anEndedSessionSaysWhyUntilAcknowledged() {
        var seen = 0
        show(signedOut.copy(ended = "REMOTE_SIGN_OUT"), onSeen = { seen++ })
        compose.onNodeWithText("You’ve been signed out").assertIsDisplayed()
        compose.onNodeWithText("Signed out on all devices.").assertIsDisplayed()
        compose.onNodeWithText("Account alarms are off here. Local alarms still ring.").assertIsDisplayed()
        compose.onNodeWithText("OK").performClick()
        assertEquals(1, seen)
    }

    @Test
    fun aSignInsOutcomeShowsOnceThenIsConsumed() {
        val shown = mutableListOf<SignInResult>()
        var ui by mutableStateOf(signedOut.copy(notice = SignInResult.NoConnection))
        // The snackbar's 4 seconds pass only when the test moves the clock.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            AccountScreen(ui, onBack = {}, onGoogle = {}, onDev = {}, onLink = {}, language = "en", onNoticeShown = { shown += it; ui = ui.copy(notice = null) }, onEndedSeen = {})
        }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText("Signing in needs a connection").assertIsDisplayed()
        assertTrue("consumed only after the snackbar", shown.isEmpty())
        compose.mainClock.advanceTimeBy(10_000)
        assertEquals(listOf<SignInResult>(SignInResult.NoConnection), shown)
        compose.onNodeWithText("Signing in needs a connection").assertDoesNotExist()
    }

    @Test
    fun outcomesAndReasonsHaveTheirWords() {
        assertEquals(null, noticeText(SignInResult.Cancelled))
        assertEquals(app.larmu.core.designsystem.R.string.login_done, noticeText(SignInResult.Done(receiving = true, enrolled = false)))
        assertEquals(app.larmu.core.designsystem.R.string.app_login_notReceiving, noticeText(SignInResult.Done(receiving = false, enrolled = true)))
        assertEquals(app.larmu.core.designsystem.R.string.app_ended_accountDeleted, noticeText(SignInResult.DeletionPending))
        assertEquals(app.larmu.core.designsystem.R.string.app_login_failed, noticeText(SignInResult.Failed("X")))
        assertEquals(app.larmu.core.designsystem.R.string.app_ended_deviceRemoved, endedText("DEVICE_REMOVED"))
        assertEquals(app.larmu.core.designsystem.R.string.app_ended_unknown, endedText("UNKNOWN"))
        assertEquals("https://larmu.app/terms/", policyUrl("terms", "ko"))
        assertEquals("https://larmu.app/en/privacy/", policyUrl("privacy", "ja"))
    }
}
