package app.larmu.server

import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.server.service.Principal
import app.larmu.server.service.SessionKind
import app.larmu.server.service.jdbcTextArray
import app.larmu.server.worker.Housekeeping
import app.larmu.shared.protocol.GroupDetail
import app.larmu.shared.protocol.GroupList
import app.larmu.shared.protocol.Platform
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.SyncFetchReason
import app.larmu.shared.protocol.SyncPage
import io.ktor.http.HttpStatusCode.Companion.Forbidden
import io.ktor.http.HttpStatusCode.Companion.NoContent
import io.ktor.http.HttpStatusCode.Companion.NotFound
import io.ktor.http.HttpStatusCode.Companion.OK
import io.ktor.http.HttpStatusCode.Companion.UnprocessableEntity
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.Instant
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * PRD rev 13 (user decision 2026-12-09): an Owner alone deletes the group (DELETE /groups/{id}) — the rows go, the Owner's other
 * devices learn it through the usual closing messages, a restore deletes it again — and an Owner whose group someone can take
 * over hands it on instead of archiving (422 ARCHIVE_NOT_ALLOWED).
 */
class GroupDeleteTest {
    private fun TestEnv.lastSeen(userId: String, at: Instant) =
        db.blockingTx { sqlUpdate("UPDATE devices SET last_seen_at = ? WHERE user_id = ?", at, UUID.fromString(userId)) }

    /** Rows of [table] for the group (by [column]), and of the alarms' rows that cascade. */
    private fun TestEnv.count(table: String, column: String, id: String): Long = db.blockingTx {
        sqlQuery("SELECT count(*) FROM $table WHERE $column = ?", UUID.fromString(id)) { it.getLong(1) }.single()
    }

    private fun TestEnv.journal(): List<String> =
        db.blockingTx { sqlQuery("SELECT kind || ' ' || COALESCE(detail, '') FROM revocation_journal ORDER BY seq") { it.getString(1) } }

    private fun TestEnv.reapply(): Int = db.blockingTx { with(api.rights) { reapply(api.rights.readJournal(journalDir), api.accounts) } }

    /** The journal goes to its outside sink (as Housekeeping does); a restore brings back the table as it was. */
    private fun TestEnv.exportJournalAndForgetTable() {
        runBlocking { Housekeeping(app, api.rights, null).runOnce() }
        db.blockingTx { sqlUpdate("DELETE FROM revocation_journal") }
    }

    /** The group's rows and those of [alarms] and [occurrences] (taken before the deletion, so cascades are counted by their IDs). */
    private fun TestEnv.rows(groupId: String, alarms: List<String>, occurrences: List<String>): Map<String, Long> = db.blockingTx {
        val g = UUID.fromString(groupId)
        fun byGroup(table: String, column: String) = sqlQuery("SELECT count(*) FROM $table WHERE $column = ?", g) { it.getLong(1) }.single()
        fun byIds(table: String, column: String, ids: List<String>) =
            sqlQuery("SELECT count(*) FROM $table WHERE $column::text = ANY(?)", jdbcTextArray(ids)) { it.getLong(1) }.single()
        mapOf(
            "groups" to byGroup("groups", "id"), "memberships" to byGroup("memberships", "group_id"), "invites" to byGroup("invites", "group_id"),
            "alarms" to byIds("alarms", "id", alarms), "alarm_versions" to byIds("alarm_versions", "alarm_id", alarms),
            "participations" to byIds("participations", "alarm_id", alarms), "device_alarm_bindings" to byIds("device_alarm_bindings", "alarm_id", alarms),
            "device_alarm_acks" to byIds("device_alarm_acks", "alarm_id", alarms), "remote_effects" to byIds("remote_effects", "alarm_id", alarms),
            "occurrences" to byIds("occurrences", "id", occurrences), "member_states" to byIds("member_states", "occurrence_id", occurrences),
            "member_action_gates" to byIds("member_action_gates", "occurrence_id", occurrences),
            "device_executions" to byIds("device_executions", "occurrence_id", occurrences),
        )
    }

