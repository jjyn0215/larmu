package app.larmu.storage

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** NFR-012 / PRD 10 마이그레이션 gate: every migration path must produce exactly the fresh current schema. */
@OptIn(RevocationOutboxApi::class)
class LedgerMigrationTest {
    /** The M0 (schema v1) DDL as shipped in the M0 work tree, kept verbatim here as the migration source. */
    private val m0Schema = """
        CREATE TABLE reservation_ledger (
         occurrence_id TEXT NOT NULL PRIMARY KEY,
         planned_at_utc TEXT NOT NULL,
         desired_state TEXT NOT NULL,
         applied_state TEXT NOT NULL
        )
    """.trimIndent()

    private fun SqlDriver.strings(sql: String, columns: Int): List<String> = executeQuery(null, sql, { cursor ->
        val rows = mutableListOf<String>()
        while (cursor.next().value) rows += (0 until columns).joinToString("|") { cursor.getString(it) ?: "null" }
        QueryResult.Value(rows)
    }, 0).value

    /** Structure (columns, PKs, defaults, indexes) plus whitespace/comment-normalized DDL including CHECKs. */
    private fun SqlDriver.schema(): List<String> {
        val objects = strings("SELECT type, name, tbl_name, sql FROM sqlite_master WHERE name NOT LIKE 'sqlite_%' ORDER BY type, name", 4)
        val tables = strings("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name", 1)
        val columns = tables.flatMap { t -> strings("PRAGMA table_info($t)", 6).map { "$t:$it" } }
        val indexes = tables.flatMap { t ->
            strings("PRAGMA index_list($t)", 5).flatMap { idx ->
                val name = idx.split("|")[1]
                listOf("$t:index:$idx") + strings("PRAGMA index_info($name)", 3).map { "$t:$name:$it" }
            }
        }
        val normalized = objects.map { row -> row.replace(Regex("--[^\n]*"), "").replace(Regex("\\s+"), " ").replace("( ", "(").replace(" )", ")") }
        return normalized + columns + indexes
    }

