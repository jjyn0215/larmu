package app.larmu.core.data.db

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * The app's database in credential-encrypted storage (`larmu.db`): readable only after the first unlock. Before it the alarm
 * core works from the device-protected copy (PRD 6.3.7). Builds are on devices already (R2's on redroid and the test phones),
 * so every schema change is a new version with a migration from the one before, tested against the exported schemas
 * (`schemas/`, MigrationTestHelper; ADR 0044). 1: R2 (local alarms, the occurrence ledger, reservations). 2: R3-2's account
 * ledger (new tables only, an automatic migration). 3: R3-2b's account alarms in the alarm core (ADR 0045): an occurrence's
 * person and membership epoch, an event's payload, the held ACK, the inbox (new nullable or defaulted columns and a new table,
 * an automatic migration).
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
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)],
)
abstract class LarmuDatabase : RoomDatabase() {
    abstract fun alarms(): AlarmDao
    abstract fun ledger(): LedgerDao
    abstract fun account(): AccountDao

    companion object {
        const val NAME = "larmu.db"
    }
}