    /** What an apply report and a device's own switch leave (written as the server does, no route needed here). */
    private fun TestEnv.applyEvidence(deviceId: String, alarmId: String) = db.blockingTx {
        sqlUpdate("INSERT INTO device_alarm_acks(device_id, alarm_id, session_epoch, status, revision, applied_revision, at) VALUES (?, ?, 1, 'APPLIED', 1, 1, now()) ON CONFLICT DO NOTHING",
            UUID.fromString(deviceId), UUID.fromString(alarmId))
        sqlUpdate("INSERT INTO device_alarm_bindings(device_id, alarm_id, enabled, revision, updated_at) VALUES (?, ?, true, 1, now()) ON CONFLICT DO NOTHING",
            UUID.fromString(deviceId), UUID.fromString(alarmId))
    }

    /** A group alarm ringing for [own], dismissed for them by [bob] (a remote effect), with the evidence of both. */
    private suspend fun ringAndAct(env: TestEnv, own: Actor, bob: Actor, alarmId: String) {
        own.participate(alarmId).expect(OK); bob.participate(alarmId).expect(OK)
        own.ringing(alarmId).expect(OK)
        bob.act(alarmId, "DISMISS", "CONSENTED_GROUP", at = env.clock.now()).expect(OK)
        env.applyEvidence(own.deviceId, alarmId)
    }

    @Test fun ownerAloneDeletesTheGroupAndItsRows() = TestEnv().use { env ->
        env.http {
            val own = user("own"); val own2 = login("own", installation = "install-own-2"); val bob = user("bob"); val eve = user("eve")
            val g = own.createGroup("Solo"); val t = own.invite(g); bob.join(t).expect(OK)
            val a = own.groupAlarm(g); own.participate(a).expect(OK); bob.participate(a)
            // Only the Owner, and only alone: a member is 403, an outsider 404, the Owner with someone still in it 422.
            bob.delete("/groups/$g").expect(Forbidden, "OWNER_REQUIRED")
            eve.delete("/groups/$g").expect(NotFound)
            own.delete("/groups/$g").expect(UnprocessableEntity, "GROUP_NOT_EMPTY")
            bob.delete("/groups/$g/members/me").expect(NoContent)
            val key = newKey()
            own.delete("/groups/$g", idem = key).expect(NoContent)
            // The same request again is the stored answer; a new one finds nothing.
            assertEquals("true", own.delete("/groups/$g", idem = key).expect(NoContent).headers["Idempotency-Replayed"])
            own.delete("/groups/$g").expect(NotFound)
            own.get("/groups/$g").expect(NotFound)
            own.get("/alarms/$a").expect(NotFound)
            assertTrue(own.get("/groups").decode<GroupList>().groups.none { it.groupId == g })
            // Every row is gone, the earlier member's period and records too.
            for ((table, column) in listOf("groups" to "id", "memberships" to "group_id", "invites" to "group_id", "alarms" to "group_id")) {
                assertEquals(0, env.count(table, column, g), table)
            }
            for (table in listOf("participations", "occurrences", "alarm_versions")) assertEquals(0, env.count(table, "alarm_id", a), table)
            assertTrue("MEMBERSHIP_ENDED GROUP_DELETED" in env.journal(), "${env.journal()}")
            // The Owner's other phone reads the closing participation (then re-reads its groups and takes a snapshot, docs/worklog.md).
            val closing = own2.get("/sync?cursor=0&limit=100").decode<SyncPage>().events.filter {
                it["type"]!!.jsonPrimitive.content == "PARTICIPATION_CHANGED" && it["aggregateId"]!!.jsonPrimitive.content == a
            }
            assertTrue(closing.isNotEmpty(), "closing message for the deleted group's alarm")
            // The envelope's payload travels as encoded JSON text.
            val payload = ProtocolJson.tolerant.parseToJsonElement(closing.last()["payload"]!!.jsonPrimitive.content).jsonObject
            assertEquals("false", payload["participation"]!!.jsonObject["optedIn"]!!.jsonPrimitive.content)
            // The group's invite no longer opens anything.
            bob.post("/invites/preview", """{"token":"$t"}""", idem = null).expect(NotFound)
        }
    }

