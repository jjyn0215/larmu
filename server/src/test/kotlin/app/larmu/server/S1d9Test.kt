package app.larmu.server

import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.shared.domain.OwnKind
import app.larmu.shared.protocol.AlarmDto
import app.larmu.shared.protocol.AlarmList
import app.larmu.shared.protocol.ImportResult
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.RingPlanResponse
import app.larmu.shared.protocol.SyncSnapshot
import io.ktor.http.HttpStatusCode.Companion.Created
import io.ktor.http.HttpStatusCode.Companion.NoContent
import io.ktor.http.HttpStatusCode.Companion.OK
import java.util.UUID
import kotlin.time.Duration.Companion.hours
import kotlinx.datetime.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * S1-d9 (real use, S24+ 2026-11-29): a local alarm rang at 07:00 and was dismissed on the phone before sign-in (local only, never
 * reported); the sign-in imported it at 07:00:49 with its schedule (occurrence IDs kept). The server then held the 07:00
 * occurrence as unanswered: a browser signing in rang it late, and the phone, signed out and in again, did too. An alarm owns
 * occurrences planned after it came to the server; an earlier one rings, late-rings or counts as missed only where something
 * recorded it.
 */
class S1d9Test {
    private val local = "11111111-2222-4333-8444-555555555555"
    private fun importBody(id: String = local) = """{"importId":"aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee","alarms":[{"localAlarmId":"$id","title":"Local",""" +
        """"scheduleVersion":"1","effectiveAt":"2026-10-01T00:00:00Z","schedule":$DAILY_0700}]}"""

    private suspend fun Http.ringingBrowser(subject: String): Actor = web(subject).also {
        it.put("/devices/${it.deviceId}/ringer", """{"enabled":true}""").expect(OK)
    }

    private fun RingPlanResponse.ids() = items.map { it.occurrenceId }

    @Test fun anOccurrencePlannedBeforeTheImportIsNotTheAccountsToRing() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            env.clock.current = FIRST_PLANNED + 49.seconds
            val imported = env.clock.now()
            assertEquals(local, ann.post("/imports", importBody()).expect(OK).decode<ImportResult>().items.single().alarmId)

            val browser = ringingBrowser("ann")
            env.clock.advance(6.minutes) // inside the late-ring window of 07:00, as on the S24+ (392 s late)
            val plan = browser.get("/ring-plan").expect(OK).decode<RingPlanResponse>()
            assertFalse(occurrenceId(local) in plan.ids(), "the 07:00 before the import: not rung late, not shown missed")
            assertTrue(occurrenceId(local, FIRST_PLANNED + 1.days) in plan.ids(), "the next day's is the account's")
            env.clock.advance(20.minutes) // past the late window, still inside the hour
            assertFalse(occurrenceId(local) in browser.get("/ring-plan").expect(OK).decode<RingPlanResponse>().ids())

