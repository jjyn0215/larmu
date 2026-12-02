package app.larmu.net

import android.app.Activity
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.larmu.engine.EngineHost
import app.larmu.ui.AndroidAlarmsPort
import app.larmu.ui.AndroidHistoryPort
import app.larmu.ui.AndroidRightsPort
import app.larmu.ui.nav.InviteTokens
import app.larmu.ui.nav.PairingTokens
import app.larmu.ui.platform.DeviceKind
import app.larmu.ui.platform.DeviceWrite
import app.larmu.ui.platform.ExportResult
import app.larmu.ui.platform.FileSavePort
import app.larmu.ui.platform.RightsResult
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
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration

/**
 * I1 기기 and 내 데이터 over `:shared:client` (MockEngine as the server): the server's device list and limit, a receive switch
 * and a browser's ringer; the Google re-auth, the export job polled until ready and saved as it came, a rights call that
 * wants a recent sign-in (not a session renewal), and the deletion with its successors signing this device out.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidDevicesRightsTest {
    private val context: Application = ApplicationProvider.getApplicationContext()

    @After fun reset() {
        AndroidNetwork.resetForTest(); AndroidSessionStore.resetForTest(); EngineHost.resetForTest(); AndroidAlarmsPort.resetForTest()
    }

    private class Seen(val method: String, val path: String, val body: String, val auth: String?)

    /** Every route here is authenticated: without the session's token the server answers 401 (I1 review 2). */
    private class Server(var online: Boolean = true, val answer: suspend MockRequestHandleScope.(Seen) -> HttpResponseData) {
        val seen = mutableListOf<Seen>()
        val http = HttpClient(MockEngine { req ->
            if (!online) throw java.io.IOException("offline")
            val s = req.seen()
            synchronized(seen) { seen += s }
            if (s.auth != "Bearer s-1") respond("""{"code":"UNAUTHENTICATED","messageKey":"x","requestId":"r"}""", HttpStatusCode.Unauthorized,
                headersOf(HttpHeaders.ContentType, "application/json")) else answer(s)
        })
        private fun HttpRequestData.seen() = Seen(method.value, url.encodedPath.removePrefix("/api/v1"), (body as? TextContent)?.text.orEmpty(), headers[HttpHeaders.Authorization])
    }

    private fun MockRequestHandleScope.json(body: String, status: Int = 200, extra: Pair<String, String>? = null) =
        respond(body, HttpStatusCode.fromValue(status), extra?.let { headersOf(HttpHeaders.ContentType to listOf("application/json"), it.first to listOf(it.second)) }
            ?: headersOf(HttpHeaders.ContentType, "application/json"))

    private fun error(code: String) = """{"code":"$code","messageKey":"x","requestId":"r"}"""

    private class Tokens : IdTokenSource {
        val asked = mutableListOf<Boolean>()
        override suspend fun token(host: SignInHost?, interactive: Boolean): IdToken { asked += interactive; return IdToken.Fresh("fresh-id-token", "지윤", null) }
    }

    private fun signedIn(server: Server, tokens: IdTokenSource = Tokens()): AndroidNetwork.Graph {
        val net = AndroidNetwork.installForTest(context, server.http, tokens)
        net.store.save(SessionStore.Session("s-1", "u-1", "d-1", 1, Instant.parse("2027-01-01T00:00:00Z"), "지윤"))
        return net
    }

    private fun device(id: String, platform: String, enabled: Boolean, current: Boolean = false, ringer: String = "", name: String) =
        """{"deviceId":"$id","platform":"$platform","alarmEnabled":$enabled,"hasPushToken":false,"createdAt":"2026-10-01T00:00:00Z","current":$current,""" +
            """"displayName":"$name"$ringer}"""

    @Test fun theServersDevicesItsLimitAReceiveSwitchAndABrowsersRinger() = runBlocking {
        val server = Server { s ->
            when {
                s.path == "/devices" -> json("""{"devices":[${device("web-1", "WEB", false, ringer = ",\"ringerEnabled\":true", name = "Chrome")},""" +
                    """${device("p-2", "ANDROID", true, name = "Pixel 8")},${device("d-1", "ANDROID", false, current = true, name = "Galaxy A40")}],""" +
                    """"activeAlarmDevices":4,"alarmDeviceLimit":3,"webRingerLimit":1,"webSessionLimit":2}""")
                s.path == "/devices/d-1" -> json(error("DEVICE_LIMIT_EXCEEDED"), 422)
                s.path == "/devices/p-2" -> json(device("p-2", "ANDROID", false, name = "Pixel 8"))
                s.path == "/devices/web-1/ringer" -> json(device("web-1", "WEB", false, name = "Chrome"))
                else -> json(error("NOT_FOUND"), 404)
            }
        }
        val port = signedIn(server).devices
        port.refresh()
        val o = waitFor { port.devices.value?.takeIf { it.signedIn } }
        assertEquals(listOf("d-1", "p-2", "web-1"), o.devices.map { it.id }, "this device first, browsers last")
        assertEquals(4 to 3, o.active to o.limit, "the server's limit; an account over it is kept as it is")
        assertEquals(DeviceKind.WEB, o.devices.last().kind)
        assertTrue(o.devices.last().ringer)
        assertEquals(DeviceWrite.LimitReached, port.setReceiving("d-1", true))
        assertEquals(DeviceWrite.Done, port.setReceiving("p-2", false))
        val off = Json.parseToJsonElement(server.seen.last { it.path == "/devices/p-2" }.body).jsonObject
        assertEquals("PATCH" to false, server.seen.last { it.path == "/devices/p-2" }.method to off["alarmEnabled"]!!.jsonPrimitive.boolean)
        assertEquals(DeviceWrite.Done, port.ringerOff("web-1"))
        assertEquals("PUT" to """{"enabled":false}""", server.seen.last { it.path == "/devices/web-1/ringer" }.let { it.method to it.body })
    }

    /**
     * I1 review 4 (FR-025): turning a device's receiving off is a revocation — off here at once though offline, the row says it
     * waits, a read still saying on does not undo it; turning it on waits for the off; back online the off goes first.
     */
    @Test fun aReceiveOffIsAtOnceHereAndSentWhenOnline() = runBlocking {
        var enabled = true
        val server = Server { s ->
            when {
                s.path == "/devices" -> json("""{"devices":[${device("d-1", "ANDROID", true, current = true, name = "Galaxy A40")},""" +
                    """${device("p-2", "ANDROID", enabled, name = "Pixel 8")}],"activeAlarmDevices":2,"alarmDeviceLimit":3,"webRingerLimit":1,"webSessionLimit":1}""")
                s.path == "/devices/p-2" -> { enabled = false; json(device("p-2", "ANDROID", false, name = "Pixel 8")) }
                else -> json(error("NOT_FOUND"), 404)
            }
        }
        val net = signedIn(server)
        val port = net.devices
        port.refresh()
        waitFor { port.devices.value?.takeIf { it.signedIn } }
        server.online = false
        assertEquals(DeviceWrite.Queued, port.setReceiving("p-2", false))
        val queued = waitFor { port.devices.value?.devices?.firstOrNull { it.id == "p-2" }?.takeIf { it.offPending } }
        assertFalse(queued.receiving, "off at once")
        assertEquals(1, port.devices.value!!.active, "not counted as receiving")
        assertEquals(DeviceWrite.NeedsConnection, port.setReceiving("p-2", true), "on waits: the off goes first")
        server.online = true
        port.refresh()
        Thread.sleep(200)
        assertTrue(port.devices.value!!.devices.single { it.id == "p-2" }.offPending, "a read from before the off does not undo it")
        assertEquals(0, server.seen.count { it.path == "/devices/p-2" }, "waiting out its backoff")
        net.flush(resume = true) // back online (MainActivity: the connection, or the app coming back)
        val off = server.seen.single { it.path == "/devices/p-2" }
        assertEquals("PATCH" to false, off.method to Json.parseToJsonElement(off.body).jsonObject["alarmEnabled"]!!.jsonPrimitive.boolean)
        assertEquals(false, net.ledger.offPending("u-1", app.larmu.storage.RevocationKind.DEVICE_RECEIVE_OFF, "p-2"))
        assertEquals(false, net.ledger.receiving("u-1", "p-2"), "the answer is the value now")
    }

    /** I1 review 6: the plan is read from the server's limits, as the web does (free: 3 devices, 1 ringer, 1 web session). */
    @Test fun thePlanComesFromTheServersLimits() = runBlocking {
        var limits = "3,1,1"
        val server = Server { s ->
            val (d, r, w) = limits.split(",")
            json("""{"devices":[${device("d-1", "ANDROID", true, current = true, name = "A40")}],"activeAlarmDevices":1,"alarmDeviceLimit":$d,"webRingerLimit":$r,"webSessionLimit":$w}""")
        }
        val port = signedIn(server).devices
        port.refresh()
        assertTrue(waitFor { port.devices.value?.takeIf { it.signedIn } }.freePlan)
        limits = "5,2,2"
        port.refresh()
        waitFor { port.devices.value?.takeIf { it.limit == 5 } }
        assertFalse(port.devices.value!!.freePlan)
    }

    private class Files : FileSavePort {
        val saved = mutableListOf<Pair<String, String>>()
        override suspend fun save(suggestedName: String, mimeType: String, bytes: ByteArray): Boolean { saved += suggestedName to bytes.decodeToString(); return true }
    }

    private fun rights(net: AndroidNetwork.Graph, files: FileSavePort): AndroidRightsPort {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        return AndroidRightsPort(activity, files, AndroidHistoryPort(context), net, pollEvery = Duration.ZERO)
    }

    @Test fun theExportNeedsARecentSignInThenItsFileIsSavedAsItCame() = runBlocking {
        var reauthed = false
        var polls = 0
        val server = Server { s ->
            when (s.path) {
                "/sessions/reauth" -> { reauthed = true; json("""{"validUntil":"2026-10-25T10:10:00Z"}""") }
                "/account/export" -> if (reauthed) json("""{"jobId":"j-1","status":"PENDING","acceptedAt":"2026-10-25T10:00:00Z"}""", 202) else json(error("REAUTH_REQUIRED"), 401)
                "/account/export/j-1" -> if (polls++ == 0) json("""{"jobId":"j-1","status":"PENDING","requestedAt":"2026-10-25T10:00:00Z"}""", 202)
                    else json("""{"exportVersion":1}""", 200, "X-Export-Expires-At" to "2099-01-01T00:15:00Z")
                else -> json(error("NOT_FOUND"), 404)
            }
        }
        val tokens = Tokens()
        val net = signedIn(server, tokens)
        val files = Files()
        val port = rights(net, files)
        assertEquals(ExportResult.Not(RightsResult.NeedsReauth), port.export(), "the rights call wants a recent Google sign-in")
        assertTrue(tokens.asked.isEmpty(), "not a session renewal (W5 note)")
        assertEquals(RightsResult.Done, port.reauthenticate())
        assertEquals("""{"idToken":"fresh-id-token"}""", server.seen.single { it.path == "/sessions/reauth" }.body)
        assertEquals(listOf(true), tokens.asked, "the picker, interactive")
        val ready = assertIs<ExportResult.Ready>(port.export())
        assertEquals(Instant.parse("2099-01-01T00:15:00Z"), ready.expiresAt)
        assertEquals(listOf("larmu-my-data.json" to """{"exportVersion":1}"""), files.saved.toList(), "saved as the server sent it")
        assertIs<ExportResult.Ready>(port.exportAgain(), "again while the link lasts")
        assertEquals(2, files.saved.size)
    }

    /** I1 review 6: a closed save is not a failure — the same file again while the link lasts, no new job; another account never gets it. */
    @Test fun aClosedSaveKeepsTheFileAndOnlyForItsAccount() = runBlocking {
        val server = Server { s ->
            when (s.path) {
                "/account/export" -> json("""{"jobId":"j-1","status":"PENDING","acceptedAt":"2026-10-25T10:00:00Z"}""", 202)
                "/account/export/j-1" -> json("""{"exportVersion":1}""", 200, "X-Export-Expires-At" to "2099-01-01T00:15:00Z")
                else -> json(error("NOT_FOUND"), 404)
            }
        }
        val net = signedIn(server)
        val files = object : FileSavePort {
            var answer = false
            override suspend fun save(suggestedName: String, mimeType: String, bytes: ByteArray) = answer
        }
        val port = rights(net, files)
        assertEquals(ExportResult.Unsaved(Instant.parse("2099-01-01T00:15:00Z")), port.export())
        files.answer = true
        assertIs<ExportResult.Ready>(port.exportAgain())
        assertEquals(1, server.seen.count { it.path == "/account/export" }, "no new job")
        net.store.save(SessionStore.Session("s-1", "u-2", "d-1", 1, Instant.parse("2027-01-01T00:00:00Z"), "민준"))
        assertEquals(ExportResult.Not(RightsResult.Expired), port.exportAgain(), "not the other account's file")
    }

    @Test fun theDeletionNamesEachSuccessorAndSignsThisDeviceOut() = runBlocking {
        val server = Server { s ->
            when (s.path) {
                "/account/deletion" -> json("""{"jobId":"del-1","status":"ACCEPTED","statusToken":"st","acceptedAt":"2026-10-25T10:00:00Z"}""", 202)
                else -> json(error("NOT_FOUND"), 404)
            }
        }
        val net = signedIn(server)
        net.ledger.serverReceive("u-1", "d-1", true)
        val port = rights(net, Files())
        val invite = InviteTokens.hold("invite-tok")
        val pairing = PairingTokens.hold("pairing-tok")
        assertEquals(RightsResult.Done, port.requestDeletion(mapOf("g-1" to "u-2")))
        assertEquals("""{"confirm":true,"successors":[{"groupId":"g-1","userId":"u-2"}]}""", server.seen.single().body)
        assertNull(net.store.session.value, "accepted: this device is signed out")
        assertNull(net.ledger.receiving("u-1", "d-1"), "the account's namespace is gone here too (I1 review 5)")
        // Links held for the account that left go too (Q2 review 2: a PC sign-in link as well as an invite).
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertNull(InviteTokens.token(invite)); assertNull(PairingTokens.token(pairing))
    }

    private fun <T : Any> waitFor(read: () -> T?): T {
        for (i in 0 until 200) { read()?.let { return it }; Thread.sleep(10) }
        throw AssertionError("timed out")
    }
}