    @Test fun migrationFromM0EqualsFreshSchema() {
        val fresh = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d -> AlarmDatabase.Schema.create(d); d.schema() }
        val migrated = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d ->
            d.execute(null, m0Schema, 0)
            d.execute(null, "INSERT INTO reservation_ledger VALUES ('occurrence-1', '2026-10-12T22:00:00Z', 'scheduled', 'pending')", 0)
            AlarmDatabase.Schema.migrate(d, 1, AlarmDatabase.Schema.version)
            d.schema()
        }
        assertEquals(4, AlarmDatabase.Schema.version)
        assertEquals(fresh, migrated)
        assertFalse(fresh.any { "reservation_ledger" in it })
        assertTrue(fresh.count { it.startsWith("table|") } >= 13, "expected the M1 ledger + M2 device tables")
    }

    /** M2 (v2→v3) only adds device-local tables: every v2 row survives and the result equals the fresh v3 schema. */
    @Test fun migrationFromM1KeepsRowsAndEqualsFreshSchema() {
        val fresh = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d -> AlarmDatabase.Schema.create(d); d.schema() }
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d ->
            d.execute(null, m0Schema, 0)
            AlarmDatabase.Schema.migrate(d, 1, 2)
            d.execute(null, "INSERT INTO occurrence VALUES ('ns', 'o1', 'a1', 1, 1000, '2026-10-13', 'ARMED', 1000, 'REGISTERED', 1000, NULL, NULL, 5)", 0)
            d.execute(null, "INSERT INTO action_journal VALUES ('ns', 'act1', 'o1', 'u1', 'DISMISS', 'SELF_DEVICES', 1200, NULL, 0, 'PENDING', 1)", 0)
            val before = d.strings("SELECT occurrence_id, desired_state, applied_state FROM occurrence", 3) +
                d.strings("SELECT action_id, status FROM action_journal", 2)
            AlarmDatabase.Schema.migrate(d, 2, AlarmDatabase.Schema.version)
            assertEquals(fresh, d.schema())
            assertEquals(before, d.strings("SELECT occurrence_id, desired_state, applied_state FROM occurrence", 3) +
                d.strings("SELECT action_id, status FROM action_journal", 2))
            // The new tables are usable through the generated queries.
            val db = AlarmDatabase(d)
            db.deviceQueries.upsertDeviceSetting(Device_alarm_setting("ns", "a1", "VIBRATE_ONLY", 1, 5))
            assertEquals("VIBRATE_ONLY", db.deviceQueries.selectDeviceSetting("ns", "a1").executeAsOne().ringing_mode)
        }
    }

    /**
     * P8 (v3→v4) rebuilds outbox and consent_state (CHECK and constrained columns cannot change in place) and adds
     * definition_draft: every v3 row survives with the new columns at their defaults, AUTOINCREMENT continues, the new
     * revocation kinds are accepted, and the result equals the fresh v4 schema.
     */
    @Test fun migrationFromM2RebuildsTablesWithoutLosingRows() {
        val fresh = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d -> AlarmDatabase.Schema.create(d); d.schema() }
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d ->
            d.execute(null, m0Schema, 0)
            AlarmDatabase.Schema.migrate(d, 1, 3)
            d.execute(null, "INSERT INTO outbox(owner_ns, idempotency_key, kind, aggregate_id, payload, status, attempt, next_attempt_at_ms, created_at_ms, last_error) " +
                "VALUES ('ns', 'k1', 'ACTION', 'o1', '{}', 'PENDING', 2, 1000, 900, '503')", 0)
            d.execute(null, "INSERT INTO outbox(owner_ns, idempotency_key, kind, aggregate_id, payload, status, attempt, next_attempt_at_ms, created_at_ms, last_error) " +
                "VALUES ('ns', 'k2', 'CONSENT_REVOKE', 'a1', '{\"type\":\"BOTH\"}', 'DONE', 0, 1000, 950, NULL)", 0)
            // A row that was sent and deleted: AUTOINCREMENT must never hand its id out again after the rebuild.
            d.execute(null, "INSERT INTO outbox(owner_ns, idempotency_key, kind, aggregate_id, payload, status, next_attempt_at_ms, created_at_ms) " +
                "VALUES ('ns', 'k9', 'ACK', 'e', '{}', 'DONE', 0, 0)", 0)
            d.execute(null, "DELETE FROM outbox WHERE idempotency_key = 'k9'", 0)
            d.execute(null, "INSERT INTO consent_state VALUES ('ns', '7c9e6679-7425-40de-944b-e07fc1f90ae7', '11111111-1111-4111-8111-111111111111', 1, 4, 3, 10, " +
                "'CONSENTED_GROUP', 'SELF_DEVICES', 1, 0, 2, 0, 0, 1)", 0)
            // v3 rejects the new kinds (that is why the table is rebuilt).
            assertTrue(runCatching { d.execute(null, "INSERT INTO outbox(owner_ns, idempotency_key, kind, aggregate_id, payload, status, next_attempt_at_ms, created_at_ms) " +
                "VALUES ('ns', 'x', 'SHARE_OFF', 'g', '{}', 'PENDING', 0, 0)", 0) }.isFailure)
            val before = d.strings("SELECT id, idempotency_key, kind, status, attempt, next_attempt_at_ms, created_at_ms, last_error FROM outbox ORDER BY id", 8)
            AlarmDatabase.Schema.migrate(d, 3, 4)
            assertEquals(fresh, d.schema())
            assertEquals(before, d.strings("SELECT id, idempotency_key, kind, status, attempt, next_attempt_at_ms, created_at_ms, last_error FROM outbox ORDER BY id", 8))
            val ledger = LocalLedger(AlarmDatabase(d))
            val consent = ledger.loadConsent("ns", "7c9e6679-7425-40de-944b-e07fc1f90ae7", "11111111-1111-4111-8111-111111111111")!!
            assertEquals(4, consent.confirmed.revision); assertEquals(10, consent.confirmed.snoozeMinutes); assertEquals(2, consent.confirmed.dismissConsentEpoch)
            assertEquals(setOf(app.larmu.shared.domain.ActionType.SNOOZE), consent.pendingRevoke)
            assertEquals(null, consent.pendingGrant); assertTrue(consent.unmet.isEmpty())
            // A row with a pending revoke came from a local revoke.
            assertEquals(app.larmu.shared.domain.ConsentSource.LOCAL_REVOKE, consent.source)
            // New kinds work and ids continue after the copied rows.
            assertTrue(ledger.enqueueRevocation("ns", RevocationKind.SHARE_OFF, "g1", "{}", "k3", kotlinx.datetime.Instant.fromEpochMilliseconds(2000)))
            assertEquals("4|SHARE_OFF", d.strings("SELECT id, kind FROM outbox WHERE idempotency_key = 'k3'", 2).single())
            assertEquals(LogoutWarning(0, 1), ledger.logoutWarning("ns"))
        }
    }
}

