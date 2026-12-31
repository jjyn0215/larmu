package app.larmu.core.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/*
 * The ledger (R2, PRD 6.3, native-migration-plan 2.3). Moments are epoch milliseconds (UTC), dates ISO `yyyy-MM-dd` on the
 * alarm zone's calendar, a wall time the minute of the day. Enum columns hold the enum's name.
 */

/**
 * A local alarm. A delete is a tombstone ([deletedAt]): its occurrences after that moment are cancelled and it never comes
 * back. [snoozeMinutes] and [soundId] are the person's settings, [ringingMode] this device's (ADR 0015); R3 moves the first two
 * where the account model keeps them.
 */
@Entity(tableName = "alarm")
data class AlarmEntity(
    @PrimaryKey val id: String,
    val title: String,
    val revision: Long,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "deleted_at") val deletedAt: Long?,
    @ColumnInfo(name = "snooze_minutes") val snoozeMinutes: Int,
    @ColumnInfo(name = "sound_id") val soundId: String,
    @ColumnInfo(name = "ringing_mode") val ringingMode: String,
)

/** One version of an alarm's rule (`ScheduleVersion`); a changed rule adds a version, a version never changes. */
@Entity(
    tableName = "schedule_version",
    primaryKeys = ["alarm_id", "version"],
    foreignKeys = [ForeignKey(entity = AlarmEntity::class, parentColumns = ["id"], childColumns = ["alarm_id"], onDelete = ForeignKey.CASCADE)],
)
data class ScheduleVersionEntity(
    @ColumnInfo(name = "alarm_id") val alarmId: String,
    val version: Long,
    @ColumnInfo(name = "effective_at") val effectiveAt: Long,
    @ColumnInfo(name = "local_minute") val localMinute: Int,
    /** The wire's bitset: bit0 = MON … bit6 = SUN, 0 = once. */
    val weekdays: Int,
    @ColumnInfo(name = "zone_id") val zoneId: String,
    @ColumnInfo(name = "start_date") val startDate: String,
    @ColumnInfo(name = "end_date") val endDate: String?,
    val enabled: Boolean,
)

/**
 * An occurrence this device has dealt with (`LedgerOccurrence`): a row is written when it is first registered with the OS or
 * cancelled. [cancelled] is a tombstone (never registered again), [finalized] its end recorded. What happened to it (rings,
 * actions) is in [OccurrenceEventEntity].
 */
@Entity(tableName = "occurrence", indices = [Index("alarm_id")])
data class OccurrenceEntity(
    @PrimaryKey @ColumnInfo(name = "occurrence_id") val occurrenceId: String,
    @ColumnInfo(name = "alarm_id") val alarmId: String,
    @ColumnInfo(name = "schedule_version") val scheduleVersion: Long,
    @ColumnInfo(name = "planned_at") val plannedAt: Long,
    val cancelled: Boolean = false,
    @ColumnInfo(name = "cancel_reason") val cancelReason: String? = null,
    val finalized: Boolean = false,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    /** Whose occurrence: an account alarm's person (the user ID); null for a local alarm (`LedgerEntry.LOCAL_PERSON`). */
    val person: String? = null,
    /** The person's membership epoch in the alarm's group when the occurrence came into the ledger; null: none (personal, local). */
    @ColumnInfo(name = "membership_epoch") val membershipEpoch: Long? = null,
)

/**
 * An event of one occurrence as the member reducer took it (`MemberReducer`), in this device's order ([seq]). Only events
 * the reducer applied are written (and a group effect it refused: its counts still count), so replaying them in order
 * rebuilds the same state.
 */
@Entity(tableName = "occurrence_event", indices = [Index("occurrence_id")])
data class OccurrenceEventEntity(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    @ColumnInfo(name = "occurrence_id") val occurrenceId: String,
    val type: String,
    val at: Long,
    @ColumnInfo(name = "cycle_id") val cycleId: String? = null,
    @ColumnInfo(name = "action_id") val actionId: String? = null,
    @ColumnInfo(name = "action_type") val actionType: String? = null,
    @ColumnInfo(name = "snooze_minutes") val snoozeMinutes: Int? = null,
    /** An account delivery's content (a confirmed own state, a group effect, a revocation; R3-2b), JSON. */
    val payload: String? = null,
)

/**
 * What this device asked AlarmManager for (it cannot be asked what it holds): one per occurrence, the trigger's kind and
 * moment. [api] is which alarms it took (exact alarm clock, the inexact alarm, both, or `FAILED`: it refused), [bootCount]
 * the boot it was asked in (the OS forgets every alarm at a reboot), [until] the ring's end for a late or resumed ring,
 * [deliveredAt] when a trigger asked for this moment first reached the receiver.
 */
@Entity(tableName = "os_reservation")
data class ReservationEntity(
    @PrimaryKey @ColumnInfo(name = "occurrence_id") val occurrenceId: String,
    @ColumnInfo(name = "alarm_id") val alarmId: String,
    val kind: String,
    @ColumnInfo(name = "trigger_at") val triggerAt: Long,
    val until: Long?,
    val api: String,
    @ColumnInfo(name = "boot_count") val bootCount: Int?,
    @ColumnInfo(name = "registered_at") val registeredAt: Long,
    @ColumnInfo(name = "delivered_at") val deliveredAt: Long? = null,
)

/** A value of the alarm core's own state by [name]: `sentinel_boot`, the boot its sentinel job was scheduled in (`AlarmEngine`). */
@Entity(tableName = "engine_state")
data class EngineStateEntity(
    @PrimaryKey val name: String,
    val value: Long?,
)
