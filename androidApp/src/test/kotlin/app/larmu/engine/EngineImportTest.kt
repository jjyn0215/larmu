package app.larmu.engine

import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.LocalConsent
import app.larmu.shared.domain.MemberStatus
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.domain.Outcome
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.WeekdaySet
import app.larmu.shared.protocol.AlarmWrite
import app.larmu.shared.protocol.ImportRequest
import app.larmu.shared.protocol.ProtocolJson
import app.larmu.sync.AccountChange
import app.larmu.sync.ServerAlarm
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * I3-5 (FR-003): this install's alarms moved to the account. `POST /imports` keeps the local ID when it is free, so the alarm
 * moves as it is — its occurrence IDs, reservations, a ring in progress and its history — and one namespace holds it, never
 * both. Until the server answered it rings here as before; what changed here meanwhile goes as a write. Under another ID the
 * local copy goes the usual way; the sync arriving first moves it the same.
 */
class EngineImportTest {
    private val seoul = TimeZone.of("Asia/Seoul")
    private fun kst(text: String): Instant = LocalDateTime.parse(text).toInstant(seoul)
    private val rig = EngineRig(kst("2026-10-20T06:00"))
    private val user = "00000000-0000-4000-8000-0000000000aa"
    private val device = "00000000-0000-4000-8000-0000000000d1"
    private val ns = EngineCore.accountNs(user)
    private val daily = ScheduleRule(LocalTime(7, 0), WeekdaySet.EVERY_DAY, "Asia/Seoul", LocalDate(2026, 10, 20))

    @AfterTest fun close() = rig.close()

    private fun signedIn() = assertTrue(rig.core.signIn(user, "android-1", 1, device))
    private fun local() = rig.session().ns
    private fun importRow() = rig.ledger.due(ns, rig.clock.now + kotlin.time.Duration.parse("1h")).single { it.kind == "IMPORT" }
    private fun imported(row: app.larmu.storage.Outbox) = ProtocolJson.tolerant.decodeFromString(ImportRequest.serializer(), row.payload)
    private fun occ(alarm: String, local: String) = OccurrenceId.of(alarm, 1, kst(local))
    private fun writes() = rig.ledger.due(ns, rig.clock.now + kotlin.time.Duration.parse("1h")).filter { it.kind == "ALARM_WRITE" }
        .map { ProtocolJson.tolerant.decodeFromString(AlarmWrite.serializer(), it.payload) }

    @Test fun theImportKeepsTheAlarmAsItIsInTheAccountsNamespace() {
        val wake = rig.core.createLocalAlarm(EngineCore.NewAlarm("Wake", daily))!!
        signedIn()
        val armed = rig.os.armed.keys.toSet()
        assertEquals(1, rig.core.moveToAccount(setOf(wake)))
        assertEquals(0, rig.core.moveToAccount(setOf(wake)), "already on its way")
        assertTrue(rig.core.alarmSummaries()!!.single().waiting, "저장 대기 until the server took it")
        assertEquals(local(), rig.ledger.sessions().first { it.account_id == null }.owner_ns)
        assertTrue(rig.ledger.loadRecord(local(), wake) != null, "still this install's: it rings here as before")
        // The ring of today goes on while it moves.
        rig.advance(kst("2026-10-20T07:00") - rig.clock.now)
        val today = occ(wake, "2026-10-20T07:00")
        rig.os.armed.remove(today); rig.core.onTrigger(today, TriggerKind.PLANNED)
        assertTrue(rig.ringing.active.containsKey(today))
        val rowId = importRow().id
        assertTrue(rig.core.importAnswered(user, rowId, listOf(wake to (wake to 1L))))
        assertNull(rig.ledger.loadRecord(local(), wake), "nothing of it left in this install's namespace")
        assertTrue(rig.ledger.occurrences(local(), wake).isEmpty())
        assertEquals(user to 1L, rig.ledger.loadRecord(ns, wake)!!.let { it.definition!!.ownerUserId to it.revision })
        assertTrue(rig.ringing.active.containsKey(today), "the ring in progress is not interrupted")
        assertTrue(armed.minus(today).all { it in rig.os.armed.keys }, "the same reservations (the same IDs)")
        assertEquals(1, rig.core.alarmSummaries()!!.size, "one alarm, not two")
        assertFalse(rig.core.alarmSummaries()!!.single().waiting)
        // From now on it is the account's: what is done to its ring goes with the account's session.
        assertIs<ActionResult.Applied>(rig.core.localAction(today, ActionType.DISMISS))
        assertEquals(1, rig.ledger.outboxCount(ns, "PENDING"))
        assertFalse(rig.core.importAnswered(user, rowId, listOf(wake to (wake to 1L))), "once")
    }

