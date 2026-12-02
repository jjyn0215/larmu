package app.larmu.server

import app.larmu.server.db.sqlQuery
import app.larmu.server.service.PairingPolicy
import app.larmu.server.worker.Housekeeping
import app.larmu.server.worker.Listener
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import app.larmu.shared.protocol.DeviceList
import app.larmu.shared.protocol.DeviceLoginResponse
import app.larmu.shared.protocol.PairingCreated
import app.larmu.shared.protocol.PairingLink
import app.larmu.shared.protocol.PairingPreview
import app.larmu.shared.protocol.PairingState
import app.larmu.shared.protocol.PairingStatus
import app.larmu.shared.protocol.Platform
import app.larmu.shared.protocol.SessionGrant
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode.Companion.BadRequest
import io.ktor.http.HttpStatusCode.Companion.Conflict
import io.ktor.http.HttpStatusCode.Companion.Created
import io.ktor.http.HttpStatusCode.Companion.Forbidden
import io.ktor.http.HttpStatusCode.Companion.Gone
import io.ktor.http.HttpStatusCode.Companion.NoContent
import io.ktor.http.HttpStatusCode.Companion.NotFound
import io.ktor.http.HttpStatusCode.Companion.OK
import io.ktor.http.HttpStatusCode.Companion.TooManyRequests
import io.ktor.http.HttpStatusCode.Companion.Unauthorized
import io.ktor.http.HttpStatusCode.Companion.UnprocessableEntity
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * M10 Q1 QR sign-in (docs/m10-linux-plan.md 5.1, U12~U16): a PC's pairing, a signed-in Android phone's preview and approval,
 * the PC's completion into a DESKTOP device session — and what a QR alone, a second account, a reused or expired pairing, a
 * wrong code or the plan's limit can and cannot do. Plus U14 (DESKTOP session refresh).
 */
class PairingTest {
    private val pcAddress = "203.0.113.10"
    private fun pc(installation: String = "pc-install-0001", name: String? = "ann-desktop") =
        """{"installationId":"$installation","platform":"DESKTOP","capabilities":["bestEffort"],"planAlgorithmVersion":1,"schemaVersion":1,
           "osVersion":"Ubuntu 24.04 LTS","appVersion":"0.1.0"${name?.let { ",\"displayName\":\"$it\"" } ?: ""}}"""

    private suspend fun Http.create(installation: String = "pc-install-0001", address: String = pcAddress): PairingCreated =
        call(HttpMethod.Post, "/pairings", pc(installation), idem = null, extra = mapOf("X-Forwarded-For" to address)).expect(Created).decode()

    private suspend fun Http.status(p: PairingCreated, seen: PairingState? = null, wait: Int = 0, secret: String? = p.pollSecret): Res =
        call(HttpMethod.Get, "/pairings/${p.pairingId}?wait=$wait${seen?.let { "&seen=$it" } ?: ""}", extra = secret?.let { mapOf("Authorization" to "Pairing $it") }.orEmpty())

    private suspend fun Http.complete(p: PairingCreated, secret: String? = p.pollSecret): Res =
        call(HttpMethod.Post, "/pairings/${p.pairingId}/complete", "", idem = null, extra = secret?.let { mapOf("Authorization" to "Pairing $it") }.orEmpty())

    private suspend fun Actor.preview(p: PairingCreated, address: String = pcAddress): Res =
        call(HttpMethod.Post, "/pairings/preview", """{"qrToken":"${p.qrToken}"}""", idem = null, extra = mapOf("X-Forwarded-For" to address))

    private suspend fun Actor.approve(p: PairingCreated, code: String = p.code, alarm: Boolean = true, idem: String = newKey()): Res =
        post("/pairings/approve", """{"qrToken":"${p.qrToken}","code":"$code","alarmEnabled":$alarm}""", idem)

    private fun wrong(code: String) = ((code.toInt() + 1) % 100).toString().padStart(2, '0')

    private fun TestEnv.count(sql: String, vararg args: Any?) = db.blockingTx { sqlQuery(sql, *args) { it.getInt(1) } }.single()

