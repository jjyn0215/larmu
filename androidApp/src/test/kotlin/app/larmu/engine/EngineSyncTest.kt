package app.larmu.engine

import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.MemberStatus
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.domain.Outcome
import app.larmu.shared.domain.OwnKind
import app.larmu.shared.domain.OwnState
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.WeekdaySet
import app.larmu.storage.RevocationKind
import app.larmu.storage.RevocationOutboxApi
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * I3-4: the account's state from the sync rings here — an alarm upserted or deleted, this user's participation and consent,
 * this device's binding — each through its own guard (newer only, a tombstone wins), in the account's namespace only. And this
 * device's receiving (FR-025): off, none of the account's alarms ring here (a current ring ends, not a dismissal); the local
 * alarms are not the switch's.
 */
@OptIn(RevocationOutboxApi::class)
class EngineSyncTest {
    private val seoul = TimeZone.of("Asia/Seoul")
    private fun kst(text: String): Instant = LocalDateTime.parse(text).toInstant(seoul)
    private val rig = EngineRig(kst("2026-10-20T06:00"))
    private val user = "00000000-0000-4000-8000-0000000000aa"
    private val other = "00000000-0000-4000-8000-0000000000bb"
    private val device = "00000000-0000-4000-8000-0000000000d1"
    private val ns = EngineCore.accountNs(user)
    private val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
    private val group = "99999999-9999-4999-8999-999999999999"
    private val atEight = ScheduleRule(LocalTime(8, 0), WeekdaySet.EVERY_DAY, "Asia/Seoul", LocalDate(2026, 10, 20))
    private val local = ScheduleRule(LocalTime(7, 0), WeekdaySet.EVERY_DAY, "Asia/Seoul", LocalDate(2026, 10, 20))
    private var events = 0

    @AfterTest fun close() = rig.close()

    private fun def(revision: Long, schedule: ScheduleVersion = ScheduleVersion(1, kst("2026-10-01T00:00"), atEight)) =
        AlarmDefinition(alarm, AlarmScope.GROUP, null, group, "Study", revision, schedule)
    private fun joined(revision: Long = 3, optedIn: Boolean = true, userId: String = user) =
        Participation(alarm, userId, optedIn, revision, 2, 5, ActionScope.SELF_DEVICES, ActionScope.SELF_DEVICES)
    private fun occ(local: String, version: Long = 1) = OccurrenceId.of(alarm, version, kst(local))
    private fun eventId() = "11111111-1111-4111-8111-%012d".format(++events)
    private fun apply(change: AccountChange, userId: String = user) = rig.core.applyAccountChange(userId, eventId(), change)
    private fun upsert(revision: Long, participation: Participation? = joined(), ringsHere: Boolean? = null, ownStates: List<Pair<String, OwnState>> = emptyList()) =
        apply(AccountChange.AlarmUpserted(ServerAlarm(def(revision), participation = participation, ringsHere = ringsHere, ownStates = ownStates, membershipEpoch = 2)))
    private fun groupArmed() = rig.os.armed.values.filter { it.first.alarmId == alarm }.map { it.first.occurrenceId }.toSet()
    private fun fire(occurrenceId: String) { rig.os.armed.remove(occurrenceId); rig.core.onTrigger(occurrenceId, TriggerKind.PLANNED) }

    private fun signedIn() = assertTrue(rig.core.signIn(user, "android-1", 1, device))

    @Test fun anUpsertedGroupAlarmRingsHereWithItsParticipation() {
        signedIn()
        assertEquals(Outcome.APPLIED, upsert(2))
        assertEquals(setOf(occ("2026-10-20T08:00"), occ("2026-10-21T08:00")), groupArmed())
        assertEquals("Study", rig.core.alarmSummaries()!!.single().definition.title)
        assertEquals(true, rig.ledger.loadConsent(ns, alarm, user)!!.confirmed.optedIn)
        // The same message again, an older one: nothing changes; a newer one moves the alarm.
        assertEquals(Outcome.DUPLICATE, upsert(2))
        assertEquals(Outcome.STALE, upsert(1))
        val nine = ScheduleVersion(2, kst("2026-10-20T06:00"), atEight.copy(localTime = LocalTime(9, 0)))
        assertEquals(Outcome.APPLIED, apply(AccountChange.AlarmUpserted(ServerAlarm(def(3, nine)))))
        assertEquals(setOf(occ("2026-10-20T09:00", 2), occ("2026-10-21T09:00", 2)), groupArmed(), "the new schedule, the old one's rings gone")
    }

    @Test fun aDeletionWinsAndAnOlderUpsertDoesNotBringItBack() {
        signedIn()
        upsert(2)
        assertEquals(Outcome.APPLIED, apply(AccountChange.AlarmDeleted(alarm, 3, kst("2026-10-20T06:00"))))
        assertTrue(groupArmed().isEmpty(), "no more rings of a deleted alarm")
        assertTrue(upsert(2) in setOf(Outcome.STALE, Outcome.REJECTED))
        assertTrue(groupArmed().isEmpty())
    }