            // The phone's snapshot (sign-out and in again) and every alarm read say from when the alarm is the account's.
            val snapshot = ann.get("/sync/snapshot").expect(OK).decode<SyncSnapshot>()
            assertEquals(imported, snapshot.alarms.single().definition.ringableFrom)
            assertEquals(imported, ann.get("/alarms").expect(OK).decode<AlarmList>().alarms.single().definition.ringableFrom)
            assertEquals(imported, browser.get("/alarms/$local").expect(OK).decode<AlarmDto>().definition.ringableFrom)
            // A device may still report on that occurrence: the planner keeps it (IDs unchanged), only ringing is bounded.
            assertTrue(occurrenceId(local) in ann.get("/alarms/$local/plan?from=2026-10-19T00:00:00Z&to=2026-10-21T00:00:00Z").expect(OK).body)
        }
    }

    @Test fun anOccurrenceADeviceReportedStaysWhatItReported() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            env.clock.current = FIRST_PLANNED + 49.seconds
            ann.post("/imports", importBody()).expect(OK)
            // The phone was still ringing it at sign-in and snoozed it after: the server knows, so the browser follows.
            ann.act(local, "SNOOZE", at = env.clock.now()).expect(OK)
            val browser = ringingBrowser("ann")
            val item = browser.get("/ring-plan").expect(OK).decode<RingPlanResponse>().items.single { it.occurrenceId == occurrenceId(local) }
            assertEquals(OwnKind.SNOOZED, item.ownState)
        }
    }

    @Test fun anImportBeforeThePlannedTimeRingsAsAlways() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            env.clock.current = FIRST_PLANNED - 1.minutes
            ann.post("/imports", importBody()).expect(OK)
            val browser = ringingBrowser("ann")
            env.clock.current = FIRST_PLANNED + 6.minutes
            val item = browser.get("/ring-plan").expect(OK).decode<RingPlanResponse>().items.single { it.occurrenceId == occurrenceId(local) }
            assertEquals(FIRST_PLANNED + 10.minutes, item.lateRingUntil)
            assertEquals(FIRST_PLANNED - 1.minutes, ann.get("/alarms/$local").expect(OK).decode<AlarmDto>().definition.ringableFrom)
        }
    }

    /** An alarm made on the server starts its schedule there (effectiveAt = acceptance): nothing to bound, nothing sent. */
    @Test fun aCreatedAlarmSendsNoBound() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val created = ann.post("/alarms", """{"scope":"PERSONAL","title":"Mine","schedule":$DAILY_0700}""").expect(Created)
            assertFalse("ringableFrom" in created.body, created.body)
            assertNull(ann.get("/sync/snapshot").expect(OK).decode<SyncSnapshot>().alarms.single().definition.ringableFrom)
            // The import's own echo on the event log carries it (ALARM_UPSERT to the account's other devices).
            env.clock.current = FIRST_PLANNED + 49.seconds
            ann.post("/imports", importBody()).expect(OK)
            val upsert = env.db.blockingTx {
                sqlQuery("SELECT payload FROM sync_events WHERE type = 'ALARM_UPSERT' ORDER BY event_seq DESC LIMIT 1") { it.getString(1) }
            }.single()
            assertTrue("\"ringableFrom\":\"${Instant.parse("2026-10-19T22:00:49Z")}\"" in upsert, upsert)
        }
    }

    // ---- Follow-up (user decision 2026-11-29): a browser's ringing registration and a member's opt-in bound it too ----

    private fun RingPlanResponse.item(id: String) = items.singleOrNull { it.occurrenceId == id }

    private suspend fun Actor.ringer(enabled: Boolean) = put("/devices/$deviceId/ringer", """{"enabled":$enabled}""").expect(OK)

    private suspend fun Actor.optOut(alarmId: String): ParticipationDto {
        val revision = get("/alarms/$alarmId").expect(OK).decode<AlarmDto>().participation!!.revision
        return put("/alarms/$alarmId/participation", """{"optedIn":false,"snoozeMinutes":5,"dismissScope":"SELF_DEVICES","snoozeScope":"SELF_DEVICES",""" +
            """"allowRemoteDismiss":false,"allowRemoteSnooze":false,"baseRevision":"$revision"}""").expect(OK).decode<ParticipationDto>()
    }

    /** A browser that signs in (and starts ringing) after 07:00 never had 07:00 to ring: no late ring, no missed. The app's view stays. */
    @Test fun aBrowserThatStartsRingingAfterThePlannedTimeDoesNotRingIt() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val a = ann.personalAlarm()
            env.clock.current = FIRST_PLANNED + 3.minutes
            val browser = ringingBrowser("ann")
            val plan = browser.get("/ring-plan").expect(OK).decode<RingPlanResponse>()
            assertNull(plan.item(occurrenceId(a)), "07:00 came before this browser rang")
            assertTrue(occurrenceId(a, FIRST_PLANNED + 1.days) in plan.ids())
            assertTrue(occurrenceId(a) in ann.get("/ring-plan").expect(OK).decode<RingPlanResponse>().ids(), "the phone's plan is not bounded by a browser")
        }
    }

    /** FR-030: a tab registered before 07:00 that slept (or was closed) through it still rings once late on waking. */
    @Test fun aRegisteredTabThatSleptStillRingsLate() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val a = ann.personalAlarm()
            env.clock.current = FIRST_PLANNED - 5.minutes
            val browser = ringingBrowser("ann")
            env.clock.current = FIRST_PLANNED + 6.minutes
            browser.ringer(true) // asking again while on keeps the registration and its time
            assertEquals(FIRST_PLANNED + 10.minutes, browser.get("/ring-plan").expect(OK).decode<RingPlanResponse>().item(occurrenceId(a))!!.lateRingUntil)
        }
    }

    /** Turning “이 브라우저에서 울리기” off and on is a new registration: what was planned before it is not this browser's. */
    @Test fun turningRingingOffAndOnStartsFromThen() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            val a = ann.personalAlarm()
            env.clock.current = FIRST_PLANNED - 5.minutes
            val browser = ringingBrowser("ann")
            env.clock.current = FIRST_PLANNED + 3.minutes
            browser.ringer(false); browser.ringer(true)
            val plan = browser.get("/ring-plan").expect(OK).decode<RingPlanResponse>()
            assertNull(plan.item(occurrenceId(a)))
            assertTrue(occurrenceId(a, FIRST_PLANNED + 1.days) in plan.ids())
        }
    }

    /**
     * A member who opts in to a group alarm at 07:02 was not taking part at 07:00: nobody rings it for them, late or missed. The
     * opt-in time travels with the participation (REST, snapshot, PARTICIPATION_CHANGED) for the phone to apply the same rule.
     */
    @Test fun aMemberWhoOptsInAfterThePlannedTimeIsNotRungForIt() = TestEnv().use { env ->
        env.http {
            val owner = user("own")
            val g = owner.createGroup()
            val bob = user("bob")
            bob.join(owner.invite(g)).expect(OK)
            val a = owner.groupAlarm(g)
            owner.participate(a).expect(OK) // before 07:00
            env.clock.current = FIRST_PLANNED + 2.minutes
            val joined = bob.participate(a).expect(OK).decode<ParticipationDto>()
            assertEquals(FIRST_PLANNED + 2.minutes, joined.optedInAt)

            val plan = bob.get("/ring-plan").expect(OK).decode<RingPlanResponse>()
            assertNull(plan.item(occurrenceId(a)), "07:00 was before Bob took part")
            assertTrue(occurrenceId(a, FIRST_PLANNED + 1.days) in plan.ids(), "after the opt-in: as always")
            assertTrue(occurrenceId(a) in owner.get("/ring-plan").expect(OK).decode<RingPlanResponse>().ids(), "the owner took part before 07:00")

            assertEquals(joined.optedInAt, bob.get("/sync/snapshot").expect(OK).decode<SyncSnapshot>().alarms.single { it.definition.alarmId == a }.participation!!.optedInAt)
            assertEquals(joined.optedInAt, bob.get("/alarms/$a").expect(OK).decode<AlarmDto>().participation!!.optedInAt)
            val event = env.db.blockingTx {
                sqlQuery("SELECT payload FROM sync_events WHERE type = 'PARTICIPATION_CHANGED' AND user_id = ?::uuid ORDER BY event_seq DESC LIMIT 1", bob.userId) { it.getString(1) }
            }.single()
            assertTrue("\"optedInAt\":\"${joined.optedInAt}\"" in event, event)
        }
    }

    /** Opting out clears the time; opting in again (or in a new membership period) starts from then. */
    @Test fun optingOutAndInAgainStartsFromTheNewOptIn() = TestEnv().use { env ->
        env.http {
            val owner = user("own")
            val g = owner.createGroup()
            val bob = user("bob")
            bob.join(owner.invite(g)).expect(OK)
            val a = owner.groupAlarm(g)
            env.clock.current = FIRST_PLANNED - 5.minutes
            assertEquals(FIRST_PLANNED - 5.minutes, bob.participate(a).expect(OK).decode<ParticipationDto>().optedInAt)
            env.clock.current = FIRST_PLANNED + 5.minutes
            assertTrue(occurrenceId(a) in bob.get("/ring-plan").expect(OK).decode<RingPlanResponse>().ids(), "opted in before: late ring as always")
            // Changing a setting while taking part keeps the time.
            assertEquals(FIRST_PLANNED - 5.minutes, bob.participate(a, snoozeMinutes = 10).expect(OK).decode<ParticipationDto>().optedInAt)

            assertNull(bob.optOut(a).optedInAt)
            env.clock.current = FIRST_PLANNED + 6.minutes
            assertEquals(FIRST_PLANNED + 6.minutes, bob.participate(a).expect(OK).decode<ParticipationDto>().optedInAt)
            assertNull(bob.get("/ring-plan").expect(OK).decode<RingPlanResponse>().item(occurrenceId(a)))

            // A new membership period starts anew too.
            bob.delete("/groups/$g/members/me").expect(NoContent)
            bob.join(owner.invite(g)).expect(OK)
            env.clock.current = FIRST_PLANNED + 7.minutes
            assertEquals(FIRST_PLANNED + 7.minutes, bob.participate(a).expect(OK).decode<ParticipationDto>().optedInAt)
        }
    }

    /** A participation saved before V7 has no time (null): no bound, as before. */
    @Test fun aParticipationFromBeforeTheTimeWasKeptHasNoBound() = TestEnv().use { env ->
        env.http {
            val owner = user("own")
            val g = owner.createGroup()
            val bob = user("bob")
            bob.join(owner.invite(g)).expect(OK)
            val a = owner.groupAlarm(g)
            env.clock.current = FIRST_PLANNED + 2.minutes
            bob.participate(a).expect(OK)
            env.db.blockingTx { sqlUpdate("UPDATE participations SET opted_in_at = NULL") }
            assertNull(bob.get("/alarms/$a").expect(OK).decode<AlarmDto>().participation!!.optedInAt)
            assertTrue(occurrenceId(a) in bob.get("/ring-plan").expect(OK).decode<RingPlanResponse>().ids())
        }
    }

    // ---- Gemini review 1 (2026-11-29) ----

    /** Review 3: a new schedule version after the import keeps the bound — v1's earlier occurrence stays out, v2's rings. */
    @Test fun anEditAfterTheImportKeepsTheBound() = TestEnv().use { env ->
        env.http {
            val ann = user("ann")
            env.clock.current = FIRST_PLANNED + 49.seconds
            val imported = env.clock.now()
            ann.post("/imports", importBody()).expect(OK)
            env.clock.current = FIRST_PLANNED + 1.minutes
            val edited = ann.patch("/alarms/$local", """{"title":"Local","schedule":${DAILY_0700.replace("07:00", "07:30")},"baseRevision":"1"}""")
                .expect(OK).decode<AlarmDto>()
            assertEquals(2L, edited.definition.schedule.scheduleVersion)
            assertEquals(imported, edited.definition.ringableFrom)
            val browser = ringingBrowser("ann")
            env.clock.current = FIRST_PLANNED + 6.minutes
            val plan = browser.get("/ring-plan").expect(OK).decode<RingPlanResponse>()
            assertNull(plan.item(occurrenceId(local)), "v1 07:00, before the import")
            assertTrue(occurrenceId(local, FIRST_PLANNED + 30.minutes, version = 2) in plan.ids(), "v2 07:30 rings")
        }
    }

    /**
     * Review 1: left-out occurrences do not take places of the 200 — with 150 imported alarms whose 06:00 is before the import and
     * 100 at 07:00, the first page is the 07:00 one, not an empty page that only says “truncated”.
     */
    @Test fun leftOutOccurrencesTakeNoPlaceInTheCap() = TestEnv().use { env ->
        env.http {
            val ann = user("ann"); val browser = ringingBrowser("ann")
            val owner = UUID.fromString(ann.userId); val now = env.clock.now() // 06:50 Asia/Seoul
            env.db.blockingTx {
                // Imported now with a schedule from an hour ago (created_at after effective_at, as POST /imports leaves it).
                sqlUpdate("""INSERT INTO alarms(id, scope, owner_user_id, title, revision, schedule_version, effective_at, created_by, updated_by, created_at, updated_at)
                    SELECT gen_random_uuid(), 'PERSONAL', ?, CASE WHEN i <= 150 THEN 'Six ' ELSE 'Seven ' END || i, 1, 1, ?, ?, ?, ?, ?
                    FROM generate_series(1, 250) i""", owner, now - 1.hours, owner, owner, now, now)
                sqlUpdate("""INSERT INTO alarm_versions(alarm_id, version, effective_at, local_time, weekdays, zone_id, start_date, enabled)
                    SELECT id, 1, effective_at, CASE WHEN title LIKE 'Six %' THEN '06:00' ELSE '07:00' END, 127, 'Asia/Seoul', DATE '2026-10-20', true
                    FROM alarms""")
            }
            val first = browser.get("/ring-plan").expect(OK).decode<RingPlanResponse>()
            assertEquals(List(100) { FIRST_PLANNED }, first.items.map { it.plannedAt }, "no 06:00 (before the import), and no empty page")
            assertEquals(true, first.truncated)
        }
    }

    /**
     * Review 2: a group command's fan-out writes the target's member row with NONE (no own answer). That is not a record of the
     * occurrence: Bob, who opted in after 07:00, still has no 07:00 to ring.
     */
    @Test fun aFanOutRowIsNotARecord() = TestEnv().use { env ->
        env.http {
            val owner = user("own")
            val g = owner.createGroup()
            val bob = user("bob")
            bob.join(owner.invite(g)).expect(OK)
            val a = owner.groupAlarm(g)
            owner.participate(a).expect(OK)
            env.clock.current = FIRST_PLANNED + 30.seconds
            owner.ringing(a).expect(OK)
            env.clock.current = FIRST_PLANNED + 2.minutes
            bob.participate(a).expect(OK)
            owner.act(a, "DISMISS", "CONSENTED_GROUP", at = env.clock.now()).expect(OK)
            val kinds = env.db.blockingTx {
                sqlQuery("SELECT own_kind FROM member_states WHERE user_id = ?::uuid AND occurrence_id = ?::uuid", bob.userId, occurrenceId(a)) { it.getString(1) }
            }
            assertEquals(listOf("NONE"), kinds, "the fan-out wrote Bob's row without an answer of his")
            assertNull(bob.get("/ring-plan").expect(OK).decode<RingPlanResponse>().item(occurrenceId(a)))
        }
    }

    /** Re-review 2: a consent revoke and a device binding change the participation but keep its opt-in time. */
    @Test fun aRevokeAndABindingKeepTheOptInTime() = TestEnv().use { env ->
        env.http {
            val owner = user("own")
            val g = owner.createGroup()
            val bob = user("bob")
            bob.join(owner.invite(g)).expect(OK)
            val a = owner.groupAlarm(g)
            env.clock.current = FIRST_PLANNED + 2.minutes
            val joined = bob.participate(a).expect(OK).decode<ParticipationDto>().optedInAt!!
            env.clock.current = FIRST_PLANNED + 3.minutes
            assertEquals(joined, bob.post("/alarms/$a/consents/revoke", """{"type":"SNOOZE"}""").expect(OK).decode<ParticipationDto>().optedInAt)
            bob.put("/devices/${bob.deviceId}/alarm-bindings/$a", """{"enabled":false,"baseRevision":"0"}""").expect(OK)
            assertEquals(joined, bob.get("/alarms/$a").expect(OK).decode<AlarmDto>().participation!!.optedInAt)
            assertNull(bob.get("/ring-plan").expect(OK).decode<RingPlanResponse>().item(occurrenceId(a)))
        }
    }
}
