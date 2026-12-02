package app.larmu.storage

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.AlarmSound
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
        // Again: the row may be on its way already (nothing marks it) — it stays as it is, and the change waits behind it.
        assertTrue(ledger.writePersonal(ns, edited(LocalTime(9, 0), version = 4), "write-key-2", t0))
        assertEquals("write-key-1" to LocalTime(8, 0), openRow()!!.let { it.idempotency_key to write(it).content!!.schedule.localTime })
        assertEquals(1, ledger.due(ns, t0 + 1.hours).count { it.kind == "ALARM_WRITE" })
        assertEquals(1, ledger.logoutWarning(ns).drafts, "a logout would drop it (one alarm's change)")
    }

    /**
     * A1: the row was handed to the sender and the alarm changed again while it was on its way (a quick off and on): the
     * first's answer is for what it carried — the later change is not taken for sent; it goes next, on the answer's revision.
     */
    @Test fun aChangeMadeWhileTheFirstIsOnItsWayGoesAfterItsAnswer() {
        ledger.writePersonal(ns, edited(LocalTime(8, 0)), "write-key-1", t0)
        val onItsWay = ledger.due(ns, t0 + 1.hours).single()
        ledger.writePersonal(ns, edited(LocalTime(9, 0), version = 4), "write-key-2", t0)
        val head = openRow()!!
        assertEquals("write-key-1" to LocalTime(8, 0), head.idempotency_key to write(head).content!!.schedule.localTime, "what is on its way is not changed")
        assertEquals(listOf(onItsWay.id), ledger.due(ns, t0 + 1.hours).map { it.id }, "the change waits for its answer")
        assertTrue(ledger.completeAlarmWrite(ns, onItsWay.id, eightAt(4), t0))
        assertEquals(SyncState.LOCAL_PENDING.name to 4L, state(), "09:00 is not taken for sent")
        assertEquals(LocalTime(9, 0), ledger.loadRecord(ns, alarm)!!.definition!!.schedule.rule.localTime)
        val due = ledger.due(ns, t0 + 1.hours)
        assertEquals(listOf("ALARM_WRITE", "ACK"), due.map { it.kind }, "what waited goes next, before the answer's report (3.1)")
        val next = due.first()
        assertEquals(4L to LocalTime(9, 0), write(next).baseRevision to write(next).content!!.schedule.localTime, "on the revision just taken")
        assertEquals(LocalTime(8, 0), write(next).base!!.schedule.localTime)
        assertTrue(ledger.completeAlarmWrite(ns, next.id, edited(LocalTime(9, 0), version = 4).copy(revision = 5), t0))
        assertEquals(SyncState.CONFIRMED.name to null, state())
        assertFalse(ledger.writePending(ns, alarm))
    }

    /** An answer for another request than the row's (its key) is not this row's: it stays open. */
    @Test fun anAnswerForAnotherKeyIsNotTheRows() {
        ledger.writePersonal(ns, edited(LocalTime(8, 0)), "write-key-1", t0)
        val row = openRow()!!
        assertFalse(ledger.completeAlarmWrite(ns, row.id, eightAt(4), t0, sentKey = "write-key-0"))
        assertFalse(ledger.refuseAlarmWrite(ns, row.id, DraftPolicy.Outcome.Conflict, null, null, t0, sentKey = "write-key-0"))
        assertEquals("PENDING", db.syncQueries.selectOutboxById(row.id).executeAsOne().status)
        assertTrue(ledger.completeAlarmWrite(ns, row.id, eightAt(4), t0, sentKey = "write-key-1"))
    }

    /** Edited, then deleted while the edit was on its way, and the edit met a newer one: the deletion still wins, on the latest. */
    @Test fun aDeletionWaitingBehindAConflictedEditWins() {
        ledger.writePersonal(ns, edited(LocalTime(8, 0)), "write-key-1", t0)
        val edit = ledger.due(ns, t0 + 1.hours).single()
        ledger.writePersonal(ns, confirmed.copy(revision = 4, deletedAt = t0), "write-key-2", t0)
        val latest = confirmed.copy(revision = 6, title = "Gym (web)")
        assertTrue(ledger.refuseAlarmWrite(ns, edit.id, DraftPolicy.Outcome.Conflict, latest, null, t0))
        val again = ledger.due(ns, t0 + 1.hours).single()
        assertEquals(AlarmWrite.Op.DELETE to 6L, write(again).op to write(again).baseRevision)
        assertNull(ledger.draft(ns, alarm), "nothing to compare: it is deleted")
        assertTrue(ledger.loadRecord(ns, alarm)!!.isTombstoned, "still gone here")
    }

    /** Changed back to what is on its way: its answer is what this device has — nothing more goes. */
    @Test fun aChangeBackToWhatIsOnItsWayEndsWithItsAnswer() {
        ledger.writePersonal(ns, edited(LocalTime(8, 0)), "write-key-1", t0)
        val onItsWay = ledger.due(ns, t0 + 1.hours).single()
        ledger.writePersonal(ns, edited(LocalTime(9, 0), version = 4), "write-key-2", t0)
        ledger.writePersonal(ns, edited(LocalTime(8, 0), version = 5), "write-key-3", t0)
        assertTrue(ledger.completeAlarmWrite(ns, onItsWay.id, eightAt(4), t0))
        assertEquals(listOf("ACK"), ledger.due(ns, t0 + 1.hours).map { it.kind }, "no write left: the answer's report only (3.1)")
        assertEquals(SyncState.CONFIRMED.name to null, state())
        assertFalse(ledger.writePending(ns, alarm))
    }

    @Test fun theAnswerConfirmsItAndWhatChangedSinceGoesNext() {
        ledger.writePersonal(ns, edited(LocalTime(8, 0)), "write-key-1", t0)
        val row = openRow()!!
        ledger.fail(row.id, null, "offline", t0) // tried: it may have reached the server
        ledger.writePersonal(ns, edited(LocalTime(9, 0), version = 4), "write-key-2", t0) // changed again meanwhile (a new version, as the editor makes)
        assertEquals("write-key-1", openRow()!!.idempotency_key, "the row on its way stays as it is")
        assertTrue(ledger.completeAlarmWrite(ns, row.id, eightAt(4), t0))
        val next = openRow()!!
        assertEquals("write-key-2", next.idempotency_key, "the change that waited, never sent: its own key")
        assertEquals(4L to LocalTime(8, 0), write(next).baseRevision to write(next).base!!.schedule.localTime, "on the revision just taken")
        assertEquals(LocalTime(9, 0), write(next).content!!.schedule.localTime)
        assertEquals(SyncState.LOCAL_PENDING.name to 4L, state())
        assertEquals(LocalTime(9, 0), ledger.loadRecord(ns, alarm)!!.definition!!.schedule.rule.localTime, "the latest change still rings here")
        assertTrue(ledger.completeAlarmWrite(ns, next.id, edited(LocalTime(9, 0), version = 4).copy(revision = 5), t0))
        assertEquals(SyncState.CONFIRMED.name to null, state())
        assertEquals(5, ledger.loadRecord(ns, alarm)!!.revision)
        assertFalse(ledger.writePending(ns, alarm))
        assertFalse(ledger.completeAlarmWrite(ns, next.id, edited(LocalTime(9, 0), version = 4).copy(revision = 5), t0), "a repeat changes nothing")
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
        assertTrue(ledger.completeAlarmWrite(ns, again.id, latest.copy(revision = 7, deletedAt = t0), t0))
        assertEquals(SyncState.CONFIRMED.name, state().first)
        assertTrue(ledger.loadRecord(ns, alarm)!!.isTombstoned)
    }

    /** A3: refused for good otherwise (422, 403): kept as a draft with its reason, and the alarm here goes back to the server's. */
    @Test fun aRefusedChangeKeepsItsReason() {
        ledger.writePersonal(ns, edited(LocalTime(8, 0)), "write-key-1", t0)
        ledger.writePersonal(ns, edited(LocalTime(9, 0), version = 4), "write-key-2", t0) // waiting behind it
        assertTrue(ledger.refuseAlarmWrite(ns, openRow()!!.id, DraftPolicy.Outcome.Rejected("ALARM_LIMIT_EXCEEDED"), null, null, t0, status = 422))
        assertEquals("ALARM_LIMIT_EXCEEDED", ledger.draft(ns, alarm)!!.rejectCode)
        assertEquals(LocalTime(9, 0), ledger.draft(ns, alarm)!!.draft.rule.localTime, "mine: the latest change made here")
        assertEquals(SyncState.CONFIRMED.name to null, state(), "the refused change does not ring here")
        val back = ledger.loadRecord(ns, alarm)!!
        assertEquals(Triple(3L, 2L, LocalTime(7, 0)), Triple(back.revision, back.definition!!.scheduleVersion, back.definition!!.schedule.rule.localTime))
        assertTrue(back.versions.none { it.version > 2 }, "the versions made by the refused change go")
        assertFalse(ledger.writePending(ns, alarm), "what waited behind it goes with it")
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

    /** Low A-L2: the alarm was deleted on the server (410 ALARM_DELETED, or 404): not put back — deleted here too, no draft kept. */
    @Test fun aChangeOfAnAlarmDeletedOnTheServerDeletesItHere() {
        ledger.writePersonal(ns, edited(LocalTime(8, 0)), "write-key-1", t0)
        assertTrue(ledger.refuseAlarmWrite(ns, openRow()!!.id, DraftPolicy.Outcome.Rejected("ALARM_DELETED"), null, null, t0, status = 410))
        assertTrue(ledger.loadRecord(ns, alarm)!!.isTombstoned)
        assertNull(ledger.draft(ns, alarm), "nothing to send it to any more")
        assertEquals(SyncState.CONFIRMED.name, state().first)
        assertFalse(ledger.writePending(ns, alarm))
    }

    /** A5: the snooze length changed twice before the first was answered: the second goes on the first's answer (not a 409 on the same base). */
    @Test fun aSecondSnoozeChangeGoesOnTheFirstsAnswer() {
        val p = Participation(alarm, user, true, 2, null, 5)
        ledger.saveConsent(ns, LocalConsent(p))
        ledger.writeSnoozeMinutes(ns, alarm, user, 10, "snooze-key-1", t0)
        val first = ledger.due(ns, t0 + 1.hours).single()
        ledger.writeSnoozeMinutes(ns, alarm, user, 15, "snooze-key-2", t0)
        assertEquals(listOf(first.id to "snooze-key-1"), ledger.due(ns, t0 + 1.hours).map { it.id to it.idempotency_key }, "the second waits")
        assertEquals(10, write(ledger.due(ns, t0 + 1.hours).single()).participation!!.snoozeMinutes)
        assertTrue(ledger.completeParticipationWrite(ns, first.id, p.copy(revision = 3, snoozeMinutes = 10)))
        val second = ledger.due(ns, t0 + 1.hours).single()
        assertEquals(3L to 15, write(second).participation!!.let { it.baseRevision to it.snoozeMinutes })
        assertTrue(ledger.completeParticipationWrite(ns, second.id, p.copy(revision = 4, snoozeMinutes = 15)))
        assertEquals(15, ledger.loadConsent(ns, alarm, user)!!.confirmed.snoozeMinutes)
        assertFalse(ledger.writePending(ns, alarm))
    }

    /** sound-plan 4: the sound goes with the snooze length in one participation write; the last one chosen is what rings meanwhile. */
    @Test fun theSoundIsAParticipationWriteAndRingsAsChosen() {
        val p = Participation(alarm, user, true, 2, null, 5)
        ledger.saveConsent(ns, LocalConsent(p))
        assertEquals(AlarmSound.DEFAULT, ledger.wantedSound(ns, alarm, user))
        assertTrue(ledger.writePreferences(ns, alarm, user, 5, "larmu_dawn_birds", "sound-key-1", t0))
        assertEquals("larmu_dawn_birds", ledger.wantedSound(ns, alarm, user), "chosen, on its way")
        assertEquals(AlarmSound.DEFAULT, ledger.loadConsent(ns, alarm, user)!!.confirmed.sound, "applies once the server took it")
        ledger.writeSnoozeMinutes(ns, alarm, user, 10, "snooze-key-1", t0)
        assertEquals("larmu_dawn_birds", ledger.wantedSound(ns, alarm, user), "a later snooze write leaves the sound as chosen")
        val first = ledger.due(ns, t0 + 1.hours).single()
        assertEquals("larmu_dawn_birds", write(first).participation!!.sound)
        assertTrue(ledger.completeParticipationWrite(ns, first.id, p.copy(revision = 3, sound = "larmu_dawn_birds")))
        val second = ledger.due(ns, t0 + 1.hours).single()
        assertEquals(null, write(second).participation!!.sound, "null: kept as the server has it")
        assertTrue(ledger.completeParticipationWrite(ns, second.id, p.copy(revision = 4, snoozeMinutes = 10, sound = "larmu_dawn_birds")))
        assertEquals("larmu_dawn_birds", ledger.loadConsent(ns, alarm, user)!!.confirmed.sound)
        assertEquals("larmu_dawn_birds", ledger.wantedSound(ns, alarm, user))
    }

    /**
     * Review 2026-12-02: a sound chosen while a write was on its way waits behind it; saving again with only the snooze length
     * changed (no sound: the caller compares with that waiting choice) keeps the waiting sound instead of dropping it.
     */
    @Test fun aSnoozeOnlySaveKeepsTheSoundWaitingBehindTheOpenWrite() {
        val p = Participation(alarm, user, true, 2, null, 5)
        ledger.saveConsent(ns, LocalConsent(p))
        assertTrue(ledger.writePreferences(ns, alarm, user, 5, "larmu_dawn_birds", "sound-key-1", t0))
        val first = ledger.due(ns, t0 + 1.hours).single()
        assertTrue(ledger.writePreferences(ns, alarm, user, 5, "larmu_steel_drum", "sound-key-2", t0))
        val sound = "larmu_steel_drum".takeIf { it != ledger.wantedSound(ns, alarm, user) }
        assertTrue(ledger.writePreferences(ns, alarm, user, 15, sound, "snooze-key-3", t0))
        assertEquals("larmu_steel_drum", ledger.wantedSound(ns, alarm, user), "still the last choice")
        assertTrue(ledger.completeParticipationWrite(ns, first.id, p.copy(revision = 3, sound = "larmu_dawn_birds")))
        val second = ledger.due(ns, t0 + 1.hours).single()
        assertEquals(Triple(3L, 15, "larmu_steel_drum"), write(second).participation!!.let { Triple(it.baseRevision, it.snoozeMinutes, it.sound) })
    }

    /** sound-plan 6: this phone's own sound stays with the device setting (mode changes keep it) and never makes a server write. */
    @Test fun thePhonesOwnSoundIsLocalOnly() {
        assertFalse(ledger.setDeviceSound(ns, alarm, "content://media/internal/audio/media/7", "Argon"), "no device setting yet")
        ledger.saveDeviceSetting(ns, DeviceAlarmSetting(alarm, RingingModeSetting.SOUND, true), t0)
        assertTrue(ledger.setDeviceSound(ns, alarm, "content://media/internal/audio/media/7", "Argon"))
        ledger.saveDeviceSetting(ns, DeviceAlarmSetting(alarm, RingingModeSetting.SOUND_ONLY, true), t0)
        assertEquals(DeviceSound(alarm, "content://media/internal/audio/media/7", "Argon", false), ledger.deviceSound(ns, alarm))
        ledger.markDeviceSoundMissing(ns, alarm, true)
        assertEquals(listOf(true), ledger.deviceSounds(ns).map { it.missing })
        assertTrue(ledger.setDeviceSound(ns, alarm, "content://media/internal/audio/media/8", "Neon"), "a new pick is not missing")
        assertEquals(false, ledger.deviceSound(ns, alarm)!!.missing)
        assertTrue(ledger.setDeviceSound(ns, alarm, null, "ignored"))
        assertNull(ledger.deviceSound(ns, alarm))
        assertFalse(ledger.writePending(ns, alarm), "nothing for the server")
    }

    // ---------------- joining a group alarm (FR-008 opt-in) ----------------

    private val joiningAlarm = "5c9e6679-7425-40de-944b-e07fc1f90ae5"
    private fun joinRows(a: String = joiningAlarm) = db.syncQueries.selectOpenWrites(ns, "p:$a").executeAsList()
    private fun notJoined(revision: Long = 0) = Participation(joiningAlarm, user, false, revision, null)

    /** PRD rev 11: a sound chosen with the join goes with it; without one the join leaves the server's as it is. */
    @Test fun aJoinCarriesTheSoundChosenWithIt() {
        assertTrue(ledger.writeJoin(ns, joiningAlarm, user, "join-key-s", t0, JoinWish(sound = "larmu_dawn_birds")))
        assertEquals("larmu_dawn_birds", write(joinRows().single()).participation!!.sound)
        assertEquals("larmu_dawn_birds", ledger.wantedSound(ns, joiningAlarm, user))
        assertTrue(ledger.writeJoin(ns, "6c9e6679-7425-40de-944b-e07fc1f90ae6", user, "join-key-t", t0))
        assertNull(write(joinRows("6c9e6679-7425-40de-944b-e07fc1f90ae6").single()).participation!!.sound)
    }

    /**
     * Joining goes to the server as a participation write with the remote consents off, on the revision known (0: no row yet);
     * nothing is confirmed here until its answer, so the alarm does not ring before the server took it.
     */
    @Test fun joiningIsAWriteConfirmedByItsAnswer() {
        assertTrue(ledger.writeJoin(ns, joiningAlarm, user, "join-key-1", t0))
        val sent = write(joinRows().single()).participation!!
        assertEquals(Triple(true, 0L, false), Triple(sent.optedIn, sent.baseRevision, sent.allowRemoteDismiss || sent.allowRemoteSnooze))
        assertEquals(true, ledger.wantedParticipating(ns, joiningAlarm))
        assertNull(ledger.loadConsent(ns, joiningAlarm, user), "nothing confirmed yet")
        assertTrue(ledger.completeParticipationWrite(ns, joinRows().single().id, notJoined(1).copy(optedIn = true)))
        assertEquals(true, ledger.loadConsent(ns, joiningAlarm, user)!!.confirmed.optedIn)
        assertNull(ledger.wantedParticipating(ns, joiningAlarm))
        assertFalse(ledger.writePending(ns, joiningAlarm))
    }

    /** Turned off while the join is on its way: that waits behind it and goes on its answer; on again, nothing more goes. */
    @Test fun aJoinTurnedOffOnItsWayFollowsItsAnswer() {
        ledger.writeJoin(ns, joiningAlarm, user, "join-key-1", t0)
        val first = joinRows().single()
        assertTrue(ledger.writeJoinWithdrawn(ns, joiningAlarm, user, "join-key-2", t0))
        assertEquals(false, ledger.wantedParticipating(ns, joiningAlarm))
        assertEquals(listOf(first.id), ledger.due(ns, t0 + 1.hours).map { it.id }, "what is on its way is not changed; the off waits")
        assertTrue(ledger.completeParticipationWrite(ns, first.id, notJoined(1).copy(optedIn = true)))
        val off = ledger.due(ns, t0 + 1.hours).single()
        assertEquals(false to 1L, write(off).participation!!.let { it.optedIn to it.baseRevision }, "on the revision just taken")
        ledger.completeParticipationWrite(ns, off.id, notJoined(2))
        // On, off, on before the first answer: its answer is what is wanted.
        ledger.writeJoin(ns, joiningAlarm, user, "join-key-3", t0)
        val again = joinRows().single()
        ledger.writeJoinWithdrawn(ns, joiningAlarm, user, "join-key-4", t0)
        ledger.writeJoin(ns, joiningAlarm, user, "join-key-5", t0)
        assertTrue(ledger.completeParticipationWrite(ns, again.id, notJoined(3).copy(optedIn = true)))
        assertFalse(ledger.writePending(ns, joiningAlarm))
    }

    /** A leave or a revoke may move the revision: a join waits for them (the leave may already be on its way) and then goes. */
    @Test fun aJoinWaitsForAnOpenLeaveOrRevoke() {
        val joined = notJoined(4).copy(optedIn = true)
        ledger.saveConsent(ns, LocalConsent(joined))
        ledger.queueOptOut(ns, joined, "optout-key-1", t0)
        ledger.writeJoin(ns, joiningAlarm, user, "join-key-1", t0)
        assertEquals(listOf("OPT_OUT"), ledger.due(ns, t0 + 1.hours).map { it.kind }, "the join is held")
        val leave = ledger.due(ns, t0 + 1.hours).single()
        ledger.completeOptOut(ns, leave.id, notJoined(5))
        assertEquals(listOf("ALARM_WRITE"), ledger.due(ns, t0 + 1.hours).map { it.kind })
    }

    /** Withdrawn while a revoke was refused: that holds nothing back, so the join may be on its way and the off waits for its answer. */
    @Test fun aJoinWithdrawnBehindARefusedRevokeWaitsForItsAnswer() {
        val joined = notJoined(4).copy(optedIn = true, allowRemoteDismiss = true, dismissConsentEpoch = 1)
        ledger.saveConsent(ns, LocalConsent(joined))
        ledger.revokeConsentLocally(ns, joiningAlarm, user, setOf(app.larmu.shared.domain.ActionType.DISMISS), "revoke-key-1", t0)
        ledger.writeJoin(ns, joiningAlarm, user, "join-key-1", t0)
        assertTrue(ledger.writeJoinWithdrawn(ns, joiningAlarm, user, "join-key-2", t0))
        assertTrue(joinRows().isEmpty(), "held behind the revoke: never sent, it just ends")
        ledger.fail(ledger.due(ns, t0 + 1.hours).single().id, 422, "REFUSED", t0)
        ledger.writeJoin(ns, joiningAlarm, user, "join-key-3", t0)
        assertTrue(ledger.writeJoinWithdrawn(ns, joiningAlarm, user, "join-key-4", t0))
        assertEquals(2, joinRows().size, "the off waits behind it")
    }

    /** Gemini review 3: what waited says more than joining and the length: the consents and scopes it chose still go. */
    @Test fun whatWaitedGoesWhenItDiffersInAnyField() {
        ledger.writeJoin(ns, joiningAlarm, user, "join-key-1", t0)
        val first = joinRows().single()
        ledger.writeJoin(ns, joiningAlarm, user, "join-key-2", t0, JoinWish(allowRemoteDismiss = true, dismissScope = app.larmu.shared.domain.ActionScope.CONSENTED_GROUP))
        assertTrue(ledger.completeParticipationWrite(ns, first.id, notJoined(1).copy(optedIn = true)))
        val next = write(joinRows().single()).participation!!
        assertEquals(Triple(1L, true, app.larmu.shared.domain.ActionScope.CONSENTED_GROUP), Triple(next.baseRevision, next.allowRemoteDismiss, next.dismissScope))
        assertTrue(next.consentConfirmed, "the two-step sheet's yes goes with it")
        assertTrue(ledger.completeParticipationWrite(ns, joinRows().single().id,
            notJoined(2).copy(optedIn = true, allowRemoteDismiss = true, dismissScope = app.larmu.shared.domain.ActionScope.CONSENTED_GROUP, dismissConsentEpoch = 1)))
        // The answer already says what waited: nothing more goes.
        ledger.writeJoin(ns, "8c9e6679-7425-40de-944b-e07fc1f90ae8", user, "join-key-3", t0)
        val other = joinRows("8c9e6679-7425-40de-944b-e07fc1f90ae8").single()
        ledger.writeJoin(ns, "8c9e6679-7425-40de-944b-e07fc1f90ae8", user, "join-key-4", t0)
        assertTrue(ledger.completeParticipationWrite(ns, other.id, Participation("8c9e6679-7425-40de-944b-e07fc1f90ae8", user, true, 1, null)))
        assertFalse(ledger.writePending(ns, "8c9e6679-7425-40de-944b-e07fc1f90ae8"))
    }

    /**
     * A 409 on a join (the leave's answer, the web's change: the revision moved): it changes only whether I take part, so it goes
     * again on the server's value, the rest as the server has it. Already joined there: done. No value in the answer: it ends.
     */
    @Test fun aJoinThatMetAConflictGoesAgainOnTheServersValue() {
        ledger.writeJoin(ns, joiningAlarm, user, "join-key-1", t0)
        val row = joinRows().single()
        val server = notJoined(7).copy(snoozeMinutes = 10)
        assertTrue(ledger.refuseAlarmWrite(ns, row.id, DraftPolicy.Outcome.Conflict, null, server, t0))
        val again = joinRows().single()
        assertEquals("join-key-1:r7", again.idempotency_key)
        assertEquals(Triple(true, 7L, 10), write(again).participation!!.let { Triple(it.optedIn, it.baseRevision, it.snoozeMinutes) })
        assertEquals(7L, ledger.loadConsent(ns, joiningAlarm, user)!!.confirmed.revision, "the server's value is taken")
        assertTrue(ledger.refuseAlarmWrite(ns, again.id, DraftPolicy.Outcome.Conflict, null, server.copy(revision = 8, optedIn = true), t0))
        assertFalse(ledger.writePending(ns, joiningAlarm), "joined there already")
        assertEquals(true, ledger.loadConsent(ns, joiningAlarm, user)!!.confirmed.optedIn)
        ledger.writeJoin(ns, "8c9e6679-7425-40de-944b-e07fc1f90ae8", user, "join-key-2", t0)
        val other = joinRows("8c9e6679-7425-40de-944b-e07fc1f90ae8").single()
        assertTrue(ledger.refuseAlarmWrite(ns, other.id, DraftPolicy.Outcome.Rejected("NOT_FOUND"), null, null, t0))
        assertTrue(joinRows("8c9e6679-7425-40de-944b-e07fc1f90ae8").isEmpty(), "refused otherwise: it ends")
    }

    @Test fun anAlarmTheAccountNoLongerSeesEndsItsWrites() {
        ledger.writePersonal(ns, edited(LocalTime(8, 0)), "write-key-1", t0)
        val id = openRow()!!.id
        ledger.forgetAlarm(ns, alarm)
        assertEquals("DEAD" to "ALARM_GONE", db.syncQueries.selectOutboxById(id).executeAsOne().let { it.status to it.last_error })
    }

    // ---------------- group schedule drafts ----------------

    private val group = "99999999-9999-4999-8999-999999999999"
    private val study = AlarmDefinition("5c9e6679-7425-40de-944b-e07fc1f90ae5", AlarmScope.GROUP, null, group, "Study", 7, ScheduleVersion(1, Instant.parse("2026-10-01T00:00:00Z"), seven))
    private fun groupDraft(content: DraftContent, key: String, confirmed: AlarmDefinition? = study, id: String = study.id) =
        DraftPolicy.start(id, confirmed, content, key, t0, scope = AlarmScope.GROUP, groupId = group)
    private fun groupRow(id: String = study.id) = db.syncQueries.selectOpenWrite(ns, id).executeAsOneOrNull()

    /** FR-015: a group's change is a draft only — never applied here — and goes as a write on its base; its answer ends it. */
    @Test fun aGroupDraftGoesOnItsBaseAndIsNeverAppliedHere() {
        ledger.applyAlarmUpsert(ns, "e-study", study)
        assertTrue(ledger.queueGroupDraft(ns, groupDraft(DraftContent("Study", seven.copy(localTime = LocalTime(6, 0))), "draft-key-1"), t0))
        assertEquals(LocalTime(7, 0), ledger.loadRecord(ns, study.id)!!.definition!!.schedule.rule.localTime, "the confirmed schedule keeps ringing")
        val sent = write(groupRow()!!)
        assertEquals(AlarmWrite.Op.UPDATE to 7L, sent.op to sent.baseRevision)
        assertTrue(ledger.completeAlarmWrite(ns, groupRow()!!.id, study.copy(revision = 8, schedule = ScheduleVersion(2, t0, seven.copy(localTime = LocalTime(6, 0)))), t0))
        assertNull(ledger.draft(ns, study.id), "taken: the draft goes")
        assertEquals(LocalTime(6, 0), ledger.loadRecord(ns, study.id)!!.definition!!.schedule.rule.localTime)
    }

    // ---------------- s1-verification 3.1: what this device saved is reported at once ----------------

    /** The `POST /sync/acks` rows queued: key and body. */
    private fun reports() = ledger.due(ns, t0 + 1.hours).filter { it.kind == "ACK" }.map { it.idempotency_key to it.payload }
    private fun says(id: String, revision: Long) = """"alarms":[{"alarmId":"$id","appliedRevision":"$revision"}]"""

    /** The server does not push a change to the device that made it: the answer's revision is reported with its row, once. */
    @Test fun aWritesAnswerIsReportedAtOnceAndOnce() {
        ledger.writePersonal(ns, edited(LocalTime(8, 0)), "write-key-1", t0)
        val row = openRow()!!
        assertTrue(reports().isEmpty(), "nothing before the answer")
        assertTrue(ledger.completeAlarmWrite(ns, row.id, eightAt(4), t0))
        val (key, body) = reports().single()
        assertEquals("applied:saved:write-key-1", key)
        assertTrue(body.contains(says(alarm, 4)), body)
        assertFalse(ledger.completeAlarmWrite(ns, row.id, eightAt(4), t0), "a repeat")
        assertEquals(1, reports().size, "reported once")
    }

    /** A newer revision taken meanwhile (the sync): the answer is not what this device holds — not reported (that one is ACKed). */
    @Test fun anAnswerANewerRevisionCameBeforeIsNotReported() {
        ledger.writePersonal(ns, edited(LocalTime(8, 0)), "write-key-1", t0)
        val row = openRow()!!
        assertEquals(app.larmu.shared.domain.Outcome.APPLIED, ledger.applyAlarmUpsert(ns, "e-6", confirmed.copy(revision = 6, title = "Gym (web)")))
        assertTrue(ledger.completeAlarmWrite(ns, row.id, eightAt(4), t0))
        assertEquals(6, ledger.loadRecord(ns, alarm)!!.revision, "the newer one stays")
        assertTrue(reports().isEmpty())
    }

    /** A deletion's answer: gone here already (under the revision it was deleted on), the tombstone's revision is reported. */
    @Test fun aDeletionsAnswerReportsTheTombstone() {
        ledger.writePersonal(ns, confirmed.copy(revision = 4, deletedAt = t0), "write-key-1", t0)
        assertTrue(ledger.completeAlarmWrite(ns, openRow()!!.id, confirmed.copy(revision = 4, deletedAt = t0), t0))
        assertTrue(reports().single().second.contains(says(alarm, 4)))
    }

    /** FR-015: a group's draft is applied here only with its answer — and reported then. */
    @Test fun aGroupDraftsAnswerIsReported() {
        ledger.applyAlarmUpsert(ns, "e-study", study)
        ledger.queueGroupDraft(ns, groupDraft(DraftContent("Study", seven.copy(localTime = LocalTime(6, 0))), "draft-key-1"), t0)
        assertTrue(ledger.completeAlarmWrite(ns, groupRow()!!.id, study.copy(revision = 8, schedule = ScheduleVersion(2, t0, seven.copy(localTime = LocalTime(6, 0)))), t0))
        assertEquals(listOf("applied:saved:draft-key-1"), reports().map { it.first })
        assertTrue(reports().single().second.contains(says(study.id, 8)))
    }

    /** Not held here (stale, gone, never taken): nothing is reported; held, once per key. */
    @Test fun onlyWhatIsHeldHereIsReported() {
        assertFalse(ledger.queueSavedReport(ns, alarm, 2, deleted = false, "k-stale", t0), "older than held")
        assertFalse(ledger.queueSavedReport(ns, alarm, 4, deleted = false, "k-ahead", t0), "not taken here")
        assertFalse(ledger.queueSavedReport(ns, alarm, 4, deleted = true, "k-not-gone", t0), "not gone here")
        assertFalse(ledger.queueSavedReport(ns, study.id, 1, deleted = false, "k-unknown", t0), "not here at all")
        assertTrue(ledger.queueSavedReport(ns, alarm, 3, deleted = false, "k-held", t0))
        assertFalse(ledger.queueSavedReport(ns, alarm, 3, deleted = false, "k-held", t0), "once per key")
        ledger.applyAlarmDelete(ns, "e-gone", alarm, 5, t0)
        assertFalse(ledger.queueSavedReport(ns, alarm, 3, deleted = false, "k-after", t0), "gone since")
        assertEquals(listOf("applied:saved:k-held"), reports().map { it.first })
    }

    /** A new group alarm's draft is under a placeholder; edited again on its way, that goes next under the server's ID. */
    @Test fun aNewGroupAlarmsDraftEditedOnItsWayGoesNextUnderItsId() {
        val placeholder = "6c9e6679-7425-40de-944b-e07fc1f90ae6"
        val first = groupDraft(DraftContent("Run", seven), "draft-key-1", confirmed = null, id = placeholder)
        ledger.queueGroupDraft(ns, first, t0)
        val row = groupRow(placeholder)!!
        assertEquals(AlarmWrite.Op.CREATE to group, write(row).op to write(row).groupId)
        ledger.fail(row.id, null, "offline", t0)
        ledger.queueGroupDraft(ns, DraftPolicy.reedit(first, DraftContent("Run early", seven), "draft-key-2", t0), t0)
        val created = AlarmDefinition("7c9e6679-7425-40de-944b-e07fc1f90aa7", AlarmScope.GROUP, null, group, "Run", 1, ScheduleVersion(1, t0, seven))
        assertTrue(ledger.completeAlarmWrite(ns, row.id, created, t0))
        assertNull(ledger.draft(ns, placeholder))
        val next = ledger.draft(ns, created.id)!!
        assertEquals(1L to "Run early", next.baseRevision to next.draft.title)
        assertEquals(AlarmWrite.Op.UPDATE, write(groupRow(created.id)!!).op)
    }

    @Test fun aRefusedGroupDraftIsKeptWithItsReasonAndSentAgainWhenTheRoleIsBack() {
        ledger.applyAlarmUpsert(ns, "e-study", study)
        ledger.queueGroupDraft(ns, groupDraft(DraftContent("Study 2", seven), "draft-key-1"), t0)
        assertTrue(ledger.refuseAlarmWrite(ns, groupRow()!!.id, DraftPolicy.Outcome.Rejected("ROLE_REQUIRED"), null, null, t0))
        assertEquals(DraftPolicy.Status.REJECTED to "ROLE_REQUIRED", ledger.draft(ns, study.id)!!.let { it.status to it.rejectCode })
        assertEquals("Study 2", ledger.draft(ns, study.id)!!.draft.title)
        assertNull(groupRow())
        assertEquals(1, ledger.retryRefusedDrafts(ns, group, t0))
        assertEquals(DraftPolicy.Status.PENDING, ledger.draft(ns, study.id)!!.status)
        assertEquals("draft-key-1", groupRow()!!.idempotency_key, "sent again unchanged, on its key")
        assertEquals(0, ledger.retryRefusedDrafts(ns, "another-group", t0))
    }

    /**
     * Low 4: a draft edited again while its write was on its way, both refused for the role: the role back, only the edited
     * content goes — not the first one on its old key and then the edit (two revisions, the members ringing the old one).
     */
    @Test fun aRefusedDraftEditedOnItsWayGoesAsEditedWhenTheRoleIsBack() {
        ledger.applyAlarmUpsert(ns, "e-study", study)
        val first = groupDraft(DraftContent("Study 2", seven), "draft-key-1")
        ledger.queueGroupDraft(ns, first, t0)
        val onItsWay = groupRow()!!
        ledger.fail(onItsWay.id, null, "offline", t0) // tried once already
        ledger.queueGroupDraft(ns, DraftPolicy.reedit(first, DraftContent("Study 3", seven), "draft-key-2", t0), t0)
        assertTrue(ledger.refuseAlarmWrite(ns, onItsWay.id, DraftPolicy.Outcome.Rejected("ROLE_REQUIRED"), null, null, t0))
        assertEquals("Study 3", ledger.draft(ns, study.id)!!.draft.title)
        assertEquals(1, ledger.retryRefusedDrafts(ns, group, t0))
        val sent = ledger.due(ns, t0 + 1.hours).filter { it.kind == "ALARM_WRITE" }
        assertEquals(listOf("Study 3" to 7L), sent.map { write(it).content!!.title to write(it).baseRevision }, "only the edited content, on its base")
        assertTrue(sent.single().idempotency_key != "draft-key-1", "not on the key the first content went with")
    }

    @Test fun aDraftThrownAwayEndsItsWriteAndAConflictIsKeptToCompare() {
        ledger.applyAlarmUpsert(ns, "e-study", study)
        ledger.queueGroupDraft(ns, groupDraft(DraftContent("Study 2", seven), "draft-key-1"), t0)
        assertTrue(ledger.dropDraft(ns, study.id))
        assertNull(groupRow())
        assertFalse(ledger.dropDraft(ns, study.id))
        val latest = study.copy(revision = 9, title = "Study (Admin)")
        val conflict = groupDraft(DraftContent("Study 3", seven), "draft-key-2").copy(status = DraftPolicy.Status.REJECTED, rejectCode = "REVISION_CONFLICT")
        ledger.keepConflict(ns, conflict, latest)
        assertEquals(setOf(study.id), ledger.conflicted(ns))
        assertEquals("Study (Admin)", ledger.loadRecord(ns, study.id)!!.definition!!.title, "the latest, meanwhile")
    }

    // ---------------- this device's binding ----------------

    /** v12: a binding from the server is taken only when newer; this device's own goes on the revision known, its answer the next one. */
    @Test fun thisDevicesBindingKeepsTheServersRevision() {
        assertNull(ledger.bindingRevision(ns, alarm))
        assertTrue(ledger.takeBindingRevision(ns, alarm, 3, t0))
        assertFalse(ledger.takeBindingRevision(ns, alarm, 2, t0), "an older one changes nothing")
        assertFalse(ledger.takeBindingRevision(ns, alarm, 3, t0))
        ledger.saveDeviceSetting(ns, DeviceAlarmSetting(alarm, RingingModeSetting.VIBRATE_ONLY, false), t0)
        assertEquals(3, ledger.bindingRevision(ns, alarm), "saving how it rings keeps the revision")
        assertTrue(ledger.writeBinding(ns, alarm, "device-1", false, "binding-key-1", t0))
        val row = ledger.due(ns, t0 + 1.hours).single()
        val sent = write(row)
        assertEquals(AlarmWrite.Op.BINDING, sent.op)
        assertEquals(Triple(3L, "device-1", false), Triple(sent.baseRevision, sent.deviceId, sent.enabled))
        assertTrue(ledger.writePending(ns, alarm))
        assertTrue(ledger.completeBindingWrite(ns, row.id, 4, t0))
        assertEquals(4, ledger.bindingRevision(ns, alarm))
        assertFalse(ledger.writePending(ns, alarm))
    }

    /**
     * Major 1b: an install from before v12 knew no binding revision (base 0) and the server has one: the 409's current revision
     * is taken and the switch — as it is now — goes again on it; a 409 that says nothing newer ends it.
     */
    @Test fun aBindingConflictGoesAgainOnTheServersRevision() {
        assertNull(ledger.bindingRevision(ns, alarm))
        ledger.writeBinding(ns, alarm, "device-1", false, "binding-key-1", t0)
        val row = ledger.due(ns, t0 + 1.hours).single()
        assertEquals(0L, write(row).baseRevision)
        ledger.writeBinding(ns, alarm, "device-1", true, "binding-key-2", t0) // switched again meanwhile
        assertTrue(ledger.refuseAlarmWrite(ns, row.id, DraftPolicy.Outcome.Conflict, null, null, t0, currentRevision = 3))
        assertEquals(3, ledger.bindingRevision(ns, alarm))
        val again = ledger.due(ns, t0 + 1.hours).single()
        assertEquals(Triple(3L, true, "binding-key-1:r3"), Triple(write(again).baseRevision, write(again).enabled, again.idempotency_key))
        assertTrue(ledger.refuseAlarmWrite(ns, again.id, DraftPolicy.Outcome.Conflict, null, null, t0, currentRevision = 3))
        assertFalse(ledger.writePending(ns, alarm), "nothing newer to go on: it ends")
    }

    /**
     * Low B-L1: the server was restored and has no binding any more (0) — a binding on its way on the old revision meets a 409 with
     * the lower one: taken as it is, and the switch goes again on it.
     */
    @Test fun aBindingConflictAfterARestoreGoesOnTheLowerRevision() {
        ledger.takeBindingRevision(ns, alarm, 5, t0)
        ledger.writeBinding(ns, alarm, "device-1", false, "binding-key-1", t0)
        val row = ledger.due(ns, t0 + 1.hours).single()
        assertTrue(ledger.refuseAlarmWrite(ns, row.id, DraftPolicy.Outcome.Conflict, null, null, t0, currentRevision = 0))
        assertEquals(0L, ledger.bindingRevision(ns, alarm))
        val again = ledger.due(ns, t0 + 1.hours).single()
        assertEquals(0L to false, write(again).baseRevision to write(again).enabled)
    }

    /** Low B-L2: refused for good (422 PARTICIPATION_REQUIRED — not joined —, 403): the switch goes back to what it was before. */
    @Test fun aRefusedBindingPutsTheSwitchBack() {
        ledger.saveDeviceSetting(ns, DeviceAlarmSetting(alarm, RingingModeSetting.VIBRATE_ONLY, true), t0) // switched on here; it was off
        ledger.writeBinding(ns, alarm, "device-1", true, "binding-key-1", t0, wasEnabled = false)
        val row = ledger.due(ns, t0 + 1.hours).single()
        ledger.writeBinding(ns, alarm, "device-1", true, "binding-key-2", t0, wasEnabled = true) // again, waiting behind it
        assertTrue(ledger.refuseAlarmWrite(ns, row.id, DraftPolicy.Outcome.Rejected("PARTICIPATION_REQUIRED"), null, null, t0, status = 422))
        assertEquals(DeviceAlarmSetting(alarm, RingingModeSetting.VIBRATE_ONLY, false), ledger.deviceSetting(ns, alarm), "off, as before the first change")
        assertFalse(ledger.writePending(ns, alarm))
    }

    /** After the server's restore its binding revision is taken whatever it is (it went back with the backup). */
    @Test fun aRestoredBindingRevisionIsTakenEvenWhenLower() {
        ledger.takeBindingRevision(ns, alarm, 5, t0)
        assertFalse(ledger.takeBindingRevision(ns, alarm, 2, t0))
        assertTrue(ledger.takeBindingRevision(ns, alarm, 2, t0, restored = true))
        assertEquals(2, ledger.bindingRevision(ns, alarm))
        assertTrue(ledger.takeBindingRevision(ns, alarm, 3, t0), "from there the next one is newer")
    }

    /**
     * Major 1a: switched again while its binding is on its way — the second goes on the first's answer (not a 409 on the same
     * base that would leave the server with the first); switched back to what is on its way, nothing more goes.
     */
    @Test fun aSwitchToggledWhileItsBindingIsOnItsWayGoesOnTheAnswer() {
        ledger.takeBindingRevision(ns, alarm, 3, t0)
        ledger.writeBinding(ns, alarm, "device-1", false, "binding-key-1", t0)
        val first = ledger.due(ns, t0 + 1.hours).single()
        ledger.writeBinding(ns, alarm, "device-1", true, "binding-key-2", t0)
        assertEquals(listOf("binding-key-1" to false), ledger.due(ns, t0 + 1.hours).map { it.idempotency_key to write(it).enabled })
        assertTrue(ledger.completeBindingWrite(ns, first.id, 4, t0))
        val second = ledger.due(ns, t0 + 1.hours).single()
        assertEquals(4L to true, write(second).baseRevision to write(second).enabled)
        assertTrue(ledger.completeBindingWrite(ns, second.id, 5, t0))
        assertEquals(5, ledger.bindingRevision(ns, alarm))
        ledger.writeBinding(ns, alarm, "device-1", false, "binding-key-3", t0)
        val third = ledger.due(ns, t0 + 1.hours).single()
        ledger.writeBinding(ns, alarm, "device-1", true, "binding-key-4", t0)
        ledger.writeBinding(ns, alarm, "device-1", false, "binding-key-5", t0)
        assertTrue(ledger.completeBindingWrite(ns, third.id, 6, t0))
        assertTrue(ledger.due(ns, t0 + 1.hours).isEmpty(), "off, as on its way")
        assertFalse(ledger.writePending(ns, alarm))
    }
}
