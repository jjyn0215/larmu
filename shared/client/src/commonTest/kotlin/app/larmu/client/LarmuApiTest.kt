package app.larmu.client

import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.protocol.ApiStatus
import app.larmu.shared.protocol.ConsentRevokeRequest
import app.larmu.shared.protocol.DeviceRegistration
import app.larmu.shared.protocol.OccurrenceActionRequest
import app.larmu.shared.protocol.Platform
import app.larmu.shared.protocol.RevokeType
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** P9 client core: headers, Idempotency-Key, 401 re-auth and the shared reading of every answer (MockEngine). */
class LarmuApiTest {
    @Test fun writesCarryTheBearerTokenAndTheCallersKey() = runTest {
        val server = MockServer { json(participation()) }
        val api = server.api()
        val r = api.revokeConsent(ALARM, ConsentRevokeRequest(RevokeType.DISMISS), "revoke-key-1")
        assertEquals(13L, assertIs<ApiResult.Ok<*>>(r).let { (it.value as app.larmu.shared.protocol.ParticipationDto).revision })
        val s = server.seen.single()
        assertEquals("POST" to "/alarms/$ALARM/consents/revoke", s.method to s.path)
        assertEquals("Bearer s1", s.headers["Authorization"])
        assertEquals("revoke-key-1", s.headers["Idempotency-Key"])
        assertEquals("application/json", s.headers["Accept"])
        assertEquals("""{"type":"DISMISS"}""", s.body, "encoded like the strict server reads it")
        // Reads carry no key; the action ID is the action's key; malformed keys never leave the client.
        api.profile()
        assertNull(server.seen.last().headers["Idempotency-Key"])
        api.act(OCCURRENCE, OccurrenceActionRequest("act-0001-aaaa", ActionType.SNOOZE, ActionScope.SELF_DEVICES, 4, Instant.parse("2026-10-20T22:00:05Z"), Instant.parse("2026-10-20T22:05:05Z")))
        assertEquals("act-0001-aaaa", server.seen.last().headers["Idempotency-Key"])
        assertFailsWith<IllegalArgumentException> { api.exchange(HttpMethod.Post, "/groups", "{}", "short") }
        assertFailsWith<IllegalArgumentException> { LarmuApi(server.http, "http://api.test/api/v1", StaticAuth()) }
        LarmuApi(server.http, "http://100.89.229.73:8080/api/v1", StaticAuth(), allowCleartext = true)
        assertTrue(newIdempotencyKey().let { IDEMPOTENCY_KEY_SHAPE.matches(it) && it != newIdempotencyKey() })
    }

    @Test fun a401IsRepeatedOnceWithTheSameKeyAfterReauth() = runTest {
        var calls = 0
        val server = MockServer { s -> calls++; if (s.headers["Authorization"] == "Bearer s2") json(participation()) else json("""{"code":"SESSION_EXPIRED","messageKey":"x","requestId":"r"}""", 401) }
        val auth = StaticAuth(token = "s1", renewed = "s2")
        val r = server.api(auth).revokeConsent(ALARM, ConsentRevokeRequest(RevokeType.BOTH), "revoke-key-2")
        assertIs<ApiResult.Ok<*>>(r)
        assertEquals(listOf("Bearer s1", "Bearer s2"), server.seen.map { it.headers["Authorization"] })
        assertEquals(listOf("revoke-key-2", "revoke-key-2"), server.seen.map { it.headers["Idempotency-Key"] })
        assertEquals(1, auth.reauths)
        // Re-auth fails: REAUTH, not repeated. Signed out: no header and no re-auth attempt.
        val failing = StaticAuth(token = "s1")
        val f = assertIs<ApiResult.Failure>(MockServer { json("""{"code":"SESSION_EXPIRED","messageKey":"x","requestId":"r"}""", 401) }.api(failing).profile())
        assertEquals(ApiStatus.Kind.REAUTH to "SESSION_EXPIRED", f.kind to f.code)
        assertEquals(1, failing.reauths)
        val out = StaticAuth(token = null)
        val anonymous = MockServer { json("{}", 401) }
        anonymous.api(out).profile()
        assertEquals(0, out.reauths)
        assertNull(anonymous.seen.single().headers["Authorization"])
        // Sign-in calls carry the ID token in the body only and never trigger a session re-auth.
        val signIn = MockServer { json("""{"code":"INVALID_ID_TOKEN","messageKey":"x","requestId":"r"}""", 401) }
        val signedIn = StaticAuth(token = "old", renewed = "new")
        signIn.api(signedIn).registerDevice(DeviceRegistration("id-token", "install-1", Platform.ANDROID, true, planAlgorithmVersion = 1, schemaVersion = 1))
        assertNull(signIn.seen.single().headers["Authorization"])
        assertEquals(0, signedIn.reauths)
    }

