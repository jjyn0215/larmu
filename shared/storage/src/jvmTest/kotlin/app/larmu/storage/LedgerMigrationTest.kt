package app.larmu.storage

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.larmu.shared.domain.AlarmSound
import kotlinx.datetime.Instant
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

    /**
     * Structure (columns, PKs, defaults, indexes) plus whitespace/comment-normalized DDL including CHECKs. ALTER TABLE ADD COLUMN
     * (v6) appends "\n, column" to the stored DDL, so whitespace before a comma is dropped too.
     */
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
        val normalized = objects.map { row -> row.replace(Regex("--[^\n]*"), "").replace(Regex("\\s+"), " ").replace("( ", "(").replace(" )", ")").replace(" ,", ",") }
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
        assertEquals(15, AlarmDatabase.Schema.version)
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
            db.deviceQueries.upsertDeviceSetting(Device_alarm_setting("ns", "a1", "VIBRATE_ONLY", 1, 5, null, null, null, 0))
            assertEquals("VIBRATE_ONLY", db.deviceQueries.selectDeviceSetting("ns", "a1").executeAsOne().ringing_mode)
        }
    }

    /**
     * P8 (v3→v4) rebuilds outbox and consent_state (CHECK and constrained columns cannot change in place) and adds
     * definition_draft: every v3 row survives with the new columns at their defaults, AUTOINCREMENT continues, the new
     * revocation kinds are accepted, and (through v5) the result equals the fresh current schema.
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
            // The revoke behind the v3 consent row's pending flag, still queued.
            d.execute(null, "INSERT INTO outbox(owner_ns, idempotency_key, kind, aggregate_id, payload, status, next_attempt_at_ms, created_at_ms) " +
                "VALUES ('ns', 'k5', 'CONSENT_REVOKE', '7c9e6679-7425-40de-944b-e07fc1f90ae7', '{\"type\":\"SNOOZE\"}', 'PENDING', 1000, 990)", 0)
            d.execute(null, "INSERT INTO consent_state VALUES ('ns', '7c9e6679-7425-40de-944b-e07fc1f90ae7', '11111111-1111-4111-8111-111111111111', 1, 4, 3, 10, " +
                "'CONSENTED_GROUP', 'SELF_DEVICES', 1, 0, 2, 0, 0, 1)", 0)
            // v3 rejects the new kinds (that is why the table is rebuilt).
            assertTrue(runCatching { d.execute(null, "INSERT INTO outbox(owner_ns, idempotency_key, kind, aggregate_id, payload, status, next_attempt_at_ms, created_at_ms) " +
                "VALUES ('ns', 'x', 'SHARE_OFF', 'g', '{}', 'PENDING', 0, 0)", 0) }.isFailure)
            val before = d.strings("SELECT id, idempotency_key, kind, status, attempt, next_attempt_at_ms, created_at_ms, last_error FROM outbox ORDER BY id", 8)
            AlarmDatabase.Schema.migrate(d, 3, AlarmDatabase.Schema.version)
            assertEquals(fresh, d.schema())
            assertEquals(before, d.strings("SELECT id, idempotency_key, kind, status, attempt, next_attempt_at_ms, created_at_ms, last_error FROM outbox ORDER BY id", 8))
            val ledger = LocalLedger(AlarmDatabase(d))
            val consent = ledger.loadConsent("ns", "7c9e6679-7425-40de-944b-e07fc1f90ae7", "11111111-1111-4111-8111-111111111111")!!
            assertEquals(4, consent.confirmed.revision); assertEquals(10, consent.confirmed.snoozeMinutes); assertEquals(2, consent.confirmed.dismissConsentEpoch)
            assertEquals(setOf(app.larmu.shared.domain.ActionType.SNOOZE), consent.pendingRevoke, "read from the still queued row")
            assertEquals(null, consent.pendingGrant); assertTrue(consent.unmet.isEmpty())
            // A row with a pending revoke came from a local revoke.
            assertEquals(app.larmu.shared.domain.ConsentSource.LOCAL_REVOKE, consent.source)
            // New kinds work and ids continue after the copied rows.
            assertTrue(ledger.enqueueRevocation("ns", RevocationKind.SHARE_OFF, "g1", "{}", "k3", kotlinx.datetime.Instant.fromEpochMilliseconds(2000)))
            assertEquals("5|SHARE_OFF", d.strings("SELECT id, kind FROM outbox WHERE idempotency_key = 'k3'", 2).single())
            assertEquals(LogoutWarning(0, 2), ledger.logoutWarning("ns"))
        }
    }

    /**
     * P8 2nd re-review (v4→v5): consent_state is rebuilt without its pending_revoke copy and the server-confirmed switch tables
     * are added. Every other consent column survives; a copy whose revoke had already ended (the stuck case) no longer blocks,
     * a revoke still queued keeps blocking through its outbox row, and the result equals the fresh v5 schema.
     */
    @Test fun migrationFromP8DropsTheQueuedRevokeCopy() {
        val fresh = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d -> AlarmDatabase.Schema.create(d); d.schema() }
        val user = "11111111-1111-4111-8111-111111111111"
        val stuck = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
        val queued = "3f2504e0-4f89-41d3-9a0c-0305e82c3301"
        val granted = "9c9e6679-7425-40de-944b-e07fc1f90ae7"
        val columns = "owner_ns, alarm_id, user_id, opted_in, revision, membership_epoch, snooze_minutes, dismiss_scope, snooze_scope, allow_remote_dismiss, " +
            "allow_remote_snooze, dismiss_consent_epoch, snooze_consent_epoch, pending_grant_dismiss, pending_grant_snooze, grant_base_revision, " +
            "grant_base_allow_dismiss, grant_base_allow_snooze, grant_revoked_dismiss, grant_revoked_snooze, source, unmet_dismiss, unmet_snooze"
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d ->
            d.execute(null, m0Schema, 0)
            AlarmDatabase.Schema.migrate(d, 1, 4)
            fun consent(alarm: String, values: String, pendingDismiss: Int) = d.execute(null,
                "INSERT INTO consent_state($columns, pending_revoke_dismiss, pending_revoke_snooze) VALUES ('ns', '$alarm', '$user', $values, $pendingDismiss, 0)", 0)
            // R13 ON after the revoke was taken, but the v4 copy still says pending: the codex P2 state.
            consent(stuck, "1, 13, 3, 5, 'SELF_DEVICES', 'SELF_DEVICES', 1, 0, 7, 0, 0, 0, NULL, 0, 0, 0, 0, 'LOCAL_REVOKE', 0, 0", 1)
            consent(queued, "1, 4, 3, 5, 'CONSENTED_GROUP', 'SELF_DEVICES', 1, 0, 2, 0, 0, 0, NULL, 0, 0, 0, 0, 'LOCAL_REVOKE', 0, 0", 1)
            consent(granted, "1, 6, NULL, 10, 'SELF_DEVICES', 'SELF_DEVICES', 0, 0, 3, 1, 1, 0, 4, 1, 0, 1, 0, 'EXPLICIT', 0, 1", 0)
            d.execute(null, "INSERT INTO outbox(owner_ns, idempotency_key, kind, aggregate_id, payload, status, next_attempt_at_ms, created_at_ms) " +
                "VALUES ('ns', 'r1', 'CONSENT_REVOKE', '$stuck', '{\"type\":\"DISMISS\"}', 'DONE', 1000, 900), " +
                "('ns', 'r2', 'CONSENT_REVOKE', '$queued', '{\"type\":\"DISMISS\"}', 'PENDING', 1000, 950)", 0)
            val before = d.strings("SELECT $columns FROM consent_state ORDER BY alarm_id", 23)
            AlarmDatabase.Schema.migrate(d, 4, AlarmDatabase.Schema.version)
            assertEquals(fresh, d.schema())
            assertEquals(before, d.strings("SELECT $columns FROM consent_state ORDER BY alarm_id", 23))
            val ledger = LocalLedger(AlarmDatabase(d))
            val dismiss = app.larmu.shared.domain.ActionType.DISMISS
            assertEquals(emptySet(), ledger.loadConsent("ns", stuck, user)!!.pendingRevoke)
            assertEquals(true, ledger.loadConsent("ns", stuck, user)!!.allows(dismiss), "the re-consent R13 counts again")
            assertEquals(setOf(dismiss), ledger.loadConsent("ns", queued, user)!!.pendingRevoke)
            assertEquals(false, ledger.loadConsent("ns", queued, user)!!.allows(dismiss))
            val grant = ledger.loadConsent("ns", granted, user)!!
            assertEquals(app.larmu.shared.domain.PendingGrant(setOf(dismiss), 4, setOf(dismiss), setOf(dismiss)), grant.pendingGrant)
            assertEquals(setOf(app.larmu.shared.domain.ActionType.SNOOZE), grant.unmet)
            assertEquals(app.larmu.shared.domain.ConsentSource.EXPLICIT, grant.source)
            // The new tables work through the generated queries.
            ledger.applyServerReceive("ns", "d1", false)
            assertEquals(false, ledger.receiveEnabled("ns", "d1"))
            assertEquals(app.larmu.shared.domain.Outcome.APPLIED, ledger.applyServerSharing("ns", "g1", true, 3))
            assertEquals(true, ledger.shareResponse("ns", "g1"))
        }
    }

    /**
     * Review alt2 re-check (v5→v6): outbox gets refused_status (null for every existing row, so an open revocation still holds the
     * session revoke until the server refuses it); rows and ids survive and (through v7) the result equals the fresh current schema.
     */
    @Test fun migrationFromV5AddsTheRefusalMark() {
        val fresh = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d -> AlarmDatabase.Schema.create(d); d.schema() }
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d ->
            d.execute(null, m0Schema, 0)
            AlarmDatabase.Schema.migrate(d, 1, 5)
            d.execute(null, "INSERT INTO outbox(owner_ns, idempotency_key, kind, aggregate_id, payload, status, attempt, next_attempt_at_ms, created_at_ms, last_error) " +
                "VALUES ('ns', 'r1', 'SHARE_OFF', 'g1', '{}', 'PENDING', 2, 1000, 900, '503: unavailable'), " +
                "('ns', 's1', 'SESSION_REVOKE', 'device', '{}', 'PENDING', 0, 1000, 950, NULL)", 0)
            val before = d.strings("SELECT id, idempotency_key, kind, status, attempt, next_attempt_at_ms, created_at_ms, last_error FROM outbox ORDER BY id", 8)
            AlarmDatabase.Schema.migrate(d, 5, AlarmDatabase.Schema.version)
            assertEquals(fresh, d.schema())
            assertEquals(before, d.strings("SELECT id, idempotency_key, kind, status, attempt, next_attempt_at_ms, created_at_ms, last_error FROM outbox ORDER BY id", 8))
            assertEquals(listOf("null", "null"), d.strings("SELECT refused_status FROM outbox ORDER BY id", 1))
            val ledger = LocalLedger(AlarmDatabase(d))
            val at = kotlinx.datetime.Instant.fromEpochMilliseconds(1000)
            assertEquals(listOf("r1"), ledger.due("ns", at).map { it.idempotency_key }, "an unrefused revocation still holds the session revoke")
            ledger.fail(ledger.due("ns", at).single().id, 400, "refused", at)
            assertEquals(listOf("r1", "s1"), ledger.due("ns", at).map { it.idempotency_key })
        }
    }

    /**
     * 소리만 (v6→v7, 2026-10-24): device_alarm_setting is rebuilt so ringing_mode also takes SOUND_ONLY. Every row survives with its
     * value as is (SOUND stays sound with vibration), v6 refuses the new value, v7 takes it, and the result equals the fresh v7 schema.
     */
    @Test fun migrationFromV6AddsSoundOnly() {
        val fresh = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d -> AlarmDatabase.Schema.create(d); d.schema() }
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d ->
            d.execute(null, m0Schema, 0)
            AlarmDatabase.Schema.migrate(d, 1, 6)
            d.execute(null, "INSERT INTO device_alarm_setting VALUES ('ns', 'a1', 'SOUND', 1, 1000), ('ns', 'a2', 'VIBRATE_ONLY', 0, 2000), " +
                "('other', 'a1', 'VIBRATE_ONLY', 1, 3000)", 0)
            assertTrue(runCatching { d.execute(null, "INSERT INTO device_alarm_setting VALUES ('ns', 'a3', 'SOUND_ONLY', 1, 0)", 0) }.isFailure,
                "v6 refuses the new value (that is why the table is rebuilt)")
            val rows = "SELECT owner_ns, alarm_id, ringing_mode, enabled, updated_at_ms FROM device_alarm_setting ORDER BY owner_ns, alarm_id"
            val before = d.strings(rows, 5)
            AlarmDatabase.Schema.migrate(d, 6, AlarmDatabase.Schema.version)
            assertEquals(fresh, d.schema())
            assertEquals(before, d.strings(rows, 5))
            val ledger = LocalLedger(AlarmDatabase(d))
            assertEquals(DeviceAlarmSetting("a1", RingingModeSetting.SOUND, true), ledger.deviceSetting("ns", "a1"))
            assertEquals(DeviceAlarmSetting("a2", RingingModeSetting.VIBRATE_ONLY, false), ledger.deviceSetting("ns", "a2"))
            ledger.saveDeviceSetting("ns", DeviceAlarmSetting("a3", RingingModeSetting.SOUND_ONLY, true), kotlinx.datetime.Instant.fromEpochMilliseconds(4000))
            assertEquals(DeviceAlarmSetting("a3", RingingModeSetting.SOUND_ONLY, true), ledger.deviceSetting("ns", "a3"))
            assertTrue(runCatching { d.execute(null, "INSERT INTO device_alarm_setting VALUES ('ns', 'a4', 'LOUD', 1, 0)", 0) }.isFailure,
                "the CHECK still refuses unknown values")
        }
    }

    /**
     * 이 기기만 해제 (v7→v8, A5): execution_mark is rebuilt so kind also takes DISMISSED_HERE. Every mark survives as is, v7 refuses
     * the new kind, v8 takes it and reads it back as the shared mark, and the result equals the fresh v8 schema.
     */
    @Test fun migrationFromV7AddsTheDismissedHereMark() {
        val fresh = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d -> AlarmDatabase.Schema.create(d); d.schema() }
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d ->
            d.execute(null, m0Schema, 0)
            AlarmDatabase.Schema.migrate(d, 1, 7)
            d.execute(null, "INSERT INTO execution_mark VALUES ('ns', 'o1', 'u1', 1, 'RING', 'c1', 1000), ('ns', 'o1', 'u1', 2, 'MISS', NULL, 2000)", 0)
            assertTrue(runCatching { d.execute(null, "INSERT INTO execution_mark VALUES ('ns', 'o2', 'u1', 1, 'DISMISSED_HERE', NULL, 0)", 0) }.isFailure,
                "v7 refuses the new kind (that is why the table is rebuilt)")
            val rows = "SELECT owner_ns, occurrence_id, user_id, seq, kind, cycle_id, at_ms FROM execution_mark ORDER BY owner_ns, occurrence_id, seq"
            val before = d.strings(rows, 7)
            AlarmDatabase.Schema.migrate(d, 7, AlarmDatabase.Schema.version)
            assertEquals(fresh, d.schema())
            assertEquals(before, d.strings(rows, 7))
            d.execute(null, "INSERT INTO execution_mark VALUES ('ns', 'o2', 'u1', 1, 'DISMISSED_HERE', NULL, 3000)", 0)
            assertTrue(runCatching { d.execute(null, "INSERT INTO execution_mark VALUES ('ns', 'o3', 'u1', 1, 'GONE', NULL, 0)", 0) }.isFailure,
                "the CHECK still refuses unknown kinds")
        }
    }

    /**
     * 참여 끄기 in the ledger (v8→v9, I3 start condition A4 review M2): outbox is rebuilt so kind also takes OPT_OUT. Every row
     * survives as is (ids, keys, states, errors, refusals), the due index is back, v8 refuses the new kind, v9 takes it, and the
     * result equals the fresh v9 schema.
     */
    @Test fun migrationFromV8AddsTheOptOutRow() {
        val fresh = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d -> AlarmDatabase.Schema.create(d); d.schema() }
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d ->
            d.execute(null, m0Schema, 0)
            AlarmDatabase.Schema.migrate(d, 1, 8)
            d.execute(null, "INSERT INTO outbox VALUES (5, 'ns', 'k-action', 'ACTION', 'o1', '{}', 'PENDING', 2, 1000, 900, '503: x', NULL), " +
                "(9, 'ns', 'k-revoke', 'CONSENT_REVOKE', 'a1', '{\"type\":\"BOTH\"}', 'PENDING', 1, 2000, 950, '422: y', 422), " +
                "(11, 'ns', 'k-done', 'SHARE_OFF', 'g1', '{}', 'DONE', 1, 0, 960, NULL, NULL)", 0)
            assertTrue(runCatching { d.execute(null, "INSERT INTO outbox VALUES (20, 'ns', 'k-new', 'OPT_OUT', 'a1', '{}', 'PENDING', 0, 0, 0, NULL, NULL)", 0) }.isFailure,
                "v8 refuses the new kind (that is why the table is rebuilt)")
            val rows = "SELECT id, owner_ns, idempotency_key, kind, aggregate_id, payload, status, attempt, next_attempt_at_ms, created_at_ms, last_error, refused_status FROM outbox ORDER BY id"
            val before = d.strings(rows, 12)
            AlarmDatabase.Schema.migrate(d, 8, AlarmDatabase.Schema.version)
            assertEquals(fresh, d.schema())
            assertEquals(before, d.strings(rows, 12))
            d.execute(null, "INSERT INTO outbox (owner_ns, idempotency_key, kind, aggregate_id, payload, status, attempt, next_attempt_at_ms, created_at_ms) " +
                "VALUES ('ns', 'k-new', 'OPT_OUT', 'a1', '{}', 'PENDING', 0, 0, 0)", 0)
            assertEquals(listOf("12"), d.strings("SELECT id FROM outbox WHERE idempotency_key = 'k-new'", 1), "new rows after the copied ids")
            assertTrue(runCatching { d.execute(null, "INSERT INTO outbox VALUES (30, 'ns', 'k-gone', 'GONE', 'a1', '{}', 'PENDING', 0, 0, 0, NULL, NULL)", 0) }.isFailure,
                "the CHECK still refuses unknown kinds")
        }
    }

    /** v9→v10 (I3-4): the session also knows this installation's device ID on the server; existing sessions keep theirs (null). */
    @Test fun migrationFromV9AddsTheSessionsDeviceId() {
        val fresh = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d -> AlarmDatabase.Schema.create(d); d.schema() }
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d ->
            d.execute(null, m0Schema, 0)
            AlarmDatabase.Schema.migrate(d, 1, 9)
            d.execute(null, "INSERT INTO session VALUES ('account:u1', NULL, 'u1', 'android-1', 3, NULL)", 0)
            AlarmDatabase.Schema.migrate(d, 9, AlarmDatabase.Schema.version)
            assertEquals(fresh, d.schema())
            assertEquals(listOf("account:u1|u1|3|null"), d.strings("SELECT owner_ns, account_id, session_epoch, device_id FROM session", 4))
        }
    }

    /** v10→v11 (I3-4): the cursor's high-water mark starts where each cursor is. */
    @Test fun migrationFromV10KeepsHowFarTheCursorReached() {
        val fresh = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d -> AlarmDatabase.Schema.create(d); d.schema() }
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d ->
            d.execute(null, m0Schema, 0)
            AlarmDatabase.Schema.migrate(d, 1, 10)
            d.execute(null, "INSERT INTO sync_cursor VALUES ('account:u1', 42, 1000)", 0)
            AlarmDatabase.Schema.migrate(d, 10, AlarmDatabase.Schema.version)
            assertEquals(fresh, d.schema())
            val ledger = LocalLedger(AlarmDatabase(d))
            assertEquals(42L to 42L, ledger.cursor("account:u1") to ledger.reached("account:u1"))
        }
    }

    /** v11→v12 (I3-5): device settings learn the binding revision; existing ones keep everything else and know none. */
    @Test fun migrationFromV11KeepsTheSettingsWithoutABindingRevision() {
        val fresh = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d -> AlarmDatabase.Schema.create(d); d.schema() }
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d ->
            d.execute(null, m0Schema, 0)
            AlarmDatabase.Schema.migrate(d, 1, 11)
            d.execute(null, "INSERT INTO device_alarm_setting VALUES ('account:u1', 'a1', 'VIBRATE_ONLY', 0, 5)", 0)
            AlarmDatabase.Schema.migrate(d, 11, AlarmDatabase.Schema.version)
            assertEquals(fresh, d.schema())
            val ledger = LocalLedger(AlarmDatabase(d))
            assertEquals(DeviceAlarmSetting("a1", RingingModeSetting.VIBRATE_ONLY, false), ledger.deviceSetting("account:u1", "a1"))
            assertEquals(null, ledger.bindingRevision("account:u1", "a1"))
        }
    }

    /**
     * v12→v13 (S1-d9): an alarm keeps when it came to the account's server copy and a participation when the member took part;
     * rows from before know neither (no bound, as from an older server).
     */
    @Test fun migrationFromV12KeepsRowsWithoutTheS1d9Bounds() {
        val fresh = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d -> AlarmDatabase.Schema.create(d); d.schema() }
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d ->
            d.execute(null, m0Schema, 0)
            AlarmDatabase.Schema.migrate(d, 1, 12)
            val (ns, a, u, g) = listOf("account:22222222-2222-4222-8222-222222222222", "7c9e6679-7425-40de-944b-e07fc1f90ae7",
                "22222222-2222-4222-8222-222222222222", "99999999-9999-4999-8999-999999999999")
            // v12 rows: a group alarm (its version) and my participation with every column off its default.
            d.execute(null, "INSERT INTO alarm_definition VALUES ('$ns', '$a', 'GROUP', NULL, '$g', 'Study', 3, 2, NULL, 'LOCAL_PENDING', 2)", 0)
            d.execute(null, "INSERT INTO schedule_version VALUES ('$ns', '$a', 2, 1000, '07:30', 31, 'Asia/Seoul', '2026-10-20', NULL, 1)", 0)
            d.execute(null, "INSERT INTO consent_state VALUES ('$ns', '$a', '$u', 1, 4, 2, 15, 'CONSENTED_GROUP', 'SELF_DEVICES', 1, 0, 5, 6, " +
                "1, 0, 3, 0, 0, 0, 1, 'EXPLICIT', 1, 0)", 0)
            AlarmDatabase.Schema.migrate(d, 12, AlarmDatabase.Schema.version)
            assertEquals(fresh, d.schema())
            val ledger = LocalLedger(AlarmDatabase(d))

            val definition = ledger.loadRecord(ns, a)!!.definition!!
            assertEquals(listOf("GROUP", g, "Study", "3", "07:30", "31", "null"),
                listOf(definition.scope.name, definition.groupId, definition.title, "${definition.revision}", "${definition.schedule.rule.localTime}",
                    "${definition.schedule.rule.weekdays.bits}", "${definition.ringableFrom}"))
            assertEquals(listOf("LOCAL_PENDING|2|null"), d.strings("SELECT sync_state, base_revision, ringable_from_ms FROM alarm_definition", 3))

            val consent = ledger.loadConsent(ns, a, u)!!
            val p = consent.confirmed
            assertEquals(listOf("true", "4", "2", "15", "CONSENTED_GROUP", "SELF_DEVICES", "true", "false", "5", "6", "null"),
                listOf(p.optedIn, p.revision, p.membershipEpoch, p.snoozeMinutes, p.dismissScope, p.snoozeScope, p.allowRemoteDismiss,
                    p.allowRemoteSnooze, p.dismissConsentEpoch, p.snoozeConsentEpoch, p.optedInAt).map { "$it" })
            val grantColumns = "pending_grant_dismiss, pending_grant_snooze, grant_base_revision, grant_base_allow_dismiss, grant_base_allow_snooze, " +
                "grant_revoked_dismiss, grant_revoked_snooze, source, unmet_dismiss, unmet_snooze, opted_in_at_ms"
            assertEquals(listOf("1|0|3|0|0|0|1|EXPLICIT|1|0|null"), d.strings("SELECT $grantColumns FROM consent_state", 11))

            // The new columns are written and read like the rest.
            val came = Instant.parse("2026-10-20T00:00:00Z")
            ledger.saveDefinition(ns, definition.copy(revision = 4, ringableFrom = came))
            assertEquals(came, ledger.loadRecord(ns, a)!!.definition!!.ringableFrom)
            val joined = Instant.parse("2026-10-20T01:00:00Z")
            ledger.replaceServerConsent(ns, p.copy(revision = 5, optedInAt = joined))
            assertEquals(joined, ledger.loadConsent(ns, a, u)!!.confirmed.optedInAt)
        }
    }

    /**
     * v13→v14 (sound-plan): a participation keeps its sound (existing ones: the default, as the server's V12) and a device setting may
     * hold this phone's own sound; existing settings have none and keep everything else.
     */
    @Test fun migrationFromV13KeepsRowsWithTheDefaultSound() {
        val fresh = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d -> AlarmDatabase.Schema.create(d); d.schema() }
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d ->
            d.execute(null, m0Schema, 0)
            AlarmDatabase.Schema.migrate(d, 1, 13)
            val (ns, a, u) = listOf("account:22222222-2222-4222-8222-222222222222", "7c9e6679-7425-40de-944b-e07fc1f90ae7",
                "22222222-2222-4222-8222-222222222222")
            d.execute(null, "INSERT INTO consent_state VALUES ('$ns', '$a', '$u', 1, 4, 2, 15, 'CONSENTED_GROUP', 'SELF_DEVICES', 1, 0, 5, 6, " +
                "1, 0, 3, 0, 0, 0, 1, 'EXPLICIT', 1, 0, 7000)", 0)
            d.execute(null, "INSERT INTO device_alarm_setting VALUES ('$ns', '$a', 'SOUND_ONLY', 0, 9000, 3)", 0)
            AlarmDatabase.Schema.migrate(d, 13, AlarmDatabase.Schema.version)
            assertEquals(fresh, d.schema())
            val ledger = LocalLedger(AlarmDatabase(d))

            val p = ledger.loadConsent(ns, a, u)!!.confirmed
            assertEquals(listOf("true", "4", "15", "CONSENTED_GROUP", "7000", AlarmSound.DEFAULT),
                listOf(p.optedIn, p.revision, p.snoozeMinutes, p.dismissScope, p.optedInAt?.toEpochMilliseconds(), p.sound).map { "$it" })
            assertEquals(listOf("SOUND_ONLY|0|9000|3|null|null|0"),
                d.strings("SELECT ringing_mode, enabled, updated_at_ms, binding_revision, sound_uri, sound_title, sound_missing FROM device_alarm_setting", 7))

            // The new columns are written and read like the rest.
            ledger.replaceServerConsent(ns, p.copy(revision = 5, sound = "larmu_blackbird"))
            assertEquals("larmu_blackbird", ledger.loadConsent(ns, a, u)!!.confirmed.sound)
            assertTrue(ledger.setDeviceSound(ns, a, "content://media/internal/audio/media/12", "Cesium"))
            assertEquals(DeviceSound(a, "content://media/internal/audio/media/12", "Cesium", false), ledger.deviceSound(ns, a))
        }
    }

    /**
     * M10 L4 (v14→v15): os_reservation is rebuilt so api also takes IN_PROCESS (the desktop's own timer). Every Android row survives
     * as is, v14 refuses the new value, v15 takes it and reads it back, and the result equals the fresh v15 schema.
     */
    @Test fun migrationFromV14AddsTheInProcessReservation() {
        val fresh = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d -> AlarmDatabase.Schema.create(d); d.schema() }
        JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).use { d ->
            d.execute(null, m0Schema, 0)
            AlarmDatabase.Schema.migrate(d, 1, 14)
            d.execute(null, "INSERT INTO os_reservation VALUES ('ns', 'o1', 'ALARM_CLOCK', 1000, 10), ('ns', 'o2', 'ALLOW_WHILE_IDLE', 2000, 20), " +
                "('other', 'o1', 'ALARM_CLOCK', 3000, 30)", 0)
            assertTrue(runCatching { d.execute(null, "INSERT INTO os_reservation VALUES ('ns', 'o3', 'IN_PROCESS', 0, 0)", 0) }.isFailure,
                "v14 refuses the new value (that is why the table is rebuilt)")
            val rows = "SELECT owner_ns, occurrence_id, api, trigger_at_ms, registered_at_ms FROM os_reservation ORDER BY owner_ns, occurrence_id"
            val before = d.strings(rows, 5)
            AlarmDatabase.Schema.migrate(d, 14, AlarmDatabase.Schema.version)
            assertEquals(fresh, d.schema())
            assertEquals(before, d.strings(rows, 5))
            val ledger = LocalLedger(AlarmDatabase(d))
            ledger.recordReservation("ns", "o3", ReservationApi.IN_PROCESS, Instant.fromEpochMilliseconds(4000), Instant.fromEpochMilliseconds(40))
            assertEquals("IN_PROCESS", ledger.reservation("ns", "o3")!!.api)
            assertEquals(ReservationApi.ALLOW_WHILE_IDLE.name, ledger.reservation("ns", "o2")!!.api)
            assertTrue(runCatching { d.execute(null, "INSERT INTO os_reservation VALUES ('ns', 'o4', 'LATER', 0, 0)", 0) }.isFailure,
                "the CHECK still refuses unknown values")
        }
    }
}
