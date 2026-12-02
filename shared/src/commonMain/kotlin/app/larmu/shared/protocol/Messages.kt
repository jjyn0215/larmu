package app.larmu.shared.protocol

import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmSound
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.OwnKind
import app.larmu.shared.domain.OwnState
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.RemoteEffect
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.WeekdaySet
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** PRD 7.3 envelope. FCM carries each field as a string value and [payload] as JSON text. No signature/keyId. */
@Serializable
data class Envelope(
    val schemaVersion: Int,
    val eventId: String,
    val channel: Channel,
    val type: MessageType,
    val planAlgorithmVersion: Int,
    val engineCapabilities: List<String> = emptyList(),
    val targetUserId: String,
    val targetDeviceId: String,
    @Serializable(DecimalLongSerializer::class) val sessionEpoch: Long,
    val groupId: String? = null,
    @Serializable(DecimalLongSerializer::class) val membershipEpoch: Long? = null,
    val aggregateId: String,
    @Serializable(DecimalLongSerializer::class) val aggregateRevision: Long,
    @Serializable(DecimalLongSerializer::class) val eventSeq: Long,
    val effectId: String? = null,
    val originActionId: String? = null,
    val source: EffectSource? = null,
    @Serializable(DecimalLongSerializer::class) val targetConsentEpoch: Long? = null,
    @Serializable(UtcInstantSerializer::class) val issuedAt: Instant,
    @Serializable(UtcInstantSerializer::class) val effectiveAt: Instant? = null,
    @Serializable(UtcInstantSerializer::class) val expiresAt: Instant? = null,
    val payload: String,
)

@Serializable enum class Channel { STATE, COMMAND }

@Serializable
enum class MessageType(val channel: Channel) {
    ALARM_UPSERT(Channel.STATE),
    ALARM_DELETE(Channel.STATE),
    MEMBER_STATE_CHANGED(Channel.STATE),
    STOP_OCCURRENCE(Channel.COMMAND),
    SNOOZE_OCCURRENCE(Channel.COMMAND),
    CONSENT_CHANGED(Channel.STATE),
    REMOTE_EFFECT_REVOKED(Channel.STATE),
    SHARING_CHANGED(Channel.STATE),
    SESSION_REVOKED(Channel.STATE),
    PARTICIPATION_CHANGED(Channel.STATE),
    SYNC_FETCH_HINT(Channel.STATE),
}

@Serializable enum class EffectSource { SELF, GROUP_REMOTE }

@Serializable enum class Priority { NORMAL, HIGH }

/** ACK statuses (PRD 7.3). Delivery success is never an applied/stopped claim. */
@Serializable enum class AckStatus { RECEIVED, APPLIED, UNSUPPORTED, STALE, FAILED }

@Serializable
data class ScheduleDto(
    @Serializable(DecimalLongSerializer::class) val scheduleVersion: Long,
    @Serializable(UtcInstantSerializer::class) val effectiveAt: Instant,
    @Serializable(MinuteTimeSerializer::class) val localTime: LocalTime,
    /** ISO weekday bitset, bit0=Monday; 0 = one-time on startDate. */
    val weekdays: Int,
    val zoneId: String,
    val startDate: LocalDate,
    val endDate: LocalDate? = null,
    val enabled: Boolean,
) {
    fun toDomain() = ScheduleVersion(scheduleVersion, effectiveAt, ScheduleRule(localTime, WeekdaySet(weekdays), zoneId, startDate, endDate, enabled))
    companion object {
        fun from(v: ScheduleVersion) = ScheduleDto(v.version, v.effectiveAt, v.rule.localTime, v.rule.weekdays.bits, v.rule.zoneId, v.rule.startDate, v.rule.endDate, v.rule.enabled)
    }
}

