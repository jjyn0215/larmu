package app.larmu.ui.editor

import androidx.lifecycle.SavedStateHandle
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.WeekdaySet
import app.larmu.ui.platform.AlarmEdit
import app.larmu.ui.platform.PreviewAlarms
import app.larmu.ui.platform.RingStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.Clock
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A3 editor model: the rule it saves, the DST-aware preview, zone texts, and the draft surviving process death. */
class EditorModelTest {
    @BeforeTest fun main() = Dispatchers.setMain(Dispatchers.Unconfined)
    @AfterTest fun noMain() = Dispatchers.resetMain()

    private val now = Instant.parse("2026-10-23T22:00:00Z") // Friday 22:00 UTC

    @Test fun theSavedRulePicksTheOneTimeDateAndKeepsARepeatsStart() {
        val once = Draft(null, "", 23, 30, WeekdaySet.NONE, "UTC")
        assertEquals(LocalDate(2026, 10, 23), once.rule(now).startDate, "23:30 is still ahead today")
        assertEquals(LocalDate(2026, 10, 24), once.copy(hour = 7).rule(now).startDate, "07:00 has passed: tomorrow")
        val weekdays = Draft(null, "", 7, 0, WEEKDAYS, "UTC")
        assertEquals(LocalDate(2026, 10, 23), weekdays.rule(now).startDate, "a new repeat starts today")
        assertEquals(LocalDate(2026, 9, 1), weekdays.copy(startDate = LocalDate(2026, 9, 1)).rule(now).startDate, "a saved one keeps its start")
        assertEquals(LocalDate(2026, 10, 23), weekdays.copy(startDate = LocalDate(2026, 11, 2)).rule(now).startDate, "never later than today")
        assertFalse(weekdays.copy(enabled = false).rule(now).enabled, "FR-001: editing keeps an alarm off")
        assertEquals(AlarmEdit(null, "알람", weekdays.rule(now)), weekdays.copy(title = "  ").edit(now, "알람"), "a blank name gets the default")
    }

    @Test fun thePreviewMarksDstGapsAndRepeatedHours() {
        // Los Angeles: 2026-11-01 01:30 happens twice (fall back); 2027-03-14 02:30 does not exist (spring forward).
        val fallBack = previewRings(ScheduleRule(LocalTime(1, 30), WeekdaySet.EVERY_DAY, "America/Los_Angeles", LocalDate(2026, 10, 1)), Instant.parse("2026-10-30T12:00:00Z"))
        assertEquals(listOf(PreviewRing.Kind.NORMAL, PreviewRing.Kind.OVERLAP, PreviewRing.Kind.NORMAL), fallBack.map { it.kind })
        assertEquals(Instant.parse("2026-11-01T08:30:00Z"), fallBack[1].at, "the first 01:30 (PDT)")
        val springForward = previewRings(ScheduleRule(LocalTime(2, 30), WeekdaySet.EVERY_DAY, "America/Los_Angeles", LocalDate(2027, 3, 1)), Instant.parse("2027-03-13T12:00:00Z"))
        assertEquals(PreviewRing.Kind.GAP, springForward[0].kind)
        assertEquals(Instant.parse("2027-03-14T10:30:00Z"), springForward[0].at, "02:30 → 03:30 PDT")
        val once = previewRings(ScheduleRule(LocalTime(7, 0), WeekdaySet.NONE, "UTC", LocalDate(2026, 10, 24)), now)
        assertEquals(1, once.size, "a one-time alarm rings once")
    }

    @Test fun zoneTexts() {
        assertEquals("UTC+9", utcOffsetText("Asia/Seoul", now))
        assertEquals("UTC−7", utcOffsetText("America/Los_Angeles", now))
        assertEquals("UTC+5:30", utcOffsetText("Asia/Kolkata", now))
        assertEquals("UTC+10:30", utcOffsetText("Australia/Adelaide", now))
        assertTrue(observesDst("Europe/London", now))
        assertFalse(observesDst("Asia/Seoul", now))
        assertTrue("Asia/Seoul" in alarmZoneIds && "America/Los_Angeles" in alarmZoneIds)
        assertTrue(alarmZoneIds.none { it.startsWith("Etc/") || '/' !in it }, "region IDs only")
    }

    @Test fun theDraftEncodesWhateverTheNameHolds() {
        val d = Draft("a-1", "두 줄\n이름 \u001F· | 끝", 6, 45, WeekdaySet.of(DayOfWeek.SUNDAY), "Asia/Seoul", false, LocalDate(2026, 1, 2), RingStyle.VIBRATION, 15)
        assertEquals(d, Draft.decode(d.encode()))
        assertEquals(Draft.new("UTC"), Draft.decode(Draft.new("UTC").encode()))
    }

    /** The unsaved draft lives in the entry's SavedStateHandle: after process death it comes back, still unsaved. */
    @Test fun anUnsavedDraftSurvivesProcessDeath() {
        val alarms = PreviewAlarms(emptyList())
        val clock = object : Clock { override fun now() = now }
        val handle = SavedStateHandle()
        val first = EditorViewModel(alarms, clock, null, "UTC", handle)
        assertFalse(first.dirty)
        first.update { it.copy(hour = 6, title = "운동") }
        assertTrue(first.dirty)
        // A new process: a new ViewModel over the restored handle (saved values only).
        val restored = EditorViewModel(alarms, clock, null, "UTC", SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) }))
        assertEquals(6, restored.draft.value?.hour)
        assertEquals("운동", restored.draft.value?.title)
        assertTrue(restored.dirty, "still unsaved: closing asks")
    }
}
