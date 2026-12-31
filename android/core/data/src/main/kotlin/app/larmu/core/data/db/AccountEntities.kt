package app.larmu.core.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/*
 * The account ledger (R3-2, ADR 0044): this device's copy of what the server holds for the signed-in account, built from a
 * snapshot and the events after its cursor. The server is its source: nothing here is edited on the device (writes go through
 * the outbox, R3-4), and the alarm core's own ledger (occurrence, occurrence_event) is never touched by it. Moments are epoch
 * milliseconds (UTC), dates ISO `yyyy-MM-dd`, enum columns the enum's name, IDs the wire's lowercase UUIDs. No foreign keys:
 * a member (participation, state, effect) may arrive before its alarm's definition, and each kind keeps its own revision.
 */

/**
 * An account alarm: its definition at [revision], or a tombstone ([deletedAt] non-null) — what a delete or a snapshot's
 * tombstone list says, kept with the highest revision seen, never brought back. A tombstone keeps nothing else: the alarm's
 * versions, participation, binding, states and effects go with the delete. [scope] and [title] are null only for a tombstone.
 * The latest writer's name is not kept: a snapshot has it but an event never does (server `alarmUpsertFor`), so a copy built
 * from events could not match one built from a snapshot; a screen that shows it reads it from `GET /alarms` (R4).
 */
@Entity(tableName = "account_alarm")
data class AccountAlarmEntity(
    @PrimaryKey @ColumnInfo(name = "alarm_id") val alarmId: String,
    val revision: Long,
    val scope: String?,
    @ColumnInfo(name = "owner_user_id") val ownerUserId: String?,
    @ColumnInfo(name = "group_id") val groupId: String?,
    val title: String?,
    @ColumnInfo(name = "updated_at") val updatedAt: Long?,
    @ColumnInfo(name = "ringable_from") val ringableFrom: Long?,
    @ColumnInfo(name = "deleted_at") val deletedAt: Long?,
    @ColumnInfo(name = "delete_effective_at") val deleteEffectiveAt: Long?,
)