    /** PRD rev 11: the snooze length and sound chosen before sign-in go with the import; one changed after it was sent follows as a write. */
    @Test fun theSnoozeAndSoundChosenBeforeSignInGoWithTheImport() {
        val wake = rig.core.createLocalAlarm(EngineCore.NewAlarm("Wake", daily, snoozeMinutes = 10, sound = "larmu_blackbird"))!!
        val gym = rig.core.createLocalAlarm(EngineCore.NewAlarm("Gym", daily.copy(localTime = LocalTime(8, 0)), sound = "larmu_dawn_birds"))!!
        signedIn()
        rig.core.moveToAccount(setOf(wake, gym))
        val row = importRow()
        val items = imported(row).alarms.associateBy { it.localAlarmId }
        assertEquals(10 to "larmu_blackbird", items.getValue(wake).let { it.snoozeMinutes to it.sound })
        assertEquals(5 to "larmu_dawn_birds", items.getValue(gym).let { it.snoozeMinutes to it.sound })
        assertEquals(gym, rig.core.saveLocalAlarm(gym, EngineCore.NewAlarm("Gym", daily.copy(localTime = LocalTime(8, 0)), sound = "larmu_steel_drum")))
        assertTrue(rig.core.importAnswered(user, row.id, listOf(wake to (wake to 1L), gym to (gym to 1L))))
        assertNull(rig.ledger.wantedParticipation(ns, wake), "unchanged since: the import carried it")
        val follow = rig.ledger.wantedParticipation(ns, gym)!!
        assertEquals(Triple(1L, 5, "larmu_steel_drum"), Triple(follow.baseRevision, follow.snoozeMinutes, follow.sound), "on the import's revision")
    }

    /**
     * Review 2026-12-02: the server's participation reached here before the import's answer (changed on the web meanwhile, 15
     * minutes): the move keeps it and queues the choices made here against it — nothing after puts the server's values over them.
     */
    @Test fun theServersCopyHereFirstKeepsTheChoicesMadeBeforeSignIn() {
        val wake = rig.core.createLocalAlarm(EngineCore.NewAlarm("Wake", daily, snoozeMinutes = 10, sound = "larmu_blackbird"))!!
        signedIn()
        rig.core.moveToAccount(setOf(wake))
        val row = importRow()
        assertEquals(wake, rig.core.saveLocalAlarm(wake, EngineCore.NewAlarm("Wake", daily, snoozeMinutes = 10, sound = "larmu_steel_drum")))
        rig.ledger.saveConsent(ns, LocalConsent(Participation(wake, user, true, 2, null, 15, sound = "larmu_blackbird")))
        assertTrue(rig.core.importAnswered(user, row.id, listOf(wake to (wake to 1L))))
        assertEquals(10 to "larmu_steel_drum", rig.ledger.wantedSnoozeMinutes(ns, wake, user) to rig.ledger.wantedSound(ns, wake, user), "mine, not the server's")
        assertEquals(listOf(2L), writes().map { it.baseRevision }, "one write, on the server's copy")
    }