    @Test fun ownerHandsOnInsteadOfArchiving() = TestEnv().use { env ->
        env.http {
            val own = user("own"); val bob = user("bob"); val cat = user("cat")
            val g = own.createGroup(); val t = own.invite(g); bob.join(t); cat.join(t)
            // Someone can take over: no archiving, and no deleting either.
            own.delete("/groups/$g/members/me?archive=true").expect(UnprocessableEntity, "ARCHIVE_NOT_ALLOWED")
            own.delete("/groups/$g").expect(UnprocessableEntity, "GROUP_NOT_EMPTY")
            // Both long inactive: the refusal follows the Owner's preview (a day), then the group may close with them in it.
            env.lastSeen(bob.userId, env.clock.now() - 30.days); env.lastSeen(cat.userId, env.clock.now() - 30.days)
            own.delete("/groups/$g/members/me?archive=true").expect(UnprocessableEntity, "ARCHIVE_NOT_ALLOWED")
            env.clock.advance(25.hours)
            own.delete("/groups/$g/members/me?archive=true").expect(NoContent)
            assertTrue(bob.get("/groups/$g").decode<GroupDetail>().group.archived)
            // A closed group has no Owner to delete it; its members leave.
            bob.delete("/groups/$g").expect(Forbidden, "OWNER_REQUIRED")
            // Alone, an older app's “archive and leave” still archives (no one to hand it to).
            val solo = own.createGroup("Old app")
            own.delete("/groups/$solo/members/me?archive=true").expect(NoContent)
            assertEquals(1, env.count("groups", "id", solo))
            // The kept answer goes with a membership change: someone active who joins after it counts at once.
            val g3 = own.createGroup("Three"); own.get("/groups/$g3/succession-preview")
            cat.join(own.invite(g3))
            own.delete("/groups/$g3/members/me?archive=true").expect(UnprocessableEntity, "ARCHIVE_NOT_ALLOWED")
        }
    }

    /**
     * Review H1: a request that waited for the group's row while the Owner's deletion held it finds no group once that commits —
     * the answer is 404 (the invite's own code for an invite), never a 500. The order is fixed: the deletion runs and holds its
     * transaction open until the other request is seen waiting on a lock.
     */
    @Test fun aRequestThatWaitedOnADeletedGroupIsNotFound() = TestEnv().use { env ->
        env.http {
            val own = user("own"); val bob = user("bob")
            val principal = Principal(UUID.fromString(own.userId), UUID.fromString(own.deviceId), UUID.randomUUID(), SessionKind.NATIVE, Platform.ANDROID,
                1, 1, true, null)
            suspend fun race(other: suspend (group: String, token: String) -> Res): Res = coroutineScope {
                val g = own.createGroup("Race"); val token = own.invite(g)
                val deleted = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
                val deletion = async(Dispatchers.IO) {
                    env.db.blockingTx {
                        with(env.api.groups) { delete(principal, UUID.fromString(g), "race") }
                        deleted.complete(Unit)
                        runBlocking { release.await() }
                    }
                }
                deleted.await()
                val answer = async(Dispatchers.IO) { other(g, token) }
                // Until it waits on a lock (or, if it never does, has answered: the assertion below says what it got).
                withTimeout(10.seconds) {
                    while (!answer.isCompleted && env.db.blockingTx { sqlQuery("SELECT count(*) FROM pg_locks WHERE NOT granted") { it.getLong(1) }.single() } == 0L) {
                        delay(20.milliseconds)
                    }
                }
                release.complete(Unit)
                deletion.await()
                answer.await()
            }
            // Joining by its invite (the group row, then the account's), making an invite (Owner/Admin), a group alarm.
            race { _, token -> bob.join(token) }.expect(NotFound, "INVITE_NOT_FOUND")
            race { g, _ -> own.post("/groups/$g/invites", "{}") }.expect(NotFound, "NOT_FOUND")
            race { g, _ -> own.post("/alarms", """{"scope":"GROUP","groupId":"$g","title":"Late","schedule":$DAILY_0700}""") }.expect(NotFound, "NOT_FOUND")
            race { g, _ -> own.patch("/groups/$g", """{"name":"Renamed","baseRevision":"1"}""") }.expect(NotFound, "NOT_FOUND")
            // Nothing half-made: no membership, invite or alarm of a group that is gone.
            assertTrue(own.get("/groups").decode<GroupList>().groups.none { it.name == "Race" })
            assertEquals(0L, env.db.blockingTx { sqlQuery("SELECT count(*) FROM memberships m LEFT JOIN groups g ON g.id = m.group_id WHERE g.id IS NULL") { it.getLong(1) }.single() })
        }
    }