/**
 * [updatedAt] (G2): server time of the latest accepted write ("누가·언제" of the 409 comparison). [updatedByDisplayName]
 * (D5, S1-b): who made it; contract only until the alarms.updated_by column exists.
 * [ringableFrom] (S1-d9): server time the alarm came to the account, sent only when its schedule reaches back before that (an
 * imported alarm). A past occurrence planned at or before it rings, late-rings or counts as missed only where a device recorded
 * it ([app.larmu.shared.domain.RingingContract.ringable]). Absent: every occurrence the schedule plans is the account's.
 */
@Serializable
data class AlarmDefinitionDto(
    val alarmId: String,
    val scope: AlarmScope,
    val ownerUserId: String? = null,
    val groupId: String? = null,
    val title: String,
    @Serializable(DecimalLongSerializer::class) val revision: Long,
    val schedule: ScheduleDto,
    @Serializable(UtcInstantSerializer::class) val deletedAt: Instant? = null,
    @Serializable(UtcInstantSerializer::class) val updatedAt: Instant? = null,
    val updatedByDisplayName: String? = null,
    @Serializable(UtcInstantSerializer::class) val ringableFrom: Instant? = null,
) {
    fun toDomain() = AlarmDefinition(alarmId, scope, ownerUserId, groupId, title, revision, schedule.toDomain(), deletedAt, ringableFrom)
    companion object {
        fun from(d: AlarmDefinition) = AlarmDefinitionDto(d.id, d.scope, d.ownerUserId, d.groupId, d.title, d.revision, ScheduleDto.from(d.schedule), d.deletedAt,
            ringableFrom = d.ringableFrom)
    }
}

@Serializable
data class ParticipationDto(
    val alarmId: String,
    val userId: String,
    val optedIn: Boolean,
    @Serializable(DecimalLongSerializer::class) val revision: Long,
    @Serializable(DecimalLongSerializer::class) val membershipEpoch: Long? = null,
    val snoozeMinutes: Int,
    val dismissScope: ActionScope,
    val snoozeScope: ActionScope,
    val allowRemoteDismiss: Boolean,
    val allowRemoteSnooze: Boolean,
    @Serializable(DecimalLongSerializer::class) val dismissConsentEpoch: Long,
    @Serializable(DecimalLongSerializer::class) val snoozeConsentEpoch: Long,
    /** S1-d9: [app.larmu.shared.domain.Participation.optedInAt]; absent from older servers and for rows kept before it (no bound). */
    @Serializable(UtcInstantSerializer::class) val optedInAt: Instant? = null,
    /** [app.larmu.shared.domain.Participation.sound]; absent from older servers (the default then). */
    val sound: String = AlarmSound.DEFAULT,
) {
    fun toDomain() = Participation(alarmId, userId, optedIn, revision, membershipEpoch, snoozeMinutes, dismissScope, snoozeScope,
        allowRemoteDismiss, allowRemoteSnooze, dismissConsentEpoch, snoozeConsentEpoch, optedInAt, sound)
    companion object {
        fun from(p: Participation) = ParticipationDto(p.alarmId, p.userId, p.optedIn, p.revision, p.membershipEpoch, p.snoozeMinutes,
            p.dismissScope, p.snoozeScope, p.allowRemoteDismiss, p.allowRemoteSnooze, p.dismissConsentEpoch, p.snoozeConsentEpoch, p.optedInAt, p.sound)
    }
}

@Serializable
data class BindingDto(val deviceId: String, val alarmId: String, val enabled: Boolean, @Serializable(DecimalLongSerializer::class) val revision: Long)

