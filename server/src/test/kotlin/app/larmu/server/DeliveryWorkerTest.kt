package app.larmu.server

import app.larmu.server.db.instant
import app.larmu.server.db.sqlQuery
import app.larmu.server.push.PushResult
import app.larmu.server.service.EventSpec
import app.larmu.server.service.PlanTable
import app.larmu.server.service.PushRoute
import app.larmu.server.service.emit
import app.larmu.server.worker.DeliveryWorker
import app.larmu.server.worker.Listener
import app.larmu.shared.protocol.MessageType
import app.larmu.shared.protocol.PayloadBudget
import app.larmu.shared.protocol.Priority
import app.larmu.shared.protocol.ProtocolCodec
import app.larmu.shared.protocol.RemoteEffectRevoked
import io.ktor.http.HttpStatusCode
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** PRD 6.2 전달 워커·6.4 FCM 우선순위/payload, 9.1 DB 큐(NOTIFY 유실·claim crash), FR-028, NFR-003. */
class DeliveryWorkerTest {
    private fun TestEnv.outbox(): List<Triple<String, String, String?>> =
        db.blockingTx { sqlQuery("SELECT status, priority, error_code FROM delivery_outbox ORDER BY id") { Triple(it.getString(1), it.getString(2), it.getString(3)) } }

    private suspend fun Http.ringingFamily(): Triple<Actor, Actor, String> {
        val owner = user("own"); val bob = user("bob")
        val g = owner.createGroup(); bob.join(owner.invite(g))
        val a = owner.groupAlarm(g)
        owner.participate(a).expect(HttpStatusCode.OK); bob.participate(a).expect(HttpStatusCode.OK)
        env.clock.current = FIRST_PLANNED + 20.seconds
        return Triple(owner, bob, a)
    }

    @Test fun currentRingingControlIsHighOtherStateNormal() = TestEnv().use { env ->
        env.http {
            val (owner, bob, a) = ringingFamily()
            val bobTablet = login("bob", installation = "tablet-bob-1")
            bob.ringing(a).expect(HttpStatusCode.OK)
            env.db.blockingTx { org.jetbrains.exposed.sql.transactions.TransactionManager.current().exec("UPDATE delivery_outbox SET status = 'sent'") }
            owner.act(a, "DISMISS", "CONSENTED_GROUP", at = env.clock.now()).expect(HttpStatusCode.OK)
            env.worker().drain()
            val toBob = env.push.sent.filter { it.data["targetUserId"] == bob.userId && it.data["type"] == "STOP_OCCURRENCE" }
            assertEquals(2, toBob.size)
            val byDevice = toBob.associate { it.data["targetDeviceId"] to it.priority }
            assertEquals(Priority.HIGH, byDevice[bob.deviceId], "the ringing phone gets HIGH")
            assertEquals(Priority.NORMAL, byDevice[bobTablet.deviceId], "a device not ringing gets NORMAL")
            assertTrue(toBob.all { PayloadBudget.measure(it.data) <= PayloadBudget.COMPACT_COMMAND_TARGET_BYTES }, "compact command ≤1,500B")
            assertTrue(toBob.all { it.ttl <= 120.seconds })
            assertTrue(env.push.sent.filter { it.data["type"] == "ALARM_UPSERT" }.all { it.priority == Priority.NORMAL })
            // Every delivered message decodes with the client codec and targets exactly one install/session.
            toBob.forEach { assertTrue(ProtocolCodec.decodeFcmForClient(it.data) is ProtocolCodec.ClientDecode.Ok) }
            assertTrue(env.outbox().all { it.first == "sent" }, "${env.outbox()}")
        }
    }