    /**
     * 2026-12-02: a group alarm is the server's to delete (its Owners and Admins, `GroupSchedulePort.delete`); the engine refuses it
     * before cancelling anything, and the answer's tombstone is what takes its rings away here.
     */
    @Test fun aGroupAlarmIsNotDeletedHereButByTheTombstoneTheServerAnswers() {
        signedIn()
        upsert(2)
        val armed = groupArmed()
        assertEquals(2, armed.size)
        assertFalse(rig.core.deleteLocalAlarm(alarm))
        assertEquals(armed, groupArmed(), "nothing cancelled")
        assertTrue(armed.none { rig.de.snapshot.isCancelled(it) }, "the Direct Boot copy never hears of a deletion that did not happen")
        assertTrue(rig.ledger.due(ns, rig.clock.now + kotlin.time.Duration.parse("1h")).none { it.kind == "ALARM_WRITE" }, "nothing queued")
        assertEquals(Outcome.APPLIED, rig.core.applyAccountChange(user, "deleted:answer-key", AccountChange.AlarmDeleted(alarm, 3, rig.clock.now)))
        assertTrue(groupArmed().isEmpty(), "deleted on the server: gone here at once")
        assertTrue(rig.core.alarmSummaries()!!.none { it.definition.id == alarm })
        assertEquals(Outcome.DUPLICATE, apply(AccountChange.AlarmDeleted(alarm, 3, rig.clock.now)), "the sync's own event later changes nothing")
    }

    @Test fun leavingAndJoiningElsewhereFollowsHere() {
        signedIn()
        upsert(2)
        assertEquals(Outcome.APPLIED, apply(AccountChange.ParticipationChanged(joined(4, optedIn = false), null)))
        assertTrue(groupArmed().isEmpty(), "left (on the web, or the group): it does not ring here")
        assertEquals(Outcome.STALE, apply(AccountChange.ParticipationChanged(joined(3), null)), "an older participation does not join again")
        assertTrue(groupArmed().isEmpty())
        assertEquals(Outcome.APPLIED, apply(AccountChange.ConsentChanged(joined(5))))
        assertEquals(2, groupArmed().size)
    }

    @Test fun anotherMembersParticipationIsNeverStoredHere() {
        signedIn()
        upsert(2, participation = null)
        assertEquals(Outcome.REJECTED, apply(AccountChange.ParticipationChanged(joined(4, userId = other), null)))
        assertNull(rig.ledger.loadConsent(ns, alarm, other))
        assertTrue(groupArmed().isEmpty(), "this user never joined")
    }

    @Test fun anotherAccountsOrALockedLedgersChangeWaits() {
        assertNull(upsert(2), "not signed in here: the message waits")
        signedIn()
        assertNull(apply(AccountChange.AlarmUpserted(ServerAlarm(def(2))), userId = other), "never another account's namespace")
        rig.env.unlocked = false
        assertNull(upsert(2))
        rig.env.unlocked = true
        assertEquals(Outcome.APPLIED, upsert(2))
    }

    /** The binding chosen elsewhere (the web's "울릴 기기"): off ends the current ring here (not a dismissal) and disarms; on arms again. */
    @Test fun thisDevicesBindingFollowsTheServer() {
        signedIn()
        upsert(2)
        rig.advance(kst("2026-10-20T08:00") - rig.clock.now)
        val today = occ("2026-10-20T08:00")
        fire(today)
        assertTrue(rig.ringing.active.containsKey(today))
        assertEquals(Outcome.APPLIED, apply(AccountChange.ParticipationChanged(joined(4), ringsHere = false)))
        assertTrue(rig.ringing.active.isEmpty(), "its ring here ends")
        assertTrue(rig.ledger.loadMember(ns, today, user)!!.status(rig.clock.now) != MemberStatus.DISMISSED, "not recorded as dismissed")
        assertTrue(groupArmed().isEmpty())
        assertEquals(Outcome.APPLIED, apply(AccountChange.ParticipationChanged(joined(5), ringsHere = true)))
        assertTrue(occ("2026-10-21T08:00") in groupArmed(), "the next one rings again")
        assertFalse(today in groupArmed(), "the closed one does not come back")
    }

    /** This user's open member state travels with the alarm: dismissed on another device, today's does not ring here. */
    @Test fun anOwnStateWithTheAlarmIsApplied() {
        signedIn()
        upsert(2)
        val today = occ("2026-10-20T08:00")
        val dismissed = OwnState(OwnKind.DISMISSED, null, 0, 0, 1, kst("2026-10-20T05:59"), "action-1")
        assertEquals(Outcome.DUPLICATE, upsert(2, ownStates = listOf(today to dismissed)), "the definition was had already")
        assertEquals(MemberStatus.DISMISSED, rig.ledger.loadMember(ns, today, user)!!.status(rig.clock.now))
        assertFalse(today in groupArmed())
    }