@Serializable
data class OwnStateDto(
    val occurrenceId: String,
    val kind: OwnKind,
    @Serializable(UtcInstantSerializer::class) val snoozeUntil: Instant? = null,
    val ownSnoozeCount: Int,
    val remoteSnoozeCount: Int,
    @Serializable(DecimalLongSerializer::class) val revision: Long,
    @Serializable(UtcInstantSerializer::class) val actionAt: Instant? = null,
    val lastActionId: String? = null,
) {
    fun toDomain() = OwnState(kind, snoozeUntil, ownSnoozeCount, remoteSnoozeCount, revision, actionAt, lastActionId)
    companion object {
        fun from(occurrenceId: String, s: OwnState) = OwnStateDto(occurrenceId, s.kind, s.snoozeUntil, s.ownSnoozeCount, s.remoteSnoozeCount, s.revision, s.actionAt, s.lastActionId)
    }
}

/** Effect body for the target only; [actorUserId] present only if the actor shares responses. */
@Serializable
data class EffectDto(
    val effectId: String,
    val originActionId: String,
    val occurrenceId: String,
    val type: ActionType,
    @Serializable(DecimalLongSerializer::class) val targetConsentEpoch: Long,
    @Serializable(UtcInstantSerializer::class) val expiresAt: Instant,
    @Serializable(UtcInstantSerializer::class) val snoozeUntil: Instant? = null,
    val snoozeCount: Int? = null,
    val remoteSnoozeCount: Int? = null,
    val ringingCycleId: String? = null,
    val actorUserId: String? = null,
) {
    fun toDomain(targetUserId: String, membershipEpoch: Long?) = RemoteEffect(effectId, originActionId, occurrenceId, targetUserId, type,
        targetConsentEpoch, membershipEpoch, expiresAt, snoozeUntil, snoozeCount, remoteSnoozeCount, ringingCycleId)
}

/** Typed bodies; the discriminator equals [Envelope.type] and [ProtocolCodec] checks that they agree. */
@Serializable
sealed interface MessagePayload

@Serializable @SerialName("ALARM_UPSERT")
data class AlarmUpsert(
    val definition: AlarmDefinitionDto,
    val participation: ParticipationDto? = null,
    val binding: BindingDto? = null,
    val ownStates: List<OwnStateDto> = emptyList(),
    val effects: List<EffectDto> = emptyList(),
) : MessagePayload

@Serializable @SerialName("ALARM_DELETE")
data class AlarmDelete(
    val alarmId: String,
    @Serializable(DecimalLongSerializer::class) val revision: Long,
    @Serializable(UtcInstantSerializer::class) val deletedAt: Instant,
    @Serializable(UtcInstantSerializer::class) val effectiveAt: Instant,
) : MessagePayload

@Serializable @SerialName("MEMBER_STATE_CHANGED")
data class MemberStateChanged(val alarmId: String, val state: OwnStateDto) : MessagePayload

/** SELF carries the confirmed own [state]; GROUP_REMOTE carries [effect]. Neither creates future definitions. */
@Serializable @SerialName("STOP_OCCURRENCE")
data class StopOccurrence(
    val alarmId: String,
    val occurrenceId: String,
    @Serializable(DecimalLongSerializer::class) val memberStateRevision: Long,
    val state: OwnStateDto? = null,
    val effect: EffectDto? = null,
) : MessagePayload

@Serializable @SerialName("SNOOZE_OCCURRENCE")
data class SnoozeOccurrence(
    val alarmId: String,
    val occurrenceId: String,
    @Serializable(DecimalLongSerializer::class) val memberStateRevision: Long,
    @Serializable(DecimalLongSerializer::class) val actionRevision: Long,
    @Serializable(UtcInstantSerializer::class) val snoozeUntil: Instant,
    val snoozeCount: Int,
    val remoteSnoozeCount: Int,
    val ringingCycleId: String? = null,
    val state: OwnStateDto? = null,
    val effect: EffectDto? = null,
) : MessagePayload

@Serializable @SerialName("CONSENT_CHANGED")
data class ConsentChanged(val participation: ParticipationDto) : MessagePayload

@Serializable @SerialName("REMOTE_EFFECT_REVOKED")
data class RemoteEffectRevoked(val occurrenceId: String, val effectIds: List<String>) : MessagePayload

