package app.larmu.storage

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.ConsentPolicy
import app.larmu.shared.domain.LocalConsent
import app.larmu.shared.domain.Participation
import app.larmu.shared.protocol.ParticipationUpdate
import app.larmu.shared.protocol.ProtocolJson
import kotlinx.datetime.Instant
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

/**
 * Leaving a group alarm in the ledger (v9, I3 start condition A4 review M2): the OPT_OUT row is queued with the alarm's consent
 * revokes, waits for them, moves past their answer (they bump the participation revision it is based on), ends with its own
 * answer, and gives way to a server value changed elsewhere (D6). It survives a logout like the revocations and counts in the
 * logout warning.
 */
@OptIn(RevocationOutboxApi::class)
class OptOutLedgerTest {
    private val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { AlarmDatabase.Schema.create(it) }
    private val db = AlarmDatabase(driver)
    private val ledger = LocalLedger(db)
    private val ns = "account:22222222-2222-4222-8222-222222222222"
    private val user = "11111111-1111-4111-8111-111111111111"
    private val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
    private val t0 = Instant.parse("2026-10-25T06:00:00Z")

    /** Joined at revision 3 with remote dismiss allowed for the group. */
    private val joined = Participation(alarm, user, true, 3, 1, 10, ActionScope.CONSENTED_GROUP, ActionScope.SELF_DEVICES,
        allowRemoteDismiss = true, dismissConsentEpoch = 2)
    /** What the server has after our dismiss revoke: consent off, scope SELF, a new epoch, revision + 1. */
    private val revoked = joined.copy(revision = 4, dismissScope = ActionScope.SELF_DEVICES, allowRemoteDismiss = false, dismissConsentEpoch = 3)

    init { ledger.saveSession(Session(ns, null, user, "android-1", 1, null, null)) } // signed in (a purge removes it, like a logout)

    @AfterTest fun close() = driver.close()

