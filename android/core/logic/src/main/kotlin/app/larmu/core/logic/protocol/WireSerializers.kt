package app.larmu.core.logic.protocol

import app.larmu.core.logic.time.Instants
import app.larmu.core.logic.time.digits
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/**
 * The wire notation (SPEC.md 2.2–2.3): a 64-bit value only as a decimal string, a 32-bit one only as a JSON integer, an instant
 * as UTC text, a local time as `HH:mm`, a date as `yyyy-MM-dd`. Any other form is a decode failure.
 */
private fun Decoder.primitive(what: String): JsonPrimitive {
    val json = this as? JsonDecoder ?: throw SerializationException("$what: the wire is JSON only")
    return json.decodeJsonElement() as? JsonPrimitive ?: throw SerializationException("$what: not a JSON scalar")
}

private fun Decoder.text(what: String): String =
    primitive(what).takeIf { it.isString }?.content ?: throw SerializationException("$what: not a string")

private inline fun <T> parsing(what: String, text: String, parse: (String) -> T): T =
    try { parse(text) } catch (e: RuntimeException) { throw SerializationException("$what: \"$text\" (${e.message})") }

/** A 64-bit value as a decimal string ([Decimal64]). */
object DecimalText : KSerializer<Long> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("app.larmu.DecimalText", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: Long) = encoder.encodeString(Decimal64.format(value))
    override fun deserialize(decoder: Decoder): Long = decoder.text("decimal").let { parsing("decimal", it, Decimal64::parse) }
}

/** A 32-bit value as a JSON integer; a quoted one is refused. */
object Int32 : KSerializer<Int> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("app.larmu.Int32", PrimitiveKind.INT)
    override fun serialize(encoder: Encoder, value: Int) = encoder.encodeInt(value)
    override fun deserialize(decoder: Decoder): Int {
        val p = decoder.primitive("int")
        if (p.isString) throw SerializationException("a 32-bit value written as a string: $p")
        return p.intOrNull ?: throw SerializationException("not a 32-bit integer: $p")
    }
}

/** An instant as UTC text ([Instants]). */
object InstantText : KSerializer<Instant> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("app.larmu.InstantText", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: Instant) = encoder.encodeString(Instants.format(value))
    override fun deserialize(decoder: Decoder): Instant = decoder.text("instant").let { parsing("instant", it, Instants::parse) }
}

/** A local time to the minute, `HH:mm`. */
object MinuteText : KSerializer<LocalTime> {
    private val FORM = Regex("([01][0-9]|2[0-3]):[0-5][0-9]")
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("app.larmu.MinuteText", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: LocalTime) {
        require(value.second == 0 && value.nano == 0) { "not a whole minute: $value" }
        encoder.encodeString("${value.hour.digits(2)}:${value.minute.digits(2)}")
    }
    override fun deserialize(decoder: Decoder): LocalTime = decoder.text("localTime").let { t ->
        if (!FORM.matches(t)) throw SerializationException("localTime: \"$t\" is not HH:mm")
        LocalTime.of(t.substring(0, 2).toInt(), t.substring(3).toInt())
    }
}

/** A date, `yyyy-MM-dd`. */
object DateText : KSerializer<LocalDate> {
    private val FORM = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("app.larmu.DateText", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: LocalDate) = encoder.encodeString(value.toString().also { require(FORM.matches(it)) { "year out of range: $it" } })
    override fun deserialize(decoder: Decoder): LocalDate = decoder.text("date").let { t ->
        if (!FORM.matches(t)) throw SerializationException("date: \"$t\" is not yyyy-MM-dd")
        parsing("date", t, LocalDate::parse)
    }
}