    @Test fun pcSignsInThroughThePhone() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val p = create()
            assertTrue(PairingLink.isToken(p.qrToken) && PairingLink.isToken(p.pollSecret), "256-bit tokens")
            assertNotEquals(p.qrToken, p.pollSecret)
            assertEquals(p.qrToken, PairingLink.tokenOf(PairingLink.url(p.qrToken)))
            assertEquals(env.clock.now() + 2.minutes, p.expiresAt)
            assertEquals(PairingState.PENDING, status(p).expect(OK).decode<PairingStatus>().status)

            // The PC waits; the phone's scan wakes it at once (not after the 5 s wait).
            val (preview, woke) = coroutineScope {
                val waiting = async { val started = TimeSource.Monotonic.markNow(); status(p, wait = 5).expect(OK).decode<PairingStatus>() to started.elapsedNow() }
                delay(300)
                val preview = ann.preview(p).expect(OK).decode<PairingPreview>()
                preview to waiting.await()
            }
            assertEquals(PairingState.SCANNED, woke.first.status)
            assertTrue(woke.second < 4.seconds, "woken by the scan, ${woke.second}")
            assertEquals(Platform.DESKTOP, preview.platform)
            assertEquals("ann-desktop", preview.displayName); assertEquals("Ubuntu 24.04 LTS", preview.osVersion)
            assertTrue(preview.sameNetwork, "same public address")
            assertEquals(3, preview.codeChoices.toSet().size); assertTrue(p.code in preview.codeChoices)
            assertFalse(preview.toString().contains(pcAddress))
            // The same three codes every time.
            assertEquals(preview.codeChoices, ann.preview(p).expect(OK).decode<PairingPreview>().codeChoices)
            // Already SCANNED: a poll that has not seen it yet answers at once.
            assertEquals(PairingState.SCANNED, status(p, seen = PairingState.PENDING, wait = 5).expect(OK).decode<PairingStatus>().status)

            complete(p).expect(Conflict, "PAIRING_NOT_APPROVED")
            ann.approve(p).expect(OK).decode<PairingStatus>().also { assertEquals(PairingState.APPROVED, it.status) }
            assertEquals(PairingState.APPROVED, status(p, seen = PairingState.SCANNED).expect(OK).decode<PairingStatus>().status)

            val login = complete(p).expect(Created).decode<DeviceLoginResponse>()
            assertEquals(ann.userId, login.session.userId)
            assertEquals(Platform.DESKTOP, login.device.platform); assertTrue(login.device.alarmEnabled)
            assertEquals("ann-desktop", login.device.displayName); assertEquals(listOf("bestEffort"), login.device.capabilities)
            val desktop = Actor(this, "ann", login.session.userId, login.device.deviceId, token = login.session.sessionToken)
            val devices = desktop.get("/devices").expect(OK).decode<DeviceList>()
            assertTrue(devices.devices.single { it.current }.platform == Platform.DESKTOP)
            assertEquals(2, devices.activeAlarmDevices)

            // Used once.
            complete(p).expect(Gone, "PAIRING_EXPIRED")
            status(p).expect(Gone, "PAIRING_EXPIRED")
            ann.preview(p).expect(Gone, "PAIRING_EXPIRED")
            ann.approve(p).expect(Gone, "PAIRING_EXPIRED")

