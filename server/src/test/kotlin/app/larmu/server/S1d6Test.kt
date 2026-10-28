package app.larmu.server

import app.larmu.server.db.sqlQuery
import app.larmu.server.db.sqlUpdate
import app.larmu.server.service.SyncGenerationFile
import app.larmu.server.service.startSyncGeneration
import app.larmu.shared.protocol.ApiError
import app.larmu.shared.protocol.RingPlanResponse
import app.larmu.shared.protocol.SyncCursor
import app.larmu.shared.protocol.SyncPage
import app.larmu.shared.protocol.SyncSnapshot
import io.ktor.http.HttpStatusCode.Companion.Gone
import io.ktor.http.HttpStatusCode.Companion.OK
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * S1-d6 (docs/s1-verification.md 14.12): after a restore every cursor handed out before it is told to take a snapshot, and the
 * snapshot is known as a restored server's — instead of a device past the restored position silently getting empty pages.
 */
class S1d6Test {
    private fun Res.restored() = expect(Gone, "FULL_SYNC_REQUIRED").also { assertEquals(SyncCursor.SERVER_RESTORED, decode<ApiError>().reason, body) }

    /** The restore itself: the database back at [cursor] for [userId] (its later events gone), as a PITR/dump restore leaves it. */
    private fun TestEnv.restoreTo(userId: String, cursor: Long) = db.blockingTx {
        val user = UUID.fromString(userId)
        sqlUpdate("DELETE FROM delivery_outbox WHERE user_id = ? AND event_seq > ?", user, cursor)
        sqlUpdate("DELETE FROM sync_events WHERE user_id = ? AND event_seq > ?", user, cursor)
        sqlUpdate("UPDATE users SET event_seq = ? WHERE id = ?", cursor, user)
    }

    /** The runbook step (`start-sync-generation --after-restore`, S1-d7): a new generation, recorded in [dir] like the command does. */
    private fun TestEnv.startGeneration(dir: File): Long =
        db.blockingTx { startSyncGeneration(SyncGenerationFile.read(dir)) { SyncGenerationFile.write(dir, it) } }

    private suspend fun Actor.cursor() = get("/sync/snapshot").expect(OK).decode<SyncSnapshot>().cursor

    @Test fun cursorsFromBeforeARestoreAreToldToTakeASnapshot() = TestEnv().use { env ->
        val journal = Files.createTempDirectory("larmu-journal").toFile()
        try {
            env.http {
                val phone = user("ann"); val web = ringingWeb("ann")
                phone.personalAlarm("One")
                val restorePoint = phone.cursor()
                phone.personalAlarm("Two"); phone.personalAlarm("Three")
                val reached = phone.cursor()
                assertTrue(reached > restorePoint && SyncCursor.generation(reached) == 0L)
                // Restored to before "Two": without a new generation the phone, already past that point, would read nothing.
                env.restoreTo(phone.userId, restorePoint)
                assertEquals(0, phone.get("/sync?cursor=$reached").expect(OK).decode<SyncPage>().events.size, "the bug this fixes")
                assertEquals(1L, env.startGeneration(journal))
                assertEquals("1", File(journal, SyncGenerationFile.NAME).readText().trim())
                // Every cursor from before — past the restored point or not — is told the server was restored.
                phone.get("/sync?cursor=$reached").restored()
                phone.get("/sync?cursor=$restorePoint").restored()
                phone.get("/sync?cursor=0").restored()
                phone.get("/events?cursor=$reached").restored()
                // The snapshot is in the new generation; the shared rule knows it as a restored server's.
                val snapshot = phone.get("/sync/snapshot").expect(OK).decode<SyncSnapshot>()
                assertEquals(SyncCursor.base(1), snapshot.cursor)
                assertTrue(SyncCursor.serverRestored(reached, snapshot.cursor))
                assertTrue(SyncCursor.serverRestored(restorePoint, snapshot.cursor))
                // Nothing written after the restore is missed from the new cursor on; the web's ring plan cursor moves with it.
                phone.personalAlarm("After")
                val page = phone.get("/sync?cursor=${snapshot.cursor}").expect(OK).decode<SyncPage>()
                assertTrue(page.events.isNotEmpty() && page.nextCursor > snapshot.cursor, "$page")
                assertTrue(web.get("/ring-plan").expect(OK).decode<RingPlanResponse>().cursor >= SyncCursor.base(1))
                assertFalse(SyncCursor.serverRestored(snapshot.cursor, page.nextCursor))
            }
        } finally { journal.deleteRecursively() }
    }

    /** Restoring to a point before an earlier restore cannot reuse that restore's generation: the file outside the database knows it. */
    @Test fun aRestoreBeforeAnEarlierRestoreStillStartsAHigherGeneration() = TestEnv().use { env ->
        val journal = Files.createTempDirectory("larmu-journal").toFile()
        try {
            env.http {
                val phone = user("ann")
                val old = phone.cursor()
                assertEquals(1L, env.startGeneration(journal))
                phone.personalAlarm("In generation 1")
                val gen1 = phone.cursor()
                assertEquals(1L, SyncCursor.generation(gen1))
                // The database goes back to before that first restore (generation 0 again), the file still says 1.
                env.db.blockingTx { sqlUpdate("UPDATE users SET event_seq = ?, event_floor = 0", old) }
                assertEquals(2L, env.startGeneration(journal))
                phone.get("/sync?cursor=$gen1").restored()
                assertEquals(SyncCursor.base(2), phone.cursor())
                // Run twice by mistake: one more generation, still nothing replayed from before.
                assertEquals(3L, env.startGeneration(journal))
                phone.get("/sync?cursor=${SyncCursor.base(2)}").restored()
            }
        } finally { journal.deleteRecursively() }
    }

    /** A cursor older than the retained log (Housekeeping's floor, same generation) stays a plain 410 without the restore reason. */
    @Test fun anOrdinaryLogFloorIsNotARestore() = TestEnv().use { env ->
        env.http {
            val phone = user("ann")
            phone.personalAlarm("One"); phone.personalAlarm("Two")
            val now = phone.cursor()
            env.db.blockingTx { sqlUpdate("UPDATE users SET event_floor = ? WHERE id = ?", now, UUID.fromString(phone.userId)) }
            assertNull(phone.get("/sync?cursor=0").expect(Gone, "FULL_SYNC_REQUIRED").decode<ApiError>().reason)
            phone.get("/sync?cursor=$now").expect(OK)
            assertEquals(0L, env.db.blockingTx { sqlQuery("SELECT max(event_seq >> 40) FROM users") { it.getLong(1) } }.single())
        }
    }
}