    /**
     * FR-025: this device's receiving off (the server's answer, or an off queued here) — the account's current ring ends here and
     * its reservations go, the local alarm keeps ringing; on again, armed again.
     */
    @Test fun receivingOffSilencesTheAccountHereNotTheLocalAlarms() {
        val mine = rig.core.createLocalAlarm(EngineCore.NewAlarm("Wake", local))!!
        signedIn()
        rig.core.withAccountLedger { it.applyServerReceive(ns, device, true) }
        upsert(2)
        rig.advance(kst("2026-10-20T08:00") - rig.clock.now)
        val today = occ("2026-10-20T08:00")
        fire(today)
        assertTrue(rig.ringing.active.containsKey(today))
        rig.core.withAccountLedger { it.applyServerReceive(ns, device, false) }
        assertTrue(rig.ringing.active.isEmpty(), "off: the account's ring here ends")
        assertTrue(groupArmed().isEmpty())
        assertTrue(rig.os.armed.values.any { it.first.alarmId == mine }, "the local alarm is not the switch's")
        rig.core.reconcileAll("FOREGROUND")
        assertTrue(groupArmed().isEmpty(), "and nothing comes back while off")
        rig.core.withAccountLedger { it.applyServerReceive(ns, device, true) }
        assertTrue(occ("2026-10-21T08:00") in groupArmed() && today !in groupArmed(), "on again: armed again, the closed one stays closed")
        // An off queued here (offline) counts at once, before the server has it.
        rig.core.withAccountLedger { it.enqueueRevocation(ns, RevocationKind.DEVICE_RECEIVE_OFF, device, """{"alarmEnabled":false}""", "off-key-1", rig.clock.now) }
        assertTrue(groupArmed().isEmpty())
        // Another device's receiving is not this one's.
        rig.core.withAccountLedger { it.applyServerReceive(ns, "00000000-0000-4000-8000-0000000000d2", false) }
        assertEquals(2, rig.events("ACCOUNT_RECEIVING").count { it["on"] == false }, "the server's off and the queued one, not the other device's")
    }

    // ---------------- the snapshot ----------------

    private fun snapshot(cursor: Long, vararg alarms: ServerAlarm, receiving: Boolean = true, tombstones: List<AccountChange.AlarmDeleted> = emptyList()) =
        rig.core.applySnapshot(user, app.larmu.sync.AccountSnapshot(cursor, rig.ledger.session(ns)!!.session_epoch, device, receiving, emptyList(), alarms.toList(), tombstones))
    private fun groupAlarm(revision: Long, participation: Participation? = joined()) = ServerAlarm(def(revision), participation = participation, membershipEpoch = 2)

    /** The first snapshot makes the cursor and arms what the account sees; the revision held is said back (G1). */
    @Test fun aSnapshotArmsTheAccountAndMakesTheCursor() {
        signedIn()
        val applied = snapshot(40, groupAlarm(2))!!
        assertEquals(mapOf(alarm to 2L), applied.held)
        assertFalse(applied.restored)
        assertEquals(40L, rig.ledger.cursor(ns))
        assertEquals(2, groupArmed().size)
        assertNull(rig.core.applySnapshot(other, app.larmu.sync.AccountSnapshot(41, 1, device, true, emptyList(), emptyList(), emptyList())), "never another account's")
        assertNull(rig.core.applySnapshot(user, app.larmu.sync.AccountSnapshot(41, 7, device, true, emptyList(), emptyList(), emptyList())),
            "read with another session (ended and begun again meanwhile): not applied")
        assertEquals(40L, rig.ledger.cursor(ns))
    }

    /** An alarm here the account no longer sees (its group left): forgotten, its unstarted occurrences released, a started ring left to end. */
    @Test fun anAlarmTheAccountNoLongerSeesIsForgotten() {
        signedIn()
        snapshot(40, groupAlarm(2))
        rig.advance(kst("2026-10-20T08:00") - rig.clock.now)
        val today = occ("2026-10-20T08:00")
        fire(today)
        assertEquals(1, snapshot(45)!!.forgotten)
        assertNull(rig.ledger.loadRecord(ns, alarm), "forgotten, not tombstoned: it may come back")
        assertTrue(groupArmed().isEmpty(), "nothing of it is armed any more")
        assertTrue(rig.ringing.active.containsKey(today), "the ring that started ends as it would")
        assertEquals(Outcome.APPLIED, upsert(2), "joined again: it comes back")
    }

    /** A tombstone in the snapshot wins; an alarm deleted here stays deleted when the snapshot still has it (older). */
    @Test fun theSnapshotsTombstonesWin() {
        signedIn()
        snapshot(40, groupAlarm(2))
        snapshot(41, tombstones = listOf(AccountChange.AlarmDeleted(alarm, 3, kst("2026-10-20T06:00"))))
        assertTrue(rig.ledger.loadRecord(ns, alarm)!!.isTombstoned)
        assertTrue(groupArmed().isEmpty())
        val again = snapshot(42, groupAlarm(2))!!
        assertTrue(groupArmed().isEmpty(), "no resurrection from an older copy")
        assertTrue(again.held.isEmpty(), "a deleted alarm is not reported as held")
    }

