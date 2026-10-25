package app.larmu.server

import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.server.service.PlanTable
import app.larmu.server.worker.Housekeeping
import app.larmu.server.worker.Listener
import app.larmu.shared.protocol.ApiError
import app.larmu.shared.protocol.DeviceDto
import app.larmu.shared.protocol.DeviceList
import app.larmu.shared.protocol.GroupList
import app.larmu.shared.protocol.ReplacedWebSessionDto
import app.larmu.shared.protocol.SessionRevokeReason
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode.Companion.BadRequest
import io.ktor.http.HttpStatusCode.Companion.Created
import io.ktor.http.HttpStatusCode.Companion.Forbidden
import io.ktor.http.HttpStatusCode.Companion.NoContent
import io.ktor.http.HttpStatusCode.Companion.NotFound
import io.ktor.http.HttpStatusCode.Companion.OK
import io.ktor.http.HttpStatusCode.Companion.Unauthorized
import io.ktor.http.HttpStatusCode.Companion.UnprocessableEntity
import io.ktor.utils.io.readUTF8Line
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** S1-d (사용자 결정 2026-10-23, docs/s1-verification.md 14절): limits by plan, web ringing browser registration, web session cap. */
class S1dTest {
    private fun TestEnv.setPlan(userId: String, plan: String) =
        db.blockingTx { sqlUpdate("UPDATE users SET plan = ? WHERE id = ?", plan, UUID.fromString(userId)) }

    private fun TestEnv.count(sql: String, vararg args: Any) = db.blockingTx { sqlQuery(sql, *args) { it.getInt(1) } }.single()

    private suspend fun Actor.ringer(deviceId: String, enabled: Boolean) = put("/devices/$deviceId/ringer", """{"enabled":$enabled}""")

    private fun Res.revoked() = expect(Unauthorized, "SESSION_REVOKED").also {
        assertEquals(SessionRevokeReason.REPLACED_BY_NEW_WEB_SESSION, decode<ApiError>().reason, body)
    }

    @Test fun freeAccountReceivesOnThreeDevices() = TestEnv().use { env ->
        env.http {
            val ann = user("ann", installation = "install-ann-1")
            login("ann", installation = "install-ann-2"); login("ann", installation = "install-ann-3")
            device("ann", installation = "install-ann-4").expect(UnprocessableEntity, "DEVICE_LIMIT_EXCEEDED")
            val list = ann.get("/devices").expect(OK).decode<DeviceList>()
            assertEquals(3, list.activeAlarmDevices); assertEquals(3, list.alarmDeviceLimit)
            assertEquals(1, list.webSessionLimit); assertEquals(1, list.webRingerLimit); assertEquals(0, list.activeWebRingers)
            // A fourth phone signs in without receiving, and cannot switch receiving on while three receive.
            val fourth = login("ann", installation = "install-ann-4", alarmEnabled = false)
            fourth.patch("/devices/${fourth.deviceId}", """{"alarmEnabled":true}""").expect(UnprocessableEntity, "DEVICE_LIMIT_EXCEEDED")
        }
    }

    /** FR-004 자동 축출 없음: devices active before a lower limit keep receiving; only new activations wait for a free slot. */
    @Test fun aLowerLimitKeepsReceivingDevicesAndRefusesNewOnes() = TestEnv().use { env ->
        env.http {
            val ann = user("ann", installation = "install-ann-1")
            env.setPlan(ann.userId, "PAID")
            val phones = listOf(ann) + (2..5).map { login("ann", installation = "install-ann-$it") }
            ann.get("/devices").decode<DeviceList>().let { assertEquals(5 to 5, it.activeAlarmDevices to it.alarmDeviceLimit); assertEquals(3, it.webSessionLimit) }
            env.setPlan(ann.userId, "FREE")
            val list = ann.get("/devices").decode<DeviceList>()
            assertEquals(5 to 3, list.activeAlarmDevices to list.alarmDeviceLimit)
            assertTrue(list.devices.all { it.alarmEnabled })
            // Re-login of a receiving installation keeps it receiving (idempotent); a new one is refused.
            val again = login("ann", installation = "install-ann-2")
            assertTrue(again.get("/devices").decode<DeviceList>().devices.single { it.current }.alarmEnabled)
            device("ann", installation = "install-ann-6").expect(UnprocessableEntity, "DEVICE_LIMIT_EXCEEDED")
            // Switching one off frees nothing while still at or above the limit; below it, one may come back.
            ann.patch("/devices/${phones[4].deviceId}", """{"alarmEnabled":false}""").expect(OK)
            ann.patch("/devices/${phones[4].deviceId}", """{"alarmEnabled":true}""").expect(UnprocessableEntity, "DEVICE_LIMIT_EXCEEDED")
            ann.patch("/devices/${phones[3].deviceId}", """{"alarmEnabled":false}""").expect(OK)
            ann.patch("/devices/${phones[2].deviceId}", """{"alarmEnabled":false}""").expect(OK)
            ann.patch("/devices/${phones[4].deviceId}", """{"alarmEnabled":true}""").expect(OK)
            ann.patch("/devices/${phones[3].deviceId}", """{"alarmEnabled":true}""").expect(UnprocessableEntity, "DEVICE_LIMIT_EXCEEDED")
            assertEquals(3, ann.get("/devices").decode<DeviceList>().activeAlarmDevices)
        }
    }

