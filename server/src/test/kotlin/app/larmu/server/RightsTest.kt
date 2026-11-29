package app.larmu.server

import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.server.worker.Housekeeping
import app.larmu.shared.protocol.AccountExport
import app.larmu.shared.protocol.GroupDetail
import app.larmu.shared.protocol.JobAccepted
import app.larmu.shared.protocol.JobStatus
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.ProtocolJson
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** FR-016/019, PRD 5.3 권리·삭제, 6.7 철회 원장 재적용, NFR-008/009 감사 최소화. */
class RightsTest {
    private suspend fun Actor.reauth() = post("/sessions/reauth", """{"idToken":"dev:$subject"}""", idem = null).expect(HttpStatusCode.OK)

    @Test fun exportContainsOnlyOwnDataAndExpires() = TestEnv().use { env ->
        env.http {
            val ann = user("ann"); val bob = user("bob")
            val g = ann.createGroup(); bob.join(ann.invite(g))
            val a = ann.groupAlarm(g)
            ann.participate(a); bob.participate(a)
            ann.personalAlarm("Private")
            ann.post("/account/export", "{}").expect(HttpStatusCode.Unauthorized, "REAUTH_REQUIRED")
            ann.reauth()
            val job = ann.post("/account/export", "{}").expect(HttpStatusCode.Accepted).decode<JobAccepted>()
            ann.get("/account/export/${job.jobId}").expect(HttpStatusCode.Accepted)
            Housekeeping(env.app, env.api.rights, null).runOnce()
            val export = ann.get("/account/export/${job.jobId}").expect(HttpStatusCode.OK)
            val body = export.body
            val parsed = export.decode<AccountExport>()
            assertEquals(1, parsed.personalAlarms.size)
            assertEquals(listOf(ann.userId), parsed.participations.map { it.userId }.distinct())
            assertTrue(bob.userId !in body, "no other member's data")
            assertTrue("fcm-token" !in body && "las_" !in body, "no tokens")
            assertTrue(export.headers["Content-Disposition"]!!.contains("attachment"))
            bob.get("/account/export/${job.jobId}").expect(HttpStatusCode.Unauthorized)
            bob.reauth(); bob.get("/account/export/${job.jobId}").expect(HttpStatusCode.NotFound)
            env.clock.advance(61.minutes)
            ann.reauth()
            ann.get("/account/export/${job.jobId}").expect(HttpStatusCode.Gone, "EXPORT_EXPIRED")
        }
    }

