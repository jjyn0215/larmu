package app.larmu.server

import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.server.http.redacted
import app.larmu.server.service.PlanTable
import app.larmu.server.worker.Housekeeping
import app.larmu.shared.protocol.JobAccepted
import io.ktor.http.HttpStatusCode.Companion.Accepted
import io.ktor.http.HttpStatusCode.Companion.NoContent
import io.ktor.http.HttpStatusCode.Companion.OK
import io.ktor.http.HttpStatusCode.Companion.Unauthorized
import java.io.File
import java.sql.SQLException
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** The privacy policy's retention (docs/legal privacy 4) as Housekeeping runs it: legal review M1, M2 and L5 (2026-12-03). */
class RetentionTest {
    private fun TestEnv.count(sql: String, vararg args: Any?) = db.blockingTx { sqlQuery(sql, *args) { it.getInt(1) } }.single()
    private suspend fun TestEnv.housekeeping() = Housekeeping(app, api.rights, null).runOnce()
    private fun TestEnv.rowsOf(device: String) = UUID.fromString(device).let { id ->
        count("SELECT (SELECT count(*) FROM devices WHERE id = ?) + (SELECT count(*) FROM sessions WHERE device_id = ?)", id, id)
    }

    /** M1: the exported journal's day files go with its rows, 90 days after the day's last entry; other files stay. */
    @Test fun exportedJournalFilesGoAfterNinetyDays() = TestEnv().use { env ->
        env.http {
            user("ann")
            val tablet = login("ann", installation = "tablet-ann-1")
            tablet.post("/sessions/revoke", """{"scope":"CURRENT"}""").expect(NoContent)
            env.housekeeping()
            val first = File(env.journalDir, "revocations-2026-10-19.jsonl")
            assertEquals(listOf(first.name), env.journalDir.list()!!.toList())
            val other = File(env.journalDir, "notes.txt").apply { writeText("kept") }
            // Exactly 90 days after the entry (2026-10-19T21:50Z): the row and its day's file are still within the period.
            env.clock.advance(90.days)
            val later = login("ann", installation = "tablet-ann-2")
            later.post("/sessions/revoke", """{"scope":"CURRENT"}""").expect(NoContent)
            env.housekeeping()
            assertTrue(first.exists())
            // Past the day's end + 90 days (2027-01-18T00:00Z): the file goes with its row; the new day's file stays.
            env.clock.advance(3.hours)
            env.housekeeping()
            assertFalse(first.exists())
            assertTrue(File(env.journalDir, "revocations-2027-01-17.jsonl").exists())
            assertTrue(other.exists(), "not a journal file")
            assertEquals(1, env.count("SELECT count(*) FROM revocation_journal"))
            // A restore still reads what is left.
            assertEquals(listOf("SESSION_REVOKED"), env.api.rights.readJournal(env.journalDir).map { it.kind })
        }
    }

    /** L4: only a day's regular file goes; a link (or its target) and a directory under a journal name stay. */
    @Test fun pruningLeavesLinksAndDirectoriesAlone() = TestEnv().use { env ->
        val dir = java.nio.file.Files.createTempDirectory("larmu-journal").toFile()
        val outside = java.nio.file.Files.createTempDirectory("larmu-outside").toFile()
        try {
            val old = File(dir, "revocations-2020-01-01.jsonl").apply { writeText("{}\n") }
            val target = File(outside, "revocations-2020-01-02.jsonl").apply { writeText("kept") }
            val link = java.nio.file.Files.createSymbolicLink(File(dir, "revocations-2020-01-02.jsonl").toPath(), target.toPath())
            val folder = File(dir, "revocations-2020-01-03.jsonl").apply { mkdir() }
            assertEquals(1, env.api.rights.pruneJournal(dir, kotlinx.datetime.Instant.parse("2021-01-01T00:00:00Z")))
            assertFalse(old.exists())
            assertTrue(java.nio.file.Files.isSymbolicLink(link) && target.readText() == "kept", "the link and its target stay")
            assertTrue(folder.isDirectory)
        } finally {
            dir.deleteRecursively(); outside.deleteRecursively()
        }
    }