    @Test fun notifyWakesWorkerAndPollingRecoversLostNotifications() = TestEnv().use { env ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val worker = env.worker()
            val listener = Listener(env.config.jdbcUrl, env.config.dbUser, env.config.dbPassword, worker::wake, env.app.hub)
            env.http {
                val ann = user("ann")
                login("ann", installation = "tablet-ann-1")
                listener.start(scope)
                withTimeout(10.seconds) { while (!listener.connected) delay(20.milliseconds) }
                // Worker poll interval long (30s): delivery within ~1s proves the NOTIFY path.
                val slow = DeliveryWorker(env.app, "w-notify", pollInterval = 30.seconds)
                val notifyListener = Listener(env.config.jdbcUrl, env.config.dbUser, env.config.dbPassword, slow::wake, env.app.hub)
                notifyListener.start(scope)
                withTimeout(10.seconds) { while (!notifyListener.connected) delay(20.milliseconds) }
                delay(300.milliseconds); slow.start(scope); delay(300.milliseconds)
                var mark = TimeSource.Monotonic.markNow()
                ann.personalAlarm("via notify")
                withTimeout(5.seconds) { while (env.push.sent.none { it.data["type"] == "ALARM_UPSERT" }) delay(20.milliseconds) }
                val notifyLatency = mark.elapsedNow()
                assertTrue(notifyLatency < 3.seconds, "NOTIFY path latency $notifyLatency")
                // Lost NOTIFY: the listener drops notifications; the 1 s backup poll still delivers (PRD 9.1).
                notifyListener.dropNotifications = true
                val polling = DeliveryWorker(env.app, "w-poll", pollInterval = 1.seconds)
                polling.start(scope)
                val before = env.push.sent.size
                mark = TimeSource.Monotonic.markNow()
                ann.personalAlarm("via poll")
                withTimeout(10.seconds) { while (env.push.sent.size == before) delay(50.milliseconds) }
                assertTrue(mark.elapsedNow() < 5.seconds)
                assertEquals(1, env.push.sent.count { it.data["payload"]!!.contains("via poll") }, "delivered exactly once")
            }
        } finally { scope.cancel() }
    }

    @Test fun crashedClaimIsRecoveredAfterLeaseAndOwnersNeverOverlap() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            login("ann", installation = "tablet-ann-1") // the creating device is excluded from push; the tablet receives
            repeat(6) { ann.personalAlarm("A$it") }
            val crashed = env.worker("w-crashed")
            val claimed = env.db.blockingTx { with(crashed) { claim(env.clock.now()) } }
            assertEquals(6, claimed.size)
            val survivor = env.worker("w-survivor")
            assertEquals(0, survivor.runOnce(), "a valid lease is never stolen")
            env.clock.advance(31.seconds)
            assertEquals(6, survivor.runOnce())
            assertEquals(6, env.push.sent.size)
            // The crashed owner's late completion cannot overwrite the new owner's result.
            runBlocking { crashed.process(claimed.first()) }
            assertEquals(6, env.outbox().count { it.first == "sent" })
            // Two workers claiming concurrently get disjoint rows (SKIP LOCKED).
            repeat(40) { ann.personalAlarm("B$it") }
            val w1 = env.worker("w-1"); val w2 = env.worker("w-2")
            val sets = coroutineScope {
                listOf(w1, w2).map { w -> async(Dispatchers.IO) { env.db.tx { with(w) { claim(env.clock.now()) } }.map { it.id } } }.awaitAll()
            }
            assertTrue(sets[0].intersect(sets[1].toSet()).isEmpty())
            assertEquals(40, sets[0].size + sets[1].size)
        }
    }

    @Test fun retryBackoffTerminalTokenAndReauthorization() = TestEnv().use { env ->
        env.http {
            val (owner, bob, a) = ringingFamily()
            val ownerTablet = login("own", installation = "tablet-own-1")
            val markSent = { env.db.blockingTx { org.jetbrains.exposed.sql.transactions.TransactionManager.current().exec("UPDATE delivery_outbox SET status = 'sent'") } }
            markSent()
            val w = env.worker()
            env.push.behaviour = { PushResult.Retry("UNAVAILABLE") }
            owner.personalAlarm("retry me")
            w.drain()
            assertEquals("retry", env.outbox().last().first)
            val next = env.db.blockingTx { sqlQuery("SELECT next_attempt_at FROM delivery_outbox ORDER BY id DESC LIMIT 1") { it.instant("next_attempt_at")!! } }.single()
            assertTrue(next > env.clock.now() && next <= env.clock.now() + 2.seconds, "first backoff is ≤2s with jitter: $next")
            assertEquals(0, w.runOnce(), "not due before backoff")
            env.clock.advance(10.seconds)
            env.push.behaviour = { PushResult.Terminal("UNREGISTERED", tokenInvalid = true) }
            w.drain()
            assertEquals("dead" to "UNREGISTERED", env.outbox().last().let { it.first to it.third })
            val hasToken = env.db.blockingTx { sqlQuery("SELECT push_token_hash IS NOT NULL FROM devices WHERE id = ?", UUID.fromString(ownerTablet.deviceId)) { it.getBoolean(1) } }.single()
            assertEquals(false, hasToken, "an UNREGISTERED token is removed")

            // Consent revoked after enqueue but before send → re-authorization drops it (철회 레이스, PRD 9.1).
            env.push.behaviour = { PushResult.Sent }
            markSent()
            owner.act(a, "DISMISS", "CONSENTED_GROUP", at = env.clock.now()).expect(HttpStatusCode.OK)
            bob.post("/alarms/$a/consents/revoke", """{"type":"DISMISS"}""").expect(HttpStatusCode.OK)
            env.push.sent.clear()
            w.drain()
            assertTrue(env.push.sent.none { it.data["type"] == "STOP_OCCURRENCE" }, "${env.push.sent}")
            assertTrue(env.outbox().any { it.third == "EFFECT_REVOKED" }, "${env.outbox()}")

            // Logout after enqueue → nothing reaches the old session.
            markSent()
            val bobTablet = login("bob", installation = "tablet-bob-1")
            bob.personalAlarm("after logout")
            bobTablet.post("/sessions/revoke", """{"scope":"CURRENT"}""").expect(HttpStatusCode.NoContent)
            env.push.sent.clear()
            w.drain()
            assertTrue(env.push.sent.isEmpty(), "${env.push.sent}")
            assertTrue(env.outbox().any { it.third in setOf("NO_TOKEN", "SESSION_STALE", "NO_ACTIVE_SESSION") }, "${env.outbox()}")

            // A HIGH command that outlives its TTL is never sent.
            val cat = user("cat"); cat.join(owner.invite(groupOf(env, a))).expect(HttpStatusCode.OK)
            cat.participate(a).expect(HttpStatusCode.OK)
            cat.ringing(a, seq = 1).expect(HttpStatusCode.OK)
            markSent()
            bob.act(a, "SNOOZE", "CONSENTED_GROUP", at = env.clock.now()).expect(HttpStatusCode.OK)
            assertTrue(env.outbox().any { it.second == "HIGH" && it.first == "pending" }, "${env.outbox()}")
            env.clock.advance(3.seconds * 60)
            env.push.sent.clear()
            w.drain()
            assertTrue(env.push.sent.none { it.data["type"] == "SNOOZE_OCCURRENCE" })
            assertTrue(env.outbox().filter { it.second == "HIGH" }.all { it.third == "EXPIRED" }, "${env.outbox()}")
        }
    }

    private fun groupOf(env: TestEnv, alarm: String): String =
        env.db.blockingTx { sqlQuery("SELECT group_id FROM alarms WHERE id = ?", UUID.fromString(alarm)) { it.getString(1) } }.single()

    @Test fun oversizedPayloadDowngradesToFetchHint() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val userId = UUID.fromString(ann.userId)
            env.db.blockingTx {
                emit(env.app, userId, EventSpec(MessageType.REMOTE_EFFECT_REVOKED, UUID.randomUUID(), 1,
                    RemoteEffectRevoked(UUID.randomUUID().toString(), (1..80).map { UUID.randomUUID().toString() }), push = PushRoute.ALARM_DEVICES))
            }
            env.worker().drain()
            val msg = env.push.sent.single()
            assertEquals("SYNC_FETCH_HINT", msg.data["type"])
            assertEquals(Priority.NORMAL, msg.priority)
            assertTrue(PayloadBudget.measure(msg.data) <= PayloadBudget.RECIPIENT_LIMIT_BYTES)
            val row = env.db.blockingTx { sqlQuery("SELECT downgraded, error_code FROM delivery_outbox") { it.getBoolean(1) to it.getString(2) } }.single()
            assertEquals(true to "HINT", row)
        }
    }

    /** The PRD 6.4 budget is for the largest plan's 5 alarm devices (FREE has 3, S1-d). */
    @Test fun twentyMembersFiveDevicesEachGetOwnBoundedMessage() = TestEnv(plans = PlanTable(free = PlanTable.FREE.copy(alarmDevices = 5))).use { env ->
        env.http {
            val owner = user("own")
            val g = owner.createGroup()
            val token = owner.invite(g, uses = 20)
            val members = listOf(owner) + (1..19).map { i -> env.app.limiter.reset(); user("m$i").also { it.join(token).expect(HttpStatusCode.OK) } }
            for (m in members) (2..5).forEach { d -> env.app.limiter.reset(); login(m.subject, installation = "install-${m.subject}-$d") }
            val title = "⏰".repeat(80)
            val a = owner.groupAlarm(g, title)
            members.forEach { it.participate(a).expect(HttpStatusCode.OK) }
            env.push.sent.clear()
            env.db.blockingTx { org.jetbrains.exposed.sql.transactions.TransactionManager.current().exec("UPDATE delivery_outbox SET status = 'sent' WHERE status = 'pending'") }
            owner.patch("/alarms/$a", """{"title":"$title","schedule":${DAILY_0700.replace("07:00", "07:05")},"baseRevision":"1"}""").expect(HttpStatusCode.OK)
            env.worker().drain()
            val upserts = env.push.sent.filter { it.data["type"] == "ALARM_UPSERT" }
            assertEquals(100 - 1, upserts.size, "20 members × 5 devices, minus the editing device")
            val ids = members.map { it.userId }
            for (m in upserts) {
                assertTrue(PayloadBudget.measure(m.data) <= PayloadBudget.RECIPIENT_LIMIT_BYTES, "${PayloadBudget.measure(m.data)}")
                val others = ids - m.data["targetUserId"]!!
                assertTrue(others.none { it in m.data.values.joinToString() }, "no other member's ID in a recipient payload")
            }
        }
    }
}