    /**
     * Review 2026-12-02: the sync brought the account's alarm before the import's answer (DUPLICATE: moved at the import's
     * revision); the snooze length and sound changed here since the import was sent still go, as a write on the import's revision.
     */
    @Test fun theSyncArrivingFirstTakesTheSnoozeAndSoundChangedMeanwhile() {
        val wake = rig.core.createLocalAlarm(EngineCore.NewAlarm("Wake", daily, snoozeMinutes = 10))!!
        signedIn()
        rig.core.moveToAccount(setOf(wake))
        assertEquals(wake, rig.core.saveLocalAlarm(wake, EngineCore.NewAlarm("Wake", daily, snoozeMinutes = 15, sound = "larmu_steel_drum")))
        val server = AlarmDefinition(wake, AlarmScope.PERSONAL, user, null, "Wake", 1, ScheduleVersion(1, kst("2026-10-20T06:00"), daily))
        assertEquals(Outcome.DUPLICATE, rig.core.applyAccountChange(user, "11111111-1111-4111-8111-000000000504", AccountChange.AlarmUpserted(ServerAlarm(server))))
        val follow = rig.ledger.wantedParticipation(ns, wake)!!
        assertEquals(Triple(1L, 15, "larmu_steel_drum"), Triple(follow.baseRevision, follow.snoozeMinutes, follow.sound))
        assertTrue(rig.core.importAnswered(user, importRow().id, listOf(wake to (wake to 1L))), "the late answer changes nothing")
        assertEquals(1, writes().size)
    }

    @Test fun whatChangedHereMeanwhileGoesAsAWrite() {
        val wake = rig.core.createLocalAlarm(EngineCore.NewAlarm("Wake", daily))!!
        val gym = rig.core.createLocalAlarm(EngineCore.NewAlarm("Gym", daily.copy(localTime = LocalTime(8, 0))))!!
        signedIn()
        rig.core.moveToAccount(setOf(wake, gym))
        val row = importRow()
        assertEquals(setOf(wake, gym), imported(row).alarms.map { it.localAlarmId }.toSet())
        assertTrue(rig.core.editLocalAlarm(wake, "Wake", daily.copy(localTime = LocalTime(6, 30))))
        assertTrue(rig.core.deleteLocalAlarm(gym))
        assertTrue(rig.core.importAnswered(user, row.id, listOf(wake to (wake to 1L), gym to (gym to 1L))))
        val sent = writes().associateBy { it.alarmId }
        assertEquals(AlarmWrite.Op.UPDATE, sent.getValue(wake).op)
        assertEquals(1L to LocalTime(7, 0), sent.getValue(wake).baseRevision to sent.getValue(wake).base!!.schedule.localTime, "on the import as the server took it")
        assertEquals(LocalTime(6, 30), sent.getValue(wake).content!!.schedule.localTime)
        assertEquals(AlarmWrite.Op.DELETE, sent.getValue(gym).op, "deleted here meanwhile: deleted there too")
    }

    @Test fun underAnotherIdTheLocalCopyGoesAndTheAccountsComesWithTheSync() {
        val wake = rig.core.createLocalAlarm(EngineCore.NewAlarm("Wake", daily))!!
        signedIn()
        rig.core.moveToAccount(setOf(wake))
        val other = "8c9e6679-7425-40de-944b-e07fc1f90ae8"
        assertTrue(rig.core.importAnswered(user, importRow().id, listOf(wake to (other to 1L))))
        assertTrue(rig.ledger.loadRecord(local(), wake)!!.isTombstoned, "this install's copy deleted")
        assertTrue(rig.os.armed.values.none { it.first.alarmId == wake })
    }

    /** The sync brings the account's alarm before the import's answer (that answer was lost): it is the same one, moved — not two. */
    @Test fun theSyncArrivingFirstMovesItTheSame() {
        val wake = rig.core.createLocalAlarm(EngineCore.NewAlarm("Wake", daily))!!
        signedIn()
        rig.core.moveToAccount(setOf(wake))
        rig.core.editLocalAlarm(wake, "Wake", daily.copy(localTime = LocalTime(6, 30))) // changed here meanwhile
        val server = AlarmDefinition(wake, AlarmScope.PERSONAL, user, null, "Wake", 1, ScheduleVersion(1, kst("2026-10-20T06:00"), daily))
        assertEquals(Outcome.DUPLICATE, rig.core.applyAccountChange(user, "11111111-1111-4111-8111-000000000501", AccountChange.AlarmUpserted(ServerAlarm(server))),
            "moved at the revision the import made: held (its ACK says APPLIED)")
        assertNull(rig.ledger.loadRecord(local(), wake))
        assertEquals(1, rig.core.alarmSummaries()!!.size)
        assertEquals(LocalTime(6, 30), writes().single().content!!.schedule.localTime, "the change made here still goes")
        assertTrue(rig.core.importAnswered(user, importRow().id, listOf(wake to (wake to 1L))), "the late answer changes nothing")
        assertEquals(1, rig.core.alarmSummaries()!!.size)
    }

