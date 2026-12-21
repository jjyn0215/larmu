package app.larmu.core.logic.protocol

import app.larmu.core.logic.AlarmRules
import java.time.Duration
import java.time.Instant

/** Who this device is to the server: the signed-in user, this install, its session epoch, and the epoch of each group it is in. */
data class ReceiverContext(
    val userId: String,
    val deviceId: String,
    val sessionEpoch: Long,
    val membershipEpochs: Map<String, Long>,
)

/**
 * The checks a message passes before any reducer runs (SPEC.md 6.3 `validator`), in this order: schema version, plan algorithm,
 * channel, a command's TTL (present, at most [COMMAND_TTL]; a STATE message's TTL is not limited here), target user and install,
 * session epoch, the group's membership epoch (a group this device is not in is refused, even with no epoch in the envelope),
 * expiry (any message that has one).
 */
object Receiver {
    val COMMAND_TTL: Duration = Duration.ofSeconds(120)

    /** Null when [envelope] may be applied; otherwise the status and reason to acknowledge with. */
    fun check(envelope: Envelope, ctx: ReceiverContext, now: Instant): Pair<AckStatus, AckReason>? {
        if (envelope.schemaVersion != Wire.SCHEMA_VERSION) return AckStatus.UNSUPPORTED to AckReason.SCHEMA_VERSION
        if (envelope.planAlgorithmVersion != AlarmRules.PLAN_ALGORITHM_VERSION) return AckStatus.UNSUPPORTED to AckReason.PLAN_ALGORITHM
        if (envelope.channel != envelope.type.channel) return AckStatus.FAILED to AckReason.CHANNEL_MISMATCH
        if (envelope.type.channel == Channel.COMMAND) {
            val expires = envelope.expiresAt ?: return AckStatus.FAILED to AckReason.COMMAND_TTL_MISSING
            if (Duration.between(envelope.issuedAt, expires) > COMMAND_TTL) return AckStatus.FAILED to AckReason.COMMAND_TTL_TOO_LONG
        }
        if (envelope.targetUserId != ctx.userId || envelope.targetDeviceId != ctx.deviceId) return AckStatus.STALE to AckReason.TARGET_MISMATCH
        if (envelope.sessionEpoch != ctx.sessionEpoch) return AckStatus.STALE to AckReason.SESSION_EPOCH
        val group = envelope.groupId
        if (group != null) {
            // Not in the group (left, or never): refused even when the envelope leaves its epoch out.
            val mine = ctx.membershipEpochs[group] ?: return AckStatus.STALE to AckReason.MEMBERSHIP_EPOCH
            if (mine != envelope.membershipEpoch) return AckStatus.STALE to AckReason.MEMBERSHIP_EPOCH
        }
        val expires = envelope.expiresAt
        if (expires != null && !now.isBefore(expires)) return AckStatus.STALE to AckReason.EXPIRED
        return null
    }

    /** Decodes and checks a message: what the device acknowledges it with before applying, or the message to apply. */
    fun receive(decoded: Decoded, ctx: ReceiverContext, now: Instant): Decoded = when (decoded) {
        is Decoded.Rejected -> decoded
        is Decoded.Ok -> check(decoded.envelope, ctx, now)?.let { (status, reason) -> Decoded.Rejected(status, reason, decoded.envelope.eventId) } ?: decoded
    }
}