    /**
     * A snapshot older than what is here changes nothing — the confirmed participation kept through a logout for a leave included
     * (it stays the leave's base) — unless the server was restored: below where the cursor already was, its values replace these.
     */
    @Test fun anOlderSnapshotIsStaleUnlessTheServerWasRestored() {
        signedIn()
        snapshot(40, groupAlarm(2, joined(5)))
        rig.ledger.advanceCursor(ns, 50, rig.clock.now)
        assertTrue(rig.core.optOut(alarm) != null)
        rig.core.endAccount(ns) // logged out, the leave still queued: its copy kept
        assertTrue(rig.core.signIn(user, "android-1", 2, device))
        val stale = snapshot(55, groupAlarm(2, joined(4)))!!
        assertFalse(stale.restored)
        assertEquals(5, rig.ledger.loadConsent(ns, alarm, user)!!.confirmed.revision, "older than the kept copy: STALE")
        assertTrue(rig.ledger.optOutPending(ns, alarm))
        // Restored from a backup: the log is at 30 again, the server's participation is revision 3.
        rig.ledger.resetCursor(ns)
        val restored = snapshot(30, groupAlarm(1, joined(3)).copy(definition = def(1).copy(title = "Restored")))!!
        assertTrue(restored.restored)
        assertEquals("Restored", rig.ledger.loadRecord(ns, alarm)!!.definition!!.title, "the server's alarm whatever the revision")
        assertEquals(3, rig.ledger.loadConsent(ns, alarm, user)!!.confirmed.revision)
        assertTrue(rig.ledger.optOutPending(ns, alarm), "the leave still goes, on the restored participation")
        assertEquals(30L, rig.ledger.cursor(ns))
        assertFalse(snapshot(31, groupAlarm(1, joined(3)))!!.restored, "from there the log moves on")
    }

    /** The snapshot's receiving off ends the account's current ring here and arms nothing of it. */
    @Test fun aSnapshotWithReceivingOffSilencesTheAccount() {
        signedIn()
        snapshot(40, groupAlarm(2))
        rig.advance(kst("2026-10-20T08:00") - rig.clock.now)
        val today = occ("2026-10-20T08:00")
        fire(today)
        snapshot(41, groupAlarm(2), receiving = false)
        assertTrue(rig.ringing.active.isEmpty())
        assertTrue(groupArmed().isEmpty())
        snapshot(42, groupAlarm(2), receiving = true)
        assertTrue(occ("2026-10-21T08:00") in groupArmed())
    }

    // ---------------- I3-4 review (alt2) ----------------

    private fun consenting(revision: Long = 3) = joined(revision).copy(allowRemoteDismiss = true, dismissConsentEpoch = 4)
    private fun dismissal(id: String, epoch: Long, occurrenceId: String) =
        app.larmu.shared.domain.RemoteEffect(id, "origin-$id", occurrenceId, user, app.larmu.shared.domain.ActionType.DISMISS, epoch, 2, kst("2026-10-20T08:02"))

    /**
     * H1: the member state and the effects that travel with an alarm each count as their own item: a state and an effect of the
     * same occurrence (the snapshot after a 410), or two effects, all reach the reducer — the remote dismissal is not lost.
     */
    @Test fun aStateAndAnEffectOfOneOccurrenceBothApply() {
        signedIn()
        snapshot(40, ServerAlarm(def(2), participation = consenting(), membershipEpoch = 2))
        rig.advance(kst("2026-10-20T08:00") - rig.clock.now)
        val today = occ("2026-10-20T08:00")
        fire(today)
        val state = OwnState(OwnKind.NONE, null, 0, 0, 1)
        snapshot(41, ServerAlarm(def(2), participation = consenting(), ownStates = listOf(today to state),
            effects = listOf(dismissal("f1", 4, today)), membershipEpoch = 2))
        assertFalse(rig.ringing.active.containsKey(today), "the remote dismissal applied")
        assertEquals(app.larmu.shared.domain.ResponseVisibility.Source.GROUP_APPLIED, rig.ledger.loadMember(ns, today, user)!!.dismissSource)
    }

    @Test fun twoEffectsOfOneOccurrenceBothReachTheReducer() {
        signedIn()
        upsert(2, participation = consenting())
        rig.advance(kst("2026-10-20T08:00") - rig.clock.now)
        val today = occ("2026-10-20T08:00")
        fire(today)
        apply(AccountChange.AlarmUpserted(ServerAlarm(def(2), participation = consenting(),
            effects = listOf(dismissal("f1", 3, today), dismissal("f2", 4, today)), membershipEpoch = 2))) // the first is stale
        assertFalse(rig.ringing.active.containsKey(today), "the second, valid one is not taken for a duplicate")
    }

    /** M1: a binding is as old as the participation it came with (the server bumps it): one that came with an older one changes nothing. */
    @Test fun aBindingWithAnOlderParticipationChangesNothing() {
        signedIn()
        upsert(2)
        assertEquals(Outcome.APPLIED, apply(AccountChange.ParticipationChanged(joined(5), ringsHere = false)))
        assertTrue(groupArmed().isEmpty())
        assertEquals(Outcome.STALE, apply(AccountChange.ParticipationChanged(joined(4), ringsHere = true)), "delivered out of order")
        assertTrue(groupArmed().isEmpty(), "the newer binding (off) stands")
        snapshot(40, ServerAlarm(def(2), participation = joined(4), ringsHere = true, membershipEpoch = 2))
        assertTrue(groupArmed().isEmpty(), "an older snapshot does not turn it back on either")
        assertEquals(Outcome.APPLIED, apply(AccountChange.ParticipationChanged(joined(6), ringsHere = true)))
        assertEquals(2, groupArmed().size)
    }