/** Own sharing toggle only; other members' status is never part of a push. */
@Serializable @SerialName("SHARING_CHANGED")
data class SharingChanged(val groupId: String, val shareResponse: Boolean, @Serializable(DecimalLongSerializer::class) val shareRevision: Long) : MessagePayload

/** [reason] (S1-d5, optional): a [SessionRevokeReason]; absent from older servers and for revocations without one. */
@Serializable @SerialName("SESSION_REVOKED")
data class SessionRevoked(@Serializable(DecimalLongSerializer::class) val revokedSessionEpoch: Long, val reason: String? = null) : MessagePayload

@Serializable @SerialName("PARTICIPATION_CHANGED")
data class ParticipationChanged(val participation: ParticipationDto, val binding: BindingDto? = null) : MessagePayload

/** "Fetch over REST": [reason] is one of [SyncFetchReason]; an unknown reason is still a plain fetch hint. */
@Serializable @SerialName("SYNC_FETCH_HINT")
data class SyncFetchHint(
    val aggregateId: String,
    @Serializable(DecimalLongSerializer::class) val revision: Long,
    @Serializable(DecimalLongSerializer::class) val cursor: Long,
    val reason: String,
) : MessagePayload

/**
 * [SyncFetchHint.reason] values (P8). [SyncFetchHint.aggregateId] names what to re-read.
 *
 * A hint's revision (`SyncFetchHint.revision` and the envelope's aggregateRevision) is NOT an ordering key: hints for the
 * same aggregate come from different counters (DEVICE_DISABLED uses the device's session epoch, RESYNC the user's log
 * position, ROLE_CHANGED the group revision), so a later hint may carry a lower number. Never drop or reorder a hint by
 * comparing revisions — order comes from eventSeq, and every hint only asks for a REST re-read.
 */
object SyncFetchReason {
    /** The full message did not fit the push budget; aggregate = the original aggregate. */
    const val PAYLOAD_TOO_LARGE = "PAYLOAD_TOO_LARGE"
    /** G4: alarm receiving of the device in aggregateId was turned off (from another device or the web). Sent to that device
     *  before it leaves the push set; it re-reads GET /devices and clears its reservations. */
    const val DEVICE_DISABLED = "DEVICE_DISABLED"
    /** G10/D1: the recipient's role in the group in aggregateId changed (edit rights, pending draft judgement), including
     *  becoming Owner by a direct transfer or automatic succession. */
    const val ROLE_CHANGED = "ROLE_CHANGED"
    /** G12 (S1-b): the user asked the server to re-send state to the device in aggregateId (POST /devices/{id}/resync). */
    const val RESYNC = "RESYNC"
}

/**
 * POST /occurrences/{id}/actions body. There is no target list: targets are server-decided (FR-010).
 * Web sessions (S1-c): SELF_DEVICES only, one [actionId] per (occurrence, cycle, action) shared by the browser's tabs and never
 * reused for another cycle (the server answers a repeat of the last accepted [actionId] without applying it again).
 */
@Serializable
data class OccurrenceActionRequest(
    val actionId: String,
    val type: ActionType,
    val requestedScope: ActionScope,
    @Serializable(DecimalLongSerializer::class) val baseMemberRevision: Long,
    @Serializable(UtcInstantSerializer::class) val clientActionAt: Instant,
    @Serializable(UtcInstantSerializer::class) val snoozeUntil: Instant? = null,
)

/** POST /sync/acks item (Android sessions only; Web gets 403 WEB_ACTION_NOT_SUPPORTED). */
@Serializable
data class AckRequest(
    val eventId: String,
    val status: AckStatus,
    @Serializable(DecimalLongSerializer::class) val appliedRevision: Long? = null,
    @Serializable(DecimalLongSerializer::class) val executionSeq: Long? = null,
    val ringingCycleId: String? = null,
    val executionStatus: String? = null,
    val reason: String? = null,
)
