package app.larmu.client

import app.larmu.shared.protocol.ApiStatus
import app.larmu.shared.protocol.PairingApprove
import app.larmu.shared.protocol.PairingCreate
import app.larmu.shared.protocol.PairingLink
import app.larmu.shared.protocol.PairingState
import app.larmu.shared.protocol.PairingStatus
import app.larmu.shared.protocol.SessionGrant
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** M10 QR sign-in calls: the PC's go with its poll secret and never a session; the phone's with its session; U14 refresh. */
class PairingApiTest {
    private val pairing = "55555555-5555-4555-8555-555555555555"
    private val secret = "S".repeat(43)

    @Test fun thePcUsesItsPollSecretNeverASession() = runTest {
        val server = MockServer { s ->
            when {
                s.path == "/pairings" -> json("""{"pairingId":"$pairing","qrToken":"${"Q".repeat(43)}","pollSecret":"$secret","code":"07","expiresAt":"2026-12-01T00:02:00Z"}""", 201)
                s.path.endsWith("/complete") -> json("""{"code":"PAIRING_EXPIRED","messageKey":"x","requestId":"r"}""", 410)
                s.path.endsWith("/cancel") -> json("", 204)
                else -> json("""{"status":"SCANNED","expiresAt":"2026-12-01T00:02:00Z"}""")
            }
        }
        val auth = StaticAuth(token = "s1", renewed = "s2")
        val api = server.api(auth)
        val created = assertIs<ApiResult.Ok<*>>(api.createPairing(PairingCreate("pc-install-0001", planAlgorithmVersion = 1, schemaVersion = 1))).value
        assertEquals("07", (created as app.larmu.shared.protocol.PairingCreated).code)
        val status = assertIs<ApiResult.Ok<PairingStatus>>(api.pairingStatus(pairing, secret, PairingState.PENDING, waitSeconds = 99))
        assertEquals(PairingState.SCANNED, status.value.status)
        val gone = assertIs<ApiResult.Failure>(api.completePairing(pairing, secret))
        assertEquals(ApiStatus.Kind.TERMINAL to "PAIRING_EXPIRED", gone.kind to gone.code)
        assertIs<ApiResult.Ok<Unit>>(api.cancelPairing(pairing, secret))
        assertNull(server.seen[0].headers["Authorization"], "creating needs nothing")
        assertTrue(server.seen.drop(1).all { it.headers["Authorization"] == "Pairing $secret" }, "${server.seen}")
        assertEquals(mapOf("wait" to "25", "seen" to "PENDING"), server.seen[1].query, "the wait is capped at 25 s")
        assertEquals(0, auth.reauths, "no session is renewed for a pairing")
    }

    @Test fun thePhoneUsesItsSession() = runTest {
        val server = MockServer { s -> if (s.path == "/pairings/approve") json("""{"status":"APPROVED","expiresAt":"2026-12-01T00:02:00Z"}""") else json("", 204) }
        val api = server.api()
        api.approvePairing(PairingApprove("Q".repeat(43), "07", alarmEnabled = false), "approve-key-1")
        api.rejectPairing(pairing, "reject-key-1")
        assertEquals(listOf("Bearer s1", "Bearer s1"), server.seen.map { it.headers["Authorization"] })
        assertEquals(listOf("approve-key-1", "reject-key-1"), server.seen.map { it.headers["Idempotency-Key"] })
        assertEquals("/pairings/$pairing/cancel", server.seen[1].path)
    }

    @Test fun refreshSendsTheGivenSessionAndNeverRenewsThroughTheAuth() = runTest {
        val server = MockServer { s ->
            if (s.headers["Authorization"] == "Bearer old") json("""{"code":"UNAUTHENTICATED","messageKey":"x","requestId":"r"}""", 401)
            else json("""{"userId":"$USER","deviceId":"$DEVICE","sessionToken":"new","sessionEpoch":"3","expiresAt":"2027-03-01T00:00:00Z"}""")
        }
        val auth = StaticAuth(token = "current", renewed = "renewed")
        val api = server.api(auth)
        val ok = assertIs<ApiResult.Ok<SessionGrant>>(api.refreshSession(SessionCredentials("current", USER), "refresh-key-1"))
        assertEquals("new", ok.value.sessionToken)
        val refused = assertIs<ApiResult.Failure>(api.refreshSession(SessionCredentials("old", USER), "refresh-key-2"))
        assertEquals(ApiStatus.Kind.REAUTH, refused.kind)
        assertEquals(listOf("Bearer current", "Bearer old"), server.seen.map { it.headers["Authorization"] })
        assertEquals(0, auth.reauths, "a 401 of the refresh is the caller's, not a renewal loop")
        assertEquals(listOf("refresh-key-1", "refresh-key-2"), server.seen.map { it.headers["Idempotency-Key"] })
    }

    @Test fun pairingLinks() {
        val token = "AbCd_-0123456789abcdefghijklmnopqrstuvwxyzA"
        assertEquals("https://larmu.app/pair#$token", PairingLink.url(token))
        assertEquals(token, PairingLink.tokenOf(PairingLink.url(token)))
        assertEquals(token, PairingLink.tokenOf("http://100.89.229.73/pair#$token"))
        assertEquals(token, PairingLink.tokenOf("  https://larmu.app/pair#$token\n"))
        listOf("https://larmu.app/invite#$token", "https://larmu.app/pair?x#$token", "https://larmu.app/pair#short", "larmu.app/pair#$token",
            "https://larmu.app/pair/#$token", "ftp://larmu.app/pair#$token", token).forEach { assertNull(PairingLink.tokenOf(it), it) }
    }
}