    @Test fun aNewWebSignInReplacesTheOldSessionAndItsRinging() = TestEnv().use { env ->
        env.http {
            val phone = user("ann")
            val first = web("ann")
            first.patch("/devices/${first.deviceId}", """{"displayName":"Chrome · 집"}""").expect(OK)
            first.ringer(first.deviceId, true).expect(OK).decode<DeviceDto>().let { assertEquals(true, it.ringerEnabled) }
            first.get("/ring-plan").expect(OK)
            assertEquals(1, phone.get("/devices").decode<DeviceList>().activeWebRingers)
            val second = web("ann")
            assertEquals(1, second.webSession!!.replacedWebSessions)
            // S1-d2: the new browser is told what it signed out — own name, last access, that it was ringing; nothing else.
            assertEquals(listOf(ReplacedWebSessionDto("Chrome · 집", env.clock.now(), wasRinging = true)), second.webSession!!.replaced)
            // The replaced tab learns why on its next request, /ring-plan included; its ringing is released with it.
            first.get("/devices").revoked()
            first.get("/ring-plan").revoked()
            first.ringer(first.deviceId, true).revoked()
            assertEquals(0, env.count("SELECT count(*) FROM devices WHERE ringer_enabled_at IS NOT NULL"))
            assertEquals(1, env.count("SELECT count(*) FROM devices WHERE id = ? AND revoked_at IS NOT NULL", UUID.fromString(first.deviceId)))
            assertEquals(1, env.count("SELECT count(*) FROM audit_events WHERE action = 'WEB_SESSION_REPLACED'"))
            val list = phone.get("/devices").decode<DeviceList>()
            assertEquals(listOf(second.deviceId), list.devices.filter { it.platform.name == "WEB" }.map { it.deviceId })
            assertEquals(0, list.activeWebRingers)
            assertEquals(false, list.devices.single { it.deviceId == second.deviceId }.ringerEnabled)
            assertNull(list.devices.single { it.current }.ringerEnabled, "phones carry no ringer flag")
            second.get("/ring-plan").expect(Forbidden, "RINGER_NOT_ENABLED")
            // Signing out says so too (S1-d5); only expiry and a renewal of the same installation stay a reason-less 401.
            second.post("/sessions/revoke", """{"scope":"CURRENT"}""").expect(NoContent)
            second.get("/devices").expect(Unauthorized, "SESSION_REVOKED").also { assertEquals(SessionRevokeReason.SIGNED_OUT, it.decode<ApiError>().reason) }
            assertNull(web("ann").webSession!!.replacedWebSessions, "an ended session is not replaced again")
        }
    }

