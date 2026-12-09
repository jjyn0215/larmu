package app.larmu.server

import app.larmu.server.service.ReceiptSeal
import org.flywaydb.core.Flyway
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import java.sql.DriverManager
import java.util.Base64
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * One-off commands of the runbooks (docs/deploy-plan.md 4.2, PRD 6.7 restore) must run when the service cannot: Firebase
 * configured without usable credentials, and — for `unseal-receipts`, a rollback tool — a schema this image never migrated.
 */
class MaintenanceCommandTest {
    private val masterKey = ByteArray(32) { (it * 7 + 3).toByte() }

    /** Firebase sign-in and FCM asked for with credentials it cannot use (an empty JSON object): the service's app fails to build. */
    private fun config(db: String) = ServerConfig.fromEnvironment(mapOf(
        "JDBC_URL" to Pg.url(db), "DB_USER" to Pg.user, "DB_PASSWORD" to Pg.password,
        "APP_MASTER_KEY" to Base64.getEncoder().encodeToString(masterKey),
        "AUTH_VERIFIER" to "firebase", "PUSH_SENDER" to "fcm", "FIREBASE_PROJECT_ID" to "rehearsal",
        "FIREBASE_CREDENTIALS_B64" to Base64.getEncoder().encodeToString("{}".toByteArray()),
    ))

    private fun flywayVersions(db: String): List<String> = DriverManager.getConnection(Pg.url(db), Pg.user, Pg.password).use { c ->
        c.createStatement().use { s ->
            s.executeQuery("SELECT version FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank").use { r ->
                buildList { while (r.next()) add(r.getString(1)) }
            }
        }
    }

    @Test fun unsealReceiptsOpensTheDatabaseAsItIsWithoutMigratingOrFirebase() {
        val name = Pg.freshDatabase()
        // A schema older than this image (as after a start that failed before V3, or a restored dump): it must stay as it is.
        Flyway.configure().dataSource(Pg.url(name), Pg.user, Pg.password).target("2").load().migrate()
        val user = UUID.fromString("00000000-0000-4000-8000-0000000000a1")
        val body = """{"inviteId":"i-1","token":"secret-token-0123456789","expiresAt":"2026-10-31T00:00:00Z","maxUses":1}"""
        DriverManager.getConnection(Pg.url(name), Pg.user, Pg.password).use { c ->
            c.createStatement().use { s ->
                s.execute("""INSERT INTO users(id, auth_subject, display_name, ui_language, format_locale, display_zone_id, hour_cycle,
                    age16_confirmed_at, age_policy_version, terms_version, privacy_version, created_at, updated_at)
                    VALUES ('$user', 's-1', 'N', 'en', 'en', 'UTC', 'H23', now(), '1', '1', '1', now(), now())""")
            }
            c.prepareStatement("INSERT INTO action_receipts(user_id, idem_key, request_hash, response_status, response_body, created_at) VALUES (?, 'k-1', 'h', 201, ?, now())").use {
                it.setObject(1, user); it.setString(2, ReceiptSeal.seal(config(name).keys.receipt, user, "k-1", body)); it.executeUpdate()
            }
        }

        assertTrue(runCommand(arrayOf("unseal-receipts"), config(name)))

        assertEquals(listOf("1", "2"), flywayVersions(name), "a rollback tool does not move the schema forward")
        val stored = DriverManager.getConnection(Pg.url(name), Pg.user, Pg.password).use { c ->
            c.createStatement().use { s -> s.executeQuery("SELECT response_body FROM action_receipts").use { r -> r.next(); r.getString(1) } }
        }
        assertEquals(body, stored, "opened back into clear")
    }