    @Test fun deletionRevokesImmediatelyHandsOverAndPurges() = TestEnv().use { env ->
        env.http {
            val ann = user("ann"); val bob = user("bob"); val cat = user("cat")
            val withSuccessor = ann.createGroup("Succession"); bob.join(ann.invite(withSuccessor))
            val noSuccessor = ann.createGroup("Orphan"); cat.join(ann.invite(noSuccessor))
            // D1: cat has not been seen for 31 days, so the automatic succession skips cat and archives "Orphan".
            env.db.blockingTx { sqlUpdate("UPDATE devices SET last_seen_at = ? WHERE user_id = ?", env.clock.now() - 31.days, UUID.fromString(cat.userId)) }
            val orphanAlarm = ann.groupAlarm(noSuccessor)
            ann.personalAlarm()
            val tablet = login("ann", installation = "tablet-ann-1")
            ann.post("/account/deletion", """{"confirm":true}""").expect(HttpStatusCode.Unauthorized, "REAUTH_REQUIRED")
            ann.reauth()
            ann.post("/account/deletion", """{"confirm":false}""").expect(HttpStatusCode.BadRequest)
            val job = ann.post("/account/deletion", """{"confirm":true}""").expect(HttpStatusCode.Accepted).decode<JobAccepted>()
            // Immediate: every session of the account is gone (FR-016).
            ann.get("/devices").expect(HttpStatusCode.Unauthorized)
            tablet.get("/devices").expect(HttpStatusCode.Unauthorized)
            device("ann", installation = "install-ann-9").expect(HttpStatusCode.Forbidden, "ACCOUNT_DELETION_PENDING")
            // Ownership went to the active member (D1 automatic succession); the other group is archived and its alarm tombstoned.
            assertEquals("OWNER", bob.get("/groups/$withSuccessor").decode<GroupDetail>().group.role.name)
            val orphan = cat.get("/groups/$noSuccessor").decode<GroupDetail>()
            assertTrue(orphan.group.archived)
            assertTrue(cat.get("/alarms/$orphanAlarm").json["definition"].toString().contains("deletedAt"))
            // Status is readable with the one-time token only, also after revocation.
            call(HttpMethod.Get, "/account/deletion/${job.jobId}").expect(HttpStatusCode.NotFound)
            val status = call(HttpMethod.Get, "/account/deletion/${job.jobId}", extra = mapOf("X-Deletion-Token" to job.statusToken!!)).decode<JobStatus>()
            assertEquals("PENDING", status.status)
            // The purge waits until the tablet's SESSION_REVOKED has been delivered (review M-6).
            Housekeeping(env.app, env.api.rights, null).runOnce()
            assertEquals("PENDING", call(HttpMethod.Get, "/account/deletion/${job.jobId}", extra = mapOf("X-Deletion-Token" to job.statusToken!!)).decode<JobStatus>().status)
            env.worker().drain()
            Housekeeping(env.app, env.api.rights, null).runOnce()
            val done = call(HttpMethod.Get, "/account/deletion/${job.jobId}", extra = mapOf("X-Deletion-Token" to job.statusToken!!)).decode<JobStatus>()
            assertEquals("COMPLETED", done.status)
            assertEquals(listOf("REVOKED", "SERVER_DATA_DELETED", "AUTH_ACCOUNT_DELETED"), done.steps)
            assertEquals(listOf("ann"), env.admin.deleted, "Firebase account deleted through AuthAdmin")
            val left = env.db.blockingTx {
                sqlQuery("""SELECT (SELECT count(*) FROM devices WHERE user_id = ?) + (SELECT count(*) FROM sessions WHERE user_id = ?) +
                    (SELECT count(*) FROM memberships WHERE user_id = ?) + (SELECT count(*) FROM alarms WHERE owner_user_id = ?) +
                    (SELECT count(*) FROM sync_events WHERE user_id = ?) + (SELECT count(*) FROM participations WHERE user_id = ?)""",
                    *Array(6) { UUID.fromString(ann.userId) }) { it.getLong(1) }
            }.single()
            assertEquals(0, left)
            val tombstone = env.db.blockingTx { sqlQuery("SELECT auth_subject, email, display_name, deletion_status FROM users WHERE id = ?", UUID.fromString(ann.userId)) {
                listOf(it.getString(1), it.getString(2), it.getString(3), it.getString(4)) } }.single()
            assertEquals(listOf(null, null, null, "DELETED"), tombstone)
            assertTrue(bob.get("/groups/$withSuccessor").decode<GroupDetail>().members.none { it.userId == ann.userId })
            // A new enrollment with the same Google account is a new, empty user.
            assertTrue(enroll("ann").expect(HttpStatusCode.OK).str("userId") != ann.userId)
        }
    }

