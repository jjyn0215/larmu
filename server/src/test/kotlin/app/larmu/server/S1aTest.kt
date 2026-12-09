package app.larmu.server

import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.server.worker.Housekeeping
import app.larmu.server.worker.Listener
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.ReconsentCas
import app.larmu.shared.protocol.AlarmDeviceList
import app.larmu.shared.protocol.AlarmDto
import app.larmu.shared.protocol.ApiError
import app.larmu.shared.protocol.ApplyState
import app.larmu.shared.protocol.DeviceList
import app.larmu.shared.protocol.GroupDetail
import app.larmu.shared.protocol.GroupOccurrencesPage
import app.larmu.shared.protocol.InviteList
import app.larmu.shared.protocol.JobAccepted
import app.larmu.shared.protocol.JobStatus
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.SuccessionPreview
import app.larmu.shared.protocol.SyncFetchReason
import app.larmu.shared.protocol.SyncPage
import app.larmu.shared.protocol.UtcInstantSerializer
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpStatusCode.Companion.Accepted
import io.ktor.http.HttpStatusCode.Companion.BadRequest
import io.ktor.http.HttpStatusCode.Companion.Conflict
import io.ktor.http.HttpStatusCode.Companion.Created
import io.ktor.http.HttpStatusCode.Companion.Forbidden
import io.ktor.http.HttpStatusCode.Companion.Gone
import io.ktor.http.HttpStatusCode.Companion.NoContent
import io.ktor.http.HttpStatusCode.Companion.NotFound
import io.ktor.http.HttpStatusCode.Companion.OK
import io.ktor.http.HttpStatusCode.Companion.Unauthorized
import io.ktor.http.HttpStatusCode.Companion.UnprocessableEntity
import io.ktor.utils.io.readUTF8Line
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.postgresql.PGConnection

/** S1-a server work (docs/s1-verification.md): G1/G2/G4/G5/G6/G8/G10, D1 ownership succession, D4, D9. */
class S1aTest {
    private suspend fun Actor.reauth() = post("/sessions/reauth", """{"idToken":"dev:$subject"}""", idem = null).expect(OK)

    /** Durable SYNC_FETCH_HINT payloads of [reason] in the user's log. */
    private fun TestEnv.hints(userId: String, reason: String): List<JsonObject> = db.blockingTx {
        sqlQuery("SELECT payload FROM sync_events WHERE user_id = ? AND type = 'SYNC_FETCH_HINT' ORDER BY event_seq", UUID.fromString(userId)) { it.getString(1) }
    }.map { ProtocolJson.tolerant.parseToJsonElement(it).jsonObject }.filter { it["reason"]!!.jsonPrimitive.content == reason }

    private fun TestEnv.lastSeen(userId: String, at: Instant) =
        db.blockingTx { sqlUpdate("UPDATE devices SET last_seen_at = ? WHERE user_id = ?", at, UUID.fromString(userId)) }

    private fun TestEnv.activeOwners(groupId: String): List<String> = db.blockingTx {
        sqlQuery("SELECT user_id FROM memberships WHERE group_id = ? AND role = 'OWNER' AND removed_at IS NULL", UUID.fromString(groupId)) { it.getString(1) }
    }

    private suspend fun Actor.latestDefinitionEvent(alarmId: String): String =
        get("/sync?cursor=0").decode<SyncPage>().events.last {
            it["aggregateId"]!!.jsonPrimitive.content == alarmId && it["type"]!!.jsonPrimitive.content in setOf("ALARM_UPSERT", "ALARM_DELETE")
        }["eventId"]!!.jsonPrimitive.content

    private suspend fun Actor.ack(eventId: String, status: String, applied: Long? = null) =
        post("/sync/acks", """{"acks":[{"eventId":"$eventId","status":"$status"${applied?.let { ",\"appliedRevision\":\"$it\"" } ?: ""}}]}""", idem = null).expect(OK)

    private fun participation(optedIn: Boolean, dismiss: Boolean, snooze: Boolean, dScope: String, sScope: String, base: Long, confirmed: Boolean = false) =
        """{"optedIn":$optedIn,"snoozeMinutes":5,"dismissScope":"$dScope","snoozeScope":"$sScope","allowRemoteDismiss":$dismiss,"allowRemoteSnooze":$snooze,""" +
            """"baseRevision":"$base","consentConfirmed":$confirmed}"""

    // ------------------------------------------------------------------ G1

