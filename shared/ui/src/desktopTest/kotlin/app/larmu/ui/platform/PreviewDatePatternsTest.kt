package app.larmu.ui.platform

import app.larmu.ui.contract.LarmuLanguages
import app.larmu.ui.withLocale
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

/** docs/i18n-plan.md 2.5: the desktop's date patterns per language (ko and en as before, the rest as CLDR has them). */
class PreviewDatePatternsTest {
    private val day = LocalDate(2026, 12, 2) // a Wednesday
    private fun dates(tag: String) = withLocale(tag) { PreviewLocaleFormat().let { f -> f.formatDate(day, DateStyle.WEEKDAY_LONG) to f.formatDate(day, DateStyle.WEEKDAY_SHORT) } }

    @Test fun everyLanguageHasItsPatterns() {
        assertEquals(LarmuLanguages.all.map { it.id }.toSet(), PreviewLocaleFormat.DATE_PATTERNS.keys)
        assertEquals("12월 2일 수요일" to "12월 2일 (수)", dates("ko-KR"))
        assertEquals("Wednesday, Dec 2" to "Wed, Dec 2", dates("en-US"))
        assertEquals("12月2日水曜日" to "12月2日(水)", dates("ja-JP"))
        assertEquals("Mittwoch, 2. Dezember" to "Mi., 2. Dez.", dates("de-DE"))
    }

    /** The desktop app's own format (m10 merge of i18n-s1): the same table, in the locale it is given, not only ko and en. */
    @Test fun theDesktopAppUsesTheTable() {
        fun desktop(tag: String) = DesktopLocaleFormat { java.util.Locale.forLanguageTag(tag) }.let { f -> f.formatDate(day, DateStyle.WEEKDAY_LONG) to f.formatDate(day, DateStyle.WEEKDAY_SHORT) }
        assertEquals("12月2日水曜日" to "12月2日(水)", desktop("ja-JP"))
        assertEquals("12월 2일 수요일" to "12월 2일 (수)", desktop("ko-KR"))
        assertEquals("Wednesday, Dec 2" to "Wed, Dec 2", desktop("en-GB"))
    }
}
