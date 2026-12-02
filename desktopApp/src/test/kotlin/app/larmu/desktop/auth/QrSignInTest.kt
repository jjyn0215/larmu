package app.larmu.desktop.auth

import app.larmu.client.LarmuApi
import app.larmu.client.SessionAuth
import app.larmu.client.SessionCredentials
import app.larmu.desktop.DesktopGraph
import app.larmu.desktop.DesktopPaths
import app.larmu.engine.EngineCore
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
import kotlinx.coroutines.async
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
import kotlin.time.Duration.Companion.seconds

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
}
