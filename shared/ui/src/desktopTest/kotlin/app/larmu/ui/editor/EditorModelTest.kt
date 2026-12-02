package app.larmu.ui.editor

import androidx.lifecycle.SavedStateHandle
import app.larmu.shared.domain.AlarmSound
import app.larmu.shared.domain.ScheduleRule
import app.larmu.shared.domain.WeekdaySet
import app.larmu.ui.platform.AlarmEdit
import app.larmu.ui.platform.DeviceSoundChoice
import app.larmu.ui.platform.MySettings
import app.larmu.ui.platform.PreviewAlarms
import app.larmu.ui.platform.RingStyle
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.Clock
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** A3 editor model: the rule it saves, the DST-aware preview, zone texts, and the draft surviving process death. */
class EditorModelTest {
    @get:org.junit.Rule val hang: org.junit.rules.Timeout = app.larmu.ui.hangGuard()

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

    /** A3 review L2: only the name, sound or snooze edited — the saved rule is not planned again. */
    @Test fun aRenameKeepsTheSavedRule() {
        val rang = Draft("a-1", "약", 7, 0, WeekdaySet.NONE, "UTC", startDate = LocalDate(2026, 10, 22))
        val renamed = rang.copy(title = "약 먹기", style = RingStyle.VIBRATION, snoozeMinutes = 10)
        assertEquals(LocalDate(2026, 10, 22), renamed.rule(now, rang).startDate, "a one-time alarm that already rang is not armed again")
        assertEquals(LocalDate(2026, 10, 24), renamed.copy(hour = 8).rule(now, rang).startDate, "a new time is planned again")
        val later = Draft("a-2", "", 7, 0, WEEKDAYS, "UTC", startDate = LocalDate(2026, 11, 2))
        assertEquals(LocalDate(2026, 11, 2), later.copy(title = "출근").rule(now, later).startDate, "a repeat starting later is not pulled to today")
        assertEquals(LocalDate(2026, 10, 23), later.copy(days = WeekdaySet.EVERY_DAY).rule(now, later).startDate, "new days are planned again")
        assertEquals(LocalDate(2026, 10, 24), later.copy(days = WeekdaySet.NONE).rule(now, later).startDate)
        assertEquals(LocalDate(2026, 10, 23), later.copy(zoneId = "Europe/London").rule(now, later).startDate, "a new zone is planned again")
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
        assertEquals(-5 * 3600, offsetQuery("utc-5"))
        assertEquals(19_800, offsetQuery("+5:30"))
        assertEquals(0, offsetQuery("gmt"))
        assertEquals(null, offsetQuery("seoul"))
    }

    @Test fun theDraftEncodesWhateverTheNameHolds() {
        val d = Draft("a-1", "두 줄\n이름 \u001F· | 끝", 6, 45, WeekdaySet.of(DayOfWeek.SUNDAY), "Asia/Seoul", false, LocalDate(2026, 1, 2), RingStyle.VIBRATION, 15)
        assertEquals(d, Draft.decode(d.encode()))
        for (style in RingStyle.entries) assertEquals(d.copy(style = style), Draft.decode(d.copy(style = style).encode()), "every ringing choice (소리만 too)")
        assertEquals(Draft.new("UTC"), Draft.decode(Draft.new("UTC").encode()))
        // sound-plan 6: the sound and this phone's own one survive the saved state (a title may hold anything).
        val sounded = d.copy(sound = "larmu_dawn_birds", deviceSound = DeviceSoundChoice("content://media/internal/audio/media/3", "Song | one", missing = true))
        assertEquals(sounded, Draft.decode(sounded.encode()))
        val settings = MySettings(true, sound = "larmu_steel_drum", deviceSound = DeviceSoundChoice("content://m/7", "A|B %7C", missing = false))
        assertEquals(settings, decodeSettings(encodeSettings(settings)))
        assertEquals(AlarmSound.DEFAULT, decodeSettings("true|SELF_DEVICES|SELF_DEVICES|false|false|5|SOUND_ONLY")!!.sound, "saved before sounds")
        // 2026-12-02: a new alarm starts at this minute in its zone, not at 07:00.
        val seoul = Draft.newAt("Asia/Seoul", kotlinx.datetime.Instant.parse("2026-10-23T22:05:30Z"))
        assertEquals(Draft.new("Asia/Seoul").copy(hour = 7, minute = 5), seoul)
    }

    /** Saving a rename hands the engine the saved rule unchanged (A3 review L2). */
    @Test fun savingARenameSendsTheSavedRule() {
        val alarms = PreviewAlarms(emptyList())
        val rule = ScheduleRule(LocalTime(7, 0), WeekdaySet.NONE, "UTC", LocalDate(2026, 10, 22))
        alarms.edits["a-1"] = AlarmEdit("a-1", "약", rule)
        val clock = object : Clock { override fun now() = now }
        val model = EditorViewModel(alarms, clock, "a-1", "UTC", SavedStateHandle())
        model.update { it.copy(title = "약 먹기") }
        model.save("알람")
        assertEquals(AlarmEdit("a-1", "약 먹기", rule), alarms.saved.single())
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
