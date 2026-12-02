package app.larmu.server

import app.larmu.server.db.sqlQuery
import app.larmu.shared.protocol.ActionResponse
import app.larmu.shared.protocol.ProtocolCodec
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.shared.protocol.StopOccurrence
import app.larmu.shared.protocol.SyncPage
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** FR-010/011/012/025/029, PRD 6.4 행동 reducer·동의 기반 fan-out, 7.1 MemberActionGate, NFR-004. */
class ActionFanOutTest {
    private class Family(val owner: Actor, val bob: Actor, val cat: Actor, val group: String, val alarm: String)

    /** owner/bob allow both actions with GROUP scope; cat participates but allows nothing (SELF only). */
    private suspend fun Http.family(): Family {
        val owner = user("own"); val bob = user("bob"); val cat = user("cat")
        val g = owner.createGroup()
        val t = owner.invite(g)
        bob.join(t); cat.join(t)
        val a = owner.groupAlarm(g)
        owner.participate(a).expect(HttpStatusCode.OK)
        bob.participate(a).expect(HttpStatusCode.OK)
        cat.participate(a, dismiss = false, snooze = false, groupScope = false).expect(HttpStatusCode.OK)
        env.clock.current = FIRST_PLANNED + 30.seconds
        return Family(owner, bob, cat, g, a)
    }

    private suspend fun Actor.events(): List<Pair<String, String>> =
        get("/sync?cursor=0&limit=100").decode<SyncPage>().events.map { it["type"]!!.jsonPrimitive.content to it.toString() }

    @Test fun groupDismissReachesOnlyConsentingParticipants() = TestEnv().use { env ->
        env.http {
            val f = family()
            val r = f.owner.act(f.alarm, "DISMISS", "CONSENTED_GROUP", at = env.clock.now()).expect(HttpStatusCode.OK).decode<ActionResponse>()
            assertEquals("DISMISSED", r.state.kind.name)
            assertEquals("ACCEPTED", r.fanOut.status)
            assertEquals(1, r.fanOut.targeted); assertEquals(1, r.fanOut.skipped)
            assertTrue(f.bob.userId !in r.toString() && f.cat.userId !in r.toString(), "actor sees aggregates only")
            val bobCommands = f.bob.events().filter { it.first == "STOP_OCCURRENCE" }
            assertEquals(1, bobCommands.size)
            val envelope = ProtocolCodec.decodeEnvelope(bobCommands.single().second)
            assertEquals("GROUP_REMOTE", envelope.source?.name)
            val payload = ProtocolCodec.decodePayload(envelope) as StopOccurrence
            assertEquals(null, payload.effect!!.actorUserId, "actor is server-only while sharing is OFF")
            assertTrue(f.cat.events().none { it.first == "STOP_OCCURRENCE" }, "cat did not consent")
            // Bob's own state is untouched: the effect is separate from his own response (PRD 6.4 effect와 상태 분리).
            val bobState = env.db.blockingTx { sqlQuery("SELECT own_kind FROM member_states WHERE user_id = ?", UUID.fromString(f.bob.userId)) { it.getString(1) } }
            assertEquals(listOf("NONE"), bobState)
            // Owner's other devices learn via the log; the acting device is excluded from push.
            assertTrue(f.owner.events().any { it.first == "MEMBER_STATE_CHANGED" })
        }
    }