    /**
     * S1-d3: a browser names its row at sign-in (G3 rule; a name that breaks it is dropped, never a 400). The name reaches the
     * device list, `activeRingers` and `replaced`; a later G3 rename stays on that row and is not carried to the next sign-in.
     */
    @Test fun webSignInNamesTheBrowserRow() = TestEnv(plans = PlanTable(free = PlanTable.FREE.copy(webSessions = 2, webRingers = 1))).use { env ->
        env.http {
            val phone = user("ann")
            suspend fun nameOf(tab: Actor) = phone.get("/devices").decode<DeviceList>().devices.single { it.deviceId == tab.deviceId }.displayName
            val home = web("ann", deviceName = "  Chrome · Windows  "); env.clock.advance(1.seconds)
            assertEquals("Chrome · Windows", nameOf(home))
            home.ringer(home.deviceId, true).expect(OK)
            val office = web("ann", deviceName = "Safari · macOS"); env.clock.advance(1.seconds)
            val refused = office.ringer(office.deviceId, true).expect(UnprocessableEntity, "RINGER_LIMIT_EXCEEDED").decode<ApiError>()
            assertEquals("Chrome · Windows", refused.activeRingers!!.single().displayName)
            home.patch("/devices/${home.deviceId}", """{"displayName":"집 PC"}""").expect(OK)
            // The next sign-in replaces the oldest (home): it is told the renamed name, and does not inherit it.
            val third = web("ann"); env.clock.advance(1.seconds)
            assertEquals(listOf(ReplacedWebSessionDto("집 PC", env.clock.now() - 3.seconds, wasRinging = true)), third.webSession!!.replaced)
            assertNull(nameOf(third))
            assertEquals("Safari · macOS", nameOf(office))
            // Names the G3 rule refuses are dropped; the sign-in still succeeds.
            for (bad in listOf("", "   ", "x".repeat(41), "Chrome\u0007")) {
                val tab = web("ann", deviceName = bad); env.clock.advance(1.seconds)
                assertNull(nameOf(tab), "'$bad'")
            }
            assertEquals("가".repeat(40), nameOf(web("ann", deviceName = "가".repeat(40))))
        }
    }

    /**
     * S1-d3 review: names that could reorder, hide or break where they are shown (bidi controls, zero-width and other Cf, line
     * and paragraph separators, unpaired surrogates) are refused by the one G3 rule — 400 on PATCH, dropped at sign-in. Emoji
     * count as one code point each. A non-string `deviceName` is a malformed body (400); `null` means no name.
     */
    @Test fun deviceNamesRefuseInvisibleAndBidiCharacters() = TestEnv().use { env ->
        env.http {
            val phone = user("ann")
            suspend fun signIn(body: String) = webActor("ann", call(HttpMethod.Post, "/sessions/web", body, origin = WEB_ORIGIN).expect(Created))
            suspend fun nameOf(tab: Actor) = phone.get("/devices").decode<DeviceList>().devices.single { it.deviceId == tab.deviceId }.displayName
            // JSON escapes, decoded by the server (a lone surrogate cannot travel as UTF-8 otherwise).
            val refused = listOf("""evil‮exe.txt""", """a⁦b""", """a​b""", """a‍b""", """a b""", """a b""",
                """a\ud800b""", """a\udc00""", """﻿name""", """a\u0007b""")
            for (name in refused) {
                phone.patch("/devices/${phone.deviceId}", """{"displayName":"$name"}""").expect(BadRequest, "INVALID_DEVICE_NAME")
                assertNull(nameOf(signIn("""{"idToken":"dev:ann","deviceName":"$name"}""")), name)
            }
            // Paired surrogates are fine: 40 emoji are 40 code points (stored), 41 are too long (dropped / 400).
            val emoji = """😀"""
            assertEquals("😀".repeat(40), nameOf(signIn("""{"idToken":"dev:ann","deviceName":"${emoji.repeat(40)}"}""")))
            assertNull(nameOf(signIn("""{"idToken":"dev:ann","deviceName":"${emoji.repeat(41)}"}""")))
            phone.patch("/devices/${phone.deviceId}", """{"displayName":"${emoji.repeat(41)}"}""").expect(BadRequest, "INVALID_DEVICE_NAME")
            phone.patch("/devices/${phone.deviceId}", """{"displayName":"${emoji.repeat(40)}"}""").expect(OK)
            assertEquals("😀".repeat(40), nameOf(phone))
            // Explicit null = no name; a non-string value is a malformed body.
            assertNull(nameOf(signIn("""{"idToken":"dev:ann","deviceName":null}""")))
            for (bad in listOf("5", "true", "{}", "[\"Chrome\"]")) {
                call(HttpMethod.Post, "/sessions/web", """{"idToken":"dev:ann","deviceName":$bad}""", origin = WEB_ORIGIN).expect(BadRequest, "INVALID_REQUEST")
            }
        }
    }

