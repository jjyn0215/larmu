package app.larmu.desktop.auth

import app.larmu.client.LarmuApi
import app.larmu.client.SessionAuth
import app.larmu.client.SessionCredentials
import app.larmu.desktop.DesktopGraph
import app.larmu.desktop.DesktopPaths
import app.larmu.client.EventStream
import app.larmu.desktop.net.DesktopSync
import app.larmu.engine.EngineCore
import app.larmu.net.IdToken
import app.larmu.net.IdTokenSource
import app.larmu.net.SignInHost
import app.larmu.net.DeviceFacts
import app.larmu.net.SignIn
import app.larmu.shared.protocol.DeviceDto
import app.larmu.shared.protocol.DeviceLoginResponse
import app.larmu.shared.protocol.HourCycle
import app.larmu.shared.protocol.PairingCreated
import app.larmu.shared.protocol.PairingLink
import app.larmu.shared.protocol.PairingState
import app.larmu.shared.protocol.PairingStatus
import app.larmu.shared.protocol.Platform
import app.larmu.shared.protocol.ProfileDto
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.SessionGrant
import app.larmu.shared.protocol.SessionRevokeReason
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlinx.serialization.KSerializer
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** M10 Q3 (plan §5.1, §8 QR 로그인): the PC side of the QR sign-in against a scripted server. */
class QrSignInTest {
    private val dir = Files.createTempDirectory("larmu-qr")
    @AfterTest fun clean() { dir.toFile().deleteRecursively() }

    private val user = "11111111-1111-4111-8111-111111111111"
    private val device = "22222222-2222-4222-8222-222222222222"
    private fun token(n: Int) = ("t$n" + "x".repeat(43)).take(43)
    private fun <T> json(s: KSerializer<T>, v: T) = ProtocolJson.strict.encodeToString(s, v)
    private fun MockRequestHandleScope.ok(body: String, status: Int = 200): HttpResponseData =
        respond(body, HttpStatusCode.fromValue(status), headersOf(HttpHeaders.ContentType, "application/json"))
    private fun MockRequestHandleScope.error(status: Int, code: String) = ok("""{"code":"$code","messageKey":"x","requestId":"r"}""", status)

    private val login = DeviceLoginResponse(
        DeviceDto(device, Platform.DESKTOP, alarmEnabled = true, hasPushToken = false, createdAt = Instant.parse("2026-12-01T00:00:00Z")),
        SessionGrant(user, device, "session-1", 3, Clock.System.now() + (90 * 24 * 60).minutes),
    )
    private val facts = { DeviceFacts("0.1.0", 14, "ko", "ko-KR", "Asia/Seoul", true, "study-pc", "Ubuntu 24.04", Platform.DESKTOP) }

    private fun api(handler: suspend MockRequestHandleScope.(path: String, method: String) -> HttpResponseData, seen: MutableList<Triple<String, String, String?>>) =
        LarmuApi(HttpClient(MockEngine { req ->
            val path = req.url.encodedPath.removePrefix("/api/v1")
            seen += Triple(req.method.value, path, req.headers[HttpHeaders.Authorization])
            handler(path, req.method.value)
        }), "https://api.test/api/v1", object : SessionAuth {
            override fun current(): SessionCredentials? = null
            override suspend fun reauthenticate(rejected: SessionCredentials) = false
            override suspend fun sessionRevoked(rejected: SessionCredentials, reason: String?) = Unit
        })

    private fun created(n: Int, expiresIn: kotlin.time.Duration = 2.minutes) =
        json(PairingCreated.serializer(), PairingCreated("p$n", token(n), "secret-$n", "4$n", Clock.System.now() + expiresIn))
    private fun status(s: PairingState) = json(PairingStatus.serializer(), PairingStatus(s, Clock.System.now() + 2.minutes))

