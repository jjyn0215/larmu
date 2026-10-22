package app.larmu.server

import app.larmu.server.db.Db
import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import org.flywaydb.core.Flyway
import org.postgresql.PGConnection
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Flyway V1→V4 on PostgreSQL 17.5, the V3→V4 upgrade with data, and commit-time NOTIFY of the delivery queue (PRD 6.2). */
class DatabaseTest {
    @Test fun migrationsApplyAndNotifyFiresOnlyAfterCommit() {
        val name = Pg.freshDatabase()
        Db.open(Pg.url(name), Pg.user, Pg.password, poolSize = 2).use { db ->
            val versions = db.blockingTx { sqlQuery("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank") { it.getString(1) } }
            assertEquals(listOf("1", "2", "3", "4"), versions)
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

    /**
     * S1-b: a database already at V3 (as a V3 deployment would leave it) upgrades to V4 with its rows intact, the new columns
     * NULL, and alarms.updated_by backfilled only where certain (personal → owner, group alarm at revision 1 → creator).
     */
    @Test fun v4UpgradesV3DataAndBackfillsOnlyWhatIsCertain() {
        val name = Pg.freshDatabase()
        Flyway.configure().dataSource(Pg.url(name), Pg.user, Pg.password).target("3").load().migrate()
        val u1 = "00000000-0000-4000-8000-000000000001"; val u2 = "00000000-0000-4000-8000-000000000002"
        val g = "00000000-0000-4000-8000-000000000010"
        val personal = "00000000-0000-4000-8000-000000000020"; val fresh = "00000000-0000-4000-8000-000000000021"
        val edited = "00000000-0000-4000-8000-000000000022"; val orphan = "00000000-0000-4000-8000-000000000023"
        DriverManager.getConnection(Pg.url(name), Pg.user, Pg.password).use { c ->
            c.createStatement().use { s ->
                for (u in listOf(u1, u2)) s.execute("""INSERT INTO users(id, auth_subject, display_name, ui_language, format_locale, display_zone_id, hour_cycle,
                    age16_confirmed_at, age_policy_version, terms_version, privacy_version, created_at, updated_at)
                    VALUES ('$u', 's-$u', 'N', 'en', 'en', 'UTC', 'H23', now(), '1', '1', '1', now(), now())""")
                s.execute("""INSERT INTO devices(id, user_id, installation_id, platform, alarm_enabled, created_at, updated_at)
                    VALUES ('00000000-0000-4000-8000-000000000003', '$u1', 'install-1', 'ANDROID', true, now(), now())""")
                s.execute("INSERT INTO groups(id, name, revision, created_at, updated_at) VALUES ('$g', 'Family', 3, now(), now())")
                s.execute("INSERT INTO memberships(group_id, user_id, role, membership_epoch, joined_at) VALUES ('$g', '$u1', 'OWNER', 1, now())")
                fun alarm(id: String, scope: String, owner: String?, group: String?, createdBy: String?, revision: Int) = s.execute(
                    """INSERT INTO alarms(id, scope, owner_user_id, group_id, title, revision, schedule_version, effective_at, created_by, created_at, updated_at)
                       VALUES ('$id', '$scope', ${owner?.let { "'$it'" } ?: "NULL"}, ${group?.let { "'$it'" } ?: "NULL"}, 'T', $revision, 1, now(),
                       ${createdBy?.let { "'$it'" } ?: "NULL"}, now(), now())""")
                alarm(personal, "PERSONAL", u1, null, u1, 4)
                alarm(fresh, "GROUP", null, g, u2, 1)
                alarm(edited, "GROUP", null, g, u2, 2)
                alarm(orphan, "GROUP", null, g, null, 1)
            }
        }
        Db.open(Pg.url(name), Pg.user, Pg.password, poolSize = 2).use { db ->
            val versions = db.blockingTx { sqlQuery("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank") { it.getString(1) } }
            assertEquals(listOf("1", "2", "3", "4"), versions)
            val updatedBy = db.blockingTx { sqlQuery("SELECT id::text, updated_by::text FROM alarms") { it.getString(1) to it.getString(2) } }.toMap()
            assertEquals(mapOf(personal to u1, fresh to u2, edited to null, orphan to null), updatedBy)
            val groupRow = db.blockingTx {
                sqlQuery("SELECT name, revision, color, owner_changed_at, owner_change_reason, previous_owner_id FROM groups") {
                    listOf(it.getString(1), it.getLong(2), it.getObject(3), it.getObject(4), it.getObject(5), it.getObject(6))
                }
            }.single()
            assertEquals(listOf<Any?>("Family", 3L, null, null, null, null), groupRow)
            assertNull(db.blockingTx { sqlQuery("SELECT display_name FROM devices") { it.getString(1) } }.single())
            // The new CHECKs hold from now on.
            for (bad in listOf(
                "UPDATE groups SET color = 6",
                "UPDATE groups SET owner_changed_at = now()",
                "UPDATE groups SET owner_changed_at = now(), owner_change_reason = 'STOLEN'",
                "UPDATE devices SET display_name = ''",
                "UPDATE devices SET display_name = repeat('x', 41)",
            )) assertTrue(runCatching { db.blockingTx { sqlUpdate(bad) } }.isFailure, bad)
            db.blockingTx {
                sqlUpdate("UPDATE groups SET color = 5, owner_changed_at = now(), owner_change_reason = 'AUTO_LEFT', previous_owner_id = '$u2'")
                sqlUpdate("UPDATE devices SET display_name = repeat('가', 40)")
            }
        }
    }
}
