package app.larmu.shared.protocol

import app.larmu.shared.domain.MemberActionGate
import app.larmu.shared.domain.OccurrenceId
import kotlinx.datetime.Instant
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

object ProtocolCodec {
    const val SCHEMA_VERSION = 1
    /** Encoding is identical for both decoders; [strict] is used so encoding never depends on decode leniency. */
    private val json = ProtocolJson.strict
    /** Everything this object decodes is a server→client message. */
    private val receiving = ProtocolJson.tolerant
    /** Envelope keys that are JSON numbers/arrays rather than strings when rebuilt from FCM data. */
    private val INT_KEYS = setOf("schemaVersion", "planAlgorithmVersion")
    private const val ARRAY_KEY = "engineCapabilities"

    fun encodePayload(payload: MessagePayload): String = json.encodeToString(MessagePayload.serializer(), payload)

    /** Decodes the typed body and rejects a body whose discriminator differs from [Envelope.type]. */
    fun decodePayload(envelope: Envelope): MessagePayload {
        val element = receiving.parseToJsonElement(envelope.payload).jsonObject
        require(element["type"]?.jsonPrimitive?.content == envelope.type.name) { "payload type mismatch" }
        return receiving.decodeFromJsonElement(MessagePayload.serializer(), element)
    }

    fun encodeEnvelope(envelope: Envelope): String = json.encodeToString(Envelope.serializer(), envelope)
    fun decodeEnvelope(text: String): Envelope = receiving.decodeFromString(Envelope.serializer(), text)

    /** FCM data: every value a string, payload kept as JSON text, null fields omitted. Ordered as declared. */
    fun toFcmData(envelope: Envelope): Map<String, String> =
        json.encodeToJsonElement(Envelope.serializer(), envelope).jsonObject.mapValues { (_, v) ->
            when (v) {
                is JsonPrimitive -> v.content
                else -> json.encodeToString(JsonElement.serializer(), v)
            }
        }

    fun fromFcmData(data: Map<String, String>): Envelope = receiving.decodeFromJsonElement(Envelope.serializer(), fcmObject(data))

    private fun fcmObject(data: Map<String, String>) = JsonObject(data.mapValues { (k, v) ->
        when (k) {
            in INT_KEYS -> JsonPrimitive(v.toIntOrNull() ?: throw SerializationException("$k must be an integer"))
            ARRAY_KEY -> receiving.parseToJsonElement(v) as? JsonArray ?: throw SerializationException("$k must be an array")
            else -> JsonPrimitive(v)
        }
    })

    /** Client receive result: never throws, so the caller can always decide the ACK. */
    sealed interface ClientDecode {
        data class Ok(val envelope: Envelope, val payload: MessagePayload) : ClientDecode
        /** Newer schemaVersion than this app: ACK UNSUPPORTED, keep reservations, recover via REST sync. */
        data class Unsupported(val eventId: String?, val reason: String) : ClientDecode
        /** Malformed inside a supported schemaVersion (a server contract bug): ACK FAILED if an eventId is readable. */
        data class Failed(val eventId: String?, val reason: String) : ClientDecode
    }

    /** Entry point for sync/SSE envelopes. The schemaVersion is checked before typed decoding. */
    fun decodeForClient(text: String, supportedSchemaVersion: Int = SCHEMA_VERSION): ClientDecode {
        val obj = try { receiving.parseToJsonElement(text) as? JsonObject } catch (_: SerializationException) { null }
            ?: return ClientDecode.Failed(null, "NOT_JSON_OBJECT")
        return decodeForClient(obj, supportedSchemaVersion)
    }

    /** Entry point for FCM data messages. */
    fun decodeFcmForClient(data: Map<String, String>, supportedSchemaVersion: Int = SCHEMA_VERSION): ClientDecode {
        val schema = data["schemaVersion"]?.toIntOrNull() ?: return ClientDecode.Failed(data["eventId"], "SCHEMA_VERSION_MISSING")
        if (schema > supportedSchemaVersion) return ClientDecode.Unsupported(data["eventId"], "SCHEMA_VERSION")
        val obj = try { fcmObject(data) } catch (_: SerializationException) { return ClientDecode.Failed(data["eventId"], "MALFORMED") }
        return decodeForClient(obj, supportedSchemaVersion)
    }

    private fun decodeForClient(obj: JsonObject, supportedSchemaVersion: Int): ClientDecode {
        val eventId = (obj["eventId"] as? JsonPrimitive)?.contentOrNull
        val schema = (obj["schemaVersion"] as? JsonPrimitive)?.intOrNull ?: return ClientDecode.Failed(eventId, "SCHEMA_VERSION_MISSING")
        if (schema > supportedSchemaVersion) return ClientDecode.Unsupported(eventId, "SCHEMA_VERSION")
        return try {
            val envelope = receiving.decodeFromJsonElement(Envelope.serializer(), obj)
            ClientDecode.Ok(envelope, decodePayload(envelope))
        } catch (e: IllegalArgumentException) { // SerializationException is an IllegalArgumentException
            ClientDecode.Failed(eventId, "MALFORMED")
        }
    }

