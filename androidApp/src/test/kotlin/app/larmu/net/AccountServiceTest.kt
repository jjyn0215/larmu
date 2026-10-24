package app.larmu.net

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.larmu.client.SessionCredentials
import app.larmu.shared.protocol.PolicyVersions
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * I1 sign-in over `:shared:client` (MockEngine as the server): a new Google account is enrolled with the web's policy versions
 * and its name, then signed in with the same token; a known one signs in straight away; at the device limit this device
 * signs in without receiving; a rejected session is renewed once for concurrent requests, without UI; sign-out forgets it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AccountServiceTest {
    private val context: Application = ApplicationProvider.getApplicationContext()

    @After fun reset() { AndroidNetwork.resetForTest(); SessionStore.resetForTest() }

    private class Seen(val method: String, val path: String, val body: String, val auth: String?)

    private class Server(val answer: suspend MockRequestHandleScope.(Seen) -> HttpResponseData) {
        val seen = mutableListOf<Seen>()
        val http = HttpClient(MockEngine { req -> val s = req.seen(); synchronized(seen) { seen += s }; answer(s) })
        private fun HttpRequestData.seen() = Seen(method.value, url.encodedPath.removePrefix("/api/v1"), (body as? TextContent)?.text.orEmpty(), headers[HttpHeaders.Authorization])
    }

    private fun MockRequestHandleScope.json(body: String, status: Int = 200) =
        respond(body, HttpStatusCode.fromValue(status), headersOf(HttpHeaders.ContentType, "application/json"))

    private fun error(code: String) = """{"code":"$code","messageKey":"x","requestId":"r"}"""

    private fun login(token: String, alarmEnabled: Boolean = true) =
        """{"device":{"deviceId":"d-1","platform":"ANDROID","alarmEnabled":$alarmEnabled,"hasPushToken":false,"createdAt":"2026-10-01T00:00:00Z"},""" +
            """"session":{"userId":"u-1","deviceId":"d-1","sessionToken":"$token","sessionEpoch":"1","expiresAt":"2027-01-01T00:00:00Z"}}"""

    private val profile = """{"userId":"u-1","displayName":"지윤","uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul","hourCycle":"H23",""" +
        """"age16ConfirmedAt":"2026-10-01T00:00:00Z","agePolicyVersion":"2026-10","termsVersion":"draft-2026-10","privacyVersion":"draft-2026-10","profileRevision":"1"}"""

    private class Tokens : IdTokenSource {
        val asked = mutableListOf<Boolean>()
        var answer: IdToken = IdToken.Fresh("id-token-1", "지윤", "jiyun@example.com")
        override suspend fun token(activity: android.app.Activity?, interactive: Boolean): IdToken { synchronized(asked) { asked += interactive }; return answer }
    }

    @Test fun aNewGoogleAccountIsEnrolledThenSignedInWithTheSameToken() = runBlocking {
        var registered = 0
        val server = Server { s ->
            when (s.path) {
                "/devices" -> if (registered++ == 0) json(error("ENROLLMENT_REQUIRED"), 403) else json(login("s-1"))
                "/account/enroll" -> json(profile)
                "/account/profile" -> json(profile)
                else -> json("{}", 404)
            }
        }
        val tokens = Tokens()
        val net = AndroidNetwork.installForTest(context, server.http, tokens)
        val r = net.account.signIn(null)
        assertIs<SignIn.Done>(r)
        assertTrue(r.enrolled)
        assertEquals(listOf("/devices", "/account/enroll", "/devices", "/account/profile"), server.seen.map { it.path })
        val enroll = Json.parseToJsonElement(server.seen[1].body).jsonObject
        assertEquals(listOf("id-token-1", "true", PolicyVersions.AGE, PolicyVersions.TERMS, PolicyVersions.PRIVACY, "지윤"),
            listOf("idToken", "age16Confirmed", "agePolicyVersion", "termsVersion", "privacyVersion", "displayName").map { enroll[it]!!.jsonPrimitive.content })
        val device = Json.parseToJsonElement(server.seen[2].body).jsonObject
        assertEquals(net.store.installationId, device["installationId"]!!.jsonPrimitive.content)
        assertTrue(device["alarmEnabled"]!!.jsonPrimitive.boolean, "this device asks to receive")
        assertEquals("u-1" to "지윤", net.store.session.value!!.let { it.userId to it.displayName })
        assertEquals(listOf(true), tokens.asked, "the picker once")
        assertFalse("s-1" in net.store.session.value.toString(), "the token never in a toString")
    }

    @Test fun atTheDeviceLimitThisDeviceSignsInWithoutReceiving() = runBlocking {
        val server = Server { s ->
            when (s.path) {
                "/devices" -> if (Json.parseToJsonElement(s.body).jsonObject["alarmEnabled"]!!.jsonPrimitive.boolean) json(error("DEVICE_LIMIT_EXCEEDED"), 422) else json(login("s-2", false))
                "/account/profile" -> json(profile)
                else -> json("{}", 404)
            }
        }
        val net = AndroidNetwork.installForTest(context, server.http, Tokens())
        assertIs<SignIn.Done>(net.account.signIn(null))
        assertEquals(2, server.seen.count { it.path == "/devices" }, "asked to receive, then signed in without (FR-004: nothing removed)")
        assertEquals("u-1", net.store.session.value?.userId)
    }

    @Test fun cancelledOfflineAndBeingDeletedSayWhy() = runBlocking {
        val tokens = Tokens()
        val net = AndroidNetwork.installForTest(context, Server { json(error("ACCOUNT_DELETION_PENDING"), 403) }.http, tokens)
        assertEquals(SignIn.DeletionPending, net.account.signIn(null))
        tokens.answer = IdToken.Cancelled
        assertEquals(SignIn.Cancelled, net.account.signIn(null))
        tokens.answer = IdToken.NoConnection
        assertEquals(SignIn.NoConnection, net.account.signIn(null))
        assertNull(net.store.session.value)
    }

    @Test fun aRejectedSessionIsRenewedOnceForConcurrentRequestsWithoutUi() = runBlocking {
        var logins = 0
        val server = Server { s ->
            when (s.path) {
                "/devices" -> json(login("s-${++logins}"))
                "/account/profile" -> if (s.auth == "Bearer s-1") json(error("SESSION_EXPIRED"), 401) else json(profile)
                else -> json("{}", 404)
            }
        }
        val tokens = Tokens()
        val net = AndroidNetwork.installForTest(context, server.http, tokens)
        assertIs<SignIn.Done>(net.account.signIn(null))
        assertEquals("s-1", net.store.session.value!!.token)
        val answers = List(3) { async { net.api.profile() } }.awaitAll()
        assertTrue(answers.all { it is app.larmu.client.ApiResult.Ok }, "repeated with the renewed session")
        assertEquals(2, logins, "one renewal for three rejected requests")
        assertEquals(listOf(true, false), tokens.asked, "the renewal without the picker")
        assertEquals("s-2", net.store.session.value!!.token)
        // Without an authorized account to pick silently: not renewed, the request fails as it is.
        tokens.answer = IdToken.NeedsUser
        assertFalse(net.account.reauthenticate(SessionCredentials("s-2", "u-1")))
    }

    @Test fun signOutRevokesHereAndForgetsEvenOffline() = runBlocking {
        val server = Server { s -> when (s.path) { "/devices" -> json(login("s-9")); "/account/profile" -> json(profile); else -> respond("", HttpStatusCode.NoContent) } }
        val net = AndroidNetwork.installForTest(context, server.http, Tokens())
        assertIs<SignIn.Done>(net.account.signIn(null))
        net.account.signOut()
        assertEquals("Bearer s-9", server.seen.last { it.path == "/sessions/revoke" }.auth)
        assertNull(net.store.session.value)
        val offline = AndroidNetwork.installForTest(context, Server { throw java.io.IOException("offline") }.http, Tokens())
        offline.store.save(SessionStore.Session("s-10", "u-1", "d-1", 1, kotlinx.datetime.Instant.parse("2027-01-01T00:00:00Z"), "지윤"))
        offline.account.signOut()
        assertNull(offline.store.session.value, "gone here though the server was not reached")
    }

    @Test fun aGoogleTokenBecomesAFirebaseTokenWithoutTheSdk() = runBlocking {
        val server = Server { s -> json("""{"idToken":"firebase-token","displayName":"지윤","email":"jiyun@example.com"}""") }
        val t = GoogleIdTokens.firebaseToken(server.http, "api-key", "google token&x", null, null)
        assertIs<IdToken.Fresh>(t)
        assertEquals("firebase-token", t.token)
        val body = Json.parseToJsonElement(server.seen.single().body).jsonObject
        assertEquals("id_token=google%20token%26x&providerId=google.com", body["postBody"]!!.jsonPrimitive.content)
        assertTrue(body["returnSecureToken"]!!.jsonPrimitive.boolean)
        assertFalse("firebase-token" in t.toString())
        val refused = GoogleIdTokens.firebaseToken(Server { json("{}", 400) }.http, "k", "g", null, null)
        assertEquals(IdToken.Failed("FIREBASE_400"), refused)
    }

    @Test fun theDisplayNameIsGooglesOrTheAddressesWithinTheRule() {
        assertEquals("지윤", AccountService.displayNameOf(IdToken.Fresh("t", " 지윤 ", null)))
        assertEquals("jiyun", AccountService.displayNameOf(IdToken.Fresh("t", null, "jiyun@example.com")))
        assertEquals(40, AccountService.displayNameOf(IdToken.Fresh("t", "가".repeat(50), null)).length)
    }
}