    @Test fun scannedThenApprovedGivesTheSessionAndTheSecretStaysOutOfTheQr() = runBlocking {
        val seen = mutableListOf<Triple<String, String, String?>>()
        val statuses = ArrayDeque(listOf(PairingState.SCANNED, PairingState.APPROVED))
        val client = api({ path, method ->
            when {
                method == "POST" && path == "/pairings" -> ok(created(1), 201)
                method == "GET" && path == "/pairings/p1" -> ok(status(statuses.removeFirst()))
                path == "/pairings/p1/complete" -> ok(json(DeviceLoginResponse.serializer(), login), 201)
                else -> error(404, "NOT_FOUND")
            }
        }, seen)
        val qr = QrSignIn({ client }, facts, { "desktop-1" }, retryAfter = 10.milliseconds)
        val states = mutableListOf<QrSignIn.State>()
        val watcher = async { qr.states.collect { states += it } }
        val got = withTimeout(10.seconds) { qr.run() }
        watcher.cancelAndJoin()
        assertEquals("session-1", got.session.sessionToken)
        val shown = states.filterIsInstance<QrSignIn.State.Showing>()
        assertEquals(PairingLink.url(token(1)), shown.first().link)
        assertEquals("41", shown.first().code)
        assertTrue(shown.any { it.scanned }, "the phone has it: 휴대폰에서 확인 중")
        assertTrue(shown.none { "secret" in it.link })
        assertTrue(seen.filter { it.second.startsWith("/pairings/p1") }.all { it.third == "Pairing secret-1" }, "$seen")
        assertEquals(QrSignIn.State.Done, qr.states.value)
    }

    @Test fun aRefusedOrExpiredPairingIsReplacedByANewQr() = runBlocking {
        val seen = mutableListOf<Triple<String, String, String?>>()
        var creates = 0
        val client = api({ path, method ->
            when {
                method == "POST" && path == "/pairings" -> ok(created(++creates), 201)
                path == "/pairings/p1" -> ok(status(PairingState.REJECTED))       // wrong code picked on the phone
                path == "/pairings/p2" -> error(410, "PAIRING_EXPIRED")             // expired
                path == "/pairings/p3" -> ok(status(PairingState.APPROVED))
                path == "/pairings/p3/complete" -> ok(json(DeviceLoginResponse.serializer(), login), 201)
                else -> error(404, "NOT_FOUND")
            }
        }, seen)
        val qr = QrSignIn({ client }, facts, { "desktop-1" }, retryAfter = 10.milliseconds)
        withTimeout(10.seconds) { qr.run() }
        assertEquals(3, creates)
    }

    private class TestClock(var now: Instant) : Clock { override fun now() = now }

    @Test fun aQrAboutToExpireIsReplacedAndTheOldOneCancelledAndHiddenAsksNothing() = runBlocking {
        val seen = mutableListOf<Triple<String, String, String?>>()
        val clock = TestClock(Clock.System.now())
        var creates = 0
        val client = api({ path, method ->
            when {
                method == "POST" && path == "/pairings" -> {
                    creates++
                    ok(json(PairingCreated.serializer(), PairingCreated("p$creates", token(creates), "secret-$creates", "4$creates", clock.now + 2.minutes)), 201)
                }
                path == "/pairings/p1" -> { clock.now += 115.seconds; ok(status(PairingState.PENDING)) } // nobody scanned; time passes
                path == "/pairings/p1/cancel" -> respond("", HttpStatusCode.NoContent)
                path == "/pairings/p2" -> ok(status(PairingState.APPROVED))
                path == "/pairings/p2/complete" -> ok(json(DeviceLoginResponse.serializer(), login), 201)
                else -> error(404, "NOT_FOUND")
            }
        }, seen)
        val qr = QrSignIn({ client }, facts, { "desktop-1" }, clock = clock, retryAfter = 10.milliseconds)
        withTimeout(10.seconds) { qr.run() }
        assertEquals(2, creates)
        assertTrue(seen.any { it.first == "POST" && it.second == "/pairings/p1/cancel" }, "the one within 10 s of expiry gave way: $seen")

        val idle = mutableListOf<Triple<String, String, String?>>()
        val idleClient = api({ _, _ -> ok(created(9), 201) }, idle)
        val hidden = QrSignIn({ idleClient }, facts, { "desktop-1" })
        hidden.visible.value = false
        val job = async { hidden.run() }
        delay(200)
        job.cancelAndJoin()
        assertTrue(idle.isEmpty(), "minimized: nothing asked")
    }

