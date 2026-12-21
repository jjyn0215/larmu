package app.larmu.core.logic.protocol

/**
 * A 64-bit value as the wire writes it: a decimal string `0|[1-9][0-9]*` up to 2^63−1, no sign, no leading zero, no exponent
 * (PRD 7.3, SPEC.md 2.2). JS and Swift decoders keep it exact that way.
 */
object Decimal64 {
    private val FORM = Regex("0|[1-9][0-9]*")

    /** The value of [text], or an error for anything else (empty, `01`, `+1`, `-1`, `1e3`, `1.0`, ` 1`, 2^63, `0x1`). */
    fun parse(text: String): Long {
        require(FORM.matches(text)) { "not a decimal string: \"$text\"" }
        return text.toLongOrNull() ?: throw IllegalArgumentException("out of range: $text")
    }

    fun parseOrNull(text: String): Long? = runCatching { parse(text) }.getOrNull()

    fun format(value: Long): String {
        require(value >= 0) { "negative: $value" }
        return value.toString()
    }
}