            val audits = env.db.blockingTx { sqlQuery("SELECT action, result FROM audit_events ORDER BY id") { "${it.getString(1)}:${it.getString(2)}" } }
                .dropWhile { !it.startsWith("PAIRING_") } // the phone's own enrolment and sign-in
            assertTrue(audits[0].matches(Regex("PAIRING_CREATE:[0-9a-f]{24}")), "the address as its keyed reference: ${audits[0]}")
            assertEquals(listOf("PAIRING_PREVIEW:SAME_NETWORK", "PAIRING_APPROVE:ALARM_ON", "DEVICE_LOGIN:CREATED", "PAIRING_COMPLETE:ALARM_ON"), audits.drop(1))
            // No secret in any stored row: the pairing keeps hashes only.
            val stored = env.db.blockingTx { sqlQuery("SELECT row_to_json(p)::text FROM device_pairings p") { it.getString(1) } }.single()
            assertFalse(p.qrToken in stored || p.pollSecret in stored || login.session.sessionToken in stored || pcAddress in stored, stored)
            assertEquals(0, env.count("SELECT count(*) FROM audit_events WHERE result LIKE ? OR target_ref LIKE ?", "%$pcAddress%", "%$pcAddress%"))
        }
    }

    @Test fun aQrAloneGivesNothing() = TestEnv().use { env ->
        env.http {
            val ann = user("ann"); val eve = user("eve")
            val p = create()
            // Without the PC's own secret nothing about the pairing is readable or usable.
            status(p, secret = null).expect(Unauthorized, "PAIRING_UNAUTHORIZED")
            status(p, secret = p.qrToken).expect(Unauthorized, "PAIRING_UNAUTHORIZED")
            complete(p, secret = p.qrToken).expect(Unauthorized, "PAIRING_UNAUTHORIZED")
            call(HttpMethod.Post, "/pairings/${p.pairingId}/cancel", "", idem = null, extra = mapOf("Authorization" to "Pairing ${p.qrToken}"))
                .expect(Unauthorized, "PAIRING_UNAUTHORIZED")
            // Scanning needs a phone session.
            call(HttpMethod.Post, "/pairings/preview", """{"qrToken":"${p.qrToken}"}""", idem = null).expect(Unauthorized)
            // The first account to scan binds it: another one can neither read nor approve it.
            ann.preview(p).expect(OK)
            eve.preview(p).expect(Conflict, "PAIRING_IN_USE")
            eve.approve(p).expect(Conflict, "PAIRING_IN_USE")
            eve.post("/pairings/${p.pairingId}/cancel", "").expect(NotFound, "PAIRING_NOT_FOUND")
            ann.approve(p).expect(OK)
            eve.approve(p).expect(Conflict, "PAIRING_IN_USE")
            // The session goes to the approving account only.
            assertEquals(ann.userId, complete(p).expect(Created).decode<DeviceLoginResponse>().session.userId)
            // Unknown and malformed tokens.
            ann.call(HttpMethod.Post, "/pairings/preview", """{"qrToken":"${"A".repeat(43)}"}""", idem = null).expect(NotFound, "PAIRING_NOT_FOUND")
            ann.call(HttpMethod.Post, "/pairings/preview", """{"qrToken":"short"}""", idem = null).expect(NotFound, "PAIRING_NOT_FOUND")
            call(HttpMethod.Get, "/pairings/${java.util.UUID.randomUUID()}", extra = mapOf("Authorization" to "Pairing ${p.pollSecret}")).expect(NotFound)
        }
    }

    @Test fun approversAreAndroidSessionsOnly() = TestEnv().use { env ->
        env.http {
            user("ann")
            val web = web("ann")
            val desktop = login("ann", installation = "pc-install-other", platform = "DESKTOP")
            val p = create()
            web.preview(p).expect(Forbidden, "PAIRING_APPROVER_UNSUPPORTED")
            web.approve(p).expect(Forbidden, "PAIRING_APPROVER_UNSUPPORTED")
            desktop.preview(p).expect(Forbidden, "PAIRING_APPROVER_UNSUPPORTED")
            desktop.approve(p).expect(Forbidden, "PAIRING_APPROVER_UNSUPPORTED")
            assertEquals(PairingState.PENDING, status(p).expect(OK).decode<PairingStatus>().status)
            // Only a PC asks: other platforms are refused at creation.
            call(HttpMethod.Post, "/pairings", pc().replace("DESKTOP", "ANDROID"), idem = null).expect(BadRequest, "PAIRING_PLATFORM_UNSUPPORTED")
            call(HttpMethod.Post, "/pairings", pc().replace("DESKTOP", "WEB"), idem = null).expect(BadRequest, "PAIRING_PLATFORM_UNSUPPORTED")
            call(HttpMethod.Post, "/pairings", pc().replace("\"platform\":\"DESKTOP\",", "\"idToken\":\"dev:ann\","), idem = null).expect(BadRequest)
            call(HttpMethod.Post, "/pairings", pc(installation = "bad id"), idem = null).expect(BadRequest, "INVALID_INSTALLATION_ID")
            // A name the G3 rule refuses is dropped, not a failure.
            val unnamed = call(HttpMethod.Post, "/pairings", pc(installation = "pc-install-0002", name = "a\\u202Eb"), idem = null).expect(Created).decode<PairingCreated>()
            val phone = login("ann")
            assertNull(phone.preview(unnamed).expect(OK).decode<PairingPreview>().displayName)
        }
    }

    @Test fun aWrongCodeEndsThePairing() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val p = create()
            ann.approve(p).expect(Conflict, "PAIRING_NOT_SCANNED")
            ann.preview(p).expect(OK)
            val key = newKey()
            ann.approve(p, code = wrong(p.code), idem = key).expect(UnprocessableEntity, "PAIRING_CODE_MISMATCH")
            // Committed: the same key replays it, the PC sees REJECTED, the right code is too late.
            ann.approve(p, code = wrong(p.code), idem = key).expect(UnprocessableEntity, "PAIRING_CODE_MISMATCH")
            assertEquals(PairingState.REJECTED, status(p).expect(OK).decode<PairingStatus>().status)
            ann.approve(p).expect(Gone, "PAIRING_EXPIRED")
            complete(p).expect(Gone, "PAIRING_EXPIRED")
            assertEquals(1, env.count("SELECT count(*) FROM audit_events WHERE action = 'PAIRING_REJECT' AND result = 'CODE_MISMATCH'"))
        }
    }

    @Test fun twoMinutesThenGone() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val p = create()
            ann.preview(p).expect(OK)
            ann.approve(p).expect(OK)
            env.clock.advance(2.minutes)
            status(p).expect(Gone, "PAIRING_EXPIRED")
            complete(p).expect(Gone, "PAIRING_EXPIRED")
            ann.preview(p).expect(Gone, "PAIRING_EXPIRED")
            ann.approve(p).expect(Gone, "PAIRING_EXPIRED")
            val q = create(installation = "pc-install-0002")
            env.clock.advance(3.minutes)
            Housekeeping(env.app, env.api.rights, null).runOnce()
            assertEquals(listOf("APPROVED", "PENDING"),
                env.db.blockingTx { sqlQuery("SELECT result FROM audit_events WHERE action = 'PAIRING_EXPIRE' ORDER BY result") { it.getString(1) } })
            assertEquals(2, env.count("SELECT count(*) FROM device_pairings WHERE status = 'EXPIRED'"))
            status(q).expect(Gone, "PAIRING_EXPIRED")
            // Kept a day after it was made, then deleted.
            env.clock.advance(24.hours)
            Housekeeping(env.app, env.api.rights, null).runOnce()
            assertEquals(0, env.count("SELECT count(*) FROM device_pairings"))
            status(q).expect(NotFound)
        }
    }

    @Test fun cancelledByEitherSide() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val p = create()
            call(HttpMethod.Post, "/pairings/${p.pairingId}/cancel", "", idem = null, extra = mapOf("Authorization" to "Pairing ${p.pollSecret}")).expect(NoContent)
            assertEquals(PairingState.REJECTED, status(p).expect(OK).decode<PairingStatus>().status)
            ann.preview(p).expect(Gone, "PAIRING_EXPIRED")

            val q = create(installation = "pc-install-0002")
            val preview = ann.preview(q).expect(OK).decode<PairingPreview>()
            // The phone rejects with its session (idempotent).
            ann.post("/pairings/${preview.pairingId}/cancel", "").expect(NoContent)
            ann.post("/pairings/${preview.pairingId}/cancel", "").expect(NoContent)
            assertEquals(PairingState.REJECTED, status(q).expect(OK).decode<PairingStatus>().status)
            complete(q).expect(Gone, "PAIRING_EXPIRED")
            assertEquals(listOf("BY_APPROVER", "BY_REQUESTER"),
                env.db.blockingTx { sqlQuery("SELECT result FROM audit_events WHERE action = 'PAIRING_REJECT' ORDER BY result") { it.getString(1) } })

            // A used pairing cannot be cancelled any more.
            val r = create(installation = "pc-install-0003")
            ann.preview(r).expect(OK); ann.approve(r).expect(OK); complete(r).expect(Created)
            call(HttpMethod.Post, "/pairings/${r.pairingId}/cancel", "", idem = null, extra = mapOf("Authorization" to "Pairing ${r.pollSecret}")).expect(Gone)
        }
    }

    @Test fun thePlanLimitAndSigningInWithoutAlarms() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            login("ann", installation = "install-ann-2"); login("ann", installation = "install-ann-3")
            val p = create()
            ann.preview(p).expect(OK)
            // Three receive (FREE): receiving on is refused and nothing changes; the phone offers to sign in without alarms.
            ann.approve(p, alarm = true).expect(UnprocessableEntity, "DEVICE_LIMIT_EXCEEDED")
            assertEquals(PairingState.SCANNED, status(p, seen = PairingState.PENDING).expect(OK).decode<PairingStatus>().status)
            ann.approve(p, alarm = false).expect(OK)
            val login = complete(p).expect(Created).decode<DeviceLoginResponse>()
            assertFalse(login.device.alarmEnabled)
            assertEquals(1, env.count("SELECT count(*) FROM audit_events WHERE action = 'PAIRING_COMPLETE' AND result = 'ALARM_OFF'"))
        }
    }

    @Test fun aSlotTakenAfterTheApprovalSignsInWithoutAlarms() = TestEnv().use { env ->
        env.http {
            val ann = user("ann"); login("ann", installation = "install-ann-2")
            val p = create()
            ann.preview(p).expect(OK); ann.approve(p, alarm = true).expect(OK)
            login("ann", installation = "install-ann-3")
            // The approval is not thrown away by the race: signed in, not receiving.
            assertFalse(complete(p).expect(Created).decode<DeviceLoginResponse>().device.alarmEnabled)
        }
    }

    @Test fun theSamePcPairedAgainIsTheSameDevice() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val first = create().also { ann.preview(it).expect(OK); ann.approve(it).expect(OK) }.let { complete(it).expect(Created).decode<DeviceLoginResponse>() }
            val second = create().also { ann.preview(it).expect(OK); ann.approve(it, alarm = false).expect(OK) }.let { complete(it).expect(Created).decode<DeviceLoginResponse>() }
            assertEquals(first.device.deviceId, second.device.deviceId)
            assertEquals(first.session.sessionEpoch + 1, second.session.sessionEpoch)
            assertFalse(second.device.alarmEnabled, "the phone's choice")
            Actor(this, "ann", ann.userId, first.device.deviceId, token = first.session.sessionToken).get("/devices").expect(Unauthorized)
            // An installation ID the account already has on another platform.
            val q = create(installation = "install-ann-1")
            ann.preview(q).expect(OK)
            ann.approve(q).expect(Conflict, "PLATFORM_MISMATCH")
            // Also without alarms (Q1 review 6): no approval stands that the completion would refuse.
            ann.approve(q, alarm = false).expect(Conflict, "PLATFORM_MISMATCH")
            complete(q).expect(Conflict, "PAIRING_NOT_APPROVED")
        }
    }

    @Test fun theApprovalNeedsTheApprovingSessionAlive() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val p = create()
            ann.preview(p).expect(OK); ann.approve(p).expect(OK)
            ann.post("/sessions/revoke", """{"scope":"CURRENT"}""").expect(NoContent)
            complete(p).expect(Gone, "PAIRING_EXPIRED")
        }
    }

    @Test fun concurrentCompletionsSignInOnce() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val p = create()
            ann.preview(p).expect(OK); ann.approve(p).expect(OK)
            val results = coroutineScope { (1..4).map { async { complete(p) } }.awaitAll() }
            assertEquals(1, results.count { it.status == Created }, "$results")
            assertTrue(results.filter { it.status != Created }.all { it.status == Gone }, "$results")
            assertEquals(1, env.count("SELECT count(*) FROM sessions s JOIN devices d ON d.id = s.device_id WHERE d.platform = 'DESKTOP'"))
            // Concurrent approvals of one scan: one approval.
            val q = create(installation = "pc-install-0002")
            ann.preview(q).expect(OK)
            val approvals = coroutineScope { (1..3).map { async { ann.approve(q) } }.awaitAll() }
            assertTrue(approvals.all { it.status == OK }, "$approvals")
            assertEquals(2, env.count("SELECT count(*) FROM audit_events WHERE action = 'PAIRING_APPROVE'"), "one for each pairing")
        }
    }

    @Test fun requestLimits() = TestEnv().use { env ->
        env.http {
            // At most three open pairings per address; others still can.
            suspend fun attempt() = call(HttpMethod.Post, "/pairings", pc(), idem = null, extra = mapOf("X-Forwarded-For" to pcAddress)).status
            assertEquals(listOf(Created, Created, Created, TooManyRequests), (1..4).map { attempt() })
            create(address = "198.51.100.20")
            // Ten per address per 10 minutes, open or not (the refused one counts too).
            env.clock.advance(2.minutes)
            assertEquals(listOf(Created, Created, Created), (1..3).map { attempt() })
            env.clock.advance(2.minutes)
            assertEquals(listOf(Created, Created, Created), (1..3).map { attempt() })
            env.clock.advance(2.minutes)
            assertEquals(TooManyRequests, attempt())
            env.clock.advance(5.minutes)
            assertEquals(Created, attempt())

            // Per network (Q1 review 4): a host rotating its IPv6 addresses within its /64 is one requester.
            val v6 = (1..11).map { i -> call(HttpMethod.Post, "/pairings", pc(installation = "pc-install-v6$i"), idem = null, extra = mapOf("X-Forwarded-For" to "2001:db8:7:7::$i")).status }
            assertEquals(listOf(Created, Created, Created), v6.take(3)); assertTrue(v6.drop(3).all { it == TooManyRequests }, "open pairings per /64: $v6")
            env.clock.advance(11.minutes)

            // Ten previews/approvals per approving account per 10 minutes.
            val ann = user("ann")
            val p = create(address = "198.51.100.21")
            val previews = (1..11).map { ann.preview(p).status }
            assertEquals(10, previews.count { it == OK }); assertEquals(TooManyRequests, previews.last())
        }
    }

    /** Q1 review 4: the PC's calls without a session are counted per network before any database read (unknown IDs too). */
    @Test fun pcCallsWithoutASessionAreLimitedPerNetwork() = TestEnv().use { env ->
        env.http {
            val addr = mapOf("X-Forwarded-For" to "203.0.113.99", "Authorization" to "Pairing ${"S".repeat(43)}")
            val statuses = (1..PairingPolicy.PC_CALLS_PER_NETWORK).map { call(HttpMethod.Get, "/pairings/${java.util.UUID.randomUUID()}", extra = addr).status }
            assertTrue(statuses.all { it == NotFound }, "${statuses.toSet()}")
            call(HttpMethod.Get, "/pairings/${java.util.UUID.randomUUID()}", extra = addr).expect(TooManyRequests)
            call(HttpMethod.Post, "/pairings/${java.util.UUID.randomUUID()}/complete", "", idem = null, extra = addr).expect(TooManyRequests)
            call(HttpMethod.Post, "/pairings/${java.util.UUID.randomUUID()}/cancel", "", idem = null, extra = addr).expect(TooManyRequests)
            // Another network is not affected.
            call(HttpMethod.Get, "/pairings/${java.util.UUID.randomUUID()}", extra = addr + ("X-Forwarded-For" to "198.51.100.99")).expect(NotFound)
        }
    }

    /** Q1 review 2: one pairing holds at most two waits; an ended state or one the PC has not seen answers without waiting. */
    @Test fun onePairingCannotHoldTheWaits() = TestEnv().use { env ->
        env.http {
            val p = create()
            val timed = coroutineScope {
                val waits = (1..2).map { async { val t = TimeSource.Monotonic.markNow(); status(p, wait = 3).expect(OK); t.elapsedNow() } }
                delay(400)
                val third = TimeSource.Monotonic.markNow().let { t -> status(p, wait = 3).expect(OK); t.elapsedNow() }
                waits.awaitAll() + third
            }
            assertTrue(timed[0] >= 2.seconds && timed[1] >= 2.seconds, "the first two wait: $timed")
            assertTrue(timed[2] < 2.seconds, "the third answers at once: $timed")
            call(HttpMethod.Post, "/pairings/${p.pairingId}/cancel", "", idem = null, extra = mapOf("Authorization" to "Pairing ${p.pollSecret}")).expect(NoContent)
            val t = TimeSource.Monotonic.markNow()
            assertEquals(PairingState.REJECTED, status(p, seen = PairingState.REJECTED, wait = 5).expect(OK).decode<PairingStatus>().status)
            assertTrue(t.elapsedNow() < 2.seconds, "an ended pairing is answered without waiting")
        }
    }

    /** Q1 review 5: per-pairing and per-network limiter keys go once their window has passed. */
    @Test fun limiterKeysArePruned() = TestEnv().use { env ->
        env.http {
            val p = create()
            status(p).expect(OK)
            assertTrue(env.app.limiter.keys >= 3, "create, PC calls, polls")
            env.clock.advance(25.hours)
            Housekeeping(env.app, env.api.rights, null).runOnce()
            assertEquals(0, env.app.limiter.keys)
        }
    }

    @Test fun networkComparison() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            assertFalse(ann.preview(create(installation = "pc-install-0001"), address = "198.51.100.7").expect(OK).decode<PairingPreview>().sameNetwork)
            // IPv6: the same /64 is the same network, whatever the device's own address in it.
            val v6 = create(installation = "pc-install-0002", address = "2001:db8:aa:bb::10")
            assertTrue(ann.preview(v6, address = "2001:db8:aa:bb:1234:5678:9abc:def0").expect(OK).decode<PairingPreview>().sameNetwork)
            val other = create(installation = "pc-install-0003", address = "2001:db8:aa:cc::10")
            assertFalse(ann.preview(other, address = "2001:db8:aa:bb::10").expect(OK).decode<PairingPreview>().sameNetwork)
            assertEquals(1, env.count("SELECT count(*) FROM audit_events WHERE action = 'PAIRING_PREVIEW' AND result = 'SAME_NETWORK'"))
        }
        assertEquals("203.0.113.10", networkOf("203.0.113.10"))
        assertEquals("203.0.113.10", networkOf("::ffff:203.0.113.10"))
        assertEquals(networkOf("2001:db8:aa:bb::1"), networkOf("[2001:db8:aa:bb:ffff::2%eth0]"))
        assertNotEquals(networkOf("2001:db8:aa:bb::1"), networkOf("2001:db8:aa:bc::1"))
        assertEquals("localhost", networkOf("localhost"))
    }

    @Test fun desktopSessionRefresh() = TestEnv().use { env ->
        env.http {
            user("ann")
            val pc = login("ann", installation = "pc-install-0001", platform = "DESKTOP")
            env.clock.advance(30.hours)
            val key = newKey()
            val refresh = pc.post("/sessions/refresh", "", idem = key).expect(OK)
            val grant = refresh.decode<SessionGrant>()
            assertNotEquals(pc.token, grant.sessionToken)
            assertEquals(pc.deviceId, grant.deviceId); assertEquals(env.clock.now() + (90 * 24).hours, grant.expiresAt)
            val renewed = Actor(this, "ann", pc.userId, pc.deviceId, token = grant.sessionToken)
            renewed.get("/devices").expect(OK)
            // The old token ends at once — renewable 401, never SESSION_REVOKED (that would end the account).
            pc.get("/devices").expect(Unauthorized, "UNAUTHENTICATED")
            // A lost answer: the same request with the old token replays it, nothing new is minted.
            val replay = pc.post("/sessions/refresh", "", idem = key).expect(OK)
            assertEquals("true", replay.headers["Idempotency-Replayed"])
            assertEquals(grant.sessionToken, replay.decode<SessionGrant>().sessionToken)
            pc.post("/sessions/refresh", "", idem = newKey()).expect(Unauthorized)
            // Q1 review 3: never an action receipt (30 days); kept sealed on the old row only, and only for the window.
            assertEquals(0, env.count("SELECT count(*) FROM action_receipts"))
            val sealed = env.db.blockingTx { sqlQuery("SELECT rotated_grant FROM sessions WHERE rotated_grant IS NOT NULL") { it.getBytes(1) } }
            assertEquals(1, sealed.size); assertFalse(grant.sessionToken in String(sealed.single(), Charsets.ISO_8859_1))
            env.clock.advance(3.minutes)
            Housekeeping(env.app, env.api.rights, null).runOnce()
            assertEquals(0, env.count("SELECT count(*) FROM sessions WHERE rotated_grant IS NOT NULL"), "cleared after the window")
            pc.post("/sessions/refresh", "", idem = key).expect(Unauthorized)
            renewed.get("/devices").expect(OK)
            assertEquals(1, env.count("SELECT count(*) FROM sessions WHERE revoked_at IS NULL AND device_id = ?::uuid", pc.deviceId))
            renewed.post("/sessions/refresh", "", idem = null).expect(io.ktor.http.HttpStatusCode.BadRequest, "IDEMPOTENCY_KEY_REQUIRED")

            // Android signs in again with Google instead; a removed PC cannot refresh.
            val phone = login("ann")
            phone.post("/sessions/refresh", "").expect(Forbidden, "SESSION_REFRESH_UNSUPPORTED")
            phone.delete("/devices/${pc.deviceId}").expect(NoContent)
            renewed.post("/sessions/refresh", "").expect(Unauthorized, "SESSION_REVOKED")
            call(HttpMethod.Post, "/sessions/refresh", "").expect(Unauthorized)
        }
    }

    /**
     * Q3 review 3: a stream on a token the refresh traded ends without session-revoked (that would end the account on the PC):
     * the app reconnects with the new token.
     */
    @Test fun aRefreshedTokensStreamEndsWithoutSessionRevoked() = TestEnv().use { env ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            Listener(env.config.jdbcUrl, env.config.dbUser, env.config.dbPassword, {}, env.app.hub).start(scope)
            env.http {
                delay(500)
                user("ann")
                val pc = login("ann", installation = "pc-install-0001", platform = "DESKTOP")
                val lines = Channel<String>(Channel.UNLIMITED)
                scope.launch {
                    client.prepareGet("/api/v1/events") { header("Authorization", "Bearer ${pc.token}") }.execute { r ->
                        val ch = r.bodyAsChannel()
                        while (true) { val line = ch.readUTF8Line() ?: break; lines.send(line) }
                        lines.send("<closed>")
                    }
                }
                withTimeout(5.seconds) { while (lines.receive() != "retry: 15000") Unit }
                val grant = pc.post("/sessions/refresh", "", idem = newKey()).expect(OK).decode<SessionGrant>()
                // Something of the account wakes the stream: it checks its session again and ends.
                Actor(this, "ann", pc.userId, pc.deviceId, token = grant.sessionToken)
                    .post("/alarms", """{"scope":"PERSONAL","title":"Wake","schedule":$DAILY_0700}""").expect(Created)
                val seen = mutableListOf<String>()
                withTimeout(25.seconds) { while (true) { val line = lines.receive(); seen += line; if (line == "<closed>") break } }
                assertFalse("event: session-revoked" in seen, "$seen")
            }
        } finally { scope.cancel() }
    }

    /**
     * Q1 review 1: a replay is this very session's and key's — another PC of the account using the same key gets its own rotation,
     * each old token replays only its own answer, and a live token reusing a past key rotates instead of replaying.
     */
    @Test fun aRefreshReplayIsBoundToItsSession() = TestEnv().use { env ->
        env.http {
            user("ann")
            val a = login("ann", installation = "pc-install-000a", platform = "DESKTOP")
            val b = login("ann", installation = "pc-install-000b", platform = "DESKTOP")
            val key = newKey()
            val ga = a.post("/sessions/refresh", "", idem = key).expect(OK).decode<SessionGrant>()
            val rb = b.post("/sessions/refresh", "", idem = key).expect(OK)
            assertNull(rb.headers["Idempotency-Replayed"], "B rotates, it does not get A's answer")
            val gb = rb.decode<SessionGrant>()
            assertEquals(b.deviceId, gb.deviceId); assertNotEquals(ga.sessionToken, gb.sessionToken)
            assertEquals(gb.sessionToken, b.post("/sessions/refresh", "", idem = key).expect(OK).decode<SessionGrant>().sessionToken)
            assertEquals(ga.sessionToken, a.post("/sessions/refresh", "", idem = key).expect(OK).decode<SessionGrant>().sessionToken)
            // A's new token with the same (past) key: a fresh rotation.
            val again = Actor(this, "ann", a.userId, a.deviceId, token = ga.sessionToken).post("/sessions/refresh", "", idem = key).expect(OK)
            assertNull(again.headers["Idempotency-Replayed"])
            assertNotEquals(ga.sessionToken, again.decode<SessionGrant>().sessionToken)
        }
    }

    @Test fun refreshIsLimitedPerDevice() = TestEnv().use { env ->
        env.http {
            user("ann")
            var pc = login("ann", installation = "pc-install-0001", platform = "DESKTOP")
            repeat(10) { pc = Actor(this, "ann", pc.userId, pc.deviceId, token = pc.post("/sessions/refresh", "").expect(OK).decode<SessionGrant>().sessionToken) }
            pc.post("/sessions/refresh", "").expect(TooManyRequests)
            pc.get("/devices").expect(OK)
        }
    }
}
