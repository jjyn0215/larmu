package app.larmu.ui.today

import app.larmu.shared.domain.WeekdaySet
import app.larmu.ui.platform.AlarmGroupRef
import app.larmu.ui.platform.AlarmItem
import app.larmu.ui.platform.NextRing
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Ordering and the DST badge of 오늘 (display only: the next ring itself is the engine's). */
class TodayModelTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

    private fun alarm(id: String, time: String, next: String?, group: Boolean = false) = AlarmItem(
        id, id, LocalTime.parse(time), WeekdaySet.EVERY_DAY, "UTC", enabled = next != null,
        group = if (group) AlarmGroupRef("g", "Camp") else null, next = next?.let { NextRing(Instant.parse(it)) },
    )

    @Test fun theHeroIsTheSoonestRingAndArmedAlarmsComeFirst() {
        val items = listOf(
            alarm("off-early", "05:00", null),
            alarm("tomorrow", "06:00", "2026-10-24T06:00:00Z"),
            alarm("tonight", "23:00", "2026-10-23T23:00:00Z", group = true),
            alarm("off-late", "21:00", null),
        )
        assertEquals("tonight", heroOf(items)?.id)
        assertEquals(listOf("tonight", "tomorrow", "off-early", "off-late"), listed(items, AlarmFilter.ALL).map { it.id })
        assertEquals(listOf("tomorrow", "off-early", "off-late"), listed(items, AlarmFilter.PERSONAL).map { it.id })
        assertEquals(listOf("tonight"), listed(items, AlarmFilter.GROUP).map { it.id })
        assertNull(heroOf(items.filter { it.next == null }))
    }

    @Test fun aClockChangeWithinTwoWeeks() {
        val now = Instant.parse("2026-10-23T22:00:00Z")
        // Los Angeles falls back on 2026-11-01 at 02:00 PDT (09:00 UTC).
        assertEquals(DstChange(Instant.parse("2026-11-01T09:00:00Z"), -60), dstChange("America/Los_Angeles", now))
        assertNull(dstChange("Asia/Seoul", now))
        assertNull(dstChange("America/Los_Angeles", now, days = 7), "not within a week")
        // London falls back on 2026-10-25 at 01:00 UTC.
        assertEquals(-60, dstChange("Europe/London", now)?.deltaMinutes)
    }
}