    /** Review alt2 1: a request never goes out with another account's session — neither after a 401 re-auth nor when expected. */
    @Test fun nothingIsSentWithAnotherAccountsSession() = runTest {
        val other = "99999999-9999-4999-8999-999999999999"
        val server = MockServer { s -> if (s.headers["Authorization"] == "Bearer b-token") json(participation()) else json("""{"code":"SESSION_EXPIRED","messageKey":"x","requestId":"r"}""", 401) }
        val switched = StaticAuth(token = "a-token", renewed = "b-token", renewedUser = other)
        val f = assertIs<ApiResult.Failure>(server.api(switched).revokeConsent(ALARM, ConsentRevokeRequest(RevokeType.DISMISS), "revoke-key-1"))
        assertEquals(Triple(401, ApiStatus.Kind.REAUTH, ApiResult.SESSION_OWNER_CHANGED), Triple(f.status, f.kind, f.code))
        assertEquals(listOf("Bearer a-token"), server.seen.map { it.headers["Authorization"] }, "not repeated with B's token")
        // A request that belongs to A is not sent at all while B (or nobody) is signed in.
        server.seen.clear()
        val ex = server.api(StaticAuth(token = "b-token", user = other)).exchange(HttpMethod.Post, "/alarms/$ALARM/consents/revoke", "{}", "revoke-key-2", expectedUserId = USER)
        assertEquals(Triple(null, ApiStatus.Kind.REAUTH, true), Triple(ex.status, ex.kind, ex.ownerChanged))
        server.api(StaticAuth(token = null)).exchange(HttpMethod.Post, "/alarms/$ALARM/consents/revoke", "{}", "revoke-key-3", expectedUserId = USER)
        assertEquals(emptyList(), server.seen)
        // Same account after the re-auth: repeated as before.
        val same = MockServer { s -> if (s.headers["Authorization"] == "Bearer a2") json(participation()) else json("{}", 401) }
        assertIs<ApiResult.Ok<*>>(same.api(StaticAuth(token = "a1", renewed = "a2")).revokeConsent(ALARM, ConsentRevokeRequest(RevokeType.DISMISS), "revoke-key-4"))
    }