    @Test fun g1ApplyStatePerOwnDevice() = TestEnv().use { env ->
        env.http {
            val phone = user("ann")
            val tablet = login("ann", installation = "tablet-ann-1")
            val browser = web("ann")
            val alarm = phone.personalAlarm()
            suspend fun states(by: Actor = phone) = by.get("/alarms/$alarm/devices").expect(OK).decode<AlarmDeviceList>().devices.associateBy { it.deviceId }
            var s = states()
            assertEquals(setOf(phone.deviceId, tablet.deviceId), s.keys, "own alarm-capable devices only, no browser row")
            assertTrue(s.getValue(phone.deviceId).current)
            assertEquals(ApplyState.PENDING, s.getValue(tablet.deviceId).applyState, "saved, not delivered yet")
            assertEquals(ApplyState.UNKNOWN, s.getValue(phone.deviceId).applyState, "origin device is not pushed and has not ACKed")
            env.worker().drain()
            assertEquals(ApplyState.SENT, states().getValue(tablet.deviceId).applyState, "delivered is not applied")
            val first = tablet.latestDefinitionEvent(alarm)
            tablet.ack(first, "APPLIED", 1)
            phone.ack(first, "RECEIVED")
            s = states(browser)
            assertEquals(ApplyState.APPLIED, s.getValue(tablet.deviceId).applyState)
            assertEquals(1L, s.getValue(tablet.deviceId).appliedRevision)
            assertNotNull(s.getValue(tablet.deviceId).updatedAt)
            assertEquals(ApplyState.SENT, s.getValue(phone.deviceId).applyState)
            user("eve").get("/alarms/$alarm/devices").expect(NotFound)
            // A new revision: the older APPLIED does not count for it.
            phone.patch("/alarms/$alarm", """{"title":"Mine 2","schedule":$DAILY_0700,"baseRevision":"1"}""").expect(OK)
            s = states()
            assertEquals(ApplyState.PENDING, s.getValue(tablet.deviceId).applyState)
            assertEquals(1L, s.getValue(tablet.deviceId).appliedRevision)
            var devices = phone.get("/devices").decode<DeviceList>().devices.associateBy { it.deviceId }
            assertEquals(1, devices.getValue(tablet.deviceId).pendingAlarms)
            env.worker().drain()
            tablet.ack(tablet.latestDefinitionEvent(alarm), "FAILED")
            assertEquals(ApplyState.FAILED, states().getValue(tablet.deviceId).applyState)
            devices = phone.get("/devices").decode<DeviceList>().devices.associateBy { it.deviceId }
            assertEquals(1, devices.getValue(tablet.deviceId).failedAlarms)
            assertEquals(0, devices.getValue(tablet.deviceId).pendingAlarms)
            assertEquals(0, devices.getValue(phone.deviceId).pendingAlarms, "UNKNOWN is not counted as not applied")
            // A device registered after the last change only has it from its login snapshot: no evidence either way.
            val third = login("ann", installation = "phone2-ann-1")
            assertEquals(ApplyState.UNKNOWN, states().getValue(third.deviceId).applyState)
            // Binding off and receiving off are OFF.
            phone.put("/devices/${phone.deviceId}/alarm-bindings/$alarm", """{"enabled":false,"baseRevision":"0"}""").expect(OK)
            phone.patch("/devices/${tablet.deviceId}", """{"alarmEnabled":false}""").expect(OK)
            s = states()
            assertEquals(ApplyState.OFF, s.getValue(phone.deviceId).applyState)
            assertEquals(false, s.getValue(phone.deviceId).binding!!.enabled)
            assertEquals(ApplyState.OFF, s.getValue(tablet.deviceId).applyState)
        }
    }

    // ------------------------------------------------------------------ G2 + P8 re-consent rule against the real server

