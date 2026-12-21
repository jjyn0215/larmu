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
 * them. R1 covers the bodies the fixtures judge (ALARM_UPSERT, STOP_OCCURRENCE, SYNC_FETCH_HINT); the other known types keep their
 * text as [Opaque] until the sync layer reads them.
 */
sealed interface Body {
    val type: MessageType

    /** A known type whose body this module does not read yet: its JSON text as received. */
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
    val effect: EffectDto? = null,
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
    val groupId: String? = null,
    val title: String,
    @Serializable(DecimalText::class) val revision: Long,
    val schedule: ScheduleDto,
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
