package app.larmu.server

import app.larmu.server.db.Db
import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import org.flywaydb.core.Flyway
import org.postgresql.PGConnection
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Flyway V1→V6 on PostgreSQL 17.5, the V3→V4, V4→V5 and V5→V6 upgrades with data, and commit-time NOTIFY of the delivery queue (PRD 6.2). */
class DatabaseTest {
    @Test fun migrationsApplyAndNotifyFiresOnlyAfterCommit() {
        val name = Pg.freshDatabase()
        Db.open(Pg.url(name), Pg.user, Pg.password, poolSize = 2).use { db ->
            val versions = db.blockingTx { sqlQuery("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank") { it.getString(1) } }
            assertEquals(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "11", "12", "13"), versions)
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
            assertEquals(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "11", "12", "13"), versions)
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

    /**
     * S1-d: a V4 database upgrades to V5 with its rows intact: every account FREE, no browser registered to ring, no revocation
     * reason; devices above the new free limit keep receiving (no row changes). The new CHECKs hold from then on.
     */
    @Test fun v5UpgradesV4DataWithoutChangingRows() {
        val name = Pg.freshDatabase()
        Flyway.configure().dataSource(Pg.url(name), Pg.user, Pg.password).target("4").load().migrate()
        val u = "00000000-0000-4000-8000-000000000001"
        val web = "00000000-0000-4000-8000-000000000030"; val oldWeb = "00000000-0000-4000-8000-000000000031"
        val phones = (1..5).map { "00000000-0000-4000-8000-00000000004$it" }
        DriverManager.getConnection(Pg.url(name), Pg.user, Pg.password).use { c ->
            c.createStatement().use { s ->
                s.execute("""INSERT INTO users(id, auth_subject, display_name, ui_language, format_locale, display_zone_id, hour_cycle,
                    age16_confirmed_at, age_policy_version, terms_version, privacy_version, created_at, updated_at)
                    VALUES ('$u', 's-1', 'N', 'en', 'en', 'UTC', 'H23', now(), '1', '1', '1', now(), now())""")
                // Five receiving phones: above the new free limit of 3.
                for ((i, d) in phones.withIndex()) s.execute("""INSERT INTO devices(id, user_id, installation_id, platform, alarm_enabled, created_at, updated_at)
                    VALUES ('$d', '$u', 'install-$i', 'ANDROID', true, now(), now())""")
                s.execute("""INSERT INTO devices(id, user_id, installation_id, platform, alarm_enabled, session_epoch, created_at, updated_at)
                    VALUES ('$web', '$u', 'web-1', 'WEB', false, 1, now(), now())""")
                s.execute("""INSERT INTO devices(id, user_id, installation_id, platform, alarm_enabled, session_epoch, revoked_at, created_at, updated_at)
                    VALUES ('$oldWeb', '$u', 'web-0', 'WEB', false, 2, now(), now(), now())""")
                s.execute("""INSERT INTO sessions(id, user_id, device_id, kind, token_hash, session_epoch, account_epoch, created_at, last_used_at, expires_at)
                    VALUES (gen_random_uuid(), '$u', '$web', 'WEB', 'h1', 1, 1, now(), now(), now() + interval '7 days')""")
                s.execute("""INSERT INTO sessions(id, user_id, device_id, kind, token_hash, session_epoch, account_epoch, created_at, last_used_at, expires_at, revoked_at)
                    VALUES (gen_random_uuid(), '$u', '$oldWeb', 'WEB', 'h0', 1, 1, now(), now(), now() + interval '7 days', now())""")
            }
        }
        Db.open(Pg.url(name), Pg.user, Pg.password, poolSize = 2).use { db ->
            val versions = db.blockingTx { sqlQuery("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank") { it.getString(1) } }
            assertEquals(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "11", "12", "13"), versions)
            assertEquals(listOf("FREE"), db.blockingTx { sqlQuery("SELECT plan FROM users") { it.getString(1) } })
            assertEquals(5, db.blockingTx { sqlQuery("SELECT count(*) FROM devices WHERE alarm_enabled AND revoked_at IS NULL") { it.getInt(1) } }.single())
            assertEquals(0, db.blockingTx { sqlQuery("SELECT count(*) FROM devices WHERE ringer_enabled_at IS NOT NULL") { it.getInt(1) } }.single())
            assertEquals(0, db.blockingTx { sqlQuery("SELECT count(*) FROM sessions WHERE revoked_reason IS NOT NULL") { it.getInt(1) } }.single())
            for (bad in listOf(
                "UPDATE users SET plan = 'GOLD'",
                "UPDATE devices SET ringer_enabled_at = now() WHERE platform = 'ANDROID'",
                "UPDATE devices SET ringer_enabled_at = now() WHERE id = '$oldWeb'",
                "UPDATE sessions SET revoked_reason = 'REPLACED_BY_NEW_WEB_SESSION' WHERE revoked_at IS NULL",
                "UPDATE sessions SET revoked_reason = 'STOLEN' WHERE revoked_at IS NOT NULL",
            )) assertTrue(runCatching { db.blockingTx { sqlUpdate(bad) } }.isFailure, bad)
            db.blockingTx {
                sqlUpdate("UPDATE users SET plan = 'PAID'")
                sqlUpdate("UPDATE devices SET ringer_enabled_at = now() WHERE id = '$web'")
                sqlUpdate("UPDATE sessions SET revoked_reason = 'REPLACED_BY_NEW_WEB_SESSION' WHERE revoked_at IS NOT NULL")
            }
            // Revoking a ringing browser row without clearing the registration violates the CHECK.
            assertTrue(runCatching { db.blockingTx { sqlUpdate("UPDATE devices SET revoked_at = now() WHERE id = '$web'") } }.isFailure)
        }
    }

    /** S1-d5: V5 → V6 only widens the allowed revoke reasons; the V5 rows (NULL, REPLACED_BY_NEW_WEB_SESSION) stay as they are. */
    @Test fun v6WidensRevokeReasonsAndKeepsRows() {
        val name = Pg.freshDatabase()
        Flyway.configure().dataSource(Pg.url(name), Pg.user, Pg.password).target("5").load().migrate()
        val u = "00000000-0000-4000-8000-000000000001"; val d = "00000000-0000-4000-8000-000000000002"
        DriverManager.getConnection(Pg.url(name), Pg.user, Pg.password).use { c ->
            c.createStatement().use { s ->
                s.execute("""INSERT INTO users(id, auth_subject, display_name, ui_language, format_locale, display_zone_id, hour_cycle,
                    age16_confirmed_at, age_policy_version, terms_version, privacy_version, created_at, updated_at)
                    VALUES ('$u', 's-1', 'N', 'en', 'en', 'UTC', 'H23', now(), '1', '1', '1', now(), now())""")
                s.execute("""INSERT INTO devices(id, user_id, installation_id, platform, alarm_enabled, session_epoch, created_at, updated_at)
                    VALUES ('$d', '$u', 'install-1', 'ANDROID', true, 3, now(), now())""")
                for ((hash, reason) in listOf("h1" to null, "h2" to "'REPLACED_BY_NEW_WEB_SESSION'")) s.execute(
                    """INSERT INTO sessions(id, user_id, device_id, kind, token_hash, session_epoch, account_epoch, created_at, last_used_at, expires_at,
                       revoked_at, revoked_reason) VALUES (gen_random_uuid(), '$u', '$d', 'NATIVE', '$hash', 1, 1, now(), now(), now() + interval '1 day',
                       now(), ${reason ?: "NULL"})""")
            }
        }
        Db.open(Pg.url(name), Pg.user, Pg.password, poolSize = 2).use { db ->
            assertEquals(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "11", "12", "13"),
                db.blockingTx { sqlQuery("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank") { it.getString(1) } })
            assertEquals(mapOf("h1" to null, "h2" to "REPLACED_BY_NEW_WEB_SESSION"),
                db.blockingTx { sqlQuery("SELECT token_hash, revoked_reason FROM sessions") { it.getString(1) to it.getString(2) } }.toMap())
            for (reason in listOf("SIGNED_OUT", "REMOTE_SIGN_OUT", "DEVICE_REMOVED", "ACCOUNT_DELETED", "REPLACED_BY_NEW_WEB_SESSION")) {
                db.blockingTx { sqlUpdate("UPDATE sessions SET revoked_reason = ? WHERE token_hash = 'h1'", reason) }
            }
            assertTrue(runCatching { db.blockingTx { sqlUpdate("UPDATE sessions SET revoked_reason = 'STOLEN' WHERE token_hash = 'h1'") } }.isFailure)
        }
    }

    /** S1-d9: V6 → V7 adds the opt-in time; every existing participation starts without one (no bound). */
    @Test fun v7AddsOptedInAtAsNullForExistingParticipations() {
        val name = Pg.freshDatabase()
        Flyway.configure().dataSource(Pg.url(name), Pg.user, Pg.password).target("6").load().migrate()
        val u = "00000000-0000-4000-8000-000000000001"; val a = "00000000-0000-4000-8000-0000000000a1"
        val g = "00000000-0000-4000-8000-0000000000b1"; val ga = "00000000-0000-4000-8000-0000000000a2"
        DriverManager.getConnection(Pg.url(name), Pg.user, Pg.password).use { c ->
            c.createStatement().use { s ->
                s.execute("""INSERT INTO users(id, auth_subject, display_name, ui_language, format_locale, display_zone_id, hour_cycle,
                    age16_confirmed_at, age_policy_version, terms_version, privacy_version, created_at, updated_at)
                    VALUES ('$u', 's-1', 'N', 'en', 'en', 'UTC', 'H23', now(), '1', '1', '1', now(), now())""")
                s.execute("""INSERT INTO alarms(id, scope, owner_user_id, title, revision, schedule_version, effective_at, created_by, created_at, updated_at)
                    VALUES ('$a', 'PERSONAL', '$u', 'T', 1, 1, now(), '$u', now(), now())""")
                s.execute("""INSERT INTO participations(alarm_id, user_id, opted_in, revision, snooze_minutes, dismiss_scope, snooze_scope, updated_at)
                    VALUES ('$a', '$u', true, 1, 5, 'SELF_DEVICES', 'SELF_DEVICES', now())""")
                // …and a group alarm taken part in (the rows the bound is for).
                s.execute("INSERT INTO groups(id, name, revision, created_at, updated_at) VALUES ('$g', 'Family', 1, now(), now())")
                s.execute("INSERT INTO memberships(group_id, user_id, role, membership_epoch, joined_at) VALUES ('$g', '$u', 'OWNER', 1, now())")
                s.execute("""INSERT INTO alarms(id, scope, group_id, title, revision, schedule_version, effective_at, created_by, created_at, updated_at)
                    VALUES ('$ga', 'GROUP', '$g', 'T', 1, 1, now(), '$u', now(), now())""")
                s.execute("""INSERT INTO participations(alarm_id, user_id, opted_in, revision, membership_epoch, snooze_minutes, dismiss_scope, snooze_scope, updated_at)
                    VALUES ('$ga', '$u', true, 2, 1, 5, 'SELF_DEVICES', 'SELF_DEVICES', now())""")
            }
        }
        Db.open(Pg.url(name), Pg.user, Pg.password, poolSize = 2).use { db ->
            assertEquals(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "11", "12", "13"),
                db.blockingTx { sqlQuery("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank") { it.getString(1) } })
            assertEquals(listOf<Any?>(null, null), db.blockingTx { sqlQuery("SELECT opted_in_at FROM participations") { it.getObject(1) } })
        }
    }

    /**
     * sound-plan (V12): a database at V11 — as production will be, V9 and V11 going out first — takes it on start (no V10: Flyway
     * refuses a version below the latest applied); existing participations ring with the default sound; only known sounds.
     */
    @Test fun v12OnADatabaseAtV11GivesExistingParticipationsTheDefaultSound() {
        val name = Pg.freshDatabase()
        Flyway.configure().dataSource(Pg.url(name), Pg.user, Pg.password).target("11").load().migrate()
        val u = "00000000-0000-4000-8000-000000000001"; val a = "00000000-0000-4000-8000-0000000000a1"
        DriverManager.getConnection(Pg.url(name), Pg.user, Pg.password).use { c ->
            c.createStatement().use { s ->
                s.execute("""INSERT INTO users(id, auth_subject, display_name, ui_language, format_locale, display_zone_id, hour_cycle,
                    terms_version, privacy_version, created_at, updated_at)
                    VALUES ('$u', 's-1', 'N', 'en', 'en', 'UTC', 'H23', '1', '1', now(), now())""")
                s.execute("""INSERT INTO alarms(id, scope, owner_user_id, title, revision, schedule_version, effective_at, created_by, created_at, updated_at)
                    VALUES ('$a', 'PERSONAL', '$u', 'T', 1, 1, now(), '$u', now(), now())""")
                s.execute("""INSERT INTO participations(alarm_id, user_id, opted_in, revision, snooze_minutes, dismiss_scope, snooze_scope, updated_at)
                    VALUES ('$a', '$u', true, 1, 10, 'SELF_DEVICES', 'SELF_DEVICES', now())""")
            }
        }
        Db.open(Pg.url(name), Pg.user, Pg.password, poolSize = 2).use { db ->
            assertEquals(listOf("larmu_wind_chimes|10"), db.blockingTx { sqlQuery("SELECT sound, snooze_minutes FROM participations") { "${it.getString(1)}|${it.getInt(2)}" } })
            db.blockingTx { sqlUpdate("UPDATE participations SET sound = 'system_default'") }
            assertTrue(runCatching { db.blockingTx { sqlUpdate("UPDATE participations SET sound = 'larmu_rain'") } }.isFailure, "CHECK refuses an unknown sound")
        }
    }

    /** Age gate removed (PRD rev 9): V7 → V8 lets a user row go without the age columns; rows that have them keep them. */
    @Test fun v8KeepsAgeValuesAndAllowsNone() {
        val name = Pg.freshDatabase()
        Flyway.configure().dataSource(Pg.url(name), Pg.user, Pg.password).target("7").load().migrate()
        val u = "00000000-0000-4000-8000-000000000001"
        DriverManager.getConnection(Pg.url(name), Pg.user, Pg.password).use { c ->
            c.createStatement().use { s ->
                s.execute("""INSERT INTO users(id, auth_subject, display_name, ui_language, format_locale, display_zone_id, hour_cycle,
                    age16_confirmed_at, age_policy_version, terms_version, privacy_version, created_at, updated_at)
                    VALUES ('$u', 's-1', 'N', 'en', 'en', 'UTC', 'H23', '2026-10-01T00:00:00Z', '2026-10', '1', '1', now(), now())""")
            }
        }
        Db.open(Pg.url(name), Pg.user, Pg.password, poolSize = 2).use { db ->
            assertEquals(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "11", "12", "13"),
                db.blockingTx { sqlQuery("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank") { it.getString(1) } })
            assertEquals(listOf("2026-10"), db.blockingTx { sqlQuery("SELECT age_policy_version FROM users WHERE id = '$u'") { it.getString(1) } })
            db.blockingTx {
                sqlUpdate("""INSERT INTO users(id, auth_subject, display_name, ui_language, format_locale, display_zone_id, hour_cycle,
                    terms_version, privacy_version, created_at, updated_at)
                    VALUES ('00000000-0000-4000-8000-000000000002', 's-2', 'M', 'en', 'en', 'UTC', 'H23', '1', '1', now(), now())""")
            }
            assertEquals(listOf<Any?>(null), db.blockingTx { sqlQuery("SELECT age16_confirmed_at FROM users WHERE auth_subject = 's-2'") { it.getObject(1) } })
        }
    }

    /**
     * M10 Q1 V9: the pairing table (two-digit code, three choices, DESKTOP only — V13 adds WEB, at most 10 minutes, an approver from
     * SCANNED on) and `sessions.rotated_to` (U14) arrive without touching existing sessions.
     */
    @Test fun v9AddsPairingsAndKeepsSessions() {
        val name = Pg.freshDatabase()
        Flyway.configure().dataSource(Pg.url(name), Pg.user, Pg.password).target("8").load().migrate()
        val u = "00000000-0000-4000-8000-000000000001"
        DriverManager.getConnection(Pg.url(name), Pg.user, Pg.password).use { c ->
            c.createStatement().use { s ->
                s.execute("""INSERT INTO users(id, auth_subject, display_name, ui_language, format_locale, display_zone_id, hour_cycle,
                    terms_version, privacy_version, created_at, updated_at) VALUES ('$u', 's-1', 'N', 'en', 'en', 'UTC', 'H23', '1', '1', now(), now())""")
                s.execute("""INSERT INTO devices(id, user_id, installation_id, platform, alarm_enabled, created_at, updated_at)
                    VALUES ('00000000-0000-4000-8000-000000000002', '$u', 'install-1', 'ANDROID', true, now(), now())""")
                s.execute("""INSERT INTO sessions(id, user_id, device_id, kind, token_hash, session_epoch, account_epoch, created_at, last_used_at, expires_at)
                    VALUES ('00000000-0000-4000-8000-000000000003', '$u', '00000000-0000-4000-8000-000000000002', 'NATIVE', 'h', 1, 1, now(), now(), now() + interval '1 day')""")
            }
        }
        Db.open(Pg.url(name), Pg.user, Pg.password, poolSize = 2).use { db ->
            assertEquals(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "11", "12", "13"),
                db.blockingTx { sqlQuery("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank") { it.getString(1) } })
            assertEquals(listOf<Any?>(null, null, null), db.blockingTx { sqlQuery("SELECT rotated_to, rotated_key_hash, rotated_grant FROM sessions") {
                listOf(it.getObject(1), it.getObject(2), it.getObject(3)) }.single() })
            fun insert(code: String = "07", choices: String = "07,41,93", status: String = "PENDING", platform: String = "DESKTOP", ttl: String = "2 minutes",
                       approver: String = "NULL") = runCatching {
                db.blockingTx {
                    sqlUpdate("""INSERT INTO device_pairings(id, qr_token_hash, poll_secret_hash, code, code_choices, status, platform, installation_id,
                        registration, requester_ip_ref, requester_net_ref, approver_user_id, created_at, expires_at)
                        VALUES (gen_random_uuid(), gen_random_uuid()::text, 'p', '$code', '$choices', '$status', '$platform', 'pc-1', '{}', 'ip', 'net',
                        $approver, now(), now() + interval '$ttl')""")
                }
            }.isSuccess
            assertTrue(insert())
            assertFalse(insert(code = "7"), "two digits")
            assertFalse(insert(choices = "07,41"), "three choices")
            assertFalse(insert(platform = "ANDROID"), "a PC or a browser asks")
            assertTrue(insert(platform = "WEB"), "V13: a browser asks too (web-qr)")
            assertFalse(insert(ttl = "11 minutes"), "short-lived")
            assertFalse(insert(status = "SCANNED"), "scanned means someone scanned")
            assertTrue(insert(status = "SCANNED", approver = "'$u'"))
            assertFalse(insert(status = "APPROVED", approver = "'$u'"), "an approval names its session and receiving")
        }
    }
}
