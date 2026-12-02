package app.larmu.server

import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.server.service.Limits
import app.larmu.server.service.capByInstant
import app.larmu.server.service.uuidArray
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.OwnKind
import app.larmu.shared.protocol.ActionResponse
import app.larmu.shared.protocol.EffectSource
import app.larmu.shared.protocol.MemberStateChanged
import app.larmu.shared.protocol.ProtocolCodec
import app.larmu.shared.protocol.RingPlanRemoteStop
import app.larmu.shared.protocol.RingPlanResponse
import app.larmu.shared.protocol.SchedulePlanResponse
import app.larmu.shared.protocol.SyncPage
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode.Companion.BadRequest
import io.ktor.http.HttpStatusCode.Companion.Conflict
import io.ktor.http.HttpStatusCode.Companion.Created
import io.ktor.http.HttpStatusCode.Companion.Forbidden
import io.ktor.http.HttpStatusCode.Companion.NotFound
import io.ktor.http.HttpStatusCode.Companion.OK
import io.ktor.http.HttpStatusCode.Companion.UnprocessableEntity
import io.ktor.utils.io.readUTF8Line
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.Instant
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** S1-c web secondary ringing server (docs/s1-verification.md 12절, m4-api-gap 2.2b C1~C7, PRD 개정 7 FR-029/030). */
class S1cTest {
    private suspend fun Actor.ringPlan(query: String = ""): RingPlanResponse = get("/ring-plan$query").expect(OK).decode<RingPlanResponse>()

    private suspend fun Actor.revision(alarmId: String): String =
        get("/alarms/$alarmId").expect(OK).json["participation"]!!.jsonObject["revision"]!!.jsonPrimitive.content

    private fun TestEnv.eventSeq(userId: String): Long =
        db.blockingTx { sqlQuery("SELECT event_seq FROM users WHERE id = ?", UUID.fromString(userId)) { it.getLong(1) }.single() }

    /** Pushes queued for [deviceId] about [occurrence]: (event type, priority). */
    private fun TestEnv.outbox(deviceId: String, occurrence: String): List<Pair<String, String>> = db.blockingTx {
        sqlQuery("""SELECT e.type, o.priority FROM delivery_outbox o JOIN sync_events e ON e.event_id = o.event_id
                    WHERE o.device_id = ? AND e.occurrence_id = ? ORDER BY o.id""", UUID.fromString(deviceId), UUID.fromString(occurrence)) {
            it.getString(1) to it.getString(2)
        }
    }

    private fun TestEnv.gate(userId: String, occurrence: String): Pair<Int, Int>? = db.blockingTx {
        sqlQuery("SELECT snooze_count, remote_snooze_count FROM member_action_gates WHERE user_id = ? AND occurrence_id = ?",
            UUID.fromString(userId), UUID.fromString(occurrence)) { it.getInt(1) to it.getInt(2) }.singleOrNull()
    }

    private fun actionBody(type: String, at: Instant, actionId: String = UUID.randomUUID().toString(), base: String? = "0", scope: String = "SELF_DEVICES") =
        """{"actionId":"$actionId","type":"$type","requestedScope":"$scope"${base?.let { ",\"baseMemberRevision\":\"$it\"" } ?: ""},"clientActionAt":"$at"}"""

    // ------------------------------------------------------------------ C1

