package app.larmu.core.data.db

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** An alarm row with every version of its rule. */
data class AlarmWithVersions(
    @Embedded val alarm: AlarmEntity,
    @Relation(parentColumn = "id", entityColumn = "alarm_id") val versions: List<ScheduleVersionEntity>,
)

/** An occurrence row with its events. */
data class OccurrenceWithEvents(
    @Embedded val occurrence: OccurrenceEntity,
    @Relation(parentColumn = "occurrence_id", entityColumn = "occurrence_id") val events: List<OccurrenceEventEntity>,
)

@Dao
interface AlarmDao {
    @androidx.room.Transaction
    @Query("SELECT * FROM alarm WHERE deleted_at IS NULL ORDER BY created_at, id")
    fun observeLive(): Flow<List<AlarmWithVersions>>

    @androidx.room.Transaction
    @Query("SELECT * FROM alarm WHERE id = :id")
    fun observe(id: String): Flow<AlarmWithVersions?>

    @androidx.room.Transaction
    @Query("SELECT * FROM alarm WHERE id = :id")
    suspend fun get(id: String): AlarmWithVersions?

    /** Every alarm, tombstones too: a deleted alarm's registered occurrences still have to be cancelled. */
    @androidx.room.Transaction
    @Query("SELECT * FROM alarm ORDER BY created_at, id")
    suspend fun all(): List<AlarmWithVersions>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(alarm: AlarmEntity)

    /** The compare-and-set write of an edit: 0 rows when the stored revision is no longer [baseRevision]. */
    @Query(
        "UPDATE alarm SET title = :title, revision = :revision, updated_at = :updatedAt, deleted_at = :deletedAt, " +
            "snooze_minutes = :snoozeMinutes, sound_id = :soundId, ringing_mode = :ringingMode WHERE id = :id AND revision = :baseRevision",
    )
    suspend fun update(
        id: String, baseRevision: Long, revision: Long, title: String, updatedAt: Long, deletedAt: Long?,
        snoozeMinutes: Int, soundId: String, ringingMode: String,
    ): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertVersion(version: ScheduleVersionEntity)
}

@Dao
interface LedgerDao {
    @androidx.room.Transaction
    @Query("SELECT * FROM occurrence WHERE alarm_id = :alarmId ORDER BY planned_at, occurrence_id")
    suspend fun occurrences(alarmId: String): List<OccurrenceWithEvents>

    @androidx.room.Transaction
    @Query("SELECT * FROM occurrence WHERE occurrence_id = :occurrenceId")
    suspend fun occurrence(occurrenceId: String): OccurrenceWithEvents?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertOccurrence(occurrence: OccurrenceEntity): Long

    @Query("UPDATE occurrence SET cancelled = 1, cancel_reason = :reason, updated_at = :at WHERE occurrence_id = :occurrenceId AND cancelled = 0")
    suspend fun cancel(occurrenceId: String, reason: String, at: Long): Int

    @Query("UPDATE occurrence SET finalized = 1, updated_at = :at WHERE occurrence_id = :occurrenceId AND finalized = 0")
    suspend fun finalize(occurrenceId: String, at: Long): Int

    /** The end marks go: the owner they were of is not the occurrence's any more (`LedgerStore.changeOwner`). */
    @Query("UPDATE occurrence SET cancelled = 0, cancel_reason = NULL, finalized = 0, updated_at = :at WHERE occurrence_id = :occurrenceId")
    suspend fun reopen(occurrenceId: String, at: Long): Int

    @Insert
    suspend fun insertEvent(event: OccurrenceEventEntity): Long

    @Query("SELECT * FROM os_reservation ORDER BY trigger_at, occurrence_id")
    suspend fun reservations(): List<ReservationEntity>

    @Query("SELECT * FROM os_reservation WHERE occurrence_id = :occurrenceId")
    suspend fun reservation(occurrenceId: String): ReservationEntity?

    @Query("SELECT * FROM os_reservation ORDER BY trigger_at, occurrence_id")
    fun observeReservations(): Flow<List<ReservationEntity>>

    @Upsert
    suspend fun upsertReservation(reservation: ReservationEntity)

    @Query("DELETE FROM os_reservation WHERE occurrence_id = :occurrenceId")
    suspend fun deleteReservation(occurrenceId: String): Int

    @Query("UPDATE os_reservation SET delivered_at = :at WHERE occurrence_id = :occurrenceId AND trigger_at = :triggerAt AND delivered_at IS NULL")
    suspend fun markDelivered(occurrenceId: String, triggerAt: Long, at: Long): Int

    @Query("UPDATE os_reservation SET delivered_at = :at WHERE occurrence_id = :occurrenceId AND trigger_at <= :at AND delivered_at IS NULL")
    suspend fun markDue(occurrenceId: String, at: Long): Int

    @Query("SELECT value FROM engine_state WHERE name = :name")
    suspend fun state(name: String): Long?

    @Upsert
    suspend fun putState(state: EngineStateEntity)

    @Query("DELETE FROM engine_state WHERE name = :name")
    suspend fun dropState(name: String): Int
}
