package app.larmu.client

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
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant

const val BASE = "https://api.test/api/v1"
const val USER = "11111111-1111-4111-8111-111111111111"
const val ALARM = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
const val DEVICE = "22222222-2222-4222-8222-222222222222"
const val GROUP = "33333333-3333-4333-8333-333333333333"
const val OCCURRENCE = "44444444-4444-4444-8444-444444444444"

/** A request as the server saw it. */
data class Seen(val method: String, val path: String, val query: Map<String, String>, val headers: Map<String, String?>, val body: String?)

/** MockEngine that records every request and answers with [answer]. */
class MockServer(private val answer: suspend MockRequestHandleScope.(Seen) -> HttpResponseData) {
    val seen = mutableListOf<Seen>()
    val engine = MockEngine { request -> val s = request.seen(); seen += s; answer(s) }
    val http = HttpClient(engine)

    fun api(auth: SessionAuth = StaticAuth(), fence: ReceiveReadFence = ReceiveReadFence()) = LarmuApi(http, BASE, auth, receiveFence = fence)

    private fun HttpRequestData.seen() = Seen(
        method.value, url.encodedPath.removePrefix("/api/v1"), url.parameters.names().associateWith { url.parameters[it]!! },
        listOf(HttpHeaders.Authorization, "Idempotency-Key", HttpHeaders.Accept, "X-Deletion-Token").associateWith { headers[it] },
        (body as? TextContent)?.text,
    )
}

fun MockRequestHandleScope.json(body: String, status: Int = 200, vararg headers: Pair<String, String>) =
    respond(body, HttpStatusCode.fromValue(status), headersOf(*(listOf(HttpHeaders.ContentType to "application/json") + headers).map { it.first to listOf(it.second) }.toTypedArray()))

/** Session double; [renewed]/[renewedUser]: what a 401 re-auth signs in to (null: re-auth fails). */
class StaticAuth(var token: String? = "s1", var user: String = USER, private val renewed: String? = null, private val renewedUser: String = user) : SessionAuth {
    var reauths = 0
    /** S1-d5: what [sessionRevoked] heard (rejected session, reason). */
    val revocations = mutableListOf<Pair<SessionCredentials, String?>>()
    override fun current() = token?.let { SessionCredentials(it, user) }
    override suspend fun sessionRevoked(rejected: SessionCredentials, reason: String?) { revocations += rejected to reason }
    override suspend fun reauthenticate(rejected: SessionCredentials): Boolean {
        reauths++
        if (renewed == null) return false
        token = renewed; user = renewedUser
        return true
    }
}

class FixedClock(var now: Instant) : Clock { override fun now() = now }

fun participation(alarmId: String = ALARM, revision: Long = 13) =
    """{"alarmId":"$alarmId","userId":"$USER","optedIn":true,"revision":"$revision","snoozeMinutes":5,"dismissScope":"SELF_DEVICES","snoozeScope":"SELF_DEVICES",""" +
        """"allowRemoteDismiss":false,"allowRemoteSnooze":true,"dismissConsentEpoch":"3","snoozeConsentEpoch":"2"}"""

fun device(deviceId: String = DEVICE, enabled: Boolean = false) =
    """{"deviceId":"$deviceId","platform":"ANDROID","alarmEnabled":$enabled,"hasPushToken":true,"createdAt":"2026-10-01T00:00:00Z"}"""

fun deviceList(enabled: Boolean) = """{"devices":[${device(enabled = enabled)}],"activeAlarmDevices":1,"alarmDeviceLimit":5}"""
