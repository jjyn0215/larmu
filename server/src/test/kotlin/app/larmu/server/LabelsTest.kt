package app.larmu.server

import app.larmu.server.service.Labels
import app.larmu.shared.protocol.HourCycle
import kotlinx.datetime.Instant
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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

    @Test fun wordsInTheUiLanguageFormatsInTheFormatLocalesRegion() {
        // As the web's intlLocale(lang, formatLocale): ko + en-US → ko-US, en + ko-KR → en-KR.
        assertTrue(Labels.label(at, "Asia/Seoul", "en-US", HourCycle.H12, "ko").endsWith("(수) 오후 3:00"), Labels.label(at, "Asia/Seoul", "en-US", HourCycle.H12, "ko"))
        assertTrue(Labels.label(at, "Asia/Seoul", "ko-KR", HourCycle.H12, "en").endsWith("(Wed) 3:00 PM"), Labels.label(at, "Asia/Seoul", "ko-KR", HourCycle.H12, "en"))
        assertEquals("ko-US", Labels.locale("ko", "en-US").toLanguageTag())
        assertEquals("zh-Hant-HK", Labels.locale("zh-Hant", "zh-HK").toLanguageTag())
        assertEquals("ja", Labels.locale("ja", "ja").toLanguageTag())
        // No UI language, or an unusable one: the format locale alone (as before).
        assertEquals(Labels.label(at, "Asia/Seoul", "ko-KR", HourCycle.H12), Labels.label(at, "Asia/Seoul", "ko-KR", HourCycle.H12, null))
        assertEquals("en-US", Labels.locale("", "en-US").toLanguageTag())
    }

    @Test fun anUnsupportedLocaleStillLabelsAndABadTagIsRefused() {
        // A well-formed tag the JDK has no data for: root patterns, the time still there.
        for (tag in listOf("xx-YY", "tlh", "en-150")) {
            val label = Labels.label(at, "UTC", tag, HourCycle.H23, "xx")
            assertTrue(label.endsWith("06:00"), "$tag: $label")
        }
        for (bad in listOf("", "k", "x".repeat(36), "ko_KR", "-ko", "123")) {
            val e = assertFailsWith<app.larmu.server.http.ApiException>(bad) { Labels.requireLocale(bad) }
            assertEquals("INVALID_LOCALE", e.code)
        }
        Labels.requireLocale("zh-Hant-TW")
        Labels.requireLocale("es-419")
    }
}