    /** The engine's opt-out: the revoke and the leave in one transaction. */
    private fun leave() = ledger.inTransaction {
        ledger.revokeConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS), "revoke-key-1", t0)
        ledger.queueOptOut(ns, joined, "optout-key-1", t0)
    }

    private fun due() = ledger.due(ns, t0 + 1.hours).map { it.kind }
    /** The open opt-out, due or held. */
    private fun optOutRow() = db.syncQueries.selectOpenOptOut(ns, alarm).executeAsOne()
    private fun base(row: Outbox) = ProtocolJson.tolerant.decodeFromString(ParticipationUpdate.serializer(), row.payload)
    private fun revokeRow() = ledger.due(ns, t0 + 1.hours).single { it.kind == "CONSENT_REVOKE" }
    private fun status(key: String) = driver.executeQuery(null, "SELECT status, last_error FROM outbox WHERE idempotency_key LIKE '$key%'", { c ->
        c.next(); app.cash.sqldelight.db.QueryResult.Value("${c.getString(0)}|${c.getString(1)}")
    }, 0).value

    @Test fun theLeaveWaitsForItsRevokeThenMovesPastItsAnswerAndEndsWithItsOwn() {
        ledger.saveConsent(ns, LocalConsent(joined))
        assertTrue(leave())
        assertTrue(ledger.optOutPending(ns, alarm))
        assertFalse(ledger.queueOptOut(ns, joined, "optout-key-2", t0), "one open leave per alarm")
        assertEquals(listOf("CONSENT_REVOKE"), due(), "held behind the alarm's unsent revoke")
        val body = base(optOutRow())
        assertEquals(ParticipationUpdate(false, 10, ActionScope.SELF_DEVICES, ActionScope.SELF_DEVICES, false, false, 3), body)

        ledger.completeConsentRevoke(ns, revokeRow().id, revoked)
        val moved = optOutRow()
        assertEquals(4, base(moved).baseRevision, "past our own revoke: the revision it bumped is the base now")
        assertEquals("optout-key-1:r4", moved.idempotency_key, "a new body, a new key")

        ledger.completeOptOut(ns, moved.id, revoked.copy(optedIn = false, revision = 5, snoozeConsentEpoch = 1))
        assertFalse(ledger.optOutPending(ns, alarm))
        assertEquals(false, ledger.loadConsent(ns, alarm, user)!!.confirmed.optedIn, "the answer is the confirmed value")
        assertEquals(emptyList(), due())
    }

    /** The revoke's answer got lost and the sync brought its change first: the same move, and the late answer changes nothing. */
    @Test fun theSyncMayBringOurRevokeFirst() {
        ledger.saveConsent(ns, LocalConsent(joined))
        leave()
        ledger.applyServerConsent(ns, revoked)
        assertEquals(4, base(optOutRow()).baseRevision)
        ledger.completeConsentRevoke(ns, revokeRow().id, revoked)
        assertEquals(4, base(optOutRow()).baseRevision)
        assertEquals("optout-key-1:r4", optOutRow().idempotency_key)
    }

    /** D6: changed elsewhere — joined again (two changes), another interval — the leave goes and the server value stands. */
    @Test fun aServerValueChangedElsewhereDropsTheLeave() {
        for ((name, server) in listOf(
            "joined again elsewhere (left and joined: two revisions)" to revoked.copy(revision = 5),
            "another interval" to joined.copy(revision = 4, snoozeMinutes = 5),
            "consent turned on elsewhere" to joined.copy(revision = 4, allowRemoteSnooze = true, snoozeConsentEpoch = 1),
        )) {
            JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d ->
                AlarmDatabase.Schema.create(d)
                val l = LocalLedger(AlarmDatabase(d))
                l.saveConsent(ns, LocalConsent(joined))
                l.queueOptOut(ns, joined, "optout-key-1", t0)
                l.applyServerConsent(ns, server)
                assertFalse(l.optOutPending(ns, alarm), name)
                assertTrue(l.due(ns, t0 + 1.hours).isEmpty(), name)
            }
        }
    }

    /** Left elsewhere too: the server has it already, the row ends without being sent. */
    @Test fun leftElsewhereEndsTheRow() {
        ledger.saveConsent(ns, LocalConsent(joined))
        ledger.queueOptOut(ns, joined, "optout-key-1", t0)
        ledger.applyServerConsent(ns, revoked.copy(optedIn = false, revision = 7))
        assertFalse(ledger.optOutPending(ns, alarm))
        assertEquals("DONE|null", status("optout-key-1"))
    }

    /** Only a leave still held behind the revoke queued before it was certainly never sent: nothing marks a row handed to the sender. */
    @Test fun joiningAgainCancelsOnlyALeaveHeldBehindItsRevoke() {
        ledger.saveConsent(ns, LocalConsent(joined))
        leave()
        assertTrue(ledger.cancelOptOut(ns, alarm))
        assertFalse(ledger.optOutPending(ns, alarm))
        assertFalse(ledger.cancelOptOut(ns, alarm), "nothing left")
        ledger.fail(revokeRow().id, 422, "REFUSED", t0)
        ledger.queueOptOut(ns, joined, "optout-key-2", t0)
        assertFalse(ledger.cancelOptOut(ns, alarm), "a refused revoke holds nothing: the leave may be on its way")
        assertTrue(ledger.optOutPending(ns, alarm))
    }

    /**
     * Gemini review 1: never tried is not never sent. On again while the leave is on its way: its 200 still ends the row and is
     * taken, and the join waits for it and goes on the revision it gave — not a 409, and no leave lost.
     */
    @Test fun aJoinWhileTheLeaveMayBeOnItsWayGoesOnItsAnswer() {
        ledger.saveConsent(ns, LocalConsent(joined))
        ledger.queueOptOut(ns, joined, "optout-key-1", t0)
        val onItsWay = optOutRow()
        assertEquals(0, onItsWay.attempt)
        assertFalse(ledger.cancelOptOut(ns, alarm), "it may have reached the server")
        assertTrue(ledger.writeJoin(ns, alarm, user, "join-key-1", t0))
        assertEquals(listOf("OPT_OUT"), due(), "the join waits for it")

        ledger.completeOptOut(ns, onItsWay.id, revoked.copy(optedIn = false, revision = 5))
        assertEquals(5, ledger.loadConsent(ns, alarm, user)!!.confirmed.revision, "the leave's answer was taken")
        val join = ledger.due(ns, t0 + 1.hours).single()
        assertEquals("ALARM_WRITE", join.kind)
        val sent = ProtocolJson.tolerant.decodeFromString(app.larmu.shared.protocol.AlarmWrite.serializer(), join.payload)
        assertEquals(5L to 5L, sent.baseRevision to sent.participation!!.baseRevision, "on the revision the leave gave")
        assertTrue(ledger.completeParticipationWrite(ns, join.id, revoked.copy(optedIn = true, revision = 6)))
        assertEquals(true, ledger.loadConsent(ns, alarm, user)!!.confirmed.optedIn, "joined, as chosen last")
    }

    /** The leave's own change came first through the sync, or it was made elsewhere: the join goes on that revision too. */
    @Test fun aJoinFollowsALeaveTheSyncBroughtFirst() {
        ledger.saveConsent(ns, LocalConsent(joined))
        ledger.queueOptOut(ns, joined, "optout-key-1", t0)
        ledger.writeJoin(ns, alarm, user, "join-key-1", t0)
        ledger.applyServerConsent(ns, revoked.copy(optedIn = false, revision = 5))
        assertFalse(ledger.optOutPending(ns, alarm))
        val sent = ProtocolJson.tolerant.decodeFromString(app.larmu.shared.protocol.AlarmWrite.serializer(), ledger.due(ns, t0 + 1.hours).single().payload)
        assertEquals(5L, sent.participation!!.baseRevision)
    }

    /** A refused revoke has reached the server (PRD 6.4 해석): it no longer holds the leave, which may go and meet the server. */
    @Test fun aRefusedRevokeNoLongerHoldsTheLeave() {
        ledger.saveConsent(ns, LocalConsent(joined))
        leave()
        ledger.fail(revokeRow().id, 422, "REFUSED", t0)
        assertEquals(listOf("CONSENT_REVOKE", "OPT_OUT"), due())
    }

    @Test fun theLeaveSurvivesALogoutAndCountsInTheWarning() {
        ledger.saveConsent(ns, LocalConsent(joined))
        leave()
        assertEquals(LogoutWarning(0, 1, 1), ledger.logoutWarning(ns))
        ledger.purgeNamespace(ns)
        assertTrue(ledger.optOutPending(ns, alarm), "kept for the same account's next login, like the revocations")
        assertEquals(LogoutWarning(0, 1, 1), ledger.logoutWarning(ns))
    }


    // ---------------- I3 review (1st): the rules of following the server ----------------

    /** Both consents on: leaving revokes BOTH, whose answer is two changes (+2, ConsentPolicy.revoke) — still only ours, so it moves. */
    @Test fun leavingWithBothConsentsMovesPastTheBothRevoke() {
        val both = joined.copy(allowRemoteSnooze = true, snoozeConsentEpoch = 4, snoozeScope = ActionScope.CONSENTED_GROUP)
        ledger.saveConsent(ns, LocalConsent(both))
        ledger.inTransaction {
            ledger.revokeConsentLocally(ns, alarm, user, ActionType.entries.toSet(), "revoke-key-1", t0)
            ledger.queueOptOut(ns, both, "optout-key-1", t0)
        }
        val answer = ConsentPolicy.revoke(both, ActionType.entries.toSet())
        assertEquals(5, answer.revision, "one change per consent")
        ledger.completeConsentRevoke(ns, revokeRow().id, answer)
        assertTrue(ledger.optOutPending(ns, alarm), "not given up")
        assertEquals(5, base(optOutRow()).baseRevision)
        assertEquals(listOf("OPT_OUT"), due(), "and it goes now")
    }

    /** D6: a scope changed elsewhere with the consents kept is not a revoke — the leave gives way (the scope is not "ours"). */
    @Test fun aScopeChangedElsewhereIsNotOurRevoke() {
        val both = joined.copy(allowRemoteSnooze = true, snoozeConsentEpoch = 4)
        ledger.saveConsent(ns, LocalConsent(both))
        ledger.queueOptOut(ns, both, "optout-key-1", t0)
        ledger.applyServerConsent(ns, both.copy(revision = 4, snoozeScope = ActionScope.CONSENTED_GROUP))
        assertFalse(ledger.optOutPending(ns, alarm))
        assertTrue(status("optout-key-1").startsWith("DEAD|SUPERSEDED"), status("optout-key-1"))
    }

    /** Logged out with the leave and its revoke queued, then the same account back: the revoke's answer still moves the leave. */
    @Test fun aLeaveSurvivesALogoutAndGoesAfterItsRevokeOnTheNextLogin() {
        ledger.saveConsent(ns, LocalConsent(joined))
        leave()
        ledger.purgeNamespace(ns)
        assertEquals(joined, ledger.loadConsent(ns, alarm, user)?.confirmed, "the confirmed copy the queued rows were based on stays with them")
        ledger.saveSession(Session(ns, null, user, "android-1", 2, null, null)) // the same account signs in again
        ledger.completeConsentRevoke(ns, revokeRow().id, revoked) // resume() after the login, before any snapshot
        assertEquals(4, base(optOutRow()).baseRevision)
        assertEquals(listOf("OPT_OUT"), due())
    }

    /** A moved leave is a new request: tried afresh, due now; a reconnect brings it forward like the revocations. */
    @Test fun aMovedLeaveStartsAfreshAndAReconnectBringsItForward() {
        ledger.saveConsent(ns, LocalConsent(joined))
        ledger.queueOptOut(ns, joined, "optout-key-1", t0)
        ledger.fail(optOutRow().id, null, "offline", t0 + 6.hours)
        assertTrue(due().isEmpty(), "waiting out its backoff")
        assertEquals(1L, ledger.expediteRevocations(ns, t0), "a reconnect brings it forward")
        assertEquals(listOf("OPT_OUT"), due())
        ledger.fail(optOutRow().id, 503, "UNAVAILABLE", t0 + 6.hours)
        ledger.applyServerConsent(ns, revoked) // a revoke from the web: the leave moves
        val moved = optOutRow()
        assertEquals(Triple(0L, null as String?, true), Triple(moved.attempt, moved.last_error, moved.next_attempt_at_ms <= t0.toEpochMilliseconds()))
    }

    /** I3 review 3: an opt-out ends only with its answer read — never as a bare 2xx. */
    @Test fun anOptOutNeverEndsWithoutItsAnswer() {
        ledger.saveConsent(ns, LocalConsent(joined))
        ledger.queueOptOut(ns, joined, "optout-key-1", t0)
        assertFails { ledger.complete(optOutRow().id) }
        assertTrue(ledger.optOutPending(ns, alarm))
    }

    /** S1-d5: a deleted account sends nothing ever again — its queued rows and their copies go with the rest. */
    @Test fun aDeletedAccountLeavesNothingQueued() {
        ledger.saveConsent(ns, LocalConsent(joined))
        leave()
        ledger.purgeNamespace(ns, keepQueued = false)
        assertFalse(ledger.optOutPending(ns, alarm))
        assertTrue(due().isEmpty())
        assertEquals(LogoutWarning(0, 0, 0), ledger.logoutWarning(ns))
        assertEquals(null, ledger.loadConsent(ns, alarm, user))
    }

    // ---------------- I3 re-review Lows ----------------

    /** L1: our own grant's late answer (base+1, written before the leave) is ours: the leave moves past it, it is not given up. */
    @Test fun ourGrantsLateAnswerMovesTheLeave() {
        val off = joined.copy(allowRemoteDismiss = false, dismissScope = ActionScope.SELF_DEVICES)
        ledger.saveConsent(ns, LocalConsent(off))
        ledger.grantConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS)) // sent as a CAS on revision 3 …
        ledger.queueOptOut(ns, off, "optout-key-1", t0)                          // … then the leave
        ledger.acceptConsentGrant(ns, off.copy(revision = 4, allowRemoteDismiss = true, dismissConsentEpoch = 3)) // the grant's 200
        assertTrue(ledger.optOutPending(ns, alarm), "our own write: not given up")
        assertEquals(4, base(optOutRow()).baseRevision)
    }

    /** L2: the confirmed copy kept through a logout for a leave goes when that leave ends, if the namespace is gone. */
    @Test fun theCopyKeptForALeaveGoesWithIt() {
        ledger.saveConsent(ns, LocalConsent(joined))
        ledger.queueOptOut(ns, joined, "optout-key-1", t0)
        ledger.purgeNamespace(ns)
        assertTrue(ledger.loadConsent(ns, alarm, user) != null)
        ledger.completeOptOut(ns, optOutRow().id, joined.copy(optedIn = false, revision = 4))
        assertEquals(null, ledger.loadConsent(ns, alarm, user), "nothing of the signed-out account stays for it")
    }

    /** An opt-out's answer older than the confirmed copy (the sync came first): the leave still ends; the newer value stays. */
    @Test fun aStaleOptOutAnswerStillEndsTheLeave() {
        ledger.saveConsent(ns, LocalConsent(joined))
        ledger.queueOptOut(ns, joined, "optout-key-1", t0)
        val id = optOutRow().id
        ledger.applyServerConsent(ns, joined.copy(optedIn = false, revision = 6)) // left elsewhere meanwhile: the row ends (DONE)
        ledger.completeOptOut(ns, id, joined.copy(optedIn = false, revision = 4)) // then our own late answer
        assertFalse(ledger.optOutPending(ns, alarm))
        assertEquals(6, ledger.loadConsent(ns, alarm, user)!!.confirmed.revision, "the newer value stays")
        // And with the row still open: the stale answer ends it all the same.
        ledger.saveConsent(ns, LocalConsent(joined.copy(revision = 7)))
        ledger.queueOptOut(ns, joined.copy(revision = 7), "optout-key-2", t0)
        ledger.completeOptOut(ns, optOutRow().id, joined.copy(optedIn = false, revision = 5))
        assertFalse(ledger.optOutPending(ns, alarm))
        assertEquals(7, ledger.loadConsent(ns, alarm, user)!!.confirmed.revision)
    }

    /** I3-3 review L3: our grant's result reaching here through the sync first (before its 200) is ours too — the leave moves. */
    @Test fun ourGrantsResultFromTheSyncMovesTheLeave() {
        val off = joined.copy(allowRemoteDismiss = false, dismissScope = ActionScope.SELF_DEVICES)
        ledger.saveConsent(ns, LocalConsent(off))
        ledger.grantConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS))
        ledger.queueOptOut(ns, off, "optout-key-1", t0)
        ledger.applyServerConsent(ns, off.copy(revision = 4, allowRemoteDismiss = true, dismissConsentEpoch = 3)) // the CONSENT_CHANGED event
        assertTrue(ledger.optOutPending(ns, alarm), "not given up for our own grant")
        assertEquals(4, base(optOutRow()).baseRevision)
    }

    /**
     * I3-3 review L4: whether the copy kept for a leave goes is the app's answer (its session store), not the session row. An
     * account signed in before the ledger kept that row has none until the start's align, and its leave's answer keeps the copy.
     */
    @Test fun signedInWithoutASessionRowTheCopyStays() {
        val app = LocalLedger(db) { true } // the session store has the account
        db.syncQueries.purgeSession(ns) // signed in before I3-3: no row yet
        app.saveConsent(ns, LocalConsent(joined))
        app.queueOptOut(ns, joined, "optout-key-1", t0)
        app.completeOptOut(ns, optOutRow().id, joined.copy(optedIn = false, revision = 4))
        assertEquals(false, app.loadConsent(ns, alarm, user)?.confirmed?.optedIn, "its copy: the alarm's live one")
    }

    /** L3's limit: one write on the base that also turns something off is not our grant — the leave gives way (D6). */
    @Test fun aGrantWithMoreThanItIsNotOurs() {
        val off = joined.copy(allowRemoteDismiss = false, dismissScope = ActionScope.SELF_DEVICES, allowRemoteSnooze = true, snoozeConsentEpoch = 1)
        ledger.saveConsent(ns, LocalConsent(off))
        ledger.grantConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS))
        ledger.queueOptOut(ns, off, "optout-key-1", t0)
        ledger.applyServerConsent(ns, off.copy(revision = 4, allowRemoteDismiss = true, dismissConsentEpoch = 3, allowRemoteSnooze = false, snoozeConsentEpoch = 2))
        assertFalse(ledger.optOutPending(ns, alarm), "the server value stands")
    }

    /**
     * 2c54555 re-review N2: our grant is exactly the shared rule's result on the base (its types on, their epochs + 1, scopes
     * kept, one write): a write that also changed the snooze interval or a scope is not ours — the leave gives way (D6).
     */
    @Test fun aGrantWrittenWithOtherChangesIsNotOurs() {
        val off = joined.copy(allowRemoteDismiss = false, dismissScope = ActionScope.SELF_DEVICES)
        val ours = off.copy(revision = 4, allowRemoteDismiss = true, dismissConsentEpoch = 3)
        for ((label, server) in listOf("the interval too" to ours.copy(snoozeMinutes = 15), "a scope too" to ours.copy(dismissScope = ActionScope.CONSENTED_GROUP))) {
            val ns = "$ns:$label"
            ledger.saveConsent(ns, LocalConsent(off))
            ledger.grantConsentLocally(ns, alarm, user, setOf(ActionType.DISMISS))
            ledger.queueOptOut(ns, off, "optout-key-$label", t0)
            ledger.applyServerConsent(ns, server)
            assertFalse(ledger.optOutPending(ns, alarm), label)
        }
    }

    // ---------------- S1-d9 re-review 2: the server's opt-in time ----------------

    /** The time the member opted in (S1-d9), which the server sends and this copy does not keep: not a change. */
    private val optedInAt = Instant.parse("2026-10-24T21:00:00Z")

    /** An offline revoke then the leave: the revoke's answer carries the opt-in time — still our revoke, the leave moves past it. */
    @Test fun withTheOptInTimeTheLeaveStillMovesPastItsRevoke() {
        ledger.saveConsent(ns, LocalConsent(joined))
        leave()
        ledger.completeConsentRevoke(ns, revokeRow().id, revoked.copy(optedInAt = optedInAt))
        assertTrue(ledger.optOutPending(ns, alarm), "not SUPERSEDED: the alarm would ring on")
        val moved = optOutRow()
        assertEquals(4L to "optout-key-1:r4", base(moved).baseRevision to moved.idempotency_key)
        ledger.completeOptOut(ns, moved.id, revoked.copy(optedIn = false, revision = 5)) // opted out: the server has no time
        assertFalse(ledger.optOutPending(ns, alarm))
        assertEquals(false, ledger.loadConsent(ns, alarm, user)!!.confirmed.optedIn)
    }

    /** The same through the sync, and our grant judged with the time on it (grantedOnly). */
    @Test fun withTheOptInTimeOurRevokeAndOurGrantFromTheSyncAreOurs() {
        ledger.saveConsent(ns, LocalConsent(joined))
        leave()
        ledger.applyServerConsent(ns, revoked.copy(optedInAt = optedInAt))
        assertEquals(4, base(optOutRow()).baseRevision)

        val off = joined.copy(alarmId = "8d0f7780-8536-41ef-a55c-f18c2e301bf8", allowRemoteDismiss = false, dismissScope = ActionScope.SELF_DEVICES)
        ledger.saveConsent(ns, LocalConsent(off))
        ledger.grantConsentLocally(ns, off.alarmId, user, setOf(ActionType.DISMISS))
        ledger.queueOptOut(ns, off, "optout-key-2", t0)
        ledger.applyServerConsent(ns, off.copy(revision = 4, allowRemoteDismiss = true, dismissConsentEpoch = 3, optedInAt = optedInAt))
        assertTrue(ledger.optOutPending(ns, off.alarmId), "our own grant, with the time on it")
        assertEquals(4, base(db.syncQueries.selectOpenOptOut(ns, off.alarmId).executeAsOne()).baseRevision)
    }
}
