package app.larmu.shared.domain

import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** RFC 4122 UUID text helpers. Canonical form is 36 lowercase hex chars with hyphens (PRD 7.1 IDs). */
object Uuids {
    private const val HEX = "0123456789abcdef"
    private val HYPHENS = setOf(8, 13, 18, 23)

    /** Accepts upper/lower hex in the hyphenated layout only (no braces/urn/compact) and lowercases it. */
    fun canonical(value: String): String {
        require(value.length == 36) { "UUID must be 36 chars" }
        val lower = value.map { if (it in 'A'..'F') it + 32 else it }.joinToString("")
        lower.forEachIndexed { i, c ->
            if (i in HYPHENS) require(c == '-') { "UUID hyphen expected at $i" }
            else require(c in HEX) { "UUID hex expected at $i" }
        }
        return lower
    }

    fun isCanonical(value: String): Boolean = runCatching { canonical(value) == value }.getOrDefault(false)

    fun requireCanonical(value: String, field: String = "id"): String =
        value.also { require(isCanonical(it)) { "$field must be a canonical lowercase UUID" } }

    fun toBytes(value: String): ByteArray {
        val hex = canonical(value).replace("-", "")
        return ByteArray(16) { i -> ((HEX.indexOf(hex[2 * i]) shl 4) or HEX.indexOf(hex[2 * i + 1])).toByte() }
    }

    fun fromBytes(bytes: ByteArray): String {
        require(bytes.size == 16)
        val sb = StringBuilder(36)
        bytes.forEachIndexed { i, b ->
            if (i == 4 || i == 6 || i == 8 || i == 10) sb.append('-')
            val v = b.toInt() and 0xFF
            sb.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    /** RFC 4122 §4.3 name-based UUID, version 5 (SHA-1). */
    fun v5(namespace: String, name: ByteArray): String {
        val hash = Sha1.digest(toBytes(namespace) + name)
        val bytes = hash.copyOf(16)
        bytes[6] = ((bytes[6].toInt() and 0x0F) or 0x50).toByte()
        bytes[8] = ((bytes[8].toInt() and 0x3F) or 0x80).toByte()
        return fromBytes(bytes)
    }
}

/**
 * Plain FIPS 180-4 SHA-1 in common code so JVM/Android/Native produce identical UUIDv5 bytes without a
 * platform digest or a third-party KMP library (fixtures/sha1.json pins the FIPS vectors). Used only for
 * name-based IDs, never for security. Public so the separate conformance module can pin the vectors.
 */
object Sha1 {
    fun digest(input: ByteArray): ByteArray {
        var h0 = 0x67452301
        var h1 = 0xEFCDAB89.toInt()
        var h2 = 0x98BADCFE.toInt()
        var h3 = 0x10325476
        var h4 = 0xC3D2E1F0.toInt()
        val padding = (55 - input.size % 64 + 64) % 64
        val message = ByteArray(input.size + 1 + padding + 8)
        input.copyInto(message)
        message[input.size] = 0x80.toByte()
        val bitLength = input.size.toLong() * 8
        for (i in 0 until 8) message[message.size - 1 - i] = (bitLength ushr (8 * i)).toByte()
        val w = IntArray(80)
        for (chunk in message.indices step 64) {
            for (i in 0 until 16) {
                val o = chunk + 4 * i
                w[i] = ((message[o].toInt() and 0xFF) shl 24) or ((message[o + 1].toInt() and 0xFF) shl 16) or
                    ((message[o + 2].toInt() and 0xFF) shl 8) or (message[o + 3].toInt() and 0xFF)
            }
            for (i in 16 until 80) w[i] = (w[i - 3] xor w[i - 8] xor w[i - 14] xor w[i - 16]).rotateLeft(1)
            var a = h0; var b = h1; var c = h2; var d = h3; var e = h4
            for (i in 0 until 80) {
                val f: Int
                val k: Int
                when {
                    i < 20 -> { f = (b and c) or (b.inv() and d); k = 0x5A827999 }
                    i < 40 -> { f = b xor c xor d; k = 0x6ED9EBA1 }
                    i < 60 -> { f = (b and c) or (b and d) or (c and d); k = 0x8F1BBCDC.toInt() }
                    else -> { f = b xor c xor d; k = 0xCA62C1D6.toInt() }
                }
                val temp = a.rotateLeft(5) + f + e + k + w[i]
                e = d; d = c; c = b.rotateLeft(30); b = a; a = temp
            }
            h0 += a; h1 += b; h2 += c; h3 += d; h4 += e
        }
        val out = ByteArray(20)
        intArrayOf(h0, h1, h2, h3, h4).forEachIndexed { i, h ->
            for (j in 0 until 4) out[4 * i + j] = (h ushr (24 - 8 * j)).toByte()
        }
        return out
    }
}

/**
 * Deterministic occurrence identity shared by server/Android/iOS/Desktop (PRD 6.3.1, 7.1 Occurrence).
 *
 * `id = UUIDv5(NAMESPACE, UTF-8(name))`, `name = "<alarmId>|<scheduleVersion>|<plannedAtUtc>"` where
 * - alarmId: canonical lowercase hyphenated UUID (uppercase input is lowercased, other layouts rejected),
 * - scheduleVersion: positive decimal, no sign/leading zeros,
 * - plannedAtUtc: `YYYY-MM-DDTHH:MM:SSZ` (seconds always present; sub-second instants are rejected).
 * The name is ASCII, so its UTF-8 bytes equal the string. fixtures/occurrenceId.json pins name and bytes.
 * Changing any rule here requires a new [PLAN_ALGORITHM_VERSION] and namespace.
 */
object OccurrenceId {
    const val PLAN_ALGORITHM_VERSION = 1

    /** `uuid5(NAMESPACE_URL, "urn:letsalarm:occurrence:v1")`, frozen as a literal. */
    const val NAMESPACE = "c55fd2f2-1569-5362-b84e-8ace7f38f41b"

    fun canonicalName(alarmId: String, scheduleVersion: Long, plannedAt: Instant): String {
        require(scheduleVersion > 0) { "scheduleVersion must be positive" }
        return "${Uuids.canonical(alarmId)}|$scheduleVersion|${utcSeconds(plannedAt)}"
    }

    fun of(alarmId: String, scheduleVersion: Long, plannedAt: Instant): String =
        Uuids.v5(NAMESPACE, canonicalName(alarmId, scheduleVersion, plannedAt).encodeToByteArray())

    /** Fixed-width UTC text independent of platform Instant.toString differences. */
    fun utcSeconds(instant: Instant): String {
        require(instant.nanosecondsOfSecond == 0) { "plannedAt must have whole seconds" }
        val t = instant.toLocalDateTime(TimeZone.UTC)
        require(t.year in 1..9999) { "plannedAt year out of range" }
        fun p(v: Int, n: Int) = v.toString().padStart(n, '0')
        return "${p(t.year, 4)}-${p(t.monthNumber, 2)}-${p(t.dayOfMonth, 2)}T${p(t.hour, 2)}:${p(t.minute, 2)}:${p(t.second, 2)}Z"
    }
}