    /** L1: the card says the account's alarm does not ring here while this device does not receive the account's alarms. */
    @Test fun theCardSaysNotHereWhileThisDeviceDoesNotReceive() {
        val mine = rig.core.createLocalAlarm(EngineCore.NewAlarm("Wake", local))!!
        signedIn()
        upsert(2)
        rig.core.withAccountLedger { it.applyServerReceive(ns, device, false) }
        val cards = rig.core.alarmSummaries()!!.associateBy { it.definition.id }
        assertFalse(cards.getValue(alarm).receiving, "the account's: not here")
        assertTrue(cards.getValue(mine).receiving, "the local one: still here")
    }

    // ---------------- I3-5: this device's changes of the account's personal alarms ----------------

    private val gym = "8c9e6679-7425-40de-944b-e07fc1f90ae8"
    private fun personal(revision: Long = 3) = ServerAlarm(AlarmDefinition(gym, AlarmScope.PERSONAL, user, null, "Gym", revision,
        ScheduleVersion(1, kst("2026-10-01T00:00"), local)), participation = Participation(gym, user, true, 2, null, 5))
    private fun gymArmed() = rig.os.armed.values.filter { it.first.alarmId == gym }.map { it.first.at }.toSet()

    /**
     * DI-05 review: the account's one-time alarm whose time went by shows off here with its rule untouched (nothing is sent for
     * that); switched on, it moves ahead and that change goes to the server like any other (writePersonal).
     */
    @Test fun theAccountsSpentOneTimeAlarmSwitchedOnMovesAheadAndIsSent() {
        signedIn()
        val once = local.copy(weekdays = WeekdaySet.NONE, startDate = LocalDate(2026, 10, 19))
        apply(AccountChange.AlarmUpserted(ServerAlarm(AlarmDefinition(gym, AlarmScope.PERSONAL, user, null, "Gym", 3,
            ScheduleVersion(1, kst("2026-10-01T00:00"), once)), participation = Participation(gym, user, true, 2, null, 5))))
        val due = { rig.ledger.due(ns, rig.clock.now + kotlin.time.Duration.parse("1h")) }
        val before = rig.core.alarmSummaries()!!.single { it.definition.id == gym }
        assertTrue(before.spent)
        assertTrue(before.definition.schedule.rule.enabled, "the rule is not rewritten")
        assertTrue(due().none { it.kind == "ALARM_WRITE" && it.aggregate_id == gym }, "nothing is sent for showing it off")
        assertTrue(rig.core.setAlarmEnabled(gym, true))
        val after = rig.core.alarmSummaries()!!.single { it.definition.id == gym }
        assertFalse(after.spent)
        assertEquals(LocalDate(2026, 10, 20), after.definition.schedule.rule.startDate)
        assertEquals(setOf(kst("2026-10-20T07:00")), gymArmed())
        assertTrue(due().any { it.kind == "ALARM_WRITE" && it.aggregate_id == gym }, "the move goes to the server")
        assertTrue(after.waiting, "저장 대기 until the server takes it")
    }

    /** FR-015: changed here, it rings so at once and waits for the server (저장 대기); the revision stays the server's. */
    @Test fun aChangeOfTheAccountsPersonalAlarmAppliesHereAndIsQueued() {
        signedIn()
        apply(AccountChange.AlarmUpserted(personal()))
        assertNotNull(rig.core.saveLocalAlarm(gym, EngineCore.NewAlarm("Gym", local.copy(localTime = LocalTime(6, 30)), snoozeMinutes = 10)))
        assertTrue(gymArmed().all { it.toString().endsWith("T21:30:00Z") }, "06:30 KST from now on")
        val summary = rig.core.alarmSummaries()!!.single { it.definition.id == gym }
        assertTrue(summary.waiting, "저장 대기")
        assertEquals(3, rig.ledger.loadRecord(ns, gym)!!.revision)
        val queued = rig.ledger.due(ns, rig.clock.now + kotlin.time.Duration.parse("1h")).filter { it.kind == "ALARM_WRITE" }
        assertEquals(2, queued.size, "the change and the snooze length (the participation's)")
        assertEquals(5, rig.ledger.loadConsent(ns, gym, user)!!.confirmed.snoozeMinutes, "the snooze length applies with the server's answer")
        assertTrue(rig.core.deleteLocalAlarm(gym))
        assertTrue(gymArmed().isEmpty(), "deleted here at once")
        assertTrue(rig.ledger.due(ns, rig.clock.now + kotlin.time.Duration.parse("1h")).none { it.payload.contains("\"op\":\"DELETE\"") }, "it waits for the edit's answer")
        val edit = rig.ledger.due(ns, rig.clock.now + kotlin.time.Duration.parse("1h")).first { it.kind == "ALARM_WRITE" && it.aggregate_id == gym }
        rig.core.withAccountAlarm(gym) { it.completeAlarmWrite(ns, edit.id, personal(4).definition.copy(schedule = ScheduleVersion(2, rig.clock.now, local.copy(localTime = LocalTime(6, 30)))), rig.clock.now) }
        assertTrue(rig.ledger.due(ns, rig.clock.now + kotlin.time.Duration.parse("1h")).any { it.kind == "ALARM_WRITE" && it.payload.contains("\"op\":\"DELETE\"") && it.payload.contains("\"baseRevision\":\"4\"") })
    }

