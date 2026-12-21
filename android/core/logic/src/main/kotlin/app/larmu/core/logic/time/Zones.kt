package app.larmu.core.logic.time

import java.time.ZoneId

object Zones {
    private val OFFSET_ID = Regex("(UTC|GMT|UT)[+-].*")

    /**
     * An IANA zone name a rule may carry (SPEC.md 5.7, PRD 6.3.8): it starts with a letter, is not an offset ID (`+09:00`,
     * `UTC+9`, `GMT-3`: they never follow DST), is known to this device's tzdb, and is written exactly as tzdb writes it.
     */
    fun isIanaName(id: String): Boolean {
        if (id.isEmpty() || !(id[0] in 'A'..'Z' || id[0] in 'a'..'z') || OFFSET_ID.matches(id)) return false
        val zone = runCatching { ZoneId.of(id) }.getOrNull() ?: return false
        return zone.id == id
    }
}
