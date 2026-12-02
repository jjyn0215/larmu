package app.larmu.shared.domain

import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.tan
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds

/** A place in degrees, north and east positive. */
data class GeoPoint(val latitude: Double, val longitude: Double) {
    init { require(latitude in -90.0..90.0 && longitude in -180.0..180.0) { "not a place on Earth: $latitude, $longitude" } }
}

/** Sunrise and sunset of one local day (the solar day whose noon is nearest that date's local noon). */
sealed interface SunDay {
    /**
     * The sun rises and sets. Either may fall on the next or previous local date (Reykjavik in June sets after midnight);
     * the caller places them by their own wall time.
     */
    data class Rises(val sunrise: Instant, val sunset: Instant) : SunDay

    /** Midnight sun: above the horizon all day. */
    data object PolarDay : SunDay

    /** Polar night: below the horizon all day. */
    data object PolarNight : SunDay
}

/**
 * Sunrise and sunset without the device's location (2026-12-02 dial decision): the NOAA solar calculator's approximation
 * (Meeus, Astronomical Algorithms, as in NOAA GML's spreadsheet) for the sun's upper limb at 0.833° below the horizon
 * (refraction and the disc), good to about a minute between ±72°. It only places the sun and the moon on the editing
 * dial — nothing rings by it. [ofZone] takes the zone's representative place ([ZoneCoordinates]).
 */
object SunTimes {
    /** For [date] in [zone] at [place]. */
    fun of(date: LocalDate, zone: TimeZone, place: GeoPoint): SunDay {
        val lat = place.latitude.coerceIn(-89.99, 89.99)
        val lon = place.longitude
        val localNoon = WallTime.toInstant(LocalDateTime(date, LocalTime(12, 0)), zone)
        val noon = solarNoonNear(localNoon, lon)
        val atNoon = cosHourAngle(lat, Sun.at(noon).declination)
        if (atNoon > 1.0) return SunDay.PolarNight
        if (atNoon < -1.0) return SunDay.PolarDay
        return SunDay.Rises(event(noon, lat, lon, -1), event(noon, lat, lon, +1))
    }

    /** For [date] in [zoneId] at its representative place; null for a zone without one (UTC, Etc/…, an unknown link). */
    fun ofZone(date: LocalDate, zoneId: String): SunDay? {
        val place = ZoneCoordinates.of(zoneId) ?: return null
        val zone = runCatching { TimeZone.of(zoneId) }.getOrNull() ?: return null
        return of(date, zone, place)
    }

    /** Sunrise ([sign] −1) or sunset (+1): refined twice with the sun where it is at that moment. */
    private fun event(noon: Instant, lat: Double, lon: Double, sign: Int): Instant {
        var at = noon + (sign * 4.0 * hourAngle(cosHourAngle(lat, Sun.at(noon).declination))).minutesD()
        repeat(2) {
            val sun = Sun.at(at)
            val c = cosHourAngle(lat, sun.declination)
            // On the first or last day of the midnight sun the sun may graze the horizon: keep the noon estimate then.
            if (c !in -1.0..1.0) return at
            at = solarNoonOf(at, lon, sun.equationOfTime) + (sign * 4.0 * hourAngle(c)).minutesD()
        }
        return at
    }

    /** The solar transit nearest [near] (within half a day). */
    private fun solarNoonNear(near: Instant, lon: Double): Instant {
        var noon = solarNoonOf(near, lon, Sun.at(near).equationOfTime)
        repeat(2) { noon = solarNoonOf(noon, lon, Sun.at(noon).equationOfTime) }
        return noon
    }

    /** The transit on the UTC day around [near]: 720 − 4·lon − EoT minutes after that day's UTC midnight, moved to within ±12 h. */
    private fun solarNoonOf(near: Instant, lon: Double, equationOfTime: Double): Instant {
        val dayMs = 86_400_000L
        val midnight = Instant.fromEpochMilliseconds(floor(near.toEpochMilliseconds().toDouble() / dayMs).toLong() * dayMs)
        var noon = midnight + (720.0 - 4.0 * lon - equationOfTime).minutesD()
        while (noon - near > 0.5.days) noon -= 1.days
        while (near - noon > 0.5.days) noon += 1.days
        return noon
    }

    /** cos of the hour angle at which the upper limb meets the horizon; outside ±1 it never does. */
    private fun cosHourAngle(lat: Double, declination: Double): Double {
        val phi = lat.rad
        return cos(90.833.rad) / (cos(phi) * cos(declination)) - tan(phi) * tan(declination)
    }

    private fun hourAngle(cosH: Double): Double = acos(cosH.coerceIn(-1.0, 1.0)).deg

    /** NOAA spreadsheet columns G–W at one instant: the sun's declination (radians) and the equation of time (minutes). */
    private class Sun(val declination: Double, val equationOfTime: Double) {
        companion object {
            fun at(t: Instant): Sun {
                val jd = t.toEpochMilliseconds() / 86_400_000.0 + 2_440_587.5
                val c = (jd - 2_451_545.0) / 36_525.0
                val l0 = ((280.46646 + c * (36000.76983 + c * 0.0003032)) % 360.0 + 360.0) % 360.0
                val m = 357.52911 + c * (35999.05029 - 0.0001537 * c)
                val e = 0.016708634 - c * (0.000042037 + 0.0000001267 * c)
                val center = sin(m.rad) * (1.914602 - c * (0.004817 + 0.000014 * c)) + sin((2 * m).rad) * (0.019993 - 0.000101 * c) + sin((3 * m).rad) * 0.000289
                val trueLong = l0 + center
                val omega = 125.04 - 1934.136 * c
                val appLong = trueLong - 0.00569 - 0.00478 * sin(omega.rad)
                val meanObliquity = 23.0 + (26.0 + (21.448 - c * (46.815 + c * (0.00059 - c * 0.001813))) / 60.0) / 60.0
                val obliquity = meanObliquity + 0.00256 * cos(omega.rad)
                val declination = asin(sin(obliquity.rad) * sin(appLong.rad))
                val y = tan((obliquity / 2).rad).let { it * it }
                val eot = 4.0 * (y * sin((2 * l0).rad) - 2 * e * sin(m.rad) + 4 * e * y * sin(m.rad) * cos((2 * l0).rad) -
                    0.5 * y * y * sin((4 * l0).rad) - 1.25 * e * e * sin((2 * m).rad)).deg
                return Sun(declination, eot)
            }
        }
    }

    private val Double.rad: Double get() = this * PI / 180.0
    private val Double.deg: Double get() = this * 180.0 / PI
    private fun Double.minutesD() = (this * 60_000.0).roundToLong().milliseconds
}