    /**
     * Review H2: the Owner's other phone is told whatever the Owner took part in — an alarm nobody joined, or no alarm at all —
     * through /sync (its ALARM_DELETE closes the period, a user-wide RESYNC hint follows) and through FCM (not dropped as stale).
     */
    @Test fun theOwnersOtherPhoneIsToldWithoutAnyParticipation() = TestEnv().use { env ->
        env.http {
            val own = user("own"); val own2 = login("own", installation = "install-own-2")
            val empty = own.createGroup("No alarms")
            val g = own.createGroup("Not joined"); val a = own.groupAlarm(g)
            val cursor = own2.get("/sync?cursor=0&limit=100").decode<SyncPage>().nextCursor
            env.db.blockingTx { org.jetbrains.exposed.sql.transactions.TransactionManager.current().exec("UPDATE delivery_outbox SET status = 'sent'") }
            own.delete("/groups/$empty").expect(NoContent)
            own.delete("/groups/$g").expect(NoContent)
            val events = own2.get("/sync?cursor=$cursor&limit=100").decode<SyncPage>().events
            fun type(e: kotlinx.serialization.json.JsonObject) = e["type"]!!.jsonPrimitive.content
            fun payload(e: kotlinx.serialization.json.JsonObject) = ProtocolJson.tolerant.parseToJsonElement(e["payload"]!!.jsonPrimitive.content).jsonObject
            assertTrue(events.any { type(it) == "ALARM_DELETE" && it["aggregateId"]!!.jsonPrimitive.content == a }, "the alarm's deletion reaches the other phone")
            val hints = events.filter { type(it) == "SYNC_FETCH_HINT" && payload(it)["reason"]!!.jsonPrimitive.content == SyncFetchReason.RESYNC }
            assertEquals(setOf(empty, g), hints.map { it["aggregateId"]!!.jsonPrimitive.content }.toSet(), "one snapshot ask per deleted group")
            assertTrue(hints.all { (it["groupId"] ?: JsonNull) == JsonNull }, "user-wide: nothing to filter it out after the membership ended")
            env.worker().drain()
            val toOther = env.push.sent.filter { it.data["targetDeviceId"] == own2.deviceId }.map { it.eventType }
            assertTrue("ALARM_DELETE" in toOther && toOther.count { it == "SYNC_FETCH_HINT" } >= 2, "$toOther")
            // The deleting phone takes its snapshot itself: no hint pushed to it.
            assertTrue(env.push.sent.none { it.data["targetDeviceId"] == own.deviceId && it.eventType == "SYNC_FETCH_HINT" })
        }
    }