    /** Concurrent sign-ins serialize on the user row: on FREE exactly one web session stays live, every other learns why. */
    @Test fun concurrentWebSignInsLeaveExactlyOneLiveSession() = TestEnv().use { env ->
        env.http {
            user("ann")
            val results = coroutineScope {
                (1..6).map { async(Dispatchers.IO) { call(HttpMethod.Post, "/sessions/web", """{"idToken":"dev:ann"}""", origin = WEB_ORIGIN) } }.awaitAll()
            }
            assertTrue(results.all { it.status == Created }, "$results")
            val tabs = results.map { webActor("ann", it) }
            assertEquals(5, tabs.sumOf { it.webSession!!.replacedWebSessions ?: 0 })
            assertEquals(5, tabs.sumOf { it.webSession!!.replaced?.size ?: 0 })
            val alive = tabs.filter { it.get("/devices").status == OK }
            assertEquals(1, alive.size)
            (tabs - alive.toSet()).forEach { it.get("/devices").revoked() }
            assertEquals(1, env.count("""SELECT count(*) FROM sessions s JOIN devices d ON d.id = s.device_id WHERE d.platform = 'WEB' AND d.revoked_at IS NULL
                AND s.revoked_at IS NULL AND s.expires_at > ?""", env.clock.now()))
            assertEquals(5, env.count("SELECT count(*) FROM audit_events WHERE action = 'WEB_SESSION_REPLACED'"))
        }
    }

    /** Concurrent “이 브라우저에서 울리기” on a PAID table with more sessions than ringers: the ringer cap holds. */
    @Test fun concurrentRingerRequestsKeepThePlanCap() = TestEnv(plans = PlanTable(paid = PlanTable.PAID.copy(webSessions = 6, webRingers = 2))).use { env ->
        env.http {
            val phone = user("ann")
            env.setPlan(phone.userId, "PAID")
            val tabs = (1..6).map { web("ann") }
            val results = coroutineScope {
                tabs.map { tab -> async(Dispatchers.IO) { tab.ringer(tab.deviceId, true) } }.awaitAll()
            }
            assertEquals(2, results.count { it.status == OK }, "$results")
            assertTrue(results.filter { it.status != OK }.all { it.status == UnprocessableEntity && it.code == "RINGER_LIMIT_EXCEEDED" }, "$results")
            assertTrue(results.filter { it.status != OK }.all { it.decode<ApiError>().activeRingers!!.size == 2 }, "$results")
            assertEquals(2 to 2, phone.get("/devices").decode<DeviceList>().let { it.activeWebRingers to it.webRingerLimit })
            assertEquals(2, env.count("SELECT count(*) FROM devices WHERE ringer_enabled_at IS NOT NULL"))
        }
    }

    /** Within a plan of two web sessions, the third sign-in revokes the oldest one only. */
    @Test fun theThirdWebSessionRevokesTheOldest() = TestEnv(plans = PlanTable(free = PlanTable.FREE.copy(webSessions = 2, webRingers = 2))).use { env ->
        env.http {
            user("ann")
            val oldest = web("ann"); env.clock.advance(1.seconds)
            val middle = web("ann"); env.clock.advance(1.seconds)
            assertNull(middle.webSession!!.replacedWebSessions)
            val newest = web("ann")
            assertEquals(1, newest.webSession!!.replacedWebSessions)
            assertEquals(listOf(ReplacedWebSessionDto(null, oldest.webSession!!.expiresAt - 7.days, wasRinging = false)), newest.webSession!!.replaced)
            oldest.get("/devices").revoked()
            middle.get("/devices").expect(OK)
            assertEquals(setOf(middle.deviceId, newest.deviceId),
                newest.get("/devices").decode<DeviceList>().devices.filter { it.platform.name == "WEB" }.map { it.deviceId }.toSet())
        }
    }

