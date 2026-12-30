package app.larmu.core.data.account

import app.larmu.core.data.net.ApiClient
import app.larmu.core.data.net.ApiResult
import app.larmu.core.data.net.LarmuApi
import app.larmu.core.data.net.apiCall
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The sign-in flow and the session's 401 handling against a scripted server (the real Retrofit client, no Android). */
class AccountRepositoryTest {
    private val server = MockWebServer()
    private val store = MemorySessionStore("android-0123456789")
    private val tokens = FakeTokens()
    private lateinit var api: LarmuApi
    private lateinit var accounts: AccountRepository

    @Before
    fun setUp() {
        server.start()
        api = ApiClient.create(server.url("/api/v1/").toString())
        accounts = AccountRepository(api, store, listOf(tokens), { FACTS }, POLICY)
    }

    @After
    fun tearDown() = server.close()

    @Test
    fun aNewAccountEnrollsThenSignsInReceiving() = runTest {
        server.enqueue(error(403, "ENROLLMENT_REQUIRED"))
        server.enqueue(json(200, PROFILE))
        server.enqueue(json(200, login("t1", alarm = true)))

        val result = accounts.signIn(SignInRequest.Dev("alice"))

        assertEquals(SignInResult.Done(receiving = true, enrolled = true), result)
        val first = server.takeRequest().bodyJson()
        val enroll = server.takeRequest()
        assertEquals("/api/v1/account/enroll", enroll.url.encodedPath)
        val body = enroll.bodyJson()
        assertEquals("dev:alice", body.text("idToken"))
        assertEquals("2026-12-04", body.text("termsVersion"))
        assertEquals("2026-12-21", body.text("privacyVersion"))
        assertEquals("Alice", body.text("displayName"))
        assertEquals("ko", body.text("uiLanguage"))
        assertEquals("ko-KR", body.text("formatLocale"))
        assertEquals("Asia/Seoul", body.text("displayZoneId"))
        assertEquals("H23", body.text("hourCycle"))
        assertEquals(8, body.size)
        val again = server.takeRequest()
        assertEquals("/api/v1/devices", again.url.encodedPath)
        assertEquals(first, again.bodyJson())
        assertEquals("dev:alice", first.text("idToken"))
        assertEquals("android-0123456789", first.text("installationId"))
        assertEquals("ANDROID", first.text("platform"))
        assertTrue(first.getValue("alarmEnabled").jsonPrimitive.boolean)
        assertEquals(1, first.getValue("planAlgorithmVersion").jsonPrimitive.int)
        assertEquals(1, first.getValue("schemaVersion").jsonPrimitive.int)
        assertEquals("Pixel 9", first.text("displayName"))
        assertEquals("a".repeat(64), first.text("installKey"))
        assertFalse("no nulls are sent", first.values.any { it.toString() == "null" })

        val session = store.session.value!!
        assertEquals("t1", session.token)
        assertEquals("u1", session.userId)
        assertEquals("d1", session.deviceId)
        assertEquals("1", session.epoch)
        assertEquals(IdTokenSource.DEV, session.provider)
        assertEquals("alice", session.subject)
        assertEquals("Alice", session.displayName)
        assertEquals("a***@example.com", session.maskedEmail)
        assertTrue(session.receiving)
    }

    @Test
    fun atTheDeviceLimitItSignsInWithoutReceiving() = runTest {
        server.enqueue(error(422, "DEVICE_LIMIT_EXCEEDED"))
        server.enqueue(json(200, login("t1", alarm = false)))
        server.enqueue(json(200, PROFILE.replace("\"Alice\"", "\"Alice K\"")))

        assertEquals(SignInResult.Done(receiving = false, enrolled = false), accounts.signIn(SignInRequest.Dev("alice")))

        assertTrue(server.takeRequest().bodyJson().getValue("alarmEnabled").jsonPrimitive.boolean)
        assertFalse(server.takeRequest().bodyJson().getValue("alarmEnabled").jsonPrimitive.boolean)
        val profile = server.takeRequest()
        assertEquals("/api/v1/account/profile", profile.url.encodedPath)
        assertEquals("Bearer t1", profile.headers["Authorization"])
        assertEquals("Alice K", store.session.value!!.displayName) // the account's own name, not the token's
        assertFalse(store.session.value!!.receiving)
    }

