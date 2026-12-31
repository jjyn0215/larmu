package app.larmu.core.data.account

import app.larmu.core.data.net.ApiClient
import app.larmu.core.data.net.ApiJson
import app.larmu.core.data.net.ApiResult
import app.larmu.core.data.net.LarmuApi
import app.larmu.core.data.net.apiCall
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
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
    fun aRenewalThatNeedsThePersonEndsTheSessionAndAsksNothingMore() = runTest {
        signedIn("t1")
        tokens.silentAnswer = IdToken.NeedsUser
        server.enqueue(error(401, "UNAUTHENTICATED"))

        val answer = accounts.authorized { bearer -> apiCall { api.profile(bearer) } }

        assertTrue((answer as ApiResult.Failure).unauthenticated)
        assertNull(store.session.value)
        assertEquals(SessionStore.ENDED_UNKNOWN, store.ended.value) // "sign in again"
        assertEquals(ApiResult.Failure(401, AccountRepository.NOT_SIGNED_IN), accounts.authorized { bearer -> apiCall { api.profile(bearer) } })
        assertEquals(1, server.requestCount)
        assertEquals(1, tokens.silentAsked.size)
    }

    @Test
    fun aRenewalForAnotherAccountIsNotUsed() = runTest {
        signedIn("t1")
        tokens.silentAnswer = IdToken.Fresh("dev:bob", "bob", "Bob", null)
        server.enqueue(error(401, "UNAUTHENTICATED"))

        accounts.authorized { bearer -> apiCall { api.profile(bearer) } }

        assertEquals("no sign-in as bob", 1, server.requestCount)
        assertNull(store.session.value)
        assertEquals(SessionStore.ENDED_UNKNOWN, store.ended.value)
    }

    @Test
    fun aRenewalWithoutAnAnswerKeepsTheSession() = runTest {
        signedIn("t1")
        tokens.silentAnswer = IdToken.NoConnection
        server.enqueue(error(401, "UNAUTHENTICATED"))

        val answer = accounts.authorized { bearer -> apiCall { api.profile(bearer) } }

        assertTrue((answer as ApiResult.Failure).unauthenticated)
        assertEquals("t1", store.session.value!!.token)
        assertNull(store.ended.value)
    }

    @Test
    fun aRenewalTheAccountRefusesEndsTheSessionWithWhy() = runTest {
        signedIn("t1")
        server.enqueue(error(401, "UNAUTHENTICATED"))
        server.enqueue(error(403, "ACCOUNT_DELETION_PENDING"))

        accounts.authorized { bearer -> apiCall { api.profile(bearer) } }

        assertNull(store.session.value)
        assertEquals("ACCOUNT_DELETED", store.ended.value)
    }

    @Test
    fun aRenewalUsesAndKeepsTheProvidersRefreshToken() = runTest {
        signedIn("t1", refresh = "r1")
        tokens.silentAnswer = IdToken.Fresh("fb-id-2", "alice", null, null, refresh = "r2")
        server.enqueue(error(401, "UNAUTHENTICATED"))
        server.enqueue(json(200, login("t2", alarm = true, epoch = "2")))
        server.enqueue(json(200, PROFILE))

        assertTrue(accounts.authorized { bearer -> apiCall { api.profile(bearer) } } is ApiResult.Ok)

        assertEquals(listOf<String?>("r1"), tokens.refreshAsked)
        server.takeRequest()
        assertEquals("fb-id-2", server.takeRequest().bodyJson().text("idToken"))
        val session = store.session.value!!
        assertEquals("t2", session.token)
        assertEquals("r2", session.providerRefresh) // rotated
        assertEquals("g1", session.generation) // a renewal keeps the generation
    }

    @Test
    fun concurrentCallsShareOneRenewalAndItsFailure() = runTest {
        signedIn("t1")
        val gate = CompletableDeferred<Unit>()
        tokens.silentGate = gate
        tokens.silentAnswer = IdToken.NoConnection
        val bearers = mutableListOf<String>()

        val calls = List(5) {
            async { accounts.authorized { bearer -> bearers += bearer; ApiResult.Failure(401, "UNAUTHENTICATED") } }
        }
        runCurrent()
        assertEquals("one renewal for all five", 1, tokens.silentAsked.size)
        gate.complete(Unit)
        val answers = calls.awaitAll()

        assertTrue(answers.all { it is ApiResult.Failure && it.code == "UNAUTHENTICATED" })
        assertEquals("the failed renewal is not tried again by those waiting on it", 1, tokens.silentAsked.size)
        assertEquals("nobody asks again", List(5) { "Bearer t1" }, bearers)
        assertEquals("t1", store.session.value!!.token)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun concurrentCallsShareOneRenewalAndItsNewToken() = runTest {
        signedIn("t1")
        val gate = CompletableDeferred<Unit>()
        tokens.silentGate = gate
        server.enqueue(json(200, login("t2", alarm = true, epoch = "2")))
        val bearers = mutableListOf<String>()

        val calls = List(5) {
            async {
                accounts.authorized { bearer ->
                    bearers += bearer
                    if (bearer == "Bearer t2") ApiResult.Ok(Unit) else ApiResult.Failure(401, "UNAUTHENTICATED")
                }
            }
        }
        runCurrent()
        gate.complete(Unit)
        val answers = calls.awaitAll()

        assertTrue(answers.all { it is ApiResult.Ok })
        assertEquals(1, tokens.silentAsked.size)
        assertEquals("one POST /devices", 1, server.requestCount)
        assertEquals(List(5) { "Bearer t1" } + List(5) { "Bearer t2" }, bearers.sorted())
    }

    @Test
    fun aLateOlderTokens401JoinsTheRunningRenewalAndNeverDisplacesIt() = runTest {
        signedIn("tA")
        val aAnswers = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        tokens.silentGate = gate
        tokens.silentAnswer = IdToken.NoConnection
        val bearers = mutableListOf<String>()
        fun failing(bearer: String): ApiResult<Unit> = bearers.add(bearer).let { ApiResult.Failure(401, "UNAUTHENTICATED") }

        // A request with tA, its answer late.
        val late = async { accounts.authorized { bearer -> aAnswers.await(); failing(bearer) } }
        runCurrent()
        // tA was renewed meanwhile into tB, and tB's renewal is running now.
        store.save(store.session.value!!.copy(token = "tB", epoch = "2"))
        val first = async { accounts.authorized { bearer -> failing(bearer) } }
        runCurrent()
        assertEquals(1, tokens.silentAsked.size)
        // tA's 401 arrives: it joins tB's renewal. Then another tB request gets its 401: it joins too.
        aAnswers.complete(Unit)
        runCurrent()
        val second = async { accounts.authorized { bearer -> failing(bearer) } }
        runCurrent()
        gate.complete(Unit)
        val answers = listOf(late, first, second).awaitAll()

        assertEquals("tB is renewed once, its failure shared", 1, tokens.silentAsked.size)
        assertTrue(answers.all { it is ApiResult.Failure && it.code == "UNAUTHENTICATED" })
        assertEquals(listOf("Bearer tA", "Bearer tB", "Bearer tB"), bearers.sorted())
        assertEquals("tB", store.session.value!!.token)
    }

    @Test
    fun aRequestTheFailedRenewalOutlivedSharesItsFailureAndALaterOneTriesAgain() = runTest {
        signedIn("t1")
        val gate = CompletableDeferred<Unit>()
        tokens.silentGate = gate
        tokens.silentAnswer = IdToken.NoConnection
        val outlivedAnswers = CompletableDeferred<Unit>()

        val first = async { accounts.authorized { ApiResult.Failure(401, "UNAUTHENTICATED") } }
        runCurrent()
        val outlived = async { accounts.authorized { outlivedAnswers.await(); ApiResult.Failure(401, "UNAUTHENTICATED") } }
        runCurrent()
        gate.complete(Unit)
        first.await()
        outlivedAnswers.complete(Unit) // its 401 comes after the renewal failed
        assertTrue((outlived.await() as ApiResult.Failure).unauthenticated)
        assertEquals("the failure it outlived is shared", 1, tokens.silentAsked.size)

        tokens.silentGate = null
        accounts.authorized { ApiResult.Failure(401, "UNAUTHENTICATED") } // sent after the failure
        assertEquals("a request sent later tries again", 2, tokens.silentAsked.size)
    }

    @Test
    fun aCancelledRenewalIsNoFailureSoALaterAnswersRenewal() = runTest {
        signedIn("t1")
        val gate = CompletableDeferred<Unit>()
        tokens.silentGate = gate
        val lateAnswers = CompletableDeferred<Unit>()

        val runner = async { accounts.authorized { ApiResult.Failure(401, "UNAUTHENTICATED") } }
        runCurrent()
        // Sent with t1 while t1's renewal runs; its 401 comes only after that renewal's call was cancelled.
        val late = async { accounts.authorized { bearer -> lateAnswers.await(); unauthenticatedUnless(bearer, "Bearer t2") } }
        runCurrent()
        runner.cancel()
        runCurrent()
        assertEquals(1, tokens.silentAsked.size)

        tokens.silentGate = null
        server.enqueue(json(200, login("t2", alarm = false, epoch = "2")))
        lateAnswers.complete(Unit)
        assertEquals("a cancelled renewal failed nothing: renewed again", ApiResult.Ok(Unit), late.await())
        assertEquals(2, tokens.silentAsked.size)
        assertEquals("t2", store.session.value!!.token)
    }

    @Test
    fun theCallsWaitingForACancelledRenewalRenewThemselves() = runTest {
        signedIn("t1")
        val gate = CompletableDeferred<Unit>()
        tokens.silentGate = gate

        val runner = async { accounts.authorized { ApiResult.Failure(401, "UNAUTHENTICATED") } }
        runCurrent()
        val waiting = async { accounts.authorized { bearer -> unauthenticatedUnless(bearer, "Bearer t2") } }
        runCurrent()
        assertEquals("it joined the running renewal", 1, tokens.silentAsked.size)
        tokens.silentGate = null
        server.enqueue(json(200, login("t2", alarm = false, epoch = "2")))
        runner.cancel()

        assertEquals(ApiResult.Ok(Unit), waiting.await())
        assertEquals("it ran its own renewal", 2, tokens.silentAsked.size)
    }

    @Test
    fun anOlderRenewalSettlingLateKeepsTheFailureOfTheTokenInUse() = runTest {
        signedIn("tA")
        val aSettles = CompletableDeferred<Unit>()
        accounts.settling = { token -> if (token == "tA") aSettles.await() }
        server.enqueue(json(200, login("tB", alarm = false, epoch = "2")))

        // tA's renewal stores tB, then its settling is held.
        val first = async { accounts.authorized { bearer -> unauthenticatedUnless(bearer, "Bearer tB") } }
        withContext(Dispatchers.Default) { withTimeout(10_000) { store.session.first { it?.token == "tB" } } }
        runCurrent()
        // A request with tB, its 401 late; then tB's renewal fails (no connection) and settles first.
        val lateAnswers = CompletableDeferred<Unit>()
        val lateB = async { accounts.authorized { lateAnswers.await(); ApiResult.Failure(401, "UNAUTHENTICATED") } }
        runCurrent()
        tokens.silentAnswer = IdToken.NoConnection
        val failedB = accounts.authorized { ApiResult.Failure(401, "UNAUTHENTICATED") }
        assertTrue((failedB as ApiResult.Failure).unauthenticated)
        assertEquals(2, tokens.silentAsked.size)
        // tA's renewal settles now: it succeeded, and must not clear tB's failure.
        aSettles.complete(Unit)
        assertEquals(ApiResult.Ok(Unit), first.await())
        lateAnswers.complete(Unit)

        assertTrue((lateB.await() as ApiResult.Failure).unauthenticated)
        assertEquals("tB's failure is shared with the request it outlived, not tried again", 2, tokens.silentAsked.size)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun a401WhoseBodyDoesNotReadStrictlyIsTheAnswerNotRenewed() = runTest {
        val strict = AccountRepository(api, store, listOf(tokens), { FACTS }, POLICY, errors = ApiJson.strict)
        signedIn("t1")
        server.enqueue(json(401, """{"code":"UNAUTHENTICATED","messageKey":"error.unauthenticated","requestId":"r1","hint":"new"}"""))

        val answer = strict.authorized { bearer -> apiCall(ApiJson.strict) { api.profile(bearer) } }

        assertEquals(ApiResult.Failure(401, ApiResult.UNREADABLE), answer)
        assertTrue(tokens.silentAsked.isEmpty())
        assertEquals(1, server.requestCount)
        assertEquals("t1", store.session.value!!.token)
    }

    @Test
    fun aSignInWhoseProfile401DoesNotReadKeepsNothing() = runTest {
        val strict = AccountRepository(api, store, listOf(tokens), { FACTS }, POLICY, errors = ApiJson.strict)
        server.enqueue(json(200, login("t1", alarm = true)))
        server.enqueue(json(401, """{"code":"UNAUTHENTICATED","messageKey":"error.unauthenticated","requestId":"r1","hint":"new"}"""))

        assertEquals(SignInResult.Failed(ApiResult.UNREADABLE), strict.signIn(SignInRequest.Dev("alice")))
        assertNull(store.session.value)
    }

    @Test
    fun aRequestIsNotSentAgainWithAnotherSignInsToken() = runTest {
        signedIn("t1")
        val gate = CompletableDeferred<Unit>()
        tokens.silentGate = gate
        server.enqueue(json(200, login("t2", alarm = true, epoch = "2"))) // the renewal's, not kept
        server.enqueue(MockResponse.Builder().code(204).build()) // its revocation
        val bearers = mutableListOf<String>()

        val calls = List(3) { async { accounts.authorized { bearer -> bearers += bearer; ApiResult.Failure(401, "UNAUTHENTICATED") } } }
        runCurrent()
        // Meanwhile the person signed out and in again: another generation.
        store.save(Session("t9", "u1", "d1", "3", "2027-03-30T00:00:00Z", IdTokenSource.DEV, "alice", "Alice", null, true, "g2"))
        gate.complete(Unit)
        val answers = calls.awaitAll()

        assertTrue(answers.all { it == ApiResult.Failure(401, AccountRepository.SESSION_CHANGED) })
        assertEquals("never sent with the new generation's token", List(3) { "Bearer t1" }, bearers)
        assertEquals("t9", store.session.value!!.token)
        server.takeRequest()
        val revoke = server.takeRequest()
        assertEquals("/api/v1/sessions/revoke", revoke.url.encodedPath)
        assertEquals("Bearer t2", revoke.headers["Authorization"])
    }

    @Test
    fun aSignInWhoseNewSessionIsRevokedKeepsNothingAndSaysWhy() = runTest {
        server.enqueue(json(200, login("t1", alarm = true)))
        server.enqueue(error(401, "SESSION_REVOKED", reason = "REMOTE_SIGN_OUT"))

        assertEquals(SignInResult.Failed("SESSION_REVOKED"), accounts.signIn(SignInRequest.Dev("alice")))

        assertNull(store.session.value)
        assertEquals("REMOTE_SIGN_OUT", store.ended.value)
        assertTrue(tokens.silentAsked.isEmpty())
    }

    @Test
    fun aSignInWhoseNewSessionIsUnknownKeepsNothing() = runTest {
        server.enqueue(json(200, login("t1", alarm = true)))
        server.enqueue(error(401, "UNAUTHENTICATED"))

        assertEquals(SignInResult.Failed("UNAUTHENTICATED"), accounts.signIn(SignInRequest.Dev("alice")))

        assertNull(store.session.value)
        assertNull(store.ended.value)
        assertEquals(2, server.requestCount)
        assertTrue(tokens.silentAsked.isEmpty())
    }

    @Test
    fun aSignInWithoutTheProfilesAnswerKeepsTheSessionWithTheTokensName() = runTest {
        tokens.interactiveAnswer = IdToken.Fresh("fb-id", "alice", "Alice G", "alice@example.com", refresh = "r0")
        server.enqueue(json(200, login("t1", alarm = true)))
        server.enqueue(MockResponse.Builder().code(503).build())

        assertEquals(SignInResult.Done(receiving = true, enrolled = false), accounts.signIn(SignInRequest.Dev("alice")))

        val session = store.session.value!!
        assertEquals("t1", session.token)
        assertEquals("Alice G", session.displayName)
        assertEquals("r0", session.providerRefresh)
        assertTrue(session.generation.isNotEmpty())
    }

    @Test
    fun everySignInIsANewGeneration() = runTest {
        server.enqueue(json(200, login("t1", alarm = true)))
        server.enqueue(json(200, PROFILE))
        server.enqueue(json(200, login("t2", alarm = true, epoch = "2")))
        server.enqueue(json(200, PROFILE))

        accounts.signIn(SignInRequest.Dev("alice"))
        val first = store.session.value!!.generation
        accounts.signIn(SignInRequest.Dev("alice"))

        assertTrue(first != store.session.value!!.generation)
    }

    @Test
    fun aRenewedTokenRefusedAtOnceEndsTheSessionSoNothingRenewsAgain() = runTest {
        // R3-2 step 1 second review: the server refuses the renewed token too. Renewing again would get the same answer, and
        // every new call (the account sync's next run) may renew once: the session ends here, as one that cannot be renewed.
        signedIn("t1")
        server.enqueue(error(401, "UNAUTHENTICATED"))
        server.enqueue(json(200, login("t2", alarm = true, epoch = "2")))
        server.enqueue(error(401, "UNAUTHENTICATED"))

        val answer = accounts.authorized { bearer -> apiCall { api.profile(bearer) } }

        assertTrue((answer as ApiResult.Failure).unauthenticated)
        assertNull(store.session.value)
        assertEquals(SessionStore.ENDED_UNKNOWN, store.ended.value) // "sign in again"
        assertEquals(ApiResult.Failure(401, AccountRepository.NOT_SIGNED_IN), accounts.authorized { bearer -> apiCall { api.profile(bearer) } })
        assertEquals("one renewal, nothing asked after the refusal", 3, server.requestCount)
        assertEquals(1, tokens.silentAsked.size)
    }

    @Test
    fun aRenewedTokenRefusedAfterTheSessionMovedOnEndsNothing() = runTest {
        // The refusal is the renewed session's: a sign-in that replaced it meanwhile (the server's 401 to a replaced token has no
        // reason) stays.
        signedIn("t1")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.url.encodedPath.endsWith("/devices") -> json(200, login("t2", alarm = true, epoch = "2"))
                request.headers["Authorization"] == "Bearer t2" -> {
                    store.save(store.session.value!!.copy(token = "t3", epoch = "3", generation = "g2"))
                    error(401, "UNAUTHENTICATED")
                }
                else -> error(401, "UNAUTHENTICATED")
            }
        }

        accounts.authorized { bearer -> apiCall { api.profile(bearer) } }

        assertEquals("t3", store.session.value!!.token)
        assertNull(store.ended.value)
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

    private fun unauthenticatedUnless(bearer: String, ok: String): ApiResult<Unit> =
        if (bearer == ok) ApiResult.Ok(Unit) else ApiResult.Failure(401, "UNAUTHENTICATED")

    private fun signedIn(token: String, receiving: Boolean = true, refresh: String? = null) =
        store.save(Session(token, "u1", "d1", "1", "2027-03-30T00:00:00Z", IdTokenSource.DEV, "alice", "Alice", null, receiving, "g1", refresh))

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
