package app.larmu.core.logic.protocol

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject

/** What the device makes of a message: the envelope and its body, or a refusal to acknowledge with ([eventId] when it was readable). */
sealed interface Decoded {
    data class Ok(val envelope: Envelope, val body: Body) : Decoded
    data class Rejected(val status: AckStatus, val reason: AckReason, val eventId: String?) : Decoded
}

/**
 * The wire codec (SPEC.md 6.3). Writing: compact JSON in declaration order, null fields left out, non-ASCII as UTF-8, `"` `\`
 * and a newline as `\"` `\\` `\n`. Reading (the device): unknown fields of the envelope, the body and nested objects are ignored
 * within the same schema version; a newer schema is UNSUPPORTED and an unknown type FAILED MALFORMED, both keeping the event id.
 */
object Wire {
    const val SCHEMA_VERSION = 1

    /** The FCM data limit: the data map written as a compact JSON object, in UTF-8 bytes. */
    const val FCM_LIMIT_BYTES = 3_500

    private val json = Json { explicitNulls = false; ignoreUnknownKeys = true }
    private val strictJson = Json { explicitNulls = false }

    private val ENVELOPE_FIELDS: List<String> = Envelope.serializer().descriptor.let { d -> (0 until d.elementsCount).map(d::getElementName) }
    private val INT_FIELDS = setOf("schemaVersion", "planAlgorithmVersion")
    private const val ARRAY_FIELD = "engineCapabilities"

    fun encode(envelope: Envelope): String = json.encodeToString(Envelope.serializer(), envelope)

    fun encodeBody(body: Body): String = when (body) {
        is AlarmUpsertBody -> json.encodeToString(AlarmUpsertBody.serializer(), body)
        is AlarmDeleteBody -> json.encodeToString(AlarmDeleteBody.serializer(), body)
        is MemberStateChangedBody -> json.encodeToString(MemberStateChangedBody.serializer(), body)
        is StopOccurrenceBody -> json.encodeToString(StopOccurrenceBody.serializer(), body)
        is SnoozeOccurrenceBody -> json.encodeToString(SnoozeOccurrenceBody.serializer(), body)
        is ConsentChangedBody -> json.encodeToString(ConsentChangedBody.serializer(), body)
        is RemoteEffectRevokedBody -> json.encodeToString(RemoteEffectRevokedBody.serializer(), body)
        is SharingChangedBody -> json.encodeToString(SharingChangedBody.serializer(), body)
        is SessionRevokedBody -> json.encodeToString(SessionRevokedBody.serializer(), body)
        is ParticipationChangedBody -> json.encodeToString(ParticipationChangedBody.serializer(), body)
        is SyncFetchHintBody -> json.encodeToString(SyncFetchHintBody.serializer(), body)
        is Body.Opaque -> body.text
    }

    fun decode(text: String): Decoded {
        val element = try { json.parseToJsonElement(text) } catch (e: RuntimeException) { return Decoded.Rejected(AckStatus.FAILED, AckReason.NOT_JSON_OBJECT, null) }
        return decode(element)
    }

    fun decode(element: JsonElement): Decoded {
        val o = element as? JsonObject ?: return Decoded.Rejected(AckStatus.FAILED, AckReason.NOT_JSON_OBJECT, null)
        val eventId = (o["eventId"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val malformed = Decoded.Rejected(AckStatus.FAILED, AckReason.MALFORMED, eventId)
        val schema = runCatching { json.decodeFromJsonElement(Int32, o["schemaVersion"] ?: return malformed) }.getOrElse { return malformed }
        if (schema != SCHEMA_VERSION) return Decoded.Rejected(AckStatus.UNSUPPORTED, AckReason.SCHEMA_VERSION, eventId)
        val envelope = runCatching { json.decodeFromJsonElement(Envelope.serializer(), o) }.getOrElse { return malformed }
        val body = runCatching { decodeBody(envelope) }.getOrElse { return malformed }
        return Decoded.Ok(envelope, body)
    }

    /**
     * The body of [envelope]; its `type` must be the envelope's. [strict] refuses members this module does not know (the
     * account contract tests' check that it reads every member the server sends); the device reads leniently (forward
     * compatibility).
     */
    fun decodeBody(envelope: Envelope, strict: Boolean = false): Body {
        val reader = if (strict) strictJson else json
        fun <T> read(serializer: KSerializer<T>): T = reader.decodeFromString(serializer, envelope.payload)
        val body: Body = when (envelope.type) {
            MessageType.ALARM_UPSERT -> read(AlarmUpsertBody.serializer())
            MessageType.ALARM_DELETE -> read(AlarmDeleteBody.serializer())
            MessageType.MEMBER_STATE_CHANGED -> read(MemberStateChangedBody.serializer())
            MessageType.STOP_OCCURRENCE -> read(StopOccurrenceBody.serializer())
            MessageType.SNOOZE_OCCURRENCE -> read(SnoozeOccurrenceBody.serializer())
            MessageType.CONSENT_CHANGED -> read(ConsentChangedBody.serializer())
            MessageType.REMOTE_EFFECT_REVOKED -> read(RemoteEffectRevokedBody.serializer())
            MessageType.SHARING_CHANGED -> read(SharingChangedBody.serializer())
            MessageType.SESSION_REVOKED -> read(SessionRevokedBody.serializer())
            MessageType.PARTICIPATION_CHANGED -> read(ParticipationChangedBody.serializer())
            MessageType.SYNC_FETCH_HINT -> read(SyncFetchHintBody.serializer())
        }
        require(body.type == envelope.type) { "body type ${body.type} under envelope type ${envelope.type}" }
        return body
    }

    /** The FCM data map: each envelope field as a string (strings as they are, numbers in decimal, arrays as JSON text). */
    fun fcmData(envelope: Envelope): Map<String, String> =
        json.encodeToJsonElement(Envelope.serializer(), envelope).jsonObject.mapValues { (_, v) ->
            if (v is JsonPrimitive && v.isString) v.content else v.toString()
        }

    /** The size FCM counts: [data] written as a compact JSON object, in UTF-8 bytes. */
    fun fcmBytes(data: Map<String, String>): Int =
        json.encodeToString(JsonObject.serializer(), JsonObject(data.mapValues { JsonPrimitive(it.value) })).toByteArray(Charsets.UTF_8).size

    fun fits(data: Map<String, String>): Boolean = fcmBytes(data) <= FCM_LIMIT_BYTES

    /** Reads an FCM data map back: the two versions as integers, the capabilities as an array; unknown keys are ignored. */
    fun fromFcmData(data: Map<String, String>): Decoded {
        val malformed = Decoded.Rejected(AckStatus.FAILED, AckReason.MALFORMED, data["eventId"])
        val o = buildJsonObject {
            for (field in ENVELOPE_FIELDS) {
                val value = data[field] ?: continue
                put(field, when (field) {
                    in INT_FIELDS -> JsonPrimitive(Decimal64.parseOrNull(value)?.takeIf { it <= Int.MAX_VALUE }?.toInt() ?: return malformed)
                    ARRAY_FIELD -> runCatching { json.parseToJsonElement(value) }.getOrNull() as? JsonArray ?: return malformed
                    else -> JsonPrimitive(value)
                })
            }
        }
        return decode(o)
    }
}
