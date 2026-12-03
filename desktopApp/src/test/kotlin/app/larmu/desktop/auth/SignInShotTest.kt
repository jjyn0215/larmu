package app.larmu.desktop.auth

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.Density
import app.larmu.desktop.DesktopGraph
import app.larmu.desktop.DesktopPaths
import app.larmu.shared.protocol.PairingCreated
import app.larmu.shared.protocol.PairingState
import app.larmu.shared.protocol.PairingStatus
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.ui.platform.AccountSummary
import app.larmu.ui.resources.Res
import app.larmu.ui.theme.PretendardWeights
import app.larmu.ui.theme.ThemeMode
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.Clock
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * M10 Q3: the sign-in window's two screens drawn headless (no display needed) — the QR with its code, time bar and Google below,
 * and the signed-in check with "내 계정이 아니에요". Written to build/shots for review (docs/m10-shots keeps a copy).
 */
class SignInShotTest {
    private val dir = Files.createTempDirectory("larmu-shot")
    @AfterTest fun clean() { dir.toFile().deleteRecursively() }

    @OptIn(ExperimentalResourceApi::class)
    private val pretendard: FontFamily by lazy {
        val bytes = runBlocking { Res.readBytes("font/PretendardVariable.ttf") }
        FontFamily(PretendardWeights.map { w -> Font("PretendardVariable-$w", bytes, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w))) })
    }

    private fun shot(name: String, content: @androidx.compose.runtime.Composable () -> Unit): File {
        val out = File(System.getProperty("larmu.shots") ?: "build/shots").resolve("$name.png").also { it.parentFile.mkdirs() }
        val scene = ImageComposeScene(420, 680, Density(1f)) { content() }
        try {
            scene.render(0)
            val image = scene.render(1_000_000_000L) // a second in: fonts and the time bar settled
            out.writeBytes(requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).bytes)
        } finally {
            scene.close()
        }
        return out
    }

    /**
     * Review M1 (35e8326): whose account it is — by name, with さん after it in Japanese (glossary); an account without a name
     * says only 로그인했어요, never the app's name as if it were the person's ("Larmuさん").
     */
    @Test fun theSignedInTitleNamesThePersonOrNoOne() {
        val saved = Locale.getDefault()
        fun titles(locale: Locale): Pair<String, String> {
            Locale.setDefault(locale)
            var named = ""
            var nameless = ""
            val scene = ImageComposeScene(10, 10, Density(1f)) { named = signedInTitle("지윤"); nameless = signedInTitle(" ") }
            try { scene.render(0) } finally { scene.close() }
            return named to nameless
        }
        try {
            assertEquals("지윤さんのアカウントでログインしました" to "ログインしました", titles(Locale.JAPANESE))
            assertEquals("지윤 계정으로 로그인했어요" to "로그인했어요", titles(Locale.KOREAN))
            assertEquals("Signed in as 지윤" to "Signed in", titles(Locale.ENGLISH))
        } finally {
            Locale.setDefault(saved)
        }
    }

    @Test fun qrAndSignedInScreens() = runBlocking {
        val saved = Locale.getDefault()
        Locale.setDefault(Locale.KOREAN)
        try {
            val json = { body: String, status: Int -> body to status }
            val http = HttpClient(MockEngine { req ->
                val path = req.url.encodedPath.removePrefix("/api/v1")
                val (body, status) = when {
                    path == "/pairings" -> json(ProtocolJson.strict.encodeToString(PairingCreated.serializer(),
                        PairingCreated("p1", "t".repeat(43), "s", "37", Clock.System.now() + 2.minutes)), 201)
                    path == "/pairings/p1" -> { delay(30_000); json(ProtocolJson.strict.encodeToString(PairingStatus.serializer(), PairingStatus(PairingState.PENDING, Clock.System.now() + 2.minutes)), 200) }
                    else -> json("{}", 204)
                }
                respond(body, HttpStatusCode.fromValue(status), headersOf(HttpHeaders.ContentType, "application/json"))
            })
            val paths = DesktopPaths(env = { n -> if (n.startsWith("XDG_")) dir.resolve(n.lowercase()).toString() else null }, home = dir)
            DesktopGraph(paths, ledger = null, systemWatchers = false, http = http, baseUrl = "https://api.test/api/v1",
                secrets = FileSecretStore(dir.resolve("credentials"))).use { graph ->
                val running = async { graph.signIn.signIn() }
                withTimeout(10.seconds) { graph.signIn.qr.states.first { it is QrSignIn.State.Showing } }
                val qr = shot("desktop-signin-qr") { SignInContent(graph.signIn, DesktopSignIn.Screen.Choosing, graph.ports, ThemeMode.FOLLOW_SKY, pretendard) }
                val done = shot("desktop-signin-done") {
                    SignInContent(graph.signIn, DesktopSignIn.Screen.SignedIn(AccountSummary("u", "지윤", "ji•••@example.com")), graph.ports, ThemeMode.FOLLOW_SKY, pretendard)
                }
                graph.signIn.close()
                running.await()
                assertTrue(qr.length() > 10_000 && done.length() > 10_000, "both drawn: ${qr.length()} ${done.length()}")
            }
        } finally {
            Locale.setDefault(saved)
        }
    }
}
