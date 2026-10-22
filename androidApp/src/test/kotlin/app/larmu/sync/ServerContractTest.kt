package app.larmu.sync

import app.larmu.engine.OutboxUploader.UploadResult
import app.larmu.shared.domain.ActionType
import app.larmu.shared.domain.MemberEvent
import app.larmu.shared.domain.MemberOccurrence
import app.larmu.shared.domain.MemberReducer
import app.larmu.shared.domain.Outcome
import app.larmu.shared.domain.RemoteEffect
import app.larmu.shared.protocol.AckStatus
import app.larmu.shared.protocol.Channel
import app.larmu.shared.protocol.EffectDto
import app.larmu.shared.protocol.EffectSource
import app.larmu.shared.protocol.Envelope
import app.larmu.shared.protocol.MessageType
import app.larmu.shared.protocol.ProtocolCodec
import app.larmu.shared.protocol.ReceiverContext
import app.larmu.shared.protocol.StopOccurrence
import app.larmu.storage.OutboxKind
import app.larmu.storage.OutboxRouting
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** M3 seam: outbox rows → M3 routes and FCM data → shared codec/validator → engine, without network or Firebase SDK. */
class ServerContractTest {
    private val user = "11111111-1111-4111-8111-111111111111"
    private val device = "22222222-2222-4222-8222-222222222222"
    private val group = "33333333-3333-4333-8333-333333333333"
    private val occurrence = "44444444-4444-4444-8444-444444444444"
    private val now = Instant.parse("2026-10-19T22:00:30Z")
    private val clock = object : Clock { override fun now() = now }

    @Test fun outboxKindsMapToServerRoutesAndStatusesClassify() {
        assertEquals(ApiCall("POST", "/api/v1/occurrences/$occurrence/actions"), ServerRoutes.forOutbox(OutboxKind.ACTION, occurrence))
        assertEquals(ApiCall("POST", "/api/v1/alarms/a/consents/revoke"), ServerRoutes.forOutbox(OutboxKind.CONSENT_REVOKE, "a"))
        assertNull(ServerRoutes.forOutbox(OutboxKind.ALARM_WRITE, "a"))
        assertEquals(UploadResult.SENT, ServerRoutes.classify(200))
        listOf(null, 401, 429, 500, 503).forEach { assertEquals(UploadResult.RETRY, ServerRoutes.classify(it), "$it") }
        listOf(400, 403, 404, 409, 410, 422).forEach { assertEquals(UploadResult.TERMINAL, ServerRoutes.classify(it), "$it") }
        // The shared rule agrees for ordinary rows; revocations end only on 403/404/410 (their 400/409/422 keep the row).
        listOf(null, 400, 401, 403, 404, 408, 409, 410, 422, 429, 500, 503).forEach {
            assertEquals(ServerRoutes.classify(it) == UploadResult.TERMINAL, OutboxRouting.ends("ACTION", it), "$it")
            assertEquals(it in OutboxRouting.TERMINAL, OutboxRouting.ends("CONSENT_REVOKE", it), "revocation $it")
        }
        val sent = mutableListOf<Pair<ApiCall, String>>()
        val uploader = ApiOutboxUploader { call, key, _ -> sent += call to key; 200 }
        assertEquals(UploadResult.SENT, uploader.upload("action-1", "ACTION", occurrence, "{}"))
        assertEquals("action-1", sent.single().second, "the action ID is the Idempotency-Key on every retry")
        assertEquals(UploadResult.TERMINAL, uploader.upload("x", "BOGUS", occurrence, "{}"))
    }

    private fun stop(eventId: String, sessionEpoch: Long = 3, membershipEpoch: Long = 2, expires: Instant = now + kotlin.time.Duration.parse("90s")): Map<String, String> {
        val effect = EffectDto("55555555-5555-4555-8555-555555555555", "66666666-6666-4666-8666-666666666666", occurrence, ActionType.DISMISS, 4, expires)
        val payload = ProtocolCodec.encodePayload(StopOccurrence("77777777-7777-4777-8777-777777777777", occurrence, 0, effect = effect))
        return ProtocolCodec.toFcmData(Envelope(1, eventId, Channel.COMMAND, MessageType.STOP_OCCURRENCE, 1, emptyList(), user, device, sessionEpoch,
            group, membershipEpoch, occurrence, 0, 9, effect.effectId, effect.originActionId, EffectSource.GROUP_REMOTE, 4, now, null, expires, payload))
    }

    @Test fun pushMessagesGoThroughSharedValidationIntoTheEngine() {
        val applied = mutableListOf<RemoteEffect>()
        val applier = object : RemoteApplier {
            override fun applyRemoteEffect(eventId: String, effect: RemoteEffect): MemberReducer.Reduced {
                applied += effect
                return MemberReducer.Reduced(MemberOccurrence(occurrence, user, now, 2), Outcome.APPLIED)
            }
            override fun applyServerEvent(occurrenceId: String, event: MemberEvent): MemberReducer.Reduced? = null
        }
        var ctx: ReceiverContext? = ReceiverContext(user, device, 3, mapOf(group to 2))
        val adapter = PushMessageAdapter(applier, { ctx }, clock)
        val ok = adapter.onMessage(stop("88888888-8888-4888-8888-888888888881"))!!
        assertEquals(AckStatus.APPLIED, ok.status)
        assertEquals(user, applied.single().targetUserId)
        assertEquals(2L, applied.single().membershipEpoch)
        // Previous session epoch, left group, expired command: STALE, never applied.
        assertEquals("SESSION_EPOCH", adapter.onMessage(stop("88888888-8888-4888-8888-888888888882", sessionEpoch = 2))!!.reason)
        assertEquals("MEMBERSHIP_EPOCH", adapter.onMessage(stop("88888888-8888-4888-8888-888888888883", membershipEpoch = 1))!!.reason)
        assertEquals("EXPIRED", adapter.onMessage(stop("88888888-8888-4888-8888-888888888884", expires = now))!!.reason)
        assertEquals(1, applied.size)
        // Newer schema: UNSUPPORTED, reservations untouched; unknown session identity: hold (no ACK, no guess).
        val newer = stop("88888888-8888-4888-8888-888888888885") + ("schemaVersion" to "2")
        assertEquals(AckStatus.UNSUPPORTED, adapter.onMessage(newer)!!.status)
        ctx = null
        assertNull(adapter.onMessage(stop("88888888-8888-4888-8888-888888888886")))
    }
}
