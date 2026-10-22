package app.larmu.server

import app.larmu.server.db.sqlQuery
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.protocol.AlarmList
import app.larmu.shared.protocol.AlarmPlanProjection
import app.larmu.shared.protocol.GroupDetail
import app.larmu.shared.protocol.GroupDto
import app.larmu.shared.protocol.ImportResult
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.TodayResponse
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.datetime.Instant
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** FR-005/006/007/008/012/015/017/025, PRD 7.1 Group/Membership/Invite/Participation, 7.2. */
class GroupAlarmTest {
    @Test fun invitesAreHmacStoredLimitedAndNeverGrantAdmin() = TestEnv().use { env ->
        env.http {
            val owner = user("own")
            val g = owner.createGroup()
            val token = owner.invite(g, uses = 2)
            val stored = env.db.blockingTx { sqlQuery("SELECT code_hmac FROM invites") { it.getString(1) } }.single()
            assertNotEquals(token, stored)
            assertFalse(token in stored)
            val bob = user("bob")
            val preview = bob.post("/invites/preview", """{"token":"$token"}""", idem = null).expect(HttpStatusCode.OK)
            assertEquals("Own", preview.str("inviterDisplayName"))
            // A link preview alone never joins (FR-005 초대 링크 클릭만으로 가입 금지).
            bob.get("/groups/$g").expect(HttpStatusCode.NotFound)
            val joined = bob.join(token).expect(HttpStatusCode.OK).decode<GroupDto>()
            assertEquals("MEMBER", joined.role.name)
            assertFalse(joined.shareResponse)
            // Joining twice is idempotent and does not consume another use.
            bob.join(token).expect(HttpStatusCode.OK)
            val users = (1..5).map { user("u$it") }
            val results = coroutineScope { users.map { u -> async(Dispatchers.IO) { u.join(token).status } }.awaitAll() }
            assertEquals(1, results.count { it == HttpStatusCode.OK }, "$results")
            assertTrue(results.filter { it != HttpStatusCode.OK }.all { it == HttpStatusCode.Gone })
            // Revoked/expired invites are gone; unknown tokens are 404 then rate limited.
            val created = owner.post("/groups/$g/invites", "{}").expect(HttpStatusCode.Created)
            val second = created.str("token")
            owner.delete("/invites/${created.str("inviteId")}").expect(HttpStatusCode.NoContent)
            val x = user("xen")
            x.join(second).expect(HttpStatusCode.Gone, "INVITE_EXPIRED")
            val third = owner.invite(g)
            env.clock.advance(25.hours)
            x.join(third).expect(HttpStatusCode.Gone, "INVITE_EXPIRED")
            repeat(5) { x.join("a".repeat(22)).expect(HttpStatusCode.NotFound) }
            x.join("b".repeat(22)).expect(HttpStatusCode.TooManyRequests)
        }
    }

