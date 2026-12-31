package app.larmu.core.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert

/** The account ledger's rows (R3-2). Only [app.larmu.core.data.sync.AccountLedger] writes them, each change in one transaction. */
@Dao
interface AccountDao {
    @Query("SELECT * FROM account_sync WHERE id = 0")
    suspend fun sync(): AccountSyncEntity?

    @Upsert
    suspend fun putSync(row: AccountSyncEntity)

    @Query("UPDATE account_sync SET cursor = :cursor WHERE id = 0")
    suspend fun setCursor(cursor: Long?)

    // ------------------------------------------------------------------------------------------------------------- alarms

    @Query("SELECT * FROM account_alarm WHERE alarm_id = :id")
    suspend fun alarm(id: String): AccountAlarmEntity?

    @Query("SELECT * FROM account_alarm ORDER BY alarm_id")
    suspend fun alarms(): List<AccountAlarmEntity>

    @Upsert
    suspend fun putAlarm(row: AccountAlarmEntity)

    @Query("SELECT * FROM account_schedule_version WHERE alarm_id = :alarmId ORDER BY version")
    suspend fun versions(alarmId: String): List<AccountScheduleVersionEntity>

    @Query("SELECT * FROM account_schedule_version ORDER BY alarm_id, version")
    suspend fun allVersions(): List<AccountScheduleVersionEntity>

    @Upsert
    suspend fun putVersions(rows: List<AccountScheduleVersionEntity>)

    @Query("DELETE FROM account_schedule_version WHERE alarm_id = :alarmId AND version NOT IN (:keep)")
    suspend fun keepVersions(alarmId: String, keep: List<Long>)

    // ----------------------------------------------------------------------------------------- participation and binding

    @Query("SELECT * FROM account_participation WHERE alarm_id = :alarmId")
    suspend fun participation(alarmId: String): AccountParticipationEntity?

    @Query("SELECT * FROM account_participation ORDER BY alarm_id")
    suspend fun participations(): List<AccountParticipationEntity>

    @Upsert
    suspend fun putParticipation(row: AccountParticipationEntity)

    @Query("SELECT * FROM account_binding WHERE alarm_id = :alarmId")
    suspend fun binding(alarmId: String): AccountBindingEntity?

    @Query("SELECT * FROM account_binding ORDER BY alarm_id")
    suspend fun bindings(): List<AccountBindingEntity>

    @Upsert
    suspend fun putBinding(row: AccountBindingEntity)

    // ------------------------------------------------------------------------------------------------ states and effects

    @Query("SELECT * FROM account_own_state WHERE occurrence_id = :occurrenceId")
    suspend fun ownState(occurrenceId: String): AccountOwnStateEntity?

    @Query("SELECT * FROM account_own_state ORDER BY occurrence_id")
    suspend fun ownStates(): List<AccountOwnStateEntity>

    @Upsert
    suspend fun putOwnState(row: AccountOwnStateEntity)

    @Query("SELECT * FROM account_effect WHERE effect_id = :effectId")
    suspend fun effect(effectId: String): AccountEffectEntity?

    @Query("SELECT * FROM account_effect ORDER BY effect_id")
    suspend fun effects(): List<AccountEffectEntity>

    @Upsert
    suspend fun putEffect(row: AccountEffectEntity)

    // ------------------------------------------------------------------------------------------------------------- groups

    @Query("SELECT * FROM account_group WHERE group_id = :groupId")
    suspend fun group(groupId: String): AccountGroupEntity?

    @Query("SELECT * FROM account_group ORDER BY group_id")
    suspend fun groups(): List<AccountGroupEntity>

    @Upsert
    suspend fun putGroup(row: AccountGroupEntity)

    // ------------------------------------------------------------------------------------------------------------- ACKs

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAcks(rows: List<PendingAckEntity>)

    /** The ACKs that may be sent (not [PendingAckEntity.held]). */
    @Query("SELECT * FROM account_pending_ack WHERE held = 0 ORDER BY event_seq, event_id LIMIT :limit")
    suspend fun acks(limit: Int): List<PendingAckEntity>

    @Query("SELECT * FROM account_pending_ack ORDER BY event_seq, event_id")
    suspend fun allAcks(): List<PendingAckEntity>

    /** The alarm core took what the ledger holds and ran a pass with it: the held ACKs may go. */
    @Query("UPDATE account_pending_ack SET held = 0 WHERE held = 1")
    suspend fun releaseAcks(): Int

    @Query("DELETE FROM account_pending_ack WHERE event_id IN (:eventIds)")
    suspend fun dropAcks(eventIds: List<String>)

    // ------------------------------------------------------------------------------------------------------------ removal

    /** What a tombstone keeps of an alarm: nothing but its row. */
    @Query("DELETE FROM account_schedule_version WHERE alarm_id = :alarmId")
    suspend fun dropVersions(alarmId: String)

    @Query("DELETE FROM account_participation WHERE alarm_id = :alarmId")
    suspend fun dropParticipation(alarmId: String)

    @Query("DELETE FROM account_binding WHERE alarm_id = :alarmId")
    suspend fun dropBinding(alarmId: String)

    @Query("DELETE FROM account_own_state WHERE alarm_id = :alarmId")
    suspend fun dropOwnStates(alarmId: String)

    @Query("DELETE FROM account_effect WHERE alarm_id = :alarmId")
    suspend fun dropEffects(alarmId: String)

    @Query("DELETE FROM account_alarm")
    suspend fun clearAlarms()

    @Query("DELETE FROM account_schedule_version")
    suspend fun clearVersions()

    @Query("DELETE FROM account_participation")
    suspend fun clearParticipations()

    @Query("DELETE FROM account_binding")
    suspend fun clearBindings()

    @Query("DELETE FROM account_own_state")
    suspend fun clearOwnStates()

    @Query("DELETE FROM account_effect")
    suspend fun clearEffects()

    @Query("DELETE FROM account_group")
    suspend fun clearGroups()

    @Query("DELETE FROM account_pending_ack")
    suspend fun clearAcks()

    // ------------------------------------------------------------------------------------------------------------- inbox

    @Insert
    suspend fun putInbox(rows: List<AccountInboxEntity>)

    @Query("SELECT * FROM account_inbox ORDER BY seq")
    suspend fun inbox(): List<AccountInboxEntity>

    @Query("SELECT * FROM account_inbox WHERE occurrence_id = :occurrenceId ORDER BY seq")
    suspend fun inbox(occurrenceId: String): List<AccountInboxEntity>

    @Query("DELETE FROM account_inbox WHERE seq <= :upTo")
    suspend fun dropInbox(upTo: Long)

    @Query("DELETE FROM account_inbox")
    suspend fun clearInbox()

    @Query("DELETE FROM account_sync")
    suspend fun clearSync()
}
