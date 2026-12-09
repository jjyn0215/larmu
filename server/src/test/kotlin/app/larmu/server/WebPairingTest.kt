package app.larmu.server

import app.larmu.server.db.sqlQuery
import app.larmu.shared.protocol.ApiError
import app.larmu.shared.protocol.DeviceList
import app.larmu.shared.protocol.PairingCreated
import app.larmu.shared.protocol.PairingPreview
import app.larmu.shared.protocol.PairingState
import app.larmu.shared.protocol.PairingStatus
import app.larmu.shared.protocol.Platform
import app.larmu.shared.protocol.SessionRevokeReason
import app.larmu.shared.protocol.WebSessionResponse
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode.Companion.BadRequest
import io.ktor.http.HttpStatusCode.Companion.Created
import io.ktor.http.HttpStatusCode.Companion.Forbidden
import io.ktor.http.HttpStatusCode.Companion.Gone
import io.ktor.http.HttpStatusCode.Companion.NoContent
import io.ktor.http.HttpStatusCode.Companion.OK
import io.ktor.http.HttpStatusCode.Companion.TooManyRequests
import io.ktor.http.HttpStatusCode.Companion.Unauthorized
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * web-qr (user decision 2026-12-09): a browser signs in by QR like a PC — the browser makes a WEB pairing (allowed Origin only),
 * a signed-in Android phone previews it (the browser's name) and approves it (no alarms, whatever the switch said), and the
 * completion (allowed Origin only) sets the web session cookie of `POST /sessions/web`: a WEB device row, CSRF, the plan's web
 * sign-ins (FR-031). What a PC's pairing does is PairingTest's.
 */
class WebPairingTest {
    private val browserAddress = "203.0.113.30"

    private suspend fun Http.createWeb(name: String? = "Chrome (Windows)", origin: String? = WEB_ORIGIN, address: String = browserAddress): Res =
        call(HttpMethod.Post, "/pairings/web", name?.let { """{"deviceName":"$it"}""" } ?: "{}", idem = null, origin = origin,
            extra = mapOf("X-Forwarded-For" to address))

    private suspend fun Http.status(p: PairingCreated, seen: PairingState? = null): Res =
        call(HttpMethod.Get, "/pairings/${p.pairingId}?wait=0${seen?.let { "&seen=$it" } ?: ""}", extra = mapOf("Authorization" to "Pairing ${p.pollSecret}"))

    private suspend fun Http.complete(p: PairingCreated, origin: String? = WEB_ORIGIN): Res =
        call(HttpMethod.Post, "/pairings/${p.pairingId}/complete", "", idem = null, origin = origin, extra = mapOf("Authorization" to "Pairing ${p.pollSecret}"))

    private suspend fun Actor.preview(p: PairingCreated, address: String = browserAddress): Res =
        call(HttpMethod.Post, "/pairings/preview", """{"qrToken":"${p.qrToken}"}""", idem = null, extra = mapOf("X-Forwarded-For" to address))

    private suspend fun Actor.approve(p: PairingCreated, alarm: Boolean = true): Res =
        post("/pairings/approve", """{"qrToken":"${p.qrToken}","code":"${p.code}","alarmEnabled":$alarm}""")

    private fun TestEnv.count(sql: String, vararg args: Any?) = db.blockingTx { sqlQuery(sql, *args) { it.getInt(1) } }.single()

    @Test fun aBrowserSignsInThroughThePhone() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            // Only from the web app's own pages: another site cannot start a sign-in in this browser.
            createWeb(origin = null).expect(Forbidden, "ORIGIN_REQUIRED")
            createWeb(origin = "https://evil.example").expect(Forbidden, "ORIGIN_DENIED")
            val p = createWeb().expect(Created).decode<PairingCreated>()
            assertEquals(env.clock.now() + 2.minutes, p.expiresAt)
            assertEquals(PairingState.PENDING, status(p).expect(OK).decode<PairingStatus>().status)

            // The phone sees a browser: its name, no OS or app version.
            val preview = ann.preview(p).expect(OK).decode<PairingPreview>()
            assertEquals(Platform.WEB, preview.platform)
            assertEquals("Chrome (Windows)", preview.displayName); assertNull(preview.osVersion); assertNull(preview.appVersion)
            assertTrue(preview.sameNetwork)
            assertTrue(p.code in preview.codeChoices)
            assertEquals(PairingState.SCANNED, status(p, seen = PairingState.PENDING).expect(OK).decode<PairingStatus>().status)

            // The 0.2.3 app sends its switch (on by default): a browser never receives, so it is not read.
            ann.approve(p, alarm = true).expect(OK)
            // Finishing needs the web app's Origin too (the answer sets the cookie): refused, nothing changes.
            complete(p, origin = null).expect(Forbidden, "ORIGIN_REQUIRED")
            complete(p, origin = "https://evil.example").expect(Forbidden, "ORIGIN_DENIED")
            assertEquals(PairingState.APPROVED, status(p, seen = PairingState.SCANNED).expect(OK).decode<PairingStatus>().status)

            val done = complete(p).expect(Created)
            val cookie = done.headers.getAll("Set-Cookie")!!.single { it.startsWith("la_session=") }
            assertTrue("HttpOnly" in cookie && "SameSite=Strict" in cookie && "Max-Age=604800" in cookie, cookie)
            val session = done.decode<WebSessionResponse>()
            assertEquals(ann.userId, session.userId)
            assertFalse(done.body.contains(cookie.substringAfter("la_session=").substringBefore(';')), "the session token only in the cookie")
            // A web session like any other: CSRF, the device list as this browser sees it.
            val browser = webActor("ann", done)
            assertEquals(session.csrfToken, browser.get("/sessions/csrf").expect(OK).str("csrfToken"))
            val devices = browser.get("/devices").expect(OK).decode<DeviceList>()
            val me = devices.devices.single { it.current }
            assertEquals(Platform.WEB, me.platform); assertFalse(me.alarmEnabled); assertEquals("Chrome (Windows)", me.displayName)
            assertEquals(1, devices.activeAlarmDevices)
            // A write needs the CSRF token, as for a Google sign-in.
            browser.call(HttpMethod.Put, "/devices/${browser.deviceId}/ringer", """{"enabled":true}""", csrf = null).expect(Forbidden, "CSRF_REQUIRED")
            browser.call(HttpMethod.Put, "/devices/${browser.deviceId}/ringer", """{"enabled":true}""").expect(OK)

            // Used once.
            complete(p).expect(Gone, "PAIRING_EXPIRED")
            status(p).expect(Gone, "PAIRING_EXPIRED")

            val audits = env.db.blockingTx { sqlQuery("SELECT action, result FROM audit_events ORDER BY id") { "${it.getString(1)}:${it.getString(2)}" } }
                .dropWhile { !it.startsWith("PAIRING_") }
            assertTrue(audits[0].matches(Regex("PAIRING_CREATE:[0-9a-f]{24}")), audits[0])
            // The refused completions are audited as refusals (another site's or no Origin), and changed nothing.
            assertEquals(listOf("PAIRING_PREVIEW:SAME_NETWORK", "PAIRING_APPROVE:WEB", "AUTHZ_DENIED:ORIGIN_REQUIRED", "AUTHZ_DENIED:ORIGIN_DENIED",
                "WEB_LOGIN:QR", "PAIRING_COMPLETE:WEB"), audits.drop(1).take(6))
            val stored = env.db.blockingTx { sqlQuery("SELECT row_to_json(p)::text FROM device_pairings p") { it.getString(1) } }.single()
            assertFalse(p.qrToken in stored || p.pollSecret in stored || browserAddress in stored, stored)
            assertEquals(1, env.count("SELECT count(*) FROM device_pairings WHERE platform = 'WEB' AND alarm_enabled = false AND status = 'CONSUMED'"))
        }
    }

    /** FR-031: a QR sign-in is a web sign-in — past the plan's web sessions the oldest browser is signed out, and the answer says so. */
    @Test fun aQrSignInKeepsThePlansWebSignIns() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val firefox = web("ann", deviceName = "Firefox (Linux)")
            val p = createWeb().expect(Created).decode<PairingCreated>()
            ann.preview(p).expect(OK); ann.approve(p, alarm = false).expect(OK)
            val session = complete(p).expect(Created).decode<WebSessionResponse>()
            assertEquals(1, session.replacedWebSessions)
            assertEquals("Firefox (Linux)", session.replaced!!.single().deviceName)
            firefox.get("/devices").expect(Unauthorized, "SESSION_REVOKED")
                .also { assertEquals(SessionRevokeReason.REPLACED_BY_NEW_WEB_SESSION, it.decode<ApiError>().reason) }
        }
    }

    /** No plan check for a browser: at the plan's alarm devices it still signs in (it never receives). */
    @Test fun theAlarmDeviceLimitDoesNotApply() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            login("ann", installation = "install-ann-2"); login("ann", installation = "install-ann-3")
            val p = createWeb().expect(Created).decode<PairingCreated>()
            ann.preview(p).expect(OK)
            ann.approve(p, alarm = true).expect(OK)
            assertEquals(Platform.WEB, webActor("ann", complete(p).expect(Created)).get("/devices").expect(OK)
                .decode<DeviceList>().devices.single { it.current }.platform)
        }
    }

    @Test fun requestsAndLimits() = TestEnv().use { env ->
        env.http {
            // An empty body and no name are fine; an unknown field is not (strict, as every request); a name G3 refuses is dropped.
            call(HttpMethod.Post, "/pairings/web", "", idem = null, origin = WEB_ORIGIN, extra = mapOf("X-Forwarded-For" to "198.51.100.40")).expect(Created)
            call(HttpMethod.Post, "/pairings/web", """{"deviceName":"x","platform":"WEB"}""", idem = null, origin = WEB_ORIGIN).expect(BadRequest)
            val unnamed = createWeb(name = "a\\u202Eb", address = "198.51.100.41").expect(Created).decode<PairingCreated>()
            assertNull(user("ann").preview(unnamed).expect(OK).decode<PairingPreview>().displayName)
            // A PC's route still takes PCs only.
            call(HttpMethod.Post, "/pairings", """{"installationId":"pc-install-0001","platform":"WEB","planAlgorithmVersion":1,"schemaVersion":1}""", idem = null)
                .expect(BadRequest, "PAIRING_PLATFORM_UNSUPPORTED")
            // Browsers and PCs of one network share its limits: three open pairings at a time.
            val pc = """{"installationId":"pc-install-0002","platform":"DESKTOP","planAlgorithmVersion":1,"schemaVersion":1}"""
            call(HttpMethod.Post, "/pairings", pc, idem = null, extra = mapOf("X-Forwarded-For" to browserAddress)).expect(Created)
            val open = createWeb().expect(Created).decode<PairingCreated>()
            createWeb().expect(Created)
            createWeb().expect(TooManyRequests)
            // The browser cancels its own (a page left, a tab closed): the slot is free again.
            call(HttpMethod.Post, "/pairings/${open.pairingId}/cancel", "", idem = null, extra = mapOf("Authorization" to "Pairing ${open.pollSecret}")).expect(NoContent)
            assertEquals(PairingState.REJECTED, status(open).expect(OK).decode<PairingStatus>().status)
            createWeb().expect(Created)
        }
    }
}