    @Test fun ringPlanOnlyOptedInWithOwnState() = TestEnv().use { env ->
        env.http {
            val ann = user("ann"); val bob = user("bob")
            val g = ann.createGroup(); bob.join(ann.invite(g)).expect(OK)
            val joined = ann.groupAlarm(g, "Joined"); val skipped = ann.groupAlarm(g, "Skipped")
            ann.participate(joined, dismiss = false, snooze = false, groupScope = false).expect(OK)
            bob.participate(joined).expect(OK); bob.participate(skipped).expect(OK)
            val mine = ann.personalAlarm("Mine"); val gone = ann.personalAlarm("Gone")
            val off = ann.post("/alarms", """{"scope":"PERSONAL","title":"Off","schedule":{"localTime":"07:00","weekdays":127,"zoneId":"Asia/Seoul",
                "startDate":"2026-10-20","enabled":false}}""").expect(Created).json["definition"]!!.jsonObject["alarmId"]!!.jsonPrimitive.content
            val web = ringingWeb("ann")
            env.clock.current = FIRST_PLANNED + 30.seconds
            val now = env.clock.now()
            // Phone SELF snooze, then a personal alarm deleted after its occurrence started.
            ann.act(mine, "SNOOZE", at = now).expect(OK)
            ann.delete("/alarms/$gone?baseRevision=1").expect(OK)

            val res = web.get("/ring-plan").expect(OK)
            val plan = res.decode<RingPlanResponse>()
            assertEquals(ann.userId, plan.userId)
            assertEquals(now, plan.serverNow); assertEquals(now, plan.generatedAt)
            assertEquals(now - 60.minutes, plan.from); assertEquals(now + 48.hours, plan.to)
            assertEquals(false, plan.truncated)
            assertEquals(env.eventSeq(ann.userId), plan.cursor)
            // Personal + opted-in group alarm (3 days each), the deleted alarm only for its started occurrence; never the
            // opted-out group alarm or a disabled alarm.
            val byAlarm = plan.items.groupBy { it.alarmId }
            assertEquals(setOf(mine, joined, gone), byAlarm.keys, "skipped=$skipped off=$off")
            assertEquals(3, byAlarm.getValue(mine).size); assertEquals(3, byAlarm.getValue(joined).size)
            assertEquals(listOf(FIRST_PLANNED), byAlarm.getValue(gone).map { it.plannedAt })
            assertEquals(plan.items.sortedWith(compareBy({ it.plannedAt }, { it.alarmId })), plan.items)

            val snoozed = byAlarm.getValue(mine).first()
            assertEquals(occurrenceId(mine), snoozed.occurrenceId)
            assertEquals(OwnKind.SNOOZED, snoozed.ownState); assertEquals(now + 5.minutes, snoozed.snoozeUntil)
            assertEquals(1, snoozed.snoozeCount); assertEquals(0, snoozed.remoteSnoozeCount); assertEquals(1, snoozed.memberRevision)
            assertEquals(FIRST_PLANNED + 10.minutes, snoozed.lateRingUntil); assertEquals(FIRST_PLANNED + 60.minutes, snoozed.expiresAt)
            assertEquals(AlarmScope.PERSONAL, snoozed.scope); assertNull(snoozed.groupId); assertEquals("Mine", snoozed.title)
            assertEquals(5, snoozed.snoozeMinutes); assertNull(snoozed.remoteStopped)
            assertTrue("7:00" in snoozed.localLabel, snoozed.localLabel)
            val tomorrow = byAlarm.getValue(mine)[1]
            assertEquals(OwnKind.NONE, tomorrow.ownState); assertEquals(0, tomorrow.memberRevision); assertEquals(0, tomorrow.snoozeCount)
            val group = byAlarm.getValue(joined).first()
            assertEquals(AlarmScope.GROUP, group.scope); assertEquals(g, group.groupId); assertEquals(OwnKind.NONE, group.ownState)
            assertEquals(ActionScope.SELF_DEVICES, group.dismissScope); assertEquals(ActionScope.SELF_DEVICES, group.snoozeScope)
            // Nothing about other members (or who acted).
            assertTrue(bob.userId !in res.body && "actor" !in res.body, res.body)

            // Opt-in is per user: Bob's plan has the alarm Ann skipped; opting out drops it from Ann's.
            assertEquals(setOf(joined, skipped), bob.ringPlan().items.map { it.alarmId }.toSet())
            ann.put("/alarms/$joined/participation", """{"optedIn":false,"snoozeMinutes":5,"dismissScope":"SELF_DEVICES","snoozeScope":"SELF_DEVICES",
                "allowRemoteDismiss":false,"allowRemoteSnooze":false,"baseRevision":"${ann.revision(joined)}"}""").expect(OK)
            assertEquals(setOf(mine, gone), web.ringPlan().items.map { it.alarmId }.toSet())
            // Leaving the group drops its alarms too.
            bob.delete("/groups/$g/members/me").expect(io.ktor.http.HttpStatusCode.NoContent)
            assertEquals(emptyList(), bob.ringPlan().items)
        }
    }

    @Test fun ringPlanWindowFollowsDstAndBounds() = TestEnv(start = Instant.parse("2026-10-31T10:00:00Z")).use { env ->
        env.http {
            val ann = user("ann")
            val ny = ann.post("/alarms", """{"scope":"PERSONAL","title":"NY","schedule":{"localTime":"07:00","weekdays":127,"zoneId":"America/New_York",
                "startDate":"2026-10-30"}}""").expect(Created).json["definition"]!!.jsonObject["alarmId"]!!.jsonPrimitive.content
            val web = ringingWeb("ann")
            // America/New_York leaves DST on 2026-11-01: 07:00 is 11:00Z before and 12:00Z after (hand-computed).
            val plan = web.ringPlan("?from=2026-10-31T00:00:00Z&to=2026-11-03T00:00:00Z&displayZoneId=America/New_York&formatLocale=en-US&hourCycle=H12&uiLanguage=en")
            assertEquals(listOf("2026-10-31T11:00:00Z", "2026-11-01T12:00:00Z", "2026-11-02T12:00:00Z").map(Instant::parse), plan.items.map { it.plannedAt })
            assertTrue(plan.items.all { it.alarmId == ny && "7:00 AM" in it.localLabel }, plan.items.map { it.localLabel }.toString())
            // At most 7 days, never backwards, well-formed instants.
            web.get("/ring-plan?from=2026-10-31T00:00:00Z&to=2026-11-07T00:00:00Z").expect(OK)
            web.get("/ring-plan?from=2026-10-31T00:00:00Z&to=2026-11-07T00:00:00.001Z").expect(BadRequest, "PLAN_WINDOW_TOO_LARGE")
            web.get("/ring-plan?from=2026-11-01T00:00:00Z&to=2026-10-31T00:00:00Z").expect(BadRequest, "PLAN_WINDOW_TOO_LARGE")
            web.get("/ring-plan?from=yesterday").expect(BadRequest, "INVALID_FROM")
            web.get("/ring-plan?displayZoneId=Mars/Base").expect(BadRequest)
            call(HttpMethod.Get, "/ring-plan").expect(io.ktor.http.HttpStatusCode.Unauthorized)
        }
    }

