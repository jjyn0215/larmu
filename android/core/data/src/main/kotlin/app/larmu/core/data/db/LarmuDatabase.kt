package app.larmu.core.data.db

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * The app's database in credential-encrypted storage (`larmu.db`): readable only after the first unlock. Before it the alarm
 * core works from the device-protected copy (PRD 6.3.7). Builds are on devices already (R2's on redroid and the test phones),
 * so every schema change is a new version with a migration from the one before, tested against the exported schemas
 * (`schemas/`, MigrationTestHelper; ADR 0044). 1: R2 (local alarms, the occurrence ledger, reservations). 2: R3-2's account
 * ledger (new tables only, an automatic migration).
 */
@Database(
    entities = [
        AlarmEntity::class, ScheduleVersionEntity::class, OccurrenceEntity::class, OccurrenceEventEntity::class, ReservationEntity::class,
        EngineStateEntity::class,
        AccountAlarmEntity::class, AccountScheduleVersionEntity::class, AccountParticipationEntity::class, AccountBindingEntity::class,
        AccountOwnStateEntity::class, AccountEffectEntity::class, AccountGroupEntity::class, AccountSyncEntity::class, PendingAckEntity::class,
    ],
    version = 2,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
abstract class LarmuDatabase : RoomDatabase() {
    abstract fun alarms(): AlarmDao
    abstract fun ledger(): LedgerDao
    abstract fun account(): AccountDao

    companion object {
        const val NAME = "larmu.db"
    }
}
