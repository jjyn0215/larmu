package app.larmu.sync

import app.larmu.shared.domain.MemberEvent
import app.larmu.shared.domain.MemberReducer
import app.larmu.shared.domain.RemoteEffect
import app.larmu.shared.protocol.AckRequest
import app.larmu.shared.protocol.AckStatus
import app.larmu.shared.protocol.EffectDto
import app.larmu.shared.protocol.EffectSource
import app.larmu.shared.protocol.EnvelopeValidator
import app.larmu.shared.protocol.MemberStateChanged
import app.larmu.shared.protocol.OwnStateDto
import app.larmu.shared.protocol.ProtocolCodec
import app.larmu.shared.protocol.ReceiverContext
import app.larmu.shared.protocol.RemoteEffectRevoked
import app.larmu.shared.protocol.SnoozeOccurrence
import app.larmu.shared.protocol.StopOccurrence
import kotlinx.datetime.Clock

/*
 * How a message reaches the engine through the shared codec/validator/reducer, whether FCM delivered it (I2,
 * `net.LarmuMessagingService`) or the REST sync fetched it (`GET /sync`). Routes, answers and outbox sending are the P9 client
 * (`:shared:client`, `OutboxSender` over [LedgerOutboxStore]).
 */

/** Server state/effect application entry points of the engine (implemented by EngineCore). */
interface RemoteApplier {
    fun applyRemoteEffect(eventId: String, effect: RemoteEffect): MemberReducer.Reduced?
    fun applyServerEvent(occurrenceId: String, event: MemberEvent): MemberReducer.Reduced?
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

    /** One event of a `GET /sync` page (the same envelope as FCM carries, as a JSON object). */
    fun onEvent(json: String): AckRequest? = handle(ProtocolCodec.decodeForClient(json))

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
                val reduced = when (val payload = decoded.payload) {
                    is StopOccurrence -> apply(env.eventId, env.source, env.targetUserId, env.membershipEpoch, payload.occurrenceId, payload.effect, payload.state, now)
                    is SnoozeOccurrence -> apply(env.eventId, env.source, env.targetUserId, env.membershipEpoch, payload.occurrenceId, payload.effect, payload.state, now)
                    is MemberStateChanged -> applier.applyServerEvent(payload.state.occurrenceId,
                        MemberEvent.ServerState(env.eventId, env.membershipEpoch, payload.state.toDomain(), now))
                    is RemoteEffectRevoked -> payload.effectIds.map { applier.applyServerEvent(payload.occurrenceId, MemberEvent.EffectRevoked(env.eventId, it, now)) }.lastOrNull()
                    // Definition/participation/consent/session state is reconciled by the M4 sync loop (REST cursor/snapshot).
                    else -> return AckRequest(env.eventId, AckStatus.RECEIVED, reason = "SYNC_PENDING")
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
