package app.larmu.shared.protocol

import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json

/**
 * revision/eventSeq/epoch are 64-bit but travel as decimal strings so JS never loses precision (PRD 7.1).
 * Only canonical non-negative decimals are accepted: no sign, no leading zeros, no exponent, ≤ Long.MAX_VALUE.
 */
object DecimalLongSerializer : KSerializer<Long> {
    override val descriptor = PrimitiveSerialDescriptor("DecimalLong", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: Long) {
        require(value >= 0) { "decimal-string fields are non-negative" }
        encoder.encodeString(value.toString())
    }
    private val CANONICAL = Regex("0|[1-9][0-9]{0,18}")

    /** Malformed or out-of-range (19 digits above Long.MAX_VALUE) input is a [SerializationException], never a raw NumberFormatException. */
    override fun deserialize(decoder: Decoder): Long {
        val text = decoder.decodeString()
        if (!CANONICAL.matches(text)) throw SerializationException("not a canonical non-negative decimal-string")
        return text.toLongOrNull() ?: throw SerializationException("decimal-string exceeds 64-bit range")
    }
}

/** RFC 3339 UTC with a platform-independent layout: whole seconds `…:SSZ`, else `.SSS` or `.SSSSSSSSS`. */
object UtcInstantSerializer : KSerializer<Instant> {
    override val descriptor = PrimitiveSerialDescriptor("UtcInstant", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: Instant) = encoder.encodeString(format(value))
    override fun deserialize(decoder: Decoder): Instant = Instant.parse(decoder.decodeString())

    fun format(value: Instant): String {
        val t = value.toLocalDateTime(TimeZone.UTC)
        fun p(v: Int, n: Int) = v.toString().padStart(n, '0')
        val nanos = value.nanosecondsOfSecond
        val fraction = when {
            nanos == 0 -> ""
            nanos % 1_000_000 == 0 -> "." + p(nanos / 1_000_000, 3)
            else -> "." + p(nanos, 9)
        }
        return "${p(t.year, 4)}-${p(t.monthNumber, 2)}-${p(t.dayOfMonth, 2)}T${p(t.hour, 2)}:${p(t.minute, 2)}:${p(t.second, 2)}${fraction}Z"
    }
}

/** Alarm wall time `HH:mm` (minute precision, PRD 7.1 localTime). */
object MinuteTimeSerializer : KSerializer<LocalTime> {
    override val descriptor = PrimitiveSerialDescriptor("MinuteTime", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: LocalTime) {
        require(value.second == 0 && value.nanosecond == 0)
        encoder.encodeString("${value.hour.toString().padStart(2, '0')}:${value.minute.toString().padStart(2, '0')}")
    }
    override fun deserialize(decoder: Decoder): LocalTime {
        val text = decoder.decodeString()
        require(Regex("([01][0-9]|2[0-3]):[0-5][0-9]").matches(text)) { "localTime must be HH:mm" }
        return LocalTime(text.substring(0, 2).toInt(), text.substring(3, 5).toInt())
    }
}

/**
 * Two decoders, one wire format (PRD 7.3, PRD 10 이전/현재 프로토콜 90일 호환). Both encode identically.
 * - [tolerant]: clients decoding server messages (FCM data, sync, SSE, snapshots). Optional fields the server adds
 *   within the same schemaVersion are ignored so older apps keep working; breaking changes need a new schemaVersion.
 * - [strict]: the server decoding client requests (actions, acks, writes). Unknown keys are rejected so a client
 *   cannot smuggle fields such as `targetUserIds`. The server is deployed before clients that send new fields.
 */
object ProtocolJson {
    private fun create(ignoreUnknown: Boolean) = Json {
        encodeDefaults = true
        explicitNulls = false
        ignoreUnknownKeys = ignoreUnknown
        classDiscriminator = "type"
    }

    val strict: Json = create(ignoreUnknown = false)
    val tolerant: Json = create(ignoreUnknown = true)
}
