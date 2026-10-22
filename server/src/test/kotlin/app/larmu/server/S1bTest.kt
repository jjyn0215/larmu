package app.larmu.server

import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.server.service.uuidArray
import app.larmu.shared.protocol.AlarmDeviceList
import app.larmu.shared.protocol.AlarmDto
import app.larmu.shared.protocol.AlarmList
import app.larmu.shared.protocol.ApiError
import app.larmu.shared.protocol.DeviceList
import app.larmu.shared.protocol.DeviceLoginResponse
import app.larmu.shared.protocol.GroupDetail
import app.larmu.shared.protocol.GroupDto
import app.larmu.shared.protocol.GroupList
import app.larmu.shared.protocol.HistoryPage
import app.larmu.shared.protocol.OwnerChangeReason
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.SchedulePlanResponse
import app.larmu.shared.protocol.SyncFetchReason
import app.larmu.shared.protocol.SyncPage
import app.larmu.shared.protocol.SyncSnapshot
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode.Companion.Accepted
import io.ktor.http.HttpStatusCode.Companion.BadRequest
import io.ktor.http.HttpStatusCode.Companion.Conflict
import io.ktor.http.HttpStatusCode.Companion.Created
import io.ktor.http.HttpStatusCode.Companion.NoContent
import io.ktor.http.HttpStatusCode.Companion.NotFound
import io.ktor.http.HttpStatusCode.Companion.OK
import io.ktor.http.HttpStatusCode.Companion.TooManyRequests
import io.ktor.http.HttpStatusCode.Companion.UnprocessableEntity
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.datetime.Instant
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** S1-b server work (docs/s1-verification.md 11절): Flyway V4 columns G3·D2·D5·G9b, G11 /plan, G12 resync, G13 history senders. */
class S1bTest {
    private suspend fun Actor.reauth() = post("/sessions/reauth", """{"idToken":"dev:$subject"}""", idem = null).expect(OK)

    private suspend fun Actor.group(groupId: String): GroupDto = get("/groups/$groupId").expect(OK).decode<GroupDetail>().group

    private suspend fun Actor.editor(alarmId: String): String? = get("/alarms/$alarmId").expect(OK).decode<AlarmDto>().definition.updatedByDisplayName

    private suspend fun Http.register(subject: String, installation: String, name: String?): Res = call(HttpMethod.Post, "/devices",
        """{"idToken":"dev:$subject","installationId":"$installation","platform":"ANDROID","alarmEnabled":true,"planAlgorithmVersion":1,
           "schemaVersion":1${name?.let { ",\"displayName\":\"$it\"" } ?: ""}}""")

    // ------------------------------------------------------------------ G3

    @Test fun g3DeviceNameIsStoredAndShownOnOwnDeviceViews() = TestEnv().use { env ->
        env.http {
            enroll("ann").expect(OK)
            val login = register("ann", "install-ann-1", "  Galaxy A40 ").expect(Created).decode<DeviceLoginResponse>()
            assertEquals("Galaxy A40", login.device.displayName, "trimmed")
            val phone = Actor(this, "ann", login.session.userId, login.device.deviceId, token = login.session.sessionToken)
            val tablet = login("ann", installation = "tablet-ann-1")
            fun DeviceList.name(id: String) = devices.single { it.deviceId == id }.displayName
            var list = phone.get("/devices").expect(OK).decode<DeviceList>()
            assertEquals("Galaxy A40", list.name(phone.deviceId))
            assertNull(list.name(tablet.deviceId), "no name sent → none stored (client shows platform/OS)")
            // A re-login without a name keeps the stored one; a PATCH renames, from any own session.
            val again = register("ann", "install-ann-1", null).expect(Created).decode<DeviceLoginResponse>()
            assertEquals("Galaxy A40", again.device.displayName)
            val phone2 = Actor(this, "ann", again.session.userId, again.device.deviceId, token = again.session.sessionToken)
            phone2.patch("/devices/${tablet.deviceId}", """{"displayName":"Galaxy Tab S9"}""").expect(OK)
            phone2.patch("/devices/${tablet.deviceId}", """{"displayName":"${"x".repeat(41)}"}""").expect(BadRequest, "INVALID_DEVICE_NAME")
            phone2.patch("/devices/${tablet.deviceId}", """{"displayName":"   "}""").expect(BadRequest, "INVALID_DEVICE_NAME")
            register("ann", "install-ann-2", "bad\u0007name").expect(BadRequest, "INVALID_DEVICE_NAME")
            list = phone2.get("/devices").decode<DeviceList>()
            assertEquals("Galaxy Tab S9", list.name(tablet.deviceId))
            // The G1 per-alarm device list carries the same name.
            val alarm = phone2.personalAlarm()
            val devices = phone2.get("/alarms/$alarm/devices").expect(OK).decode<AlarmDeviceList>().devices.associateBy { it.deviceId }
            assertEquals("Galaxy A40", devices.getValue(phone2.deviceId).displayName)
            assertEquals("Galaxy Tab S9", devices.getValue(tablet.deviceId).displayName)
            // Another user never sees it.
            val bob = user("bob")
            bob.patch("/devices/${tablet.deviceId}", """{"displayName":"Mine"}""").expect(NotFound)
            assertEquals("Galaxy Tab S9", phone2.get("/devices").decode<DeviceList>().name(tablet.deviceId))
        }
    }

