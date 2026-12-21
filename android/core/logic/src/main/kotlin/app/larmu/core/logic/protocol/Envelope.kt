package app.larmu.core.logic.protocol

import kotlinx.serialization.Serializable
import java.time.Instant

/**
 * The PRD 7.3 envelope as the wire carries it (SPEC.md 6.3): fields in this order, null fields left out, 64-bit values as decimal
 * strings, [payload] the body's JSON text. No signature or key id.
 */
@Serializable
data class Envelope(
    @Serializable(Int32::class) val schemaVersion: Int,
    val eventId: String,
    val channel: Channel,
    val type: MessageType,
    @Serializable(Int32::class) val planAlgorithmVersion: Int,
    val engineCapabilities: List<String>,
    val targetUserId: String,
    val targetDeviceId: String,
    @Serializable(DecimalText::class) val sessionEpoch: Long,
    val groupId: String? = null,
    @Serializable(DecimalText::class) val membershipEpoch: Long? = null,
    val aggregateId: String,
    @Serializable(DecimalText::class) val aggregateRevision: Long,
    @Serializable(DecimalText::class) val eventSeq: Long,
    val effectId: String? = null,
    val originActionId: String? = null,
    val source: EffectSource? = null,
    @Serializable(DecimalText::class) val targetConsentEpoch: Long? = null,
    @Serializable(InstantText::class) val issuedAt: Instant,
    @Serializable(InstantText::class) val effectiveAt: Instant? = null,
    @Serializable(InstantText::class) val expiresAt: Instant? = null,
    val payload: String,
)

@Serializable
enum class Channel { STATE, COMMAND }

/** The message types (PRD 7.3) and the channel each travels on: the two occurrence commands on COMMAND, the rest on STATE. */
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

@Serializable
enum class EffectSource { SELF, GROUP_REMOTE }

/** ACK statuses (PRD 7.3). A delivered or acknowledged message is never proof that an alarm rang or stopped. */
enum class AckStatus { RECEIVED, APPLIED, UNSUPPORTED, STALE, FAILED }

/** Why a message was refused before any reducer ran (SPEC.md 6.3 `forwardCompat`, `validator`). */
enum class AckReason {
    NOT_JSON_OBJECT, MALFORMED, SCHEMA_VERSION, PLAN_ALGORITHM, CHANNEL_MISMATCH, COMMAND_TTL_MISSING, COMMAND_TTL_TOO_LONG,
    TARGET_MISMATCH, SESSION_EPOCH, MEMBERSHIP_EPOCH, EXPIRED,
}