    @Test fun oneRingingBrowserAtATimeAndSwitching() = TestEnv(plans = PlanTable(free = PlanTable.FREE.copy(webSessions = 3, webRingers = 1))).use { env ->
        env.http {
            val phone = user("ann"); val bob = user("bob")
            val home = web("ann"); val office = web("ann")
            home.patch("/devices/${home.deviceId}", """{"displayName":"Chrome · 집"}""").expect(OK)
            home.ringer(home.deviceId, true).expect(OK)
            home.ringer(home.deviceId, true).expect(OK) // idempotent
            office.get("/ring-plan").expect(Forbidden, "RINGER_NOT_ENABLED")
            // Second browser: 422 with the browser ringing now (name, last access), so the user can switch.
            val refused = office.ringer(office.deviceId, true).expect(UnprocessableEntity, "RINGER_LIMIT_EXCEEDED").decode<ApiError>()
            val other = refused.activeRingers!!.single()
            assertEquals(home.deviceId, other.deviceId); assertEquals("Chrome · 집", other.displayName); assertEquals(true, other.ringerEnabled)
            assertNotNull(other.lastSeenAt); assertEquals(false, other.current)
            office.ringer(home.deviceId, false).expect(OK).decode<DeviceDto>().let { assertEquals(false, it.ringerEnabled) }
            home.get("/ring-plan").expect(Forbidden, "RINGER_NOT_ENABLED")
            office.ringer(office.deviceId, true).expect(OK)
            office.get("/ring-plan").expect(OK)
            // The app can release a browser, never arm one; a browser arms only itself; phones and other accounts' rows are refused.
            phone.ringer(office.deviceId, true).expect(Forbidden, "RINGER_SELF_ONLY")
            home.ringer(office.deviceId, true).expect(Forbidden, "RINGER_SELF_ONLY")
            phone.ringer(phone.deviceId, false).expect(UnprocessableEntity, "RINGER_WEB_ONLY")
            bob.ringer(office.deviceId, false).expect(NotFound)
            phone.ringer(office.deviceId, false).expect(OK)
            office.get("/ring-plan").expect(Forbidden, "RINGER_NOT_ENABLED")
            assertEquals(0, phone.get("/devices").decode<DeviceList>().activeWebRingers)
            assertEquals(2, env.count("SELECT count(*) FROM audit_events WHERE action = 'WEB_RINGER' AND result = 'OFF'"))
            // A native session's ring plan is unchanged by the registration (its limit is the alarm device count).
            phone.get("/ring-plan").expect(OK)
        }
    }

    @Test fun ringingEndsWithTheSession() = TestEnv(plans = PlanTable(free = PlanTable.FREE.copy(webSessions = 2, webRingers = 2))).use { env ->
        env.http {
            val phone = user("ann")
            val tab = web("ann")
            tab.ringer(tab.deviceId, true).expect(OK)
            // Logout everywhere from the phone: the browser's registration ends with its session.
            phone.post("/sessions/revoke", """{"scope":"ALL"}""").expect(NoContent)
            tab.get("/ring-plan").expect(Unauthorized)
            assertEquals(0, env.count("SELECT count(*) FROM devices WHERE ringer_enabled_at IS NOT NULL"))
            // Expiry: the row stops counting at once, and Housekeeping clears it.
            val again = web("ann")
            again.ringer(again.deviceId, true).expect(OK)
            env.clock.advance(8.days)
            val phoneAgain = login("ann", installation = "install-ann-1")
            assertEquals(0, phoneAgain.get("/devices").decode<DeviceList>().activeWebRingers)
            Housekeeping(env.app, env.api.rights, null).runOnce()
            assertEquals(0, env.count("SELECT count(*) FROM devices WHERE ringer_enabled_at IS NOT NULL"))
            val fresh = web("ann")
            assertNull(fresh.webSession!!.replacedWebSessions, "expired sessions are not counted")
            fresh.ringer(fresh.deviceId, true).expect(OK)
        }
    }