    @Test fun revocationJournalIsExportedAndReappliedAfterRestore() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob")
            val g = owner.createGroup(); bob.join(owner.invite(g))
            val a = owner.groupAlarm(g)
            bob.participate(a).expect(HttpStatusCode.OK)
            val tablet = login("bob", installation = "tablet-bob-1")
            env.clock.current = FIRST_PLANNED + 10.seconds
            owner.participate(a).expect(HttpStatusCode.OK)
            bob.post("/alarms/$a/consents/revoke", """{"type":"BOTH"}""").expect(HttpStatusCode.OK)
            tablet.post("/sessions/revoke", """{"scope":"CURRENT"}""").expect(HttpStatusCode.NoContent)
            Housekeeping(env.app, env.api.rights, null).runOnce()
            val lines = env.journalDir.listFiles()!!.flatMap { it.readLines() }
            assertTrue(lines.any { "CONSENT_REVOKED" in it } && lines.any { "SESSION_REVOKED" in it }, "$lines")
            assertTrue(lines.none { "fcm-token" in it || "@" in it }, "journal carries IDs/epochs only")
            // Simulate a restore to a point before the revocations: consent back ON with old epochs, tablet session alive.
            val bobId = UUID.fromString(bob.userId); val alarmId = UUID.fromString(a)
            env.db.blockingTx {
                sqlUpdate("UPDATE participations SET allow_remote_dismiss = true, allow_remote_snooze = true, dismiss_scope = 'CONSENTED_GROUP', " +
                    "snooze_scope = 'CONSENTED_GROUP', dismiss_consent_epoch = 1, snooze_consent_epoch = 1 WHERE alarm_id = ? AND user_id = ?", alarmId, bobId)
                sqlUpdate("UPDATE sessions SET revoked_at = NULL, revoked_reason = NULL WHERE device_id = ?", UUID.fromString(tablet.deviceId))
                sqlUpdate("UPDATE devices SET session_epoch = session_epoch - 1 WHERE id = ?", UUID.fromString(tablet.deviceId))
            }
            tablet.get("/devices").expect(HttpStatusCode.OK)
            val entries = env.api.rights.readJournal(env.journalDir)
            val applied = env.db.blockingTx { with(env.api.rights) { reapply(entries, env.api.accounts) } }
            assertTrue(applied >= 2)
            // S1-d5: a re-applied revocation is not a renewable 401 either (closest reason; the journal keeps none).
            tablet.get("/devices").expect(HttpStatusCode.Unauthorized, "SESSION_REVOKED")
            val p = bob.get("/alarms/$a").json["participation"].toString().let { ProtocolJson.tolerant.decodeFromString(ParticipationDto.serializer(), it) }
            assertEquals(false, p.allowRemoteDismiss); assertEquals(false, p.allowRemoteSnooze)
            assertTrue(p.dismissConsentEpoch >= 2 && p.snoozeConsentEpoch >= 2, "$p")
            // Re-applying again is a no-op (idempotent).
            assertEquals(0, env.db.blockingTx { with(env.api.rights) { reapply(entries, env.api.accounts) } })
        }
    }

    @Test fun auditRowsHoldNoRawIdentifiers() = TestEnv().use { env ->
        env.http {
            val ann = user("ann"); val bob = user("bob")
            val g = ann.createGroup(); val token = ann.invite(g); bob.join(token)
            bob.post("/groups/$g/invites", "{}").expect(HttpStatusCode.Forbidden)
            val rows = env.db.blockingTx { sqlQuery("SELECT action, coalesce(actor_ref,''), coalesce(target_ref,''), result FROM audit_events") { (1..4).joinToString("|") { i -> it.getString(i) } } }
            assertTrue(rows.size >= 5, "$rows")
            val text = rows.joinToString("\n")
            for (secret in listOf(ann.userId, bob.userId, g, token, "ann@dev.invalid", ann.token!!)) assertTrue(secret !in text, "audit leaked $secret")
            assertTrue(rows.any { it.startsWith("AUTHZ_DENIED") })
        }
    }

    /**
     * PRD rev 9 (5.3): an account made without the age check has no age fields in its data and export; an older account keeps
     * them as they were; deleting the account clears them with the rest.
     */
    @Test fun ageFieldsInDataAndExportAndAfterDeletion() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            enroll("dan", age = true).expect(HttpStatusCode.OK)
            val dan = login("dan")
            suspend fun Actor.exported(): String {
                reauth()
                val job = post("/account/export", "{}").expect(HttpStatusCode.Accepted).decode<JobAccepted>()
                Housekeeping(env.app, env.api.rights, null).runOnce()
                return get("/account/export/${job.jobId}").expect(HttpStatusCode.OK).body
            }
            for (body in listOf(ann.exported(), ann.get("/account/data").expect(HttpStatusCode.OK).body)) {
                assertTrue("age16ConfirmedAt" !in body && "agePolicyVersion" !in body, body)
            }
            for (body in listOf(dan.exported(), dan.get("/account/data").expect(HttpStatusCode.OK).body)) {
                assertTrue("\"age16ConfirmedAt\"" in body && "\"agePolicyVersion\":\"2026-10\"" in body, body)
            }
            dan.post("/account/deletion", """{"confirm":true}""").expect(HttpStatusCode.Accepted)
            env.worker().drain()
            Housekeeping(env.app, env.api.rights, null).runOnce()
            val age = env.db.blockingTx {
                sqlQuery("SELECT age16_confirmed_at, age_policy_version, deletion_status FROM users WHERE id = ?", UUID.fromString(dan.userId)) {
                    listOf(it.getObject(1), it.getObject(2), it.getString(3)) }
            }.single()
            assertEquals(listOf<Any?>(null, null, "DELETED"), age)
        }
    }
}

