package app.larmu.ui.components

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The 12-hour clock face (2026-12-02): time → angle, the half, the numbers, the arc, the sun and the moon. */
class ClockFaceTest {
    private fun near(expected: Float, actual: Float, what: String) = assertTrue(abs(expected - actual) < 0.01f, "$what: expected $expected, was $actual")

    @Test fun twelveAtTheTopThreeRightSixDownNineLeft() {
        near(0f, ClockFace.angle(0f), "midnight")
        near(0f, ClockFace.angle(12 * 60f), "noon")
        near(90f, ClockFace.angle(3 * 60f), "3 AM")
        near(90f, ClockFace.angle(15 * 60f), "3 PM")
        near(180f, ClockFace.angle(6 * 60f), "6 AM")
        near(270f, ClockFace.angle(21 * 60f), "9 PM")
        near(217.5f, ClockFace.angle(7 * 60 + 15f), "7:15")
    }

    @Test fun theHalfIsTheTimesOwn() {
        assertEquals(false, ClockFace.isPm(0f))
        assertEquals(false, ClockFace.isPm(719f))
        assertEquals(true, ClockFace.isPm(720f))
        assertEquals(true, ClockFace.isPm(1439f))
        assertEquals(false, ClockFace.isPm(1440f + 30f), "wraps into the next day")
        assertEquals(true, ClockFace.isPm(-30f), "before midnight")
    }

    @Test fun theNumbersFollowTheClockAndTheHalf() {
        assertEquals(listOf("12", "3", "6", "9"), ClockFace.labels(h24 = false, pm = false))
        assertEquals(listOf("12", "3", "6", "9"), ClockFace.labels(h24 = false, pm = true))
        assertEquals(listOf("0", "3", "6", "9"), ClockFace.labels(h24 = true, pm = false))
        assertEquals(listOf("12", "15", "18", "21"), ClockFace.labels(h24 = true, pm = true))
    }

    @Test fun theArcOnlyWhileOneFaceShowsIt() {
        assertEquals(540f, ClockFace.ahead(22 * 60, 7 * 60f), "22:00 → 07:00 is 9 hours, across midnight")
        assertNull(ClockFace.ahead(6 * 60, 19 * 60f), "13 hours: more than one turn")
        assertNull(ClockFace.ahead(7 * 60, 7 * 60f), "now")
        assertNull(ClockFace.ahead(7 * 60, 19 * 60f), "exactly 12 hours: a whole turn")
        assertEquals(1f, ClockFace.ahead(7 * 60, 7 * 60 + 1f))
    }

    @Test fun theSunAndTheMoonOfTheAlarmsPlace() {
        val seoul = TimeZone.of("Asia/Seoul")
        val winter = assertNotNull(SunMarks.of(LocalDate(2026, 12, 2), "Asia/Seoul", seoul))
        assertTrue(abs(winter.sunrise - (7 * 60 + 29)) <= 2, "sunrise ${winter.sunrise}")
        assertTrue(abs(winter.sunset - (17 * 60 + 14)) <= 2, "sunset ${winter.sunset}")
        assertEquals(false, ClockFace.isPm(winter.sunrise.toFloat()), "the sun on the 오전 face")
        assertEquals(true, ClockFace.isPm(winter.sunset.toFloat()), "the moon on the 오후 face")
        // Shown in another zone's time (the result screen's face is this device's): New York's 06:27 EST is 20:27 in Seoul.
        val ny = assertNotNull(SunMarks.of(LocalDate(2026, 11, 1), "America/New_York", seoul))
        assertTrue(abs(ny.sunrise - (20 * 60 + 27)) <= 2, "NY sunrise in Seoul time ${ny.sunrise}")
        // Reykjavik in June sets after midnight: the moon sits just past 12 on the 오전 face.
        val reykjavik = assertNotNull(SunMarks.of(LocalDate(2026, 6, 21), "Atlantic/Reykjavik", TimeZone.of("Atlantic/Reykjavik")))
        assertTrue(reykjavik.sunset <= 6, "sunset ${reykjavik.sunset}")
        // Midnight sun, polar night, no place: neither.
        assertNull(SunMarks.of(LocalDate(2026, 6, 21), "Arctic/Longyearbyen", TimeZone.of("Arctic/Longyearbyen")))
        assertNull(SunMarks.of(LocalDate(2026, 12, 21), "Arctic/Longyearbyen", TimeZone.of("Arctic/Longyearbyen")))
        assertNull(SunMarks.of(LocalDate(2026, 12, 2), "UTC", TimeZone.UTC))
    }
}
