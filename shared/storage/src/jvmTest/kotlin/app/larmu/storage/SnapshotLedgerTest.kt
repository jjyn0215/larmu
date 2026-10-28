package app.larmu.storage

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.LocalConsent
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.domain.Outcome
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * I3-4: what a snapshot does to the ledger — an alarm taken only when newer (a tombstone here wins), its versions kept with the
 * local ones; an alarm the account no longer sees forgotten (not tombstoned: it may come back) with its started occurrences kept;
 * after a server restore (its log went back) the server's alarm and participation replace what is here whatever the revision.
 */
@OptIn(RevocationOutboxApi::class)
class SnapshotLedgerTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AlarmDatabase.Schema.create(it) }
    private val ledger = LocalLedger(AlarmDatabase(driver))
    private val ns = "account:22222222-2222-4222-8222-222222222222"
    private val user = "22222222-2222-4222-8222-222222222222"
    private val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
    private val t0 = Instant.parse("2026-10-25T06:00:00Z")
    private val rule = ScheduleRule(LocalTime(7, 0), WeekdaySet.EVERY_DAY, "Asia/Seoul", LocalDate(2026, 10, 1))
    private fun def(revision: Long, version: Long = 1, effective: String = "2026-10-01T00:00:00Z", title: String = "Study") =
        AlarmDefinition(alarm, AlarmScope.GROUP, null, "99999999-9999-4999-8999-999999999999", title, revision, ScheduleVersion(version, Instant.parse(effective), rule))

    @AfterTest fun close() = driver.close()

    @Test fun anAlarmIsTakenOnlyWhenNewerAndKeepsItsVersions() {
        assertEquals(Outcome.APPLIED, ledger.applySnapshotAlarm(ns, def(3), emptyList()))
        assertEquals(Outcome.DUPLICATE, ledger.applySnapshotAlarm(ns, def(3), emptyList()))
        assertEquals(Outcome.STALE, ledger.applySnapshotAlarm(ns, def(2, title = "Old"), emptyList()))
        val v2 = def(5, version = 2, effective = "2026-10-20T00:00:00Z")
        assertEquals(Outcome.APPLIED, ledger.applySnapshotAlarm(ns, v2, listOf(ScheduleVersion(2, Instant.parse("2026-10-20T00:00:00Z"), rule))))
        assertEquals(listOf(1L, 2L), ledger.loadRecord(ns, alarm)!!.versions.map { it.version }, "the local version 1 stays (an open occurrence may own it)")
        assertEquals(5, ledger.loadRecord(ns, alarm)!!.revision)
        ledger.applyAlarmDelete(ns, "d1", alarm, 6, t0)
        assertEquals(Outcome.REJECTED, ledger.applySnapshotAlarm(ns, def(7), emptyList()), "a tombstone here wins")
    }

    /** After a server restore the server's alarm is taken whatever the revision, and a tombstone gives way. */
    @Test fun aRestoredServerIsTheAuthority() {
        ledger.applySnapshotAlarm(ns, def(9, title = "Before"), emptyList())
        assertEquals(Outcome.APPLIED, ledger.applySnapshotAlarm(ns, def(4, title = "Restored"), emptyList(), restored = true))
        assertEquals("Restored" to 4L, ledger.loadRecord(ns, alarm)!!.let { it.definition!!.title to it.revision })
        ledger.applyAlarmDelete(ns, "d1", alarm, 5, t0)
        assertEquals(Outcome.APPLIED, ledger.applySnapshotAlarm(ns, def(4, title = "Alive"), emptyList(), restored = true))
        assertTrue(ledger.loadRecord(ns, alarm)!!.let { !it.isTombstoned && it.definition!!.title == "Alive" })
        // The participation too: a lower revision replaces the copy; a queued revoke is still read and still wins.
        val p = Participation(alarm, user, true, 9, 1, allowRemoteDismiss = true, dismissConsentEpoch = 4)
        ledger.saveConsent(ns, LocalConsent(p))
        ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS), "revoke-1", t0)
        val restored = ledger.replaceServerConsent(ns, p.copy(revision = 3, dismissConsentEpoch = 2))
        assertEquals(3, restored.confirmed.revision)
        assertEquals(setOf(ActionType.DISMISS), restored.pendingRevoke)
        assertEquals(false, restored.allows(ActionType.DISMISS))
    }

    /** A snapshot's participation older than the copy here (kept through a logout, or newer from an event) is STALE: ignored. */
    @Test fun anOlderSnapshotParticipationIsIgnored() {
        val kept = Participation(alarm, user, true, 8, 1)
        ledger.saveConsent(ns, LocalConsent(kept))
        assertEquals(Outcome.STALE, ledger.applyServerConsent(ns, kept.copy(revision = 6, optedIn = false)).second)
        assertEquals(kept, ledger.loadConsent(ns, alarm, user)!!.confirmed)
    }

    /** An alarm gone from the account's view is forgotten, not tombstoned (it may come back); its started occurrence stays. */
    @Test fun aLostAlarmIsForgottenNotTombstoned() {
        ledger.applySnapshotAlarm(ns, def(3), emptyList())
        ledger.saveConsent(ns, LocalConsent(Participation(alarm, user, true, 2, 1)))
        ledger.saveDeviceSetting(ns, DeviceAlarmSetting(alarm, RingingModeSetting.SOUND, true), t0)
        val started = OccurrenceId.of(alarm, 1, Instant.parse("2026-10-24T22:00:00Z"))
        ledger.reconcileAlarm(ns, alarm, user, Instant.parse("2026-10-24T22:00:00Z"))
        assertTrue(ledger.occurrence(ns, started) != null)
        ledger.forgetAlarm(ns, alarm)
        assertNull(ledger.loadRecord(ns, alarm))
        assertNull(ledger.loadConsent(ns, alarm, user))
        assertNull(ledger.deviceSetting(ns, alarm))
        assertTrue(ledger.occurrence(ns, started) != null, "its occurrences stay for a started ring")
        assertEquals(Outcome.APPLIED, ledger.applySnapshotAlarm(ns, def(4), emptyList()), "it can come back (joined again)")
    }

    /** v11: how far the cursor reached outlives a 410 and a logout that keeps queued rows; a snapshot below it is a restored server. */
    @Test fun aSnapshotBelowTheReachedCursorIsARestoredServer() {
        assertTrue(!ledger.logWentBack(ns, 0), "never synced: nothing to compare with")
        ledger.takeSnapshotCursor(ns, 40, t0)
        ledger.resetCursor(ns) // 410
        assertNull(ledger.cursor(ns))
        assertEquals(40, ledger.reached(ns))
        assertTrue(ledger.logWentBack(ns, 30))
        assertTrue(!ledger.logWentBack(ns, 40) && !ledger.logWentBack(ns, 55), "the same or further: the log only moved on")
        ledger.takeSnapshotCursor(ns, 30, t0)
        assertEquals(30L to 30L, ledger.cursor(ns) to ledger.reached(ns), "after a restore the server's position is the mark again")
        ledger.advanceCursor(ns, 45, t0)
        ledger.purgeNamespace(ns) // logged out, queued rows kept
        assertEquals(45, ledger.reached(ns), "the same account's next snapshot still knows")
        ledger.purgeNamespace(ns, keepQueued = false) // deleted
        assertNull(ledger.reached(ns))
    }

    /** S1-d6: a restore starts a higher sync generation, so its snapshot cursor is larger, not smaller — the generation tells. */
    @Test fun aSnapshotInALaterSyncGenerationIsARestoredServer() {
        val base1 = app.larmu.shared.protocol.SyncCursor.base(1)
        ledger.takeSnapshotCursor(ns, 900_000, t0) // generation 0, far along
        assertTrue(ledger.logWentBack(ns, base1), "generation 0 → 1: restored although the cursor is larger")
        ledger.takeSnapshotCursor(ns, base1, t0)
        assertTrue(!ledger.logWentBack(ns, base1 + 7), "the same generation moving on: not a restore")
        ledger.advanceCursor(ns, base1 + 20, t0)
        assertTrue(ledger.logWentBack(ns, base1 + 5), "the same generation going back: a restore without a new generation")
        assertTrue(ledger.logWentBack(ns, 300), "back to generation 0: restored to before the earlier restore")
    }

    /** After a restore a leave still queued here goes on the restored participation; a server without this user's participation ends it. */
    @Test fun aRestoreMovesAQueuedLeaveOntoTheRestoredParticipation() {
        val p = Participation(alarm, user, true, 7, 1, 5, allowRemoteDismiss = true, dismissConsentEpoch = 3)
        ledger.saveConsent(ns, LocalConsent(p))
        ledger.queueOptOut(ns, p, "optout-key-1", t0)
        ledger.replaceServerConsent(ns, p.copy(revision = 5, dismissConsentEpoch = 2))
        val row = AlarmDatabase(driver).syncQueries.selectOpenOptOut(ns, alarm).executeAsOne()
        assertEquals("optout-key-1:r5", row.idempotency_key)
        assertEquals(5, app.larmu.shared.protocol.ProtocolJson.tolerant.decodeFromString(app.larmu.shared.protocol.ParticipationUpdate.serializer(), row.payload).baseRevision)
        assertTrue(ledger.optOutPending(ns, alarm), "still leaving")
        ledger.replaceServerConsent(ns, p.copy(revision = 4, optedIn = false, dismissConsentEpoch = 2))
        assertTrue(!ledger.optOutPending(ns, alarm), "the restored server has this user out already")
    }

    /**
     * I3-4 review M3: restored, the server's schedule versions are the alarm's — a local version above the server's (written
     * before the restore) goes, a local version under the same number takes the server's content; older local versions stay.
     */
    @Test fun aRestoredAlarmTakesTheServersVersions() {
        val nine = rule.copy(localTime = LocalTime(9, 0))
        val ten = rule.copy(localTime = LocalTime(10, 0))
        assertEquals(Outcome.APPLIED, ledger.applySnapshotAlarm(ns, def(5, version = 3, effective = "2026-10-22T00:00:00Z").copy(schedule = ScheduleVersion(3, Instant.parse("2026-10-22T00:00:00Z"), nine)),
            listOf(ScheduleVersion(1, Instant.parse("2026-10-01T00:00:00Z"), rule), ScheduleVersion(2, Instant.parse("2026-10-20T00:00:00Z"), nine))))
        val restoredV2 = ScheduleVersion(2, Instant.parse("2026-10-21T00:00:00Z"), ten)
        assertEquals(Outcome.APPLIED, ledger.applySnapshotAlarm(ns, def(3).copy(schedule = restoredV2), listOf(restoredV2), restored = true))
        val versions = ledger.loadRecord(ns, alarm)!!.versions
        assertEquals(listOf(1L, 2L), versions.map { it.version }, "the version written before the restore is gone")
        assertEquals(LocalTime(10, 0), versions.single { it.version == 2L }.rule.localTime, "the server's version 2, not the old one")
        assertEquals(Instant.parse("2026-10-21T00:00:00Z"), versions.single { it.version == 2L }.effectiveAt)
    }

    /** I3-4 review M2: the cursor is made by a snapshot only; the incremental sync only moves one that exists. */
    @Test fun onlyASnapshotMakesTheCursor() {
        ledger.advanceCursor(ns, 41, t0)
        assertNull(ledger.cursor(ns), "a page's position does not make a cursor (a namespace that ended meanwhile, say)")
        ledger.takeSnapshotCursor(ns, 40, t0)
        ledger.advanceCursor(ns, 41, t0)
        assertEquals(41L, ledger.cursor(ns))
    }
}
