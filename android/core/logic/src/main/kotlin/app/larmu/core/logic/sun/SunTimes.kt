package app.larmu.core.logic.sun

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** A day's sun: when it rises and sets, or that it stays up (polar day) or down (polar night) all day. */
sealed interface SunDay {
    data class Rises(val sunrise: Instant, val sunset: Instant) : SunDay
    data object PolarDay : SunDay
    data object PolarNight : SunDay
}

/**
 * Sunrise and sunset for the editing dial (shared/fixtures SPEC.md 6.2). The day is the solar day whose noon is nearest the
 * date's local noon; sunrise and sunset are the moments the sun's upper limb is 0.833° below the horizon (refraction included),
 * and may fall on the day before or after. NOAA's approximation (about a minute inside ±72° latitude).
 */
object SunTimes {
    private const val HORIZON_DEGREES = 90.833
    private const val ITERATIONS = 5

    /** At the zone's representative place ([ZoneTable]); null for a zone without one. */
    fun forZone(zone: ZoneId, date: LocalDate): SunDay? = ZoneTable.find(zone.id)?.let { at(it.latitude, it.longitude, zone, date) }

    fun at(latitude: Double, longitude: Double, zone: ZoneId, date: LocalDate): SunDay {
        val noon = solarNoon(ZonedDateTime.of(date, LocalTime.NOON, zone).toInstant(), longitude)
        when (classify(cosHourAngle(latitude, Sun.at(noon).declination))) {
            Classified.ABOVE -> return SunDay.PolarDay
            Classified.BELOW -> return SunDay.PolarNight
            Classified.CROSSES -> Unit
        }
        val sunrise = crossing(noon, latitude, longitude, -1) ?: return polar(latitude, noon)
        val sunset = crossing(noon, latitude, longitude, +1) ?: return polar(latitude, noon)
        return SunDay.Rises(sunrise, sunset)
    }

    private enum class Classified { ABOVE, BELOW, CROSSES }

    private fun classify(cosH: Double): Classified = when {
        cosH > 1 -> Classified.BELOW
        cosH < -1 -> Classified.ABOVE
        else -> Classified.CROSSES
    }

    private fun polar(latitude: Double, noon: Instant): SunDay =
        if (classify(cosHourAngle(latitude, Sun.at(noon).declination)) == Classified.ABOVE) SunDay.PolarDay else SunDay.PolarNight

    private fun cosHourAngle(latitude: Double, declination: Double): Double {
        val lat = Math.toRadians(latitude); val dec = Math.toRadians(declination)
        return (cos(Math.toRadians(HORIZON_DEGREES)) - sin(lat) * sin(dec)) / (cos(lat) * cos(dec))
    }

    /** The solar noon nearest [localNoon]: where the hour angle is 0. */
    private fun solarNoon(localNoon: Instant, longitude: Double): Instant {
        var t = localNoon
        repeat(ITERATIONS) { t = t.plusDegrees(-hourAngle(t, longitude)) }
        return t
    }

    /** Sunrise ([side] −1) or sunset (+1) around [noon]; null when the sun stops crossing the horizon there. */
    private fun crossing(noon: Instant, latitude: Double, longitude: Double, side: Int): Instant? {
        var t = noon
        repeat(ITERATIONS) {
            val cosH = cosHourAngle(latitude, Sun.at(t).declination)
            if (cosH !in -1.0..1.0) return null
            val target = side * Math.toDegrees(acos(cosH))
            t = t.plusDegrees(normalize(target - hourAngle(t, longitude)))
        }
        return t
    }

    /** The sun's hour angle at [t] and [longitude], degrees in [−180, 180). */
    private fun hourAngle(t: Instant, longitude: Double): Double {
        val minutesOfDay = Math.floorMod(t.epochSecond, 86_400L) / 60.0 + t.nano / 60e9
        val trueSolarMinutes = minutesOfDay + Sun.at(t).equationOfTimeMinutes + 4 * longitude
        return normalize(trueSolarMinutes / 4 - 180)
    }

    private fun normalize(degrees: Double): Double = ((degrees + 180) % 360 + 360) % 360 - 180

    /** Moves by an hour angle: 15° an hour. */
    private fun Instant.plusDegrees(degrees: Double): Instant = plus(Duration.ofNanos((degrees / 15 * 3_600e9).toLong()))
}

/** The sun's declination and the equation of time at an instant (NOAA). */
private class Sun(val declination: Double, val equationOfTimeMinutes: Double) {
    companion object {
        fun at(t: Instant): Sun {
            val julianDay = t.epochSecond / 86_400.0 + t.nano / 86_400e9 + 2_440_587.5
            val c = (julianDay - 2_451_545.0) / 36_525.0
            val meanLongitude = ((280.46646 + c * (36_000.76983 + c * 0.0003032)) % 360 + 360) % 360
            val meanAnomaly = 357.52911 + c * (35_999.05029 - 0.0001537 * c)
            val eccentricity = 0.016708634 - c * (0.000042037 + 0.0000001267 * c)
            val m = Math.toRadians(meanAnomaly)
            val center = sin(m) * (1.914602 - c * (0.004817 + 0.000014 * c)) + sin(2 * m) * (0.019993 - 0.000101 * c) + sin(3 * m) * 0.000289
            val omega = Math.toRadians(125.04 - 1_934.136 * c)
            val apparentLongitude = Math.toRadians(meanLongitude + center - 0.00569 - 0.00478 * sin(omega))
            val meanObliquity = 23 + (26 + (21.448 - c * (46.815 + c * (0.00059 - c * 0.001813))) / 60) / 60
            val obliquity = Math.toRadians(meanObliquity + 0.00256 * cos(omega))
            val declination = Math.toDegrees(asin(sin(obliquity) * sin(apparentLongitude)))
            val y = tan(obliquity / 2).let { it * it }
            val l0 = Math.toRadians(meanLongitude)
            val equation = y * sin(2 * l0) - 2 * eccentricity * sin(m) + 4 * eccentricity * y * sin(m) * cos(2 * l0) -
                0.5 * y * y * sin(4 * l0) - 1.25 * eccentricity * eccentricity * sin(2 * m)
            return Sun(declination, 4 * Math.toDegrees(equation))
        }
    }
}