    @Test fun reapplyRevocationsMigratesToThisImageButNeedsNoFirebase() {
        val name = Pg.freshDatabase()
        Flyway.configure().dataSource(Pg.url(name), Pg.user, Pg.password).target("2").load().migrate()
        val journal = Files.createTempDirectory("larmu-journal").toFile()
        try {
            assertTrue(runCommand(arrayOf("reapply-revocations", journal.path), config(name)))
            // S1-d7: re-applying is idempotent and starts no sync generation (that is start-sync-generation's, once per restore).
            assertTrue(runCommand(arrayOf("reapply-revocations", journal.path), config(name)))
            assertFalse(java.io.File(journal, "sync-generation").exists())
            assertEquals(0L, maxGeneration(name))
        } finally {
            journal.deleteRecursively()
        }
        // Its SQL writes this image's columns (V5 ringer registration, V6 revoke reasons, V7 opt-in time; V8 relaxes users' age columns), as the server about to serve the restore would migrate.
        assertEquals(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "11", "12", "13"), flywayVersions(name))
    }

    /**
     * S1-d7: start-sync-generation refuses without --after-restore and says what it would do; with it, it starts the next
     * generation (database and the file next to the journal) and does not migrate the schema.
     */
    @Test fun startSyncGenerationNeedsAfterRestore() {
        val name = Pg.freshDatabase()
        Flyway.configure().dataSource(Pg.url(name), Pg.user, Pg.password).load().migrate()
        DriverManager.getConnection(Pg.url(name), Pg.user, Pg.password).use { c ->
            c.createStatement().use { s -> s.execute("""INSERT INTO users(id, auth_subject, ui_language, format_locale, display_zone_id, hour_cycle,
                age16_confirmed_at, age_policy_version, terms_version, privacy_version, event_seq, created_at, updated_at)
                VALUES ('00000000-0000-4000-8000-000000000001', 's', 'en', 'en', 'UTC', 'H23', now(), '1', '1', '1', 42, now(), now())""") }
        }
        val journal = Files.createTempDirectory("larmu-journal").toFile()
        try {
            val refused = assertFailsWith<IllegalArgumentException> { runCommand(arrayOf("start-sync-generation", journal.path), config(name)) }
            assertTrue("--after-restore" in refused.message!! && "410 FULL_SYNC_REQUIRED" in refused.message!! && "Never without a restore" in refused.message!!,
                refused.message)
            assertFalse(java.io.File(journal, "sync-generation").exists(), "nothing written when refused")
            assertEquals(0L, maxGeneration(name))
            assertTrue(runCommand(arrayOf("start-sync-generation", journal.path, "--after-restore"), config(name)))
            assertEquals("1", java.io.File(journal, "sync-generation").readText().trim())
            assertEquals(1L, maxGeneration(name))
            assertTrue(runCommand(arrayOf("start-sync-generation", "--after-restore", journal.path), config(name)), "flag in any position")
            assertEquals("2", java.io.File(journal, "sync-generation").readText().trim())
            assertFailsWith<IllegalArgumentException> { runCommand(arrayOf("start-sync-generation", "--after-restore"), config(name)) } // no directory
        } finally {
            journal.deleteRecursively()
        }
    }

    /** A database at V6 with one user at event_seq 42 (generation 0). */
    private fun generationDb(): String {
        val name = Pg.freshDatabase()
        Flyway.configure().dataSource(Pg.url(name), Pg.user, Pg.password).load().migrate()
        DriverManager.getConnection(Pg.url(name), Pg.user, Pg.password).use { c ->
            c.createStatement().use { s -> s.execute("""INSERT INTO users(id, auth_subject, ui_language, format_locale, display_zone_id, hour_cycle,
                age16_confirmed_at, age_policy_version, terms_version, privacy_version, event_seq, created_at, updated_at)
                VALUES ('00000000-0000-4000-8000-000000000001', 's', 'en', 'en', 'UTC', 'H23', now(), '1', '1', '1', 42, now(), now())""") }
        }
        return name
    }

    /** s1d7 review (low): one journal directory and only --after-restore — a second directory or a mistyped flag is refused, not ignored. */
    @Test fun startSyncGenerationRefusesExtraOrUnknownArguments() {
        val name = generationDb()
        val journal = Files.createTempDirectory("larmu-journal").toFile()
        val other = Files.createTempDirectory("larmu-journal-other").toFile()
        try {
            for (args in listOf(
                arrayOf("start-sync-generation", journal.path, other.path, "--after-restore"),
                arrayOf("start-sync-generation", journal.path, "--after-restore", "--force"),
                arrayOf("start-sync-generation", journal.path, "--after-restor", "--after-restore"),
            )) {
                val refused = assertFailsWith<IllegalArgumentException>(args.joinToString(" ")) { runCommand(args, config(name)) }
                assertTrue("usage: start-sync-generation" in refused.message!!, refused.message)
            }
            assertFalse(java.io.File(journal, "sync-generation").exists(), "nothing written when refused")
            assertFalse(java.io.File(other, "sync-generation").exists())
            assertEquals(0L, maxGeneration(name))
        } finally {
            journal.deleteRecursively(); other.deleteRecursively()
        }
    }

    /**
     * s1d7 review (low): the generation file is written inside the database transaction, so a journal directory that cannot be
     * written leaves the database as it was (no generation the file does not know of).
     */
    @Test fun startSyncGenerationRollsBackWhenTheJournalDirectoryCannotBeWritten() {
        // root writes into a read-only directory anyway, so there the failure cannot be made: skipped, not passed.
        assumeTrue("needs a non-root user", com.sun.security.auth.module.UnixSystem().uid != 0L)
        val name = generationDb()
        val journal = Files.createTempDirectory("larmu-journal").toFile()
        try {
            assertTrue(journal.setWritable(false, false))
            assertFailsWith<java.io.IOException> { runCommand(arrayOf("start-sync-generation", journal.path, "--after-restore"), config(name)) }
            assertEquals(0L, maxGeneration(name), "rolled back")
            val seq = DriverManager.getConnection(Pg.url(name), Pg.user, Pg.password).use { c ->
                c.createStatement().use { s -> s.executeQuery("SELECT event_seq, event_floor FROM users").use { r -> r.next(); r.getLong(1) to r.getLong(2) } }
            }
            assertEquals(42L to 0L, seq, "the user's cursor position untouched")
            assertFalse(java.io.File(journal, "sync-generation").exists())
        } finally {
            journal.setWritable(true, false)
            journal.deleteRecursively()
        }
    }

    private fun maxGeneration(name: String): Long = DriverManager.getConnection(Pg.url(name), Pg.user, Pg.password).use { c ->
        c.createStatement().use { s -> s.executeQuery("SELECT COALESCE(max(GREATEST(event_seq, event_floor) >> 40), 0) FROM users").use { r -> r.next(); r.getLong(1) } }
    }

    @Test fun anythingElseStartsTheService() {
        assertFalse(runCommand(emptyArray(), config("unused")))
        assertFalse(runCommand(arrayOf("serve"), config("unused")))
    }
}