    // ------------------------------------------------------------------ D2

    @Test fun d2GroupColorIsStoredForEveryMember() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob")
            val g = owner.post("/groups", """{"name":"Family","color":3}""").expect(Created).decode<GroupDto>()
            assertEquals(3, g.color)
            bob.join(owner.invite(g.groupId)).expect(OK)
            assertEquals(3, bob.group(g.groupId).color, "every member and device sees the same color")
            assertEquals(3, bob.get("/groups").decode<GroupList>().groups.single().color)
            owner.patch("/groups/${g.groupId}", """{"name":"Family","baseRevision":"1","color":5}""").expect(OK)
            assertEquals(5, bob.group(g.groupId).color)
            // An absent color (older client) keeps the stored one; out of range is 400 and changes nothing.
            owner.patch("/groups/${g.groupId}", """{"name":"Home","baseRevision":"2"}""").expect(OK)
            assertEquals(5, bob.group(g.groupId).color)
            owner.patch("/groups/${g.groupId}", """{"name":"Home","baseRevision":"3","color":6}""").expect(BadRequest, "INVALID_COLOR")
            owner.post("/groups", """{"name":"Other","color":-1}""").expect(BadRequest, "INVALID_COLOR")
            assertNull(owner.post("/groups", """{"name":"Plain"}""").expect(Created).decode<GroupDto>().color, "no color → client fallback")
            assertEquals(5, owner.get("/sync/snapshot").decode<SyncSnapshot>().groups.single { it.groupId == g.groupId }.color)
        }
    }

    // ------------------------------------------------------------------ D5

    @Test fun d5LatestWriterIsNamedInLiveViewsOnly() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val adm = user("adm"); val cat = user("cat")
            val g = owner.createGroup(); val t = owner.invite(g); adm.join(t); cat.join(t)
            owner.patch("/groups/$g/members/${adm.userId}", """{"role":"ADMIN"}""").expect(OK)
            owner.patch("/groups/$g/members/${cat.userId}", """{"role":"ADMIN"}""").expect(OK)
            val a = owner.groupAlarm(g); val b = owner.groupAlarm(g, "Second")
            assertEquals("Own", owner.editor(a))
            val edited = adm.patch("/alarms/$a", """{"title":"Edited","schedule":$DAILY_0700,"baseRevision":"1"}""").expect(OK).decode<AlarmDto>()
            assertEquals("Adm", edited.definition.updatedByDisplayName)
            assertNotNull(edited.definition.updatedAt)
            assertEquals("Adm", owner.editor(a))
            assertEquals("Adm", owner.get("/alarms").decode<AlarmList>().alarms.single { it.definition.alarmId == a }.definition.updatedByDisplayName)
            // The 409 comparison names who made the latest revision.
            val conflict = owner.patch("/alarms/$a", """{"title":"Mine","schedule":$DAILY_0700,"baseRevision":"1"}""").expect(Conflict, "REVISION_CONFLICT").decode<ApiError>()
            assertEquals("Adm", conflict.latestAlarm!!.definition.updatedByDisplayName)
            assertEquals("Adm", owner.get("/sync/snapshot").decode<SyncSnapshot>().alarms.single { it.definition.alarmId == a }.definition.updatedByDisplayName)
            // The durable log never keeps a name: ALARM_UPSERT carries only "when".
            val logged = env.db.blockingTx { sqlQuery("SELECT payload FROM sync_events WHERE type = 'ALARM_UPSERT'") { it.getString(1) } }
            assertTrue(logged.isNotEmpty() && logged.none { "updatedByDisplayName" in it || "Adm" in it }, "names stay out of the log")
            // Live: a rename shows at once; a writer who left the group is no longer named.
            adm.patch("/account/profile", """{"displayName":"Adam","baseRevision":"1"}""").expect(OK)
            assertEquals("Adam", owner.editor(a))
            adm.delete("/groups/$g/members/me").expect(NoContent)
            assertNull(owner.editor(a), "a former member is not named (\"when\" only)")
            assertNotNull(owner.get("/alarms/$a").decode<AlarmDto>().definition.updatedAt)
            // A deleted account is never named.
            cat.patch("/alarms/$b", """{"title":"By cat","schedule":$DAILY_0700,"baseRevision":"1"}""").expect(OK)
            assertEquals("Cat", owner.editor(b))
            cat.reauth(); cat.post("/account/deletion", """{"confirm":true}""").expect(Accepted)
            assertNull(owner.editor(b))
            // Personal alarms name their owner; a delete is a write too.
            val p = owner.personalAlarm()
            assertEquals("Own", owner.editor(p))
            assertEquals("Own", owner.delete("/alarms/$a?baseRevision=2").expect(OK).decode<AlarmDto>().definition.updatedByDisplayName)
        }
    }

    // ------------------------------------------------------------------ G9b

    @Test fun g9bNewOwnerSeesWhyAndFromWhom() = TestEnv().use { env ->
        env.http {
            val ann = user("ann"); val bob = user("bob"); val cat = user("cat")
            val g1 = ann.createGroup("One"); val t1 = ann.invite(g1); bob.join(t1); cat.join(t1)
            assertNull(ann.group(g1).ownerChange, "the creator got the group without a change")
            val transferAt = env.clock.now()
            ann.patch("/groups/$g1/members/${bob.userId}", """{"role":"OWNER"}""").expect(OK)
            val change = bob.group(g1).ownerChange!!
            assertEquals(OwnerChangeReason.TRANSFER, change.reason); assertEquals("Ann", change.fromDisplayName); assertEquals(transferAt, change.at)
            assertNull(ann.group(g1).ownerChange, "only the current Owner sees the banner data")
            assertNull(cat.group(g1).ownerChange)
            // Automatic succession on leave: Admins first (ann became Admin by the transfer).
            env.clock.advance(1.seconds)
            bob.delete("/groups/$g1/members/me").expect(NoContent)
            assertEquals(OwnerChangeReason.AUTO_LEFT to "Bob", ann.group(g1).ownerChange!!.let { it.reason to it.fromDisplayName })
            assertEquals(env.clock.now(), ann.group(g1).ownerChange!!.at)
            // A successor chosen when leaving is a transfer.
            val g2 = ann.createGroup("Two"); val t2 = ann.invite(g2); bob.join(t2); cat.join(t2)
            ann.delete("/groups/$g2/members/me?successorUserId=${cat.userId}").expect(NoContent)
            assertEquals(OwnerChangeReason.TRANSFER to "Ann", cat.group(g2).ownerChange!!.let { it.reason to it.fromDisplayName })
            assertNull(bob.group(g2).ownerChange)
            // Account deletion: automatic → AUTO_DELETED, chosen → TRANSFER; neither shows the deleted account's name.
            val dan = user("dan"); val eve = user("eve"); val fay = user("fay"); val gus = user("gus")
            val g3 = dan.createGroup("Three"); eve.join(dan.invite(g3))
            val g4 = dan.createGroup("Four"); val t4 = dan.invite(g4); fay.join(t4); gus.join(t4)
            dan.reauth()
            dan.post("/account/deletion", """{"confirm":true,"successors":[{"groupId":"$g4","userId":"${gus.userId}"}]}""").expect(Accepted)
            assertEquals(OwnerChangeReason.AUTO_DELETED to null, eve.group(g3).ownerChange!!.let { it.reason to it.fromDisplayName })
            assertEquals(OwnerChangeReason.TRANSFER to null, gus.group(g4).ownerChange!!.let { it.reason to it.fromDisplayName })
            // The export keeps the reason but never another person's name.
            cat.reauth()
            val data = cat.get("/account/data").expect(OK)
            assertTrue("TRANSFER" in data.body && "Ann" !in data.body, data.body)
            // Once the previous Owner's account is deleted, the name goes from the live view too.
            ann.reauth(); ann.post("/account/deletion", """{"confirm":true}""").expect(Accepted)
            assertEquals(OwnerChangeReason.TRANSFER to null, cat.group(g2).ownerChange!!.let { it.reason to it.fromDisplayName })
            env.api.rights.let { rights -> env.db.blockingTx { with(rights) { purgeUser(UUID.fromString(ann.userId)) } } }
            val leftover = env.db.blockingTx { sqlQuery("SELECT count(*) FROM groups WHERE previous_owner_id = ?", UUID.fromString(ann.userId)) { it.getLong(1) } }
            assertEquals(listOf(0L), leftover, "the purge clears previous_owner_id")
        }
    }

    // ------------------------------------------------------------------ G11

    @Test fun g11PlanListsEveryReadableAlarmWithOwnOptIn() = TestEnv().use { env ->
        env.http {
            val ann = user("ann"); val bob = user("bob"); val cat = user("cat")
            val g = ann.createGroup(); bob.join(ann.invite(g))
            val personal = ann.personalAlarm("Mine")
            val joined = ann.groupAlarm(g, "Joined"); val skipped = ann.groupAlarm(g, "Skipped")
            ann.participate(joined, dismiss = false, snooze = false, groupScope = false).expect(OK)
            bob.participate(skipped, dismiss = false, snooze = false, groupScope = false).expect(OK)
            val foreign = cat.groupAlarm(cat.createGroup("Theirs"), "Foreign")
            val window = "from=2026-10-19T21:50:00Z&to=2026-10-22T21:50:00Z"
            val plan = ann.get("/plan?$window").expect(OK).decode<SchedulePlanResponse>()
            assertEquals(Instant.parse("2026-10-19T21:50:00Z"), plan.from); assertEquals(Instant.parse("2026-10-22T21:50:00Z"), plan.to)
            assertEquals("Asia/Seoul", plan.displayZoneId)
            assertEquals(9, plan.items.size, "3 days × 3 alarms")
            assertTrue(plan.items.none { it.alarmId == foreign })
            assertEquals(plan.items.sortedWith(compareBy({ it.plannedAt }, { it.alarmId })), plan.items)
            assertEquals(listOf(FIRST_PLANNED, FIRST_PLANNED + 1.days, FIRST_PLANNED + 2.days), plan.items.map { it.plannedAt }.distinct())
            val byAlarm = plan.items.groupBy { it.alarmId }
            assertEquals(mapOf(personal to true, joined to true, skipped to false), byAlarm.mapValues { (_, v) -> v.map { it.optedIn }.distinct().single() })
            assertEquals(mapOf(personal to "Mine", joined to "Joined", skipped to "Skipped"), byAlarm.mapValues { (_, v) -> v.first().title })
            assertEquals("PERSONAL", byAlarm.getValue(personal).first().scope!!.name)
            val first = byAlarm.getValue(joined).first()
            assertEquals(occurrenceId(joined), first.occurrenceId)
            assertEquals("2026-10-20", first.displayLocalDate.toString())
            assertEquals("2026-10-19", ann.get("/plan?$window&displayZoneId=UTC").decode<SchedulePlanResponse>().items.first().displayLocalDate.toString())
            // Each viewer gets their own opt-in; a member sees no one else's personal alarms.
            val bobPlan = bob.get("/plan?$window").decode<SchedulePlanResponse>()
            assertEquals(mapOf(joined to false, skipped to true), bobPlan.items.groupBy { it.alarmId }.mapValues { (_, v) -> v.map { it.optedIn }.distinct().single() })
            // Default window now → 7 days; at most 31 days; a reversed window is rejected.
            assertEquals(21, ann.get("/plan").decode<SchedulePlanResponse>().items.size)
            ann.get("/plan?from=2026-10-19T00:00:00Z&to=2026-11-20T00:00:00Z").expect(BadRequest, "PLAN_WINDOW_TOO_LARGE")
            ann.get("/plan?from=2026-10-22T00:00:00Z&to=2026-10-21T00:00:00Z").expect(BadRequest, "PLAN_WINDOW_TOO_LARGE")
            ann.get("/plan?from=yesterday").expect(BadRequest, "INVALID_FROM")
            // The web reads the same projection; deleted alarms and left groups drop out.
            assertEquals(9, web("ann").get("/plan?$window").expect(OK).decode<SchedulePlanResponse>().items.size)
            ann.delete("/alarms/$skipped?baseRevision=1").expect(OK)
            assertTrue(ann.get("/plan?$window").decode<SchedulePlanResponse>().items.none { it.alarmId == skipped })
            bob.delete("/groups/$g/members/me").expect(NoContent)
            assertEquals(0, bob.get("/plan?$window").decode<SchedulePlanResponse>().items.size)
        }
    }

    // ------------------------------------------------------------------ G12

    @Test fun g12ResyncHintsOnlyThatDeviceAndIsLimited() = TestEnv().use { env ->
        env.http {
            val phone = user("ann"); val tablet = login("ann", installation = "tablet-ann-1"); val browser = web("ann")
            env.worker().drain(); env.push.sent.clear()
            val key = newKey()
            browser.post("/devices/${tablet.deviceId}/resync", idem = key).expect(NoContent)
            val replay = browser.post("/devices/${tablet.deviceId}/resync", idem = key).expect(NoContent)
            assertEquals("true", replay.headers["Idempotency-Replayed"], "a retry replays, no second hint")
            env.worker().drain()
            val pushed = env.push.sent.filter { it.data["type"] == "SYNC_FETCH_HINT" }
            assertEquals(listOf(tablet.deviceId), pushed.map { it.data["targetDeviceId"] })
            val hint = ProtocolJson.tolerant.parseToJsonElement(pushed.single().data.getValue("payload")).jsonObject
            assertEquals(SyncFetchReason.RESYNC, hint["reason"]!!.jsonPrimitive.content)
            assertEquals(tablet.deviceId, hint["aggregateId"]!!.jsonPrimitive.content)
            // Every resync is a new aggregate revision (never discarded as a duplicate).
            phone.post("/devices/${tablet.deviceId}/resync").expect(NoContent)
            val revisions = phone.get("/sync?cursor=0").decode<SyncPage>().events.filter { it["type"]!!.jsonPrimitive.content == "SYNC_FETCH_HINT" }
                .map { it["aggregateRevision"]!!.jsonPrimitive.content.toLong() }
            assertEquals(2, revisions.size); assertTrue(revisions[1] > revisions[0], "$revisions")
            phone.post("/devices/${tablet.deviceId}/resync").expect(NoContent)
            phone.post("/devices/${tablet.deviceId}/resync").expect(TooManyRequests)
            phone.post("/devices/${phone.deviceId}/resync").expect(NoContent)
            // Browsers and switched-off devices hold no alarms; other people's devices do not exist.
            phone.post("/devices/${browser.deviceId}/resync").expect(UnprocessableEntity, "WEB_CANNOT_RECEIVE_ALARMS")
            phone.patch("/devices/${tablet.deviceId}", """{"alarmEnabled":false}""").expect(OK)
            phone.post("/devices/${tablet.deviceId}/resync").expect(UnprocessableEntity, "DEVICE_NOT_ALARM_ENABLED")
            val bob = user("bob")
            bob.post("/devices/${phone.deviceId}/resync").expect(NotFound)
            phone.delete("/devices/${tablet.deviceId}").expect(NoContent)
            phone.post("/devices/${tablet.deviceId}/resync").expect(NotFound)
        }
    }

    // ------------------------------------------------------------------ G13

    @Test fun g13HistoryNamesTheSenderOnlyWhileShared() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob"); val cat = user("cat")
            val g = owner.createGroup(); val t = owner.invite(g); bob.join(t); cat.join(t)
            val a = owner.groupAlarm(g)
            owner.participate(a).expect(OK); bob.participate(a).expect(OK)
            cat.participate(a, dismiss = false, snooze = false, groupScope = false).expect(OK)
            owner.put("/groups/$g/members/me/sharing", """{"shareResponse":true,"baseShareRevision":"0"}""").expect(OK)
            env.clock.current = FIRST_PLANNED + 30.seconds
            owner.act(a, "DISMISS", "CONSENTED_GROUP", at = env.clock.now()).expect(OK)
            val stop = bob.get("/sync?cursor=0&limit=100").decode<SyncPage>().events.single { it["type"]!!.jsonPrimitive.content == "STOP_OCCURRENCE" }
            bob.post("/sync/acks", """{"acks":[{"eventId":"${stop["eventId"]!!.jsonPrimitive.content}","status":"APPLIED"}]}""", idem = null).expect(OK)
            suspend fun effects() = bob.get("/history/me").expect(OK).decode<HistoryPage>().items.single().let { it.appliedEffects to it.effects }
            var (applied, effects) = effects()
            assertEquals(listOf("DISMISS"), applied.map { it.name })
            assertEquals(listOf("DISMISS" to "Own"), effects!!.map { it.type.name to it.actorDisplayName })
            assertNull(cat.get("/history/me").decode<HistoryPage>().items.singleOrNull()?.effects, "no applied command → no effects field")
            // The export never carries another person's name.
            val export = env.db.blockingTx { with(env.api.rights) { buildExport(UUID.fromString(bob.userId)) } }
            assertEquals(listOf(null), export.history.single().effects!!.map { it.actorDisplayName })
            // Sharing OFF hides the name again (the command itself stays); back ON shows it.
            owner.put("/groups/$g/members/me/sharing", """{"shareResponse":false,"baseShareRevision":"1"}""").expect(OK)
            effects = effects().second
            assertEquals(listOf("DISMISS" to null), effects!!.map { it.type.name to it.actorDisplayName })
            owner.put("/groups/$g/members/me/sharing", """{"shareResponse":true,"baseShareRevision":"2"}""").expect(OK)
            assertEquals("Own", effects().second!!.single().actorDisplayName)
            // A former member keeps the record without the sender.
            bob.delete("/groups/$g/members/me").expect(NoContent)
            effects = effects().second
            assertEquals(listOf("DISMISS" to null), effects!!.map { it.type.name to it.actorDisplayName })
            assertFalse("Own" in bob.get("/history/me").body)
        }
    }

    // ------------------------------------------------------------------ review alt2 (조건부 승인) additions

    /** G9b through the restore re-application (PRD 6.7): the journaled LEFT / ACCOUNT_DELETED and choice decide the reason. */
    @Test fun g9bRestoreReapplicationKeepsTheReason() = TestEnv().use { env ->
        env.http {
            val ann = user("ann"); val bob = user("bob"); val cat = user("cat"); val dan = user("dan"); val eve = user("eve")
            val fay = user("fay"); val gus = user("gus")
            val g1 = ann.createGroup("One"); val t1 = ann.invite(g1); bob.join(t1); env.clock.advance(1.minutes); cat.join(t1)
            val g2 = ann.createGroup("Two"); val t2 = ann.invite(g2); eve.join(t2); env.clock.advance(1.minutes); dan.join(t2)
            val g3 = fay.createGroup("Three"); gus.join(fay.invite(g3))
            fay.delete("/groups/$g3/members/me").expect(NoContent)
            ann.reauth()
            ann.post("/account/deletion", """{"confirm":true,"successors":[{"groupId":"$g1","userId":"${cat.userId}"},{"groupId":"$g2","userId":"${dan.userId}"}]}""")
                .expect(Accepted)
            env.db.blockingTx { with(env.api.rights) { exportJournal(env.journalDir) } }
            // Restore to a point before both departures (no owner change recorded yet); in g2 dan has left meanwhile.
            val annId = UUID.fromString(ann.userId)
            env.db.blockingTx {
                sqlUpdate("DELETE FROM revocation_journal")
                sqlUpdate("UPDATE users SET deletion_status = 'ACTIVE', deletion_requested_at = NULL, account_epoch = account_epoch - 1 WHERE id = ?", annId)
                for ((g, owner) in listOf(g1 to annId, g2 to annId, g3 to UUID.fromString(fay.userId))) {
                    sqlUpdate("UPDATE memberships SET role = 'MEMBER' WHERE group_id = ? AND role = 'OWNER'", UUID.fromString(g))
                    sqlUpdate("UPDATE memberships SET role = 'OWNER', removed_at = NULL, membership_epoch = membership_epoch - 1 WHERE group_id = ? AND user_id = ?", UUID.fromString(g), owner)
                    sqlUpdate("UPDATE groups SET owner_changed_at = NULL, owner_change_reason = NULL, previous_owner_id = NULL WHERE id = ?", UUID.fromString(g))
                }
                sqlUpdate("UPDATE memberships SET removed_at = now(), membership_epoch = membership_epoch + 1 WHERE group_id = ? AND user_id = ?", UUID.fromString(g2), UUID.fromString(dan.userId))
            }
            assertNull(gus.group(g3).ownerChange)
            env.db.blockingTx { with(env.api.rights) { reapply(env.api.rights.readJournal(env.journalDir), env.api.accounts) } }
            assertEquals(OwnerChangeReason.TRANSFER to null, cat.group(g1).ownerChange!!.let { it.reason to it.fromDisplayName }, "chosen in the deletion flow")
            assertEquals(OwnerChangeReason.AUTO_DELETED to null, eve.group(g2).ownerChange!!.let { it.reason to it.fromDisplayName }, "invalid choice → rule")
            assertEquals(OwnerChangeReason.AUTO_LEFT to "Fay", gus.group(g3).ownerChange!!.let { it.reason to it.fromDisplayName }, "a journaled leave")
        }
    }

    /** G13: the viewer stays, the sender goes — leaving the group or deleting the account hides the name. */
    @Test fun g13SenderWhoLeavesOrDeletesIsNotNamed() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob"); val cat = user("cat"); val dan = user("dan")
            val g = owner.createGroup(); val t = owner.invite(g); bob.join(t); cat.join(t); dan.join(t)
            val first = owner.groupAlarm(g, "First"); val second = owner.groupAlarm(g, "Second")
            bob.participate(first).expect(OK); dan.participate(second).expect(OK)
            cat.participate(first).expect(OK); cat.participate(second).expect(OK)
            for (sender in listOf(bob, dan)) sender.put("/groups/$g/members/me/sharing", """{"shareResponse":true,"baseShareRevision":"0"}""").expect(OK)
            env.clock.current = FIRST_PLANNED + 30.seconds
            bob.act(first, "DISMISS", "CONSENTED_GROUP", at = env.clock.now()).expect(OK)
            dan.act(second, "DISMISS", "CONSENTED_GROUP", at = env.clock.now()).expect(OK)
            val stops = cat.get("/sync?cursor=0&limit=100").decode<SyncPage>().events.filter { it["type"]!!.jsonPrimitive.content == "STOP_OCCURRENCE" }
            assertEquals(2, stops.size)
            cat.post("/sync/acks", """{"acks":[${stops.joinToString(",") { """{"eventId":"${it["eventId"]!!.jsonPrimitive.content}","status":"APPLIED"}""" }}]}""", idem = null).expect(OK)
            suspend fun senders() = cat.get("/history/me").expect(OK).decode<HistoryPage>().items.associate { it.alarmId to it.effects!!.single().actorDisplayName }
            assertEquals(mapOf(first to "Bob", second to "Dan"), senders())
            bob.delete("/groups/$g/members/me").expect(NoContent)
            assertEquals(mapOf(first to null, second to "Dan"), senders(), "a sender who left is not named")
            dan.reauth(); dan.post("/account/deletion", """{"confirm":true}""").expect(Accepted)
            assertEquals(mapOf(first to null, second to null), senders(), "a deleting account is not named")
            env.db.blockingTx { with(env.api.rights) { purgeUser(UUID.fromString(dan.userId)) } }
            assertEquals(mapOf(first to null, second to null), senders(), "nor after the purge")
        }
    }

    /** G11 window bounds: exactly 31 days is allowed, one millisecond more is not. */
    @Test fun g11PlanAcceptsExactlyThirtyOneDays() = TestEnv().use { env ->
        env.http {
            val ann = user("ann"); val alarm = ann.personalAlarm()
            val plan = ann.get("/plan?from=2026-10-19T21:50:00Z&to=2026-11-19T21:50:00Z").expect(OK).decode<SchedulePlanResponse>()
            assertEquals(31, plan.items.size)
            assertEquals(FIRST_PLANNED + 30.days, plan.items.last().plannedAt)
            assertTrue(plan.items.all { it.alarmId == alarm })
            ann.get("/plan?from=2026-10-19T21:50:00Z&to=2026-11-19T21:50:00.001Z").expect(BadRequest, "PLAN_WINDOW_TOO_LARGE")
            assertEquals(0, ann.get("/plan?from=2026-10-19T21:50:00Z&to=2026-10-19T21:50:00Z").expect(OK).decode<SchedulePlanResponse>().items.size)
        }
    }

    /**
     * G11 over DST weeks in America/New_York (expected instants computed by hand, not by the planner): fall back 2026-11-01
     * (01:30 happens twice → the earlier, EDT) and spring forward 2027-03-14 (02:30 does not exist → 03:30 EDT).
     */
    @Test fun g11PlanFollowsDstTransitionsInAlarmZone() = TestEnv().use { env ->
        env.http {
            enroll("ann", zone = "America/New_York").expect(OK)
            val ann = login("ann")
            suspend fun alarm(time: String, title: String) = ann.post("/alarms",
                """{"scope":"PERSONAL","title":"$title","schedule":{"localTime":"$time","weekdays":127,"zoneId":"America/New_York","startDate":"2026-10-20"}}""")
                .expect(Created).json["definition"]!!.jsonObject["alarmId"]!!.jsonPrimitive.content
            val seven = alarm("07:00", "Seven"); val early = alarm("01:30", "Early"); val gap = alarm("02:30", "Gap")
            fun List<app.larmu.shared.protocol.PlanOccurrenceDto>.of(id: String) = filter { it.alarmId == id }.map { it.plannedAt.toString() }
            val fall = ann.get("/plan?from=2026-10-29T00:00:00Z&to=2026-11-04T00:00:00Z").expect(OK).decode<SchedulePlanResponse>()
            assertEquals("America/New_York", fall.displayZoneId)
            assertEquals(listOf("2026-10-29T11:00:00Z", "2026-10-30T11:00:00Z", "2026-10-31T11:00:00Z", "2026-11-01T12:00:00Z", "2026-11-02T12:00:00Z",
                "2026-11-03T12:00:00Z"), fall.items.of(seven))
            assertEquals(listOf("2026-10-29T05:30:00Z", "2026-10-30T05:30:00Z", "2026-10-31T05:30:00Z", "2026-11-01T05:30:00Z", "2026-11-02T06:30:00Z",
                "2026-11-03T06:30:00Z"), fall.items.of(early))
            assertEquals(listOf("2026-10-29T06:30:00Z", "2026-10-30T06:30:00Z", "2026-10-31T06:30:00Z", "2026-11-01T07:30:00Z", "2026-11-02T07:30:00Z",
                "2026-11-03T07:30:00Z"), fall.items.of(gap))
            // One occurrence per local day, labelled with the alarm-zone date (also the display date here).
            val earlyDates = fall.items.filter { it.alarmId == early }.map { it.alarmLocalDate.toString() to it.displayLocalDate.toString() }
            assertEquals((29..31).map { "2026-10-$it" }.plus((1..3).map { "2026-11-0$it" }).map { it to it }, earlyDates)
            assertTrue(fall.items.all { it.localLabel.isNotBlank() })
            val spring = ann.get("/plan?from=2027-03-11T00:00:00Z&to=2027-03-18T00:00:00Z").expect(OK).decode<SchedulePlanResponse>()
            assertEquals(listOf("2027-03-11T07:30:00Z", "2027-03-12T07:30:00Z", "2027-03-13T07:30:00Z", "2027-03-14T07:30:00Z", "2027-03-15T06:30:00Z",
                "2027-03-16T06:30:00Z", "2027-03-17T06:30:00Z"), spring.items.of(gap))
            assertEquals("2027-03-14", spring.items.single { it.alarmId == gap && it.plannedAt.toString() == "2027-03-14T07:30:00Z" }.alarmLocalDate.toString())
            assertEquals(listOf("2027-03-11T12:00:00Z", "2027-03-12T12:00:00Z", "2027-03-13T12:00:00Z", "2027-03-14T11:00:00Z", "2027-03-15T11:00:00Z",
                "2027-03-16T11:00:00Z", "2027-03-17T11:00:00Z"), spring.items.of(seven))
            // Sorted by instant across alarms and zones.
            assertEquals(spring.items.sortedWith(compareBy({ it.plannedAt }, { it.alarmId })), spring.items)
        }
    }

    /**
     * G11 worst case for one user (review alt2, 11.6): 100 personal + 10 groups × 50 alarms, daily, over the 31-day maximum
     * = 18,600 items in one response (no truncation until S1-c's contract window). Records size and time; the bound is only a
     * sanity guard.
     */
    @Test fun g11WorstCasePlanIsCompleteAndMeasured() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val groups = (1..10).map { ann.createGroup("G$it") }
            val now = env.clock.now(); val owner = UUID.fromString(ann.userId)
            env.db.blockingTx {
                sqlUpdate("""INSERT INTO alarms(id, scope, owner_user_id, title, revision, schedule_version, effective_at, created_by, updated_by, created_at, updated_at)
                    SELECT gen_random_uuid(), 'PERSONAL', ?, 'Personal ' || i, 1, 1, ?, ?, ?, ?, ? FROM generate_series(1, 100) i""", owner, now, owner, owner, now, now)
                sqlUpdate("""INSERT INTO alarms(id, scope, group_id, title, revision, schedule_version, effective_at, created_by, updated_by, created_at, updated_at)
                    SELECT gen_random_uuid(), 'GROUP', g, 'Group ' || i, 1, 1, ?, ?, ?, ?, ? FROM unnest(?) g, generate_series(1, 50) i""",
                    now, owner, owner, now, now, uuidArray(groups.map(UUID::fromString)))
                sqlUpdate("""INSERT INTO alarm_versions(alarm_id, version, effective_at, local_time, weekdays, zone_id, start_date, enabled)
                    SELECT id, 1, effective_at, '07:00', 127, 'Asia/Seoul', DATE '2026-10-20', true FROM alarms""")
            }
            val window = "from=2026-10-19T21:50:00Z&to=2026-11-19T21:50:00Z"
            val timings = mutableListOf<Long>()
            var res: Res? = null
            repeat(3) {
                val started = System.nanoTime()
                res = ann.get("/plan?$window").expect(OK)
                timings += (System.nanoTime() - started) / 1_000_000
            }
            // S1-c cap: whole instants up to 2,000 items (3 × 600), `to` moved back; continuing from `to` gives all 18,600.
            val plan = res!!.decode<SchedulePlanResponse>()
            assertEquals(1_800, plan.items.size)
            assertEquals(Instant.parse("2026-10-22T22:00:00Z"), plan.to); assertTrue(plan.truncated)
            val bytes = res!!.body.encodeToByteArray().size
            println("plan worst case (first capped page): items=${plan.items.size} bytes=$bytes ms=$timings")
            assertTrue(timings.min() < 30_000, "sanity bound only: $timings")
            val all = plan.items.toMutableList()
            var page = plan
            while (page.to != Instant.parse("2026-11-19T21:50:00Z")) {
                page = ann.get("/plan?from=${page.to}&to=2026-11-19T21:50:00Z").expect(OK).decode<SchedulePlanResponse>()
                all += page.items
            }
            assertEquals(18_600, all.size); assertFalse(page.truncated)
            assertEquals(600, all.map { it.alarmId }.distinct().size)
        }
    }
}