    @Test fun rolesOwnershipTransferLeaveAndRejoinEpochs() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob"); val cat = user("cat")
            val g = owner.createGroup()
            val t = owner.invite(g)
            bob.join(t); cat.join(t)
            bob.post("/groups/$g/invites", "{}").expect(HttpStatusCode.Forbidden, "ROLE_REQUIRED")
            owner.patch("/groups/$g/members/${bob.userId}", """{"role":"ADMIN"}""").expect(HttpStatusCode.OK)
            bob.post("/groups/$g/invites", "{}").expect(HttpStatusCode.Created)
            // Admin cannot change roles or the owner (FR-006).
            bob.patch("/groups/$g/members/${cat.userId}", """{"role":"ADMIN"}""").expect(HttpStatusCode.Forbidden, "OWNER_REQUIRED")
            bob.patch("/groups/$g/members/${owner.userId}", """{"role":"MEMBER"}""").expect(HttpStatusCode.Forbidden)
            // Transfer needs the successor's consent.
            owner.patch("/groups/$g/members/${cat.userId}", """{"role":"OWNER"}""").expect(HttpStatusCode.UnprocessableEntity, "SUCCESSOR_CONSENT_REQUIRED")
            cat.patch("/groups/$g/members/me", """{"successorConsent":true}""").expect(HttpStatusCode.OK)
            owner.patch("/groups/$g/members/${cat.userId}", """{"role":"OWNER"}""").expect(HttpStatusCode.OK)
            val detail = owner.get("/groups/$g").decode<GroupDetail>()
            assertEquals("OWNER", detail.members.first { it.userId == cat.userId }.role.name)
            assertEquals("ADMIN", detail.members.first { it.userId == owner.userId }.role.name)
            cat.delete("/groups/$g/members/me").expect(HttpStatusCode.Conflict, "OWNER_TRANSFER_REQUIRED")
            // Leave → new epoch and sharing reset; rejoin → another new epoch, OFF defaults.
            bob.put("/groups/$g/members/me/sharing", """{"shareResponse":true,"baseShareRevision":"0"}""").expect(HttpStatusCode.OK)
            val alarm = owner.groupAlarm(g)
            bob.participate(alarm).expect(HttpStatusCode.OK)
            bob.delete("/groups/$g/members/me").expect(HttpStatusCode.NoContent)
            bob.get("/groups/$g").expect(HttpStatusCode.NotFound)
            bob.get("/alarms/$alarm").expect(HttpStatusCode.NotFound)
            bob.join(owner.invite(g)).expect(HttpStatusCode.OK)
            val back = bob.get("/groups/$g").decode<GroupDetail>().group
            assertEquals(3L, back.membershipEpoch)
            assertFalse(back.shareResponse)
            val p = bob.get("/alarms/$alarm").json["participation"]!!.jsonObject
            assertEquals("false", p["optedIn"]!!.jsonPrimitive.content)
            assertEquals("false", p["allowRemoteDismiss"]!!.jsonPrimitive.content)
        }
    }

    @Test fun groupMemberLimitAndGroupLimit() = TestEnv().use { env ->
        env.http {
            val owner = user("own")
            val g = owner.createGroup()
            val token = owner.invite(g, uses = 20)
            (1..19).forEach { user("m$it").join(token).expect(HttpStatusCode.OK) }
            user("late").join(token).expect(HttpStatusCode.UnprocessableEntity, "GROUP_FULL")
            (2..10).forEach { owner.createGroup("G$it") }
            owner.post("/groups", """{"name":"G11"}""").expect(HttpStatusCode.UnprocessableEntity, "GROUP_LIMIT_EXCEEDED")
            owner.post("/groups", """{"name":""}""").expect(HttpStatusCode.BadRequest)
        }
    }

    @Test fun alarmCasVersionsAndPermissions() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob"); val eve = user("eve")
            val g = owner.createGroup(); bob.join(owner.invite(g))
            bob.post("/alarms", """{"scope":"GROUP","groupId":"$g","title":"x","schedule":$DAILY_0700}""").expect(HttpStatusCode.Forbidden)
            eve.post("/alarms", """{"scope":"GROUP","groupId":"$g","title":"x","schedule":$DAILY_0700}""").expect(HttpStatusCode.NotFound)
            // Client-supplied ownership fields do not exist in the contract.
            eve.post("/alarms", """{"scope":"PERSONAL","ownerUserId":"${owner.userId}","title":"x","schedule":$DAILY_0700}""").expect(HttpStatusCode.BadRequest)
            val a = owner.groupAlarm(g)
            bob.get("/alarms/$a").expect(HttpStatusCode.OK)
            eve.get("/alarms/$a").expect(HttpStatusCode.NotFound)
            val sameRule = DAILY_0700
            owner.patch("/alarms/$a", """{"title":"Renamed","schedule":$sameRule,"baseRevision":"1"}""").expect(HttpStatusCode.OK).also {
                assertEquals("1", it.json["definition"]!!.jsonObject["schedule"]!!.jsonObject["scheduleVersion"]!!.jsonPrimitive.content)
            }
            owner.patch("/alarms/$a", """{"title":"Stale","schedule":$sameRule,"baseRevision":"1"}""").expect(HttpStatusCode.Conflict, "REVISION_CONFLICT").also {
                assertEquals("2", it.str("currentRevision"))
            }
            bob.patch("/alarms/$a", """{"title":"Mine","schedule":$sameRule,"baseRevision":"2"}""").expect(HttpStatusCode.Forbidden)
            val moved = DAILY_0700.replace("07:00", "07:30")
            env.clock.advance(kotlin.time.Duration.parse("1m"))
            val r = owner.patch("/alarms/$a", """{"title":"Renamed","schedule":$moved,"baseRevision":"2"}""").expect(HttpStatusCode.OK)
            val schedule = r.json["definition"]!!.jsonObject["schedule"]!!.jsonObject
            assertEquals("2", schedule["scheduleVersion"]!!.jsonPrimitive.content)
            assertEquals(env.clock.now(), Instant.parse(schedule["effectiveAt"]!!.jsonPrimitive.content))
            owner.delete("/alarms/$a?baseRevision=2").expect(HttpStatusCode.Conflict)
            owner.delete("/alarms/$a?baseRevision=3").expect(HttpStatusCode.OK)
            owner.delete("/alarms/$a?baseRevision=4").expect(HttpStatusCode.Gone)
            owner.patch("/alarms/$a", """{"title":"Back","schedule":$moved,"baseRevision":"4"}""").expect(HttpStatusCode.Gone)
        }
    }

    @Test fun planProjectionUsesSharedIdsAndViewerFormat() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val a = ann.personalAlarm()
            val ko = ann.get("/alarms/$a/plan?from=2026-10-19T00:00:00Z&to=2026-10-22T00:00:00Z").decode<AlarmPlanProjection>()
            assertEquals(3, ko.occurrences.size)
            assertEquals(OccurrenceId.of(a, 1, FIRST_PLANNED), ko.occurrences.first().occurrenceId)
            assertTrue(ko.occurrences.first().localLabel.contains("7:00") || ko.occurrences.first().localLabel.contains("07:00"), ko.occurrences.first().localLabel)
            val la = ann.get("/alarms/$a/plan?from=2026-10-19T00:00:00Z&to=2026-10-22T00:00:00Z&displayZoneId=America/Los_Angeles&formatLocale=en-US&hourCycle=H12")
                .decode<AlarmPlanProjection>()
            // Same UTC instants and IDs; only the viewer-side rendering differs (FR-017).
            assertEquals(ko.occurrences.map { it.occurrenceId to it.plannedAt }, la.occurrences.map { it.occurrenceId to it.plannedAt })
            assertTrue(la.occurrences.first().localLabel.endsWith("3:00 PM"), la.occurrences.first().localLabel)
            assertEquals("2026-10-19", la.occurrences.first().displayLocalDate.toString())
            assertEquals("2026-10-20", la.occurrences.first().alarmLocalDate.toString())
            ann.get("/alarms/$a/plan?from=2026-10-01T00:00:00Z&to=2026-11-02T00:00:00Z").expect(HttpStatusCode.BadRequest, "PLAN_WINDOW_TOO_LARGE")
            ann.get("/alarms/$a/plan?displayZoneId=UTC%2B9").expect(HttpStatusCode.BadRequest)
            val today = ann.get("/today").decode<TodayResponse>()
            assertEquals(listOf(a), today.items.map { it.alarmId }.distinct())
        }
    }

    @Test fun participationConsentCasAndFailSafeRevocation() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob")
            val g = owner.createGroup(); bob.join(owner.invite(g))
            val a = owner.groupAlarm(g)
            // Group alarms start opted-out for everyone (참여 기본 OFF).
            assertEquals(null, bob.get("/alarms/$a").json["participation"])
            val base = """{"optedIn":true,"snoozeMinutes":10,"dismissScope":"SELF_DEVICES","snoozeScope":"SELF_DEVICES","allowRemoteDismiss":false,"allowRemoteSnooze":false,"baseRevision":"0"}"""
            val p1 = bob.put("/alarms/$a/participation", base).expect(HttpStatusCode.OK).decode<ParticipationDto>()
            assertEquals(1, p1.revision)
            val grant = base.replace("\"allowRemoteDismiss\":false", "\"allowRemoteDismiss\":true").replace("\"baseRevision\":\"0\"", "\"baseRevision\":\"1\"")
            bob.put("/alarms/$a/participation", grant).expect(HttpStatusCode.UnprocessableEntity, "CONSENT_CONFIRMATION_REQUIRED")
            val groupWithoutConsent = base.replace("\"dismissScope\":\"SELF_DEVICES\"", "\"dismissScope\":\"CONSENTED_GROUP\"").replace("\"baseRevision\":\"0\"", "\"baseRevision\":\"1\"")
            bob.put("/alarms/$a/participation", groupWithoutConsent).expect(HttpStatusCode.UnprocessableEntity, "CONSENT_REQUIRED")
            val p2 = bob.put("/alarms/$a/participation", grant.replace("}", ",\"consentConfirmed\":true}")).expect(HttpStatusCode.OK).decode<ParticipationDto>()
            assertEquals(1, p2.dismissConsentEpoch)
            bob.put("/alarms/$a/participation", grant.replace("}", ",\"consentConfirmed\":true}")).expect(HttpStatusCode.Conflict, "REVISION_CONFLICT")
            // Revocation has no baseRevision and is idempotent; scope shrinks to SELF, epoch increases.
            val r = bob.post("/alarms/$a/consents/revoke", """{"type":"DISMISS"}""").expect(HttpStatusCode.OK).decode<ParticipationDto>()
            assertEquals(false, r.allowRemoteDismiss); assertEquals(2, r.dismissConsentEpoch)
            assertEquals(r, bob.post("/alarms/$a/consents/revoke", """{"type":"BOTH"}""").expect(HttpStatusCode.OK).decode<ParticipationDto>())
            // Others cannot touch Bob's participation: there is no target field and no path for it.
            owner.put("/alarms/$a/participation", base.replace("\"optedIn\":true,", "\"optedIn\":true,\"userId\":\"${bob.userId}\",")).expect(HttpStatusCode.BadRequest)
            // Personal alarms are SELF only.
            val mine = bob.personalAlarm()
            bob.put("/alarms/$mine/participation", grant.replace("}", ",\"consentConfirmed\":true}")).expect(HttpStatusCode.UnprocessableEntity, "PERSONAL_SELF_ONLY")
            // Device binding needs participation and CAS.
            val c = user("cat"); c.join(owner.invite(g))
            c.put("/devices/${c.deviceId}/alarm-bindings/$a", """{"enabled":true,"baseRevision":"0"}""").expect(HttpStatusCode.UnprocessableEntity, "PARTICIPATION_REQUIRED")
            bob.put("/devices/${bob.deviceId}/alarm-bindings/$a", """{"enabled":false,"baseRevision":"0"}""").expect(HttpStatusCode.OK)
            bob.put("/devices/${bob.deviceId}/alarm-bindings/$a", """{"enabled":true,"baseRevision":"0"}""").expect(HttpStatusCode.Conflict)
            bob.put("/devices/${c.deviceId}/alarm-bindings/$a", """{"enabled":true,"baseRevision":"0"}""").expect(HttpStatusCode.NotFound)
        }
    }

    @Test fun importIsIdempotentAndKeepsLocalIds() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val local = "11111111-2222-4333-8444-555555555555"
            val body = """{"importId":"aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee","alarms":[{"localAlarmId":"$local","title":"Local","scheduleVersion":"3",
                "effectiveAt":"2026-10-01T00:00:00Z","schedule":$DAILY_0700},{"localAlarmId":"legacy-7","title":"Old","scheduleVersion":"1",
                "effectiveAt":"2026-10-01T00:00:00Z","schedule":$DAILY_0700}]}"""
            val first = ann.post("/imports", body).expect(HttpStatusCode.OK).decode<ImportResult>()
            assertEquals(local, first.items[0].alarmId)
            val again = ann.post("/imports", body).expect(HttpStatusCode.OK).decode<ImportResult>()
            assertEquals(first, again)
            // Occurrence IDs stay those the device already armed (same alarmId + scheduleVersion + plannedAt).
            val plan = ann.get("/alarms/$local/plan?from=2026-10-19T00:00:00Z&to=2026-10-21T00:00:00Z").decode<AlarmPlanProjection>()
            assertEquals(OccurrenceId.of(local, 3, FIRST_PLANNED), plan.occurrences.first().occurrenceId)
            val bob = user("bob")
            val stolen = bob.post("/imports", body.replace("aaaaaaaa", "bbbbbbbb")).expect(HttpStatusCode.OK).decode<ImportResult>()
            assertNotEquals(local, stolen.items[0].alarmId, "an ID owned by someone else is never reused")
        }
    }

    @Test fun personalAlarmLimit() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            repeat(100) { ann.personalAlarm("A$it") }
            ann.post("/alarms", """{"scope":"PERSONAL","title":"one more","schedule":$DAILY_0700}""").expect(HttpStatusCode.UnprocessableEntity, "ALARM_LIMIT_EXCEEDED")
            val page = ann.get("/alarms?limit=60").decode<AlarmList>()
            assertEquals(60, page.alarms.size)
            val rest = ann.get("/alarms?limit=60&cursor=${page.nextCursor}").decode<AlarmList>()
            assertEquals(40, rest.alarms.size)
            assertEquals(null, rest.nextCursor)
            ann.get("/alarms?limit=101").expect(HttpStatusCode.BadRequest)
        }
    }
}
