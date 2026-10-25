package app.larmu.shared

import app.larmu.shared.protocol.ApiStatus
import app.larmu.shared.protocol.ApiStatus.Kind
import kotlin.test.Test
import kotlin.test.assertEquals

/** P9: the one reading of HTTP answers (client, outbox ledger and, through the server golden, the web). */
class ApiStatusTest {
    @Test fun answersAreReadOnce() {
        val expected = mapOf(null to Kind.BACKOFF, 200 to Kind.OK, 201 to Kind.OK, 204 to Kind.OK, 304 to Kind.REJECTED, 400 to Kind.REJECTED,
            401 to Kind.REAUTH, 403 to Kind.TERMINAL, 404 to Kind.TERMINAL, 408 to Kind.BACKOFF, 409 to Kind.REJECTED, 410 to Kind.TERMINAL,
            422 to Kind.REJECTED, 429 to Kind.BACKOFF, 500 to Kind.BACKOFF, 503 to Kind.BACKOFF)
        expected.forEach { (status, kind) -> assertEquals(kind, ApiStatus.of(status), "$status") }
        // PRD 6.4 큐·삭제 + FR-025: what ends an outbox row, and which refusals keep a revocation queued.
        expected.keys.filter { it == null || it !in 200..299 }.forEach { status ->
            val kind = ApiStatus.of(status)
            assertEquals(kind == Kind.TERMINAL || kind == Kind.REJECTED, ApiStatus.endsRow(revocation = false, status), "ordinary $status")
            assertEquals(kind == Kind.TERMINAL, ApiStatus.endsRow(revocation = true, status), "revocation $status")
            assertEquals(kind == Kind.REJECTED, ApiStatus.refused(revocation = true, status), "refused $status")
            assertEquals(false, ApiStatus.refused(revocation = false, status))
            assertEquals(kind == Kind.REAUTH || kind == Kind.BACKOFF, ApiStatus.retried(status))
        }
    }

    /** S1-d5: of the 401s, only SESSION_REVOKED says “ended on purpose, do not renew”; the kind stays REAUTH for both. */
    @Test fun aRevokedSessionIsTheOne401NotToRenew() {
        assertEquals(true, ApiStatus.revokedSession(401, ApiStatus.SESSION_REVOKED))
        assertEquals(false, ApiStatus.revokedSession(401, "UNAUTHENTICATED"))
        assertEquals(false, ApiStatus.revokedSession(401, null))
        assertEquals(false, ApiStatus.revokedSession(403, ApiStatus.SESSION_REVOKED))
        assertEquals(false, ApiStatus.revokedSession(null, ApiStatus.SESSION_REVOKED))
        assertEquals(Kind.REAUTH, ApiStatus.of(401))
    }
}