    @Test fun theQrReadsBackAsTheLink() {
        val link = PairingLink.url(token(7))
        val image = QrCode.image(link, scale = 4)
        val pixels = IntArray(image.width * image.height).also { image.getRGB(0, 0, image.width, image.height, it, 0, image.width) }
        val text = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(image.width, image.height, pixels)))).text
        assertEquals(link, text)
        assertEquals(QrCode.LIGHT, image.getRGB(0, 0), "the quiet zone is light")
        val m = QrCode.matrix(link)
        assertTrue((0 until m.width).first { x -> m.get(x, m.height / 2) } >= 4, "a 4-module quiet zone")
    }

    @Test fun aPairingSignsInHereAndIsRefreshedBeforeItEnds() = runBlocking {
        var token = "session-1"
        val profile = ProfileDto(user, "지윤", "jiyun@example.com", "ko", "ko-KR", "Asia/Seoul", HourCycle.H23, termsVersion = "1", privacyVersion = "1", profileRevision = 1)
        val seen = mutableListOf<Triple<String, String, String?>>()
        val http = HttpClient(MockEngine { req ->
            val path = req.url.encodedPath.removePrefix("/api/v1")
            seen += Triple(req.method.value, path, req.headers[HttpHeaders.Authorization])
            when (path) {
                "/account/profile" -> respond(json(ProfileDto.serializer(), profile), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                "/sessions/refresh" -> {
                    token = "session-2"
                    respond(json(SessionGrant.serializer(), SessionGrant(user, device, token, 3, Clock.System.now() + 90.minutes)), HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "application/json"))
                }
                else -> respond("""{"code":"NOT_FOUND","messageKey":"x","requestId":"r"}""", HttpStatusCode.NotFound, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        })
        val paths = DesktopPaths(env = { name -> if (name.startsWith("XDG_")) dir.resolve(name.lowercase()).toString() else null }, home = dir)
        DesktopGraph(paths, ledger = null, systemWatchers = false, http = http, baseUrl = "https://api.test/api/v1",
            secrets = FileSecretStore(dir.resolve("credentials"))).use { graph ->
            graph.start()
            val done = assertIs<SignIn.Done>(graph.network.account.signInWithPairing(login))
            assertEquals("지윤", done.session.displayName)
            assertEquals("ji•••@example.com", done.session.maskedEmail)
            assertEquals(null, done.session.subject, "no sign-in identity: renewed by refresh")
            assertEquals(EngineCore.accountNs(user), graph.host.call { it.accountNamespace() }, "the account rings here")
            assertTrue(graph.network.account.refreshSession())
            assertEquals("session-2", graph.network.store.session.value?.token)
            assertEquals("Bearer session-1", seen.single { it.second == "/sessions/refresh" }.third, "sent with the old token")
            assertNotNull(graph.network.store.session.value)
        }
        Unit
    }

    // Q3 review (2026-12-02): timing, races, backoff, the window's life, the refresh key, the 7-day mark, the stream's end.

    private class Asked(val method: String, val path: String, val wait: String?, val seen: String?, val key: String?, val at: TimeSource.Monotonic.ValueTimeMark)

    private fun recording(asked: MutableList<Asked>, handler: suspend MockRequestHandleScope.(path: String, method: String) -> HttpResponseData) =
        LarmuApi(HttpClient(MockEngine { req ->
            val path = req.url.encodedPath.removePrefix("/api/v1")
            synchronized(asked) {
                asked += Asked(req.method.value, path, req.url.parameters["wait"], req.url.parameters["seen"], req.headers["Idempotency-Key"], TimeSource.Monotonic.markNow())
            }
            handler(path, req.method.value)
        }), "https://api.test/api/v1", object : SessionAuth {
            override fun current(): SessionCredentials? = null
            override suspend fun reauthenticate(rejected: SessionCredentials) = false
            override suspend fun sessionRevoked(rejected: SessionCredentials, reason: String?) = Unit
        })

    private fun createdAt(n: Int, expiresAt: Instant) = json(PairingCreated.serializer(), PairingCreated("p$n", token(n), "secret-$n", "4$n", expiresAt))
    private fun MockRequestHandleScope.signedIn() = ok(json(DeviceLoginResponse.serializer(), login), 201)
    private fun MockRequestHandleScope.busy(status: Int, retryAfter: String? = null) = respond("""{"code":"BUSY","messageKey":"x","requestId":"r"}""",
        HttpStatusCode.fromValue(status), retryAfter?.let { headersOf(HttpHeaders.ContentType to listOf("application/json"), HttpHeaders.RetryAfter to listOf(it)) }
            ?: headersOf(HttpHeaders.ContentType, "application/json"))
    private fun List<Asked>.at(path: String) = synchronized(this) { filter { it.path == path } }

    /** Review 1: under a second before the replacement it looks once (wait 0), then replaces — never a storm of wait=0 polls. */
    @Test fun underASecondLeftItLooksOnceThenReplaces() = runBlocking {
        val clock = TestClock(Clock.System.now())
        val asked = mutableListOf<Asked>()
        var creates = 0
        val client = recording(asked) { path, method ->
            when {
                method == "POST" && path == "/pairings" -> { creates++; ok(createdAt(creates, clock.now + if (creates == 1) 10.5.seconds else 2.minutes), 201) }
                path == "/pairings/p1" -> ok(status(PairingState.PENDING))
                path == "/pairings/p1/cancel" -> respond("", HttpStatusCode.NoContent)
                path == "/pairings/p2" -> ok(status(PairingState.APPROVED))
                path == "/pairings/p2/complete" -> signedIn()
                else -> error(404, "NOT_FOUND")
            }
        }
        withTimeout(10.seconds) { QrSignIn({ client }, facts, { "desktop-1" }, clock = clock, retryAfter = 10.milliseconds).run() }
        assertEquals(listOf("0"), asked.at("/pairings/p1").map { it.wait }, "one look")
        assertEquals(1, asked.at("/pairings/p1/cancel").size)
        assertEquals(2, creates)
    }

    /** Review 1: an answer that comes back at once with nothing new waits [retryAfter] before the next ask. */
    @Test fun quickSameAnswersAreSpaced() = runBlocking {
        val asked = mutableListOf<Asked>()
        var polls = 0
        val client = recording(asked) { path, method ->
            when {
                method == "POST" && path == "/pairings" -> ok(created(1), 201)
                path == "/pairings/p1" -> ok(status(if (++polls < 4) PairingState.PENDING else PairingState.APPROVED))
                path == "/pairings/p1/complete" -> signedIn()
                else -> error(404, "NOT_FOUND")
            }
        }
        withTimeout(10.seconds) { QrSignIn({ client }, facts, { "desktop-1" }, retryAfter = 150.milliseconds).run() }
        val times = asked.at("/pairings/p1").map { it.at }
        assertEquals(4, times.size)
        times.zipWithNext().forEach { (a, b) -> assertTrue(b - a >= 140.milliseconds, "${b - a}") }
    }

    /** Review 2: scanned, the QR holds past the 10 s mark — no cancel under the phone — and waits on SCANNED to its expiry. */
    @Test fun aScannedQrIsNeverCancelledBeforeItExpires() = runBlocking {
        val clock = TestClock(Clock.System.now())
        val asked = mutableListOf<Asked>()
        var creates = 0
        var polls = 0
        val client = recording(asked) { path, method ->
            when {
                method == "POST" && path == "/pairings" -> { creates++; ok(createdAt(creates, clock.now + 2.minutes), 201) }
                path == "/pairings/p1" -> when (++polls) {
                    1 -> { clock.now += 115.seconds; ok(status(PairingState.SCANNED)) } // scanned with 5 s left
                    2 -> ok(status(PairingState.SCANNED))                               // still deciding
                    else -> ok(status(PairingState.APPROVED))
                }
                path == "/pairings/p1/complete" -> signedIn()
                else -> error(404, "NOT_FOUND")
            }
        }
        withTimeout(10.seconds) { QrSignIn({ client }, facts, { "desktop-1" }, clock = clock, retryAfter = 10.milliseconds).run() }
        assertEquals(1, creates)
        assertTrue(asked.none { it.path.endsWith("/cancel") }, "never cancelled")
        val p1 = asked.at("/pairings/p1")
        assertEquals("5", p1[1].wait, "to its expiry, not to the 10 s mark")
        assertEquals("SCANNED", p1[1].seen)
    }

    /** Review 2: an approval found by the look before a replacement is completed, never cancelled. */
    @Test fun anApprovalFoundAtTheReplacementIsCompleted() = runBlocking {
        val clock = TestClock(Clock.System.now())
        val asked = mutableListOf<Asked>()
        val client = recording(asked) { path, method ->
            when {
                method == "POST" && path == "/pairings" -> ok(createdAt(1, clock.now + 10.2.seconds), 201)
                path == "/pairings/p1" -> ok(status(PairingState.APPROVED))
                path == "/pairings/p1/complete" -> signedIn()
                else -> error(404, "NOT_FOUND")
            }
        }
        val got = withTimeout(10.seconds) { QrSignIn({ client }, facts, { "desktop-1" }, clock = clock, retryAfter = 10.milliseconds).run() }
        assertEquals("session-1", got.session.sessionToken)
        assertTrue(asked.none { it.path.endsWith("/cancel") })
        assertEquals(1, asked.count { it.method == "POST" && it.path == "/pairings" })
    }

    /** Review 4: 429 waits the server's Retry-After; 5xx backs off doubling; a lost completion is asked again, not dropped. */
    @Test fun busyAndLostAnswersBackOffAndKeepTheApproval() = runBlocking {
        val asked = mutableListOf<Asked>()
        var creates = 0
        var polls = 0
        var completes = 0
        val client = recording(asked) { path, method ->
            when {
                method == "POST" && path == "/pairings" -> if (++creates == 1) busy(429, "1") else ok(created(1), 201)
                path == "/pairings/p1" -> if (++polls <= 2) busy(503) else ok(status(PairingState.APPROVED))
                path == "/pairings/p1/complete" -> if (++completes == 1) throw java.io.IOException("connection reset") else signedIn()
                else -> error(404, "NOT_FOUND")
            }
        }
        val got = withTimeout(10.seconds) {
            QrSignIn({ client }, facts, { "desktop-1" }, retryAfter = 50.milliseconds, maxBackoff = 400.milliseconds).run()
        }
        assertEquals("session-1", got.session.sessionToken)
        val made = asked.filter { it.method == "POST" && it.path == "/pairings" }.map { it.at }
        assertTrue(made[1] - made[0] >= 950.milliseconds, "Retry-After: ${made[1] - made[0]}")
        val p1 = asked.at("/pairings/p1").map { it.at }
        assertTrue(p1[1] - p1[0] >= 45.milliseconds && p1[2] - p1[1] >= 95.milliseconds, "doubling: ${p1.zipWithNext { a, b -> b - a }}")
        assertEquals(2, completes, "the approval was asked again")
        assertEquals(2, creates, "the 429, then one QR: no new one over the approval")
        assertTrue(asked.none { it.path.endsWith("/cancel") })
    }

    /** Review 5: hidden, a waiting poll is dropped at once and nothing is asked; shown again, it goes on with the same pairing. */
    @Test fun hidingDropsTheWaitingPoll() = runBlocking {
        val asked = mutableListOf<Asked>()
        val dropped = java.util.concurrent.atomic.AtomicBoolean()
        val counter = java.util.concurrent.atomic.AtomicInteger()
        val client = recording(asked) { path, method ->
            when {
                method == "POST" && path == "/pairings" -> ok(created(1), 201)
                path == "/pairings/p1" -> if (counter.incrementAndGet() == 1) {
                    try { delay(10_000); ok(status(PairingState.PENDING)) } catch (e: CancellationException) { dropped.set(true); throw e }
                } else ok(status(PairingState.APPROVED))
                path == "/pairings/p1/complete" -> signedIn()
                else -> error(404, "NOT_FOUND")
            }
        }
        val qr = QrSignIn({ client }, facts, { "desktop-1" }, retryAfter = 10.milliseconds)
        val run = async { qr.run() }
        withTimeout(5.seconds) { while (counter.get() < 1) delay(10) }
        qr.visible.value = false
        withTimeout(2.seconds) { while (!dropped.get()) delay(10) }
        delay(200)
        assertEquals(1, counter.get(), "nothing asked while hidden")
        qr.visible.value = true
        assertEquals("session-1", withTimeout(5.seconds) { run.await() }.session.sessionToken)
        assertEquals(1, asked.count { it.method == "POST" && it.path == "/pairings" }, "the same pairing")
    }

    /** Review 5: ended, the QR leaves memory at once and an offline cancel is given up quickly. */
    @Test fun endingClearsTheQrAndGivesUpAnOfflineCancelQuickly() = runBlocking {
        val asked = mutableListOf<Asked>()
        val client = recording(asked) { path, method ->
            when {
                method == "POST" && path == "/pairings" -> ok(created(1), 201)
                path == "/pairings/p1" -> { delay(10_000); ok(status(PairingState.PENDING)) }
                path == "/pairings/p1/cancel" -> { delay(10_000); respond("", HttpStatusCode.NoContent) } // no answer comes
                else -> error(404, "NOT_FOUND")
            }
        }
        val qr = QrSignIn({ client }, facts, { "desktop-1" }, cancelWithin = 300.milliseconds)
        val run = async { qr.run() }
        withTimeout(5.seconds) { qr.states.first { it is QrSignIn.State.Showing } }
        val closing = TimeSource.Monotonic.markNow()
        run.cancelAndJoin()
        assertTrue(closing.elapsedNow() < 2.seconds, "${closing.elapsedNow()}")
        assertEquals(QrSignIn.State.Starting, qr.states.value, "no QR left")
        assertEquals(1, asked.at("/pairings/p1/cancel").size)
    }

    private fun graph(http: HttpClient, tokens: IdTokenSource? = null, refreshRetries: List<kotlin.time.Duration>? = null): DesktopGraph {
        val paths = DesktopPaths(env = { name -> if (name.startsWith("XDG_")) dir.resolve(name.lowercase()).toString() else null }, home = dir)
        return DesktopGraph(paths, ledger = null, systemWatchers = false, http = http, baseUrl = "https://api.test/api/v1", tokens = tokens,
            secrets = FileSecretStore(dir.resolve("credentials")), refreshRetries = refreshRetries)
    }

    private val profile = ProfileDto(user, "지윤", "jiyun@example.com", "ko", "ko-KR", "Asia/Seoul", HourCycle.H23, termsVersion = "1", privacyVersion = "1", profileRevision = 1)

    private fun server(asked: MutableList<Asked>, handler: suspend MockRequestHandleScope.(path: String, method: String) -> HttpResponseData?) = HttpClient(MockEngine { req ->
        val path = req.url.encodedPath.removePrefix("/api/v1")
        synchronized(asked) { asked += Asked(req.method.value, path, req.url.parameters["wait"], req.url.parameters["seen"], req.headers["Idempotency-Key"], TimeSource.Monotonic.markNow()) }
        handler(path, req.method.value) ?: when (path) {
            "/account/profile" -> ok(json(ProfileDto.serializer(), profile))
            else -> error(404, "NOT_FOUND")
        }
    })

    /** Review 5/8: closing gives the pairing up and clears the QR; signing in again starts blank with a new one; Google gives it up too. */
    @Test fun theWindowClosesReopensAndSwitchesToGoogle() = runBlocking {
        val asked = mutableListOf<Asked>()
        var creates = 0
        val http = server(asked) { path, method ->
            when {
                method == "POST" && path == "/pairings" -> { creates++; ok(created(creates), 201) }
                path.endsWith("/cancel") -> respond("", HttpStatusCode.NoContent)
                path.startsWith("/pairings/p") -> { delay(300); ok(status(PairingState.PENDING)) }
                else -> null
            }
        }
        val browser = object : IdTokenSource { override suspend fun token(host: SignInHost?, interactive: Boolean) = IdToken.Cancelled }
        graph(http, tokens = browser).use { graph ->
            val signIn = graph.signIn
            val first = async { signIn.signIn() }
            withTimeout(5.seconds) { signIn.qr.states.first { it is QrSignIn.State.Showing } }
            assertEquals(DesktopSignIn.Screen.Choosing, signIn.screens.value)
            signIn.close()
            assertEquals(SignIn.Cancelled, withTimeout(5.seconds) { first.await() })
            assertEquals(DesktopSignIn.Screen.Closed, signIn.screens.value)
            assertEquals(QrSignIn.State.Starting, signIn.qr.states.value, "no QR left in memory")
            assertEquals(1, asked.at("/pairings/p1/cancel").size)

            val second = async { signIn.signIn() }
            val shown = withTimeout(5.seconds) { signIn.qr.states.first { it is QrSignIn.State.Showing } } as QrSignIn.State.Showing
            assertEquals(PairingLink.url(token(2)), shown.link, "a new QR, never the old one")
            signIn.google()
            assertEquals(SignIn.Cancelled, withTimeout(5.seconds) { second.await() }, "the browser's answer")
            assertEquals(1, asked.at("/pairings/p2/cancel").size)
            assertEquals(DesktopSignIn.Screen.Closed, signIn.screens.value)
        }
    }

    /** "내 계정이 아니에요": the account that just came by QR ends here at once. */
    @Test fun notMineSignsOutAtOnce() = runBlocking {
        val asked = mutableListOf<Asked>()
        val http = server(asked) { path, method ->
            when {
                method == "POST" && path == "/pairings" -> ok(created(1), 201)
                path == "/pairings/p1" -> ok(status(PairingState.APPROVED))
                path == "/pairings/p1/complete" -> signedIn()
                path == "/sessions/revoke" -> respond("", HttpStatusCode.NoContent)
                else -> null
            }
        }
        graph(http).use { graph ->
            val signIn = graph.signIn
            assertIs<SignIn.Done>(withTimeout(10.seconds) { signIn.signIn() })
            assertIs<DesktopSignIn.Screen.SignedIn>(signIn.screens.value)
            signIn.notMine()
            assertEquals(DesktopSignIn.Screen.Closed, signIn.screens.value)
            withTimeout(5.seconds) { graph.network.store.session.first { it == null } }
            assertEquals(1, asked.at("/sessions/revoke").size, "revoked on the server too")
        }
    }

    /** Review 7: the session ended while its name was read (401 SESSION_REVOKED): not signed in, no crash. */
    @Test fun aPairingRevokedAtOnceIsNotASignIn() = runBlocking {
        val http = server(mutableListOf()) { path, _ ->
            if (path == "/account/profile") respond("""{"code":"SESSION_REVOKED","messageKey":"x","requestId":"r","reason":"${SessionRevokeReason.REMOTE_SIGN_OUT}"}""",
                HttpStatusCode.Unauthorized, headersOf(HttpHeaders.ContentType, "application/json")) else null
        }
        graph(http).use { graph ->
            assertIs<SignIn.Failed>(graph.network.account.signInWithPairing(login))
            assertEquals(null, graph.network.store.session.value)
        }
    }

    /** Review 3: a lost refresh is asked again with the same key; given up, the session stays and the next refresh uses that key again. */
    @Test fun aLostRefreshKeepsItsKeyAndTheSession() = runBlocking {
        val asked = mutableListOf<Asked>()
        var refreshes = 0
        var lost = 3
        val http = server(asked) { path, _ ->
            if (path != "/sessions/refresh") null
            else if (++refreshes <= lost) throw java.io.IOException("connection reset")
            else ok(json(SessionGrant.serializer(), SessionGrant(user, device, "session-r$refreshes", 3, Clock.System.now() + (90 * 24 * 60).minutes)))
        }
        graph(http, refreshRetries = listOf(10.milliseconds, 10.milliseconds)).use { graph ->
            graph.network.account.signInWithPairing(login)
            assertFalse(graph.network.account.refreshSession(), "three tries, no answer")
            assertEquals("session-1", graph.network.store.session.value?.token, "the session stays")
            assertTrue(graph.network.account.refreshSession())
            assertEquals("session-r4", graph.network.store.session.value?.token)
            val keys = asked.at("/sessions/refresh").map { it.key }
            assertEquals(4, keys.size)
            assertEquals(1, keys.toSet().size, "one key for one trade: $keys")
            assertTrue(graph.network.account.refreshSession())
            assertTrue(asked.at("/sessions/refresh").last().key !in keys, "the next trade has its own key")
        }
    }

    /** Review 2-1: a sync read (SSE wake, backup, waking) reaches the open screens — the alarms list and the history. */
    @Test fun aSyncReadRefreshesTheOpenScreens() = runBlocking {
        graph(server(mutableListOf()) { _, _ -> null }).use { graph ->
            graph.network.account.signInWithPairing(login)
            var shown = 0
            val account = app.larmu.desktop.net.DesktopAccountGraph(graph.network, graph.memberships) { shown++ }
            val sync = DesktopSync(graph.network.scope, account, EventStream(graph.network.http, "https://api.test/api/v1", graph.network.account))
            sync.read()
            assertEquals(1, shown, "after the read, as after every other change")
        }
    }

    /** U14: refreshed when fewer than 7 days of 90 remain. */
    @Test fun refreshedWithinSevenDays() {
        val now = Clock.System.now()
        assertTrue(DesktopSync.refreshDue(now + 6.days, now))
        assertFalse(DesktopSync.refreshDue(now + 8.days, now))
    }

    /** Review 3: session-revoked without a reason (a token traded meanwhile, or expired) is not the account's end; with one it is. */
    @Test fun aStreamEndWithoutAReasonDoesNotSignOut() = runBlocking {
        graph(server(mutableListOf()) { _, _ -> null }).use { graph ->
            graph.network.account.signInWithPairing(login)
            graph.sync.handle(EventStream.Event.Revoked(null), "session-1")
            assertEquals("session-1", graph.network.store.session.value?.token)
            graph.sync.handle(EventStream.Event.Revoked(SessionRevokeReason.REMOTE_SIGN_OUT), "session-1")
            assertEquals(null, graph.network.store.session.value)
        }
    }
}