    @Test fun everyAnswerIsReadByTheSharedRule() = runTest {
        val expected = mapOf(400 to ApiStatus.Kind.REJECTED, 401 to ApiStatus.Kind.REAUTH, 403 to ApiStatus.Kind.TERMINAL, 404 to ApiStatus.Kind.TERMINAL,
            408 to ApiStatus.Kind.BACKOFF, 409 to ApiStatus.Kind.REJECTED, 410 to ApiStatus.Kind.TERMINAL, 422 to ApiStatus.Kind.REJECTED,
            429 to ApiStatus.Kind.BACKOFF, 500 to ApiStatus.Kind.BACKOFF, 503 to ApiStatus.Kind.BACKOFF)
        expected.forEach { (status, kind) ->
            val server = MockServer { json("""{"code":"C$status","messageKey":"error.c","requestId":"r","currentRevision":"7"}""", status, "Retry-After" to "30") }
            val f = assertIs<ApiResult.Failure>(server.api(StaticAuth(token = null)).groups(), "$status")
            assertEquals(kind, f.kind, "$status")
            assertEquals(status, f.status)
            assertEquals("C$status", f.code)
            assertEquals(7L, f.error?.currentRevision)
            assertEquals(30.seconds, f.retryAfter)
        }
        // A body that is not an ApiError (a proxy page) still classifies; no answer is BACKOFF; an unreadable 2xx is no answer.
        assertEquals("HTTP_502", assertIs<ApiResult.Failure>(MockServer { respond("<html>bad gateway</html>", io.ktor.http.HttpStatusCode.BadGateway) }.api().groups()).code)
        val offline = LarmuApi(HttpClient(MockEngine { throw RuntimeException("offline") }), BASE, StaticAuth())
        assertEquals(Triple(null, ApiStatus.Kind.BACKOFF, ApiResult.NO_ANSWER), assertIs<ApiResult.Failure>(offline.groups()).let { Triple(it.status, it.kind, it.code) })
        assertEquals(ApiResult.UNREADABLE_ANSWER, assertIs<ApiResult.Failure>(MockServer { json("""{"groups":"nope"}""") }.api().groups()).code)
        // Unknown fields are tolerated (tolerant decoding); a replayed receipt is visible.
        val ok = assertIs<ApiResult.Ok<*>>(MockServer { json("""{"groups":[],"groupLimit":10,"newField":1}""", 200, "Idempotency-Replayed" to "true") }.api().groups())
        assertTrue(ok.replayed)
    }

    @Test fun projectionReadsSendTheirWindowAndViewParameters() = runTest {
        val server = MockServer { json("""{"displayZoneId":"Asia/Seoul","formatLocale":"ko-KR","hourCycle":"H23","items":[],"generatedAt":"2026-10-20T00:00:00Z"}""") }
        server.api().today(ViewQuery("Asia/Seoul", "ko-KR", app.larmu.shared.protocol.HourCycle.H23))
        assertEquals(mapOf("displayZoneId" to "Asia/Seoul", "formatLocale" to "ko-KR", "hourCycle" to "H23"), server.seen.single().query)
        val del = MockServer { respond("", io.ktor.http.HttpStatusCode.NoContent) }
        assertIs<ApiResult.Ok<Unit>>(del.api().leaveGroup(GROUP, "leave-key-1", archive = true))
        assertEquals(Triple("DELETE", "/groups/$GROUP/members/me", mapOf("archive" to "true")), del.seen.single().let { Triple(it.method, it.path, it.query) })
        // PRD rev 13: the Owner alone deletes the group.
        val gone = MockServer { respond("", io.ktor.http.HttpStatusCode.NoContent) }
        assertIs<ApiResult.Ok<Unit>>(gone.api().deleteGroup(GROUP, "delete-key-1"))
        assertEquals(Triple("DELETE", "/groups/$GROUP", "delete-key-1"), gone.seen.single().let { Triple(it.method, it.path, it.headers["Idempotency-Key"]) })
    }

    /** A8 (plan rev 8): a web row's 이 브라우저에서 울리기 is turned off from the app — `PUT /devices/{id}/ringer {enabled:false}`. */
    @Test fun aWebRingerIsTurnedOffFromTheApp() = runTest {
        val server = MockServer { json(device("web-1")) }
        val r = server.api().setRinger("web-1", enabled = false, key = "ringer-key-1")
        assertEquals("web-1", assertIs<ApiResult.Ok<app.larmu.shared.protocol.DeviceDto>>(r).value.deviceId)
        val s = server.seen.single()
        assertEquals("PUT" to "/devices/web-1/ringer", s.method to s.path)
        assertEquals("""{"enabled":false}""", s.body)
        assertEquals("ringer-key-1", s.headers["Idempotency-Key"])
    }

