package app.larmu.ui.components

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The 12-hour clock face (2026-12-02): angle ↔ time, a turn past 12 changes the half, the numbers, the arc, the sun. */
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
        // Points from the centre, y down (the screen): top, right, bottom, left.
        near(0f, ClockFace.halfMinuteAt(0f, -100f), "top")
        near(180f, ClockFace.halfMinuteAt(100f, 0f), "right")
        near(360f, ClockFace.halfMinuteAt(0f, 100f), "bottom")
        near(540f, ClockFace.halfMinuteAt(-100f, 0f), "left")
        for (m in listOf(0f, 95f, 359f, 600f, 719f)) {
            val a = ClockFace.angle(m) / 180f * kotlin.math.PI.toFloat()
            near(m, ClockFace.halfMinuteAt(kotlin.math.sin(a) * 50f, -kotlin.math.cos(a) * 50f), "round trip $m")
        }
    }

    @Test fun theHalfIsTheTimesOwn() {
        assertEquals(false, ClockFace.isPm(0f))
        assertEquals(false, ClockFace.isPm(719f))
        assertEquals(true, ClockFace.isPm(720f))
        assertEquals(true, ClockFace.isPm(1439f))
        assertEquals(false, ClockFace.isPm(1440f + 30f), "wraps into the next day")
        assertEquals(true, ClockFace.isPm(-30f), "before midnight")
    }

    @Test fun aTurnPastTwelveGoesOnIntoTheOtherHalf() {
        // 11:55 AM → 12:05 on the face = 12:05 PM; and back.
        near(725f, ClockFace.turn(715f, 5f), "AM → PM clockwise")
        near(715f, ClockFace.turn(725f, 715f), "PM → AM counter-clockwise")
        // 11:55 PM → 12:05 = 12:05 AM the next day (the caller wraps), and 12:05 AM back past 12 = 11:55 PM.
        near(1445f, ClockFace.turn(1435f, 5f), "PM → next AM")
        assertEquals(5f, ClockFace.wrapDay(1445f))
        near(-5f, ClockFace.turn(5f, 715f), "AM → previous PM")
        assertEquals(1435f, ClockFace.wrapDay(-5f))
        // Within a half nothing changes over.
        near(450f, ClockFace.turn(420f, 450f), "7:00 → 7:30")
        near(1080f, ClockFace.turn(1050f, 360f), "5:30 PM → 6:00 PM")
        // A drag that keeps going: three quarter-turns in 3-hour steps from 9 AM reach 6 PM.
        var hand = 540f
        for (to in listOf(0f, 180f, 360f)) hand = ClockFace.turn(hand, to)
        near(1080f, hand, "9 AM → 12 → 3 → 6 PM")
    }

    @Test fun aTouchKeepsTheHalf() {
        near(180f, ClockFace.place(7 * 60, 180f), "7 AM, touch at 3 → 3 AM")
        near(900f, ClockFace.place(21 * 60 + 45, 180f), "9:45 PM, touch at 3 → 3 PM")
        near(725f, ClockFace.place(23 * 60 + 55, 5f), "11:55 PM, touch just past 12 → 12:05 PM, the same half")
    }

    @Test fun theNumbersFollowTheClockAndTheHalf() {
        assertEquals(listOf("12", "3", "6", "9"), ClockFace.labels(h24 = false, pm = false))
        assertEquals(listOf("12", "3", "6", "9"), ClockFace.labels(h24 = false, pm = true))
        assertEquals(listOf("0", "3", "6", "9"), ClockFace.labels(h24 = true, pm = false))
        assertEquals(listOf("12", "15", "18", "21"), ClockFace.labels(h24 = true, pm = true))
    }

    @Test fun apartIsTheShortWayRoundTheDay() {
        assertEquals(10f, ClockFace.apart(7 * 60 + 29f, 7 * 60 + 19f))
        assertEquals(10f, ClockFace.apart(1435f, 5f), "across midnight")
        assertEquals(720f, ClockFace.apart(7 * 60f, 19 * 60f), "the same place on the face, the other half: far apart")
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
