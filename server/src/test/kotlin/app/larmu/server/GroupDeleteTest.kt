package app.larmu.server

import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.server.worker.Housekeeping
import app.larmu.shared.protocol.GroupDetail
import app.larmu.shared.protocol.GroupList
import app.larmu.shared.protocol.ProtocolJson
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
import kotlinx.datetime.Instant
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
            // The Owner's other phone reads the closing participation (then re-reads its groups and takes a snapshot, README).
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

    @Test fun aRestoreDeletesTheGroupAgain() = TestEnv().use { env ->
        env.http {
            val own = user("own")
            val g = own.createGroup("Solo")
            own.delete("/groups/$g").expect(NoContent)
            kotlinx.coroutines.runBlocking { Housekeeping(env.app, env.api.rights, null).runOnce() }
            // A restore to before the deletion brings the group and the Owner's period back; the external journal is what survives.
            env.db.blockingTx {
                sqlUpdate("DELETE FROM revocation_journal")
                sqlUpdate("INSERT INTO groups(id, name, revision, created_at, updated_at) VALUES (?, 'Solo', 1, now(), now())", UUID.fromString(g))
                sqlUpdate("INSERT INTO memberships(group_id, user_id, role, membership_epoch, share_response, share_revision, successor_consent, joined_at) " +
                    "VALUES (?, ?, 'OWNER', 1, false, 0, false, now())", UUID.fromString(g), UUID.fromString(own.userId))
            }
            env.db.blockingTx { with(env.api.rights) { reapply(env.api.rights.readJournal(env.journalDir), env.api.accounts) } }
            assertEquals(0, env.count("groups", "id", g))
            assertEquals(0, env.count("memberships", "group_id", g))
            own.get("/groups/$g").expect(NotFound)
        }
    }
}
