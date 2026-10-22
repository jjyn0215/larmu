package app.larmu.server

import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.server.worker.Housekeeping
import app.larmu.shared.protocol.AckBatchResult
import app.larmu.shared.protocol.AlarmDeviceList
import app.larmu.shared.protocol.ApplyState
import app.larmu.shared.protocol.GroupDetail
import app.larmu.shared.protocol.JobAccepted
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.SuccessionOutcome
import app.larmu.shared.protocol.SuccessionPreview
import app.larmu.shared.protocol.SyncPage
import io.ktor.http.HttpStatusCode
import io.ktor.http.HttpStatusCode.Companion.Accepted
import io.ktor.http.HttpStatusCode.Companion.Forbidden
import io.ktor.http.HttpStatusCode.Companion.NoContent
import io.ktor.http.HttpStatusCode.Companion.NotFound
import io.ktor.http.HttpStatusCode.Companion.OK
import io.ktor.http.HttpStatusCode.Companion.TooManyRequests
import io.ktor.http.HttpStatusCode.Companion.UnprocessableEntity
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.serialization.json.jsonPrimitive

/** Regression tests for the S1-a double review (2026-10-22). Each one failed before its fix. */
class S1aReviewTest {
    private suspend fun Actor.reauth() = post("/sessions/reauth", """{"idToken":"dev:$subject"}""", idem = null).expect(OK)

    private suspend fun Actor.state(alarm: String, device: String) =
        get("/alarms/$alarm/devices").expect(OK).decode<AlarmDeviceList>().devices.single { it.deviceId == device }

    private suspend fun Actor.definitionEvent(alarm: String): String = get("/sync?cursor=0").decode<SyncPage>().events.last {
        it["aggregateId"]!!.jsonPrimitive.content == alarm && it["type"]!!.jsonPrimitive.content == "ALARM_UPSERT"
    }["eventId"]!!.jsonPrimitive.content

    private fun TestEnv.activeOwners(groupId: String): List<String> = db.blockingTx {
        sqlQuery("SELECT user_id FROM memberships WHERE group_id = ? AND role = 'OWNER' AND removed_at IS NULL", UUID.fromString(groupId)) { it.getString(1) }
    }

    private fun participation(optedIn: Boolean, dismiss: Boolean, snooze: Boolean, scope: String, base: Long, confirmed: Boolean = false) =
        """{"optedIn":$optedIn,"snoozeMinutes":5,"dismissScope":"$scope","snoozeScope":"$scope","allowRemoteDismiss":$dismiss,"allowRemoteSnooze":$snooze,""" +
            """"baseRevision":"$base","consentConfirmed":$confirmed}"""

    // ------------------------------------------------------------------ 1. G1 evidence per session, independent of log retention

    @Test fun g1AppliedBelongsToTheSessionThatReportedIt() = TestEnv().use { env ->
        env.http {
            val phone = user("ann"); val tablet = login("ann", installation = "tablet-ann-1")
            val alarm = phone.personalAlarm()
            env.worker().drain()
            tablet.post("/sync/acks", """{"acks":[{"eventId":"${tablet.definitionEvent(alarm)}","status":"APPLIED","appliedRevision":"1"}]}""", idem = null).expect(OK)
            assertEquals(ApplyState.APPLIED, phone.state(alarm, tablet.deviceId).applyState)
            // Same installation logs in again: new session epoch, the old APPLIED no longer says anything.
            val again = login("ann", installation = "tablet-ann-1")
            assertEquals(tablet.deviceId, again.deviceId)
            val stale = phone.state(alarm, tablet.deviceId)
            assertEquals(ApplyState.UNKNOWN, stale.applyState)
            assertNull(stale.appliedRevision)
            // After its snapshot the device reports what it holds; future revisions and foreign alarms are ignored.
            val foreign = user("eve").personalAlarm()
            val result = again.post("/sync/acks", """{"alarms":[{"alarmId":"$alarm","appliedRevision":"1"},{"alarmId":"$alarm","appliedRevision":"9"},""" +
                """{"alarmId":"$foreign","appliedRevision":"1"}]}""", idem = null).expect(OK).decode<AckBatchResult>()
            assertEquals(1, result.alarms); assertEquals(2, result.ignored)
            assertEquals(ApplyState.APPLIED, phone.state(alarm, tablet.deviceId).applyState)
            // Logging out ends that session: the evidence goes with it.
            again.post("/sessions/revoke", """{"scope":"CURRENT"}""").expect(NoContent)
            assertEquals(ApplyState.UNKNOWN, phone.state(alarm, tablet.deviceId).applyState)
        }
    }

