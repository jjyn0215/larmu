package app.larmu.core.data.db

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * The app's database in credential-encrypted storage (`larmu.db`): readable only after the first unlock. Before it the alarm
 * core works from the device-protected copy (PRD 6.3.7). Builds are on devices already (R2's on redroid and the test phones),
 * so every schema change is a new version with a migration from the one before, tested against the exported schemas
 * (`schemas/`, MigrationTestHelper; ADR 0044). 1: R2 (local alarms, the occurrence ledger, reservations). 2: R3-2's account
 * ledger (new tables only, an automatic migration). 3: R3-2b's account alarms in the alarm core (ADR 0045): an occurrence's
 * person and membership epoch, an event's payload, the held ACK, the inbox (new nullable or defaulted columns and a new table,
 * an automatic migration), and the account read again from a snapshot ([ReadAccountAgain]).
 */
@Database(
    entities = [
        AlarmEntity::class, ScheduleVersionEntity::class, OccurrenceEntity::class, OccurrenceEventEntity::class, ReservationEntity::class,
        EngineStateEntity::class,
        AccountAlarmEntity::class, AccountScheduleVersionEntity::class, AccountParticipationEntity::class, AccountBindingEntity::class,
        AccountOwnStateEntity::class, AccountEffectEntity::class, AccountGroupEntity::class, AccountSyncEntity::class, PendingAckEntity::class,
        AccountInboxEntity::class,
    ],
    version = 3,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3, spec = LarmuDatabase.ReadAccountAgain::class)],
)
abstract class LarmuDatabase : RoomDatabase() {
    abstract fun alarms(): AlarmDao
    abstract fun ledger(): LedgerDao
    abstract fun account(): AccountDao

    /**
     * Version 2 to 3 (R3-2b review): what version 2 synced went into the account ledger only — its own states and effects never
     * reached the alarm core, which version 3 hands them to as they come ([app.larmu.core.data.sync.AccountHandoff]). The
     * cursor goes, so the next sync reads a snapshot, and a snapshot gives the alarm core every own state and effect the account
     * has (`AccountLedger.replace`): a dismissal synced before the update closes its occurrence here too. The rest stays.
     */
    class ReadAccountAgain : AutoMigrationSpec {
        override fun onPostMigrate(db: SupportSQLiteDatabase) {
            db.execSQL("UPDATE account_sync SET cursor = NULL")
        }
    }

    companion object {
        const val NAME = "larmu.db"
    }
}
