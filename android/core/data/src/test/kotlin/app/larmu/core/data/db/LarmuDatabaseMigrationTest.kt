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
}
