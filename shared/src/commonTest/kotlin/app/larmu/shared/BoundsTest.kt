package app.larmu.shared

import app.larmu.shared.domain.OccurrencePlanner
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleTimeline
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.WeekdaySet
import app.larmu.shared.protocol.DecimalLongSerializer
import app.larmu.shared.protocol.ProtocolJson
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.serialization.SerializationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds

/** Review M1 #3/#4: out-of-range input fails loudly instead of being truncated or leaking NumberFormatException. */
class BoundsTest {
    private val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
    private val start = Instant.parse("2026-10-01T00:00:00Z")
    private fun timeline(rule: ScheduleRule, effectiveAt: Instant = start) = ScheduleTimeline(alarm, listOf(ScheduleVersion(1, effectiveAt, rule)))
    private val mondays = timeline(ScheduleRule(LocalTime(7, 0), WeekdaySet.of(DayOfWeek.MONDAY), "Asia/Seoul", LocalDate(2026, 10, 1)))

    @Test fun planWindowIsBoundedNotTruncated() {
        val from = Instant.parse("2026-10-12T00:00:00Z")
        assertEquals(52, OccurrencePlanner.plan(mondays, from, from + OccurrencePlanner.MAX_PLAN_WINDOW).size)
        assertFailsWith<IllegalArgumentException> { OccurrencePlanner.plan(mondays, from, from + OccurrencePlanner.MAX_PLAN_WINDOW + 1.milliseconds) }
    }

    @Test fun nextReturnsTheFullCountBeyondFourHundredDays() {
        // A weekly single-day rule needs ~700 days for 100 occurrences; the old fixed 400-day scan silently returned ~57.
        val result = OccurrencePlanner.next(mondays, Instant.parse("2026-10-11T00:00:00Z"), OccurrencePlanner.MAX_NEXT_COUNT)
        assertEquals(100, result.size)
        assertEquals(99 * 7L, (result.last().plannedAt - result.first().plannedAt).inWholeDays)
        assertFailsWith<IllegalArgumentException> { OccurrencePlanner.next(mondays, start, OccurrencePlanner.MAX_NEXT_COUNT + 1) }
    }

    @Test fun nextStillMergesASkippedDayAtTheCountBoundary() {
        val apia = timeline(ScheduleRule(LocalTime(7, 0), WeekdaySet.EVERY_DAY, "Pacific/Apia", LocalDate(2011, 12, 29)), Instant.parse("2011-12-01T00:00:00Z"))
        val result = OccurrencePlanner.next(apia, Instant.parse("2011-12-29T16:00:00Z"), 2)
        assertEquals(listOf("2011-12-29", "2011-12-31"), result.map { it.localDate.toString() })
        assertEquals(listOf(Instant.parse("2011-12-29T17:00:00Z"), Instant.parse("2011-12-30T17:00:00Z")), result.map { it.plannedAt })
        assertEquals(366.days, OccurrencePlanner.MAX_PLAN_WINDOW)
    }

    @Test fun decimalStringRangeErrorsAreSerializationErrors() {
        val json = ProtocolJson.strict
        assertEquals(Long.MAX_VALUE, json.decodeFromString(DecimalLongSerializer, "\"9223372036854775807\""))
        for (bad in listOf("9223372036854775808", "9999999999999999999", "99999999999999999999", "-1", "01", "")) {
            assertFailsWith<SerializationException>(bad) { json.decodeFromString(DecimalLongSerializer, "\"$bad\"") }
        }
    }
}