    @Test fun webGroupAndNonAndroidSessionsCannotAct() = TestEnv().use { env ->
        env.http {
            val f = family()
            val web = web("bob")
            // S1-c: a Web session may act SELF only (S1cTest); GROUP stays Android-only, and CSRF comes first.
            web.act(f.alarm, "DISMISS", "CONSENTED_GROUP", at = env.clock.now()).expect(HttpStatusCode.Forbidden, "WEB_ACTION_NOT_SUPPORTED")
            web.call(HttpMethod.Post, "/occurrences/${occurrenceId(f.alarm)}/actions", "{not json", csrf = null).expect(HttpStatusCode.Forbidden, "CSRF_REQUIRED")
            assertEquals(0L, env.db.blockingTx { sqlQuery("SELECT count(*) FROM member_states") { it.getLong(1) }.single() })
            web.post("/sync/acks", """{"acks":[]}""", idem = null).expect(HttpStatusCode.Forbidden, "WEB_ACTION_NOT_SUPPORTED")
            val ios = login("bob", installation = "ios-bob-1", platform = "IOS")
            ios.act(f.alarm, "DISMISS", at = env.clock.now()).expect(HttpStatusCode.Forbidden, "PLATFORM_NOT_SUPPORTED")
            // A target list cannot be smuggled in (strict parser).
            f.owner.post("/occurrences/${occurrenceId(f.alarm)}/actions", """{"actionId":"${UUID.randomUUID()}","type":"DISMISS","requestedScope":"CONSENTED_GROUP",
                "baseMemberRevision":"0","clientActionAt":"${env.clock.now()}","targetUserIds":["${f.cat.userId}"]}""").expect(HttpStatusCode.BadRequest)
            // A forged or foreign occurrence ID is not found.
            f.owner.post("/occurrences/${UUID.randomUUID()}/actions", """{"actionId":"${UUID.randomUUID()}","type":"DISMISS","requestedScope":"SELF_DEVICES",
                "baseMemberRevision":"0","clientActionAt":"${env.clock.now()}"}""").expect(HttpStatusCode.NotFound)
            val outsider = user("eve")
            outsider.act(f.alarm, "DISMISS", at = env.clock.now()).expect(HttpStatusCode.NotFound)
        }
    }

    @Test fun remoteSnoozeNeedsFreshRingingAndRespectsCooldownAndCaps() = TestEnv().use { env ->
        env.http {
            val f = family()
            val dave = user("dav"); dave.join(f.owner.invite(f.group)); dave.participate(f.alarm).expect(HttpStatusCode.OK)
            // No RINGING evidence → skipped.
            var r = f.owner.act(f.alarm, "SNOOZE", "CONSENTED_GROUP", at = env.clock.now()).expect(HttpStatusCode.OK).decode<ActionResponse>()
            assertEquals(0, r.fanOut.targeted)
            f.bob.ringing(f.alarm, seq = 1).expect(HttpStatusCode.OK)
            env.clock.advance(31.seconds)
            // Evidence older than 30 seconds does not count.
            r = dave.act(f.alarm, "SNOOZE", "CONSENTED_GROUP", at = env.clock.now()).expect(HttpStatusCode.OK).decode<ActionResponse>()
            assertTrue(r.fanOut.targeted == 0)
            f.bob.ringing(f.alarm, seq = 2).expect(HttpStatusCode.OK)
            val ownerBase = 1L
            env.clock.advance(1.seconds)
            // Owner already snoozed itself above; a new own snooze needs RINGING (server accepts own snooze by revision) → use other actors.
            r = f.cat.act(f.alarm, "SNOOZE", "CONSENTED_GROUP", at = env.clock.now()).expect(HttpStatusCode.OK).decode<ActionResponse>()
            assertEquals("ACTOR_CONSENT_OFF", r.fanOut.reason, "cat did not allow snooze, so cannot send it to the group")
            val dave2 = dave.act(f.alarm, "SNOOZE", "CONSENTED_GROUP", base = 1, at = env.clock.now())
            dave2.expect(HttpStatusCode.OK)
            val gate = { env.db.blockingTx { sqlQuery("SELECT snooze_count, remote_snooze_count FROM member_action_gates WHERE user_id = ?", UUID.fromString(f.bob.userId)) { it.getInt(1) to it.getInt(2) } }.single() }
            assertEquals(1 to 1, gate())
            // Same actor within 60 s → cooldown skip.
            val cooldown = dave.act(f.alarm, "SNOOZE", "CONSENTED_GROUP", base = 2, at = env.clock.now()).expect(HttpStatusCode.OK).decode<ActionResponse>()
            assertEquals(0, cooldown.fanOut.targeted)
            env.clock.advance(5.seconds)
            f.bob.ringing(f.alarm, seq = 3).expect(HttpStatusCode.OK)
            // Another actor → second remote snooze.
            val owner2 = f.owner.act(f.alarm, "SNOOZE", "CONSENTED_GROUP", base = ownerBase, at = env.clock.now()).expect(HttpStatusCode.OK).decode<ActionResponse>()
            assertEquals(1, owner2.fanOut.targeted)
            assertEquals(2 to 2, gate())
            env.clock.advance(70.seconds)
            f.bob.ringing(f.alarm, seq = 4).expect(HttpStatusCode.OK)
            val emma = user("emm"); emma.join(f.owner.invite(f.group)); emma.participate(f.alarm).expect(HttpStatusCode.OK)
            val third = emma.act(f.alarm, "SNOOZE", "CONSENTED_GROUP", at = env.clock.now()).expect(HttpStatusCode.OK).decode<ActionResponse>()
            assertEquals(0, third.fanOut.targeted, "remote cap 2 protects Bob's own last snooze")
            // Bob can still use his own protected snooze, then the total cap (3) holds.
            val bobOwn = f.bob.act(f.alarm, "SNOOZE", at = env.clock.now()).expect(HttpStatusCode.OK).decode<ActionResponse>()
            assertEquals(3, bobOwn.state.ownSnoozeCount + bobOwn.state.remoteSnoozeCount)
            f.bob.act(f.alarm, "SNOOZE", base = bobOwn.state.revision, at = env.clock.now()).expect(HttpStatusCode.UnprocessableEntity, "SNOOZE_LIMIT")
            assertEquals(3 to 2, gate())
        }
    }

