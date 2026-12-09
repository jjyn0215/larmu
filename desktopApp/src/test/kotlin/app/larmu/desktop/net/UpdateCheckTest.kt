package app.larmu.desktop.net

import app.larmu.desktop.PrefsFile
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Plan §6.1: 새 버전이 있어요 — the repository's updates/linux.json, read at most once a day by a packaged app. */
class UpdateCheckTest {
    private val dir = Files.createTempDirectory("larmu-update")
    private val prefs = PrefsFile(dir.resolve("settings.properties"))
    private val url = "https://larmu.app/updates/linux.json"
    private var clock = 1_800_000_000_000L
    private var answer: () -> Pair<HttpStatusCode, String> = { HttpStatusCode.OK to """{"version":"0.1.1"}""" }
    private val asked = mutableListOf<Long>()
    private val headers = mutableListOf<Set<String>>()
    private val http = HttpClient(MockEngine { request ->
        assertEquals(HttpMethod.Get, request.method)
        assertEquals(url, request.url.toString())
        asked += clock
        headers += request.headers.names().map { it.lowercase() }.toSet()
        val (status, body) = answer()
        if (status.value >= 400) respondError(status) else respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
    })

    @AfterTest fun cleanUp() { http.close(); dir.toFile().deleteRecursively() }

    private fun check(current: String = "0.1.0", found: MutableList<String> = mutableListOf()) =
        UpdateCheck(http, url, current, prefs, now = { clock }, onFound = { found += it })

    @Test fun theFileIsBesideTheApiOnTheSameOrigin() {
        assertEquals("https://larmu.app/updates/linux.json", UpdateCheck.urlFor("https://larmu.app/api/v1"))
        assertEquals("http://100.89.229.73/updates/linux.json", UpdateCheck.urlFor("http://100.89.229.73/api/v1"))
        assertEquals("http://localhost:8088/updates/linux.json", UpdateCheck.urlFor("http://localhost:8088/api/v1/"))
        assertNull(UpdateCheck.urlFor("file:///etc/passwd"))
        assertNull(UpdateCheck.urlFor("not a url"))
    }

    @Test fun onlyAVersionIsRead() {
        assertEquals("0.1.1", UpdateCheck.parse("""{"version":"0.1.1"}"""))
        assertEquals("1.2", UpdateCheck.parse("""{"version":" 1.2 ","notes":"ignored"}"""))
        assertNull(UpdateCheck.parse("<!doctype html><div id=\"root\"></div>"), "the web app's page where the file is missing")
        assertNull(UpdateCheck.parse("""{"version":"0.1.1; rm -rf"}"""))
        assertNull(UpdateCheck.parse("""{"version":1}"""))
        assertNull(UpdateCheck.parse("""{}"""))
    }

    @Test fun newerIsNumericPerPart() {
        assertTrue(UpdateCheck.isNewer("0.1.1", "0.1.0"))
        assertTrue(UpdateCheck.isNewer("0.10.0", "0.9.9"))
        assertTrue(UpdateCheck.isNewer("1.0", "0.99.99"))
        assertTrue(UpdateCheck.isNewer("0.2", "0.1.9"))
        assertFalse(UpdateCheck.isNewer("0.1.0", "0.1.0"))
        assertFalse(UpdateCheck.isNewer("0.1", "0.1.0"))
        assertFalse(UpdateCheck.isNewer("0.1.0", "0.1.1"), "an older repository (rolled back) says nothing")
        assertFalse(UpdateCheck.isNewer("0.1.0", "0.1.0-dev"))
        assertFalse(UpdateCheck.isNewer("x", "0.1.0"))
    }

    @Test fun onlyThePackagedAppReads() {
        assertTrue(UpdateCheck.installedFromPackage("/opt/larmu/bin/larmu"))
        assertFalse(UpdateCheck.installedFromPackage(null), "a Gradle run")
        assertFalse(UpdateCheck.installedFromPackage("/home/me/Larmu-0.1.0-x86_64.AppImage"), "the AppImage, later")
    }

    @Test fun aNewerVersionIsSaidKeptAndGoneOnceInstalled() = runBlocking {
        val found = mutableListOf<String>()
        val c = check(found = found)
        assertNull(c.newVersion.value)
        assertTrue(c.check())
        assertEquals("0.1.1", c.newVersion.value)
        assertEquals(listOf("0.1.1"), found)
        assertTrue(c.check())
        assertEquals(listOf("0.1.1"), found, "said once")
        // Nothing of the account or this device goes with it.
        assertTrue(headers.all { h -> h.none { it in setOf("cookie", "authorization", "x-installation-id") } }, "$headers")
        // A restart shows it at once, before the next read; the updated app (0.1.1) says nothing.
        assertEquals("0.1.1", check().newVersion.value)
        assertNull(check(current = "0.1.1").newVersion.value)
        answer = { HttpStatusCode.OK to """{"version":"0.1.0"}""" }
        assertTrue(c.check())
        assertNull(c.newVersion.value, "the repository went back")
    }

    @Test fun aFailedReadKeepsWhatWasKnown() = runBlocking {
        val c = check()
        assertTrue(c.check())
        answer = { HttpStatusCode.ServiceUnavailable to "" }
        clock += UpdateCheck.DAY_MS
        assertFalse(c.check())
        assertEquals("0.1.1", c.newVersion.value)
        answer = { HttpStatusCode.OK to "<html>not found</html>" }
        assertFalse(c.check())
        assertEquals("0.1.1", c.newVersion.value)
    }

    /** Review (Gemini): the app closing mid-read ends the read with the cancellation, not as a failed read that returns. */
    @Test fun aCancelledReadEndsWithTheCancellation() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val hanging = HttpClient(MockEngine { started.complete(Unit); awaitCancellation() })
        var result: Boolean? = null
        val c = UpdateCheck(hanging, url, "0.1.0", prefs, now = { clock })
        val job = launch(Dispatchers.Default) { result = c.check() }
        withTimeout(10_000) { started.await() }
        withTimeout(10_000) { job.cancelAndJoin() } // the request goes with the caller's cancellation
        hanging.close()
        assertTrue(job.isCancelled)
        assertNull(result, "check() returned after the cancellation instead of ending with it")
        assertNull(c.newVersion.value)
    }

    @Test fun onceADayAndAnHourAfterAFailure() = runBlocking {
        val day = UpdateCheck.DAY_MS
        val hour = UpdateCheck.RETRY_MS
        val start = clock
        val failUntil = start + 2 * hour
        answer = { if (clock < failUntil) (HttpStatusCode.BadGateway to "") else (HttpStatusCode.OK to """{"version":"0.1.1"}""") }
        val c = UpdateCheck(http, url, "0.1.0", prefs, now = { clock }, sleep = { ms ->
            clock += ms
            if (clock > start + 2 * day + 2 * hour) throw CancellationException("enough")
        })
        assertTrue(c.nextAt() <= clock, "never read: due now")
        c.start(this).join()
        // Offline at login: again an hour later, and once answered a day after that.
        assertEquals(listOf(0L, hour, 2 * hour, 2 * hour + day, 2 * hour + 2 * day), asked.map { it - start })
        assertEquals("0.1.1", c.newVersion.value)
        // Restarted the same day: not read again before the day is over.
        assertEquals(start + 2 * hour + 2 * day + day, c.nextAt())
    }
}
