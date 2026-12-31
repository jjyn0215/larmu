package app.larmu.core.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * The app's database in credential-encrypted storage (`larmu.db`): readable only after the first unlock. Before it the alarm
 * core works from the device-protected copy (PRD 6.3.7). Version 1 is not frozen until the first release (R6): until then the
 * schema changes in place; from then on every change is a migration tested against the exported schema.
 */
@Database(
    entities = [
        AlarmEntity::class, ScheduleVersionEntity::class, OccurrenceEntity::class, OccurrenceEventEntity::class, ReservationEntity::class,
        EngineStateEntity::class,
        AccountAlarmEntity::class, AccountScheduleVersionEntity::class, AccountParticipationEntity::class, AccountBindingEntity::class,
        AccountOwnStateEntity::class, AccountEffectEntity::class, AccountGroupEntity::class, AccountSyncEntity::class, PendingAckEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class LarmuDatabase : RoomDatabase() {
    abstract fun alarms(): AlarmDao
    abstract fun ledger(): LedgerDao
    abstract fun account(): AccountDao

    companion object {
        const val NAME = "larmu.db"
    }
}
