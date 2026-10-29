package app.larmu.storage

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.LocalConsent
import app.larmu.shared.domain.MemberEvent
import app.larmu.shared.domain.MemberOccurrence
import app.larmu.shared.domain.MemberStatus
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.WeekdaySet
import app.larmu.shared.protocol.ImportAlarm
import app.larmu.shared.protocol.ScheduleRuleDto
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
 * I3-5: an alarm made before sign-in moved to the account keeps its ID (POST /imports keeps the local UUID when free), so its
 * occurrence IDs stay — and one namespace holds them, never both: every row of it moves from this install's namespace to the
 * account's in one transaction, the member state becoming the account user's.
 */
class MoveAlarmLedgerTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AlarmDatabase.Schema.create(it) }
    private val ledger = LocalLedger(AlarmDatabase(driver))
    private val local = "local:11111111-1111-4111-8111-111111111111"
    private val owner = "11111111-1111-4111-8111-111111111111"
    private val account = "account:22222222-2222-4222-8222-222222222222"
    private val user = "22222222-2222-4222-8222-222222222222"
    private val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
    private val t0 = Instant.parse("2026-10-28T06:00:00Z")
    private val rule = ScheduleRule(LocalTime(7, 0), WeekdaySet.EVERY_DAY, "Asia/Seoul", LocalDate(2026, 10, 28))

    @AfterTest fun close() = driver.close()

    private fun count(table: String, ns: String) = driver.executeQuery(null, "SELECT count(*) FROM $table WHERE owner_ns = '$ns'", { c ->
        c.next(); app.cash.sqldelight.db.QueryResult.Value(c.getLong(0)!!)
    }, 0).value

    @Test fun everyRowOfTheAlarmMovesAndTheMemberStateIsTheAccountUsers() {
        ledger.saveDefinition(local, AlarmDefinition(alarm, AlarmScope.PERSONAL, owner, null, "Wake", 2, ScheduleVersion(1, t0 - 24.hours, rule)))
        ledger.saveConsent(local, LocalConsent(Participation(alarm, owner, true, 1, null, 10)))
        ledger.saveDeviceSetting(local, DeviceAlarmSetting(alarm, RingingModeSetting.VIBRATE_ONLY, true), t0)
        val planned = ledger.reconcileAlarm(local, alarm, owner, t0).map { it.occurrence }
        val first = planned.first()
        ledger.recordReservation(local, first.id, ReservationApi.ALARM_CLOCK, first.plannedAt, t0)
        ledger.reduceMember(local, MemberOccurrence(first.id, owner, first.plannedAt, null), MemberEvent.RingStarted("cycle-1", first.plannedAt))
        assertTrue(ledger.moveAlarm(local, owner, account, user, alarm, 1))
        for (table in listOf("alarm_definition", "schedule_version", "revision_mark", "occurrence", "member_state", "execution_mark", "seen_event",
            "os_reservation", "device_alarm_setting", "consent_state")) assertEquals(0L, count(table, local), "nothing of it left in $table here")
        val moved = ledger.loadRecord(account, alarm)!!
        assertEquals(user to 1L, moved.definition!!.ownerUserId to moved.revision, "the account's, at the server's revision")
        assertEquals(planned.map { it.id }.toSet(), ledger.occurrences(account, alarm).map { it.occurrence_id }.toSet(), "the same occurrence IDs")
        assertEquals(MemberStatus.RINGING, ledger.loadMember(account, first.id, user)!!.status(first.plannedAt), "its ring, now the account user's")
        assertNull(ledger.loadMember(account, first.id, owner))
        assertTrue(ledger.reservation(account, first.id) != null)
        assertEquals(RingingModeSetting.VIBRATE_ONLY, ledger.deviceSetting(account, alarm)!!.mode)
        assertEquals(10, ledger.loadConsent(account, alarm, user)!!.confirmed.snoozeMinutes)
        // The same event again is still known as seen for the member (its scope moved with the user).
        assertEquals(app.larmu.shared.domain.Outcome.DUPLICATE,
            ledger.reduceMember(account, ledger.loadMember(account, first.id, user)!!, MemberEvent.RingStarted("cycle-1", first.plannedAt)).outcome)
    }

    @Test fun anAlarmTheAccountHoldsAlreadyIsNotMovedTwice() {
        val definition = AlarmDefinition(alarm, AlarmScope.PERSONAL, owner, null, "Wake", 1, ScheduleVersion(1, t0, rule))
        ledger.saveDefinition(local, definition)
        ledger.saveDefinition(account, definition.copy(ownerUserId = user))
        assertFalse(ledger.moveAlarm(local, owner, account, user, alarm, 1))
        assertTrue(ledger.loadRecord(local, alarm) != null, "left where it is")
        assertFalse(ledger.moveAlarm(local, owner, account, user, "8c9e6679-7425-40de-944b-e07fc1f90ae8", 1), "nothing to move")
    }

    /** Deleted on the server before the import's answer came (its tombstone here, no definition): not moved over it. */
    @Test fun anAlarmTheAccountHasATombstoneOfIsNotMoved() {
        ledger.saveDefinition(local, AlarmDefinition(alarm, AlarmScope.PERSONAL, owner, null, "Wake", 1, ScheduleVersion(1, t0, rule)))
        assertEquals(app.larmu.shared.domain.Outcome.APPLIED, ledger.applyAlarmDelete(account, "e-del", alarm, 2, t0))
        assertTrue(ledger.tombstoned(account, alarm))
        assertFalse(ledger.moveAlarm(local, owner, account, user, alarm, 1))
        assertTrue(ledger.loadRecord(local, alarm) != null, "left where it is")
        assertFalse(ledger.tombstoned(local, alarm))
    }

    @Test fun anImportIsQueuedAndItsAlarmsKnown() {
        val item = ImportAlarm(alarm, "Wake", 1, t0, ScheduleRuleDto(LocalTime(7, 0), 127, "Asia/Seoul", LocalDate(2026, 10, 28)))
        assertTrue(ledger.queueImport(account, "33333333-3333-4333-8333-333333333333", listOf(item), t0))
        assertEquals(setOf(alarm), ledger.importing(account).keys)
        val row = ledger.due(account, t0).single()
        assertEquals("IMPORT" to "33333333-3333-4333-8333-333333333333", row.kind to row.idempotency_key)
        assertTrue(ledger.completeImport(account, row.id))
        assertTrue(ledger.importing(account).isEmpty())
        assertFalse(ledger.completeImport(account, row.id), "once")
    }
}
