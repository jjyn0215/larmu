package app.larmu.server

import app.larmu.server.db.sqlQuery
import app.larmu.shared.domain.OwnKind
import app.larmu.shared.protocol.AlarmDto
import app.larmu.shared.protocol.AlarmList
import app.larmu.shared.protocol.ImportResult
import app.larmu.shared.protocol.RingPlanResponse
import app.larmu.shared.protocol.SyncSnapshot
import io.ktor.http.HttpStatusCode.Companion.Created
import io.ktor.http.HttpStatusCode.Companion.OK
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
}
