package app.larmu.sync

import app.larmu.engine.OutboxUploader
import app.larmu.engine.OutboxUploader.UploadResult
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
import app.larmu.storage.OutboxKind
import kotlinx.datetime.Clock

/*
 * M3 → M4 seam only (no HTTP client, no Firebase SDK yet). It pins how the M2 outbox rows map onto the M3 server API and
 * how an FCM data message reaches the engine through the shared codec/validator/reducer, so M4 only plugs in a transport.
 */

/** Server state/effect application entry points of the engine (implemented by EngineCore). */
interface RemoteApplier {
    fun applyRemoteEffect(eventId: String, effect: RemoteEffect): MemberReducer.Reduced?
    fun applyServerEvent(occurrenceId: String, event: MemberEvent): MemberReducer.Reduced?
}

/** One HTTP request for an outbox row: same Idempotency-Key on every retry (PRD 6.4 큐). */
data class ApiCall(val method: String, val path: String)

object ServerRoutes {
    const val API_BASE = "/api/v1"

    /** null = not uploadable by the M3 seam yet (alarm writes need the M4 edit UI to pick PATCH/DELETE + baseRevision). */
    fun forOutbox(kind: OutboxKind, aggregateId: String): ApiCall? = when (kind) {
        OutboxKind.ACTION -> ApiCall("POST", "$API_BASE/occurrences/$aggregateId/actions")
        OutboxKind.CONSENT_REVOKE -> ApiCall("POST", "$API_BASE/alarms/$aggregateId/consents/revoke")
        OutboxKind.IMPORT -> ApiCall("POST", "$API_BASE/imports")
        OutboxKind.ACK -> ApiCall("POST", "$API_BASE/sync/acks")
        OutboxKind.SESSION_REVOKE -> ApiCall("POST", "$API_BASE/sessions/revoke")
        OutboxKind.ALARM_WRITE -> null
    }

    /**
     * PRD 6.4 큐·삭제: 2xx done; 429/5xx/transport errors retried with backoff; 401 retried after re-authentication;
     * 400/403/404/409/410/422 terminal (the row ends, state is reconciled from the server, nothing is resurrected).
     * Not for revocations: a CONSENT_REVOKE (and DEVICE_RECEIVE_OFF / SHARE_OFF) row ends only on 403/404/410 — its
     * 400/409/422 keep the row queued (FR-025). The rule for every row is `OutboxRouting.ends`; this M3 classification does not
     * know the kind and still says TERMINAL there, so the M4 flush hands the status to `LocalLedger.fail` instead of ending rows
     * on TERMINAL (docs/s1-verification.md 10.6).
     */
    fun classify(status: Int?): UploadResult = when {
        status == null -> UploadResult.RETRY
        status in 200..299 -> UploadResult.SENT
        status == 401 || status == 408 || status == 429 || status >= 500 -> UploadResult.RETRY
        else -> UploadResult.TERMINAL
    }
}

/** Transport supplied by M4 (Ktor client). Returns the HTTP status or null on a network failure. */
fun interface ApiTransport {
    fun send(call: ApiCall, idempotencyKey: String, body: String): Int?
}

/** Outbox uploader over [ApiTransport]: the engine's [OutboxUploader] port mapped to the M3 routes. */
class ApiOutboxUploader(private val transport: ApiTransport) : OutboxUploader {
    override fun upload(idempotencyKey: String, kind: String, aggregateId: String, payload: String): UploadResult {
        val outboxKind = runCatching { OutboxKind.valueOf(kind) }.getOrNull() ?: return if (app.larmu.storage.OutboxRouting.keepWhenUnmapped(kind)) UploadResult.NOT_CONFIGURED else UploadResult.TERMINAL
        val call = ServerRoutes.forOutbox(outboxKind, aggregateId) ?: return UploadResult.NOT_CONFIGURED
        return ServerRoutes.classify(runCatching { transport.send(call, idempotencyKey, payload) }.getOrNull())
    }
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
    fun onMessage(data: Map<String, String>): AckRequest? {
        val decoded = ProtocolCodec.decodeFcmForClient(data)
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
