package app.larmu.core.data.db

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Each version of `larmu.db` opens the one before it (ADR 0044): the exported schemas (`schemas/`, as the host tests' assets)
 * are created and migrated by Room's MigrationTestHelper, which checks the result against the next schema; then the app's
 * own database class opens the file (Room checks the whole schema again) and reads what version 1 held.
 */
@RunWith(RobolectricTestRunner::class)
class LarmuDatabaseMigrationTest {
    private val name = "migration-test.db"

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), LarmuDatabase::class.java)

    @Test
    fun version1sLocalAlarmsAndLedgerStayWhenTheAccountTablesCome() = runTest {
        helper.createDatabase(name, 1).use { db ->
            db.execSQL(
                "INSERT INTO alarm (id, title, revision, created_at, updated_at, deleted_at, snooze_minutes, sound_id, ringing_mode) " +
                    "VALUES ('a1', 'Morning', 3, 1000, 2000, NULL, 10, 'dawn', 'SOUND_AND_VIBRATION')",
            )
            db.execSQL(
                "INSERT INTO schedule_version (alarm_id, version, effective_at, local_minute, weekdays, zone_id, start_date, end_date, enabled) " +
                    "VALUES ('a1', 1, 1000, 420, 127, 'Asia/Seoul', '2026-12-01', NULL, 1)",
            )
        }

        helper.runMigrationsAndValidate(name, 2, true).use { db ->
            db.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name LIKE 'account_%'").use { c ->
                val tables = buildList { while (c.moveToNext()) add(c.getString(0)) }
                assertTrue("account tables: $tables", tables.containsAll(listOf("account_alarm", "account_sync", "account_pending_ack")))
            }
        }

        helper.runMigrationsAndValidate(name, 3, true).use { db ->
            db.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'account_inbox'").use { c -> assertTrue("the inbox", c.moveToNext()) }
        }

        val room = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), LarmuDatabase::class.java, name).build()
        try {
            val alarm = room.alarms().get("a1")!!
            assertEquals("Morning", alarm.alarm.title)
            assertEquals(10, alarm.alarm.snoozeMinutes)
            assertEquals(listOf(420), alarm.versions.map { it.localMinute })
            assertNull("no account yet", room.account().sync())
        } finally {
            room.close()
        }
    }

    /**
     * Version 2 to 3 (R3-2b, ADR 0045): an occurrence and its events written by R2 or R3-2a read as a local alarm's (no person,
     * no membership epoch, no payload), and an ACK waiting is sendable (not held). What version 2 synced is marked to be handed
     * to the alarm core by its first call (R3-2b second review: `AccountHandoff`), and the account's cursor goes (the next sync
     * reads a snapshot); the ledger's rows and its account stay.
     */
    @Test
    fun version2sLedgerAndAcksStayWhenTheAccountPartOfTheAlarmCoreComes() = runTest {
        helper.createDatabase(name, 2).use { db ->
            db.execSQL(
                "INSERT INTO occurrence (occurrence_id, alarm_id, schedule_version, planned_at, cancelled, cancel_reason, finalized, updated_at) " +
                    "VALUES ('o1', 'a1', 1, 5000, 0, NULL, 0, 6000)",
            )
            db.execSQL(
                "INSERT INTO occurrence_event (occurrence_id, type, at, cycle_id, action_id, action_type, snooze_minutes) " +
                    "VALUES ('o1', 'RING_STARTED', 5000, 'c1', NULL, NULL, NULL)",
            )
            db.execSQL("INSERT INTO account_sync (id, user_id, device_id, cursor, snapshot_at) VALUES (0, 'u1', 'd1', 7, 100)")
            db.execSQL("INSERT INTO account_pending_ack (event_id, status, applied_revision, reason, event_seq) VALUES ('e1', 'RECEIVED', NULL, NULL, 7)")
            db.execSQL(
                "INSERT INTO account_own_state (occurrence_id, alarm_id, kind, snooze_until, own_snooze_count, remote_snooze_count, revision, action_at, last_action_id) " +
                    "VALUES ('o2', 'a2', 'DISMISSED', NULL, 0, 0, 2, 6000, NULL)",
            )
        }

        helper.runMigrationsAndValidate(name, 3, true).close()

        val room = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), LarmuDatabase::class.java, name).build()
        try {
            val entry = room.ledger().occurrence("o1")!!
            assertNull(entry.occurrence.person)
            assertNull(entry.occurrence.membershipEpoch)
            assertEquals(listOf("RING_STARTED" to null), entry.events.map { it.type to it.payload })
            assertEquals(listOf("e1" to false), room.account().allAcks().map { it.eventId to it.held })
            assertEquals(listOf("e1"), room.account().acks(10).map { it.eventId })
            assertTrue(room.account().inbox().isEmpty())
            val sync = room.account().sync()!!
            assertEquals("the same account and device row", listOf("u1", "d1", 100L), listOf(sync.userId, sync.deviceId, sync.snapshotAt))
            assertNull("a snapshot next", sync.cursor)
            assertEquals("handed to the alarm core by its first call", 1L, room.ledger().state(LarmuDatabase.HAND_OVER_ACCOUNT))
            assertEquals("the ledger stays until the snapshot replaces it", listOf("o2"), room.account().ownStates().map { it.occurrenceId })
        } finally {
            room.close()
        }
    }
}