/** A version of an account alarm's rule, as the server numbered it; a version never changes. */
@Entity(tableName = "account_schedule_version", primaryKeys = ["alarm_id", "version"])
data class AccountScheduleVersionEntity(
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

/** The signed-in person's participation in an alarm (theirs only: the server sends no one else's). */
@Entity(tableName = "account_participation")
data class AccountParticipationEntity(
    @PrimaryKey @ColumnInfo(name = "alarm_id") val alarmId: String,
    val revision: Long,
    @ColumnInfo(name = "opted_in") val optedIn: Boolean,
    @ColumnInfo(name = "membership_epoch") val membershipEpoch: Long?,
    @ColumnInfo(name = "snooze_minutes") val snoozeMinutes: Int,
    @ColumnInfo(name = "dismiss_scope") val dismissScope: String,
    @ColumnInfo(name = "snooze_scope") val snoozeScope: String,
    @ColumnInfo(name = "allow_remote_dismiss") val allowRemoteDismiss: Boolean,
    @ColumnInfo(name = "allow_remote_snooze") val allowRemoteSnooze: Boolean,
    @ColumnInfo(name = "dismiss_consent_epoch") val dismissConsentEpoch: Long,
    @ColumnInfo(name = "snooze_consent_epoch") val snoozeConsentEpoch: Long,
    @ColumnInfo(name = "opted_in_at") val optedInAt: Long?,
    val sound: String,
)

/** This device's binding to an alarm (whether it rings it here); the server sends only this device's. */
@Entity(tableName = "account_binding")
data class AccountBindingEntity(
    @PrimaryKey @ColumnInfo(name = "alarm_id") val alarmId: String,
    @ColumnInfo(name = "device_id") val deviceId: String,
    val enabled: Boolean,
    val revision: Long,
)

/** The person's confirmed own state of one occurrence (`OwnStateDto`), at its own revision. */
@Entity(tableName = "account_own_state", indices = [Index("alarm_id")])
data class AccountOwnStateEntity(
    @PrimaryKey @ColumnInfo(name = "occurrence_id") val occurrenceId: String,
    @ColumnInfo(name = "alarm_id") val alarmId: String,
    val kind: String,
    @ColumnInfo(name = "snooze_until") val snoozeUntil: Long?,
    @ColumnInfo(name = "own_snooze_count") val ownSnoozeCount: Int,
    @ColumnInfo(name = "remote_snooze_count") val remoteSnoozeCount: Int,
    val revision: Long,
    @ColumnInfo(name = "action_at") val actionAt: Long?,
    @ColumnInfo(name = "last_action_id") val lastActionId: String?,
)

/**
 * A group effect on the person (`EffectDto`): its content never changes, so the first copy stays. [revoked] when a
 * REMOTE_EFFECT_REVOKED named it — before it came too, in which case only the IDs are known ([type] null) until it does.
 */
@Entity(tableName = "account_effect", indices = [Index("alarm_id"), Index("occurrence_id")])
data class AccountEffectEntity(
    @PrimaryKey @ColumnInfo(name = "effect_id") val effectId: String,
    @ColumnInfo(name = "occurrence_id") val occurrenceId: String,
    @ColumnInfo(name = "alarm_id") val alarmId: String?,
    @ColumnInfo(name = "origin_action_id") val originActionId: String?,
    val type: String?,
    @ColumnInfo(name = "target_consent_epoch") val targetConsentEpoch: Long?,
    @ColumnInfo(name = "expires_at") val expiresAt: Long?,
    @ColumnInfo(name = "snooze_until") val snoozeUntil: Long?,
    @ColumnInfo(name = "snooze_count") val snoozeCount: Int?,
    @ColumnInfo(name = "remote_snooze_count") val remoteSnoozeCount: Int?,
    @ColumnInfo(name = "ringing_cycle_id") val ringingCycleId: String?,
    @ColumnInfo(name = "actor_user_id") val actorUserId: String?,
    val revoked: Boolean,
)

/**
 * A group the person is a member of, as the last snapshot (or a later SHARING_CHANGED) gave it. [membershipEpoch] is what a
 * group message's envelope is checked against; R4 reads the rest.
 */
@Entity(tableName = "account_group")
data class AccountGroupEntity(
    @PrimaryKey @ColumnInfo(name = "group_id") val groupId: String,
    val name: String,
    val revision: Long,
    val role: String,
    val archived: Boolean,
    @ColumnInfo(name = "membership_epoch") val membershipEpoch: Long,
    @ColumnInfo(name = "share_response") val shareResponse: Boolean,
    @ColumnInfo(name = "share_revision") val shareRevision: Long,
    val color: Int?,
)

/**
 * Whose ledger this is and where it reads on: the account and this device's row, the event cursor (null: a snapshot comes
 * first) and when the last snapshot was made. One row ([id] 0); another account or device row wipes the ledger. A new session
 * of the same device keeps it: the server renders every event for the session reading it.
 */
@Entity(tableName = "account_sync")
data class AccountSyncEntity(
    @PrimaryKey val id: Int = 0,
    @ColumnInfo(name = "user_id") val userId: String,
    @ColumnInfo(name = "device_id") val deviceId: String,
    val cursor: Long?,
    @ColumnInfo(name = "snapshot_at") val snapshotAt: Long?,
)

/**
 * An event's ACK written with the event's apply, sent after it (`POST /sync/acks`) and removed once the server took it.
 * [held]: an APPLIED that waits for the alarm core (R3-2b, ADR 0045): written with the page, sent once the alarm core took
 * the page's deliveries and ran a pass with it; a later row of the same event (the alarm core's verdict) replaces it.
 */
@Entity(tableName = "account_pending_ack")
data class PendingAckEntity(
    @PrimaryKey @ColumnInfo(name = "event_id") val eventId: String,
    val status: String,
    @ColumnInfo(name = "applied_revision") val appliedRevision: Long?,
    val reason: String?,
    @ColumnInfo(name = "event_seq") val eventSeq: Long,
    @ColumnInfo(defaultValue = "0") val held: Boolean = false,
)

/**
 * A delivery for the alarm core (R3-2b, ADR 0045): an own state, a group effect or a revocation the account ledger took, in
 * the order it took them ([seq]), written in the same transaction. The alarm core takes them into its occurrence ledger in
 * one transaction of its own ([app.larmu.core.data.sync.AccountHandoff]), judging each with the member reducer then, and
 * removes them. [kind] `STATE`, `EFFECT` or `REVOKED`; [payload] the DTO's JSON (`OwnStateDto`, `EffectDto`) or the
 * revoked effect's ID. [eventId] the server's event ID, which the ACK names (a snapshot's: made up, `snapshot:…`, never
 * acknowledged; a revocation's member reducer ID is made from it, `AccountHandoff.revocationId`); [ack] whether the event's ACK is this
 * delivery's verdict (one per event at most), then [appliedRevision] and [eventSeq] are the ACK's. [membershipEpoch] the
 * envelope's (a snapshot's: the alarm's).
 */
@Entity(tableName = "account_inbox")
data class AccountInboxEntity(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    @ColumnInfo(name = "occurrence_id") val occurrenceId: String,
    @ColumnInfo(name = "alarm_id") val alarmId: String,
    val kind: String,
    @ColumnInfo(name = "event_id") val eventId: String,
    @ColumnInfo(name = "membership_epoch") val membershipEpoch: Long?,
    val payload: String,
    val ack: Boolean,
    @ColumnInfo(name = "applied_revision") val appliedRevision: Long?,
    @ColumnInfo(name = "event_seq") val eventSeq: Long,
)