    /**
     * 2026-12-02 오늘's 삭제 of the account's personal alarm and its 실행 취소: deleted here at once and queued for the server; undo
     * makes it again as a new alarm here that moves to the account by an import (as any new alarm signed in), armed at once.
     */
    @Test fun theAccountsPersonalAlarmDeletedAndMadeAgainIsADeletionAndAnImport() {
        signedIn()
        apply(AccountChange.AlarmUpserted(personal()))
        assertTrue(rig.core.deleteLocalAlarm(gym))
        assertTrue(gymArmed().isEmpty())
        val due = { rig.ledger.due(ns, rig.clock.now + kotlin.time.Duration.parse("1h")) }
        assertTrue(due().any { it.kind == "ALARM_WRITE" && it.aggregate_id == gym && it.payload.contains("\"op\":\"DELETE\"") }, "the deletion goes to the server")
        val again = assertNotNull(rig.core.saveLocalAlarm(null, EngineCore.NewAlarm("Gym", local)))
        assertFalse(again == gym)
        assertEquals(2, rig.os.armed.values.count { it.first.alarmId == again }, "rings again at once")
        assertEquals(setOf(again), rig.ledger.importing(ns).keys, "on its way to the account")
        assertTrue(due().any { it.kind == "IMPORT" })
        assertTrue(rig.core.alarmSummaries()!!.single { it.definition.id == again }.waiting, "저장 대기 until the import is answered")
    }

    /** The write's answer is settled with the alarm re-judged: a 409 leaves a draft to compare and the latest rings meanwhile. */
    @Test fun aConflictedChangeRingsTheLatestUntilCompared() {
        signedIn()
        apply(AccountChange.AlarmUpserted(personal()))
        rig.core.saveLocalAlarm(gym, EngineCore.NewAlarm("Gym", local.copy(localTime = LocalTime(6, 30))))
        val row = rig.ledger.due(ns, rig.clock.now + kotlin.time.Duration.parse("1h")).single { it.kind == "ALARM_WRITE" }
        val latest = AlarmDefinition(gym, AlarmScope.PERSONAL, user, null, "Gym (web)", 4, ScheduleVersion(2, kst("2026-10-19T00:00"), local.copy(localTime = LocalTime(9, 0))))
        assertEquals(true, rig.core.withAccountAlarm(gym) { it.refuseAlarmWrite(ns, row.id, app.larmu.shared.domain.DraftPolicy.Outcome.Conflict, latest, null, rig.clock.now) })
        assertTrue(gymArmed().isNotEmpty() && gymArmed().all { it.toString().endsWith("T00:00:00Z") }, "09:00 KST, the latest, until compared")
        assertEquals("REVISION_CONFLICT", rig.ledger.draft(ns, gym)!!.rejectCode)
        assertFalse(rig.core.alarmSummaries()!!.single { it.definition.id == gym }.waiting)
    }

    /** I3-5: a binding is as new as its own revision — an older one changes nothing even with a newer participation. */
    @Test fun aBindingIsTakenOnlyWhenItsRevisionIsNewer() {
        signedIn()
        upsert(2)
        assertEquals(Outcome.APPLIED, apply(AccountChange.ParticipationChanged(joined(4), ringsHere = false, bindingRevision = 5)))
        assertTrue(groupArmed().isEmpty())
        assertEquals(Outcome.APPLIED, apply(AccountChange.ParticipationChanged(joined(6), ringsHere = true, bindingRevision = 4)), "the participation is newer…")
        assertTrue(groupArmed().isEmpty(), "…the binding is not: off stands")
        apply(AccountChange.ParticipationChanged(joined(7), ringsHere = true, bindingRevision = 6))
        assertEquals(2, groupArmed().size)
    }

    /**
     * FR-008: joining from here goes to the server and the alarm rings only once it answered — the card meanwhile says it is on
     * and 저장 대기. Turned off on its way, it does not ring when the join's answer comes.
     */
    @Test fun joiningRingsOnlyAfterTheServersAnswer() {
        signedIn()
        upsert(2, participation = null)
        assertTrue(groupArmed().isEmpty())
        assertTrue(rig.core.joinGroupAlarm(alarm))
        assertTrue(groupArmed().isEmpty(), "not before the server took it")
        val card = rig.core.alarmSummaries()!!.single { it.definition.id == alarm }
        assertTrue(card.waiting && card.optedIn && card.next == null, "저장 대기, switched on, not ringing yet")
        assertTrue(rig.core.groupAlarm(alarm)!!.optedIn, "the editor says what was chosen")
        val row = rig.ledger.due(ns, rig.clock.now + kotlin.time.Duration.parse("1h")).single { it.kind == "ALARM_WRITE" }
        rig.core.withAccountAlarm(alarm) { it.completeParticipationWrite(ns, row.id, joined(1)) }
        assertEquals(2, groupArmed().size, "armed with the answer")
        assertFalse(rig.core.alarmSummaries()!!.single { it.definition.id == alarm }.waiting)
    }