    /**
     * A2: the import's answer came on a retry of its key and says the revision the alarm has now (the web changed it meanwhile):
     * it moves at the import's own revision (1) — the newer one still comes with the sync, and the change made here goes on 1
     * and meets the web's as a 409 instead of overwriting it.
     */
    @Test fun anImportAnsweredWithALaterRevisionMovesAtTheImportsOwn() {
        val wake = rig.core.createLocalAlarm(EngineCore.NewAlarm("Wake", daily))!!
        signedIn()
        rig.core.moveToAccount(setOf(wake))
        rig.core.editLocalAlarm(wake, "Wake", daily.copy(localTime = LocalTime(6, 30)))
        assertTrue(rig.core.importAnswered(user, importRow().id, listOf(wake to (wake to 2L))))
        assertEquals(1L, rig.ledger.loadRecord(ns, wake)!!.revision)
        assertEquals(1L, writes().single().baseRevision, "on the import's revision")
        val web = AlarmDefinition(wake, AlarmScope.PERSONAL, user, null, "Wake (web)", 2, ScheduleVersion(2, kst("2026-10-20T06:30"), daily.copy(localTime = LocalTime(9, 0))))
        assertEquals(Outcome.APPLIED, rig.core.applyAccountChange(user, "11111111-1111-4111-8111-000000000502", AccountChange.AlarmUpserted(ServerAlarm(web))),
            "the web's change is taken, not held for one already here")
    }

    /** A2: the sync brings the account's alarm first, already changed on the web (2): the change made here goes on the import's (1). */
    @Test fun theSyncArrivingFirstWithALaterRevisionLeavesTheChangeOnTheImports() {
        val wake = rig.core.createLocalAlarm(EngineCore.NewAlarm("Wake", daily))!!
        signedIn()
        rig.core.moveToAccount(setOf(wake))
        rig.core.editLocalAlarm(wake, "Wake", daily.copy(localTime = LocalTime(6, 30)))
        val web = AlarmDefinition(wake, AlarmScope.PERSONAL, user, null, "Wake (web)", 2, ScheduleVersion(2, kst("2026-10-20T06:30"), daily.copy(localTime = LocalTime(9, 0))))
        assertEquals(Outcome.APPLIED, rig.core.applyAccountChange(user, "11111111-1111-4111-8111-000000000503", AccountChange.AlarmUpserted(ServerAlarm(web))))
        assertEquals(1L to LocalTime(6, 30), writes().single().let { it.baseRevision to it.content!!.schedule.localTime }, "it meets the web's as a 409, not over it")
        assertEquals(LocalTime(7, 0), writes().single().base!!.schedule.localTime, "the import's content its base")
    }

    /**
     * The import's answer was lost and the web deleted the alarm meanwhile — the deletion reached here first, by its event or a
     * snapshot's tombstone: the late answer finds the account's tombstone. This install's copy goes with its reservations and
     * Direct Boot marks, its ring stops (not a dismissal), and the import ends.
     */
    @Test fun anImportedAlarmDeletedOnTheWebGoesWithTheLateAnswerByItsEvent() = deletedOnTheWeb { wake ->
        assertEquals(Outcome.APPLIED, rig.core.applyAccountChange(user, "11111111-1111-4111-8111-000000000701", AccountChange.AlarmDeleted(wake, 2, kst("2026-10-20T07:01"))))
    }

    @Test fun anImportedAlarmDeletedOnTheWebGoesWithTheLateAnswerByASnapshotsTombstone() = deletedOnTheWeb { wake ->
        assertNotNull(rig.core.applySnapshot(user, app.larmu.sync.AccountSnapshot(40, rig.ledger.session(ns)!!.session_epoch, device, true, emptyList(), emptyList(),
            listOf(AccountChange.AlarmDeleted(wake, 2, kst("2026-10-20T07:01"))))))
    }