    /** Review tests: every row of the group goes, past members' records too; another group of the same people is untouched. */
    @Test fun theDeletionLeavesNoRowOfTheGroupAndTouchesNoOther() = TestEnv().use { env ->
        env.http {
            val own = user("own"); val bob = user("bob")
            val g = own.createGroup("Gone"); bob.join(own.invite(g)).expect(OK); val a = own.groupAlarm(g)
            val keep = own.createGroup("Kept"); bob.join(own.invite(keep)).expect(OK); val b = own.groupAlarm(keep)
            env.clock.current = FIRST_PLANNED + 20.seconds
            ringAndAct(env, own, bob, a); ringAndAct(env, own, bob, b)
            val occA = listOf(occurrenceId(a)); val occB = listOf(occurrenceId(b))
            val before = env.rows(g, listOf(a), occA)
            for (t in listOf("participations", "occurrences", "member_states", "remote_effects", "device_executions", "device_alarm_bindings", "device_alarm_acks")) {
                assertTrue(before.getValue(t) > 0, "the scenario makes $t: $before")
            }
            val kept = env.rows(keep, listOf(b), occB)
            bob.delete("/groups/$g/members/me").expect(NoContent)
            own.delete("/groups/$g").expect(NoContent)
            assertEquals(before.mapValues { 0L }, env.rows(g, listOf(a), occA))
            assertEquals(kept, env.rows(keep, listOf(b), occB))
            assertEquals(OK, bob.get("/groups/$keep").status)
        }
    }

    /**
     * A restore from a backup taken before the deletion (the group with its alarm, occurrence and records, a member who has left
     * since still in it) deletes it again from the journal; applying the journal again changes nothing.
     */
    @Test fun aRestoreDeletesTheGroupAgainOnce() = TestEnv().use { env ->
        env.http {
            val own = user("own"); val bob = user("bob")
            val g = own.createGroup("Solo"); bob.join(own.invite(g)).expect(OK); val a = own.groupAlarm(g)
            val keep = own.createGroup("Kept"); val b = own.groupAlarm(keep)
            env.clock.current = FIRST_PLANNED + 20.seconds
            ringAndAct(env, own, bob, a)
            val occ = listOf(occurrenceId(a))
            // The backup: this group's rows as they were (Bob still in it).
            val id = "'${UUID.fromString(g)}'::uuid" // CREATE TABLE AS takes no bind parameters; a UUID this test made
            val ofAlarms = "alarm_id IN (SELECT id FROM alarms WHERE group_id = $id)"
            val tables = listOf(
                "groups" to "id = $id", "memberships" to "group_id = $id", "invites" to "group_id = $id", "alarms" to "group_id = $id",
                "alarm_versions" to ofAlarms, "participations" to ofAlarms, "occurrences" to ofAlarms,
                "member_states" to "occurrence_id IN (SELECT o.id FROM occurrences o JOIN alarms al ON al.id = o.alarm_id WHERE al.group_id = $id)",
            )
            env.db.blockingTx { for ((t, where) in tables) sqlUpdate("CREATE TABLE bak_$t AS SELECT * FROM $t WHERE $where") }
            val backedUp = env.rows(g, listOf(a), occ)
            bob.delete("/groups/$g/members/me").expect(NoContent)
            own.delete("/groups/$g").expect(NoContent)
            val keptBefore = env.rows(keep, listOf(b), emptyList())
            env.exportJournalAndForgetTable()
            // The restore brings the group back as the backup had it.
            env.db.blockingTx { for ((t, _) in tables) sqlUpdate("INSERT INTO $t SELECT * FROM bak_$t") }
            assertTrue(env.rows(g, listOf(a), occ).let { it["groups"] == 1L && it["alarms"] == 1L && it["occurrences"] == 1L && it["memberships"] == 2L }, "restored: $backedUp")
            assertTrue(env.reapply() > 0)
            val gone = env.rows(g, listOf(a), occ)
            for (t in listOf("groups", "memberships", "invites", "alarms", "alarm_versions", "participations", "occurrences", "member_states")) {
                assertEquals(0L, gone.getValue(t), t)
            }
            own.get("/groups/$g").expect(NotFound)
            bob.get("/groups/$g").expect(NotFound)
            // Again: nothing more to do, the other group as it was.
            assertEquals(0, env.reapply())
            assertEquals(keptBefore, env.rows(keep, listOf(b), emptyList()))
        }
    }
}