    @Test fun ringPlanUserIdAndRemoteStopped() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob"); val cat = user("cat")
            val g = owner.createGroup(); val t = owner.invite(g); bob.join(t).expect(OK); cat.join(t).expect(OK)
            val a = owner.groupAlarm(g)
            listOf(owner, bob, cat).forEach { it.participate(a).expect(OK) }
            val bobWeb = ringingWeb("bob")
            val occ = occurrenceId(a)
            suspend fun stop(): RingPlanRemoteStop? = bobWeb.ringPlan().items.first { it.occurrenceId == occ }.remoteStopped
            env.clock.current = FIRST_PLANNED + 30.seconds
            bob.ringing(a, seq = 1).expect(OK)
            assertNull(stop())

            // Group snooze (Bob's phone is ringing): the web rings again at `until`; counts are the server's.
            val snoozeAt = env.clock.now()
            assertEquals(1, cat.act(a, "SNOOZE", "CONSENTED_GROUP", at = snoozeAt).expect(OK).decode<ActionResponse>().fanOut.targeted)
            assertEquals(RingPlanRemoteStop(ActionType.SNOOZE, snoozeAt + 5.minutes), stop())
            bobWeb.ringPlan().items.first { it.occurrenceId == occ }.let {
                assertEquals(OwnKind.NONE, it.ownState, "the effect stays separate from Bob's own state")
                assertEquals(1, it.snoozeCount); assertEquals(1, it.remoteSnoozeCount)
            }
            // Group dismiss wins over the snooze; the actor is never named.
            env.clock.advance(5.seconds)
            owner.act(a, "DISMISS", "CONSENTED_GROUP", at = env.clock.now()).expect(OK)
            assertEquals(RingPlanRemoteStop(ActionType.DISMISS), stop())
            val body = bobWeb.get("/ring-plan").body
            assertTrue(owner.userId !in body && cat.userId !in body, body)
            assertEquals(bob.userId, bobWeb.ringPlan().userId)

            // Bob's phone applies the dismiss, then Bob withdraws dismiss consent: an applied effect stays applied but no longer
            // matches the current consent epoch, so only the (still pending) snooze is left.
            val stopEvent = bob.get("/sync?cursor=0&limit=100").decode<SyncPage>().events.first {
                it["type"]!!.jsonPrimitive.content == "STOP_OCCURRENCE" && it["source"]?.jsonPrimitive?.content == "GROUP_REMOTE"
            }["eventId"]!!.jsonPrimitive.content
            bob.post("/sync/acks", """{"acks":[{"eventId":"$stopEvent","status":"APPLIED"}]}""", idem = null).expect(OK)
            assertEquals(listOf("APPLIED"), env.db.blockingTx {
                sqlQuery("SELECT status FROM remote_effects WHERE target_user_id = ? AND type = 'DISMISS'", UUID.fromString(bob.userId)) { it.getString(1) }
            })
            bob.post("/alarms/$a/consents/revoke", """{"type":"DISMISS"}""").expect(OK)
            assertEquals(RingPlanRemoteStop(ActionType.SNOOZE, snoozeAt + 5.minutes), stop())
            // Revoking snooze consent cancels the pending snooze: nothing left.
            bob.post("/alarms/$a/consents/revoke", """{"type":"SNOOZE"}""").expect(OK)
            assertNull(stop())