    private fun deletedOnTheWeb(delete: (String) -> Unit) {
        val wake = rig.core.createLocalAlarm(EngineCore.NewAlarm("Wake", daily))!!
        signedIn()
        rig.core.moveToAccount(setOf(wake))
        rig.advance(kst("2026-10-20T07:00") - rig.clock.now)
        val today = occ(wake, "2026-10-20T07:00")
        rig.os.armed.remove(today); rig.core.onTrigger(today, TriggerKind.PLANNED)
        assertTrue(rig.ringing.active.containsKey(today))
        delete(wake)
        val row = importRow()
        assertTrue(rig.core.importAnswered(user, row.id, listOf(wake to (wake to 1L))))
        assertTrue(rig.ledger.loadRecord(local(), wake)!!.isTombstoned, "this install's copy goes")
        assertTrue(rig.os.armed.values.none { it.first.alarmId == wake }, "and its reservations")
        assertFalse(rig.ringing.active.containsKey(today), "its ring stops")
        assertTrue(today in rig.de.load().cancelled.map { it.occurrenceId }, "the Direct Boot copy knows")
        assertNotEquals(MemberStatus.DISMISSED, rig.ledger.loadMember(local(), today, rig.session().userId)?.status(rig.clock.now), "not a dismissal")
        assertTrue(rig.ledger.importing(ns).isEmpty(), "the import ends")
        assertTrue(rig.core.alarmSummaries()!!.none { it.definition.id == wake })
        assertFalse(rig.core.importAnswered(user, row.id, listOf(wake to (wake to 1L))), "once")
    }

    /** Signed in, a new personal alarm rings here at once and moves to the account by the same import (its ID kept). */
    @Test fun aNewAlarmSignedInGoesToTheAccountByTheImport() {
        signedIn()
        val id = rig.core.saveLocalAlarm(null, EngineCore.NewAlarm("Run", daily))!!
        assertTrue(rig.os.armed.values.any { it.first.alarmId == id })
        assertEquals(listOf(id), imported(importRow()).alarms.map { it.localAlarmId })
        assertTrue(rig.core.alarmSummaries()!!.single().waiting)
    }

    /**
     * S24+ (2026-11-29, S1-d9): dismissed while this install's, moved to the account, signed out (the account's ledger goes)
     * and in again: the snapshot says when the alarm came to the account, and the occurrence before that — dismissed here, never
     * the account's — does not ring late. Tomorrow's rings as usual.
     */
    @Test fun aRingDismissedBeforeTheImportDoesNotRingAgainAfterSigningOutAndIn() {
        val wake = rig.core.createLocalAlarm(EngineCore.NewAlarm("Wake", daily))!!
        val schedule = rig.ledger.loadRecord(local(), wake)!!.definition!!.schedule
        rig.advance(kst("2026-10-20T07:00") - rig.clock.now)
        val today = occ(wake, "2026-10-20T07:00")
        rig.os.armed.remove(today); rig.core.onTrigger(today, TriggerKind.PLANNED)
        assertTrue(rig.ringing.active.containsKey(today))
        rig.advance(kotlin.time.Duration.parse("1m"))
        rig.core.localAction(today, ActionType.DISMISS)
        assertTrue(rig.ringing.active.isEmpty())
        signedIn()
        rig.core.moveToAccount(setOf(wake))
        rig.advance(kotlin.time.Duration.parse("1m"))
        val cameAt = rig.clock.now // the server took the import
        assertTrue(rig.core.importAnswered(user, importRow().id, listOf(wake to (wake to 1L))))
        rig.advance(kotlin.time.Duration.parse("1m"))
        rig.core.endAccount(ns) // signed out: the account's occurrences and states go with its namespace
        rig.advance(kotlin.time.Duration.parse("1m"))
        assertTrue(rig.core.signIn(user, "android-1", 2, device))
        val definition = AlarmDefinition(wake, AlarmScope.PERSONAL, user, null, "Wake", 1, schedule, ringableFrom = cameAt)
        rig.core.applySnapshot(user, app.larmu.sync.AccountSnapshot(60, 2, device, true, emptyList(), listOf(ServerAlarm(definition)), emptyList()))
        assertTrue(rig.ringing.active.isEmpty(), "07:00 was this install's and dismissed: no late ring")
        assertFalse(today in rig.os.armed.keys)
        assertTrue(occ(wake, "2026-10-21T07:00") in rig.os.armed.keys, "tomorrow rings")
    }