    @Test fun concurrentOwnSnoozesAcceptExactlyOne() = TestEnv().use { env ->
        env.http {
            val f = family()
            val tablet = login("bob", installation = "tablet-bob-1")
            val at = env.clock.now()
            val results = coroutineScope {
                listOf(f.bob, tablet).map { d -> async(Dispatchers.IO) { d.act(f.alarm, "SNOOZE", at = at) } }.awaitAll()
            }
            assertEquals(1, results.count { it.status == HttpStatusCode.OK }, "$results")
            val conflict = results.single { it.status != HttpStatusCode.OK }.expect(HttpStatusCode.Conflict, "MEMBER_REVISION_CONFLICT")
            assertEquals("1", conflict.str("currentRevision"))
            assertEquals("SNOOZED", conflict.json["memberState"]!!.jsonObject["kind"]!!.jsonPrimitive.content)
            // Dismiss is terminal and wins over later snoozes from any device.
            f.bob.act(f.alarm, "DISMISS", base = 0, at = at).expect(HttpStatusCode.OK)
            tablet.act(f.alarm, "SNOOZE", base = 2, at = at).expect(HttpStatusCode.Conflict, "OCCURRENCE_DISMISSED")
        }
    }

    /** PRD 3.1·7.2 개정 10: one own snooze may be any step (1–5, 10–30 by 5), not only the member's set length (5 here). */
    @Test fun ownSnoozeLengthIsAStepNotTheSetLength() = TestEnv().use { env ->
        env.http {
            val f = family()
            val at = env.clock.now()
            val three = f.bob.act(f.alarm, "SNOOZE", at = at, snoozeMinutes = 3).expect(HttpStatusCode.OK)
            assertEquals(at + kotlin.time.Duration.parse("3m"), kotlinx.datetime.Instant.parse(three.json["state"]!!.jsonObject["snoozeUntil"]!!.jsonPrimitive.content))
            f.bob.act(f.alarm, "SNOOZE", base = 1, at = at, snoozeMinutes = 7).expect(HttpStatusCode.UnprocessableEntity, "INVALID_SNOOZE")
            f.bob.act(f.alarm, "SNOOZE", base = 1, at = at, snoozeMinutes = 30).expect(HttpStatusCode.OK)
        }
    }

