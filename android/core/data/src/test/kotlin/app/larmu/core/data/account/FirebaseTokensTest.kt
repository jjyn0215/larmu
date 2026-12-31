package app.larmu.core.data.account

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The Firebase Auth REST calls (ADR 0043 decisions 1 and 10) and Google's renewal without the person or any screen. */
@RunWith(RobolectricTestRunner::class)
class FirebaseTokensTest {
    private val server = MockWebServer()
    private val http = OkHttpClient()

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.close()

    @Test
    fun aGoogleSignInBringsTheFirebaseTokenAndItsRefreshToken() = runTest {
        server.enqueue(ok("""{"idToken":"fb-1","localId":"uid-1","displayName":"Alice","email":"alice@example.com","refreshToken":"r1"}"""))

        val token = FirebaseTokens.signIn(http, "key", "google-id", null, null, url("/v1/accounts:signInWithIdp")) as IdToken.Fresh

        assertEquals("fb-1", token.token)
        assertEquals("uid-1", token.subject)
        assertEquals("r1", token.refresh)
        val request = server.takeRequest()
        assertEquals("key", request.url.queryParameter("key"))
        val body = Json.parseToJsonElement(request.body!!.utf8()).jsonObject
        assertEquals("id_token=google-id&providerId=google.com", body.getValue("postBody").jsonPrimitive.content)
    }

    @Test
    fun aRefreshTradesTheRefreshTokenAndKeepsTheRotatedOne() = runTest {
        server.enqueue(ok("""{"id_token":"fb-2","user_id":"uid-1","refresh_token":"r2","expires_in":"3600","token_type":"Bearer"}"""))

        val token = FirebaseTokens.refresh(http, "key", "r1", url("/v1/token")) as IdToken.Fresh

        assertEquals("fb-2", token.token)
        assertEquals("uid-1", token.subject)
        assertEquals("r2", token.refresh)
        val request = server.takeRequest()
        assertEquals("key", request.url.queryParameter("key"))
        assertEquals("grant_type=refresh_token&refresh_token=r1", request.body!!.utf8())
    }

    @Test
    fun aRefusedRefreshNeedsThePersonAndOtherFailuresDoNot() = runTest {
        for (code in listOf(400, 401, 403)) {
            server.enqueue(MockResponse.Builder().code(code).body("""{"error":{"message":"TOKEN_EXPIRED"}}""").build())
            assertEquals(IdToken.NeedsUser, FirebaseTokens.refresh(http, "key", "r1", url("/v1/token")))
        }
        server.enqueue(MockResponse.Builder().code(503).build())
        assertEquals(IdToken.Failed("FIREBASE_503"), FirebaseTokens.refresh(http, "key", "r1", url("/v1/token")))
        server.enqueue(MockResponse.Builder().code(400).build())
        assertEquals("a refused sign-in is a failure, not a renewal's end", IdToken.Failed("FIREBASE_400"),
            FirebaseTokens.signIn(http, "key", "google-id", null, null, url("/v1/accounts:signInWithIdp")))
        server.close()
        assertEquals(IdToken.NoConnection, FirebaseTokens.refresh(http, "key", "r1", url("/v1/token")))
    }

    @Test
    fun googlesRenewalIsThisAccountsRefreshOrTheEnd() = runTest {
        val context: Context = ApplicationProvider.getApplicationContext()
        val google = GoogleIdTokens(context, GoogleConfig("web-client", "key"), http, url("/v1/token"))

        assertEquals("no refresh token: the person signs in again", IdToken.NeedsUser, google.silent("uid-1", null))
        assertEquals(0, server.requestCount)

        server.enqueue(ok("""{"id_token":"fb-2","user_id":"uid-2","refresh_token":"r2"}"""))
        assertEquals("another account's token is never used", IdToken.NeedsUser, google.silent("uid-1", "r1"))

        server.enqueue(ok("""{"id_token":"fb-3","user_id":"uid-1","refresh_token":"r3"}"""))
        val token = google.silent("uid-1", "r1")
        assertTrue(token is IdToken.Fresh && token.token == "fb-3" && token.refresh == "r3")

        val noKey = GoogleIdTokens(context, GoogleConfig("", ""), http, url("/v1/token"))
        assertEquals(IdToken.NeedsUser, noKey.silent("uid-1", "r1"))
        assertEquals(2, server.requestCount)
    }

    private fun url(path: String) = server.url(path).toString()

    private fun ok(body: String) = MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body(body).build()
}