    @Test
    fun signInFailures() = runTest {
        server.enqueue(error(403, "ACCOUNT_DELETION_PENDING"))
        assertEquals(SignInResult.DeletionPending, accounts.signIn(SignInRequest.Dev("alice")))
        server.enqueue(error(403, "GOOGLE_SIGN_IN_REQUIRED"))
        assertEquals(SignInResult.Failed("GOOGLE_SIGN_IN_REQUIRED"), accounts.signIn(SignInRequest.Dev("alice")))
        server.enqueue(MockResponse.Builder().code(502).body("<html>bad gateway</html>").build())
        assertEquals(SignInResult.Failed("HTTP_502"), accounts.signIn(SignInRequest.Dev("alice")))
        tokens.interactiveAnswer = IdToken.Cancelled
        assertEquals(SignInResult.Cancelled, accounts.signIn(SignInRequest.Dev("alice")))
        tokens.interactiveAnswer = IdToken.Unavailable
        assertEquals(SignInResult.Unavailable, accounts.signIn(SignInRequest.Dev("alice")))
        assertEquals(3, server.requestCount)
        assertNull(store.session.value)

        server.close()
        tokens.interactiveAnswer = IdToken.Fresh("dev:alice", "alice", "Alice", null)
        assertEquals(SignInResult.NoConnection, accounts.signIn(SignInRequest.Dev("alice")))
    }

