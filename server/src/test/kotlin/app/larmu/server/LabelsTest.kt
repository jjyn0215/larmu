package app.larmu.server

import app.larmu.server.service.Labels
import app.larmu.shared.protocol.HourCycle
import kotlinx.datetime.Instant
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** i18n S1 (docs/i18n-plan.md 1.2): the server's one display string, the occurrence label, follows the format locale. */
class LabelsTest {
    private fun pattern(tag: String, cycle: HourCycle) = Labels.timePattern(Locale.forLanguageTag(tag), cycle)
    private val at = Instant.parse("2026-12-02T06:00:00Z") // 15:00 in Seoul and Tokyo, 14:00 in Taipei, 07:00 in Berlin

    @Test fun koreanAndEnglishAreAsBefore() {
        assertEquals("a h:mm", pattern("ko-KR", HourCycle.H12))
        assertEquals("a h:mm", pattern("ko", HourCycle.H12))
        assertEquals("h:mm a", pattern("en-US", HourCycle.H12))
        assertEquals("h:mm a", pattern("en-GB", HourCycle.H12))
        for (tag in listOf("ko-KR", "en-US", "ja-JP", "zh-CN", "de-DE")) assertEquals("HH:mm", pattern(tag, HourCycle.H23))
        assertTrue(Labels.label(at, "Asia/Seoul", "ko-KR", HourCycle.H12).endsWith("(수) 오후 3:00"), Labels.label(at, "Asia/Seoul", "ko-KR", HourCycle.H12))
        assertTrue(Labels.label(at, "Asia/Seoul", "en-US", HourCycle.H12).endsWith("(Wed) 3:00 PM"), Labels.label(at, "Asia/Seoul", "en-US", HourCycle.H12))
    }

    @Test fun otherLanguagesPlaceTheDayPeriodTheirWay() {
        assertEquals("ah:mm", pattern("ja-JP", HourCycle.H12))
        assertEquals("ah:mm", pattern("zh-CN", HourCycle.H12))
        assertEquals("ah:mm", pattern("zh-Hant-TW", HourCycle.H12))
        assertEquals("h:mm a", pattern("de-DE", HourCycle.H12))
        assertEquals("h:mm a", pattern("fr-FR", HourCycle.H12))
        assertEquals("h:mm a", pattern("es-ES", HourCycle.H12))
        assertTrue(Labels.label(at, "Asia/Tokyo", "ja-JP", HourCycle.H12).endsWith("午後3:00"), Labels.label(at, "Asia/Tokyo", "ja-JP", HourCycle.H12))
        assertTrue(Labels.label(at, "Asia/Taipei", "zh-Hant-TW", HourCycle.H12).endsWith("下午2:00"), Labels.label(at, "Asia/Taipei", "zh-Hant-TW", HourCycle.H12))
        assertTrue(Labels.label(at, "Europe/Berlin", "de-DE", HourCycle.H23).endsWith(" 07:00"), Labels.label(at, "Europe/Berlin", "de-DE", HourCycle.H23))
    }
}
