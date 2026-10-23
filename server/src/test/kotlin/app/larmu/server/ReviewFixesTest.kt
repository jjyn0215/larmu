package app.larmu.server

import app.larmu.server.auth.FirebaseIdTokenVerifier
import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.server.http.ApiException
import app.larmu.server.push.PushResult
import app.larmu.server.service.PlanTable
import app.larmu.server.worker.Housekeeping
import app.larmu.server.worker.Listener
import app.larmu.shared.domain.Outcome
import app.larmu.shared.domain.RevisionGuard
import app.larmu.shared.protocol.AckStatus
import app.larmu.shared.protocol.DeviceList
import app.larmu.shared.protocol.EnvelopeValidator
import app.larmu.shared.protocol.HistoryPage
import app.larmu.shared.protocol.JobAccepted
import app.larmu.shared.protocol.JobStatus
import app.larmu.shared.protocol.ParticipationChanged
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.ProtocolCodec
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.ReceiverContext
import app.larmu.shared.protocol.SyncPage
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.readUTF8Line
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.Instant
import kotlinx.serialization.json.jsonPrimitive
import org.postgresql.PGConnection

/** Regression tests for the official M3 review (C-1, M-1…M-6, m-1/m-3/m-4/m-5). Each one failed before its fix. */
class ReviewFixesTest {
    private fun TestEnv.exportJournalAndForgetTable() {
        kotlinx.coroutines.runBlocking { Housekeeping(app, api.rights, null).runOnce() }
        // A restore brings back the table as it was; the external JSONL sink is what survives.
        db.blockingTx { sqlUpdate("DELETE FROM revocation_journal") }
    }

    private fun TestEnv.reapply(): Int = db.blockingTx { with(api.rights) { reapply(api.rights.readJournal(journalDir), api.accounts) } }

    private fun TestEnv.membership(group: String, user: String): Pair<Long, Boolean> = db.blockingTx {
        sqlQuery("SELECT membership_epoch, removed_at IS NULL FROM memberships WHERE group_id = ? AND user_id = ?", UUID.fromString(group), UUID.fromString(user)) {
            it.getLong(1) to it.getBoolean(2) }
    }.single()

    // ------------------------------------------------------------------ C-1

