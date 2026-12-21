package app.larmu.core.logic.sun

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A zone's representative place (tzdb zone.tab): its ISO 3166 country and ISO 6709 position, read into degrees. */
data class Place(val country: String, val position: String, val latitude: Double, val longitude: Double)

/**
 * Each IANA zone's representative place (shared/fixtures SPEC.md 6.2). The table is shared/fixtures/data/zone-coordinates.json,
 * copied byte for byte into this module's resources at build time; a zone not in it (UTC, Etc/…, links outside zone.tab) has no
 * place.
 */
object ZoneTable {
    private const val RESOURCE = "/app/larmu/core/logic/sun/zone-coordinates.json"

    val all: Map<String, Place> by lazy { load() }

    fun find(zone: String): Place? = all[zone]

    private fun load(): Map<String, Place> {
        val text = ZoneTable::class.java.getResourceAsStream(RESOURCE)?.use { String(it.readBytes(), Charsets.UTF_8) }
            ?: error("zone table resource $RESOURCE missing")
        val zones = (Json.parseToJsonElement(text) as JsonObject)["zones"] as? JsonObject ?: error("zone table without zones")
        return zones.mapValues { (zone, value) ->
            val o = value as? JsonObject ?: error("$zone: not an object")
            val country = (o["country"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: error("$zone: no country")
            val position = (o["position"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: error("$zone: no position")
            val (lat, lon) = Iso6709.parse(position)
            Place(country, position, lat, lon)
        }
    }
}

/** ISO 6709 as zone.tab writes it: `±DDMM±DDDMM` or `±DDMMSS±DDDMMSS`, sign × (degrees + minutes/60 + seconds/3600). */
object Iso6709 {
    private val SHORT = Regex("([+-])(\\d{2})(\\d{2})([+-])(\\d{3})(\\d{2})")
    private val LONG = Regex("([+-])(\\d{2})(\\d{2})(\\d{2})([+-])(\\d{3})(\\d{2})(\\d{2})")

    /** (latitude, longitude) in degrees; anything else is refused. */
    fun parse(position: String): Pair<Double, Double> {
        SHORT.matchEntire(position)?.groupValues?.let { g ->
            return angle(g[1], g[2], g[3], "0", 90) to angle(g[4], g[5], g[6], "0", 180)
        }
        LONG.matchEntire(position)?.groupValues?.let { g ->
            return angle(g[1], g[2], g[3], g[4], 90) to angle(g[5], g[6], g[7], g[8], 180)
        }
        throw IllegalArgumentException("not an ISO 6709 position: $position")
    }

    private fun angle(sign: String, degrees: String, minutes: String, seconds: String, limit: Int): Double {
        val m = minutes.toInt(); val s = seconds.toInt()
        require(m < 60 && s < 60) { "minutes or seconds out of range" }
        val value = degrees.toInt() + m / 60.0 + s / 3600.0
        require(value <= limit) { "degrees out of range" }
        return if (sign == "-") -value else value
    }
}
