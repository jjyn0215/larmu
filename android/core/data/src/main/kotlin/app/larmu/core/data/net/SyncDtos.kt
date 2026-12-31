package app.larmu.core.data.net

import app.larmu.core.logic.protocol.AckStatus
import app.larmu.core.logic.protocol.BindingDto
import app.larmu.core.logic.protocol.DecimalText
import app.larmu.core.logic.protocol.DefinitionDto
import app.larmu.core.logic.protocol.EffectDto
import app.larmu.core.logic.protocol.InstantText
import app.larmu.core.logic.protocol.OwnStateDto
import app.larmu.core.logic.protocol.ParticipationDto
import app.larmu.core.logic.protocol.ScheduleDto
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import java.time.Instant

/*
 * REST sync (R3-2, server-go internal/api/sync.go): GET /sync/snapshot, GET /sync?cursor=…, POST /sync/acks. The alarm members
 * are the message bodies' (core:logic protocol), so a snapshot and an event carry the same shapes.
 */

/** GET /sync/snapshot: one consistent read of what this device's session may hold, and the cursor to continue from. */
@Serializable
data class SyncSnapshotDto(
    @Serializable(DecimalText::class) val cursor: Long,
    @Serializable(InstantText::class) val generatedAt: Instant,
    val profile: ProfileDto,
    val device: DeviceDto,
    @Serializable(DecimalText::class) val sessionEpoch: Long,
    val groups: List<GroupDto>,
    val alarms: List<SnapshotAlarmDto>,
    val tombstones: List<TombstoneDto>,
)

/** One alarm of a snapshot: its definition, the versions that can still own an open occurrence, and what the caller holds of it. */
@Serializable
data class SnapshotAlarmDto(
    val definition: DefinitionDto,
    val versions: List<ScheduleDto>,
    val participation: ParticipationDto? = null,
    val binding: BindingDto? = null,
    val ownStates: List<OwnStateDto>,
    val effects: List<EffectDto>,
    @Serializable(DecimalText::class) val membershipEpoch: Long? = null,
)

/** A deleted alarm of the last 30 days. */
@Serializable
data class TombstoneDto(
    val alarmId: String,
    @Serializable(DecimalText::class) val revision: Long,
    @Serializable(InstantText::class) val deletedAt: Instant,
    @Serializable(InstantText::class) val effectiveAt: Instant,
)

/** A group the account is a member of (R4 reads the rest; R3-2 keeps the membership epoch and the sharing toggle). */
@Serializable
data class GroupDto(
    val groupId: String,
    val name: String,
    @Serializable(DecimalText::class) val revision: Long,
    val role: String,
    val memberCount: Int,
    val archived: Boolean,
    @Serializable(DecimalText::class) val membershipEpoch: Long,
    val shareResponse: Boolean,
    @Serializable(DecimalText::class) val shareRevision: Long,
    val successorConsent: Boolean,
    val color: Int? = null,
    val ownerChange: OwnerChangeDto? = null,
)

@Serializable
data class OwnerChangeDto(
    @Serializable(InstantText::class) val at: Instant,
    val reason: String,
    val fromDisplayName: String? = null,
)

/** GET /sync: the envelopes after the cursor (each read by core:logic's codec), the cursor to continue from, more to come. */
@Serializable
data class SyncPageDto(
    val events: List<JsonElement>,
    @Serializable(DecimalText::class) val nextCursor: Long,
    val hasMore: Boolean,
)

/** One event's ACK. */
@Serializable
data class AckRequestDto(
    val eventId: String,
    val status: AckStatus,
    @Serializable(DecimalText::class) val appliedRevision: Long? = null,
    val reason: String? = null,
)

/** POST /sync/acks (R3-2: event ACKs only; execution and apply reports come with the alarm core's account part). */
@Serializable
data class AckBatchDto(val acks: List<AckRequestDto>)

/** What POST /sync/acks took. */
@Serializable
data class AckBatchResultDto(
    val acks: Int,
    val executions: Int,
    val ignored: Int,
    val alarms: Int,
    val reach: List<OccurrenceReachDto>? = null,
)

@Serializable
data class OccurrenceReachDto(val occurrenceId: String, val dismiss: Boolean, val snooze: Boolean)
