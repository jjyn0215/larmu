package app.larmu.sync

import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.MemberEvent
import app.larmu.shared.domain.MemberReducer
import app.larmu.shared.domain.Outcome
import app.larmu.shared.domain.OwnState
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.RemoteEffect
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.protocol.AckRequest
import app.larmu.shared.protocol.AckStatus
import app.larmu.shared.protocol.AlarmDelete
import app.larmu.shared.protocol.AlarmUpsert
import app.larmu.shared.protocol.BindingDto
import app.larmu.shared.protocol.ConsentChanged
import app.larmu.shared.protocol.EffectDto
import app.larmu.shared.protocol.EffectSource
import app.larmu.shared.protocol.EnvelopeValidator
import app.larmu.shared.protocol.MemberStateChanged
import app.larmu.shared.protocol.MessagePayload
import app.larmu.shared.protocol.OwnStateDto
import app.larmu.shared.protocol.ParticipationChanged
import app.larmu.shared.protocol.ParticipationDto
import app.larmu.shared.protocol.ProtocolCodec
import app.larmu.shared.protocol.ReceiverContext
import app.larmu.shared.protocol.RemoteEffectRevoked
import app.larmu.shared.protocol.SharingChanged
import app.larmu.shared.protocol.SnoozeOccurrence
import app.larmu.shared.protocol.StopOccurrence
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant

/*
 * How a message reaches the engine through the shared codec/validator/reducer, whether FCM delivered it (I2,
 * `net.LarmuMessagingService`) or the REST sync fetched it (`GET /sync`). Routes, answers and outbox sending are the P9 client
 * (`:shared:client`, `OutboxSender` over [LedgerOutboxStore]).
 */

/** Server state/effect application entry points of the engine (implemented by EngineCore). */
interface RemoteApplier {
    fun applyRemoteEffect(eventId: String, effect: RemoteEffect): MemberReducer.Reduced?
    fun applyServerEvent(occurrenceId: String, event: MemberEvent): MemberReducer.Reduced?

    /**
     * I3-4: account state from the sync (event [eventId]) for the signed-in account [userId]'s namespace — never another's. Null
     * when it cannot be applied now (CE locked, that account not signed in here): the message waits.
     */
    fun applyAccountChange(userId: String, eventId: String, change: AccountChange): Outcome?
}

/**
 * One alarm of the account as the server has it (an ALARM_UPSERT, a snapshot's alarm), in domain terms. [versions]: the
 * snapshot's versions that can still own an open occurrence (an upsert carries only its definition's). [ringsHere]: this
 * device's binding (DeviceAlarmBinding.enabled), null without one. [ownStates]: this user's open member states by occurrence.
 */
data class ServerAlarm(
    val definition: AlarmDefinition,
    val versions: List<ScheduleVersion> = emptyList(),
    val participation: Participation? = null,
    val ringsHere: Boolean? = null,
    val ownStates: List<Pair<String, OwnState>> = emptyList(),
    val effects: List<RemoteEffect> = emptyList(),
    val membershipEpoch: Long? = null,
    /** That binding's revision (I3-5): taken only when newer than the one known here. */
    val bindingRevision: Long? = null,
)

/** The account state one sync message carries (I3-4). */
sealed interface AccountChange {
    data class AlarmUpserted(val alarm: ServerAlarm) : AccountChange
    data class AlarmDeleted(val alarmId: String, val revision: Long, val deletedAt: Instant) : AccountChange
    /** Joined or left (here, elsewhere, or by leaving the group), with this device's binding when the server sent it. */
    data class ParticipationChanged(val participation: Participation, val ringsHere: Boolean?, val bindingRevision: Long? = null) : AccountChange
    data class ConsentChanged(val participation: Participation) : AccountChange
    data class SharingChanged(val groupId: String, val shareResponse: Boolean, val shareRevision: Long) : AccountChange
}