    @Test fun c1MembershipReapplyNeverReusesEpochs() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob")
            val g = owner.createGroup()
            bob.join(owner.invite(g)).expect(HttpStatusCode.OK)                       // epoch 1
            bob.delete("/groups/$g/members/me").expect(HttpStatusCode.NoContent)      // → 2 (journal 2)
            bob.join(owner.invite(g)).expect(HttpStatusCode.OK)                       // 3
            bob.delete("/groups/$g/members/me").expect(HttpStatusCode.NoContent)      // → 4 (journal 4)
            env.exportJournalAndForgetTable()
            // Restore to a point where Bob was still in his first period (epoch 1, active).
            env.db.blockingTx { sqlUpdate("UPDATE memberships SET membership_epoch = 1, removed_at = NULL WHERE user_id = ?", UUID.fromString(bob.userId)) }
            env.reapply()
            val (epoch, active) = env.membership(g, bob.userId)
            assertTrue(epoch >= 4 && !active, "reapplied membership must reach the journal's newest epoch: $epoch active=$active")
            assertEquals(0L, env.db.blockingTx { sqlQuery("SELECT count(*) FROM revocation_journal") { it.getLong(1) } }.single(), "reapply never re-journals")
            bob.join(owner.invite(g)).expect(HttpStatusCode.OK)
            val (rejoined, _) = env.membership(g, bob.userId)
            assertTrue(rejoined > 4, "rejoin after restore must use a fresh epoch: $rejoined")
            // Envelopes of the discarded periods are refused by the device validator.
            val closing = bob.get("/sync?cursor=0&limit=100").decode<SyncPage>().events.map { ProtocolCodec.decodeEnvelope(it.toString()) }
            val ctx = ReceiverContext(bob.userId, bob.deviceId, closing.firstOrNull()?.sessionEpoch ?: 1, mapOf(g to rejoined))
            closing.filter { it.groupId == g && (it.membershipEpoch ?: 0) < rejoined }.forEach {
                assertEquals(AckStatus.STALE, EnvelopeValidator.validate(it, ctx, env.clock.now()).ack)
            }
        }
    }

    @Test fun c1MembershipReapplyRecreatesMissingRow() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob")
            val g = owner.createGroup()
            bob.join(owner.invite(g)).expect(HttpStatusCode.OK)                       // first join after T: epoch 1
            bob.delete("/groups/$g/members/me").expect(HttpStatusCode.NoContent)      // → 2 (journal 2)
            env.exportJournalAndForgetTable()
            // Restore to T, before Bob ever joined: no memberships row at all.
            env.db.blockingTx { sqlUpdate("DELETE FROM memberships WHERE user_id = ?", UUID.fromString(bob.userId)) }
            env.reapply()
            assertEquals(2L to false, env.membership(g, bob.userId), "an inactive row at the journal epoch is recreated")
            bob.join(owner.invite(g)).expect(HttpStatusCode.OK)
            assertTrue(env.membership(g, bob.userId).first > 2, "rejoin never reuses epoch 1/2")
            assertEquals(0, env.reapply())
        }
    }

    @Test fun c1MembershipReapplyKeepsALaterPeriod() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob")
            val g = owner.createGroup()
            bob.join(owner.invite(g)); bob.delete("/groups/$g/members/me")          // journal 2
            bob.join(owner.invite(g))                                                 // 3, active, before T
            env.exportJournalAndForgetTable()
            assertEquals(0, env.reapply(), "an older end entry must not close a later period")
            assertEquals(3L to true, env.membership(g, bob.userId))
        }
    }

    @Test fun c1ConsentReapplyUpsertsMissingRowAndRespectsLaterGrant() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob")
            val g = owner.createGroup(); bob.join(owner.invite(g))
            val a = owner.groupAlarm(g)
            bob.participate(a).expect(HttpStatusCode.OK)                              // dismiss epoch 1
            bob.post("/alarms/$a/consents/revoke", """{"type":"DISMISS"}""").expect(HttpStatusCode.OK)  // epoch 2 (journal)
            env.exportJournalAndForgetTable()
            // Restore to before Bob ever had a participation row.
            env.db.blockingTx { sqlUpdate("DELETE FROM participations WHERE user_id = ?", UUID.fromString(bob.userId)) }
            env.reapply()
            val p = ProtocolJson.tolerant.decodeFromString(ParticipationDto.serializer(), bob.get("/alarms/$a").json["participation"].toString())
            assertEquals(false, p.optedIn); assertEquals(false, p.allowRemoteDismiss); assertEquals(2L, p.dismissConsentEpoch)
            bob.participate(a).expect(HttpStatusCode.OK)
            val again = ProtocolJson.tolerant.decodeFromString(ParticipationDto.serializer(), bob.get("/alarms/$a").json["participation"].toString())
            assertTrue(again.dismissConsentEpoch > 2, "re-consent after restore uses a new epoch: $again")
            // A grant newer than the journal entry (restored state already past it) is not revoked.
            assertEquals(0, env.reapply())
            val kept = ProtocolJson.tolerant.decodeFromString(ParticipationDto.serializer(), bob.get("/alarms/$a").json["participation"].toString())
            assertEquals(true, kept.allowRemoteDismiss)
        }
    }

    @Test fun c1DeviceReapplyKeepsALaterLogin() = TestEnv().use { env ->
        env.http {
            val phone = user("bob", installation = "phone-bob-1")
            val tablet = login("bob", installation = "tablet-bob-1")
            phone.delete("/devices/${tablet.deviceId}").expect(HttpStatusCode.NoContent)   // DEVICE_REVOKED (journal)
            val again = login("bob", installation = "tablet-bob-1")                         // later login, before T
            env.exportJournalAndForgetTable()
            env.reapply()
            again.get("/devices").expect(HttpStatusCode.OK)
            assertEquals(0, env.reapply())
        }
    }

    // ------------------------------------------------------------------ M-1 / m-1

    @Test fun m1ForwardedForSpoofingDoesNotBypassRateLimits() = TestEnv().use { env ->
        env.http {
            val statuses = (1..31).map { i ->
                call(HttpMethod.Post, "/account/enroll", """{"idToken":"dev:ann","age16Confirmed":true,"agePolicyVersion":"1","termsVersion":"1","privacyVersion":"1",
                    "displayName":"Ann","uiLanguage":"ko","formatLocale":"ko-KR","displayZoneId":"Asia/Seoul"}""",
                    extra = mapOf("X-Forwarded-For" to "198.51.100.$i, 203.0.113.7")).status
            }
            assertEquals(HttpStatusCode.TooManyRequests, statuses.last(), "a client-chosen first X-Forwarded-For entry must not create new buckets")
        }
    }

    @Test fun m1WebSessionAndCookieWritesRequireOrigin() = TestEnv().use { env ->
        env.http {
            enroll("ann")
            call(HttpMethod.Post, "/sessions/web", """{"idToken":"dev:ann"}""").expect(HttpStatusCode.Forbidden, "ORIGIN_REQUIRED")
            val web = web("ann")
            web.call(HttpMethod.Post, "/groups", """{"name":"G"}""", origin = null).expect(HttpStatusCode.Forbidden, "ORIGIN_REQUIRED")
            web.post("/groups", """{"name":"G"}""").expect(HttpStatusCode.Created)
        }
    }

    // ------------------------------------------------------------------ M-2

    @Test fun m2ReauthWindowIsMeasuredFromAuthTime(): Unit = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val signedIn = env.clock.now().epochSeconds - 6 * 60
            ann.post("/sessions/reauth", """{"idToken":"dev:ann:$signedIn"}""", idem = null).expect(HttpStatusCode.OK)
            ann.get("/account/data").expect(HttpStatusCode.OK)
            env.clock.advance(5.minutes)
            // 11 minutes after the Google sign-in: a refreshed token (same auth_time) cannot extend the window.
            ann.get("/account/data").expect(HttpStatusCode.Unauthorized, "REAUTH_REQUIRED")
            ann.post("/sessions/reauth", """{"idToken":"dev:ann:$signedIn"}""", idem = null).expect(HttpStatusCode.Unauthorized, "REAUTH_STALE")
        }
        // The real verifier uses auth_time only and refuses tokens without it (never iat).
        val now = Instant.parse("2026-10-19T22:00:00Z")
        val identity = FirebaseIdTokenVerifier.identityOf("uid-1", "a@b.c", mapOf("auth_time" to 1_700_000_000L, "iat" to now.epochSeconds,
            "firebase" to mapOf("sign_in_provider" to "google.com")))
        assertEquals(1_700_000_000L, identity.authTime.epochSeconds)
        assertFailsWith<ApiException> { FirebaseIdTokenVerifier.identityOf("uid-1", null, mapOf("iat" to now.epochSeconds)) }
        Unit
    }

    // ------------------------------------------------------------------ M-3

    /** Three browsers at once: a plan above FREE's one web session (S1-d). */
    @Test fun m3DeadWebSessionsAreNotListed() = TestEnv(plans = PlanTable(free = PlanTable.FREE.copy(webSessions = 4, webRingers = 4))).use { env ->
        env.http {
            val phone = user("ann")
            val w1 = web("ann"); web("ann"); val w3 = web("ann")
            w1.post("/sessions/revoke", """{"scope":"CURRENT"}""").expect(HttpStatusCode.NoContent)
            env.clock.advance((8 * 24 * 60).minutes) // w2/w3 cookies expire (7 days); a fresh login is the only live web device
            val w4 = web("ann")
            val phone2 = login("ann")
            val listed = phone2.get("/devices").decode<DeviceList>().devices
            assertEquals(setOf(phone2.deviceId, w4.deviceId), listed.map { it.deviceId }.toSet(), "$listed")
            phone2.post("/sessions/reauth", """{"idToken":"dev:ann"}""", idem = null).expect(HttpStatusCode.OK)
            val data = phone2.get("/account/data").json["devices"].toString()
            assertTrue(w3.deviceId !in data && w1.deviceId !in data && phone.deviceId == phone2.deviceId, data)
        }
    }

    // ------------------------------------------------------------------ M-4

    @Test fun m4BindingChangesAreDeviceScopedAndMonotonic() = TestEnv().use { env ->
        env.http {
            val phone = user("bob", installation = "phone-bob-1")
            env.clock.current = FIRST_PLANNED - 1.minutes
            val a = phone.personalAlarm()
            val tablet = login("bob", installation = "tablet-bob-1")
            val before = phone.get("/alarms/$a").json["participation"]!!.let { ProtocolJson.tolerant.decodeFromString(ParticipationDto.serializer(), it.toString()) }
            env.db.blockingTx { sqlUpdate("UPDATE delivery_outbox SET status = 'sent'") }
            phone.put("/devices/${tablet.deviceId}/alarm-bindings/$a", """{"enabled":false,"baseRevision":"0"}""").expect(HttpStatusCode.OK)
            suspend fun lastChange(actor: Actor) = actor.get("/sync?cursor=0&limit=100").decode<SyncPage>().events
                .last { it["type"]!!.jsonPrimitive.content == "PARTICIPATION_CHANGED" }
                .let { ProtocolCodec.decodeEnvelope(it.toString()) }
            val forTablet = lastChange(tablet)
            val payload = ProtocolCodec.decodePayload(forTablet) as ParticipationChanged
            assertEquals(tablet.deviceId, payload.binding?.deviceId)
            assertEquals(Outcome.APPLIED, RevisionGuard.decide(before.revision, forTablet.aggregateRevision), "a binding change must not look like a duplicate")
            assertNull((ProtocolCodec.decodePayload(lastChange(phone)) as ParticipationChanged).binding, "another device's binding is not projected to the phone")
            val routed = env.db.blockingTx { sqlQuery("SELECT DISTINCT device_id FROM delivery_outbox WHERE status = 'pending'") { it.getString(1) } }
            assertEquals(listOf(tablet.deviceId), routed)
        }
    }

    // ------------------------------------------------------------------ M-5

    private class Stream(val lines: Channel<String>)

    private suspend fun Http.openStream(scope: CoroutineScope, token: String): Stream {
        val lines = Channel<String>(Channel.UNLIMITED)
        scope.launch {
            client.prepareGet("/api/v1/events") { header("Authorization", "Bearer $token") }.execute { r ->
                val ch = r.bodyAsChannel()
                while (true) { val line = ch.readUTF8Line() ?: break; lines.send(line) }
                lines.send("<closed>")
            }
        }
        withTimeout(5.seconds) { while (lines.receive() != "retry: 15000") Unit }
        return Stream(lines)
    }

    private suspend fun Stream.await(predicate: (String) -> Boolean, within: kotlin.time.Duration): String? =
        withTimeoutOrNull(within) { while (true) { val l = lines.receive(); if (predicate(l)) return@withTimeoutOrNull l } ; @Suppress("UNREACHABLE_CODE") null }

    @Test fun m5SseFollowsMembershipAndSessionOnEveryWake() = TestEnv().use { env ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            Listener(env.config.jdbcUrl, env.config.dbUser, env.config.dbPassword, {}, env.app.hub).start(scope)
            env.http {
                delay(500.milliseconds)
                val owner = user("own"); val phone = user("bob", installation = "phone-bob-1"); val tablet = login("bob", installation = "tablet-bob-1")
                val g = owner.createGroup(); phone.join(owner.invite(g))
                val stream = openStream(scope, tablet.token!!)
                owner.put("/groups/$g/members/me/sharing", """{"shareResponse":true,"baseShareRevision":"0"}""").expect(HttpStatusCode.OK)
                assertNotNull(stream.await({ it == "event: group" }, 5.seconds), "member gets the group hint")
                phone.delete("/groups/$g/members/me").expect(HttpStatusCode.NoContent)
                delay(1.seconds)
                owner.put("/groups/$g/members/me/sharing", """{"shareResponse":false,"baseShareRevision":"1"}""").expect(HttpStatusCode.OK)
                assertNull(stream.await({ it == "event: group" }, 3.seconds), "no hints after leaving the group")
                phone.delete("/devices/${tablet.deviceId}").expect(HttpStatusCode.NoContent)
                assertNotNull(stream.await({ it == "event: session-revoked" }, 5.seconds), "a revoked session is closed promptly")
                assertNotNull(stream.await({ it == "<closed>" }, 5.seconds))
            }
        } finally { scope.cancel() }
    }

    // ------------------------------------------------------------------ M-6

    @Test fun m6DeletionPurgesOnlyAfterSessionRevokedIsDeliveredOrGraceExpires() = TestEnv().use { env ->
        env.http {
            val phone = user("ann", installation = "phone-ann-1")
            login("ann", installation = "tablet-ann-1")
            phone.post("/sessions/reauth", """{"idToken":"dev:ann"}""", idem = null).expect(HttpStatusCode.OK)
            val job = phone.post("/account/deletion", """{"confirm":true}""").expect(HttpStatusCode.Accepted).decode<JobAccepted>()
            suspend fun status() = call(HttpMethod.Get, "/account/deletion/${job.jobId}", extra = mapOf("X-Deletion-Token" to job.statusToken!!)).decode<JobStatus>().status
            Housekeeping(env.app, env.api.rights, null).runOnce()
            assertEquals("PENDING", status(), "the tablet's SESSION_REVOKED is still queued")
            env.worker().drain()
            assertTrue(env.push.sent.any { it.data["type"] == "SESSION_REVOKED" }, "${env.push.sent}")
            Housekeeping(env.app, env.api.rights, null).runOnce()
            assertEquals("COMPLETED", status())
        }
        TestEnv().use { env ->
            env.http {
                val phone = user("ann", installation = "phone-ann-1")
                login("ann", installation = "tablet-ann-1")
                phone.post("/sessions/reauth", """{"idToken":"dev:ann"}""", idem = null).expect(HttpStatusCode.OK)
                val job = phone.post("/account/deletion", """{"confirm":true}""").expect(HttpStatusCode.Accepted).decode<JobAccepted>()
                env.push.behaviour = { PushResult.Retry("UNAVAILABLE") }
                env.worker().drain()
                env.clock.advance(11.minutes)
                Housekeeping(env.app, env.api.rights, null).runOnce()
                val s = call(HttpMethod.Get, "/account/deletion/${job.jobId}", extra = mapOf("X-Deletion-Token" to job.statusToken!!)).decode<JobStatus>()
                assertEquals("COMPLETED", s.status, "an undeliverable push never blocks deletion past the grace period")
            }
        }
    }

    // ------------------------------------------------------------------ m-3 / m-4 / m-5

    @Test fun m3HistoryMasksGroupTitlesAfterLeaving() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob")
            val g = owner.createGroup(); bob.join(owner.invite(g))
            val a = owner.groupAlarm(g, "Secret plan")
            bob.participate(a).expect(HttpStatusCode.OK)
            env.clock.current = FIRST_PLANNED + 30.seconds
            bob.act(a, "DISMISS", at = env.clock.now()).expect(HttpStatusCode.OK)
            assertEquals("Secret plan", bob.get("/history/me").decode<HistoryPage>().items.single().title)
            bob.delete("/groups/$g/members/me").expect(HttpStatusCode.NoContent)
            owner.patch("/alarms/$a", """{"title":"Renamed later","schedule":$DAILY_0700,"baseRevision":"1"}""").expect(HttpStatusCode.OK)
            val item = bob.get("/history/me").decode<HistoryPage>().items.single()
            assertNull(item.title, "a former member does not see the group alarm's current title")
            bob.post("/sessions/reauth", """{"idToken":"dev:bob"}""", idem = null).expect(HttpStatusCode.OK)
            assertTrue("Renamed later" !in bob.get("/account/data").body)
        }
    }

    @Test fun m4EffectRevokedRevisionIsMonotonic() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob"); val cat = user("cat")
            val g = owner.createGroup(); val t = owner.invite(g); bob.join(t); cat.join(t)
            val a = owner.groupAlarm(g)
            listOf(owner, bob, cat).forEach { it.participate(a).expect(HttpStatusCode.OK) }
            env.clock.current = FIRST_PLANNED + 30.seconds
            bob.ringing(a).expect(HttpStatusCode.OK)
            owner.act(a, "SNOOZE", "CONSENTED_GROUP", at = env.clock.now()).expect(HttpStatusCode.OK)
            cat.act(a, "DISMISS", "CONSENTED_GROUP", at = env.clock.now()).expect(HttpStatusCode.OK)
            bob.post("/alarms/$a/consents/revoke", """{"type":"DISMISS"}""").expect(HttpStatusCode.OK)
            bob.post("/alarms/$a/consents/revoke", """{"type":"SNOOZE"}""").expect(HttpStatusCode.OK)
            val revisions = bob.get("/sync?cursor=0&limit=100").decode<SyncPage>().events
                .filter { it["type"]!!.jsonPrimitive.content == "REMOTE_EFFECT_REVOKED" }.map { it["aggregateRevision"]!!.jsonPrimitive.content.toLong() }
            assertEquals(2, revisions.size, "$revisions")
            assertTrue(revisions[1] > revisions[0] && revisions[0] < 1_000, "monotonic small revisions, not timestamps: $revisions")
        }
    }

    @Test fun m5OptInChangeNotifiesTheGroup() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob")
            val g = owner.createGroup(); bob.join(owner.invite(g))
            val a = owner.groupAlarm(g)
            DriverManager.getConnection(env.config.jdbcUrl, env.config.dbUser, env.config.dbPassword).use { c ->
                c.createStatement().use { it.execute("LISTEN alarm_group") }
                bob.participate(a, dismiss = false, snooze = false, groupScope = false).expect(HttpStatusCode.OK)
                val n = c.unwrap(PGConnection::class.java).getNotifications(2_000)
                assertTrue(!n.isNullOrEmpty(), "opting in changes the group's status view")
            }
        }
    }
}