    @Test fun concurrentRemoteSnoozesNeverExceedCaps() = TestEnv().use { env ->
        env.http {
            val f = family()
            val actors = (1..6).map { i -> user("act$i").also { it.join(f.owner.invite(f.group, uses = 1)).expect(HttpStatusCode.OK); it.participate(f.alarm).expect(HttpStatusCode.OK) } }
            f.bob.ringing(f.alarm, seq = 10).expect(HttpStatusCode.OK)
            val at = env.clock.now()
            val results = coroutineScope {
                (actors + f.owner).map { a -> async(Dispatchers.IO) { a.act(f.alarm, "SNOOZE", "CONSENTED_GROUP", at = at) } }.awaitAll()
            }
            assertTrue(results.all { it.status == HttpStatusCode.OK }, "$results")
            val targeted = results.sumOf { it.decode<ActionResponse>().fanOut.targeted }
            assertEquals(2, targeted, "remote ≤ 2 under concurrency")
            val counts = env.db.blockingTx { sqlQuery("SELECT snooze_count, remote_snooze_count FROM member_action_gates WHERE user_id = ?", UUID.fromString(f.bob.userId)) { it.getInt(1) to it.getInt(2) } }.single()
            assertEquals(2 to 2, counts)
            val effects = env.db.blockingTx { sqlQuery("SELECT count(*) FROM remote_effects WHERE target_user_id = ? AND type = 'SNOOZE'", UUID.fromString(f.bob.userId)) { it.getInt(1) } }.single()
            assertEquals(2, effects)
        }
    }

    @Test fun lateGroupActionAndRevocationAndIdempotency() = TestEnv().use { env ->
        env.http {
            val f = family()
            // Server reached > 120 s after the action: own record only, no fan-out (PRD 6.4 오프라인 행동).
            env.clock.advance(3.minutes)
            val delayed = f.owner.act(f.alarm, "DISMISS", "CONSENTED_GROUP", at = env.clock.now() - 2.minutes - 1.seconds).expect(HttpStatusCode.OK).decode<ActionResponse>()
            assertEquals("TOO_LATE", delayed.fanOut.reason)
            assertEquals("DISMISSED", delayed.state.kind.name)
            // Bob dismisses for the group, cat is never targeted; owner already dismissed → TERMINAL skip.
            val key = newKey(); val actionId = UUID.randomUUID().toString()
            val first = f.bob.act(f.alarm, "DISMISS", "CONSENTED_GROUP", at = env.clock.now(), actionId = actionId, idem = key).expect(HttpStatusCode.OK)
            val replay = f.bob.act(f.alarm, "DISMISS", "CONSENTED_GROUP", at = env.clock.now(), actionId = actionId, idem = key).expect(HttpStatusCode.OK)
            assertEquals(first.body, replay.body); assertEquals("true", replay.headers["Idempotency-Replayed"])
            f.bob.act(f.alarm, "SNOOZE", "CONSENTED_GROUP", at = env.clock.now(), idem = key).expect(HttpStatusCode.Conflict, "IDEMPOTENCY_CONFLICT")
            assertEquals(0, first.decode<ActionResponse>().fanOut.targeted)
        }
    }

    @Test fun revocationCancelsPendingEffectsAndBlocksNewOnes() = TestEnv().use { env ->
        env.http {
            val f = family()
            f.owner.act(f.alarm, "DISMISS", "CONSENTED_GROUP", at = env.clock.now()).expect(HttpStatusCode.OK)
            f.bob.post("/alarms/${f.alarm}/consents/revoke", """{"type":"DISMISS"}""").expect(HttpStatusCode.OK)
            val statuses = env.db.blockingTx { sqlQuery("SELECT status FROM remote_effects WHERE target_user_id = ?", UUID.fromString(f.bob.userId)) { it.getString(1) } }
            assertEquals(listOf("REVOKED"), statuses)
            val types = f.bob.events().map { it.first }
            assertTrue("REMOTE_EFFECT_REVOKED" in types && "CONSENT_CHANGED" in types, "$types")
            // The revoked command is no longer replayed by /sync (철회 뒤 부활 0).
            assertTrue(f.bob.events().none { it.first == "STOP_OCCURRENCE" })
            // Re-consent creates a new epoch; old commands stay dead.
            f.bob.participate(f.alarm).expect(HttpStatusCode.OK)
            assertTrue(f.bob.events().none { it.first == "STOP_OCCURRENCE" })
        }
    }