    /**
     * M2: a browser's rows go 30 days after its sign-in ended — also a sign-in left to lapse (never retired) and one ended by a
     * sign-out everywhere; a sign-out and a later sign-in that retires the row keep working as before.
     */
    @Test fun aBrowserGoesThirtyDaysAfterItsSignInEnded() = TestEnv(plans = PlanTable(free = PlanTable.FREE.copy(webSessions = 2))).use { env ->
        env.http {
            val phone = user("ann")
            val lapsed = web("ann")
            val signedOut = web("ann")
            signedOut.post("/sessions/revoke", """{"scope":"CURRENT"}""").expect(NoContent)
            // Day 7: the lapsed browser's session expires; nothing retires its row.
            env.clock.advance(7.days + 1.minutes)
            lapsed.get("/devices").expect(Unauthorized)
            env.housekeeping()
            assertEquals(2, env.rowsOf(lapsed.deviceId)); assertEquals(2, env.rowsOf(signedOut.deviceId))
            assertEquals(1, env.count("SELECT count(*) FROM devices WHERE id = ? AND revoked_at IS NULL", UUID.fromString(lapsed.deviceId)))
            // Day 30: the signed-out browser goes; the lapsed one ended on day 7.
            env.clock.advance(23.days)
            env.housekeeping()
            assertEquals(0, env.rowsOf(signedOut.deviceId)); assertEquals(2, env.rowsOf(lapsed.deviceId))
            // Day 37: the lapsed one goes too. The phone (not a browser) stays.
            env.clock.advance(7.days)
            env.housekeeping()
            assertEquals(0, env.rowsOf(lapsed.deviceId))
            assertEquals(1, env.count("SELECT count(*) FROM devices WHERE id = ?", UUID.fromString(phone.deviceId)))

            // A sign-out everywhere ends the browser's session but leaves its row unretired.
            val phone2 = login("ann", installation = "install-ann-2")
            val everywhere = web("ann")
            phone2.post("/sessions/revoke", """{"scope":"ALL"}""").expect(NoContent)
            assertEquals(1, env.count("SELECT count(*) FROM devices WHERE id = ? AND revoked_at IS NULL", UUID.fromString(everywhere.deviceId)))
            env.clock.advance(30.days - 1.minutes)
            env.housekeeping()
            assertEquals(2, env.rowsOf(everywhere.deviceId))
            env.clock.advance(2.minutes)
            env.housekeeping()
            assertEquals(0, env.rowsOf(everywhere.deviceId))

            // A browser whose session lapsed and whose row a later sign-in retired goes 30 days after the lapse, not the retiring.
            val old = web("ann")
            env.clock.advance(20.days)
            val fresh = web("ann")
            assertEquals(1, env.count("SELECT count(*) FROM devices WHERE id = ? AND revoked_at IS NOT NULL", UUID.fromString(old.deviceId)))
            env.clock.advance(17.days + 1.minutes)
            env.housekeeping()
            assertEquals(0, env.rowsOf(old.deviceId))
            fresh.get("/devices").expect(Unauthorized) // lapsed on its own day 7, kept until its day 37
            assertEquals(2, env.rowsOf(fresh.deviceId))
        }
    }

    /** L5: ACKs, import maps, export job records and finished deletions are not kept until the account is deleted. */
    @Test fun requestRecordsGoAfterTheirPeriod() = TestEnv().use { env ->
        env.http {
            val ann = user("ann"); val bob = user("bob")
            val annId = UUID.fromString(ann.userId)
            env.db.blockingTx {
                sqlUpdate("INSERT INTO delivery_acks(event_id, device_id, status, received_at) VALUES (?, ?, 'APPLIED', ?)",
                    UUID.randomUUID(), UUID.fromString(ann.deviceId), env.clock.now())
                sqlUpdate("INSERT INTO imports(user_id, import_id, local_alarm_id, alarm_id, created_at) VALUES (?, ?, 'local-1', ?, ?)",
                    annId, UUID.randomUUID(), UUID.randomUUID(), env.clock.now())
            }
            ann.post("/sessions/reauth", """{"idToken":"dev:ann"}""", idem = null).expect(OK)
            ann.post("/account/export", "{}").expect(Accepted).decode<JobAccepted>()
            env.housekeeping()
            env.clock.advance(16.minutes)
            env.housekeeping()
            assertEquals(1, env.count("SELECT count(*) FROM export_jobs WHERE status = 'EXPIRED' AND result IS NULL"))
            bob.post("/sessions/reauth", """{"idToken":"dev:bob"}""", idem = null).expect(OK)
            bob.post("/account/deletion", """{"confirm":true}""").expect(Accepted)
            env.worker().drain()
            env.housekeeping()
            assertEquals(1, env.count("SELECT count(*) FROM deletion_jobs WHERE status = 'COMPLETED'"))

            env.clock.advance(30.days)
            env.housekeeping()
            assertEquals(0, env.count("SELECT count(*) FROM delivery_acks"))
            assertEquals(0, env.count("SELECT count(*) FROM imports"))
            assertEquals(0, env.count("SELECT count(*) FROM export_jobs"))
            assertEquals(1, env.count("SELECT count(*) FROM deletion_jobs"), "kept as long as the journal")
            env.clock.advance(60.days + 1.minutes)
            env.housekeeping()
            assertEquals(0, env.count("SELECT count(*) FROM deletion_jobs"))
        }
    }

    /** L5: an unexpected failure is logged by type and code location only — never its message (values, titles, tokens). */
    @Test fun aLoggedFailureCarriesNoMessage() {
        val failure = IllegalStateException("wrapper Morning run las_secret-token",
            SQLException("duplicate key value (title)=(Morning run) for ann@example.com", "23505"))
        val line = failure.redacted()
        assertTrue(line.startsWith("java.lang.IllegalStateException at "), line)
        assertTrue("java.sql.SQLException sqlState=23505 at " in line, line)
        for (secret in listOf("Morning", "las_", "ann@", "duplicate")) assertFalse(secret in line, line)
    }
}