    /**
     * S1-d9 (14.14 "기록이 있으면 따른다"): 07:00 rang on the importing device and was snoozed there, reported after the import.
     * Signed in again here at 07:05, the server's own state of that occurrence is a record: the snooze is followed (07:10 rings
     * again), though the bound keeps the plan from making 07:00 anew. A dismissal recorded the same way stays closed.
     */
    @Test fun aSnoozeTheServerRecordedBeforeTheBoundIsFollowed() {
        signedIn()
        rig.advance(kst("2026-10-20T07:05") - rig.clock.now)
        val wake = "4b3f8a52-1f0c-4a8e-9a43-3c1b2d0e7a11"
        val today = occ(wake, "2026-10-20T07:00")
        val definition = AlarmDefinition(wake, AlarmScope.PERSONAL, user, null, "Wake", 1, ScheduleVersion(1, kst("2026-10-01T00:00"), daily),
            ringableFrom = kst("2026-10-20T07:02"))
        val snoozed = app.larmu.shared.domain.OwnState(app.larmu.shared.domain.OwnKind.SNOOZED, kst("2026-10-20T07:10"), 1, 0, 1, kst("2026-10-20T07:01"), "a-1")
        rig.core.applySnapshot(user, app.larmu.sync.AccountSnapshot(60, 1, device, true, emptyList(), listOf(ServerAlarm(definition, ownStates = listOf(today to snoozed))), emptyList()))
        assertEquals(kst("2026-10-20T07:10"), rig.os.at(today), "the reported snooze rings again here")
        assertEquals(MemberStatus.SNOOZED, rig.ledger.loadMember(ns, today, user)?.status(rig.clock.now))
        assertTrue(rig.ringing.active.isEmpty())

        val other = "5c4e9b63-2a1d-4b9f-8b54-4d2c3e1f8b22"
        val dismissed = app.larmu.shared.domain.OwnState(app.larmu.shared.domain.OwnKind.DISMISSED, null, 0, 0, 1, kst("2026-10-20T07:01"), "a-2")
        val closed = definition.copy(id = other)
        rig.core.applyAccountChange(user, "e-2", AccountChange.AlarmUpserted(ServerAlarm(closed, ownStates = listOf(occ(other, "2026-10-20T07:00") to dismissed))))
        assertEquals(MemberStatus.DISMISSED, rig.ledger.loadMember(ns, occ(other, "2026-10-20T07:00"), user)?.status(rig.clock.now))
        assertFalse(occ(other, "2026-10-20T07:00") in rig.os.armed.keys)
        assertTrue(occ(other, "2026-10-21T07:00") in rig.os.armed.keys)
    }

    /** S1-d9: joined a group alarm at 07:03 — its 07:00 was before I took part: no late ring here. */
    @Test fun aGroupAlarmDoesNotRingWhatCameBeforeIJoined() {
        signedIn()
        rig.advance(kst("2026-10-20T07:05") - rig.clock.now)
        val group = "99999999-9999-4999-8999-999999999999"
        val study = "8c9e6679-7425-40de-944b-e07fc1f90ae8"
        val definition = AlarmDefinition(study, AlarmScope.GROUP, null, group, "Study", 2, ScheduleVersion(1, kst("2026-10-01T00:00"), daily))
        val joined = app.larmu.shared.domain.Participation(study, user, true, 3, 2, optedInAt = kst("2026-10-20T07:03"))
        rig.core.applySnapshot(user, app.larmu.sync.AccountSnapshot(60, 1, device, true, emptyList(), listOf(ServerAlarm(definition, participation = joined, membershipEpoch = 2)), emptyList()))
        assertTrue(rig.ringing.active.isEmpty(), "07:00 came before my opt-in")
        assertFalse(occ(study, "2026-10-20T07:00") in rig.os.armed.keys)
        assertTrue(occ(study, "2026-10-21T07:00") in rig.os.armed.keys)
    }
}