    /**
     * S1-d5 (review M1): a 401 SESSION_REVOKED, with or without a reason, is never renewed — a renewal would register this device
     * again. One request, the app hears it once through [SessionAuth.sessionRevoked], the failure says why. Other 401s still renew.
     */
    @Test fun aRevokedSessionIsNeverRenewed() = runTest {
        for (reason in listOf("REMOTE_SIGN_OUT", "DEVICE_REMOVED", null)) {
            val body = """{"code":"SESSION_REVOKED","messageKey":"x","requestId":"r"${reason?.let { ",\"reason\":\"$it\"" } ?: ""}}"""
            val server = MockServer { json(body, 401) }
            val auth = StaticAuth(token = "s1", renewed = "s2")
            val f = assertIs<ApiResult.Failure>(server.api(auth).revokeConsent(ALARM, ConsentRevokeRequest(RevokeType.BOTH), "revoke-key-9"))
            assertEquals(ApiStatus.Kind.REAUTH to ApiStatus.SESSION_REVOKED, f.kind to f.code)
            assertTrue(f.revokedSession, "$reason")
            assertEquals(reason, f.revokeReason)
            assertEquals(0, auth.reauths, "$reason")
            assertEquals(1, server.seen.size, "not repeated")
            assertEquals(listOf(SessionCredentials("s1", USER) to reason), auth.revocations)
            // The raw exchange says the same.
            val ex = server.api(auth).exchange(HttpMethod.Get, "/devices")
            assertTrue(ex.revokedSession); assertEquals(reason, ex.revokeReason)
        }
        // A plain 401 (expired, or replaced by this installation's own newer login) is still renewed and is no revoked session.
        val plain = MockServer { s -> if (s.headers["Authorization"] == "Bearer s2") json(participation()) else json("""{"code":"UNAUTHENTICATED","messageKey":"x","requestId":"r"}""", 401) }
        val auth = StaticAuth(token = "s1", renewed = "s2")
        assertIs<ApiResult.Ok<*>>(plain.api(auth).revokeConsent(ALARM, ConsentRevokeRequest(RevokeType.BOTH), "revoke-key-10"))
        assertEquals(1, auth.reauths); assertTrue(auth.revocations.isEmpty())
        val other = assertIs<ApiResult.Failure>(MockServer { json("""{"code":"UNAUTHENTICATED","messageKey":"x","requestId":"r"}""", 401) }.api(StaticAuth()).profile())
        assertEquals(false, other.revokedSession); assertNull(other.revokeReason)
        // Signed out (no session): nothing to hear, still not renewed.
        val anonymous = StaticAuth(token = null)
        MockServer { json("""{"code":"SESSION_REVOKED","messageKey":"x","requestId":"r"}""", 401) }.api(anonymous).profile()
        assertEquals(0, anonymous.reauths); assertTrue(anonymous.revocations.isEmpty())
    }

    /**
     * W5 비고 / A8: a 401 REAUTH_REQUIRED or REAUTH_STALE (the rights API wants a recent Google sign-in, D8) is not a session
     * to renew — no session re-auth, the answer goes back as it is so the screen asks for the Google step.
     */
    @Test fun aRightsReauthIsNotASessionRenewal() = runTest {
        for (code in listOf("REAUTH_REQUIRED", "REAUTH_STALE")) {
            val server = MockServer { json("""{"code":"$code","messageKey":"x","requestId":"r"}""", 401) }
            val auth = StaticAuth(token = "s1", renewed = "s2")
            val f = assertIs<ApiResult.Failure>(server.api(auth).requestExport("export-key-1"))
            assertEquals(code, f.code)
            assertEquals(0, auth.reauths, code)
            assertEquals(1, server.seen.size, "not repeated")
        }
    }
}