/**
 * `GET /sync/snapshot` in domain terms (I3-4): one consistent read of everything the account may hold now — this device's
 * receiving, response sharing per group, the alarms it sees (and the tombstones of the last 30 days) — and the cursor the
 * incremental sync continues from.
 */
data class AccountSnapshot(
    val cursor: Long,
    /** The session it was read with: applied only while that session is the account's here. */
    val sessionEpoch: Long,
    val deviceId: String,
    val receiving: Boolean,
    val sharing: List<Sharing>,
    val alarms: List<ServerAlarm>,
    val tombstones: List<AccountChange.AlarmDeleted>,
) {
    data class Sharing(val groupId: String, val shareResponse: Boolean, val shareRevision: Long)

    companion object {
        /** [snapshot] for [userId]: this device's own binding and member states only. */
        fun of(snapshot: app.larmu.shared.protocol.SyncSnapshot, userId: String): AccountSnapshot {
            val device = snapshot.device.deviceId
            return AccountSnapshot(snapshot.cursor, snapshot.sessionEpoch, device, snapshot.device.alarmEnabled,
                snapshot.groups.map { Sharing(it.groupId, it.shareResponse, it.shareRevision) },
                snapshot.alarms.map { a -> serverAlarm(a.definition, a.versions, a.participation, a.binding, a.ownStates, a.effects, userId, device, a.membershipEpoch) },
                snapshot.tombstones.map { AccountChange.AlarmDeleted(it.alarmId, it.revision, it.deletedAt) })
        }
    }
}

/** The protocol's alarm in domain terms, [deviceId]'s binding only. */
fun serverAlarm(definition: app.larmu.shared.protocol.AlarmDefinitionDto, versions: List<app.larmu.shared.protocol.ScheduleDto>, participation: ParticipationDto?,
                binding: BindingDto?, ownStates: List<OwnStateDto>, effects: List<EffectDto>, userId: String, deviceId: String, membershipEpoch: Long?) =
    ServerAlarm(definition.toDomain(), versions.map { it.toDomain() }, participation?.toDomain(), binding.ringsOn(deviceId),
        ownStates.map { it.occurrenceId to it.toDomain() }, effects.map { it.toDomain(userId, membershipEpoch) }, membershipEpoch, binding.revisionOn(deviceId))

private fun BindingDto?.ringsOn(deviceId: String): Boolean? = this?.takeIf { it.deviceId == deviceId }?.enabled
private fun BindingDto?.revisionOn(deviceId: String): Long? = this?.takeIf { it.deviceId == deviceId }?.revision

/** The account change [payload] carries, null for any other message. */
internal fun accountChange(payload: MessagePayload?, ctx: ReceiverContext, membershipEpoch: Long?): AccountChange? = when (payload) {
    is AlarmUpsert -> AccountChange.AlarmUpserted(serverAlarm(payload.definition, emptyList(), payload.participation, payload.binding, payload.ownStates,
        payload.effects, ctx.userId, ctx.deviceId, membershipEpoch))
    is AlarmDelete -> AccountChange.AlarmDeleted(payload.alarmId, payload.revision, payload.deletedAt)
    is ParticipationChanged -> AccountChange.ParticipationChanged(payload.participation.toDomain(), payload.binding.ringsOn(ctx.deviceId), payload.binding.revisionOn(ctx.deviceId))
    is ConsentChanged -> AccountChange.ConsentChanged(payload.participation.toDomain())
    is SharingChanged -> AccountChange.SharingChanged(payload.groupId, payload.shareResponse, payload.shareRevision)
    else -> null
}

/**
 * FCM data → shared decode → envelope validation (target install, session/membership epoch, TTL) → shared reducer through
 * the engine. Returns the ACK to send (PRD 7.3: RECEIVED/APPLIED/UNSUPPORTED/STALE/FAILED; delivery ≠ applied).
 */
