package app.larmu.storage

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.LocalConsent
import app.larmu.shared.domain.Participation
import app.larmu.shared.protocol.ParticipationUpdate
import app.larmu.shared.protocol.ProtocolJson
import kotlinx.datetime.Instant
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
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

    @Test fun joiningAgainCancelsOnlyALeaveNeverTried() {
        ledger.saveConsent(ns, LocalConsent(joined))
        ledger.queueOptOut(ns, joined, "optout-key-1", t0)
        assertTrue(ledger.cancelOptOut(ns, alarm))
        assertFalse(ledger.optOutPending(ns, alarm))
        assertFalse(ledger.cancelOptOut(ns, alarm), "nothing left")
        ledger.queueOptOut(ns, joined, "optout-key-2", t0)
        ledger.fail(optOutRow().id, null, "offline", t0)
        assertFalse(ledger.cancelOptOut(ns, alarm), "tried: it may have reached the server")
        assertTrue(ledger.optOutPending(ns, alarm))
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

}
