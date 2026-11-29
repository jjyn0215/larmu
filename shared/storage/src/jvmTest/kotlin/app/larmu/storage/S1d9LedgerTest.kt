package app.larmu.storage

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.LocalConsent
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.WeekdaySet
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * S1-d9 in the ledger: what the server says bounds an alarm's ringing — when it came to the account (`ringableFrom`) and when
 * this member took part in a group alarm (`optedInAt`) — is kept with the definition and the participation and reaches the
 * timeline the Reconciler reads (the later of the two for a group alarm).
 */
class S1d9LedgerTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AlarmDatabase.Schema.create(it) }
    private val ledger = LocalLedger(AlarmDatabase(driver))
    private val ns = "account:22222222-2222-4222-8222-222222222222"
    private val user = "22222222-2222-4222-8222-222222222222"
    private val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
    private val group = "99999999-9999-4999-8999-999999999999"
    private val rule = ScheduleRule(LocalTime(7, 0), WeekdaySet.EVERY_DAY, "Asia/Seoul", LocalDate(2026, 10, 1))
    private val came = Instant.parse("2026-11-29T13:50:00Z")
    private val joinedAt = Instant.parse("2026-11-29T14:10:00Z")

    @AfterTest fun close() = driver.close()

    @Test fun theAlarmKeepsWhenItCameToTheAccount() {
        val d = AlarmDefinition(alarm, AlarmScope.PERSONAL, user, null, "Wake", 1, ScheduleVersion(1, Instant.parse("2026-10-01T00:00:00Z"), rule), ringableFrom = came)
        ledger.applySnapshotAlarm(ns, d, emptyList())
        assertEquals(came, ledger.loadRecord(ns, alarm)!!.definition!!.ringableFrom)
        assertEquals(came, ledger.timeline(ns, alarm, user)!!.ringableFrom)
    }

    @Test fun aGroupAlarmIsBoundedByTheLaterOfItsArrivalAndMyOptIn() {
        val d = AlarmDefinition(alarm, AlarmScope.GROUP, null, group, "Study", 1, ScheduleVersion(1, Instant.parse("2026-10-01T00:00:00Z"), rule), ringableFrom = came)
        ledger.applySnapshotAlarm(ns, d, emptyList())
        ledger.saveConsent(ns, LocalConsent(Participation(alarm, user, true, 3, 1, optedInAt = joinedAt)))
        assertEquals(joinedAt, ledger.loadConsent(ns, alarm, user)!!.confirmed.optedInAt)
        assertEquals(joinedAt, ledger.timeline(ns, alarm, user)!!.ringableFrom, "taken part only since then")
        ledger.applyServerConsent(ns, Participation(alarm, user, true, 4, 1, optedInAt = joinedAt))
        assertEquals(joinedAt, ledger.loadConsent(ns, alarm, user)!!.confirmed.optedInAt, "kept by a newer value")
    }
}
