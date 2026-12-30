package app.larmu.core.data.net

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** One place judges answers: error bodies lenient in the app, exact in the contract tests. */
class ApiResultTest {
    private val server = MockWebServer()
    private lateinit var api: LarmuApi

    @Before
    fun setUp() {
        server.start()
        api = ApiClient.create(server.url("/api/v1/").toString())
    }

    @After
    fun tearDown() = server.close()

    @Test
    fun theAppReadsAnErrorBodyWithMembersItDoesNotKnow() = runTest {
        server.enqueue(revoked(extra = ""","currentRevision":"7""""))
        assertEquals(ApiResult.Failure(401, "SESSION_REVOKED", "DEVICE_REMOVED"), apiCall { api.profile("Bearer t") })
    }

    @Test
    fun theContractTestsDoNot() = runTest {
        server.enqueue(revoked(extra = ""","currentRevision":"7""""))
        assertEquals(ApiResult.Failure(401, ApiResult.UNREADABLE), apiCall(ApiJson.strict) { api.profile("Bearer t") })
        server.enqueue(revoked(extra = ""))
        assertEquals(ApiResult.Failure(401, "SESSION_REVOKED", "DEVICE_REMOVED"), apiCall(ApiJson.strict) { api.profile("Bearer t") })
        server.enqueue(MockResponse.Builder().code(403).body("""{"code":"X","messageKey":"error.x","requestId":"r","extra":1}""").build())
        assertEquals(ApiResult.Failure(403, ApiResult.UNREADABLE), apiCallNoBody(ApiJson.strict) { api.revokeSession("Bearer t", "k", SessionRevokeRequest()) })
    }

    @Test
    fun aBodyThatIsNotTheServersIsItsStatus() = runTest {
        server.enqueue(MockResponse.Builder().code(502).body("<html>bad gateway</html>").build())
        assertEquals(ApiResult.Failure(502, "HTTP_502"), apiCall { api.profile("Bearer t") })
        server.enqueue(MockResponse.Builder().code(502).body("<html>bad gateway</html>").build())
        assertEquals(ApiResult.Failure(502, ApiResult.UNREADABLE), apiCall(ApiJson.strict) { api.profile("Bearer t") })
    }

    private fun revoked(extra: String) = MockResponse.Builder().code(401).addHeader("Content-Type", "application/json")
        .body("""{"code":"SESSION_REVOKED","messageKey":"error.session_revoked","requestId":"r1","reason":"DEVICE_REMOVED"$extra}""").build()
}
