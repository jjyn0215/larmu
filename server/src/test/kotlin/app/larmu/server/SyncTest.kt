package app.larmu.server

import app.larmu.server.worker.Housekeeping
import app.larmu.server.worker.Listener
import app.larmu.shared.protocol.AlarmUpsert
import app.larmu.shared.protocol.ProtocolCodec
import app.larmu.shared.protocol.SyncPage
import app.larmu.shared.protocol.SyncSnapshot
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

/** PRD 6.4 복구/cursor·snapshot, 6.2 SSE, 7.3 recipient payload, FR-015/016. */
class SyncTest {
    @Test fun eachRecipientGetsOwnProjectionWithCursorPaging() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob")
            val g = owner.createGroup(); bob.join(owner.invite(g))
            val a = owner.groupAlarm(g)
            bob.participate(a).expect(HttpStatusCode.OK)
            owner.patch("/alarms/$a", """{"title":"Renamed","schedule":$DAILY_0700,"baseRevision":"1"}""").expect(HttpStatusCode.OK)
            val page1 = bob.get("/sync?cursor=0&limit=2").decode<SyncPage>()
            assertTrue(page1.hasMore)
            val page2 = bob.get("/sync?cursor=${page1.nextCursor}&limit=100").decode<SyncPage>()
            val all = page1.events + page2.events
            val seqs = all.map { it["eventSeq"]!!.jsonPrimitive.content.toLong() }
            assertEquals(seqs.sorted(), seqs); assertEquals(seqs.toSet().size, seqs.size)
            val upserts = all.filter { it["type"]!!.jsonPrimitive.content == "ALARM_UPSERT" }
            val last = ProtocolCodec.decodePayload(ProtocolCodec.decodeEnvelope(upserts.last().toString())) as AlarmUpsert
            assertEquals(bob.userId, last.participation!!.userId, "recipient's own participation only")
            assertTrue(all.none { owner.userId in it.toString() }, "no other member identifiers in Bob's log")
            assertTrue(all.all { it["targetDeviceId"]!!.jsonPrimitive.content == bob.deviceId })
            // Every envelope is decodable by the client path (same shared codec).
            all.forEach { assertTrue(ProtocolCodec.decodeForClient(it.toString()) is ProtocolCodec.ClientDecode.Ok) }
        }
    }

    @Test fun oldMembershipEventsAreHiddenExceptTheClosingOne() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob")
            val g = owner.createGroup(); bob.join(owner.invite(g))
            val a = owner.groupAlarm(g)
            bob.participate(a).expect(HttpStatusCode.OK)
            bob.delete("/groups/$g/members/me").expect(HttpStatusCode.NoContent)
            val afterLeave = bob.get("/sync?cursor=0").decode<SyncPage>().events.map { it["type"]!!.jsonPrimitive.content to it["membershipEpoch"]?.jsonPrimitive?.content }
            assertEquals(listOf("PARTICIPATION_CHANGED" to "1"), afterLeave, "only the closing event of the ended period remains visible")
            bob.join(owner.invite(g))
            owner.patch("/alarms/$a", """{"title":"Again","schedule":$DAILY_0700,"baseRevision":"1"}""").expect(HttpStatusCode.OK)
            val epochs = bob.get("/sync?cursor=0").decode<SyncPage>().events.mapNotNull { it["membershipEpoch"]?.jsonPrimitive?.content }.toSet()
            assertEquals(setOf("1", "3"), epochs)
        }
    }

    @Test fun cursorBeyondRetentionNeedsFullSyncAndSnapshotIsConsistent() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob")
            val g = owner.createGroup(); bob.join(owner.invite(g))
            val a = owner.groupAlarm(g)
            bob.participate(a).expect(HttpStatusCode.OK)
            env.clock.current = FIRST_PLANNED + 10.seconds
            owner.participate(a).expect(HttpStatusCode.OK)
            owner.act(a, "DISMISS", "CONSENTED_GROUP", at = env.clock.now()).expect(HttpStatusCode.OK)
            val snapshot = bob.get("/sync/snapshot").decode<SyncSnapshot>()
            val alarm = snapshot.alarms.single()
            assertEquals(1, alarm.effects.size, "the pending effect is currently valid")
            assertEquals(bob.userId, alarm.participation!!.userId)
            val lastSeq = bob.get("/sync?cursor=0&limit=100").decode<SyncPage>().nextCursor
            assertEquals(lastSeq, snapshot.cursor)
            bob.post("/alarms/$a/consents/revoke", """{"type":"BOTH"}""").expect(HttpStatusCode.OK)
            assertEquals(0, bob.get("/sync/snapshot").decode<SyncSnapshot>().alarms.single().effects.size, "revoked effects never return via snapshot")
            // 31 days later housekeeping prunes the log; an old cursor is 410 FULL_SYNC_REQUIRED.
            env.clock.advance(31.days)
            Housekeeping(env.app, env.api.rights, null).runOnce()
            bob.get("/sync?cursor=1").expect(HttpStatusCode.Gone, "FULL_SYNC_REQUIRED")
            val fresh = bob.get("/sync/snapshot").decode<SyncSnapshot>()
            bob.get("/sync?cursor=${fresh.cursor}").expect(HttpStatusCode.OK)
        }
    }

    @Test fun sseReplaysFromLastEventIdAndStreamsNewEventsViaNotify() = TestEnv().use { env ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            Listener(env.config.jdbcUrl, env.config.dbUser, env.config.dbPassword, {}, env.app.hub).start(scope)
            env.http {
                val owner = user("own"); val bob = user("bob")
                val g = owner.createGroup(); bob.join(owner.invite(g))
                owner.groupAlarm(g, "First")
                val replay = bob.get("/sync?cursor=0").decode<SyncPage>()
                val firstSeq = replay.events.first()["eventSeq"]!!.jsonPrimitive.content
                val seen = mutableListOf<String>()
                withTimeout(20.seconds) {
                    client.prepareGet("/api/v1/events") {
                        header("Authorization", "Bearer ${bob.token}")
                        header("Last-Event-ID", "0")
                    }.execute { response ->
                        assertEquals(HttpStatusCode.OK, response.status)
                        val channel = response.bodyAsChannel()
                        var created = false
                        while (true) {
                            val line = channel.readUTF8Line() ?: break
                            if (line.startsWith("id: ")) seen += line.removePrefix("id: ")
                            if (seen.contains(firstSeq) && !created) {
                                created = true
                                // A write committed now must arrive through NOTIFY → SyncHub wake-up, not a 15 s heartbeat.
                                scope.launch { owner.groupAlarm(g, "Second") }
                            }
                            if (seen.size >= replay.events.size + 1) break
                        }
                    }
                }
                assertEquals(replay.events.size + 1, seen.size, "$seen")
                assertEquals(seen.sorted { a, b -> a.toLong().compareTo(b.toLong()) }, seen)
            }
        } finally { scope.cancel() }
    }

    @Test fun sseRequiresSessionAndRejectsStaleCursor() = TestEnv().use { env ->
        env.http {
            call(io.ktor.http.HttpMethod.Get, "/events").expect(HttpStatusCode.Unauthorized)
            val bob = user("bob")
            env.db.blockingTx { org.jetbrains.exposed.sql.transactions.TransactionManager.current().exec("UPDATE users SET event_floor = 5") }
            bob.call(io.ktor.http.HttpMethod.Get, "/events", extra = mapOf("Last-Event-ID" to "2")).expect(HttpStatusCode.Gone, "FULL_SYNC_REQUIRED")
        }
    }
}

private fun <T> List<T>.sorted(cmp: (T, T) -> Int): List<T> = sortedWith(Comparator(cmp))
