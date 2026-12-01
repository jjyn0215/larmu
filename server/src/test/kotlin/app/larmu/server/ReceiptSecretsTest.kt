package app.larmu.server

import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.server.http.ApiException
import app.larmu.server.http.encode
import app.larmu.server.service.ReceiptSeal
import app.larmu.server.service.idempotent
import app.larmu.server.service.unsealReceipts
import app.larmu.server.worker.Housekeeping
import app.larmu.shared.protocol.InviteCreated
import app.larmu.shared.protocol.JobAccepted
import app.larmu.shared.protocol.ProtocolJson
import io.ktor.http.HttpStatusCode
import kotlinx.datetime.Instant
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.serializer
import java.io.File
import java.util.UUID
import java.util.jar.JarFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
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

    private val inviteBody = """{"ttlHours":24,"maxUses":1}"""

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

    @Test fun legacyClearReceiptIsSealedOnceByHousekeepingAndStillReplays() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val g = ann.createGroup()
            val key = newKey()
            val first = ann.post("/groups/$g/invites", inviteBody, idem = key).expect(HttpStatusCode.Created)
            val token = first.decode<InviteCreated>().token
            env.setReceiptBody(ann.userId, key, first.body) // as written before sealing existed
            Housekeeping(env.app, env.api.rights, null).runOnce()
            val sealed = env.receiptBody(ann.userId, key)
            assertFalse(sealed.contains(token), "housekeeping seals the legacy row")
            // A second pass (same process or a restart) leaves a sealed row alone: no re-seal, no double seal.
            Housekeeping(env.app, env.api.rights, null).runOnce()
            assertEquals(sealed, env.receiptBody(ann.userId, key))
            val replay = ann.post("/groups/$g/invites", inviteBody, idem = key).expect(HttpStatusCode.Created)
            assertEquals(first.body, replay.body)
            assertEquals(1, env.invites(g))
        }
    }

    @Test fun sealedBodyMovedToAnotherKeyOrUserIsNotReplayed() = TestEnv().use { env ->
        env.http {
            val ann = user("ann"); val bob = user("bob")
            val g = ann.createGroup(); bob.join(ann.invite(g)).expect(HttpStatusCode.OK)
            ann.patch("/groups/$g/members/${bob.userId}", """{"role":"ADMIN"}""").expect(HttpStatusCode.OK)
            val k1 = newKey(); val k2 = newKey()
            ann.post("/groups/$g/invites", inviteBody, idem = k1).expect(HttpStatusCode.Created)
            ann.post("/groups/$g/invites", inviteBody, idem = k2).expect(HttpStatusCode.Created)
            bob.post("/groups/$g/invites", inviteBody, idem = k1).expect(HttpStatusCode.Created) // same key, bob's own receipt
            val before = env.invites(g)
            // Bound to its own key and its own user; an unreadable receipt is not re-run (no extra link).
            env.setReceiptBody(ann.userId, k2, env.receiptBody(ann.userId, k1))
            ann.post("/groups/$g/invites", inviteBody, idem = k2).expect(HttpStatusCode.Gone, "IDEMPOTENCY_RECEIPT_UNREADABLE")
            env.setReceiptBody(bob.userId, k1, env.receiptBody(ann.userId, k1))
            bob.post("/groups/$g/invites", inviteBody, idem = k1).expect(HttpStatusCode.Gone, "IDEMPOTENCY_RECEIPT_UNREADABLE")
            assertEquals(before, env.invites(g))
        }
    }

    @Test fun anotherMasterKeyCannotOpenTheReceipt() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val g = ann.createGroup()
            val key = newKey()
            ann.post("/groups/$g/invites", inviteBody, idem = key).expect(HttpStatusCode.Created)
            val userId = UUID.fromString(ann.userId)
            val hash = env.db.blockingTx {
                sqlQuery("SELECT request_hash FROM action_receipts WHERE user_id = ? AND idem_key = ?", userId, key) { it.getString(1) }
            }.single()
            val rotated = Keys(ByteArray(32) { 9 }).receipt
            val e = assertFailsWith<ApiException> {
                env.db.blockingTx { idempotent(userId, key, hash, env.clock.now(), rotated, "req-test") { error("a replay never runs the write again") } }
            }
            assertEquals(HttpStatusCode.Gone, e.status); assertEquals("IDEMPOTENCY_RECEIPT_UNREADABLE", e.code)
            assertEquals(1, env.invites(g))
        }
    }

    @Test fun unsealForRollbackRestoresTheClearBody() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val g = ann.createGroup()
            val key = newKey(); val other = newKey()
            val first = ann.post("/groups/$g/invites", inviteBody, idem = key).expect(HttpStatusCode.Created)
            ann.post("/groups/$g/invites", inviteBody, idem = other).expect(HttpStatusCode.Created)
            env.setReceiptBody(ann.userId, other, ReceiptSeal.seal(Keys(ByteArray(32) { 9 }).receipt, UUID.fromString(ann.userId), other, "{}"))
            assertEquals(1 to 1, env.db.blockingTx { unsealReceipts(env.app.keys.receipt) }, "one opened, the unreadable one left as it was")
            assertEquals(first.body, env.receiptBody(ann.userId, key), "what an image without sealing replays")
            assertTrue(env.receiptBody(ann.userId, other).startsWith("sealed:"))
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

    @Test fun needsSealFindsSecretMembersOnly() {
        assertTrue(ReceiptSeal.needsSeal(buildJsonObject { putJsonObject("invite") { put("inviteId", "i"); put("token", "t") } }.toString()), "nested")
        assertTrue(ReceiptSeal.needsSeal("""{"jobId":"j","statusToken":"s"}"""))
        val accepted = JobAccepted("j", "PENDING", null, Instant.parse("2026-10-23T00:00:00Z"))
        assertFalse(ReceiptSeal.needsSeal(encode(accepted)), "statusToken null or omitted as the server encodes it: ${encode(accepted)}")
        assertFalse(ReceiptSeal.needsSeal("""{"jobId":"j","statusToken":null}"""))
        assertFalse(ReceiptSeal.needsSeal("""{"jobId":"j"}"""))
        assertFalse(ReceiptSeal.needsSeal("""{"hasPushToken":true}"""))
        // A user-chosen title cannot fake a member: its quotes are escaped.
        assertFalse(ReceiptSeal.needsSeal(buildJsonObject { put("title", "a\",\"token\":\"b") }.toString()))
        assertNotEquals(
            ReceiptSeal.seal(ByteArray(32) { 1 }, UUID(0, 1), "k-12345678", "{}"),
            ReceiptSeal.seal(ByteArray(32) { 1 }, UUID(0, 1), "k-12345678", "{}"), "random nonce",
        )
    }

    /**
     * Guard: every String or String-list member of a shared protocol DTO named like a secret (token(s), link(s), url(s),
     * secret(s), code(s)) is either sealed by [ReceiptSeal] when it appears in a receipt, or listed here with the reason.
     */
    @Test fun secretLikeProtocolFieldsAreSealedOrAllowed() {
        val allowed = mapOf(
            "ApiError.code" to "error code, not a secret; a failed write rolls back and leaves no receipt",
            // M10 QR sign-in: POST /pairings has no session, so no Idempotency-Key receipt — its answer is never stored.
            "PairingCreated.pollSecret" to "answer of POST /pairings (no session, no receipt); the server keeps its SHA-256 only",
            "PairingCreated.code" to "answer of POST /pairings (no receipt); two digits shown on the PC, not a secret alone",
            "PairingApprove.code" to "request field: a receipt keeps the request's hash, never its body",
        )
        val found = secretLikeFields(protocolDescriptors())
        assertTrue("InviteCreated.token" in found && "JobAccepted.statusToken" in found && "ApiError.code" in found, "scan found: $found")
        val unsealed = found.filterValues { isList -> isList }.keys + found.filter { (name, isList) ->
            !isList && !ReceiptSeal.needsSeal("""{"${name.substringAfter('.')}":"x"}""")
        }.keys
        assertEquals(emptySet(), unsealed - allowed.keys, "secret-like fields that a receipt would keep in clear")
        assertEquals(emptySet(), allowed.keys - found.keys, "stale allow-list entries")
    }

    private fun protocolDescriptors(): List<SerialDescriptor> {
        val anchor = InviteCreated::class.java
        val pkg = anchor.packageName
        val dir = pkg.replace('.', '/')
        val location = File(anchor.protectionDomain.codeSource.location.toURI())
        val files = if (location.isDirectory) location.resolve(dir).listFiles().orEmpty().map { it.name }
        else JarFile(location).use { jar ->
            jar.entries().toList().map { it.name }.filter { it.startsWith("$dir/") && '/' !in it.removePrefix("$dir/") }.map { it.substringAfterLast('/') }
        }
        return files.filter { it.endsWith(".class") && "\$\$serializer" !in it && !it.endsWith("\$Companion.class") }
            .mapNotNull { runCatching { Class.forName("$pkg.${it.removeSuffix(".class")}", false, anchor.classLoader) }.getOrNull() }
            .mapNotNull { runCatching { serializer(it).descriptor }.getOrNull() }
    }

    /** "Class.member" → whether it is a list of strings (false: a single string), reached from [roots] through nested types. */
    private fun secretLikeFields(roots: List<SerialDescriptor>): Map<String, Boolean> {
        val secretLike = Regex("(?i).*(token|link|url|secret|code)s?")
        val seen = HashSet<String>()
        val found = sortedMapOf<String, Boolean>()
        fun walk(d: SerialDescriptor) {
            if (!seen.add(d.serialName)) return
            for (i in 0 until d.elementsCount) {
                val e = d.getElementDescriptor(i)
                val list = e.kind == StructureKind.LIST && e.getElementDescriptor(0).kind == PrimitiveKind.STRING
                if (d.kind == StructureKind.CLASS && (e.kind == PrimitiveKind.STRING || list) && secretLike.matches(d.getElementName(i))) {
                    found["${d.serialName.substringAfterLast('.').removeSuffix("?")}.${d.getElementName(i)}"] = list
                }
                walk(e)
            }
        }
        roots.forEach(::walk)
        return found
    }
}