            // Consent again (new epochs): a fresh group dismiss counts, the old applied one never comes back, and a command
            // past its TTL (120 s) is stale for the web as it is for an Android device that was offline.
            bob.participate(a).expect(OK)
            assertNull(stop())
            cat.act(a, "DISMISS", "CONSENTED_GROUP", at = env.clock.now()).expect(OK)
            assertEquals(RingPlanRemoteStop(ActionType.DISMISS), stop())
            env.clock.advance(119.seconds)
            assertEquals(RingPlanRemoteStop(ActionType.DISMISS), stop())
            env.clock.advance(1.seconds)
            assertNull(stop())
        }
    }

    /**
     * Review M1: past occurrences fill the default window first. With 150 alarms at 06:00 and 100 at 07:00, the 06:50 plan is
     * the 06:00 page only — asking again before `to` returns the same page, paging at once with `from = to` shows 07:00.
     */
    @Test fun ringPlanPagesOnAtOnceWhenPastOccurrencesFillTheCap() = TestEnv().use { env ->
        env.http {
            val ann = user("ann"); val web = ringingWeb("ann")
            val owner = UUID.fromString(ann.userId); val now = env.clock.now() // 06:50 Asia/Seoul
            env.db.blockingTx {
                sqlUpdate("""INSERT INTO alarms(id, scope, owner_user_id, title, revision, schedule_version, effective_at, created_by, updated_by, created_at, updated_at)
                    SELECT gen_random_uuid(), 'PERSONAL', ?, CASE WHEN i <= 150 THEN 'Six ' ELSE 'Seven ' END || i, 1, 1, ?, ?, ?, ?, ?
                    FROM generate_series(1, 250) i""", owner, now - 1.hours, owner, owner, now - 1.hours, now)  // made an hour ago (S1-d9: not an import)
                // …and this browser has rung since before 06:00 (S1-d9: it rings nothing planned before its registration).
                sqlUpdate("UPDATE devices SET ringer_enabled_at = ? WHERE id = ?::uuid", now - 2.hours, web.deviceId)
                sqlUpdate("""INSERT INTO alarm_versions(alarm_id, version, effective_at, local_time, weekdays, zone_id, start_date, enabled)
                    SELECT id, 1, effective_at, CASE WHEN title LIKE 'Six %' THEN '06:00' ELSE '07:00' END, 127, 'Asia/Seoul', DATE '2026-10-20', true
                    FROM alarms""")
            }
            val six = FIRST_PLANNED - 1.hours
            val first = web.ringPlan()
            assertEquals(true, first.truncated); assertEquals(FIRST_PLANNED, first.to)
            assertEquals(List(150) { six }, first.items.map { it.plannedAt })
            env.clock.advance(9.minutes)
            val again = web.ringPlan()
            assertEquals(first.items.map { it.occurrenceId }, again.items.map { it.occurrenceId }, "06:59: still the 06:00 page")
            assertEquals(FIRST_PLANNED, again.to)
            val windowEnd = env.clock.now() + 48.hours
            val pages = mutableListOf(again)
            while (pages.last().truncated) pages += web.ringPlan("?from=${pages.last().to}&to=$windowEnd")
            val merged = pages.flatMap { it.items }
            assertEquals(100, pages[1].items.size); assertTrue(pages[1].items.all { it.plannedAt == FIRST_PLANNED })
            assertEquals(650, merged.size); assertEquals(650, merged.map { it.occurrenceId }.toSet().size)
            assertEquals(5, pages.size); assertEquals(windowEnd, pages.last().to)
            assertTrue(pages.all { it.cursor >= again.cursor }, "SSE resumes after the first page's cursor")
        }
    }

    /** Documented limit (W-D1, 12.2): a group snooze is shown only inside its TTL, even though its `until` is still ahead. */
    @Test fun groupSnoozePastItsTtlIsNotShownToTheWeb() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob")
            val g = owner.createGroup(); bob.join(owner.invite(g)).expect(OK)
            val a = owner.groupAlarm(g)
            owner.participate(a).expect(OK); bob.participate(a).expect(OK)
            val bobWeb = ringingWeb("bob")
            env.clock.current = FIRST_PLANNED + 30.seconds
            bob.ringing(a, seq = 1).expect(OK)
            val at = env.clock.now()
            assertEquals(1, owner.act(a, "SNOOZE", "CONSENTED_GROUP", at = at).expect(OK).decode<ActionResponse>().fanOut.targeted)
            suspend fun stop() = bobWeb.ringPlan().items.first { it.occurrenceId == occurrenceId(a) }.remoteStopped
            assertEquals(RingPlanRemoteStop(ActionType.SNOOZE, at + 5.minutes), stop())
            env.clock.advance(120.seconds)
            assertNull(stop(), "TTL over at ${env.clock.now()} although until ${at + 5.minutes} is ahead")
        }
    }

    // ------------------------------------------------------------------ C2

    @Test fun webSelfActionAllowedGroupForbidden() = TestEnv().use { env ->
        env.http {
            val bob = user("bob")
            val a = bob.personalAlarm("A"); val b = bob.personalAlarm("B")
            val web = web("bob")
            val occ = occurrenceId(a)
            val path = "/occurrences/$occ/actions"
            // Never ahead of time: outside the resolve window → 404, inside it but not started → 422.
            web.act(a, "DISMISS", at = env.clock.now()).expect(NotFound)
            env.clock.current = FIRST_PLANNED - 2.minutes
            web.act(a, "DISMISS", at = env.clock.now()).expect(UnprocessableEntity, "NOT_STARTED")
            web.act(a, "SNOOZE", at = env.clock.now()).expect(UnprocessableEntity, "NOT_STARTED")

            env.clock.current = FIRST_PLANNED + 30.seconds
            val now = env.clock.now()
            web.call(HttpMethod.Post, path, actionBody("DISMISS", now), csrf = null).expect(Forbidden, "CSRF_REQUIRED")
            web.call(HttpMethod.Post, path, actionBody("DISMISS", now), origin = "https://evil.example").expect(Forbidden, "ORIGIN_DENIED")
            web.act(a, "DISMISS", "CONSENTED_GROUP", at = now).expect(Forbidden, "WEB_ACTION_NOT_SUPPORTED")
            web.post(path, actionBody("DISMISS", now, base = null)).expect(BadRequest)
            web.act(a, "DISMISS", at = now - 6.minutes).expect(UnprocessableEntity, "CLIENT_TIME_RANGE")
            web.act(a, "DISMISS", at = now + 6.minutes).expect(UnprocessableEntity, "CLIENT_TIME_RANGE")
            assertEquals(emptyList(), env.db.blockingTx { sqlQuery("SELECT own_kind FROM member_states WHERE user_id = ?", UUID.fromString(bob.userId)) { it.getString(1) } })

            // SELF snooze from tab A; tab B (own Idempotency-Key, a later click, either base) sends the same actionId → one snooze.
            bob.ringing(a, seq = 1).expect(OK)
            val snoozeId = UUID.randomUUID().toString()
            val first = web.act(a, "SNOOZE", at = now, actionId = snoozeId).expect(OK).decode<ActionResponse>()
            assertEquals(OwnKind.SNOOZED, first.state.kind); assertEquals(1, first.state.revision)
            assertEquals("NONE", first.fanOut.status); assertEquals("SELF_SCOPE", first.fanOut.reason)
            env.clock.advance(3.seconds)
            listOf(1L, 0L).forEach { base ->
                val again = web.act(a, "SNOOZE", base = base, at = env.clock.now(), actionId = snoozeId).expect(OK).decode<ActionResponse>()
                assertEquals(first.state, again.state)
            }
            assertEquals(1 to 0, env.gate(bob.userId, occ))
            // The ringing Android gets the HIGH SNOOZE command once (the web itself receives no push).
            assertEquals(listOf("SNOOZE_OCCURRENCE" to "HIGH"), env.outbox(bob.deviceId, occ))
            assertEquals(emptyList(), env.outbox(web.deviceId, occ))

            // Same Idempotency-Key and body → receipt replay.
            val key = newKey(); val dismissId = UUID.randomUUID().toString()
            env.clock.current = first.state.snoozeUntil!! + 5.seconds
            bob.ringing(a, seq = 2).expect(OK)
            val body = actionBody("DISMISS", env.clock.now(), dismissId, base = "1")
            val dismissed = web.post(path, body, idem = key).expect(OK)
            assertEquals(OwnKind.DISMISSED, dismissed.decode<ActionResponse>().state.kind)
            val replay = web.post(path, body, idem = key).expect(OK)
            assertEquals("true", replay.headers["Idempotency-Replayed"]); assertEquals(dismissed.body, replay.body)
            // Another tab, another key, same actionId: same answer, no second STOP.
            env.clock.advance(2.seconds)
            val tab = web.post(path, actionBody("DISMISS", env.clock.now(), dismissId, base = "1")).expect(OK).decode<ActionResponse>()
            assertEquals(dismissed.decode<ActionResponse>().state, tab.state)
            assertEquals(listOf("SNOOZE_OCCURRENCE" to "HIGH", "STOP_OCCURRENCE" to "HIGH"), env.outbox(bob.deviceId, occ))

            // After expiry nothing is accepted, even for an occurrence nobody touched.
            env.clock.current = FIRST_PLANNED + 60.minutes
            web.act(b, "DISMISS", at = env.clock.now()).expect(UnprocessableEntity, "OCCURRENCE_CLOSED")
            web.act(a, "DISMISS", at = env.clock.now()).expect(UnprocessableEntity, "OCCURRENCE_CLOSED")
        }
    }

    /**
     * W9 review L4: a new leader tab does not know the old leader's action IDs (they are per tab), so a press there sends a new
     * actionId — with the member revision it last read. If the old leader's snooze was already accepted, that base is stale: the
     * server refuses a second snooze (no second snooze spent). A dismiss is not revision-gated (shared `ActionGate`: dismiss
     * wins, terminal) — accepted, which is what the person pressed.
     */
    @Test fun webSecondActionWithStaleBaseIsRefused() = TestEnv().use { env ->
        env.http {
            val bob = user("bob")
            val a = bob.personalAlarm("A")
            val web = web("bob")
            val occ = occurrenceId(a)
            env.clock.current = FIRST_PLANNED + 30.seconds
            bob.ringing(a, seq = 1).expect(OK)
            val first = web.act(a, "SNOOZE", base = 0L, at = env.clock.now(), actionId = UUID.randomUUID().toString()).expect(OK).decode<ActionResponse>()
            assertEquals(1, first.state.revision)
            env.clock.advance(2.seconds)
            web.act(a, "SNOOZE", base = 0L, at = env.clock.now(), actionId = UUID.randomUUID().toString()).expect(Conflict, "MEMBER_REVISION_CONFLICT")
            assertEquals(1 to 0, env.gate(bob.userId, occ)) // one snooze spent
            val dismissed = web.act(a, "DISMISS", base = 0L, at = env.clock.now(), actionId = UUID.randomUUID().toString()).expect(OK).decode<ActionResponse>()
            assertEquals(OwnKind.DISMISSED, dismissed.state.kind); assertEquals(2, dismissed.state.revision)
        }
    }

    @Test fun webSelfActionOnGroupAlarmStaysSelf() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob")
            val g = owner.createGroup(); bob.join(owner.invite(g)).expect(OK)
            val a = owner.groupAlarm(g); val other = owner.groupAlarm(g, "Other")
            owner.participate(a).expect(OK); bob.participate(a).expect(OK)
            val bobWeb = web("bob")
            env.clock.current = FIRST_PLANNED + 30.seconds
            owner.ringing(a, seq = 1).expect(OK)
            val r = bobWeb.act(a, "DISMISS", at = env.clock.now()).expect(OK).decode<ActionResponse>()
            assertEquals(OwnKind.DISMISSED, r.state.kind); assertEquals("SELF_SCOPE", r.fanOut.reason)
            // SELF never reaches anyone else, even though Bob's app scope for this alarm is the group.
            assertEquals(emptyList(), env.outbox(owner.deviceId, occurrenceId(a)))
            assertEquals(0L, env.db.blockingTx { sqlQuery("SELECT count(*) FROM remote_effects") { it.getLong(1) }.single() })
            // A group alarm Bob does not take part in stays closed to him.
            bobWeb.act(other, "DISMISS", at = env.clock.now()).expect(Forbidden, "NOT_PARTICIPATING")
        }
    }

    @Test fun webActionNeedsOriginAndNeverLeaksAcrossUsers() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob")
            val g = owner.createGroup(); bob.join(owner.invite(g)).expect(OK)
            val a = owner.groupAlarm(g)
            owner.participate(a).expect(OK); bob.participate(a).expect(OK)
            val ownerWeb = web("own"); val bobWeb = web("bob")
            env.clock.current = FIRST_PLANNED + 30.seconds
            val now = env.clock.now(); val occ = occurrenceId(a); val path = "/occurrences/$occ/actions"
            val x = UUID.randomUUID().toString()
            val snooze = """{"actionId":"$x","type":"SNOOZE","requestedScope":"SELF_DEVICES","baseMemberRevision":"0","clientActionAt":"$now","snoozeUntil":"${now + 5.minutes}"}"""
            ownerWeb.call(HttpMethod.Post, path, snooze, origin = null).expect(Forbidden, "ORIGIN_REQUIRED")
            val key = newKey()
            ownerWeb.post(path, snooze, idem = key).expect(OK)
            // Another user with the very same actionId, body and Idempotency-Key: his own fresh action, never the owner's receipt.
            val bobRes = bobWeb.post(path, snooze, idem = key).expect(OK)
            assertNull(bobRes.headers["Idempotency-Replayed"])
            assertEquals(1 to 0, env.gate(owner.userId, occ)); assertEquals(1 to 0, env.gate(bob.userId, occ))
            val lastIds = env.db.blockingTx {
                sqlQuery("SELECT user_id, last_action_id, own_kind FROM member_states WHERE occurrence_id = ?", UUID.fromString(occ)) {
                    it.getString(1) to (it.getString(2) to it.getString(3))
                }.toMap()
            }
            assertEquals(mapOf(owner.userId to (x to "SNOOZED"), bob.userId to (x to "SNOOZED")), lastIds)
            // The repeat shortcut reads only the caller's own row: Bob dismissing under the same ID changes Bob alone.
            assertEquals(OwnKind.DISMISSED, bobWeb.post(path, actionBody("DISMISS", now, x, base = "1")).expect(OK).decode<ActionResponse>().state.kind)
            assertEquals("SNOOZED", env.db.blockingTx {
                sqlQuery("SELECT own_kind FROM member_states WHERE occurrence_id = ? AND user_id = ?", UUID.fromString(occ), UUID.fromString(owner.userId)) { it.getString(1) }.single()
            })
            // After leaving the group its occurrences are not found, materialized or not.
            val later = owner.groupAlarm(g, "Later")
            bob.delete("/groups/$g/members/me").expect(io.ktor.http.HttpStatusCode.NoContent)
            bobWeb.act(a, "DISMISS", at = env.clock.now()).expect(NotFound)
            bobWeb.act(later, "DISMISS", at = env.clock.now()).expect(NotFound)
        }
    }

    // ------------------------------------------------------------------ C3 / D9

    @Test fun webAcksStillForbidden() = TestEnv().use { env ->
        env.http {
            val bob = user("bob")
            val g = bob.createGroup(); val a = bob.groupAlarm(g)
            bob.participate(a, dismiss = false, snooze = false, groupScope = false).expect(OK)
            val web = web("bob")
            env.clock.current = FIRST_PLANNED + 30.seconds
            val report = """{"executions":[{"occurrenceId":"${occurrenceId(a)}","alarmId":"$a","scheduleVersion":"1","plannedAt":"$FIRST_PLANNED",
                "status":"RINGING","executionSeq":"1","ringingCycleId":"web-tab"}]}"""
            web.post("/sync/acks", report, idem = null).expect(Forbidden, "WEB_ACTION_NOT_SUPPORTED")
            web.call(HttpMethod.Post, "/sync/acks", report, idem = null, csrf = null).expect(Forbidden, "WEB_ACTION_NOT_SUPPORTED")
            assertEquals(0L, env.db.blockingTx { sqlQuery("SELECT count(*) FROM device_executions") { it.getLong(1) }.single() })
            // D9 is unchanged: the web never grants remote consent.
            web.put("/alarms/$a/participation", """{"optedIn":true,"snoozeMinutes":5,"dismissScope":"SELF_DEVICES","snoozeScope":"SELF_DEVICES",
                "allowRemoteDismiss":true,"allowRemoteSnooze":false,"baseRevision":"${bob.revision(a)}","consentConfirmed":true}""").expect(Forbidden, "WEB_GRANT_NOT_SUPPORTED")
        }
    }

    // ------------------------------------------------------------------ C5

    @Test fun phoneSelfAndGroupEffectsReachTheWebSessionLog() = TestEnv().use { env ->
        env.http {
            val owner = user("own"); val bob = user("bob")
            val g = owner.createGroup(); bob.join(owner.invite(g)).expect(OK)
            val a = owner.groupAlarm(g)
            owner.participate(a).expect(OK); bob.participate(a).expect(OK)
            val bobWeb = ringingWeb("bob")
            env.clock.current = FIRST_PLANNED + 30.seconds
            val cursor = bobWeb.ringPlan().cursor
            bob.act(a, "SNOOZE", at = env.clock.now()).expect(OK)                        // Bob's phone, SELF
            owner.act(a, "DISMISS", "CONSENTED_GROUP", at = env.clock.now()).expect(OK)  // group command to Bob
            suspend fun log() = bobWeb.get("/sync?cursor=$cursor&limit=100").expect(OK).decode<SyncPage>().events.map { ProtocolCodec.decodeEnvelope(it.toString()) }

            val events = log()
            val types = events.map { it.type.name }
            assertEquals(listOf("SNOOZE_OCCURRENCE", "MEMBER_STATE_CHANGED", "STOP_OCCURRENCE"), types)
            val state = events.single { it.type.name == "MEMBER_STATE_CHANGED" }
            assertEquals(OwnKind.SNOOZED, (ProtocolCodec.decodePayload(state) as MemberStateChanged).state.kind)
            assertEquals(EffectSource.SELF, events.single { it.type.name == "SNOOZE_OCCURRENCE" }.source)
            assertEquals(EffectSource.GROUP_REMOTE, events.single { it.type.name == "STOP_OCCURRENCE" }.source)

            // The SSE stream resumed from the ring-plan cursor replays the same log for the web session (cookie, no bearer).
            val seen = mutableListOf<String>()
            withTimeout(20.seconds) {
                client.prepareGet("/api/v1/events") {
                    header("Cookie", "la_session=${bobWeb.cookie}")
                    header("Last-Event-ID", cursor.toString())
                }.execute { response ->
                    assertEquals(OK, response.status)
                    val channel = response.bodyAsChannel()
                    while (seen.size < events.size) {
                        val line = channel.readUTF8Line() ?: break
                        if (line.startsWith("data: {") && "\"eventSeq\"" in line) seen += ProtocolCodec.decodeEnvelope(line.removePrefix("data: ")).type.name
                    }
                }
            }
            assertEquals(types, seen)

            // Revoking the consent cancels the pending effect: its command is no longer replayed, the revocation is.
            bob.post("/alarms/$a/consents/revoke", """{"type":"DISMISS"}""").expect(OK)
            assertEquals(listOf("SNOOZE_OCCURRENCE", "MEMBER_STATE_CHANGED", "CONSENT_CHANGED", "REMOTE_EFFECT_REVOKED"), log().map { it.type.name })
        }
    }

    // ------------------------------------------------------------------ caps (G11 + C1)

    @Test fun capKeepsWholeInstantsAndMovesTheEndBack() {
        val t = (0..3).map { Instant.parse("2026-10-20T22:00:00Z") + it.days }
        val end = Instant.parse("2026-11-01T00:00:00Z")
        fun cap(items: List<Instant>, max: Int) = capByInstant(items, max, end) { it }.let { Triple(it.items, it.truncated, it.until) }
        assertEquals(Triple(listOf(t[0], t[1]), false, end), cap(listOf(t[0], t[1]), 2))
        assertEquals(Triple(listOf(t[0], t[1]), true, t[2]), cap(listOf(t[0], t[1], t[2], t[3]), 2))
        // Never split an instant: the boundary instant moves to the next page.
        assertEquals(Triple(listOf(t[0], t[0]), true, t[1]), cap(listOf(t[0], t[0], t[1], t[1], t[1], t[2]), 3))
        // An instant larger than the cap is kept whole so paging always moves forward.
        assertEquals(Triple(List(5) { t[0] }, true, t[1]), cap(List(5) { t[0] } + t[1], 3))
        assertEquals(Triple(List(5) { t[0] }, false, end), cap(List(5) { t[0] }, 3))
    }

    /** 600 daily alarms (100 personal + 10 groups × 50, all opted in) with 80-character Korean titles: the real worst case. */
    private suspend fun Http.worstCase(): Actor {
        val ann = user("ann")
        val groups = (1..10).map { ann.createGroup("G$it") }
        val now = env.clock.now(); val owner = UUID.fromString(ann.userId)
        val title = "가".repeat(77)
        env.db.blockingTx {
            sqlUpdate("""INSERT INTO alarms(id, scope, owner_user_id, title, revision, schedule_version, effective_at, created_by, updated_by, created_at, updated_at)
                SELECT gen_random_uuid(), 'PERSONAL', ?, ? || lpad(i::text, 3, '0'), 1, 1, ?, ?, ?, ?, ? FROM generate_series(1, 100) i""", owner, title, now, owner, owner, now, now)
            sqlUpdate("""INSERT INTO alarms(id, scope, group_id, title, revision, schedule_version, effective_at, created_by, updated_by, created_at, updated_at)
                SELECT gen_random_uuid(), 'GROUP', g, ? || lpad(i::text, 3, '0'), 1, 1, ?, ?, ?, ?, ? FROM unnest(?) g, generate_series(1, 50) i""",
                title, now, owner, owner, now, now, uuidArray(groups.map(UUID::fromString)))
            sqlUpdate("""INSERT INTO alarm_versions(alarm_id, version, effective_at, local_time, weekdays, zone_id, start_date, enabled)
                SELECT id, 1, effective_at, '07:00', 127, 'Asia/Seoul', DATE '2026-10-20', true FROM alarms""")
            sqlUpdate("""INSERT INTO participations(alarm_id, user_id, opted_in, revision, membership_epoch, snooze_minutes, dismiss_scope, snooze_scope, updated_at)
                SELECT a.id, ?, true, 1, m.membership_epoch, 5, 'SELF_DEVICES', 'SELF_DEVICES', ? FROM alarms a
                JOIN memberships m ON m.group_id = a.group_id AND m.user_id = ? WHERE a.scope = 'GROUP'""", owner, now, owner)
        }
        return ann
    }

    @Test fun planAndRingPlanWorstCaseAreCappedAndMeasured() = TestEnv().use { env ->
        env.http {
            val ann = worstCase()
            val web = ringingWeb("ann")
            // G11 /plan, 31 days: pages of whole instants (3 × 600 ≤ 2,000), together exactly the 18,600 occurrences.
            val start = Instant.parse("2026-10-19T21:50:00Z"); val end = start + 31.days
            var from = start
            val all = mutableListOf<String>(); val sizes = mutableListOf<Int>(); val timings = mutableListOf<Long>()
            while (true) {
                val started = System.nanoTime()
                val res = web.get("/plan?from=$from&to=$end").expect(OK)
                timings += (System.nanoTime() - started) / 1_000_000
                val page = res.decode<SchedulePlanResponse>()
                assertTrue(page.items.size <= Limits.PLAN_MAX_ITEMS && page.items.all { it.plannedAt >= from && it.plannedAt < page.to })
                sizes += res.body.encodeToByteArray().size
                all += page.items.map { it.occurrenceId }
                if (page.to == end) { assertEquals(false, page.truncated); break }
                assertEquals(1_800, page.items.size); assertEquals(true, page.truncated)
                from = page.to
            }
            assertEquals(18_600, all.size); assertEquals(18_600, all.toSet().size)
            println("plan worst case (80-char titles): pages=${sizes.size} firstPageBytes=${sizes.first()} maxPageBytes=${sizes.max()} ms=$timings")
            assertTrue(sizes.max() < 1_200_000, "page bytes $sizes")

            // C1 /ring-plan default window (2 instants × 600): cap 200, the first instant is kept whole.
            val ringTimings = mutableListOf<Long>()
            var res: Res? = null
            repeat(3) {
                val started = System.nanoTime()
                res = web.get("/ring-plan").expect(OK)
                ringTimings += (System.nanoTime() - started) / 1_000_000
            }
            val plan = res!!.decode<RingPlanResponse>()
            assertEquals(600, plan.items.size); assertEquals(true, plan.truncated)
            assertEquals(setOf(FIRST_PLANNED), plan.items.map { it.plannedAt }.toSet())
            assertEquals(FIRST_PLANNED + 1.days, plan.to)
            println("ring-plan worst case: items=${plan.items.size} bytes=${res!!.body.encodeToByteArray().size} ms=$ringTimings")
            // Continuing from `to` over the 7-day maximum reaches the end of the window.
            val weekEnd = FIRST_PLANNED - 10.minutes + 7.days
            var next = web.ringPlan("?from=${plan.to}&to=$weekEnd")
            var pages = 1
            while (next.truncated) { next = web.ringPlan("?from=${next.to}&to=$weekEnd"); pages++ }
            assertEquals(weekEnd, next.to); assertEquals(6, pages)
            assertEquals(ann.userId, next.userId)
        }
    }
}