    @Test
    fun aGoogleSignInWithoutItsSourceIsUnavailable() = runTest {
        val devOnly = AccountRepository(api, store, listOf(FakeTokens(IdTokenSource.DEV)), { FACTS }, POLICY)
        assertFalse(devOnly.hasProvider(IdTokenSource.GOOGLE))
        assertFalse(devOnly.canSignIn(IdTokenSource.GOOGLE))
        val noServer = AccountRepository(null, store, listOf(tokens), { FACTS }, POLICY)
        assertFalse(noServer.canSignIn(IdTokenSource.DEV))
        assertEquals(SignInResult.Unavailable, noServer.signIn(SignInRequest.Dev("alice")))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun aRevokedSessionEndsHereWithItsReasonAndIsNotRenewed() = runTest {
        signedIn("t1")
        server.enqueue(error(401, "SESSION_REVOKED", reason = "DEVICE_REMOVED"))

        val answer = accounts.authorized { bearer -> apiCall { api.profile(bearer) } }

        assertTrue((answer as ApiResult.Failure).revoked)
        assertNull(store.session.value)
        assertEquals("DEVICE_REMOVED", store.ended.value)
        assertEquals(1, server.requestCount)
        assertTrue(tokens.silentAsked.isEmpty())
    }

    @Test
    fun anExpiredSessionIsRenewedOnceWithoutThePersonThenAskedAgain() = runTest {
        signedIn("t1", receiving = false)
        server.enqueue(error(401, "UNAUTHENTICATED"))
        server.enqueue(json(200, login("t2", alarm = false, epoch = "2")))
        server.enqueue(json(200, PROFILE))

        val answer = accounts.authorized { bearer -> apiCall { api.profile(bearer) } }

        assertTrue(answer is ApiResult.Ok)
        assertEquals(listOf("alice"), tokens.silentAsked)
        assertEquals("Bearer t1", server.takeRequest().headers["Authorization"])
        val renewal = server.takeRequest().bodyJson()
        assertFalse("receiving stays as the server has it", renewal.containsKey("alarmEnabled"))
        assertFalse("the row keeps its name", renewal.containsKey("displayName"))
        assertEquals("Bearer t2", server.takeRequest().headers["Authorization"])
        val session = store.session.value!!
        assertEquals("t2", session.token)
        assertEquals("2", session.epoch)
        assertEquals("alice", session.subject)
        assertEquals("Alice", session.displayName)
    }

    @Test
    fun aRenewalThatNeedsThePersonLeavesTheSession() = runTest {
        signedIn("t1")
        tokens.silentAnswer = IdToken.NeedsUser
        server.enqueue(error(401, "UNAUTHENTICATED"))

        val answer = accounts.authorized { bearer -> apiCall { api.profile(bearer) } }

        assertTrue((answer as ApiResult.Failure).unauthenticated)
        assertEquals("t1", store.session.value!!.token)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun aRenewalForAnotherAccountIsNotUsed() = runTest {
        signedIn("t1")
        tokens.silentAnswer = IdToken.Fresh("dev:bob", "bob", "Bob", null)
        server.enqueue(error(401, "UNAUTHENTICATED"))

        accounts.authorized { bearer -> apiCall { api.profile(bearer) } }

        assertEquals("t1", store.session.value!!.token)
        assertEquals("no sign-in as bob", 1, server.requestCount)
    }

    @Test
    fun aRevokedSessionAfterARenewalEndsThatOne() = runTest {
        signedIn("t1")
        server.enqueue(error(401, "UNAUTHENTICATED"))
        server.enqueue(json(200, login("t2", alarm = true, epoch = "2")))
        server.enqueue(error(401, "SESSION_REVOKED", reason = "REMOTE_SIGN_OUT"))

        accounts.authorized { bearer -> apiCall { api.profile(bearer) } }

        assertNull(store.session.value)
        assertEquals("REMOTE_SIGN_OUT", store.ended.value)
    }

    @Test
    fun aReportAboutAnOlderSessionEndsNothing() = runTest {
        signedIn("t2")
        assertFalse(accounts.revokedHere("t1", "SIGNED_OUT"))
        assertEquals("t2", store.session.value!!.token)
        assertTrue(accounts.revokedHere("t2", null))
        assertEquals(SessionStore.ENDED_UNKNOWN, store.ended.value)
    }

    @Test
    fun withoutASessionNothingIsAsked() = runTest {
        val answer = accounts.authorized { bearer -> apiCall { api.profile(bearer) } }
        assertEquals(ApiResult.Failure(401, AccountRepository.NOT_SIGNED_IN), answer)
        assertEquals(0, server.requestCount)
    }

    private fun signedIn(token: String, receiving: Boolean = true) =
        store.save(Session(token, "u1", "d1", "1", "2027-03-30T00:00:00Z", IdTokenSource.DEV, "alice", "Alice", null, receiving))

    private fun json(code: Int, body: String) = MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    private fun error(code: Int, errorCode: String, reason: String? = null): MockResponse {
        val extra = reason?.let { ""","reason":"$it"""" }.orEmpty()
        return json(code, """{"code":"$errorCode","messageKey":"error.${errorCode.lowercase()}","requestId":"r1"$extra}""")
    }

    private fun login(token: String, alarm: Boolean, epoch: String = "1") = """{"device":{"deviceId":"d1","platform":"ANDROID","alarmEnabled":$alarm,
        |"capabilities":[],"planAlgorithmVersion":1,"schemaVersion":1,"appVersion":"0.3.0","osVersion":"Android 15","hasPushToken":false,
        |"lastSeenAt":"2026-12-30T00:00:00Z","createdAt":"2026-12-30T00:00:00Z","current":true,"displayName":"Pixel 9"},
        |"session":{"userId":"u1","deviceId":"d1","sessionToken":"$token","sessionEpoch":"$epoch","expiresAt":"2027-03-30T00:00:00Z"}}""".trimMargin()

    private fun RecordedRequest.bodyJson(): JsonObject = Json.parseToJsonElement(body!!.utf8()).jsonObject

    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content

    private companion object {
        const val PROFILE = """{"userId":"u1","displayName":"Alice","email":"alice@example.com","uiLanguage":"ko","formatLocale":"ko-KR",
            "displayZoneId":"Asia/Seoul","hourCycle":"H23","termsVersion":"2026-12-04","privacyVersion":"2026-12-21","profileRevision":"1"}"""
    }
}
