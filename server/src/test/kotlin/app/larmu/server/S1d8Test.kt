package app.larmu.server

import app.larmu.server.db.sqlQuery
import app.larmu.server.service.orbIndex
import app.larmu.shared.protocol.InvitePreview
import app.larmu.shared.protocol.ProtocolJson
import io.ktor.http.HttpStatusCode.Companion.Created
import io.ktor.http.HttpStatusCode.Companion.Gone
import io.ktor.http.HttpStatusCode.Companion.NoContent
import io.ktor.http.HttpStatusCode.Companion.OK
import io.ktor.http.HttpStatusCode.Companion.TooManyRequests
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * S1-d8 (user decision 2026-11-02): before joining, an invite says how many alarms the group has and which colour its orb is —
 * and nothing about them. PRD 5.3 keeps the alarm definitions (titles, times, days) for current members.
 */
class S1d8Test {
    private suspend fun Actor.previewOf(token: String) = post("/invites/preview", """{"token":"$token"}""", idem = null)
    private fun TestEnv.count(sql: String) = db.blockingTx { sqlQuery(sql) { it.getInt(1) } }.single()

    @Test fun thePreviewCountsTheGroupsLiveAlarmsOnly() = TestEnv().use { env ->
        env.http {
            val owner = user("own")
            val g = owner.createGroup()
            val token = owner.invite(g)
            val bob = user("bob")
            assertEquals(0, bob.previewOf(token).expect(OK).decode<InvitePreview>().alarmCount, "no alarms: zero, not absent")

            val kept = owner.groupAlarm(g, "Kept")
            val gone = owner.groupAlarm(g, "Gone")
            owner.personalAlarm("Owner's own") // not the group's
            assertEquals(2, bob.previewOf(token).expect(OK).decode<InvitePreview>().alarmCount)
            owner.delete("/alarms/$gone?baseRevision=1").expect(OK)
            assertEquals(1, bob.previewOf(token).expect(OK).decode<InvitePreview>().alarmCount, "a deleted alarm is not counted (kept: $kept)")

            // Another group's alarms are its own.
            val other = owner.createGroup("Other")
            owner.groupAlarm(other)
            assertEquals(1, bob.previewOf(token).expect(OK).decode<InvitePreview>().alarmCount)
        }
    }

    @Test fun theOrbIsTheStoredColourOrTheGroupIdsWithoutTheId() = TestEnv().use { env ->
        env.http {
            val owner = user("own")
            val bob = user("bob")
            val coloured = owner.post("/groups", """{"name":"Coloured","color":4}""").expect(Created).str("groupId")
            assertEquals(4, bob.previewOf(owner.invite(coloured)).expect(OK).decode<InvitePreview>().orb)

            val plain = owner.createGroup("Plain") // made without a colour: the same orb members see, worked out here
            assertEquals(orbIndex(null, plain), bob.previewOf(owner.invite(plain)).expect(OK).decode<InvitePreview>().orb)

            // A colour set later wins.
            owner.patch("/groups/$plain", """{"name":"Plain","baseRevision":"1","color":2}""").expect(OK)
            assertEquals(2, bob.previewOf(owner.invite(plain)).expect(OK).decode<InvitePreview>().orb)
        }
    }

    /** The server's copy of the rule is held to the same examples as the web's and shared/ui's. */
    @Test fun theOrbRuleMatchesTheContractExamples() {
        val orb = ProtocolJson.tolerant.parseToJsonElement(File("../ui-contract/tokens.json").readText()).jsonObject["orb"]!!.jsonObject
        assertEquals(6, orb["palette"]!!.jsonArray.size, "the rule is modulo the palette's size")
        val examples = orb["examples"]!!.jsonArray.map { it.jsonObject }
        assertTrue(examples.isNotEmpty())
        for (e in examples) {
            val color = e["color"]!!.takeUnless { it is JsonNull }?.jsonPrimitive?.int
            val groupId = e["groupId"]!!.jsonPrimitive.content
            assertEquals(e["index"]!!.jsonPrimitive.int, orbIndex(color, groupId), "$groupId / $color")
        }
    }

    /** PRD 5.3: a stranger gets the count, never a definition, and no group ID to key anything on. */
    @Test fun theBodySaysNothingAboutTheAlarmsOrTheGroupsId() = TestEnv().use { env ->
        env.http {
            val owner = user("own")
            val g = owner.createGroup("Family")
            val a = owner.groupAlarm(g, "Secret title")
            val token = owner.invite(g)
            val body = user("bob").previewOf(token).expect(OK)
            assertEquals(setOf("groupName", "inviterDisplayName", "memberCount", "expiresAt", "alreadyMember", "alarmCount", "orb"), body.json.keys)
            for (leak in listOf("Secret title", "07:00", "weekdays", "Asia/Seoul", g, a, token)) assertFalse(leak in body.body, leak)
        }
    }

    @Test fun anEndedInviteStillAnswersAsItDid() = TestEnv().use { env ->
        env.http {
            val owner = user("own")
            val bob = user("bob")
            val g = owner.createGroup()
            owner.groupAlarm(g)

            val revoked = owner.post("/groups/$g/invites", """{"ttlHours":24,"maxUses":5}""").expect(Created)
            owner.delete("/invites/${revoked.str("inviteId")}").expect(NoContent)
            assertEquals("INVITE_EXPIRED", bob.previewOf(revoked.str("token")).expect(Gone).code)

            val expired = owner.invite(g)
            env.clock.advance(25.hours)
            assertEquals("INVITE_EXPIRED", bob.previewOf(expired).expect(Gone).code)
        }
    }

    /**
     * A valid link could otherwise be asked again and again to watch the count change: 30 an hour per account and invite. The
     * failed-guess budget stays what it was, a person on another account or link is not affected, and the audit row holds the
     * route's reference and the code only.
     */
    @Test fun successfulPreviewsAreLimitedPerAccountAndInvite() = TestEnv().use { env ->
        env.http {
            val owner = user("own")
            val g = owner.createGroup()
            owner.groupAlarm(g, "Secret title")
            val token = owner.invite(g)
            val other = owner.invite(g)
            val bob = user("bob")
            repeat(30) { bob.previewOf(token).expect(OK) }
            assertEquals(0, env.count("SELECT count(*) FROM audit_events WHERE action = 'RATE_LIMITED'"), "a success writes no audit row")
            bob.previewOf(token).expect(TooManyRequests, "RATE_LIMITED")

            bob.previewOf(other).expect(OK)             // the same person, another link
            user("cid").previewOf(token).expect(OK)     // another person, the same link
            bob.post("/invites/accept", """{"token":"$token"}""").expect(OK) // joining is not a preview

            val rows = env.db.blockingTx {
                sqlQuery("SELECT coalesce(target_type,''), coalesce(target_ref,''), result FROM audit_events WHERE action = 'RATE_LIMITED'") {
                    listOf(it.getString(1), it.getString(2), it.getString(3)).joinToString("|")
                }
            }
            // The route is kept as audit() keeps every reference: pseudonymised, so the row can hold neither token nor title.
            val row = rows.single().split("|")
            assertEquals("route", row[0])
            assertEquals(Crypto.ref(env.app.keys.audit, "/api/v1/invites/preview"), row[1])
            assertEquals("RATE_LIMITED", row[2])
            for (leak in listOf(token, "Secret title", g)) assertFalse(leak in rows.single(), leak)

            env.clock.advance(1.hours + 1.minutes)
            bob.previewOf(token).expect(OK)
        }
    }
}