    @Test fun aJoinTurnedOffOnItsWayDoesNotRingWithItsAnswer() {
        signedIn()
        upsert(2, participation = null)
        rig.core.joinGroupAlarm(alarm)
        val row = rig.ledger.due(ns, rig.clock.now + kotlin.time.Duration.parse("1h")).single { it.kind == "ALARM_WRITE" }
        assertTrue(rig.core.withdrawJoin(alarm))
        assertFalse(rig.core.groupAlarm(alarm)!!.optedIn)
        rig.core.withAccountAlarm(alarm) { it.completeParticipationWrite(ns, row.id, joined(1)) }
        assertTrue(groupArmed().isEmpty(), "off, as switched last")
        val off = rig.ledger.due(ns, rig.clock.now + kotlin.time.Duration.parse("1h")).single { it.kind == "ALARM_WRITE" }
        assertTrue(off.payload.contains("\"optedIn\":false"), off.payload)
    }

    /** Gemini review 1: on again while the leave may be on its way: not ringing until the join's answer, and the leave's answer is not lost. */
    @Test fun aJoinWhileTheLeaveMayBeOnItsWayRingsWithItsAnswer() {
        signedIn()
        upsert(2, participation = joined(3))
        assertTrue(groupArmed().isNotEmpty())
        rig.core.optOut(alarm)
        val leave = rig.ledger.due(ns, rig.clock.now + kotlin.time.Duration.parse("1h")).single { it.kind == "OPT_OUT" }
        assertFalse(rig.core.cancelOptOut(alarm), "it may be on its way")
        assertTrue(rig.core.joinGroupAlarm(alarm))
        assertTrue(rig.core.groupAlarm(alarm)!!.optedIn && groupArmed().isEmpty(), "chosen, not ringing yet")
        rig.core.withAccountAlarm(alarm) { it.completeOptOut(ns, leave.id, joined(4).copy(optedIn = false)) }
        assertTrue(groupArmed().isEmpty())
        val join = rig.ledger.due(ns, rig.clock.now + kotlin.time.Duration.parse("1h")).single { it.kind == "ALARM_WRITE" }
        assertTrue(join.payload.contains("\"baseRevision\":\"4\""), join.payload)
        rig.core.withAccountAlarm(alarm) { it.completeParticipationWrite(ns, join.id, joined(5)) }
        assertEquals(2, groupArmed().size, "armed with the answer")
    }

    /** 그룹's alarm row says how far my dismiss and snooze reach: the scope only while its consent is on. */
    @Test fun theCardKnowsTheScopes() {
        signedIn()
        upsert(2, participation = joined().copy(allowRemoteDismiss = true, dismissScope = ActionScope.CONSENTED_GROUP))
        val card = rig.core.alarmSummaries()!!.single { it.definition.id == alarm }
        assertEquals(ActionScope.CONSENTED_GROUP to ActionScope.SELF_DEVICES, card.dismissScope to card.snoozeScope)
    }

    /** This install's alarms and a signed-out device have no server to join on. */
    @Test fun joiningNeedsAnAccount() {
        assertFalse(rig.core.joinGroupAlarm(alarm))
    }

    /** I3-5 review Medium 2: the server went back to a backup — its binding is taken as it has it, the revision lower now. */
    @Test fun aRestoredSnapshotsBindingIsTaken() {
        signedIn()
        snapshot(40, ServerAlarm(def(2), participation = joined(4), ringsHere = false, bindingRevision = 5, membershipEpoch = 2))
        assertTrue(groupArmed().isEmpty())
        assertTrue(snapshot(30, ServerAlarm(def(2), participation = joined(3), ringsHere = true, bindingRevision = 2, membershipEpoch = 2))!!.restored)
        assertEquals(2, groupArmed().size, "on, as the restored server has it")
        assertEquals(2L, rig.ledger.bindingRevision(ns, alarm))
        apply(AccountChange.ParticipationChanged(joined(4), ringsHere = false, bindingRevision = 3))
        assertTrue(groupArmed().isEmpty(), "from there a newer one is taken again")
    }

    /** Low B-L1: the restored server has no binding of this device for it: the revision known here goes too (the next write goes on 0). */
    @Test fun aRestoredSnapshotWithoutABindingForgetsItsRevision() {
        signedIn()
        snapshot(40, ServerAlarm(def(2), participation = joined(4), ringsHere = false, bindingRevision = 5, membershipEpoch = 2))
        assertTrue(snapshot(30, ServerAlarm(def(2), participation = joined(3), membershipEpoch = 2))!!.restored)
        assertNull(rig.ledger.bindingRevision(ns, alarm))
    }