    @Test fun personalAlarmIsSelfOnlyAndStartedOccurrenceCanBeClosedAfterOptOut() = TestEnv().use { env ->
        env.http {
            val f = family()
            // Created before its first planned instant (a version owns only occurrences after its effectiveAt).
            env.clock.current = FIRST_PLANNED - 1.minutes
            val mine = f.bob.personalAlarm()
            env.clock.current = FIRST_PLANNED + 30.seconds
            val r = f.bob.act(mine, "DISMISS", "CONSENTED_GROUP", at = env.clock.now()).expect(HttpStatusCode.OK).decode<ActionResponse>()
            assertEquals("PERSONAL_ALARM", r.fanOut.reason)
            // Bob's device rang, then he opted out: he can still close that occurrence himself (PRD 6.4 마지막 단락).
            f.bob.ringing(f.alarm).expect(HttpStatusCode.OK)
            f.bob.put("/alarms/${f.alarm}/participation", """{"optedIn":false,"snoozeMinutes":5,"dismissScope":"SELF_DEVICES","snoozeScope":"SELF_DEVICES",
                "allowRemoteDismiss":false,"allowRemoteSnooze":false,"baseRevision":"1"}""").expect(HttpStatusCode.OK)
            f.bob.act(f.alarm, "DISMISS", at = env.clock.now()).expect(HttpStatusCode.OK)
            // Cat never rang and is opted out → may not act on the group occurrence.
            f.cat.put("/alarms/${f.alarm}/participation", """{"optedIn":false,"snoozeMinutes":5,"dismissScope":"SELF_DEVICES","snoozeScope":"SELF_DEVICES",
                "allowRemoteDismiss":false,"allowRemoteSnooze":false,"baseRevision":"1"}""").expect(HttpStatusCode.OK)
            f.cat.act(f.alarm, "DISMISS", at = env.clock.now()).expect(HttpStatusCode.Forbidden, "NOT_PARTICIPATING")
            // Offline own actions are accepted up to 30 days, never from the future beyond 5 minutes.
            f.owner.act(f.alarm, "DISMISS", at = env.clock.now() + 6.minutes).expect(HttpStatusCode.UnprocessableEntity, "CLIENT_TIME_RANGE")
        }
    }

    @Test fun sharingFiltersGroupOccurrencesAndRevocationHidesPast() = TestEnv().use { env ->
        env.http {
            val f = family()
            f.bob.act(f.alarm, "DISMISS", at = env.clock.now()).expect(HttpStatusCode.OK)
            fun members(r: Res) = r.json["items"]!!.toString()
            val hidden = f.owner.get("/groups/${f.group}/occurrences?date=2026-10-20").expect(HttpStatusCode.OK)
            // D4: private participants (bob, cat) are not in the data at all, only counted.
            val ownerView = hidden.json["items"]!!.toString()
            assertTrue(f.bob.userId !in ownerView && "Bob" !in ownerView && f.cat.userId !in ownerView, ownerView)
            assertTrue(ownerView.contains("\"hiddenCount\":2"), ownerView)
            // Bob always sees his own record.
            assertTrue(members(f.bob.get("/groups/${f.group}/occurrences?date=2026-10-20")).contains("\"status\":\"DISMISSED\""))
            f.bob.put("/groups/${f.group}/members/me/sharing", """{"shareResponse":true,"baseShareRevision":"0"}""").expect(HttpStatusCode.OK)
            val shared = members(f.owner.get("/groups/${f.group}/occurrences?date=2026-10-20"))
            assertTrue(shared.contains("\"status\":\"DISMISSED\",\"source\":\"SELF\"") && shared.contains("\"hiddenCount\":1"), shared)
            // OFF is fail-safe with a stale revision and hides the past again.
            f.bob.put("/groups/${f.group}/members/me/sharing", """{"shareResponse":false,"baseShareRevision":"0"}""").expect(HttpStatusCode.OK)
            assertTrue(!members(f.owner.get("/groups/${f.group}/occurrences?date=2026-10-20")).contains("DISMISSED"))
            f.bob.put("/groups/${f.group}/members/me/sharing", """{"shareResponse":true,"baseShareRevision":"0"}""").expect(HttpStatusCode.Conflict)
        }
    }
}
