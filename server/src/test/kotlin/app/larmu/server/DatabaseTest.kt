package app.larmu.server

import app.larmu.server.db.Db
import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import org.postgresql.PGConnection
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Flyway V1→V3 on PostgreSQL 17.5 and commit-time NOTIFY of the delivery queue (PRD 6.2). */
class DatabaseTest {
    @Test fun migrationsApplyAndNotifyFiresOnlyAfterCommit() {
        val name = Pg.freshDatabase()
        Db.open(Pg.url(name), Pg.user, Pg.password, poolSize = 2).use { db ->
            val versions = db.blockingTx { sqlQuery("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank") { it.getString(1) } }
            assertEquals(listOf("1", "2", "3"), versions)
            val legacy = db.blockingTx { sqlQuery("SELECT to_regclass('public.outbox') IS NULL") { it.getBoolean(1) } }.single()
            assertTrue(legacy, "M0 skeleton queue is replaced")
            DriverManager.getConnection(Pg.url(name), Pg.user, Pg.password).use { listener ->
                listener.createStatement().use { it.execute("LISTEN alarm_outbox; LISTEN alarm_sync") }
                val pg = listener.unwrap(PGConnection::class.java)
                DriverManager.getConnection(Pg.url(name), Pg.user, Pg.password).use { writer ->
                    writer.autoCommit = false
                    writer.createStatement().use { s ->
                        s.execute("""INSERT INTO users(id, auth_subject, ui_language, format_locale, display_zone_id, hour_cycle, age16_confirmed_at,
                            age_policy_version, terms_version, privacy_version, created_at, updated_at)
                            VALUES ('00000000-0000-4000-8000-000000000001', 's', 'en', 'en', 'UTC', 'H23', now(), '1', '1', '1', now(), now())""")
                        s.execute("""INSERT INTO devices(id, user_id, installation_id, platform, alarm_enabled, created_at, updated_at)
                            VALUES ('00000000-0000-4000-8000-000000000002', '00000000-0000-4000-8000-000000000001', 'install-1', 'ANDROID', true, now(), now())""")
                        s.execute("""INSERT INTO sync_events(user_id, event_seq, event_id, type, channel, aggregate_id, aggregate_revision, issued_at, payload, created_at)
                            VALUES ('00000000-0000-4000-8000-000000000001', 1, '00000000-0000-4000-8000-000000000003', 'ALARM_UPSERT', 'STATE',
                            '00000000-0000-4000-8000-000000000004', 1, now(), '{}', now())""")
                        s.execute("""INSERT INTO delivery_outbox(event_id, user_id, event_seq, device_id, priority, session_epoch, next_attempt_at, created_at)
                            VALUES ('00000000-0000-4000-8000-000000000003', '00000000-0000-4000-8000-000000000001', 1, '00000000-0000-4000-8000-000000000002',
                            'NORMAL', 1, now(), now())""")
                    }
                    assertTrue(pg.getNotifications(200).isNullOrEmpty(), "no NOTIFY before commit")
                    writer.commit()
                    val names = pg.getNotifications(2_000).map { it.name to it.parameter }
                    assertTrue(names.any { it.first == "alarm_outbox" && it.second == "due" }, "$names")
                    // The sync shard payload is a number only, never an identifier.
                    assertTrue(names.any { it.first == "alarm_sync" && it.second.toInt() in 0..63 }, "$names")
                }
            }
            // DB-level last line for NFR-004: counts above the caps are rejected by CHECK constraints.
            val rejected = runCatching {
                db.blockingTx { sqlUpdate("UPDATE member_action_gates SET snooze_count = 4") }
                db.blockingTx { sqlUpdate("INSERT INTO groups(id, name, created_at, updated_at) VALUES (gen_random_uuid(), '', now(), now())") }
            }.isFailure
            assertTrue(rejected, "empty group name must violate CHECK")
        }
    }
}