    /** Low B-L2: this device's switch refused for good (403): back to what it was — off undone, the alarm armed here again. */
    @Test fun aRefusedSwitchGoesBack() {
        signedIn()
        upsert(2)
        apply(AccountChange.ParticipationChanged(joined(4), ringsHere = true, bindingRevision = 3))
        assertTrue(rig.core.setReceiving(alarm, false))
        assertTrue(groupArmed().isEmpty())
        val row = rig.ledger.due(ns, rig.clock.now + kotlin.time.Duration.parse("1h")).single { it.kind == "ALARM_WRITE" }
        rig.core.withAccountAlarm(alarm) { it.refuseAlarmWrite(ns, row.id, app.larmu.shared.domain.DraftPolicy.Outcome.Rejected("FORBIDDEN"), null, null, rig.clock.now, status = 403) }
        assertEquals(2, groupArmed().size, "on again, as before the refused change")
    }

    /**
     * I3-5 review Major 1: switched off and on again while the first binding is on its way — the sync's binding meanwhile (the
     * first's echo, or a change elsewhere that this one meets as a 409) does not flip the switch: the last one here stands.
     */
    @Test fun aBindingFromTheSyncDoesNotFlipASwitchOnItsWay() {
        signedIn()
        upsert(2)
        apply(AccountChange.ParticipationChanged(joined(4), ringsHere = true, bindingRevision = 3))
        assertTrue(rig.core.setReceiving(alarm, false))
        assertTrue(rig.core.setReceiving(alarm, true))
        apply(AccountChange.ParticipationChanged(joined(5), ringsHere = false, bindingRevision = 4))
        assertEquals(2, groupArmed().size, "on, as switched last")
        assertEquals(4L, rig.ledger.bindingRevision(ns, alarm), "its revision is known all the same")
    }

    /**
     * I3-5 review Medium 3: 다시 편집 — mine, edited again, goes on the base it started from (DraftPolicy.reedit: the server answers
     * 409 again and the comparison comes back); 비교 필요 is gone meanwhile and it rings so here.
     */
    @Test fun aComparisonEditedAgainGoesOnItsOriginalBase() {
        signedIn()
        apply(AccountChange.AlarmUpserted(personal()))
        rig.core.saveLocalAlarm(gym, EngineCore.NewAlarm("Gym", local.copy(localTime = LocalTime(6, 30))))
        val row = rig.ledger.due(ns, rig.clock.now + kotlin.time.Duration.parse("1h")).single { it.kind == "ALARM_WRITE" }
        val latest = AlarmDefinition(gym, AlarmScope.PERSONAL, user, null, "Gym (web)", 4, ScheduleVersion(2, kst("2026-10-19T00:00"), local.copy(localTime = LocalTime(9, 0))))
        rig.core.withAccountAlarm(gym) { it.refuseAlarmWrite(ns, row.id, app.larmu.shared.domain.DraftPolicy.Outcome.Conflict, latest, null, rig.clock.now) }
        assertTrue(rig.core.alarmSummaries()!!.single { it.definition.id == gym }.conflict)
        assertNotNull(rig.core.saveLocalAlarm(gym, EngineCore.NewAlarm("Gym", local.copy(localTime = LocalTime(6, 45))), reedit = true))
        val card = rig.core.alarmSummaries()!!.single { it.definition.id == gym }
        assertFalse(card.conflict, "비교 필요 is gone")
        assertTrue(card.waiting)
        val sent = rig.ledger.due(ns, rig.clock.now + kotlin.time.Duration.parse("1h")).single { it.kind == "ALARM_WRITE" }
            .let { app.larmu.shared.protocol.ProtocolJson.tolerant.decodeFromString(app.larmu.shared.protocol.AlarmWrite.serializer(), it.payload) }
        assertEquals(3L to LocalTime(7, 0), sent.baseRevision to sent.base!!.schedule.localTime, "on the base it started from")
        assertEquals(LocalTime(6, 45), sent.content!!.schedule.localTime)
        assertEquals(4L, rig.ledger.loadRecord(ns, gym)!!.revision, "the latest stays known")
        assertTrue(gymArmed().isNotEmpty() && gymArmed().all { it.toString().endsWith("T21:45:00Z") }, "06:45 here meanwhile")
    }

    /** I3-5: this device's switch of the account's alarm goes to the server as its binding, on the revision known. */
    @Test fun thisDevicesSwitchOfAnAccountAlarmGoesAsItsBinding() {
        signedIn()
        upsert(2)
        apply(AccountChange.ParticipationChanged(joined(4), ringsHere = true, bindingRevision = 3))
        assertTrue(rig.core.setReceiving(alarm, false))
        assertTrue(groupArmed().isEmpty(), "off here at once")
        val sent = rig.ledger.due(ns, rig.clock.now + kotlin.time.Duration.parse("1h")).single { it.kind == "ALARM_WRITE" }
            .let { app.larmu.shared.protocol.ProtocolJson.tolerant.decodeFromString(app.larmu.shared.protocol.AlarmWrite.serializer(), it.payload) }
        assertEquals(Triple(app.larmu.shared.protocol.AlarmWrite.Op.BINDING, 3L, device), Triple(sent.op, sent.baseRevision, sent.deviceId))
        assertEquals(false, sent.enabled)
        assertTrue(rig.core.alarmSummaries()!!.single { it.definition.id == alarm }.waiting)
    }
}