    @Test fun planChangeChangesTheWebLimits() = TestEnv().use { env ->
        env.http {
            val phone = user("ann")
            env.setPlan(phone.userId, "PAID")
            val tabs = (1..3).map { web("ann").also { env.clock.advance(1.seconds) } }
            tabs.forEach { it.ringer(it.deviceId, true).expect(OK) }
            assertEquals(3 to 3, phone.get("/devices").decode<DeviceList>().let { it.activeWebRingers to it.webRingerLimit })
            env.setPlan(phone.userId, "FREE")
            // Back on FREE: the next sign-in keeps only itself; every older browser learns why.
            val only = web("ann")
            assertEquals(3, only.webSession!!.replacedWebSessions)
            assertTrue(only.webSession!!.replaced!!.let { r -> r.size == 3 && r.all { it.wasRinging } }, "${only.webSession}")
            tabs.forEach { it.get("/ring-plan").revoked() }
            assertEquals(1 to 0, phone.get("/devices").decode<DeviceList>().let { l -> l.devices.count { it.platform.name == "WEB" } to l.activeWebRingers })
        }
    }

    /** Groups, members and alarms sit in the same plan structure; group-level limits follow the current Owner's plan. */
    @Test fun groupAndAlarmLimitsComeFromThePlan() = TestEnv(plans = PlanTable(
        free = PlanTable.FREE.copy(groupsPerUser = 1, membersPerGroup = 2, activeAlarmsPerGroup = 1, personalAlarms = 1),
        paid = PlanTable.FREE.copy(groupsPerUser = 2, membersPerGroup = 3, activeAlarmsPerGroup = 2, personalAlarms = 2),
    )).use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob"); val cat = user("cat")
            val g = owner.createGroup()
            assertEquals(1, owner.get("/groups").decode<GroupList>().groupLimit)
            owner.post("/groups", """{"name":"Second"}""").expect(UnprocessableEntity, "GROUP_LIMIT_EXCEEDED")
            val token = owner.invite(g, uses = 2)
            bob.join(token).expect(OK)
            cat.join(token).expect(UnprocessableEntity, "GROUP_FULL")
            owner.groupAlarm(g)
            owner.post("/alarms", """{"scope":"GROUP","groupId":"$g","title":"Two","schedule":$DAILY_0700}""").expect(UnprocessableEntity, "GROUP_ALARM_LIMIT_EXCEEDED")
            owner.personalAlarm()
            owner.post("/alarms", """{"scope":"PERSONAL","title":"Two","schedule":$DAILY_0700}""").expect(UnprocessableEntity, "ALARM_LIMIT_EXCEEDED")
            // The Owner's plan lifts the group's limits; Bob's FREE plan does not matter for this group.
            env.setPlan(owner.userId, "PAID")
            cat.join(token).expect(OK)
            bob.post("/alarms", """{"scope":"PERSONAL","title":"Bob","schedule":$DAILY_0700}""").expect(Created)
            owner.patch("/groups/$g/members/${bob.userId}", """{"role":"ADMIN"}""").expect(OK)
            bob.post("/alarms", """{"scope":"GROUP","groupId":"$g","title":"Two","schedule":$DAILY_0700}""").expect(Created)
            assertEquals(2, owner.get("/groups").decode<GroupList>().groupLimit)
            owner.post("/alarms", """{"scope":"PERSONAL","title":"Two","schedule":$DAILY_0700}""").expect(Created)
        }
    }

    /** SSE: the replaced browser's open stream ends with the reason. */
    @Test fun aReplacedBrowsersStreamEndsWithTheReason() = TestEnv().use { env ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            Listener(env.config.jdbcUrl, env.config.dbUser, env.config.dbPassword, {}, env.app.hub).start(scope)
            env.http {
                delay(500.milliseconds)
                user("ann")
                val tab = web("ann")
                val lines = Channel<String>(Channel.UNLIMITED)
                scope.launch {
                    client.prepareGet("/api/v1/events") { header("Cookie", "la_session=${tab.cookie}") }.execute { r ->
                        val ch = r.bodyAsChannel()
                        while (true) { val line = ch.readUTF8Line() ?: break; lines.send(line) }
                        lines.send("<closed>")
                    }
                }
                withTimeout(5.seconds) { while (lines.receive() != "retry: 15000") Unit }
                web("ann")
                val event = withTimeoutOrNull(5.seconds) { while (true) { if (lines.receive() == "event: session-revoked") return@withTimeoutOrNull lines.receive() } ; @Suppress("UNREACHABLE_CODE") null }
                assertEquals("data: {\"reason\":\"${SessionRevokeReason.REPLACED_BY_NEW_WEB_SESSION}\"}", event)
            }
        } finally { scope.cancel() }
    }
}