    @Test fun g2ConflictBodiesCarryTheLatestState() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob")
            val g = owner.createGroup(); bob.join(owner.invite(g))
            owner.patch("/groups/$g/members/${bob.userId}", """{"role":"ADMIN"}""").expect(OK)
            val alarm = owner.groupAlarm(g)
            env.clock.advance(1.minutes)
            owner.patch("/alarms/$alarm", """{"title":"Renamed","schedule":$DAILY_0700,"baseRevision":"1"}""").expect(OK)
            val edited = env.clock.now()
            env.clock.advance(1.minutes)
            val err = bob.patch("/alarms/$alarm", """{"title":"Mine","schedule":$DAILY_0700,"baseRevision":"1"}""").expect(Conflict, "REVISION_CONFLICT").decode<ApiError>()
            assertEquals(2L, err.currentRevision)
            val latest = err.latestAlarm!!
            assertEquals("Renamed", latest.definition.title)
            assertEquals(2L, latest.definition.revision)
            assertEquals(edited, latest.definition.updatedAt)
            assertTrue(latest.canEdit)
            assertEquals(2L, bob.delete("/alarms/$alarm?baseRevision=1").expect(Conflict).decode<ApiError>().latestAlarm!!.definition.revision)
            assertEquals(edited, bob.get("/alarms/$alarm").decode<AlarmDto>().definition.updatedAt)
            bob.participate(alarm).expect(OK)
            val p = bob.put("/alarms/$alarm/participation", participation(true, false, false, "SELF_DEVICES", "SELF_DEVICES", 0))
                .expect(Conflict).decode<ApiError>().participation!!
            assertEquals(1L, p.revision)
            assertTrue(p.allowRemoteDismiss && p.allowRemoteSnooze)
        }
    }

    @Test fun reconsentRuleMatchesServerRevisions() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob")
            val g = owner.createGroup(); bob.join(owner.invite(g))
            val alarm = owner.groupAlarm(g)
            val r0 = bob.participate(alarm).expect(OK).decode<ParticipationDto>().toDomain()
            // Offline: revoke DISMISS, then grant it again. Reconnect: the revoke goes first, its answer is the base.
            val revoked = bob.post("/alarms/$alarm/consents/revoke", """{"type":"BOTH"}""").expect(OK).decode<ParticipationDto>().toDomain()
            val base = ReconsentCas.base(r0, setOf(ActionType.DISMISS, ActionType.SNOOZE), revoked)
            assertTrue(base is ReconsentCas.Base.Use, "$base")
            val granted = bob.put("/alarms/$alarm/participation", participation(true, true, false, "CONSENTED_GROUP", "SELF_DEVICES", (base as ReconsentCas.Base.Use).participation.revision, confirmed = true))
                .expect(OK).decode<ParticipationDto>().toDomain()
            assertTrue(ReconsentCas.accepted(granted, setOf(ActionType.DISMISS)).unmet.isEmpty())
            // Same again, but another device of bob changes a binding in between: the revoke answer is one revision too far.
            val tablet = login("bob", installation = "tablet-bob-1")
            val again = bob.post("/alarms/$alarm/consents/revoke", """{"type":"DISMISS"}""").expect(OK)
            tablet.put("/devices/${tablet.deviceId}/alarm-bindings/$alarm", """{"enabled":false,"baseRevision":"0"}""").expect(OK)
            val late = bob.get("/alarms/$alarm").decode<AlarmDto>().participation!!.toDomain()
            assertEquals(again.decode<ParticipationDto>().revision + 1, late.revision)
            val rejected = ReconsentCas.base(granted, setOf(ActionType.DISMISS), late)
            assertTrue(rejected is ReconsentCas.Base.Rejected, "$rejected")
            // Sending anyway with the old base is refused and the 409 carries the value to adopt.
            val conflict = bob.put("/alarms/$alarm/participation", participation(true, true, false, "CONSENTED_GROUP", "SELF_DEVICES", again.decode<ParticipationDto>().revision, confirmed = true))
                .expect(Conflict).decode<ApiError>().participation!!.toDomain()
            val adopted = ReconsentCas.adopt(conflict, setOf(ActionType.DISMISS))
            assertEquals(setOf(ActionType.DISMISS), adopted.unmet)
            assertFalse(adopted.participation.allowRemoteDismiss)
        }
    }

    // ------------------------------------------------------------------ G4

    @Test fun g4DisablingAnotherDeviceHintsThatDeviceFirst() = TestEnv().use { env ->
        env.http {
            val phone = user("ann"); val tablet = login("ann", installation = "tablet-ann-1")
            val browser = web("ann")
            env.worker().drain(); env.push.sent.clear()
            browser.patch("/devices/${tablet.deviceId}", """{"alarmEnabled":false}""").expect(OK)
            env.worker().drain()
            val toTablet = env.push.sent.filter { it.data["targetDeviceId"] == tablet.deviceId }
            assertEquals(listOf("SYNC_FETCH_HINT"), toTablet.map { it.data["type"] })
            val hint = ProtocolJson.tolerant.parseToJsonElement(toTablet.single().data.getValue("payload")).jsonObject
            assertEquals(SyncFetchReason.DEVICE_DISABLED, hint["reason"]!!.jsonPrimitive.content)
            assertEquals(tablet.deviceId, hint["aggregateId"]!!.jsonPrimitive.content)
            assertTrue(env.push.sent.none { it.data["targetDeviceId"] == phone.deviceId }, "only the disabled device is pushed")
            // Already off: no second hint. Afterwards the tablet is out of the push set.
            browser.patch("/devices/${tablet.deviceId}", """{"alarmEnabled":false}""").expect(OK)
            phone.personalAlarm(); env.worker().drain()
            assertEquals(1, env.push.sent.count { it.data["targetDeviceId"] == tablet.deviceId })
            assertEquals(1, env.hints(phone.userId, SyncFetchReason.DEVICE_DISABLED).size)
            // Turning the calling device itself off needs no hint: it has the answer.
            phone.patch("/devices/${phone.deviceId}", """{"alarmEnabled":false}""").expect(OK)
            assertEquals(1, env.hints(phone.userId, SyncFetchReason.DEVICE_DISABLED).size)
        }
    }

    // ------------------------------------------------------------------ G5 + D4

    @Test fun g5d4GroupStatusShowsSharedRowsOnlyWithPublicTime() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob"); val cat = user("cat")
            val g = owner.createGroup(); val t = owner.invite(g); bob.join(t); cat.join(t)
            val alarm = owner.groupAlarm(g)
            listOf(owner, bob, cat).forEach { it.participate(alarm, dismiss = false, snooze = false, groupScope = false).expect(OK) }
            bob.put("/groups/$g/members/me/sharing", """{"shareResponse":true,"baseShareRevision":"0"}""").expect(OK)
            env.clock.current = FIRST_PLANNED + 30.seconds
            val bobAt = env.clock.now()
            bob.act(alarm, "DISMISS", at = bobAt).expect(OK)
            env.clock.advance(2.minutes)
            cat.act(alarm, "DISMISS", at = env.clock.now()).expect(OK)
            env.clock.advance(1.minutes)
            val ownerAt = env.clock.now()
            owner.act(alarm, "SNOOZE", at = ownerAt).expect(OK)
            val raw = owner.get("/groups/$g/occurrences?date=2026-10-20").expect(OK)
            assertFalse(cat.userId in raw.body || "Cat" in raw.body, "a private participant is not in the data at all")
            var occ = raw.decode<GroupOccurrencesPage>().items.single()
            assertEquals(setOf(owner.userId, bob.userId), occ.members.map { it.userId }.toSet())
            assertTrue(occ.members.all { it.visible })
            assertEquals(1, occ.hiddenCount)
            assertEquals(bobAt, occ.members.first { it.userId == bob.userId }.respondedAt)
            assertEquals(ownerAt, occ.members.first { it.userId == owner.userId }.respondedAt, "own row stays visible to self")
            assertEquals(bobAt, occ.publicUpdatedAt, "the viewer's private snooze never moves the public time")
            owner.put("/groups/$g/members/me/sharing", """{"shareResponse":true,"baseShareRevision":"0"}""").expect(OK)
            occ = owner.get("/groups/$g/occurrences?date=2026-10-20").decode<GroupOccurrencesPage>().items.single()
            assertEquals(ownerAt, occ.publicUpdatedAt)
            val catView = cat.get("/groups/$g/occurrences?date=2026-10-20").decode<GroupOccurrencesPage>().items.single()
            assertEquals(setOf(owner.userId, bob.userId, cat.userId), catView.members.map { it.userId }.toSet())
            assertEquals(0, catView.hiddenCount)
            assertEquals(ownerAt, catView.publicUpdatedAt, "cat's private response is not counted")
        }
    }

    // ------------------------------------------------------------------ G6 + D8

    @Test fun g6ExportDownloadWindowIsFifteenMinutes() = TestEnv().use { env ->
        env.http {
            val ann = user("ann"); val bob = user("bob")
            ann.reauth()
            val job = ann.post("/account/export", "{}").expect(Accepted).decode<JobAccepted>()
            assertNull(ann.get("/account/export/${job.jobId}").expect(Accepted).decode<JobStatus>().expiresAt)
            Housekeeping(env.app, env.api.rights, null).runOnce()
            val expires = env.clock.now() + 15.minutes
            val file = ann.get("/account/export/${job.jobId}").expect(OK)
            assertEquals(UtcInstantSerializer.format(expires), file.headers["X-Export-Expires-At"])
            val status = ann.get("/account/export/${job.jobId}/status").expect(OK).decode<JobStatus>()
            assertEquals("READY", status.status)
            assertEquals(expires, status.expiresAt)
            bob.get("/account/export/${job.jobId}/status").expect(NotFound)
            // D8: after the 10-minute re-auth window the download needs a new re-auth; the status does not.
            env.clock.advance(12.minutes)
            ann.get("/account/export/${job.jobId}").expect(Unauthorized, "REAUTH_REQUIRED")
            ann.get("/account/export/${job.jobId}/status").expect(OK)
            ann.reauth()
            ann.get("/account/export/${job.jobId}").expect(OK)
            env.clock.advance(3.minutes)
            ann.get("/account/export/${job.jobId}").expect(Gone, "EXPORT_EXPIRED")
            assertEquals("EXPIRED", ann.get("/account/export/${job.jobId}/status").decode<JobStatus>().status)
            // A failed job is answered as failed, not as "still processing".
            val second = ann.post("/account/export", "{}").expect(Accepted).decode<JobAccepted>()
            env.db.blockingTx { sqlUpdate("UPDATE export_jobs SET status = 'FAILED' WHERE id = ?", UUID.fromString(second.jobId)) }
            ann.get("/account/export/${second.jobId}").expect(UnprocessableEntity, "EXPORT_FAILED")
            assertEquals("FAILED", ann.get("/account/export/${second.jobId}/status").decode<JobStatus>().status)
        }
    }

    // ------------------------------------------------------------------ G8

    @Test fun g8InviteListForManagersWithoutTokens() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val adm = user("adm"); val mem = user("mem")
            val g = owner.createGroup(); val first = owner.invite(g); adm.join(first); mem.join(first)
            owner.patch("/groups/$g/members/${adm.userId}", """{"role":"ADMIN"}""").expect(OK)
            env.clock.advance(1.minutes)
            val second = adm.post("/groups/$g/invites", """{"ttlHours":2,"maxUses":3}""").expect(Created)
            owner.delete("/invites/${second.str("inviteId")}").expect(NoContent)
            val r = adm.get("/groups/$g/invites").expect(OK)
            assertFalse(first in r.body || second.str("token") in r.body, "tokens are never listed")
            val list = r.decode<InviteList>().invites
            assertEquals(listOf(second.str("inviteId")), list.take(1).map { it.inviteId }, "newest first")
            assertEquals(listOf(true, false), list.map { it.revoked })
            assertEquals(listOf("Adm", "Own"), list.map { it.creatorDisplayName })
            assertEquals(2, list[1].usedCount); assertEquals(5, list[1].maxUses)
            mem.get("/groups/$g/invites").expect(Forbidden, "ROLE_REQUIRED")
            user("out").get("/groups/$g/invites").expect(NotFound)
        }
    }

    // ------------------------------------------------------------------ D1 (G7/G9)

    @Test fun d1OwnerLeavingHandsOverByRule() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val early = user("early"); val adminA = user("adma"); val adminB = user("admb")
            val g = owner.createGroup(); val t = owner.invite(g, uses = 10)
            early.join(t); env.clock.advance(1.minutes); adminA.join(t); env.clock.advance(1.minutes); adminB.join(t)
            owner.patch("/groups/$g/members/${adminB.userId}", """{"role":"ADMIN"}""").expect(OK)
            owner.patch("/groups/$g/members/${adminA.userId}", """{"role":"ADMIN"}""").expect(OK)
            val alarm = owner.groupAlarm(g)
            // Admins first, by join time (not by when they became Admin); only the Owner may ask, and only on demand.
            suspend fun preview() = owner.get("/groups/$g/succession-preview").expect(OK).decode<SuccessionPreview>()
            assertEquals(adminA.userId, preview().successorUserId)
            early.get("/groups/$g/succession-preview").expect(Forbidden, "OWNER_REQUIRED")
            assertFalse("utoSuccessor" in owner.get("/groups/$g").body, "group reads never carry the successor")
            // 30 days or more without any request: skipped (the preview answer is kept for a day, so look again a day later).
            env.lastSeen(adminA.userId, env.clock.now() - 30.days)
            env.clock.advance(25.hours)
            assertEquals(adminB.userId, preview().successorUserId)
            owner.delete("/groups/$g/members/me").expect(NoContent)
            val d = adminB.get("/groups/$g").decode<GroupDetail>()
            assertEquals("OWNER", d.group.role.name)
            assertFalse(d.group.archived)
            assertTrue(d.members.none { it.userId == owner.userId })
            assertEquals(listOf(g), env.hints(adminB.userId, SyncFetchReason.ROLE_CHANGED).map { it["aggregateId"]!!.jsonPrimitive.content }.distinct())
            // Then the Member by join time, then nobody active is left → archived (the inactive Admin stays a member).
            adminB.delete("/groups/$g/members/me").expect(NoContent)
            assertEquals(listOf(early.userId), env.activeOwners(g))
            early.delete("/groups/$g/members/me").expect(NoContent)
            assertEquals(emptyList(), env.activeOwners(g))
            val archived = adminA.get("/groups/$g").decode<GroupDetail>()
            assertTrue(archived.group.archived)
            assertTrue(adminA.get("/alarms/$alarm").json["definition"].toString().contains("deletedAt"))
        }
    }

    @Test fun d1DirectTransferChosenSuccessorAndArchive() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob"); val cat = user("cat"); val eve = user("eve")
            val g = owner.createGroup(); val t = owner.invite(g); bob.join(t); cat.join(t)
            // Direct transfer needs no prior consent; the old Owner becomes Admin; both are told.
            owner.patch("/groups/$g/members/${cat.userId}", """{"role":"OWNER"}""").expect(OK)
            val roles = owner.get("/groups/$g").decode<GroupDetail>().members.associate { it.userId to it.role.name }
            assertEquals("OWNER", roles[cat.userId]); assertEquals("ADMIN", roles[owner.userId])
            assertEquals(1, env.hints(cat.userId, SyncFetchReason.ROLE_CHANGED).size)
            assertEquals(1, env.hints(owner.userId, SyncFetchReason.ROLE_CHANGED).size)
            owner.patch("/groups/$g/members/${bob.userId}", """{"role":"OWNER"}""").expect(Forbidden, "OWNER_REQUIRED")
            // The receiver may pass it on at once.
            cat.patch("/groups/$g/members/${owner.userId}", """{"role":"OWNER"}""").expect(OK)
            // Leaving with a chosen successor: must be another current member.
            owner.delete("/groups/$g/members/me?successorUserId=${eve.userId}").expect(UnprocessableEntity, "SUCCESSOR_NOT_AVAILABLE")
            owner.delete("/groups/$g/members/me?successorUserId=${owner.userId}").expect(UnprocessableEntity, "SUCCESSOR_NOT_AVAILABLE")
            owner.delete("/groups/$g/members/me?successorUserId=not-a-uuid").expect(BadRequest)
            bob.delete("/groups/$g/members/me?successorUserId=${cat.userId}").expect(Forbidden, "OWNER_REQUIRED")
            bob.delete("/groups/$g/members/me?archive=true").expect(Forbidden, "OWNER_REQUIRED")
            owner.delete("/groups/$g/members/me?successorUserId=${bob.userId}").expect(NoContent)
            assertEquals(listOf(bob.userId), env.activeOwners(g))
            // archive=true only when nobody left can take over (PRD rev 13): refused while cat is active, then (after the day-long
            // preview answer) accepted with cat inactive, members still in it.
            val g2 = bob.createGroup("Other"); cat.join(bob.invite(g2)); val a2 = bob.groupAlarm(g2)
            bob.delete("/groups/$g2/members/me?archive=true&successorUserId=${cat.userId}").expect(BadRequest)
            bob.delete("/groups/$g2/members/me?archive=true").expect(UnprocessableEntity, "ARCHIVE_NOT_ALLOWED")
            env.lastSeen(cat.userId, env.clock.now() - 30.days)
            bob.delete("/groups/$g2/members/me?archive=true").expect(UnprocessableEntity, "ARCHIVE_NOT_ALLOWED")
            env.clock.advance(25.hours)
            bob.delete("/groups/$g2/members/me?archive=true").expect(NoContent)
            assertTrue(cat.get("/groups/$g2").decode<GroupDetail>().group.archived)
            assertTrue(cat.get("/alarms/$a2").json["definition"].toString().contains("deletedAt"))
        }
    }

    @Test fun d1ConcurrentLeavesAndTransfersKeepOneOwner() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val adm = user("adm"); val mem = user("mem"); val b = user("bbb"); val c = user("ccc")
            repeat(4) { round ->
                val g = owner.createGroup("R$round"); val t = owner.invite(g)
                adm.join(t); mem.join(t)
                owner.patch("/groups/$g/members/${adm.userId}", """{"role":"ADMIN"}""").expect(OK)
                // The Owner and the would-be successor leave at the same time.
                val leaves = coroutineScope { listOf(owner, adm).map { a -> async(Dispatchers.IO) { a.delete("/groups/$g/members/me").status } }.awaitAll() }
                assertEquals(listOf(NoContent, NoContent), leaves, "round $round")
                assertEquals(listOf(mem.userId), env.activeOwners(g), "round $round")
                mem.delete("/groups/$g/members/me").expect(NoContent)
            }
            // Two direct transfers at once: one wins, the other finds it is no longer Owner.
            val g = owner.createGroup("T"); val t = owner.invite(g); b.join(t); c.join(t)
            val transfers = coroutineScope {
                listOf(b, c).map { x -> async(Dispatchers.IO) { owner.patch("/groups/$g/members/${x.userId}", """{"role":"OWNER"}""").status } }.awaitAll()
            }
            assertEquals(1, transfers.count { it == OK }, "$transfers")
            assertEquals(1, transfers.count { it == Forbidden }, "$transfers")
            val winner = env.activeOwners(g).single()
            assertTrue(winner in setOf(b.userId, c.userId))
            // The Owner leaves while also transferring: still exactly one active Owner, never the one who left.
            val winnerActor = if (winner == b.userId) b else c
            val other = if (winner == b.userId) c else b
            val both = coroutineScope {
                listOf(
                    async(Dispatchers.IO) { winnerActor.delete("/groups/$g/members/me").status },
                    async(Dispatchers.IO) { winnerActor.patch("/groups/$g/members/${other.userId}", """{"role":"OWNER"}""").status },
                ).awaitAll()
            }
            assertEquals(NoContent, both[0])
            assertTrue(both[1] in setOf(OK, NotFound), "$both")
            val owners = env.activeOwners(g)
            assertEquals(1, owners.size)
            assertTrue(owners.single() != winner)
        }
    }

    @Test fun d1DeletionUsesChosenSuccessorsAndFallsBack() = TestEnv().use { env ->
        env.http {
            val ann = user("ann"); val bob = user("bob"); val cat = user("cat"); val dan = user("dan"); val eve = user("eve")
            val g1 = ann.createGroup("One"); val t1 = ann.invite(g1); bob.join(t1); cat.join(t1)
            val g2 = ann.createGroup("Two"); dan.join(ann.invite(g2))
            val g3 = ann.createGroup("Three"); eve.join(ann.invite(g3))
            env.lastSeen(eve.userId, env.clock.now() - 31.days)
            ann.reauth()
            ann.post("/account/deletion", """{"confirm":true,"successors":[{"groupId":"bad","userId":"${cat.userId}"}]}""").expect(BadRequest)
            assertEquals(listOf(ann.userId), env.activeOwners(g1), "a malformed request changes nothing")
            ann.post("/account/deletion", """{"confirm":true,"successors":[{"groupId":"$g1","userId":"${cat.userId}"},{"groupId":"$g2","userId":"${eve.userId}"}]}""")
                .expect(Accepted)
            assertEquals(listOf(cat.userId), env.activeOwners(g1), "chosen successor over the earlier-joined member")
            assertEquals(listOf(dan.userId), env.activeOwners(g2), "invalid choice falls back to the rule")
            assertEquals(emptyList(), env.activeOwners(g3))
            assertTrue(eve.get("/groups/$g3").decode<GroupDetail>().group.archived, "only an inactive member left → archived")
            assertEquals(1, env.hints(cat.userId, SyncFetchReason.ROLE_CHANGED).size)
            assertEquals(1, env.hints(dan.userId, SyncFetchReason.ROLE_CHANGED).size)
        }
    }

    // ------------------------------------------------------------------ D9

    @Test fun d9WebMayRevokeButNeverGrantOrWiden() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob")
            val g = owner.createGroup(); bob.join(owner.invite(g)); val alarm = owner.groupAlarm(g)
            val browser = web("bob")
            browser.put("/alarms/$alarm/participation", participation(true, false, false, "SELF_DEVICES", "SELF_DEVICES", 0)).expect(OK)
            browser.put("/alarms/$alarm/participation", participation(true, true, false, "SELF_DEVICES", "SELF_DEVICES", 1, confirmed = true))
                .expect(Forbidden, "WEB_GRANT_NOT_SUPPORTED")
            bob.put("/alarms/$alarm/participation", participation(true, true, false, "CONSENTED_GROUP", "SELF_DEVICES", 1, confirmed = true)).expect(OK)
            browser.put("/alarms/$alarm/participation", participation(true, true, false, "SELF_DEVICES", "SELF_DEVICES", 2)).expect(OK)
            browser.put("/alarms/$alarm/participation", participation(true, true, false, "CONSENTED_GROUP", "SELF_DEVICES", 3))
                .expect(Forbidden, "WEB_GRANT_NOT_SUPPORTED")
            val off = browser.post("/alarms/$alarm/consents/revoke", """{"type":"BOTH"}""").expect(OK).decode<ParticipationDto>()
            assertFalse(off.allowRemoteDismiss)
        }
    }

    // ------------------------------------------------------------------ G10

    /** Commit-time NOTIFY wake-ups, read on a separate LISTEN connection. */
    private class Notifications(env: TestEnv) : AutoCloseable {
        private val connection = DriverManager.getConnection(env.config.jdbcUrl, env.config.dbUser, env.config.dbPassword)
        init { connection.createStatement().use { it.execute("LISTEN alarm_group; LISTEN alarm_user") } }
        fun take(): List<String> {
            val pg = connection.unwrap(PGConnection::class.java)
            val out = mutableListOf<String>()
            while (true) out += (pg.getNotifications(300) ?: break).takeIf { it.isNotEmpty() }?.map { "${it.name}:${it.parameter}" } ?: break
            return out
        }
        override fun close() = connection.close()
    }

    @Test fun g10GroupAndDeviceChangesWakeStreams() = TestEnv().use { env ->
        Notifications(env).use { n ->
            env.http {
                val owner = user("own"); val bob = user("bob")
                val g = owner.createGroup()
                val shard = "alarm_group:${UUID.fromString(g).hashCode() and 63}"
                val bobShard = env.db.blockingTx { sqlQuery("SELECT hashtext(?::text) & 63", bob.userId) { it.getInt(1) } }.single()
                n.take()
                val token = owner.invite(g)
                assertTrue(shard in n.take(), "invite created")
                bob.join(token).expect(OK)
                assertTrue(shard in n.take(), "member joined")
                owner.patch("/groups/$g", """{"name":"Renamed","baseRevision":"1"}""").expect(OK)
                assertTrue(shard in n.take(), "group renamed")
                owner.patch("/groups/$g/members/${bob.userId}", """{"role":"ADMIN"}""").expect(OK)
                assertTrue(shard in n.take(), "role changed")
                assertEquals(1, env.hints(bob.userId, SyncFetchReason.ROLE_CHANGED).size)
                val inviteId = owner.post("/groups/$g/invites", "{}").expect(Created).str("inviteId"); n.take()
                owner.delete("/invites/$inviteId").expect(NoContent)
                assertTrue(shard in n.take(), "invite revoked")
                val tablet = login("bob", installation = "tablet-bob-1")
                assertTrue("alarm_user:$bobShard" in n.take(), "device registered")
                bob.patch("/devices/${tablet.deviceId}", """{"appVersion":"1.2.3"}""").expect(OK)
                assertTrue("alarm_user:$bobShard" in n.take(), "device updated")
                bob.delete("/devices/${tablet.deviceId}").expect(NoContent)
                assertTrue("alarm_user:$bobShard" in n.take(), "device removed")
            }
        }
    }

    @Test fun g10SseSendsUserDevicesHint() = TestEnv().use { env ->
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            Listener(env.config.jdbcUrl, env.config.dbUser, env.config.dbPassword, {}, env.app.hub).start(scope)
            env.http {
                val phone = user("ann"); val tablet = login("ann", installation = "tablet-ann-1")
                var seen: String? = null
                withTimeout(20.seconds) {
                    client.prepareGet("/api/v1/events") { header("Authorization", "Bearer ${phone.token}") }.execute { response ->
                        assertEquals(OK, response.status)
                        val channel = response.bodyAsChannel()
                        // Keep changing the tablet until the stream reports it (the first change may land before the listener).
                        val trigger = scope.launch {
                            var v = 0
                            while (isActive) { tablet.patch("/devices/${tablet.deviceId}", """{"appVersion":"1.0.${v++}"}"""); delay(300.milliseconds) }
                        }
                        try {
                            var pending = false
                            while (true) {
                                val line = channel.readUTF8Line() ?: break
                                if (line == "event: user") pending = true
                                else if (pending && line.startsWith("data: ")) { seen = line.removePrefix("data: "); break }
                            }
                        } finally { trigger.cancel() }
                    }
                }
                assertEquals("""{"kind":"DEVICES"}""", seen)
            }
        } finally { scope.cancel() }
    }
}