    /** Current-ringing STOP/SNOOZE are HIGH (user-visible change); everything else NORMAL (PRD 6.4 FCM 우선순위). */
    fun priority(type: MessageType, targetCurrentlyRinging: Boolean): Priority =
        if (type.channel == Channel.COMMAND && targetCurrentlyRinging) Priority.HIGH else Priority.NORMAL
}

/**
 * Recipient payload size gate (PRD 6.4, FR-028). Size = UTF-8 bytes of the final FCM data object serialized as
 * JSON, i.e. keys + values after escaping, which is never smaller than the raw key/value byte sum.
 */
object PayloadBudget {
    const val RECIPIENT_LIMIT_BYTES = 3_500
    const val COMPACT_COMMAND_TARGET_BYTES = 1_500
    const val FCM_DATA_LIMIT_BYTES = 4_096
    const val HINT_REASON = SyncFetchReason.PAYLOAD_TOO_LARGE

    fun measure(data: Map<String, String>): Int =
        ProtocolJson.strict.encodeToString(JsonObject.serializer(), JsonObject(data.mapValues { JsonPrimitive(it.value) })).encodeToByteArray().size

    fun fits(data: Map<String, String>) = measure(data) <= RECIPIENT_LIMIT_BYTES

    sealed interface Delivery {
        val data: Map<String, String>
        val bytes: Int
        data class Full(override val data: Map<String, String>, override val bytes: Int) : Delivery
        /** Downgraded: NORMAL fetch hint, existing reservations stay; a command downgrade is a remote KPI failure. */
        data class Hint(override val data: Map<String, String>, override val bytes: Int, val originalBytes: Int, val commandDowngraded: Boolean) : Delivery
    }

    /** Full self-contained message if ≤3,500B, otherwise SYNC_FETCH_HINT with the same eventId/aggregate/revision. */
    fun forRecipient(envelope: Envelope, cursor: Long): Delivery {
        val full = ProtocolCodec.toFcmData(envelope)
        val size = measure(full)
        if (size <= RECIPIENT_LIMIT_BYTES) return Delivery.Full(full, size)
        val hint = envelope.copy(
            channel = Channel.STATE, type = MessageType.SYNC_FETCH_HINT,
            effectId = null, originActionId = null, source = null, targetConsentEpoch = null, effectiveAt = null, expiresAt = null,
            payload = ProtocolCodec.encodePayload(SyncFetchHint(envelope.aggregateId, envelope.aggregateRevision, cursor, HINT_REASON)),
        )
        val hintData = ProtocolCodec.toFcmData(hint)
        val hintSize = measure(hintData)
        check(hintSize <= RECIPIENT_LIMIT_BYTES) { "fetch hint exceeds budget" }
        return Delivery.Hint(hintData, hintSize, size, envelope.type.channel == Channel.COMMAND)
    }
}

/** What a receiving install knows about itself when validating a message (PRD 7.3 봉투, 6.4 세션). */
data class ReceiverContext(
    val userId: String,
    val deviceId: String,
    val sessionEpoch: Long,
    /** groupId → current membershipEpoch; a missing group means not a member (left/removed). */
    val membershipEpochs: Map<String, Long>,
    val supportedSchemaVersion: Int = ProtocolCodec.SCHEMA_VERSION,
    val supportedPlanAlgorithmVersion: Int = OccurrenceId.PLAN_ALGORITHM_VERSION,
)

object EnvelopeValidator {
    data class Verdict(val ack: AckStatus?, val reason: String?) {
        val accepted: Boolean get() = ack == null
    }
    private val OK = Verdict(null, null)

    /**
     * Envelope-level checks before any reducer runs. Reject = ACK with that status; the message is not applied.
     * Order: version support, structure, target install/session, membership epoch, TTL.
     */
    fun validate(envelope: Envelope, ctx: ReceiverContext, now: Instant): Verdict {
        if (envelope.schemaVersion > ctx.supportedSchemaVersion) return Verdict(AckStatus.UNSUPPORTED, "SCHEMA_VERSION")
        if (envelope.planAlgorithmVersion != ctx.supportedPlanAlgorithmVersion) return Verdict(AckStatus.UNSUPPORTED, "PLAN_ALGORITHM")
        if (envelope.channel != envelope.type.channel) return Verdict(AckStatus.FAILED, "CHANNEL_MISMATCH")
        if (envelope.type.channel == Channel.COMMAND) {
            val expires = envelope.expiresAt ?: return Verdict(AckStatus.FAILED, "COMMAND_TTL_MISSING")
            if (expires - envelope.issuedAt > MemberActionGate.CONTROL_TTL) return Verdict(AckStatus.FAILED, "COMMAND_TTL_TOO_LONG")
        }
        if (envelope.targetUserId != ctx.userId || envelope.targetDeviceId != ctx.deviceId) return Verdict(AckStatus.STALE, "TARGET_MISMATCH")
        if (envelope.sessionEpoch != ctx.sessionEpoch) return Verdict(AckStatus.STALE, "SESSION_EPOCH")
        val group = envelope.groupId
        if (group != null && ctx.membershipEpochs[group] != envelope.membershipEpoch) return Verdict(AckStatus.STALE, "MEMBERSHIP_EPOCH")
        val expires = envelope.expiresAt
        if (expires != null && now >= expires) return Verdict(AckStatus.STALE, "EXPIRED")
        return OK
    }
}