    @Test fun g1AppliedSurvivesSyncLogRetention() = TestEnv().use { env ->
        env.http {
            val phone = user("ann"); val tablet = login("ann", installation = "tablet-ann-1")
            val alarm = phone.personalAlarm()
            env.worker().drain()
            tablet.post("/sync/acks", """{"acks":[{"eventId":"${tablet.definitionEvent(alarm)}","status":"APPLIED","appliedRevision":"1"}]}""", idem = null).expect(OK)
            env.clock.advance(31.days)
            Housekeeping(env.app, env.api.rights, null).runOnce()
            assertEquals(0L, env.db.blockingTx { sqlQuery("SELECT count(*) FROM sync_events WHERE aggregate_id = ?", UUID.fromString(alarm)) { it.getLong(1) } }.single())
            val s = phone.state(alarm, tablet.deviceId)
            assertEquals(ApplyState.APPLIED, s.applyState)
            assertEquals(1L, s.appliedRevision)
        }
    }

    // ------------------------------------------------------------------ 2 + 6. succession only on demand, never in reads or exports

    @Test fun successionPreviewIsOwnerOnlyRateLimitedAndNeverExported() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val adm = user("adm"); val mem = user("mem")
            val g = owner.createGroup(); val t = owner.invite(g); adm.join(t); mem.join(t)
            owner.patch("/groups/$g/members/${adm.userId}", """{"role":"ADMIN"}""").expect(OK)
            assertFalse("utoSuccessor" in owner.get("/groups/$g").body || "utoSuccessor" in owner.get("/groups").body)
            val first = owner.get("/groups/$g/succession-preview").expect(OK).decode<SuccessionPreview>()
            assertEquals(SuccessionOutcome.TRANSFER, first.outcome); assertEquals(adm.userId, first.successorUserId)
            adm.get("/groups/$g/succession-preview").expect(Forbidden, "OWNER_REQUIRED")
            user("out").get("/groups/$g/succession-preview").expect(NotFound)
            // Everyone else long inactive → (after the day-long cache) the answer is "archive", with no names.
            env.db.blockingTx { sqlUpdate("UPDATE devices SET last_seen_at = ? WHERE user_id IN (?, ?)", env.clock.now() - 40.days, UUID.fromString(adm.userId), UUID.fromString(mem.userId)) }
            env.clock.advance(25.hours)
            val archive = owner.get("/groups/$g/succession-preview").expect(OK).decode<SuccessionPreview>()
            assertEquals(SuccessionOutcome.ARCHIVE, archive.outcome); assertNull(archive.successorUserId)
            // Polling is cut off: the preview cannot be used to watch someone come back online.
            var limited = false
            repeat(25) { if (!limited && owner.get("/groups/$g/succession-preview").status == TooManyRequests) limited = true }
            assertTrue(limited, "preview must be rate limited")
            // The Owner's own export holds no successor and no other member's ID.
            env.db.blockingTx { sqlUpdate("UPDATE devices SET last_seen_at = ? WHERE user_id = ?", env.clock.now(), UUID.fromString(adm.userId)) }
            owner.reauth()
            val job = owner.post("/account/export", "{}").expect(Accepted).decode<JobAccepted>()
            Housekeeping(env.app, env.api.rights, null).runOnce()
            val body = owner.get("/account/export/${job.jobId}").expect(OK).body
            assertFalse("utoSuccessor" in body || adm.userId in body || mem.userId in body, body)
        }
    }

    @Test fun successionPreviewIsStableForADayUnlessMembershipChanges() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val adm = user("adm"); val mem = user("mem")
            val g = owner.createGroup(); val t = owner.invite(g, uses = 5); adm.join(t); env.clock.advance(1.minutes); mem.join(t)
            owner.patch("/groups/$g/members/${adm.userId}", """{"role":"ADMIN"}""").expect(OK)
            suspend fun preview() = owner.get("/groups/$g/succession-preview").expect(OK).decode<SuccessionPreview>().successorUserId
            assertEquals(adm.userId, preview())
            // Activity alone never changes the answer within a day, so the preview cannot be used to watch someone go quiet or return.
            env.db.blockingTx { sqlUpdate("UPDATE devices SET last_seen_at = ? WHERE user_id = ?", env.clock.now() - 40.days, UUID.fromString(adm.userId)) }
            assertEquals(adm.userId, preview())
            // A membership change (join, leave, role) is not an activity signal: the answer is computed again.
            env.clock.advance(1.minutes); val newcomer = user("new"); newcomer.join(t).expect(OK)
            assertEquals(mem.userId, preview())
            env.db.blockingTx { sqlUpdate("UPDATE devices SET last_seen_at = ? WHERE user_id = ?", env.clock.now() - 40.days, UUID.fromString(mem.userId)) }
            assertEquals(mem.userId, preview())
            env.clock.advance(25.hours)
            assertEquals(newcomer.userId, preview(), "after a day the activity rule applies again")
        }
    }

    // ------------------------------------------------------------------ 3. one lock order: group → membership → users

    /** Holds [groupId]'s row lock on a separate connection while [block] runs, then releases it. */
    private suspend fun <T> TestEnv.holdingGroup(groupId: String, block: suspend (Connection) -> T): T {
        val holder = DriverManager.getConnection(config.jdbcUrl, config.dbUser, config.dbPassword)
        holder.autoCommit = false
        try {
            holder.prepareStatement("SELECT 1 FROM groups WHERE id = ? FOR UPDATE").use { it.setObject(1, UUID.fromString(groupId)); it.executeQuery().close() }
            return block(holder)
        } finally { holder.rollback(); holder.close() }
    }

    /** True if [userId]'s users row can be locked right now (nobody holds it). */
    private fun TestEnv.userRowFree(userId: String): Boolean = DriverManager.getConnection(config.jdbcUrl, config.dbUser, config.dbPassword).use { c ->
        c.autoCommit = false
        try {
            c.prepareStatement("SELECT 1 FROM users WHERE id = ? FOR UPDATE NOWAIT").use { it.setObject(1, UUID.fromString(userId)); it.executeQuery().close() }
            true
        } catch (e: SQLException) {
            if (e.sqlState == "55P03") false else throw e
        } finally { c.rollback() }
    }

    @Test fun deletionAndInviteAcceptTakeTheGroupBeforeTheUser() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val x = user("xen"); val nia = user("nia")
            val g = owner.createGroup(); x.join(owner.invite(g)).expect(OK)
            val token = owner.invite(g)
            x.reauth()
            coroutineScope {
                env.holdingGroup(g) { _ ->
                    val deletion = async(Dispatchers.IO) { x.post("/account/deletion", """{"confirm":true}""").status }
                    val accept = async(Dispatchers.IO) { nia.join(token).status }
                    delay(700)
                    // Both requests wait for the group row and hold no users row meanwhile (no users → group inversion).
                    assertTrue(env.userRowFree(x.userId), "deletion locked its users row before the group")
                    assertTrue(env.userRowFree(nia.userId), "invite accept locked its users row before the group")
                    deletion to accept
                }.let { (deletion, accept) -> assertEquals(listOf(Accepted, OK), listOf(deletion.await(), accept.await())) }
            }
        }
    }

    @Test fun ownerLeavingWhileSuccessorDeletesOrAJoinerAccepts() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val mem = user("mem")
            repeat(3) { round ->
                val x = user("x$round")
                val g = owner.createGroup("D$round"); val t = owner.invite(g)
                mem.join(t); env.clock.advance(1.minutes); x.join(t)
                owner.patch("/groups/$g/members/${x.userId}", """{"role":"ADMIN"}""").expect(OK)
                x.reauth()
                val results = coroutineScope {
                    listOf(async(Dispatchers.IO) { owner.delete("/groups/$g/members/me").status },
                        async(Dispatchers.IO) { x.post("/account/deletion", """{"confirm":true}""").status }).awaitAll()
                }
                assertEquals(listOf(NoContent, Accepted), results, "round $round")
                assertEquals(listOf(mem.userId), env.activeOwners(g), "round $round")
                mem.delete("/groups/$g/members/me").expect(NoContent)
            }
            val g = owner.createGroup("A"); mem.join(owner.invite(g))
            val token = owner.invite(g); val late = user("late")
            env.clock.advance(1.minutes)
            val results = coroutineScope {
                listOf(async(Dispatchers.IO) { owner.delete("/groups/$g/members/me").status }, async(Dispatchers.IO) { late.join(token).status }).awaitAll()
            }
            assertEquals(listOf(NoContent, OK), results)
            assertEquals(listOf(mem.userId), env.activeOwners(g))
        }
    }

    // ------------------------------------------------------------------ 4. restore keeps the chosen successor

    @Test fun restoreReappliesTheChosenSuccessorOrFallsBack() = TestEnv().use { env ->
        env.http {
            val ann = user("ann"); val bob = user("bob"); val cat = user("cat"); val dan = user("dan"); val eve = user("eve")
            val g1 = ann.createGroup("One"); val t1 = ann.invite(g1); bob.join(t1); env.clock.advance(1.minutes); cat.join(t1)
            val g2 = ann.createGroup("Two"); val t2 = ann.invite(g2); eve.join(t2); env.clock.advance(1.minutes); dan.join(t2)
            ann.reauth()
            ann.post("/account/deletion", """{"confirm":true,"successors":[{"groupId":"$g1","userId":"${cat.userId}"},{"groupId":"$g2","userId":"${dan.userId}"}]}""")
                .expect(Accepted)
            assertEquals(listOf(cat.userId), env.activeOwners(g1)); assertEquals(listOf(dan.userId), env.activeOwners(g2))
            env.db.blockingTx { with(env.api.rights) { exportJournal(env.journalDir) } }
            // Restore to a point before the deletion; in g2 dan has left meanwhile (so the choice is no longer valid).
            val annId = UUID.fromString(ann.userId)
            env.db.blockingTx {
                sqlUpdate("DELETE FROM revocation_journal")
                sqlUpdate("UPDATE users SET deletion_status = 'ACTIVE', deletion_requested_at = NULL, account_epoch = account_epoch - 1 WHERE id = ?", annId)
                for (g in listOf(g1, g2)) {
                    sqlUpdate("UPDATE memberships SET role = 'MEMBER' WHERE group_id = ? AND role = 'OWNER'", UUID.fromString(g))
                    sqlUpdate("UPDATE memberships SET role = 'OWNER', removed_at = NULL, membership_epoch = membership_epoch - 1 WHERE group_id = ? AND user_id = ?", UUID.fromString(g), annId)
                }
                sqlUpdate("UPDATE memberships SET removed_at = now(), membership_epoch = membership_epoch + 1 WHERE group_id = ? AND user_id = ?", UUID.fromString(g2), UUID.fromString(dan.userId))
            }
            assertEquals(listOf(ann.userId), env.activeOwners(g1))
            env.db.blockingTx { with(env.api.rights) { reapply(env.api.rights.readJournal(env.journalDir), env.api.accounts) } }
            assertEquals(listOf(cat.userId), env.activeOwners(g1), "the choice survives a restore (not the earlier-joined bob)")
            assertEquals(listOf(eve.userId), env.activeOwners(g2), "an invalid choice falls back to the automatic rule")
            assertFalse(cat.get("/groups/$g1").decode<GroupDetail>().group.archived)
        }
    }

    // ------------------------------------------------------------------ 5. opting out revokes remote consent

    @Test fun optingOutRevokesRemoteConsentSoItNeverComesBack() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob")
            val g = owner.createGroup(); bob.join(owner.invite(g)); val alarm = owner.groupAlarm(g)
            val on = bob.participate(alarm).expect(OK).decode<ParticipationDto>()
            // An older client echoes its consent and group scopes while opting out: the server turns them off anyway.
            val off = bob.put("/alarms/$alarm/participation", participation(false, true, true, "CONSENTED_GROUP", on.revision)).expect(OK).decode<ParticipationDto>()
            assertFalse(off.optedIn || off.allowRemoteDismiss || off.allowRemoteSnooze)
            assertEquals(listOf("SELF_DEVICES", "SELF_DEVICES"), listOf(off.dismissScope.name, off.snoozeScope.name))
            assertEquals(on.dismissConsentEpoch + 1, off.dismissConsentEpoch); assertEquals(on.snoozeConsentEpoch + 1, off.snoozeConsentEpoch)
            val journaled = env.db.blockingTx { sqlQuery("SELECT count(*) FROM revocation_journal WHERE kind = 'CONSENT_REVOKED' AND subject_id = ?", alarm) { it.getLong(1) } }.single()
            assertEquals(2L, journaled)
            // Opting in again starts from no consent; the web cannot grant it.
            val browser = web("bob")
            val back = browser.put("/alarms/$alarm/participation", participation(true, false, false, "SELF_DEVICES", off.revision)).expect(OK).decode<ParticipationDto>()
            assertFalse(back.allowRemoteDismiss || back.allowRemoteSnooze)
            // A row left opted-out with consent still on (before this fix) is treated as consent OFF.
            env.db.blockingTx {
                sqlUpdate("UPDATE participations SET opted_in = false, allow_remote_dismiss = true WHERE alarm_id = ? AND user_id = ?", UUID.fromString(alarm), UUID.fromString(bob.userId))
            }
            browser.put("/alarms/$alarm/participation", participation(true, true, false, "SELF_DEVICES", back.revision)).expect(Forbidden, "WEB_GRANT_NOT_SUPPORTED")
            bob.put("/alarms/$alarm/participation", participation(true, true, false, "SELF_DEVICES", back.revision)).expect(UnprocessableEntity, "CONSENT_CONFIRMATION_REQUIRED")
            val regranted = bob.put("/alarms/$alarm/participation", participation(true, true, false, "SELF_DEVICES", back.revision, confirmed = true)).expect(OK).decode<ParticipationDto>()
            assertTrue(regranted.dismissConsentEpoch > off.dismissConsentEpoch, "a re-grant is a new epoch")
        }
    }
}
