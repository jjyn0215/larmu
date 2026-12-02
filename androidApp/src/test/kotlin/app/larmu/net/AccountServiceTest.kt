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
import kotlinx.serialization.json.booleanOrNull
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
import kotlin.test.assertNotNull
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

    @After fun reset() { AndroidNetwork.resetForTest(); SessionStore.resetForTest(); app.larmu.engine.EngineHost.resetForTest() }

    private class Seen(val method: String, val path: String, val body: String, val auth: String?)

    /**
     * The server: every authenticated route answers 401 unless it carries a session token it issued (I1 review 2) — only
     * `POST /devices` and `/account/enroll` take the ID token in their body instead.
     */
    private inner class Server(val answer: suspend MockRequestHandleScope.(Seen) -> HttpResponseData) {
        val seen = mutableListOf<Seen>()
        val http = HttpClient(MockEngine { req ->
            val s = req.seen()
            synchronized(seen) { seen += s }
            val open = s.path == "/devices" && s.method == "POST" || s.path == "/account/enroll" || "identitytoolkit" in req.url.host
            if (!open && s.auth?.removePrefix("Bearer ") !in issued) json(error("UNAUTHENTICATED"), 401) else answer(s)
        })
        private fun HttpRequestData.seen() = Seen(method.value, url.encodedPath.removePrefix("/api/v1"), (body as? TextContent)?.text.orEmpty(), headers[HttpHeaders.Authorization])
    }

    /** Session tokens the test server issued. */
    private val issued = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    /** From here on the server rejects s-1 (expired): set after the sign-in, which reads the profile with it. */
    @Volatile private var expired = false
    /** The next profile read with the current session is rejected once (a renewal is due). */
    @Volatile private var renewNext = false

    private fun MockRequestHandleScope.json(body: String, status: Int = 200) =
        respond(body, HttpStatusCode.fromValue(status), headersOf(HttpHeaders.ContentType, "application/json"))

    private fun error(code: String) = """{"code":"$code","messageKey":"x","requestId":"r"}"""

    private fun login(token: String, alarmEnabled: Boolean = true, user: String = "u-1"): String {
        issued += token
        return """{"device":{"deviceId":"d-1","platform":"ANDROID","alarmEnabled":$alarmEnabled,"hasPushToken":false,"createdAt":"2026-10-01T00:00:00Z"},""" +
            """"session":{"userId":"$user","deviceId":"d-1","sessionToken":"$token","sessionEpoch":"1","expiresAt":"2027-01-01T00:00:00Z"}}"""
    }

    // PRD rev 9 (2026-11-29): an account made now has no age values — the profile comes without them.
    private val profile = """{"userId":"u-1","displayName":"지윤","uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul","hourCycle":"H23",""" +
        """"termsVersion":"draft-2026-10","privacyVersion":"draft-2026-10","profileRevision":"1"}"""

    private class Tokens : IdTokenSource {
        val asked = mutableListOf<Boolean>()
        var answer: IdToken = IdToken.Fresh("id-token-1", "지윤", "jiyun@example.com", "sub-1")
        override suspend fun token(activity: android.app.Activity?, interactive: Boolean): IdToken { synchronized(asked) { asked += interactive }; return answer }
    }

    @Test fun aNewGoogleAccountIsEnrolledThenSignedInWithTheSameToken() = runBlocking {
        // This app's SSAID on this phone (Robolectric has none unless set): the sign-in sends its digest, never the value.
        android.provider.Settings.Secure.putString(context.contentResolver, android.provider.Settings.Secure.ANDROID_ID, "5f3c2a19e0d4b781")
        var registered = 0
        val server = Server { s ->
            when (s.path) {
                "/devices" -> if (registered++ == 0) json(error("ENROLLMENT_REQUIRED"), 403) else json(login("s-1"))
                "/account/enroll" -> json(profile)
                "/account/profile" -> json(profile.replace("\"지윤\"", "\"윤지\""))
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
        assertEquals(listOf("id-token-1", PolicyVersions.TERMS, PolicyVersions.PRIVACY, "지윤"),
            listOf("idToken", "termsVersion", "privacyVersion", "displayName").map { enroll[it]!!.jsonPrimitive.content })
        assertTrue("age16Confirmed" !in enroll && "agePolicyVersion" !in enroll, "no age check (PRD rev 9): neither field is sent")
        val device = Json.parseToJsonElement(server.seen[2].body).jsonObject
        assertEquals(net.store.installationId, device["installationId"]!!.jsonPrimitive.content)
        assertTrue(device["alarmEnabled"]!!.jsonPrimitive.boolean, "this device asks to receive")
        assertEquals(DeviceIdentity.name(context), device["displayName"]!!.jsonPrimitive.content, "a sign-in names this phone")
        val key = DeviceIdentity.keyOf(context.packageName, "5f3c2a19e0d4b781")
        assertNotNull(key)
        assertEquals(key, DeviceIdentity.installKey(context))
        assertEquals(key, device["installKey"]!!.jsonPrimitive.content, "and says which app on which phone, as a digest")
        assertFalse("5f3c2a19e0d4b781" in server.seen[2].body, "the SSAID itself never leaves the phone")
        assertEquals("Bearer s-1", server.seen.single { it.path == "/account/profile" }.auth, "I1 review 2: the profile is read with the new session")
        assertEquals("u-1" to "윤지", net.store.session.value!!.let { it.userId to it.displayName }, "the account's name as the server has it (D3)")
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
        val done = assertIs<SignIn.Done>(net.account.signIn(null))
        assertFalse(done.receiving, "said to the screen that signed in (it leads to the devices)")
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
                "/account/profile" -> if (expired && s.auth == "Bearer s-1") json(error("SESSION_EXPIRED"), 401) else json(profile)
                else -> json("{}", 404)
            }
        }
        val tokens = Tokens()
        val net = AndroidNetwork.installForTest(context, server.http, tokens)
        assertIs<SignIn.Done>(net.account.signIn(null))
        expired = true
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

    /** I1 review 1 (P9): a silent renewal for another Google identity is not used — nothing is registered, nothing stored. */
    @Test fun aRenewalForAnotherIdentityIsRefusedBeforeTheServer() = runBlocking {
        var logins = 0
        val server = Server { s ->
            when (s.path) {
                "/devices" -> json(login("s-${++logins}"))
                "/account/profile" -> if (expired && s.auth == "Bearer s-1") json(error("SESSION_EXPIRED"), 401) else json(profile)
                else -> json("{}", 404)
            }
        }
        val tokens = Tokens()
        val net = AndroidNetwork.installForTest(context, server.http, tokens)
        assertIs<SignIn.Done>(net.account.signIn(null))
        expired = true
        tokens.answer = IdToken.Fresh("id-token-b", "민준", "minjun@example.com", "sub-2")
        assertIs<app.larmu.client.ApiResult.Failure>(net.api.profile())
        assertEquals(1, server.seen.count { it.path == "/devices" }, "not registered as the other identity")
        assertEquals("s-1" to "u-1", net.store.session.value!!.let { it.token to it.userId }, "the session kept as it was")
    }

    /** I1 review 1 (P9): the server issued the renewal to another account — that session is revoked with its own token, not stored. */
    @Test fun aSessionIssuedToAnotherAccountIsRevokedNeverStored() = runBlocking {
        var logins = 0
        var removable = true
        val server = Server { s ->
            when (s.path) {
                "/devices" -> if (logins++ == 0) json(login("s-1")) else json(login("s-b", user = "u-2"))
                "/account/profile" -> if (expired && s.auth == "Bearer s-1") json(error("SESSION_EXPIRED"), 401) else json(profile)
                "/devices/d-1" -> if (removable) respond("", HttpStatusCode.NoContent) else json(error("INTERNAL"), 500)
                "/sessions/revoke" -> respond("", HttpStatusCode.NoContent)
                else -> json("{}", 404)
            }
        }
        val tokens = Tokens()
        val net = AndroidNetwork.installForTest(context, server.http, tokens)
        assertIs<SignIn.Done>(net.account.signIn(null))
        expired = true
        tokens.answer = IdToken.Fresh("id-token-b", "민준", null, null) // no identity to compare before asking
        assertIs<app.larmu.client.ApiResult.Failure>(net.api.profile())
        val removal = server.seen.single { it.path == "/devices/d-1" }
        assertEquals("DELETE" to "Bearer s-b", removal.method to removal.auth, "the stray device row and its session go, with its own token")
        assertFalse(server.seen.any { it.path == "/sessions/revoke" }, "removed already")
        assertEquals("s-1" to "u-1", net.store.session.value!!.let { it.token to it.userId }, "never the other account's session")
        assertFalse(server.seen.any { it.path == "/account/profile" && it.auth == "Bearer s-b" }, "not repeated as the other account")
        // The row cannot be removed: the session is revoked at least.
        removable = false
        assertIs<app.larmu.client.ApiResult.Failure>(net.api.profile())
        assertEquals("Bearer s-b", server.seen.single { it.path == "/sessions/revoke" }.auth)
        assertEquals("s-1", net.store.session.value!!.token)
    }

    /**
     * I1 review 3 (FR-025) with s1d4: a renewal does not change this device's receiving — it leaves `alarmEnabled` out and the
     * server keeps its value; only an off this device holds (queued, or the server's last answer) is said, as false.
     */
    @Test fun aRenewalKeepsThisDevicesReceivingAsItIs() = runBlocking {
        var logins = 0
        var stored: Boolean? = null // the server's value for this installation
        val sent = mutableListOf<kotlinx.serialization.json.JsonElement?>()
        val names = mutableListOf<kotlinx.serialization.json.JsonElement?>()
        val server = Server { s ->
            when (s.path) {
                "/devices" -> {
                    val asked = Json.parseToJsonElement(s.body).jsonObject["alarmEnabled"]
                    names += Json.parseToJsonElement(s.body).jsonObject["displayName"]
                    sent += asked
                    val on = (asked as? kotlinx.serialization.json.JsonPrimitive)?.booleanOrNull ?: stored ?: false
                    stored = on
                    json(login("s-${++logins}", alarmEnabled = on))
                }
                "/account/profile" -> if (renewNext && s.auth == "Bearer s-$logins") { renewNext = false; json(error("SESSION_EXPIRED"), 401) } else json(profile)
                else -> json("{}", 404)
            }
        }
        val net = AndroidNetwork.installForTest(context, server.http, Tokens())
        assertIs<SignIn.Done>(net.account.signIn(null))
        expired = true
        assertEquals(true, (sent.single() as kotlinx.serialization.json.JsonPrimitive).boolean, "an explicit sign-in asks to receive")
        // Receiving: the renewal says nothing about it.
        renewNext = true
        net.api.profile()
        assertTrue(sent[1] == null || sent[1] is kotlinx.serialization.json.JsonNull, "left out: the server keeps it")
        assertTrue(names[0] != null && names[1] == null, "a renewal keeps the row's name (one chosen on the web stays)")
        assertEquals(true, net.ledger.receiving("u-1", "d-1"), "the answer's value is the value here")
        // Turned off since (the devices screen, or the server's answer): the renewal says off.
        net.ledger.serverReceive("u-1", "d-1", false)
        stored = false
        renewNext = true
        net.api.profile()
        assertEquals(false, (sent[2] as kotlinx.serialization.json.JsonPrimitive).boolean, "an off this device holds is said")
        // Nothing known here any more: left out again, the server's value stands.
        net.ledger.end("u-1")
        renewNext = true
        net.api.profile()
        assertTrue(sent[3] == null || sent[3] is kotlinx.serialization.json.JsonNull)
        assertEquals(false, net.ledger.receiving("u-1", "d-1"), "still off, as the server had it")
    }

    /** I1 review (남은 이슈): sign-out sends the queued offs first, then revokes the session, then ends the account here. */
    @OptIn(app.larmu.storage.RevocationOutboxApi::class)
    @Test fun signOutRevokesHereAndForgetsEvenOffline() = runBlocking {
        var offAnswer = 200
        val server = Server { s ->
            when (s.path) {
                "/devices" -> json(login("s-9"))
                "/account/profile" -> json(profile)
                "/devices/d-2" -> if (offAnswer != 200) json(error("UNAVAILABLE"), offAnswer)
                    else json("""{"deviceId":"d-2","platform":"ANDROID","alarmEnabled":false,"hasPushToken":false,"createdAt":"2026-10-01T00:00:00Z"}""")
                else -> respond("", HttpStatusCode.NoContent)
            }
        }
        val net = AndroidNetwork.installForTest(context, server.http, Tokens())
        assertIs<SignIn.Done>(net.account.signIn(null))
        net.ledger.queueOff("u-1", app.larmu.storage.RevocationKind.DEVICE_RECEIVE_OFF, "d-2", """{"alarmEnabled":false}""", "off-key-1")
        offAnswer = 503
        net.flush() // tried once: now it waits out a backoff (I1 re-review Low 2)
        offAnswer = 200
        net.account.signOut()
        assertEquals(listOf("PATCH /devices/d-2", "PATCH /devices/d-2", "POST /sessions/revoke"), server.seen.drop(2).map { "${it.method} ${it.path}" },
            "the off first — again though its backoff had not run out — then the session")
        assertEquals("Bearer s-9", server.seen.last { it.path == "/sessions/revoke" }.auth)
        assertNull(net.store.session.value)
        assertNull(net.ledger.receiving("u-1", "d-1"), "the account's namespace is gone here")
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
