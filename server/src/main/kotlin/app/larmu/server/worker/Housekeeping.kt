package app.larmu.server.worker

import app.larmu.server.db.jdbc
import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.server.http.redacted
import app.larmu.server.service.App
import app.larmu.server.service.Rights
import app.larmu.server.service.SessionPolicy
import app.larmu.server.service.expirePairings
import app.larmu.server.service.sealLegacyReceipts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.datetime.Instant
import org.jetbrains.exposed.sql.Transaction
import org.slf4j.LoggerFactory
import java.io.File
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

/**
 * Background maintenance in the same JVM: rights jobs, revocation-journal export and retention (PRD 5.3: 기록 30일, 로그/감사 90일,
 * 90일 미접속 기기 비활성화; PRD 7.2: receipt 30일; M10 QR 페어링 24시간). The periods are the privacy policy's (docs/legal privacy 4):
 * a change here changes it. Every statement is batch-limited to keep transactions short.
 */
class Housekeeping(
    private val app: App,
    private val rights: Rights,
    private val metrics: WorkerMetrics?,
    private val interval: Duration = 60.seconds,
) {
    private val log = LoggerFactory.getLogger(Housekeeping::class.java)
    /** Receipts kept in clear before [app.larmu.server.service.ReceiptSeal]: sealed once per process start, then not scanned again. */
    @Volatile private var legacyReceiptsSealed = false

    fun start(scope: CoroutineScope): Job = scope.launch {
        while (isActive) {
            delay(interval)
            try { runOnce() } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                log.warn("housekeeping failed: {}", e.redacted())
            }
        }
    }

    suspend fun runOnce() {
        app.db.tx { with(rights) { completeExports() } }
        rights.processDeletions()
        val journalDir = app.config.revocationJournalDir?.let(::File)
        journalDir?.let { dir -> app.db.tx { with(rights) { exportJournal(dir) } } }
        val sealed = if (legacyReceiptsSealed) 0 else app.db.tx { sealLegacyReceipts(app.keys.receipt, LEGACY_SEAL_BATCH) }
        if (sealed < LEGACY_SEAL_BATCH) legacyReceiptsSealed = true
        if (sealed > 0) log.info("housekeeping sealed {} legacy receipts", sealed)
        val now = app.clock.now()
        val counts = app.db.tx {
            mapOf(
                "effectsExpired" to sqlUpdate("UPDATE remote_effects SET status = 'EXPIRED', updated_at = ? WHERE status = 'PENDING' AND expires_at <= ?", now, now),
                "receipts" to sqlUpdate("DELETE FROM action_receipts WHERE ctid IN (SELECT ctid FROM action_receipts WHERE created_at < ? LIMIT 5000)", now - 30.days),
                "events" to sqlUpdate(
                    """WITH del AS (
                           DELETE FROM sync_events WHERE (user_id, event_seq) IN
                               (SELECT user_id, event_seq FROM sync_events WHERE created_at < ? ORDER BY created_at, event_seq LIMIT 5000)
                           RETURNING user_id, event_seq)
                       UPDATE users u SET event_floor = GREATEST(u.event_floor, d.mx)
                       FROM (SELECT user_id, max(event_seq) AS mx FROM del GROUP BY user_id) d WHERE u.id = d.user_id""",
                    now - 30.days,
                ),
                "outbox" to sqlUpdate("DELETE FROM delivery_outbox WHERE ctid IN (SELECT ctid FROM delivery_outbox WHERE status IN ('sent','dead') AND created_at < ? LIMIT 5000)", now - 7.days),
                "occurrences" to sqlUpdate("DELETE FROM occurrences WHERE ctid IN (SELECT ctid FROM occurrences WHERE expires_at < ? LIMIT 2000)", now - 30.days),
                "audit" to sqlUpdate("DELETE FROM audit_events WHERE ctid IN (SELECT ctid FROM audit_events WHERE at < ? LIMIT 5000)", now - 90.days),
                // U14: a refreshed session's sealed answer is for a lost-answer replay within 2 minutes only.
                "refreshAnswers" to sqlUpdate("UPDATE sessions SET rotated_grant = NULL WHERE rotated_grant IS NOT NULL AND revoked_at < ?",
                    now - SessionPolicy.REFRESH_REPLAY_WINDOW),
                "journal" to sqlUpdate("DELETE FROM revocation_journal WHERE exported_at IS NOT NULL AND at < ?", now - JOURNAL_RETENTION),
                // Request records (privacy policy 4): an ACK only counts while its event is kept (30 days), an import's map only
                // answers a retried import, an export's file is gone after 15 minutes; a finished deletion's record is kept as long
                // as the journal entry that re-applies it after a restore.
                "deliveryAcks" to sqlUpdate("DELETE FROM delivery_acks WHERE ctid IN (SELECT ctid FROM delivery_acks WHERE received_at < ? LIMIT 5000)", now - 30.days),
                "imports" to sqlUpdate("DELETE FROM imports WHERE ctid IN (SELECT ctid FROM imports WHERE created_at < ? LIMIT 5000)", now - 30.days),
                "exportJobs" to sqlUpdate("DELETE FROM export_jobs WHERE status IN ('EXPIRED', 'FAILED') AND requested_at < ?", now - 30.days),
                "deletionJobs" to sqlUpdate("DELETE FROM deletion_jobs WHERE status = 'COMPLETED' AND completed_at < ?", now - JOURNAL_RETENTION),
                "inactiveDevices" to sqlUpdate(
                    "UPDATE devices SET alarm_enabled = false, push_token_cipher = NULL, push_token_hash = NULL, updated_at = ? " +
                        "WHERE revoked_at IS NULL AND alarm_enabled AND last_seen_at < ?", now, now - 90.days),
                // S1-d: a browser whose session expired (or ended without a revocation path) is no longer registered to ring.
                "webRingers" to sqlUpdate(
                    "UPDATE devices SET ringer_enabled_at = NULL, updated_at = ? WHERE ringer_enabled_at IS NOT NULL AND NOT EXISTS " +
                        "(SELECT 1 FROM sessions s WHERE s.device_id = devices.id AND s.revoked_at IS NULL AND s.expires_at > ?)", now, now),
                // A revoked device keeps its token only until SESSION_REVOKED could be delivered (PRD 5.3 철회 즉시 라우팅 제외).
                "revokedTokens" to sqlUpdate("UPDATE devices SET push_token_cipher = NULL, push_token_hash = NULL WHERE revoked_at < ? AND push_token_hash IS NOT NULL", now - 1.days),
                "webDevices" to deleteEndedBrowsers(now - 30.days),
            )
        }
        // The exported journal's files go with its rows: a day's file once its last entry is past the retention.
        val journalFiles = journalDir?.let { rights.pruneJournal(it, now - JOURNAL_RETENTION) } ?: 0
        // M10 QR sign-in: open pairings past their two minutes end as EXPIRED (audited), rows go 24 hours after they were made.
        val (pairingsExpired, pairingsDeleted) = app.db.tx { expirePairings(app) }
        // Rate-limit keys whose window has passed (per pairing, per address): the limiter keeps nothing it no longer needs.
        app.limiter.prune()
        val changed = (counts + mapOf("pairingsExpired" to pairingsExpired, "pairingsDeleted" to pairingsDeleted, "journalFiles" to journalFiles))
            .filterValues { it > 0 }
        if (changed.isNotEmpty() || metrics != null) log.info("housekeeping {} worker[{}] sse={}", changed, metrics, app.hub.connections.get())
    }

    /**
     * A browser's rows go 30 days after its sign-in ended (privacy policy 4): signed out, removed or replaced, and also a sign-in
     * left to lapse (7 days) or ended by a sign-out everywhere, whose row is never retired. It ended when its last session did,
     * not when a later sign-in retired the row. Sessions first (no cascade), then the row with what cascades from it.
     */
    private fun Transaction.deleteEndedBrowsers(before: Instant): Int {
        val ended = sqlQuery("SELECT d.id FROM devices d WHERE d.platform = 'WEB' AND $WEB_ENDED < ? LIMIT 1000", before) { it.getObject(1, UUID::class.java) }
        if (ended.isEmpty()) return 0
        val ids = jdbc().createArrayOf("uuid", ended.toTypedArray())
        sqlUpdate("DELETE FROM sessions WHERE device_id = ANY(?)", ids)
        return sqlUpdate("DELETE FROM devices WHERE id = ANY(?)", ids)
    }

    private companion object {
        const val LEGACY_SEAL_BATCH = 500
        /** Revocation journal (rows and exported files) and finished deletions: well past the 30-day backup window (PRD 6.7). */
        val JOURNAL_RETENTION = 90.days
        /**
         * When browser row `d` ended: its last session's end (revoked or expired; a revoked row has no live session), else the
         * row's revocation, else its creation.
         */
        const val WEB_ENDED =
            "COALESCE((SELECT max(LEAST(s.revoked_at, s.expires_at)) FROM sessions s WHERE s.device_id = d.id), d.revoked_at, d.created_at)"
    }
}
