package app.larmu.shared

import app.larmu.shared.domain.ActionScope
import app.larmu.shared.domain.AlarmDefinition
import app.larmu.shared.domain.AlarmScope
import app.larmu.shared.domain.OccurrenceId
import app.larmu.shared.domain.OccurrencePlanner
import app.larmu.shared.domain.Participation
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.ScheduleTimeline
import app.larmu.shared.domain.ScheduleVersion
import app.larmu.shared.domain.Uuids
import app.larmu.shared.domain.WeekdaySet
import app.larmu.shared.domain.Zones
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** Invariants that are not data-driven; behaviour lives in the shared fixtures. */
class DomainTest {
    private val alarm = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
    private val owner = "11111111-1111-4111-8111-111111111111"
    private val rule = ScheduleRule(LocalTime(7, 0), WeekdaySet.EVERY_DAY, "Asia/Seoul", LocalDate(2026, 10, 1))
    private val v1 = ScheduleVersion(1, Instant.parse("2026-10-01T00:00:00Z"), rule)

    @Test fun weekdayBitsetIsIsoMondayFirst() {
        assertEquals(1, WeekdaySet.of(DayOfWeek.MONDAY).bits)
        assertEquals(64, WeekdaySet.of(DayOfWeek.SUNDAY).bits)
        assertEquals(31, WeekdaySet.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY).bits)
        assertFailsWith<IllegalArgumentException> { WeekdaySet(128) }
    }

    @Test fun onlyNormalizedIanaRegionZones() {
        listOf("Asia/Seoul", "America/Los_Angeles", "Asia/Kathmandu").forEach { Zones.requireIana(it) }
        listOf("", "+09:00", "UTC+9", "GMT-3", "Mars/Olympus", "asia/seoul").forEach { id ->
            assertFailsWith<IllegalArgumentException>(id) { Zones.requireIana(id) }
        }
    }

    @Test fun ruleInvariants() {
        assertFailsWith<IllegalArgumentException> { rule.copy(localTime = LocalTime(7, 0, 30)) }
        assertFailsWith<IllegalArgumentException> { rule.copy(endDate = LocalDate(2026, 9, 30)) }
        assertFailsWith<IllegalArgumentException> { rule.copy(weekdays = WeekdaySet.NONE, endDate = LocalDate(2026, 10, 2)) }
    }

    /** DI-05: a one-time rule is past once its wall time in its own zone is not after now; a repeating one never is. */
    @Test fun aOneTimeRuleIsPastFromItsWallTimeInItsZone() {
        val once = rule.copy(weekdays = WeekdaySet.NONE)
        assertFalse(once.isPast(Instant.parse("2026-09-30T21:59:59Z")), "06:59:59 in Seoul")
        assertTrue(once.isPast(Instant.parse("2026-09-30T22:00:00Z")), "07:00 in Seoul")
        assertFalse(rule.isPast(Instant.parse("2027-01-01T00:00:00Z")), "a repeating rule")
    }

    @Test fun definitionOwnershipAndTitleBounds() {
        AlarmDefinition(alarm, AlarmScope.PERSONAL, owner, null, "😀".repeat(80), 1, v1)
        assertFailsWith<IllegalArgumentException> { AlarmDefinition(alarm, AlarmScope.PERSONAL, owner, null, "😀".repeat(81), 1, v1) }
        assertFailsWith<IllegalArgumentException> { AlarmDefinition(alarm, AlarmScope.PERSONAL, owner, null, "", 1, v1) }
        assertFailsWith<IllegalArgumentException> { AlarmDefinition(alarm, AlarmScope.GROUP, owner, null, "x", 1, v1) }
        assertFailsWith<IllegalArgumentException> { AlarmDefinition(alarm, AlarmScope.PERSONAL, owner, owner, "x", 1, v1) }
        assertFailsWith<IllegalArgumentException> { AlarmDefinition("sample", AlarmScope.PERSONAL, owner, null, "x", 1, v1) }
    }

    @Test fun timelineRejectsNonIncreasingEffectiveAt() {
        assertFailsWith<IllegalArgumentException> {
            ScheduleTimeline(alarm, listOf(v1, ScheduleVersion(2, v1.effectiveAt, rule)))
        }
    }

    @Test fun groupScopeNeedsOwnConsent() {
        assertFailsWith<IllegalArgumentException> {
            Participation(alarm, owner, true, 1, 1, dismissScope = ActionScope.CONSENTED_GROUP)
        }
        assertFailsWith<IllegalArgumentException> { Participation(alarm, owner, true, 1, 1, snoozeMinutes = 7) }
    }

    @Test fun uuidCanonicalForm() {
        assertEquals(alarm, Uuids.canonical(alarm.uppercase()))
        assertTrue(Uuids.isCanonical(alarm))
        assertEquals(alarm, Uuids.fromBytes(Uuids.toBytes(alarm)))
        listOf("{$alarm}", alarm.replace("-", ""), "urn:uuid:$alarm", alarm.replace('7', 'İ')).forEach {
            assertFailsWith<IllegalArgumentException>(it) { Uuids.canonical(it) }
        }
    }

    @Test fun plannerIsIndependentOfQueryOrigin() {
        // The same occurrence ID comes out whether planned from a window or "next", and is verifiable.
        val timeline = ScheduleTimeline(alarm, listOf(v1))
        val fromWindow = OccurrencePlanner.plan(timeline, Instant.parse("2026-10-12T00:00:00Z"), Instant.parse("2026-10-13T00:00:00Z")).single()
        val fromNext = OccurrencePlanner.next(timeline, Instant.parse("2026-10-12T00:00:00Z"), 1).single()
        assertEquals(fromWindow, fromNext)
        assertEquals(OccurrenceId.of(alarm, 1, fromWindow.plannedAt), fromWindow.id)
        assertEquals(fromWindow.plannedAt.plus(kotlin.time.Duration.parse("60m")), fromWindow.expiresAt)
    }
}
