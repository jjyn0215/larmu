package app.larmu.net

import android.app.Application
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import app.larmu.engine.EngineHost
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 2026-12-02 devices cleanup: this phone's row follows the phone's own name while the name there is one the phone gave itself
 * (none, the model code, the last one sent from here); a name the person chose elsewhere stays, and is never taken for one sent
 * from here — so a later rename of the phone does not overwrite it either.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeviceNameSyncTest {
    private val context: Application = ApplicationProvider.getApplicationContext()
    private val user = "00000000-0000-4000-8000-0000000000aa"
    private val device = "00000000-0000-4000-8000-0000000000d1"

    @After fun reset() { AndroidNetwork.resetForTest(); SessionStore.resetForTest(); EngineHost.resetForTest() }

    /** The server's copy of this phone's row name; PATCH bodies it got. */
    private inner class Server(var stored: String?) {
        val renamed = mutableListOf<String>()
        val http = HttpClient(MockEngine { req ->
            val path = req.url.encodedPath.removePrefix("/api/v1")
            when {
                path == "/devices" && req.method.value == "GET" -> json("""{"devices":[${row()}],"activeAlarmDevices":1,"alarmDeviceLimit":3}""")
                path == "/devices/$device" && req.method.value == "PATCH" -> {
                    val name = Json.parseToJsonElement((req.body as TextContent).text).jsonObject["displayName"]!!.jsonPrimitive.content
                    synchronized(renamed) { renamed += name }
                    stored = name
                    json(row())
                }
                else -> json("{}", 404)
            }
        })
        private fun row() = """{"deviceId":"$device","platform":"ANDROID","alarmEnabled":true,"hasPushToken":true,""" +
            """"createdAt":"2026-10-01T00:00:00Z","current":true${stored?.let { ",\"displayName\":\"$it\"" } ?: ""}}"""
    }

    private fun MockRequestHandleScope.json(body: String, status: Int = 200) =
        respond(body, HttpStatusCode.fromValue(status), headersOf(HttpHeaders.ContentType, "application/json"))

    private fun phoneNamed(name: String) = Settings.Global.putString(context.contentResolver, Settings.Global.DEVICE_NAME, name)

    /** Signed in against [server]; each call of the answer is one sync (a fresh instance: what it remembers is on disk). */
    private fun signedIn(server: Server): () -> Boolean {
        val net = AndroidNetwork.installForTest(context, server.http, object : IdTokenSource {
            override suspend fun token(activity: android.app.Activity?, interactive: Boolean) = IdToken.NeedsUser
        })
        net.store.save(SessionStore.Session("s-1", user, device, 3, Instant.parse("2027-01-01T00:00:00Z"), "지윤"))
        net.ledger.start(user, net.store.installationId, 3, device)
        return { runBlocking { DeviceNameSync(context, net).sync() } }
    }

    @Test fun aNameThePhoneGaveItselfFollowsThePhone() {
        val server = Server(stored = DeviceIdentity.modelName()) // what earlier versions sent
        phoneNamed("지윤의 S24")
        val sync = signedIn(server)
        assertTrue(sync())
        assertEquals(listOf("지윤의 S24"), server.renamed)
        phoneNamed("거실 폰")
        assertTrue(sync())
        assertEquals(listOf("지윤의 S24", "거실 폰"), server.renamed, "the last name sent from here is still the phone's own")
    }

    @Test fun aNameChosenElsewhereStaysThroughLaterRenames() {
        val server = Server(stored = "침대 옆")
        phoneNamed("지윤의 S24")
        val sync = signedIn(server)
        assertTrue(sync())
        assertEquals(emptyList(), server.renamed, "the person's name is kept")
        // Renamed on the web again, to what the phone was called then; the phone is renamed later: still the person's name.
        server.stored = "지윤의 S24"
        phoneNamed("거실 폰")
        assertTrue(sync())
        assertEquals(emptyList(), server.renamed, "never recorded as a name sent from here")
    }

    @Test fun aRowThatAlreadyHasThePhonesNameIsTheNameSentFromHere() {
        val server = Server(stored = "지윤의 S24") // the sign-in sent it
        phoneNamed("지윤의 S24")
        val sync = signedIn(server)
        assertTrue(sync())
        assertEquals(emptyList(), server.renamed)
        phoneNamed("거실 폰")
        assertTrue(sync())
        assertEquals(listOf("거실 폰"), server.renamed)
    }
}
