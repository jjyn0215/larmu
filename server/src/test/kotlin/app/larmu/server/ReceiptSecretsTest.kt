package app.larmu.server

import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.server.service.ReceiptSeal
import app.larmu.server.worker.Housekeeping
import app.larmu.shared.protocol.InviteCreated
import app.larmu.shared.protocol.JobAccepted
import app.larmu.shared.protocol.ProtocolJson
import io.ktor.http.HttpStatusCode
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Idempotency receipts must not keep bearer secrets in clear (PRD 8 초대 토큰 서버 HMAC 저장): the invite token and the
 * deletion status token are the only secrets a receipted write returns (sessions and CSRF are not receipted, export has no link).
 */
class ReceiptSecretsTest {
    private suspend fun Actor.reauth() = post("/sessions/reauth", """{"idToken":"dev:$subject"}""", idem = null).expect(HttpStatusCode.OK)

    private fun TestEnv.receiptBody(userId: String, key: String): String = db.blockingTx {
        sqlQuery("SELECT response_body FROM action_receipts WHERE user_id = ? AND idem_key = ?", UUID.fromString(userId), key) { it.getString(1) }
    }.single()

    private fun TestEnv.setReceiptBody(userId: String, key: String, body: String) = db.blockingTx {
        sqlUpdate("UPDATE action_receipts SET response_body = ? WHERE user_id = ? AND idem_key = ?", body, UUID.fromString(userId), key)
    }

    private fun TestEnv.invites(groupId: String): Long = db.blockingTx {
        sqlQuery("SELECT count(*) FROM invites WHERE group_id = ?", UUID.fromString(groupId)) { it.getLong(1) }
    }.single()

    @Test fun inviteReceiptKeepsNoTokenAndReplaysTheSameLink() = TestEnv().use { env ->
        env.http {
            val ann = user("ann"); val bob = user("bob")
            val groupKey = newKey()
            val g = ann.post("/groups", """{"name":"Family"}""", idem = groupKey).expect(HttpStatusCode.Created).str("groupId")
            assertTrue(env.receiptBody(ann.userId, groupKey).startsWith("{"), "a receipt without a secret stays as it was")
            val key = newKey(); val body = """{"ttlHours":24,"maxUses":2}"""
            val first = ann.post("/groups/$g/invites", body, idem = key).expect(HttpStatusCode.Created)
            val created = first.decode<InviteCreated>()
            assertFalse(env.receiptBody(ann.userId, key).contains(created.token), "the receipt row holds the invite token in clear")
            // Same key again: the stored answer with the same token, no second invite.
            val replay = ann.post("/groups/$g/invites", body, idem = key).expect(HttpStatusCode.Created)
            assertEquals("true", replay.headers["Idempotency-Replayed"])
            assertEquals(first.body, replay.body)
            assertEquals(1, env.invites(g))
            bob.join(replay.decode<InviteCreated>().token).expect(HttpStatusCode.OK)
        }
    }

    @Test fun deletionReceiptKeepsNoStatusToken() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            ann.reauth()
            val key = newKey()
            val job = ann.post("/account/deletion", """{"confirm":true}""", idem = key).expect(HttpStatusCode.Accepted).decode<JobAccepted>()
            val stored = env.receiptBody(ann.userId, key)
            assertFalse(stored.contains(job.statusToken!!), "the receipt row holds the deletion status token in clear")
            // A concurrent duplicate (the only replay left once the sessions are revoked) still gets the same token back.
            val opened = ReceiptSeal.open(env.app.keys.receipt, UUID.fromString(ann.userId), key, stored)!!
            assertEquals(job.statusToken, ProtocolJson.tolerant.decodeFromString(JobAccepted.serializer(), opened).statusToken)
        }
    }

    @Test fun legacyClearReceiptIsSealedByHousekeepingAndStillReplays() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val g = ann.createGroup()
            val key = newKey(); val body = """{"ttlHours":24,"maxUses":1}"""
            val first = ann.post("/groups/$g/invites", body, idem = key).expect(HttpStatusCode.Created)
            val token = first.decode<InviteCreated>().token
            env.setReceiptBody(ann.userId, key, first.body) // as written before sealing existed
            Housekeeping(env.app, env.api.rights, null).runOnce()
            assertFalse(env.receiptBody(ann.userId, key).contains(token), "housekeeping seals the legacy row")
            val replay = ann.post("/groups/$g/invites", body, idem = key).expect(HttpStatusCode.Created)
            assertEquals(first.body, replay.body)
            assertEquals(1, env.invites(g))
        }
    }

    @Test fun sealedBodyMovedToAnotherReceiptIsNotReplayed() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val g = ann.createGroup()
            val body = """{"ttlHours":24,"maxUses":1}"""
            val k1 = newKey(); val k2 = newKey()
            ann.post("/groups/$g/invites", body, idem = k1).expect(HttpStatusCode.Created)
            ann.post("/groups/$g/invites", body, idem = k2).expect(HttpStatusCode.Created)
            env.setReceiptBody(ann.userId, k2, env.receiptBody(ann.userId, k1))
            // Bound to its own user and key; an unreadable receipt is not re-run (no extra link).
            ann.post("/groups/$g/invites", body, idem = k2).expect(HttpStatusCode.Gone, "IDEMPOTENCY_RECEIPT_UNREADABLE")
            assertEquals(2, env.invites(g))
        }
    }

    @Test fun exportReceiptHasNoSecretToSeal() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            ann.reauth()
            val job = ann.post("/account/export", "{}").expect(HttpStatusCode.Accepted).decode<JobAccepted>()
            assertNull(job.statusToken, "export is fetched with the re-authenticated session, not with a link token")
        }
    }
}
