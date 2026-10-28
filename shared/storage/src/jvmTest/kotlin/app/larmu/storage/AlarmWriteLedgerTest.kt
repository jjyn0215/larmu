package app.larmu.storage

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.DraftContent
import app.larmu.shared.domain.DraftPolicy
import app.larmu.shared.domain.LocalConsent
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.WeekdaySet
import app.larmu.shared.protocol.AlarmWrite
import app.larmu.shared.protocol.ProtocolJson
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

/**
 * I3-5: a personal alarm of the account changed here (FR-015 로컬 반영·대기 표시) — applied at once as LOCAL_PENDING on the server
 * revision it was made on, one ALARM_WRITE row carrying it with the content it started from; the answer confirms it (and what
 * changed since goes next), a 409 makes it a draft to compare while the latest rings, a deletion wins; a change elsewhere is
 * still taken, the server's versions replacing the pending ones.
 */
class AlarmWriteLedgerTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AlarmDatabase.Schema.create(it) }
    private val db = AlarmDatabase(driver)
    private val ledger = LocalLedger(db)
    private val ns = "account:22222222-2222-4222-8222-222222222222"
    private val user = "22222222-2222-4222-8222-222222222222"
    private val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
    private val t0 = Instant.parse("2026-10-28T06:00:00Z")
    private val seven = ScheduleRule(LocalTime(7, 0), WeekdaySet.EVERY_DAY, "Asia/Seoul", LocalDate(2026, 10, 1))

    @AfterTest fun close() = driver.close()

    /** The account's alarm as the server has it: revision 3, version 2. */
    private val confirmed = AlarmDefinition(alarm, AlarmScope.PERSONAL, user, null, "Gym", 3, ScheduleVersion(2, Instant.parse("2026-10-20T00:00:00Z"), seven))

    init { assertEquals(app.larmu.shared.domain.Outcome.APPLIED, ledger.applySnapshotAlarm(ns, confirmed, listOf(ScheduleVersion(1, Instant.parse("2026-10-01T00:00:00Z"), seven)))) }

    private fun edited(time: LocalTime, version: Long = 3, at: String = "2026-10-28T06:00:00Z") =
        confirmed.copy(revision = confirmed.revision + 1, schedule = ScheduleVersion(version, Instant.parse(at), seven.copy(localTime = time)))
    private fun state() = db.definitionQueries.selectDefinition(ns, alarm).executeAsOne().let { it.sync_state to it.base_revision }
    private fun openRow() = db.syncQueries.selectOpenWrite(ns, alarm).executeAsOneOrNull()
    private fun write(row: Outbox) = ProtocolJson.tolerant.decodeFromString(AlarmWrite.serializer(), row.payload)
    private fun eightAt(revision: Long) = edited(LocalTime(8, 0)).copy(revision = revision)

    @Test fun aChangeAppliesHereAndWaitsForTheServer() {
        assertTrue(ledger.writePersonal(ns, edited(LocalTime(8, 0)), "write-key-1", t0))
        assertEquals(SyncState.LOCAL_PENDING.name to 3L, state())
        assertEquals(3, ledger.loadRecord(ns, alarm)!!.revision, "the revision mark stays the server's: a change elsewhere is still taken")
        assertEquals(LocalTime(8, 0), ledger.loadRecord(ns, alarm)!!.definition!!.schedule.rule.localTime, "applied here at once")
        val sent = write(openRow()!!)
        assertEquals(AlarmWrite.Op.UPDATE to 3L, sent.op to sent.baseRevision)
        assertEquals(LocalTime(7, 0), sent.base!!.schedule.localTime, "the content it started from, for the comparison")
        assertTrue(ledger.writePending(ns, alarm))
        // Again before it went: the same row with the latest content, a new key, the same base.
        assertTrue(ledger.writePersonal(ns, edited(LocalTime(9, 0), version = 4), "write-key-2", t0))
        val again = openRow()!!
        assertEquals("write-key-2", again.idempotency_key)
        assertEquals(LocalTime(9, 0), write(again).content!!.schedule.localTime)
        assertEquals(LocalTime(7, 0), write(again).base!!.schedule.localTime)
        assertEquals(1, ledger.due(ns, t0 + 1.hours).count { it.kind == "ALARM_WRITE" })
        assertEquals(1, ledger.logoutWarning(ns).drafts, "a logout would drop it")
    }

    @Test fun theAnswerConfirmsItAndWhatChangedSinceGoesNext() {
        ledger.writePersonal(ns, edited(LocalTime(8, 0)), "write-key-1", t0)
        val row = openRow()!!
        ledger.fail(row.id, null, "offline", t0) // tried: it may have reached the server
        ledger.writePersonal(ns, edited(LocalTime(9, 0), version = 4), "write-key-2", t0) // changed again meanwhile (a new version, as the editor makes)
        assertEquals("write-key-1", openRow()!!.idempotency_key, "the row on its way stays as it is")
        assertTrue(ledger.completeAlarmWrite(ns, row.id, eightAt(4)))
        val next = openRow()!!
        assertEquals("write-key-1:r4", next.idempotency_key)
        assertEquals(4L to LocalTime(8, 0), write(next).baseRevision to write(next).base!!.schedule.localTime, "on the revision just taken")
        assertEquals(LocalTime(9, 0), write(next).content!!.schedule.localTime)
        assertEquals(SyncState.LOCAL_PENDING.name to 4L, state())
        assertEquals(LocalTime(9, 0), ledger.loadRecord(ns, alarm)!!.definition!!.schedule.rule.localTime, "the latest change still rings here")
        assertTrue(ledger.completeAlarmWrite(ns, next.id, edited(LocalTime(9, 0), version = 4).copy(revision = 5)))
        assertEquals(SyncState.CONFIRMED.name to null, state())
        assertEquals(5, ledger.loadRecord(ns, alarm)!!.revision)
        assertFalse(ledger.writePending(ns, alarm))
        assertFalse(ledger.completeAlarmWrite(ns, next.id, edited(LocalTime(9, 0), version = 4).copy(revision = 5)), "a repeat changes nothing")
    }

    /** A change made elsewhere reaches here first: taken (its versions are the alarm's), and this one goes on to meet it as a 409. */
    @Test fun aChangeElsewhereIsTakenAndTheServersVersionsStand() {
        ledger.writePersonal(ns, edited(LocalTime(8, 0)), "write-key-1", t0) // version 3 here
        val elsewhere = confirmed.copy(revision = 4, title = "Gym (web)", schedule = ScheduleVersion(3, Instant.parse("2026-10-27T00:00:00Z"), seven.copy(localTime = LocalTime(6, 30))))
        assertEquals(app.larmu.shared.domain.Outcome.APPLIED, ledger.applyAlarmUpsert(ns, "e-web", elsewhere))
        val record = ledger.loadRecord(ns, alarm)!!
        assertEquals(LocalTime(6, 30), record.versions.single { it.version == 3L }.rule.localTime, "version 3 is the server's, not the one made here")
        assertEquals(SyncState.CONFIRMED.name, state().first)
        assertTrue(openRow() != null, "this device's change still goes")
    }

    @Test fun aConflictBecomesADraftToCompareAndTheLatestRings() {
        ledger.writePersonal(ns, edited(LocalTime(8, 0)), "write-key-1", t0)
        val latest = confirmed.copy(revision = 4, title = "Gym (web)", schedule = ScheduleVersion(3, Instant.parse("2026-10-27T00:00:00Z"), seven.copy(localTime = LocalTime(6, 30))))
        assertTrue(ledger.refuseAlarmWrite(ns, openRow()!!.id, DraftPolicy.Outcome.Conflict, latest, null, t0))
        assertNull(openRow())
        val draft = ledger.draft(ns, alarm)!!
        assertEquals(DraftPolicy.Status.REJECTED to "REVISION_CONFLICT", draft.status to draft.rejectCode)
        assertEquals(3L, draft.baseRevision)
        assertEquals(DraftContent("Gym", seven), draft.base, "the base it started from")
        assertEquals(LocalTime(8, 0), draft.draft.rule.localTime, "mine")
        assertEquals(SyncState.CONFIRMED.name, state().first)
        assertEquals("Gym (web)" to LocalTime(6, 30), ledger.loadRecord(ns, alarm)!!.definition!!.let { it.title to it.schedule.rule.localTime }, "the latest rings meanwhile")
    }

    @Test fun aDeletionWinsOverAChangeElsewhere() {
        val deleted = confirmed.copy(revision = 4, deletedAt = t0)
        ledger.writePersonal(ns, deleted, "write-key-1", t0)
        assertTrue(ledger.loadRecord(ns, alarm)!!.isTombstoned, "gone here at once")
        assertEquals(AlarmWrite.Op.DELETE, write(openRow()!!).op)
        val latest = confirmed.copy(revision = 6, title = "Gym (web)")
        assertTrue(ledger.refuseAlarmWrite(ns, openRow()!!.id, DraftPolicy.Outcome.Conflict, latest, null, t0))
        val again = openRow()!!
        assertEquals(6L to "write-key-1:r6", write(again).baseRevision to again.idempotency_key, "sent again on the latest revision")
        assertTrue(ledger.completeAlarmWrite(ns, again.id, latest.copy(revision = 7, deletedAt = t0)))
        assertEquals(SyncState.CONFIRMED.name, state().first)
        assertTrue(ledger.loadRecord(ns, alarm)!!.isTombstoned)
    }

    @Test fun aRefusedChangeKeepsItsReason() {
        ledger.writePersonal(ns, edited(LocalTime(8, 0)), "write-key-1", t0)
        assertTrue(ledger.refuseAlarmWrite(ns, openRow()!!.id, DraftPolicy.Outcome.Rejected("ALARM_LIMIT_EXCEEDED"), null, null, t0))
        assertEquals("ALARM_LIMIT_EXCEEDED", ledger.draft(ns, alarm)!!.rejectCode)
        assertFalse(ledger.refuseAlarmWrite(ns, 999, DraftPolicy.Outcome.Retry, null, null, t0), "not final: not this function's")
    }

    /** The snooze length is the participation's (D6): taken with the server's answer, given way to a change elsewhere. */
    @Test fun theSnoozeLengthIsAParticipationWrite() {
        val p = Participation(alarm, user, true, 2, null, 5)
        ledger.saveConsent(ns, LocalConsent(p))
        assertTrue(ledger.writeSnoozeMinutes(ns, alarm, user, 10, "snooze-key-1", t0))
        assertTrue(ledger.writePending(ns, alarm))
        val row = ledger.due(ns, t0 + 1.hours).single()
        assertEquals(5, ledger.loadConsent(ns, alarm, user)!!.confirmed.snoozeMinutes, "applies once the server took it")
        assertTrue(ledger.completeParticipationWrite(ns, row.id, p.copy(revision = 3, snoozeMinutes = 10)))
        assertEquals(10, ledger.loadConsent(ns, alarm, user)!!.confirmed.snoozeMinutes)
        ledger.writeSnoozeMinutes(ns, alarm, user, 15, "snooze-key-2", t0)
        val conflicted = ledger.due(ns, t0 + 1.hours).single()
        assertTrue(ledger.refuseAlarmWrite(ns, conflicted.id, DraftPolicy.Outcome.Conflict, null, p.copy(revision = 5, snoozeMinutes = 5), t0))
        assertEquals(5, ledger.loadConsent(ns, alarm, user)!!.confirmed.snoozeMinutes, "the change elsewhere stands")
        assertFalse(ledger.writePending(ns, alarm))
    }

    @Test fun anAlarmTheAccountNoLongerSeesEndsItsWrites() {
        ledger.writePersonal(ns, edited(LocalTime(8, 0)), "write-key-1", t0)
        val id = openRow()!!.id
        ledger.forgetAlarm(ns, alarm)
        assertEquals("DEAD" to "ALARM_GONE", db.syncQueries.selectOutboxById(id).executeAsOne().let { it.status to it.last_error })
    }
}
