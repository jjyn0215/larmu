package app.larmu.core.logic.plan

import app.larmu.core.logic.ActionType
import app.larmu.core.logic.time.Instants
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset

/** SHA-1 (FIPS 180-4) of the platform: the base of UUIDv5. */
object Sha1 {
    fun digest(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-1").digest(bytes)

    fun hex(bytes: ByteArray): String = digest(bytes).toHex()
}

internal fun ByteArray.toHex(): String = buildString(size * 2) {
    for (b in this@toHex) { val v = b.toInt() and 0xff; append(HEX[v shr 4]); append(HEX[v and 0x0f]) }
}

private const val HEX = "0123456789abcdef"

/** UUIDs as the wire writes them: lowercase, hyphenated, 36 characters. */
object Uuids {
    private val CANONICAL = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

    /** [text] lowercased; anything but the hyphenated 36-character form (braces, no hyphens, not a UUID) is refused. */
    fun canonical(text: String): String {
        require(CANONICAL.matches(text)) { "not a UUID: $text" }
        return text.lowercase()
    }

    fun isCanonical(text: String): Boolean = CANONICAL.matches(text) && text == text.lowercase()

    /** UUIDv5 (RFC 9562 5.5): SHA-1(namespace's 16 bytes ‖ name), its first 16 bytes with version 5 and variant 10. */
    fun v5(namespace: String, name: ByteArray): String {
        val ns = canonical(namespace).replace("-", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val hash = Sha1.digest(ns + name)
        hash[6] = ((hash[6].toInt() and 0x0f) or 0x50).toByte()
        hash[8] = ((hash[8].toInt() and 0x3f) or 0x80).toByte()
        val hex = hash.copyOf(16).toHex()
        return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20, 32)}"
    }

    fun v5(namespace: String, name: String): String = v5(namespace, name.toByteArray(Charsets.UTF_8))
}

/** Occurrence and effect IDs (PRD 6.3.1, 7.1; SPEC.md 3.3). */
object OccurrenceIds {
    /** uuid5(NAMESPACE_URL, `urn:letsalarm:occurrence:v1`). */
    const val OCCURRENCE_NAMESPACE = "c55fd2f2-1569-5362-b84e-8ace7f38f41b"

    /** uuid5(NAMESPACE_URL, `urn:letsalarm:effect:v1`). */
    const val EFFECT_NAMESPACE = "a61a50bd-9854-51e1-857a-376681c7f649"

    /**
     * `<alarmId>|<scheduleVersion>|<plannedAt>`: the alarm ID lowercased, the version a positive decimal, the time UTC to the
     * second (`YYYY-MM-DDTHH:MM:SSZ`, years 0001–9999). A version below 1 or a time with a fraction of a second is refused.
     */
    fun name(alarmId: String, scheduleVersion: Long, plannedAt: Instant): String {
        require(scheduleVersion > 0) { "scheduleVersion must be positive: $scheduleVersion" }
        require(plannedAt.nano == 0) { "plannedAt must be whole seconds: $plannedAt" }
        val year = plannedAt.atOffset(ZoneOffset.UTC).year
        require(year in 1..9999) { "plannedAt out of range: $plannedAt" }
        return "${Uuids.canonical(alarmId)}|$scheduleVersion|${Instants.format(plannedAt)}"
    }

    fun occurrenceId(alarmId: String, scheduleVersion: Long, plannedAt: Instant): String =
        Uuids.v5(OCCURRENCE_NAMESPACE, name(alarmId, scheduleVersion, plannedAt))

    /** uuid5(effect namespace, `<originActionId>|<targetUserId>|<type>`), both IDs lowercased. */
    fun effectId(originActionId: String, targetUserId: String, type: ActionType): String =
        Uuids.v5(EFFECT_NAMESPACE, "${Uuids.canonical(originActionId)}|${Uuids.canonical(targetUserId)}|${type.name}")
}
