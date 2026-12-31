package app.larmu.core.logic.protocol

import app.larmu.core.logic.ActionScope
import app.larmu.core.logic.ActionType
import app.larmu.core.logic.AlarmScope
import app.larmu.core.logic.draft.AlarmContent
import app.larmu.core.logic.plan.ScheduleVersion
import app.larmu.core.logic.ring.OwnKind
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * A message body (the envelope's `payload`), fields in the order of PRD 7.3's table as shared/fixtures/tools/reference.py writes
 * them (the fixtures judge ALARM_UPSERT, STOP_OCCURRENCE and SYNC_FETCH_HINT) and, for the rest, in the order the server writes
 * them (server-go `domain.EncodeBody`, R3-2). Optional members are left out when null.
 */
sealed interface Body {
    val type: MessageType

    /** A body of a type this module does not read: its JSON text as received (none since R3-2; kept for a type added later). */
    data class Opaque(override val type: MessageType, val text: String) : Body
}

@Serializable
data class AlarmUpsertBody(
    override val type: MessageType,
    val definition: DefinitionDto,
    val participation: ParticipationDto? = null,
    val binding: BindingDto? = null,
    val ownStates: List<OwnStateDto>,
    val effects: List<EffectDto>,
) : Body

@Serializable
data class StopOccurrenceBody(
    override val type: MessageType,
    val alarmId: String,
    val occurrenceId: String,
    @Serializable(DecimalText::class) val memberStateRevision: Long,
    /** SELF: the recipient's confirmed own state. */
    val state: OwnStateDto? = null,
    /** GROUP_REMOTE: the effect on the recipient. */
    val effect: EffectDto? = null,
) : Body

/** A snooze of an occurrence: the target's counts after it; SELF carries the own state, GROUP_REMOTE the effect and the cycle. */
@Serializable
data class SnoozeOccurrenceBody(
    override val type: MessageType,
    val alarmId: String,
    val occurrenceId: String,
    @Serializable(DecimalText::class) val memberStateRevision: Long,
    @Serializable(DecimalText::class) val actionRevision: Long,
    @Serializable(InstantText::class) val snoozeUntil: Instant,
    @Serializable(Int32::class) val snoozeCount: Int,
    @Serializable(Int32::class) val remoteSnoozeCount: Int,
    val ringingCycleId: String? = null,
    val state: OwnStateDto? = null,
    val effect: EffectDto? = null,
) : Body

/** A tombstone, effective at its deletion. */
@Serializable
data class AlarmDeleteBody(
    override val type: MessageType,
    val alarmId: String,
    @Serializable(DecimalText::class) val revision: Long,
    @Serializable(InstantText::class) val deletedAt: Instant,
    @Serializable(InstantText::class) val effectiveAt: Instant,
) : Body

/** The recipient's own participation and, for the device it is about, its binding. */
@Serializable
data class ParticipationChangedBody(
    override val type: MessageType,
    val participation: ParticipationDto,
    val binding: BindingDto? = null,
) : Body

/** The participation after a change of remote consent only. */
@Serializable
data class ConsentChangedBody(
    override val type: MessageType,
    val participation: ParticipationDto,
) : Body

/** Pending group effects on one occurrence that were cancelled. */
@Serializable
data class RemoteEffectRevokedBody(
    override val type: MessageType,
    val occurrenceId: String,
    val effectIds: List<String>,
) : Body

/** The recipient's confirmed own state of one occurrence. */
@Serializable
data class MemberStateChangedBody(
    override val type: MessageType,
    val alarmId: String,
    val state: OwnStateDto,
) : Body

/** The recipient's own sharing toggle in one group. */
@Serializable
data class SharingChangedBody(
    override val type: MessageType,
    val groupId: String,
    val shareResponse: Boolean,
    @Serializable(DecimalText::class) val shareRevision: Long,
) : Body

/** The session epoch being revoked (so the device accepts it), and why. */
@Serializable
data class SessionRevokedBody(
    override val type: MessageType,
    @Serializable(DecimalText::class) val revokedSessionEpoch: Long,
    val reason: String? = null,
) : Body

@Serializable
data class SyncFetchHintBody(
    override val type: MessageType,
    val aggregateId: String,
    @Serializable(DecimalText::class) val revision: Long,
    @Serializable(DecimalText::class) val cursor: Long,
    val reason: String,
) : Body

@Serializable
data class DefinitionDto(
    val alarmId: String,
    val scope: AlarmScope,
    val ownerUserId: String? = null,
    val groupId: String? = null,
    val title: String,
    @Serializable(DecimalText::class) val revision: Long,
    val schedule: ScheduleDto,
    @Serializable(InstantText::class) val deletedAt: Instant? = null,
    @Serializable(InstantText::class) val updatedAt: Instant? = null,
    val updatedByDisplayName: String? = null,
    /** The moment from which its occurrences may ring here (an imported alarm's earlier ones do not, server S1-d9). */
    @Serializable(InstantText::class) val ringableFrom: Instant? = null,
)

/** A schedule version; [weekdays] is the ISO bitset (bit 0 = Monday, 0 = one time on [startDate]). */
@Serializable
data class ScheduleDto(
    @Serializable(DecimalText::class) val scheduleVersion: Long,
    @Serializable(InstantText::class) val effectiveAt: Instant,
    @Serializable(MinuteText::class) val localTime: LocalTime,
    @Serializable(Int32::class) val weekdays: Int,
    val zoneId: String,
    @Serializable(DateText::class) val startDate: LocalDate,
    @Serializable(DateText::class) val endDate: LocalDate? = null,
    val enabled: Boolean,
) {
    fun toDomain(): ScheduleVersion {
        require(weekdays in 0..0x7F) { "weekdays out of range: $weekdays" }
        return ScheduleVersion(scheduleVersion, effectiveAt, localTime, AlarmContent.weekdaySet(weekdays), ZoneId.of(zoneId), startDate, endDate, enabled)
    }

    companion object {
        fun from(v: ScheduleVersion) = ScheduleDto(
            v.version, v.effectiveAt, v.localTime, AlarmContent.weekdayBits(v.weekdays), v.zone.id, v.startDate, v.endDate, v.enabled,
        )
    }
}

@Serializable
data class ParticipationDto(
    val alarmId: String,
    val userId: String,
    val optedIn: Boolean,
    @Serializable(DecimalText::class) val revision: Long,
    @Serializable(DecimalText::class) val membershipEpoch: Long? = null,
    @Serializable(Int32::class) val snoozeMinutes: Int,
    val dismissScope: ActionScope,
    val snoozeScope: ActionScope,
    val allowRemoteDismiss: Boolean,
    val allowRemoteSnooze: Boolean,
    @Serializable(DecimalText::class) val dismissConsentEpoch: Long,
    @Serializable(DecimalText::class) val snoozeConsentEpoch: Long,
    @Serializable(InstantText::class) val optedInAt: Instant? = null,
    val sound: String,
)

@Serializable
data class BindingDto(
    val deviceId: String,
    val alarmId: String,
    val enabled: Boolean,
    @Serializable(DecimalText::class) val revision: Long,
)

@Serializable
data class OwnStateDto(
    val occurrenceId: String,
    val kind: OwnKind,
    @Serializable(InstantText::class) val snoozeUntil: Instant? = null,
    @Serializable(Int32::class) val ownSnoozeCount: Int,
    @Serializable(Int32::class) val remoteSnoozeCount: Int,
    @Serializable(DecimalText::class) val revision: Long,
    @Serializable(InstantText::class) val actionAt: Instant? = null,
    val lastActionId: String? = null,
)

/** A remote effect: DISMISS carries no snooze fields. */
@Serializable
data class EffectDto(
    val effectId: String,
    val originActionId: String,
    val occurrenceId: String,
    val type: ActionType,
    @Serializable(DecimalText::class) val targetConsentEpoch: Long,
    @Serializable(InstantText::class) val expiresAt: Instant,
    @Serializable(InstantText::class) val snoozeUntil: Instant? = null,
    @Serializable(Int32::class) val snoozeCount: Int? = null,
    @Serializable(Int32::class) val remoteSnoozeCount: Int? = null,
    val ringingCycleId: String? = null,
    val actorUserId: String? = null,
)
