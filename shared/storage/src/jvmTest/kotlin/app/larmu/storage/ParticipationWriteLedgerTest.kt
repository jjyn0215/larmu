package app.larmu.storage

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.DraftPolicy
import app.larmu.shared.domain.LocalConsent
import app.larmu.shared.domain.Participation
import app.larmu.shared.protocol.AlarmWrite
import app.larmu.shared.protocol.ParticipationUpdate
import app.larmu.shared.protocol.ProtocolJson
import kotlinx.datetime.Instant
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

/**
 * My settings of a joined group alarm as a participation write (FR-010/011/025, D6): the snooze length, the scopes and a new
 * consent go in one row and apply with its answer; revokes go first and move it; a change elsewhere wins; a leave goes after a
 * write already queued and moves past its answer.
 */
@OptIn(RevocationOutboxApi::class)
class ParticipationWriteLedgerTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AlarmDatabase.Schema.create(it) }
    private val db = AlarmDatabase(driver)
    private val ledger = LocalLedger(db)
    private val ns = "account:22222222-2222-4222-8222-222222222222"
    private val user = "22222222-2222-4222-8222-222222222222"
    private val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
    private val t0 = Instant.parse("2026-11-02T06:00:00Z")
    private val self = ActionScope.SELF_DEVICES
    private val all = ActionScope.CONSENTED_GROUP

    /** Joined at revision 3: remote dismiss allowed for the group, snooze not. */
    private val joined = Participation(alarm, user, true, 3, 1, 5, all, self, allowRemoteDismiss = true, dismissConsentEpoch = 2)
    /** After my dismiss revoke: off, its scope mine, a new epoch, one revision on. */
    private val revoked = joined.copy(revision = 4, dismissScope = self, allowRemoteDismiss = false, dismissConsentEpoch = 3)

    init { ledger.saveSession(Session(ns, null, user, "android-1", 1, null, null)); ledger.saveConsent(ns, LocalConsent(joined)) }

    @AfterTest fun close() = driver.close()

    private fun due() = ledger.due(ns, t0 + 1.hours)
    private fun rows() = db.syncQueries.selectOpenWrites(ns, "p:$alarm").executeAsList()
    private fun body(row: Outbox) = ProtocolJson.tolerant.decodeFromString(AlarmWrite.serializer(), row.payload).participation!!
    private fun consent() = ledger.loadConsent(ns, alarm, user)!!
    private fun save(snooze: Int = 5, dismiss: ActionScope = all, snoozeScope: ActionScope = self, key: String = "settings-1") =
        ledger.writeMySettings(ns, alarm, user, snooze, dismiss, snoozeScope, key, t0)
    private fun revokeDismiss() = ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS), "revoke-1", t0)
    private fun revokeRow() = due().single { it.kind == "CONSENT_REVOKE" }

    @Test fun theLengthAndScopesGoInOneWriteAndApplyWithItsAnswer() {
        assertTrue(save(snooze = 10, dismiss = self))
        assertEquals(ParticipationUpdate(true, 10, self, self, true, false, 3), body(rows().single()), "the rest as the server has it")
        assertEquals(5, consent().confirmed.snoozeMinutes, "nothing confirmed here yet")
        assertEquals(10, ledger.wantedParticipation(ns, alarm)!!.snoozeMinutes, "what was chosen is known")
        assertTrue(ledger.writePending(ns, alarm), "저장 대기")
        assertTrue(ledger.completeParticipationWrite(ns, rows().single().id, joined.copy(revision = 4, snoozeMinutes = 10, dismissScope = self)))
        assertEquals(10 to self, consent().confirmed.let { it.snoozeMinutes to it.dismissScope })
        assertFalse(ledger.writePending(ns, alarm))
    }

    @Test fun nothingChangedWritesNothing() {
        assertFalse(save())
        assertTrue(rows().isEmpty())
        assertTrue(save(snooze = 10))
        assertFalse(save(snooze = 10, key = "settings-2"), "the same as what is queued")
        assertEquals(1, rows().size)
    }

    /** D6: changed elsewhere meanwhile: the server's value stands and the change goes. */
    @Test fun aChangeElsewhereWins() {
        save(snooze = 10)
        val server = joined.copy(revision = 4, snoozeMinutes = 15)
        assertTrue(ledger.refuseAlarmWrite(ns, rows().single().id, DraftPolicy.Outcome.Conflict, null, server, t0, userId = user))
        assertTrue(rows().isEmpty())
        assertEquals(15, consent().confirmed.snoozeMinutes)
    }

    /** FR-025: a revoke goes first; the write waits and moves past its answer, as a new request, the consent off in it. */
    @Test fun aRevokeGoesFirstAndTheWriteMovesPastItsAnswer() {
        revokeDismiss()
        assertTrue(save(snooze = 10, dismiss = all))
        assertEquals(listOf("CONSENT_REVOKE"), due().map { it.kind }, "held behind the revoke")
        assertEquals(false to self, body(rows().single()).let { it.allowRemoteDismiss to it.dismissScope }, "never asks for what was revoked")
        ledger.completeConsentRevoke(ns, revokeRow().id, revoked)
        val moved = due().single()
        assertEquals(4L to "settings-1:r4", body(moved).baseRevision to moved.idempotency_key)
        assertEquals(10, body(moved).snoozeMinutes)
    }

    /** A write queued first, then a revoke of what it asks for: the revoke goes first and the write no longer asks for it. */
    @Test fun aRevokeAfterTheSaveNarrowsWhatWaits() {
        save(snooze = 10)
        revokeDismiss()
        ledger.completeConsentRevoke(ns, revokeRow().id, revoked)
        val moved = rows().single()
        assertEquals(ParticipationUpdate(true, 10, self, self, false, false, 4), body(moved))
    }

    /** Its revoke came through the sync first: a held write moves with it; the late answer changes nothing more. */
    @Test fun aHeldWriteFollowsARevokeTheSyncBroughtFirst() {
        revokeDismiss()
        save(snooze = 10)
        ledger.applyServerConsent(ns, revoked)
        assertEquals(4L, body(rows().single()).baseRevision)
        ledger.completeConsentRevoke(ns, revokeRow().id, revoked)
        assertEquals(4L, body(rows().single()).baseRevision)
    }

    /** A value from the sync comes at any time: a write that may be on its way is not changed under it; its 409 or answer settles it. */
    @Test fun aServerValueDoesNotChangeAWriteThatMayBeOnItsWay() {
        save(snooze = 10)
        val first = rows().single()
        ledger.applyServerConsent(ns, revoked)
        assertEquals(first.idempotency_key to first.payload, rows().single().let { it.idempotency_key to it.payload })
    }

    /** 동의 켜기: the provisional grant goes as the CAS with the scope chosen with it; only its answer lets commands in. */
    @Test fun aNewConsentGoesAsItsCasWithItsScopeAndItsAnswerConfirmsIt() {
        ledger.grantConsentLocally(ns, alarm, user, setOf(ActionType.SNOOZE))
        assertTrue(save(snoozeScope = all))
        val sent = body(rows().single())
        assertEquals(Triple(true, true, all), Triple(sent.allowRemoteSnooze, sent.consentConfirmed, sent.snoozeScope))
        assertEquals(3L, sent.baseRevision)
        assertFalse(consent().allows(ActionType.SNOOZE), "not before the server took it")
        assertTrue(ledger.completeParticipationWrite(ns, rows().single().id, joined.copy(revision = 4, allowRemoteSnooze = true, snoozeScope = all, snoozeConsentEpoch = 1)))
        assertNull(consent().pendingGrant)
        assertTrue(consent().allows(ActionType.SNOOZE) && consent().unmet.isEmpty())
    }

    /** A new consent saved while another write is on its way waits behind it, and the provisional state ends only with its own answer. */
    @Test fun aGrantMadeWhileAWriteIsOnItsWayEndsWithItsOwnAnswer() {
        save(snooze = 10)
        val first = rows().single()
        ledger.grantConsentLocally(ns, alarm, user, setOf(ActionType.SNOOZE))
        save(snooze = 10, key = "settings-2")
        ledger.completeParticipationWrite(ns, first.id, joined.copy(revision = 4, snoozeMinutes = 10))
        assertEquals(setOf(ActionType.SNOOZE), consent().pendingGrant?.types, "still provisional")
        val next = due().single()
        assertEquals(4L to true, body(next).baseRevision to body(next).allowRemoteSnooze)
        ledger.completeParticipationWrite(ns, next.id, joined.copy(revision = 5, snoozeMinutes = 10, allowRemoteSnooze = true, snoozeConsentEpoch = 1))
        assertNull(consent().pendingGrant)
        assertTrue(consent().unmet.isEmpty())
    }

    /** One consent granted with a write on its way that carries another: each ends with the write that carried it. */
    @Test fun twoGrantsInTwoWrites() {
        ledger.saveConsent(ns, LocalConsent(joined.copy(revision = 4, dismissScope = self, allowRemoteDismiss = false, dismissConsentEpoch = 3)))
        ledger.grantConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS))
        save(dismiss = self)
        val first = rows().single()
        ledger.grantConsentLocally(ns, alarm, user, setOf(ActionType.SNOOZE))
        save(dismiss = self, key = "settings-2")
        val answered = revoked.copy(revision = 5, allowRemoteDismiss = true, dismissConsentEpoch = 4)
        ledger.completeParticipationWrite(ns, first.id, answered)
        assertEquals(setOf(ActionType.SNOOZE), consent().pendingGrant?.types, "only what it carried ended")
        assertTrue(consent().unmet.isEmpty(), "and none refused")
        assertEquals(5L, body(due().single()).baseRevision)
    }

    /** A revoke before the grant: still on its base after the answer, it goes on the revoke's revision (ReconsentCas). */
    @Test fun aGrantWaitsForTheRevokesAnswerAndGoesOnIt() {
        revokeDismiss()
        ledger.grantConsentLocally(ns, alarm, user, setOf(ActionType.SNOOZE))
        save()
        ledger.completeConsentRevoke(ns, revokeRow().id, revoked)
        val moved = due().single()
        assertEquals(4L to true, body(moved).baseRevision to body(moved).allowRemoteSnooze)
        assertEquals(setOf(ActionType.SNOOZE), consent().pendingGrant?.types)
    }

    /** Another write in between: the grant is refused (asked again, never on a newer base) and what went with it gives way. */
    @Test fun aChangeElsewhereBeforeTheRevokesAnswerRefusesTheGrant() {
        revokeDismiss()
        ledger.grantConsentLocally(ns, alarm, user, setOf(ActionType.SNOOZE))
        save(snooze = 10)
        ledger.completeConsentRevoke(ns, revokeRow().id, revoked.copy(revision = 6, snoozeMinutes = 15))
        assertTrue(rows().isEmpty())
        assertNull(consent().pendingGrant)
        assertEquals(setOf(ActionType.SNOOZE), consent().unmet, "재동의 미반영")
    }

    /** A grant turned off before it was sent: the revoke goes, and with nothing else to ask the write ends. */
    @Test fun aGrantRevokedBeforeItWentEndsItsWrite() {
        ledger.saveConsent(ns, LocalConsent(joined.copy(revision = 4, dismissScope = self, allowRemoteDismiss = false, dismissConsentEpoch = 3)))
        ledger.grantConsentLocally(ns, alarm, user, setOf(ActionType.SNOOZE))
        save(dismiss = self)
        ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.SNOOZE), "revoke-1", t0)
        assertEquals(listOf("CONSENT_REVOKE"), due().map { it.kind })
        ledger.completeConsentRevoke(ns, revokeRow().id, joined.copy(revision = 4, dismissScope = self, allowRemoteDismiss = false, dismissConsentEpoch = 3))
        assertTrue(rows().isEmpty(), "the server already has it off")
    }

    @Test fun aRefusedGrantIsAskedForAgain() {
        ledger.grantConsentLocally(ns, alarm, user, setOf(ActionType.SNOOZE))
        save()
        val server = joined.copy(revision = 7, snoozeMinutes = 15)
        assertTrue(ledger.refuseAlarmWrite(ns, rows().single().id, DraftPolicy.Outcome.Conflict, null, server, t0, userId = user))
        assertNull(consent().pendingGrant)
        assertEquals(setOf(ActionType.SNOOZE), consent().unmet)
        assertEquals(7L, consent().confirmed.revision, "the server's value adopted")
        ledger.grantConsentLocally(ns, alarm, user, setOf(ActionType.SNOOZE))
        save(snooze = 10, key = "settings-2")
        assertTrue(ledger.refuseAlarmWrite(ns, rows().single().id, DraftPolicy.Outcome.Rejected("NOT_FOUND"), null, null, t0, status = 404, userId = user))
        assertNull(consent().pendingGrant, "no value in the answer: settled against what is known")
    }

    /** Left after a save: the write that may be on its way goes first, the leave moves past its answer (our own: no D6). */
    @Test fun aLeaveAfterASaveMovesPastItsAnswer() {
        save(snooze = 10)
        val first = rows().single()
        save(snooze = 15, key = "settings-2")
        assertTrue(ledger.queueOptOut(ns, joined, "optout-1", t0))
        assertEquals(listOf(first.id), rows().map { it.id }, "what waited, never sent, goes with the leave")
        assertNull(ledger.wantedParticipating(ns, alarm), "the last choice is the leave")
        assertEquals(listOf("ALARM_WRITE"), due().map { it.kind }, "the leave waits for what is on its way")
        ledger.completeParticipationWrite(ns, first.id, joined.copy(revision = 4, snoozeMinutes = 10))
        val leave = due().single()
        assertEquals("OPT_OUT" to "optout-1:r4", leave.kind to leave.idempotency_key)
        assertTrue(ledger.optOutPending(ns, alarm), "not dropped as a change elsewhere")
    }

    /** Saved, left, joined again before the save was answered: the join waits for the leave's answer, whatever the save's said. */
    @Test fun aJoinBehindALeaveBehindASaveWaitsForTheLeave() {
        save(snooze = 10)
        val first = rows().single()
        ledger.queueOptOut(ns, joined, "optout-1", t0)
        ledger.writeJoin(ns, alarm, user, "join-1", t0)
        assertEquals(true, ledger.wantedParticipating(ns, alarm))
        ledger.completeParticipationWrite(ns, first.id, joined.copy(revision = 4, snoozeMinutes = 10))
        assertEquals(1, rows().size, "the join stays though the answer says joined: the leave comes first")
        val leave = due().single()
        assertEquals("OPT_OUT", leave.kind)
        ledger.completeOptOut(ns, leave.id, revoked.copy(optedIn = false, revision = 6, snoozeMinutes = 10))
        val join = due().single()
        assertEquals(true to 6L, body(join).optedIn to body(join).baseRevision)
    }

    /** Not taking part, the length still is mine: a write that keeps me out and the consents off (the server ignores the rest). */
    @Test fun theLengthWhileNotTakingPart() {
        val out = joined.copy(optedIn = false, revision = 4, dismissScope = self, allowRemoteDismiss = false, dismissConsentEpoch = 3)
        ledger.saveConsent(ns, LocalConsent(out))
        assertTrue(save(snooze = 10, dismiss = self))
        assertEquals(ParticipationUpdate(false, 10, self, self, false, false, 4), body(rows().single()))
    }

    private val out = joined.copy(optedIn = false, revision = 4, dismissScope = self, allowRemoteDismiss = false, dismissConsentEpoch = 3)
    private val wish = JoinWish(snoozeMinutes = 15, dismissScope = all, allowRemoteDismiss = true)

    /** Gemini review 2-1a: my settings are no join: left elsewhere meanwhile, they give way (D6) and taking part is not brought back. */
    @Test fun aSaveGivesWayToALeaveElsewhere() {
        save(snooze = 10)
        assertTrue(ledger.refuseAlarmWrite(ns, rows().single().id, DraftPolicy.Outcome.Conflict, null, out.copy(revision = 6), t0, userId = user))
        assertTrue(rows().isEmpty(), "not sent again")
        assertEquals(false, consent().confirmed.optedIn)
    }

    /** Gemini review 2-1b: a grant refused by a 409 is never sent again on the newer revision: asked again, whatever the server now says. */
    @Test fun aGrantRefusedByALeaveElsewhereIsNotSentAgain() {
        ledger.grantConsentLocally(ns, alarm, user, setOf(ActionType.SNOOZE))
        save()
        assertTrue(ledger.refuseAlarmWrite(ns, rows().single().id, DraftPolicy.Outcome.Conflict, null, out.copy(revision = 6), t0, userId = user))
        assertTrue(rows().isEmpty())
        assertNull(consent().pendingGrant)
        assertEquals(setOf(ActionType.SNOOZE), consent().unmet, "재동의 미반영")
    }

    /** A join's 409: only taking part goes again (consents off, scopes mine, the server's length); the consent it carried is asked for again. */
    @Test fun aJoinsConflictSendsAgainOnlyTakingPart() {
        ledger.saveConsent(ns, LocalConsent(out))
        ledger.writeJoin(ns, alarm, user, "join-1", t0, wish)
        val server = out.copy(revision = 6, snoozeMinutes = 10)
        assertTrue(ledger.refuseAlarmWrite(ns, rows().single().id, DraftPolicy.Outcome.Conflict, null, server, t0, userId = user))
        val again = rows().single()
        assertEquals(ParticipationUpdate(true, 10, self, self, false, false, 6), body(again), "no consent on a newer base")
        assertEquals(setOf(ActionType.DISMISS), consent().unmet, "shown, to ask from the first step")
        assertTrue(ledger.completeParticipationWrite(ns, again.id, server.copy(revision = 7, optedIn = true)))
        assertEquals(true, consent().confirmed.optedIn)
        assertEquals(setOf(ActionType.DISMISS), consent().unmet, "until an explicit save")
    }

    /** Joined elsewhere meanwhile, or refused for good: the join ends, its consent asked for again all the same. */
    @Test fun aJoinsConsentRefusedAnyWayIsAskedAgain() {
        ledger.saveConsent(ns, LocalConsent(out))
        ledger.writeJoin(ns, alarm, user, "join-1", t0, wish)
        assertTrue(ledger.refuseAlarmWrite(ns, rows().single().id, DraftPolicy.Outcome.Conflict, null, out.copy(revision = 6, optedIn = true), t0, userId = user))
        assertTrue(rows().isEmpty())
        assertEquals(setOf(ActionType.DISMISS), consent().unmet)
        ledger.writeJoin(ns, alarm, user, "join-2", t0, JoinWish(allowRemoteSnooze = true))
        assertTrue(ledger.refuseAlarmWrite(ns, rows().single().id, DraftPolicy.Outcome.Rejected("NOT_FOUND"), null, null, t0, status = 404, userId = user))
        assertEquals(ActionType.entries.toSet(), consent().unmet)
    }

    /** Turned off behind its join: what was asked no longer stands, nothing to ask again. */
    @Test fun aJoinWithdrawnLeavesNoConsentToAskAgain() {
        ledger.saveConsent(ns, LocalConsent(out))
        ledger.writeJoin(ns, alarm, user, "join-1", t0, wish)
        ledger.writeJoinWithdrawn(ns, alarm, user, "join-2", t0)
        assertTrue(ledger.refuseAlarmWrite(ns, rows().first().id, DraftPolicy.Outcome.Conflict, null, out.copy(revision = 6), t0, userId = user))
        assertTrue(rows().isEmpty() && consent().unmet.isEmpty())
    }

    /** A consent taken makes the old refusal of it moot. */
    @Test fun aConsentTakenIsNoLongerUnmet() {
        ledger.saveConsent(ns, LocalConsent(out, unmet = setOf(ActionType.DISMISS)))
        ledger.writeJoin(ns, alarm, user, "join-1", t0, wish)
        assertTrue(ledger.completeParticipationWrite(ns, rows().single().id, joined.copy(revision = 5, dismissConsentEpoch = 4)))
        assertTrue(consent().unmet.isEmpty())
    }

    /** My own leave's answer: the two-step yes still stands on it. Another's change in its place: only taking part goes, as after a 409. */
    @Test fun aJoinBehindALeaveKeepsItsConsentOnlyOnThatLeavesOwnAnswer() {
        ledger.queueOptOut(ns, joined, "optout-1", t0)
        ledger.writeJoin(ns, alarm, user, "join-1", t0, wish)
        val own = ConsentPolicyOwnLeave()
        ledger.completeOptOut(ns, due().single().id, own)
        val kept = body(due().single())
        assertEquals(Triple(true, 4L, 15), Triple(kept.allowRemoteDismiss, kept.baseRevision, kept.snoozeMinutes))
        assertTrue(consent().unmet.isEmpty())
    }

    @Test fun aJoinBehindALeaveDropsItsConsentOnAChangeElsewhere() {
        ledger.queueOptOut(ns, joined, "optout-1", t0)
        ledger.writeJoin(ns, alarm, user, "join-1", t0, wish)
        ledger.applyServerConsent(ns, out.copy(revision = 8, snoozeMinutes = 10))
        assertEquals(ParticipationUpdate(true, 10, self, self, false, false, 8), body(due().single()))
        assertEquals(setOf(ActionType.DISMISS), consent().unmet)
    }

    /** What the server has after this device's leave of [joined]: one write, both consents off, the epochs of what really went off. */
    private fun ConsentPolicyOwnLeave() = app.larmu.shared.domain.ConsentPolicy.revoke(joined, ActionType.entries.toSet()).copy(optedIn = false, revision = joined.revision + 1)

    /** Gemini review 2-2i: reconnecting, the leave comes forward, so what holds it comes too; a write with no leave behind it keeps its backoff. */
    @Test fun whatHoldsALeaveComesForwardWithIt() {
        save(snooze = 10)
        val first = rows().single()
        val later = t0 + 1.hours
        ledger.fail(first.id, 503, "DOWN", later)
        ledger.queueOptOut(ns, joined, "optout-1", t0)
        assertTrue(ledger.due(ns, t0).isEmpty(), "both wait")
        ledger.expediteRevocations(ns, t0)
        assertEquals(listOf(first.id), ledger.due(ns, t0).map { it.id })
        ledger.completeParticipationWrite(ns, first.id, joined.copy(revision = 4, snoozeMinutes = 10))
        assertEquals("OPT_OUT", ledger.due(ns, t0).single().kind)

        val other = "8c9e6679-7425-40de-944b-e07fc1f90ae8"
        ledger.saveConsent(ns, LocalConsent(joined.copy(alarmId = other)))
        ledger.writeMySettings(ns, other, user, 10, all, self, "settings-3", t0)
        val alone = db.syncQueries.selectOpenWrites(ns, "p:$other").executeAsOne()
        ledger.fail(alone.id, 503, "DOWN", later)
        ledger.expediteRevocations(ns, t0)
        assertTrue(ledger.due(ns, t0).none { it.id == alone.id }, "no leave behind it: its backoff stays")
    }

    /**
     * The answer that never came may have been taken: signed out before it could be asked again, the write stays with the leave —
     * its answer after the next login moves the leave, or the leave would meet a 409 on the old base and the alarm ring again.
     */
    @Test fun aWriteHoldingALeaveSurvivesALogoutWithIt() {
        save(snooze = 10)
        val first = rows().single()
        ledger.fail(first.id, null, "NO_ANSWER", t0)
        ledger.queueOptOut(ns, joined, "optout-1", t0)
        val other = "8c9e6679-7425-40de-944b-e07fc1f90ae8"
        ledger.writeJoin(ns, other, user, "join-other", t0)
        assertEquals(0L, ledger.logoutWarning(ns).let { w -> w.drafts - 1 }, "what stays is no draft lost: only the other alarm's")
        ledger.purgeNamespace(ns)
        assertEquals(first.idempotency_key, rows().single().idempotency_key, "the same request, to be asked again")
        assertTrue(db.syncQueries.selectOpenWrites(ns, "p:$other").executeAsList().isEmpty(), "nothing holds on that one: it goes as before")
        ledger.saveSession(Session(ns, null, user, "android-1", 2, null, null))
        assertTrue(ledger.completeParticipationWrite(ns, due().single().id, joined.copy(revision = 4, snoozeMinutes = 10)))
        val leave = due().single()
        assertEquals("OPT_OUT" to "optout-1:r4", leave.kind to leave.idempotency_key)
    }

    /** The write's answer was lost and the sync brought its effect: that is ours, not a change elsewhere — the leave moves past it (no D6). */
    @Test fun aLeaveMovesPastItsOwnWriteTheSyncBroughtFirst() {
        save(snooze = 10)
        ledger.queueOptOut(ns, joined, "optout-1", t0)
        ledger.applyServerConsent(ns, joined.copy(revision = 4, snoozeMinutes = 10))
        assertTrue(ledger.optOutPending(ns, alarm), "not dropped")
        assertEquals("optout-1:r4", db.syncQueries.selectOpenOptOut(ns, alarm).executeAsOne().idempotency_key)
        ledger.applyServerConsent(ns, joined.copy(revision = 5, snoozeMinutes = 15))
        assertFalse(ledger.optOutPending(ns, alarm), "another length: elsewhere, D6")
    }

    /** Gemini review 2-2ii: a write held behind an earlier revoke was never sent: leaving ends it too, nothing to wait for. */
    @Test fun aLeaveEndsAWriteThatWasNeverSent() {
        revokeDismiss()
        save(snooze = 10)
        ledger.queueOptOut(ns, joined, "optout-1", t0)
        assertTrue(rows().isEmpty())
        assertEquals(listOf("CONSENT_REVOKE"), due().map { it.kind })
    }

    /** Behind a refused revoke it may have gone: it stays, and the leave moves past its answer. */
    @Test fun aLeaveKeepsAWriteBehindARefusedRevoke() {
        revokeDismiss()
        save(snooze = 10)
        ledger.fail(revokeRow().id, 422, "REFUSED", t0)
        ledger.queueOptOut(ns, joined, "optout-1", t0)
        assertEquals(1, rows().size)
    }

    /** Gemini review 3: the leave given way to a change elsewhere: the join behind it ends with it (the server has me in), its consent asked for again. */
    @Test fun aJoinEndsWithALeaveDroppedForAChangeElsewhere() {
        ledger.queueOptOut(ns, joined, "optout-1", t0)
        ledger.writeJoin(ns, alarm, user, "join-1", t0, JoinWish(allowRemoteSnooze = true))
        ledger.applyServerConsent(ns, joined.copy(revision = 4, snoozeMinutes = 15))
        assertFalse(ledger.optOutPending(ns, alarm))
        assertTrue(rows().isEmpty(), "not left waiting on the old base")
        assertEquals(setOf(ActionType.SNOOZE), consent().unmet)
    }

    /** Gemini review 3: a revoke's answer leaves a join as it is: what it carries was chosen after that revoke. */
    @Test fun aRevokesAnswerLeavesAJoinAlone() {
        revokeDismiss()
        ledger.writeJoin(ns, alarm, user, "join-1", t0, wish)
        val before = rows().single()
        ledger.completeConsentRevoke(ns, revokeRow().id, revoked)
        val after = rows().single()
        assertEquals(before.idempotency_key to before.payload, after.idempotency_key to after.payload)
    }

    /** Gemini review 3: a server value during a revoke does not end a join held behind it: its 409 ends it, and says what was not taken. */
    @Test fun aServerValueLeavesAJoinHeldBehindARevokeAlone() {
        ledger.saveConsent(ns, LocalConsent(out.copy(allowRemoteSnooze = false)))
        ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.SNOOZE), "revoke-1", t0)
        ledger.writeJoin(ns, alarm, user, "join-1", t0, JoinWish(allowRemoteSnooze = true))
        val server = out.copy(revision = 6, optedIn = true)
        ledger.applyServerConsent(ns, server)
        assertEquals(1, rows().size)
        assertTrue(body(rows().single()).allowRemoteSnooze)
        assertTrue(ledger.refuseAlarmWrite(ns, rows().single().id, DraftPolicy.Outcome.Conflict, null, server, t0, userId = user))
        assertEquals(setOf(ActionType.SNOOZE), consent().unmet)
    }

    /** What the combinations found: my settings behind a leave go only on that leave's own answer — otherwise the server's value stands (D6). */
    @Test fun settingsBehindALeaveGoOnlyOnItsOwnAnswer() {
        ledger.queueOptOut(ns, joined, "optout-1", t0)
        assertTrue(save(snooze = 10, dismiss = self))
        assertEquals(false, body(rows().single()).optedIn)
        ledger.applyServerConsent(ns, joined.copy(revision = 4, snoozeMinutes = 15))
        assertFalse(ledger.optOutPending(ns, alarm))
        assertTrue(rows().isEmpty(), "taken back in elsewhere: this would have left again")
    }

    @Test fun settingsBehindALeaveEndWhenLeftElsewhere() {
        ledger.queueOptOut(ns, joined, "optout-1", t0)
        save(snooze = 10, dismiss = self)
        ledger.applyServerConsent(ns, out.copy(revision = 9, snoozeMinutes = 15))
        assertTrue(rows().isEmpty())
    }

    @Test fun settingsBehindALeaveGoOnItsOwnAnswer() {
        ledger.queueOptOut(ns, joined, "optout-1", t0)
        save(snooze = 10, dismiss = self)
        ledger.completeOptOut(ns, due().single().id, app.larmu.shared.domain.ConsentPolicy.revoke(joined, ActionType.entries.toSet()).copy(optedIn = false, revision = 4))
        assertEquals(4L to 10, body(due().single()).let { it.baseRevision to it.snoozeMinutes })
    }

    /** Saved, then left with the same length: nothing to add behind the leave. */
    @Test fun nothingNewBehindALeaveWhenNothingChanged() {
        save(snooze = 10)
        ledger.queueOptOut(ns, joined, "optout-1", t0)
        assertFalse(save(snooze = 5, dismiss = self, key = "settings-2"), "the leave's body keeps the length it has")
        assertEquals(1, rows().size)
    }

    /** The server restored: a leave already not there ends and the join behind it is taking part only; a provisional grant is asked for again and leaves its write. */
    @Test fun aRestoredServerSettlesWhatWaited() {
        ledger.queueOptOut(ns, joined, "optout-1", t0)
        ledger.writeJoin(ns, alarm, user, "join-1", t0, wish)
        ledger.replaceServerConsent(ns, out.copy(revision = 2, snoozeMinutes = 10))
        assertFalse(ledger.optOutPending(ns, alarm))
        assertEquals(ParticipationUpdate(true, 10, self, self, false, false, 2), body(due().single()))
        assertEquals(setOf(ActionType.DISMISS), consent().unmet)
    }

    @Test fun aRestoredServerAsksAgainForAProvisionalGrant() {
        ledger.grantConsentLocally(ns, alarm, user, setOf(ActionType.SNOOZE))
        save(dismiss = all)
        val restored = joined.copy(revision = 2)
        ledger.replaceServerConsent(ns, restored)
        assertNull(consent().pendingGrant)
        assertEquals(setOf(ActionType.SNOOZE), consent().unmet)
        assertTrue(rows().isEmpty(), "nothing else in it: it ends, its consent never sent")
    }

    /** An answer to a request the row no longer is (moved on while it was on its way): that refusal says nothing about the row. */
    @Test fun aFailureOfTheRequestBeforeTheMoveLeavesTheRow() {
        ledger.queueOptOut(ns, joined, "optout-1", t0)
        val sent = db.syncQueries.selectOpenOptOut(ns, alarm).executeAsOne()
        ledger.applyServerConsent(ns, revoked)
        assertFalse(ledger.fail(sent.id, 409, "REVISION_CONFLICT", t0, sentKey = sent.idempotency_key))
        val moved = db.syncQueries.selectOpenOptOut(ns, alarm).executeAsOne()
        assertEquals("PENDING" to "optout-1:r4", moved.status to moved.idempotency_key)
        assertEquals(0, moved.attempt)
    }

    /** The consent granted elsewhere meanwhile: the write held behind a revoke has nothing left to ask, and "확인 대기" does not outlive it. */
    @Test fun aGrantTheServerAlreadyHasEndsWithItsWrite() {
        revokeDismiss()
        ledger.grantConsentLocally(ns, alarm, user, setOf(ActionType.SNOOZE))
        save(dismiss = self)
        ledger.applyServerConsent(ns, joined.copy(revision = 4, allowRemoteSnooze = true, snoozeConsentEpoch = 1))
        assertTrue(rows().isEmpty())
        assertNull(consent().pendingGrant)
        assertTrue(consent().unmet.isEmpty())
    }

    /** S1-d9 re-review 2: the revoke's answer carries the server's opt-in time (not kept here): the write still moves past it. */
    @Test fun withTheOptInTimeAWriteStillMovesPastTheRevoke() {
        revokeDismiss()
        assertTrue(save(snooze = 10, dismiss = all))
        ledger.completeConsentRevoke(ns, revokeRow().id, revoked.copy(optedInAt = Instant.parse("2026-11-01T21:00:00Z")))
        val moved = due().single()
        assertEquals(4L to "settings-1:r4", body(moved).baseRevision to moved.idempotency_key, "rebased, not sent on 3 for a 409")
    }
}
