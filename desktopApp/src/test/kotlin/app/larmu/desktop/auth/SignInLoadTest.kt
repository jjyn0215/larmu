package app.larmu.desktop.auth

import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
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
import app.larmu.ui.resources.Res
import app.larmu.ui.theme.PretendardWeights
import app.larmu.ui.theme.ThemeMode
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.Clock
import org.jetbrains.compose.resources.ExperimentalResourceApi
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * The sign-in window's cost while it waits for a phone (ubuntu-vm 0.1.1: about 18 % CPU and a growing heap with the QR shown,
 * against 1 % on the first screen). Drawn headless with a virtual clock: one minute of the QR screen, counting the frames it
 * asks for (each is a whole-window repaint, done by the CPU under software rendering), the recompositions and the bytes this
 * thread allocates for them. Before the fix: a frame every 250 ms for the time bar.
 */
class SignInLoadTest {
    private val dir = Files.createTempDirectory("larmu-load")
    @AfterTest fun clean() { dir.toFile().deleteRecursively() }

    @OptIn(ExperimentalResourceApi::class)
    private val pretendard: FontFamily by lazy {
        val bytes = runBlocking { Res.readBytes("font/PretendardVariable.ttf") }
        FontFamily(PretendardWeights.map { w -> Font("PretendardVariable-$w", bytes, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w))) })
    }

    private data class Load(val frames: Int, val recompositions: Long, val allocatedBytes: Long)

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun oneMinute(content: @androidx.compose.runtime.Composable () -> Unit): Load {
        val scheduler = TestCoroutineScheduler()
        val scene = ImageComposeScene(420, 680, Density(1f), coroutineContext = StandardTestDispatcher(scheduler)) { content() }
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        var nanos = 0L
        var frames = 0
        fun step(millis: Long) {
            scheduler.advanceTimeBy(millis)
            scheduler.runCurrent()
            nanos += millis * 1_000_000
            Snapshot.sendApplyNotifications()
            if (scene.hasInvalidations()) { frames++; scene.render(nanos) }
        }
        fun changes() = Recomposer.runningRecomposers.value.sumOf { it.changeCount }
        try {
            scene.render(0)
            repeat(30) { step(100) } // settled: fonts, the first layout, the effects started
            frames = 0
            val changesBefore = changes()
            val allocatedBefore = threads.getThreadAllocatedBytes(Thread.currentThread().id)
            repeat(600) { step(100) }
            return Load(frames, changes() - changesBefore, threads.getThreadAllocatedBytes(Thread.currentThread().id) - allocatedBefore)
        } finally {
            scene.close()
        }
    }

    @Test fun theQrScreenIsQuietWhileItWaits() = runBlocking {
        val saved = Locale.getDefault()
        Locale.setDefault(Locale.KOREAN)
        try {
            val http = HttpClient(MockEngine { req ->
                val path = req.url.encodedPath.removePrefix("/api/v1")
                val (body, status) = when (path) {
                    "/pairings" -> ProtocolJson.strict.encodeToString(PairingCreated.serializer(),
                        PairingCreated("p1", "t".repeat(43), "s", "37", Clock.System.now() + 2.minutes)) to 201
                    "/pairings/p1" -> { delay(60_000); ProtocolJson.strict.encodeToString(PairingStatus.serializer(), PairingStatus(PairingState.PENDING, Clock.System.now() + 2.minutes)) to 200 }
                    else -> "{}" to 204
                }
                respond(body, HttpStatusCode.fromValue(status), headersOf(HttpHeaders.ContentType, "application/json"))
            })
            val paths = DesktopPaths(env = { n -> if (n.startsWith("XDG_")) dir.resolve(n.lowercase()).toString() else null }, home = dir)
            DesktopGraph(paths, ledger = null, systemWatchers = false, http = http, baseUrl = "https://api.test/api/v1",
                secrets = FileSecretStore(dir.resolve("credentials"))).use { graph ->
                val running = async { graph.signIn.signIn() }
                withTimeout(10.seconds) { graph.signIn.qr.states.first { it is QrSignIn.State.Showing } }
                val load = oneMinute { SignInContent(graph.signIn, DesktopSignIn.Screen.Choosing, graph.ports, ThemeMode.FOLLOW_SKY, pretendard) }
                graph.signIn.close()
                running.await()
                println("SIGNIN_LOAD frames/min=${load.frames} recompositions/min=${load.recompositions} allocatedKiB/min=${load.allocatedBytes / 1024} " +
                    "allocatedKiB/frame=${if (load.frames > 0) load.allocatedBytes / 1024 / load.frames else 0} google=${graph.signIn.googleAvailable}")
                assertTrue(load.frames <= 32, "the QR screen asks for at most one frame every two seconds: $load")
                // Gemini review L4: the time bar still moves (frames) and only by drawing — no recomposition while it waits.
                assertTrue(load.frames > 0, "the time bar moves: $load")
                assertEquals(0L, load.recompositions, "the time bar is read while drawing: $load")
            }
        } finally {
            Locale.setDefault(saved)
        }
    }
}