class PushMessageAdapter(
    private val applier: RemoteApplier,
    private val context: () -> ReceiverContext?,
    private val clock: Clock = Clock.System,
) {
    fun onMessage(data: Map<String, String>): AckRequest? = handle(ProtocolCodec.decodeFcmForClient(data))

    /** A decoded message, from FCM or the REST sync. */
    fun handle(decoded: ProtocolCodec.ClientDecode): AckRequest? {
        val ctx = context()
        when (decoded) {
            is ProtocolCodec.ClientDecode.Unsupported -> return decoded.eventId?.let { AckRequest(it, AckStatus.UNSUPPORTED, reason = decoded.reason) }
            is ProtocolCodec.ClientDecode.Failed -> return decoded.eventId?.let { AckRequest(it, AckStatus.FAILED, reason = decoded.reason) }
            is ProtocolCodec.ClientDecode.Ok -> {
                val env = decoded.envelope
                // No session identity (logged out / CE locked): hold the message, never guess a device ID (PRD 6.4 세션).
                ctx ?: return null
                val now = clock.now()
                val verdict = EnvelopeValidator.validate(env, ctx, now)
                if (!verdict.accepted) return AckRequest(env.eventId, verdict.ack!!, reason = verdict.reason)
                accountChange(decoded.payload, ctx, env.membershipEpoch)?.let { change ->
                    // Taken (or already held): the revision this device holds now; older than what is here: STALE (PRD 7.3).
                    return when (val outcome = applier.applyAccountChange(ctx.userId, env.eventId, change) ?: return null) {
                        Outcome.APPLIED, Outcome.DUPLICATE -> AckRequest(env.eventId, AckStatus.APPLIED, appliedRevision = env.aggregateRevision)
                        else -> AckRequest(env.eventId, AckStatus.STALE, reason = outcome.name)
                    }
                }
                val reduced = when (val payload = decoded.payload) {
                    is StopOccurrence -> apply(env.eventId, env.source, env.targetUserId, env.membershipEpoch, payload.occurrenceId, payload.effect, payload.state, now)
                    is SnoozeOccurrence -> apply(env.eventId, env.source, env.targetUserId, env.membershipEpoch, payload.occurrenceId, payload.effect, payload.state, now)
                    is MemberStateChanged -> applier.applyServerEvent(payload.state.occurrenceId,
                        MemberEvent.ServerState(env.eventId, env.membershipEpoch, payload.state.toDomain(), now))
                    is RemoteEffectRevoked -> payload.effectIds.map { applier.applyServerEvent(payload.occurrenceId, MemberEvent.EffectRevoked(env.eventId, it, now)) }.lastOrNull()
                    // A session revocation is the network's (PushReceiver), a fetch hint asks for the REST sync: received.
                    else -> return AckRequest(env.eventId, AckStatus.RECEIVED)
                }
                return when {
                    reduced == null -> AckRequest(env.eventId, AckStatus.RECEIVED, reason = "OCCURRENCE_UNKNOWN")
                    reduced.outcome.name == "APPLIED" || reduced.outcome.name == "DUPLICATE" -> AckRequest(env.eventId, AckStatus.APPLIED, appliedRevision = env.aggregateRevision)
                    else -> AckRequest(env.eventId, AckStatus.STALE, reason = reduced.reason)
                }
            }
        }
    }

    private fun apply(eventId: String, source: EffectSource?, target: String, membershipEpoch: Long?, occurrenceId: String,
                      effect: EffectDto?, state: OwnStateDto?, now: kotlinx.datetime.Instant): MemberReducer.Reduced? =
        when (source) {
            EffectSource.GROUP_REMOTE -> effect?.let { applier.applyRemoteEffect(eventId, it.toDomain(target, membershipEpoch)) }
            else -> state?.let { applier.applyServerEvent(occurrenceId, MemberEvent.ServerState(eventId, membershipEpoch, it.toDomain(), now)) }
        }
}
